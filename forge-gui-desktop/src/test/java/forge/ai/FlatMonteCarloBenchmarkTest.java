package forge.ai;

import org.testng.AssertJUnit;
import org.testng.annotations.Test;

public class FlatMonteCarloBenchmarkTest {
    @Test
    public void pairedGamesExchangeArmsWithoutChangingSeatDeckOrSeed() {
        for (int g = 0; g < 4; g++) {
            final FlatMonteCarloBenchmark.Assignment first = FlatMonteCarloBenchmark.assignment(g, 123, true);
            final FlatMonteCarloBenchmark.Assignment second = FlatMonteCarloBenchmark.assignment(g + 4, 123, true);
            AssertJUnit.assertEquals(first.seatSwap, second.seatSwap);
            AssertJUnit.assertEquals(first.deckSwap, second.deckSwap);
            AssertJUnit.assertFalse(first.armSwap);
            AssertJUnit.assertTrue(second.armSwap);
            AssertJUnit.assertEquals(first.seed, second.seed);
        }
        AssertJUnit.assertEquals(124, FlatMonteCarloBenchmark.assignment(8, 123, true).seed);
    }

    @Test
    public void missingDeckIsReportedBeforeStartingAGame() {
        try {
            FlatMonteCarloBenchmark.loadDeck("not-a-benchmark-deck.dck");
            AssertJUnit.fail("missing decks must fail explicitly");
        } catch (IllegalArgumentException expected) {
            AssertJUnit.assertTrue(expected.getMessage().contains("not-a-benchmark-deck.dck"));
        }
    }
}
