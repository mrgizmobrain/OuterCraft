package dev.outercraft.client.mixin;

import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.multiplayer.ClientPacketListener;
import net.minecraft.world.level.chunk.LevelChunk;

import dev.outercraft.universe.EdgeLight;
import dev.outercraft.universe.UniverseDimension;

/**
 * The light that comes with a chunk goes on over the edges of its planet's faces, and light from over them comes into it (see {@link EdgeLight}):
 * from the next frame on, when it has been taken in (see {@code LightCatchUp}).
 */
@Mixin(ClientPacketListener.class)
abstract class ClientPacketListenerMixin {
	@Shadow
	private ClientLevel level;

	@Inject(method = "enableChunkLight", at = @At("TAIL"))
	private void outercraft$lightOverEdges(LevelChunk chunk, int x, int z, CallbackInfo ci) {
		ClientLevel here = level;

		if (UniverseDimension.is(here)) {
			here.queueLightUpdate(() -> EdgeLight.arrived(here, chunk));
		}
	}
}
