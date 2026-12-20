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
        AssertJUnit.assertEquals("the counterspell is on top, as in the real game", "Counterspell",
                copy.getStack().peekAbility().getHostCard().getName());
        AssertJUnit.assertEquals(1, copy.getStack().peekAbility().getTargets().size());
        AssertJUnit.assertEquals("and it targets the copy of the angel", "Serra Angel",
                copy.getStack().peekAbility().getTargets().getFirstTargetedSpell().getHostCard().getName());
    }

    @Test
    public void copyResolvesEscapeCast() {
        final Game game = initAndCreateGame();
        final Player ai = game.getPlayers().get(1);
        final Player opponent = game.getPlayers().get(0);
        addCards("Island", 3, ai);
        addCardToZone("Sleep of the Dead", ai, ZoneType.Graveyard);
        for (int i = 0; i < 3; i++) {
            addCardToZone("Grizzly Bears", ai, ZoneType.Graveyard);
        }
        final Card target = addCard("Grizzly Bears", opponent);
        game.getPhaseHandler().devModeSet(PhaseType.MAIN1, ai);
        game.getAction().checkStateEffects(true);
        castAlternative(game, ai, "Sleep of the Dead", forge.game.spellability.SpellAbility::isEscape, target);
        AssertJUnit.assertEquals(1, game.getStack().size());

        final Game copy = new forge.ai.simulation.GameCopier(game).withStack(true).makeCopy();
        AssertJUnit.assertEquals(1, copy.getStack().size());
        AssertJUnit.assertTrue(copy.getStack().peekAbility().isEscape());
        copy.getStack().resolveStack();
        AssertJUnit.assertTrue(copy.getPlayer(opponent.getId()).getCreaturesInPlay().get(0).isTapped());
        AssertJUnit.assertFalse(target.isTapped());
        AssertJUnit.assertEquals(1, game.getStack().size());
    }

    @Test
    public void copyResolvesFlashbackCast() {
        final Game game = initAndCreateGame();
        final Player ai = game.getPlayers().get(1);
        addCards("Island", 3, ai);
        addCardToZone("Think Twice", ai, ZoneType.Graveyard);
        addCardToZone("Forest", ai, ZoneType.Library);
        game.getPhaseHandler().devModeSet(PhaseType.MAIN1, ai);
        game.getAction().checkStateEffects(true);
        castAlternative(game, ai, "Think Twice", forge.game.spellability.SpellAbility::isFlashback, null);
        AssertJUnit.assertEquals(1, game.getStack().size());

        final Game copy = new forge.ai.simulation.GameCopier(game).withStack(true).makeCopy();
        AssertJUnit.assertEquals(1, copy.getStack().size());
        AssertJUnit.assertTrue(copy.getStack().peekAbility().isFlashback());
        copy.getStack().resolveStack();
        AssertJUnit.assertEquals(1, copy.getPlayer(ai.getId()).getCardsIn(ZoneType.Hand).size());
        AssertJUnit.assertTrue(copy.getPlayer(ai.getId()).getCardsIn(ZoneType.Exile).stream()
                .anyMatch(card -> card.getName().equals("Think Twice")));
        AssertJUnit.assertEquals(1, game.getStack().size());
    }

    @Test
    public void copyResolvesEscapePaidWithTokenMana() {
        final Game game = initAndCreateGame();
        final Player ai = game.getPlayers().get(1);
        final Player opponent = game.getPlayers().get(0);
        addCard("Island", ai);
        addToken("c_0_1_eldrazi_spawn_sac", ai);
        addToken("c_0_1_eldrazi_spawn_sac", ai);
        addCardToZone("Sleep of the Dead", ai, ZoneType.Graveyard);
        for (int i = 0; i < 3; i++) {
            addCardToZone("Grizzly Bears", ai, ZoneType.Graveyard);
        }
        final Card target = addCard("Grizzly Bears", opponent);
        game.getPhaseHandler().devModeSet(PhaseType.MAIN1, ai);
        game.getAction().checkStateEffects(true);
        castAlternative(game, ai, "Sleep of the Dead", forge.game.spellability.SpellAbility::isEscape, target);
        AssertJUnit.assertEquals(2, game.getStack().peekAbility().getPayingMana().stream()
                .filter(mana -> mana.getSourceCard().isToken()).count());

        final Game copy = new forge.ai.simulation.GameCopier(game).withStack(true).makeCopy();
        AssertJUnit.assertEquals(1, copy.getStack().size());
        AssertJUnit.assertTrue(copy.getStack().peekAbility().isEscape());
        copy.getStack().resolveStack();
        AssertJUnit.assertTrue(copy.getPlayer(opponent.getId()).getCreaturesInPlay().get(0).isTapped());
        AssertJUnit.assertFalse(target.isTapped());
        AssertJUnit.assertEquals(1, game.getStack().size());
    }

    @Test
    public void copyAppliesEscapeEntryEffect() {
        final Game game = initAndCreateGame();
        final Player ai = game.getPlayers().get(1);
        addCards("Mountain", 4, ai);
        addCardToZone("Underworld Rage-Hound", ai, ZoneType.Graveyard);
        for (int i = 0; i < 3; i++) {
            addCardToZone("Grizzly Bears", ai, ZoneType.Graveyard);
        }
        game.getPhaseHandler().devModeSet(PhaseType.MAIN1, ai);
        game.getAction().checkStateEffects(true);
        castAlternative(game, ai, "Underworld Rage-Hound", forge.game.spellability.SpellAbility::isEscape, null);
        AssertJUnit.assertEquals(1, game.getStack().size());

        final Game copy = new forge.ai.simulation.GameCopier(game).withStack(true).makeCopy();
        AssertJUnit.assertTrue(copy.getStack().peekAbility().isEscape());
        copy.getStack().resolveStack();
        final Card copiedCreature = copy.getPlayer(ai.getId()).getCreaturesInPlay().get(0);
        AssertJUnit.assertEquals(1, copiedCreature.getCounters(forge.game.card.CounterEnumType.P1P1));
        AssertJUnit.assertEquals(1, game.getStack().size());
        game.getStack().resolveStack();
        AssertJUnit.assertEquals(1, ai.getCreaturesInPlay().get(0).getCounters(forge.game.card.CounterEnumType.P1P1));
    }

    @Test
    public void copyEscapeWithAStackAffectingStaticAbility() {
        final Game game = initAndCreateGame();
        final Player ai = game.getPlayers().get(1);
        final Player opponent = game.getPlayers().get(0);
        addCards("Island", 3, ai);
        addCard("Radiant Scrollwielder", ai);
        addCardToZone("Sleep of the Dead", ai, ZoneType.Graveyard);
        for (int i = 0; i < 3; i++) {
            addCardToZone("Grizzly Bears", ai, ZoneType.Graveyard);
        }
        final Card target = addCard("Grizzly Bears", opponent);
        game.getPhaseHandler().devModeSet(PhaseType.MAIN1, ai);
        game.getAction().checkStateEffects(true);
        castAlternative(game, ai, "Sleep of the Dead", forge.game.spellability.SpellAbility::isEscape, target);
        final Card original = game.getStack().peekAbility().getHostCard();
        AssertJUnit.assertTrue(original.hasKeyword("Lifelink"));

        final Game copy = new forge.ai.simulation.GameCopier(game).withStack(true).makeCopy();
        AssertJUnit.assertEquals(1, copy.getStack().size());
        AssertJUnit.assertTrue(copy.getStack().peekAbility().isEscape());
        AssertJUnit.assertTrue(copy.getStack().peekAbility().getHostCard().hasKeyword("Lifelink"));
        AssertJUnit.assertTrue(original.hasKeyword("Lifelink"));
        copy.getStack().resolveStack();
        AssertJUnit.assertFalse(target.isTapped());
        AssertJUnit.assertEquals(1, game.getStack().size());
    }

    @Test
    public void copyResolvesHarmonizeCast() {
        final Game game = initAndCreateGame();
        final Player ai = game.getPlayers().get(1);
        addCards("Forest", 5, ai);
        final Card reducer = addCard("Craw Wurm", ai);
        addCardToZone("Roamer's Routine", ai, ZoneType.Graveyard);
        addCardToZone("Forest", ai, ZoneType.Library);
        game.getPhaseHandler().devModeSet(PhaseType.MAIN1, ai);
        game.getAction().checkStateEffects(true);
        castAlternative(game, ai, "Roamer's Routine", forge.game.spellability.SpellAbility::isHarmonize, null);
        AssertJUnit.assertTrue(reducer.isTapped());
        final var original = game.getStack().peekAbility();
        final int reduction = original.getOptionalKeywordAmount(original.getKeyword());

        final Game copy = new forge.ai.simulation.GameCopier(game).withStack(true).makeCopy();
        AssertJUnit.assertEquals(1, copy.getStack().size());
        final var spell = copy.getStack().peekAbility();
        AssertJUnit.assertTrue(spell.isHarmonize());
        AssertJUnit.assertNotNull(spell.getKeyword());
        AssertJUnit.assertEquals(reduction, spell.getOptionalKeywordAmount(spell.getKeyword()));
        copy.getStack().resolveStack();
        AssertJUnit.assertEquals(6, copy.getPlayer(ai.getId()).getLandsInPlay().size());
        AssertJUnit.assertTrue(copy.getPlayer(ai.getId()).getCardsIn(ZoneType.Exile).stream()
                .anyMatch(card -> card.getName().equals("Roamer's Routine")));
        AssertJUnit.assertEquals(1, game.getStack().size());
    }

    @Test
    public void copyResolvesDisturbCast() {
        final Game game = initAndCreateGame();
        final Player ai = game.getPlayers().get(1);
        addCards("Island", 2, ai);
        addCardToZone("Baithook Angler", ai, ZoneType.Graveyard);
        game.getPhaseHandler().devModeSet(PhaseType.MAIN1, ai);
        game.getAction().checkStateEffects(true);
        castAlternative(game, ai, "Baithook Angler", forge.game.spellability.SpellAbility::isDisturb, null);
        AssertJUnit.assertEquals(1, game.getStack().size());

        final Game copy = new forge.ai.simulation.GameCopier(game).withStack(true).makeCopy();
        AssertJUnit.assertEquals(1, copy.getStack().size());
        AssertJUnit.assertTrue(copy.getStack().peekAbility().isDisturb());
        copy.getStack().resolveStack();
        AssertJUnit.assertEquals("Hook-Haunt Drifter",
                copy.getPlayer(ai.getId()).getCreaturesInPlay().get(0).getName());
        AssertJUnit.assertEquals(1, game.getStack().size());
    }

    @Test
    public void copyResolvesOrdinarySpellPaidWithTokenMana() {
        final Game game = initAndCreateGame();
        final Player ai = game.getPlayers().get(1);
        final Card token = addToken("c_0_1_eldrazi_spawn_sac", ai);
        addCardToZone("Sol Ring", ai, ZoneType.Hand);
        game.getPhaseHandler().devModeSet(PhaseType.MAIN1, ai);
        game.getAction().checkStateEffects(true);
        castFromHand(game, ai, "Sol Ring", null);
        AssertJUnit.assertEquals(1, game.getStack().size());
        AssertJUnit.assertEquals(token.getId(), game.getStack().peekAbility().getPayingMana().get(0)
                .getSourceCard().getId());

        final Game copy = new forge.ai.simulation.GameCopier(game).withStack(true).makeCopy();
        AssertJUnit.assertEquals(1, copy.getStack().size());
        copy.getStack().resolveStack();
        AssertJUnit.assertTrue(copy.getPlayer(ai.getId()).getCardsIn(ZoneType.Battlefield).stream()
                .anyMatch(card -> card.getName().equals("Sol Ring")));
        AssertJUnit.assertEquals(1, game.getStack().size());
    }

    @org.testng.annotations.DataProvider
    public Object[][] exilePermissionCasts() {
        return new Object[][] {
                {"Reckless Impulse", "Rally at the Hornburg", false},
                {"Reckless Impulse", "Galvanic Blast", false},
                {"Clockwork Percussionist", "Lightning Bolt", false},
                {"Reckless Impulse", "Galvanic Blast", true}
        };
    }

    @Test(dataProvider = "exilePermissionCasts")
    public void copyResolvesNormalExilePermissionCast(final String source, final String spellName,
            final boolean unsupportedPermission) {
        final Game game = initAndCreateGame();
        final Player caster = game.getPlayers().get(1);
        final Player defender = game.getPlayers().get(0);
        addCards("Mountain", 5, caster);
        addCards("Swamp", 2, caster);
        addCards("Island", 2, defender);
        addCardToZone("Counterspell", defender, ZoneType.Hand);
        addCardToZone(spellName, caster, ZoneType.Library);
        addCardToZone("Forest", caster, ZoneType.Library);
        addCardToZone("Forest", caster, ZoneType.Library);
        game.getPhaseHandler().devModeSet(PhaseType.MAIN1, caster);
        if (source.equals("Reckless Impulse")) {
            addCardToZone(source, caster, ZoneType.Hand);
            game.getAction().checkStateEffects(true);
            castFromHand(game, caster, source, null);
            game.getStack().resolveStack();
        } else {
            addCard(source, caster);
            addCardToZone("Deadly Dispute", caster, ZoneType.Hand);
            game.getAction().checkStateEffects(true);
            castFromHand(game, caster, "Deadly Dispute", null);
            game.getAction().checkStateEffects(true);
            game.getStack().addAllTriggeredAbilitiesToStack();
            AssertJUnit.assertEquals(2, game.getStack().size());
            game.getStack().resolveStack();
            game.getStack().resolveStack();
        }
        game.getAction().checkStateEffects(true);
        final Card exiled = caster.getCardsIn(ZoneType.Exile).stream()
                .filter(card -> card.getName().equals(spellName)).findFirst().get();
        final var cast = forge.game.GameActionUtil.getMayPlaySpellOptions(
                exiled.getFirstSpellAbility(), exiled, caster, false).stream()
                .filter(ability -> ability.getMayPlay() != null).findFirst().get();
        cast.setActivatingPlayer(caster);
        if (cast.usesTargeting()) {
            cast.getTargets().add(defender);
        }
        ((PlayerControllerAi) caster.getController()).playChosenSpellAbility(cast);
        AssertJUnit.assertEquals(1, game.getStack().size());
        final var announced = game.getStack().peekAbility();
        if (unsupportedPermission) {
            announced.getMayPlay().getMapParams().put("ReplaceGraveyard", "Exile");
        }
        final Game copy = new forge.ai.simulation.GameCopier(game).withStack(true).makeCopy();
        if (unsupportedPermission) {
            AssertJUnit.assertEquals("complex permissions retain the old path", 0, copy.getStack().size());
            return;
        }
        AssertJUnit.assertEquals(1, copy.getStack().size());
        AssertJUnit.assertEquals(ZoneType.Exile, copy.getStack().peekAbility().getHostCard().getCastFrom().getZoneType());
        copy.getStack().resolveStack();
        if (spellName.equals("Rally at the Hornburg")) {
            AssertJUnit.assertEquals(2, copy.getPlayer(caster.getId()).getCreaturesInPlay().size());
        } else {
            AssertJUnit.assertEquals(spellName.equals("Galvanic Blast") ? 18 : 17,
                    copy.getPlayer(defender.getId()).getLife());
        }
        AssertJUnit.assertEquals(20, defender.getLife());
        AssertJUnit.assertEquals(1, game.getStack().size());

        final var counter = defender.getCardsIn(ZoneType.Hand).stream()
                .filter(card -> card.getName().equals("Counterspell")).findFirst().get().getFirstSpellAbility();
        counter.setActivatingPlayer(defender);
        counter.getTargets().add(announced);
        final GameSimulator response = new GameSimulator(game, defender, true);
        AssertJUnit.assertTrue(response.applySpellAbility(counter, false));
        final Game responseGame = response.getSimulatedGameState();
        AssertJUnit.assertEquals(2, responseGame.getStack().size());
        responseGame.getStack().resolveStack();
        AssertJUnit.assertEquals(0, responseGame.getStack().size());
        AssertJUnit.assertEquals(20, responseGame.getPlayer(defender.getId()).getLife());
        AssertJUnit.assertTrue(responseGame.getPlayer(caster.getId()).getCardsIn(ZoneType.Graveyard).stream()
                .anyMatch(card -> card.getName().equals(spellName)));
        AssertJUnit.assertEquals(1, game.getStack().size());
    }

    private static void castAlternative(final Game game, final Player p, final String name,
            final java.util.function.Predicate<forge.game.spellability.SpellAbility> alternative, final Card target) {
        final PlayerControllerAi controller = (PlayerControllerAi) p.getController();
        for (final var sa : ComputerUtilAbility.getSpellAbilities(ComputerUtilAbility.getAvailableCards(game, p), p)) {
            if (sa.isSpell() && sa.getHostCard().getName().equals(name) && alternative.test(sa)) {
                sa.setActivatingPlayer(p);
                if (target != null) {
                    sa.resetTargets();
                    sa.getTargets().add(target);
                }
                controller.playChosenSpellAbility(sa);
                return;
            }
        }
        throw new IllegalStateException("Cannot cast " + name + " with the requested alternative");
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
