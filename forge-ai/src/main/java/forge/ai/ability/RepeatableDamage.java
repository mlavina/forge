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
 * Bounded, read-only evaluation of repeatable fixed-damage sweepers. It is shared by the normal DamageAll heuristic
 * and Flat Monte Carlo's mass-removal candidate gate so both see the same pending damage and activation breakpoints.
 */
public final class RepeatableDamage {
    private static final int MAX_ACTIVATIONS = 5;
    private static final int PROFIT_MARGIN = 200;
    private static final int PERMANENT_COST = 40;
    private static final int DEATH_DRAW_CREDIT = 120;

    private RepeatableDamage() {
    }

    public static boolean isApplicable(final SpellAbility sa) {
        if (sa == null || !sa.isActivatedAbility() || sa.isSpell() || sa.getPayCosts() == null
                || sa.getPayCosts().hasTapCost() || sa.getPayCosts().hasXInAnyCostPart()) {
            return false;
        }
        SpellAbility damage = damageNode(sa);
        if (damage == null || damage.getApi() != ApiType.DamageAll || !damage.hasParam("ValidCards")
                || damage.usesTargeting() || "X".equals(damage.getParam("NumDmg"))) {
            return false;
        }
        for (CostPart part : sa.getPayCosts().getCostParts()) {
            if (!(part instanceof CostPartMana) && !(part instanceof CostSacrifice)) {
                return false;
            }
        }
        return true;
    }

    public static boolean hasPendingActivation(final Player player) {
        for (SpellAbilityStackInstance instance : player.getGame().getStack()) {
            for (SpellAbility node = instance.getSpellAbility(); node != null; node = node.getSubAbility()) {
                if (node.getActivatingPlayer() == player && isApplicable(node)) {
                    return true;
                }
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
            final CardCollection choices = ComputerUtil.chooseSacrificeType(ai, sacrifice.getType(), sa, null,
                    false, amount, new CardCollection(reserved));
            if (choices == null || choices.isEmpty()) {
                return false;
            }
            for (Card card : choices) {
                if (card.isLand() && !immediateLethalRisk(ai) || card.equals(sa.getHostCard())) {
                    return false;
                }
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
                    || priorDamage >= creature.getNetToughness();
            final boolean diesAfter = pendingDeathtouch.contains(creature)
                    || priorDamage + activations * damage >= creature.getNetToughness()
                    || source.hasKeyword(Keyword.DEATHTOUCH) && activations > 0;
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

        if (!sourceThreatened && affected.contains(source) && source.isCreature()
                && !source.hasKeyword(Keyword.INDESTRUCTIBLE) && source.getShieldCount() == 0
                && source.getDamage() + stack.damage.getOrDefault(source, 0) + activations * damage
                >= source.getNetToughness() && !pendingDeathtouch.contains(source)) {
            friendlyValue += ComputerUtilCard.evaluateCreature(source);
        }

        int score = enemyValue - friendlyValue;
        for (Card sacrifice : sacrifices) {
            score -= Math.max(0, PERMANENT_COST * (sacrifice.getCMC() + 1) - (hasDeathDraw(sacrifice) ? DEATH_DRAW_CREDIT : 0));
        }
        score -= manaCost(sa) * activations * 20;

        if (affectsPlayers(damageAbility)) {
            final int opponentDamage = damage * activations;
            final int selfDamage = damage * activations;
            final boolean opponentDies = ai.getOpponents().stream().anyMatch(p -> p.getLife() <= opponentDamage);
            if (ai.getLife() <= selfDamage && !opponentDies) {
                return Integer.MIN_VALUE;
            }
            score += opponentDamage * 25 - selfDamage * 25;
        }
        return score;
    }

    private static int manaCost(final SpellAbility sa) {
        return sa.getPayCosts().getTotalMana() == null ? 0 : sa.getPayCosts().getTotalMana().getCMC();
    }

    private static boolean affectsPlayers(final SpellAbility sa) {
        final String valid = sa.getParamOrDefault("ValidPlayers", "");
        return valid.contains("Player") || valid.contains("Opponent");
    }

    private static boolean hasDeathDraw(final Card card) {
        for (var trigger : card.getTriggers()) {
            if (trigger.getMode() != forge.game.trigger.TriggerType.ChangesZone
                    || !trigger.hasParam("Origin") || !trigger.getParam("Origin").contains("Battlefield")
                    || !trigger.hasParam("Destination") || !trigger.getParam("Destination").contains("Graveyard")) {
                continue;
            }
            for (SpellAbility node = trigger.ensureAbility(); node != null; node = node.getSubAbility()) {
                if (node.getApi() == ApiType.Draw) {
                    return true;
                }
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
                if (node.getApi() == ApiType.DamageAll && node.hasParam("ValidCards")) {
                    state.hasPendingDamageAll = true;
                    addDamageEvent(ai, state, node, null, savedBeforeNextDamage);
                } else if (node.getApi() == ApiType.DealDamage && node.hasParam("NumDmg")) {
                    addDamageEvent(ai, state, node, node.getTargets() == null
                            ? List.of() : node.getTargets().getTargetCards(), savedBeforeNextDamage);
                }
                if (savesCreatures(node)) {
                    final CardCollection targets = saveTargets(ai, node);
                    savedBeforeNextDamage.addAll(targets);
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
            if (!target.isCreature() || savedBeforeDamage.contains(target)) {
                continue;
            }
            state.damage.merge(target, amount, Integer::sum);
            if (node.getHostCard().hasKeyword(Keyword.DEATHTOUCH)) {
                state.deathtouch.add(target);
            }
        }
    }

    private static boolean sourceThreatened(final Player ai, final SpellAbility sa, final StackState stack) {
        final Card source = sa.getHostCard();
        if (stack.deathtouch.contains(source)
                || stack.pendingSourceDamage >= source.getNetToughness() - source.getDamage()) {
            return true;
        }
        for (SpellAbilityStackInstance instance : ai.getGame().getStack()) {
            for (SpellAbility node = instance.getSpellAbility(); node != null; node = node.getSubAbility()) {
                if (node.getActivatingPlayer() == ai) {
                    continue;
                }
                switch (node.getApi()) {
                    case Destroy, GainControl, GainControlVariant -> {
                        if (targets(node, source)) {
                            return true;
                        }
                    }
                    case ChangeZone -> {
                        if (targets(node, source) && !"Battlefield".equals(node.getParam("Destination"))) {
                            return true;
                        }
                    }
                    case DealDamage -> {
                        if (!targets(node, source)) {
                            break;
                        }
                        final int amount = AbilityUtils.calculateAmount(node.getHostCard(), node.getParam("NumDmg"), node);
                        if (amount >= source.getNetToughness() - source.getDamage()
                                || node.getHostCard().hasKeyword(Keyword.DEATHTOUCH) && amount > 0) {
                            return true;
                        }
                    }
                    case DamageAll, DestroyAll, SacrificeAll -> {
                        if (node.hasParam("ValidCards") && CardLists.getValidCards(new CardCollection(source),
                                node.getParam("ValidCards"), node.getHostCard().getController(), node.getHostCard(), node)
                                .contains(source)) {
                            if (node.getApi() == ApiType.SacrificeAll || node.getApi() == ApiType.DestroyAll) {
                                return true;
                            }
                            final int amount = AbilityUtils.calculateAmount(node.getHostCard(), node.getParam("NumDmg"), node);
                            if (amount >= source.getNetToughness() - source.getDamage()) {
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

    private static boolean stackThreatensCreatureSave(final Player ai, final SpellAbility sa, final StackState stack) {
        if (stack.savingTargets.isEmpty()) {
            return false;
        }
        final SpellAbility node = damageNode(sa);
        final CardCollection affected = CardLists.getValidCards(ai.getGame().getCardsIn(ZoneType.Battlefield),
                node.getParam("ValidCards"), sa.getHostCard().getController(), sa.getHostCard(), node);
        for (Card creature : stack.savingTargets) {
            if (affected.contains(creature) && creature.getNetToughness() - creature.getDamage()
                    <= stack.damage.getOrDefault(creature, 0) + AbilityUtils.calculateAmount(sa.getHostCard(), node.getParam("NumDmg"), node)) {
                return true;
            }
        }
        return false;
    }

    private static boolean savesCreatures(final SpellAbility sa) {
        return switch (sa.getApi()) {
            case Pump, PumpAll, PutCounter, PutCounterAll, Regeneration, PreventDamage, Protection, ProtectionAll -> true;
            default -> false;
        };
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
        return targets;
    }

    private static boolean immediateLethalRisk(final Player ai) {
        final var combat = ai.getGame().getCombat();
        if (combat == null) {
            return false;
        }
        int unblockedDamage = 0;
        for (Card attacker : combat.getAttackersOf(ai)) {
            if (!combat.isBlocked(attacker)) {
                unblockedDamage += Math.max(0, attacker.getNetCombatDamage());
            }
        }
        return unblockedDamage > 0
                && ai.getLife() <= ComputerUtilCombat.predictDamageTo(ai, unblockedDamage, null, true);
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
        private final Set<Card> deathtouch = new HashSet<>();
        private final Set<Card> savingTargets = new HashSet<>();
        private boolean hasPendingDamageAll;
        private boolean hasStack;
        private int pendingSourceDamage;

        private boolean isEmpty() {
            return !hasStack;
        }
    }
}
