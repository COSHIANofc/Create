package com.simibubi.create.content.fluids;

import java.lang.ref.WeakReference;
import java.util.function.Predicate;

import com.simibubi.create.AllBlocks;
import com.simibubi.create.content.fluids.pipes.IAxisPipe;
import com.simibubi.create.content.fluids.pipes.SmartFluidPipeBlockEntity;
import com.simibubi.create.content.fluids.pump.PumpBlock;
import com.simibubi.create.content.fluids.pump.PumpBlockEntity;
import com.simibubi.create.content.processing.basin.BasinBlockEntity;
import com.simibubi.create.foundation.blockEntity.behaviour.BlockEntityBehaviour;

import net.createmod.catnip.math.BlockFace;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.chunk.ChunkStatus;

import net.fabricmc.fabric.api.transfer.v1.fluid.FluidStorage;
import net.fabricmc.fabric.api.transfer.v1.fluid.FluidVariant;
import net.fabricmc.fabric.api.transfer.v1.storage.Storage;
import net.fabricmc.fabric.api.transfer.v1.storage.base.ResourceAmount;
import net.fabricmc.fabric.api.transfer.v1.transaction.Transaction;

import io.github.fabricators_of_create.porting_lib.fluids.FluidStack;
import io.github.fabricators_of_create.porting_lib.transfer.TransferUtil;
import io.github.fabricators_of_create.porting_lib.util.StorageProvider;

public abstract class FlowSource {

	BlockFace location;

	public FlowSource(BlockFace location) {
		this.location = location;
	}

	public FluidStack provideFluid(Predicate<FluidStack> extractionPredicate) {
		Storage<FluidVariant> tank = provideHandler();
		if (tank == null)
			return FluidStack.EMPTY;
		try (Transaction t = TransferUtil.getTransaction()) {
			Predicate<FluidVariant> test = v -> extractionPredicate.test(new FluidStack(v, 1));
			ResourceAmount<FluidVariant> resource = TransferUtil.extractMatching(tank, test, 1, t);
			return resource == null ? FluidStack.EMPTY : new FluidStack(resource.resource(), resource.amount());
		}
	}

	// Layer III. PFIs need active attention to prevent them from disengaging early
	public void keepAlive() {}

	public abstract boolean isEndpoint();

	public void manageSource(Level world) {}

	public void whileFlowPresent(Level world, boolean pulling) {}

	public Storage<FluidVariant> provideHandler() {
		return null;
	}

	public static class FluidHandler extends FlowSource {
		StorageProvider<FluidVariant> provider;
		private Level level;

		public FluidHandler(BlockFace location) {
			super(location);
			this.provider = null;
			this.level = null;
		}

		public void manageSource(Level world) {
			if (world != this.level) {
				this.level = world;
				this.provider = StorageProvider.createForFluids(world, location.getConnectedPos());
			}
		}

		@Override
		public FluidStack provideFluid(Predicate<FluidStack> extractionPredicate) {
			FluidTransportBehaviour filter = getDirectBasinFilter();
			if (filter != null)
				extractionPredicate = extractionPredicate.and(fluid ->
					filter.canPullFluidFrom(fluid, filter.blockEntity.getBlockState(), location.getFace()));
			return super.provideFluid(extractionPredicate);
		}

		private FluidTransportBehaviour getDirectBasinFilter() {
			if (level == null || level.isClientSide)
				return null;
			BlockPos pumpPos = location.getPos();
			if (level.getChunk(pumpPos.getX() >> 4, pumpPos.getZ() >> 4, ChunkStatus.FULL, false) == null
				|| !AllBlocks.MECHANICAL_PUMP.has(level.getBlockState(pumpPos))
				|| !(level.getBlockEntity(pumpPos) instanceof PumpBlockEntity pump))
				return null;
			Direction inlet = location.getFace();
			Direction outlet = inlet.getOpposite();
			if (pump.getBlockState().getValue(PumpBlock.FACING) != outlet || !pump.isPullingOnSide(false))
				return null;
			FluidTransportBehaviour pumpBehaviour = pump.getBehaviour(FluidTransportBehaviour.TYPE);
			if (pumpBehaviour == null || pumpBehaviour.phase != FluidTransportBehaviour.UpdatePhase.IDLE
				|| pumpBehaviour.interfaces == null || pumpBehaviour.interfaces.size() != 2)
				return null;
			PipeConnection input = pumpBehaviour.getConnection(inlet);
			PipeConnection output = pumpBehaviour.getConnection(outlet);
			if (input == null || input.source.orElse(null) != this || output == null)
				return null;

			BlockPos sourcePos = location.getConnectedPos();
			if (level.getChunk(sourcePos.getX() >> 4, sourcePos.getZ() >> 4, ChunkStatus.FULL, false) == null
				|| !AllBlocks.BASIN.has(level.getBlockState(sourcePos))
				|| !(level.getBlockEntity(sourcePos) instanceof BasinBlockEntity sourceBasin)
				|| sourceBasin.getClass() != BasinBlockEntity.class)
				return null;
			Storage<FluidVariant> sourceHandler = sourceBasin.getFluidStorage(outlet);
			if (sourceHandler == null || provideHandler() != sourceHandler
				|| FluidStorage.SIDED.find(level, sourcePos, outlet) != sourceHandler
				|| FluidPropagator.getPipe(level, sourcePos) != null)
				return null;

			BlockPos filterPos = pumpPos.relative(outlet);
			if (level.getChunk(filterPos.getX() >> 4, filterPos.getZ() >> 4, ChunkStatus.FULL, false) == null
				|| !AllBlocks.SMART_FLUID_PIPE.has(level.getBlockState(filterPos))
				|| !(level.getBlockEntity(filterPos) instanceof SmartFluidPipeBlockEntity smartPipe)
				|| IAxisPipe.getAxisOf(smartPipe.getBlockState()) != inlet.getAxis()
				|| FluidStorage.SIDED.find(level, filterPos, inlet) != null)
				return null;
			FluidTransportBehaviour filter = smartPipe.getBehaviour(FluidTransportBehaviour.TYPE);
			if (filter == null || filter.phase != FluidTransportBehaviour.UpdatePhase.IDLE
				|| filter.interfaces == null || filter.interfaces.size() != 2)
				return null;
			PipeConnection near = filter.getConnection(inlet);
			PipeConnection far = filter.getConnection(outlet);
			if (near == null || far == null
				|| !(output.source.orElse(null) instanceof OtherPipe next) || next.cached == null || next.cached.get() != filter
				|| !(near.source.orElse(null) instanceof OtherPipe previous) || previous.cached == null
				|| previous.cached.get() != pumpBehaviour
				|| !(far.source.orElse(null) instanceof FluidHandler destination))
				return null;

			BlockPos targetPos = filterPos.relative(outlet);
			if (level.getChunk(targetPos.getX() >> 4, targetPos.getZ() >> 4, ChunkStatus.FULL, false) == null
				|| !AllBlocks.BASIN.has(level.getBlockState(targetPos))
				|| !(level.getBlockEntity(targetPos) instanceof BasinBlockEntity targetBasin)
				|| targetBasin.getClass() != BasinBlockEntity.class)
				return null;
			Storage<FluidVariant> targetHandler = targetBasin.getFluidStorage(inlet);
			if (targetHandler == null || FluidStorage.SIDED.find(level, targetPos, inlet) != targetHandler
				|| FluidPropagator.getPipe(level, targetPos) != null
				|| !destination.location.getConnectedPos().equals(targetPos)
				|| destination.provideHandler() != targetHandler)
				return null;

			// The receiving basin terminates this network, including when another pump drains it.
			return filter;
		}

		@Override
		public Storage<FluidVariant> provideHandler() {
			return provider == null ? null : provider.get(location.getOppositeFace());
		}

		@Override
		public boolean isEndpoint() {
			return true;
		}
	}

	public static class OtherPipe extends FlowSource {
		WeakReference<FluidTransportBehaviour> cached;

		public OtherPipe(BlockFace location) {
			super(location);
		}

		@Override
		public void manageSource(Level world) {
			if (cached != null && cached.get() != null && !cached.get().blockEntity.isRemoved())
				return;
			cached = null;
			FluidTransportBehaviour fluidTransportBehaviour =
				BlockEntityBehaviour.get(world, location.getConnectedPos(), FluidTransportBehaviour.TYPE);
			if (fluidTransportBehaviour != null)
				cached = new WeakReference<>(fluidTransportBehaviour);
		}

		@Override
		public FluidStack provideFluid(Predicate<FluidStack> extractionPredicate) {
			if (cached == null || cached.get() == null)
				return FluidStack.EMPTY;
			FluidTransportBehaviour behaviour = cached.get();
			FluidStack providedOutwardFluid = behaviour.getProvidedOutwardFluid(location.getOppositeFace());
			return extractionPredicate.test(providedOutwardFluid) ? providedOutwardFluid : FluidStack.EMPTY;
		}

		@Override
		public boolean isEndpoint() {
			return false;
		}

	}

	public static class Blocked extends FlowSource {

		public Blocked(BlockFace location) {
			super(location);
		}

		@Override
		public boolean isEndpoint() {
			return false;
		}

	}

}
