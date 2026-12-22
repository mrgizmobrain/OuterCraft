package dev.outercraft.client.compat.iris;

import org.joml.Matrix4f;
import org.joml.Vector3d;
import org.joml.Vector3f;
import org.jspecify.annotations.Nullable;

import org.joml.Vector4f;

import net.irisshaders.iris.api.v0.IrisApi;
import net.irisshaders.iris.uniforms.CapturedRenderingState;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.world.attribute.EnvironmentAttributes;
import net.minecraft.client.Minecraft;
import net.minecraft.world.phys.Vec3;

import dev.outercraft.client.ClientSystem;
import dev.outercraft.client.mixin.iris.CommonUniformsAccessor;
import dev.outercraft.client.render.ClientSky;
import dev.outercraft.client.render.DistantBodies;
import dev.outercraft.client.render.FarGroundRenderer;
import dev.outercraft.environment.FaceBlend;
import dev.outercraft.math.CubeFace;
import dev.outercraft.math.FaceTransform;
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

		// On a face near an edge, between its up and the next face's, by how much of each face's daylight is there (see
		// FaceBlend): such a pack's day and night (its light, sky and fog) fade over the band round an edge, as without a
		// pack, where they turned at once as the camera crossed (2026-12-20).
		if (frame != null && frame.isFace() && frame.plot() == null && frame.body().hasSurface() && FaceBlend.at(camera.x, camera.y, camera.z, upBlend) != null
				&& upBlend.count > 1) {
			Vector3d sum = new Vector3d();

			for (int i = 0; i < upBlend.count; i++) {
				CubeFace face = upBlend.faces[i];
				sum.add(face.normalX() * upBlend.shares[i], face.normalY() * upBlend.shares[i], face.normalZ() * upBlend.shares[i]);
			}

			frame.transform().directionToPlot(sum, sum);

			if (sum.lengthSquared() > 1e-9) {
				return new Vector3f((float) sum.x, (float) sum.y, (float) sum.z).normalize();
			}
		}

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

	private static final FaceBlend.Weights upBlend = new FaceBlend.Weights();

	// ---- Light over an edge, for packs (see PackSourcePatches.LIGHT_FUNCTIONS) ----

	private static final Matrix4f viewToBody = new Matrix4f();
	private static final Vector3f dayPlus = new Vector3f(), dayMinus = new Vector3f();
	private static float dayHere;
	/** When the light patch's numbers were last worked out (System.nanoTime), or 0 if never. */
	private static long edgeLightAt;
	private static final FaceBlend.Weights blend = new FaceBlend.Weights(), alone = new FaceBlend.Weights();
	/** How long the light patch's numbers are kept before they are worked out again: within a frame, which asks for them from every program. */
	private static final long EDGE_LIGHT_KEPT_NANOS = 1_000_000L;

	/** From the pack's view space to the axes of the body under the camera, from its middle. */
	public static Matrix4f viewToBody() {
		edgeLight();
		return new Matrix4f(viewToBody);
	}

	/** The strength of each face's daylight alone (the game's sky light factor), for the faces facing along +x, +y and +z. */
	public static Vector3f dayPlus() {
		edgeLight();
		return new Vector3f(dayPlus);
	}

	/** Likewise, for the faces facing along -x, -y and -z. */
	public static Vector3f dayMinus() {
		edgeLight();
		return new Vector3f(dayMinus);
	}

	/** The strength of the daylight at the camera (as the pack lights everything); 0 where light levels are left as they are. */
	public static float dayHere() {
		edgeLight();
		return dayHere;
	}

	private static void edgeLight() {
		long now = System.nanoTime();

		if (edgeLightAt != 0 && now - edgeLightAt < EDGE_LIGHT_KEPT_NANOS) {
			return;
		}

		edgeLightAt = now;
		dayHere = 0;
		Minecraft minecraft = Minecraft.getInstance();
		ClientLevel level = minecraft.level;

		if (level == null || !UniverseDimension.is(level)) {
			return;
		}

		Vec3 camera = minecraft.gameRenderer.mainCamera().position();
		Frame frame = ClientSystem.current().frameAt(camera.x, camera.y, camera.z);

		if (frame == null || !frame.isFace() || frame.plot() != null || !frame.body().hasSurface() || FaceBlend.at(camera.x, camera.y, camera.z, blend) == null) {
			return;
		}

		FaceTransform transform = frame.transform();
		Vector3d origin = transform.plotToBody(new Vector3d(camera.x, camera.y, camera.z), new Vector3d());
		Matrix4f mapToBody = new Matrix4f();
		Vector3d axis = new Vector3d();

		// Its rows are the body's axes in the map: a vertex from the camera, turned into the body's axes, from the body's middle.
		for (int i = 0; i < 3; i++) {
			transform.directionToPlot(axis.set(i == 0 ? 1 : 0, i == 1 ? 1 : 0, i == 2 ? 1 : 0), axis);
			mapToBody.setRow(i, new Vector4f((float) axis.x, (float) axis.y, (float) axis.z, (float) origin.get(i)));
		}

		mapToBody.setRow(3, new Vector4f(0, 0, 0, 1));
		viewToBody.set(mapToBody).mul(new Matrix4f(CapturedRenderingState.INSTANCE.getGbufferModelView()).invert());

		for (CubeFace face : CubeFace.ALL) {
			FaceBlend.forcing(FaceBlend.only(frame.body(), face, blend.place, alone));

			try {
				(face.sign() > 0 ? dayPlus : dayMinus).setComponent(face.axis(), level.environmentAttributes().getValue(EnvironmentAttributes.SKY_LIGHT_FACTOR, camera));
			} finally {
				FaceBlend.stopForcing();
			}
		}

		dayHere = Math.max(level.environmentAttributes().getValue(EnvironmentAttributes.SKY_LIGHT_FACTOR, camera), 1e-3f);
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
