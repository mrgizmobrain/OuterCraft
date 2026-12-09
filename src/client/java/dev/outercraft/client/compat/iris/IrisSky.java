package dev.outercraft.client.compat.iris;

import org.joml.Matrix4f;
import org.joml.Vector3d;
import org.joml.Vector3f;
import org.jspecify.annotations.Nullable;

import net.minecraft.client.Minecraft;
import net.minecraft.world.phys.Vec3;

import dev.outercraft.client.render.ClientSky;
import dev.outercraft.universe.Frame;
import dev.outercraft.universe.Spin;
import dev.outercraft.universe.Universe;
import dev.outercraft.universe.UniverseDimension;

/**
 * The real star for Iris's shader packs. A pack works out where the sun is from the time of day
 * alone, on the game's fixed arc from east to west over the top of the sky; in the universe the star
 * is where it really is from the camera's face (on a tilted path, low in the sky near the poles, and
 * along each face's own axes). Its light, shadows and the sun it draws are put there instead; the time
 * of day the pack also reads is already the camera's own (see {@code DayLayers}).
 */
public final class IrisSky {
	private IrisSky() {
	}

	/** For tests: whether a shader pack is drawing the world. */
	public static boolean shaderPackInUse() {
		return net.irisshaders.iris.api.v0.IrisApi.getInstance().isShaderPackInUse();
	}

	/** For tests: the sky's color as Iris gives it to the pack. */
	public static org.joml.Vector3d packSkyColor() {
		return dev.outercraft.client.mixin.iris.CommonUniformsAccessor.outercraft$skyColor();
	}

	/** The star's direction from the camera, in the camera's map axes, or null to leave the pack's own. */
	public static @Nullable Vector3f star() {
		return ClientSky.starDirection();
	}

	/** The body's turning axis in the camera's map axes, which the star's daily path goes round. */
	static Vector3f axis() {
		Minecraft minecraft = Minecraft.getInstance();
		Vec3 camera = minecraft.gameRenderer.mainCamera().position();
		Frame frame = minecraft.level != null && UniverseDimension.is(minecraft.level) ? Universe.layout().frameAt(camera.x, camera.z) : null;

		if (frame == null) {
			return new Vector3f(0, 0, 1);
		}

		Vector3d axis = frame.transform().directionToPlot(new Vector3d(Spin.AXIS), new Vector3d());
		return new Vector3f((float) axis.x, (float) axis.y, (float) axis.z);
	}

	/**
	 * The turn Iris's shadow camera is given: the star straight behind it (+z in its view, as for the
	 * game's sun at noon), its daily path round the body's axis keeping the shadow map steady.
	 */
	public static Matrix4f shadowTurn(Vector3f star) {
		Vector3f up = axis();

		if (Math.abs(up.dot(star)) > 0.999f) {
			up = Math.abs(star.y) < 0.9f ? new Vector3f(0, 1, 0) : new Vector3f(1, 0, 0);
		}

		return new Matrix4f().setLookAlong(-star.x, -star.y, -star.z, up.x, up.y, up.z);
	}

	/**
	 * How far OuterCraft draws the ground round the camera this frame, in blocks, for the pack's {@code far}
	 * (see {@code CameraUniformsMixin}); 0 outside the universe or with no far ground.
	 */
	public static int farGround() {
		Minecraft minecraft = Minecraft.getInstance();

		if (minecraft.level == null || !UniverseDimension.is(minecraft.level)) {
			return 0;
		}

		// (In a planet's space too: its ground is the far ground there, Phase 6m.)
		return (int) Math.min(dev.outercraft.client.render.DistantBodies.groundFar(), 65536);
	}
}
