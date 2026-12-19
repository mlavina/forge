package forge.game;

import forge.game.card.Card;
import forge.game.card.CardCollection;
import forge.game.card.CardCollectionView;
import forge.game.player.Player;
import forge.game.replacement.ReplacementEffect;
import forge.game.trigger.Trigger;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

public interface IEntityMap {
    Game getGame();

    GameObject map(GameObject o);

    default Player map(final Player p) {
        return (Player) map((GameObject) p);
    }

    default Card map(final Card c) {
        return (Card) map((GameObject) c);
    }

    default Card mapPaidCard(final Card c) {
        return map(c);
    }

    default Card mapHistoricalCard(final Card c) {
        return mapPaidCard(c);
    }

    default Map<Object, Object> snapshotReferences() {
        throw new IllegalStateException("Snapshot reference cache is unavailable");
    }

    default Trigger mapTrigger(final Trigger trigger) {
        throw new IllegalStateException("Cannot snapshot trigger provenance: " + trigger);
    }

    default ReplacementEffect mapReplacement(final ReplacementEffect replacement) {
        throw new IllegalStateException("Cannot snapshot replacement provenance: " + replacement);
    }

    default GameEntity map(final GameEntity e) {
        return (GameEntity) map((GameObject) e);
    }

    default CardCollection mapCollection(final CardCollectionView cards) {
        final CardCollection collection = new CardCollection();
        for (final Card c : cards) {
            collection.add(map(c));
        }
        return collection;
    }

    @SuppressWarnings("unchecked")
    default <T extends GameObject> List<T> mapList(final List<T> objects) {
        final List<T> result = new ArrayList<>();
        for (final T o : objects) {
            result.add((T) map(o));
        }
        return result;
    }

}
