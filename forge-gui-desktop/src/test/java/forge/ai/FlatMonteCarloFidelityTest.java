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
        final var copiedAngel = copy.getStack().peekAbility().getTargets().getFirstTargetedSpell();
        AssertJUnit.assertEquals(angel.getHostCard().getCastSA() == angel,
                copiedAngel.getHostCard().getCastSA() == copiedAngel);
        AssertJUnit.assertNotSame(angel.getHostCard().getCastSA(), copiedAngel.getHostCard().getCastSA());
        AssertJUnit.assertSame(copy, copiedAngel.getHostCard().getCastSA().getHostCard().getGame());
        AssertJUnit.assertEquals(ai.getSpellsCastThisTurn(), copy.getPlayer(ai.getId()).getSpellsCastThisTurn());
        AssertJUnit.assertEquals(opp.getSpellsCastThisTurn(), copy.getPlayer(opp.getId()).getSpellsCastThisTurn());
        copy.getStack().resolveStack();
        AssertJUnit.assertTrue(copy.getStack().isEmpty());
        AssertJUnit.assertEquals(0, copy.getPlayer(opp.getId()).getCreaturesInPlay().size());
        AssertJUnit.assertEquals("resolving the copy leaves the original intact", 2, game.getStack().size());
    }

    @Test
    public void copyKeepsResolvedCounterspellTargetInCastHistory() {
        final Game game = initAndCreateGame();
        final Player ai = game.getPlayers().get(1);
        final Player opp = game.getPlayers().get(0);
        addCards("Island", 2, ai);
        addCards("Plains", 5, opp);
        addCardToZone("Counterspell", ai, ZoneType.Hand);
        addCardToZone("Serra Angel", opp, ZoneType.Hand);
        game.getPhaseHandler().devModeSet(PhaseType.MAIN1, opp);
        game.getAction().checkStateEffects(true);
        castFromHand(game, opp, "Serra Angel", null);
        final var angel = game.getStack().peekAbility();
        castFromHand(game, ai, "Counterspell", angel);
        game.getStack().resolveStack();
        AssertJUnit.assertTrue(game.getStack().isEmpty());

        final Game copy = new forge.ai.simulation.GameCopier(game).withStack(true).makeCopy();
        final var history = copy.getStack().getSpellsCastThisTurn();
        final var originalHistory = game.getStack().getSpellsCastThisTurn();
        AssertJUnit.assertEquals(2, history.size());
        AssertJUnit.assertEquals(originalHistory.get(0) == originalHistory.get(1).getTargets().getFirstTargetedSpell(),
                history.get(0) == history.get(1).getTargets().getFirstTargetedSpell());
        AssertJUnit.assertEquals("Serra Angel",
                history.get(1).getTargets().getFirstTargetedSpell().getHostCard().getName());
        AssertJUnit.assertSame(copy, history.get(0).getHostCard().getGame());
        AssertJUnit.assertSame(copy, history.get(1).getTargets().getFirstTargetedSpell().getHostCard().getGame());
        AssertJUnit.assertNotSame(angel, history.get(0));
    }

    @Test
    public void copyKeepsVanishedTokenTargetInCastHistory() {
        final Game game = initAndCreateGame();
        final Player ai = game.getPlayers().get(1);
        final Card token = addToken("c_0_1_eldrazi_spawn_sac", game.getPlayers().get(0));
        addCards("Plains", 1, ai);
        final Card swords = addCardToZone("Swords to Plowshares", ai, ZoneType.Hand);
        game.getPhaseHandler().devModeSet(PhaseType.MAIN1, ai);
        game.getAction().checkStateEffects(true);
        final var cast = swords.getFirstSpellAbility();
        cast.setActivatingPlayer(ai);
        cast.getTargets().add(token);
        ((PlayerControllerAi) ai.getController()).playChosenSpellAbility(cast);
        game.getStack().resolveStack();
        game.getAction().checkStateEffects(true);
        AssertJUnit.assertNull(game.findById(token.getId()));

        final Game copy = new forge.ai.simulation.GameCopier(game).withStack(true).makeCopy();
        final Card target = copy.getStack().getSpellsCastThisTurn().get(0).getTargets().getTargetCards().get(0);
        AssertJUnit.assertTrue(target.isToken());
        AssertJUnit.assertSame(copy, target.getGame());
        AssertJUnit.assertNotSame(token, target);
    }

    @Test
    public void copyKeepsAnEscapeCastOnTheStack() {
        final Game game = initAndCreateGame();
        final Player ai = game.getPlayers().get(1);
        addCards("Island", 3, ai);
        addCardToZone("Sleep of the Dead", ai, ZoneType.Graveyard);
        for (int i = 0; i < 3; i++) {
            addCardToZone("Grizzly Bears", ai, ZoneType.Graveyard);
        }
        final Card blocker = addCard("Grizzly Bears", game.getPlayers().get(0));
        game.getPhaseHandler().devModeSet(PhaseType.MAIN1, ai);
        game.getAction().checkStateEffects(true);
        castAlternative(game, ai, "Sleep of the Dead", forge.game.spellability.SpellAbility::isEscape, blocker);
        AssertJUnit.assertTrue("the escape cast is on the stack", game.getStack().peekAbility().isEscape());
        for (Card island : ai.getLandsInPlay()) {
            final forge.card.CardType snow = new forge.card.CardType(island.getType());
            snow.add("Snow");
            island.setType(snow);
        }

        final Game copy = new forge.ai.simulation.GameCopier(game).withStack(true).makeCopy();
        AssertJUnit.assertEquals("the escaped spell is in the copy", 1, copy.getStack().size());
        AssertJUnit.assertTrue("the copy is still an escape cast", copy.getStack().peekAbility().isEscape());
        AssertJUnit.assertTrue(copy.getStack().peekAbility().usesTargeting());
        final Card historicalEscape = copy.getStack().getSpellsCastThisTurn().get(0).getHostCard();
        AssertJUnit.assertEquals(3, historicalEscape.getExiledCards().size());
        for (final Card card : historicalEscape.getExiledCards()) {
            AssertJUnit.assertSame(copy, card.getGame());
        }
        final java.util.List<forge.game.mana.Mana> originalMana = game.getStack().peekAbility().getPayingMana();
        final java.util.List<forge.game.mana.Mana> copiedMana = copy.getStack().peekAbility().getPayingMana();
        AssertJUnit.assertEquals(3, copiedMana.size());
        for (int i = 0; i < copiedMana.size(); i++) {
            final forge.game.mana.Mana mana = copiedMana.get(i);
            AssertJUnit.assertEquals(originalMana.get(i).getColor(), mana.getColor());
            AssertJUnit.assertSame(copy, mana.getPlayer().getGame());
            AssertJUnit.assertSame(copy, mana.getSourceCard().getGame());
            AssertJUnit.assertSame(copy, mana.getManaAbility().getSourceSA().getHostCard().getGame());
            AssertJUnit.assertNotSame(originalMana.get(i).getSourceCard(), mana.getSourceCard());
            AssertJUnit.assertFalse("payment uses the pre-change non-snow source", mana.isSnow());
        }
        AssertJUnit.assertEquals(3, copy.getPlayer(ai.getId()).getCardsIn(ZoneType.Exile).size());
        copy.getStack().resolveStack();
        AssertJUnit.assertTrue(copy.getPlayer(blocker.getOwner().getId()).getCreaturesInPlay().get(0).isTapped());
        AssertJUnit.assertFalse(blocker.isTapped());
        AssertJUnit.assertEquals(1, game.getStack().size());
    }

    @Test
    public void copyKeepsAFlashbackCastOnTheStack() {
        final Game game = initAndCreateGame();
        final Player ai = game.getPlayers().get(1);
        addCards("Island", 3, ai);
        addCardToZone("Think Twice", ai, ZoneType.Graveyard);
        addCardToZone("Forest", ai, ZoneType.Library);
        addCardToZone("Island", ai, ZoneType.Library);
        game.getPhaseHandler().devModeSet(PhaseType.MAIN1, ai);
        game.getAction().checkStateEffects(true);
        castAlternative(game, ai, "Think Twice", forge.game.spellability.SpellAbility::isFlashback, null);
        AssertJUnit.assertTrue("the flashback cast is on the stack", game.getStack().peekAbility().isFlashback());

        final Game copy = new forge.ai.simulation.GameCopier(game).withStack(true).makeCopy();
        AssertJUnit.assertEquals("the flashback spell is in the copy", 1, copy.getStack().size());
        AssertJUnit.assertTrue("the copy is still a flashback cast", copy.getStack().peekAbility().isFlashback());
        copy.getStack().resolveStack();
        AssertJUnit.assertEquals(1, copy.getPlayer(ai.getId()).getCardsIn(ZoneType.Hand).size());
        AssertJUnit.assertTrue(copy.getPlayer(ai.getId()).getCardsIn(ZoneType.Exile).stream()
                .anyMatch(card -> card.getName().equals("Think Twice")));
        AssertJUnit.assertEquals(0, ai.getCardsIn(ZoneType.Hand).size());
        AssertJUnit.assertEquals(1, game.getStack().size());
    }

    @Test
    public void copyingAnnouncedXDoesNotRecastTheSpell() {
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
        addCard("Firebrand Archer", ai);
        game.getAction().checkStateEffects(true);

        final Game copy = new forge.ai.simulation.GameCopier(game).withStack(true).makeCopy();
        AssertJUnit.assertEquals(1, copy.getStack().size());
        AssertJUnit.assertEquals(0, copy.getTriggerHandler().getWaitingTriggerCount());
        AssertJUnit.assertEquals(ai.getSpellsCastThisTurn(), copy.getPlayer(ai.getId()).getSpellsCastThisTurn());
        AssertJUnit.assertEquals(game.getStack().getMaxDistinctSources(), copy.getStack().getMaxDistinctSources());
        copy.getStack().resolveStack();
        AssertJUnit.assertEquals("only the announced Fireball deals damage", 15, copy.getPlayer(opp.getId()).getLife());
        AssertJUnit.assertEquals(20, opp.getLife());
    }

    @Test
    public void copyResolvesAKickedSpellWithItsAdditionalCost() {
        final Game game = initAndCreateGame();
        final Player ai = game.getPlayers().get(1);
        final Player opp = game.getPlayers().get(0);
        final Card lightning = addCardToZone("Burst Lightning", ai, ZoneType.Hand);
        final forge.game.spellability.SpellAbility base = lightning.getFirstSpellAbility();
        base.setActivatingPlayer(ai);
        final forge.game.spellability.SpellAbility cast = forge.game.GameActionUtil.addOptionalCosts(
                base, forge.game.GameActionUtil.getOptionalCostValues(base));
        cast.setHostCard(game.getAction().moveToStack(lightning, cast));
        cast.getTargets().add(opp);
        game.getStack().add(cast);

        final Game copy = new forge.ai.simulation.GameCopier(game).withStack(true).makeCopy();
        copy.getStack().resolveStack();
        AssertJUnit.assertEquals(16, copy.getPlayer(opp.getId()).getLife());
        AssertJUnit.assertEquals(20, opp.getLife());
        game.getStack().resolveStack();
        AssertJUnit.assertEquals(16, opp.getLife());
    }

    @Test
    public void copiedKickedPermanentKeepsItsEnterTrigger() {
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
        cast.setHostCard(game.getAction().moveToStack(woodreaders, cast));
        game.getStack().add(cast);

        final Game copy = new forge.ai.simulation.GameCopier(game).withStack(true).makeCopy();
        copy.getStack().resolveStack();
        copy.getAction().checkStateEffects(true);
        copy.getStack().addAllTriggeredAbilitiesToStack();
        AssertJUnit.assertEquals(1, copy.getStack().size());
        copy.getStack().resolveStack();
        AssertJUnit.assertEquals(2, copy.getPlayer(ai.getId()).getCardsIn(ZoneType.Hand).size());
        AssertJUnit.assertEquals(0, ai.getCardsIn(ZoneType.Hand).size());
    }

    @Test
    public void copyResolvesTheAnnouncedModeWithDividedTargets() {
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

        final Game copy = new forge.ai.simulation.GameCopier(game).withStack(true).makeCopy();
        final forge.game.spellability.SpellAbility snapshot = copy.getStack().peekAbility();
        AssertJUnit.assertNotNull("the announced mode survives", snapshot.getSubAbility());
        AssertJUnit.assertSame(snapshot, snapshot.getSubAbility().getParent());
        copy.getStack().resolveStack();
        AssertJUnit.assertEquals(2, copy.getPlayer(ai.getId()).getCreaturesInPlay().size());
        AssertJUnit.assertTrue(copy.getPlayer(ai.getId()).getCreaturesInPlay().stream()
                .allMatch(card -> card.getCounters(forge.game.card.CounterEnumType.P1P1) == 1));
        AssertJUnit.assertEquals(0, first.getCounters(forge.game.card.CounterEnumType.P1P1));
        AssertJUnit.assertEquals(0, second.getCounters(forge.game.card.CounterEnumType.P1P1));
    }

    @Test
    public void copyRejectsAnUnsupportedStackAbilityInsteadOfDroppingIt() {
        final Game game = initAndCreateGame();
        final Player ai = game.getPlayers().get(1);
        final Card source = addCard("Prodigal Sorcerer", ai);
        final forge.game.spellability.SpellAbility ability = source.getSpellAbilities().stream()
                .filter(forge.game.spellability.SpellAbility::isActivatedAbility).findFirst().get();
        ability.setActivatingPlayer(ai);
        ability.getTargets().add(game.getPlayers().get(0));
        game.getStack().add(ability);

        try {
            new forge.ai.simulation.GameCopier(game).withStack(true).makeCopy();
            AssertJUnit.fail("an unsupported stack entry must not be silently omitted");
        } catch (IllegalStateException expected) {
            AssertJUnit.assertTrue(expected.getMessage().contains("Cannot snapshot non-spell stack entry"));
        }
    }

    @Test
    public void copyKeepsTokenPaymentHistoryInsteadOfUsingTheLiveSource() {
        final Game game = initAndCreateGame();
        final Player ai = game.getPlayers().get(1);
        final Card source = addCard("Llanowar Elves", ai);
        source.setGamePieceType(forge.card.GamePieceType.TOKEN);
        source.setSickness(false);
        addCardToZone("Llanowar Elves", ai, ZoneType.Hand);
        game.getPhaseHandler().devModeSet(PhaseType.MAIN1, ai);
        game.getAction().checkStateEffects(true);
        castFromHand(game, ai, "Llanowar Elves", null);
        AssertJUnit.assertEquals(1, game.getStack().size());
        AssertJUnit.assertTrue(game.getStack().peekAbility().getPayingMana().get(0).getSourceCard().isToken());

        final Game copy = new forge.ai.simulation.GameCopier(game).withStack(true).makeCopy();
        final Card copiedSource = copy.getStack().peekAbility().getPayingMana().get(0).getSourceCard();
        AssertJUnit.assertTrue(copiedSource.isToken());
        AssertJUnit.assertSame(copy, copiedSource.getGame());
        AssertJUnit.assertNotSame(source, copiedSource);
        AssertJUnit.assertEquals(1, game.getStack().size());
        AssertJUnit.assertTrue(source.isTapped());
    }

    @Test
    public void copyKeepsFloatingManaIsolated() {
        final Game game = initAndCreateGame();
        final Player ai = game.getPlayers().get(1);
        final Card source = addCard("Island", ai);
        game.getAction().checkStateEffects(true);
        final var manaAbility = source.getManaAbilities().get(0);
        manaAbility.setActivatingPlayer(ai);
        final var mana = new forge.game.mana.Mana((byte) forge.card.MagicColor.BLUE, source,
                manaAbility.getManaPart(), ai);
        ai.getManaPool().addManaNoEvent(mana);

        final Game copy = new forge.ai.simulation.GameCopier(game).withStack(true).makeCopy();
        final var copiedMana = copy.getPlayer(ai.getId()).getManaPool().iterator().next();
        AssertJUnit.assertNotSame(mana, copiedMana);
        AssertJUnit.assertSame(copy, copiedMana.getPlayer().getGame());
        AssertJUnit.assertSame(copy, copiedMana.getSourceCard().getGame());
        AssertJUnit.assertSame(copy, copiedMana.getManaAbility().getSourceSA().getHostCard().getGame());
        copy.getPlayer(ai.getId()).getManaPool().resetPool();
        AssertJUnit.assertTrue(ai.getManaPool().iterator().hasNext());
    }

    @Test
    public void copyKeepsActivatedHistoryForALiveClone() {
        final Game game = initAndCreateGame();
        final Player ai = game.getPlayers().get(1);
        final Card original = addCard("Llanowar Elves", ai);
        final Card clone = addCard("Grizzly Bears", ai);
        final var cause = clone.getFirstSpellAbility();
        cause.setActivatingPlayer(ai);
        clone.addCloneState(forge.game.card.CardFactory.getCloneStates(original, clone, cause),
                game.getNextTimestamp());
        AssertJUnit.assertTrue(clone.isCloned());
        final var manaAbility = clone.getManaAbilities().get(0);
        manaAbility.setActivatingPlayer(ai);
        game.getStack().getAbilityActivatedThisTurn().add(manaAbility);

        final Game copy = new forge.ai.simulation.GameCopier(game).withStack(true).makeCopy();
        final var copiedAbility = copy.getStack().getAbilityActivatedThisTurn().get(0);
        final Card copiedClone = copy.getPlayer(ai.getId()).getCreaturesInPlay().stream()
                .filter(card -> card.getId() == clone.getId()).findFirst().get();
        AssertJUnit.assertSame(copiedClone, copiedAbility.getHostCard());
        AssertJUnit.assertTrue(copiedClone.isCloned());
    }

    @Test
    public void copyKeepsHistoricalCloneStatesIsolated() {
        final Game game = initAndCreateGame();
        final Player ai = game.getPlayers().get(1);
        final Card original = addCard("Llanowar Elves", ai);
        final Card clone = addCard("Grizzly Bears", ai);
        final var cause = clone.getFirstSpellAbility();
        cause.setActivatingPlayer(ai);
        clone.addCloneState(forge.game.card.CardFactory.getCloneStates(original, clone, cause),
                game.getNextTimestamp());
        final Card second = addCard("Voldaren Epicure", ai);
        final long secondTimestamp = game.getNextTimestamp();
        clone.addCloneState(forge.game.card.CardFactory.getCloneStates(second, clone, cause), secondTimestamp);
        final var secondTrigger = clone.getCurrentState().getTriggers().get(0);
        final Card third = addCard("Drossforge Bridge", ai);
        final long thirdTimestamp = game.getNextTimestamp();
        clone.addCloneState(forge.game.card.CardFactory.getCloneStates(third, clone, secondTrigger), thirdTimestamp);
        final var thirdReplacement = clone.getCurrentState().getReplacementEffects().get(0);
        final long fourthTimestamp = game.getNextTimestamp();
        clone.addCloneState(forge.game.card.CardFactory.getCloneStates(original, clone, thirdReplacement), fourthTimestamp);
        final Card lightning = addCardToZone("Lightning Bolt", ai, ZoneType.Hand);
        final var cast = lightning.getFirstSpellAbility();
        cast.setActivatingPlayer(ai);
        cast.getTargets().add(game.getPlayers().get(0));
        cast.setHostCard(game.getAction().moveToStack(lightning, cast));
        game.getStack().add(cast);
        cast.setLastStateBattlefield(new forge.game.card.CardCollection(clone));

        final Game copy = new forge.ai.simulation.GameCopier(game).withStack(true).makeCopy();
        final Card historical = copy.getStack().peekAbility().getLastStateBattlefield().get(0);
        AssertJUnit.assertTrue(historical.isCloned());
        AssertJUnit.assertEquals("Llanowar Elves", historical.getName());
        AssertJUnit.assertEquals(4, historical.getCloneStates().size());
        final var cloneState = historical.getCloneStates().values().iterator().next();
        AssertJUnit.assertSame(copy, cloneState.getOrigin().getGame());
        AssertJUnit.assertSame(copy, cloneState.getSource().getHostCard().getGame());
        AssertJUnit.assertSame(cloneState.getSource(), historical.getCloneStates().get(secondTimestamp).getSource());
        final var copiedFourthCause = historical.getCloneStates().get(fourthTimestamp).getSource();
        historical.removeCloneState(fourthTimestamp);
        AssertJUnit.assertEquals("Drossforge Bridge", historical.getName());
        AssertJUnit.assertSame(historical.getCurrentState().getReplacementEffects().get(0), copiedFourthCause);
        final var copiedThirdCause = historical.getCloneStates().get(thirdTimestamp).getSource();
        historical.removeCloneState(thirdTimestamp);
        AssertJUnit.assertEquals("Voldaren Epicure", historical.getName());
        final var copiedTrigger = historical.getCurrentState().getTriggers().get(0);
        final var originalTrigger = clone.getCloneStates().get(secondTimestamp)
                .get(forge.card.CardStateName.Original).getTriggers().get(0);
        AssertJUnit.assertSame(historical, copiedTrigger.getHostCard());
        AssertJUnit.assertSame(copiedTrigger, copiedThirdCause);
        copiedTrigger.getTriggerRemembered().add("snapshot");
        AssertJUnit.assertFalse(originalTrigger.getTriggerRemembered().contains("snapshot"));
        historical.removeCloneState(secondTimestamp);
        AssertJUnit.assertEquals("Llanowar Elves", historical.getName());
        historical.removeCloneStates();
        AssertJUnit.assertEquals("Grizzly Bears", historical.getName());
        AssertJUnit.assertTrue(clone.isCloned());
        AssertJUnit.assertEquals("Llanowar Elves", clone.getName());
    }

    @Test
    public void copyKeepsFloatingManaFromATrigger() {
        final Game game = initAndCreateGame();
        final Player ai = game.getPlayers().get(1);
        addCards("Forest", 2, ai);
        addCardToZone("Burning-Tree Emissary", ai, ZoneType.Hand);
        game.getPhaseHandler().devModeSet(PhaseType.MAIN1, ai);
        game.getAction().checkStateEffects(true);
        castFromHand(game, ai, "Burning-Tree Emissary", null);
        game.getStack().resolveStack();
        game.getAction().checkStateEffects(true);
        game.getStack().addAllTriggeredAbilitiesToStack();
        game.getStack().resolveStack();
        final var mana = ai.getManaPool().iterator().next();
        AssertJUnit.assertNotNull(mana.getManaAbility().getSourceSA().getTrigger());

        final Game copy = new forge.ai.simulation.GameCopier(game).withStack(true).makeCopy();
        final var copiedMana = copy.getPlayer(ai.getId()).getManaPool().iterator().next();
        AssertJUnit.assertSame(copy, copiedMana.getManaAbility().getSourceSA().getTrigger().getHostCard().getGame());
        AssertJUnit.assertNotSame(mana.getManaAbility().getSourceSA().getTrigger(),
                copiedMana.getManaAbility().getSourceSA().getTrigger());
    }

    @Test
    public void copyKeepsSacrificedTokenManaSource() {
        final Game game = initAndCreateGame();
        final Player ai = game.getPlayers().get(1);
        final Card spawn = addToken("c_0_1_eldrazi_spawn_sac", ai);
        addCardToZone("Sol Ring", ai, ZoneType.Hand);
        game.getPhaseHandler().devModeSet(PhaseType.MAIN1, ai);
        game.getAction().checkStateEffects(true);
        castFromHand(game, ai, "Sol Ring", null);
        AssertJUnit.assertEquals(1, game.getStack().size());
        final forge.game.mana.Mana original = game.getStack().peekAbility().getPayingMana().get(0);
        AssertJUnit.assertTrue(original.getSourceCard().isToken());
        AssertJUnit.assertEquals(spawn.getId(), original.getSourceCard().getId());

        final Game copy = new forge.ai.simulation.GameCopier(game).withStack(true).makeCopy();
        final forge.game.mana.Mana paid = copy.getStack().peekAbility().getPayingMana().get(0);
        AssertJUnit.assertNotSame(original.getSourceCard(), paid.getSourceCard());
        AssertJUnit.assertSame(copy, paid.getSourceCard().getGame());
        AssertJUnit.assertNotSame(original.getSourceCard().getDamageHistory(), paid.getSourceCard().getDamageHistory());
        AssertJUnit.assertSame(copy.getPlayer(ai.getId()), paid.getPlayer());
        AssertJUnit.assertEquals("Eldrazi Spawn Token", paid.getSourceCard().getName());
        copy.getStack().resolveStack();
        AssertJUnit.assertEquals(1, game.getStack().size());
        AssertJUnit.assertTrue(copy.getPlayer(ai.getId()).getCardsIn(ZoneType.Battlefield).stream()
                .anyMatch(card -> card.getName().equals("Sol Ring")));
    }

    @Test
    public void copyKeepsSacrificedTreasureManaSource() {
        final Game game = initAndCreateGame();
        final Player ai = game.getPlayers().get(1);
        final Card treasure = addToken("c_a_treasure_sac", ai);
        addCardToZone("Llanowar Elves", ai, ZoneType.Hand);
        game.getPhaseHandler().devModeSet(PhaseType.MAIN1, ai);
        game.getAction().checkStateEffects(true);
        castFromHand(game, ai, "Llanowar Elves", null);
        final forge.game.mana.Mana original = game.getStack().peekAbility().getPayingMana().get(0);
        AssertJUnit.assertEquals(treasure.getId(), original.getSourceCard().getId());

        final Game copy = new forge.ai.simulation.GameCopier(game).withStack(true).makeCopy();
        final forge.game.mana.Mana paid = copy.getStack().peekAbility().getPayingMana().get(0);
        AssertJUnit.assertEquals(original.getColor(), paid.getColor());
        AssertJUnit.assertSame(copy, paid.getSourceCard().getGame());
        AssertJUnit.assertEquals("Treasure Token", paid.getSourceCard().getName());
        copy.getStack().resolveStack();
        AssertJUnit.assertEquals(1, copy.getPlayer(ai.getId()).getCreaturesInPlay().size());
        AssertJUnit.assertEquals(1, game.getStack().size());
    }

    @Test
    public void copyKeepsSacrificedTokenPower() {
        final Game game = initAndCreateGame();
        final Player ai = game.getPlayers().get(1);
        final Player opp = game.getPlayers().get(0);
        addCards("Mountain", 2, ai);
        final Card plant = addToken("g_1_1_plant", ai);
        plant.setCounters(forge.game.card.CounterEnumType.P1P1, 3);
        final Card fling = addCardToZone("Fling", ai, ZoneType.Hand);
        game.getPhaseHandler().devModeSet(PhaseType.MAIN1, ai);
        game.getAction().checkStateEffects(true);
        final forge.game.spellability.SpellAbility cast = fling.getFirstSpellAbility();
        cast.setActivatingPlayer(ai);
        cast.getTargets().add(opp);
        ((PlayerControllerAi) ai.getController()).playChosenSpellAbility(cast);
        AssertJUnit.assertEquals(1, game.getStack().size());
        final Card sacrificed = cast.getPaidList("Sacrificed", true).get(0);
        AssertJUnit.assertTrue(sacrificed.isToken());
        AssertJUnit.assertEquals(4, sacrificed.getNetPower());

        final Game copy = new forge.ai.simulation.GameCopier(game).withStack(true).makeCopy();
        final Card paid = copy.getStack().peekAbility().getPaidList("Sacrificed", true).get(0);
        AssertJUnit.assertSame(copy, paid.getGame());
        AssertJUnit.assertNotSame(sacrificed, paid);
        AssertJUnit.assertNotSame(sacrificed.getDamageHistory(), paid.getDamageHistory());
        AssertJUnit.assertEquals(4, paid.getNetPower());
        copy.getStack().resolveStack();
        AssertJUnit.assertEquals(16, copy.getPlayer(opp.getId()).getLife());
        AssertJUnit.assertEquals(20, opp.getLife());
        game.getStack().resolveStack();
        AssertJUnit.assertEquals(16, opp.getLife());
    }

    @Test
    public void copyKeepsSacrificedArtifactCastHistory() {
        final Game game = initAndCreateGame();
        final Player ai = game.getPlayers().get(1);
        addCards("Swamp", 2, ai);
        addCardToZone("Ichor Wellspring", ai, ZoneType.Hand);
        for (int i = 0; i < 4; i++) {
            addCardToZone("Forest", ai, ZoneType.Library);
        }
        game.getPhaseHandler().devModeSet(PhaseType.MAIN1, ai);
        game.getAction().checkStateEffects(true);
        castFromHand(game, ai, "Ichor Wellspring", null);
        game.getStack().resolveStack();
        game.getAction().checkStateEffects(true);
        game.getStack().addAllTriggeredAbilitiesToStack();
        game.getStack().resolveStack();
        final Card wellspring = ai.getCardsIn(ZoneType.Battlefield).stream()
                .filter(card -> card.getName().equals("Ichor Wellspring")).findFirst().get();
        AssertJUnit.assertNotNull(wellspring.getCastSA());
        wellspring.setPromisedGift(game.getPlayers().get(0));
        wellspring.getGoadMap().put(1L, game.getPlayers().get(0));
        ai.getLandsInPlay().forEach(card -> card.setTapped(false));
        addCardToZone("Deadly Dispute", ai, ZoneType.Hand);
        castFromHand(game, ai, "Deadly Dispute", null);
        AssertJUnit.assertEquals("Deadly Dispute", game.getStack().peekAbility().getHostCard().getName());
        final Card sacrificed = game.getStack().peekAbility().getPaidList("Sacrificed", true).get(0);
        AssertJUnit.assertEquals("Ichor Wellspring", sacrificed.getName());
        AssertJUnit.assertNotNull(sacrificed.getCastSA());
        AssertJUnit.assertFalse(sacrificed.getAbilityActivatedThisTurn().isEmpty());
        AssertJUnit.assertFalse(game.getStack().getAbilityActivatedThisTurn().isEmpty());
        final var originalActivators = sacrificed.getAbilityActivatedThisTurn().cellSet().iterator().next().getValue();
        originalActivators.add(ai, 2);
        final Card earlierVersion = forge.game.card.CardCopyService.getLKICopy(sacrificed);
        earlierVersion.setBasePower(9);
        sacrificed.getCurrentState().getTriggers().get(0).getTriggerRemembered().add(earlierVersion);

        final Game copy = new forge.ai.simulation.GameCopier(game).withStack(true).makeCopy();
        AssertJUnit.assertEquals(game.getStack().getSpellsCastThisTurn().stream()
                        .map(ability -> ability.getHostCard().getName()).toList(),
                copy.getStack().getSpellsCastThisTurn().stream()
                        .map(ability -> ability.getHostCard().getName()).toList());
        for (final var ability : copy.getStack().getSpellsCastThisTurn()) {
            AssertJUnit.assertSame(copy, ability.getHostCard().getGame());
        }
        AssertJUnit.assertEquals(game.getStack().getAbilityActivatedThisTurn().stream()
                        .map(ability -> ability.getHostCard().getName()).toList(),
                copy.getStack().getAbilityActivatedThisTurn().stream()
                        .map(ability -> ability.getHostCard().getName()).toList());
        for (final var ability : copy.getStack().getAbilityActivatedThisTurn()) {
            AssertJUnit.assertSame(copy, ability.getHostCard().getGame());
        }
        final Card paid = copy.getStack().peekAbility().getPaidList("Sacrificed", true).get(0);
        AssertJUnit.assertSame(copy, paid.getGame());
        AssertJUnit.assertNotSame(sacrificed, paid);
        AssertJUnit.assertNotSame(sacrificed.getDamageHistory(), paid.getDamageHistory());
        AssertJUnit.assertNotSame(sacrificed.getPerpetual(), paid.getPerpetual());
        AssertJUnit.assertSame(copy, paid.getPromisedGift().getGame());
        AssertJUnit.assertSame(copy, paid.getGoadMap().get(1L).getGame());
        AssertJUnit.assertSame(copy, paid.getCastFrom().getPlayer().getGame());
        AssertJUnit.assertEquals(sacrificed.getAbilityActivatedThisTurn().size(),
                paid.getAbilityActivatedThisTurn().size());
        for (final var cell : paid.getAbilityActivatedThisTurn().cellSet()) {
            AssertJUnit.assertSame(copy, cell.getRowKey().getHostCard().getGame());
            for (Player player : cell.getValue()) {
                if (player != null) {
                    AssertJUnit.assertSame(copy, player.getGame());
                }
            }
        }
        final var copiedCell = paid.getAbilityActivatedThisTurn().cellSet().iterator().next();
        AssertJUnit.assertEquals(2, copiedCell.getValue().count(copy.getPlayer(ai.getId())));
        AssertJUnit.assertEquals(copiedCell.getValue(), paid.getAbilityActivatedThisTurn().getActivators(copiedCell.getRowKey()));
        copiedCell.getValue().clear();
        AssertJUnit.assertEquals(2, originalActivators.count(ai));
        AssertJUnit.assertNotNull(paid.getCastSA());
        AssertJUnit.assertSame(copy, paid.getCastSA().getHostCard().getGame());
        AssertJUnit.assertSame(copy, paid.getCastSA().getActivatingPlayer().getGame());
        AssertJUnit.assertSame(copy, paid.getCastSA().getCardState().getCard().getGame());
        final forge.game.trigger.Trigger originalTrigger = sacrificed.getCurrentState().getTriggers().get(0);
        final forge.game.trigger.Trigger copiedTrigger = paid.getCurrentState().getTriggers().get(0);
        AssertJUnit.assertSame(copy, copiedTrigger.getCardState().getCard().getGame());
        AssertJUnit.assertNotSame(originalTrigger.getTriggerRemembered(), copiedTrigger.getTriggerRemembered());
        final Card rememberedVersion = (Card) copiedTrigger.getTriggerRemembered().get(0);
        AssertJUnit.assertNotSame(paid, rememberedVersion);
        AssertJUnit.assertEquals(9, rememberedVersion.getCurrentPower());
        copiedTrigger.getTriggerRemembered().add("snapshot");
        AssertJUnit.assertFalse(originalTrigger.getTriggerRemembered().contains("snapshot"));
        copy.getStack().resolveStack();
        AssertJUnit.assertEquals(1, game.getStack().size());
    }

    @Test
    public void copyKeepsHistoricalTriggerEventObjects() {
        final Game game = initAndCreateGame();
        final Player ai = game.getPlayers().get(1);
        addCards("Swamp", 2, ai);
        addCardToZone("Ichor Wellspring", ai, ZoneType.Hand);
        addCardToZone("Forest", ai, ZoneType.Library);
        game.getPhaseHandler().devModeSet(PhaseType.MAIN1, ai);
        game.getAction().checkStateEffects(true);
        castFromHand(game, ai, "Ichor Wellspring", null);
        game.getStack().resolveStack();
        game.getAction().checkStateEffects(true);
        game.getStack().addAllTriggeredAbilitiesToStack();
        final var triggered = ((forge.game.trigger.WrappedAbility) game.getStack().peekAbility()).getWrappedAbility();
        AssertJUnit.assertFalse(triggered.getTriggeringObjects().isEmpty());
        final var historical = triggered.copy(triggered.getHostCard(), true);
        final var eventCards = new forge.game.card.CardCollection(triggered.getHostCard());
        historical.setTriggeringObject(forge.game.ability.AbilityKey.Cards, eventCards);
        historical.setTriggeringObject(forge.game.ability.AbilityKey.Objects, eventCards);
        final var eventList = new java.util.ArrayList<Object>();
        eventList.add(triggered.getHostCard());
        eventList.add(eventList);
        final var zoneChanges = new forge.game.card.CardZoneTable(eventCards, eventCards);
        zoneChanges.put(ZoneType.Battlefield, ZoneType.Graveyard, triggered.getHostCard());
        final var eventEntities = new forge.util.collect.FCollection<Object>();
        eventEntities.add(triggered.getHostCard());
        eventEntities.add(ai);
        eventList.add(zoneChanges);
        eventList.add(eventEntities);
        historical.setTriggeringObject(forge.game.ability.AbilityKey.Amount, eventList);
        game.getStack().resolveStack();
        game.getStack().getAbilityActivatedThisTurn().add(historical);

        final Game copy = new forge.ai.simulation.GameCopier(game).withStack(true).makeCopy();
        final var copied = copy.getStack().getAbilityActivatedThisTurn()
                .get(copy.getStack().getAbilityActivatedThisTurn().size() - 1);
        AssertJUnit.assertEquals(historical.getTriggeringObjects().keySet(), copied.getTriggeringObjects().keySet());
        for (final Object value : copied.getTriggeringObjects().values()) {
            if (value instanceof Card card) {
                AssertJUnit.assertSame(copy, card.getGame());
            }
        }
        final var copiedCards = (forge.game.card.CardCollection)
                copied.getTriggeringObject(forge.game.ability.AbilityKey.Cards);
        AssertJUnit.assertSame(copiedCards, copied.getTriggeringObject(forge.game.ability.AbilityKey.Objects));
        AssertJUnit.assertSame(copy, copiedCards.get(0).getGame());
        copiedCards.clear();
        AssertJUnit.assertEquals(1, eventCards.size());
        final var copiedList = (java.util.List<?>) copied.getTriggeringObject(forge.game.ability.AbilityKey.Amount);
        AssertJUnit.assertSame(copy, ((Card) copiedList.get(0)).getGame());
        AssertJUnit.assertSame(copiedList, copiedList.get(1));
        final var copiedZoneChanges = (forge.game.card.CardZoneTable) copiedList.get(2);
        AssertJUnit.assertSame(copy, copiedZoneChanges.get(ZoneType.Battlefield, ZoneType.Graveyard).get(0).getGame());
        AssertJUnit.assertSame(copy, copiedZoneChanges.getLastStateBattlefield().get(0).getGame());
        copiedZoneChanges.clear();
        AssertJUnit.assertFalse(zoneChanges.isEmpty());
        final var copiedEntities = (forge.util.collect.FCollection<?>) copiedList.get(3);
        AssertJUnit.assertSame(copy, ((Card) copiedEntities.get(0)).getGame());
        AssertJUnit.assertSame(copy, ((Player) copiedEntities.get(1)).getGame());
        AssertJUnit.assertNotSame(eventList, copiedList);
        copied.resetTriggeringObjects();
        AssertJUnit.assertFalse(historical.getTriggeringObjects().isEmpty());
        historical.setTriggeringObject(forge.game.ability.AbilityKey.Amount, new java.util.concurrent.atomic.AtomicInteger(1));
        try {
            new forge.ai.simulation.GameCopier(game).withStack(true).makeCopy();
            AssertJUnit.fail("mutable event values must not be shared with the original");
        } catch (IllegalStateException expected) {
            AssertJUnit.assertTrue(expected.getMessage().contains("AtomicInteger"));
        }
        historical.resetTriggeringObjects();
        historical.getTrigger().getTriggerRemembered().add(new java.util.concurrent.atomic.AtomicInteger(1));
        try {
            new forge.ai.simulation.GameCopier(game).withStack(true).makeCopy();
            AssertJUnit.fail("mutable trigger memories must not be shared with the original");
        } catch (IllegalStateException expected) {
            AssertJUnit.assertTrue(expected.getMessage().contains("Cannot snapshot trigger remembered value"));
        }
    }

    @Test
    public void copyKeepsHistoricalBattlefieldInsteadOfCurrentCards() {
        final Game game = initAndCreateGame();
        final Player ai = game.getPlayers().get(1);
        final Card bear = addCard("Grizzly Bears", ai);
        bear.setCounters(forge.game.card.CounterEnumType.P1P1, 3);
        final var flyingCounter = forge.game.card.CounterType.getType("Flying");
        bear.setCounters(flyingCounter, 1);
        bear.createCounterStatic(flyingCounter);
        bear.setChosenColors(new java.util.ArrayList<>(java.util.List.of("Blue")));
        bear.setChosenType("Elf");
        bear.setChosenType2("Warrior");
        bear.setChosenNumber(3);
        bear.setNamedCards(new java.util.ArrayList<>(java.util.List.of("Forest")));
        final Card historical = forge.game.card.CardCopyService.getLKICopy(bear);
        historical.setChosenPlayer(game.getPlayers().get(0));
        historical.setChosenDirection(forge.game.Direction.Left);
        historical.setChosenEvenOdd(forge.game.EvenOdd.Even);
        historical.addNotedType("Goblin");
        final Card blocker = forge.game.card.CardCopyService.getLKICopy(addCard("Grizzly Bears", game.getPlayers().get(0)));
        historical.setChosenCards(java.util.List.of(blocker));
        historical.addBlockedThisTurn(blocker);
        historical.addBlockedByThisTurn(blocker);
        historical.addRemembered(blocker);
        historical.addRemembered(game.getPlayers().get(0));
        historical.addRemembered("marker");
        historical.addRemembered(historical);
        historical.addHiddenExtrinsicKeywords(1L, 0L, java.util.List.of("Flying"));
        bear.setCounters(forge.game.card.CounterEnumType.P1P1, 0);
        final Card lightning = addCardToZone("Lightning Bolt", ai, ZoneType.Hand);
        final forge.game.spellability.SpellAbility cast = lightning.getFirstSpellAbility();
        cast.setActivatingPlayer(ai);
        cast.getTargets().add(game.getPlayers().get(0));
        cast.setHostCard(game.getAction().moveToStack(lightning, cast));
        game.getStack().add(cast);
        cast.setLastStateBattlefield(new forge.game.card.CardCollection(historical));

        final Game copy = new forge.ai.simulation.GameCopier(game).withStack(true).makeCopy();
        final Card copiedHistory = copy.getStack().peekAbility().getLastStateBattlefield().get(0);
        AssertJUnit.assertSame(copy, copiedHistory.getGame());
        AssertJUnit.assertEquals(5, copiedHistory.getNetPower());
        AssertJUnit.assertEquals(historical.getChosenColors(), copiedHistory.getChosenColors());
        AssertJUnit.assertEquals("Elf", copiedHistory.getChosenType());
        AssertJUnit.assertEquals("Warrior", copiedHistory.getChosenType2());
        AssertJUnit.assertEquals(Integer.valueOf(3), copiedHistory.getChosenNumber());
        AssertJUnit.assertEquals(java.util.List.of("Forest"), copiedHistory.getNamedCards());
        AssertJUnit.assertSame(copy.getPlayer(game.getPlayers().get(0).getId()), copiedHistory.getChosenPlayer());
        AssertJUnit.assertEquals(forge.game.Direction.Left, copiedHistory.getChosenDirection());
        AssertJUnit.assertEquals(forge.game.EvenOdd.Even, copiedHistory.getChosenEvenOdd());
        AssertJUnit.assertEquals("Goblin", copiedHistory.getNotedTypes().iterator().next());
        copiedHistory.getNamedCards().clear();
        AssertJUnit.assertEquals(java.util.List.of("Forest"), historical.getNamedCards());
        final var copiedColors = copiedHistory.getChosenColors().iterator();
        copiedColors.next();
        copiedColors.remove();
        AssertJUnit.assertEquals(java.util.List.of("Blue"), historical.getChosenColors());
        AssertJUnit.assertSame(copy, copiedHistory.getHiddenStaticAbilities().get(0).getCardState().getCard().getGame());
        AssertJUnit.assertSame(copy, copiedHistory.getBlockedThisTurn().get(0).getGame());
        AssertJUnit.assertSame(copiedHistory.getBlockedThisTurn().get(0), copiedHistory.getChosenCards().getFirst());
        AssertJUnit.assertSame(copiedHistory.getBlockedThisTurn().get(0), copiedHistory.getBlockedByThisTurn().get(0));
        final var remembered = copiedHistory.getRemembered().iterator();
        AssertJUnit.assertSame(copiedHistory.getBlockedThisTurn().get(0), remembered.next());
        AssertJUnit.assertSame(copy.getPlayer(game.getPlayers().get(0).getId()), remembered.next());
        AssertJUnit.assertEquals("marker", remembered.next());
        AssertJUnit.assertSame(copiedHistory, remembered.next());
        AssertJUnit.assertNotSame(blocker, copiedHistory.getBlockedThisTurn().get(0));
        copiedHistory.removeHiddenExtrinsicKeyword("Flying");
        AssertJUnit.assertTrue(historical.getHiddenExtrinsicKeywords().iterator().hasNext());
        AssertJUnit.assertEquals(2, copy.getPlayer(ai.getId()).getCreaturesInPlay().get(0).getNetPower());
    }

    @Test
    public void copyKeepsFaceDownHistoricalBattlefieldCard() {
        final Game game = initAndCreateGame();
        final Player ai = game.getPlayers().get(1);
        final Card source = addCard("Grizzly Bears", ai);
        source.turnFaceDownNoUpdate();
        final Card historical = forge.game.card.CardCopyService.getLKICopy(source);
        historical.getCurrentState().addIntrinsicKeyword("Flying", true);
        historical.getCurrentState().addIntrinsicKeyword("Ward:2", true);
        historical.updateKeywordsCache();
        final Card lightning = addCardToZone("Lightning Bolt", ai, ZoneType.Hand);
        final var cast = lightning.getFirstSpellAbility();
        cast.setActivatingPlayer(ai);
        cast.getTargets().add(game.getPlayers().get(0));
        cast.setHostCard(game.getAction().moveToStack(lightning, cast));
        game.getStack().add(cast);
        historical.setCloaked(cast);
        cast.setLastStateBattlefield(new forge.game.card.CardCollection(historical));

        final Game copy = new forge.ai.simulation.GameCopier(game).withStack(true).makeCopy();
        final Card copiedHistory = copy.getStack().peekAbility().getLastStateBattlefield().get(0);
        AssertJUnit.assertTrue(copiedHistory.isFaceDown());
        AssertJUnit.assertSame(copy, copiedHistory.getGame());
        AssertJUnit.assertTrue(historical.hasKeyword("Flying"));
        AssertJUnit.assertTrue(copiedHistory.hasKeyword("Flying"));
        AssertJUnit.assertEquals(1, copiedHistory.getAmountOfKeyword(forge.game.keyword.Keyword.WARD));
        AssertJUnit.assertSame(copy.getStack().peekAbility(), copiedHistory.getCloakedSA());
        AssertJUnit.assertEquals(historical.getNetPower(), copiedHistory.getNetPower());
        AssertJUnit.assertEquals(historical.getNetToughness(), copiedHistory.getNetToughness());
    }

    @Test
    public void copyKeepsSacrificedCardsDamageHistoryIsolated() {
        final Game game = initAndCreateGame();
        final Player ai = game.getPlayers().get(1);
        final Player opp = game.getPlayers().get(0);
        addCards("Mountain", 2, ai);
        final Card bear = addCard("Grizzly Bears", ai);
        bear.addChangedCardKeywords(java.util.List.of("Haste"), null, false, 1L, null);
        bear.getDamageHistory().registerDamage(3, false, bear, opp, new java.util.HashMap<>());
        final Card opposingBear = addCard("Grizzly Bears", opp);
        opposingBear.getDamageHistory().registerDamage(5, false, opposingBear, ai, new java.util.HashMap<>());
        final Card fling = addCardToZone("Fling", ai, ZoneType.Hand);
        game.getPhaseHandler().devModeSet(PhaseType.MAIN1, ai);
        game.getAction().checkStateEffects(true);
        final forge.game.spellability.SpellAbility cast = fling.getFirstSpellAbility();
        cast.setActivatingPlayer(ai);
        cast.getTargets().add(opp);
        ((PlayerControllerAi) ai.getController()).playChosenSpellAbility(cast);
        final Card historical = cast.getPaidList("Sacrificed", true).get(0);
        historical.getDamageReceivedLastTurn().add(org.apache.commons.lang3.tuple.Pair.of(4, false));
        AssertJUnit.assertEquals(3, historical.getDamageHistory().getDamageDoneThisTurn(
                null, false, "Creature", "Player.Opponent", historical, ai, null));

        final Game copy = new forge.ai.simulation.GameCopier(game).withStack(true).makeCopy();
        final Card paid = copy.getStack().peekAbility().getPaidList("Sacrificed", true).get(0);
        AssertJUnit.assertTrue(paid.hasKeyword("Haste"));
        AssertJUnit.assertEquals(historical.getDamageReceivedLastTurn(), paid.getDamageReceivedLastTurn());
        paid.getDamageReceivedLastTurn().clear();
        AssertJUnit.assertEquals(1, historical.getDamageReceivedLastTurn().size());
        paid.removeChangedCardKeywords(1L, 0L);
        AssertJUnit.assertTrue(historical.hasKeyword("Haste"));
        final Player copiedAi = copy.getPlayer(ai.getId());
        final Player copiedOpponent = copy.getPlayer(opp.getId());
        final Card copiedOpposingBear = copiedOpponent.getCreaturesInPlay().get(0);
        AssertJUnit.assertEquals(5, copy.getSingleMaxDamageDoneThisTurn());
        AssertJUnit.assertEquals(5, copiedAi.getAssignedDamage(null, null, false));
        AssertJUnit.assertEquals(5, copiedAi.getAssignedDamage(null, copiedOpposingBear, false));
        AssertJUnit.assertEquals(5, copiedOpposingBear.getDamageHistory().getDamageDoneThisTurn(
                null, false, "Creature", "Player.Opponent", copiedOpposingBear, copiedOpponent, null));
        AssertJUnit.assertEquals(3, paid.getDamageHistory().getDamageDoneThisTurn(
                null, false, "Creature", "Player.Opponent", paid, copiedAi, null));
        paid.getDamageHistory().newTurn();
        AssertJUnit.assertEquals(3, historical.getDamageHistory().getDamageDoneThisTurn(
                null, false, "Creature", "Player.Opponent", historical, ai, null));
    }

    @Test
    public void copyKeepsDamageHistoryWhoseGlobalEndpointsHaveExpired() {
        final Game game = initAndCreateGame();
        final Player ai = game.getPlayers().get(1);
        final Player opp = game.getPlayers().get(0);
        addCards("Mountain", 2, ai);
        final Card bear = addCard("Grizzly Bears", ai);
        bear.getDamageHistory().registerDamage(3, false, bear, opp, new java.util.HashMap<>());
        final Card fling = addCardToZone("Fling", ai, ZoneType.Hand);
        game.getPhaseHandler().devModeSet(PhaseType.MAIN1, ai);
        game.getAction().checkStateEffects(true);
        final var cast = fling.getFirstSpellAbility();
        cast.setActivatingPlayer(ai);
        cast.getTargets().add(opp);
        ((PlayerControllerAi) ai.getController()).playChosenSpellAbility(cast);
        final Card historical = cast.getPaidList("Sacrificed", true).get(0);
        game.clearGlobalDamageHistory();

        final Game copy = new forge.ai.simulation.GameCopier(game).withStack(true).makeCopy();
        final Card paid = copy.getStack().peekAbility().getPaidList("Sacrificed", true).get(0);
        AssertJUnit.assertEquals(historical.getDamageHistory().getDamageDoneThisTurn(
                        null, false, "Creature", "Player.Opponent", historical, ai, null),
                paid.getDamageHistory().getDamageDoneThisTurn(
                        null, false, "Creature", "Player.Opponent", paid, copy.getPlayer(ai.getId()), null));
        AssertJUnit.assertEquals(3, paid.getDamageHistory().getAllDmgInstances().get(0).getLeft().intValue());
    }

    @Test
    public void copyKeepsDamageSourceWithStaticGrantedHaste() {
        final Game game = initAndCreateGame();
        final Player ai = game.getPlayers().get(1);
        final Player opp = game.getPlayers().get(0);
        final Card raider = addCard("Goblin Tomb Raider", ai);
        addCard("Sol Ring", ai);
        game.getPhaseHandler().devModeSet(PhaseType.MAIN1, ai);
        game.getAction().checkStateEffects(true);
        AssertJUnit.assertTrue(raider.hasKeyword("Haste"));
        raider.getDamageHistory().registerDamage(2, false, raider, opp, new java.util.HashMap<>());
        final var damage = raider.getDamageHistory().getAllDmgInstances().get(0);

        final Game copy = new forge.ai.simulation.GameCopier(game).withStack(true).makeCopy();
        final Card copiedSource = copy.getDamageLKI(damage).getLeft();
        AssertJUnit.assertTrue(copiedSource.hasKeyword("Haste"));
        final var keyword = copiedSource.getChangedCardKeywords().values().iterator().next()
                .getKeywords().iterator().next();
        AssertJUnit.assertSame(copy, keyword.getStatic().getHostCard().getGame());
        copiedSource.getChangedCardKeywords().clear();
        AssertJUnit.assertTrue(raider.hasKeyword("Haste"));
    }

    @Test
    public void copyKeepsHistoricalEquipmentLinksIsolated() {
        final Game game = initAndCreateGame();
        final Player ai = game.getPlayers().get(1);
        final Player opp = game.getPlayers().get(0);
        final Card bearer = addCard("Voldaren Epicure", ai);
        final Card axe = addCard("Inventor's Axe", ai);
        axe.attachToEntity(bearer, null);
        AssertJUnit.assertTrue(bearer.isEquipped());
        bearer.getDamageHistory().registerDamage(3, false, bearer, opp, new java.util.HashMap<>());
        final var damage = bearer.getDamageHistory().getAllDmgInstances().get(0);
        final Card originalHistory = game.getDamageLKI(damage).getLeft();
        final Card originalAttachment = originalHistory.getAttachedCards().get(0);
        AssertJUnit.assertSame(originalHistory, originalAttachment.getEntityAttachedTo());

        final Game copy = new forge.ai.simulation.GameCopier(game).withStack(true).makeCopy();
        final Card copiedHistory = copy.getDamageLKI(damage).getLeft();
        final Card copiedAttachment = copiedHistory.getAttachedCards().get(0);
        AssertJUnit.assertSame(copy, copiedAttachment.getGame());
        AssertJUnit.assertSame(copiedHistory, copiedAttachment.getEntityAttachedTo());
        copiedHistory.clearAttachedCards();
        copiedAttachment.setEntityAttachedTo(null);
        AssertJUnit.assertTrue(originalHistory.hasCardAttachment(originalAttachment));
        AssertJUnit.assertSame(originalHistory, originalAttachment.getEntityAttachedTo());
    }

    @Test
    public void copyKeepsHistoryOfLandWithAnExecutedReplacement() {
        final Game game = initAndCreateGame();
        final Player ai = game.getPlayers().get(1);
        final Card bridge = addCardToZone("Drossforge Bridge", ai, ZoneType.Hand);
        game.getPhaseHandler().devModeSet(PhaseType.MAIN1, ai);
        final Card lightning = addCardToZone("Lightning Bolt", ai, ZoneType.Hand);
        final var cast = lightning.getFirstSpellAbility();
        cast.setActivatingPlayer(ai);
        cast.getTargets().add(game.getPlayers().get(0));
        cast.setHostCard(game.getAction().moveToStack(lightning, cast));
        game.getStack().add(cast);
        final Card played = game.getAction().moveToPlay(bridge, cast, forge.game.ability.AbilityKey.newMap());
        AssertJUnit.assertTrue(played.isTapped());
        final Card historical = forge.game.card.CardCopyService.getLKICopy(played);
        final var originalReplacement = historical.getCurrentState().getReplacementEffects().get(0).getOverridingAbility();
        AssertJUnit.assertFalse(originalReplacement.getReplacingObjects().isEmpty());
        cast.setLastStateBattlefield(new forge.game.card.CardCollection(historical));

        final var copier = new forge.ai.simulation.GameCopier(game).withStack(true);
        final Game copy = copier.makeCopy();
        final Card copiedHistory = copy.getStack().peekAbility().getLastStateBattlefield().get(0);
        AssertJUnit.assertTrue(copiedHistory.isTapped());
        AssertJUnit.assertSame(copy, copiedHistory.getGame());
        AssertJUnit.assertSame(copy, copiedHistory.getCurrentState().getReplacementEffects().get(0)
                .getCardState().getCard().getGame());
        final var copiedReplacement = copiedHistory.getCurrentState().getReplacementEffects().get(0).getOverridingAbility();
        AssertJUnit.assertEquals(originalReplacement.getReplacingObjects().keySet(),
                copiedReplacement.getReplacingObjects().keySet());
        AssertJUnit.assertSame(copy.getStack().peekAbility(),
                copiedReplacement.getReplacingObject(forge.game.ability.AbilityKey.Cause));
        final Card replaced = (Card) copiedReplacement.getReplacingObject(forge.game.ability.AbilityKey.Card);
        AssertJUnit.assertSame(copy, replaced.getGame());
        AssertJUnit.assertNotSame(originalReplacement.getReplacingObject(forge.game.ability.AbilityKey.Card),
                originalReplacement.getReplacingObject(forge.game.ability.AbilityKey.NewCard));
        AssertJUnit.assertNotSame(replaced, copiedReplacement.getReplacingObject(forge.game.ability.AbilityKey.NewCard));
        final var column = (forge.game.GameEntityCounterTable.CounterColumn)
                copiedReplacement.getReplacingObject(forge.game.ability.AbilityKey.CounterMap);
        final var table = (forge.game.GameEntityCounterTable)
                copiedReplacement.getReplacingObject(forge.game.ability.AbilityKey.CounterTable);
        final var copiedParams = (java.util.Map<?, ?>)
                copiedReplacement.getReplacingObject(forge.game.ability.AbilityKey.OriginalParams);
        AssertJUnit.assertSame(column, copiedParams.get(forge.game.ability.AbilityKey.CounterMap));
        AssertJUnit.assertSame(table, copiedParams.get(forge.game.ability.AbilityKey.CounterTable));
        column.put(java.util.Optional.of(copy.getPlayer(ai.getId())),
                com.google.common.collect.HashMultiset.create(java.util.List.of(forge.game.card.CounterEnumType.P1P1)));
        AssertJUnit.assertEquals(1, table.get(copy.getPlayer(ai.getId()), column.getEntity(),
                forge.game.card.CounterEnumType.P1P1));
        final var originalTable = (forge.game.GameEntityCounterTable)
                originalReplacement.getReplacingObject(forge.game.ability.AbilityKey.CounterTable);
        AssertJUnit.assertTrue(originalTable.isEmpty());
        final Game secondCopy = copier.makeCopy();
        final Card secondHistory = secondCopy.getStack().peekAbility().getLastStateBattlefield().get(0);
        final var secondReplacement = secondHistory.getCurrentState().getReplacementEffects().get(0).getOverridingAbility();
        AssertJUnit.assertSame(secondCopy.getStack().peekAbility(),
                secondReplacement.getReplacingObject(forge.game.ability.AbilityKey.Cause));
        AssertJUnit.assertNotSame(copiedHistory, secondHistory);
    }

    @Test
    public void copyKeepsPriorTurnCastHistory() {
        final Game game = initAndCreateGame();
        final Player ai = game.getPlayers().get(1);
        addCards("Forest", 1, ai);
        addCardToZone("Llanowar Elves", ai, ZoneType.Hand);
        game.getPhaseHandler().devModeSet(PhaseType.MAIN1, ai);
        castFromHand(game, ai, "Llanowar Elves", null);
        game.getStack().resolveStack();
        game.getStack().onNextTurn();
        AssertJUnit.assertEquals(1, game.getStack().getSpellsCastLastTurn().size());

        final Game copy = new forge.ai.simulation.GameCopier(game).withStack(true).makeCopy();
        AssertJUnit.assertEquals(1, copy.getStack().getSpellsCastLastTurn().size());
        AssertJUnit.assertEquals("Llanowar Elves", copy.getStack().getSpellsCastLastTurn().get(0).getName());
        AssertJUnit.assertSame(copy, copy.getStack().getSpellsCastLastTurn().get(0).getGame());
        copy.getStack().getSpellsCastLastTurn().clear();
        AssertJUnit.assertEquals(1, game.getStack().getSpellsCastLastTurn().size());
    }

    @Test
    public void copyKeepsSacrificedPowerFromBeforeTheCostWasPaid() {
        final Game game = initAndCreateGame();
        final Player ai = game.getPlayers().get(1);
        final Player opp = game.getPlayers().get(0);
        addCards("Mountain", 2, ai);
        final Card bear = addCard("Grizzly Bears", ai);
        bear.setCounters(forge.game.card.CounterEnumType.P1P1, 3);
        final Card fling = addCardToZone("Fling", ai, ZoneType.Hand);
        game.getPhaseHandler().devModeSet(PhaseType.MAIN1, ai);
        game.getAction().checkStateEffects(true);
        final forge.game.spellability.SpellAbility cast = fling.getFirstSpellAbility();
        cast.setActivatingPlayer(ai);
        cast.getTargets().add(opp);
        ((PlayerControllerAi) ai.getController()).playChosenSpellAbility(cast);
        AssertJUnit.assertEquals(1, game.getStack().size());
        AssertJUnit.assertEquals(0, ai.getCreaturesInPlay().size());
        AssertJUnit.assertEquals(0, ai.getCardsIn(ZoneType.Graveyard).get(0)
                .getCounters(forge.game.card.CounterEnumType.P1P1));

        final Game copy = new forge.ai.simulation.GameCopier(game).withStack(true).makeCopy();
        copy.getStack().resolveStack();
        AssertJUnit.assertEquals("use the sacrificed 5/5, not the 2/2 card now in the graveyard",
                15, copy.getPlayer(opp.getId()).getLife());
        AssertJUnit.assertEquals(20, opp.getLife());
        game.getStack().resolveStack();
        AssertJUnit.assertEquals(15, opp.getLife());
    }

    private static void castAlternative(final Game game, final Player p, final String name,
            final java.util.function.Predicate<forge.game.spellability.SpellAbility> alternative, final Card target) {
        final PlayerControllerAi pc = (PlayerControllerAi) p.getController();
        for (final forge.game.spellability.SpellAbility sa : ComputerUtilAbility.getSpellAbilities(
                ComputerUtilAbility.getAvailableCards(game, p), p)) {
            if (sa.getHostCard().getName().equals(name) && sa.isSpell() && alternative.test(sa)) {
                sa.setActivatingPlayer(p);
                if (target != null && sa.usesTargeting()) {
                    sa.resetTargets();
                    sa.getTargets().add(target);
                }
                pc.playChosenSpellAbility(sa);
                return;
            }
        }
        throw new IllegalStateException(p + " cannot cast " + name + " this way");
    }

    @Test
    public void copyResolvesAHarmonizeCastAndExilesIt() {
        final Game game = initAndCreateGame();
        final Player ai = game.getPlayers().get(1);
        addCards("Forest", 5, ai);
        final Card reducer = addCard("Craw Wurm", ai);
        addCardToZone("Roamer's Routine", ai, ZoneType.Graveyard);
        addCardToZone("Forest", ai, ZoneType.Library);
        game.getPhaseHandler().devModeSet(PhaseType.MAIN1, ai);
        game.getAction().checkStateEffects(true);
        castAlternative(game, ai, "Roamer's Routine", forge.game.spellability.SpellAbility::isHarmonize, null);
        AssertJUnit.assertEquals(1, game.getStack().size());
        AssertJUnit.assertTrue(game.getStack().peekAbility().isHarmonize());
        AssertJUnit.assertTrue("a creature was tapped to reduce the Harmonize cost", reducer.isTapped());
        AssertJUnit.assertEquals(6, game.getStack().peekAbility()
                .getOptionalKeywordAmount(game.getStack().peekAbility().getKeyword()));

        final Game copy = new forge.ai.simulation.GameCopier(game).withStack(true).makeCopy();
        AssertJUnit.assertEquals(1, copy.getStack().size());
        final org.testng.asserts.SoftAssert assertions = new org.testng.asserts.SoftAssert();
        assertions.assertTrue(copy.getStack().peekAbility().isHarmonize(), "harmonize cast state");
        AssertJUnit.assertNotNull("the paid keyword survives", copy.getStack().peekAbility().getKeyword());
        assertions.assertEquals(copy.getStack().peekAbility()
                .getOptionalKeywordAmount(copy.getStack().peekAbility().getKeyword()), 6, "paid reduction preserved");
        copy.getStack().resolveStack();
        assertions.assertEquals(copy.getPlayer(ai.getId()).getLandsInPlay().size(), 6, "land search resolved");
        assertions.assertTrue(copy.getPlayer(ai.getId()).getCardsIn(ZoneType.Exile).stream()
                .anyMatch(c -> c.getName().equals("Roamer's Routine")), "harmonized spell is exiled");
        assertions.assertEquals(game.getStack().size(), 1, "original stack size");
        assertions.assertAll();
        game.getStack().resolveStack();
        AssertJUnit.assertEquals(6, ai.getLandsInPlay().size());
        AssertJUnit.assertTrue(ai.getCardsIn(ZoneType.Exile).stream()
                .anyMatch(card -> card.getName().equals("Roamer's Routine")));
    }

    @Test
    public void copyResolvesADisturbCastTransformed() {
        final Game game = initAndCreateGame();
        final Player ai = game.getPlayers().get(1);
        addCards("Island", 2, ai);
        addCardToZone("Baithook Angler", ai, ZoneType.Graveyard);
        game.getPhaseHandler().devModeSet(PhaseType.MAIN1, ai);
        game.getAction().checkStateEffects(true);
        castAlternative(game, ai, "Baithook Angler", forge.game.spellability.SpellAbility::isDisturb, null);
        AssertJUnit.assertEquals(1, game.getStack().size());
        AssertJUnit.assertTrue(game.getStack().peekAbility().isDisturb());

        final Game copy = new forge.ai.simulation.GameCopier(game).withStack(true).makeCopy();
        AssertJUnit.assertEquals(1, copy.getStack().size());
        final org.testng.asserts.SoftAssert assertions = new org.testng.asserts.SoftAssert();
        assertions.assertTrue(copy.getStack().peekAbility().isDisturb(), "disturb cast state");
        copy.getStack().resolveStack();
        assertions.assertEquals(copy.getPlayer(ai.getId()).getCreaturesInPlay().get(0).getName(),
                "Hook-Haunt Drifter", "transformed permanent resolved");
        assertions.assertTrue(copy.getPlayer(ai.getId()).getCreaturesInPlay().get(0).isBackSide(), "back face entered");
        assertions.assertEquals(game.getStack().size(), 1, "original stack size");
        assertions.assertAll();
        game.getStack().resolveStack();
        AssertJUnit.assertEquals("Hook-Haunt Drifter", ai.getCreaturesInPlay().get(0).getName());
    }

    @Test
    public void copyResolvesAJumpStartCastAndExilesIt() {
        final Game game = initAndCreateGame();
        final Player ai = game.getPlayers().get(1);
        addCards("Island", 2, ai);
        final Card idea = addCardToZone("Radical Idea", ai, ZoneType.Graveyard);
        addCardToZone("Forest", ai, ZoneType.Hand);
        addCardToZone("Forest", ai, ZoneType.Library);
        addCardToZone("Island", ai, ZoneType.Library);
        game.getPhaseHandler().devModeSet(PhaseType.MAIN1, ai);
        game.getAction().checkStateEffects(true);
        final forge.game.spellability.SpellAbility base = idea.getFirstSpellAbility();
        base.setActivatingPlayer(ai);
        final java.util.List<forge.game.spellability.OptionalCostValue> costs =
                forge.game.GameActionUtil.getOptionalCostValues(base);
        costs.removeIf(cost -> cost.getType() != forge.game.spellability.OptionalCost.Jumpstart);
        AssertJUnit.assertEquals(1, costs.size());
        final forge.game.spellability.SpellAbility jumpstart =
                forge.game.GameActionUtil.addOptionalCosts(base, costs);
        ((PlayerControllerAi) ai.getController()).playChosenSpellAbility(jumpstart);
        AssertJUnit.assertEquals(1, game.getStack().size());
        AssertJUnit.assertTrue(game.getStack().peekAbility()
                .isOptionalCostPaid(forge.game.spellability.OptionalCost.Jumpstart));
        AssertJUnit.assertEquals("the discard cost was paid", 0, ai.getCardsIn(ZoneType.Hand).size());

        final Game copy = new forge.ai.simulation.GameCopier(game).withStack(true).makeCopy();
        AssertJUnit.assertEquals(1, copy.getStack().size());
        final org.testng.asserts.SoftAssert assertions = new org.testng.asserts.SoftAssert();
        assertions.assertTrue(copy.getStack().peekAbility()
                .isOptionalCostPaid(forge.game.spellability.OptionalCost.Jumpstart), "jump-start cost marker");
        copy.getStack().resolveStack();
        assertions.assertEquals(copy.getPlayer(ai.getId()).getCardsIn(ZoneType.Hand).size(), 1, "card drawn");
        assertions.assertTrue(copy.getPlayer(ai.getId()).getCardsIn(ZoneType.Exile).stream()
                .anyMatch(c -> c.getName().equals("Radical Idea")), "jump-start spell is exiled");
        assertions.assertEquals(game.getStack().size(), 1, "original stack size");
        assertions.assertAll();
        AssertJUnit.assertEquals(0, ai.getCardsIn(ZoneType.Hand).size());
        game.getStack().resolveStack();
        AssertJUnit.assertEquals(1, ai.getCardsIn(ZoneType.Hand).size());
        AssertJUnit.assertTrue(ai.getCardsIn(ZoneType.Exile).stream()
                .anyMatch(card -> card.getName().equals("Radical Idea")));
    }

    @Test
    public void copyResolvesASpellCastThroughAnExilePlayPermission() {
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
                        .stream().filter(sa -> sa.getMayPlay() != null).findFirst().get();
        cast.setActivatingPlayer(ai);
        ((PlayerControllerAi) ai.getController()).playChosenSpellAbility(cast);
        AssertJUnit.assertEquals(1, game.getStack().size());
        AssertJUnit.assertEquals(2, game.getStack().peekAbility().getPayingMana().size());
        AssertJUnit.assertNotNull(game.getStack().peekAbility().getMayPlay());

        final Game copy = new forge.ai.simulation.GameCopier(game).withStack(true).makeCopy();
        AssertJUnit.assertEquals(1, copy.getStack().size());
        AssertJUnit.assertNotNull(copy.getStack().peekAbility().getMayPlay());
        final Card historicalBear = copy.getStack().getSpellsCastThisTurn().get(1).getHostCard();
        final Card historicalImpulse = historicalBear.getExiledWith();
        AssertJUnit.assertNotNull(historicalImpulse);
        AssertJUnit.assertSame(copy, historicalImpulse.getGame());
        AssertJUnit.assertFalse(historicalImpulse.getImprintedCards().isEmpty());
        for (final Card card : historicalImpulse.getImprintedCards()) {
            AssertJUnit.assertSame(copy, card.getGame());
        }
        AssertJUnit.assertSame(copy, copy.getStack().peekAbility().getMayPlay().getHostCard().getGame());
        if (copy.getStack().peekAbility().getMayPlay().getCardState() != null) {
            AssertJUnit.assertSame(copy,
                    copy.getStack().peekAbility().getMayPlay().getCardState().getCard().getGame());
        }
        copy.getStack().resolveStack();
        AssertJUnit.assertEquals(1, copy.getPlayer(ai.getId()).getCreaturesInPlay().size());
        AssertJUnit.assertEquals("original battlefield size", 0, ai.getCreaturesInPlay().size());
        game.getStack().resolveStack();
        AssertJUnit.assertEquals(1, ai.getCreaturesInPlay().size());
    }

    @Test
    public void copyKeepsCastPermissionAfterItsEffectExpires() {
        final Game game = initAndCreateGame();
        final Player ai = game.getPlayers().get(1);
        addCards("Mountain", 4, ai);
        addCards("Forest", 2, ai);
        addCardToZone("Wrenn's Resolve", ai, ZoneType.Hand);
        addCardToZone("Grizzly Bears", ai, ZoneType.Library);
        addCardToZone("Forest", ai, ZoneType.Library);
        game.getPhaseHandler().devModeSet(PhaseType.MAIN1, ai);
        game.getAction().checkStateEffects(true);
        castFromHand(game, ai, "Wrenn's Resolve", null);
        game.getStack().resolveStack();
        game.getAction().checkStateEffects(true);
        final Card exiled = ai.getCardsIn(ZoneType.Exile).stream()
                .filter(card -> card.getName().equals("Grizzly Bears")).findFirst().get();
        final var cast = forge.game.GameActionUtil.getMayPlaySpellOptions(exiled.getFirstSpellAbility(), exiled, ai, false)
                .stream().filter(ability -> ability.getMayPlay() != null).findFirst().get();
        cast.setActivatingPlayer(ai);
        ((PlayerControllerAi) ai.getController()).playChosenSpellAbility(cast);
        final Card effect = game.getStack().peekAbility().getMayPlay().getHostCard();
        game.getAction().exileEffect(effect);
        effect.setExiledSA(cast);
        final Card historical = forge.game.card.CardCopyService.getLKICopy(cast.getHostCard());
        historical.setExiledWith(effect);
        cast.setLastStateGraveyard(new forge.game.card.CardCollection(historical));

        final Game copy = new forge.ai.simulation.GameCopier(game).withStack(true).makeCopy();
        final var permission = copy.getStack().peekAbility().getMayPlay();
        AssertJUnit.assertNotNull(permission);
        AssertJUnit.assertSame(copy, permission.getHostCard().getGame());
        AssertJUnit.assertNotSame(effect, permission.getHostCard());
        AssertJUnit.assertSame(copy.getStack().peekAbility(), permission.getHostCard().getExiledSA());
        AssertJUnit.assertSame(permission.getHostCard(),
                copy.getStack().peekAbility().getLastStateGraveyard().get(0).getExiledWith());
        AssertJUnit.assertSame(copy, permission.getHostCard().getEffectSourceAbility().getHostCard().getGame());
        AssertJUnit.assertTrue(effect.hasRemembered());
        AssertJUnit.assertTrue(permission.getHostCard().hasRemembered());
        for (final Object remembered : permission.getHostCard().getRemembered()) {
            if (remembered instanceof Card card) {
                AssertJUnit.assertSame(copy, card.getGame());
            }
        }
        permission.getHostCard().clearRemembered();
        AssertJUnit.assertTrue(effect.hasRemembered());
        copy.getStack().resolveStack();
        AssertJUnit.assertEquals(1, copy.getPlayer(ai.getId()).getCreaturesInPlay().size());
        AssertJUnit.assertEquals(1, game.getStack().size());
    }

    @Test
    public void copyKeepsTriggeredCastPermissionAfterItsEffectExpires() {
        final Game game = initAndCreateGame();
        final Player ai = game.getPlayers().get(1);
        addCards("Swamp", 2, ai);
        addCards("Forest", 2, ai);
        addCard("Clockwork Percussionist", ai);
        addCardToZone("Deadly Dispute", ai, ZoneType.Hand);
        addCardToZone("Grizzly Bears", ai, ZoneType.Library);
        addCardToZone("Forest", ai, ZoneType.Library);
        addCardToZone("Forest", ai, ZoneType.Library);
        game.getPhaseHandler().devModeSet(PhaseType.MAIN1, ai);
        game.getAction().checkStateEffects(true);
        castFromHand(game, ai, "Deadly Dispute", null);
        game.getAction().checkStateEffects(true);
        game.getStack().addAllTriggeredAbilitiesToStack();
        AssertJUnit.assertEquals(2, game.getStack().size());
        game.getStack().resolveStack();
        game.getStack().resolveStack();
        game.getAction().checkStateEffects(true);
        final Card exiled = ai.getCardsIn(ZoneType.Exile).stream()
                .filter(card -> card.getName().equals("Grizzly Bears")).findFirst().get();
        final var cast = forge.game.GameActionUtil.getMayPlaySpellOptions(exiled.getFirstSpellAbility(), exiled, ai, false)
                .stream().filter(ability -> ability.getMayPlay() != null).findFirst().get();
        cast.setActivatingPlayer(ai);
        ((PlayerControllerAi) ai.getController()).playChosenSpellAbility(cast);
        final Card effect = game.getStack().peekAbility().getMayPlay().getHostCard();
        game.getAction().exileEffect(effect);

        final Game copy = new forge.ai.simulation.GameCopier(game).withStack(true).makeCopy();
        final var copiedSource = copy.getStack().peekAbility().getMayPlay().getHostCard().getEffectSourceAbility();
        AssertJUnit.assertSame(copy, copiedSource.getHostCard().getGame());
        AssertJUnit.assertNotNull(copiedSource.getRootAbility().getTrigger());
        copy.getStack().resolveStack();
        AssertJUnit.assertEquals(1, copy.getPlayer(ai.getId()).getCreaturesInPlay().size());
        AssertJUnit.assertEquals(1, game.getStack().size());
    }

    @Test
    public void copyResolvesACardCopiedAndCastByAPlayEffect() {
        final Game game = initAndCreateGame();
        final Player ai = game.getPlayers().get(1);
        final Player opp = game.getPlayers().get(0);
        addCards("Mountain", 4, ai);
        addCardToZone("Mizzix's Mastery", ai, ZoneType.Hand);
        final Card spike = addCardToZone("Lava Spike", ai, ZoneType.Graveyard);
        game.getPhaseHandler().devModeSet(PhaseType.MAIN1, ai);
        game.getAction().checkStateEffects(true);
        castAlternative(game, ai, "Mizzix's Mastery", sa -> true, spike);
        game.getStack().resolveStack();
        AssertJUnit.assertEquals(1, game.getStack().size());
        AssertJUnit.assertTrue(game.getStack().peekAbility().isCastFromPlayEffect());
        AssertJUnit.assertEquals("Lava Spike", game.getStack().peekAbility().getHostCard().getName());

        final Game copy = new forge.ai.simulation.GameCopier(game).withStack(true).makeCopy();
        AssertJUnit.assertEquals(1, copy.getStack().size());
        AssertJUnit.assertTrue(copy.getStack().peekAbility().isCastFromPlayEffect());
        final Card historicalSpike = copy.getStack().getSpellsCastThisTurn().get(1).getHostCard();
        AssertJUnit.assertNotNull(historicalSpike.getCopiedPermanent());
        AssertJUnit.assertSame(copy, historicalSpike.getCopiedPermanent().getGame());
        copy.getStack().resolveStack();
        AssertJUnit.assertEquals(17, copy.getPlayer(opp.getId()).getLife());
        AssertJUnit.assertEquals(20, opp.getLife());
        AssertJUnit.assertEquals(1, game.getStack().size());
        game.getStack().resolveStack();
        AssertJUnit.assertEquals(17, opp.getLife());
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
