package com.simibubi.create.content.logistics.packager;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Function;

import net.fabricmc.fabric.api.transfer.v1.storage.Storage;
import net.fabricmc.fabric.api.transfer.v1.storage.StorageView;
import net.fabricmc.fabric.api.transfer.v1.transaction.Transaction;
import net.fabricmc.fabric.api.transfer.v1.transaction.TransactionContext;

/** Experimental attribution of existing stock scans; does not add extraction probes. */
final class SharedStockScanner {
	private SharedStockScanner() {}

	record Scan<T>(Map<T, Long> sequential, Map<T, Long> independentlyAvailable, Map<T, Long> visible) {}
	record DetailedScan<T, K>(Scan<T> summary, Map<T, Map<K, Long>> knownByResource) {}

	static <T> Scan<T> scanWithSequential(Storage<T> storage) {
		return SharedStockScanner.<T,Object>scanWithDetails(storage, null).summary();
	}

	static <T, K> DetailedScan<T, K> scanWithDetails(Storage<T> storage, Function<StorageView<T>, K> identity) {
		Map<T, Long> visible = new LinkedHashMap<>();
		for (StorageView<T> view : storage.nonEmptyViews())
			visible.merge(view.getResource(), view.getAmount(), SharedStockScanner::saturatingAdd);

		Map<T, Long> sequential = new LinkedHashMap<>();
		Map<T, Map<K, Long>> known = identity == null ? Map.of() : new LinkedHashMap<>();
		Map<T, Long> observedDuringScan = new LinkedHashMap<>();
		try (Transaction transaction = Transaction.openOuter()) {
			for (StorageView<T> view : storage.nonEmptyViews()) {
				T item = view.getResource();
				long amount = view.getAmount();
				observedDuringScan.merge(item, amount, SharedStockScanner::saturatingAdd);
				K key = identity == null ? null : identity.apply(view);
				long extracted = view.extract(item, amount, transaction);
				if (extracted > 0) {
					sequential.merge(item, extracted, SharedStockScanner::saturatingAdd);
					if (key != null) known.computeIfAbsent(item, $ -> new LinkedHashMap<>())
						.merge(key, extracted, SharedStockScanner::saturatingAdd);
				}
			}
		}

		Map<T, Long> independent = new LinkedHashMap<>(sequential);
		for (Map.Entry<T, Long> entry : visible.entrySet()) {
			T resource = entry.getKey();
			if (entry.getValue() <= observedDuringScan.getOrDefault(resource, 0L))
				continue;
			Map<K, Long> independentlyKnown = identity == null ? null : new LinkedHashMap<>();
			try (Transaction transaction = Transaction.openOuter()) {
				long independentlyAvailable = extractMatching(storage, resource, entry.getValue(), transaction,
					identity, independentlyKnown);
				if (independentlyAvailable > sequential.getOrDefault(resource, 0L)) {
					independent.put(resource, independentlyAvailable);
					if (independentlyKnown != null) {
						if (independentlyKnown.isEmpty()) known.remove(resource);
						else known.put(resource, independentlyKnown);
					}
				}
			}
		}
		return new DetailedScan<>(new Scan<>(sequential, independent, visible), known);
	}

	static <T> long availableAfter(Storage<T> storage, List<Map.Entry<T, Long>> previous, T resource, long maxAmount) {
		try (Transaction transaction = Transaction.openOuter()) {
			for (Map.Entry<T, Long> reservation : previous)
				if (extractMatching(storage, reservation.getKey(), reservation.getValue(), transaction) != reservation.getValue())
					return 0;
			return extractMatching(storage, resource, maxAmount, transaction);
		}
	}

	private static <T> long extractMatching(Storage<T> storage, T resource, long max, TransactionContext transaction) {
		return extractMatching(storage, resource, max, transaction, null, null);
	}

	private static <T, K> long extractMatching(Storage<T> storage, T resource, long max, TransactionContext transaction,
		Function<StorageView<T>, K> identity, Map<K, Long> attributed) {
		long remaining = max;
		for (StorageView<T> view : storage.nonEmptyViews()) {
			if (remaining <= 0) break;
			if (!resource.equals(view.getResource())) continue;
			K key = identity == null ? null : identity.apply(view);
			long extracted = view.extract(resource, remaining, transaction);
			remaining -= extracted;
			if (extracted > 0 && key != null && attributed != null)
				attributed.merge(key, extracted, SharedStockScanner::saturatingAdd);
		}
		return max - remaining;
	}

	private static long saturatingAdd(long left, long right) {
		return left > Long.MAX_VALUE - right ? Long.MAX_VALUE : left + right;
	}
}
