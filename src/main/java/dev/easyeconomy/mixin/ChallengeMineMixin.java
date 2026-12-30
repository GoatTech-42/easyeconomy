package dev.easyeconomy.mixin;

import com.llamalad7.mixinextras.injector.wrapmethod.WrapMethod;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import dev.easyeconomy.EasyEconomyMod;
import dev.easyeconomy.challenge.ChallengeSources;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.server.level.ServerPlayerGameMode;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.Level;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.state.BlockState;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;

@Mixin(ServerPlayerGameMode.class)
abstract class ChallengeMineMixin {
	@Shadow private ServerLevel level;

	@WrapMethod(method = "destroyBlock")
	private boolean ee$clearAfterHarvest(BlockPos pos, Operation<Boolean> original) {
		var before = level.getBlockState(pos);
		boolean result = original.call(pos);
		// Keep provenance while vanilla computes both loot and challenge progress.
		if (result && !level.getBlockState(pos).is(before.getBlock())) ChallengeSources.clearPlacement(level, pos);
		return result;
	}

	@WrapOperation(method = "destroyBlock", at = @At(value = "INVOKE", target = "Lnet/minecraft/world/level/block/Block;playerDestroy(Lnet/minecraft/world/level/Level;Lnet/minecraft/world/entity/player/Player;Lnet/minecraft/core/BlockPos;Lnet/minecraft/world/level/block/state/BlockState;Lnet/minecraft/world/level/block/entity/BlockEntity;Lnet/minecraft/world/item/ItemStack;)V"))
	private void ee$creditHarvest(Block block, Level level, Player player, BlockPos pos, BlockState state,
			BlockEntity blockEntity, ItemStack tool, Operation<Void> original) {
		boolean eligible = level instanceof ServerLevel server && ChallengeSources.eligibleBlock(server, pos, state);
		original.call(block, level, player, pos, state, blockEntity, tool);
		if (eligible && player instanceof ServerPlayer server) EasyEconomyMod.challenges().harvestedBlock(server, state.getBlock());
	}
}
