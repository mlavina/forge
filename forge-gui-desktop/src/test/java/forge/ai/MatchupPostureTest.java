package forge.ai;

import org.testng.Assert;
import org.testng.annotations.Test;

import forge.game.Game;
import forge.game.GameType;
import forge.game.card.Card;
import forge.game.card.CounterEnumType;
import forge.game.combat.Combat;
import forge.game.phase.PhaseType;
import forge.game.player.Player;
import forge.game.spellability.SpellAbility;
import forge.game.zone.ZoneType;

public class MatchupPostureTest extends AITest {
    @Test
    public void emptyAndInvalidMatchupsAreFiniteAndNeutral() {
        Game game = initAndCreateGame();
        Player ai = game.getPlayers().get(1);
        Player opp = game.getPlayers().get(0);
        ai.setTeam(0);
        opp.setTeam(1);
        MatchupPosture p = MatchupPosture.forOpponent(game, ai, opp);
        Assert.assertEquals(p.posture, MatchupPosture.Posture.PARITY_VALUE);
        Assert.assertEquals(p.clockScore, 0.0);
        Assert.assertEquals(p.inevitabilityScore, 0.0);
        Assert.assertTrue(Double.isInfinite(p.myClockTurns));
        Assert.assertEquals(MatchupPosture.overall(null, ai).aggressionScore, 0.0);
        Assert.assertEquals(MatchupPosture.forOpponent(game, ai, ai).clockScore, 0.0);
    }

    @Test
    public void stalledPlayerWithoutCardsMustPressAndHandIdentityIsNotUsed() {
        Game game = initAndCreateGame();
        Player ai = game.getPlayers().get(1);
        Player opp = game.getPlayers().get(0);
        ai.setTeam(0);
        opp.setTeam(1);
        for (int i = 0; i < 5; i++) {
            addCardToZone("Lightning Bolt", opp, ZoneType.Hand);
        }
        MatchupPosture first = MatchupPosture.forOpponent(game, ai, opp);
        Assert.assertEquals(first.posture, MatchupPosture.Posture.MUST_PRESS);
        Assert.assertTrue(first.inevitabilityScore < -0.8);
        opp.getZone(ZoneType.Hand).setCards(java.util.Collections.emptyList());
        for (int i = 0; i < 5; i++) {
            addCardToZone("Forest", opp, ZoneType.Hand);
        }
        MatchupPosture second = MatchupPosture.forOpponent(game, ai, opp);
        Assert.assertEquals(second.clockScore, first.clockScore);
        Assert.assertEquals(second.inevitabilityScore, first.inevitabilityScore);
        Assert.assertEquals(second.myEffectiveLife, first.myEffectiveLife);
    }

    @Test
    public void blockersOverflowAndSicknessAffectForecast() {
        Game game = initAndCreateGame();
        Player ai = game.getPlayers().get(1);
        Player opp = game.getPlayers().get(0);
        ai.setTeam(0);
        opp.setTeam(1);
        Card bear = addCard("Grizzly Bears", ai);
        bear.setSickness(true);
        opp.setLife(1, null);
        MatchupPosture free = MatchupPosture.forOpponent(game, ai, opp);
        Assert.assertEquals(free.myRepeatableDps, 2.0);
        addCard("Grizzly Bears", opp);
        MatchupPosture blocked = MatchupPosture.forOpponent(game, ai, opp);
        Assert.assertTrue(blocked.myRepeatableDps < free.myRepeatableDps);
        addCard("Grizzly Bears", ai);
        MatchupPosture wide = MatchupPosture.forOpponent(game, ai, opp);
        Assert.assertTrue(wide.myRepeatableDps > blocked.myRepeatableDps + 1);
        Assert.assertTrue(bear.isSick());
        Assert.assertFalse(bear.isTapped());
    }

    @Test
    public void verifiedImmediateAttackOverridesAnOpposingFutureClock() {
        Game game = initAndCreateGame();
        Player ai = game.getPlayers().get(1);
        Player opp = game.getPlayers().get(0);
        Card bear = addCard("Grizzly Bears", ai);
        bear.setSickness(false);
        Card opposingThreat = addCard("Hill Giant", opp);
        opposingThreat.setTapped(true);
        ai.setLife(3, null);
        opp.setLife(2, null);
        game.getPhaseHandler().devModeSet(PhaseType.COMBAT_DECLARE_ATTACKERS, ai);
        game.getPhaseHandler().setCombat(new Combat(ai));

        addCardToZone("Lightning Bolt", opp, ZoneType.Hand);
        MatchupPosture lethal = MatchupPosture.forOpponent(game, ai, opp);
        Assert.assertTrue(lethal.aiHasVisibleLethal);
        Assert.assertFalse(lethal.oppHasVisibleLethal);
        Assert.assertEquals(lethal.clockScore, 1.0);
        Assert.assertEquals(lethal.aggressionScore, 1.0);
        Assert.assertTrue(lethal.oppClockTurns <= 2);
        opp.getZone(ZoneType.Hand).setCards(java.util.Collections.emptyList());
        addCardToZone("Forest", opp, ZoneType.Hand);
        Assert.assertTrue(MatchupPosture.forOpponent(game, ai, opp).aiHasVisibleLethal);

        opposingThreat.setTapped(false);
        Assert.assertFalse(MatchupPosture.forOpponent(game, ai, opp).aiHasVisibleLethal);
        opposingThreat.setTapped(true);
        bear.setSickness(true);
        Assert.assertFalse(MatchupPosture.forOpponent(game, ai, opp).aiHasVisibleLethal);
    }

    @Test
    public void verifiesCombinedUnopposedAttackersOnlyWhenReady() {
        Game game = initAndCreateGame();
        Player ai = game.getPlayers().get(1);
        Player opp = game.getPlayers().get(0);
        Card first = addCard("Grizzly Bears", ai);
        Card second = addCard("Grizzly Bears", ai);
        first.setSickness(false);
        second.setSickness(false);
        opp.setLife(4, null);
        game.getPhaseHandler().devModeSet(PhaseType.COMBAT_DECLARE_ATTACKERS, ai);
        game.getPhaseHandler().setCombat(new Combat(ai));

        Assert.assertTrue(MatchupPosture.forOpponent(game, ai, opp).aiHasVisibleLethal);
        second.setSickness(true);
        Assert.assertFalse(MatchupPosture.forOpponent(game, ai, opp).aiHasVisibleLethal);
        second.setSickness(false);
        addCard("Grizzly Bears", opp).setSickness(false);
        Assert.assertFalse(MatchupPosture.forOpponent(game, ai, opp).aiHasVisibleLethal);
    }

    @Test
    public void verifiesEvasiveAndHastyAttackersWithoutCountingInfectAsLifeDamage() {
        Game game = initAndCreateGame();
        Player ai = game.getPlayers().get(1);
        Player opp = game.getPlayers().get(0);
        addCard("Wind Drake", ai).setSickness(false);
        addCard("Raging Goblin", ai).setSickness(true);
        addCard("Yotian Soldier", ai).setSickness(false);
        addCard("Plague Stinger", ai).setSickness(false);
        Card groundBlocker = addCard("Grizzly Bears", opp);
        groundBlocker.setTapped(true);
        opp.setLife(4, null);
        game.getPhaseHandler().devModeSet(PhaseType.COMBAT_DECLARE_ATTACKERS, ai);
        game.getPhaseHandler().setCombat(new Combat(ai));

        Assert.assertTrue(MatchupPosture.forOpponent(game, ai, opp).aiHasVisibleLethal);
        opp.setLife(5, null);
        Assert.assertFalse(MatchupPosture.forOpponent(game, ai, opp).aiHasVisibleLethal);
        opp.setLife(4, null);
        addCard("Wind Drake", opp);
        Assert.assertFalse(MatchupPosture.forOpponent(game, ai, opp).aiHasVisibleLethal);
    }

    @Test
    public void visibleEffectsAndDelayedTriggersPreventLethalProof() {
        Game game = initAndCreateGame();
        Player ai = game.getPlayers().get(1);
        Player opp = game.getPlayers().get(0);
        Card bear = addCard("Grizzly Bears", ai);
        bear.setSickness(false);
        opp.setLife(2, null);
        game.getPhaseHandler().devModeSet(PhaseType.COMBAT_DECLARE_ATTACKERS, ai);
        game.getPhaseHandler().setCombat(new Combat(ai));
        Assert.assertTrue(MatchupPosture.forOpponent(game, ai, opp).aiHasVisibleLethal);

        Card hidden = addCardToZone("Doomed Traveler", opp, ZoneType.Hand);
        game.getTriggerHandler().registerDelayedTrigger(hidden.getTriggers().get(0));
        Assert.assertFalse(MatchupPosture.forOpponent(game, ai, opp).aiHasVisibleLethal);
        game.getTriggerHandler().clearDelayedTrigger();

        addCard("Seal of Fire", opp);
        Assert.assertFalse(MatchupPosture.forOpponent(game, ai, opp).aiHasVisibleLethal);
    }

    @Test
    public void verifiedOpponentAttackSetsTheOpposingLethalFlag() {
        Game game = initAndCreateGame();
        Player ai = game.getPlayers().get(1);
        Player opp = game.getPlayers().get(0);
        Card bear = addCard("Grizzly Bears", opp);
        bear.setSickness(false);
        ai.setLife(2, null);
        game.getPhaseHandler().devModeSet(PhaseType.COMBAT_DECLARE_ATTACKERS, opp);
        game.getPhaseHandler().setCombat(new Combat(opp));

        MatchupPosture lethal = MatchupPosture.forOpponent(game, ai, opp);
        Assert.assertFalse(lethal.aiHasVisibleLethal);
        Assert.assertTrue(lethal.oppHasVisibleLethal);
        Assert.assertEquals(lethal.clockScore, -1.0);
        Assert.assertEquals(lethal.posture, MatchupPosture.Posture.STABILIZE);
    }

    @Test
    public void stunLockedBlockerDoesNotReduceTheNextAttack() {
        Game game = initAndCreateGame();
        Player ai = game.getPlayers().get(1);
        Player opp = game.getPlayers().get(0);
        ai.setTeam(0);
        opp.setTeam(1);
        addCard("Grizzly Bears", ai);
        Card blocker = addCard("Grizzly Bears", opp);
        blocker.setTapped(true);
        Assert.assertTrue(MatchupPosture.forOpponent(game, ai, opp).myRepeatableDps < 2);
        blocker.setCounters(CounterEnumType.STUN, 1);
        Assert.assertEquals(MatchupPosture.forOpponent(game, ai, opp).myRepeatableDps, 2.0);
    }

    @Test
    public void repeatablePingCompetesWithAttackingForTheSameCreature() {
        Game game = initAndCreateGame();
        Player ai = game.getPlayers().get(1);
        Player opp = game.getPlayers().get(0);
        Card pinger = addCard("Prodigal Sorcerer", ai);
        addCard("Grizzly Bears", opp);
        SpellAbility ability = pinger.getAllSpellAbilities().stream()
                .filter(SpellAbility::isActivatedAbility).findFirst().get();
        Player activator = ability.getActivatingPlayer();
        int targets = ability.getTargets().size();

        Assert.assertEquals(MatchupPosture.forOpponent(game, ai, opp).myRepeatableDps, 1.0, 0.0001);
        addCard("Fencing Ace", ai);
        MatchupPosture posture = MatchupPosture.forOpponent(game, ai, opp);
        Assert.assertEquals(posture.myRepeatableDps, 1.3, 0.0001);
        Assert.assertSame(ability.getActivatingPlayer(), activator);
        Assert.assertEquals(ability.getTargets().size(), targets);

        pinger.setTapped(true);
        pinger.setCounters(CounterEnumType.STUN, 1);
        Assert.assertEquals(MatchupPosture.forOpponent(game, ai, opp).myRepeatableDps, 0.3, 0.0001);
    }

    @Test
    public void publicNoncreaturePingCountsButSacrificeAndRestrictionsDoNot() {
        Game game = initAndCreateGame();
        Player ai = game.getPlayers().get(1);
        Player opp = game.getPlayers().get(0);
        addCard("Staff of Nin", opp);
        addCard("Mogg Fanatic", opp);
        addCard("Grizzly Bears", ai);
        MatchupPosture posture = MatchupPosture.forOpponent(game, ai, opp);
        Assert.assertEquals(posture.oppRepeatableDps, 1.15, 0.0001);

        addCard("Leyline of Sanctity", ai);
        game.getAction().checkStateEffects(true);
        Assert.assertEquals(MatchupPosture.forOpponent(game, ai, opp).oppRepeatableDps, 0.15, 0.0001);

        Game locked = initAndCreateGame();
        Player attacker = locked.getPlayers().get(0);
        Player defender = locked.getPlayers().get(1);
        addCard("Staff of Nin", attacker);
        addCard("Null Rod", defender);
        locked.getAction().checkStateEffects(true);
        Assert.assertEquals(MatchupPosture.forOpponent(locked, defender, attacker).oppRepeatableDps, 0.0);
    }

    @Test
    public void sacrificeDamageIsOneShotReachNotRepeatableDps() {
        Game game = initAndCreateGame();
        Player ai = game.getPlayers().get(1);
        Player opp = game.getPlayers().get(0);
        Card seal = addCard("Seal of Fire", ai);
        addCard("Mogg Fanatic", opp);
        MatchupPosture posture = MatchupPosture.forOpponent(game, ai, opp);
        Assert.assertEquals(posture.oppEffectiveLife, 18.0);
        Assert.assertEquals(posture.myEffectiveLife, 19.0);
        Assert.assertEquals(posture.myRepeatableDps, 0.0);
        Assert.assertEquals(posture.oppRepeatableDps, 1.0);
        Assert.assertFalse(posture.aiHasVisibleLethal);
        Assert.assertFalse(posture.oppHasVisibleLethal);
        Assert.assertSame(seal.getController(), ai);
        Assert.assertTrue(seal.isInPlay());
    }

    @Test
    public void poisonClockUsesConfiguredLossThreshold() {
        Game game = initAndCreateGame();
        Player ai = game.getPlayers().get(1);
        Player opp = game.getPlayers().get(0);
        ai.setTeam(0);
        opp.setTeam(1);
        addCard("Glistener Elf", ai);
        opp.setCounters(CounterEnumType.POISON, 8);
        MatchupPosture p = MatchupPosture.forOpponent(game, ai, opp);
        Assert.assertEquals(p.myClockTurns, 2.0);
        Assert.assertEquals(p.myRepeatableDps, 0.0);
    }

    @Test
    public void publicLossPreventionDisablesOnlyTheAffectedClocks() {
        Game game = initAndCreateGame();
        Player ai = game.getPlayers().get(1);
        Player opp = game.getPlayers().get(0);
        addCard("Grizzly Bears", ai);
        addCard("Glistener Elf", ai);
        addCard("Soul Echo", opp);
        opp.setLife(1, null);
        Assert.assertEquals(MatchupPosture.forOpponent(game, ai, opp).myClockTurns, 10.0);

        addCard("Platinum Angel", opp);
        Assert.assertTrue(Double.isInfinite(MatchupPosture.forOpponent(game, ai, opp).myClockTurns));
    }

    @Test
    public void conditionalPoisonConversionDoesNotMakeLifeProtectionAnInfiniteClock() {
        Game game = initAndCreateGame();
        Player ai = game.getPlayers().get(1);
        Player opp = game.getPlayers().get(0);
        addCard("Grizzly Bears", ai);
        addCard("Phyrexian Unlife", opp);
        Assert.assertTrue(Double.isFinite(MatchupPosture.forOpponent(game, ai, opp).myClockTurns));
    }

    @Test
    public void hiddenLossPreventionDoesNotAffectTheClock() {
        Game game = initAndCreateGame();
        Player ai = game.getPlayers().get(1);
        Player opp = game.getPlayers().get(0);
        addCard("Grizzly Bears", ai);
        opp.setLife(2, null);
        addCardToZone("Platinum Angel", opp, ZoneType.Hand);
        double withAngel = MatchupPosture.forOpponent(game, ai, opp).myClockTurns;
        opp.getZone(ZoneType.Hand).setCards(java.util.Collections.emptyList());
        addCardToZone("Forest", opp, ZoneType.Hand);
        Assert.assertEquals(withAngel, 1.0);
        Assert.assertEquals(MatchupPosture.forOpponent(game, ai, opp).myClockTurns, withAngel);
    }

    @Test
    public void permanentDamagePreventionStopsDamageAndSacrificeReach() {
        Game game = initAndCreateGame();
        Player ai = game.getPlayers().get(1);
        Player opp = game.getPlayers().get(0);
        addCard("Grizzly Bears", ai);
        addCard("Seal of Fire", ai);
        Card chasm = addCard("Glacial Chasm", opp);
        opp.setLife(5, null);
        MatchupPosture protectedPlayer = MatchupPosture.forOpponent(game, ai, opp);
        Assert.assertEquals(protectedPlayer.myRepeatableDps, 0.0);
        Assert.assertEquals(protectedPlayer.oppEffectiveLife, 5.0);
        Assert.assertTrue(Double.isInfinite(protectedPlayer.myClockTurns));

        chasm.setPhasedOut(opp);
        MatchupPosture unprotectedPlayer = MatchupPosture.forOpponent(game, ai, opp);
        Assert.assertEquals(unprotectedPlayer.myRepeatableDps, 2.0);
        Assert.assertEquals(unprotectedPlayer.oppEffectiveLife, 3.0);
        Assert.assertEquals(unprotectedPlayer.myClockTurns, 1.5);
    }

    @Test
    public void commanderDamageUsesEachCommandersOwnClock() {
        Game game = initAndCreateGame();
        game.getRules().addAppliedVariant(GameType.Commander);
        Player ai = game.getPlayers().get(1);
        Player opp = game.getPlayers().get(0);
        ai.setTeam(0);
        opp.setTeam(1);
        ai.setLife(40, null);
        opp.setLife(40, null);
        Card first = addCard("Grizzly Bears", ai);
        first.setCommander(true);
        Card second = addCard("Hill Giant", ai);
        second.setCommander(true);
        opp.addCommanderDamage(first, 18);
        opp.addCommanderDamage(second, 12);
        Card opposingCommander = addCard("Air Elemental", opp);
        opposingCommander.setCommander(true);
        ai.addCommanderDamage(opposingCommander, 17);

        MatchupPosture posture = MatchupPosture.forOpponent(game, ai, opp);
        Assert.assertEquals(posture.myClockTurns, 1.5);
        Assert.assertEquals(posture.oppClockTurns, 1.0);

        game.getRules().addAppliedVariant(GameType.Brawl);
        MatchupPosture brawl = MatchupPosture.forOpponent(game, ai, opp);
        Assert.assertTrue(brawl.myClockTurns > posture.myClockTurns);
        Assert.assertTrue(brawl.oppClockTurns > posture.oppClockTurns);
    }

    @Test
    public void doubleStrikeAndLifelinkChangeRaceEstimates() {
        Game game = initAndCreateGame();
        Player ai = game.getPlayers().get(1);
        Player opp = game.getPlayers().get(0);
        ai.setTeam(0);
        opp.setTeam(1);
        addCard("Fencing Ace", ai);
        Assert.assertEquals(MatchupPosture.forOpponent(game, ai, opp).myRepeatableDps, 2.0);
        addCard("Vampire Nighthawk", ai);
        addCard("Grizzly Bears", opp);
        MatchupPosture p = MatchupPosture.forOpponent(game, ai, opp);
        Assert.assertTrue(p.myRepeatableDps > 2.0);
        Assert.assertEquals(p.oppRepeatableDps, 0.0);
    }

    @Test
    public void assessmentDoesNotChangeAbilityOrTargets() {
        Game game = initAndCreateGame();
        Player ai = game.getPlayers().get(1);
        Player opp = game.getPlayers().get(0);
        ai.setTeam(0);
        opp.setTeam(1);
        Card bolt = addCardToZone("Lightning Bolt", ai, ZoneType.Hand);
        SpellAbility ability = bolt.getSpellAbilities().get(0);
        ability.setActivatingPlayer(ai);
        ability.getTargets().add(opp);
        MatchupPosture.forOpponent(game, ai, opp);
        MatchupPosture.overall(game, ai);
        Assert.assertSame(ability.getActivatingPlayer(), ai);
        Assert.assertSame(ability.getTargets().getFirstTargetedPlayer(), opp);
        Assert.assertEquals(ai.getZone(ZoneType.Hand).size(), 1);
        Assert.assertTrue(game.getStack().isEmpty());
    }

    @Test
    public void overallSelectsMostUrgentEnemy() {
        Game game = initAndCreateThreePlayerGame();
        Player ai = game.getPlayers().get(1);
        Player slow = game.getPlayers().get(0);
        Player fast = game.getPlayers().get(2);
        ai.setTeam(0);
        slow.setTeam(1);
        fast.setTeam(2);
        addCard("Grizzly Bears", slow);
        addCard("Craw Wurm", fast);
        MatchupPosture selected = MatchupPosture.overall(game, ai);
        MatchupPosture expected = MatchupPosture.forOpponent(game, ai, fast);
        Assert.assertEquals(selected.oppClockTurns, expected.oppClockTurns);
        Assert.assertEquals(selected.clockScore, expected.clockScore);
    }
}
