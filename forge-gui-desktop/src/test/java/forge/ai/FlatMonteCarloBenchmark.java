package forge.ai;

import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.StandardCopyOption;
import java.util.ArrayList;
import java.util.EnumSet;
import java.util.List;
import java.util.Random;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;

import org.testng.annotations.Test;

import forge.ai.simulation.FlatMonteCarloStats;
import forge.deck.Deck;
import forge.deck.io.DeckSerializer;
import forge.game.Game;
import forge.game.GameRules;
import forge.game.GameType;
import forge.game.Match;
import forge.game.player.Player;
import forge.game.player.RegisteredPlayer;
import forge.localinstance.properties.ForgeConstants;
import forge.util.MyRandom;

/**
 * Opt-in A/B benchmark for the flat Monte Carlo AI: plays real AI against AI games with two different AI "arms" and
 * reports win rates and what the Monte Carlo decisions cost. It does nothing unless {@code -Dflatmc.bench=true} is set,
 * so it never slows down the normal test run.
 * <p>
 * Arms: {@code H} the plain heuristic AI, {@code MCorig} Monte Carlo as first proposed (no pruning, mana-cost-only
 * hold values, fixed playout length, no target variants), {@code MCnew} Monte Carlo with the refinements, and
 * {@code MCnoTV} the refinements without trying other targets, {@code MCmax} the refinements at the maximum
 * (desktop) strength, {@code MCnoResp} and {@code MCmaxNoResp} are MCnew and MCmax with the opponent never answering
 * inside a rollout. {@code Hposture} and {@code MCposture} enable the experimental matchup posture in otherwise
 * identical heuristic and MCnew profiles.
 * <p>
 * Every pair of decks is played in blocks of four games in which both the deck each arm plays and the seat (who goes
 * first) alternate, so that neither a lopsided matchup nor the first player advantage can favour an arm. A few hundred
 * games are needed to see a difference of a few percent: 64 games have a 95% interval of about +-12 points.
 *
 * <pre>
 * mvn -pl forge-gui-desktop -am test -Dtest=FlatMonteCarloBenchmark -Dflatmc.bench=true \
 *     -Dflatmc.arms=H,MCnew -Dflatmc.games=16 -Dflatmc.decks=deckA.dck,deckB.dck,deckC.dck,deckD.dck
 * </pre>
 * Decks are paired in the order given (A against B, C against D, ...). Options: {@code flatmc.games} (multiple of
 * four, default 8), {@code flatmc.timeout} seconds per game (default 150),
 * {@code flatmc.seed} (default 1000), {@code flatmc.budget=fixed} to take the time budget out of the picture so that
 * results do not depend on how busy the machine is. Set {@code flatmc.paired=true} to play blocks of eight:
 * both seat and deck assignments are repeated with the arms exchanged and the same seed. Timeouts and errors fail
 * the run rather than being reported as draws. The last lines of every matchup are the
 * {@code FLATMC-STATS} lines of {@link FlatMonteCarloStats}.
 */
public class FlatMonteCarloBenchmark extends AITest {

    private static final class Arm {
        final String label;
        final String profile;
        final Boolean monteCarlo;
        final Boolean max;

        Arm(final String label, final String profile, final Boolean monteCarlo) {
            this(label, profile, monteCarlo, Boolean.FALSE);
        }

        Arm(final String label, final String profile, final Boolean monteCarlo, final Boolean max) {
            this.label = label;
            this.profile = profile;
            this.monteCarlo = monteCarlo;
            this.max = max;
        }
    }

    static final class Assignment {
        final boolean seatSwap;
        final boolean deckSwap;
        final boolean armSwap;
        final long seed;

        private Assignment(final int game, final long seed0, final boolean paired) {
            seatSwap = game % 2 == 1;
            deckSwap = game / 2 % 2 == 1;
            armSwap = paired && game / 4 % 2 == 1;
            seed = seed0 + (paired ? game / 8 : game);
        }
    }

    static Assignment assignment(final int game, final long seed0, final boolean paired) {
        return new Assignment(game, seed0, paired);
    }

    static Deck loadDeck(final String path) {
        final File file = new File(path);
        if (!file.isFile()) {
            throw new IllegalArgumentException("Benchmark deck file does not exist: " + file.getAbsolutePath());
        }
        final Deck deck = DeckSerializer.fromFile(file);
        if (deck == null) {
            throw new IllegalArgumentException("Could not load benchmark deck: " + file.getAbsolutePath());
        }
        return deck;
    }

    private static Arm arm(final String name) {
        switch (name) {
            case "H":
                return new Arm("H", "Default", false);
            case "Hposture":
                return new Arm("Hposture", "Posture", false);
            case "MCorig":
                return new Arm("MCorig", "FlatMcOrig", true);
            case "MCnoTV":
                return new Arm("MCnoTV", "FlatMcNoTargets", true);
            case "MCnew":
                return new Arm("MCnew", "FlatMcNew", true);
            case "MCposture":
                return new Arm("MCposture", "FlatMcPosture", true);
            case "MCmax":
                return new Arm("MCmax", "FlatMcNew", true, true);
            case "MCnoResp":
                return new Arm("MCnoResp", "FlatMcNoResponses", true);
            case "MCmaxNoResp":
                return new Arm("MCmaxNoResp", "FlatMcNoResponses", true, true);
            default:
                throw new IllegalArgumentException("unknown arm " + name
                        + " (use H, Hposture, MCorig, MCnoTV, MCnew, MCposture, MCmax, MCnoResp or MCmaxNoResp)");
        }
    }

    /** Copies the shipped profiles and adds the arms as profiles of their own; returns the directory. */
    private static File writeProfiles() throws IOException {
        final File dir = Files.createTempDirectory("flatmc-profiles").toFile();
        final File[] shipped = new File(ForgeConstants.AI_PROFILE_DIR).listFiles((d, n) -> n.endsWith(".ai"));
        if (shipped != null) {
            for (final File f : shipped) {
                Files.copy(f.toPath(), new File(dir, f.getName()).toPath(), StandardCopyOption.REPLACE_EXISTING);
            }
        }
        final String base = new String(Files.readAllBytes(new File(ForgeConstants.AI_PROFILE_DIR, "Default.ai").toPath()),
                StandardCharsets.UTF_8);
        String extra = "";
        if ("fixed".equals(System.getProperty("flatmc.budget"))) {
            extra = "\nFLAT_MC_DECISION_BUDGET_MS=10000\nFLAT_MC_TURN_BUDGET_MS=60000\n";
        }
        final String orig = "\nFLAT_MC_PRUNING=false\nFLAT_MC_CATEGORY_HOLD=false\nFLAT_MC_ADAPTIVE_PLAYOUT=false"
                + "\nFLAT_MC_EXTRA_ROUNDS=0\nFLAT_MC_TARGET_VARIANTS=0\n";
        Files.write(new File(dir, "FlatMcOrig.ai").toPath(), (base + orig + extra).getBytes(StandardCharsets.UTF_8));
        Files.write(new File(dir, "FlatMcNoTargets.ai").toPath(),
                (base + "\nFLAT_MC_TARGET_VARIANTS=0\n" + extra).getBytes(StandardCharsets.UTF_8));
        Files.write(new File(dir, "FlatMcNoResponses.ai").toPath(),
                (base.replace("FLAT_MC_OPPONENT_RESPONSES=true", "FLAT_MC_OPPONENT_RESPONSES=false")
                        + "\nFLAT_MC_OPPONENT_RESPONSES=false\n" + extra).getBytes(StandardCharsets.UTF_8));
        Files.write(new File(dir, "FlatMcNew.ai").toPath(), (base + extra).getBytes(StandardCharsets.UTF_8));
        Files.write(new File(dir, "Posture.ai").toPath(), (base + "\nMATCHUP_POSTURE=true\n").getBytes(StandardCharsets.UTF_8));
        Files.write(new File(dir, "FlatMcPosture.ai").toPath(),
                (base + extra + "\nMATCHUP_POSTURE=true\n").getBytes(StandardCharsets.UTF_8));
        return dir;
    }

    /** @return 0 if the first seat won, 1 if the second did, -1 for an actual draw. */
    private static int play(final ExecutorService pool, final Deck[] decks, final Arm[] arms, final long seed,
                            final int timeoutSeconds, final int[] turnsOut) throws InterruptedException {
        MyRandom.setRandom(new Random(seed));
        final List<RegisteredPlayer> players = new ArrayList<>();
        for (int i = 0; i < 2; i++) {
            final LobbyPlayerAi lobby = new LobbyPlayerAi("P" + i + "-" + arms[i].label, null);
            lobby.setAiProfile(arms[i].profile);
            final RegisteredPlayer rp = new RegisteredPlayer(decks[i]);
            rp.setPlayer(lobby);
            players.add(rp);
        }
        final GameRules rules = new GameRules(GameType.Constructed);
        rules.setAppliedVariants(EnumSet.of(GameType.Constructed));
        rules.setSimTimeout(timeoutSeconds);
        final Match match = new Match(rules, players, "flatmc-benchmark");
        final Game game = match.createGame();
        game.setNoGUIUser();
        game.AI_FLAT_MONTE_CARLO = false;
        for (final Player p : game.getPlayers()) {
            final int idx = p.getName().startsWith("P0") ? 0 : 1;
            ((PlayerControllerAi) p.getController()).getAi().setFlatMonteCarloOverride(arms[idx].monteCarlo);
            ((PlayerControllerAi) p.getController()).getAi().setFlatMonteCarloMaxOverride(arms[idx].max);
        }
        final Future<?> running = pool.submit(() -> {
            MyRandom.setRandom(new Random(seed));
            match.startGame(game);
        });
        try {
            running.get(timeoutSeconds, TimeUnit.SECONDS);
        } catch (final TimeoutException e) {
            running.cancel(true);
            throw new IllegalStateException("benchmark game timed out: seed=" + seed, e);
        } catch (final ExecutionException e) {
            throw new IllegalStateException("benchmark game failed: seed=" + seed, e.getCause());
        }
        turnsOut[0] = game.getPhaseHandler().getTurn();
        if (game.getOutcome() == null) {
            throw new IllegalStateException("benchmark game produced no outcome: seed=" + seed);
        }
        if (game.getOutcome().isDraw()) {
            return -1;
        }
        return game.getOutcome().getWinningLobbyPlayer().getName().startsWith("P0") ? 0 : 1;
    }

    @Test(timeOut = 24L * 3_600_000)
    public void benchmark() throws Exception {
        if (!Boolean.getBoolean("flatmc.bench")) {
            return;
        }
        final String[] armNames = System.getProperty("flatmc.arms", "H,MCnew").split(",");
        if (armNames.length != 2) {
            throw new IllegalArgumentException("give exactly two benchmark arms");
        }
        final Arm armA = arm(armNames[0].trim());
        final Arm armB = arm(armNames[1].trim());
        final int games = Integer.getInteger("flatmc.games", 8);
        final int timeout = Integer.getInteger("flatmc.timeout", 150);
        final long seed0 = Long.getLong("flatmc.seed", 1000L);
        final boolean paired = Boolean.getBoolean("flatmc.paired");
        final String[] deckFiles = System.getProperty("flatmc.decks", "").split(",");
        if (deckFiles.length < 2) {
            throw new IllegalArgumentException("give at least two decks with -Dflatmc.decks=a.dck,b.dck");
        }
        if (deckFiles.length % 2 != 0 || games <= 0 || games % (paired ? 8 : 4) != 0 || timeout <= 0) {
            throw new IllegalArgumentException("use deck pairs, a positive timeout and a positive game count divisible by "
                    + (paired ? 8 : 4));
        }

        final File profiles = writeProfiles();
        final ExecutorService pool = Executors.newCachedThreadPool(r -> {
            final Thread t = new Thread(null, r, "flatmc-game", 64L << 20);
            t.setDaemon(true);
            return t;
        });
        AiProfileUtil.loadAllProfiles(profiles.getPath());
        try {
            System.out.println("CONFIG arms=" + armA.label + "," + armB.label + " games=" + games
                    + " seed=" + seed0 + " paired=" + paired + " timeout=" + timeout);
            for (int d = 0; d + 1 < deckFiles.length; d += 2) {
                final Deck deckA = loadDeck(deckFiles[d].trim());
                final Deck deckB = loadDeck(deckFiles[d + 1].trim());
                FlatMonteCarloStats.reset();
                int winsA = 0;
                int winsB = 0;
                int draws = 0;
                int turnsTotal = 0;
                int gamesWithRolloutFailures = 0;
                final long t0 = System.nanoTime();
                for (int g = 0; g < games; g++) {
                    final Assignment assignment = assignment(g, seed0, paired);
                    final boolean seatSwap = assignment.seatSwap;
                    final boolean deckSwap = assignment.deckSwap;
                    final boolean armSwap = assignment.armSwap;
                    final long seed = assignment.seed;
                    final Deck ofA = deckSwap ? deckB : deckA;
                    final Deck ofB = deckSwap ? deckA : deckB;
                    final Arm armOfA = armSwap ? armB : armA;
                    final Arm armOfB = armSwap ? armA : armB;
                    final int[] turns = new int[1];
                    final int failuresBefore = FlatMonteCarloStats.getFailureCount();
                    final int r = seatSwap
                            ? play(pool, new Deck[] { ofB, ofA }, new Arm[] { armOfB, armOfA }, seed, timeout, turns)
                            : play(pool, new Deck[] { ofA, ofB }, new Arm[] { armOfA, armOfB }, seed, timeout, turns);
                    final int deckWinner = r < 0 ? -1 : seatSwap ? 1 - r : r;
                    final int w = deckWinner < 0 ? -1 : armSwap ? 1 - deckWinner : deckWinner;
                    if (w < 0) {
                        draws++;
                    } else if (w == 0) {
                        winsA++;
                    } else {
                        winsB++;
                    }
                    turnsTotal += turns[0];
                    final int failures = FlatMonteCarloStats.getFailureCount() - failuresBefore;
                    if (failures > 0) {
                        gamesWithRolloutFailures++;
                    }
                    System.out.println("GAME " + ofA.getName() + " (" + armOfA.label + ") vs " + ofB.getName()
                            + " (" + armOfB.label + ") g" + g + " seed=" + seed + " seatSwap=" + seatSwap + " winner="
                            + (w < 0 ? "draw" : w == 0 ? armA.label : armB.label) + " turns=" + turns[0]
                            + " rolloutFailures=" + failures);
                }
                System.out.println("MATCHUP " + deckA.getName() + " vs " + deckB.getName() + " " + armA.label + "=" + winsA
                        + " " + armB.label + "=" + winsB + " draws=" + draws + " games=" + games + " avgTurns="
                        + turnsTotal / (double) games + " gamesWithRolloutFailures=" + gamesWithRolloutFailures
                        + " totalMs=" + TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - t0));
                System.out.println(FlatMonteCarloStats.summary());
            }
        } finally {
            pool.shutdownNow();
            AiProfileUtil.loadAllProfiles(ForgeConstants.AI_PROFILE_DIR);
        }
    }
}
