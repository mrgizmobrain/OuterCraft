package dev.outercraft.client.render;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.OptionalDouble;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;

import com.mojang.blaze3d.pipeline.RenderTarget;
import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.blaze3d.vertex.BufferBuilder;
import com.mojang.blaze3d.vertex.ByteBufferBuilder;
import com.mojang.blaze3d.vertex.DefaultVertexFormat;
import com.mojang.blaze3d.vertex.MeshData;
import com.mojang.renderpearl.api.buffers.GpuBuffer;
import com.mojang.renderpearl.api.buffers.GpuBufferSlice;
import com.mojang.renderpearl.api.commands.RenderPass;
import com.mojang.renderpearl.api.pipeline.BlendFunction;
import com.mojang.renderpearl.api.pipeline.ColorTargetState;
import com.mojang.renderpearl.api.pipeline.DepthStencilState;
import com.mojang.renderpearl.api.pipeline.PrimitiveTopology;
import com.mojang.renderpearl.api.pipeline.RenderPipeline;
import org.joml.Matrix3d;
import org.joml.Matrix3f;
import org.joml.Matrix4f;
import org.joml.Vector3d;
import org.joml.Vector3f;
import org.joml.Vector4f;
import org.jspecify.annotations.Nullable;

import net.minecraft.client.Camera;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.renderer.BindGroupLayouts;
import net.minecraft.client.renderer.RenderPipelines;
import net.minecraft.client.renderer.state.level.SkyRenderState;
import net.minecraft.util.Mth;
import net.minecraft.world.phys.Vec3;

import dev.outercraft.OuterCraft;
import dev.outercraft.environment.LocalAir;
import dev.outercraft.lod.BodyLod;
import dev.outercraft.math.CubeFace;
import dev.outercraft.math.FaceTransform;
import dev.outercraft.physics.GravityField;
import dev.outercraft.universe.BodySpec;
import dev.outercraft.universe.Eclipses;
import dev.outercraft.universe.Frame;
import dev.outercraft.universe.Universe;
import dev.outercraft.universe.UniverseClock;
import dev.outercraft.universe.UniverseDimension;

/**
 * Draws every body of the solar system as part of the sky, at the place it really is at this moment,
 * from simplified models ({@link BodyLod}), so bodies can be seen from any distance without their
 * chunks. Each face of a body is lit by how squarely it faces the star, so day and night show from
 * afar.
 *
 * <p>Being part of the sky, bodies are drawn before, and so always behind, everything real: nearby
 * terrain made of actual chunks simply paints over them. Each body is shrunk toward the camera
 * until it fits inside the game's drawing range; shrinking something about the eye does not change
 * how it looks, so this is invisible. Bodies are drawn farthest first, each wiping the depth buffer
 * after itself, so nearer ones always cover farther ones.
 */
public final class DistantBodies {
	/**
	 * Opaque colored quads that hide each other properly: all that a simplified body needs. The
	 * shader also lays the daylight sky's haze over the body (see {@code distant_body.fsh}).
	 */
	private static final RenderPipeline PIPELINE = RenderPipelines.register(RenderPipeline.builder(RenderPipelines.GLOBALS_SNIPPET)
			.withBindGroupLayout(BindGroupLayouts.PROJECTION)
			.withBindGroupLayout(BindGroupLayouts.DYNAMIC_TRANSFORMS)
			.withLocation(OuterCraft.id("pipeline/distant_body"))
			.withVertexShader(OuterCraft.id("core/distant_body"))
			.withFragmentShader(OuterCraft.id("core/distant_body"))
			.withColorTargetState(ColorTargetState.DEFAULT)
			.withVertexBinding(0, DefaultVertexFormat.POSITION_COLOR)
			.withPrimitiveTopology(PrimitiveTopology.QUADS)
			.withDepthStencilState(DepthStencilState.DEFAULT)
			.withCull(true)
			.build());

	/** Soft additive glows round bodies (see {@code halo.fsh}); drawn without depth, before the body they surround. */
	private static final RenderPipeline HALO = RenderPipelines.register(RenderPipeline.builder(RenderPipelines.GLOBALS_SNIPPET)
			.withBindGroupLayout(BindGroupLayouts.PROJECTION)
			.withBindGroupLayout(BindGroupLayouts.DYNAMIC_TRANSFORMS)
			.withLocation(OuterCraft.id("pipeline/body_glow"))
			.withVertexShader(OuterCraft.id("core/halo"))
			.withFragmentShader(OuterCraft.id("core/halo"))
			.withColorTargetState(new ColorTargetState(BlendFunction.ADDITIVE))
			.withVertexBinding(0, DefaultVertexFormat.POSITION_TEX)
			.withPrimitiveTopology(PrimitiveTopology.QUADS)
			.withCull(false)
			.build());

	/** How much brighter other bodies look against a fully dark sky, seen from the ground. */
	private static final float EXPOSURE_BOOST = 1.2f;

	private static @Nullable GpuBuffer haloQuad;

	/** Bodies are shrunk to sit within this many blocks of the camera, the same distance the game draws its sun at. */
	private static final double DRAW_DISTANCE = 100;

	/** The game's depth buffer runs backwards: 0 is infinitely far. */
	private static final double FARTHEST_DEPTH = 0.0;

	/** Below this apparent size (radius over distance) a body is drawn from its coarse model. */
	private static final double COARSE_BELOW = 0.04;

	/** How bright a face turned fully away from the star still looks: a little, so night sides are not pure black. */
	private static final float NIGHT_SIDE = 0.1f;

	/** The light reaching a body through a planet's air in its shadow, per unit of starlight it is hidden from: dim copper. */
	private static final Vector3f SHADOW_RED = new Vector3f(0.4f, 0.12f, 0.05f);

	/** The star's glare during a total eclipse: a pale ring round the body in front, the rest gone. */
	private static final Vector3f CORONA = new Vector3f(0.8f, 0.85f, 1.0f);
	private static final float CORONA_STRENGTH = 1.8f, CORONA_SIZE = 2.5f;

	/**
	 * Above this height in the sky (sine of the elevation) a body is seen through the sky's own color;
	 * lower down, through the paler haze of the horizon.
	 */
	private static final float HORIZON_HAZE_UP_TO = 0.3f;

	/** This frame's sky color overhead, and the haze color at the horizon (the fog color), both black in space and at night. */
	private static final Vector3f SKY = new Vector3f(), HORIZON = new Vector3f();

	/** True once the server has described the universe. */
	private static volatile boolean ready;

	private static final Map<Long, CompletableFuture<BodyLod>> MODELS = new ConcurrentHashMap<>();
	private static final Map<Long, Mesh> MESHES = new ConcurrentHashMap<>();

	/** For tests: how many bodies the last frame drew. */
	public static volatile int bodiesDrawn;

	private record Mesh(GpuBuffer vertices, int tilesPerFace, double boundingRadius) {
	}

	private record Draw(BodySpec body, Vector3d center, double distance) {
	}

	private DistantBodies() {
	}

	/** Makes sure the pipeline is registered before the game first compiles its shaders. */
	public static void init() {
	}

	/** The server has described the universe; make it current and start working out what each body looks like. */
	public static void onUniverse(List<BodySpec> specs) {
		reset();
		Universe.setCurrent(Universe.of(specs));
		ready = true;

		for (BodySpec body : specs) {
			request(body, true);
		}
	}

	/** Whether the server has told this client what the universe is (and how big), since joining. */
	public static boolean knowsUniverse() {
		return ready;
	}

	/** Left the world: forget the models and free the graphics memory. Render thread only. */
	public static void reset() {
		ready = false;
		MODELS.clear();
		MESHES.values().forEach(mesh -> mesh.vertices().close());
		MESHES.clear();
	}

	private static long key(BodySpec body, boolean coarse) {
		return body.index() * 2L + (coarse ? 1 : 0);
	}

	private static void request(BodySpec body, boolean coarse) {
		MODELS.computeIfAbsent(key(body, coarse), k -> CompletableFuture.supplyAsync(() -> BodyLod.build(body, coarse || body.isStar() ? BodyLod.COARSE : BodyLod.DETAILED)));
	}

	/** Called at the end of the game's own sky drawing. */
	public static void render(RenderTarget target) {
		Minecraft minecraft = Minecraft.getInstance();
		ClientLevel level = minecraft.level;
		bodiesDrawn = 0;

		if (level == null || !ready || !UniverseDimension.is(level) || target.getColorTextureView() == null || target.getDepthTexture() == null) {
			return;
		}

		Vec3 camera = minecraft.gameRenderer.mainCamera().position();
		Universe universe = Universe.layout();
		Frame frame = universe.frameAt(camera.x, camera.z);

		if (frame == null) {
			return;
		}

		double t = UniverseClock.time(level) + minecraft.getDeltaTracker().getGameTimeDeltaPartialTick(true);
		FaceTransform map = frame.transform();
		// Where things are is worked out in space's fixed axes; the camera's map turns with its body.
		Matrix3d spaceToMap = frame.fromSpace(t, new Matrix3d());
		List<Draw> draws = new ArrayList<>();

		for (BodySpec body : universe.bodies()) {
			Vector3d offset = new Vector3d();
			universe.relativeState(body, frame.body(), t, offset, null);
			Vector3d center = spaceToMap.transform(offset).add(map.originX() - camera.x, map.originY() - camera.y, map.originZ() - camera.z);
			draws.add(new Draw(body, center, center.length()));
		}

		draws.sort(Comparator.comparingDouble(Draw::distance).reversed());
		Vector3d sun = new Vector3d();
		int drawn = 0;
		// How much of the star is hidden from the camera: a body passing in front of it (drawn over it, being
		// nearer) also takes away its glare.
		double hiddenHere = Eclipses.hidden(universe, frame.body(), frame.plotToSpace(new Vector3d(camera.x, camera.y, camera.z), t, new Vector3d()), t);
		Draw star = draws.stream().filter(d -> d.body().isStar()).findFirst().orElse(null);
		// How dark the sky behind the bodies is (0 by day, 1 at night), and how far out of the air we are.
		float night = 1 - Math.clamp(Math.max(SKY.x, Math.max(SKY.y, SKY.z)) / 0.6f, 0, 1);
		float space = spaceness(level, minecraft.gameRenderer.mainCamera());
		// Against a dark sky from the ground, the eye opens up and moons look bright; in space, things look as they are.
		float exposure = 1 + EXPOSURE_BOOST * night * (1 - space);

		for (Draw draw : draws) {
			BodySpec body = draw.body();
			boolean coarse = body.isStar() || (body != frame.body() && body.halfWidth() * Math.sqrt(3) < COARSE_BELOW * draw.distance());
			Mesh mesh = meshFor(body, coarse);

			if (mesh == null && !coarse) {
				mesh = meshFor(body, true);
			}

			if (mesh == null) {
				continue;
			}

			// Which way the star is from this body, in space's axes.
			universe.stateOf(body, t, sun, null);
			sun.negate();
			Vector3d lightFrom = body.isStar() || sun.lengthSquared() == 0 ? null : sun.normalize();
			// Standing on a body, its model is the far-off ground: no glow round it, no haze over it, and in
			// the same light as where we stand.
			boolean ground = body == frame.body() && !frame.isSpace();
			Eclipses.Shadow shadow = body.isStar() ? Eclipses.Shadow.NONE : ground ? new Eclipses.Shadow(hiddenHere, 0) : Eclipses.shadowOn(universe, body, t);

			if (!ground) {
				drawHalo(target, draw.center(), mesh.boundingRadius(), body.isStar(), lightFrom == null ? null : spaceToMap.transform(new Vector3d(lightFrom)), Math.max(night, space),
						body.isStar() ? hiddenHere : shadow.hidden());
			}

			// The model is in the body's own axes, turned as the body has turned by now (for the ground
			// underfoot, that is exactly the map's own turn).
			Matrix3d bodyToMap = new Matrix3d(spaceToMap).mul(body.spin().toSpace(t, new Matrix3d()));
			Vector3d lightInBody = lightFrom == null ? null : body.spin().toBody(lightFrom, t, new Vector3d());
			// A body in front of the star shows us its night side against the star's glow: black, not the
			// faint glow night sides usually get.
			double inFront = star == null || body.isStar() || ground ? 0 : Eclipses.hiddenBy(star.center(), Eclipses.radius(star.body()), draw.center(), Eclipses.radius(body));
			drawBody(target, mesh, draw.center(), bodyToMap, lightInBody, sunlight(shadow), (float) (NIGHT_SIDE * (1 - 0.9 * inFront)), ground ? new Vector3f() : haze(draw),
					ground || body.isStar() ? 1 : exposure);
			drawn++;
		}

		bodiesDrawn = drawn;
	}

	/**
	 * The color of the starlight reaching a body: white, less what other bodies hide, plus a dim red
	 * where it is hidden by a planet, whose air bends some reddened light round it into the shadow (as
	 * our Moon looks in a lunar eclipse).
	 */
	private static Vector3f sunlight(Eclipses.Shadow shadow) {
		float clear = (float) (1 - shadow.hidden()), red = (float) shadow.red();
		return new Vector3f(clear).fma(red, SHADOW_RED);
	}

	/**
	 * The daylight the air scatters between the camera and a body, which is laid over it: the sky's
	 * color high up, the horizon's haze low down. The body the camera is at is the ground, which the
	 * game's own fog already deals with, so it gets none.
	 */
	private static Vector3f haze(Draw draw) {
		float up = (float) Math.clamp(draw.center().y / Math.max(draw.distance(), 1e-6) / HORIZON_HAZE_UP_TO, 0, 1);
		return new Vector3f(HORIZON).lerp(SKY, up);
	}

	/** The fog color the game has just worked out for this frame: the haze at the horizon. Render thread only. */
	public static void setHorizonHaze(float r, float g, float b) {
		HORIZON.set(r, g, b);
	}

	/**
	 * A soft glow round a body, drawn just before it so that the body covers the middle: the star's
	 * warm glare always (strongest against a black sky), and a faint glow round moons and planets in a
	 * dark sky, as strong as the share of their lit side facing us.
	 *
	 * @param lightFrom which way the star is from the body, in the camera's map axes; null for the star itself
	 * @param dark how dark the sky is behind it (0 day, 1 night or space)
	 * @param hidden for the star, how much of it is hidden from the camera; for anything else, how much of the starlight it gets is
	 */
	private static void drawHalo(RenderTarget target, Vector3d center, double boundingRadius, boolean star, @Nullable Vector3d lightFrom, float dark, double hidden) {
		float strength, size;
		Vector3f color;
		float shrink = (float) Math.min(1, DRAW_DISTANCE / (center.length() + boundingRadius));

		if (star) {
			// As the star is covered its wide glare goes; near totality what is left draws in to a bright
			// pale ring round the body in front (which covers the middle).
			float glare = (0.55f + 0.45f * dark) * (float) (1 - 0.8 * hidden), ring = (float) Math.pow(hidden, 6);
			strength = Mth.lerp(ring, glare, CORONA_STRENGTH);
			size = Mth.lerp(ring, 4.0f, CORONA_SIZE);
			color = new Vector3f(1.0f, 0.82f, 0.55f).lerp(CORONA, ring);
		} else {
			double lit = lightFrom == null ? 0 : (1 - lightFrom.dot(center) / Math.max(center.length(), 1e-9)) / 2;
			strength = (float) (0.35 * lit * dark * (1 - hidden));
			size = 2.0f;
			color = new Vector3f(0.85f, 0.9f, 1.0f);
		}

		if (strength < 0.01f) {
			return;
		}

		Vector3f inView = RenderSystem.getModelViewMatrixCopy().transformPosition(new Vector3f((float) center.x, (float) center.y, (float) center.z).mul(shrink));
		Matrix4f modelView = new Matrix4f().translation(inView).scale((float) (boundingRadius * shrink * size));
		RenderSystem.AutoStorageIndexBuffer quadIndices = RenderSystem.getSequentialBuffer(PrimitiveTopology.QUADS);

		try (RenderPass pass = RenderSystem.getDevice().createCommandEncoder()
				.createRenderPass(() -> "OuterCraft body glow", target.getColorTextureView(), Optional.empty(), target.getDepthTextureView(), OptionalDouble.empty())) {
			pass.setPipeline(RenderSystem.getCompiledPipeline(HALO));
			RenderSystem.bindDefaultUniforms(pass);
			pass.setVertexBuffer(0, haloQuad().slice());
			pass.setIndexBuffer(quadIndices.getBuffer(6), quadIndices.type());
			pass.setUniform("DynamicTransforms", RenderSystem.getDynamicUniforms().writeTransform(modelView, new Vector4f(color.mul(strength), 1)));
			pass.drawIndexed(6, 1, 0, 0, 0);
		}
	}

	/** One square from -1 to 1 with texture coordinates 0 to 1, which the glow shader turns into a soft disk. */
	private static GpuBuffer haloQuad() {
		if (haloQuad == null) {
			try (ByteBufferBuilder bytes = ByteBufferBuilder.exactlySized(4 * DefaultVertexFormat.POSITION_TEX.getVertexSize())) {
				BufferBuilder builder = new BufferBuilder(bytes, PrimitiveTopology.QUADS, DefaultVertexFormat.POSITION_TEX);
				builder.addVertex(-1, -1, 0).setUv(0, 0);
				builder.addVertex(1, -1, 0).setUv(1, 0);
				builder.addVertex(1, 1, 0).setUv(1, 1);
				builder.addVertex(-1, 1, 0).setUv(0, 1);

				try (MeshData data = builder.buildOrThrow()) {
					haloQuad = RenderSystem.getDevice().createBuffer(() -> "OuterCraft glow", GpuBuffer.USAGE_VERTEX, data.vertexBuffer());
				}
			}
		}

		return haloQuad;
	}

	/**
	 * @param bodyToMap turns the body's model (in its own axes) into the camera's map
	 * @param sun which way the star is from the body, in the body's own axes; null for the star itself
	 * @param sunlight the color of the starlight reaching it (white, less any eclipse)
	 * @param nightSide how bright its faces turned away from the star look (usually {@link #NIGHT_SIDE})
	 */
	private static void drawBody(RenderTarget target, Mesh mesh, Vector3d center, Matrix3d bodyToMap, @Nullable Vector3d sun, Vector3f sunlight, float nightSide,
			Vector3f haze, float exposure) {
		float shrink = (float) Math.min(1, DRAW_DISTANCE / (center.length() + mesh.boundingRadius()));
		Matrix4f modelView = RenderSystem.getModelViewMatrixCopy()
				.translate((float) center.x * shrink, (float) center.y * shrink, (float) center.z * shrink)
				.scale(shrink)
				.mul(new Matrix4f().set(ClientSky.toFloat(bodyToMap)));
		RenderSystem.AutoStorageIndexBuffer quadIndices = RenderSystem.getSequentialBuffer(PrimitiveTopology.QUADS);
		int indicesPerFace = mesh.tilesPerFace() * 6;
		GpuBuffer indices = quadIndices.getBuffer(indicesPerFace);

		try (RenderPass pass = RenderSystem.getDevice().createCommandEncoder()
				.createRenderPass(() -> "OuterCraft distant bodies", target.getColorTextureView(), Optional.empty(), target.getDepthTextureView(), OptionalDouble.empty())) {
			pass.setPipeline(RenderSystem.getCompiledPipeline(PIPELINE));
			RenderSystem.bindDefaultUniforms(pass);
			pass.setVertexBuffer(0, mesh.vertices().slice());
			pass.setIndexBuffer(indices, quadIndices.type());
			CubeFace[] faces = CubeFace.values();

			// One draw per face, each lit by how squarely that face looks at the star.
			for (int f = 0; f < faces.length; f++) {
				Vector3f light = new Vector3f(1);

				if (sun != null) {
					double facing = faces[f].normalX() * sun.x + faces[f].normalY() * sun.y + faces[f].normalZ() * sun.z;
					light.set(sunlight).mul((float) ((1 - NIGHT_SIDE) * Math.max(0, facing))).add(nightSide, nightSide, nightSide).mul(exposure);
				}

				GpuBufferSlice transform = RenderSystem.getDynamicUniforms().writeTransform(modelView, new Vector4f(light, 1), haze, new Matrix4f());
				pass.setUniform("DynamicTransforms", transform);
				pass.drawIndexed(indicesPerFace, 1, 0, f * mesh.tilesPerFace() * 4, 0);
			}
		}

		// The shrunken body has left depths that mean nothing to anything else; wipe them so that the
		// next body, and everything drawn after the sky, lands in front of it.
		RenderSystem.getDevice().createCommandEncoder().clearDepthTexture(target.getDepthTexture(), FARTHEST_DEPTH);
	}

	/** The body's mesh, uploading it first if its model has just finished; null while it is still being worked out. */
	private static @Nullable Mesh meshFor(BodySpec body, boolean coarse) {
		long key = key(body, coarse);
		Mesh mesh = MESHES.get(key);

		if (mesh != null) {
			return mesh;
		}

		request(body, coarse);
		CompletableFuture<BodyLod> pending = MODELS.get(key);

		if (pending == null || !pending.isDone() || pending.isCompletedExceptionally()) {
			return null;
		}

		BodyLod model = pending.join();
		int vertexCount = model.tileCount() * 4;

		try (ByteBufferBuilder bytes = ByteBufferBuilder.exactlySized(vertexCount * DefaultVertexFormat.POSITION_COLOR.getVertexSize())) {
			BufferBuilder builder = new BufferBuilder(bytes, PrimitiveTopology.QUADS, DefaultVertexFormat.POSITION_COLOR);
			float[] positions = model.positions();

			for (int v = 0; v < vertexCount; v++) {
				builder.addVertex(positions[v * 3], positions[v * 3 + 1], positions[v * 3 + 2]).setColor(model.colors()[v / 4]);
			}

			try (MeshData data = builder.buildOrThrow()) {
				GpuBuffer vertices = RenderSystem.getDevice().createBuffer(() -> "OuterCraft body " + model.body().name(), GpuBuffer.USAGE_VERTEX, data.vertexBuffer());
				mesh = new Mesh(vertices, model.tilesPerFace(), model.boundingRadius());
			}
		}

		MESHES.put(key, mesh);
		return mesh;
	}

	/** Whether the body the camera is at is currently being drawn in the sky (its detailed model is ready). */
	public static boolean drawsBodyAround(ClientLevel level, Camera camera) {
		if (!ready || !UniverseDimension.is(level)) {
			return false;
		}

		Frame frame = Universe.layout().frameAt(camera.position().x, camera.position().z);
		return frame != null && MESHES.containsKey(key(frame.body(), false));
	}

	/**
	 * How far the camera is out of the atmosphere, 0 to 1: the same measure that decides how orbital
	 * the physics is. Used to fade the daytime sky to black and bring the stars out on the way up.
	 */
	public static float spaceness(ClientLevel level, Camera camera) {
		if (!UniverseDimension.is(level)) {
			return 0;
		}

		Vec3 at = camera.position();
		Frame frame = Universe.layout().frameAt(at.x, at.z);

		if (frame == null) {
			return 0;
		}

		// Space has no air, and neither do moons: their sky is black with stars even by day.
		if (frame.isSpace() || !LocalAir.hasAir(frame.body())) {
			return 1;
		}

		Vector3d p = frame.transform().plotToBody(new Vector3d(at.x, at.y, at.z), new Vector3d());
		return (float) GravityField.blend(frame.body(), p.x, p.y, p.z);
	}

	/**
	 * Adjusts the sky the game is about to draw: the game's own sun and moon are hidden (the real star
	 * and moons are drawn instead, where they really are), and the sky fades toward black with stars
	 * by {@link #spaceness}.
	 */
	public static void adjustSky(ClientLevel level, Camera camera, SkyRenderState state) {
		if (!UniverseDimension.is(level)) {
			return;
		}

		// Sun and moon are drawn with this as their opacity.
		state.rainBrightness = 0;
		float s = spaceness(level, camera);

		if (s > 0 && state.skyColor != null) {
			state.skyColor = new Vector3f(state.skyColor).mul(1 - s);
			state.starBrightness = state.starBrightness + (1 - state.starBrightness) * s;

			if (state.sunriseAndSunsetColor != null) {
				state.sunriseAndSunsetColor = new Vector4f(state.sunriseAndSunsetColor).mul(1, 1, 1, 1 - s);
			}

			if (s >= 1) {
				// The black disk the game draws under the horizon when you are below sea level; space has no horizon.
				state.shouldRenderDarkDisc = false;
			}
		}

		// The sky overhead is what other bodies are seen through.
		if (state.skyColor != null) {
			SKY.set(state.skyColor);
		} else {
			SKY.zero();
		}
	}
}
