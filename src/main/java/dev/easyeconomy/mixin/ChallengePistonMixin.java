package dev.easyeconomy.mixin;

import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import dev.easyeconomy.challenge.ChallengeSources;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.piston.PistonBaseBlock;
import net.minecraft.world.level.block.state.BlockState;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;

@Mixin(PistonBaseBlock.class)
abstract class ChallengePistonMixin {
	@WrapOperation(method = "moveBlocks", at = @At(value = "INVOKE", target = "Lnet/minecraft/world/level/Level;setBlock(Lnet/minecraft/core/BlockPos;Lnet/minecraft/world/level/block/state/BlockState;I)Z"))
	private boolean ee$markMoved(Level level, BlockPos pos, BlockState state, int flags, Operation<Boolean> original) {
		boolean moved = original.call(level, pos, state, flags);
		if (moved && state.is(Blocks.MOVING_PISTON) && level instanceof ServerLevel server) {
			// Relocated blocks are not in their original world position.
			ChallengeSources.markPlacement(server, pos);
		}
		return moved;
	}
}
