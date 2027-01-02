package com.simibubi.create.compat.rei;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

import com.simibubi.create.content.logistics.stockTicker.StockKeeperRequestScreen;
import com.simibubi.create.foundation.utility.CreateLang;

import me.shedaniel.rei.api.client.registry.transfer.TransferHandler;
import me.shedaniel.rei.api.common.display.Display;
import me.shedaniel.rei.api.common.entry.EntryIngredient;
import net.minecraft.client.Minecraft;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.crafting.CraftingRecipe;
import net.minecraft.world.item.crafting.Ingredient;
import net.minecraft.world.item.crafting.Recipe;
import net.minecraft.world.item.crafting.ShapedRecipe;
import net.minecraft.world.item.crafting.ShapelessRecipe;

import net.fabricmc.api.EnvType;
import net.fabricmc.api.Environment;

@Environment(EnvType.CLIENT)
public class StockKeeperTransferHandler implements TransferHandler {
	@Override
	public Result handle(Context context) {
		if (!(context.getContainerScreen() instanceof StockKeeperRequestScreen screen))
			return Result.createNotApplicable();
		Display display = context.getDisplay();
		Minecraft mc = context.getMinecraft();
		if (mc.level == null || !display.getCategoryIdentifier().toString().equals("minecraft:plugins/crafting")
			|| display.getDisplayLocation().isEmpty())
			return Result.createNotApplicable();
		Recipe<?> found = mc.level.getRecipeManager().byKey(display.getDisplayLocation().get()).orElse(null);
		if (!(found instanceof CraftingRecipe recipe) || !(recipe instanceof ShapedRecipe || recipe instanceof ShapelessRecipe)
			|| recipe.isSpecial() || !recipe.canCraftInDimensions(3, 3) || !matches(display, recipe, mc))
			return Result.createNotApplicable();
		int batches = context.isStackedCrafting() ? recipe.getResultItem(mc.level.registryAccess()).getMaxStackSize() : 1;
		if (!context.isActuallyCrafting() && !screen.canOrderRecipe(recipe, batches))
			return Result.createFailed(CreateLang.translate("gui.stock_keeper.not_in_stock").component()).blocksFurtherHandling();
		if (context.isActuallyCrafting()) {
			if (!screen.orderRecipe(recipe, batches))
				return Result.createFailed(CreateLang.translate("gui.stock_keeper.not_in_stock").component()).blocksFurtherHandling(false);
			mc.setScreen(screen);
		}
		return Result.createSuccessful();
	}

	// The stock keeper orders material quantities, so the order of nonempty slots does not matter.
	// Verify the exact set of alternatives and output against the recipe that will be ordered.
	private static boolean matches(Display display, CraftingRecipe recipe, Minecraft mc) {
		List<EntryIngredient> outputs = display.getOutputEntries();
		ItemStack result = recipe.getResultItem(mc.level.registryAccess());
		if (result.isEmpty() || outputs.size() != 1 || outputs.get(0).size() != 1
			|| !(outputs.get(0).get(0).getValue() instanceof ItemStack displayedResult)
			|| displayedResult.getCount() != result.getCount() || !ItemStack.isSameItemSameTags(result, displayedResult))
			return false;
		List<EntryIngredient> inputs = display.getInputEntries();
		if (inputs.size() > 9)
			return false;
		List<Ingredient> expected = new ArrayList<>(recipe.getIngredients().stream().filter(i -> !i.isEmpty()).toList());
		for (EntryIngredient input : inputs) {
			if (input.isEmpty())
				continue;
			int found = -1;
			for (int i = 0; i < expected.size(); i++) {
				if (matchesIngredient(expected.get(i), input)) {
					found = i;
					break;
				}
			}
			if (found < 0)
				return false;
			expected.remove(found);
		}
		return expected.isEmpty();
	}

	private static boolean matchesIngredient(Ingredient expected, EntryIngredient input) {
		ItemStack[] items = expected.getItems();
		return items.length > 0 && input.stream().allMatch(entry -> entry.getValue() instanceof ItemStack stack
			&& stack.getCount() == 1 && !stack.isEmpty() && !stack.getItem().hasCraftingRemainingItem()
			&& Arrays.stream(items).anyMatch(item -> ItemStack.isSameItemSameTags(item, stack)))
			&& Arrays.stream(items).allMatch(item -> input.stream().anyMatch(entry -> entry.getValue() instanceof ItemStack stack
				&& ItemStack.isSameItemSameTags(item, stack)));
	}
}
