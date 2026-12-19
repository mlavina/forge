package forge.game.spellability;

import com.google.common.collect.HashMultiset;
import com.google.common.collect.Multiset;
import forge.game.GameEntity;
import forge.game.GameEntityCounterTable;
import forge.game.IEntityMap;
import forge.game.ability.AbilityKey;
import forge.game.card.Card;
import forge.game.card.CardCollection;
import forge.game.card.CardZoneTable;
import forge.game.card.CounterType;
import forge.game.mana.Mana;
import forge.game.player.Player;
import forge.game.player.PlayerCollection;
import forge.util.collect.FCollection;

import java.util.ArrayList;
import java.util.EnumMap;
import java.util.HashMap;
import java.util.Map;
import java.util.Optional;
import java.util.function.Function;

final class EventContextSnapshot {
    private final IEntityMap map;
    private final Function<Mana, Mana> copyMana;
    private final Function<Card, Card> copyLki;
    private final Map<SpellAbility, SpellAbility> abilities;
    private final Map<Object, Object> references;

    EventContextSnapshot(final IEntityMap map, final Function<Mana, Mana> copyMana,
            final Function<Card, Card> copyLki, final Map<SpellAbility, SpellAbility> abilities) {
        this.map = map;
        this.copyMana = copyMana;
        this.copyLki = copyLki;
        this.abilities = abilities;
        this.references = map.snapshotReferences();
    }

    @SuppressWarnings("unchecked")
    EnumMap<AbilityKey, Object> copy(final Map<AbilityKey, Object> source) {
        final Object cached = references.get(source);
        if (cached != null) {
            if (!(cached instanceof EnumMap<?, ?> cachedMap)
                    || cachedMap.keySet().stream().anyMatch(key -> !(key instanceof AbilityKey))) {
                throw new IllegalStateException("Invalid cached event context");
            }
            return (EnumMap<AbilityKey, Object>) cachedMap;
        }
        final EnumMap<AbilityKey, Object> result = AbilityKey.newMap();
        references.put(source, result);
        for (final Map.Entry<AbilityKey, Object> entry : source.entrySet()) {
            result.put(entry.getKey(), copyValue(entry.getValue()));
        }
        return result;
    }

    private Object copyValue(final Object value) {
        if (value == null || value instanceof String || value instanceof Byte || value instanceof Short
                || value instanceof Integer || value instanceof Long || value instanceof Float || value instanceof Double
                || value instanceof java.math.BigInteger || value instanceof java.math.BigDecimal || value instanceof Boolean
                || value instanceof Enum<?> || value instanceof CounterType) {
            return value;
        }
        final Object cached = references.get(value);
        if (cached != null) {
            return cached;
        }
        if (value instanceof Card card) {
            return map.mapHistoricalCard(card);
        }
        if (value instanceof CardCollection cards) {
            return copyCards(cards);
        }
        if (value instanceof PlayerCollection players) {
            return copyPlayers(players);
        }
        if (value instanceof CardZoneTable table) {
            final CardZoneTable result = new CardZoneTable();
            references.put(value, result);
            table.copyForSnapshot(result, this::copyCards, this::copyPlayers);
            return result;
        }
        if (value.getClass() == FCollection.class) {
            final FCollection<Object> result = new FCollection<>();
            references.put(value, result);
            for (final Object element : (FCollection<?>) value) {
                result.add(copyValue(element));
            }
            return result;
        }
        if (value.getClass() == ArrayList.class) {
            final ArrayList<Object> result = new ArrayList<>();
            references.put(value, result);
            for (final Object element : (ArrayList<?>) value) {
                result.add(copyValue(element));
            }
            return result;
        }
        if (value instanceof Player player) {
            return map.map(player);
        }
        if (value instanceof SpellAbility ability) {
            final SpellAbility result = ability.copyForSnapshot(map, copyMana, copyLki, abilities);
            references.put(value, result);
            return result;
        }
        if (value instanceof Mana mana) {
            final Mana result = copyMana.apply(mana);
            references.put(value, result);
            return result;
        }
        if (value instanceof GameEntityCounterTable.CounterColumn column) {
            final GameEntityCounterTable table = copyCounterTable(column.getTable());
            final Object existing = references.get(value);
            if (existing != null) {
                return existing;
            }
            final GameEntity entity = copyEntity(column.getEntity());
            final GameEntityCounterTable.CounterColumn result = table.snapshotColumn(entity);
            references.put(value, result);
            return result;
        }
        if (value instanceof GameEntityCounterTable table) {
            return copyCounterTable(table);
        }
        if (value instanceof Multiset<?> multiset) {
            return copyCounters(multiset);
        }
        if (value instanceof Optional<?> optional) {
            return optional.map(this::copyValue);
        }
        if (value instanceof EnumMap<?, ?> source) {
            final EnumMap<AbilityKey, Object> result = AbilityKey.newMap();
            references.put(value, result);
            for (final Map.Entry<?, ?> entry : source.entrySet()) {
                if (!(entry.getKey() instanceof AbilityKey key)) {
                    throw new IllegalStateException("Cannot snapshot event map key: " + entry.getKey());
                }
                result.put(key, copyValue(entry.getValue()));
            }
            return result;
        }
        if (value.getClass() == HashMap.class) {
            final Map<Object, Object> result = new HashMap<>();
            references.put(value, result);
            for (final Map.Entry<?, ?> entry : ((Map<?, ?>) value).entrySet()) {
                result.put(copyValue(entry.getKey()), copyValue(entry.getValue()));
            }
            return result;
        }
        throw new IllegalStateException("Cannot snapshot event context: " + value.getClass().getName());
    }

    private CardCollection copyCards(final CardCollection source) {
        final Object cached = references.get(source);
        if (cached != null) {
            return (CardCollection) cached;
        }
        final CardCollection result = new CardCollection();
        references.put(source, result);
        for (final Card card : source) {
            result.add(map.mapHistoricalCard(card));
        }
        return result;
    }

    private PlayerCollection copyPlayers(final PlayerCollection source) {
        final Object cached = references.get(source);
        if (cached != null) {
            return (PlayerCollection) cached;
        }
        final PlayerCollection result = new PlayerCollection();
        references.put(source, result);
        for (final Player player : source) {
            result.add(map.map(player));
        }
        return result;
    }

    private GameEntityCounterTable copyCounterTable(final GameEntityCounterTable source) {
        final Object cached = references.get(source);
        if (cached != null) {
            return (GameEntityCounterTable) cached;
        }
        final GameEntityCounterTable result = new GameEntityCounterTable();
        references.put(source, result);
        for (final var cell : source.cellSet()) {
            final Optional<Player> player = cell.getRowKey().map(map::map);
            result.put(player, copyEntity(cell.getColumnKey()), copyCounters(cell.getValue()));
        }
        return result;
    }

    private GameEntity copyEntity(final GameEntity entity) {
        if (entity instanceof Card card) {
            return map.mapHistoricalCard(card);
        }
        if (entity instanceof Player player) {
            return map.map(player);
        }
        throw new IllegalStateException("Cannot snapshot event entity: " + entity);
    }

    @SuppressWarnings("unchecked")
    private Multiset<CounterType> copyCounters(final Multiset<?> source) {
        final Object cached = references.get(source);
        if (cached != null) {
            return (Multiset<CounterType>) cached;
        }
        final Multiset<CounterType> result = HashMultiset.create();
        references.put(source, result);
        for (final Multiset.Entry<?> entry : source.entrySet()) {
            if (!(entry.getElement() instanceof CounterType counter)) {
                throw new IllegalStateException("Cannot snapshot event counter: " + entry.getElement());
            }
            result.add(counter, entry.getCount());
        }
        return result;
    }
}
