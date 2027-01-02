package com.simibubi.create.content.logistics.packager;

import java.util.ArrayList;
import java.util.List;
import java.util.IdentityHashMap;
import java.util.Map;

import net.fabricmc.fabric.api.transfer.v1.item.ItemVariant;
import net.minecraft.world.level.block.entity.ChestBlockEntity;
import net.minecraft.world.item.ItemStack;
import net.fabricmc.fabric.api.transfer.v1.storage.StorageView;
import net.fabricmc.fabric.api.transfer.v1.transaction.Transaction;
import net.fabricmc.loader.api.FabricLoader;

/** Attempt an exact, read-only proof; preserve the existing replay when any required view is unknown. */
public final class ReadOnlyDrawerReplay {
    private static final boolean SUPPORTED = isVersion("storagedrawers", "12.15.1")
        && isVersion("toms_storage", "1.7.1")
        && isVersion("fabric-transfer-api-v1", "3.3.6+8dd72ea377");

    private ReadOnlyDrawerReplay() {}

    public static boolean isSupported() {
        return SUPPORTED;
    }

    private static boolean isVersion(String id, String version) {
        return FabricLoader.getInstance().getModContainer(id)
            .map(mod -> mod.getMetadata().getVersion().getFriendlyString().equals(version)).orElse(false);
    }

    private static boolean isBasicFilterStack(Object input) {
        if (!(input instanceof ItemStack stack))
            return false;
        if (stack.isEmpty())
            return true;
        try {
            Class<?> filter = Class.forName("com.tom.storagemod.item.IItemFilter", false, stack.getClass().getClassLoader());
            return !filter.isInstance(stack.getItem());
        } catch (ReflectiveOperationException | LinkageError e) {
            return false;
        }
    }

    public static boolean validateOrReplay(List<RequestReplayValidator.Reservation<ItemVariant>> reservations) {
        if (reservations.isEmpty())
            return true;
        if (!SUPPORTED)
            return RequestReplayValidator.canReplay(reservations);
        if (Transaction.isOpen())
            return false;

        List<ReadOnlyReplayPlan.Request<ItemVariant>> requests = new ArrayList<>();
        Map<Object, Boolean> checkedChests = new IdentityHashMap<>();
        try {
            for (var reservation : reservations) {
                List<ReadOnlyReplayPlan.View<ItemVariant>> views = new ArrayList<>();
                // Same iteration and resource selection as RequestReplayValidator. A view with an
                // unrecognized implementation must not be interpreted as an independent pool.
                for (StorageView<ItemVariant> view : reservation.provider().nonEmptyViews()) {
                    ItemVariant resource = view.getResource();
                    if (resource != null && !reservation.resource().equals(resource))
                        continue;
                    views.add(ReadOnlyDrawerDescriptor.describe(view, ItemVariant::toStack,
                        inventory -> checkedChests.computeIfAbsent(inventory, value ->
                            value != null && value.getClass() == ChestBlockEntity.class
                                && !((ChestBlockEntity) value).saveWithFullMetadata().contains("LootTable")),
                        ReadOnlyDrawerReplay::isBasicFilterStack));
                }
                requests.add(new ReadOnlyReplayPlan.Request<>(reservation.resource(), reservation.amount(), views));
            }
        } catch (RuntimeException | LinkageError e) {
            return RequestReplayValidator.canReplay(reservations);
        }

        return switch (ReadOnlyReplayPlan.validate(requests)) {
            case FEASIBLE -> true;
            case INFEASIBLE -> false;
            case UNKNOWN -> RequestReplayValidator.canReplay(reservations);
        };
    }
}
