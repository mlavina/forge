package forge.ai;

import java.util.Arrays;
import java.util.HashSet;
import java.util.Set;

import forge.game.ability.ApiType;
import forge.game.card.Card;
import forge.game.card.CardCollection;
import forge.game.card.CardCollectionView;
import forge.game.GameEntity;
import forge.game.keyword.Keyword;
import forge.game.player.Player;
import forge.game.spellability.SpellAbility;
import forge.game.staticability.StaticAbilityMustTarget;
import forge.game.zone.ZoneType;

/**
 * The safe self-ramp line for a land destruction spell whose search does not depend on destruction.
 */
public final class LandSearchRamp {
    private static final Set<String> SEARCH_PARAMS = new HashSet<>(Arrays.asList(
            "DB", "DefinedPlayer", "Origin", "Destination", "ChangeType", "ChangeTypeDesc",
            "ChangeNum", "Tapped", "Optional", "ShuffleNonMandatory", "SubAbility",
            "StackDescription", "SpellDescription"));

    private LandSearchRamp() {
    }

    public static boolean matches(final SpellAbility sa) {
        if (sa == null || !sa.isSpell() || sa.getApi() != ApiType.Destroy || !sa.usesTargeting()
                || !"Land".equals(sa.getParam("ValidTgts"))
                || sa.getMaxTargets() != 1 || sa.getMinTargets() != 1 || sa.hasParam("AILogic")
                || sa.hasParam("UnlessCost") || sa.hasParam("RememberDestroyed")) {
            return false;
        }
        final SpellAbility search = sa.getSubAbility();
        return search != null && search.getApi() == ApiType.ChangeZone && !search.usesTargeting()
                && "Library".equals(search.getParam("Origin"))
                && "Battlefield".equals(search.getParam("Destination"))
                && "Land.Basic".equals(search.getParam("ChangeType"))
                && "TargetedController".equals(search.getParam("DefinedPlayer"))
                && "1".equals(search.getParamOrDefault("ChangeNum", "1"))
                && (search.getSubAbility() == null || search.getSubAbility().getApi() == ApiType.Draw
                    && search.getSubAbility().getSubAbility() == null)
                && SEARCH_PARAMS.containsAll(search.getMapParams().keySet());
    }

    public static Card target(final Player ai, final SpellAbility sa) {
        if (!matches(sa) || ai.hasKeyword("LimitSearchLibrary")) {
            return null;
        }
        final CardCollectionView searchable = ai.getSearchableLibrary(sa.getSubAbility(), ai);
        if (searchable == null || searchable.stream().noneMatch(Card::isBasicLand)) {
            return null;
        }
        final SpellAbility choice = sa.copy(ai);
        choice.resetTargets();
        final CardCollection candidates = new CardCollection();
        for (final GameEntity entity : choice.getTargetRestrictions().getAllCandidates(choice)) {
            if (entity instanceof Card) {
                candidates.add((Card) entity);
            }
        }
        if (candidates.isEmpty()) {
            return null;
        }
        StaticAbilityMustTarget.filterMustTargetCards(ai, candidates, choice);
        for (final Card card : candidates) {
            if (card.getController() == ai && card.isInZone(ZoneType.Battlefield)
                    && card.isLand() && card.hasKeyword(Keyword.INDESTRUCTIBLE)) {
                return card;
            }
        }
        return null;
    }
}
