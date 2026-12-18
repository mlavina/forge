package forge.ai.simulation;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;

import org.testng.AssertJUnit;
import org.testng.annotations.Test;

import forge.ai.AiProfileUtil;
import forge.ai.AITest;
import forge.ai.LobbyPlayerAi;
import forge.game.Game;
import forge.game.player.Player;
import forge.localinstance.properties.ForgeConstants;

public class MatchupPostureEvaluatorTest extends AITest {
    @Test
    public void loomingDefeatIncreasesLifePreservationRelativeToAggroPlan() throws Exception {
        final Path profiles = Files.createTempDirectory("posture-evaluator");
        final Path off = profiles.resolve("PostureOff.ai");
        final Path on = profiles.resolve("PostureOn.ai");
        Files.write(off, "MATCHUP_POSTURE=false\n".getBytes(StandardCharsets.UTF_8));
        Files.write(on, "MATCHUP_POSTURE=true\n".getBytes(StandardCharsets.UTF_8));
        try {
            AiProfileUtil.loadAllProfiles(profiles.toString());
            final Game game = initAndCreateGame();
            final Player ai = game.getPlayers().get(1);
            final Player opp = game.getPlayers().get(0);
            ai.setLife(7, null);
            opp.setLife(17, null);
            addCard("Air Elemental", opp);
            game.getAction().checkStateEffects(true);
            final FlatMonteCarloPicker.Config cfg = new FlatMonteCarloPicker.Config();
            cfg.plan = DeckPlan.of(DeckPlan.Archetype.AGGRO);
            cfg.strategicWeightPercent = 100;
            final LobbyPlayerAi lobby = (LobbyPlayerAi) ai.getLobbyPlayer();
            lobby.setAiProfile("PostureOff");
            final int baseline = StrategicEvaluator.adjust(ai, cfg);
            lobby.setAiProfile("PostureOn");
            final int safetyWeighted = StrategicEvaluator.adjust(ai, cfg);
            AssertJUnit.assertTrue("a looming lethal clock should lower the value of the damaged position",
                    safetyWeighted < baseline);
        } finally {
            AiProfileUtil.loadAllProfiles(ForgeConstants.AI_PROFILE_DIR);
            Files.delete(off);
            Files.delete(on);
            Files.delete(profiles);
        }
    }
}
