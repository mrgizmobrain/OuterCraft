package dev.outercraft.client.mixin;

import java.util.Deque;

import com.llamalad7.mixinextras.injector.ModifyExpressionValue;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import com.llamalad7.mixinextras.sugar.Local;
import org.joml.Vector3d;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.biome.Biome;
import net.minecraft.world.level.levelgen.Heightmap;
import net.minecraft.world.phys.Vec3;

import dev.outercraft.client.ClientSeams;
import dev.outercraft.client.handoff.LightCatchUp;
import dev.outercraft.client.round.RoundBeyond;
import dev.outercraft.client.round.RoundThings;
import dev.outercraft.environment.LocalWeather;
import dev.outercraft.nether.NetherLayers;
import dev.outercraft.universe.UniverseDimension;

/**
 * The client asks its own question about rain and snow (for drawing them, their splashes and their
 * sound), past the level's one that {@code LevelMixin} answers: it gets the same answer, so none falls
 * on desert worlds, whose storms are dust. And its light updates are worked through a few milliseconds a frame
 * (see {@link LightCatchUp}). On a planet drawn as a ball what the game makes round the player by the map they are in,
 * splashes, flames, smoke and drips, is made past its edges too (see {@link RoundBeyond}).
 */
@Mixin(ClientLevel.class)
abstract class ClientLevelMixin {
	@Shadow
	@Final
	private Deque<Runnable> lightUpdateQueue;

	/** In OuterCraft's worlds, never all the light updates at once (see LightCatchUp). */
	@Inject(method = "pollLightUpdates", at = @At("HEAD"), cancellable = true)
	private void outercraft$lightWithinABudget(CallbackInfo ci) {
		ClientLevel self = (ClientLevel) (Object) this;

		if (UniverseDimension.is(self) || NetherLayers.is(self)) {
			ci.cancel();
			LightCatchUp.poll(lightUpdateQueue);
		}
	}

	/** Splashes of rain past an edge of a planet drawn as a ball are made where they are seen (see WeatherEffectRendererMixin). */
	@WrapOperation(method = "tickWeatherEffects", at = @At(value = "INVOKE", ordinal = 0,
			target = "Lnet/minecraft/client/multiplayer/ClientLevel;getHeightmapPos(Lnet/minecraft/world/level/levelgen/Heightmap$Types;Lnet/minecraft/core/BlockPos;)Lnet/minecraft/core/BlockPos;"))
	private BlockPos outercraft$splashesPastAnEdge(ClientLevel self, Heightmap.Types type, BlockPos pos, Operation<BlockPos> original) {
		RoundBeyond beyond = RoundBeyond.here();
		BlockPos seen = beyond == null ? null : beyond.blockAt(pos);
		return original.call(self, type, seen == null ? pos : seen);
	}

	@Shadow
	public abstract void animateTick(int x, int y, int z);

	@Unique
	private boolean outercraft$pastAnEdge;

	/** Things flicker, smoke and drip within 32 blocks of the player, by the map they are in; on a planet drawn as a ball past its edges too. */
	@Inject(method = "animateTick", at = @At("TAIL"))
	private void outercraft$flickerPastAnEdge(int x, int y, int z, CallbackInfo ci) {
		RoundBeyond beyond = outercraft$pastAnEdge ? null : RoundBeyond.here();

		if (beyond == null) {
			return;
		}

		outercraft$pastAnEdge = true;

		try {
			for (BlockPos there : beyond.across(new BlockPos(x, y, z), 32)) {
				animateTick(there.getX(), there.getY(), there.getZ());
			}
		} finally {
			outercraft$pastAnEdge = false;
		}
	}

	/** By the maps all past an edge is too far off for a particle to be worth making. On a planet drawn as a ball it is as far off as it is seen. */
	@ModifyExpressionValue(method = "doAddParticle", at = @At(value = "INVOKE", target = "Lnet/minecraft/world/phys/Vec3;distanceToSqr(DDD)D"))
	private double outercraft$particlesPastAnEdge(double byTheMaps, @Local(argsOnly = true, ordinal = 0) double x, @Local(argsOnly = true, ordinal = 1) double y, @Local(argsOnly = true, ordinal = 2) double z) {
		Vector3d seen = byTheMaps > 1024 ? RoundThings.drawn(x, y, z) : null;
		return seen == null ? byTheMaps : seen.lengthSquared();
	}

	/** A sound that comes later the farther off it is (a firework's) comes from past an edge as soon as from anywhere as near. */
	@ModifyExpressionValue(method = "playSound", at = @At(value = "INVOKE", target = "Lnet/minecraft/world/phys/Vec3;distanceToSqr(DDD)D"))
	private double outercraft$soundsPastAnEdge(double byTheMaps, @Local(argsOnly = true, ordinal = 0) double x, @Local(argsOnly = true, ordinal = 1) double y, @Local(argsOnly = true, ordinal = 2) double z) {
		return byTheMaps > 100 ? ClientSeams.heardFrom(new Vec3(x, y, z)).distanceToSqr(Minecraft.getInstance().gameRenderer.mainCamera().position()) : byTheMaps;
	}

	/** A terraformed world's rain falls even where its ground's own climate has none. */
	@WrapOperation(method = "getPrecipitationAt", at = @At(value = "INVOKE",
			target = "Lnet/minecraft/world/level/biome/Biome;getPrecipitationAt(Lnet/minecraft/core/BlockPos;I)Lnet/minecraft/world/level/biome/Biome$Precipitation;"))
	private Biome.Precipitation outercraft$terraformedRain(Biome biome, BlockPos pos, int seaLevel, Operation<Biome.Precipitation> original) {
		Biome.Precipitation own = original.call(biome, pos, seaLevel);
		return UniverseDimension.is((ClientLevel) (Object) this) ? LocalWeather.precipitation(biome, pos, seaLevel, own) : own;
	}

	@Inject(method = "getPrecipitationAt", at = @At("HEAD"), cancellable = true)
	private void outercraft$noRainOrSnowWhereDry(BlockPos pos, CallbackInfoReturnable<Biome.Precipitation> cir) {
		if (UniverseDimension.is((ClientLevel) (Object) this) && !LocalWeather.precipitates(pos.getX() + 0.5, pos.getZ() + 0.5)) {
			cir.setReturnValue(Biome.Precipitation.NONE);
		}
	}
}
