package com.simibubi.create.content.logistics.packager;

import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Set;
import java.util.Iterator;
import java.util.function.Function;
import java.util.stream.StreamSupport;

import net.fabricmc.fabric.api.transfer.v1.storage.Storage;
import net.fabricmc.fabric.api.transfer.v1.storage.StorageView;
import net.fabricmc.fabric.api.transfer.v1.transaction.TransactionContext;

/** A physical pool exclusion that preserves original provider views and their filters. */
public final class PoolExclusion {
    private PoolExclusion() {}

    public record Stock(long count, Map<Object, Long> known) {}

    /** Exclude attributed physical stock. If an attribution is impossible, decline this route. */
    public static Stock subtract(long total, Map<Object, Long> known, Set<?> excluded) {
        if (total < 0)
            return new Stock(0, Map.of());
        if (excluded.isEmpty())
            return new Stock(total, known); // caller's scan map is already read-only

        long measured = 0;
        long removed = 0;
        Map<Object, Long> remaining = new LinkedHashMap<>();
        for (var entry : known.entrySet()) {
            long count = entry.getValue();
            if (count < 0 || count > total - measured)
                return new Stock(0, Map.of());
            measured += count;
            if (excluded.contains(entry.getKey()))
                removed += count;
            else
                remaining.put(entry.getKey(), count);
        }
        return new Stock(total - removed, Map.copyOf(remaining));
    }

    /** Include even empty slots when getting destination identity; never extract to discover it. */
    static <T, K> Set<K> keys(Storage<T> storage, Function<StorageView<T>, K> identity) {
        if (storage == null)
            return Set.of();
        return StreamSupport.stream(storage.spliterator(), false)
            .map(identity).filter(java.util.Objects::nonNull)
            .collect(java.util.stream.Collectors.toUnmodifiableSet());
    }

    /** Do not use the unwrapped leaf as an extraction endpoint. */
    static <T> Iterable<StorageView<T>> eligibleViews(Storage<T> storage, Set<?> excluded,
        Function<StorageView<T>, ?> identity) {
        if (excluded.isEmpty())
            return storage.nonEmptyViews();
        return () -> StreamSupport.stream(storage.nonEmptyViews().spliterator(), false)
            .filter(view -> {
                Object key = identity.apply(view);
                return key == null || !excluded.contains(key);
            }).iterator();
    }

    /** Filtering adapter for the existing view-by-view reservation code only. */
    static <T> Storage<T> forReservation(Storage<T> original, Set<?> excluded, Function<StorageView<T>, ?> identity) {
        if (excluded.isEmpty())
            return original;
        return new Storage<>() {
            @Override public Iterator<StorageView<T>> iterator() {
                return eligibleViews(original, excluded, identity).iterator();
            }
            @Override public long insert(T resource, long maxAmount, TransactionContext transaction) {
                return 0;
            }
            @Override public long extract(T resource, long maxAmount, TransactionContext transaction) {
                long remaining = maxAmount;
                for (StorageView<T> view : this.nonEmptyViews()) {
                    if (remaining == 0)
                        break;
                    if (resource.equals(view.getResource()))
                        remaining -= view.extract(resource, remaining, transaction);
                }
                return maxAmount - remaining;
            }
        };
    }
}
