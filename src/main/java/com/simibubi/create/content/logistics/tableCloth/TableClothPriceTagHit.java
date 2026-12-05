package com.simibubi.create.content.logistics.tableCloth;

import com.simibubi.create.AllBlocks;
import com.simibubi.create.AllTags.AllItemTags;
import com.simibubi.create.foundation.blockEntity.behaviour.ValueSettingsInputHandler;
import com.simibubi.create.foundation.utility.fabric.ReachUtil;

import net.minecraft.client.Minecraft;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.ClipContext;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.phys.Vec3;

import net.fabricmc.api.EnvType;
import net.fabricmc.api.Environment;
import net.fabricmc.loader.api.FabricLoader;

@Environment(EnvType.CLIENT)
public class TableClothPriceTagHit {
	private record Pick(BlockHitResult support, BlockHitResult cloth, Vec3 eye) {}

	private static final boolean VALKYRIEN_SKIES_LOADED = FabricLoader.getInstance().isModLoaded("valkyrienskies");
	private static Pick lastPick;

	public static void remember(Minecraft mc, HitResult original, float partialTicks) {
		lastPick = null;
		if (!VALKYRIEN_SKIES_LOADED || original == mc.hitResult || mc.level == null || mc.player == null
			|| mc.cameraEntity != mc.player)
			return;
		if (!(original instanceof BlockHitResult support) || support.getType() != HitResult.Type.BLOCK
			|| !(mc.hitResult instanceof BlockHitResult cloth) || cloth.getType() != HitResult.Type.BLOCK
			|| support.isInside() || cloth.isInside() || !support.getBlockPos().above().equals(cloth.getBlockPos()))
			return;
		if (!(mc.level.getBlockEntity(cloth.getBlockPos()) instanceof TableClothBlockEntity table)
			|| table.sideOccluded || !table.isShop() || !table.targetsPriceTag(mc.player, cloth))
			return;
		lastPick = new Pick(support, cloth, mc.player.getEyePosition(partialTicks));
	}

	public static BlockHitResult forInteraction(LocalPlayer player, InteractionHand hand, BlockHitResult hit) {
		Pick pick = lastPick;
		Minecraft mc = Minecraft.getInstance();
		if (pick == null || mc.hitResult != pick.cloth || mc.player != player || mc.cameraEntity != player
			|| !sameHit(hit, pick.support))
			return hit;

		BlockHitResult clothHit = pick.cloth;
		if (!(player.level().getBlockEntity(clothHit.getBlockPos()) instanceof TableClothBlockEntity cloth)
			|| cloth.sideOccluded || !cloth.isShop() || cloth.facing != hit.getDirection()
			|| cloth.facing != clothHit.getDirection() || clothHit.getLocation().y >= clothHit.getBlockPos().getY()
			|| !ValueSettingsInputHandler.canInteract(player) || !cloth.targetsPriceTag(player, clothHit))
			return hit;

		ItemStack held = player.getItemInHand(hand);
		if (held.isEmpty() || AllBlocks.CLIPBOARD.isIn(player.getMainHandItem()) || AllItemTags.WRENCH.matches(held)
			|| !cloth.priceTag.canShortInteract(held) || !TableClothFilteringBehaviour.isPaymentItem(held))
			return hit;

		// Both picks must land on the hanging tag. Use the intersection on the click ray for the packet.
		BlockHitResult crossing = cloth.getBlockState().getInteractionShape(player.level(), clothHit.getBlockPos())
			.clip(pick.eye, hit.getLocation(), clothHit.getBlockPos());
		double reach = ReachUtil.reach(player);
		if (crossing == null || crossing.isInside() || crossing.getDirection() != cloth.facing
			|| crossing.getLocation().y >= clothHit.getBlockPos().getY() || !cloth.targetsPriceTag(player, crossing)
			|| player.getEyePosition().distanceToSqr(crossing.getLocation()) > reach * reach)
			return hit;
		Vec3 end = pick.eye.add(hit.getLocation().subtract(pick.eye).normalize().scale(reach));
		BlockHitResult nearest = player.level().clip(new ClipContext(pick.eye, end, ClipContext.Block.OUTLINE,
			ClipContext.Fluid.NONE, player));
		if (nearest.getType() != HitResult.Type.BLOCK || nearest.isInside()
			|| !nearest.getBlockPos().equals(hit.getBlockPos()) || nearest.getDirection() != hit.getDirection()
			|| nearest.getLocation().distanceToSqr(pick.eye) <= crossing.getLocation().distanceToSqr(pick.eye))
			return hit;
		return crossing;
	}

	private static boolean sameHit(BlockHitResult hit, BlockHitResult original) {
		return hit != null && hit.getType() == HitResult.Type.BLOCK && !hit.isInside()
			&& hit.getBlockPos().equals(original.getBlockPos()) && hit.getDirection() == original.getDirection()
			&& hit.getLocation().equals(original.getLocation());
	}
}
