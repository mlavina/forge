package forge.ai.ability;

import forge.ai.AITest;
import forge.ai.ComputerUtil;
import forge.ai.PlayerControllerAi;
import forge.ai.SpellApiToAi;
import forge.ai.simulation.FlatMonteCarloPicker;
import forge.ai.simulation.MassRemoval;
import forge.game.Game;
import forge.game.ability.AbilityFactory;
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
        spellTargeting("Lightning Bolt", source);
    }

    private void spellTargeting(final String name, final Card target) {
        final Card card = addCardToZone(name, opponent, ZoneType.Hand);
        final SpellAbility spell = card.getFirstSpellAbility();
        spell.setActivatingPlayer(opponent);
        final Card onStack = game.getAction().moveToStack(card, spell);
        spell.setHostCard(onStack);
        spell.getTargets().add(target);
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
    public void selfSacrificeAndLimitedAbilitiesUseExistingHeuristic() {
        setUp(0);
        final Card colossus = addCard("Bloodfire Colossus", ai);
        final SpellAbility sacrifice = colossus.getSpellAbilities().stream()
                .filter(sa -> sa.getApi() == ApiType.DamageAll).findFirst().orElseThrow();
        AssertJUnit.assertFalse("a self-sacrifice is not repeatable", RepeatableDamage.isApplicable(sacrifice));
        final Card wisps = addCard("Withering Wisps", ai);
        final SpellAbility limited = wisps.getSpellAbilities().stream()
                .filter(sa -> sa.getApi() == ApiType.DamageAll).findFirst().orElseThrow();
        AssertJUnit.assertFalse("limited activations need their own planning", RepeatableDamage.isApplicable(limited));
    }

    @Test
    public void aProtectedSourceIsNotDiscountedAsDyingToBolt() {
        setUp(1);
        source.addIntrinsicKeyword("Indestructible");
        addCard("Voldaren Epicure", opponent);
        boltAtSource();
        assertDecision(false);
    }

    @Test
    public void aPumpResolvingBeforeBoltKeepsTheSourceFromBeingDiscounted() {
        setUp(1);
        addCard("Voldaren Epicure", opponent);
        boltAtSource();
        spellTargeting("Giant Growth", source);
        assertDecision(false);
    }

    @Test
    public void multipleDamageSpellsCanStillKillTheSourceAfterAPump() {
        setUp(1);
        addCard("Voldaren Epicure", opponent);
        boltAtSource();
        boltAtSource();
        spellTargeting("Giant Growth", source);
        assertDecision(true);
    }

    @Test
    public void lethalToughnessReductionMakesTheSourceThreatened() {
        setUp(1);
        addCard("Voldaren Epicure", opponent);
        spellTargeting("Disfigure", source);
        assertDecision(true);
    }

    @Test
    public void aDebuffDoesNotInvalidateAlreadyLethalPendingDamage() {
        setUp(2);
        final Card target = addCard("Voldaren Epicure", opponent);
        addCards("Voldaren Epicure", 3, opponent);
        pendingActivation();
        spellTargeting("Disfigure", target);
        assertDecision(false);
    }

    @Test
    public void pendingDamageStillLethalAfterPumpDoesNotNeedAnotherActivation() {
        setUp(1);
        final Card target = addCard("Voldaren Epicure", opponent);
        for (int i = 0; i < 4; i++) {
            pendingActivation();
        }
        spellTargeting("Giant Growth", target);
        assertDecision(false);
    }

    @Test
    public void aPumpAbovePendingDamageDoesNotSaveTheOtherCreatures() {
        setUp(2);
        final Card target = addCard("Grizzly Bears", opponent);
        addCards("Grizzly Bears", 2, opponent);
        pendingActivation();
        spellTargeting("Giant Growth", target);
        assertDecision(true);
    }

    @Test
    public void aPumpCanBeAnsweredWithMultipleActivationsBeforeItResolves() {
        setUp(2);
        final Card target = addCard("Grizzly Bears", opponent);
        addCards("Grizzly Bears", 2, opponent);
        spellTargeting("Giant Growth", target);
        assertDecision(true);
    }

    @Test
    public void deathtouchCanKillABigCreatureBeforeItsPumpResolves() {
        setUp(1);
        source.addIntrinsicKeyword("Deathtouch");
        final Card target = addCard("Colossal Dreadmaw", opponent);
        addCards("Colossal Dreadmaw", 2, opponent);
        spellTargeting("Giant Growth", target);
        assertDecision(true);
    }

    @Test
    public void sourceDeathIsChargedOnlyOnce() {
        setUp(1);
        addCards("Voldaren Epicure", 3, opponent);
        assertDecision(true);
    }

    @Test
    public void optionalPaidDeathDrawIsNotTreatedAsFree() {
        setUp(0);
        AssertJUnit.assertFalse(RepeatableDamage.hasDeathDraw(addCard("Nihil Spellbomb", ai)));
        AssertJUnit.assertFalse(RepeatableDamage.hasDeathDraw(addCard("Grim Haruspex", ai)));
        AssertJUnit.assertFalse(RepeatableDamage.hasDeathDraw(addCard("Rushing-Tide Zubera", ai)));
        AssertJUnit.assertTrue(RepeatableDamage.hasDeathDraw(addCard("Ichor Wellspring", ai)));
    }

    @Test
    public void fallbackCanStillEvaluateSelfSacrificeRemoval() {
        setUp(0);
        final Card colossus = addCard("Bloodfire Colossus", ai);
        final SpellAbility ability = colossus.getSpellAbilities().stream()
                .filter(sa -> sa.getApi() == ApiType.DamageAll).findFirst().orElseThrow();
        ability.setActivatingPlayer(ai);
        addCard("Mountain", ai);
        addCards("Craw Wurm", 6, opponent);
        game.getAction().checkStateEffects(true);
        final var decision = new DamageAllAi().checkApiLogic(ai, ability);
        AssertJUnit.assertTrue(decision.toString(), decision.willingToPlay());
    }

    @Test
    public void mixedManaAndSacrificeIsNotTreatedAsIndependentlyAffordable() {
        setUp(0);
        final SpellAbility mixed = AbilityFactory.getAbility(
                "AB$ DamageAll | Cost$ R Sac<1/Artifact> | ValidCards$ Creature.withoutFlying | NumDmg$ 1", source);
        mixed.setActivatingPlayer(ai);
        AssertJUnit.assertFalse("combined costs need coordinated payment", RepeatableDamage.isApplicable(mixed));
    }

    @Test
    public void aSacrificePreferenceForTheSourceDoesNotHideSafeFodder() {
        setUp(0);
        source = addCard("Myr Retriever", ai);
        source.setSVar("SacMe", "99");
        damage = AbilityFactory.getAbility(
                "AB$ DamageAll | Cost$ Sac<1/Artifact> | ValidCards$ Creature.withoutFlying | NumDmg$ 1", source);
        damage.setActivatingPlayer(ai);
        addCard("Ichor Wellspring", ai);
        addCards("Voldaren Epicure", 4, opponent);
        assertDecision(true);
    }

    @Test
    public void aSacrificedCreatureIsNotAlsoCountedAsSweepCollateral() {
        setUp(0);
        addCard("Myr Retriever", ai);
        addCard("Ragavan, Nimble Pilferer", opponent);
        boltAtSource();
        assertDecision(true);
    }

    @Test
    public void pendingPlayerDamagePreventsLethalFollowUp() {
        game = initAndCreateGame();
        ai = game.getPlayers().get(1);
        opponent = game.getPlayers().get(0);
        ai.setLife(2, null);
        source = addCard("Pestilence", ai);
        damage = source.getSpellAbilities().stream().filter(sa -> sa.getApi() == ApiType.DamageAll)
                .findFirst().orElseThrow();
        damage.setActivatingPlayer(ai);
        addCards("Swamp", 3, ai);
        addCards("Grizzly Bears", 3, opponent);
        pendingActivation();
        assertDecision(false);
    }

    @Test
    public void opponentOnlyDamageDoesNotThreatenTheAi() {
        game = initAndCreateGame();
        ai = game.getPlayers().get(1);
        opponent = game.getPlayers().get(0);
        ai.setLife(1, null);
        source = addCard("Pestilence", ai);
        damage = AbilityFactory.getAbility(
                "AB$ DamageAll | Cost$ B | ValidCards$ Creature | ValidPlayers$ Opponent | NumDmg$ 1", source);
        damage.setActivatingPlayer(ai);
        addCard("Swamp", ai);
        addCards("Voldaren Epicure", 4, opponent);
        assertDecision(true);
    }

    @Test
    public void infectDamagesPlayersWithPoisonRatherThanLifeLoss() {
        game = initAndCreateGame();
        ai = game.getPlayers().get(1);
        opponent = game.getPlayers().get(0);
        ai.setLife(1, null);
        source = addCard("Pestilence", ai);
        source.addIntrinsicKeyword("Infect");
        damage = source.getSpellAbilities().stream().filter(sa -> sa.getApi() == ApiType.DamageAll)
                .findFirst().orElseThrow();
        damage.setActivatingPlayer(ai);
        addCards("Swamp", 3, ai);
        addCards("Grizzly Bears", 3, opponent);
        assertDecision(true);
    }

    @Test
    public void pendingPoisonDamagePreventsASuicidalFollowUp() {
        game = initAndCreateGame();
        ai = game.getPlayers().get(1);
        opponent = game.getPlayers().get(0);
        ai.setPoisonCounters(8, opponent);
        source = addCard("Pestilence", ai);
        source.addIntrinsicKeyword("Infect");
        damage = source.getSpellAbilities().stream().filter(sa -> sa.getApi() == ApiType.DamageAll)
                .findFirst().orElseThrow();
        damage.setActivatingPlayer(ai);
        addCards("Swamp", 3, ai);
        addCards("Grizzly Bears", 3, opponent);
        pendingActivation();
        assertDecision(false);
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
    public void witherKillsIndestructibleCreaturesByReducingToughness() {
        setUp(3);
        for (int i = 0; i < 3; i++) {
            addCard("Grizzly Bears", opponent).addIntrinsicKeyword("Indestructible");
        }
        assertDecision(false);
        source.addIntrinsicKeyword("Wither");
        assertDecision(true);
        pendingActivation();
        assertDecision(true);
        pendingActivation();
        assertDecision(false);
    }

    @Test
    public void pendingWitherMakesAnIndestructibleSourceDyingAnyway() {
        setUp(1);
        source.addIntrinsicKeyword("Wither");
        source.addIntrinsicKeyword("Indestructible");
        addCard("Grizzly Bears", opponent);
        pendingActivation();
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
        addCard("Swamp", ai);
        addCards("Grizzly Bears", 3, opponent);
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

    @Test(timeOut = 180_000)
    public void paidActivationsResolveAndRemoveTheBoardInBothModes() {
        for (boolean flatMc : new boolean[] {false, true}) {
            setUp(3);
            addCards("Grizzly Bears", 3, opponent);
            AssertJUnit.assertEquals(2, playDamageUntilPass(flatMc, 2));
            AssertJUnit.assertEquals(1, countCardsWithName(game, "Ichor Wellspring"));
            resolveStack();
            AssertJUnit.assertEquals(0, countCardsWithName(game, "Grizzly Bears"));
            AssertJUnit.assertEquals(0, countCardsWithName(game, "Krark-Clan Shaman"));
        }
    }

    @Test(timeOut = 180_000)
    public void castsShamanAndStacksOnlyTheNecessaryActivationsInBothModes() {
        for (boolean flatMc : new boolean[] {false, true}) {
            for (int enemyToughness : new int[] {1, 2}) {
                game = initAndCreateGame();
                ai = game.getPlayers().get(1);
                opponent = game.getPlayers().get(0);
                game.AI_FLAT_MONTE_CARLO = flatMc;
                game.AI_TIMEOUT = 10;
                ((PlayerControllerAi) ai.getController()).getAi().setFlatMonteCarloOverride(flatMc);
                fillLibrary(ai, 20);
                fillLibrary(opponent, 20);
                game.getPhaseHandler().devModeSet(forge.game.phase.PhaseType.MAIN2, ai);
                addCardToZone("Krark-Clan Shaman", ai, ZoneType.Hand);
                addCard("Mountain", ai);
                addCards("Ichor Wellspring", 3, ai);
                final String enemy = enemyToughness == 1 ? "Voldaren Epicure" : "Grizzly Bears";
                addCards(enemy, enemyToughness == 1 ? 4 : 3, opponent);
                game.getAction().checkStateEffects(true);

                final List<SpellAbility> cast = ((PlayerControllerAi) ai.getController()).chooseSpellAbilityToPlay();
                AssertJUnit.assertNotNull("Shaman should be cast", cast);
                AssertJUnit.assertFalse("Shaman should be cast", cast.isEmpty());
                AssertJUnit.assertEquals("Krark-Clan Shaman", cast.get(0).getHostCard().getName());
                AssertJUnit.assertTrue(cast.get(0).isSpell());
                AssertJUnit.assertTrue(PlaySpellAbility.playSpellAbility(ai.getController(), ai, cast.get(0)));
                resolveStack();
                source = findCardWithName(game, "Krark-Clan Shaman");
                AssertJUnit.assertNotNull(source);
                damage = source.getSpellAbilities().stream().filter(sa -> sa.getApi() == ApiType.DamageAll)
                        .findFirst().orElseThrow();
                damage.setActivatingPlayer(ai);
                AssertJUnit.assertEquals(enemyToughness, playDamageUntilPass(flatMc, enemyToughness));
                AssertJUnit.assertEquals(3 - enemyToughness, countCardsWithName(game, "Ichor Wellspring"));
                resolveStack();
                AssertJUnit.assertEquals(0, countCardsWithName(game, enemy));
            }
        }
    }

    @Test(timeOut = 180_000)
    public void paidActivationsResolveBeforeThePumpInBothModes() {
        for (boolean flatMc : new boolean[] {false, true}) {
            setUp(2);
            final Card target = addCard("Grizzly Bears", opponent);
            addCards("Grizzly Bears", 2, opponent);
            spellTargeting("Giant Growth", target);
            AssertJUnit.assertEquals(2, playDamageUntilPass(flatMc, 2));
            resolveStack();
            AssertJUnit.assertEquals(0, countCardsWithName(game, "Grizzly Bears"));
        }
    }

    @Test(timeOut = 180_000)
    public void paidWitherActivationsRemoveIndestructibleCreaturesInBothModes() {
        for (boolean flatMc : new boolean[] {false, true}) {
            setUp(3);
            source.addIntrinsicKeyword("Wither");
            for (int i = 0; i < 3; i++) {
                addCard("Grizzly Bears", opponent).addIntrinsicKeyword("Indestructible");
            }
            AssertJUnit.assertEquals(2, playDamageUntilPass(flatMc, 2));
            resolveStack();
            AssertJUnit.assertEquals(0, countCardsWithName(game, "Grizzly Bears"));
        }
    }

    @Test(timeOut = 180_000)
    public void infectChooserActuallyStacksActivationsInBothModes() {
        for (boolean flatMc : new boolean[] {false, true}) {
            game = initAndCreateGame();
            ai = game.getPlayers().get(1);
            opponent = game.getPlayers().get(0);
            ai.setLife(1, null);
            source = addCard("Pestilence", ai);
            source.addIntrinsicKeyword("Infect");
            damage = source.getSpellAbilities().stream().filter(sa -> sa.getApi() == ApiType.DamageAll)
                    .findFirst().orElseThrow();
            damage.setActivatingPlayer(ai);
            addCards("Swamp", 3, ai);
            addCards("Grizzly Bears", 3, opponent);
            AssertJUnit.assertEquals("flatMc=" + flatMc, 2, playDamageUntilPass(flatMc, 2));
            resolveStack();
            AssertJUnit.assertEquals(1, ai.getLife());
            AssertJUnit.assertEquals(2, ai.getPoisonCounters());
            AssertJUnit.assertEquals(0, countCardsWithName(game, "Grizzly Bears"));
        }
    }

    private void resolveStack() {
        int resolutions = 0;
        while (!game.getStack().isEmpty() && resolutions++ < 10) {
            game.getStack().resolveStack();
            game.getAction().checkStateEffects(true);
        }
        AssertJUnit.assertTrue("stack must finish resolving", game.getStack().isEmpty());
    }
}
