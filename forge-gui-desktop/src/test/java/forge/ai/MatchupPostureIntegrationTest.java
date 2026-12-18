package forge.ai;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;

import org.testng.AssertJUnit;
import org.testng.annotations.Test;

import forge.ai.simulation.FlatMonteCarloPicker;
import forge.game.Game;
import forge.game.card.Card;
import forge.game.phase.PhaseType;
import forge.game.player.Player;
import forge.game.spellability.SpellAbility;
import forge.game.zone.ZoneType;
import forge.localinstance.properties.ForgeConstants;

public class MatchupPostureIntegrationTest extends AITest {
    private boolean countersThreatenedClock(final String profile, final String removalName) {
        return countersThreatenedClock(profile, removalName, false);
    }

    private boolean countersThreatenedClock(final String profile, final String removalName, final boolean targetWall) {
        final Game game = initAndCreateGame();
        final Player ai = game.getPlayers().get(1);
        final Player opp = game.getPlayers().get(0);
        ((LobbyPlayerAi) ai.getLobbyPlayer()).setAiProfile(profile);
        addCards("Island", 2, ai);
        final Card attacker = addCard("Grizzly Bears", ai);
        attacker.setSickness(false);
        final Card target = targetWall ? addCard("Wall of Razors", ai) : attacker;
        opp.setLife(6, null);
        game.getPhaseHandler().devModeSet(PhaseType.MAIN1, opp);
        game.getAction().checkStateEffects(true);

        final Card removal = addCardToZone(removalName, opp, ZoneType.Hand);
        final SpellAbility push = removal.getFirstSpellAbility();
        push.setActivatingPlayer(opp);
        push.setHostCard(game.getAction().moveToStack(removal, push));
        push.getTargets().add(target);
        game.getStack().add(push);
        final SpellAbility counter = addCardToZone("Counterspell", ai, ZoneType.Hand).getFirstSpellAbility();
        counter.setActivatingPlayer(ai);
        return SpellApiToAi.Converter.get(counter).canPlayWithSubs(ai, counter).willingToPlay();
    }

    private FlatMonteCarloPicker.Result reactiveClockProtection(final String profile) {
        final Game game = initAndCreateGame();
        game.AI_FLAT_MONTE_CARLO = true;
        game.AI_TIMEOUT = 10;
        final Player ai = game.getPlayers().get(1);
        final Player opp = game.getPlayers().get(0);
        ((LobbyPlayerAi) ai.getLobbyPlayer()).setAiProfile(profile);
        fillLibrary(ai, 20);
        fillLibrary(opp, 20);
        addCards("Island", 2, ai);
        final Card attacker = addCard("Grizzly Bears", ai);
        attacker.setSickness(false);
        opp.setLife(6, null);
        game.getPhaseHandler().devModeSet(PhaseType.MAIN1, opp);
        game.getAction().checkStateEffects(true);

        final Card removal = addCardToZone("Fatal Push", opp, ZoneType.Hand);
        final SpellAbility push = removal.getFirstSpellAbility();
        push.setActivatingPlayer(opp);
        push.setHostCard(game.getAction().moveToStack(removal, push));
        push.getTargets().add(attacker);
        game.getStack().add(push);
        addCardToZone("Counterspell", ai, ZoneType.Hand);
        final PlayerControllerAi controller = (PlayerControllerAi) ai.getController();
        controller.getAi().setFlatMonteCarloOverride(true);
        controller.chooseSpellAbilityToPlay();
        return controller.getAi().getLastFlatMonteCarloResult();
    }

    @Test
    public void postureProtectsAClockFromRemovalWithoutChangingFlagOff() throws Exception {
        final Path profiles = Files.createTempDirectory("posture-integration");
        final Path off = profiles.resolve("PostureOff.ai");
        final Path on = profiles.resolve("PostureOn.ai");
        final String settings = "\nCHANCE_TO_COUNTER_CMC_1=0\nCHANCE_TO_COUNTER_CMC_2=0\n"
                + "FLAT_MC_DISCOVERY=false\nFLAT_MC_DECISION_BUDGET_MS=3000\nFLAT_MC_TURN_BUDGET_MS=10000\n";
        Files.write(off, ("MATCHUP_POSTURE=false" + settings).getBytes(StandardCharsets.UTF_8));
        Files.write(on, ("MATCHUP_POSTURE=true" + settings).getBytes(StandardCharsets.UTF_8));
        try {
            AiProfileUtil.loadAllProfiles(profiles.toString());
            for (String removal : new String[] { "Fatal Push", "Swords to Plowshares" }) {
                AssertJUnit.assertFalse("legacy decision passes " + removal,
                        countersThreatenedClock("PostureOff", removal));
                AssertJUnit.assertTrue("posture protects the clock from " + removal,
                        countersThreatenedClock("PostureOn", removal));
            }
            AssertJUnit.assertFalse("a temporary blink is not treated as permanent removal",
                    countersThreatenedClock("PostureOn", "Otherworldly Journey"));
            AssertJUnit.assertFalse("a defender is not treated as part of the attacking clock",
                    countersThreatenedClock("PostureOn", "Fatal Push", true));
            AssertJUnit.assertNull("without posture and discovery there is no response to evaluate",
                    reactiveClockProtection("PostureOff"));
            final FlatMonteCarloPicker.Result result = reactiveClockProtection("PostureOn");
            AssertJUnit.assertNotNull("clock-protection counter reaches reactive Monte Carlo", result);
            AssertJUnit.assertTrue("reactive Monte Carlo evaluated a response", result.candidatesEvaluated > 0);
        } finally {
            AiProfileUtil.loadAllProfiles(ForgeConstants.AI_PROFILE_DIR);
            Files.delete(off);
            Files.delete(on);
            Files.delete(profiles);
        }
    }

}
