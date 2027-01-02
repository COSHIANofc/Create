package com.simibubi.create.content.logistics.packager;

import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.util.Objects;
import java.util.function.Function;
import java.util.function.Predicate;

import net.fabricmc.fabric.api.transfer.v1.storage.StorageView;

/** Candidate adapter for the exact SD 12.15.1 + Tom 1.7.1 + audited Fabric transfer API.
 * Call only after checking these versions. Unknown structures fall back to ordinary validation.
 * Does not call extract, insert, storage setters, or transaction APIs.
 */
final class ReadOnlyDrawerDescriptor {
    private static final String LEAF = "com.jaquadro.minecraft.storagedrawers.inventory.DrawerStackStorage";
    private static final String WRAPPER = "com.jaquadro.minecraft.storagedrawers.inventory.DrawerStorageImpl";
    private static final String DRAWER = "com.jaquadro.minecraft.storagedrawers.block.tile.tiledata.FractionalDrawerGroup$FractionalDrawer";
    private static final String POOL = "com.jaquadro.minecraft.storagedrawers.block.tile.tiledata.FractionalDrawerGroup$FractionalStorage";
    private static final String ATTR_PROVIDER = "com.jaquadro.minecraft.storagedrawers.api.storage.IDrawerAttributesProvider";
    private static final String TOM = "com.tom.storagemod.util.FilteredStorage";
    private static final String TOM_VIEW = TOM + "$FilteringStorageView";
    private static final String FABRIC = "net.fabricmc.fabric.api.transfer.v1.storage.base.FilteringStorage";
    private static final String FABRIC_VIEW = FABRIC + "$FilteringStorageView";
    private static final String INVENTORY_SLOT = "net.fabricmc.fabric.impl.transfer.item.InventorySlotWrapper";
    private static final String INVENTORY_STORAGE = "net.fabricmc.fabric.impl.transfer.item.InventoryStorageImpl";
    private static final String FILTER_HANDLER = "com.tom.storagemod.util.ItemFilterHandler";
    private static final String FILTER_CONNECTOR = "com.tom.storagemod.tile.FilteredInventoryCableConnectorBlockEntity";
    private ReadOnlyDrawerDescriptor() {}

    private record PoolKey(Object identity) {
        @Override public boolean equals(Object other) {return other instanceof PoolKey k && identity == k.identity;}
        @Override public int hashCode() {return System.identityHashCode(identity);}
    }

    private record InventoryKey(Object inventory, int slot) {
        @Override public boolean equals(Object other) {return other instanceof InventoryKey k && inventory == k.inventory && slot == k.slot;}
        @Override public int hashCode() {return 31 * System.identityHashCode(inventory) + slot;}
    }

    static <T> ReadOnlyReplayPlan.View<T> describe(StorageView<T> original, Function<T, Object> stackFactory,
        Predicate<Object> plainChest, Predicate<Object> basicFilterStack) {
        T resource = null;
        try {
            resource = original.getResource();
            if (resource == null)
                return ReadOnlyReplayPlan.View.unknown(null);
            Object leaf = original;
            long keep = 0;
            boolean allowed = true;
            int depth = 0;
            while (!named(leaf, LEAF) && !named(leaf, INVENTORY_SLOT)) {
                if (++depth > 8)
                    return ReadOnlyReplayPlan.View.unknown(resource);
                if (named(leaf, TOM_VIEW)) {
                    Object owner = read(leaf, "this$0");
                    if (!named(owner, TOM))
                        return ReadOnlyReplayPlan.View.unknown(resource);
                    if ((boolean) read(owner, "keepLastInSlot"))
                        keep++;
                    leaf = read(leaf, "delegate");
                } else if (named(leaf, FABRIC_VIEW)) {
                    Object owner = read(leaf, "this$0");
                    // The parent must be an exact audited Tom wrapper. No arbitrary filter callbacks.
                    if (!named(owner, TOM) || !isBasicConnectorFilter(owner, basicFilterStack))
                        return ReadOnlyReplayPlan.View.unknown(resource);
                    Class<?> base = Class.forName(FABRIC, false, owner.getClass().getClassLoader());
                    Method canExtract = base.getDeclaredMethod("canExtract", Object.class);
                    if (!canExtract.trySetAccessible())
                        return ReadOnlyReplayPlan.View.unknown(resource);
                    allowed &= (boolean) canExtract.invoke(owner, resource);
                    leaf = read(leaf, "backingView");
                } else {
                    return ReadOnlyReplayPlan.View.unknown(resource);
                }
            }
            if (!(leaf instanceof StorageView<?> raw) || original.getUnderlyingView() != raw
                || !Objects.equals(raw.getResource(), resource))
                return ReadOnlyReplayPlan.View.unknown(resource);
            if (named(leaf, INVENTORY_SLOT)) {
                Object storage = read(leaf, "storage");
                if (!named(storage, INVENTORY_STORAGE))
                    return ReadOnlyReplayPlan.View.unknown(resource);
                Object inventory = read(storage, "inventory");
                // Vanilla single chest has the audited Fabric lootable-container mixin only.
                // Compound chest, sided inventories and arbitrary special logic must use fallback.
                if (!plainChest.test(inventory) || read(leaf, "specialInv") != inventory)
                    return ReadOnlyReplayPlan.View.unknown(resource);
                int slot = (int) read(leaf, "slot");
                long amount = raw.getAmount();
                if (slot < 0 || amount < 0 || amount > raw.getCapacity() || original.getAmount() != amount - keep)
                    return ReadOnlyReplayPlan.View.unknown(resource);
                return new ReadOnlyReplayPlan.View<>(resource, new InventoryKey(inventory, slot),
                    amount, 1, keep, allowed);
            }

            Object storage = read(leaf, "storage");
            if (!named(storage, WRAPPER))
                return ReadOnlyReplayPlan.View.unknown(resource);
            int slot = (int) read(leaf, "slot");
            if (slot < 0)
                return ReadOnlyReplayPlan.View.unknown(resource);
            Object drawer = invoke(storage, storage.getClass().getDeclaredMethod("getDrawer", int.class), slot);
            if (!named(drawer, DRAWER))
                return ReadOnlyReplayPlan.View.unknown(resource);
            Object pool = read(drawer, "storage");
            int poolSlot = (int) read(drawer, "slot");
            if (!named(pool, POOL))
                return ReadOnlyReplayPlan.View.unknown(resource);
            // getConversionRate() exposes a ratio relative to slot 0, NOT the actual pooled unit cost.
            int[] costs = (int[]) read(pool, "convRate");
            if (poolSlot < 0 || poolSlot >= costs.length || costs[poolSlot] <= 0)
                return ReadOnlyReplayPlan.View.unknown(resource);
            long rate = costs[poolSlot];
            long units = ((Number) call(pool, "getPooledCount")).longValue();
            Object attributes = call(pool, "getAttributes");
            if (units < 0 || (boolean) call(attributes, "isUnlimitedVending") || costs[0] <= 0)
                return ReadOnlyReplayPlan.View.unknown(resource);
            int baseCapacity = (int) invoke(pool, pool.getClass().getMethod("getMaxCapacity", int.class), 0);
            long capacityUnits = (long) baseCapacity * costs[0];
            // Storage Drawers clamps pooledCount on setStoredItemCount; do not emulate over-capacity
            // inventories or its int-overflow edge cases.
            if (baseCapacity < 0 || capacityUnits > Integer.MAX_VALUE || units > capacityUnits)
                return ReadOnlyReplayPlan.View.unknown(resource);
            if (raw.getAmount() != units / rate || original.getAmount() != units / rate - keep)
                return ReadOnlyReplayPlan.View.unknown(resource);

            Object group = read(storage, "group");
            Object side = read(storage, "side");
            Class<?> provider = Class.forName(ATTR_PROVIDER, false, storage.getClass().getClassLoader());
            if (side != null && provider.isInstance(group)) {
                Object sided = invoke(group, provider.getMethod("getDrawerAttributes"));
                Field sideField = storage.getClass().getDeclaredField("side");
                Object connectionMode = invoke(sided, sided.getClass().getMethod("getSidedConnectionModeAbs",
                    sideField.getType()), side);
                allowed &= (boolean) call(connectionMode, "canExtPull");
            }
            Object stack = stackFactory.apply(resource);
            if (stack == null)
                return ReadOnlyReplayPlan.View.unknown(resource);
            allowed &= (boolean) invoke(drawer, drawer.getClass().getMethod("canItemBeExtracted", stack.getClass()), stack);
            return new ReadOnlyReplayPlan.View<>(resource, new PoolKey(pool), units, rate, keep, allowed);
        } catch (ReflectiveOperationException | RuntimeException | LinkageError e) {
            return ReadOnlyReplayPlan.View.unknown(resource);
        }
    }

    /** The exact connector's predicate closes over its own ItemFilterHandler and allowList.
     * Unknown callbacks and custom IItemFilter items may depend on live inventory; do not evaluate them.
     */
    private static boolean isBasicConnectorFilter(Object owner, Predicate<Object> basicFilterStack)
        throws ReflectiveOperationException {
        Object predicate = read(owner, "filter");
        if (predicate == null || !predicate.getClass().isSynthetic()
            || !predicate.getClass().getName().startsWith(FILTER_CONNECTOR + "$$Lambda$"))
            return false;
        Object handler = null;
        Object connector = null;
        Field[] captures = predicate.getClass().getDeclaredFields();
        if (captures.length != 2)
            return false;
        for (Field capture : captures) {
            if (!capture.trySetAccessible())
                return false;
            Object value = capture.get(predicate);
            if (named(value, FILTER_HANDLER))
                handler = value;
            else if (named(value, FILTER_CONNECTOR))
                connector = value;
            else
                return false;
        }
        if (handler == null || connector == null || !(read(handler, "filter") instanceof java.util.List<?> items))
            return false;
        return items.stream().allMatch(basicFilterStack);
    }

    private static boolean named(Object value, String name) {
        return value != null && value.getClass().getName().equals(name);
    }
    private static Object read(Object object, String field) throws ReflectiveOperationException {
        Field value = object.getClass().getDeclaredField(field);
        if (!value.trySetAccessible())
            throw new IllegalAccessException(field);
        return value.get(object);
    }
    private static Object call(Object object, String method) throws ReflectiveOperationException {
        return invoke(object, object.getClass().getMethod(method));
    }
    private static Object invoke(Object object, Method method, Object... args) throws ReflectiveOperationException {
        if (!method.trySetAccessible())
            throw new IllegalAccessException(method.getName());
        return method.invoke(object, args);
    }
}
