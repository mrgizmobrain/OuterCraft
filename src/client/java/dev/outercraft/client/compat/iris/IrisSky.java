package dev.outercraft.client.compat.iris;

import org.joml.Matrix4d;
import org.joml.Matrix4f;
import org.joml.Vector3d;
import org.joml.Vector3f;
import org.jspecify.annotations.Nullable;

import org.joml.Vector4f;

import net.irisshaders.iris.api.v0.IrisApi;
import net.irisshaders.iris.uniforms.CapturedRenderingState;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.util.Mth;
import net.minecraft.world.attribute.EnvironmentAttributes;
import net.minecraft.client.Minecraft;
import net.minecraft.world.phys.Vec3;

import dev.outercraft.client.ClientSystem;
import dev.outercraft.client.mixin.iris.CommonUniformsAccessor;
import dev.outercraft.client.render.ClientSky;
import dev.outercraft.client.render.DistantBodies;
import dev.outercraft.client.render.EclipseLight;
import dev.outercraft.client.render.FarGroundRenderer;
import dev.outercraft.client.round.RoundView;
import dev.outercraft.environment.CloudLight;
import dev.outercraft.environment.DayLayers;
import dev.outercraft.environment.FaceBlend;
import dev.outercraft.math.CubeFace;
import dev.outercraft.physics.GravityField;
import dev.outercraft.round.RoundPicture;
import dev.outercraft.universe.BodySpec;
import dev.outercraft.universe.Frame;
import dev.outercraft.universe.SolarTime;
import dev.outercraft.universe.Spin;
import dev.outercraft.universe.Universe;
import dev.outercraft.universe.UniverseClock;
import dev.outercraft.universe.UniverseDimension;

/**
 * The real star for Iris's shader packs. A pack works out where the sun is from the time of day
 * alone, on the game's fixed arc from east to west over the top of the sky; in the universe the star
 * is where it really is from the camera's face (on a tilted path, low in the sky near the poles, and
 * along each face's own axes). Its light, shadows and the sun it draws are put there instead, and the time
 * of day the pack also reads is made the camera's own.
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

	private static boolean fromTheGround;

	/** Whether the sky's color is being asked for as it is from the ground ({@link #daySky}). */
	public static boolean asFromTheGround() {
		return fromTheGround;
	}

	/** The sky's color here as it is from the ground, not faded to black on the way to space (see {@code PackSourcePatches.DAY_SKY}). */
	public static Vector3d daySky() {
		fromTheGround = true;

		try {
			return CommonUniformsAccessor.outercraft$skyColor();
		} finally {
			fromTheGround = false;
		}
	}

	/** The star's direction from the camera, in the camera's map axes, or null to leave the pack's own. */
	public static @Nullable Vector3f star() {
		return ClientSky.starDirection();
	}

	/**
	 * Which way is up at the camera, in its map axes, for packs that tell day from night by how high the sun stands against
	 * up (see {@code PackSourcePatches}): up in the world as the pack is given it (see {@link PackAxes}: a face's own up on
	 * its ground, high toward the star in space). (In a body's space it was away from the body until 2026-12-23: from over
	 * its night side such a pack lit all of it as by night, its sunlit faces too.)
	 */
	public static Vector3f up() {
		Minecraft minecraft = Minecraft.getInstance();
		Vec3 camera = minecraft.gameRenderer.mainCamera().position();
		Frame frame = minecraft.level != null && UniverseDimension.is(minecraft.level) ? ClientSystem.current().frameAt(camera.x, camera.y, camera.z) : null;
		Vector3d up = PackAxes.up();

		// On a face near an edge, between its up and the next face's, by how much of each face's daylight is there (see
		// FaceBlend): such a pack's day and night (its light, sky and fog) fade over the band round an edge, as without a
		// pack, where they turned at once as the camera crossed (2026-12-20). The less the nearer space is, where up is the
		// same over all of them. (On a planet drawn as a ball the sky is turned instead, and up is up.)
		if (RoundView.now() == null && frame != null && frame.isFace() && frame.body().hasSurface() && FaceBlend.at(camera.x, camera.y, camera.z, upBlend) != null && upBlend.count > 1) {
			Vector3d sum = new Vector3d();

			for (int i = 0; i < upBlend.count; i++) {
				CubeFace face = upBlend.faces[i];
				sum.add(face.normalX() * upBlend.shares[i], face.normalY() * upBlend.shares[i], face.normalZ() * upBlend.shares[i]);
			}

			frame.transform().directionToPlot(sum, sum);
			up.fma(1 - GravityField.blend(frame.body(), upBlend.place.x, upBlend.place.y, upBlend.place.z), sum.sub(0, 1, 0));
		}

		return up.lengthSquared() > 1e-9 ? new Vector3f((float) up.x, (float) up.y, (float) up.z).normalize() : new Vector3f(0, 1, 0);
	}

	private static final FaceBlend.Weights upBlend = new FaceBlend.Weights();

	/**
	 * The angle packs are given for the sun ({@code sunAngle}) or the moon, in degrees from sunrise, by the time of day at the camera
	 * (see {@link #localTime}); -1 to leave Iris's own. (That is by the camera's own face's time, so it jumped as the camera crossed
	 * an edge: Complementary 5.10, which tells the hour from it, went from a blue evening to a red sunset at once, seen on 2026-12-23.)
	 */
	public static float angle(boolean sun) {
		int time = localTime();
		ClientLevel level = Minecraft.getInstance().level;

		if (time < 0 || level == null) {
			return -1;
		}

		Vec3 camera = Minecraft.getInstance().gameRenderer.mainCamera().position();
		return Mth.positiveModulo(90 + DayLayers.atTime(time, () -> level.environmentAttributes().getValue(sun ? EnvironmentAttributes.SUN_ANGLE : EnvironmentAttributes.MOON_ANGLE, camera)), 360);
	}

	/** The time of day at the camera (in the game's ticks, 0 to 23999): between both faces' near an edge, noon in space; -1 to leave the game's own clock. */
	public static int localTime() {
		Minecraft minecraft = Minecraft.getInstance();
		ClientLevel level = minecraft.level;

		if (level == null || !UniverseDimension.is(level)) {
			return -1;
		}

		Vec3 camera = minecraft.gameRenderer.mainCamera().position();
		Universe universe = ClientSystem.current();
		Frame frame = universe.frameAt(camera.x, camera.y, camera.z);

		if (frame == null || !frame.isFace() || !frame.body().hasSurface() || FaceBlend.at(camera.x, camera.y, camera.z, upBlend) == null) {
			return SolarTime.NOON;
		}

		double looks = DayLayers.pictured.applyAsDouble(camera);

		if (!Double.isNaN(looks)) {
			return (int) looks % SolarTime.DAY;
		}

		Vector3d sun = SolarTime.sunInBody(universe, frame.body(), UniverseClock.time(level), new Vector3d()), up = new Vector3d(), place = upBlend.place;

		for (int i = 0; i < upBlend.count; i++) {
			up.fma(upBlend.shares[i], SolarTime.up(frame.body(), upBlend.faces[i], place.x, place.y, place.z, sun, new Vector3d()));
		}

		return (int) SolarTime.dayTicks(up, sun) % SolarTime.DAY;
	}

	// ---- Light over an edge, for packs (see PackSourcePatches.LIGHT_FUNCTIONS) ----

	private static final Matrix4f viewToBody = new Matrix4f();
	private static final Vector3f dayPlus = new Vector3f(), dayMinus = new Vector3f();
	private static final Vector4f ballSun = new Vector4f();
	private static float dayHere, dayReach;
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

	/** How far from the body's middle its faces' daylight goes: what is farther (a station over its night side) is in space's own light. */
	public static float dayReach() {
		edgeLight();
		return dayReach;
	}

	/** For planets drawn as balls: which way the star is, in the planet's axes, as long as there is of the ball, and how far up it is lit as from (1 to 2); zero for cubes. */
	public static Vector4f ballSun() {
		edgeLight();
		return new Vector4f(ballSun);
	}

	private static void edgeLight() {
		long now = System.nanoTime();

		if (edgeLightAt != 0 && now - edgeLightAt < EDGE_LIGHT_KEPT_NANOS) {
			return;
		}

		edgeLightAt = now;
		dayHere = 0;
		ballSun.zero();
		Minecraft minecraft = Minecraft.getInstance();
		ClientLevel level = minecraft.level;

		if (level == null || !UniverseDimension.is(level)) {
			return;
		}

		Vec3 camera = minecraft.gameRenderer.mainCamera().position();
		Universe universe = ClientSystem.current();
		Frame frame = universe.frameAt(camera.x, camera.y, camera.z);

		if (frame == null || !frame.body().hasSurface() || frame.isFace() && FaceBlend.at(camera.x, camera.y, camera.z, blend) == null) {
			return;
		}

		BodySpec body = frame.body();
		RoundView round = RoundView.now();

		if (round != null && round.body() == body) {
			lightOnABall(round, frame.isFace() ? Math.max(level.environmentAttributes().getValue(EnvironmentAttributes.SKY_LIGHT_FACTOR, camera), 1e-3f) : 1);
			return;
		}

		double t = UniverseClock.time(level) + minecraft.getDeltaTracker().getGameTimeDeltaPartialTick(true);
		// The camera from the body's middle, and the body's axes in the camera's map, which in its space turn as the body does.
		Vector3d origin = body.spin().toBody(frame.plotToSpace(new Vector3d(camera.x, camera.y, camera.z), t, new Vector3d()), t, new Vector3d());
		Matrix4f mapToBody = new Matrix4f();
		Vector3d axis = new Vector3d();

		// Its rows are the body's axes in the map: a vertex from the camera, turned into the body's axes, from the body's middle.
		for (int i = 0; i < 3; i++) {
			frame.directionFromSpace(body.spin().toSpace(axis.set(i == 0 ? 1 : 0, i == 1 ? 1 : 0, i == 2 ? 1 : 0), t, axis), t, axis);
			mapToBody.setRow(i, new Vector4f((float) axis.x, (float) axis.y, (float) axis.z, (float) origin.get(i)));
		}

		mapToBody.setRow(3, new Vector4f(0, 0, 0, 1));
		viewToBody.set(mapToBody).mul(new Matrix4f(CapturedRenderingState.INSTANCE.getGbufferModelView()).invert());
		dayReach = (float) body.ceilingRadius();
		Vector3d sun = SolarTime.sunInBody(universe, body, t, new Vector3d());
		// High over it, the camera's daylight turns to space's noon, and the ground's to how it looks from there.
		double toSpace = frame.isFace() ? GravityField.blend(body, blend.place.x, blend.place.y, blend.place.z) : 1;
		Vector3d onGround = new Vector3d(blend.place).mul(Math.min(1, body.halfWidth() / Math.max(CubeFace.height(blend.place.x, blend.place.y, blend.place.z), 1)));

		for (CubeFace face : CubeFace.ALL) {
			float day = dayFromSpace(face.normalX() * sun.x + face.normalY() * sun.y + face.normalZ() * sun.z);

			if (frame.isFace()) {
				FaceBlend.forcing(FaceBlend.only(body, face, onGround, alone));

				try {
					day = (float) Mth.lerp(toSpace, level.environmentAttributes().getValue(EnvironmentAttributes.SKY_LIGHT_FACTOR, camera), day);
				} finally {
					FaceBlend.stopForcing();
				}
			}

			(face.sign() > 0 ? dayPlus : dayMinus).setComponent(face.axis(), day);
		}

		dayHere = frame.isFace() ? Math.max(level.environmentAttributes().getValue(EnvironmentAttributes.SKY_LIGHT_FACTOR, camera), 1e-3f) : 1;
	}

	/** The same on a planet drawn as a ball: by the places on that, in its own size, and by how high the star stands over each. */
	private static void lightOnABall(RoundView round, float here) {
		RoundPicture picture = round.picture();
		double ball = picture.amount();
		Matrix4d toBall = new Matrix4d().translation(round.skyEye()).mul(new Matrix4d(round.mapToBall())).scale(Mth.lerp(ball, 1, picture.size()));
		viewToBody.set(toBall).mul(new Matrix4f(CapturedRenderingState.INSTANCE.getGbufferModelView()).invert());
		dayReach = (float) RoundView.radius(picture.shape(), round.body().ceilingRadius() - round.body().halfWidth());
		dayHere = here;

		// (At the star itself there is none.)
		if (round.sun().lengthSquared() > 0) {
			Vector3d sun = new Vector3d(round.sun()).normalize(ball);
			ballSun.set((float) sun.x, (float) sun.y, (float) sun.z, (float) (1 + round.fromAfar()));
		}
	}

	/**
	 * How strong the daylight is on a face seen from space, by how high the star stands over it (1 straight up, 0 at its horizon): full by
	 * day, next to none by night. A pack dims its sunlight on a face by how low the star stands itself: when this was as OuterCraft's own far
	 * ground is lit, which has to do that, planets' day sides grew half as bright on the way up (seen on 2026-12-23).
	 */
	static float dayFromSpace(double height) {
		double t = Math.clamp((height + 0.1) / 0.5, 0, 1);
		return (float) (0.01 + 0.99 * t * t * (3 - 2 * t));
	}

	/** Which way the star is for the clouds of the body underfoot, in its axes, and how near an edge up starts to turn (0 for none; see {@link CloudLight}). */
	public static Vector4f cloudSun() {
		CloudLight light = DistantBodies.cloudLight();
		return light == CloudLight.EVEN ? new Vector4f() : new Vector4f((float) light.sun().x(), (float) light.sun().y(), (float) light.sun().z(), (float) light.reach());
	}

	/** How bright those clouds are against the ones at the camera: by night, and how much more by day and facing the star. */
	public static Vector3f cloudLight() {
		CloudLight light = DistantBodies.cloudLight();
		return new Vector3f((float) light.steady(), (float) light.dawn(), (float) light.facing());
	}

	/**
	 * How far toward space's black the pack's sky is to be at the camera: 0 on the ground, 1 above the air, and as dark as an eclipse makes the
	 * day (or the pack's own sun showed through clouds in the middle of a total one); 0 outside the universe.
	 */
	public static float spaceness() {
		Minecraft minecraft = Minecraft.getInstance();
		return minecraft.level == null ? 0 : Math.max(EclipseLight.dark(), DistantBodies.spaceness(minecraft.level, minecraft.gameRenderer.mainCamera()));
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
		RoundView round = RoundView.now();

		if (round != null) {
			// (As the star is: see ClientSky.starDirection.)
			round.skyTurn().transform(axis);
		}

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
