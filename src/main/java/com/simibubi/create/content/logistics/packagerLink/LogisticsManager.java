package com.simibubi.create.content.logistics.packagerLink;

import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Map.Entry;
import java.util.Random;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ExecutionException;

import javax.annotation.Nullable;

import org.apache.commons.lang3.mutable.MutableBoolean;

import com.google.common.cache.Cache;
import com.google.common.collect.LinkedHashMultimap;
import com.google.common.collect.Multimap;
import com.simibubi.create.api.packager.InventoryIdentifier;
import com.simibubi.create.content.logistics.BigItemStack;
import com.simibubi.create.content.logistics.packager.IdentifiedInventory;
import com.simibubi.create.content.logistics.packager.InventorySummary;
import com.simibubi.create.content.logistics.packager.PackagerBlockEntity;
import com.simibubi.create.content.logistics.packager.PackagingRequest;
import com.simibubi.create.content.logistics.packagerLink.LogisticallyLinkedBehaviour.RequestType;
import com.simibubi.create.content.logistics.stockTicker.PackageOrderWithCrafts;
import com.simibubi.create.foundation.utility.TickBasedCache;

import net.createmod.catnip.data.Pair;
import net.minecraft.world.item.ItemStack;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.Level;

public class LogisticsManager {

	private static Random r = new Random();

	public static final Cache<UUID, InventorySummary> ACCURATE_SUMMARIES = new TickBasedCache<>(1, false);
	public static final Cache<UUID, InventorySummary> SUMMARIES = new TickBasedCache<>(20, false);

	public static InventorySummary getSummaryOfNetwork(UUID freqId, boolean accurate) {
		try {
			Cache<UUID, InventorySummary> cacheToUse = accurate ? LogisticsManager.ACCURATE_SUMMARIES
					: LogisticsManager.SUMMARIES;
			return cacheToUse.get(freqId, () -> createSummaryOfNetwork(freqId));
		} catch (ExecutionException e) {
			e.printStackTrace();
		}
		return InventorySummary.EMPTY;
	}

	private static InventorySummary createSummaryOfNetwork(UUID freqId) {
		InventorySummary summaryOfLinks = new InventorySummary();
		Set<Object> processedInventories = new HashSet<>();
		for (LogisticallyLinkedBehaviour link : LogisticallyLinkedBehaviour.getAllPresent(freqId, false)) {

			// Skip inventories already presented by other links
			Object currentInventoryId = getInventoryKeyFromLink(link);
			if (currentInventoryId != null && !processedInventories.add(currentInventoryId))
				continue;

			InventorySummary summary = link.getSummary(null);
			if (summary != InventorySummary.EMPTY) {
				summaryOfLinks.contributingLinks++;
				summaryOfLinks.add(summary);
			}
		}

		return summaryOfLinks;
	}

	public static int getStockOf(UUID freqId, ItemStack stack, @Nullable IdentifiedInventory ignoredHandler) {
		int sum = 0;
		Map<CompactingDrawerKey, Integer> compacting = new HashMap<>();
		for (LogisticallyLinkedBehaviour link : LogisticallyLinkedBehaviour.getAllPresent(freqId, false)) {
			int count = link.getSummary(ignoredHandler).getCountOf(stack);
			Object key = getInventoryKeyFromLink(link);
			if (key instanceof CompactingDrawerKey drawer)
				compacting.merge(drawer, count, Math::max);
			else
				sum += count;
		}
		for (int count : compacting.values())
			sum += count;
		return sum;
	}

	public static boolean broadcastPackageRequest(UUID freqId, RequestType type, PackageOrderWithCrafts order,
			@Nullable IdentifiedInventory ignoredHandler, String address) {
		if (order.isEmpty())
			return false;

		Multimap<PackagerBlockEntity, PackagingRequest> requests = findPackagersForRequest(freqId, order,
				ignoredHandler, address);
		if (requests.isEmpty())
			return false;

		// Check if packagers have accumulated too many packages already
		for (PackagerBlockEntity packager : requests.keySet())
			if (packager.isTooBusyFor(type))
				return false;

		// Actually perform package creation
		performPackageRequests(requests);
		return true;
	}

	public static Multimap<PackagerBlockEntity, PackagingRequest> findPackagersForRequest(UUID freqId,
			PackageOrderWithCrafts order, @Nullable IdentifiedInventory ignoredHandler, String address) {
		List<BigItemStack> stacks = new ArrayList<>();

		for (BigItemStack stack : order.stacks())
			if (!stack.stack.isEmpty() && stack.count > 0)
				stacks.add(stack);

		Multimap<PackagerBlockEntity, PackagingRequest> requests = LinkedHashMultimap.create();

		// Packages need to track their index and successors for successful defrag
		Iterable<LogisticallyLinkedBehaviour> allAvailableLinks = LogisticallyLinkedBehaviour.getAllPresent(freqId,
				true);

		// Group links by InventoryIdentifier and randomly select one from each group
		Map<Object, List<LogisticallyLinkedBehaviour>> linksByInventory = new HashMap<>();
		List<LogisticallyLinkedBehaviour> availableLinks = new ArrayList<>();

		// Group links by their inventory identifier
		for (LogisticallyLinkedBehaviour link : allAvailableLinks) {
			Object inventoryId = getInventoryKeyFromLink(link);
			if (inventoryId != null) {
				linksByInventory.computeIfAbsent(inventoryId, k -> new ArrayList<>()).add(link);
			} else {
				// Links without inventory identifier are added directly
				availableLinks.add(link);
			}
		}

		// Randomly select one link from each inventory group
		for (List<LogisticallyLinkedBehaviour> linkGroup : linksByInventory.values()) {
			if (!linkGroup.isEmpty()) {
				LogisticallyLinkedBehaviour selectedLink = linkGroup.get(r.nextInt(linkGroup.size()));
				availableLinks.add(selectedLink);
			}
		}

		List<LogisticallyLinkedBehaviour> usedLinks = new ArrayList<>();
		MutableBoolean finalLinkTracker = new MutableBoolean(false);

		// First box needs to carry the order specifics for successful defrag
		PackageOrderWithCrafts context = order;

		// Packages from future orders should not be merged in the packager queue
		int orderId = r.nextInt();

		for (int i = 0; i < stacks.size(); i++) {
			BigItemStack entry = stacks.get(i);
			int remainingCount = entry.count;
			boolean finalEntry = i == stacks.size() - 1;
			ItemStack requestedItem = entry.stack;
			boolean reservationConflict = false;

			for (LogisticallyLinkedBehaviour link : availableLinks) {
				int usedIndex = usedLinks.indexOf(link);
				int linkIndex = usedIndex == -1 ? usedLinks.size() : usedIndex;
				MutableBoolean isFinalLink = new MutableBoolean(false);
				if (linkIndex == usedLinks.size() - 1)
					isFinalLink = finalLinkTracker;

				// Only send context and craftingContext with first package
				Pair<PackagerBlockEntity, PackagingRequest> request = link.processRequest(requestedItem, remainingCount,
						address, linkIndex, isFinalLink, orderId, context, ignoredHandler);
				if (request == null)
					continue;

				PackagerBlockEntity packager = request.getFirst();
				PackagingRequest proposed = request.getSecond();
				int processedCount = packager.availableAfterRequests(requests.get(packager), proposed.item(), proposed.getCount());
				if (processedCount < proposed.getCount())
					reservationConflict = true;
				if (processedCount <= 0)
					continue;
				proposed.count().setValue(processedCount);
				requests.put(packager, proposed);
				if (processedCount > 0 && usedIndex == -1) {
					context = null;
					usedLinks.add(link);
					finalLinkTracker = isFinalLink;
				}

				remainingCount -= processedCount;
				if (remainingCount > 0)
					continue;
				if (finalEntry)
					finalLinkTracker.setTrue();
				break;
			}
			// Counts for convertible variants are individually available, not simultaneously available.
			// Reject conflicting mixed orders before creating any packages rather than shipping a partial order.
			if (remainingCount > 0 && reservationConflict)
				return LinkedHashMultimap.create();
		}
		return requests;
	}

	@Nullable
	private static Object getInventoryKeyFromLink(LogisticallyLinkedBehaviour link) {

		if (!(link.blockEntity instanceof PackagerLinkBlockEntity plbe)) {
			return null;
		}

		PackagerBlockEntity packager = plbe.getPackager();
		if (packager == null || packager.targetInventory.getInventoryRefreshingIfInvalidated() == null) {
			return null;
		}

		CompactingDrawerKey compacting = getCompactingDrawerKey(packager);
		if (compacting != null)
			return compacting;
		IdentifiedInventory identifiedInventory = packager.targetInventory.getIdentifiedInventory();
		InventoryIdentifier result = identifiedInventory != null ? identifiedInventory.identifier() : null;
		return result;
	}

	/**
	 * Factory gauges can plan several frequencies before dispatching any of them. A single
	 * compacting inventory may be linked to more than one frequency, so per-frequency
	 * reservation tests alone are insufficient.
	 */
	public static boolean canFulfillCombinedRequests(List<Multimap<PackagerBlockEntity, PackagingRequest>> groups) {
		if (groups.size() < 2)
			return true;
		record Allocation(PackagerBlockEntity packager, IdentifiedInventory inventory, PackagingRequest request) {}
		List<Allocation> allocations = new ArrayList<>();
		for (Multimap<PackagerBlockEntity, PackagingRequest> group : groups) {
			for (Map.Entry<PackagerBlockEntity, PackagingRequest> entry : group.entries()) {
				PackagerBlockEntity packager = entry.getKey();
				if (packager.targetInventory.getInventoryRefreshingIfInvalidated() == null)
					return false;
				IdentifiedInventory inventory = packager.targetInventory.getIdentifiedInventory();
				if (inventory == null)
					return false;
				List<PackagingRequest> prior = new ArrayList<>();
				for (Allocation allocation : allocations) {
					if (allocation.packager().getLevel() != packager.getLevel())
						continue;
					if (allocation.packager() == packager || allocation.inventory().handler() == inventory.handler()
						|| packager.isTargetingSameInventory(allocation.inventory())
						|| allocation.packager().isTargetingSameInventory(inventory)
						|| targetsSameCompactingDrawer(packager, allocation.packager()))
						prior.add(allocation.request());
				}
				PackagingRequest request = entry.getValue();
				if (!prior.isEmpty() && packager.availableAfterRequests(prior, request.item(), request.getCount()) < request.getCount())
					return false;
				allocations.add(new Allocation(packager, inventory, request));
			}
		}
		return true;
	}

	// Storage Drawers creates a different sided wrapper for each face of the same
	// compacting block. The fallback identifier can therefore differ despite a shared pool.
	private record CompactingDrawerKey(Level level, BlockPos pos) {}

	@Nullable
	private static CompactingDrawerKey getCompactingDrawerKey(PackagerBlockEntity packager) {
		var pos = packager.targetInventory.getTarget().getOpposite().getPos();
		var level = packager.getLevel();
		if (level == null || !level.isLoaded(pos))
			return null;
		var id = BuiltInRegistries.BLOCK.getKey(level.getBlockState(pos).getBlock());
		if (id.getNamespace().equals("storagedrawers")
			&& (id.getPath().startsWith("compacting_") || id.getPath().startsWith("framed_compacting_")))
			return new CompactingDrawerKey(level, pos.immutable());
		return null;
	}

	private static boolean targetsSameCompactingDrawer(PackagerBlockEntity a, PackagerBlockEntity b) {
		CompactingDrawerKey key = getCompactingDrawerKey(a);
		return key != null && key.equals(getCompactingDrawerKey(b));
	}

	public static void performPackageRequests(Multimap<PackagerBlockEntity, PackagingRequest> requests) {
		Map<PackagerBlockEntity, Collection<PackagingRequest>> asMap = requests.asMap();
		for (Entry<PackagerBlockEntity, Collection<PackagingRequest>> entry : asMap.entrySet()) {
			ArrayList<PackagingRequest> queuedRequests = new ArrayList<>(entry.getValue());
			PackagerBlockEntity packager = entry.getKey();

			if (!queuedRequests.isEmpty())
				packager.flashLink();
			for (int i = 0; i < 100; i++) {
				if (queuedRequests.isEmpty())
					break;
				packager.attemptToSend(queuedRequests);
			}

			packager.triggerStockCheck();
			packager.notifyUpdate();
		}
	}

}
