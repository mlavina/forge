package forge.ai.ability;

import forge.ai.AITest;
import forge.ai.ComputerUtil;
import forge.ai.PlayerControllerAi;
import forge.ai.SpellApiToAi;
import forge.ai.simulation.FlatMonteCarloPicker;
import forge.ai.simulation.MassRemoval;
import forge.game.Game;
import forge.game.ability.ApiType;
import forge.game.card.Card;
import forge.game.cost.CostSacrifice;
import forge.game.player.PlaySpellAbility;
import forge.game.player.Player;
import forge.game.spellability.SpellAbility;
import forge.game.zone.ZoneType;
import org.testng.AssertJUnit;
import org.testng.annotations.Test;

import java.util.List;

public class DamageAllAiTest extends AITest {
    private Game game;
    private Player ai;
    private Player opponent;
    private Card source;
    private SpellAbility damage;

    private void setUp(final int wellsprings) {
        game = initAndCreateGame();
        ai = game.getPlayers().get(1);
        opponent = game.getPlayers().get(0);
        source = addCard("Krark-Clan Shaman", ai);
        damage = source.getSpellAbilities().stream().filter(sa -> sa.getApi() == ApiType.DamageAll)
                .findFirst().orElseThrow();
        damage.setActivatingPlayer(ai);
        addCards("Ichor Wellspring", wellsprings, ai);
    }

    private void assertDecision(final boolean expected) {
        game.getAction().checkStateEffects(true);
        final boolean classic = SpellApiToAi.Converter.get(damage).canPlayWithSubs(ai, damage).willingToPlay();
        final boolean monteCarloCandidate = MassRemoval.worthOffering(ai, damage)
                && FlatMonteCarloPicker.isDiscoverable(damage);
        AssertJUnit.assertEquals("classic DamageAll heuristic", expected, classic);
        AssertJUnit.assertEquals("FlatMC mass-removal candidate gate", expected, monteCarloCandidate);
    }

    private void pendingActivation() {
        final SpellAbility pending = damage.copy(ai);
        pending.setActivatingPlayer(ai);
        game.getStack().add(pending);
    }

    private void boltAtSource() {
        final Card bolt = addCardToZone("Lightning Bolt", opponent, ZoneType.Hand);
        final SpellAbility spell = bolt.getFirstSpellAbility();
        spell.setActivatingPlayer(opponent);
        final Card onStack = game.getAction().moveToStack(bolt, spell);
        spell.setHostCard(onStack);
        spell.getTargets().add(source);
        game.getStack().add(spell);
    }

    private void creatureSpellOnStack() {
        final Card epicure = addCardToZone("Voldaren Epicure", opponent, ZoneType.Hand);
        final SpellAbility spell = epicure.getFirstSpellAbility();
        spell.setActivatingPlayer(opponent);
        final Card onStack = game.getAction().moveToStack(epicure, spell);
        spell.setHostCard(onStack);
        game.getStack().add(spell);
    }

    private int playDamageUntilPass(final boolean flatMc, final int expectedMaximum) {
        game.AI_FLAT_MONTE_CARLO = flatMc;
        game.AI_TIMEOUT = 10;
        fillLibrary(ai, 20);
        fillLibrary(opponent, 20);
        game.getPhaseHandler().devModeSet(forge.game.phase.PhaseType.MAIN1, ai);
        game.getAction().checkStateEffects(true);
        int activations = 0;
        for (int attempt = 0; attempt <= expectedMaximum; attempt++) {
            final List<SpellAbility> choices = ((PlayerControllerAi) ai.getController()).chooseSpellAbilityToPlay();
            if (choices == null || choices.isEmpty()) {
                break;
            }
            final SpellAbility choice = choices.get(0);
            AssertJUnit.assertSame("only the Shaman activation should be chosen", source, choice.getHostCard());
            AssertJUnit.assertTrue(PlaySpellAbility.playSpellAbility(ai.getController(), ai, choice));
            activations++;
        }
        return activations;
    }

    @Test
    public void oneActivationCoversFourOneToughnessCreaturesAndDoesNotRepeat() {
        setUp(3);
        addCards("Voldaren Epicure", 4, opponent);
        assertDecision(true);
        pendingActivation();
        assertDecision(false);
    }

    @Test
    public void removalResponseFiresOnceWhenSourceIsAlreadyDying() {
        setUp(2);
        addCards("Voldaren Epicure", 4, opponent);
        boltAtSource();
        assertDecision(true);
        pendingActivation();
        assertDecision(false);
    }

    @Test
    public void twoActivationsReachTheThreeTwoToughnessBreakpoint() {
        setUp(3);
        addCards("Grizzly Bears", 3, opponent);
        assertDecision(true);
        pendingActivation();
        assertDecision(true);
        pendingActivation();
        assertDecision(false);
    }

    @Test
    public void fiveActivationsReachFiveToughnessOnlyWhenAffordable() {
        setUp(4);
        addCards("Terrus Wurm", 3, opponent);
        assertDecision(false);

        addCard("Ichor Wellspring", ai);
        assertDecision(true);
    }

    @Test
    public void onePendingActivationCanBeFollowedByExactlyOneMore() {
        setUp(2);
        addCards("Grizzly Bears", 3, opponent);
        pendingActivation();
        assertDecision(true);
        pendingActivation();
        assertDecision(false);
    }

    @Test
    public void oneArtifactCannotPayForTheTwoDamageBreakpoint() {
        setUp(1);
        addCards("Grizzly Bears", 3, opponent);
        assertDecision(false);
    }

    @Test
    public void itKeepsTheOneForOneThresholdWithoutImmediateDanger() {
        setUp(2);
        addCard("Voldaren Epicure", opponent);
        assertDecision(false);
    }

    @Test
    public void threatenedSourceMakesOneForOneRemovalWorthRespondingTo() {
        setUp(1);
        addCard("Voldaren Epicure", opponent);
        boltAtSource();
        assertDecision(true);
    }

    @Test
    public void creatureSpellOnStackIsAllowedToResolveBeforeWiping() {
        setUp(1);
        addCard("Voldaren Epicure", opponent);
        creatureSpellOnStack();
        assertDecision(false);
    }

    @Test
    public void deathtouchMakesOneActivationLethalToLargerCreatures() {
        setUp(1);
        source.addIntrinsicKeyword("Deathtouch");
        addCards("Craw Wurm", 3, opponent);
        assertDecision(true);
    }

    @Test
    public void flyingCreaturesAreNotCountedAsDamageAllVictims() {
        setUp(2);
        addCards("Serra Angel", 3, opponent);
        assertDecision(false);
    }

    @Test
    public void sacrificeSelectionKeepsWellspringAheadOfArtifactLand() {
        setUp(1);
        addCard("Drossforge Bridge", ai);
        final String type = damage.getPayCosts().getCostPartByType(CostSacrifice.class).getType();
        final var sacrifices = ComputerUtil.chooseSacrificeType(ai, type, damage, null, false, 1,
                forge.game.card.CardCollection.EMPTY);
        AssertJUnit.assertNotNull(sacrifices);
        AssertJUnit.assertEquals(1, sacrifices.size());
        AssertJUnit.assertEquals("Ichor Wellspring", sacrifices.get(0).getName());
    }

    @Test
    public void cryptRatsDoesNotPayLethalLifeForAnUnprofitableSweep() {
        game = initAndCreateGame();
        ai = game.getPlayers().get(1);
        opponent = game.getPlayers().get(0);
        ai.setLife(1, null);
        final Card rats = addCard("Crypt Rats", ai);
        final SpellAbility ability = rats.getSpellAbilities().stream().filter(sa -> sa.getApi() == ApiType.DamageAll)
                .findFirst().orElseThrow();
        ability.setActivatingPlayer(ai);
        final boolean classic = SpellApiToAi.Converter.get(ability).canPlayWithSubs(ai, ability).willingToPlay();
        AssertJUnit.assertFalse("the player must not activate for X=1 at one life", classic);
    }

    @Test(timeOut = 180_000)
    public void classicAiActuallyStacksOnlyTheNecessaryActivations() {
        setUp(3);
        addCards("Grizzly Bears", 3, opponent);
        AssertJUnit.assertEquals(2, playDamageUntilPass(false, 2));
    }

    @Test(timeOut = 180_000)
    public void flatMcActuallyStacksOnlyTheNecessaryActivations() {
        setUp(3);
        addCards("Grizzly Bears", 3, opponent);
        AssertJUnit.assertEquals(2, playDamageUntilPass(true, 2));
    }

    @Test(timeOut = 180_000)
    public void classicAndFlatMcRespondOnceToBoltOnShaman() {
        setUp(2);
        addCards("Voldaren Epicure", 4, opponent);
        boltAtSource();
        AssertJUnit.assertEquals(1, playDamageUntilPass(false, 1));

        setUp(2);
        addCards("Voldaren Epicure", 4, opponent);
        boltAtSource();
        AssertJUnit.assertEquals(1, playDamageUntilPass(true, 1));
    }

    @Test(timeOut = 180_000)
    public void classicAndFlatMcDoNotRepeatAnAlreadyLethalActivation() {
        setUp(3);
        addCards("Voldaren Epicure", 4, opponent);
        AssertJUnit.assertEquals(1, playDamageUntilPass(false, 2));

        setUp(3);
        addCards("Voldaren Epicure", 4, opponent);
        AssertJUnit.assertEquals(1, playDamageUntilPass(true, 2));
    }

    @Test(timeOut = 180_000)
    public void classicAndFlatMcContinueWithTheSecondWellspringOnlyOnce() {
        setUp(2);
        addCards("Grizzly Bears", 3, opponent);
        AssertJUnit.assertEquals(2, playDamageUntilPass(false, 2));

        setUp(2);
        addCards("Grizzly Bears", 3, opponent);
        AssertJUnit.assertEquals(2, playDamageUntilPass(true, 2));
    }
}
