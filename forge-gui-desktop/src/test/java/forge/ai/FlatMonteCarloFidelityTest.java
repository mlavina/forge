package forge.ai;

import forge.game.zone.ZoneType;
import org.testng.AssertJUnit;
import org.testng.annotations.Test;

import forge.ai.simulation.GameSimulator;
import forge.game.Game;
import forge.game.card.Card;
import forge.game.phase.PhaseType;
import forge.game.player.Player;

/**
 * The copied game a rollout plays in must remember what happened this turn and must survive being made while a combat
 * is going on, otherwise plays that depend on it are judged wrongly (or not at all).
 */
public class FlatMonteCarloFidelityTest extends AITest {

    @Test
    public void copyRemembersWhatLeftTheBattlefieldThisTurn() {
        final Game game = initAndCreateGame();
        final Player ai = game.getPlayers().get(1);
        final Card bear = addCard("Grizzly Bears", ai);
        game.getAction().destroy(bear, null, false, null);
        AssertJUnit.assertEquals("the real game saw it leave", 1, game.getLeftBattlefieldThisTurn().size());

        final GameSimulator sim = new GameSimulator(game, ai);
        final Game copy = sim.getSimulatedGameState();
        AssertJUnit.assertEquals("revolt needs this in the copy", 1, copy.getLeftBattlefieldThisTurn().size());
        AssertJUnit.assertEquals("Grizzly Bears", copy.getLeftBattlefieldThisTurn().get(0).getName());
    }

    @Test
    public void copyOfAnEmptyTurnHasNoHistory() {
        final Game game = initAndCreateGame();
        final Player ai = game.getPlayers().get(1);
        addCard("Grizzly Bears", ai);
        final Game copy = new GameSimulator(game, ai).getSimulatedGameState();
        AssertJUnit.assertTrue(copy.getLeftBattlefieldThisTurn().isEmpty());
    }

    @Test
    public void copyDuringCombatSurvivesAPlaneswalkerThatLeft() {
        final Game game = initAndCreateGame();
        final Player ai = game.getPlayers().get(1);
        final Player opp = game.getPlayers().get(0);
        final Card attacker = addCard("Grizzly Bears", opp);
        attacker.setSickness(false);
        final Card walker = addCard("Jace Beleren", ai);
        game.getPhaseHandler().devModeSet(PhaseType.COMBAT_DECLARE_ATTACKERS, opp, false);
        game.getPhaseHandler().setCombat(new forge.game.combat.Combat(opp));
        game.getCombat().addAttacker(attacker, walker);
        game.getAction().destroy(walker, null, false, null);
        // the defender is gone from the game, still named in the combat: copying must not throw
        final Game copy = new GameSimulator(game, ai).getSimulatedGameState();
        AssertJUnit.assertNotNull(copy);
    }

    @Test
    public void copyKeepsATransformedCardAndItsOtherFace() {
        final Game game = initAndCreateGame();
        final Player ai = game.getPlayers().get(1);
        final Card fable = addCard("Fable of the Mirror-Breaker", ai);
        fable.setState(forge.card.CardStateName.Backside, true);
        AssertJUnit.assertEquals("Reflection of Kiki-Jiki", fable.getName());

        final Game copy = new GameSimulator(game, ai).getSimulatedGameState();
        Card copied = null;
        for (final Card c : copy.getCardsIn(ZoneType.Battlefield)) {
            if (c.getId() == fable.getId()) {
                copied = c;
            }
        }
        AssertJUnit.assertNotNull(copied);
        AssertJUnit.assertEquals("Reflection of Kiki-Jiki", copied.getName());
        AssertJUnit.assertTrue("it can still be transformed back", copied.hasState(forge.card.CardStateName.Original));
        // the last-known-information copy the simulator takes after every play must work for it too
        AssertJUnit.assertNotNull(copy.getCardsIn(ZoneType.Battlefield));
        copy.copyLastState();
    }

    @Test
    public void copyKeepsTheOtherFaceOfATransformedToken() {
        final Game game = initAndCreateGame();
        final Player ai = game.getPlayers().get(1);
        final Card original = addCard("Fable of the Mirror-Breaker", ai);
        // a token copy of a transforming permanent, showing its back face (as a copy of Fable that has transformed)
        final Card token = forge.game.card.CardFactory.getCard(original.getPaperCard(), ai, game.nextCardId(), game);
        token.setGamePieceType(forge.card.GamePieceType.TOKEN);
        game.getAction().moveToPlay(token, null, null);
        token.setState(forge.card.CardStateName.Backside, true);
        AssertJUnit.assertTrue(token.isToken());
        AssertJUnit.assertEquals("Reflection of Kiki-Jiki", token.getName());

        final Game copy = new GameSimulator(game, ai).getSimulatedGameState();
        Card copied = null;
        for (final Card c : copy.getCardsIn(ZoneType.Battlefield)) {
            if (c.getId() == token.getId()) {
                copied = c;
            }
        }
        AssertJUnit.assertNotNull(copied);
        AssertJUnit.assertEquals("Reflection of Kiki-Jiki", copied.getName());
        AssertJUnit.assertTrue(copied.hasState(forge.card.CardStateName.Original));
        copy.copyLastState();
    }

    @Test
    public void copyOfTheStackKeepsTheOrderAndPointsACounterspellAtItsSpell() {
        final Game game = initAndCreateGame();
        final Player ai = game.getPlayers().get(1);
        final Player opp = game.getPlayers().get(0);
        addCards("Island", 3, ai);
        addCards("Plains", 5, opp);
        addCardToZone("Counterspell", ai, ZoneType.Hand);
        addCardToZone("Serra Angel", opp, ZoneType.Hand);
        game.getPhaseHandler().devModeSet(PhaseType.MAIN1, opp);
        game.getAction().checkStateEffects(true);
        castFromHand(game, opp, "Serra Angel", null);
        final forge.game.spellability.SpellAbility angel = game.getStack().peekAbility();
        castFromHand(game, ai, "Counterspell", angel);
        AssertJUnit.assertEquals(2, game.getStack().size());

        final Game copy = new forge.ai.simulation.GameCopier(game).withStack(true).makeCopy();
        AssertJUnit.assertEquals("both spells are in the copy", 2, copy.getStack().size());
        AssertJUnit.assertEquals("copying must not count an already cast spell again",
                ai.getSpellsCastThisTurn(), copy.getPlayer(ai.getId()).getSpellsCastThisTurn());
        AssertJUnit.assertEquals("the opponent's cast count must also be preserved",
                opp.getSpellsCastThisTurn(), copy.getPlayer(opp.getId()).getSpellsCastThisTurn());
        AssertJUnit.assertEquals("restoring the stack must not recast the AI's spell",
                ai.getSpellsCastThisGame(), copy.getPlayer(ai.getId()).getSpellsCastThisGame());
        AssertJUnit.assertEquals("the maximum number of stack sources is preserved",
                game.getStack().getMaxDistinctSources(), copy.getStack().getMaxDistinctSources());
        AssertJUnit.assertEquals("the counterspell is on top, as in the real game", "Counterspell",
                copy.getStack().peekAbility().getHostCard().getName());
        AssertJUnit.assertEquals(1, copy.getStack().peekAbility().getTargets().size());
        AssertJUnit.assertEquals("and it targets the copy of the angel", "Serra Angel",
                copy.getStack().peekAbility().getTargets().getFirstTargetedSpell().getHostCard().getName());
    }

    @Test
    public void copyOfTheStackPreservesAnnouncedX() {
        final Game game = initAndCreateGame();
        final Player ai = game.getPlayers().get(1);
        final Player opp = game.getPlayers().get(0);
        final Card fireball = addCardToZone("Fireball", ai, ZoneType.Hand);
        final forge.game.spellability.SpellAbility cast = fireball.getFirstSpellAbility();
        cast.setActivatingPlayer(ai);
        cast.setXManaCostPaid(5);
        cast.setHostCard(game.getAction().moveToStack(fireball, cast));
        cast.getTargets().add(opp);
        game.getStack().add(cast);

        final Game copy = new forge.ai.simulation.GameCopier(game).withStack(true).makeCopy();
        copy.getStack().resolveStack();
        AssertJUnit.assertEquals("copied Fireball deals its announced damage", 15, copy.getPlayer(opp.getId()).getLife());
        AssertJUnit.assertEquals("the original game is unchanged", 20, opp.getLife());
    }

    @Test
    public void copyingAStackSpellDoesNotFireNewCastTriggers() {
        final Game game = initAndCreateGame();
        final Player ai = game.getPlayers().get(1);
        final Player opp = game.getPlayers().get(0);
        final Card fireball = addCardToZone("Fireball", ai, ZoneType.Hand);
        final forge.game.spellability.SpellAbility cast = fireball.getFirstSpellAbility();
        cast.setActivatingPlayer(ai);
        cast.setXManaCostPaid(1);
        cast.setHostCard(game.getAction().moveToStack(fireball, cast));
        cast.getTargets().add(opp);
        game.getStack().add(cast);
        addCard("Firebrand Archer", ai);
        game.getAction().checkStateEffects(true);

        final Game copy = new forge.ai.simulation.GameCopier(game).withStack(true).makeCopy();
        AssertJUnit.assertEquals(1, copy.getStack().size());
        AssertJUnit.assertEquals(0, copy.getTriggerHandler().getWaitingTriggerCount());
        copy.getStack().resolveStack();
        AssertJUnit.assertEquals("only Fireball deals damage", 19, copy.getPlayer(opp.getId()).getLife());
    }

    @Test
    public void copyOfTheStackPreservesNonmodalKicker() {
        final Game game = initAndCreateGame();
        final Player ai = game.getPlayers().get(1);
        final Player opp = game.getPlayers().get(0);
        final Card lightning = addCardToZone("Burst Lightning", ai, ZoneType.Hand);
        final forge.game.spellability.SpellAbility base = lightning.getFirstSpellAbility();
        base.setActivatingPlayer(ai);
        final forge.game.spellability.SpellAbility cast = forge.game.GameActionUtil.addOptionalCosts(
                base, forge.game.GameActionUtil.getOptionalCostValues(base));
        cast.setActivatingPlayer(ai);
        cast.setHostCard(game.getAction().moveToStack(lightning, cast));
        cast.getTargets().add(opp);
        game.getStack().add(cast);

        final Game copy = new forge.ai.simulation.GameCopier(game).withStack(true).makeCopy();
        copy.getStack().resolveStack();
        AssertJUnit.assertEquals("copied kicked spell deals four damage", 16, copy.getPlayer(opp.getId()).getLife());
        AssertJUnit.assertEquals("the original game is unchanged", 20, opp.getLife());
        game.getStack().resolveStack();
        AssertJUnit.assertEquals("the original kicked spell also deals four damage", 16, opp.getLife());
    }

    @Test
    public void copiedKickedPermanentKeepsItsCastStateWhenEntering() {
        final Game game = initAndCreateGame();
        final Player ai = game.getPlayers().get(1);
        game.getPhaseHandler().devModeSet(PhaseType.MAIN1, ai);
        addCardToZone("Forest", ai, ZoneType.Library);
        addCardToZone("Forest", ai, ZoneType.Library);
        final Card woodreaders = addCardToZone("Citanul Woodreaders", ai, ZoneType.Hand);
        final forge.game.spellability.SpellAbility base = woodreaders.getFirstSpellAbility();
        base.setActivatingPlayer(ai);
        final forge.game.spellability.SpellAbility cast = forge.game.GameActionUtil.addOptionalCosts(
                base, forge.game.GameActionUtil.getOptionalCostValues(base));
        cast.setActivatingPlayer(ai);
        cast.setHostCard(game.getAction().moveToStack(woodreaders, cast));
        game.getStack().add(cast);
        final Game copy = new forge.ai.simulation.GameCopier(game).withStack(true).makeCopy();
        game.getStack().resolveStack();
        AssertJUnit.assertEquals("the original permanent entered", 1, ai.getCreaturesInPlay().size());
        AssertJUnit.assertTrue("the original permanent remains kicked", ai.getCreaturesInPlay().get(0).isOptionalCostPaid(
                forge.game.spellability.OptionalCost.Kicker1));
        game.getAction().checkStateEffects(true);
        game.getStack().addAllTriggeredAbilitiesToStack();
        AssertJUnit.assertEquals("the original kicked permanent has an enter trigger", 1, game.getStack().size());
        copy.getStack().resolveStack();
        copy.getAction().checkStateEffects(true);
        copy.getStack().addAllTriggeredAbilitiesToStack();
        AssertJUnit.assertEquals("the kicked permanent's enter trigger is on the stack", 1, copy.getStack().size());
        copy.getStack().resolveStack();
        AssertJUnit.assertEquals("the kicked permanent draws two cards",
                2, copy.getPlayer(ai.getId()).getCardsIn(ZoneType.Hand).size());
        AssertJUnit.assertEquals(0, ai.getCardsIn(ZoneType.Hand).size());
    }

    @Test
    public void copiedSpellRemembersItWasCastFromExile() {
        final Game game = initAndCreateGame();
        final Player ai = game.getPlayers().get(1);
        final Player opp = game.getPlayers().get(0);
        final Card fireball = addCardToZone("Delayed Blast Fireball", ai, ZoneType.Exile);
        final forge.game.spellability.SpellAbility cast = fireball.getFirstSpellAbility();
        cast.setActivatingPlayer(ai);
        cast.setHostCard(game.getAction().moveToStack(fireball, cast));
        game.getStack().add(cast);

        final Game copy = new forge.ai.simulation.GameCopier(game).withStack(true).makeCopy();
        copy.getStack().resolveStack();
        game.getStack().resolveStack();
        AssertJUnit.assertEquals("copied spell deals the exile-cast damage", 15, copy.getPlayer(opp.getId()).getLife());
        AssertJUnit.assertEquals("original spell deals the same damage", 15, opp.getLife());
    }

    @Test
    public void copyOfTheStackPreservesTheChosenModeAndItsTargets() {
        final Game game = initAndCreateGame();
        final Player ai = game.getPlayers().get(1);
        final Card first = addCard("Grizzly Bears", ai);
        final Card second = addCard("Hill Giant", ai);
        final Card charm = addCardToZone("Abzan Charm", ai, ZoneType.Hand);
        final forge.game.spellability.SpellAbility cast = charm.getFirstSpellAbility();
        cast.setActivatingPlayer(ai);
        final forge.game.spellability.AbilitySub mode =
                forge.game.ability.effects.CharmEffect.makePossibleOptions(cast).stream()
                        .filter(option -> option.getParam("SpellDescription").startsWith("Distribute"))
                        .findFirst().get();
        cast.setChosenList(new java.util.ArrayList<>(java.util.List.of(mode)));
        forge.game.ability.effects.CharmEffect.chainAbilities(cast, cast.getChosenList());
        final forge.game.spellability.SpellAbility chosenMode = cast.getSubAbility();
        chosenMode.getTargets().add(first);
        chosenMode.getTargets().add(second);
        chosenMode.addDividedAllocation(first, 1);
        chosenMode.addDividedAllocation(second, 1);
        cast.setHostCard(game.getAction().moveToStack(charm, cast));
        game.getStack().add(cast);
        AssertJUnit.assertEquals("original mode has two targets",
                2, game.getStack().peekAbility().getSubAbility().getTargets().size());

        final Game copy = new forge.ai.simulation.GameCopier(game).withStack(true).makeCopy();
        AssertJUnit.assertNotNull("copied spell has chosen mode", copy.getStack().peekAbility().getSubAbility());
        AssertJUnit.assertEquals("copied mode has two targets",
                2, copy.getStack().peekAbility().getSubAbility().getTargets().size());
        copy.getStack().resolveStack();
        final Player copiedAi = copy.getPlayer(ai.getId());
        AssertJUnit.assertEquals(2, copiedAi.getCreaturesInPlay().size());
        AssertJUnit.assertTrue(copiedAi.getCreaturesInPlay().stream()
                .allMatch(c -> c.getCounters(forge.game.card.CounterEnumType.P1P1) == 1));
        AssertJUnit.assertEquals(0, first.getCounters(forge.game.card.CounterEnumType.P1P1));
        AssertJUnit.assertEquals(0, second.getCounters(forge.game.card.CounterEnumType.P1P1));
    }

    @Test
    public void copyDoesNotSilentlyDiscardAnActivatedAbilityOnTheStack() {
        final Game game = initAndCreateGame();
        final Player ai = game.getPlayers().get(1);
        final Player opp = game.getPlayers().get(0);
        final Card source = addCard("Prodigal Sorcerer", opp);
        final forge.game.spellability.SpellAbility ability = source.getSpellAbilities().stream()
                .filter(forge.game.spellability.SpellAbility::isActivatedAbility).findFirst().get();
        ability.setActivatingPlayer(opp);
        ability.getTargets().add(ai);
        game.getStack().add(ability);

        try {
            new forge.ai.simulation.GameCopier(game).withStack(true).makeCopy();
            AssertJUnit.fail("an unsupported stack ability must not be silently omitted");
        } catch (IllegalStateException expected) {
            AssertJUnit.assertTrue(expected.getMessage().contains("Cannot copy non-spell stack ability"));
        }
    }

    @Test
    public void copyDoesNotSilentlyDiscardASpellCastWithAPlayEffect() {
        final Game game = initAndCreateGame();
        final Player ai = game.getPlayers().get(1);
        addCards("Mountain", 4, ai);
        addCards("Forest", 2, ai);
        addCardToZone("Reckless Impulse", ai, ZoneType.Hand);
        addCardToZone("Grizzly Bears", ai, ZoneType.Library);
        addCardToZone("Forest", ai, ZoneType.Library);
        game.getPhaseHandler().devModeSet(PhaseType.MAIN1, ai);
        game.getAction().checkStateEffects(true);
        castFromHand(game, ai, "Reckless Impulse", null);
        game.getStack().resolveStack();
        game.getAction().checkStateEffects(true);
        final Card exiled = ai.getCardsIn(ZoneType.Exile).stream()
                .filter(c -> c.getName().equals("Grizzly Bears")).findFirst().get();
        final forge.game.spellability.SpellAbility cast =
                forge.game.GameActionUtil.getMayPlaySpellOptions(exiled.getFirstSpellAbility(), exiled, ai, false)
                        .stream().filter(sa -> sa.getDescription().contains(" by ")).findFirst().get();
        cast.setActivatingPlayer(ai);
        ((PlayerControllerAi) ai.getController()).playChosenSpellAbility(cast);
        AssertJUnit.assertEquals("spell was paid for", 2, game.getStack().peekAbility().getPayingMana().size());

        try {
            new forge.ai.simulation.GameCopier(game).withStack(true).makeCopy();
            AssertJUnit.fail("a play-effect spell must not be silently omitted");
        } catch (IllegalStateException expected) {
            AssertJUnit.assertTrue(expected.getMessage().contains("Cannot copy stack spell"));
        }
    }

    private static void castFromHand(final Game game, final Player p, final String name,
            final forge.game.spellability.SpellAbility target) {
        final PlayerControllerAi pc = (PlayerControllerAi) p.getController();
        for (final forge.game.spellability.SpellAbility sa : ComputerUtilAbility.getSpellAbilities(
                ComputerUtilAbility.getAvailableCards(game, p), p)) {
            if (sa.getHostCard().getName().equals(name) && sa.isSpell()) {
                sa.setActivatingPlayer(p);
                if (target != null && sa.usesTargeting()) {
                    sa.resetTargets();
                    sa.getTargets().add(target);
                }
                pc.playChosenSpellAbility(sa);
                return;
            }
        }
        throw new IllegalStateException(p + " cannot cast " + name);
    }

    /** The one-prediction danger check must say what the two separate predictions it replaces said. */
    private static int oldDanger(final Player ai) {
        if (ComputerUtil.predictNextCombatsRemainingLife(ai, true, false, 0, null) == Integer.MIN_VALUE) {
            return 2;
        }
        return ComputerUtil.predictNextCombatsRemainingLife(ai, false, false, 0, null) == Integer.MIN_VALUE ? 1 : 0;
    }

    private void assertSameDanger(final String what, final Player ai) {
        AssertJUnit.assertEquals(what, oldDanger(ai), ComputerUtil.predictNextCombatsDanger(ai, ai.getOpponents()));
    }

    @Test
    public void dangerCheckAgreesWithTheTwoPredictionsItReplaces() {
        final Game game = initAndCreateGame();
        final Player ai = game.getPlayers().get(1);
        final Player opp = game.getPlayers().get(0);
        assertSameDanger("no attackers", ai);
        addCards("Grizzly Bears", 2, opp);
        assertSameDanger("two small attackers, healthy", ai);
        for (final int life : new int[] {20, 12, 8, 5, 4, 3, 2, 1}) {
            ai.setLife(life, null);
            assertSameDanger("two bears at " + life + " life", ai);
        }
        addCards("Serra Angel", 2, opp);
        addCard("Grizzly Bears", ai);
        for (final int life : new int[] {20, 14, 10, 7, 5, 3}) {
            ai.setLife(life, null);
            assertSameDanger("bears and angels against one bear at " + life + " life", ai);
        }
        addCards("Air Elemental", 3, opp);
        for (final int life : new int[] {20, 9, 6}) {
            ai.setLife(life, null);
            assertSameDanger("a big board at " + life + " life", ai);
        }
    }
}
