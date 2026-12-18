package forge.ai;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

import forge.game.Game;
import forge.game.GameEntity;
import forge.game.GameType;
import forge.game.ability.ApiType;
import forge.game.card.Card;
import forge.game.card.CounterEnumType;
import forge.game.combat.AttackConstraints;
import forge.game.combat.CombatUtil;
import forge.game.cost.CostPart;
import forge.game.cost.CostSacrifice;
import forge.game.cost.CostTap;
import forge.game.keyword.Keyword;
import forge.game.phase.PhaseType;
import forge.game.player.GameLossReason;
import forge.game.player.Player;
import forge.game.replacement.ReplacementEffect;
import forge.game.replacement.ReplacementLayer;
import forge.game.replacement.ReplacementType;
import forge.game.spellability.SpellAbility;
import forge.game.staticability.StaticAbility;
import forge.game.staticability.StaticAbilityMode;
import forge.game.zone.ZoneType;

/**
 * A read-only, public-information estimate, not a combat simulation. In particular,
 * its clocks are forecasts and must not be used as proofs of lethal damage.
 */
public final class MatchupPosture {
    public enum Posture { PROTECT_LEAD, MUST_PRESS, PARITY_VALUE, STABILIZE }

    public final Posture posture;
    public final double myRepeatableDps, oppRepeatableDps;
    public final double myEffectiveLife, oppEffectiveLife;
    public final double myClockTurns, oppClockTurns;
    public final boolean aiHasVisibleLethal, oppHasVisibleLethal;
    public final double clockScore, inevitabilityScore, aggressionScore, protectClockPriority;

    private MatchupPosture(Posture posture, double myDps, double oppDps, double myLife, double oppLife,
            double myClock, double oppClock, boolean myLethal, boolean oppLethal, double clock,
            double inevitability, double aggression, double protect) {
        this.posture = posture;
        myRepeatableDps = myDps;
        oppRepeatableDps = oppDps;
        myEffectiveLife = myLife;
        oppEffectiveLife = oppLife;
        myClockTurns = myClock;
        oppClockTurns = oppClock;
        aiHasVisibleLethal = myLethal;
        oppHasVisibleLethal = oppLethal;
        clockScore = clock;
        inevitabilityScore = inevitability;
        aggressionScore = aggression;
        protectClockPriority = protect;
    }

    private static MatchupPosture neutral() {
        return new MatchupPosture(Posture.PARITY_VALUE, 0, 0, 0, 0,
                Double.POSITIVE_INFINITY, Double.POSITIVE_INFINITY, false, false, 0, 0, 0, 0);
    }

    /** Returns a neutral snapshot for invalid, departed, allied, or missing players. */
    public static MatchupPosture forOpponent(Game game, Player ai, Player opponent) {
        if (game == null || ai == null || opponent == null || ai == opponent
                || ai.getGame() != game || opponent.getGame() != game
                || !ai.isInGame() || !opponent.isInGame() || !ai.isOpponentOf(opponent)) {
            return neutral();
        }
        boolean canPing = !hasPingingRestriction(game);
        AttackEstimate mine = estimate(ai, opponent, canPing);
        AttackEstimate theirs = estimate(opponent, ai, canPing);
        boolean myDamagePrevented = allDamagePrevented(ai);
        boolean oppDamagePrevented = allDamagePrevented(opponent);
        double myDps = oppDamagePrevented ? 0
                : Math.max(0, mine.lifeDamage - (myDamagePrevented ? 0 : theirs.lifeGain));
        double oppDps = myDamagePrevented ? 0
                : Math.max(0, theirs.lifeDamage - (oppDamagePrevented ? 0 : mine.lifeGain));
        boolean canSacrifice = canPing && !hasSacrificeRestriction(game);
        double myLife = Math.max(0, ai.getLife()
                - (canSacrifice && !myDamagePrevented ? sacrificeDamage(opponent) : 0));
        double oppLife = Math.max(0, opponent.getLife()
                - (canSacrifice && !oppDamagePrevented ? sacrificeDamage(ai) : 0));
        int poisonLimit = game.getRules().getPoisonCountersToLose();
        LossPrevention myProtection = lossPrevention(ai);
        LossPrevention oppProtection = lossPrevention(opponent);
        double myClock = Math.min(oppProtection.commander || oppDamagePrevented && mine.commanderClock != 0
                        ? Double.POSITIVE_INFINITY : mine.commanderClock,
                Math.min(oppProtection.life ? Double.POSITIVE_INFINITY : clock(oppLife, myDps),
                        oppProtection.poison ? Double.POSITIVE_INFINITY
                                : clock(Math.max(0, poisonLimit - opponent.getPoisonCounters()),
                                        oppDamagePrevented ? 0 : mine.poison)));
        double oppClock = Math.min(myProtection.commander || myDamagePrevented && theirs.commanderClock != 0
                        ? Double.POSITIVE_INFINITY : theirs.commanderClock,
                Math.min(myProtection.life ? Double.POSITIVE_INFINITY : clock(myLife, oppDps),
                        myProtection.poison ? Double.POSITIVE_INFINITY
                                : clock(Math.max(0, poisonLimit - ai.getPoisonCounters()),
                                        myDamagePrevented ? 0 : theirs.poison)));
        boolean myLethal = hasVerifiedUnopposedLethal(game, ai, opponent);
        boolean oppLethal = hasVerifiedUnopposedLethal(game, opponent, ai);
        double mySpeed = speed(myClock);
        double oppSpeed = speed(oppClock);
        double clockScore = myLethal ? 1 : oppLethal ? -1
                : (mySpeed - oppSpeed) / (mySpeed + oppSpeed + 0.20);
        if (!myLethal && !oppLethal && mySpeed > 0 && oppSpeed > 0
                && game.getPhaseHandler().getPlayerTurn() != null) {
            for (Player p : game.getPlayersInTurnOrder(game.getPhaseHandler().getPlayerTurn())) {
                if (p == ai || p == opponent) {
                    clockScore += p == ai ? 0.08 : -0.08;
                    break;
                }
            }
        }
        clockScore = clamp(clockScore, -1, 1);
        double delta = handSize(ai) - handSize(opponent)
                + 0.85 * (boardValue(ai) - boardValue(opponent))
                + 0.35 * (lands(ai) - lands(opponent));
        double inevitability = Math.tanh(delta / 4.0);

        double aggression = clamp(0.70 * clockScore - 0.45 * inevitability, -1, 1);
        if (myLethal) {
            aggression = 1;
        } else if (oppLethal || oppClock <= 2) {
            aggression = Math.min(aggression, -0.50);
        }
        double protect = 0;
        if (clockScore > 0.10 && myDps > 0) {
            double concentration = Math.min(1, mine.largest / Math.max(1, myDps));
            protect = clamp((clockScore - 0.10) / 0.50 * (0.65 + 0.35 * concentration), 0, 1);
        }
        Posture posture = myLethal ? Posture.PROTECT_LEAD
                : oppLethal || oppClock <= 2 ? Posture.STABILIZE
                : clockScore >= 0.20 ? Posture.PROTECT_LEAD
                : inevitability <= -0.30 && clockScore > -0.45 ? Posture.MUST_PRESS
                : clockScore <= -0.20 ? Posture.STABILIZE : Posture.PARITY_VALUE;
        return new MatchupPosture(posture, myDps, oppDps, myLife, oppLife, myClock, oppClock,
                myLethal, oppLethal, clockScore, inevitability, aggression, protect);
    }

    /** Uses the most dangerous individual opposing clock, preserving pairwise estimates. */
    public static MatchupPosture overall(Game game, Player ai) {
        if (game == null || ai == null || ai.getGame() != game || !ai.isInGame()) {
            return neutral();
        }
        MatchupPosture result = null;
        for (Player opponent : ai.getOpponents()) {
            if (!opponent.isInGame()) {
                continue;
            }
            MatchupPosture candidate = forOpponent(game, ai, opponent);
            if (result == null || candidate.oppClockTurns < result.oppClockTurns
                    || (candidate.oppClockTurns == result.oppClockTurns && candidate.clockScore < result.clockScore)) {
                result = candidate;
            }
        }
        return result == null ? neutral() : result;
    }

    private static boolean hasVerifiedUnopposedLethal(Game game, Player attacker, Player defender) {
        if (game.getPlayers().size() != 2 || game.getRules().hasSharedTeamTurns()
                || game.getPhaseHandler().getPlayerTurn() != attacker
                || game.getPhaseHandler().getPhase() != PhaseType.COMBAT_DECLARE_ATTACKERS
                || game.getCombat() == null || !game.getCombat().getAttackers().isEmpty()
                || !game.getStack().isEmpty() || game.getTriggerHandler().hasPendingOrDelayedTriggers()
                || defender.getLife() <= 0 || !defender.canLoseLife()) {
            return false;
        }
        for (Card card : game.getCardsIn(ZoneType.STATIC_ABILITIES_SOURCE_ZONES)) {
            if (card.isFaceDown() || card.getStaticAbilities().stream().anyMatch(a -> !harmlessCombatKeyword(a))
                    || !card.getReplacementEffects().isEmpty() || !card.getTriggers().isEmpty()
                    || card.getController() == defender && card.getSpellAbilities().stream()
                            .anyMatch(sa -> sa.isActivatedAbility() && !sa.isManaAbility())
                    || !card.isInPlay() && !card.getSpellAbilities().isEmpty()) {
                return false;
            }
        }
        long unopposedDamage = 0;
        Map<Card, GameEntity> attack = new HashMap<>();
        for (Card creature : attacker.getCreaturesInPlay()) {
            if (creature.getKeywords().stream().anyMatch(k -> k.getKeyword() != Keyword.FLYING
                    && k.getKeyword() != Keyword.HASTE && k.getKeyword() != Keyword.VIGILANCE)
                    || !CombatUtil.canAttack(creature, defender)
                    || CombatUtil.getAttackCost(game, creature, defender) != null
                    || defender.getCreaturesInPlay().stream().anyMatch(blocker -> CombatUtil.canBlock(creature, blocker))) {
                continue;
            }
            unopposedDamage += Math.max(0, creature.getNetCombatDamage());
            attack.put(creature, defender);
        }
        return unopposedDamage >= defender.getLife()
                && new AttackConstraints(game.getCombat()).countViolations(attack) == 0;
    }

    private static boolean harmlessCombatKeyword(StaticAbility ability) {
        if (ability.getKeyword() == null) {
            return false;
        }
        Map<String, String> params = ability.getMapParams();
        if (ability.getKeyword().getKeyword() == Keyword.FLYING) {
            return ability.getMode().equals(Set.of(StaticAbilityMode.CantBlockBy))
                    && Set.of("Mode", "Secondary", "Description", "ValidAttacker", "ValidBlocker").containsAll(params.keySet())
                    && "Creature.Self".equals(params.get("ValidAttacker"))
                    && "Creature.withoutFlying+withoutReach".equals(params.get("ValidBlocker"));
        }
        return ability.getKeyword().getKeyword() == Keyword.VIGILANCE
                && ability.getMode().equals(Set.of(StaticAbilityMode.AttackVigilance))
                && Set.of("Mode", "Secondary", "Description", "ValidCard").containsAll(params.keySet())
                && "Card.Self".equals(params.get("ValidCard"));
    }

    private static final class AttackEstimate {
        double lifeDamage, poison, lifeGain, largest;
        double commanderClock = Double.POSITIVE_INFINITY;
    }

    private static AttackEstimate estimate(Player attacker, Player defender, boolean canPing) {
        List<Card> attackers = new ArrayList<>(attacker.getCreaturesInPlay());
        attackers.sort(Comparator.comparingInt(Card::getNetCombatDamage).reversed());
        List<Card> blockers = new ArrayList<>(defender.getCreaturesInPlay());
        AttackEstimate result = new AttackEstimate();
        for (Card card : attackers) {
            int power = Math.max(0, card.getNetCombatDamage());
            if (card.isPhasedOut() || staysTapped(card, attacker)) {
                continue;
            }
            double ping = canPing ? fixedDamage(card, false) : 0;
            boolean canAttack = power > 0 && CombatUtil.canAttackNextTurn(card, defender);
            List<Card> legal = new ArrayList<>();
            if (canAttack) {
                for (Card blocker : blockers) {
                    if (!staysTapped(blocker, defender) && CombatUtil.canBlock(card, blocker, true)) {
                        legal.add(blocker);
                    }
                }
            }
            double fraction = canAttack ? 1 : 0;
            int needed = 0;
            if (!legal.isEmpty() && legal.size() >= CombatUtil.getMinNumBlockersForAttacker(card, defender)) {
                legal.sort(Comparator.comparingInt(Card::getNetToughness).reversed());
                Card blocker = legal.get(0);
                needed = Math.max(1, CombatUtil.getMinNumBlockersForAttacker(card, defender));
                if (card.hasKeyword(Keyword.TRAMPLE)) {
                    fraction = Math.max(0.5, (power - Math.max(0, blocker.getNetToughness())) / (double) power);
                } else if (power >= blocker.getNetToughness()
                        && card.getNetToughness() > blocker.getNetCombatDamage()
                        && !blocker.hasKeyword(Keyword.DEATHTOUCH)) {
                    fraction = 0.5;
                } else {
                    fraction = 0.15;
                }
            }
            double damage = power * (card.hasDoubleStrike() ? 2 : 1) * fraction;
            boolean usePing = ping > damage;
            if (usePing) {
                damage = ping;
            } else {
                for (int i = 0; i < needed; i++) {
                    blockers.remove(legal.get(i));
                }
            }
            if (!usePing && card.isCommander() && countsCommanderDamage(attacker.getGame())) {
                double remaining = Math.max(0, 21 - defender.getCommanderDamage(card.getRealCommander()));
                result.commanderClock = Math.min(result.commanderClock, clock(remaining, damage));
            }
            if (card.hasKeyword(Keyword.INFECT)) {
                result.poison += damage;
            } else {
                result.lifeDamage += damage;
            }
            if (!usePing) {
                result.poison += card.getKeywordMagnitude(Keyword.TOXIC) * fraction;
            }
            if (card.hasKeyword(Keyword.LIFELINK)) {
                result.lifeGain += damage;
            }
            result.largest = Math.max(result.largest, damage);
        }
        if (canPing) {
            for (Card card : attacker.getCardsIn(ZoneType.Battlefield)) {
                if (!card.isCreature() && !card.isPhasedOut() && !staysTapped(card, attacker)) {
                    double damage = fixedDamage(card, false);
                    if (card.hasKeyword(Keyword.INFECT)) {
                        result.poison += damage;
                    } else {
                        result.lifeDamage += damage;
                    }
                    if (card.hasKeyword(Keyword.LIFELINK)) {
                        result.lifeGain += damage;
                    }
                    result.largest = Math.max(result.largest, damage);
                }
            }
        }
        return result;
    }

    private static final Set<String> SIMPLE_DAMAGE_PARAMS = Set.of(
            "AB", "Cost", "ValidTgts", "NumDmg", "TgtPrompt", "SpellDescription");

    // Only unconditional fixed-damage abilities are included in these forecasts.
    private static double fixedDamage(Card card, boolean sacrifice) {
        double best = 0;
        for (SpellAbility ability : card.getSpellAbilities()) {
            if (!ability.isActivatedAbility() || ability.getApi() != ApiType.DealDamage
                    || ability.getPayCosts() == null
                    || ability.getPayCosts().getCostParts().size() != 1
                    || !SIMPLE_DAMAGE_PARAMS.containsAll(ability.getMapParams().keySet())
                    || ability.getSubAbility() != null) {
                continue;
            }
            CostPart cost = ability.getPayCosts().getCostParts().get(0);
            if (sacrifice ? !(cost instanceof CostSacrifice) || !cost.payCostFromSource()
                    || !"1".equals(cost.getAmount()) : !(cost instanceof CostTap)) {
                continue;
            }
            if (ability.getTargetRestrictions() == null
                    || Arrays.stream(ability.getTargetRestrictions().getValidTgts())
                            .noneMatch(target -> target.equals("Any") || target.equals("Player") || target.equals("Opponent"))) {
                continue;
            }
            String amount = ability.getParamOrDefault("NumDmg", "");
            if (amount.matches("[1-9][0-9]{0,2}")) {
                best = Math.max(best, Integer.parseInt(amount));
            }
        }
        return best;
    }

    private static double sacrificeDamage(Player player) {
        double result = 0;
        for (Card card : player.getCardsIn(ZoneType.Battlefield)) {
            if (!card.isPhasedOut() && !card.hasKeyword(Keyword.INFECT)) {
                result += fixedDamage(card, true);
            }
        }
        return result;
    }

    private static boolean hasPingingRestriction(Game game) {
        for (Card card : game.getCardsIn(ZoneType.STATIC_ABILITIES_SOURCE_ZONES)) {
            if (!card.isFaceDown() && card.getStaticAbilities().stream()
                    .anyMatch(a -> (a.getMode().contains(StaticAbilityMode.CantTarget)
                            || a.getMode().contains(StaticAbilityMode.CantBeActivated)) && a.zonesCheck())) {
                return true;
            }
        }
        return false;
    }

    private static boolean hasSacrificeRestriction(Game game) {
        for (Card card : game.getCardsIn(ZoneType.STATIC_ABILITIES_SOURCE_ZONES)) {
            if (!card.isFaceDown() && card.getStaticAbilities().stream()
                    .anyMatch(a -> a.getMode().contains(StaticAbilityMode.CantSacrifice) && a.zonesCheck())) {
                return true;
            }
        }
        return false;
    }

    private static final Set<String> SIMPLE_LOSS_PARAMS = Set.of(
            "Event", "ActiveZones", "ValidPlayer", "ValidLoseReason", "Layer", "Description", "Secondary");
    private static final Set<String> SIMPLE_PREVENT_PARAMS = Set.of(
            "Event", "ActiveZones", "Prevent", "ValidTarget", "Description", "Secondary");

    private static final class LossPrevention {
        boolean life, poison, commander;
    }

    private static LossPrevention lossPrevention(Player player) {
        LossPrevention protection = new LossPrevention();
        Game game = player.getGame();
        for (Card card : game.getCardsIn(ZoneType.STATIC_ABILITIES_SOURCE_ZONES)) {
            if (card.isFaceDown() || card.isPhasedOut()) {
                continue;
            }
            for (ReplacementEffect effect : card.getReplacementEffects()) {
                if (effect.isSuppressed() || effect.hasRun() || effect.getMode() != ReplacementType.GameLoss
                        || effect.getLayer() != ReplacementLayer.CantHappen
                        || !effect.zonesCheck(game.getZoneOf(card))
                        || !SIMPLE_LOSS_PARAMS.containsAll(effect.getMapParams().keySet())) {
                    continue;
                }
                String valid = effect.getParamOrDefault("ValidPlayer", "");
                if (!valid.equals("Player") && !(valid.equals("You") && player.equals(card.getController()))
                        && !(valid.equals("Opponent") && card.getController() != null
                                && player.isOpponentOf(card.getController()))) {
                    continue;
                }
                String reason = effect.getParamOrDefault("ValidLoseReason", "");
                protection.life |= reason.isEmpty() || reason.equals(GameLossReason.LifeReachedZero.name());
                protection.poison |= reason.isEmpty() || reason.equals(GameLossReason.Poisoned.name());
                protection.commander |= reason.isEmpty() || reason.equals(GameLossReason.CommanderDamage.name());
            }
        }
        // A conditional damage-to-poison effect can make life-only protection
        // temporary in practice; this forecast cannot model that transition.
        if (protection.life && !protection.poison) {
            for (Card card : game.getCardsIn(ZoneType.STATIC_ABILITIES_SOURCE_ZONES)) {
                if (!card.isFaceDown() && !card.isPhasedOut() && card.getStaticAbilities().stream()
                        .anyMatch(a -> a.getMode().contains(StaticAbilityMode.InfectDamage) && a.zonesCheck())) {
                    protection.life = false;
                    break;
                }
            }
        }
        return protection;
    }

    private static boolean allDamagePrevented(Player player) {
        Game game = player.getGame();
        for (Card card : game.getCardsIn(ZoneType.STATIC_ABILITIES_SOURCE_ZONES)) {
            if (!card.isFaceDown() && !card.isPhasedOut() && card.getStaticAbilities().stream()
                    .anyMatch(a -> a.getMode().contains(StaticAbilityMode.CantPreventDamage) && a.zonesCheck())) {
                return false;
            }
        }
        for (Card card : game.getCardsIn(ZoneType.Battlefield)) {
            if (card.isFaceDown() || card.isPhasedOut()) {
                continue;
            }
            for (ReplacementEffect effect : card.getReplacementEffects()) {
                if (effect.isSuppressed() || effect.hasRun() || effect.getMode() != ReplacementType.DamageDone
                        || !"True".equals(effect.getParam("Prevent"))
                        || !effect.zonesCheck(game.getZoneOf(card))
                        || !SIMPLE_PREVENT_PARAMS.containsAll(effect.getMapParams().keySet())) {
                    continue;
                }
                String valid = effect.getParamOrDefault("ValidTarget", "");
                if (valid.isEmpty() || valid.equals("Player")
                        || valid.equals("You") && player.equals(card.getController())
                        || valid.equals("Opponent") && card.getController() != null
                                && player.isOpponentOf(card.getController())) {
                    return true;
                }
            }
        }
        return false;
    }

    private static boolean staysTapped(Card card, Player controller) {
        return card.isTapped() && (card.getCounters(CounterEnumType.STUN) > 0
                || card.isExertedBy(controller)
                || card.hasKeyword("This card doesn't untap during your next untap step."));
    }

    private static boolean countsCommanderDamage(Game game) {
        return game.getRules().hasAppliedVariant(GameType.Commander)
                && !game.getRules().hasAppliedVariant(GameType.Oathbreaker)
                && !game.getRules().hasAppliedVariant(GameType.TinyLeaders)
                && !game.getRules().hasAppliedVariant(GameType.Brawl)
                && !game.getRules().hasAppliedVariant(GameType.DuelCommander);
    }

    private static int handSize(Player player) {
        return player.getZone(ZoneType.Hand).size();
    }

    private static double boardValue(Player player) {
        double value = 0;
        for (Card card : player.getCardsIn(ZoneType.Battlefield)) {
            if (!card.isLand()) {
                value += card.isToken() ? 0.35 : 1;
            }
        }
        return value;
    }

    private static double lands(Player player) {
        int count = player.getLandsInPlay().size();
        return Math.min(count, 6) + 0.25 * Math.max(0, count - 6);
    }

    private static double clock(double life, double dps) {
        return life <= 0 ? 0 : dps <= 0 ? Double.POSITIVE_INFINITY : life / dps;
    }

    private static double speed(double clock) {
        return Double.isInfinite(clock) ? 0 : 1 / Math.max(1, clock);
    }

    private static double clamp(double value, double min, double max) {
        return Math.max(min, Math.min(max, value));
    }
}
