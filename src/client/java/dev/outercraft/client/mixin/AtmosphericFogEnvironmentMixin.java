package dev.outercraft.client.mixin;

import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import org.joml.Vector3f;
import org.joml.Vector3fc;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;

import net.minecraft.client.renderer.fog.environment.AtmosphericFogEnvironment;

import dev.outercraft.client.render.ClientSky;

/** At sunrise and sunset the haze is tinted when looking towards the real star, not due east or west. */
@Mixin(AtmosphericFogEnvironment.class)
abstract class AtmosphericFogEnvironmentMixin {
	@WrapOperation(method = "getBaseColor", at = @At(value = "INVOKE", target = "Lorg/joml/Vector3fc;dot(FFF)F"))
	private float outercraft$lookingAtTheRealStar(Vector3fc forward, float x, float y, float z, Operation<Float> original) {
		Vector3f star = ClientSky.starDirection();

		if (star == null) {
			return original.call(forward, x, y, z);
		}

		double horizontal = Math.hypot(star.x, star.z);
		return horizontal < 1e-4 ? 0 : original.call(forward, (float) (star.x / horizontal), 0.0F, (float) (star.z / horizontal));
	}
}
