package dev.outercraft.client.mixin.iris;

import org.joml.Vector3d;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

import net.irisshaders.iris.uniforms.CommonUniforms;
import net.minecraft.client.Minecraft;
import net.minecraft.world.attribute.EnvironmentAttributes;

import dev.outercraft.client.compat.iris.IrisSky;
import dev.outercraft.client.render.DistantBodies;
import dev.outercraft.client.render.EclipseLight;

/**
 * The sky's color a pack is given fades to black on the way out to space, on moons and in thin air,
 * as OuterCraft's own sky does (see {@link DistantBodies#spaceness}); packs color their skies from it. In an eclipse it
 * is the open day's still (see {@link EclipseLight}).
 */
@Mixin(value = CommonUniforms.class, remap = false)
abstract class CommonUniformsMixin {
	@Inject(method = "getSkyColor", at = @At("RETURN"), cancellable = true)
	private static void outercraft$blackInSpace(CallbackInfoReturnable<Vector3d> cir) {
		Minecraft minecraft = Minecraft.getInstance();

		if (minecraft.level == null) {
			return;
		}

		cir.setReturnValue(new Vector3d(cir.getReturnValue()).add(new Vector3d(EclipseLight.taken(EnvironmentAttributes.SKY_COLOR))));

		if (IrisSky.asFromTheGround()) {
			return;
		}

		float s = DistantBodies.spaceness(minecraft.level, minecraft.gameRenderer.mainCamera());

		if (s > 0) {
			cir.setReturnValue(new Vector3d(cir.getReturnValue()).mul(1 - s));
		}
	}

	/** No rain for the pack out in space or in thin air, where there is none. */
	@Inject(method = "getRainStrength", at = @At("RETURN"), cancellable = true)
	private static void outercraft$noRainInSpace(CallbackInfoReturnable<Float> cir) {
		Minecraft minecraft = Minecraft.getInstance();

		if (minecraft.level != null && cir.getReturnValueF() > 0) {
			float s = DistantBodies.spaceness(minecraft.level, minecraft.gameRenderer.mainCamera());

			if (s > 0) {
				cir.setReturnValue(cir.getReturnValueF() * (1 - s));
			}
		}
	}
}
