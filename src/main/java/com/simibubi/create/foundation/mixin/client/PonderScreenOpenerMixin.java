package com.simibubi.create.foundation.mixin.client;

import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

import net.createmod.catnip.gui.ScreenOpener;
import net.createmod.ponder.foundation.ui.PonderUI;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.screens.inventory.AbstractContainerScreen;
import net.minecraft.client.player.LocalPlayer;

@Mixin(value = ScreenOpener.class, remap = false)
public class PonderScreenOpenerMixin {

	@Inject(method = "clearStack", at = @At("HEAD"))
	private static void create$closeAbandonedContainer(CallbackInfo ci) {
		Minecraft minecraft = Minecraft.getInstance();
		LocalPlayer player = minecraft.player;
		if (!(minecraft.screen instanceof PonderUI) || player == null || player.containerMenu == player.inventoryMenu)
			return;

		// Clearing the history exits Ponder; navigating back to the container does not clear it.
		boolean abandonsActiveContainer = ScreenOpener.getScreenHistory().stream().anyMatch(screen ->
			screen instanceof AbstractContainerScreen<?> container && container.getMenu() == player.containerMenu);
		if (abandonsActiveContainer)
			player.closeContainer();
	}
}
