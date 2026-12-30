package dev.easyeconomy.mixin;

import dev.easyeconomy.pack.AutoPack;
import net.minecraft.network.Connection;
import net.minecraft.network.protocol.handshake.ClientIntentionPacket;
import net.minecraft.server.network.ServerHandshakePacketListenerImpl;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(ServerHandshakePacketListenerImpl.class)
public abstract class PackAddressMixin {
	@Shadow @Final private Connection connection;

	@Inject(method = "handleIntention", at = @At("HEAD"))
	private void easyeconomy$address(ClientIntentionPacket packet, CallbackInfo ci) {
		AutoPack.handshake(connection, packet.hostName(), packet.port());
	}
}
