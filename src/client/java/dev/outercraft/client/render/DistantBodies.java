package dev.outercraft.client.render;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.OptionalDouble;
import java.util.Set;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;

import org.joml.FrustumIntersection;
import org.joml.Matrix3d;
import org.joml.Matrix4f;
import org.joml.Vector3d;
import org.joml.Vector3f;
import org.joml.Vector4f;
import org.jspecify.annotations.Nullable;

import com.mojang.blaze3d.pipeline.RenderTarget;
import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.blaze3d.vertex.BufferBuilder;
import com.mojang.blaze3d.vertex.ByteBufferBuilder;
import com.mojang.blaze3d.vertex.DefaultVertexFormat;
import com.mojang.blaze3d.vertex.MeshData;
import com.mojang.renderpearl.api.GpuFormat;
import com.mojang.renderpearl.api.buffers.GpuBuffer;
import com.mojang.renderpearl.api.buffers.GpuBufferSlice;
import com.mojang.renderpearl.api.commands.RenderPass;
import com.mojang.renderpearl.api.pipeline.BlendFunction;
import com.mojang.renderpearl.api.pipeline.ColorTargetState;
import com.mojang.renderpearl.api.pipeline.CompareOp;
import com.mojang.renderpearl.api.pipeline.DepthStencilState;
import com.mojang.renderpearl.api.pipeline.PrimitiveTopology;
import com.mojang.renderpearl.api.pipeline.RenderPipeline;

import it.unimi.dsi.fastutil.ints.IntOpenHashSet;

import net.minecraft.client.Camera;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.renderer.BindGroupLayouts;
import net.minecraft.client.renderer.RenderPipelines;
import net.minecraft.client.renderer.state.level.SkyRenderState;
import net.minecraft.util.Mth;
import net.minecraft.world.phys.Vec3;

import dev.outercraft.OuterCraft;
import dev.outercraft.WorldMemory;
import dev.outercraft.client.ClientSystem;
import dev.outercraft.client.debug.ClientCosts;
import dev.outercraft.client.round.RoundUniforms;
import dev.outercraft.client.round.RoundView;
import dev.outercraft.debug.Costs;
import dev.outercraft.environment.CloudLight;
import dev.outercraft.environment.FaceBlend;
import dev.outercraft.environment.LocalAir;
import dev.outercraft.galaxy.StarColor;
import dev.outercraft.lod.AsteroidLod;
import dev.outercraft.lod.BodyLod;
import dev.outercraft.math.CubeFace;
import dev.outercraft.math.FaceTransform;
import dev.outercraft.physics.GravityField;
import dev.outercraft.round.RoundPictures;
import dev.outercraft.round.RoundShape;
import dev.outercraft.universe.BodySpec;
import dev.outercraft.universe.Eclipses;
import dev.outercraft.universe.Frame;
import dev.outercraft.universe.Interstellar;
import dev.outercraft.universe.OrbitingPlot;
import dev.outercraft.universe.SolarTime;
import dev.outercraft.universe.Universe;
import dev.outercraft.universe.UniverseClock;
import dev.outercraft.universe.UniverseDimension;
import dev.outercraft.universe.UniversePayload;
import dev.outercraft.worldgen.PlanetTerrain;

import static dev.outercraft.client.render.FarGroundRenderer.*;

/**
 * Draws every body of the solar system as part of the sky, at the place it really is at this moment,
 * from simplified models ({@link BodyLod}), so bodies can be seen from any distance without their
 * chunks. Each face of a body is lit by how squarely it faces the star, so day and night show from
 * afar. What has changed in big ways on a body's ground, as the server says, is laid over its detailed
 * model ({@link BodyLod#patched}), off the render thread, and its mesh made again.
 *
 * <p>Being part of the sky, bodies are drawn before, and so always behind, everything real: nearby
 * terrain made of actual chunks simply paints over them. Each body is shrunk toward the camera
 * until it fits inside the game's drawing range; shrinking something about the eye does not change
 * how it looks, so this is invisible. Bodies are drawn farthest first, each wiping the depth buffer
 * after itself, so nearer ones always cover farther ones. (Only the planet the camera is above is drawn at its true
 * distance, and in its space so is what is nearer than it: see {@link #overGround}.)
 */
public final class DistantBodies {
	/**
	 * Opaque colored quads that hide each other properly: all that a simplified body needs. The
	 * shader also lays the daylight sky's haze over the body (see {@code distant_body.fsh}).
	 */
	private static final RenderPipeline PIPELINE = RenderPipelines.register(RenderPipeline.builder(RenderPipelines.GLOBALS_SNIPPET)
			.withBindGroupLayout(BindGroupLayouts.PROJECTION)
			.withBindGroupLayout(BindGroupLayouts.DYNAMIC_TRANSFORMS)
			.withBindGroupLayout(RoundUniforms.LAYOUT)
			.withLocation(OuterCraft.id("pipeline/distant_body"))
			.withVertexShader(OuterCraft.id("core/distant_body"))
			.withFragmentShader(OuterCraft.id("core/distant_body"))
			.withColorTargetState(ColorTargetState.DEFAULT)
			.withVertexBinding(0, DefaultVertexFormat.POSITION_COLOR)
			.withPrimitiveTopology(PrimitiveTopology.QUADS)
			.withDepthStencilState(DepthStencilState.DEFAULT)
			.withCull(true)
			.build());

	/** Only where a body is and how far off, none of its color: see {@link #coverGround}. */
	private static final RenderPipeline COVER = RenderPipelines.register(RenderPipeline.builder(RenderPipelines.GLOBALS_SNIPPET)
			.withBindGroupLayout(BindGroupLayouts.PROJECTION)
			.withBindGroupLayout(BindGroupLayouts.DYNAMIC_TRANSFORMS)
			.withBindGroupLayout(RoundUniforms.LAYOUT)
			.withLocation(OuterCraft.id("pipeline/distant_body_depth"))
			.withVertexShader(OuterCraft.id("core/distant_body"))
			.withFragmentShader(OuterCraft.id("core/distant_body"))
			.withColorTargetState(new ColorTargetState(Optional.empty(), GpuFormat.RGBA8_UNORM, ColorTargetState.WRITE_NONE))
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

	/** The same only where the sky is behind them, for a body in front of the ground of the planet the camera is at ({@link #overGround}): they are its glow in the dark, not a light on that ground. */
	private static final RenderPipeline HALO_OVER_SKY = RenderPipelines.register(RenderPipeline.builder(RenderPipelines.GLOBALS_SNIPPET)
			.withBindGroupLayout(BindGroupLayouts.PROJECTION)
			.withBindGroupLayout(BindGroupLayouts.DYNAMIC_TRANSFORMS)
			.withLocation(OuterCraft.id("pipeline/body_halo_over_sky"))
			.withVertexShader(OuterCraft.id("core/halo"))
			.withFragmentShader(OuterCraft.id("core/halo"))
			.withShaderDefine("OVER_SKY")
			.withColorTargetState(HALO.getColorTargetStates().getFirst())
			.withVertexBinding(0, DefaultVertexFormat.POSITION_TEX)
			.withPrimitiveTopology(PrimitiveTopology.QUADS)
			.withDepthStencilState(new DepthStencilState(CompareOp.GREATER_THAN_OR_EQUAL, false))
			.withCull(false)
			.build());

	private static @Nullable GpuBuffer haloQuad;

	/** Bodies are shrunk to sit within this many blocks of the camera, the same distance the game draws its sun at. */
	static final double DRAW_DISTANCE = 100;

	/** The game's depth buffer runs backwards: 0 is infinitely far. */
	private static final double FARTHEST_DEPTH = 0.0;

	/** Below this apparent size (radius over distance) a body is drawn from its coarse model; and from the middle one, while that one's tiles are narrower than so many pixels. */
	private static final double COARSE_BELOW = 0.04, MIDDLE_PIXELS = 1.5;
	/** The models of a body, by how many tiles there are along one side of a face. */
	private static final int[] TILES = {BodyLod.DETAILED, BodyLod.MIDDLE, BodyLod.COARSE};
	private static final int DETAILED = 0, MIDDLE = 1, COARSE = 2;

	/** How bright a face turned fully away from the star still looks: a little, so night sides are not pure black. */
	static final float NIGHT_SIDE = 0.1f;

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
	private static final Map<Long, CompletableFuture<AsteroidLod>> CLUSTER_MODELS = new ConcurrentHashMap<>();
	/**
	 * Put in place of a model once its mesh is made: the mesh is what is drawn, and the models of every
	 * body and cluster kept as well took a couple of hundred megabytes. (A body's model is worked out
	 * again when its changed ground is to be laid over it.)
	 */
	private static final CompletableFuture<BodyLod> UPLOADED = CompletableFuture.completedFuture(null);
	private static final CompletableFuture<AsteroidLod> CLUSTER_UPLOADED = CompletableFuture.completedFuture(null);
	private static final Map<Long, Mesh> CLUSTER_MESHES = new ConcurrentHashMap<>();
	/** What has changed on each body's ground, by its index, as the server last said (see {@link dev.outercraft.lod.FarGround}). */
	private static final Map<Integer, int[]> GROUND_CHANGES = new ConcurrentHashMap<>();
	/** Bodies whose detailed model is to be patched again with what has changed on their ground, and the patches being worked out. */
	private static final Set<Integer> REMAKE = ConcurrentHashMap.newKeySet();
	private static final Map<Integer, CompletableFuture<BodyLod>> PATCHES = new ConcurrentHashMap<>();
	/** Meshes made again, freed at the next frame, once nothing drawn can still be using them. */
	private static final List<GpuBuffer> RETIRED = new ArrayList<>();
	/** For tests: how many times a body's detailed mesh has been made again with its changed ground. */
	public static volatile int groundRemade;

	/** Clusters of the asteroid belt smaller than this on the screen (radius, in pixels) are not drawn: the belt's band of specks stands for them. */
	private static final double SMALLEST_CLUSTER_PIXELS = 1.5;
	/** And smaller than this (likewise) they are drawn with their rocks as plain cubes. */
	private static final double TINY_CLUSTER_PIXELS = 12;
	/** The models of a cluster, by how many tiles there are along one side of each face of a rock. */
	private static final int[] CLUSTER_TILES = {AsteroidLod.DETAILED, AsteroidLod.COARSE, AsteroidLod.TINY};

	/** For tests: how many bodies the last frame drew, and how many of the belt's clusters, and of the rocks of the cluster the camera is in, how many were left to its real blocks. */
	public static volatile int bodiesDrawn, clustersDrawn, rocksLeftToBlocks;
	/** Of those, the bodies of the camera's own system (the rest are neighbors near enough, once the client knows them). */
	public static volatile int ownBodiesDrawn;

	/**
	 * @param tilesPerFace how many tiles face each of the six ways
	 * @param parts how many pieces each face's tiles are in, one after another, which can be drawn or left out one by one (a cluster's rocks)
	 */
	private record Mesh(GpuBuffer vertices, int tilesPerFace, double boundingRadius, int parts) {
	}

	/** One body or one cluster of rock to draw, and where it is from the camera, in the camera's map axes. */
	private record Draw(@Nullable BodySpec body, @Nullable OrbitingPlot plot, Vector3d center, double distance) {
	}

	private DistantBodies() {
	}

	/** Makes sure the pipeline is registered before the game first compiles its shaders. */
	public static void init() {
		WorldMemory.ofClient(DistantBodies::reset);
		FarGroundRenderer.init();
		BeltBand.init();
		CloudShellRenderer.init();
		FarAir.init();
	}

	/**
	 * The server has described a star system. The home system: make it current and start working out what each body
	 * looks like. Another (before arriving in it): keep it, for when the client is there ({@link #render}).
	 */
	public static void onUniverse(UniversePayload payload) {
		Universe system = payload.universe();

		if (!system.isHome()) {
			Universe.register(system);
			return;
		}

		reset();
		Universe.setCurrent(system);
		KnownGround.universe(Minecraft.getInstance(), Universe.layout());
		ready = true;
		drawing = Universe.layout();
		starTint = new Vector3f(1);

		for (BodySpec body : Universe.layout().bodies()) {
			request(body, COARSE);
		}
	}

	/** The system whose bodies are being drawn: the one the client is in ({@link ClientSystem}). */
	private static @Nullable Universe drawing;
	/** The color of its star's light (see {@link dev.outercraft.galaxy.StarColor}). */
	private static Vector3f starTint = new Vector3f(1);

	/**
	 * Arrived in another system: start on this one's bodies. What was drawn of it from outside is kept, so that coming
	 * in nothing is missing for a moment (Phase 7c.1); the last one's are let go of once no longer drawn
	 * ({@link #retireOtherSystems}). Render thread.
	 */
	private static void arrive(Universe system) {
		GroundRings.reset();
		drawnAround = 0;
		mappedAt = Long.MIN_VALUE;
		shadowGround = null;
		drawing = system;
		starTint = StarColor.tint(system);

		for (BodySpec body : system.bodies()) {
			request(body, COARSE);

			if (GROUND_CHANGES.containsKey(body.number())) {
				REMAKE.add(body.number());
			}
		}
	}

	/** Whether the server has told this client what the universe is (and how big), since joining. */
	public static boolean knowsUniverse() {
		return ready;
	}

	/** Left the world: forget the models and free the graphics memory. Render thread only. */
	private static void reset() {
		ready = false;
		MODELS.clear();
		MESHES.values().forEach(mesh -> mesh.vertices().close());
		MESHES.clear();
		CLUSTER_MODELS.clear();
		CLUSTER_MESHES.values().forEach(mesh -> mesh.vertices().close());
		CLUSTER_MESHES.clear();
		GROUND_CHANGES.clear();
		REMAKE.clear();
		PATCHES.clear();
		REMOTE_STARS.clear();
		STAR_SIZES.clear();
		GroundRings.reset();

		if (chunkMap != null) {
			chunkMap.close();
			chunkMap = null;
		}

		drawnAround = 0;
		mappedAt = Long.MIN_VALUE;
		shadowGround = null;
		// (A pack may ask in one of the game's own worlds, joined next.)
		cloudLight = CloudLight.EVEN;
		freeRetired();
		BeltBand.reset();
		CloudShellRenderer.reset();
		AtmosphereSky.reset();
	}

	/** The server says what is now shown of a body's changed ground (none: nothing changed, or all undone). Render thread. */
	public static void heardGround(int body, int[] changes) {
		if (changes.length == 0) {
			GROUND_CHANGES.remove(body);
		} else {
			GROUND_CHANGES.put(body, changes);
		}

		REMAKE.add(body);
	}

	/** For tests: what the server last said is shown of a body's changed ground. */
	public static int[] groundChanges(int body) {
		return GROUND_CHANGES.getOrDefault(body, new int[0]);
	}

	private static void freeRetired() {
		RETIRED.forEach(GpuBuffer::close);
		RETIRED.clear();
		GroundRings.releaseLetGo();
	}

	private static long key(BodySpec body, int model) {
		return (long) body.number() * TILES.length + model;
	}

	private static int system(long key) {
		return BodySpec.systemOf((int) Math.floorDiv(key, TILES.length));
	}

	private static void request(BodySpec body, int model) {
		MODELS.computeIfAbsent(key(body, model), k -> CompletableFuture.supplyAsync(() -> BodyLod.build(body, body.hasGround() ? TILES[model] : BodyLod.COARSE)));
	}

	/**
	 * Out between the stars (Phase 7c.1), how near a system's place (blocks out there) it is drawn as itself, from where
	 * the camera is, as if it were in it (out there is full size: see {@link dev.outercraft.universe.Interstellar}): fading
	 * out from {@link #systemsFade} to here, where the galaxy's sky has faded its star in as a point (see {@link GalaxySky}).
	 */
	public static double systemsDrawn() {
		return Interstellar.DRAWN_SPHERES * Universe.layout().geometry().spaceRadius();
	}

	public static double systemsFade() {
		return Interstellar.FADE_SPHERES * Universe.layout().geometry().spaceRadius();
	}

	/** For tests: how big the nearest star was drawn last frame (its radius, radians), and how many systems were drawn. */
	public static volatile double starAngularRadius;
	public static volatile int systemsDrawn;
	/** For tests: which way each other system's star was drawn last (from the camera, in its map's axes), by system. */
	public static final Map<Integer, Vector3d> REMOTE_STARS = new ConcurrentHashMap<>();
	/** For tests: how big (radius, radians) each system's star was drawn last, by system, the camera's own included. */
	public static final Map<Integer, Double> STAR_SIZES = new ConcurrentHashMap<>();
	/** The nearest star's size this frame so far. */
	private static double frameStarRadius;
	/** How strong the glows (and the belt) of the system being drawn are: less past its edge, and as it fades into the sky. */
	private static float haloFade = 1;
	/** Frames since systems no longer drawn were last let go of. */
	private static int sinceRetired;

	/** The parts of a frame's sky timed for the performance pass (see {@code Costs}). */
	static final Costs.Meter AIR_COST = ClientCosts.meter("frame sky: the air"),
			NEAR_COST = ClientCosts.meter("frame sky: other systems"),
			SYSTEM_COST = ClientCosts.meter("frame sky: own system"),
			RINGS_COST = ClientCosts.meter("frame sky: far ground"),
			PATCHES_COST = ClientCosts.meter("frame sky: far ground chosen"),
			CLUSTERS_COST = ClientCosts.meter("frame sky: clusters"),
			DRAW_COST = ClientCosts.meter("far ground draw calls");

	/** Called at the end of the game's own sky drawing. */
	public static void render(RenderTarget target) {
		Minecraft minecraft = Minecraft.getInstance();
		ClientLevel level = minecraft.level;
		bodiesDrawn = 0;
		ownBodiesDrawn = 0;
		groundRings = false;
		CloudShellRenderer.startFrame();
		FarAir.startFrame();
		ownGroundDrawn = false;
		COVERS.clear();
		clustersDrawn = 0;
		rocksLeftToBlocks = 0;
		shadowGround = null;
		frameStarRadius = 0;
		freeRetired();

		if (level == null || !ready || !UniverseDimension.is(level) || target.getColorTextureView() == null || target.getDepthTexture() == null) {
			return;
		}

		Vec3 camera = minecraft.gameRenderer.mainCamera().position();
		// Out between the stars (Phase 7c), past every star's sphere, the systems near enough to see, each as from inside
		// it; in a system, the system the camera is in, and its neighbors near enough to see (Phase 7c.3).
		boolean between = ClientSystem.interstellarAt(camera);
		Universe universe = ClientSystem.current();

		if (universe != drawing) {
			arrive(universe);
		}

		Frame frame = between ? null : universe.frameAt(camera.x, camera.y, camera.z);

		if (!between && frame == null) {
			return;
		}

		// The sky itself, by how much air each line of sight passes through (with a shader pack, laid over the pack's after the world, see SpaceBackdrop).
		if (!PackTargets.throughPack.getAsBoolean()) {
			long start = AIR_COST.start();
			AtmosphereSky.drawSky(target);
			AIR_COST.stop(start);
		}

		double t = UniverseClock.time(level) + minecraft.getDeltaTracker().getGameTimeDeltaPartialTick(true);
		int systems = 1;

		// Where the camera is between the stars: there, or as far from its system's star as it is.
		Vector3d eye = between ? new Vector3d(camera.x, camera.y, camera.z) : ClientSystem.betweenStars(camera, new Vector3d());

		long start = NEAR_COST.start();

		if (between) {
			systems = renderNear(target, level, camera, t, -1, null);
			NEAR_COST.stop(start);
		} else {
			// The neighbors first, being farther.
			// Seen through the camera's own map, which is turned from space's axes (a face's, and its body's spin).
			systems = 1 + (eye == null ? 0 : renderNear(target, level, new Vec3(eye.x, eye.y, eye.z), t, universe.system(), ClientSky.fromSpace(frame, t)));
			NEAR_COST.stop(start);
			start = SYSTEM_COST.start();
			renderSystem(target, level, universe, frame, camera, t, 1, false, null);
			SYSTEM_COST.stop(start);
		}

		haloFade = 1;
		starAngularRadius = frameStarRadius;
		systemsDrawn = systems;

		if (++sinceRetired >= 40) {
			sinceRetired = 0;
			retireOtherSystems(eye != null, eye == null ? camera : new Vec3(eye.x, eye.y, eye.z), universe);
		}

		GroundDraw rings = ringsToDraw;

		if (Haze.depths(level, minecraft.gameRenderer.mainCamera()) >= 1) {
			// Deep under a crust, past the last loaded chunks of a wide cavern: the dark its haze ends in. None of the sky, nor the far ground,
			// whose walls would be seen from within, as bright as by day. (Over a pack's picture, all of it, the haze is laid once it is done.)
			groundFar = 0;

			if (!PackTargets.throughPack.getAsBoolean()) {
				RenderSystem.getDevice().createCommandEncoder().clearColorTexture(target.getColorTexture(), new Vector4f(HORIZON, 1));
			}
		} else if (!ownGroundDrawn) {
			// (Drawn already, if anything stands in front of it: see drawInPatches.)
			drawOwnGround(target);
		}

		if (!COVERS.isEmpty()) {
			coverGround(target);
		}

		ringsToDraw = null;

		// (From space, none: the ground is past where the pack's shadows reach, and the whole planet in its shadow map shaded the side facing the star.)
		shadowGround = rings != null && !hideGround && PackTargets.throughPack.getAsBoolean() && rings.sections() >= 0 ? rings : null;
		shadowCamera = camera;

		// Off the ground (or its model not ready): its patches are let go of.
		if (!groundRings) {
			GroundRings.reset();
			cloudLight = CloudLight.EVEN;
		}
	}

	/** Draws the ground of the body the camera is at, if it is drawn in patches ({@link #ringsToDraw}). */
	private static void drawOwnGround(RenderTarget target) {
		GroundDraw rings = ringsToDraw;
		groundFar = 0;

		if (rings != null && !hideGround) {
			long start = RINGS_COST.start();
			drawRings(target, rings);
			RINGS_COST.stop(start);
		}
	}

	/** Whether that was drawn already this frame, before all else was. */
	private static boolean ownGroundDrawn;
	/**
	 * While what is drawn stands in front of that ground, seen from its space (its moon, its twin, a station: whatever is
	 * nearer than it): at its true distance, keeping its depths, as the ground does, so that what comes after (the
	 * planet's clouds) is hidden behind it. (The ground, drawn last, was drawn over it until 2026-12-22.)
	 */
	private static boolean overGround;
	/** While the same is drawn with a shader pack: it is noted here, to be told from the ground after ({@link #coverGround}). */
	private static boolean covering;
	private static final List<Cover> COVERS = new ArrayList<>();

	/** A body drawn in front of the ground, its place in the view at its true distance, how it is made round, and how far off its farthest side is. */
	private record Cover(Mesh mesh, Matrix4f modelView, GpuBufferSlice round, float farthest) {
	}

	/**
	 * With a shader pack, what stands in front of the ground of the planet the camera is at, seen from its space, is in the
	 * picture laid over the pack's sky once it is done, but that ground is the pack's, drawn as its terrain. So where the
	 * one is in front of the other its depths go over the ground's in the pack's depth, and the same into the picture's own:
	 * wherever the two are still the same in the end, the picture is laid over what the pack has there (see
	 * {@link SpaceBackdrop}).
	 */
	private static void coverGround(RenderTarget picture) {
		RenderTarget world = PackTargets.world.apply(Minecraft.getInstance().gameRenderer.mainRenderTarget());
		RenderSystem.AutoStorageIndexBuffer quadIndices = RenderSystem.getSequentialBuffer(PrimitiveTopology.QUADS);

		for (Cover cover : COVERS) {
			// (The camera's far plane takes it in, as it does the ground: see FarGroundRenderer.groundFar.)
			groundFar = Math.max(groundFar, cover.farthest());
		}

		for (RenderTarget into : List.of(picture, world)) {
			for (Cover cover : COVERS) {
				int indices = cover.mesh().tilesPerFace() * 6 * CubeFace.ALL.length;

				try (RenderPass pass = RenderSystem.getDevice().createCommandEncoder()
						.createRenderPass(() -> "OuterCraft bodies before the ground", into.getColorTextureView(), Optional.empty(), into.getDepthTextureView(), OptionalDouble.empty())) {
					pass.setPipeline(RenderSystem.getCompiledPipeline(PackTargets.pipeline(COVER, into)));
					RenderSystem.bindDefaultUniforms(pass);
					pass.setVertexBuffer(0, cover.mesh().vertices().slice());
					pass.setIndexBuffer(quadIndices.getBuffer(indices), quadIndices.type());
					pass.setUniform("DynamicTransforms", RenderSystem.getDynamicUniforms().writeTransform(cover.modelView(), new Vector4f(1), new Vector3f(), new Matrix4f().m00(0).m30(0).m31(0)));
					pass.setUniform(RoundUniforms.NAME, cover.round());
					pass.drawIndexed(indices, 1, 0, 0, 0);
				}
			}
		}

		COVERS.clear();
	}

	/**
	 * From a place between the stars: each system near enough but {@code own}, that the client knows, drawn as from
	 * inside it (the camera's place from its star's), its star tinted as its own; farthest first. How many were drawn.
	 * {@code turn} is from space's axes to the camera's map's, if they are not the same (from inside a system).
	 */
	private static int renderNear(RenderTarget target, ClientLevel level, Vec3 camera, double t, int own, @Nullable Matrix3d turn) {
		Universe home = Universe.layout();
		Interstellar map = Interstellar.of(home);
		List<double[]> near = new ArrayList<>();
		Vector3d place = new Vector3d();
		double drawn = systemsDrawn();

		map.near(camera.x, camera.y, camera.z, drawn, i -> {
			double d = map.place(i, place).distance(camera.x, camera.y, camera.z);

			if (i != own && d < drawn && home.known(i) != null) {
				near.add(new double[] {i, d});
			}
		});

		near.sort(Comparator.comparingDouble((double[] n) -> n[1]).reversed());
		Vector3f ownTint = starTint;

		for (double[] n : near) {
			Universe system = home.known((int) n[0]);

			if (system == null) {
				continue;
			}

			BodySpec star = system.star();
			Vector3d eye = new Vector3d(camera.x, camera.y, camera.z).sub(map.place((int) n[0], place));
			Vector3d virtual = star.spaceTransform().bodyToPlot(eye, new Vector3d());
			Vector3d middle = star.spaceTransform().bodyToPlot(new Vector3d(), new Vector3d());
			Frame frame = system.frameAt(middle.x, middle.y, middle.z);

			if (frame == null) {
				continue;
			}

			starTint = StarColor.tint(system);
			float fade = (float) (1 - GalaxySky.skyShare(n[1] / map.blocksPerParsec(), true));
			renderSystem(target, level, system, frame, new Vec3(virtual.x, virtual.y, virtual.z), t, fade, true, turn);
		}

		starTint = ownTint;
		return near.size();
	}

	/**
	 * Lets go of the models of systems no longer drawn: in a system, all but its own; out between the stars, all but those
	 * a little farther than drawn (so as not to make them again going back and forth at the edge of that).
	 */
	private static void retireOtherSystems(boolean between, Vec3 camera, Universe universe) {
		IntOpenHashSet keep = new IntOpenHashSet();
		keep.add(universe.system());

		if (between) {
			Interstellar map = Interstellar.of(Universe.layout());
			Vector3d place = new Vector3d();

			map.near(camera.x, camera.y, camera.z, 1.5 * systemsDrawn(), i -> {
				if (map.place(i, place).distance(camera.x, camera.y, camera.z) < 1.5 * systemsDrawn()) {
					keep.add(i);
				}
			});
		}

		for (Long key : List.copyOf(MESHES.keySet())) {
			if (!keep.contains(system(key))) {
				Mesh mesh = MESHES.remove(key);
				MODELS.remove(key);

				if (mesh != null) {
					RETIRED.add(mesh.vertices());
				}
			}
		}

		MODELS.keySet().removeIf(key -> !keep.contains(system(key)));
		CloudShellRenderer.keepOnly(body -> keep.contains(body.system()));
	}

	/**
	 * What is the same for all that is drawn of one system in a frame.
	 *
	 * @param camera where it is seen from, in the frame's map
	 * @param remote whether it is another system than the one the camera is in
	 * @param spaceToMap turns space's fixed axes into the camera's map's, which turns with its body (as they are drawn: see {@link ClientSky#fromSpace})
	 * @param star its star, where it is known
	 * @param starHidden how much of the star is hidden from the camera
	 * @param night how dark the sky behind the bodies is: 0 by day, 1 at night
	 * @param space how far out of the air the camera is
	 * @param view what the camera sees
	 */
	private record Scene(RenderTarget target, ClientLevel level, Universe universe, Frame frame, Vec3 camera, double t, boolean remote, Matrix3d spaceToMap,
			double pixelsPerRadian, @Nullable Draw star, double starHidden, float night, float space, View view) {
		/** How dark it is behind what is drawn: in space, or under a night's sky. */
		float dark() {
			return Math.max(night, space);
		}

		/** Which of a body's models it is drawn from: with as few tiles as don't show it. */
		int model(Draw draw) {
			BodySpec body = draw.body();

			if (!body.hasGround()) {
				return COARSE;
			}

			if (body == frame.body()) {
				return DETAILED;
			}

			// (What has changed on its ground is laid over the detailed one only.)
			return body.halfWidth() * Math.sqrt(3) < COARSE_BELOW * draw.distance() ? COARSE
					: 2.0 * body.halfWidth() / BodyLod.MIDDLE / draw.distance() * view.pixels() < MIDDLE_PIXELS && !GROUND_CHANGES.containsKey(body.number()) ? MIDDLE : DETAILED;
		}

		/** Against a dark sky from the ground, the eye opens up and moons look bright; in space, things look as they are. */
		float exposure() {
			return 1 + EXPOSURE_BOOST * night * (1 - space);
		}
	}

	/**
	 * What the camera sees, as the sky is drawn.
	 *
	 * @param sides its view, for places from the camera along its map's axes
	 * @param pixels how many pixels one radian covers in the middle of it, as it is now (through a spyglass, many)
	 */
	private record View(FrustumIntersection sides, double pixels) {
		static View now(Minecraft minecraft) {
			Matrix4f projection = FarGroundRenderer.projection(minecraft.gameRenderer.mainCamera());
			double pixels = minecraft.getWindow().getHeight() / 2.0 * Math.abs(projection.m11());
			return new View(new FrustumIntersection(projection.mul(RenderSystem.getModelViewMatrixCopy())), pixels);
		}

		/** Whether any of what goes so far out from a place may be in it, with some room to spare. */
		boolean sees(Vector3d center, double out) {
			double near = DRAW_DISTANCE / Math.max(center.length(), 1e-9);
			return near * out >= DRAW_DISTANCE || sides.testSphere((float) (center.x * near), (float) (center.y * near), (float) (center.z * near), (float) (near * out + DRAW_DISTANCE / 10));
		}
	}

	/**
	 * How one body is seen in a scene.
	 *
	 * @param onFace whether the camera stands on it: its model is the far-off ground, with no glow round it, no haze over it, and in the
	 *     same light as where we stand
	 * @param ground whether its ground is drawn as from the ground: from there, and from above it, in its space. (In blocks, coarser the
	 *     farther they are, so that going up into space it does not turn into its model, nor the real ground below into a patch of its
	 *     own: Phase 6m, asked for on 2026-12-08.)
	 * @param shadow how much of the starlight other bodies keep from it
	 * @param bodyToMap turns its own axes into the camera's map's (for the ground underfoot, that is exactly the map's own turn)
	 * @param lightFrom which way the star is from it, in space's axes; null for the star itself
	 * @param lightInBody the same in its own axes
	 * @param nightSide how bright its faces turned away from the star look
	 */
	private record Shown(Draw draw, Mesh mesh, boolean onFace, boolean ground, Eclipses.Shadow shadow, Matrix3d bodyToMap, @Nullable Vector3d lightFrom,
			@Nullable Vector3d lightInBody, float nightSide) {
		/** Where the camera is from its center, in its own axes. */
		Vector3d eye() {
			return new Matrix3d(bodyToMap).transpose().transform(new Vector3d(draw.center()).negate());
		}
	}

	/**
	 * Draws one system's bodies, belt and clusters round a camera in one of its frames: the system the camera is in, or
	 * from out between the stars ({@code remote}: a camera's place in its star's space, as far out as it is, with no
	 * clusters), each glow as strong as {@code fade} times its light there.
	 */
	private static void renderSystem(RenderTarget target, ClientLevel level, Universe universe, Frame frame, Vec3 camera, double t, float fade, boolean remote,
			@Nullable Matrix3d turn) {
		Minecraft minecraft = Minecraft.getInstance();
		// Where things are is worked out in space's fixed axes; the camera's map turns with its body. (Another system seen
		// from inside one: its star's space has space's axes, the camera's map those of where the camera really is.)
		Matrix3d spaceToMap = turn != null ? new Matrix3d(turn) : ClientSky.fromSpace(frame, t);
		RoundView round = remote ? null : RoundView.now();
		double pixelsPerRadian = pixelsPerRadian(minecraft);
		List<Draw> draws = placed(universe, frame, camera, t, remote, turn, spaceToMap, pixelsPerRadian);
		Draw star = draws.stream().filter(d -> d.body() != null && d.body().isStar()).findFirst().orElse(null);
		noteStar(universe, star, fade, remote);
		// How much of the star is hidden from the camera: a body passing in front of it (drawn over it, being
		// nearer) also takes away its glare. (From another system, seen from its star's own space, never any.)
		Vec3 eye = round == null ? camera : round.skyCamera();
		double starHidden = remote ? 0 : Eclipses.hidden(universe, frame.body(), frame.plotToSpace(new Vector3d(eye.x, eye.y, eye.z), t, new Vector3d()), t);
		float night = 1 - Math.clamp(Math.max(SKY.x, Math.max(SKY.y, SKY.z)) / 0.6f, 0, 1);
		float space = spaceness(level, minecraft.gameRenderer.mainCamera());
		Scene scene = new Scene(target, level, universe, frame, camera, t, remote, spaceToMap, pixelsPerRadian, star, starHidden, night, space, View.now(minecraft));

		// The belt's band of specks is behind everything else.
		if (star != null) {
			BeltBand.render(target, universe, star.center(), spaceToMap, t, scene.dark() * haloFade, pixelsPerRadian);
		}

		// Shooting stars, high in the air, seen only from under it at night.
		if (!remote) {
			ShootingStars.render(target, night * (1 - space), minecraft.getDeltaTracker().getGameTimeDeltaPartialTick(true));
		}

		int drawn = 0, clusters = 0;

		for (Draw draw : draws) {
			if (draw.plot() != null) {
				long start = CLUSTERS_COST.start();
				clusters += drawCluster(scene, draw) ? 1 : 0;
				CLUSTERS_COST.stop(start);
			} else {
				drawn += drawWorld(scene, draw) ? 1 : 0;
			}
		}

		overGround = false;
		covering = false;
		bodiesDrawn += drawn;
		clustersDrawn += clusters;

		if (!remote) {
			ownBodiesDrawn = drawn;
		}
	}

	/**
	 * Where a system's bodies and clusters are from the camera, in its map's axes, farthest first. Over a planet drawn as a ball, as seen
	 * from its place on that; but the planet itself, whose places are moved to where they are drawn as it is, and the plot the
	 * camera is in, where they are.
	 *
	 * @param turn from space's axes to the camera's map's, for another system seen from inside one; else null
	 */
	private static List<Draw> placed(Universe universe, Frame frame, Vec3 camera, double t, boolean remote, @Nullable Matrix3d turn, Matrix3d spaceToMap, double pixelsPerRadian) {
		FaceTransform map = frame.transform();
		RoundView round = remote ? null : RoundView.now();
		Vec3 from = round == null ? camera : round.skyCamera();
		Matrix3d turned = round == null ? turn : round.skyTurn(), there = round == null ? spaceToMap : frame.fromSpace(t, new Matrix3d());
		// The camera as placed for such a turn: the frame's middle seen from it turned too.
		Vector3d seen = turned == null ? null : turned.transform(new Vector3d(map.originX() - from.x, map.originY() - from.y, map.originZ() - from.z));
		Vec3 placing = seen == null ? camera : new Vec3(map.originX() - seen.x, map.originY() - seen.y, map.originZ() - seen.z);
		// Where the camera's map has its middle, from its body: an orbiting plot's place on its orbit, otherwise the body's center.
		Vector3d mapMiddle = frame.originInSpace(t, new Vector3d());
		List<Draw> draws = new ArrayList<>();

		for (BodySpec body : universe.bodies()) {
			Vector3d offset = new Vector3d();
			universe.relativeState(body, frame.body(), t, offset, null);
			boolean own = round != null && body == frame.body();
			Vector3d center = fromCamera(offset.sub(mapMiddle), own ? there : spaceToMap, map, own ? camera : placing);
			draws.add(new Draw(body, null, center, center.length()));
		}

		Vector3d framePlace = new Vector3d();
		universe.stateOf(frame.body(), t, framePlace, null);

		// From out between the stars, no clusters: they are far too small to see from past a system's edge.
		for (OrbitingPlot plot : remote ? List.<OrbitingPlot>of() : universe.plots()) {
			Vector3d offset = new Vector3d();
			universe.stateOf(plot, t, offset, null);
			boolean own = round != null && plot.equals(frame.plot());
			Vector3d center = fromCamera(offset.sub(framePlace).sub(mapMiddle), own ? there : spaceToMap, map, own ? camera : placing);
			double distance = center.length();

			if (plot.equals(frame.plot()) || plot.buildRadius() / Math.max(distance, 1e-9) * pixelsPerRadian >= SMALLEST_CLUSTER_PIXELS) {
				draws.add(new Draw(null, plot, center, distance));
			}
		}

		draws.sort(Comparator.comparingDouble(Draw::distance).reversed());
		return draws;
	}

	/** Notes where a system's star is and how wide it looks from here, and how strong the glows of its system are by that ({@link #haloFade}). */
	private static void noteStar(Universe universe, @Nullable Draw star, float fade, boolean remote) {
		if (star == null) {
			haloFade = fade;
			return;
		}

		if (remote) {
			REMOTE_STARS.put(universe.system(), new Vector3d(star.center()).normalize());
		}

		double radius = Eclipses.radius(star.body()) / Math.max(star.distance(), 1e-9);
		STAR_SIZES.put(universe.system(), radius);
		frameStarRadius = Math.max(frameStarRadius, radius);
		// Past the system's edge (seen from out between the stars), its light falls off as the square of the distance, from
		// as it is at the edge; nearer, as it always was.
		double edge = universe.geometry().spaceRadius();
		haloFade = fade * (float) Math.min(1, edge * edge / (star.distance() * star.distance()));
	}

	/**
	 * Draws a star, planet or moon: the glow round it, its model or its ground, and its clouds.
	 *
	 * @return whether it was drawn (not while its model is still being worked out)
	 */
	private static boolean drawWorld(Scene scene, Draw draw) {
		BodySpec body = draw.body();
		boolean here = body == scene.frame().body();
		// (A star with ground shows it, as a planet does: Phase 7d. While one model is worked out, another stands in for it.)
		int model = scene.model(draw);
		Mesh mesh = meshFor(body, model);

		if (mesh == null && model != COARSE) {
			mesh = MESHES.containsKey(key(body, MIDDLE)) ? MESHES.get(key(body, MIDDLE)) : MESHES.containsKey(key(body, DETAILED)) ? MESHES.get(key(body, DETAILED)) : meshFor(body, COARSE);
		}

		if (mesh == null) {
			return false;
		}

		// Planets and moons seen from here as less than a pixel across (all of another system's, from inside one):
		// nothing to see but a pixel coming and going, and their draws (six faces each, a glow round them) cost the
		// client as much as the rest of the sky (the performance pass, 2026-12-19). Stars are always drawn. (Counted as
		// drawn, as small as they are.)
		if (!body.isStar() && !here && mesh.boundingRadius() / Math.max(draw.distance(), 1e-9) * scene.pixelsPerRadian() < 0.5) {
			return true;
		}

		Shown shown = shown(scene, draw, mesh);

		if (!shown.ground()) {
			drawGlow(scene, shown);
		}

		// What is out of the camera's view, its clouds too: only the glow round it, which goes farther, may not be.
		if (!here && !body.isStar() && !scene.view().sees(draw.center(), mesh.boundingRadius() * 1.5)) {
			return true;
		}

		if (!shown.ground() || !drawInPatches(scene, shown)) {
			if (body.isStar() && !shown.onFace()) {
				drawDisk(scene, shown);
			} else {
				drawModel(scene, shown);
			}
		}

		// (Standing on it, they are drawn at their true size instead.)
		if (!body.isStar() && !shown.onFace()) {
			drawClouds(scene, shown);
		}

		return true;
	}

	private static Shown shown(Scene scene, Draw draw, Mesh mesh) {
		BodySpec body = draw.body();
		Frame frame = scene.frame();
		double t = scene.t();
		boolean here = body == frame.body(), onFace = here && frame.isFace(), ground = onFace || here && frame.isSpace() && body.hasSurface() && !body.isStar();
		Vector3d sun = new Vector3d();
		scene.universe().stateOf(body, t, sun, null);
		sun.negate();
		Vector3d lightFrom = body.isStar() || sun.lengthSquared() == 0 ? null : sun.normalize();
		Eclipses.Shadow shadow = body.isStar() ? Eclipses.Shadow.NONE : ground ? new Eclipses.Shadow(scene.starHidden(), 0) : Eclipses.shadowOn(scene.universe(), body, t);
		// A body in front of the star shows us its night side against the star's glow: black, not the
		// faint glow night sides usually get.
		Draw star = scene.star();
		double inFront = star == null || body.isStar() || ground ? 0 : Eclipses.hiddenBy(star.center(), Eclipses.radius(star.body()), draw.center(), Eclipses.radius(body));
		float nightSide = (float) (NIGHT_SIDE * (1 - 0.9 * inFront)) + (ground ? 0 : SHINE_BACK * closeBy(draw) * (1 - scene.dark()));
		RoundView round = scene.remote() || !here ? null : RoundView.now();
		Matrix3d bodyToMap = round != null ? new Matrix3d(round.mapToBody()).transpose() : new Matrix3d(scene.spaceToMap()).mul(body.spin().toSpace(t, new Matrix3d()));
		return new Shown(draw, mesh, onFace, ground, shadow, bodyToMap, lightFrom,
				lightFrom == null ? null : body.spin().toBody(lightFrom, t, new Vector3d()), nightSide);
	}

	/**
	 * The glow round a body seen from off it: a star's shine, and its flares rising off its edge (Phase 7d); another planet's air, from near
	 * enough, in place of the faint glow round it (the air of the one the camera is at is drawn with the sky, see {@link AtmosphereSky}).
	 */
	private static void drawGlow(Scene scene, Shown shown) {
		Draw draw = shown.draw();
		BodySpec body = draw.body();
		Vector3d lightFrom = shown.lightFrom();
		boolean here = body == scene.frame().body();
		float dark = scene.dark(), air = here || shown.lightInBody() == null ? 0 : FarAir.strength(body, draw.distance());
		RoundView round = here && !scene.remote() ? RoundView.now() : null;
		// (Round a ball, not as far out as a cube's corners reach.)
		double ball = round != null ? round.picture().amount() : RoundView.isBall(body) ? 1 : 0;
		drawHalo(scene.target(), round == null ? draw.center() : new Vector3d(draw.center()).lerp(round.middle(), ball), shown.mesh().boundingRadius() * Mth.lerp(ball, 1, RoundShape.BALL / Math.sqrt(3)), body.isStar(), lightFrom == null ? null : scene.spaceToMap().transform(new Vector3d(lightFrom)),
				dark * (1 - air), body.isStar() ? scene.starHidden() : shown.shadow().hidden());

		if (air > 0) {
			FarAir.draw(scene.target(), scene.level(), body, draw.center(), shown.bodyToMap(), shown.lightInBody(), air, (float) (1 - shown.shadow().hidden()), dark, haze(draw));
		}

		if (body.isStar()) {
			StarFlares.draw(scene.target(), draw.center(), body.halfWidth() * 1.25, body.seed(), scene.t(), (float) (1 - 0.8 * scene.starHidden()) * haloFade,
					new Vector3f(1.0f, 0.62f, 0.3f).mul(starTint));
		}
	}

	/**
	 * The ground of the body the camera is at, in patches finer the nearer they are: drawn last of all, at their true distances (see
	 * {@link FarGroundRenderer#drawRings}); or at once, seen from its space, for what is nearer to be drawn over it.
	 *
	 * @return whether they are ready; while they are not, its model stands in for them
	 */
	private static boolean drawInPatches(Scene scene, Shown shown) {
		Minecraft minecraft = Minecraft.getInstance();
		ClientLevel level = scene.level();
		Vec3 camera = scene.camera();
		BodySpec body = shown.draw().body();
		boolean onFace = shown.onFace();
		int renderDistance = minecraft.options.getEffectiveRenderDistance();
		long start = PATCHES_COST.start();

		if (onFace) {
			drawnSections(level, camera, renderDistance);
		} else {
			// (Joined in space: the map is bound, though nothing in it is asked.)
			ensureMap(level);
		}

		Vector3d eye = shown.eye();
		// (Where the game tells which chunks it has built, patches are left out one by one as theirs are.)
		List<GroundRings.Piece> pieces = GroundRings.pieces(body, eye,
				onFace && DrawnSections.KNOWN ? Math.max(0, loadedChunks(minecraft, level) - 2) * 16f : realGround(level, shown), GROUND_CHANGES.get(body.number()));
		groundRings = true;

		if (pieces == null) {
			PATCHES_COST.stop(start);
			return false;
		}

		// Where in its section the camera is, in its face's map: the game draws the loaded chunks' sections by how far they are from the camera's.
		Vector3f inSection = new Vector3f((float) (camera.x - Math.floor(camera.x / 16) * 16), (float) (camera.y - Math.floor(camera.y / 16) * 16),
				(float) (camera.z - Math.floor(camera.z / 16) * 16));
		// From space, the face under the camera counts as its own, and nothing is drawn by the game (no sections: -1).
		CubeFace own = onFace ? scene.frame().face() : CubeFace.owner(eye.x, eye.y, eye.z);
		ringsToDraw = new GroundDraw(body, pieces, shown.draw().center(), shown.mesh().boundingRadius(), shown.bodyToMap(), shown.lightInBody(), own,
				onFace ? renderDistance : -1, inSection, (int) Math.floor(camera.y / 16) - level.getMinSectionY(), cameraDaylight(body, own, eye, shown.lightInBody()),
				FaceBlend.band(body), PlanetTerrain.of(body).solidWithin() - CORE_MARGIN);
		cloudLight = cloudLight(body, own, eye, shown.lightInBody());
		PATCHES_COST.stop(start);

		// From its space, what is nearer than it is in front of it, and is drawn after it.
		// (Also while the ground is hidden for a test: else its clouds were drawn over what is nearer.)
		if (!onFace) {
			if (PackTargets.throughPack.getAsBoolean()) {
				covering = SpaceBackdrop.ownPicture();
			} else {
				drawOwnGround(scene.target());
				ownGroundDrawn = true;
				overGround = true;
			}
		}

		return true;
	}

	/**
	 * How far round the camera the loaded chunks are the ground, standing on it (else 0): its model is left out of them, where its coarse
	 * tiles (a hilltop sampled every so many blocks) could stand above the real ground behind a crest and show over it. Only as far as
	 * they are all drawn yet, though: while they arrive, the far ground stands in for them.
	 */
	private static float realGround(ClientLevel level, Shown shown) {
		return shown.onFace() ? Math.max(0, Math.min(loadedChunks(Minecraft.getInstance(), level), drawnAround) - 2) * 16f : 0;
	}

	/**
	 * A star seen from off it (asked for on 2026-12-19): from afar its disk is all shine, its ground coming out
	 * from behind it only on the way in (by the ground, its glare takes over: see {@link StarGlare}).
	 */
	private static void drawDisk(Scene scene, Shown shown) {
		Draw draw = shown.draw();
		double halfWidth = draw.body().halfWidth();
		float shine = shine(draw.distance() / halfWidth);
		// From afar its disk is white-hot, as bright as its glare's middle round it (which adds up past white): tinted
		// as its surface was, it showed as a dark spot in the middle of its glare, once cut round (2026-12-20: "stars
		// now have a dark circle in the center of them"); its tint is its glare's. Close in, its surface's color.
		Vector3f glow = shineColor(shine, starTint).max(haze(draw));
		// And round: past the edge of a ball within its ground, cut away, all of it from afar, less on the way in (its
		// ground's bounds coming out from behind its shine as it does): its blocky outline, a square or a six-sided
		// one with mountains along its edges, flat with shine, showed from afar until 2026-12-20 ("still show the
		// surface of the sun from far away", from other systems' planets, whose stars are nearer than Lantern is).
		double round = shine < 0.05f ? 0 : ROUND * (RoundView.isBall(draw.body()) ? RoundShape.BALL : 1) * halfWidth / (shine * shine);
		drawBody(scene.target(), shown.mesh(), draw.center(), shown.bodyToMap(), null, new Vector3f(1), 0, glow, 1, null, 0, true, 0, round, ball(scene, draw.body()));

		if (!scene.remote()) {
			starShine = shine;
		}
	}

	/** A body's model, lit as it is; or while the ground's patches are not ready, for the ground (see {@link #drawInPatches}). */
	private static void drawModel(Scene scene, Shown shown) {
		Minecraft minecraft = Minecraft.getInstance();
		Draw draw = shown.draw();
		BodySpec body = draw.body();
		boolean ground = shown.ground();
		// A star's far ground, from its own: its lava sea's glow, as far as it goes (Phase 7d).
		boolean lavaSea = shown.onFace() && body.isStar();
		// The far-off ground, beyond the loaded chunks, is hidden by a hothouse's haze as much as their edge is. (Drawn in patches, by how far off
		// each part of it is, as they are: see far_ground.fsh.)
		float hazed = shown.onFace() ? Haze.over(scene.level(), minecraft.gameRenderer.mainCamera(), loadedChunks(minecraft, scene.level()) * 16.0) : 0;
		drawBody(scene.target(), shown.mesh(), draw.center(), shown.bodyToMap(), shown.lightInBody(), lavaSea ? new Vector3f(LAVA_SEA) : sunlight(shown.shadow()), shown.nightSide(),
				ground ? new Vector3f(HORIZON).mul(hazed) : hazeOver(draw), ground ? 1 - hazed : body.isStar() ? 1 : scene.exposure(), null, realGround(scene.level(), shown), lavaSea,
				body.isStar() ? 0 : FaceBlend.band(body), 0, ball(scene, body));
	}

	/** What a body's places are moved by to be drawn as a ball, if they are: laid as it is on the one the camera is at. */
	private static GpuBufferSlice ball(Scene scene, BodySpec body) {
		return !RoundView.isBall(body) ? RoundUniforms.none() : body == scene.frame().body() && !scene.remote() ? RoundUniforms.ofBody() : RoundUniforms.ofBody(RoundPictures.shape(body));
	}

	/** A body's clouds over it, lit as it is; at their true size over the ground of the one the camera is above. */
	private static void drawClouds(Scene scene, Shown shown) {
		Draw draw = shown.draw();
		BodySpec body = draw.body();
		Vector3d center = draw.center();

		// (Coming to a planet, its clouds go on being drawn as from afar until they are made as they are seen from near.)
		if (shown.ground() && CloudShellRenderer.readyFromNear(body)) {
			CloudShellRenderer.fromSpace(body, center, shown.bodyToMap());

			if (overGround) {
				CloudShellRenderer.renderFromSpaceNow(scene.camera());
			}

			return;
		}

		float shrink = (float) Math.min(1, DRAW_DISTANCE / (center.length() + shown.mesh().boundingRadius()));
		Matrix4f modelView = RenderSystem.getModelViewMatrixCopy().translate((float) center.x * shrink, (float) center.y * shrink, (float) center.z * shrink)
				.scale(shrink).mul(new Matrix4f().set(ClientSky.toFloat(shown.bodyToMap())));
		CloudShellRenderer.renderFar(scene.target(), body, modelView, shown.eye(), shown.lightInBody(), sunlight(shown.shadow()), 1 - NIGHT_SIDE, shown.nightSide(), scene.exposure(),
				hazeOver(draw));
	}

	/** How the star lights the clouds of the body underfoot, against the daylight at the camera, which the game gives its clouds' color by (see CloudShellRenderer). */
	private static CloudLight cloudLight = CloudLight.EVEN;

	public static CloudLight cloudLight() {
		return cloudLight;
	}

	private static CloudLight cloudLight(BodySpec body, CubeFace own, Vector3d eye, @Nullable Vector3d sun) {
		if (sun == null) {
			return CloudLight.EVEN;
		}

		FaceBlend.Weights mix = FaceBlend.at(body, own, eye.x, eye.y, eye.z, new FaceBlend.Weights());
		RoundView round = RoundView.now();
		double camera = 0;

		for (int i = 0; i < mix.count; i++) {
			Vector3d up = round != null ? round.up(own, eye) : SolarTime.up(body, mix.faces[i], eye.x, eye.y, eye.z, sun, new Vector3d());
			camera += mix.shares[i] * CloudLight.byTheGame(up.dot(sun));
		}

		return CloudLight.against(camera, new Vector3d(sun), body.halfWidth(), GravityField.blend(body, eye.x, eye.y, eye.z), NIGHT_SIDE);
	}

	/**
	 * How the game's lightmap (at the usual Brightness) brightens open ground round sunrise, against noon, by how high the star
	 * stands over it (the sine of its height): as bright as by night up to a point, as at noon past another, and between them
	 * about evenly brighter. (Its clouds: {@link CloudLight#byTheGame}.)
	 */
	private static double daybreak(double height) {
		return 0.36 + 0.64 * Math.clamp((height + 0.29) / 0.48, 0, 1);
	}

	/**
	 * How lit the camera's lightmap has the ground, as a face is ({@link FarGroundRenderer#lit}): its day is that of its up,
	 * which turns from its face's toward the star as it goes up (see {@code SolarTime.up}), so that high up
	 * and in space it is noon. Each face of the ground is lit against it by how lit it is itself, so that
	 * going up, the ground below keeps its own day and night, with no jump where the face's map ends
	 * (found on 2026-12-08: from space, the ground beneath turned from day to night at once).
	 */
	private static double cameraDaylight(BodySpec body, CubeFace own, Vector3d eye, @Nullable Vector3d sun) {
		if (sun == null) {
			return 1;
		}

		// Mixed across an edge as the game's daylight there is (see FaceBlend and DayLayers), so that the far ground by
		// the camera is lit as the real ground round it is.
		FaceBlend.Weights mix = FaceBlend.at(body, own, eye.x, eye.y, eye.z, new FaceBlend.Weights());
		double light = 0;

		for (int i = 0; i < mix.count; i++) {
			light += mix.shares[i] * daylightOver(body, mix.faces[i], eye, sun);
		}

		return light;
	}

	/**
	 * The same at a place over a face, by its own daylight alone. Round sunrise the game's daylight comes up faster than a face
	 * turning to the star is lit, so it counts as much more there as it would brighten what is below: by night that is never
	 * brighter from high up than from low down. (On the way up, as the daylight round the camera turned to noon, the ground
	 * below was twice as bright for some blocks, until 2026-12-22.)
	 */
	private static double daylightOver(BodySpec body, CubeFace face, Vector3d place, Vector3d sun) {
		double there = SolarTime.up(body, face, place.x, place.y, place.z, sun, new Vector3d()).dot(sun);
		double below = face.normalX() * sun.x + face.normalY() * sun.y + face.normalZ() * sun.z;
		return Math.max(NIGHT_SIDE + (1 - NIGHT_SIDE) * Math.max(0, there), lit(face, sun) * daybreak(there) / daybreak(below));
	}

	/**
	 * How much of a face's own daylight at a place over it reaches its ground, 0 to 1, as the far ground is lit: all of it
	 * from low down, and by day with the star overhead; the less the darker it is on the ground, from high up, where the
	 * daylight turns to space's noon. For the loaded chunks (see {@code FaceLightmaps}).
	 *
	 * @param place in the body's axes, from its center
	 * @param sun which way the star is, in the body's axes
	 */
	public static double groundShare(BodySpec body, CubeFace face, Vector3d place, Vector3d sun) {
		return Math.min(1, lit(face, sun) / daylightOver(body, face, place, sun));
	}

	/** Lets go of a vertex buffer at the start of the next frame, once nothing drawn can still be using it. */
	static void retire(GpuBuffer buffer) {
		RETIRED.add(buffer);
	}

	/** An offset from the camera map's middle, in space's axes, as a position from the camera in the map's axes. Turns {@code offset} into the result. */
	private static Vector3d fromCamera(Vector3d offset, Matrix3d spaceToMap, FaceTransform map, Vec3 camera) {
		return spaceToMap.transform(offset).add(map.originX() - camera.x, map.originY() - camera.y, map.originZ() - camera.z);
	}

	/** How many pixels of the screen's height one radian of the view covers, at the middle of the screen. */
	private static double pixelsPerRadian(Minecraft minecraft) {
		double fov = Math.toRadians(minecraft.options.fov().get());
		return minecraft.getWindow().getHeight() / 2.0 / Math.tan(fov / 2);
	}

	/**
	 * One of the asteroid belt's clusters, lit by the star from wherever it is: no glow round it, no
	 * eclipses. Inside one, its rocks wholly within the chunks the client has are left to their real
	 * blocks, so a tunnel dug through one shows what is beyond, not its model.
	 *
	 * @return whether it was drawn
	 */
	private static boolean drawCluster(Scene scene, Draw draw) {
		OrbitingPlot plot = draw.plot();
		boolean inside = plot.equals(scene.frame().plot());
		int model = inside || plot.buildRadius() >= COARSE_BELOW * draw.distance() ? 0 : plot.buildRadius() / draw.distance() * scene.view().pixels() >= TINY_CLUSTER_PIXELS ? 1 : 2;
		Mesh mesh = clusterMesh(plot, model);

		if (mesh == null && model == 0) {
			mesh = clusterMesh(plot, 1);
		}

		if (mesh == null) {
			return false;
		}

		// (Out of the camera's view: counted as drawn, as if it were seen.)
		if (!inside && !scene.view().sees(draw.center(), mesh.boundingRadius())) {
			return true;
		}

		Vector3d sun = new Vector3d();
		scene.universe().stateOf(plot, scene.t(), sun, null);
		sun.negate().normalize();
		boolean[] left = inside ? rocksInLoadedChunks(scene.level(), plot) : null;
		Matrix3d toMap = inside && RoundView.now() != null ? scene.frame().fromSpace(scene.t(), new Matrix3d()) : scene.spaceToMap();
		drawBody(scene.target(), mesh, draw.center(), toMap, sun, new Vector3f(1), NIGHT_SIDE, haze(draw), scene.frame().isFace() ? scene.exposure() : 1, left, 0, false, 0, 0,
				RoundUniforms.none());
		return true;
	}

	/** Which of a cluster's rocks (or a whole station or satellite) lie wholly within chunks the client has (and so are drawn as real blocks). */
	private static boolean[] rocksInLoadedChunks(ClientLevel level, OrbitingPlot plot) {
		List<AsteroidLod.Part> rocks = AsteroidLod.parts(plot);
		FaceTransform middle = plot.transform();
		boolean[] loaded = new boolean[rocks.size()];
		int count = 0;

		for (int k = 0; k < rocks.size(); k++) {
			AsteroidLod.Part rock = rocks.get(k);
			double bound = rock.bound();
			int minCx = Math.floorDiv((int) Math.floor(middle.originX() + rock.x() - bound), 16), maxCx = Math.floorDiv((int) Math.floor(middle.originX() + rock.x() + bound), 16);
			int minCz = Math.floorDiv((int) Math.floor(middle.originZ() + rock.z() - bound), 16), maxCz = Math.floorDiv((int) Math.floor(middle.originZ() + rock.z() + bound), 16);
			boolean all = true;

			for (int cx = minCx; cx <= maxCx && all; cx++) {
				for (int cz = minCz; cz <= maxCz && all; cz++) {
					all = level.getChunkSource().hasChunk(cx, cz);
				}
			}

			loaded[k] = all;
			count += all ? 1 : 0;
		}

		rocksLeftToBlocks = count;
		return loaded;
	}

	private static long key(OrbitingPlot plot, int model) {
		return (long) plot.number() * CLUSTER_TILES.length + model;
	}

	private static void requestCluster(OrbitingPlot plot, int model) {
		CLUSTER_MODELS.computeIfAbsent(key(plot, model), k -> CompletableFuture.supplyAsync(() -> AsteroidLod.build(plot, CLUSTER_TILES[model])));
	}

	/** A cluster's mesh, uploading it first if its model has just finished; null while it is still being worked out. */
	private static @Nullable Mesh clusterMesh(OrbitingPlot plot, int which) {
		long key = key(plot, which);
		Mesh mesh = CLUSTER_MESHES.get(key);

		if (mesh != null) {
			return mesh;
		}

		requestCluster(plot, which);
		CompletableFuture<AsteroidLod> pending = CLUSTER_MODELS.get(key);

		if (pending == null || !pending.isDone() || pending.isCompletedExceptionally()) {
			return null;
		}

		AsteroidLod model = pending.join();

		// Its model was let go of with a mesh since freed: worked out again.
		if (model == null) {
			CLUSTER_MODELS.remove(key);
			return null;
		}

		mesh = new Mesh(upload(model.positions(), model.colors(), "OuterCraft cluster " + plot.name()), model.tilesPerFace(), model.boundingRadius(), model.rocks());
		CLUSTER_MESHES.put(key, mesh);
		CLUSTER_MODELS.put(key, CLUSTER_UPLOADED);
		return mesh;
	}

	/** Puts a model's tiles (four corners each, one color each) into a vertex buffer. */
	static GpuBuffer upload(float[] positions, int[] colors, String name) {
		int vertexCount = colors.length * 4;

		try (ByteBufferBuilder bytes = ByteBufferBuilder.exactlySized(vertexCount * DefaultVertexFormat.POSITION_COLOR.getVertexSize())) {
			BufferBuilder builder = new BufferBuilder(bytes, PrimitiveTopology.QUADS, DefaultVertexFormat.POSITION_COLOR);

			for (int v = 0; v < vertexCount; v++) {
				builder.addVertex(positions[v * 3], positions[v * 3 + 1], positions[v * 3 + 2]).setColor(colors[v / 4]);
			}

			try (MeshData data = builder.buildOrThrow()) {
				return RenderSystem.getDevice().createBuffer(() -> name, GpuBuffer.USAGE_VERTEX, data.vertexBuffer());
			}
		}
	}

	/** A star's far ground from its own: in its own colors (its model has its lava's and outcrops'), at full light. */
	private static final Vector3f LAVA_SEA = new Vector3f(1, 1, 1);
	/** The color a star's ground glows in first as its shine comes up over it, before its tint. */
	private static final Vector3f FIRST_SHINE = new Vector3f(1.0f, 0.78f, 0.42f);
	/**
	 * Within this many of its half-widths of its middle a star's ground shows all through its shine, past this none of
	 * it; between, by how far on a log scale (as it grows in view), half of it at 4.
	 */
	private static final double SHINE_CLEARS = 2, SHINE_COVERS = 8;
	/** How far out (its half-widths) a star seen from afar is drawn, round: within its ground, so its outline is whole. */
	private static final double ROUND = 0.96;
	/** For tests: how much of the camera's own star's ground its shine covered when last drawn (0 to 1). */
	public static volatile float starShine = -1;

	/** How much of a star's ground its shine covers seen from this many of its half-widths off its middle (2026-12-19). */
	static float shine(double halfWidths) {
		double t = Math.clamp(Math.log(Math.max(halfWidths, 1e-9) / SHINE_CLEARS) / Math.log(SHINE_COVERS / SHINE_CLEARS), 0, 1);
		return (float) (t * t * (3 - 2 * t));
	}

	/**
	 * What that much of its shine adds over a star's ground: the colors its first glow has most of first, the others after, all of
	 * them in the end, so that going away from it, its lava brightens through yellow to white. (Until 2026-12-25 the ground was
	 * dimmed as its shine came up: halfway, neither was bright, and the star was gray.)
	 */
	static Vector3f shineColor(float shine, Vector3f tint) {
		Vector3f first = new Vector3f(FIRST_SHINE).mul(tint);
		float most = Math.max(first.x, Math.max(first.y, first.z));
		return new Vector3f(comingUp(shine, first.x / most), comingUp(shine, first.y / most), comingUp(shine, first.z / most));
	}

	private static float comingUp(float shine, float first) {
		return (float) Math.pow(shine, 0.6 + 2.2 * (1 - first));
	}

	/**
	 * The color of the starlight reaching a body: white, less what other bodies hide, plus a dim red
	 * where it is hidden by a planet, whose air bends some reddened light round it into the shadow (as
	 * our Moon looks in a lunar eclipse).
	 */
	private static Vector3f sunlight(Eclipses.Shadow shadow) {
		float clear = (float) (1 - shadow.hidden()), red = (float) shadow.red();
		return new Vector3f(starTint).mul(clear).fma(red, SHADOW_RED);
	}

	/**
	 * The daylight the air scatters between the camera and a body, which is laid over it: the sky's
	 * color high up, the horizon's haze low down. The body the camera is at is the ground, which the
	 * game's own fog already deals with, so it gets none.
	 */
	static Vector3f haze(Draw draw) {
		float up = (float) Math.clamp(draw.center().y / Math.max(draw.distance(), 1e-6) / HORIZON_HAZE_UP_TO, 0, 1);
		return new Vector3f(HORIZON).lerp(SKY, up);
	}

	/**
	 * How big a body looks (its half-width over its distance) from where on it counts as close by, and where it does so in full: a
	 * twin planet, or a planet from its near moon; not a moon as far off as Pebble.
	 */
	private static final double NEAR_SIZE = 0.03, CLOSE_SIZE = 0.1;
	/**
	 * How much less of the daylight lies over a world close by than over a far one, and how brightly this world's day shines back on
	 * its night side. By day, near the star, such a world shows us that side: as pale as the sky it was, only a ring of
	 * air round nothing (until 2026-12-24). So it is a shade darker than the sky, its lands to be made out.
	 */
	private static final float THINNED = 0.4f, SHINE_BACK = 0.16f;

	/** How close by a body is, 0 (far off, as most are) to 1. */
	private static float closeBy(Draw draw) {
		double x = draw.body() == null || draw.body().isStar() ? 0 : Math.clamp((draw.body().halfWidth() / Math.max(draw.distance(), 1e-6) - NEAR_SIZE) / (CLOSE_SIZE - NEAR_SIZE), 0, 1);
		return (float) (x * x * (3 - 2 * x));
	}

	/** The daylight in front of a body itself ({@link #haze}): less in front of one close by. */
	private static Vector3f hazeOver(Draw draw) {
		return haze(draw).mul(1 - THINNED * closeBy(draw));
	}

	/** The fog color the game has just worked out for this frame: the haze at the horizon. Render thread only. */
	public static void setHorizonHaze(float r, float g, float b) {
		HORIZON.set(r, g, b);
	}

	/**
	 * A soft glow round a body, drawn just before it so that the body covers the middle: round the star
	 * always, a wide warm glare (strongest against a black sky) and a white-hot bloom hugging its disk;
	 * and a faint glow round moons and planets in a dark sky, as strong as the share of their lit side
	 * facing us.
	 *
	 * @param lightFrom which way the star is from the body, in the camera's map axes; null for the star itself
	 * @param dark how dark the sky is behind it (0 day, 1 night or space)
	 * @param hidden for the star, how much of it is hidden from the camera; for anything else, how much of the starlight it gets is
	 */
	private static void drawHalo(RenderTarget target, Vector3d center, double boundingRadius, boolean star, @Nullable Vector3d lightFrom, float dark, double hidden) {
		if (!star) {
			double lit = lightFrom == null ? 0 : (1 - lightFrom.dot(center) / Math.max(center.length(), 1e-9)) / 2;
			glow(target, center, 2.0 * boundingRadius, (float) (0.35 * lit * dark * (1 - hidden)) * haloFade, 3, new Vector3f(0.85f, 0.9f, 1.0f));
			return;
		}

		// As the star is covered its glare goes; near totality what is left of the bloom draws in to a
		// bright pale ring round the body in front (which covers the middle).
		double distance = center.length();
		float glare = (0.55f + 0.45f * dark) * (float) (1 - 0.8 * hidden) * haloFade, ring = (float) Math.pow(hidden, 6);
		beginGlows(target);
		glow(target, center, glowRadius(distance, boundingRadius, GLARE), glare * GLARE.strength() * (1 - ring), GLARE.falloff(), new Vector3f(1.0f, 0.82f, 0.55f).mul(starTint));
		glow(target, center, Mth.lerp(ring, glowRadius(distance, boundingRadius, BLOOM), CORONA_SIZE * boundingRadius), Mth.lerp(ring, glare * BLOOM.strength(), CORONA_STRENGTH * haloFade),
				BLOOM.falloff(), new Vector3f(1.0f, 0.9f, 0.72f).lerp(CORONA, ring).mul(starTint));
		endGlows();
	}

	/**
	 * One layer of the star's glow: as wide as {@code size} times its bounding radius, but seen from
	 * afar never narrower than {@code fewest} radians, so that even a small far-off star outshines
	 * everything round it; and close up no wider than {@code most} radians (unless the star itself is
	 * wider), so as not to wash out the whole view. {@code falloff} is how steeply it fades outward.
	 */
	private record GlowLayer(double size, double fewest, double most, float strength, float falloff) {
	}

	/** The star's wide, warm glare, fading gently. */
	private static final GlowLayer GLARE = new GlowLayer(11, 0.15, 0.7, 1.25f, 2);
	/** The star's bloom: bright enough to wash out to white round its disk, hiding whatever is just behind (the asteroid belt, the stars). */
	private static final GlowLayer BLOOM = new GlowLayer(3, 0.05, 0.3, 3.8f, 3);

	private static double glowRadius(double distance, double boundingRadius, GlowLayer layer) {
		double radius = Math.min(layer.size() * boundingRadius, Math.max(layer.most() * distance, 1.5 * boundingRadius));
		return Math.max(radius, layer.fewest() * distance);
	}

	/**
	 * Adds a soft disk of light, {@code radius} blocks across from its middle at {@code center}, of
	 * {@code color} times {@code strength}, fading as the power {@code falloff} of the way to its edge.
	 */
	static void glow(RenderTarget target, Vector3d center, double radius, float strength, float falloff, Vector3f color) {
		if (strength < 0.01f) {
			return;
		}

		float shrink = (float) Math.min(1, DRAW_DISTANCE / (center.length() + radius));
		Vector3f inView = RenderSystem.getModelViewMatrixCopy().transformPosition(new Vector3f((float) center.x, (float) center.y, (float) center.z).mul(shrink));

		// A flat disk facing the camera, behind it.
		if (inView.z >= 0) {
			return;
		}

		Matrix4f modelView = new Matrix4f().translation(inView).scale((float) (radius * shrink));
		GpuBufferSlice transform = RenderSystem.getDynamicUniforms().writeTransform(modelView, new Vector4f(color.mul(strength), falloff));

		if (glowsInto != null) {
			if (glowsInto == target) {
				GLOWS_WAITING.add(transform);
				return;
			}

			// Into another target: what waits goes first, so that the order stays as it was.
			drawGlows(glowsInto, GLOWS_WAITING);
		}

		drawGlows(target, List.of(transform));
	}

	/** While set, glows into it wait to be drawn together (see {@link #beginGlows}). */
	private static @Nullable RenderTarget glowsInto;
	private static final List<GpuBufferSlice> GLOWS_WAITING = new ArrayList<>();

	/**
	 * Glows into {@code target} from now until {@link #endGlows} are drawn together, in one render pass, in the order
	 * they came: each in a pass of its own cost more than the glow (a star's flares are some two hundred; the
	 * performance pass, round 2, 2026-12-19). What they draw is the same.
	 */
	static void beginGlows(RenderTarget target) {
		endGlows();
		glowsInto = target;
	}

	static void endGlows() {
		if (glowsInto != null) {
			drawGlows(glowsInto, GLOWS_WAITING);
		}

		glowsInto = null;
	}

	/** Glows, each with its transform, in one render pass; the list emptied. */
	private static void drawGlows(RenderTarget target, List<GpuBufferSlice> transforms) {
		if (transforms.isEmpty()) {
			return;
		}

		RenderSystem.AutoStorageIndexBuffer quadIndices = RenderSystem.getSequentialBuffer(PrimitiveTopology.QUADS);

		try (RenderPass pass = RenderSystem.getDevice().createCommandEncoder()
				.createRenderPass(() -> "OuterCraft body glow", target.getColorTextureView(), Optional.empty(), target.getDepthTextureView(), OptionalDouble.empty())) {
			pass.setPipeline(RenderSystem.getCompiledPipeline(PackTargets.pipeline(overGround ? HALO_OVER_SKY : HALO, target)));
			RenderSystem.bindDefaultUniforms(pass);
			pass.setVertexBuffer(0, haloQuad().slice());
			pass.setIndexBuffer(quadIndices.getBuffer(6), quadIndices.type());

			for (GpuBufferSlice transform : transforms) {
				pass.setUniform("DynamicTransforms", transform);
				pass.drawIndexed(6, 1, 0, 0, 0);
			}
		}

		if (transforms == GLOWS_WAITING) {
			GLOWS_WAITING.clear();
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
	 * @param leftOut which of the mesh's parts not to draw, or null to draw it all
	 * @param leftOutWithin none of it is drawn closer to the camera than this, in blocks (0: all of it)
	 * @param ball what its places are moved by ({@link RoundUniforms})
	 */
	private static void drawBody(RenderTarget target, Mesh mesh, Vector3d center, Matrix3d bodyToMap, @Nullable Vector3d sun, Vector3f sunlight, float nightSide,
			Vector3f haze, float exposure, boolean @Nullable [] leftOut, float leftOutWithin, boolean tinted, double band, double round, GpuBufferSlice ball) {
		double farthest = center.length() + mesh.boundingRadius();
		float shrink = overGround ? 1 : (float) Math.min(1, DRAW_DISTANCE / farthest);

		if (overGround) {
			groundFar = Math.max(groundFar, (float) farthest + 16);
		} else if (covering) {
			COVERS.add(new Cover(mesh, RenderSystem.getModelViewMatrixCopy().translate((float) center.x, (float) center.y, (float) center.z)
					.mul(new Matrix4f().set(ClientSky.toFloat(bodyToMap))), ball, (float) farthest + 16));
		}

		Matrix4f modelView = RenderSystem.getModelViewMatrixCopy()
				.translate((float) center.x * shrink, (float) center.y * shrink, (float) center.z * shrink)
				.scale(shrink)
				.mul(new Matrix4f().set(ClientSky.toFloat(bodyToMap)));
		RenderSystem.AutoStorageIndexBuffer quadIndices = RenderSystem.getSequentialBuffer(PrimitiveTopology.QUADS);
		int indicesPerFace = mesh.tilesPerFace() * 6;
		GpuBuffer indices = quadIndices.getBuffer(indicesPerFace * (leftOut == null ? CubeFace.ALL.length : 1));

		try (RenderPass pass = RenderSystem.getDevice().createCommandEncoder()
				.createRenderPass(() -> "OuterCraft distant bodies", target.getColorTextureView(), Optional.empty(), target.getDepthTextureView(), OptionalDouble.empty())) {
			pass.setPipeline(RenderSystem.getCompiledPipeline(PackTargets.pipeline(PIPELINE, target)));
			RenderSystem.bindDefaultUniforms(pass);
			pass.setUniform(RoundUniforms.NAME, ball);
			pass.setVertexBuffer(0, mesh.vertices().slice());
			pass.setIndexBuffer(indices, quadIndices.type());
			CubeFace[] faces = CubeFace.ALL;

			// Each face lit by how squarely it looks at the star; since 2026-12-19 by the vertex (see distant_body.vsh),
			// mixed with the next face's light toward an edge as the daylight on the ground there is ({@code band} wide,
			// see FaceBlend), so that between a lit face and a dark one the light fades. Each vertex's face is told by the
			// shader, so all six are drawn at once (one draw a face, each with its own uniforms, until the performance
			// pass, 2026-12-19). Unlit (a star's), it is as bright as it is, or tinted so.
			Vector3f light = tinted ? new Vector3f(sunlight).mul(exposure) : new Vector3f(1);
			Matrix4f extra = new Matrix4f().m00(leftOutWithin * shrink).m30(0).m31((float) (round * shrink));

			if (sun != null) {
				Vector3f day = new Vector3f(sunlight).mul((float) (1 - NIGHT_SIDE) * exposure);
				extra.m01(0).m02(0).m03(0)
						.m10((float) sun.x).m11((float) sun.y).m12((float) sun.z).m13((float) band)
						.m20(day.x).m21(day.y).m22(day.z).m23(nightSide * exposure)
						.m30(1);
				light.set(1);
			}

			pass.setUniform("DynamicTransforms", RenderSystem.getDynamicUniforms().writeTransform(modelView, new Vector4f(light, 1), haze, extra));

			if (leftOut == null) {
				pass.drawIndexed(indicesPerFace * faces.length, 1, 0, 0, 0);
			} else {
				int tilesPerPart = mesh.tilesPerFace() / mesh.parts();

				for (int f = 0; f < faces.length; f++) {
					for (int part = 0; part < mesh.parts(); part++) {
						if (!leftOut[part]) {
							pass.drawIndexed(tilesPerPart * 6, 1, 0, (f * mesh.tilesPerFace() + part * tilesPerPart) * 4, 0);
						}
					}
				}
			}
		}

		if (overGround) {
			return;
		}

		// The shrunken body has left depths that mean nothing to anything else; wipe them so that the
		// next body, and everything drawn after the sky, lands in front of it.
		RenderSystem.getDevice().createCommandEncoder().clearDepthTexture(target.getDepthTexture(), FARTHEST_DEPTH);
	}

	/** The body's mesh, uploading it first if its model has just finished; null while it is still being worked out. */
	private static @Nullable Mesh meshFor(BodySpec body, int which) {
		long key = key(body, which);

		if (which == DETAILED) {
			Mesh remade = remade(body, key);

			if (remade != null) {
				return remade;
			}
		}

		Mesh mesh = MESHES.get(key);

		if (mesh != null) {
			return mesh;
		}

		request(body, which);
		CompletableFuture<BodyLod> pending = MODELS.get(key);

		if (pending == null || !pending.isDone() || pending.isCompletedExceptionally()) {
			return null;
		}

		BodyLod model = pending.join();

		// Its model was let go of with a mesh since freed: worked out again.
		if (model == null) {
			MODELS.remove(key);
			return null;
		}

		mesh = mesh(model);
		MESHES.put(key, mesh);
		MODELS.put(key, UPLOADED);
		return mesh;
	}

	private static Mesh mesh(BodyLod model) {
		return new Mesh(upload(model.positions(), model.colors(), "OuterCraft body " + model.body().name()), model.tilesPerFace(), model.boundingRadius(), 1);
	}

	/**
	 * A body's detailed mesh made again, if what has changed on its ground has been heard of and its
	 * model patched with it (off the render thread) since; otherwise null.
	 */
	private static @Nullable Mesh remade(BodySpec body, long key) {
		int index = body.number();

		if (REMAKE.remove(index)) {
			request(body, DETAILED);
			int[] changes = GROUND_CHANGES.get(index);
			PATCHES.put(index, MODELS.get(key).thenApplyAsync(model -> {
				BodyLod base = model != null ? model : BodyLod.build(body);
				return changes == null ? base : base.patched(changes);
			}));
		}

		CompletableFuture<BodyLod> patch = PATCHES.get(index);

		if (patch == null || !patch.isDone()) {
			return null;
		}

		PATCHES.remove(index, patch);

		if (patch.isCompletedExceptionally()) {
			return null;
		}

		Mesh mesh = mesh(patch.join());
		Mesh old = MESHES.put(key, mesh);

		if (old != null) {
			RETIRED.add(old.vertices());
		}

		groundRemade++;
		return mesh;
	}

	/**
	 * Whether the body the camera is at is currently being drawn in the sky (its detailed model is
	 * ready), or the cluster of rock it is in (whose rocks beyond the loaded chunks are drawn from their
	 * model, against black space).
	 */
	public static boolean drawsBodyAround(ClientLevel level, Camera camera) {
		if (!ready || !UniverseDimension.is(level)) {
			return false;
		}

		Frame frame = ClientSystem.current().frameAt(camera.position().x, camera.position().y, camera.position().z);
		return frame != null && (frame.isPlot() || MESHES.containsKey(key(frame.body(), DETAILED)));
	}

	/**
	 * How far the camera is out of the air, 0 to 1, as the sky straight up shows it: the air of the body it is
	 * at thinning with height above its cube (see {@link AtmosphereSky}), on through the body's space (going up,
	 * it does not jump where the faces' maps end; Phase 6m). Moons have no air, nor the star's space: their sky is
	 * black with stars even by day. Used to fade the daytime sky to black and bring the stars out on the way up.
	 */
	public static float spaceness(ClientLevel level, Camera camera) {
		if (!UniverseDimension.is(level)) {
			return 0;
		}

		Vec3 at = camera.position();
		Frame frame = ClientSystem.current().frameAt(at.x, at.y, at.z);

		// Out between the stars, space (Phase 7c).
		if (frame == null) {
			return Interstellar.isIn(at.x, at.y, at.z) ? 1 : 0;
		}

		BodySpec body = frame.body();

		if (body.isStar() || !LocalAir.hasAir(body)) {
			return 1;
		}

		double t = UniverseClock.time(level);
		Vector3d p = body.spin().toBody(frame.plotToSpace(new Vector3d(at.x, at.y, at.z), t, new Vector3d()), t, new Vector3d());
		return (float) AtmosphereSky.spaceness(body, p, thinSky(LocalAir.density(body)));
	}

	/**
	 * How far toward space's black a sky is even at the ground, for air this dense: none for air like
	 * Cradle's or thicker; thin air's sky is a deep dark blue, with the brightest stars out by day.
	 */
	static double thinSky(double density) {
		return 1 - Math.pow(Math.clamp(density, 0, 1), 0.6);
	}

	/** Adjusts the sky the game is about to draw: it fades toward black with stars by {@link #spaceness}, and has the color of its world. */
	public static void adjustSky(ClientLevel level, Camera camera, SkyRenderState state) {
		if (!UniverseDimension.is(level)) {
			return;
		}

		float s = spaceness(level, camera);

		// The world's own sky: leaned to its star's light, hazed by toxic air (Phase 8e).
		if (state.skyColor != null) {
			Vector3f sky = new Vector3f(state.skyColor);
			Haze.worldTint(level, camera, sky);
			state.skyColor = sky;
		}

		// A desert world's dust storm: the sky dusty overhead, and thin air's dark sky veiled by it.
		float veil = Haze.veil(level, camera);

		if (veil > 0 && state.skyColor != null) {
			Vector3f sky = new Vector3f(state.skyColor);
			Haze.tintSky(level, camera, sky);
			state.skyColor = sky;
			s *= 1 - veil;
		}

		// Deep in a frozen world, or under a hollow one's crust: a dark sky where the far ground runs out, without sunset or stars.
		float depths = Haze.depths(level, camera);

		if (depths > 0) {
			if (state.skyColor != null) {
				Vector3f sky = new Vector3f(state.skyColor);
				Haze.darkenSky(level, camera, sky);
				state.skyColor = sky;
			}

			state.starBrightness *= 1 - depths;

			if (state.sunriseAndSunsetColor != null) {
				state.sunriseAndSunsetColor = new Vector4f(state.sunriseAndSunsetColor).mul(1, 1, 1, 1 - depths);
			}

			s *= 1 - depths;
		}

		// The sky drawn by how much air each line of sight passes through starts from these (see AtmosphereSky).
		AtmosphereSky.sky(state.skyColor, state.sunriseAndSunsetColor, state.starBrightness);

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
