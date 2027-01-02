package com.simibubi.create.content.logistics.packager;

import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.util.Optional;

import net.fabricmc.fabric.api.transfer.v1.storage.StorageView;

/** Experimental read-only identity bridge for exactly Storage Drawers 12.15.1. */
final class FractionalDrawerIdentity {
	private static final String LEAF = "com.jaquadro.minecraft.storagedrawers.inventory.DrawerStackStorage";
	private static final String WRAPPER = "com.jaquadro.minecraft.storagedrawers.inventory.DrawerStorageImpl";
	private static final String FRACTION = "com.jaquadro.minecraft.storagedrawers.block.tile.tiledata.FractionalDrawerGroup$FractionalDrawer";
	private static final String POOL = "com.jaquadro.minecraft.storagedrawers.block.tile.tiledata.FractionalDrawerGroup$FractionalStorage";
	private FractionalDrawerIdentity() {}

	static boolean isDirectDrawerStorage(Object storage) {
		return storage != null && storage.getClass().getName().equals(WRAPPER);
	}

	/** Never compare mod object equals() implementations or coordinates across dimensions. */
	static final class Key {
		private final Object pool;
		Key(Object pool) { this.pool = pool; }
		@Override public boolean equals(Object other) { return other instanceof Key k && pool == k.pool; }
		@Override public int hashCode() { return System.identityHashCode(pool); }
	}

	private record LeafAccess(Field storage, Field slot, Method getDrawer) {}
	private static final ClassValue<Optional<LeafAccess>> ACCESS = new ClassValue<>() {
		@Override protected Optional<LeafAccess> computeValue(Class<?> type) {
			if (!type.getName().equals(LEAF)) return Optional.empty();
			try {
				Field storage = type.getDeclaredField("storage"), slot = type.getDeclaredField("slot");
				if (!storage.getType().getName().equals(WRAPPER) || slot.getType() != int.class)
					return Optional.empty();
				Method drawer = storage.getType().getDeclaredMethod("getDrawer", int.class);
				if (!storage.trySetAccessible() || !slot.trySetAccessible() || !drawer.trySetAccessible())
					return Optional.empty();
				return Optional.of(new LeafAccess(storage, slot, drawer));
			} catch (ReflectiveOperationException | SecurityException ex) {
				return Optional.empty();
			}
		}
	};
	private static final ClassValue<Optional<Field>> POOL_ACCESS = new ClassValue<>() {
		@Override protected Optional<Field> computeValue(Class<?> type) {
			if (!type.getName().equals(FRACTION)) return Optional.empty();
			try {
				Field pool = type.getDeclaredField("storage");
				return pool.getType().getName().equals(POOL) && pool.trySetAccessible()
					? Optional.of(pool) : Optional.empty();
			} catch (ReflectiveOperationException | SecurityException ex) {
				return Optional.empty();
			}
		}
	};

	/** Caller must have verified the exact supported mod version. Never use the unwrapped view for extraction. */
	static Key identify(StorageView<?> view) {
		String viewClass = view.getClass().getName();
		if (!viewClass.equals(LEAF)
			&& !viewClass.equals("com.tom.storagemod.util.FilteredStorage$FilteringStorageView")
			&& !viewClass.equals("net.fabricmc.fabric.api.transfer.v1.storage.base.FilteringStorage$FilteringStorageView"))
			return null;
		StorageView<?> leaf = view.getUnderlyingView();
		if (leaf == null) return null;
		LeafAccess access = ACCESS.get(leaf.getClass()).orElse(null);
		if (access == null) return null;
		try {
			Object storage = access.storage().get(leaf);
			int slot = access.slot().getInt(leaf);
			if (storage == null || slot < 0) return null;
			Object drawer = access.getDrawer().invoke(storage, slot);
			if (drawer == null) return null;
			Field poolField = POOL_ACCESS.get(drawer.getClass()).orElse(null);
			if (poolField == null) return null;
			Object pool = poolField.get(drawer);
			return pool == null ? null : new Key(pool);
		} catch (ReflectiveOperationException | SecurityException ex) {
			return null;
		}
	}
}
