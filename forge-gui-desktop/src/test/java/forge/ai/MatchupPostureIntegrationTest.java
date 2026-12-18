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

    @Test
    public void postureProtectsAClockFromRemovalWithoutChangingFlagOff() throws Exception {
        final Path profiles = Files.createTempDirectory("posture-integration");
        final Path off = profiles.resolve("PostureOff.ai");
        final Path on = profiles.resolve("PostureOn.ai");
        Files.write(off, ("MATCHUP_POSTURE=false\nCHANCE_TO_COUNTER_CMC_1=0\n"
                + "CHANCE_TO_COUNTER_CMC_2=0\n").getBytes(StandardCharsets.UTF_8));
        Files.write(on, ("MATCHUP_POSTURE=true\nCHANCE_TO_COUNTER_CMC_1=0\n"
                + "CHANCE_TO_COUNTER_CMC_2=0\n").getBytes(StandardCharsets.UTF_8));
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
        } finally {
            AiProfileUtil.loadAllProfiles(ForgeConstants.AI_PROFILE_DIR);
            Files.delete(off);
            Files.delete(on);
            Files.delete(profiles);
        }
    }

}
