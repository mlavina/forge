package forge.ai.ability;

import forge.ai.ComputerUtil;
import forge.ai.ComputerUtilCard;
import forge.ai.ComputerUtilCombat;
import forge.ai.ComputerUtilMana;
import forge.card.mana.ManaCostShard;
import forge.game.ability.AbilityUtils;
import forge.game.ability.ApiType;
import forge.game.card.Card;
import forge.game.card.CardCollection;
import forge.game.card.CardLists;
import forge.game.cost.CostPart;
import forge.game.cost.CostPartMana;
import forge.game.cost.CostSacrifice;
import forge.game.keyword.Keyword;
import forge.game.mana.ManaCostBeingPaid;
import forge.game.phase.PhaseType;
import forge.game.player.Player;
import forge.game.spellability.SpellAbility;
import forge.game.spellability.SpellAbilityStackInstance;
import forge.game.zone.MagicStack;
import forge.game.zone.ZoneType;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Bounded evaluation of repeatable fixed-damage sweepers. It is shared by the normal DamageAll heuristic
 * and Flat Monte Carlo's mass-removal candidate gate so both see the same pending damage and activation breakpoints.
 */
public final class RepeatableDamage {
    private static final int MAX_ACTIVATIONS = 5;
    private static final int PROFIT_MARGIN = 200;
    private static final int PERMANENT_COST = 40;
    private static final int DEATH_DRAW_CREDIT = 120;
    private static final Set<String> SIMPLE_DEATH_TRIGGER_PARAMS = Set.of(
            "Mode", "Origin", "Destination", "ValidCard", "Execute", "Secondary", "TriggerDescription");
    private static final Set<String> SIMPLE_DRAW_PARAMS = Set.of(
            "DB", "Defined", "NumCards", "SpellDescription", "StackDescription");

    private RepeatableDamage() {
    }

    public static boolean isApplicable(final SpellAbility sa) {
        if (sa == null || !sa.isActivatedAbility() || sa.isSpell() || sa.getPayCosts() == null
                || sa.getPayCosts().hasTapCost() || sa.getPayCosts().hasXInAnyCostPart()
                || sa.getRestrictions().isSorcerySpeed() || sa.getRestrictions().getLimitToCheck() != null
                || sa.getRestrictions().getGameLimitToCheck() != null) {
            return false;
        }
        SpellAbility damage = damageNode(sa);
        if (damage == null || damage.getApi() != ApiType.DamageAll || !damage.hasParam("ValidCards")
                || damage.usesTargeting() || !damage.hasParam("NumDmg")
                || !damage.getParam("NumDmg").matches("[0-9]+")) {
            return false;
        }
        boolean sacrificeCost = false;
        for (CostPart part : sa.getPayCosts().getCostParts()) {
            if (!(part instanceof CostPartMana) && !(part instanceof CostSacrifice)) {
                return false;
            }
            if (part instanceof CostSacrifice sacrifice) {
                if (sacrifice.payCostFromSource() || "All".equalsIgnoreCase(sacrifice.getAmount())) {
                    return false;
                }
                sacrificeCost = true;
            }
        }
        // Joint payment needs to reserve mana sources and sacrifices in payment order.
        return !sacrificeCost || sa.getPayCosts().getTotalMana().isZero();
    }

    public static boolean hasPendingActivation(final Player player) {
        for (SpellAbilityStackInstance instance : player.getGame().getStack()) {
            if (instance.getActivatingPlayer() == player && isApplicable(instance.getSpellAbility())) {
                return true;
            }
        }
        return false;
    }

    /** Whether the ordinary heuristic should activate this sweeper now. */
    public static boolean shouldActivate(final Player ai, final SpellAbility sa) {
        if (!isApplicable(sa) || ai == null || sa.getActivatingPlayer() != ai || !sa.canPlay()) {
            return false;
        }

        final StackState stack = stackState(ai, sa);
        final boolean sourceThreatened = sourceThreatened(ai, sa, stack);
        if (!stack.isEmpty() && !sourceThreatened && !stack.hasPendingDamageAll
                && !stackThreatensCreatureSave(ai, sa, stack)) {
            return false;
        }

        int bestScore = Integer.MIN_VALUE;
        final int damage = AbilityUtils.calculateAmount(sa.getHostCard(), damageNode(sa).getParam("NumDmg"), damageNode(sa));
        if (damage <= 0) {
            return false;
        }
        final List<Card> selectedSacrifices = new ArrayList<>();
        final ManaCostBeingPaid repeatedManaCost = new ManaCostBeingPaid(sa.getPayCosts().getTotalMana());
        int manaActivations = 0;
        int manaCost = sa.getPayCosts().getTotalMana() == null
                ? 0 : sa.getPayCosts().getTotalMana().getCMC();

        for (int count = 1; count <= MAX_ACTIVATIONS; count++) {
            if (!reserveNextSacrifice(ai, sa, selectedSacrifices)) {
                break;
            }
            if (manaCost > 0) {
                if (count > 1) {
                    for (var shard : sa.getPayCosts().getTotalMana()) {
                        if (shard != ManaCostShard.X && shard != ManaCostShard.GENERIC) {
                            repeatedManaCost.increaseShard(shard, 1);
                        }
                    }
                    repeatedManaCost.increaseGenericMana(sa.getPayCosts().getTotalMana().getGenericCost());
                }
                if (!ComputerUtilMana.canPayManaCost(repeatedManaCost, sa, ai, false)) {
                    break;
                }
                manaActivations = count;
            } else {
                manaActivations = count;
            }

            final int score = score(ai, sa, stack, count, damage, selectedSacrifices, sourceThreatened);
            bestScore = Math.max(bestScore, score);
        }

        if (manaActivations == 0) {
            return false;
        }
        final int threshold = sourceThreatened ? 0 : PROFIT_MARGIN;
        return bestScore > threshold;
    }

    private static boolean reserveNextSacrifice(final Player ai, final SpellAbility sa, final List<Card> reserved) {
        for (CostPart part : sa.getPayCosts().getCostParts()) {
            if (!(part instanceof CostSacrifice sacrifice)) {
                continue;
            }
            if (sacrifice.payCostFromSource() || "All".equalsIgnoreCase(sacrifice.getAmount())) {
                return false;
            }
            final int amount = AbilityUtils.calculateAmount(sa.getHostCard(), sacrifice.getAmount(), sa);
            final CardCollection excluded = new CardCollection(reserved);
            excluded.add(sa.getHostCard());
            if (!immediateLethalRisk(ai)) {
                for (Card card : ai.getCardsIn(ZoneType.Battlefield)) {
                    if (card.isLand()) {
                        excluded.add(card);
                    }
                }
            }
            final CardCollection choices = ComputerUtil.chooseSacrificeType(ai, sacrifice.getType(), sa, null,
                    false, amount, excluded);
            if (amount <= 0 || choices == null || choices.size() < amount) {
                return false;
            }
            for (Card card : choices) {
                reserved.add(card);
            }
        }
        return true;
    }

    private static int score(final Player ai, final SpellAbility sa, final StackState stack, final int activations,
                             final int damage, final List<Card> sacrifices, final boolean sourceThreatened) {
        final SpellAbility damageAbility = damageNode(sa);
        final String valid = damageAbility.getParam("ValidCards");
        final Card source = damageAbility.getHostCard();
        final CardCollection affected = CardLists.getValidCards(ai.getGame().getCardsIn(ZoneType.Battlefield),
                valid, source.getController(), source, damageAbility);

        int enemyValue = 0;
        int friendlyValue = 0;
        final Set<Card> pendingDeathtouch = stack.deathtouch;
        for (Card creature : affected) {
            if (!creature.isCreature() || creature.hasKeyword(Keyword.INDESTRUCTIBLE)
                    || creature.getShieldCount() > 0 || !creature.canBeDestroyed()) {
                continue;
            }
            if (sourceThreatened && creature.equals(source)) {
                continue;
            }
            final int priorDamage = stack.damage.getOrDefault(creature, 0) + creature.getDamage();
            final boolean alreadyDying = pendingDeathtouch.contains(creature)
                    || priorDamage >= creature.getNetToughness()
                    || !stack.uncertainSaved.contains(creature)
                    && (stack.deathtouchAfterSave.contains(creature)
                    || priorDamage + stack.damageAfterSave.getOrDefault(creature, 0)
                    >= creature.getNetToughness() + stack.toughnessBoost.getOrDefault(creature, 0));
            final int damagePerActivation = ComputerUtilCombat.predictDamageTo(creature, damage, source, false);
            final boolean diesAfter = pendingDeathtouch.contains(creature)
                    || priorDamage + activations * damagePerActivation >= creature.getNetToughness()
                    || source.hasKeyword(Keyword.DEATHTOUCH) && damagePerActivation > 0;
            if (!diesAfter || alreadyDying || ComputerUtil.possibleDamagePrevention(creature) > 0
                    || ComputerUtil.canRegenerate(creature.getController(), creature)) {
                continue;
            }
            final int value = ComputerUtilCard.evaluateCreature(creature);
            if (creature.getController().isOpponentOf(ai)) {
                enemyValue += value;
            } else {
                friendlyValue += value;
            }
        }

        int score = enemyValue - friendlyValue;
        for (Card sacrifice : sacrifices) {
            score -= Math.max(0, PERMANENT_COST * (sacrifice.getCMC() + 1) - (hasDeathDraw(sacrifice) ? DEATH_DRAW_CREDIT : 0));
        }
        score -= manaCost(sa) * activations * 20;

        if (damageAbility.hasParam("ValidPlayers")) {
            final var players = AbilityUtils.getDefinedPlayers(source, damageAbility.getParam("ValidPlayers"), damageAbility);
            final int selfDamage = players.contains(ai)
                    ? activations * ComputerUtilCombat.predictDamageTo(ai, damage, source, false) : 0;
            if (ai.getLife() <= selfDamage + stack.playerDamage.getOrDefault(ai, 0)) {
                return Integer.MIN_VALUE;
            }
            score -= selfDamage * 25;
            for (Player opponent : ai.getOpponents()) {
                if (players.contains(opponent)) {
                    final int opponentDamage = activations * ComputerUtilCombat.predictDamageTo(opponent, damage, source, false);
                    final int pending = stack.playerDamage.getOrDefault(opponent, 0);
                    if (ai.getOpponents().size() == 1 && opponent.getLife() > pending
                            && opponent.getLife() <= opponentDamage + pending) {
                        score += 10000;
                    } else {
                        score += opponentDamage * 25;
                    }
                }
            }
        }
        return score;
    }

    private static int manaCost(final SpellAbility sa) {
        return sa.getPayCosts().getTotalMana() == null ? 0 : sa.getPayCosts().getTotalMana().getCMC();
    }

    static boolean hasDeathDraw(final Card card) {
        for (var trigger : card.getTriggers()) {
            if (trigger.getMode() != forge.game.trigger.TriggerType.ChangesZone
                    || !"Battlefield".equals(trigger.getParam("Origin"))
                    || !"Graveyard".equals(trigger.getParam("Destination"))
                    || !"Card.Self".equals(trigger.getParam("ValidCard"))
                    || !SIMPLE_DEATH_TRIGGER_PARAMS.containsAll(trigger.getMapParams().keySet())) {
                continue;
            }
            final SpellAbility node = trigger.ensureAbility();
            if (node != null && node.getApi() == ApiType.Draw && !node.isActivatedAbility()
                    && "TriggeredCardController".equals(node.getParam("Defined"))
                    && "1".equals(node.getParamOrDefault("NumCards", "1"))
                    && SIMPLE_DRAW_PARAMS.containsAll(node.getMapParams().keySet())) {
                return true;
            }
        }
        return false;
    }

    private static StackState stackState(final Player ai, final SpellAbility sa) {
        final StackState state = new StackState();
        final MagicStack stack = ai.getGame().getStack();
        final Set<Card> savedBeforeNextDamage = new HashSet<>();
        for (SpellAbilityStackInstance instance : stack) {
            for (SpellAbility node = instance.getSpellAbility(); node != null; node = node.getSubAbility()) {
                if (node.getApi() == ApiType.DamageAll && node.hasParam("ValidCards") && node.hasParam("NumDmg")) {
                    state.hasPendingDamageAll = true;
                    addDamageEvent(ai, state, node, null, savedBeforeNextDamage);
                } else if (node.getApi() == ApiType.DealDamage && node.hasParam("NumDmg")) {
                    addDamageEvent(ai, state, node, node.getTargets() == null
                            ? List.of() : node.getTargets().getTargetCards(), savedBeforeNextDamage);
                }
                if ((node.getApi() == ApiType.DamageAll || node.getApi() == ApiType.DealDamage)
                        && node.hasParam("NumDmg")) {
                    final int amount = AbilityUtils.calculateAmount(node.getHostCard(), node.getParam("NumDmg"), node);
                    final Iterable<Player> players = node.getApi() == ApiType.DamageAll && node.hasParam("ValidPlayers")
                            ? AbilityUtils.getDefinedPlayers(node.getHostCard(), node.getParam("ValidPlayers"), node)
                            : node.getTargets() == null ? List.of() : node.getTargets().getTargetPlayers();
                    for (Player player : players) {
                        state.playerDamage.merge(player,
                                ComputerUtilCombat.predictDamageTo(player, amount, node.getHostCard(), false), Integer::sum);
                    }
                }
                if (savesCreatures(node)) {
                    final CardCollection targets = saveTargets(ai, node);
                    savedBeforeNextDamage.addAll(targets);
                    final int boost = toughnessBoost(node);
                    for (Card target : targets) {
                        if (boost > 0) {
                            state.toughnessBoost.merge(target, boost, Integer::sum);
                        } else {
                            state.uncertainSaved.add(target);
                        }
                    }
                    final Player activator = node.getActivatingPlayer();
                    if (activator != null && activator.isOpponentOf(ai)) {
                        state.savingTargets.addAll(targets);
                    }
                }
            }
        }
        state.pendingSourceDamage = state.damage.getOrDefault(sa.getHostCard(), 0);
        state.hasStack = !stack.isEmpty();
        return state;
    }

    private static void addDamageEvent(final Player ai, final StackState state, final SpellAbility node,
                                       final Iterable<Card> selectedTargets, final Set<Card> savedBeforeDamage) {
        final int amount = AbilityUtils.calculateAmount(node.getHostCard(), node.getParam("NumDmg"), node);
        if (amount <= 0) {
            return;
        }
        final CardCollection targets;
        if (selectedTargets == null) {
            targets = CardLists.getValidCards(ai.getGame().getCardsIn(ZoneType.Battlefield),
                    node.getParam("ValidCards"), node.getHostCard().getController(), node.getHostCard(), node);
        } else {
            targets = new CardCollection();
            for (Card target : selectedTargets) {
                targets.add(target);
            }
        }
        for (Card target : targets) {
            if (!target.isCreature()) {
                continue;
            }
            final int actual = ComputerUtilCombat.predictDamageTo(target, amount, node.getHostCard(), false);
            if (savedBeforeDamage.contains(target)) {
                state.damageAfterSave.merge(target, actual, Integer::sum);
                if (actual > 0 && node.getHostCard().hasKeyword(Keyword.DEATHTOUCH)) {
                    state.deathtouchAfterSave.add(target);
                }
            } else {
                state.damage.merge(target, actual, Integer::sum);
                if (actual > 0 && node.getHostCard().hasKeyword(Keyword.DEATHTOUCH)) {
                    state.deathtouch.add(target);
                }
            }
        }
    }

    private static boolean sourceThreatened(final Player ai, final SpellAbility sa, final StackState stack) {
        final Card source = sa.getHostCard();
        final boolean canDieToDamage = source.isCreature() && canBeKilled(source);
        if (canDieToDamage && (stack.deathtouch.contains(source)
                || stack.pendingSourceDamage > 0
                && stack.pendingSourceDamage >= source.getNetToughness() - source.getDamage())) {
            return true;
        }
        for (SpellAbilityStackInstance instance : ai.getGame().getStack()) {
            for (SpellAbility node = instance.getSpellAbility(); node != null; node = node.getSubAbility()) {
                if (node.getActivatingPlayer() == ai || node.getApi() == null) {
                    continue;
                }
                switch (node.getApi()) {
                    case Destroy, GainControl, GainControlVariant -> {
                        if (targets(node, source) && (node.getApi() != ApiType.Destroy || canBeDestroyed(source))) {
                            return true;
                        }
                    }
                    case ChangeZone -> {
                        if (targets(node, source) && !"Battlefield".equals(node.getParam("Destination"))) {
                            return true;
                        }
                    }
                    case DealDamage -> {
                        if (!targets(node, source) || !canDieToDamage) {
                            break;
                        }
                        final int amount = AbilityUtils.calculateAmount(node.getHostCard(), node.getParam("NumDmg"), node);
                        final int actual = ComputerUtilCombat.predictDamageTo(source, amount, node.getHostCard(), false);
                        if (actual >= source.getNetToughness() - source.getDamage()
                                || node.getHostCard().hasKeyword(Keyword.DEATHTOUCH) && actual > 0) {
                            return true;
                        }
                    }
                    case DamageAll, DestroyAll, SacrificeAll -> {
                        if (node.hasParam("ValidCards") && CardLists.getValidCards(new CardCollection(source),
                                node.getParam("ValidCards"), node.getHostCard().getController(), node.getHostCard(), node)
                                .contains(source)) {
                            if (node.getApi() == ApiType.SacrificeAll
                                    || node.getApi() == ApiType.DestroyAll && canBeDestroyed(source)) {
                                return true;
                            }
                            if (node.getApi() != ApiType.DamageAll || !canDieToDamage) {
                                break;
                            }
                            final int amount = AbilityUtils.calculateAmount(node.getHostCard(), node.getParam("NumDmg"), node);
                            final int actual = ComputerUtilCombat.predictDamageTo(source, amount, node.getHostCard(), false);
                            if (actual >= source.getNetToughness() - source.getDamage()
                                    || actual > 0 && node.getHostCard().hasKeyword(Keyword.DEATHTOUCH)) {
                                return true;
                            }
                        }
                    }
                    case ChangeZoneAll -> {
                        if (node.hasParam("ValidCards") && !"Battlefield".equals(node.getParam("Destination"))
                                && CardLists.getValidCards(new CardCollection(source), node.getParam("ValidCards"),
                                node.getHostCard().getController(), node.getHostCard(), node).contains(source)) {
                            return true;
                        }
                    }
                    case Pump, PumpAll -> {
                        if (source.isCreature() && node.hasParam("NumDef")
                                && saveTargets(ai, node).contains(source)) {
                            final int change = AbilityUtils.calculateAmount(node.getHostCard(), node.getParam("NumDef"), node);
                            final int remaining = source.getNetToughness() + change;
                            if (change < 0 && (remaining <= 0
                                    || canBeDestroyed(source) && remaining <= source.getDamage())) {
                                return true;
                            }
                        }
                    }
                    case PutCounter, PutCounterAll -> {
                        if (source.isCreature() && "M1M1".equals(node.getParam("CounterType"))
                                && saveTargets(ai, node).contains(source)) {
                            final int count = AbilityUtils.calculateAmount(node.getHostCard(),
                                    node.getParamOrDefault("CounterNum", "1"), node);
                            final int remaining = source.getNetToughness() - count;
                            if (count > 0 && (remaining <= 0
                                    || canBeDestroyed(source) && remaining <= source.getDamage())) {
                                return true;
                            }
                        }
                    }
                    default -> {
                        // Other stack abilities do not establish that the source is about to leave or die.
                    }
                }
            }
        }
        return false;
    }

    private static boolean targets(final SpellAbility ability, final Card card) {
        return ability.getTargets() != null && ability.getTargets().getTargetCards().contains(card);
    }

    private static boolean canBeKilled(final Card card) {
        return canBeDestroyed(card) && ComputerUtil.possibleDamagePrevention(card) == 0;
    }

    private static boolean canBeDestroyed(final Card card) {
        return !card.hasKeyword(Keyword.INDESTRUCTIBLE) && card.getShieldCount() == 0 && card.canBeDestroyed()
                && !ComputerUtil.canRegenerate(card.getController(), card);
    }

    private static boolean stackThreatensCreatureSave(final Player ai, final SpellAbility sa, final StackState stack) {
        if (stack.savingTargets.isEmpty()) {
            return false;
        }
        final SpellAbility node = damageNode(sa);
        final CardCollection affected = CardLists.getValidCards(ai.getGame().getCardsIn(ZoneType.Battlefield),
                node.getParam("ValidCards"), sa.getHostCard().getController(), sa.getHostCard(), node);
        final int damage = AbilityUtils.calculateAmount(sa.getHostCard(), node.getParam("NumDmg"), node);
        for (Card creature : stack.savingTargets) {
            if (affected.contains(creature) && creature.getNetToughness() - creature.getDamage()
                    <= stack.damage.getOrDefault(creature, 0) + MAX_ACTIVATIONS
                    * ComputerUtilCombat.predictDamageTo(creature, damage, sa.getHostCard(), false)) {
                return true;
            }
        }
        return false;
    }

    private static boolean savesCreatures(final SpellAbility sa) {
        if (sa.getApi() == null) {
            return false;
        }
        return switch (sa.getApi()) {
            case Pump, PumpAll -> sa.hasParam("NumDef")
                    && AbilityUtils.calculateAmount(sa.getHostCard(), sa.getParam("NumDef"), sa) > 0
                    || sa.hasParam("KW") && (sa.getParam("KW").contains("Indestructible")
                    || sa.getParam("KW").contains("Protection"));
            case PutCounter, PutCounterAll -> "P1P1".equals(sa.getParam("CounterType"));
            case Regenerate, Regeneration, PreventDamage, Protection, ProtectionAll -> true;
            default -> false;
        };
    }

    private static int toughnessBoost(final SpellAbility sa) {
        if ((sa.getApi() == ApiType.Pump || sa.getApi() == ApiType.PumpAll)
                && sa.hasParam("NumDef") && !sa.hasParam("KW")) {
            return Math.max(0, AbilityUtils.calculateAmount(sa.getHostCard(), sa.getParam("NumDef"), sa));
        }
        if ((sa.getApi() == ApiType.PutCounter || sa.getApi() == ApiType.PutCounterAll)
                && "P1P1".equals(sa.getParam("CounterType"))) {
            return Math.max(0, AbilityUtils.calculateAmount(sa.getHostCard(), sa.getParamOrDefault("CounterNum", "1"), sa));
        }
        return 0;
    }

    private static CardCollection saveTargets(final Player ai, final SpellAbility sa) {
        final CardCollection targets = new CardCollection();
        if (sa.getTargets() != null) {
            targets.addAll(sa.getTargets().getTargetCards());
        }
        if (sa.hasParam("ValidCards")) {
            targets.addAll(CardLists.getValidCards(ai.getGame().getCardsIn(ZoneType.Battlefield),
                    sa.getParam("ValidCards"), sa.getHostCard().getController(), sa.getHostCard(), sa));
        }
        if (sa.hasParam("Defined")) {
            targets.addAll(AbilityUtils.getDefinedCards(sa.getHostCard(), sa.getParam("Defined"), sa));
        }
        return targets;
    }

    private static boolean immediateLethalRisk(final Player ai) {
        final var combat = ai.getGame().getCombat();
        if (combat == null) {
            return false;
        }
        if (ai.getGame().getPhaseHandler().getPhase().isBefore(PhaseType.COMBAT_DECLARE_BLOCKERS)) {
            return false;
        }
        int unblockedDamage = 0;
        for (Card attacker : combat.getAttackersOf(ai)) {
            if (!combat.isBlocked(attacker)) {
                if (attacker.hasKeyword(Keyword.INFECT) || attacker.hasDoubleStrike() || attacker.hasFirstStrike()) {
                    return false;
                }
                unblockedDamage += ComputerUtilCombat.predictDamageTo(ai,
                        Math.max(0, attacker.getNetCombatDamage()), attacker, true);
            }
        }
        return unblockedDamage > 0 && ai.getLife() <= unblockedDamage;
    }

    private static SpellAbility damageNode(final SpellAbility sa) {
        for (SpellAbility node = sa; node != null; node = node.getSubAbility()) {
            if (node.getApi() == ApiType.DamageAll) {
                return node;
            }
        }
        return null;
    }

    private static final class StackState {
        private final Map<Card, Integer> damage = new HashMap<>();
        private final Map<Card, Integer> damageAfterSave = new HashMap<>();
        private final Map<Card, Integer> toughnessBoost = new HashMap<>();
        private final Map<Player, Integer> playerDamage = new HashMap<>();
        private final Set<Card> deathtouch = new HashSet<>();
        private final Set<Card> deathtouchAfterSave = new HashSet<>();
        private final Set<Card> uncertainSaved = new HashSet<>();
        private final Set<Card> savingTargets = new HashSet<>();
        private boolean hasPendingDamageAll;
        private boolean hasStack;
        private int pendingSourceDamage;

        private boolean isEmpty() {
            return !hasStack;
        }
    }
}
