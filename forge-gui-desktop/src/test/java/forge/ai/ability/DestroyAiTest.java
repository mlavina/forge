package forge.ai.ability;

import forge.ai.AITest;
import forge.ai.SpellApiToAi;
import forge.ai.simulation.FlatMonteCarloPicker;
import forge.ai.simulation.GameSimulator;
import forge.card.CardType;
import forge.game.Game;
import forge.game.ability.ApiType;
import forge.game.card.Card;
import forge.game.card.CounterEnumType;
import forge.game.phase.PhaseType;
import forge.game.player.Player;
import forge.game.spellability.SpellAbility;
import forge.game.zone.ZoneType;
import org.testng.AssertJUnit;
import org.testng.annotations.Test;

public class DestroyAiTest extends AITest {

    @Test
    public void landSearchSpellsRampWithIndestructibleLand() {
        for (String name : new String[] { "Cleansing Wildfire", "Geomancer's Gambit" }) {
            Game game = initAndCreateGame();
            Player ai = game.getPlayers().get(1);
            Player opponent = game.getPlayers().get(0);
            addCards("Mountain", 3, ai);
            Card bridge = addCard("Drossforge Bridge", ai);
            addCard("Forest", opponent);
            addCardToZone("Swamp", ai, ZoneType.Library);
            addCardToZone("Mountain", ai, ZoneType.Library);
            fillLibrary(ai, 10);
            Card spell = addCardToZone(name, ai, ZoneType.Hand);
            SpellAbility sa = findDestroyAbility(spell);
            sa.setActivatingPlayer(ai);
            game.getPhaseHandler().devModeSet(PhaseType.MAIN1, ai);
            game.getAction().checkStateEffects(true);

            var decision = SpellApiToAi.Converter.get(sa).canPlayWithSubs(ai, sa);
            AssertJUnit.assertTrue(name + " " + decision + " targets=" + sa.getTargets(), decision.willingToPlay());
            AssertJUnit.assertTrue(name, sa.getTargets().contains(bridge));
            GameSimulator sim = GameSimulator.forRollout(game, ai, false);
            AssertJUnit.assertTrue(name, sim.applySpellAbility(sa));
            Player copy = sim.getSimulatedGameState().getPlayers().get(1);
            AssertJUnit.assertEquals(name, 5, copy.getLandsInPlay().size());
            AssertJUnit.assertEquals(name, 1, copy.getCardsIn(ZoneType.Hand).size());
        }
    }

    @Test
    public void landSearchTargetVariantsIncludeOwnBridgeAndOpponent() {
        Game game = initAndCreateGame();
        Player ai = game.getPlayers().get(1);
        Player opponent = game.getPlayers().get(0);
        Card bridge = addCard("Drossforge Bridge", ai);
        Card forest = addCard("Forest", opponent);
        addCardToZone("Swamp", ai, ZoneType.Library);
        SpellAbility sa = findDestroyAbility(addCardToZone("Cleansing Wildfire", ai, ZoneType.Hand));
        sa.setActivatingPlayer(ai);
        game.getAction().checkStateEffects(true);
        AssertJUnit.assertTrue(FlatMonteCarloPicker.applyTarget(sa, forest));
        AssertJUnit.assertTrue(FlatMonteCarloPicker.alternativeTargets(ai, sa, 4).contains(bridge));
        AssertJUnit.assertTrue(FlatMonteCarloPicker.applyTarget(sa, bridge));
        AssertJUnit.assertTrue(FlatMonteCarloPicker.alternativeTargets(ai, sa, 4).contains(forest));
        ai.getZone(ZoneType.Library).remove(ai.getCardsIn(ZoneType.Library).get(0));
        AssertJUnit.assertTrue(FlatMonteCarloPicker.applyTarget(sa, forest));
        AssertJUnit.assertFalse(FlatMonteCarloPicker.alternativeTargets(ai, sa, 4).contains(bridge));
    }

    @Test
    public void noSelfRampForDestroyEffectsWithoutUnconditionalSearch() {
        Game game = initAndCreateGame();
        Player ai = game.getPlayers().get(1);
        Card bridge = addCard("Drossforge Bridge", ai);
        addCardToZone("Swamp", ai, ZoneType.Library);
        for (String name : new String[] { "Stone Rain", "Dire-Strain Rampage" }) {
            SpellAbility sa = findDestroyAbility(addCardToZone(name, ai, ZoneType.Hand));
            sa.setActivatingPlayer(ai);
            AssertJUnit.assertFalse(name, forge.ai.LandSearchRamp.matches(sa));
            AssertJUnit.assertNull(forge.ai.LandSearchRamp.target(ai, sa));
        }
    }

    @Test
    public void mandatoryEnemyLandPreventsSelfRamp() {
        Game game = initAndCreateGame();
        Player ai = game.getPlayers().get(1);
        Player opponent = game.getPlayers().get(0);
        addCard("Drossforge Bridge", ai);
        Card mandatory = addCard("Forest", opponent);
        Card bearer = addCard("Standard Bearer", opponent);
        game.getAction().checkStateEffects(true);
        CardType flagbearer = new CardType(true);
        flagbearer.add("Creature");
        flagbearer.add("Flagbearer");
        mandatory.addChangedCardTypes(flagbearer, null, false,
                java.util.EnumSet.noneOf(forge.card.RemoveType.class), game.getNextTimestamp(), 0, true, false);
        addCardToZone("Swamp", ai, ZoneType.Library);
        SpellAbility sa = findDestroyAbility(addCardToZone("Cleansing Wildfire", ai, ZoneType.Hand));
        sa.setActivatingPlayer(ai);
        AssertJUnit.assertTrue("flagbearer type: " + mandatory.getType(), mandatory.getType().hasStringType("Flagbearer"));
        AssertJUnit.assertTrue("bearer should be opposing", bearer.getController().isOpponentOf(ai));
        AssertJUnit.assertNull(forge.ai.LandSearchRamp.target(ai, sa));
    }

    @Test
    public void searchRestrictionsPreventSelfRamp() {
        for (String restriction : new String[] { "Mindlock Orb", "Aven Mindcensor" }) {
            Game game = initAndCreateGame();
            Player ai = game.getPlayers().get(1);
            Player opponent = game.getPlayers().get(0);
            addCard("Drossforge Bridge", ai);
            addCard(restriction, opponent);
            addCardToZone("Swamp", ai, ZoneType.Library);
            SpellAbility sa = findDestroyAbility(addCardToZone("Cleansing Wildfire", ai, ZoneType.Hand));
            sa.setActivatingPlayer(ai);
            game.getAction().checkStateEffects(true);
            AssertJUnit.assertNull(restriction, forge.ai.LandSearchRamp.target(ai, sa));
        }
    }

    @Test
    public void shieldedDangerousLandDoesNotPreventRamp() {
        Game game = initAndCreateGame();
        Player ai = game.getPlayers().get(1);
        Player opponent = game.getPlayers().get(0);
        addCards("Mountain", 3, ai);
        Card bridge = addCard("Drossforge Bridge", ai);
        Card depth = addCard("Dark Depths", opponent);
        depth.addCounterInternal(CounterEnumType.SHIELD, 1, opponent, false, null, null);
        addCardToZone("Swamp", ai, ZoneType.Library);
        fillLibrary(ai, 10);
        SpellAbility sa = findDestroyAbility(addCardToZone("Cleansing Wildfire", ai, ZoneType.Hand));
        sa.setActivatingPlayer(ai);
        game.getPhaseHandler().devModeSet(PhaseType.MAIN1, ai);
        game.getAction().checkStateEffects(true);

        AssertJUnit.assertTrue(SpellApiToAi.Converter.get(sa).canPlayWithSubs(ai, sa).willingToPlay());
        AssertJUnit.assertTrue(sa.getTargets().contains(bridge));
    }

    @Test
    public void testDustBowlDoesNotSpendExtraLandOnLowPriorityLand() {
        Game game = initAndCreateGame();
        Player ai = game.getPlayers().get(1);
        Player opponent = game.getPlayers().get(0);

        Card dustBowl = addCard("Dust Bowl", ai);
        addCards("Forest", 5, ai);
        addCardToZone("Forest", ai, ZoneType.Hand);
        addCards("Forest", 5, opponent);
        addCard("Tranquil Cove", opponent);

        game.getPhaseHandler().devModeSet(PhaseType.MAIN1, ai);
        game.getAction().checkStateEffects(true);

        AssertJUnit.assertFalse("AI should not spend Dust Bowl plus another land on a low-priority nonbasic",
                canPlayDestroyAbility(ai, dustBowl));
    }

    @Test
    public void testDustBowlCanAnswerHighPriorityLand() {
        Game game = initAndCreateGame();
        Player ai = game.getPlayers().get(1);
        Player opponent = game.getPlayers().get(0);

        Card dustBowl = addCard("Dust Bowl", ai);
        addCards("Forest", 5, ai);
        addCardToZone("Forest", ai, ZoneType.Hand);
        addCards("Forest", 5, opponent);
        addCards("Grizzly Bears", 3, opponent);
        addCard("Gaea's Cradle", opponent);

        game.getPhaseHandler().devModeSet(PhaseType.MAIN1, ai);
        game.getAction().checkStateEffects(true);

        AssertJUnit.assertTrue("AI should still spend Dust Bowl on a high-priority land",
                canPlayDestroyAbility(ai, dustBowl));
    }

    private boolean canPlayDestroyAbility(Player ai, Card source) {
        SpellAbility sa = findDestroyAbility(source);
        sa.setActivatingPlayer(ai);
        return SpellApiToAi.Converter.get(sa).canPlayWithSubs(ai, sa).willingToPlay();
    }

    private SpellAbility findDestroyAbility(Card card) {
        for (SpellAbility sa : card.getSpellAbilities()) {
            if (sa.getApi() == ApiType.Destroy) {
                return sa;
            }
        }
        return null;
    }
}
