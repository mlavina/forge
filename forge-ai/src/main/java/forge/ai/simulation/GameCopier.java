package forge.ai.simulation;

import com.google.common.collect.*;
import forge.LobbyPlayer;
import forge.ai.AIOption;
import forge.ai.LobbyPlayerAi;
import forge.card.CardRarity;
import forge.card.CardRules;
import forge.card.CardType;
import forge.card.CardStateName;
import forge.game.*;
import forge.game.ability.effects.DetachedCardEffect;
import forge.game.card.*;
import forge.game.card.token.TokenInfo;
import forge.game.combat.Combat;
import forge.game.combat.AttackingBand;
import forge.game.combat.CombatLki;
import forge.game.keyword.KeywordInterface;
import forge.game.mana.Mana;
import forge.game.phase.PhaseHandler;
import forge.game.phase.PhaseType;
import forge.game.player.Player;
import forge.game.player.RegisteredPlayer;
import forge.game.replacement.ReplacementEffect;
import forge.game.spellability.AbilityManaPart;
import forge.game.spellability.SpellAbility;
import forge.game.spellability.SpellAbilityStackInstance;
import forge.game.staticability.StaticAbility;
import forge.game.trigger.TriggerType;
import forge.game.trigger.Trigger;
import forge.game.zone.PlayerZoneBattlefield;
import forge.game.zone.Zone;
import forge.game.zone.ZoneType;
import forge.item.PaperCard;
import forge.util.collect.FCollection;

import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

public class GameCopier {
    private static final ZoneType[] ZONES = new ZoneType[] {
        ZoneType.Battlefield,
        ZoneType.Hand,
        ZoneType.Graveyard,
        ZoneType.Library,
        ZoneType.Exile,
        ZoneType.Stack,
        ZoneType.Command,
    };

    private Game origGame;
    private BiMap<Player, Player> playerMap = HashBiMap.create();
    private BiMap<Card, Card> cardMap = HashBiMap.create();
    private CopiedGameObjectMap gameObjectMap;
    private GameSnapshot snapshot = null;
    /** Copy the spells on the stack too (see {@link GameSimulator#COPY_STACK}); decided per copier. */
    private boolean copyStack = GameSimulator.COPY_STACK;
    private final Map<SpellAbility, SpellAbility> stackMap = new IdentityHashMap<>();
    private final Map<Card, Card> historicalCards = new IdentityHashMap<>();
    private final Map<CardDamageHistory, CardDamageHistory> historicalDamage = new IdentityHashMap<>();
    private final Map<SpellAbility, SpellAbility> historicalAbilities = new IdentityHashMap<>();
    private final Map<Object, Object> snapshotReferences = new IdentityHashMap<>();

    public GameCopier(Game origGame) {
        this.origGame = origGame;
        if (origGame.EXPERIMENTAL_RESTORE_SNAPSHOT) {
            this.snapshot = new GameSnapshot(origGame);
        }
    }

    /** Copies announced spells and their associated turn and damage history for stack-aware simulation. */
    public GameCopier withStack(final boolean copy) {
        this.copyStack = copy;
        return this;
    }

    public Game getOriginalGame() {
        return origGame;
    }

    /**
     * Cuts every link to the game this copy was made from (and the maps between the two). Only the copied game stays
     * alive. For search nodes that are kept for a long time; after this {@link #find} and {@link #reverseFind} find
     * nothing, and {@link #makeCopy} must not be called again.
     */
    public void release() {
        if (gameObjectMap != null) {
            releasedGame = gameObjectMap.getGame();
        }
        origGame = null;
        playerMap = HashBiMap.create();
        cardMap = HashBiMap.create();
        stackMap.clear();
        historicalCards.clear();
        historicalDamage.clear();
        historicalAbilities.clear();
        snapshotReferences.clear();
        gameObjectMap = null;
        snapshot = null;
    }

    private Game releasedGame;

    public Game getCopiedGame() {
        return gameObjectMap != null ? gameObjectMap.getGame() : releasedGame;
    }

    public Game makeCopy() {
        return makeCopy(null, null);
    }
    public Game makeCopy(PhaseType advanceToPhase, Player aiPlayer) {
        if (origGame.EXPERIMENTAL_RESTORE_SNAPSHOT) {
            // How do we advance to phase when using restores?
            return snapshot.makeCopy();
        }
        playerMap.clear();
        cardMap.clear();
        stackMap.clear();
        historicalCards.clear();
        historicalDamage.clear();
        historicalAbilities.clear();
        snapshotReferences.clear();

        List<RegisteredPlayer> origPlayers = origGame.getMatch().getPlayers();
        List<RegisteredPlayer> newPlayers = new ArrayList<>();
        for (RegisteredPlayer p : origPlayers) {
            newPlayers.add(clonePlayer(p));
        }

        GameRules currentRules = origGame.getRules();
        Match newMatch = new Match(currentRules, newPlayers, origGame.getView().getTitle());
        Game newGame = new Game(newPlayers, currentRules, newMatch);
        newGame.markAsSimulationCopy();
        newGame.setNoGUIUser();
        newGame.dangerouslySetTimestamp(origGame.getTimestamp());

        for (int i = 0; i < origGame.getPlayers().size(); i++) {
            Player origPlayer = origGame.getPlayers().get(i);
            Player newPlayer = newGame.getPlayer(origPlayer.getId());
            newPlayer.setTeam(origPlayer.getTeam());
            newPlayer.setLife(origPlayer.getLife(), null);
            newPlayer.setLifeLostLastTurn(origPlayer.getLifeLostLastTurn());
            newPlayer.setLifeLostThisTurn(origPlayer.getLifeLostThisTurn());
            newPlayer.setLifeGainedThisTurn(origPlayer.getLifeGainedThisTurn());
            newPlayer.setCommitedCrimeThisTurn(origPlayer.getCommittedCrimeThisTurn());
            newPlayer.setDilemmasFacedThisTurn(origPlayer.getDilemmasFacedThisTurn());
            newPlayer.setLifeStartedThisTurnWith(origPlayer.getLifeStartedThisTurnWith());
            newPlayer.setDamageReceivedThisTurn(origPlayer.getDamageReceivedThisTurn());
            newPlayer.setLandsPlayedThisTurn(origPlayer.getLandsPlayedThisTurn());
            newPlayer.setCounters(HashMultiset.create(origPlayer.getCounters()));
            newPlayer.setSpeed(origPlayer.getSpeed());
            // Blessing state travels with the copied command-zone effect card
            // (wired via copyEffectCardsToSnapshot below); calling setBlessing
            // here would create a second effect card the zone copy duplicates.
            newPlayer.setDescended(origPlayer.getDescended());
            newPlayer.setLibrarySearched(origPlayer.getLibrarySearched());
            newPlayer.setSpellsCastLastTurn(origPlayer.getSpellsCastLastTurn());
            for (int j = 0; j < origPlayer.getSpellsCastThisTurn(); j++) {
                newPlayer.addSpellCastThisTurn();
            }
            newPlayer.setMaxHandSize(origPlayer.getMaxHandSize());
            newPlayer.setUnlimitedHandSize(origPlayer.isUnlimitedHandSize());
            newPlayer.setCrankCounter(origPlayer.getCrankCounter());
            // TODO creatureAttackedThisTurn
            if (!copyStack) {
                for (Mana m : origPlayer.getManaPool()) {
                    newPlayer.getManaPool().addManaNoEvent(m);
                }
            }
            playerMap.put(origPlayer, newPlayer);
        }
        // the new game is made from all the match's players, a player who left the game included
        for (Player origPlayer : origGame.getLostPlayers()) {
            Player newPlayer = newGame.getPlayer(origPlayer.getId());
            newPlayer.getStats().setOutcome(origPlayer.getOutcome());
            newGame.markPlayerAsLeft(newPlayer);
            playerMap.put(origPlayer, newPlayer);
        }

        PhaseHandler origPhaseHandler = origGame.getPhaseHandler();
        Player newPlayerTurn = playerMap.get(origPhaseHandler.getPlayerTurn());
        newGame.getPhaseHandler().devModeSet(origPhaseHandler.getPhase(), newPlayerTurn, origPhaseHandler.getTurn());
        newGame.getTriggerHandler().suppressMode(TriggerType.ChangesZone);
        for (Player p : newGame.getPlayers()) {
            ((PlayerZoneBattlefield) p.getZone(ZoneType.Battlefield)).setTriggers(false);
        }

        copyGameState(newGame, aiPlayer);
        final IEntityMap lenient = lenientMap(newGame);

        for (Player origPlayer : origGame.getPlayers()) {
            Player newPlayer = playerMap.get(origPlayer);
            // a commander whose owner left the game ceased to exist, but the damage it dealt is still recorded
            origPlayer.copyCommandersToSnapshot(newPlayer, c -> (Card) lenient.map(c));
            origPlayer.copyKnownTopCardToSnapshot(newPlayer, gameObjectMap::map);
            origPlayer.copyEffectCardsToSnapshot(newPlayer, gameObjectMap::map);
            ((PlayerZoneBattlefield) newPlayer.getZone(ZoneType.Battlefield)).setTriggers(true);
        }
        newGame.getTriggerHandler().clearSuppression(TriggerType.ChangesZone);

        for (Map.Entry<Card, Card> entry : cardMap.entrySet()) {
            Card origCard = entry.getKey();
            Card c = entry.getValue();
            if (origCard.hasRemembered()) {
                for (Object o : origCard.getRemembered()) {
                    if (o instanceof GameObject) {
                        // Sometimes, a spell can "remember" a token card that's not in any zone
                        // (and thus wouldn't have been copied) - for example Swords to Plowshares
                        // remembering its target for LKI. Skip these to not crash in find().
                        if (o instanceof Card && ((Card)o).getZone() == null) {
                           continue;
                        }
                        // The same for an ability (a spell remembering itself or the ability that created it): the copy of
                        // the stack is only made below, so there is nothing to map it to yet.
                        if (o instanceof SpellAbility) {
                            continue;
                        }
                        c.addRemembered(find((GameObject) o));
                    } else {
                        System.err.println(c + " Remembered: " + o + "/" + o.getClass());
                        c.addRemembered(o);
                    }
                }
            }
            for (SpellAbility sa : abilitiesOfAllStates(c)) {
                Player activatingPlayer = sa.getActivatingPlayer();
                if (activatingPlayer != null && activatingPlayer.getGame() != newGame) {
                    sa.setActivatingPlayer(gameObjectMap.map(activatingPlayer));
                }
                // The abilities of a token or a Clone are copied from the originals, targets included, and those are
                // objects of the original game: resolving with one of them changes the real game.
                clearTargets(sa);
            }
        }

        if (copyStack) {
            for (final Player player : origGame.getPlayers()) {
                for (final Mana mana : player.getManaPool()) {
                    playerMap.get(player).getManaPool().addManaNoEvent(copyPaidMana(mana, gameObjectMap));
                }
            }
        }

        // Undo effects first before calculating them below, to avoid them applying twice.
        // The effects hold the card they came from as it was when the state was last checked, and GameAction checks
        // with the copies a zone change made ("TODO filter out old copies from zone change"): such a source is a
        // different object than the card in the zone, with the same id. Find it by id too, and skip an effect whose
        // card is no longer in the game at all, there is nothing to undo for it in the copy.
        for (StaticEffect effect : origGame.getStaticEffects().getEffects()) {
            if (lenient.map(effect.getSource()) != null) {
                effect.removeMapped(lenient);
            }
        }

        if (origPhaseHandler.getCombat() != null) {
            newGame.getPhaseHandler().setCombat(new Combat(origPhaseHandler.getCombat(), gameObjectMap));
        }

        newGame.getAction().checkStateEffects(true); //ensure state based effects and triggers are updated
        newGame.getTriggerHandler().resetActiveTriggers();

        // The combat was copied while continuous effects were still undone, so a card that is not a creature right now
        // (a god without devotion) was listed as a possible attacker. Rebuild the constraints now they are applied.
        if (newGame.getPhaseHandler().getCombat() != null) {
            newGame.getPhaseHandler().getCombat().refreshAttackConstraints();
        }

        if (copyStack) {
            copyStack(origGame, newGame, gameObjectMap);
            copyDamageHistory(gameObjectMap);
        }

        // TODO update thisTurnCast when the stack is not copied.

        if (advanceToPhase != null) {
            newGame.getPhaseHandler().devAdvanceToPhase(advanceToPhase, () -> GameSimulator.resolveStack(newGame, aiPlayer.getWeakestOpponent()));
        }

        return newGame;
    }

    private void copyDamageHistory(final IEntityMap map) {
        origGame.copyGlobalDamageHistoryForSnapshot(map, card -> copySourceLKI(card, map), historicalDamage);
        for (final Map.Entry<Card, Card> entry : cardMap.entrySet()) {
            final Card source = entry.getKey();
            final Card copied = entry.getValue();
            copied.setDamageHistory(source.getDamageHistory().copyForSnapshot(origGame, map,
                    card -> copySourceLKI(card, map), historicalDamage));
            copied.getDamageReceivedThisTurn().clear();
            copied.getDamageReceivedThisTurn().addAll(source.getDamageReceivedThisTurn());
            copied.getDamageReceivedLastTurn().clear();
            copied.getDamageReceivedLastTurn().addAll(source.getDamageReceivedLastTurn());
        }
        for (final Map.Entry<Player, Player> entry : playerMap.entrySet()) {
            entry.getValue().getDamageReceivedLastTurn().clear();
            entry.getValue().getDamageReceivedLastTurn().addAll(entry.getKey().getDamageReceivedLastTurn());
        }
    }

    private void copyStack(Game origGame, Game newGame, IEntityMap map) {
        // The stack is listed from the top; copy it from the bottom up, because a spell that targets another spell
        // (a counterspell) can only be pointed at the copy of that spell once the copy exists.
        final List<SpellAbilityStackInstance> entries = new ArrayList<>();
        for (SpellAbilityStackInstance origEntry : origGame.getStack()) {
            entries.add(origEntry);
        }
        Collections.reverse(entries);
        for (SpellAbilityStackInstance origEntry : entries) {
            final SpellAbility origSa = origEntry.getSpellAbility();
            if (!origSa.isSpell()) {
                throw new IllegalStateException("Cannot snapshot non-spell stack entry: " + origSa);
            }
            final SpellAbility newSa = origSa.copyForSnapshot(map, mana -> copyPaidMana(mana, map),
                    card -> copySourceLKI(card, map));
            final Card original = origSa.getHostCard();
            final Card copied = newSa.getHostCard();
            if (original.getCastSA() != null) {
                if (!original.getCastSA().equals(origSa)) {
                    throw new IllegalStateException("Cannot snapshot different cast state: " + origSa);
                }
                if (original.getCastSA() == origSa) {
                    copied.setCastSA(newSa);
                } else {
                    final SpellAbility cast = original.getCastSA();
                    final Card castSource = cast.getHostCard();
                    final Card castHost = copySourceLKI(castSource, map);
                    copied.setCastSA(cast.copyForSnapshot(historicalSourceMap(castSource, castHost, map),
                            mana -> copyPaidMana(mana, map), card -> copySourceLKI(card, map), historicalAbilities));
                }
            }
            if (original.getCastFrom() != null) {
                final Zone from = original.getCastFrom();
                copied.setCastFrom(from.is(ZoneType.Stack) ? newGame.getStackZone()
                        : map.map(from.getPlayer()).getZone(from.getZoneType()));
            }
            newGame.getStack().restoreSpellForSnapshot(newSa, false);
            stackMap.put(origSa, newSa);
        }
        for (final SpellAbility cast : origGame.getStack().getSpellsCastThisTurn()) {
            final Card source = cast.getHostCard();
            final Card copied = copySourceLKI(source, map);
            if (source.getCastSA() == cast) {
                newGame.getStack().getSpellsCastThisTurn().add(copied.getCastSA());
                continue;
            }
            final IEntityMap castMap = historicalSourceMap(source, copied, map);
            newGame.getStack().getSpellsCastThisTurn().add(cast.copyForSnapshot(castMap,
                    mana -> copyPaidMana(mana, map), card -> copySourceLKI(card, map), historicalAbilities));
        }
        for (final Card cast : origGame.getStack().getSpellsCastLastTurn()) {
            newGame.getStack().getSpellsCastLastTurn().add(copySourceLKI(cast, map));
        }
        for (final SpellAbility activated : origGame.getStack().getAbilityActivatedThisTurn()) {
            final Card source = activated.getHostCard();
            // Event provenance needs LKI trait IDs; ordinary activations can retain their live host.
            final Card copied = activated.isTrigger() || activated.isReplacementAbility()
                    ? copySourceLKI(source, map) : map.mapHistoricalCard(source);
            final IEntityMap activatedMap = historicalSourceMap(source, copied, map);
            newGame.getStack().getAbilityActivatedThisTurn().add(activated.copyForSnapshot(activatedMap,
                    mana -> copyPaidMana(mana, map), card -> copySourceLKI(card, map), historicalAbilities));
        }
        newGame.getStack().restoreMaxDistinctSourcesForSnapshot(origGame.getStack().getMaxDistinctSources());
        newGame.getAction().checkStaticAbilities(false);
        newGame.getTriggerHandler().resetActiveTriggers();
    }

    private Card copySourceLKI(final Card source, final IEntityMap map) {
        if (source == null) {
            return null;
        }
        final Card cached = historicalCards.get(source);
        if (cached != null) {
            return cached;
        }
        if (source instanceof DetachedCardEffect
                || source.hasPerpetual() || source.hasMergedCard() || source.isMutated()
                || !source.getChangedCardTraits().isEmpty()
                || !source.getChangedCardTraitsByText().isEmpty()
                || source.getChangedCardKeywords().values().stream().anyMatch(change -> change.hasTraits()
                        || !change.getRemovedKeywordInstances().isEmpty())
                || !source.getChangedCardKeywordsByText().isEmpty()
                || !source.getChangedTextColorWords().isEmpty() || !source.getChangedTextTypeWords().isEmpty()
                || source.getEffectSource() != null && source.getGamePieceType() != forge.card.GamePieceType.EFFECT
                || source.getMeldedWith() != null
                || source.getHaunting() != null || !source.getHauntedBy().isEmpty()
                || source.getPrepared() != null || source.isSuspected() || source.isSaddled()
                || source.getStoredKeywords().values().stream().anyMatch(KeywordInterface::hasTraits)
                || !source.getStoredReplacements().isEmpty()) {
            throw new IllegalStateException("Cannot snapshot complex source LKI: " + source
                    + " [cloned=" + source.isCloned() + ", faceDown=" + source.isFaceDown()
                    + ", remembered=" + source.hasRemembered() + ", chosenCard=" + source.hasChosenCard()
                    + ", attached=" + source.isAttachedToEntity() + ", attachments=" + source.hasCardAttachments()
                    + ", traits=" + source.getChangedCardTraits().size()
                    + ", textTraits=" + source.getChangedCardTraitsByText().size()
                    + ", keywords=" + source.getChangedCardKeywords().size()
                    + ", storedKeywords=" + source.getStoredKeywords().size()
                    + ", storedReplacements=" + source.getStoredReplacements().size()
                    + ", effectSource=" + (source.getEffectSource() != null)
                    + ", exiledAbility=" + (source.getExiledSA() != null) + "]");
        }
        final Card copied = new CardCopyService(source).getLKICopyForSnapshot(map);
        historicalCards.put(source, copied);
        final IEntityMap sourceMap = historicalSourceMap(source, copied, map);
        if (!source.getCloneStates().isEmpty()) {
            final Map<Long, CardCloneStates> cloneStates = new java.util.TreeMap<>();
            for (final var entry : source.getCloneStates().entrySet()) {
                cloneStates.put(entry.getKey(), entry.getValue().copy(copied, true));
            }
            copied.copyCloneTimestampsForSnapshot(source);
            copied.setCloneStates(cloneStates);
            for (final var entry : source.getCloneStates().entrySet()) {
                final CardCloneStates original = entry.getValue();
                final CardCloneStates clone = cloneStates.get(entry.getKey());
                final Card origin = original.getOrigin() == source ? copied : map.mapHistoricalCard(original.getOrigin());
                final CardTraitBase trait = original.getSource();
                final CardTraitBase copiedTrait;
                if (trait instanceof SpellAbility ability) {
                    copiedTrait = (SpellAbility) sourceMap.map(ability);
                } else if (trait instanceof StaticAbility ability) {
                    copiedTrait = ability.copyForSnapshot(sourceMap);
                } else if (trait instanceof Trigger trigger) {
                    copiedTrait = sourceMap.mapTrigger(trigger);
                } else if (trait instanceof ReplacementEffect replacement) {
                    copiedTrait = sourceMap.mapReplacement(replacement);
                } else {
                    throw new IllegalStateException("Cannot snapshot clone source: " + trait);
                }
                clone.remapSourceForSnapshot(origin, copiedTrait);
            }
        }
        copied.setZone(null);
        final Map<StaticAbility, StaticAbility> keywordStatics = new IdentityHashMap<>();
        final Set<KeywordInterface> keywords = Collections.newSetFromMap(new IdentityHashMap<>());
        for (final var change : copied.getChangedCardKeywords().values()) {
            keywords.addAll(change.getKeywords());
        }
        keywords.addAll(copied.getStoredKeywords().values());
        for (final KeywordInterface keyword : keywords) {
            if (keyword.getStatic() != null) {
                keyword.setStatic(keywordStatics.computeIfAbsent(keyword.getStatic(),
                        ability -> ability.copyForSnapshot(sourceMap)));
            }
        }
        final CardCollection attachments = new CardCollection();
        for (final Card attachment : source.getAllAttachedCards()) {
            attachments.add(copySourceLKI(attachment, map));
        }
        copied.setAttachedCards(attachments);
        final GameEntity attachedTo = source.getEntityAttachedTo();
        if (attachedTo instanceof Card card) {
            copied.setEntityAttachedTo(copySourceLKI(card, map));
        } else {
            copied.setEntityAttachedTo(map.map(attachedTo));
        }
        if (source.getLastKnownZone() != null) {
            final Zone zone = source.getLastKnownZone();
            copied.setLastKnownZone(zone.is(ZoneType.Stack) ? map.getGame().getStackZone()
                    : map.map(zone.getPlayer()).getZone(zone.getZoneType()));
        }
        copied.setController(map.map(source.getController()), source.getGameTimestamp());
        copied.setGameTimestamp(source.getGameTimestamp());
        copied.setName(source.getName());
        copied.setType(new CardType(source.getType()));
        copied.setColor(source.getColor());
        copied.setLKICMC(source.getCMC());
        copied.setBasePower(source.getCurrentPower());
        copied.setBaseToughness(source.getCurrentToughness());
        copied.setPTBoost(source.getPTBoostTable());
        copied.setCounters(HashMultiset.create(source.getCounters()));
        copied.setTapped(source.isTapped());
        copied.setSVars(source.getSVars());
        copied.setCopiedPermanent(copyLinkedCard(source.getCopiedPermanent(), map));
        copied.setExiledWith(copyLinkedCard(source.getExiledWith(), map));
        if (source.getEffectSourceAbility() != null) {
            copied.setEffectSource(source.getEffectSourceAbility().copyForSnapshot(sourceMap,
                    mana -> copyPaidMana(mana, map), card -> copySourceLKI(card, map), historicalAbilities));
        } else if (source.getEffectSource() != null) {
            copied.setEffectSource(map.mapHistoricalCard(source.getEffectSource()));
        }
        for (final Object remembered : source.getRemembered()) {
            if (remembered instanceof Card card) {
                copied.addRemembered(card == source ? copied : map.mapHistoricalCard(card));
            } else if (remembered instanceof Player player) {
                copied.addRemembered(map.map(player));
            } else if (remembered instanceof String || remembered instanceof Integer
                    || remembered instanceof Long || remembered instanceof Boolean || remembered instanceof Enum<?>) {
                copied.addRemembered(remembered);
            } else {
                throw new IllegalStateException("Cannot snapshot remembered card object: " + remembered);
            }
        }
        for (final Card card : source.getExiledCards()) {
            copied.addExiledCard(copyLinkedCard(card, map));
        }
        for (final Card card : source.getImprintedCards()) {
            copied.addImprintedCard(copyLinkedCard(card, map));
        }
        final CardCollection chosenCards = new CardCollection();
        for (final Card card : source.getChosenCards()) {
            chosenCards.add(card == source ? copied : copyLinkedCard(card, map));
        }
        copied.setChosenCards(chosenCards);
        copied.getBlockedThisTurn().clear();
        for (final Card card : source.getBlockedThisTurn()) {
            copied.getBlockedThisTurn().add(copySourceLKI(card, map));
        }
        copied.getBlockedByThisTurn().clear();
        for (final Card card : source.getBlockedByThisTurn()) {
            copied.getBlockedByThisTurn().add(copySourceLKI(card, map));
        }
        copied.setPromisedGift(map.map(source.getPromisedGift()));
        if (source.getManifestedSA() != null) {
            copied.setManifested((SpellAbility) sourceMap.map(source.getManifestedSA()));
        }
        if (source.getCloakedSA() != null) {
            copied.setCloaked((SpellAbility) sourceMap.map(source.getCloakedSA()));
        }
        copied.setChosenPlayer(map.map(source.getChosenPlayer()));
        copied.setChosenDirection(source.getChosenDirection());
        for (final String type : source.getNotedTypes()) {
            copied.addNotedType(type);
        }
        copied.setPhasedOut(map.map(source.getPhasedOut()));
        copied.setExiledBy(map.map(source.getExiledBy()));
        if (source.getExiledSA() != null) {
            copied.setExiledSA((SpellAbility) sourceMap.map(source.getExiledSA()));
        }
        copied.getGoadMap().replaceAll((timestamp, player) -> map.map(player));
        if (source.getCastFrom() != null) {
            final Zone castFrom = source.getCastFrom();
            copied.setCastFrom(castFrom.is(ZoneType.Stack) ? map.getGame().getStackZone()
                    : map.map(castFrom.getPlayer()).getZone(castFrom.getZoneType()));
        }
        final CombatLki combat = source.getCombatLKI();
        if (combat != null) {
            final FCollection<AttackingBand> bands = new FCollection<>();
            for (AttackingBand originalBand : combat.relatedBands) {
                final List<Card> attackers = new ArrayList<>();
                for (Card attacker : originalBand.getAttackers()) {
                    attackers.add(copySourceLKI(attacker, map));
                }
                final AttackingBand band = new AttackingBand(attackers);
                if (originalBand.isBlocked() != null) {
                    band.setBlocked(originalBand.isBlocked());
                }
                bands.add(band);
            }
            copied.setCombatLKI(new CombatLki(combat.isAttacker, bands));
        }
        copied.setDamageHistory(source.getDamageHistory().copyForSnapshot(source.getGame(), sourceMap,
                card -> copySourceLKI(card, map), historicalDamage));
        copied.getDamageReceivedLastTurn().addAll(source.getDamageReceivedLastTurn());
        // LKI trait copies retain ability IDs; activation tables refer to those same traits by ID.
        final Map<SpellAbility, SpellAbility> abilityCopies = new HashMap<>();
        for (final CardStateName state : copied.getStates()) {
            copied.getOriginalState(state).remapForSnapshot(sourceMap,
                    mana -> copyPaidMana(mana, map), card -> copySourceLKI(card, map), abilityCopies);
        }
        for (final CardCloneStates states : copied.getCloneStates().values()) {
            for (final CardState state : states.values()) {
                state.remapForSnapshot(sourceMap,
                        mana -> copyPaidMana(mana, map), card -> copySourceLKI(card, map), abilityCopies);
            }
        }
        copied.remapCounterStaticsForSnapshot(sourceMap,
                mana -> copyPaidMana(mana, map), card -> copySourceLKI(card, map), abilityCopies);
        copyActivationHistory(source.getAbilityActivatedThisTurn(), copied.getAbilityActivatedThisTurn(),
                sourceMap, map, abilityCopies);
        copyActivationHistory(source.getAbilityActivatedThisGame(), copied.getAbilityActivatedThisGame(),
                sourceMap, map, abilityCopies);
        copyActivationHistory(source.getAbilityResolvedThisTurn(), copied.getAbilityResolvedThisTurn(),
                sourceMap, map, abilityCopies);
        if (source.getCastSA() != null) {
            final Map<SpellAbility, SpellAbility> castCopies = source.getCastSA().getHostCard() == source
                    ? historicalAbilities : new IdentityHashMap<>();
            copied.setCastSA(source.getCastSA().copyForSnapshot(sourceMap,
                    mana -> copyPaidMana(mana, map), card -> copySourceLKI(card, map), castCopies));
        }
        return copied;
    }

    private IEntityMap historicalSourceMap(final Card source, final Card copied, final IEntityMap map) {
        return new IEntityMap() {
            @Override
            public Game getGame() {
                return map.getGame();
            }

            @Override
            public GameObject map(final GameObject object) {
                if (object == source || object == copied) {
                    return copied;
                }
                if (object instanceof Card card) {
                    return map.mapHistoricalCard(card);
                }
                if (object instanceof SpellAbility ability) {
                    final Object reference = snapshotReferences.get(ability);
                    if (reference instanceof SpellAbility result) {
                        return result;
                    }
                    final SpellAbility stacked = stackMap.get(ability);
                    if (stacked != null) {
                        return stacked;
                    }
                    final SpellAbility cached = historicalAbilities.get(ability);
                    if (cached != null) {
                        return cached;
                    }
                    final Card abilitySource = ability.getHostCard();
                    final Card abilityHost = copySourceLKI(abilitySource, map);
                    return ability.copyForSnapshot(historicalSourceMap(abilitySource, abilityHost, map),
                            mana -> copyPaidMana(mana, map), card -> copySourceLKI(card, map), historicalAbilities);
                }
                return map.map(object);
            }

            @Override
            public Card mapPaidCard(final Card card) {
                return map.mapPaidCard(card);
            }

            @Override
            public Card mapHistoricalCard(final Card card) {
                return map.mapHistoricalCard(card);
            }

            @Override
            public Map<Object, Object> snapshotReferences() {
                return map.snapshotReferences();
            }

            @Override
            public Trigger mapTrigger(final Trigger trigger) {
                final Card originalHost = trigger.getHostCard();
                final Card host = (Card) map(originalHost);
                final CardState corresponding = correspondingTraitState(originalHost, host, trigger);
                if (corresponding != null) {
                    for (final Trigger candidate : corresponding.getTriggers()) {
                        if (candidate.getId() == trigger.getId()) {
                            return candidate;
                        }
                    }
                    throw new IllegalStateException("Cannot snapshot trigger in its corresponding state: " + trigger);
                }
                Trigger match = null;
                for (final CardState state : statesOfCard(host)) {
                    for (final Trigger candidate : state.getTriggers()) {
                        if (candidate.getId() == trigger.getId()) {
                            if (match != null && match != candidate) {
                                throw new IllegalStateException("Ambiguous trigger provenance: " + trigger);
                            }
                            match = candidate;
                        }
                    }
                }
                if (match != null) {
                    return match;
                }
                throw new IllegalStateException("Cannot snapshot trigger provenance: " + trigger);
            }

            @Override
            public ReplacementEffect mapReplacement(final ReplacementEffect replacement) {
                final Card originalHost = replacement.getHostCard();
                final Card host = (Card) map(originalHost);
                final CardState corresponding = correspondingTraitState(originalHost, host, replacement);
                if (corresponding != null) {
                    final ReplacementEffect candidate = corresponding.getReplacementEffect(replacement.getId());
                    if (candidate != null) {
                        return candidate;
                    }
                    throw new IllegalStateException("Cannot snapshot replacement in its corresponding state: " + replacement);
                }
                ReplacementEffect match = null;
                for (final CardState state : statesOfCard(host)) {
                    final ReplacementEffect candidate = state.getReplacementEffect(replacement.getId());
                    if (candidate != null) {
                        if (match != null && match != candidate) {
                            throw new IllegalStateException("Ambiguous replacement provenance: " + replacement);
                        }
                        match = candidate;
                    }
                }
                if (match != null) {
                    return match;
                }
                throw new IllegalStateException("Cannot snapshot replacement provenance: " + replacement);
            }
        };
    }

    private static CardState correspondingTraitState(final Card source, final Card copied, final CardTraitBase trait) {
        for (final CardStateName name : source.getStates()) {
            if (containsTraitByIdentity(source.getOriginalState(name), trait)) {
                return copied.getOriginalState(name);
            }
        }
        for (final var layer : source.getCloneStates().entrySet()) {
            final CardCloneStates copiedLayer = copied.getCloneStates().get(layer.getKey());
            if (copiedLayer == null) {
                continue;
            }
            for (final var state : layer.getValue().entrySet()) {
                if (containsTraitByIdentity(state.getValue(), trait)) {
                    return copiedLayer.get(state.getKey());
                }
            }
        }
        if (containsTraitByIdentity(source.getCurrentState(), trait)) {
            return copied.getCurrentState();
        }
        return null;
    }

    private static boolean containsTraitByIdentity(final CardState state, final CardTraitBase trait) {
        if (trait instanceof Trigger) {
            return state.getTriggers().stream().anyMatch(candidate -> candidate == trait);
        }
        return state.getReplacementEffects().stream().anyMatch(candidate -> candidate == trait);
    }

    private static Set<CardState> statesOfCard(final Card card) {
        final Set<CardState> states = Sets.newLinkedHashSet();
        states.add(card.getCurrentState());
        for (final CardStateName name : card.getStates()) {
            states.add(card.getOriginalState(name));
        }
        for (final CardCloneStates clone : card.getCloneStates().values()) {
            states.addAll(clone.values());
        }
        return states;
    }

    private Card copyLinkedCard(final Card card, final IEntityMap map) {
        if (card == null) {
            return null;
        }
        return card.isLKI() ? copySourceLKI(card, map) : map.mapHistoricalCard(card);
    }

    private void copyActivationHistory(final ActivationTable source, final ActivationTable destination,
            final IEntityMap sourceMap, final IEntityMap map, final Map<SpellAbility, SpellAbility> abilities) {
        for (final var cell : source.cellSet()) {
            final SpellAbility ability = cell.getRowKey().copyForSnapshot(sourceMap,
                    mana -> copyPaidMana(mana, map), card -> copySourceLKI(card, map), abilities);
            final java.util.Optional<StaticAbility> grantor = cell.getColumnKey()
                    .map(staticAbility -> staticAbility.copyForSnapshot(sourceMap));
            final Multiset<Player> activators = HashMultiset.create();
            for (final Multiset.Entry<Player> entry : cell.getValue().entrySet()) {
                activators.add(map.map(entry.getElement()), entry.getCount());
            }
            destination.put(ability, grantor, activators);
        }
    }

    private Mana copyPaidMana(final Mana mana, final IEntityMap map) {
        final Card copied = copySourceLKI(mana.getSourceCard(), map);
        final AbilityManaPart part = mana.getManaAbility();
        final AbilityManaPart copiedPart;
        if (part == null) {
            copiedPart = null;
        } else {
            final SpellAbility sourceAbility = part.getSourceSA();
            if (sourceAbility == null) {
                copiedPart = part.copyForSnapshot(copied, copied);
            } else {
                final IEntityMap sourceMap = historicalSourceMap(sourceAbility.getHostCard(), copied, map);
                copiedPart = part.copyForSnapshot(copied,
                        sourceAbility.copyForSnapshot(sourceMap, payment -> copyPaidMana(payment, map),
                                card -> copySourceLKI(card, sourceMap)));
            }
        }
        return new Mana(mana.getColor(), copied, copiedPart, map.map(mana.getPlayer()));
    }

    /**
     * The abilities of every state of a card, including the faces that are not up and those under or over a copy effect.
     * Unlike Card.getAllSpellAbilities this avoids Card.getState, which gives a card that is a copy any face it lacks.
     */
    private static Iterable<SpellAbility> abilitiesOfAllStates(final Card c) {
        // Nearly every card has a single state, and copying is a hot path, so that case collects nothing twice.
        if (c.getCloneStates().isEmpty() && c.getStates().size() == 1 && c.getCurrentStateName() == CardStateName.Original) {
            return c.getSpellAbilities();
        }
        // by identity: SpellAbility equality goes by id, which last known information copies share
        final Set<SpellAbility> result = Collections.newSetFromMap(new IdentityHashMap<>());
        for (final CardState state : statesOfCard(c)) {
            state.getSpellAbilities().forEach(result::add);
        }
        return result;
    }

    /** Drops the targets of an ability, of its sub-abilities and of its modes. */
    private static void clearTargets(final SpellAbility sa) {
        if (sa == null) {
            return;
        }
        if (sa.usesTargeting()) {
            sa.resetTargets();
        }
        clearTargets(sa.getSubAbility());
        sa.getAdditionalAbilities().values().forEach(GameCopier::clearTargets);
        sa.getAdditionalAbilityLists().values().forEach(list -> list.forEach(GameCopier::clearTargets));
    }

    private RegisteredPlayer clonePlayer(RegisteredPlayer p) {
        RegisteredPlayer clone = new RegisteredPlayer(p.getDeck());
        LobbyPlayer lp = p.getPlayer();
        if (!(lp instanceof LobbyPlayerAi)) {
            // TODO should probably also override them if they're normal AI
            lp = new LobbyPlayerAi(p.getPlayer().getName(), Sets.newHashSet(AIOption.USE_FULL_SIMULATION));
        }
        clone.setPlayer(lp);
        return clone;
    }

    private void copyGameState(Game newGame, Player aiPlayer) {
        // Copied cards keep their original ids (id order is AI-visible via
        // Card.compareTo and id-keyed collections; renumbering makes forked
        // games deterministically diverge from the mainline). Sync the fresh-id
        // counters first so ids created during or after the copy cannot collide.
        newGame.dangerouslySyncCardIdCounters(origGame);
        newGame.EXPERIMENTAL_RESTORE_SNAPSHOT = origGame.EXPERIMENTAL_RESTORE_SNAPSHOT;
        newGame.AI_TIMEOUT = origGame.AI_TIMEOUT;
        newGame.setAge(origGame.getAge());

        // TODO countersAddedThisTurn

        if (origGame.getStartingPlayer() != null) {
            newGame.setStartingPlayer(playerMap.get(origGame.getStartingPlayer()));
        }
        if (origGame.getMonarch() != null) {
            newGame.setMonarch(playerMap.get(origGame.getMonarch()));
        }
        if (origGame.getMonarchBeginTurn() != null) {
            newGame.setMonarchBeginTurn(playerMap.get(origGame.getMonarchBeginTurn()));
        }
        if (origGame.getHasInitiative() != null) {
            newGame.setHasInitiative(playerMap.get(origGame.getHasInitiative()));
        }
        if (origGame.getDayTime() != null) {
            newGame.setDayTime(origGame.getDayTime());
        }

        final CardCollectionView battlefield = origGame.getCardsIncludePhasingIn(ZoneType.Battlefield);
        for (ZoneType zone : ZONES) {
            final CardCollectionView cards = zone == ZoneType.Battlefield ? battlefield : origGame.getCardsIn(zone);
            for (Card card : cards) {
                addCard(newGame, zone, card, aiPlayer);
            }
            // TODO CardsAddedThisTurn is now messed up
        }
        gameObjectMap = new CopiedGameObjectMap(newGame);

        for (Card card : battlefield) {
            Card otherCard = cardMap.get(card);
            otherCard.setGameTimestamp(card.getGameTimestamp());
            otherCard.setLayerTimestamp(card.getLayerTimestamp());
            otherCard.setSickness(card.hasSickness());
            otherCard.setState(card.getCurrentStateName(), false);
            if (card.isAttachedToEntity()) {
                final GameEntity host = card.getEntityAttachedTo();
                // A phased-out attachment can still point to a token that ceased to exist.
                final GameEntity copiedHost = card.isPhasedOut() && host instanceof Card
                        ? cardMap.get(host) : gameObjectMap.map(host);
                if (copiedHost != null) {
                    otherCard.setEntityAttachedTo(copiedHost);
                    copiedHost.addAttachedCard(otherCard);
                }
            }
            if (card.getCrewedByThisTurn() != null) {
                otherCard.setCrewedByThisTurn(card.getCrewedByThisTurn());
            }
            if (card.getCloneOrigin() != null) {
                otherCard.setCloneOrigin(cardMap.get(card.getCloneOrigin()));
            }
            if (card.getHaunting() != null) {
                otherCard.setHaunting(cardMap.get(card.getHaunting()));
            }
            if (card.getSaddledByThisTurn() != null) {
                otherCard.setSaddledByThisTurn(card.getSaddledByThisTurn());
            }
            if (card.isPaired()) {
                otherCard.setPairedWith(cardMap.get(card.getPairedWith()));
            }
            if (card.getCopiedPermanent() != null) {
                // TODO would it be safe to simply reuse the prototype?
                otherCard.setCopiedPermanent(new CardCopyService(card.getCopiedPermanent()).copyCard(false));
            }
            // TODO: Verify that the above relationships are preserved bi-directionally or not.
        }

        for (Card card : origGame.getCardsIn(ZoneType.Command)) {
            Card otherCard = cardMap.get(card);
            if (card.getEffectSource() != null) {
                // this matters for correct MayPlay matching
                otherCard.setEffectSource(cardMap.get(card.getEffectSource()));
            }
        }

        // Planechase: the planes sit in the command zone, but which of them are face up is a field of the game
        if (origGame.getActivePlanes() != null) {
            final List<Card> planes = new ArrayList<>();
            for (Card plane : origGame.getActivePlanes()) {
                planes.add(plane == null ? null : cardMap.get(plane));
            }
            newGame.setActivePlanes(planes);
        }

        copyLeftThisTurn(newGame, aiPlayer);
    }

    /**
     * What left the battlefield and the graveyard this turn: revolt (Fatal Push, Narnam Renegade), morbid and the like
     * read it. Without it a play that depends on it is judged in a game where nothing has happened this turn.
     */
    private void copyLeftThisTurn(Game newGame, Player aiPlayer) {
        for (int pass = 0; pass < 2; pass++) {
            final List<Card> origList = pass == 0 ? origGame.getLeftBattlefieldThisTurn() : origGame.getLeftGraveyardThisTurn();
            for (Card lki : new ArrayList<>(origList)) {
                try {
                    final Card now = origGame.findById(lki.getId());
                    Card base = now == null ? null : cardMap.get(now);
                    if (base == null) {
                        // a token (it ceased to exist): rebuild it from the last known information
                        final Player owner = playerMap.get(lki.getOwner());
                        if (owner == null) {
                            continue;
                        }
                        base = createCardCopy(newGame, owner, lki, aiPlayer);
                    }
                    final Card copy = CardCopyService.getLKICopy(base);
                    final Player controller = lki.getController() == null ? null : playerMap.get(lki.getController());
                    if (controller != null && !controller.equals(copy.getController())) {
                        copy.setController(controller, copy.getGameTimestamp());
                    }
                    if (pass == 0) {
                        newGame.addLeftBattlefieldThisTurn(copy);
                    } else {
                        newGame.addLeftGraveyardThisTurn(copy);
                    }
                } catch (final RuntimeException e) {
                    // history is a refinement: a card that cannot be rebuilt is left out
                }
            }
        }
    }

    private static PaperCard hidden_info_card = new PaperCard(CardRules.fromScript(Lists.newArrayList("Name:hidden", "Types:Artifact", "Oracle:")), "", CardRarity.Common);
    private static final boolean PRUNE_HIDDEN_INFO = false;
    private static final boolean USE_FROM_PAPER_CARD = true;
    private Card createCardCopy(Game newGame, Player newOwner, Card c, Player aiPlayer) {
        if (c.isToken() && !c.isImmutable()) {
            Card result = new TokenInfo(c).makeOneToken(newOwner, c.getId());
            new CardCopyService(c).copyCopiableCharacteristics(result, null, null);
            // a token copy of a transforming (or otherwise multi-faced) permanent has its other faces too, and may be
            // showing one of them: without them it cannot be put back in the state it is in
            for (final CardStateName state : c.getStates()) {
                if (!result.hasState(state)) {
                    result.addAlternateState(state, false);
                    result.getState(state).copyFrom(c.getState(state), false);
                }
            }
            result.setBackSide(c.isBackSide());
            return result;
        }
        if (USE_FROM_PAPER_CARD && !c.isImmutable() && c.getPaperCard() != null) {
            Card newCard;
            if (PRUNE_HIDDEN_INFO && aiPlayer != null && !c.getView().canBeShownTo(aiPlayer.getView())
                    && c != c.getOwner().getKnownTopCard()) {
                // TODO also check REVEALED_CARDS memory
                newCard = new Card(c.getId(), hidden_info_card, newGame);
                newCard.setOwner(newOwner);
            } else {
                newCard = CardFactory.getCard(c.getPaperCard(), newOwner, c.getId(), newGame);
            }
            newCard.setCommander(c.isCommander());
            return newCard;
        }

        // TODO: The above is very expensive and accounts for the vast majority of GameCopier execution time.
        // The issue is that it requires parsing the original card from scratch from the paper card. We should
        // improve the copier to accurately copy the card from its actual state, so that the paper card shouldn't
        // be needed. Once the below code accurately copies the card, remove the USE_FROM_PAPER_CARD code path.
        Card newCard;
        if (c instanceof DetachedCardEffect)
            newCard = new DetachedCardEffect((DetachedCardEffect) c, newGame, false);
        else
            newCard = new Card(c.getId(), c.getPaperCard(), newGame);
        newCard.setGamePieceType(c.getGamePieceType());
        newCard.setOwner(newOwner);
        newCard.setName(c.getName());
        newCard.setCommander(c.isCommander());
        newCard.setType(new CardType(c.getType()));
        for (StaticAbility stAb : c.getStaticAbilities()) {
            newCard.addStaticAbility(stAb.copy(newCard, true));
        }
        for (SpellAbility sa : c.getSpellAbilities()) {
            SpellAbility saCopy = sa.copy(newCard, true);
            if (saCopy != null) {
                newCard.addSpellAbility(saCopy);
            } else {
                System.err.println(sa.toString());
            }
        }

        return newCard;
    }

    private void addCard(Game newGame, ZoneType zone, Card c, Player aiPlayer) {
        final Player owner = playerMap.get(c.getOwner());
        final Card newCard = createCardCopy(newGame, owner, c, aiPlayer);
        cardMap.put(c, newCard);

        // TODO ExiledWith

        Player zoneOwner = owner;
        // everything the CreatureEvaluator checks must be set here
        if (zone == ZoneType.Battlefield) {
            // TODO: Controllers' list with timestamps should be copied.
            zoneOwner = playerMap.get(c.getController());
            newCard.setController(zoneOwner, 0);

            if (c.isPhasedOut()) {
                newCard.setPhasedOut(playerMap.get(c.getPhasedOut()));
                newCard.setDirectlyPhasedOut(c.isDirectlyPhasedOut());
                newCard.setWontPhaseInNormal(c.isWontPhaseInNormal());
            }

            if (c.isBattle()) {
                newCard.setProtectingPlayer(playerMap.get(c.getProtectingPlayer()));
            }

            newCard.setCameUnderControlSinceLastUpkeep(c.cameUnderControlSinceLastUpkeep());

            newCard.setPTTable(c.getSetPTTable());
            newCard.setPTCharacterDefiningTable(c.getSetPTCharacterDefiningTable());

            newCard.setPTBoost(c.getPTBoostTable());
            // TODO copy by map
            newCard.setDamage(c.getDamage());
            newCard.setDamageReceivedThisTurn(c.getDamageReceivedThisTurn());

            newCard.copyFrom(c);
            newCard.updateKeywordsCache();

            if (c.isTapped()) {
                newCard.setTapped(true);
            }
            if (c.isFaceDown()) {
                newCard.turnFaceDown(true);
                if (c.isManifested()) {
                    newCard.setManifested(c.getManifestedSA());
                }
                if (c.isCloaked()) {
                    newCard.setCloaked(c.getCloakedSA());
                }
            }
            if (c.isMonstrous()) {
                newCard.setMonstrous(true);
            }
            if (c.isRenowned()) {
                newCard.setRenowned(true);
            }
            if (c.isSolved()) {
                newCard.setSolved(true);
            }
            if (c.isSaddled()) {
                newCard.setSaddled(true);
            }
            if (c.isSuspected()) {
                newCard.setSuspected(true);
            }
            if (c.isPlaneswalker()) {
                for (SpellAbility sa : c.getAllSpellAbilities()) {
                    int active = sa.getActivationsThisTurn();
                    if (sa.isPwAbility() && active > 0) {
                        SpellAbility newSa = findSAInCard(sa, newCard);
                        if (newSa != null) {
                            for (int i = 0; i < active; i++) {
                                newCard.addAbilityActivated(newSa);
                            }
                        }
                    }
                }
            }

            newCard.setFlipped(c.isFlipped());
            for (Map.Entry<Long, CardCloneStates> e : c.getCloneStates().entrySet()) {
                newCard.addCloneState(e.getValue().copy(newCard, true), e.getKey());
            }

            Multiset<CounterType> counters = c.getCounters();
            if (!counters.isEmpty()) {
                newCard.setCounters(HashMultiset.create(counters));
            }
            if (c.hasChosenPlayer()) {
                newCard.setChosenPlayer(playerMap.get(c.getChosenPlayer()));
            }
            if (c.hasChosenType()) {
                newCard.setChosenType(c.getChosenType());
            }
            if (c.hasChosenType2()) {
                newCard.setChosenType2(c.getChosenType2());
            }
            if (c.hasChosenColor()) {
                newCard.setChosenColors(Lists.newArrayList(c.getChosenColors()));
            }
            if (c.hasNamedCard()) {
                newCard.setNamedCards(Lists.newArrayList(c.getNamedCards()));
            }

            newCard.setSprocket(c.getSprocket());

            newCard.setSVars(c.getSVars());
            newCard.copyChangedSVarsFrom(c);
        }

        if (zone == ZoneType.Exile && c.isFaceDown()) {
            // Face-down exile state (foretell, "exile face down" effects) must
            // survive the copy: cards rebuilt from their paper card default to
            // face up, leaking hidden information into the copied game.
            newCard.turnFaceDownNoUpdate();
            if (c.isForetold()) {
                newCard.setForetold(true);
                if (c.isForetoldCostByEffect()) {
                    newCard.setForetoldCostByEffect(true);
                }
            }
        }

        if (zone == ZoneType.Stack) {
            newCard.setState(c.getCurrentStateName(), false);
            newCard.setBackSide(c.isBackSide());
            newGame.getStackZone().add(newCard);
        } else {
            zoneOwner.getZone(zone).add(newCard);
        }
    }

    private static SpellAbility findSAInCard(SpellAbility sa, Card c) {
        String saDesc = sa.getDescription();
        for (SpellAbility cardSa : c.getAllSpellAbilities()) {
            if (saDesc.equals(cardSa.getDescription())) {
                return cardSa;
            }
        }
        return null;
    }

    private class CopiedGameObjectMap implements IEntityMap {
        private final Game copiedGame;

        public CopiedGameObjectMap(Game copiedGame) {
            this.copiedGame = copiedGame;
        }

        @Override
        public Game getGame() {
            return copiedGame;
        }

        @Override
        public GameObject map(GameObject o) {
            return find(o);
        }

        @Override
        public Card mapPaidCard(final Card card) {
            final Card live = cardMap.get(card);
            if (live != null) {
                return live;
            }
            if (card != null && card.isToken() && origGame.findById(card.getId()) == null) {
                return copySourceLKI(card, this);
            }
            return find(card);
        }

        @Override
        public Card mapHistoricalCard(final Card card) {
            if (card == null) {
                return null;
            }
            if (card.getGamePieceType() == forge.card.GamePieceType.EFFECT && !cardMap.containsKey(card)) {
                return copySourceLKI(card, this);
            }
            return origGame.findById(card.getId()) == card ? map(card) : copySourceLKI(card, this);
        }

        @Override
        public Map<Object, Object> snapshotReferences() {
            return snapshotReferences;
        }
    }

    /**
     * Maps what a static effect refers to, as far as the copy has it: a card is looked up by identity, then by id (a
     * card that changed zones is a new object with the same id), and what is not there is left out instead of throwing.
     * Only for undoing effects; {@link #find} stays strict for everything that must exist in the copy.
     */
    private IEntityMap lenientMap(final Game newGame) {
        final Map<Integer, Card> byId = new HashMap<>();
        for (final Card c : newGame.getCardsInGame()) {
            byId.put(c.getId(), c);
        }
        return new IEntityMap() {
            @Override
            public Game getGame() {
                return newGame;
            }

            @Override
            public GameObject map(final GameObject o) {
                if (o instanceof Card) {
                    final Card found = cardMap.get(o);
                    return found != null ? found : byId.get(((Card) o).getId());
                }
                if (o instanceof Player) {
                    return playerMap.get(o);
                }
                return null;
            }

            @Override
            public CardCollection mapCollection(final CardCollectionView cards) {
                final CardCollection out = new CardCollection();
                for (final Card c : cards) {
                    final Card m = map(c);
                    if (m != null) {
                        out.add(m);
                    }
                }
                return out;
            }

            @Override
            @SuppressWarnings("unchecked")
            public <T extends GameObject> List<T> mapList(final List<T> objects) {
                final List<T> out = new ArrayList<>();
                for (final T o : objects) {
                    final GameObject m = map(o);
                    if (m != null) {
                        out.add((T) m);
                    }
                }
                return out;
            }
        };
    }

    public <T extends GameObject> T find(T o) {
        if (origGame != null && origGame.EXPERIMENTAL_RESTORE_SNAPSHOT) {
            return (T) snapshot.find(o);
        }

        T result = null;
        if (o instanceof Card) {
            result = (T) cardMap.get(o);
            if (result != null) {
                return result;
            } else {
                System.out.println("Couldn't map " + o + "/" + System.identityHashCode(o));
            }
        } else if (o instanceof Player) {
            result = (T) playerMap.get(o);
            if (result != null)
                return result;
        } else if (o instanceof SpellAbility) {
            // a spell on the stack (the target of a counterspell), only known when the stack was copied
            result = (T) stackMap.get(o);
            if (result != null)
                return result;
        }
        if (o != null)
            throw new RuntimeException("Couldn't map " + o + "/" + System.identityHashCode(o));
        return result;
    }
    public GameObject reverseFind(GameObject o) {
        if (origGame != null && origGame.EXPERIMENTAL_RESTORE_SNAPSHOT) {
            return snapshot.reverseFind(o);
        }

        GameObject result = cardMap.inverse().get(o);
        if (result != null)
            return result;
        // TODO: Have only one GameObject map?
        return playerMap.inverse().get(o);
    }
}
