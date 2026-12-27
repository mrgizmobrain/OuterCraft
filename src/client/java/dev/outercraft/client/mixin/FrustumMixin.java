package dev.outercraft.client.mixin;

import org.joml.FrustumIntersection;
import org.joml.Matrix4f;
import org.jspecify.annotations.Nullable;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

import net.minecraft.client.renderer.culling.Frustum;

import dev.outercraft.client.round.RoundBounds;
import dev.outercraft.client.round.RoundSight;
import dev.outercraft.client.round.RoundView;
import dev.outercraft.client.round.SeesRound;

/** Whether something is in the camera's view goes by where it is drawn, while the planet it is on is drawn as a ball (see {@link SeesRound}). */
@Mixin(Frustum.class)
abstract class FrustumMixin implements SeesRound {
	@Shadow
	@Final
	private Matrix4f matrix;

	@Unique
	private @Nullable RoundSight outercraft$sight;

	@Override
	public void outercraft$drawnBy(@Nullable RoundView view) {
		outercraft$sight = view == null || view.frame().isPlot() ? null : view.sight(matrix);
	}

	@Override
	public @Nullable RoundSight outercraft$sight() {
		return outercraft$sight;
	}

	@Inject(method = "set", at = @At("TAIL"))
	private void outercraft$setSight(Frustum other, CallbackInfo ci) {
		outercraft$sight = ((SeesRound) other).outercraft$sight();
	}

	@Inject(method = "cubeInFrustum(DDDDDD)I", at = @At("HEAD"), cancellable = true)
	private void outercraft$onTheBall(double minX, double minY, double minZ, double maxX, double maxY, double maxZ, CallbackInfoReturnable<Integer> cir) {
		if (outercraft$sight != null) {
			cir.setReturnValue(switch (outercraft$sight.seenOf(minX, minY, minZ, maxX, maxY, maxZ)) {
				case RoundBounds.Test.NONE -> FrustumIntersection.PLANE_NX;
				case RoundBounds.Test.ALL -> FrustumIntersection.INSIDE;
				default -> FrustumIntersection.INTERSECT;
			});
		}
	}

	@Inject(method = "pointInFrustum", at = @At("HEAD"), cancellable = true)
	private void outercraft$pointOnTheBall(double x, double y, double z, CallbackInfoReturnable<Boolean> cir) {
		if (outercraft$sight != null) {
			cir.setReturnValue(outercraft$sight.seesPlace(x, y, z, 3));
		}
	}
}
