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
import com.mojang.renderpearl.api.pipeline.ColorTargetState;
import com.mojang.renderpearl.api.pipeline.DepthStencilState;
import com.mojang.renderpearl.api.pipeline.PrimitiveTopology;
import com.mojang.renderpearl.api.pipeline.RenderPipeline;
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
import net.minecraft.world.phys.Vec3;

import dev.outercraft.OuterCraft;
import dev.outercraft.lod.BodyLod;
import dev.outercraft.math.CubeFace;
import dev.outercraft.math.FaceTransform;
import dev.outercraft.math.Rot90;
import dev.outercraft.physics.GravityField;
import dev.outercraft.universe.BodySpec;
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
 * terrain made of actual chunks simply paints over them. Each body is shrunk towards the camera
 * until it fits inside the game's drawing range; shrinking something about the eye does not change
 * how it looks, so this is invisible. Bodies are drawn farthest first, each wiping the depth buffer
 * after itself, so nearer ones always cover farther ones.
 */
public final class DistantBodies {
	/**
	 * Opaque coloured quads that hide each other properly: all that a simplified body needs. The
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
			.withCull(false)
			.build());

	/** Bodies are shrunk to sit within this many blocks of the camera, the same distance the game draws its sun at. */
	private static final double DRAW_DISTANCE = 100;

	/** The game's depth buffer runs backwards: 0 is infinitely far. */
	private static final double FARTHEST_DEPTH = 0.0;

	/** Below this apparent size (radius over distance) a body is drawn from its coarse model. */
	private static final double COARSE_BELOW = 0.04;

	/** How bright a face turned fully away from the star still looks: a little, so night sides are not pure black. */
	private static final float NIGHT_SIDE = 0.1f;

	/**
	 * Above this height in the sky (sine of the elevation) a body is seen through the sky's own colour;
	 * lower down, through the paler haze of the horizon.
	 */
	private static final float HORIZON_HAZE_UP_TO = 0.3f;

	/** This frame's sky colour overhead, and the haze colour at the horizon (the fog colour), both black in space and at night. */
	private static final Vector3f SKY = new Vector3f(), HORIZON = new Vector3f();

	/** True once the server has described the universe. */
	private static volatile boolean ready;

	private static final Map<Long, CompletableFuture<BodyLod>> MODELS = new ConcurrentHashMap<>();
	private static final Map<Long, Mesh> MESHES = new ConcurrentHashMap<>();

	/** For tests: how many bodies the last frame drew. */
	public static volatile int bodiesDrawn;

	private record Mesh(GpuBuffer vertices, int tilesPerFace, double boundingRadius) {
	}

	private record Draw(BodySpec body, Vector3d centre, double distance) {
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
		// Bodies do not spin, so every body's axes are turned the same way as the camera's own body's.
		Rot90 bodyToMap = map.face().bodyToLocal();
		List<Draw> draws = new ArrayList<>();

		for (BodySpec body : universe.bodies()) {
			Vector3d offset = new Vector3d();
			universe.relativeState(body, frame.body(), t, offset, null);
			Vector3d centre = bodyToMap.apply(offset, offset).add(map.originX() - camera.x, map.originY() - camera.y, map.originZ() - camera.z);
			draws.add(new Draw(body, centre, centre.length()));
		}

		draws.sort(Comparator.comparingDouble(Draw::distance).reversed());
		Vector3d sun = new Vector3d();
		int drawn = 0;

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

			// Which way the star is from this body, in the body's (and every body's) axes.
			universe.stateOf(body, t, sun, null);
			sun.negate();
			drawBody(target, mesh, draw.centre(), bodyToMap, body.isStar() ? null : sun.lengthSquared() > 0 ? sun.normalize() : null,
					body == frame.body() ? new Vector3f() : haze(draw));
			drawn++;
		}

		bodiesDrawn = drawn;
	}

	/**
	 * The daylight the air scatters between the camera and a body, which is laid over it: the sky's
	 * colour high up, the horizon's haze low down. The body the camera is at is the ground, which the
	 * game's own fog already deals with, so it gets none.
	 */
	private static Vector3f haze(Draw draw) {
		float up = (float) Math.clamp(draw.centre().y / Math.max(draw.distance(), 1e-6) / HORIZON_HAZE_UP_TO, 0, 1);
		return new Vector3f(HORIZON).lerp(SKY, up);
	}

	/** The fog colour the game has just worked out for this frame: the haze at the horizon. Render thread only. */
	public static void setHorizonHaze(float r, float g, float b) {
		HORIZON.set(r, g, b);
	}

	private static void drawBody(RenderTarget target, Mesh mesh, Vector3d centre, Rot90 bodyToMap, @Nullable Vector3d sun, Vector3f haze) {
		float shrink = (float) Math.min(1, DRAW_DISTANCE / (centre.length() + mesh.boundingRadius()));
		float[] m = bodyToMap.toColumnMajor3x3();
		Matrix4f modelView = RenderSystem.getModelViewMatrixCopy()
				.translate((float) centre.x * shrink, (float) centre.y * shrink, (float) centre.z * shrink)
				.scale(shrink)
				.mul(new Matrix4f(m[0], m[1], m[2], 0, m[3], m[4], m[5], 0, m[6], m[7], m[8], 0, 0, 0, 0, 1));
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
				float light = 1;

				if (sun != null) {
					double facing = faces[f].normalX() * sun.x + faces[f].normalY() * sun.y + faces[f].normalZ() * sun.z;
					light = (float) (NIGHT_SIDE + (1 - NIGHT_SIDE) * Math.max(0, facing));
				}

				GpuBufferSlice transform = RenderSystem.getDynamicUniforms().writeTransform(modelView, new Vector4f(light, light, light, 1), haze, new Matrix4f());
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
				builder.addVertex(positions[v * 3], positions[v * 3 + 1], positions[v * 3 + 2]).setColor(model.colours()[v / 4]);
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

		if (frame.isSpace()) {
			return 1;
		}

		Vector3d p = frame.transform().plotToBody(new Vector3d(at.x, at.y, at.z), new Vector3d());
		return (float) GravityField.blend(frame.body(), p.x, p.y, p.z);
	}

	/**
	 * Adjusts the sky the game is about to draw: the game's own sun and moon are hidden (the real star
	 * and moons are drawn instead, where they really are), and the sky fades towards black with stars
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
				// The black disc the game draws under the horizon when you are below sea level; space has no horizon.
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
