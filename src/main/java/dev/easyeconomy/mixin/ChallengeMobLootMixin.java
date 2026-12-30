package dev.easyeconomy.mixin;

import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import dev.easyeconomy.challenge.ChallengeSources;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.ItemStack;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;

@Mixin(LivingEntity.class)
abstract class ChallengeMobLootMixin {
	@WrapOperation(method = "lambda$dropFromLootTable$0", at = @At(value = "INVOKE", target = "Lnet/minecraft/world/entity/LivingEntity;spawnAtLocation(Lnet/minecraft/server/level/ServerLevel;Lnet/minecraft/world/item/ItemStack;)Lnet/minecraft/world/entity/item/ItemEntity;"))
	private ItemEntity ee$markMobLoot(LivingEntity mob, ServerLevel level, ItemStack stack, Operation<ItemEntity> original) {
		ItemEntity item = original.call(mob, level, stack);
		if (!(mob instanceof Player)) ChallengeSources.markLoot(item);
		return item;
	}
}
