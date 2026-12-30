package dev.easyeconomy.challenge;

import com.mojang.serialization.Codec;
import dev.easyeconomy.EasyEconomyMod;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import net.fabricmc.fabric.api.attachment.v1.AttachmentRegistry;
import net.fabricmc.fabric.api.attachment.v1.AttachmentTarget;
import net.fabricmc.fabric.api.attachment.v1.AttachmentType;
import net.minecraft.core.BlockPos;
import net.minecraft.resources.Identifier;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.level.block.CocoaBlock;
import net.minecraft.world.level.block.CropBlock;
import net.minecraft.world.level.block.NetherWartBlock;
import net.minecraft.world.level.block.state.BlockState;

/** Provenance is server-side, carried by a drop entity or stored in its block's chunk. */
public final class ChallengeSources {
	private static final AttachmentType<Set<Long>> PLACED = AttachmentRegistry.createPersistent(
			Identifier.fromNamespaceAndPath("easyeconomy", "placed_blocks"),
			Codec.LONG.listOf().xmap(HashSet::new, List::copyOf));
	private static final AttachmentType<Boolean> WORLD_LOOT = AttachmentRegistry.createPersistent(
			Identifier.fromNamespaceAndPath("easyeconomy", "world_loot"), Codec.BOOL);

	private ChallengeSources() {}

	/** Initialize the attachment types before the server loads chunks. */
	public static void register() {}

	private static AttachmentTarget chunk(ServerLevel level, BlockPos pos) {
		return (AttachmentTarget) level.getChunkAt(pos);
	}

	public static void markPlacement(ServerLevel level, BlockPos pos) {
		var target = chunk(level, pos);
		var positions = target.getAttached(PLACED);
		if (positions != null && positions.contains(pos.asLong())) return;
		Set<Long> changed = positions == null ? new HashSet<>() : new HashSet<>(positions);
		changed.add(pos.asLong());
		target.setAttached(PLACED, changed);
	}

	public static void clearPlacement(ServerLevel level, BlockPos pos) {
		var target = chunk(level, pos);
		var positions = target.getAttached(PLACED);
		if (positions == null || !positions.contains(pos.asLong())) return;
		Set<Long> changed = new HashSet<>(positions);
		changed.remove(pos.asLong());
		if (changed.isEmpty()) target.removeAttached(PLACED);
		else target.setAttached(PLACED, changed);
	}

	public static boolean eligibleBlock(ServerLevel level, BlockPos pos, BlockState state) {
		// A planted crop has to grow to maturity, but it need not be wild.
		if (state.getBlock() instanceof CropBlock crop) return crop.isMaxAge(state);
		if (state.getBlock() instanceof CocoaBlock) return state.getValue(CocoaBlock.AGE) == CocoaBlock.MAX_AGE;
		if (state.getBlock() instanceof NetherWartBlock) return state.getValue(NetherWartBlock.AGE) == NetherWartBlock.MAX_AGE;
		var positions = chunk(level, pos).getAttached(PLACED);
		return positions == null || !positions.contains(pos.asLong());
	}

	public static void markLoot(Entity entity) {
		if (entity instanceof ItemEntity item && entity.level() instanceof ServerLevel
				&& EasyEconomyMod.challenges().tracksObtaining(item.getItem().getItem())) {
			((AttachmentTarget) item).setAttached(WORLD_LOOT, true);
		}
	}

	public static boolean isWorldLoot(ItemEntity item) {
		return Boolean.TRUE.equals(((AttachmentTarget) item).getAttached(WORLD_LOOT));
	}
}
