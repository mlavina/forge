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
        AssertJUnit.assertEquals(ai.getSpellsCastThisTurn(), copy.getPlayer(ai.getId()).getSpellsCastThisTurn());
        AssertJUnit.assertEquals(opp.getSpellsCastThisTurn(), copy.getPlayer(opp.getId()).getSpellsCastThisTurn());
        copy.getStack().resolveStack();
        AssertJUnit.assertTrue(copy.getStack().isEmpty());
        AssertJUnit.assertEquals(0, copy.getPlayer(opp.getId()).getCreaturesInPlay().size());
        AssertJUnit.assertEquals("resolving the copy leaves the original intact", 2, game.getStack().size());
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
    public void copyRejectsUnsupportedPaymentHistoryInsteadOfUsingTheLiveSource() {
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

        try {
            new forge.ai.simulation.GameCopier(game).withStack(true).makeCopy();
            AssertJUnit.fail("an unsupported payment source must not produce an inaccurate snapshot");
        } catch (IllegalStateException expected) {
            AssertJUnit.assertTrue(expected.getMessage().contains("Cannot snapshot complex source LKI"));
        }
        AssertJUnit.assertEquals(1, game.getStack().size());
        AssertJUnit.assertTrue(source.isTapped());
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
