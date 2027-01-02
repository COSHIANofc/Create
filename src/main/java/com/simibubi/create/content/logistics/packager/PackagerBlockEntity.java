package com.simibubi.create.content.logistics.packager;

import java.util.Collection;
import java.util.HashSet;
import java.util.LinkedList;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;

import org.jetbrains.annotations.Nullable;

import com.simibubi.create.AllBlocks;
import com.simibubi.create.AllSoundEvents;
import com.simibubi.create.Create;
import com.simibubi.create.api.packager.unpacking.UnpackingHandler;
import com.simibubi.create.compat.computercraft.AbstractComputerBehaviour;
import com.simibubi.create.compat.computercraft.ComputerCraftProxy;
import com.simibubi.create.compat.computercraft.events.PackageEvent;
import com.simibubi.create.content.contraptions.actors.psi.PortableStorageInterfaceBlockEntity;
import com.simibubi.create.content.logistics.BigItemStack;
import com.simibubi.create.content.logistics.box.PackageItem;
import com.simibubi.create.content.logistics.crate.BottomlessItemHandler;
import com.simibubi.create.content.logistics.factoryBoard.FactoryPanelBehaviour;
import com.simibubi.create.content.logistics.factoryBoard.FactoryPanelBlock;
import com.simibubi.create.content.logistics.factoryBoard.FactoryPanelBlockEntity;
import com.simibubi.create.content.logistics.packagePort.frogport.FrogportBlockEntity;
import com.simibubi.create.content.logistics.packagerLink.LogisticallyLinkedBehaviour.RequestType;
import com.simibubi.create.content.logistics.packagerLink.PackagerLinkBlock;
import com.simibubi.create.content.logistics.packagerLink.PackagerLinkBlockEntity;
import com.simibubi.create.content.logistics.packagerLink.RequestPromiseQueue;
import com.simibubi.create.content.logistics.packagerLink.WiFiEffectPacket;
import com.simibubi.create.content.logistics.stockTicker.PackageOrderWithCrafts;
import com.simibubi.create.foundation.advancement.AdvancementBehaviour;
import com.simibubi.create.foundation.advancement.AllAdvancements;
import com.simibubi.create.foundation.blockEntity.SmartBlockEntity;
import com.simibubi.create.foundation.blockEntity.behaviour.BlockEntityBehaviour;
import com.simibubi.create.foundation.blockEntity.behaviour.inventory.CapManipulationBehaviourBase.InterfaceProvider;
import com.simibubi.create.foundation.blockEntity.behaviour.inventory.InvManipulationBehaviour;
import com.simibubi.create.foundation.blockEntity.behaviour.inventory.VersionedInventoryTrackerBehaviour;
import com.simibubi.create.foundation.item.ItemHelper;

import net.createmod.catnip.data.Iterate;
import net.createmod.catnip.math.BlockFace;
import net.createmod.catnip.nbt.NBTHelper;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.Tag;
import net.minecraft.network.chat.Component;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.sounds.SoundSource;
import net.minecraft.util.Mth;
import net.minecraft.world.Containers;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.entity.BlockEntityType;
import net.minecraft.world.level.block.entity.SignBlockEntity;
import net.minecraft.world.level.block.entity.SignText;
import net.minecraft.world.level.block.state.BlockState;

import net.fabricmc.fabric.api.transfer.v1.item.ItemVariant;
import net.fabricmc.fabric.api.transfer.v1.storage.Storage;
import net.fabricmc.fabric.api.transfer.v1.storage.StorageView;
import net.fabricmc.fabric.api.transfer.v1.storage.base.SidedStorageBlockEntity;
import net.fabricmc.fabric.api.transfer.v1.transaction.Transaction;
import net.fabricmc.fabric.api.transfer.v1.transaction.TransactionContext;

import io.github.fabricators_of_create.porting_lib.transfer.callbacks.TransactionCallback;
import io.github.fabricators_of_create.porting_lib.transfer.item.ItemHandlerHelper;
import io.github.fabricators_of_create.porting_lib.transfer.item.ItemStackHandler;
import io.github.fabricators_of_create.porting_lib.util.StorageProvider;

public class PackagerBlockEntity extends SmartBlockEntity implements SidedStorageBlockEntity {

	public boolean redstonePowered;
	public int buttonCooldown;
	public String signBasedAddress;

	public InvManipulationBehaviour targetInventory;
	public ItemStack heldBox;
	public ItemStack previouslyUnwrapped;

	public List<BigItemStack> queuedExitingPackages;

	public PackagerItemHandler inventory;

	public static final int CYCLE = 20;
	public int animationTicks;
	public boolean animationInward;

	public AbstractComputerBehaviour computerBehaviour;
	public Boolean hasCustomComputerAddress;
	public String customComputerAddress;

	private InventorySummary availableItems;
	// The sequential summary tracks network arrivals; raw input counts track restock arrivals.
	private InventorySummary displayAvailableItems;
	private InventorySummary visibleInputItems;
	// Ephemeral per-resource attribution captured by the existing scan, not persisted.
	private Map<ItemVariant, Map<Object, Long>> knownFractionalStock = Map.of();
	// The physical pool and wrapper adapters are pinned to the inspected mod implementations.
	private static final boolean TRACK_FRACTIONAL_STOCK = ReadOnlyDrawerReplay.isSupported();
	private VersionedInventoryTrackerBehaviour invVersionTracker;

	private AdvancementBehaviour advancements;

	//

	public PackagerBlockEntity(BlockEntityType<?> typeIn, BlockPos pos, BlockState state) {
		super(typeIn, pos, state);
		redstonePowered = state.getOptionalValue(PackagerBlock.POWERED)
			.orElse(false);
		heldBox = ItemStack.EMPTY;
		previouslyUnwrapped = ItemStack.EMPTY;
		inventory = new PackagerItemHandler(this);
		animationTicks = 0;
		animationInward = true;
		queuedExitingPackages = new LinkedList<>();
		signBasedAddress = "";
		customComputerAddress = "";
		hasCustomComputerAddress = false;
		buttonCooldown = 0;
	}

	@Override
	public void addBehaviours(List<BlockEntityBehaviour> behaviours) {
		behaviours.add(targetInventory = new InvManipulationBehaviour(this, InterfaceProvider.oppositeOfBlockFacing())
			.withFilter(this::supportsBlockEntity));
		behaviours.add(invVersionTracker = new VersionedInventoryTrackerBehaviour(this));
		behaviours.add(advancements = new AdvancementBehaviour(this, AllAdvancements.PACKAGER));
		behaviours.add(computerBehaviour = ComputerCraftProxy.behaviour(this));
	}

	private boolean supportsBlockEntity(Storage<ItemVariant> storage, StorageProvider<ItemVariant> provider) {
		return !(provider.findBlockEntity() instanceof PortableStorageInterfaceBlockEntity);
	}

	@Override
	public void initialize() {
		super.initialize();
		recheckIfLinksPresent();
	}

	@Override
	public void tick() {
		super.tick();

		if (buttonCooldown > 0)
			buttonCooldown--;

		if (animationTicks == 0) {
			previouslyUnwrapped = ItemStack.EMPTY;

			if (!level.isClientSide() && !queuedExitingPackages.isEmpty() && heldBox.isEmpty()) {
				BigItemStack entry = queuedExitingPackages.get(0);
				heldBox = entry.stack.copy();

				entry.count--;
				if (entry.count <= 0)
					queuedExitingPackages.remove(0);

				animationInward = false;
				animationTicks = CYCLE;
				notifyUpdate();
			}

			return;
		}

		if (level.isClientSide) {
			if (animationTicks == CYCLE - (animationInward ? 5 : 1))
				AllSoundEvents.PACKAGER.playAt(level, worldPosition, 1, 1, true);
			if (animationTicks == (animationInward ? 1 : 5))
				level.playLocalSound(worldPosition, SoundEvents.IRON_TRAPDOOR_CLOSE, SoundSource.BLOCKS, 0.25f, 0.75f,
					true);
		}

		animationTicks--;

		if (animationTicks == 0 && !level.isClientSide()) {
			wakeTheFrogs();
			setChanged();
		}
	}

	// fabric: cannot check stock from a transaction close callback
	public void scheduleStockCheck() {
		Objects.requireNonNull(this.level);
		this.level.scheduleTick(this.worldPosition, this.getBlockState().getBlock(), 1);
	}

	public void triggerStockCheck() {
		getAvailableItems();
	}

	public InventorySummary getAvailableItems() {
		return getAvailableItems(false);
	}

	public InventorySummary getAvailableItems(boolean scanInputSlots) {
		Storage<ItemVariant> targetInv = targetInventory.getInventoryRefreshingIfInvalidated();
		if (availableItems != null && displayAvailableItems != null && visibleInputItems != null
			&& (!TRACK_FRACTIONAL_STOCK || knownFractionalStock != null)
			&& invVersionTracker.stillWaiting(targetInv))
			return scanInputSlots ? visibleInputItems : displayAvailableItems;

		InventorySummary sequential = new InventorySummary();
		InventorySummary display = new InventorySummary();
		InventorySummary visible = new InventorySummary();

		if (targetInv == null || targetInv instanceof PackagerItemHandler) {
			this.availableItems = sequential;
			this.displayAvailableItems = display;
			this.visibleInputItems = visible;
			this.knownFractionalStock = Map.of();
			return scanInputSlots ? visible : display;
		}

		if (targetInv instanceof BottomlessItemHandler bih) {
			sequential.add(bih.getStackInSlot(0), BigItemStack.INF);
			this.availableItems = sequential;
			this.displayAvailableItems = sequential;
			this.visibleInputItems = sequential;
			this.knownFractionalStock = Map.of();
			return sequential;
		}

		// Capture all three modes from the same version. A raw input-slot request must
		// never replace the extractable stock summary used to allocate packages.
		SharedStockScanner.Scan<ItemVariant> scan;
		if (shouldTrackFractionalStock()) {
			SharedStockScanner.DetailedScan<ItemVariant, Object> detailed =
				SharedStockScanner.scanWithDetails(targetInv, FractionalDrawerIdentity::identify);
			scan = detailed.summary();
			knownFractionalStock = detailed.knownByResource();
		} else {
			scan = SharedStockScanner.scanWithSequential(targetInv);
			knownFractionalStock = Map.of();
		}
		scan.sequential().forEach(sequential::add);
		scan.independentlyAvailable().forEach(display::add);
		scan.visible().forEach(visible::add);

		invVersionTracker.awaitNewVersion(targetInv);
		// A legacy LastSummary may have held either measure. Without a separately
		// persisted raw baseline, establish one without crediting a fictitious delivery.
		submitNewArrivals(this.availableItems, sequential, this.visibleInputItems, visible);
		this.availableItems = sequential;
		this.displayAvailableItems = display;
		this.visibleInputItems = visible;
		return scanInputSlots ? visible : display;
	}

	public static boolean isTrackingFractionalStock() {
		return TRACK_FRACTIONAL_STOCK;
	}

	private boolean shouldTrackFractionalStock() {
		if (!TRACK_FRACTIONAL_STOCK || level == null)
			return false;
		BlockPos pos = targetInventory.getTarget().getOpposite().getPos();
		if (!level.isLoaded(pos))
			return false;
		String namespace = BuiltInRegistries.BLOCK.getKey(level.getBlockState(pos).getBlock()).getNamespace();
		return namespace.equals("storagedrawers") || namespace.equals("toms_storage");
	}

	/** Call only after getAvailableItems; the map is an ephemeral scan result. */
	public Map<Object, Long> getKnownFractionalStock(ItemStack resource) {
		return knownFractionalStock == null ? Map.of()
			: java.util.Collections.unmodifiableMap(knownFractionalStock.getOrDefault(ItemVariant.of(resource), Map.of()));
	}

	/** Exact-version drawer identity only; do not guess the leaves of other destination types. */
	public static Set<Object> excludedFractionalPools(@Nullable IdentifiedInventory ignored) {
		if (!TRACK_FRACTIONAL_STOCK || ignored == null || !FractionalDrawerIdentity.isDirectDrawerStorage(ignored.handler()))
			return Set.of();
		return PoolExclusion.keys(ignored.handler(), view -> (Object) FractionalDrawerIdentity.identify(view));
	}

	public PoolExclusion.Stock stockExcluding(ItemStack item, int total, Set<Object> excluded) {
		return PoolExclusion.subtract(total, getKnownFractionalStock(item), excluded);
	}

	public static Storage<ItemVariant> scopedReservationProvider(Storage<ItemVariant> provider, Set<Object> excluded) {
		return PoolExclusion.forReservation(provider, excluded, FractionalDrawerIdentity::identify);
	}

	/** Verify this additional request against earlier allocations to the same packager, without mutation. */
	public int availableAfterRequests(Collection<PackagingRequest> previous, ItemStack item, int requested) {
		return availableAfterRequests(previous, item, requested, Set.of());
	}

	public int availableAfterRequests(Collection<PackagingRequest> previous, ItemStack item, int requested,
		Set<Object> excluded) {
		if (previous.isEmpty())
			return requested;
		Storage<ItemVariant> target = targetInventory.getInventoryRefreshingIfInvalidated();
		if (target == null || target instanceof PackagerItemHandler)
			return 0;
		if (target instanceof BottomlessItemHandler)
			return requested;
		List<Map.Entry<ItemVariant, Long>> reserved = previous.stream()
			.map(request -> Map.entry(ItemVariant.of(request.item()), (long) request.getCount())).toList();
		return (int) SharedStockScanner.availableAfter(scopedReservationProvider(target, excluded), reserved,
			ItemVariant.of(item), requested);
	}

	private void submitNewArrivals(InventorySummary before, InventorySummary after,
		InventorySummary beforeInput, InventorySummary afterInput) {
		if (before == null && beforeInput == null)
			return;

		Set<RequestPromiseQueue> networkPromises = new HashSet<>();
		Set<RequestPromiseQueue> restockerPromises = new HashSet<>();

		for (Direction d : Iterate.directions) {
			if (!level.isLoaded(worldPosition.relative(d)))
				continue;

			BlockState adjacentState = level.getBlockState(worldPosition.relative(d));
			if (AllBlocks.FACTORY_GAUGE.has(adjacentState)) {
				if (FactoryPanelBlock.connectedDirection(adjacentState) != d)
					continue;
				if (!(level.getBlockEntity(worldPosition.relative(d)) instanceof FactoryPanelBlockEntity fpbe))
					continue;
				if (!fpbe.restocker)
					continue;
				for (FactoryPanelBehaviour behaviour : fpbe.panels.values()) {
					if (!behaviour.isActive())
						continue;
					restockerPromises.add(behaviour.restockerPromises);
				}
			}

			if (AllBlocks.STOCK_LINK.has(adjacentState)) {
				if (PackagerLinkBlock.getConnectedDirection(adjacentState) != d)
					continue;
				if (!(level.getBlockEntity(worldPosition.relative(d)) instanceof PackagerLinkBlockEntity plbe))
					continue;
				UUID freqId = plbe.behaviour.freqId;
				if (!Create.LOGISTICS.hasQueuedPromises(freqId))
					continue;
				networkPromises.add(Create.LOGISTICS.getQueuedPromises(freqId));
			}
		}

		creditArrivals(networkPromises, before, after);
		creditArrivals(restockerPromises, beforeInput, afterInput);
	}

	private static void creditArrivals(Set<RequestPromiseQueue> queues, InventorySummary before, InventorySummary after) {
		if (queues.isEmpty() || before == null || after.isEmpty())
			return;
		for (BigItemStack entry : after.getStacks()) {
			int arrived = entry.count - before.getCountOf(entry.stack);
			if (arrived <= 0)
				continue;
			for (RequestPromiseQueue queue : queues)
				queue.itemEnteredSystem(entry.stack, arrived);
		}
	}

	@Override
	public void lazyTick() {
		super.lazyTick();
		if (level.isClientSide())
			return;
		recheckIfLinksPresent();
		if (!redstonePowered)
			return;
		redstonePowered = getBlockState().getOptionalValue(PackagerBlock.POWERED)
			.orElse(false);
		if (!redstoneModeActive())
			return;
		updateSignAddress();
		attemptToSend(null);
	}

	public void recheckIfLinksPresent() {
		if (level.isClientSide())
			return;
		BlockState blockState = getBlockState();
		if (!blockState.hasProperty(PackagerBlock.LINKED))
			return;
		boolean shouldBeLinked = getLinkPos() != null;
		boolean isLinked = blockState.getValue(PackagerBlock.LINKED);
		if (shouldBeLinked == isLinked)
			return;
		level.setBlockAndUpdate(worldPosition, blockState.cycle(PackagerBlock.LINKED));
	}

	public boolean redstoneModeActive() {
		return !getBlockState().getOptionalValue(PackagerBlock.LINKED)
			.orElse(false);
	}

	private BlockPos getLinkPos() {
		for (Direction d : Iterate.directions) {
			BlockState adjacentState = level.getBlockState(worldPosition.relative(d));
			if (!AllBlocks.STOCK_LINK.has(adjacentState))
				continue;
			if (PackagerLinkBlock.getConnectedDirection(adjacentState) != d)
				continue;
			return worldPosition.relative(d);
		}
		return null;
	}

	public void flashLink() {
		for (Direction d : Iterate.directions) {
			BlockState adjacentState = level.getBlockState(worldPosition.relative(d));
			if (!AllBlocks.STOCK_LINK.has(adjacentState))
				continue;
			if (PackagerLinkBlock.getConnectedDirection(adjacentState) != d)
				continue;
			WiFiEffectPacket.send(level, worldPosition.relative(d));
			return;
		}
	}

	public boolean isTooBusyFor(RequestType type) {
		int queue = queuedExitingPackages.size();
		return queue >= switch (type) {
			case PLAYER -> 50;
			case REDSTONE -> 20;
			case RESTOCK -> 10;
		};
	}

	public void activate() {
		redstonePowered = true;
		setChanged();

		recheckIfLinksPresent();
		if (!redstoneModeActive())
			return;

		updateSignAddress();
		attemptToSend(null);

		// dont send multiple packages when a button signal length is received
		if (buttonCooldown <= 0) { // still on button cooldown, don't prolong it
			buttonCooldown = 40;
		}
	}

	public boolean unwrapBox(ItemStack box, TransactionContext ctx) {
		if (animationTicks > 0)
			return false;

		Objects.requireNonNull(this.level);

		ItemStackHandler contents = PackageItem.getContents(box);
		List<ItemStack> items = ItemHelper.getNonEmptyStacks(contents);
		if (items.isEmpty())
			return true;

		PackageOrderWithCrafts orderContext = PackageItem.getOrderContext(box);
		Direction facing = getBlockState().getOptionalValue(PackagerBlock.FACING).orElse(Direction.UP);
		BlockPos target = worldPosition.relative(facing.getOpposite());
		BlockState targetState = level.getBlockState(target);

		UnpackingHandler handler = UnpackingHandler.REGISTRY.get(targetState);
		UnpackingHandler toUse = handler != null ? handler : UnpackingHandler.DEFAULT;
		// note: handler may modify the passed items
		boolean unpacked = toUse.unpack(level, target, targetState, facing, items, orderContext, ctx);

		if (unpacked) {
			TransactionCallback.onSuccess(ctx, () -> {
				computerBehaviour.prepareComputerEvent(new PackageEvent(box, "package_received"));
				previouslyUnwrapped = box;
				animationInward = true;
				animationTicks = CYCLE;
				notifyUpdate();
			});
		}

		return unpacked;
	}

	public void attemptToSend(List<PackagingRequest> queuedRequests) {
		if (queuedRequests == null && (!heldBox.isEmpty() || animationTicks != 0 || buttonCooldown > 0))
			return;

		Storage<ItemVariant> targetInv = targetInventory.getInventoryRefreshingIfInvalidated();
		if (targetInv == null || targetInv instanceof PackagerItemHandler)
			return;

		boolean anyItemPresent = false;
		ItemStackHandler extractedItems = new ItemStackHandler(PackageItem.SLOTS);
		ItemStack extractedPackageItem = ItemStack.EMPTY;
		PackagingRequest nextRequest = null;
		String fixedAddress = null;
		int fixedOrderId = 0;

		// Data written to packages for defrags
		int linkIndexInOrder = 0;
		boolean finalLinkInOrder = false;
		int packageIndexAtLink = 0;
		boolean finalPackageAtLink = false;
		PackageOrderWithCrafts orderContext = null;
		boolean requestQueue = queuedRequests != null;

		if (requestQueue && !queuedRequests.isEmpty()) {
			nextRequest = queuedRequests.get(0);
			fixedAddress = nextRequest.address();
			fixedOrderId = nextRequest.orderId();
			linkIndexInOrder = nextRequest.linkIndex();
			finalLinkInOrder = nextRequest.finalLink()
				.booleanValue();
			packageIndexAtLink = nextRequest.packageCounter()
				.getAndIncrement();
			orderContext = nextRequest.context();
		}

		Outer:
		for (int i = 0; i < PackageItem.SLOTS; i++) {
			boolean continuePacking = true;

			while (continuePacking) {
				continuePacking = false;

				Set<Object> excluded = requestQueue && nextRequest != null ? nextRequest.excludedFractionalPools() : Set.of();
				for (StorageView<ItemVariant> view : PoolExclusion.eligibleViews(targetInv, excluded, FractionalDrawerIdentity::identify)) {
					try (Transaction t = Transaction.openOuter()) {
						ItemVariant resource = view.getResource();
						boolean bulky = !resource.getItem().canFitInsideContainerItems();
						if (bulky && anyItemPresent)
							continue;

						int initialCount = requestQueue ? Math.min(64, nextRequest.getCount()) : 64;
						long extractedAmount = view.extract(resource, initialCount, t);
						if (extractedAmount == 0)
							continue;

						ItemStack extracted = resource.toStack((int) extractedAmount);
						if (requestQueue && !ItemHandlerHelper.canItemStacksStack(extracted, nextRequest.item()))
							continue;

						long inserted = extractedItems.insert(resource, extractedAmount, t);
						if (inserted != extractedAmount)
							continue;
						anyItemPresent = true;
						t.commit();

						if (extracted.getItem() instanceof PackageItem)
							extractedPackageItem = extracted;

						if (!requestQueue) {
							if (bulky)
								break Outer;
							continue;
						}

						nextRequest.subtract((int) inserted);

						if (!nextRequest.isEmpty()) {
							if (bulky)
								break Outer;
							continue;
						}

						finalPackageAtLink = true;
						queuedRequests.remove(0);
						if (queuedRequests.isEmpty())
							break Outer;
						int previousCount = nextRequest.packageCounter()
							.intValue();
						nextRequest = queuedRequests.get(0);
						if (!fixedAddress.equals(nextRequest.address()))
							break Outer;
						if (fixedOrderId != nextRequest.orderId())
							break Outer;

						nextRequest.packageCounter()
							.setValue(previousCount);
						finalPackageAtLink = false;
						continuePacking = true;
						if (nextRequest.context() != null)
							orderContext = nextRequest.context();

						if (bulky)
							break Outer;
						break;
					}
				}
			}
		}

		if (!anyItemPresent) {
			if (nextRequest != null)
				queuedRequests.remove(0);
			return;
		}

		ItemStack createdBox =
			extractedPackageItem.isEmpty() ? PackageItem.containing(extractedItems) : extractedPackageItem.copy();
		computerBehaviour.prepareComputerEvent(new PackageEvent(createdBox, "package_created"));
		PackageItem.clearAddress(createdBox);

		if (fixedAddress != null)
			PackageItem.addAddress(createdBox, fixedAddress);
		if (requestQueue)
			PackageItem.setOrder(createdBox, fixedOrderId, linkIndexInOrder, finalLinkInOrder, packageIndexAtLink,
				finalPackageAtLink, orderContext);
		if (!requestQueue && !signBasedAddress.isBlank())
			PackageItem.addAddress(createdBox, signBasedAddress);

		BlockPos linkPos = getLinkPos();
		if (extractedPackageItem.isEmpty() && linkPos != null
			&& level.getBlockEntity(linkPos) instanceof PackagerLinkBlockEntity plbe)
			plbe.behaviour.deductFromAccurateSummary(extractedItems);

		if (!heldBox.isEmpty() || animationTicks != 0) {
			queuedExitingPackages.add(new BigItemStack(createdBox, 1));
			return;
		}

		heldBox = createdBox;
		animationInward = false;
		animationTicks = CYCLE;

		advancements.awardPlayer(AllAdvancements.PACKAGER);
		triggerStockCheck();
		notifyUpdate();
	}

	public void updateSignAddress() {
		signBasedAddress = "";
		for (Direction side : Iterate.directions) {
			String address = getSign(side);
			if (address == null || address.isBlank())
				continue;
			signBasedAddress = address;
		}
		if (computerBehaviour.hasAttachedComputer() && hasCustomComputerAddress) {
			signBasedAddress = customComputerAddress;
		} else {
			hasCustomComputerAddress = false;
		}
	}

	protected String getSign(Direction side) {
		BlockEntity blockEntity = level.getBlockEntity(worldPosition.relative(side));
		if (!(blockEntity instanceof SignBlockEntity sign))
			return null;
		for (boolean front : Iterate.trueAndFalse) {
			SignText text = sign.getText(front);
			String address = "";
			for (Component component : text.getMessages(false)) {
				String string = component.getString();
				if (!string.isBlank())
					address += string.trim() + " ";
			}
			if (!address.isBlank())
				return address.trim();
		}
		return null;
	}

	protected void wakeTheFrogs() {
		if (level.getBlockEntity(worldPosition.relative(Direction.UP)) instanceof FrogportBlockEntity port)
			port.tryPullingFromOwnAndAdjacentInventories();
	}

	@Override
	protected void read(CompoundTag compound, boolean clientPacket) {
		super.read(compound, clientPacket);
		redstonePowered = compound.getBoolean("Active");
		animationInward = compound.getBoolean("AnimationInward");
		animationTicks = compound.getInt("AnimationTicks");
		signBasedAddress = compound.getString("SignAddress");
		customComputerAddress = compound.getString("ComputerAddress");
		hasCustomComputerAddress = compound.getBoolean("HasComputerAddress");
		heldBox = ItemStack.of(compound.getCompound("HeldBox"));
		previouslyUnwrapped = ItemStack.of(compound.getCompound("InsertedBox"));
		if (clientPacket)
			return;
		queuedExitingPackages = NBTHelper.readCompoundList(compound.getList("QueuedExitingPackages", Tag.TAG_COMPOUND), BigItemStack::read);
		if (compound.contains("LastSummary"))
			availableItems = InventorySummary.read(compound.getCompound("LastSummary"));
		visibleInputItems = compound.contains("LastInputSummary")
			? InventorySummary.read(compound.getCompound("LastInputSummary")) : null;
		knownFractionalStock = null;
	}

	@Override
	protected void write(CompoundTag compound, boolean clientPacket) {
		super.write(compound, clientPacket);
		compound.putBoolean("Active", redstonePowered);
		compound.putBoolean("AnimationInward", animationInward);
		compound.putInt("AnimationTicks", animationTicks);
		compound.putString("SignAddress", signBasedAddress);
		compound.putString("ComputerAddress", customComputerAddress);
		compound.putBoolean("HasComputerAddress", hasCustomComputerAddress);
		compound.put("HeldBox", heldBox.serializeNBT());
		compound.put("InsertedBox", previouslyUnwrapped.serializeNBT());
		if (clientPacket)
			return;
		compound.put("QueuedExitingPackages", NBTHelper.writeCompoundList(queuedExitingPackages, BigItemStack::write));
		if (availableItems != null)
			compound.put("LastSummary", availableItems.write());
		if (visibleInputItems != null)
			compound.put("LastInputSummary", visibleInputItems.write());
	}

	@Override
	public void destroy() {
		super.destroy();
		ItemHelper.dropContents(level, worldPosition, inventory);
		queuedExitingPackages.forEach(bigStack -> {
			for (int i = 0; i < bigStack.count; i++)
				Containers.dropItemStack(level, worldPosition.getX(), worldPosition.getY(), worldPosition.getZ(),
					bigStack.stack.copy());
		});
		queuedExitingPackages.clear();
	}

	@Override
	@Nullable
	public Storage<ItemVariant> getItemStorage(@Nullable Direction side) {
		return this.inventory;
	}

	public float getTrayOffset(float partialTicks) {
		float tickCycle = animationInward ? animationTicks - partialTicks : animationTicks - 5 - partialTicks;
		float progress = Mth.clamp(tickCycle / (CYCLE - 5) * 2 - 1, -1, 1);
		progress = 1 - progress * progress;
		return progress * progress;
	}

	public ItemStack getRenderedBox() {
		if (animationInward)
			return animationTicks <= CYCLE / 2 ? ItemStack.EMPTY : previouslyUnwrapped;
		return animationTicks >= CYCLE / 2 ? ItemStack.EMPTY : heldBox;
	}

	public boolean isTargetingSameInventory(@Nullable IdentifiedInventory inventory) {
		if (inventory == null)
			return false;

		Storage<ItemVariant> targetHandler = this.targetInventory.getInventoryRefreshingIfInvalidated();
		if (targetHandler == null)
			return false;

		if (inventory.identifier() != null) {
			if (inventory.identifier() instanceof AllInventoryIdentifiers.CompactingDrawerInventory drawer
				&& (level == null || !drawer.dimension().equals(level.dimension())))
				return false;
			BlockFace face = this.targetInventory.getTarget().getOpposite();
			return inventory.identifier().contains(face);
		} else {
			// fabric: forge's fallback approach is not viable.
			return false;
		}
	}

}
