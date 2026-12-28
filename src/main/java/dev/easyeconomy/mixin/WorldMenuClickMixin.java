package dev.easyeconomy.mixin;

import dev.easyeconomy.gui.world.WorldInput;
import dev.easyeconomy.gui.world.WorldMenu;
import net.minecraft.world.entity.PositionMoveRotation;
import net.minecraft.world.entity.Relative;
import java.util.Set;
import net.minecraft.network.protocol.game.ServerboundAttackPacket;
import net.minecraft.network.protocol.game.ServerboundInteractPacket;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.server.network.ServerGamePacketListenerImpl;
import net.minecraft.world.InteractionHand;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

// Clicks on a world menu's viewer-only hitbox. The entity does not exist on the
// server, so vanilla would ignore these packets.
@Mixin(ServerGamePacketListenerImpl.class)
public abstract class WorldMenuClickMixin {
	@Shadow
	public ServerPlayer player;

	@Inject(method = "teleport(Lnet/minecraft/world/entity/PositionMoveRotation;Ljava/util/Set;)V", at = @At("HEAD"))
	private void easyeconomy$beforeTeleport(PositionMoveRotation target, Set<Relative> flags, CallbackInfo ci) {
		if (player.level().getServer().isSameThread()) {
			var next = PositionMoveRotation.calculateAbsolute(PositionMoveRotation.of(player), target, flags);
			WorldMenu.reposition(player, next.position());
		}
	}

	@Inject(method = "handleInteract", at = @At("HEAD"), cancellable = true)
	private void easyeconomy$menuUse(ServerboundInteractPacket packet, CallbackInfo ci) {
		// the netty pass returns untouched so vanilla re-queues onto the server thread
		if (player.level().getServer().isSameThread()
				&& WorldInput.click(player, packet.entityId(), packet.hand() == InteractionHand.MAIN_HAND)) {
			ci.cancel();
		}
	}

	@Inject(method = "handleAttack", at = @At("HEAD"), cancellable = true)
	private void easyeconomy$menuAttack(ServerboundAttackPacket packet, CallbackInfo ci) {
		if (player.level().getServer().isSameThread() && WorldInput.click(player, packet.entityId(), true)) {
			ci.cancel();
		}
	}
}
