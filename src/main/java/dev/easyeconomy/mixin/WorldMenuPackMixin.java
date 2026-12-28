package dev.easyeconomy.mixin;

import dev.easyeconomy.gui.world.WorldPack;
import net.minecraft.network.Connection;
import net.minecraft.network.protocol.common.ServerboundResourcePackPacket;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.network.ServerCommonPacketListenerImpl;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(ServerCommonPacketListenerImpl.class)
public abstract class WorldMenuPackMixin implements WorldPack.ConnectionView {
	@Shadow @Final protected MinecraftServer server;
	@Shadow @Final protected Connection connection;

	@Override
	public Connection easyeconomy$connection() { return connection; }

	@Inject(method = "handleResourcePackResponse", at = @At("HEAD"))
	private void easyeconomy$packResponse(ServerboundResourcePackPacket packet, CallbackInfo ci) {
		WorldPack.response(server, connection, packet);
	}
}
