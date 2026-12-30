package dev.easyeconomy.mixin;

import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import dev.easyeconomy.EasyEconomyMod;
import dev.easyeconomy.challenge.ChallengeSources;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.ItemStack;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(ItemEntity.class)
abstract class ChallengePickupMixin {
	@WrapOperation(method = "playerTouch", at = @At(value = "INVOKE", target = "Lnet/minecraft/world/entity/player/Inventory;add(Lnet/minecraft/world/item/ItemStack;)Z"))
	private boolean ee$creditPickup(Inventory inv, ItemStack stack, Operation<Boolean> original, Player player) {
		if (!(player instanceof ServerPlayer server) || !ChallengeSources.isWorldLoot((ItemEntity) (Object) this)) {
			return original.call(inv, stack);
		}
		var item = stack.getItem();
		int before = stack.getCount();
		boolean added = original.call(inv, stack);
		EasyEconomyMod.challenges().collectedWorldLoot(server, item, before - stack.getCount());
		return added;
	}

	@Inject(method = "tryToMerge", at = @At("HEAD"), cancellable = true)
	private void ee$keepSourcesSeparate(ItemEntity other, CallbackInfo ci) {
		if (ChallengeSources.isWorldLoot((ItemEntity) (Object) this) != ChallengeSources.isWorldLoot(other)) ci.cancel();
	}
}
