package dev.easyeconomy.mixin;

import dev.easyeconomy.pack.AutoPack;
import dev.easyeconomy.pack.PackHttp;
import io.netty.channel.Channel;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/** Lets the Minecraft port answer the pack download. */
@Mixin(targets = "net.minecraft.server.network.ServerConnectionListener$1")
public abstract class PackPortMixin {
	@Inject(method = "initChannel", at = @At("TAIL"))
	private void easyeconomy$packDownloads(Channel channel, CallbackInfo ci) {
		if (AutoPack.serves()) {
			channel.pipeline().addFirst("easyeconomy_pack", new PackHttp(AutoPack::file));
		}
	}
}
