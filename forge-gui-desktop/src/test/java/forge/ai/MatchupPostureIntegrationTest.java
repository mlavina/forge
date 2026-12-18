package forge.ai;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;

import org.testng.AssertJUnit;
import org.testng.annotations.Test;

import forge.game.Game;
import forge.game.card.Card;
import forge.game.phase.PhaseType;
import forge.game.player.Player;
import forge.game.spellability.SpellAbility;
import forge.game.zone.ZoneType;
import forge.localinstance.properties.ForgeConstants;

public class MatchupPostureIntegrationTest extends AITest {
    private boolean countersThreatenedClock(final String profile) {
        final Game game = initAndCreateGame();
        final Player ai = game.getPlayers().get(1);
        final Player opp = game.getPlayers().get(0);
        ((LobbyPlayerAi) ai.getLobbyPlayer()).setAiProfile(profile);
        addCards("Island", 2, ai);
        final Card threat = addCard("Grizzly Bears", ai);
        threat.setSickness(false);
        opp.setLife(6, null);
        game.getPhaseHandler().devModeSet(PhaseType.MAIN1, opp);
        game.getAction().checkStateEffects(true);

        final Card removal = addCardToZone("Fatal Push", opp, ZoneType.Hand);
        final SpellAbility push = removal.getFirstSpellAbility();
        push.setActivatingPlayer(opp);
        push.setHostCard(game.getAction().moveToStack(removal, push));
        push.getTargets().add(threat);
        game.getStack().add(push);
        final SpellAbility counter = addCardToZone("Counterspell", ai, ZoneType.Hand).getFirstSpellAbility();
        counter.setActivatingPlayer(ai);
        return SpellApiToAi.Converter.get(counter).canPlayWithSubs(ai, counter).willingToPlay();
    }

    @Test
    public void postureProtectsAClockFromRemovalWithoutChangingFlagOff() throws Exception {
        final Path profiles = Files.createTempDirectory("posture-integration");
        final Path off = profiles.resolve("PostureOff.ai");
        final Path on = profiles.resolve("PostureOn.ai");
        Files.write(off, "MATCHUP_POSTURE=false\nCHANCE_TO_COUNTER_CMC_1=0\n".getBytes(StandardCharsets.UTF_8));
        Files.write(on, "MATCHUP_POSTURE=true\nCHANCE_TO_COUNTER_CMC_1=0\n".getBytes(StandardCharsets.UTF_8));
        try {
            AiProfileUtil.loadAllProfiles(profiles.toString());
            AssertJUnit.assertFalse("legacy decision passes", countersThreatenedClock("PostureOff"));
            AssertJUnit.assertTrue("posture protects the clock", countersThreatenedClock("PostureOn"));
        } finally {
            AiProfileUtil.loadAllProfiles(ForgeConstants.AI_PROFILE_DIR);
            Files.delete(off);
            Files.delete(on);
            Files.delete(profiles);
        }
    }

}
