package com.simibubi.create.compat.emi;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

import javax.annotation.Nullable;

import com.simibubi.create.content.logistics.BigItemStack;
import com.simibubi.create.content.logistics.packager.InventorySummary;
import com.simibubi.create.content.logistics.stockTicker.StockKeeperRequestMenu;
import com.simibubi.create.content.logistics.stockTicker.StockKeeperRequestScreen;

import dev.emi.emi.api.recipe.EmiCraftingRecipe;
import dev.emi.emi.api.recipe.EmiPlayerInventory;
import dev.emi.emi.api.recipe.EmiRecipe;
import dev.emi.emi.api.recipe.handler.EmiCraftContext;
import dev.emi.emi.api.recipe.handler.EmiRecipeHandler;
import dev.emi.emi.api.stack.EmiIngredient;
import dev.emi.emi.api.stack.EmiStack;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.screens.inventory.AbstractContainerScreen;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.crafting.CraftingRecipe;
import net.minecraft.world.item.crafting.Ingredient;
import net.minecraft.world.item.crafting.Recipe;
import net.minecraft.world.item.crafting.ShapedRecipe;
import net.minecraft.world.item.crafting.ShapelessRecipe;

public class StockKeeperTransferHandler implements EmiRecipeHandler<StockKeeperRequestMenu> {
	@Override
	public EmiPlayerInventory getInventory(AbstractContainerScreen<StockKeeperRequestMenu> screen) {
		InventorySummary summary = screen.getMenu().contentHolder == null ? null
			: screen.getMenu().contentHolder.getLastClientsideStockSnapshotAsSummary();
		List<EmiStack> stacks = new ArrayList<>();
		if (summary != null)
			for (BigItemStack entry : summary.getStacksByCount())
				if (entry.count > 0)
					stacks.add(EmiStack.of(entry.stack, entry.count));
		return new EmiPlayerInventory(stacks);
	}

	@Override
	public boolean supportsRecipe(EmiRecipe recipe) {
		return resolve(recipe) != null;
	}

	@Override
	public boolean alwaysDisplaySupport(EmiRecipe recipe) {
		return false;
	}

	@Override
	public boolean canCraft(EmiRecipe recipe, EmiCraftContext<StockKeeperRequestMenu> context) {
		if (context.getType() != EmiCraftContext.Type.FILL_BUTTON)
			return false;
		CraftingRecipe resolved = resolve(recipe);
		return resolved != null && context.getScreen() instanceof StockKeeperRequestScreen screen
			&& screen.canOrderRecipe(resolved, context.getAmount());
	}

	@Override
	public boolean craft(EmiRecipe recipe, EmiCraftContext<StockKeeperRequestMenu> context) {
		if (context.getType() != EmiCraftContext.Type.FILL_BUTTON)
			return false;
		CraftingRecipe resolved = resolve(recipe);
		if (resolved == null || !(context.getScreen() instanceof StockKeeperRequestScreen screen)
			|| !screen.orderRecipe(resolved, context.getAmount()))
			return false;
		Minecraft.getInstance().setScreen(screen);
		return true;
	}

	@Nullable
	private static CraftingRecipe resolve(EmiRecipe displayed) {
		Minecraft mc = Minecraft.getInstance();
		if (!(displayed instanceof EmiCraftingRecipe crafting) || displayed.getId() == null || mc.level == null)
			return null;
		Recipe<?> recipe = mc.level.getRecipeManager().byKey(displayed.getId()).orElse(null);
		if (!(recipe instanceof CraftingRecipe vanilla) || vanilla.isSpecial() || !vanilla.canCraftInDimensions(3, 3))
			return null;
		ItemStack output = vanilla.getResultItem(mc.level.registryAccess());
		List<EmiStack> outputs = crafting.getOutputs();
		if (output.isEmpty() || outputs.size() != 1 || outputs.get(0).getAmount() != output.getCount()
			|| outputs.get(0).getChance() != 1 || !ItemStack.isSameItemSameTags(output, outputs.get(0).getItemStack()))
			return null;
		return matchesInputs(vanilla, crafting) ? vanilla : null;
	}

	// Refuse synthetic displays or mismatched input selections rather than placing an unrelated order.
	private static boolean matchesInputs(CraftingRecipe recipe, EmiCraftingRecipe displayed) {
		List<EmiIngredient> inputs = displayed.getInputs();
		if (inputs.size() > 9)
			return false;
		if (recipe instanceof ShapedRecipe shaped && !displayed.shapeless) {
			int width = shaped.getWidth();
			int height = shaped.getHeight();
			if (width <= 0 || height <= 0 || width > 3 || height > 3 || recipe.getIngredients().size() != width * height)
				return false;
			for (int i = 0; i < 9; i++) {
				int x = i % 3, y = i / 3;
				Ingredient expected = x < width && y < height ? recipe.getIngredients().get(y * width + x) : Ingredient.EMPTY;
				if (!matchesIngredient(expected, i < inputs.size() ? inputs.get(i) : EmiStack.EMPTY))
					return false;
			}
			return true;
		}
		if (!(recipe instanceof ShapelessRecipe) || !displayed.shapeless)
			return false;
		List<Ingredient> expected = new ArrayList<>(recipe.getIngredients().stream().filter(i -> !i.isEmpty()).toList());
		for (EmiIngredient input : inputs) {
			if (input.isEmpty())
				continue;
			int index = -1;
			for (int i = 0; i < expected.size(); i++) {
				if (matchesIngredient(expected.get(i), input)) {
					index = i;
					break;
				}
			}
			if (index < 0)
				return false;
			expected.remove(index);
		}
		return expected.isEmpty();
	}

	private static boolean matchesIngredient(Ingredient expected, EmiIngredient displayed) {
		if (expected.isEmpty() || displayed.isEmpty())
			return expected.isEmpty() && displayed.isEmpty();
		if (displayed.getAmount() != 1 || displayed.getChance() != 1)
			return false;
		List<EmiStack> alternatives = displayed.getEmiStacks();
		ItemStack[] items = expected.getItems();
		return !alternatives.isEmpty() && items.length > 0
			&& alternatives.stream().allMatch(stack -> stack.getAmount() == 1 && stack.getChance() == 1
				&& !stack.getItemStack().isEmpty() && stack.getRemainder().isEmpty()
				&& Arrays.stream(items).anyMatch(item -> ItemStack.isSameItemSameTags(item, stack.getItemStack())))
			&& Arrays.stream(items).allMatch(item -> alternatives.stream()
				.anyMatch(stack -> ItemStack.isSameItemSameTags(item, stack.getItemStack())));
	}
}
