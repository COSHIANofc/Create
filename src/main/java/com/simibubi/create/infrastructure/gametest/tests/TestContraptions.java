package com.simibubi.create.infrastructure.gametest.tests;

import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;

import com.simibubi.create.AllBlockEntityTypes;
import com.simibubi.create.AllBlocks;
import com.simibubi.create.AllEntityTypes;
import com.simibubi.create.Create;
import com.simibubi.create.content.contraptions.AssemblyException;
import com.simibubi.create.content.contraptions.Contraption;
import com.simibubi.create.content.contraptions.StructureTransform;
import com.simibubi.create.content.contraptions.bearing.MechanicalBearingBlockEntity;
import com.simibubi.create.content.contraptions.elevator.ElevatorPulleyBlockEntity;
import com.simibubi.create.content.contraptions.glue.SuperGlueEntity;
import com.simibubi.create.content.contraptions.glue.SuperGlueSelectionHelper;
import com.simibubi.create.content.contraptions.pulley.PulleyContraption;
import com.simibubi.create.content.kinetics.transmission.sequencer.SequencedGearshiftBlock;
import com.simibubi.create.infrastructure.gametest.CreateGameTestHelper;
import com.simibubi.create.infrastructure.gametest.GameTestGroup;

import it.unimi.dsi.fastutil.objects.Object2LongMap;
import net.minecraft.core.BlockPos;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.projectile.Arrow;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.CropBlock;
import net.minecraft.world.level.block.LeverBlock;
import net.minecraft.world.level.block.RedstoneLampBlock;
import net.minecraft.world.phys.AABB;

import io.github.fabricators_of_create.porting_lib.fluids.FluidStack;

@GameTestGroup(path = "contraptions")
public class TestContraptions {
	@GameTest(template = "arrow_dispenser", timeoutTicks = CreateGameTestHelper.TEN_SECONDS)
	public static void arrowDispenser(CreateGameTestHelper helper) {
		BlockPos lever = new BlockPos(2, 3, 1);
		helper.pullLever(lever);
		BlockPos pos1 = new BlockPos(0, 5, 0);
		BlockPos pos2 = new BlockPos(4, 5, 4);
		helper.succeedWhen(() -> {
			helper.assertSecondsPassed(7);
			List<Arrow> arrows = helper.getEntitiesBetween(EntityType.ARROW, pos1, pos2);
			if (arrows.size() != 4)
				helper.fail("Expected 4 arrows");
			helper.powerLever(lever); // disassemble contraption
			BlockPos dispenser = new BlockPos(2, 5, 2);
			// there should be 1 left over
			helper.assertContainerContains(dispenser, Items.ARROW);
		});
	}

	@GameTest(template = "crop_farming", timeoutTicks = CreateGameTestHelper.TEN_SECONDS)
	public static void cropFarming(CreateGameTestHelper helper) {
		BlockPos lever = new BlockPos(4, 3, 1);
		helper.pullLever(lever);
		BlockPos output = new BlockPos(1, 3, 12);
		helper.succeedWhen(() -> helper.assertAnyContained(output, Items.WHEAT, Items.POTATO, Items.CARROT));
	}

	@GameTest(template = "mounted_item_extract", timeoutTicks = CreateGameTestHelper.TWENTY_SECONDS)
	public static void mountedItemExtract(CreateGameTestHelper helper) {
		BlockPos barrel = new BlockPos(1, 3, 2);
		Object2LongMap<Item> content = helper.getItemContent(barrel);
		BlockPos lever = new BlockPos(1, 5, 1);
		helper.pullLever(lever);
		BlockPos outputPos = new BlockPos(4, 2, 1);
		helper.succeedWhen(() -> {
			helper.assertContentPresent(content, outputPos); // verify all extracted
			helper.powerLever(lever);
			helper.assertContainerEmpty(barrel); // verify nothing left
		});
	}

	@GameTest(template = "mounted_fluid_drain", timeoutTicks = CreateGameTestHelper.TEN_SECONDS)
	public static void mountedFluidDrain(CreateGameTestHelper helper) {
		BlockPos tank = new BlockPos(1, 3, 2);
		FluidStack fluid = helper.getTankContents(tank);
		if (fluid.isEmpty())
			helper.fail("Tank empty");
		BlockPos lever = new BlockPos(1, 5, 1);
		helper.pullLever(lever);
		BlockPos output = new BlockPos(4, 2, 1);
		helper.succeedWhen(() -> {
			helper.assertFluidPresent(fluid, output); // verify all extracted
			helper.powerLever(lever); // disassemble contraption
			helper.assertTankEmpty(tank); // verify nothing left
		});
	}

	@GameTest(template = "ploughing")
	public static void ploughing(CreateGameTestHelper helper) {
		BlockPos dirt = new BlockPos(4, 2, 1);
		BlockPos lever = new BlockPos(3, 3, 2);
		helper.pullLever(lever);
		helper.succeedWhen(() -> helper.assertBlockPresent(Blocks.FARMLAND, dirt));
	}

	@GameTest(template = "redstone_contacts")
	public static void redstoneContacts(CreateGameTestHelper helper) {
		BlockPos end = new BlockPos(5, 10, 1);
		BlockPos lever = new BlockPos(1, 3, 2);
		helper.pullLever(lever);
		helper.succeedWhen(() -> helper.assertBlockPresent(Blocks.DIAMOND_BLOCK, end));
	}

	@GameTest(template = "controls", timeoutTicks = CreateGameTestHelper.TEN_SECONDS)
	public static void controls(CreateGameTestHelper helper) {
		BlockPos button = new BlockPos(5, 5, 4);
		BlockPos gearshift = new BlockPos(4, 5, 4);
		BlockPos bearingPos = new BlockPos(4, 4, 4);
		AtomicInteger step = new AtomicInteger(1);

		List<BlockPos> dirt = List.of(new BlockPos(4, 2, 6), new BlockPos(2, 2, 4), new BlockPos(4, 2, 2));
		List<BlockPos> wheat = List.of(new BlockPos(4, 3, 7), new BlockPos(1, 3, 4), new BlockPos(4, 3, 1));

		helper.pressButton(button);
		helper.succeedWhen(() -> {
			// wait for gearshift to reset
			helper.assertBlockProperty(gearshift, SequencedGearshiftBlock.STATE, 0);
			if (step.get() == 4)
				return; // step 4: all done!
			MechanicalBearingBlockEntity bearing = helper.getBlockEntity(AllBlockEntityTypes.MECHANICAL_BEARING.get(), bearingPos);
			if (bearing.getMovedContraption() == null)
				helper.fail("Contraption not assembled");
			Contraption contraption = bearing.getMovedContraption().getContraption();
			switch (step.get()) {
				case 1 -> { // step 1: both should be active
					helper.assertBlockPresent(Blocks.FARMLAND, dirt.get(0));
					helper.assertBlockProperty(wheat.get(0), CropBlock.AGE, 0);
					// now disable harvester
					helper.toggleActorsOfType(contraption, AllBlocks.MECHANICAL_HARVESTER.get());
					helper.pressButton(button);
					step.incrementAndGet();
					helper.fail("Entering step 2");
				}
				case 2 -> { // step 2: harvester disabled
					helper.assertBlockPresent(Blocks.FARMLAND, dirt.get(1));
					helper.assertBlockProperty(wheat.get(1), CropBlock.AGE, 7);
					// now disable plough
					helper.toggleActorsOfType(contraption, AllBlocks.MECHANICAL_PLOUGH.get());
					helper.pressButton(button);
					step.incrementAndGet();
					helper.fail("Entering step 3");
				}
				case 3 -> { // step 3: both disabled
					helper.assertBlockPresent(Blocks.DIRT, dirt.get(2));
					helper.assertBlockProperty(wheat.get(2), CropBlock.AGE, 7);
					// successful!
					helper.pressButton(button);
					step.incrementAndGet();
					helper.fail("Entering step 4");
				}
			}
		});
	}

	@GameTest(template = "elevator")
	public static void elevator(CreateGameTestHelper helper) {
		BlockPos pulley = new BlockPos(5, 12, 3);
		BlockPos secondaryPulley = new BlockPos(5, 12, 1);
		BlockPos bottomLamp = new BlockPos(2, 3, 2);
		BlockPos topLamp = new BlockPos(2, 12, 2);
		BlockPos lever = new BlockPos(1, 11, 2);
		BlockPos elevatorStart = new BlockPos(4, 2, 2);
		BlockPos cowSpawn = new BlockPos(4, 4, 2);
		BlockPos cowEnd = new BlockPos(4, 13, 2);

		helper.runAtTickTime(1, () -> helper.spawn(EntityType.COW, cowSpawn));
		helper.runAtTickTime(
				15, () -> helper.getBlockEntity(AllBlockEntityTypes.ELEVATOR_PULLEY.get(), pulley).clicked()
		);
		helper.succeedWhen(() -> {
			helper.assertSecondsPassed(1);
			if (!helper.getBlockState(lever).getValue(LeverBlock.POWERED)) { // step 1: check entity, lamps, and secondary, then move up
				helper.getFirstEntity(AllEntityTypes.CONTROLLED_CONTRAPTION.get(), elevatorStart); // make sure entity exists

				helper.assertBlockProperty(topLamp, RedstoneLampBlock.LIT, false);
				helper.assertBlockProperty(bottomLamp, RedstoneLampBlock.LIT, true);

				ElevatorPulleyBlockEntity secondary = helper.getBlockEntity(AllBlockEntityTypes.ELEVATOR_PULLEY.get(), secondaryPulley);
				if (secondary.getMirrorParent() == null)
					helper.fail("Secondary pulley has no parent");

				helper.pullLever(lever);
				helper.fail("Entering step 2");
			} else { // step 2: wait for top lamp and cow passenger
				helper.assertBlockProperty(topLamp, RedstoneLampBlock.LIT, true);
				helper.assertBlockProperty(bottomLamp, RedstoneLampBlock.LIT, false);
				helper.assertEntityPresent(EntityType.COW, cowEnd);
				// all done, disassemble
				helper.getBlockEntity(AllBlockEntityTypes.ELEVATOR_PULLEY.get(), pulley).clicked();
			}
		});
	}

	@GameTest(template = "glue_disassembly")
	public static void glueDisassembly(CreateGameTestHelper helper) throws AssemblyException {
		ServerLevel level = helper.getLevel();
		BlockPos source = helper.absolutePos(new BlockPos(2, 2, 2));
		BlockPos target = source.south(3);
		for (int i = 0; i < 3; i++)
			level.setBlockAndUpdate(source.east(i), Blocks.STONE.defaultBlockState());

		AABB first = SuperGlueEntity.span(source, source.east());
		AABB second = SuperGlueEntity.span(source.east(), source.east(2));
		// Model accumulated coincident glue and a legitimate non-identical overlap.
		for (int i = 0; i < 3; i++)
			helper.assertTrue(level.addFreshEntity(new SuperGlueEntity(level, first)), "Failed to add duplicate");
		helper.assertTrue(level.addFreshEntity(new SuperGlueEntity(level, second)), "Failed to add overlap");
		assertGlueCount(helper, first, 3);
		assertGlueCount(helper, second, 1);

		for (int cycle = 0; cycle < 4; cycle++) {
			PulleyContraption contraption = new PulleyContraption(0);
			helper.assertTrue(contraption.assemble(level, source), "Failed to assemble");
			helper.assertTrue(contraption.getBlocks().size() == 3, "Overlapping glue must move all blocks");
			contraption.removeBlocksFromWorld(level, BlockPos.ZERO);
			assertGlueCount(helper, first, 0);
			assertGlueCount(helper, second, 0);
			contraption.getStorage().initialize();

			AABB targetFirst = SuperGlueEntity.span(target, target.east());
			AABB targetSecond = SuperGlueEntity.span(target.east(), target.east(2));
			if (cycle == 0)
				helper.assertTrue(level.addFreshEntity(new SuperGlueEntity(level, targetFirst)), "Failed to add destination glue");
			contraption.addBlocksToWorld(level, new StructureTransform(target, 0, 0, 0));
			assertGlueCount(helper, targetFirst, 1);
			assertGlueCount(helper, targetSecond, 1);
			for (int i = 0; i < 3; i++)
				helper.assertTrue(level.getBlockState(target.east(i)).is(Blocks.STONE), "Missing moved block");

			BlockPos previousSource = source;
			source = target;
			target = previousSource;
			first = targetFirst;
			second = targetSecond;
		}
		helper.succeed();
	}

	@GameTest(template = "glue_minimization")
	public static void glueMinimization(CreateGameTestHelper helper) throws AssemblyException {
		ServerLevel level = helper.getLevel();
		BlockPos source = helper.absolutePos(new BlockPos(2, 2, 2));
		BlockPos north = source.north();
		BlockPos south = source.east().south();
		for (BlockPos pos : List.of(source, source.east(), north, south))
			level.setBlockAndUpdate(pos, Blocks.STONE.defaultBlockState());

		// Both initially distinct glue regions are valid ordinary player selections.
		for (List<BlockPos> endpoints : List.of(List.of(north, source.east()), List.of(source, south))) {
			BlockPos from = endpoints.get(0);
			BlockPos to = endpoints.get(1);
			var group = SuperGlueSelectionHelper.searchGlueGroup(level, from, to, false);
			helper.assertTrue(group != null && group.contains(to), "Invalid glue selection");
			helper.assertTrue(level.addFreshEntity(new SuperGlueEntity(level, SuperGlueEntity.span(from, to))),
				"Failed to add distinct glue");
		}
		AABB northern = SuperGlueEntity.span(north, source.east());
		AABB southern = SuperGlueEntity.span(source, south);
		AABB cropped = SuperGlueEntity.span(source, source.east());
		assertGlueCount(helper, northern, 1);
		assertGlueCount(helper, southern, 1);
		assertGlueCount(helper, cropped, 0);

		// The previously glued extensions become air; the two remaining stones still move together.
		level.removeBlock(north, false);
		level.removeBlock(south, false);
		PulleyContraption contraption = new PulleyContraption(0);
		helper.assertTrue(contraption.assemble(level, source), "Failed to assemble");
		helper.assertTrue(contraption.getBlocks().size() == 2, "Expected two remaining stones");
		contraption.removeBlocksFromWorld(level, BlockPos.ZERO);
		assertGlueCount(helper, northern, 0);
		assertGlueCount(helper, southern, 0);
		contraption.getStorage().initialize();

		contraption.addBlocksToWorld(level, new StructureTransform(source, 0, 0, 0));
		assertGlueCount(helper, cropped, 1);
		helper.assertTrue(level.getBlockState(source).is(Blocks.STONE)
			&& level.getBlockState(source.east()).is(Blocks.STONE), "Missing moved stone");
		helper.succeed();
	}

	private static void assertGlueCount(CreateGameTestHelper helper, AABB volume, int count) {
		int actual = helper.getLevel().getEntitiesOfClass(SuperGlueEntity.class, volume,
			glue -> volume.equals(glue.getBoundingBox())).size();
		if (actual != count)
			Create.LOGGER.warn("Glue GameTest: expected {} exact volumes, found {} at {}", count, actual, volume);
		helper.assertTrue(actual == count, "Expected " + count + " exact glue volumes, found " + actual);
	}

	@GameTest(template = "roller_filling")
	public static void rollerFilling(CreateGameTestHelper helper) {
		BlockPos lever = new BlockPos(7, 6, 1);
		BlockPos barrelEnd = new BlockPos(2, 5, 2);
		List<BlockPos> existing = BlockPos.betweenClosedStream(new BlockPos(1, 3, 2), new BlockPos(4, 2, 2)).toList();
		List<BlockPos> filled = BlockPos.betweenClosedStream(new BlockPos(1, 2, 1), new BlockPos(4, 3, 3))
				.filter(pos -> !existing.contains(pos)).toList();
		List<BlockPos> tracks = BlockPos.betweenClosedStream(new BlockPos(1, 4, 2), new BlockPos(4, 4, 2)).toList();
		helper.pullLever(lever);
		helper.succeedWhen(() -> {
			helper.assertSecondsPassed(4);
			existing.forEach(pos -> helper.assertBlockPresent(AllBlocks.RAILWAY_CASING.get(), pos));
			filled.forEach(pos -> helper.assertBlockPresent(AllBlocks.ANDESITE_CASING.get(), pos));
			tracks.forEach(pos -> helper.assertBlockPresent(AllBlocks.TRACK.get(), pos));
			helper.assertContainerEmpty(barrelEnd);
		});
	}

	@GameTest(template = "roller_paving_and_clearing", timeoutTicks = CreateGameTestHelper.TEN_SECONDS)
	public static void rollerPavingAndClearing(CreateGameTestHelper helper) {
		BlockPos lever = new BlockPos(8, 5, 1);
		List<BlockPos> paved = BlockPos.betweenClosedStream(new BlockPos(1, 2, 1), new BlockPos(4, 2, 1)).toList();
		// block above will be cleared too, but will later be replaced by the contraption's barrel
		BlockPos cleared = new BlockPos(2, 3, 1);
		helper.pullLever(lever);
		helper.succeedWhen(() -> {
			helper.assertSecondsPassed(9);
			paved.forEach(pos -> helper.assertBlockPresent(AllBlocks.ANDESITE_CASING.get(), pos));
			helper.assertBlockPresent(Blocks.AIR, cleared);
		});
	}

	// FIXME: trains do not enjoy being loaded in structures
	// https://gist.github.com/TropheusJ/f2d0a7df48360d2e078d0987c115c6ef
//	@GameTest(template = "train_observer")
//	public static void trainObserver(CreateGameTestHelper helper) {
//		helper.fail("NYI");
//	}

	@GameTest(template = "dispensers_dont_fight")
	public static void dispensersDontFight(CreateGameTestHelper helper) {
		helper.pullLever(2, 3, 1);
		BlockPos bottom = new BlockPos(6, 4, 1);
		BlockPos top = new BlockPos(6, 6, 1);
		BlockPos dispenser = new BlockPos(3, 4, 1);

		helper.succeedWhen(() -> {
			helper.assertEntitiesPresent(EntityType.ARROW, bottom, 3, 0);
			helper.assertEntityNotPresent(EntityType.ARROW, top);
			helper.assertBlockPresent(Blocks.DISPENSER, dispenser);
			helper.assertContainerContains(dispenser, new ItemStack(Items.ARROW, 2));
		});
	}

	@GameTest(template = "dispensers_refill")
	public static void dispensersRefill(CreateGameTestHelper helper) {
		BlockPos lever = new BlockPos(2, 3, 1);
		helper.pullLever(lever);
		BlockPos barrel = lever.above();
		BlockPos dispenser = barrel.east();

		helper.succeedWhen(() -> {
			helper.assertBlockPresent(Blocks.DISPENSER, dispenser);
			helper.assertContainerContains(dispenser, new ItemStack(Items.SPECTRAL_ARROW, 2));
			helper.assertContainerEmpty(barrel);
		});
	}

	@GameTest(template = "vaults_protect_fuel")
	public static void vaultsProtectFuel(CreateGameTestHelper helper) {
		BlockPos lever = new BlockPos(2, 2, 1);
		helper.pullLever(lever);
		BlockPos barrelLamp = new BlockPos(1, 3, 3);
		BlockPos vaultLamp = barrelLamp.east(2);

		helper.runAtTickTime(10, () -> helper.pullLever(lever));

		helper.succeedWhen(() -> {
			helper.assertBlockProperty(barrelLamp, RedstoneLampBlock.LIT, false);
			helper.assertBlockProperty(vaultLamp, RedstoneLampBlock.LIT, true);
		});
	}
}
