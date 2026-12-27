package dev.outercraft.client.mixin;

import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import com.llamalad7.mixinextras.sugar.Local;
import com.llamalad7.mixinextras.sugar.Share;
import com.llamalad7.mixinextras.sugar.ref.LocalRef;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;

import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.renderer.WeatherEffectRenderer;
import net.minecraft.core.BlockPos;
import net.minecraft.util.Mth;
import net.minecraft.world.level.BlockAndLightGetter;
import net.minecraft.world.level.biome.Biome;
import net.minecraft.world.level.levelgen.Heightmap;
import net.minecraft.world.phys.Vec3;

import dev.outercraft.client.round.RoundBeyond;

/**
 * Rain and snow by an edge of a planet drawn as a ball (Phase 10). It falls round the camera by the map that is in, which has nothing past the edge: there it fell
 * through the roofs of what is seen there. So the next face's map is asked how high up those are, what falls there and how light it is.
 */
@Mixin(WeatherEffectRenderer.class)
abstract class WeatherEffectRendererMixin {
	@WrapOperation(method = "extractRenderState", at = @At(value = "INVOKE", target = "Lnet/minecraft/client/multiplayer/ClientLevel;getHeight(Lnet/minecraft/world/level/levelgen/Heightmap$Types;II)I"))
	private int outercraft$ontoRoofsPastAnEdge(ClientLevel level, Heightmap.Types type, int x, int z, Operation<Integer> original, @Local(argsOnly = true) Vec3 camera, @Share("there") LocalRef<BlockPos> there) {
		RoundBeyond beyond = RoundBeyond.here();
		BlockPos seen = beyond == null ? null : beyond.blockAt(new BlockPos(x, Mth.floor(camera.y), z));
		there.set(seen);
		return seen == null ? original.call(level, type, x, z) : original.call(level, type, seen.getX(), seen.getZ());
	}

	@WrapOperation(method = "extractRenderState", at = @At(value = "INVOKE", target = "Lnet/minecraft/client/multiplayer/ClientLevel;getPrecipitationAt(Lnet/minecraft/core/BlockPos;)Lnet/minecraft/world/level/biome/Biome$Precipitation;"))
	private Biome.Precipitation outercraft$whatFallsPastAnEdge(ClientLevel level, BlockPos pos, Operation<Biome.Precipitation> original, @Share("there") LocalRef<BlockPos> there) {
		return original.call(level, there.get() == null ? pos : there.get());
	}

	@WrapOperation(method = "extractRenderState", at = @At(value = "INVOKE", target = "Lnet/minecraft/util/LightCoordsUtil;getLightCoords(Lnet/minecraft/world/level/BlockAndLightGetter;Lnet/minecraft/core/BlockPos;)I"))
	private int outercraft$lightPastAnEdge(BlockAndLightGetter level, BlockPos pos, Operation<Integer> original, @Share("there") LocalRef<BlockPos> there) {
		return original.call(level, there.get() == null ? pos : there.get().atY(pos.getY()));
	}
}
