package dev.outercraft.client.compat.iris;

import org.joml.Matrix4f;
import org.joml.Vector3d;
import org.joml.Vector3f;
import org.jspecify.annotations.Nullable;

import net.irisshaders.iris.api.v0.IrisApi;
import net.minecraft.client.Minecraft;
import net.minecraft.world.phys.Vec3;

import dev.outercraft.client.ClientSystem;
import dev.outercraft.client.mixin.iris.CommonUniformsAccessor;
import dev.outercraft.client.render.ClientSky;
import dev.outercraft.client.render.DistantBodies;
import dev.outercraft.client.render.FarGroundRenderer;
import dev.outercraft.universe.Frame;
import dev.outercraft.universe.Spin;
import dev.outercraft.universe.UniverseClock;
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
		return IrisApi.getInstance().isShaderPackInUse();
	}

	/** For tests: the sky's color as Iris gives it to the pack. */
	public static Vector3d packSkyColor() {
		return CommonUniformsAccessor.outercraft$skyColor();
	}

	/** The star's direction from the camera, in the camera's map axes, or null to leave the pack's own. */
	public static @Nullable Vector3f star() {
		return ClientSky.starDirection();
	}

	/**
	 * Which way is up at the camera, in its map axes, for packs that tell day from night by how high the sun
	 * stands against up (see {@code PackSourcePatches}): on a face the map's own up; in a body's space, away
	 * from the body (whose map's up is no one's).
	 */
	public static Vector3f up() {
		Minecraft minecraft = Minecraft.getInstance();
		Vec3 camera = minecraft.gameRenderer.mainCamera().position();
		Frame frame = minecraft.level != null && UniverseDimension.is(minecraft.level) ? ClientSystem.current().frameAt(camera.x, camera.y, camera.z) : null;

		if (frame == null || !frame.isSpace() || frame.body().isStar()) {
			return new Vector3f(0, 1, 0);
		}

		double t = UniverseClock.time(minecraft.level) + minecraft.getDeltaTracker().getGameTimeDeltaPartialTick(true);
		Vector3d away = frame.plotToSpace(new Vector3d(camera.x, camera.y, camera.z), t, new Vector3d());

		if (away.lengthSquared() < 1e-6) {
			return new Vector3f(0, 1, 0);
		}

		frame.directionFromSpace(away.normalize(), t, away);
		return new Vector3f((float) away.x, (float) away.y, (float) away.z).normalize();
	}

	/** How far toward space's black the sky is at the camera (0 on the ground, 1 above the air; 0 outside the universe). */
	public static float spaceness() {
		Minecraft minecraft = Minecraft.getInstance();
		return minecraft.level == null ? 0 : DistantBodies.spaceness(minecraft.level, minecraft.gameRenderer.mainCamera());
	}

	/** The body's turning axis in the camera's map axes, which the star's daily path goes round. */
	static Vector3f axis() {
		Minecraft minecraft = Minecraft.getInstance();
		Vec3 camera = minecraft.gameRenderer.mainCamera().position();
		Frame frame = minecraft.level != null && UniverseDimension.is(minecraft.level) ? ClientSystem.current().frameAt(camera.x, camera.y, camera.z) : null;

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
		return (int) Math.min(FarGroundRenderer.groundFar(), 65536);
	}
}
