package com.simibubi.create.content.logistics.packager;

import java.util.LinkedHashMap;
import java.util.Map;

/** Combine per-route independent stock counts without re-extracting from the inventory. */
public final class FractionalStockAccumulator<T> {
	private final Map<T, Long> unknownByResource = new LinkedHashMap<>();
	private final Map<T, Map<Object, Long>> knownByResource = new LinkedHashMap<>();

	public void add(T resource, long amount, Map<Object, Long> measuredKnown) {
		if (amount <= 0) return;
		long attributed = 0;
		for (long count : measuredKnown.values()) {
			if (count < 0 || count > amount - attributed) {
				unknownByResource.merge(resource, amount, FractionalStockAccumulator::saturatingAdd);
				return; // Untrustworthy attribution must not remove known-good displayed stock.
			}
			attributed += count;
		}
		unknownByResource.merge(resource, amount - attributed, FractionalStockAccumulator::saturatingAdd);
		Map<Object, Long> unique = knownByResource.computeIfAbsent(resource, $ -> new LinkedHashMap<>());
		measuredKnown.forEach((key, count) -> unique.merge(key, count, Math::max));
	}

	public long getCount(T resource) {
		long total = unknownByResource.getOrDefault(resource, 0L);
		for (long count : knownByResource.getOrDefault(resource, Map.of()).values())
			total = saturatingAdd(total, count);
		return total;
	}

	private static long saturatingAdd(long a,long b) {return a > Long.MAX_VALUE-b ? Long.MAX_VALUE : a+b;}
}
