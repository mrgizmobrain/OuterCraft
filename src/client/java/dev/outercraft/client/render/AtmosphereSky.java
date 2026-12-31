package dev.outercraft.client.render;

import java.util.Optional;
import java.util.OptionalDouble;

import org.joml.Matrix3d;
import org.joml.Matrix4f;
import org.joml.Vector3d;
import org.joml.Vector3f;
import org.joml.Vector4f;
import org.jspecify.annotations.Nullable;

import com.mojang.blaze3d.buffers.Std140Builder;
import com.mojang.blaze3d.pipeline.RenderTarget;
import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.blaze3d.vertex.BufferBuilder;
import com.mojang.blaze3d.vertex.ByteBufferBuilder;
import com.mojang.blaze3d.vertex.DefaultVertexFormat;
import com.mojang.blaze3d.vertex.MeshData;
import com.mojang.renderpearl.api.buffers.GpuBuffer;
import com.mojang.renderpearl.api.buffers.GpuBufferSlice;
import com.mojang.renderpearl.api.commands.RenderPass;
import com.mojang.renderpearl.api.pipeline.BindGroupLayout;
import com.mojang.renderpearl.api.pipeline.ColorTargetState;
import com.mojang.renderpearl.api.pipeline.PrimitiveTopology;
import com.mojang.renderpearl.api.pipeline.RenderPipeline;
import com.mojang.renderpearl.api.pipeline.UniformType;

import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.renderer.MappableRingBuffer;
import net.minecraft.client.renderer.RenderPipelines;
import net.minecraft.client.renderer.state.level.CameraRenderState;
import net.minecraft.util.Mth;
import net.minecraft.world.attribute.EnvironmentAttributeSystem;
import net.minecraft.world.attribute.EnvironmentAttributes;
import net.minecraft.world.attribute.SpatialAttributeInterpolator;
import net.minecraft.world.phys.Vec3;

import dev.outercraft.OuterCraft;
import dev.outercraft.client.ClientSystem;
import dev.outercraft.client.mixin.AttributeProbeAccessor;
import dev.outercraft.client.round.RoundView;
import dev.outercraft.compat.shaderpacks.PackSourcePatches;
import dev.outercraft.environment.CloudShell;
import dev.outercraft.environment.DayLayers;
import dev.outercraft.environment.LocalAir;
import dev.outercraft.round.RoundShape;
import dev.outercraft.universe.BodySpec;
import dev.outercraft.universe.Frame;
import dev.outercraft.universe.Interstellar;
import dev.outercraft.universe.PlanetTraits;
import dev.outercraft.universe.SolarTime;
import dev.outercraft.universe.Spin;
import dev.outercraft.universe.UniverseClock;
import dev.outercraft.universe.UniverseDimension;
import dev.outercraft.worldgen.GiantClouds;

/**
 * The sky in the universe, by how much air each line of sight passes through (Phase 6m; see
 * {@code atmosphere.glsl}). The air of the body the camera is at hugs its cube, thinning with height
 * above it up to a top a little above its clouds, so going up the sky darkens toward space's black and the
 * stars come out gradually, carrying on into the body's space without a jump where its faces' maps end; and
 * past an edge the sky below the camera's horizon is as thick as the air there makes it, with no line at the
 * horizon (asked for on 2026-12-08). Each bit of air is lit as the time of day is where it is (the game's
 * own colors through the day, read here for the camera's place), so that from space the air is lit on the
 * star's side only, dark in the body's shadow (asked for the same day). Without a shader pack it is the whole sky (in place of the game's
 * own); with one, it is laid over the pack's sky as the air thins and below the horizon (see
 * {@link SpaceBackdrop}). The air of the other planets near enough to see it is drawn with them (see {@link FarAir}).
 */
public final class AtmosphereSky {
	private AtmosphereSky() {
	}

	/** How fast the sky brightens with the air along a line of sight, in scale heights (the ground's sky straight up is all but full). */
	public static final double BRIGHTENING = 6;

	/** How high a body's air reaches, in how many times its clouds' height (asked for on 2026-12-08: "it should just be contained to the clouds"). */
	private static final double OVER_CLOUDS = 2;
	/** How many times through the day the sky's colors are read at (see {@code atmosphere.glsl}'s DAY_STEPS). */
	private static final int DAY_STEPS = 32;

	/** The sky's settings, and the galaxy's stars and Milky Way ({@link GalaxySky}). */
	static final BindGroupLayout INFO = BindGroupLayout.builder()
			.withUniform("AtmosphereInfo", UniformType.UNIFORM_BUFFER)
			.withUniform("StarCells", UniformType.COMBINED_IMAGE_SAMPLER)
			.withUniform("MilkyWay", UniformType.COMBINED_IMAGE_SAMPLER)
			.build();
	static final int SIZE = 3 * 64 + 9 * 16 + 3 * DAY_STEPS * 16 + (GalaxySky.NEAR + GalaxySky.NEAR / 4) * 16;

	private static final RenderPipeline SKY = RenderPipelines.register(RenderPipeline.builder()
			.withBindGroupLayout(INFO)
			.withLocation(OuterCraft.id("pipeline/atmosphere"))
			.withVertexShader(OuterCraft.id("core/atmosphere"))
			.withFragmentShader(OuterCraft.id("core/atmosphere"))
			.withColorTargetState(ColorTargetState.DEFAULT)
			.withVertexBinding(0, DefaultVertexFormat.POSITION_TEX)
			.withPrimitiveTopology(PrimitiveTopology.QUADS)
			.withCull(false)
			.build());

	/** The camera as the game draws this frame with (set as it starts). */
	public static volatile @Nullable CameraRenderState camera;

	/** The sky's colors this frame before the air's thinning (which is worked out per line of sight): overhead, the horizon's, the sunrise glow, and the night's stars. */
	private static final Vector3f ZENITH = new Vector3f(), HORIZON = new Vector3f();
	private static final Vector4f GLOW = new Vector4f();
	private static float starBrightness;

	/**
	 * The game's own sky through the day where the camera is, read once a tick: at each of the day's steps the
	 * sky's color and the stars' brightness, the horizon's color, and the sunrise glow (four floats each); and
	 * as they are now, what the colors this frame (which shader packs, dust storms and the like may have
	 * changed) are measured against.
	 */
	private static final float[] DAY = new float[3 * 4 * DAY_STEPS];
	/** The same, as the colors of this frame are. */
	private static final float[] FRAME_DAY = new float[DAY.length];
	/** The same under a clear sky, whatever the place ({@link #clearDay}), and the world it was read in. */
	private static final float[] CLEAR_DAY = new float[DAY.length];
	private static @Nullable ClientLevel clearDayOf;
	private static final Vector3f SKY_NOW = new Vector3f(), HORIZON_NOW = new Vector3f();
	private static float starsNow, glowNow;
	private static long dayReadAt = Long.MIN_VALUE;

	private static @Nullable MappableRingBuffer info;
	private static @Nullable GpuBuffer screen;

	/** For tests: whether the sky was drawn this way in the last frame. */
	public static volatile boolean drawnLastFrame;

	/** The sky's color overhead, the sunrise glow and how bright the night's stars are, as the game has them here, before the thinning of the air. */
	public static void sky(org.joml.@Nullable Vector3fc sky, org.joml.@Nullable Vector4fc glow, float stars) {
		if (sky == null) {
			ZENITH.zero();
		} else {
			ZENITH.set(sky);
		}

		if (glow == null) {
			GLOW.zero();
		} else {
			GLOW.set(glow);
		}

		starBrightness = stars;
	}

	/** The horizon's color (the fog's) before the thinning of the air. */
	public static void horizon(float r, float g, float b) {
		HORIZON.set(r, g, b);
	}

	/** How high a body's air reaches above its cube, in blocks; 0 for none. */
	public static double airTop(BodySpec body) {
		CloudShell clouds = body.isStar() ? null : CloudShell.of(body);

		if (clouds == null) {
			return 0;
		}

		// A gas giant is all air: its drawn clouds lie just over the deck underfoot, its air reaches halfway to its ceiling.
		if (PlanetTraits.is(body, PlanetTraits::giant)) {
			return Math.max(OVER_CLOUDS * clouds.height(), 0.5 * (body.ceilingRadius() - body.halfWidth()));
		}

		return OVER_CLOUDS * clouds.height();
	}

	/** How high a point (in the body's axes, from its center) is above the body's cube: its distance to it, 0 inside. */
	public static double heightAbove(BodySpec body, Vector3d p) {
		int r = body.halfWidth();
		double x = Math.max(Math.abs(p.x) - r, 0), y = Math.max(Math.abs(p.y) - r, 0), z = Math.max(Math.abs(p.z) - r, 0);
		return Math.sqrt(x * x + y * y + z * z);
	}

	/**
	 * How far toward space's black the sky straight up is (0 to 1), at a point in the body's axes: the air
	 * above it thinning with height to none at its top (as the sky shader has it, over a level face: the air
	 * above, in units of the ground's), and thin air's sky dark even at the ground ({@code thin}).
	 */
	public static double spaceness(BodySpec body, Vector3d p, double thin) {
		double top = airTop(body);

		if (top <= 0) {
			return 1;
		}

		// On a gas giant the ground is its deck of cloud, standing up to its top over the cube.
		RoundView round = RoundView.sky();
		double height = round != null && round.body() == body && p.distanceSquared(round.eye()) < 1 ? round.height() : heightAbove(body, p);

		if (PlanetTraits.is(body, PlanetTraits::giant)) {
			height = Math.max(0, height - GiantClouds.TOP);
		}

		double left = Math.clamp(1 - height / top, 0, 1);
		return 1 - (1 - thin) * (1 - Math.exp(-BRIGHTENING * left * left * left));
	}

	/** The camera's place in its body's axes, from the body's center, and the body; null outside the universe. */
	static @Nullable Frame cameraFrame(Vec3 at) {
		Minecraft minecraft = Minecraft.getInstance();

		if (minecraft.level == null || !UniverseDimension.is(minecraft.level)) {
			return null;
		}

		return ClientSystem.current().frameAt(at.x, at.y, at.z);
	}

	/** Out between the stars, where the sky is seen from, as if from far off a body too small to matter: nothing but the galaxy. */
	private static final double FAR_FROM_ANY = 1e6;

	/** Draws the whole sky into {@code target} (without a shader pack, at the end of the game's own sky, before the bodies). */
	static void drawSky(RenderTarget target) {
		drawnLastFrame = false;
		CameraRenderState state = camera;

		if (state == null || target.getColorTextureView() == null) {
			return;
		}

		GpuBuffer buffer = write(state, 0, false);

		if (buffer == null) {
			return;
		}

		RenderSystem.AutoStorageIndexBuffer quadIndices = RenderSystem.getSequentialBuffer(PrimitiveTopology.QUADS);

		try (RenderPass pass = RenderSystem.getDevice().createCommandEncoder()
				.createRenderPass(() -> "OuterCraft sky", target.getColorTextureView(), Optional.empty(), null, OptionalDouble.empty())) {
			pass.setPipeline(RenderSystem.getCompiledPipeline(SKY));
			pass.setVertexBuffer(0, screen().slice());
			pass.setIndexBuffer(quadIndices.getBuffer(6), quadIndices.type());
			pass.setUniform("AtmosphereInfo", buffer);
			GalaxySky.bind(pass);
			pass.drawIndexed(6, 1, 0, 0, 0);
		}

		rotate();
		drawnLastFrame = true;
	}

	/**
	 * Fills this frame's settings for the sky shader, for the camera as the game draws with: null outside the
	 * universe. The caller draws with the buffer, then {@code info.rotate()}s it ({@link #rotate}).
	 *
	 * @param skyDepth the depth of the sky in a shader pack's depth (laid over its picture)
	 */
	static @Nullable GpuBuffer write(CameraRenderState state, float skyDepth, boolean overPack) {
		Minecraft minecraft = Minecraft.getInstance();
		ClientLevel level = minecraft.level;
		Frame frame = cameraFrame(state.pos);
		// Out between the stars (Phase 7c): no body, no air, no star near; only the galaxy, in space's axes.
		boolean between = frame == null && level != null && Interstellar.isIn(state.pos.x, state.pos.y, state.pos.z);

		if (level == null || frame == null && !between) {
			return null;
		}

		BodySpec body = between ? null : frame.body();
		double t = UniverseClock.time(level) + minecraft.getDeltaTracker().getGameTimeDeltaPartialTick(true);
		// (Over a planet drawn as a ball, all of it as seen from there: its own axes are the body's.)
		RoundView round = between ? null : RoundView.sky();
		Matrix3d mapToSpace = between ? new Matrix3d() : ClientSky.fromSpace(frame, t).transpose();
		Matrix3d spaceToBody = between ? new Matrix3d() : body.spin().toSpace(t, new Matrix3d()).transpose();
		Matrix3d mapToBody = round != null ? round.mapToBall() : new Matrix3d(spaceToBody).mul(mapToSpace);
		Matrix3d mapToGalaxy = GalaxySky.spaceToGalaxy(new Matrix3d()).mul(mapToSpace);
		GalaxySky.update();
		Vector3d eye = between ? new Vector3d(0, FAR_FROM_ANY, 0) : frame.plotToSpace(new Vector3d(state.pos.x, state.pos.y, state.pos.z), t, new Vector3d());
		spaceToBody.transform(eye);
		Vector3d sun = between || body.isStar() ? new Vector3d() : SolarTime.sunInBody(ClientSystem.current(), body, t, new Vector3d());
		double thin = between || body.isStar() || !LocalAir.hasAir(body) ? 1 : DistantBodies.thinSky(LocalAir.density(body));
		readDay(minecraft, level, state.pos);
		// This frame's colors against the game's own now: what shader packs, dust storms and the like did to them, done to the whole day's.
		Vector3f skyBy = new Vector3f(by(ZENITH.x, SKY_NOW.x), by(ZENITH.y, SKY_NOW.y), by(ZENITH.z, SKY_NOW.z));
		Vector3f horizonBy = new Vector3f(by(HORIZON.x, HORIZON_NOW.x), by(HORIZON.y, HORIZON_NOW.y), by(HORIZON.z, HORIZON_NOW.z));
		float starsBy = by(starBrightness, starsNow), glowBy = by(GLOW.w, glowNow);

		for (int i = 0; i < DAY_STEPS; i++) {
			int sky = 4 * i, horizon = 4 * (DAY_STEPS + i), glow = 4 * (2 * DAY_STEPS + i);
			put(FRAME_DAY, sky, DAY[sky] * skyBy.x, DAY[sky + 1] * skyBy.y, DAY[sky + 2] * skyBy.z, Math.min(1, DAY[sky + 3] * starsBy));
			put(FRAME_DAY, horizon, DAY[horizon] * horizonBy.x, DAY[horizon + 1] * horizonBy.y, DAY[horizon + 2] * horizonBy.z, 0);
			put(FRAME_DAY, glow, DAY[glow], DAY[glow + 1], DAY[glow + 2], Math.min(1, DAY[glow + 3] * glowBy));
		}

		if (info == null) {
			info = new MappableRingBuffer(() -> "OuterCraft sky", GpuBuffer.USAGE_UNIFORM | GpuBuffer.USAGE_MAP_WRITE, SIZE);
		}

		GpuBuffer buffer = info.currentBuffer();
		double spaceness = between ? 1 : spaceness(body, eye, thin), radius = between ? 1 : body.halfWidth(), top = between ? 0 : airTop(body);
		float[] haze = overPack ? Haze.overPack(level, minecraft.gameRenderer.mainCamera()) : null;

		double ball = round == null ? 0 : round.picture().amount();

		if (round != null) {
			RoundShape shape = round.picture().shape();
			double whole = RoundView.radius(shape, 0);
			radius = Mth.lerp(ball, radius, whole);
			top = Mth.lerp(ball, top, RoundView.radius(shape, top) - whole);
			eye.set(round.skyEye());

			if (haze != null && haze[3] < 1e6f) {
				haze[3] = (float) Mth.lerp(ball, haze[3], RoundView.radius(shape, haze[3]) - whole);
			}
		}

		fill(buffer, state, mapToBody, mapToGalaxy, eye, radius, ball, top, thin, spaceness, sun, overPack, skyDepth, FRAME_DAY, haze);
		return buffer;
	}

	/**
	 * Fills the shader's settings for the air of a body other than the one the camera is at (see {@link FarAir}): in the
	 * colors of a clear day, whatever the weather or the eclipse where the camera is.
	 *
	 * @param eye the camera, in the body's axes, from its center
	 * @param sun which way the star is, in the body's axes
	 * @param radius the body's half-width; if it is drawn as a ball, the radius of that
	 * @param ball 1 if it is, 0 if not
	 * @param top how high its air reaches over that
	 */
	static void writeFar(GpuBuffer buffer, CameraRenderState state, ClientLevel level, BodySpec body, Vector3d eye, Matrix3d mapToBody, Vector3d sun, double radius, double ball, double top) {
		fill(buffer, state, mapToBody, new Matrix3d(), eye, radius, ball, top, DistantBodies.thinSky(LocalAir.density(body)), 1, sun, false, 0, clearDay(level), null);
	}

	/** Writes the shader's settings (atmosphere.glsl's AtmosphereInfo): for the body's air as seen from {@code eye}, its sky through the day as in {@code day}. */
	private static void fill(GpuBuffer buffer, CameraRenderState state, Matrix3d mapToBody, Matrix3d mapToGalaxy, Vector3d eye, double halfWidth, double ball, double top, double thin,
			double spaceness, Vector3d sun, boolean overPack, float skyDepth, float[] day, float @Nullable [] haze) {
		try (GpuBufferSlice.MappedView view = buffer.map(false, true)) {
			Std140Builder into = Std140Builder.intoBuffer(view.data());
			into
					.putMat4f(new Matrix4f(state.projectionMatrix).mul(state.viewRotationMatrix).invert())
					.putMat4f(new Matrix4f().set(ClientSky.toFloat(mapToBody)))
					.putMat4f(new Matrix4f().set(ClientSky.toFloat(mapToGalaxy)))
					.putVec4((float) eye.x, (float) eye.y, (float) eye.z, (float) halfWidth)
					.putVec4((float) top, (float) BRIGHTENING, (float) (1 - thin), (float) spaceness)
					.putVec4((float) sun.x, (float) sun.y, (float) sun.z, !overPack ? 0 : PackSourcePatches.skyGoesOn() ? 2 : 1)
					.putVec4((float) Spin.AXIS.x(), (float) Spin.AXIS.y(), (float) Spin.AXIS.z(), skyDepth)
					.putVec4((float) GalaxySky.shift().x, (float) GalaxySky.shift().y, (float) GalaxySky.shift().z, GalaxySky.fieldStars())
					// (Going up it thins, but is no darker: before the thinning of the air.)
					.putVec4(HORIZON.x, HORIZON.y, HORIZON.z, haze == null ? 0 : 1)
					.putVec4(haze == null ? 0 : haze[0], haze == null ? 0 : haze[1], haze == null ? 0 : haze[2], haze == null ? 0 : haze[3])
					.putVec4(EclipseLight.left().x, EclipseLight.left().y, EclipseLight.left().z, overPack ? EclipseLight.dark() : 0)
					.putVec4((float) Mth.positiveModulo(state.pos.x, EclipseLight.SIZE), (float) Mth.positiveModulo(state.pos.y, EclipseLight.SIZE),
							(float) Mth.positiveModulo(state.pos.z, EclipseLight.SIZE), (float) ball);

			for (int at = 0; at < day.length; at += 4) {
				into.putVec4(day[at], day[at + 1], day[at + 2], day[at + 3]);
			}

			// The nearest stars, drawn apart where they are (see GalaxySky.NEAR).
			float[] near = GalaxySky.nearStars();

			for (int i = 0; i < GalaxySky.NEAR; i++) {
				into.putVec4(near[4 * i], near[4 * i + 1], near[4 * i + 2], near[4 * i + 3]);
			}

			for (int i = 0; i < GalaxySky.NEAR; i += 4) {
				int at = 4 * GalaxySky.NEAR + i;
				into.putVec4(near[at], near[at + 1], near[at + 2], near[at + 3]);
			}
		}
	}

	/** How much a value was changed from the game's own: their ratio, or none where the game's is too dark to tell. */
	private static float by(float changed, float own) {
		return own < 1e-3f ? 1 : Math.clamp(changed / own, 0, 4);
	}

	/**
	 * Reads the game's sky through the day at the camera's place (its biomes blended as the game blends them
	 * for the camera), once a tick: what each bit of air is lit with by the time of day where it is.
	 */
	private static void readDay(Minecraft minecraft, ClientLevel level, Vec3 at) {
		long tick = level.getGameTime();

		if (tick == dayReadAt) {
			return;
		}

		dayReadAt = tick;
		EnvironmentAttributeSystem attributes = level.environmentAttributes();
		SpatialAttributeInterpolator biomes = ((AttributeProbeAccessor) minecraft.gameRenderer.mainCamera().attributeProbe()).outercraft$biomeInterpolator();

		for (int i = 0; i < DAY_STEPS; i++) {
			int step = i;
			DayLayers.atTime((long) SolarTime.DAY * i / DAY_STEPS, () -> {
				org.joml.Vector3fc sky = attributes.getValue(EnvironmentAttributes.SKY_COLOR, at, biomes);
				org.joml.Vector3fc fog = attributes.getValue(EnvironmentAttributes.FOG_COLOR, at, biomes);
				org.joml.Vector4fc glow = attributes.getValue(EnvironmentAttributes.SUNRISE_SUNSET_COLOR, at, biomes);
				float stars = attributes.getValue(EnvironmentAttributes.STAR_BRIGHTNESS, at, biomes);
				put(DAY, 4 * step, sky.x(), sky.y(), sky.z(), stars);
				put(DAY, 4 * (DAY_STEPS + step), fog.x(), fog.y(), fog.z(), 0);
				put(DAY, 4 * (2 * DAY_STEPS + step), glow.x(), glow.y(), glow.z(), glow.w());
				return null;
			});
		}

		SKY_NOW.set(attributes.getValue(EnvironmentAttributes.SKY_COLOR, at, biomes));
		HORIZON_NOW.set(attributes.getValue(EnvironmentAttributes.FOG_COLOR, at, biomes));
		starsNow = attributes.getValue(EnvironmentAttributes.STAR_BRIGHTNESS, at, biomes);
		glowNow = attributes.getValue(EnvironmentAttributes.SUNRISE_SUNSET_COLOR, at, biomes).w();
	}

	/** Left the world. */
	static void reset() {
		clearDayOf = null;
	}

	/** The universe's own sky through a clear day, whatever the place, its biome and its weather: worked out once a world. */
	private static float[] clearDay(ClientLevel level) {
		if (clearDayOf != level) {
			clearDayOf = level;

			for (int i = 0; i < DAY_STEPS; i++) {
				long ticks = (long) SolarTime.DAY * i / DAY_STEPS;
				org.joml.Vector3fc sky = DayLayers.clearDay(level, EnvironmentAttributes.SKY_COLOR, ticks);
				org.joml.Vector3fc fog = DayLayers.clearDay(level, EnvironmentAttributes.FOG_COLOR, ticks);
				org.joml.Vector4fc glow = DayLayers.clearDay(level, EnvironmentAttributes.SUNRISE_SUNSET_COLOR, ticks);
				put(CLEAR_DAY, 4 * i, sky.x(), sky.y(), sky.z(), DayLayers.clearDay(level, EnvironmentAttributes.STAR_BRIGHTNESS, ticks));
				put(CLEAR_DAY, 4 * (DAY_STEPS + i), fog.x(), fog.y(), fog.z(), 0);
				put(CLEAR_DAY, 4 * (2 * DAY_STEPS + i), glow.x(), glow.y(), glow.z(), glow.w());
			}
		}

		return CLEAR_DAY;
	}

	private static void put(float[] day, int at, float a, float b, float c, float d) {
		day[at] = a;
		day[at + 1] = b;
		day[at + 2] = c;
		day[at + 3] = d;
	}

	/** Moves on to the next frame's settings, once drawn with. */
	static void rotate() {
		if (info != null) {
			info.rotate();
		}
	}

	/** The whole screen, with texture coordinates 0 to 1. */
	public static GpuBuffer screen() {
		if (screen == null) {
			try (ByteBufferBuilder bytes = ByteBufferBuilder.exactlySized(4 * DefaultVertexFormat.POSITION_TEX.getVertexSize())) {
				BufferBuilder builder = new BufferBuilder(bytes, PrimitiveTopology.QUADS, DefaultVertexFormat.POSITION_TEX);
				builder.addVertex(-1, -1, 0).setUv(0, 0);
				builder.addVertex(1, -1, 0).setUv(1, 0);
				builder.addVertex(1, 1, 0).setUv(1, 1);
				builder.addVertex(-1, 1, 0).setUv(0, 1);

				try (MeshData data = builder.buildOrThrow()) {
					screen = RenderSystem.getDevice().createBuffer(() -> "OuterCraft whole screen", GpuBuffer.USAGE_VERTEX, data.vertexBuffer());
				}
			}
		}

		return screen;
	}
}
