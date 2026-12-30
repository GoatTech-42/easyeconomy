package dev.easyeconomy.mixin;

import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import dev.easyeconomy.challenge.ChallengeSources;
import java.util.List;
import java.util.function.Consumer;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.LevelAccessor;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.state.BlockState;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;

@Mixin(Block.class)
abstract class ChallengeBlockLootMixin {
	@Unique private static final ThreadLocal<Boolean> ee$eligibleLoot = new ThreadLocal<>();
	@Unique private static final String EE_FOR_EACH = "Ljava/util/List;forEach(Ljava/util/function/Consumer;)V";
	@Unique private static final String EE_DROP = "dropResources(Lnet/minecraft/world/level/block/state/BlockState;";

	@WrapOperation(method = EE_DROP + "Lnet/minecraft/world/level/Level;Lnet/minecraft/core/BlockPos;)V",
			at = @At(value = "INVOKE", target = EE_FOR_EACH))
	private static void ee$simple(List<ItemStack> drops, Consumer<ItemStack> consumer, Operation<Void> original,
			BlockState state, Level level, BlockPos pos) {
		ee$qualify(drops, consumer, original, state, level, pos);
	}

	@WrapOperation(method = EE_DROP + "Lnet/minecraft/world/level/LevelAccessor;Lnet/minecraft/core/BlockPos;Lnet/minecraft/world/level/block/entity/BlockEntity;)V",
			at = @At(value = "INVOKE", target = EE_FOR_EACH))
	private static void ee$access(List<ItemStack> drops, Consumer<ItemStack> consumer, Operation<Void> original,
			BlockState state, LevelAccessor level, BlockPos pos, BlockEntity blockEntity) {
		ee$qualify(drops, consumer, original, state, level, pos);
	}

	@WrapOperation(method = EE_DROP + "Lnet/minecraft/world/level/Level;Lnet/minecraft/core/BlockPos;Lnet/minecraft/world/level/block/entity/BlockEntity;Lnet/minecraft/world/entity/Entity;Lnet/minecraft/world/item/ItemStack;)V",
			at = @At(value = "INVOKE", target = EE_FOR_EACH))
	private static void ee$tool(List<ItemStack> drops, Consumer<ItemStack> consumer, Operation<Void> original,
			BlockState state, Level level, BlockPos pos, BlockEntity blockEntity, Entity entity, ItemStack tool) {
		ee$qualify(drops, consumer, original, state, level, pos);
	}

	@Unique
	private static void ee$qualify(List<ItemStack> drops, Consumer<ItemStack> consumer, Operation<Void> original,
			BlockState state, LevelAccessor level, BlockPos pos) {
		Boolean prior = ee$eligibleLoot.get();
		ee$eligibleLoot.set(level instanceof ServerLevel server && !state.hasBlockEntity()
				&& ChallengeSources.eligibleBlock(server, pos, state));
		try {
			original.call(drops, consumer);
		} finally {
			if (prior == null) ee$eligibleLoot.remove();
			else ee$eligibleLoot.set(prior);
		}
	}

	@WrapOperation(method = "popResource(Lnet/minecraft/world/level/Level;Ljava/util/function/Supplier;Lnet/minecraft/world/item/ItemStack;)V",
			at = @At(value = "INVOKE", target = "Lnet/minecraft/world/level/Level;addFreshEntity(Lnet/minecraft/world/entity/Entity;)Z"))
	private static boolean ee$markDrop(Level level, Entity item, Operation<Boolean> original) {
		if (Boolean.TRUE.equals(ee$eligibleLoot.get())) ChallengeSources.markLoot(item);
		return original.call(level, item);
	}
}
