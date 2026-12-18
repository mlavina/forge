package forge.ai;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Random;

import org.testng.AssertJUnit;
import org.testng.annotations.Test;

import forge.game.Game;
import forge.game.card.Card;
import forge.game.combat.Combat;
import forge.game.phase.PhaseType;
import forge.game.player.Player;
import forge.game.zone.ZoneType;
import forge.localinstance.properties.ForgeConstants;
import forge.util.MyRandom;

public class MatchupPostureCombatTest extends AITest {
    private int attackers(final String profile) {
        Game game = initAndCreateGame();
        Player ai = game.getPlayers().get(1);
        Player opponent = game.getPlayers().get(0);
        ((LobbyPlayerAi) ai.getLobbyPlayer()).setAiProfile(profile);
        for (int i = 0; i < 2; i++) {
            addCard("Grizzly Bears", ai).setSickness(false);
            addCard("Grizzly Bears", opponent).setSickness(false);
        }
        for (int i = 0; i < 5; i++) {
            addCardToZone("Forest", opponent, ZoneType.Hand);
        }
        game.getPhaseHandler().devModeSet(PhaseType.COMBAT_DECLARE_ATTACKERS, ai);
        Combat combat = new Combat(ai);
        game.getPhaseHandler().setCombat(combat);
        AssertJUnit.assertEquals(MatchupPosture.Posture.MUST_PRESS,
                MatchupPosture.forOpponent(game, ai, opponent).posture);
        MyRandom.setRandom(new Random(55));
        new AiAttackController(ai).declareAttackers(combat);
        return combat.getAttackers().size();
    }

    private int blockers(final String profile, final int myLife, final int opponentLife, final int seed,
            final MatchupPosture.Posture expectedPosture) {
        Game game = initAndCreateGame();
        Player ai = game.getPlayers().get(1);
        Player opponent = game.getPlayers().get(0);
        ((LobbyPlayerAi) ai.getLobbyPlayer()).setAiProfile(profile);
        addCard("Grizzly Bears", ai).setSickness(false);
        addCard("Grizzly Bears", ai).setSickness(false);
        Card attacking = addCard("Grizzly Bears", opponent);
        attacking.setSickness(false);
        addCard("Craw Wurm", opponent).setSickness(false);
        ai.setLife(myLife, null);
        opponent.setLife(opponentLife, null);
        game.getPhaseHandler().devModeSet(PhaseType.COMBAT_DECLARE_BLOCKERS, opponent);
        Combat combat = new Combat(opponent);
        game.getPhaseHandler().setCombat(combat);
        combat.addAttacker(attacking, ai);
        AssertJUnit.assertEquals(expectedPosture, MatchupPosture.forOpponent(game, ai, opponent).posture);
        MyRandom.setRandom(new Random(seed));
        new AiBlockController(ai, false).assignBlockersForCombat(combat);
        return combat.getAllBlockers().size();
    }

    @Test
    public void postureChangesNonlethalAttacksAndTrades() throws Exception {
        Path profiles = Files.createTempDirectory("posture-combat");
        Path off = profiles.resolve("CombatPostureOff.ai");
        Path on = profiles.resolve("CombatPostureOn.ai");
        String settings = "\nENABLE_RANDOM_FAVORABLE_TRADES_ON_BLOCK=true"
                + "\nMIN_CHANCE_TO_RANDOMLY_TRADE_ON_BLOCK=50\nMAX_CHANCE_TO_RANDOMLY_TRADE_ON_BLOCK=50\n";
        Files.write(off, ("MATCHUP_POSTURE=false" + settings).getBytes(StandardCharsets.UTF_8));
        Files.write(on, ("MATCHUP_POSTURE=true" + settings).getBytes(StandardCharsets.UTF_8));
        Random originalRandom = MyRandom.getRandom();
        try {
            AiProfileUtil.loadAllProfiles(profiles.toString());
            AssertJUnit.assertEquals(0, attackers("CombatPostureOff"));
            AssertJUnit.assertEquals(2, attackers("CombatPostureOn"));
            AssertJUnit.assertEquals(0, blockers("CombatPostureOff", 12, 20, 5, MatchupPosture.Posture.STABILIZE));
            AssertJUnit.assertEquals(1, blockers("CombatPostureOn", 12, 20, 5, MatchupPosture.Posture.STABILIZE));
            AssertJUnit.assertEquals(1, blockers("CombatPostureOff", 20, 1, 1, MatchupPosture.Posture.PROTECT_LEAD));
            AssertJUnit.assertEquals(0, blockers("CombatPostureOn", 20, 1, 1, MatchupPosture.Posture.PROTECT_LEAD));
        } finally {
            MyRandom.setRandom(originalRandom);
            AiProfileUtil.loadAllProfiles(ForgeConstants.AI_PROFILE_DIR);
            Files.delete(off);
            Files.delete(on);
            Files.delete(profiles);
        }
    }
}
