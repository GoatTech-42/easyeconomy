package dev.easyeconomy.mixin;

import dev.easyeconomy.util.SourceCheckpoint;
import net.minecraft.server.MinecraftServer;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(MinecraftServer.class)
abstract class CheckpointChunkErrorMixin {
	@Inject(method = "reportChunkSaveFailure", at = @At("HEAD"))
	private void ee$refuseAfterChunkError(CallbackInfo ci) {
		SourceCheckpoint.sourceWriteFailed();
	}
}
