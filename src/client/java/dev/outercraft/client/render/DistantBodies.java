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
import org.joml.Matrix4fc;
import org.joml.Vector3d;
import org.joml.Vector3f;
import org.joml.Vector4f;
import org.jspecify.annotations.Nullable;

import dev.outercraft.client.ClientSystem;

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
import dev.outercraft.lod.AsteroidLod;
import dev.outercraft.lod.BodyLod;
import dev.outercraft.math.CubeFace;
import dev.outercraft.math.FaceTransform;
import dev.outercraft.universe.BodySpec;
import dev.outercraft.universe.Eclipses;
import dev.outercraft.universe.Frame;
import dev.outercraft.universe.OrbitingPlot;
import dev.outercraft.universe.Universe;
import dev.outercraft.universe.UniverseClock;
import dev.outercraft.universe.UniverseDimension;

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
	private static final java.util.Set<Integer> REMAKE = ConcurrentHashMap.newKeySet();
	private static final Map<Integer, CompletableFuture<BodyLod>> PATCHES = new ConcurrentHashMap<>();
	/** Meshes made again, freed at the next frame, once nothing drawn can still be using them. */
	private static final List<GpuBuffer> RETIRED = new ArrayList<>();
	/** For tests: how many times a body's detailed mesh has been made again with its changed ground. */
	public static volatile int groundRemade;

	/** Clusters of the asteroid belt smaller than this on the screen (radius, in pixels) are not drawn: the belt's band of specks stands for them. */
	private static final double SMALLEST_CLUSTER_PIXELS = 1.5;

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
		BeltBand.init();
		CloudShellRenderer.init();
	}

	/**
	 * The server has described a star system. The home system: make it current and start working out what each body
	 * looks like. Another (before arriving in it): keep it, for when the client is there ({@link #render}).
	 */
	public static void onUniverse(dev.outercraft.universe.UniversePayload payload) {
		Universe system = payload.universe();

		if (!system.isHome()) {
			Universe.register(system);
			return;
		}

		reset();
		Universe.setCurrent(system);
		KnownGround.universe(net.minecraft.client.Minecraft.getInstance(), Universe.layout());
		ready = true;
		drawing = Universe.layout();
		starTint = new Vector3f(1);

		for (BodySpec body : Universe.layout().bodies()) {
			request(body, true);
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
		starTint = dev.outercraft.galaxy.StarColor.tint(system);

		for (BodySpec body : system.bodies()) {
			request(body, true);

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
	public static void reset() {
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
		GroundRings.reset();

		if (chunkMap != null) {
			chunkMap.close();
			chunkMap = null;
		}

		drawnAround = 0;
		mappedAt = Long.MIN_VALUE;
		shadowGround = null;
		freeRetired();
		BeltBand.reset();
		CloudShellRenderer.reset();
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

	private static long key(BodySpec body, boolean coarse) {
		return body.number() * 2L + (coarse ? 1 : 0);
	}

	private static void request(BodySpec body, boolean coarse) {
		MODELS.computeIfAbsent(key(body, coarse), k -> CompletableFuture.supplyAsync(() -> BodyLod.build(body, coarse || !body.hasGround() ? BodyLod.COARSE : BodyLod.DETAILED)));
	}

	/**
	 * Out between the stars (Phase 7c.1), how near a system's place (blocks out there) it is drawn as itself, from where
	 * the camera is, as if it were in it (out there is full size: see {@link dev.outercraft.universe.Interstellar}): fading
	 * out from {@link #systemsFade} to here, where the galaxy's sky has faded its star in as a point (see {@link GalaxySky}).
	 */
	public static double systemsDrawn() {
		return dev.outercraft.universe.Interstellar.DRAWN_SPHERES * Universe.layout().geometry().spaceRadius();
	}

	public static double systemsFade() {
		return dev.outercraft.universe.Interstellar.FADE_SPHERES * Universe.layout().geometry().spaceRadius();
	}

	/** For tests: how big the nearest star was drawn last frame (its radius, radians), and how many systems were drawn. */
	public static volatile double starAngularRadius;
	public static volatile int systemsDrawn;
	/** For tests: which way each other system's star was drawn last (from the camera, in its map's axes), by system. */
	public static final java.util.Map<Integer, Vector3d> REMOTE_STARS = new java.util.concurrent.ConcurrentHashMap<>();
	/** For tests: how big (radius, radians) each system's star was drawn last, by system, the camera's own included. */
	public static final java.util.Map<Integer, Double> STAR_SIZES = new java.util.concurrent.ConcurrentHashMap<>();
	/** The nearest star's size this frame so far. */
	private static double frameStarRadius;
	/** How strong the glows (and the belt) of the system being drawn are: less past its edge, and as it fades into the sky. */
	private static float haloFade = 1;
	/** Frames since systems no longer drawn were last let go of. */
	private static int sinceRetired;

	/** The parts of a frame's sky timed for the performance pass (see {@code Costs}). */
	private static final dev.outercraft.debug.Costs.Meter AIR_COST = dev.outercraft.client.debug.ClientCosts.meter("frame sky: the air"),
			NEAR_COST = dev.outercraft.client.debug.ClientCosts.meter("frame sky: other systems"),
			SYSTEM_COST = dev.outercraft.client.debug.ClientCosts.meter("frame sky: own system"),
			RINGS_COST = dev.outercraft.client.debug.ClientCosts.meter("frame sky: far ground"),
			PATCHES_COST = dev.outercraft.client.debug.ClientCosts.meter("frame sky: far ground chosen"),
			CLUSTERS_COST = dev.outercraft.client.debug.ClientCosts.meter("frame sky: clusters"),
			DRAW_COST = dev.outercraft.client.debug.ClientCosts.meter("far ground draw calls");

	/** Called at the end of the game's own sky drawing. */
	public static void render(RenderTarget target) {
		Minecraft minecraft = Minecraft.getInstance();
		ClientLevel level = minecraft.level;
		bodiesDrawn = 0;
		ownBodiesDrawn = 0;
		groundRings = false;
		CloudShellRenderer.startFrame();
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
			systems = 1 + (eye == null ? 0 : renderNear(target, level, new Vec3(eye.x, eye.y, eye.z), t, universe.system(), frame.fromSpace(t, new Matrix3d())));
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
		ringsToDraw = null;
		groundFar = 0;

		if (rings != null && !hideGround) {
			start = RINGS_COST.start();
			drawRings(target, rings);
			RINGS_COST.stop(start);
		}

		// (From space, none: the ground is past where the pack's shadows reach, and the whole planet in its shadow map shaded the side facing the star.)
		shadowGround = rings != null && !hideGround && PackTargets.throughPack.getAsBoolean() && rings.sections() >= 0 ? rings : null;
		shadowCamera = camera;

		// Off the ground (or its model not ready): its patches are let go of.
		if (!groundRings) {
			GroundRings.reset();
			java.util.Arrays.fill(FACE_LIGHT, 1);
		}
	}

	/**
	 * From a place between the stars: each system near enough but {@code own}, that the client knows, drawn as from
	 * inside it (the camera's place from its star's), its star tinted as its own; farthest first. How many were drawn.
	 * {@code turn} is from space's axes to the camera's map's, if they are not the same (from inside a system).
	 */
	private static int renderNear(RenderTarget target, ClientLevel level, Vec3 camera, double t, int own, @Nullable Matrix3d turn) {
		Universe home = Universe.layout();
		dev.outercraft.universe.Interstellar map = dev.outercraft.universe.Interstellar.of(home);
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

			starTint = dev.outercraft.galaxy.StarColor.tint(system);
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
		it.unimi.dsi.fastutil.ints.IntOpenHashSet keep = new it.unimi.dsi.fastutil.ints.IntOpenHashSet();
		keep.add(universe.system());

		if (between) {
			dev.outercraft.universe.Interstellar map = dev.outercraft.universe.Interstellar.of(Universe.layout());
			Vector3d place = new Vector3d();

			map.near(camera.x, camera.y, camera.z, 1.5 * systemsDrawn(), i -> {
				if (map.place(i, place).distance(camera.x, camera.y, camera.z) < 1.5 * systemsDrawn()) {
					keep.add(i);
				}
			});
		}

		for (Long key : List.copyOf(MESHES.keySet())) {
			if (!keep.contains(BodySpec.systemOf((int) (key >> 1)))) {
				Mesh mesh = MESHES.remove(key);
				MODELS.remove(key);

				if (mesh != null) {
					RETIRED.add(mesh.vertices());
				}
			}
		}

		MODELS.keySet().removeIf(key -> !keep.contains(BodySpec.systemOf((int) (key >> 1))));
	}

	/**
	 * Draws one system's bodies, belt and clusters round a camera in one of its frames: the system the camera is in, or
	 * from out between the stars ({@code remote}: a camera's place in its star's space, as far out as it is, with no
	 * clusters), each glow as strong as {@code fade} times its light there.
	 */
	private static void renderSystem(RenderTarget target, ClientLevel level, Universe universe, Frame frame, Vec3 camera, double t, float fade, boolean remote,
			@Nullable Matrix3d turn) {
		Minecraft minecraft = Minecraft.getInstance();
		FaceTransform map = frame.transform();
		// Where things are is worked out in space's fixed axes; the camera's map turns with its body. (Another system seen
		// from inside one: its star's space has space's axes, the camera's map those of where the camera really is.)
		Matrix3d spaceToMap = turn != null ? new Matrix3d(turn) : frame.fromSpace(t, new Matrix3d());
		// The camera as placed for that: the frame's middle seen from it turned too.
		Vector3d seen = turn == null ? null : turn.transform(new Vector3d(map.originX() - camera.x, map.originY() - camera.y, map.originZ() - camera.z));
		Vec3 placing = seen == null ? camera : new Vec3(map.originX() - seen.x, map.originY() - seen.y, map.originZ() - seen.z);
		// Where the camera's map has its middle, from its body: an orbiting plot's place on its orbit, otherwise the body's center.
		Vector3d mapMiddle = frame.originInSpace(t, new Vector3d());
		double pixelsPerRadian = pixelsPerRadian(minecraft);
		List<Draw> draws = new ArrayList<>();

		for (BodySpec body : universe.bodies()) {
			Vector3d offset = new Vector3d();
			universe.relativeState(body, frame.body(), t, offset, null);
			Vector3d center = fromCamera(offset.sub(mapMiddle), spaceToMap, map, placing);
			draws.add(new Draw(body, null, center, center.length()));
		}

		Vector3d framePlace = new Vector3d();
		universe.stateOf(frame.body(), t, framePlace, null);

		// From out between the stars, no clusters: they are far too small to see from past a system's edge.
		for (OrbitingPlot plot : remote ? List.<OrbitingPlot>of() : universe.plots()) {
			Vector3d offset = new Vector3d();
			universe.stateOf(plot, t, offset, null);
			Vector3d center = fromCamera(offset.sub(framePlace).sub(mapMiddle), spaceToMap, map, placing);
			double distance = center.length();

			if (plot.equals(frame.plot()) || plot.buildRadius() / Math.max(distance, 1e-9) * pixelsPerRadian >= SMALLEST_CLUSTER_PIXELS) {
				draws.add(new Draw(null, plot, center, distance));
			}
		}

		draws.sort(Comparator.comparingDouble(Draw::distance).reversed());
		Vector3d sun = new Vector3d();
		int drawn = 0, clusters = 0;
		// How much of the star is hidden from the camera: a body passing in front of it (drawn over it, being
		// nearer) also takes away its glare.
		double hiddenHere = Eclipses.hidden(universe, frame.body(), frame.plotToSpace(new Vector3d(camera.x, camera.y, camera.z), t, new Vector3d()), t);
		Draw star = draws.stream().filter(d -> d.body() != null && d.body().isStar()).findFirst().orElse(null);

		if (remote && star != null) {
			REMOTE_STARS.put(universe.system(), new Vector3d(star.center()).normalize());
		}

		if (star != null) {
			STAR_SIZES.put(universe.system(), Eclipses.radius(star.body()) / Math.max(star.distance(), 1e-9));
		}

		if (star != null) {
			frameStarRadius = Math.max(frameStarRadius, Eclipses.radius(star.body()) / Math.max(star.distance(), 1e-9));
		}

		// Past the system's edge (seen from out between the stars), its light falls off as the square of the distance, from
		// as it is at the edge; nearer, as it always was.
		double edge = universe.geometry().spaceRadius();
		haloFade = fade * (star == null ? 1 : (float) Math.min(1, edge * edge / (star.distance() * star.distance())));
		// How dark the sky behind the bodies is (0 by day, 1 at night), and how far out of the air we are.
		float night = 1 - Math.clamp(Math.max(SKY.x, Math.max(SKY.y, SKY.z)) / 0.6f, 0, 1);
		float space = spaceness(level, minecraft.gameRenderer.mainCamera());
		// Against a dark sky from the ground, the eye opens up and moons look bright; in space, things look as they are.
		float exposure = 1 + EXPOSURE_BOOST * night * (1 - space);

		// The belt's band of specks is behind everything else.
		if (star != null) {
			BeltBand.render(target, universe, star.center(), spaceToMap, t, Math.max(night, space) * haloFade, pixelsPerRadian);
		}

		// Shooting stars, high in the air, seen only from under it at night.
		if (!remote) {
			ShootingStars.render(target, night * (1 - space), minecraft.getDeltaTracker().getGameTimeDeltaPartialTick(true));
		}

		for (Draw draw : draws) {
			if (draw.plot() != null) {
				long start = CLUSTERS_COST.start();
				clusters += drawCluster(target, level, universe, frame, draw, spaceToMap, t, exposure) ? 1 : 0;
				CLUSTERS_COST.stop(start);
				continue;
			}

			BodySpec body = draw.body();
			// (A star with ground shows it, as a planet does: Phase 7d.)
			boolean coarse = !body.hasGround() || (body != frame.body() && body.halfWidth() * Math.sqrt(3) < COARSE_BELOW * draw.distance());
			Mesh mesh = meshFor(body, coarse);

			if (mesh == null && !coarse) {
				mesh = meshFor(body, true);
			}

			if (mesh == null) {
				continue;
			}

			// Planets and moons seen from here as less than a pixel across (all of another system's, from inside one):
			// nothing to see but a pixel coming and going, and their draws (six faces each, a glow round them) cost the
			// client as much as the rest of the sky (the performance pass, 2026-12-19). Stars are always drawn. (Counted as
			// drawn, as small as they are.)
			if (!body.isStar() && body != frame.body() && mesh.boundingRadius() / Math.max(draw.distance(), 1e-9) * pixelsPerRadian < 0.5) {
				drawn++;
				continue;
			}

			// Which way the star is from this body, in space's axes.
			universe.stateOf(body, t, sun, null);
			sun.negate();
			Vector3d lightFrom = body.isStar() || sun.lengthSquared() == 0 ? null : sun.normalize();
			// Standing on a body, its model is the far-off ground: no glow round it, no haze over it, and in
			// the same light as where we stand.
			boolean onFace = body == frame.body() && frame.isFace();
			// Above it, in its space, its ground is drawn as from the ground (in blocks, coarser the farther they
			// are), so that going up into space it does not turn into its model, nor the real ground below into a
			// patch of its own (Phase 6m, asked for on 2026-12-08).
			boolean ground = onFace || body == frame.body() && frame.isSpace() && body.hasSurface() && !body.isStar();
			Eclipses.Shadow shadow = body.isStar() ? Eclipses.Shadow.NONE : ground ? new Eclipses.Shadow(hiddenHere, 0) : Eclipses.shadowOn(universe, body, t);

			if (!ground) {
				drawHalo(target, draw.center(), mesh.boundingRadius(), body.isStar(), lightFrom == null ? null : spaceToMap.transform(new Vector3d(lightFrom)), Math.max(night, space),
						body.isStar() ? hiddenHere : shadow.hidden());

				// Its flares, rising off its edge (Phase 7d).
				if (body.isStar()) {
					StarFlares.draw(target, draw.center(), body.halfWidth() * 1.25, body.seed(), t, (float) (1 - 0.8 * hiddenHere) * haloFade,
							new Vector3f(1.0f, 0.62f, 0.3f).mul(starTint));
				}
			}

			// The model is in the body's own axes, turned as the body has turned by now (for the ground
			// underfoot, that is exactly the map's own turn).
			Matrix3d bodyToMap = new Matrix3d(spaceToMap).mul(body.spin().toSpace(t, new Matrix3d()));
			Vector3d lightInBody = lightFrom == null ? null : body.spin().toBody(lightFrom, t, new Vector3d());
			// A body in front of the star shows us its night side against the star's glow: black, not the
			// faint glow night sides usually get.
			double inFront = star == null || body.isStar() || ground ? 0 : Eclipses.hiddenBy(star.center(), Eclipses.radius(star.body()), draw.center(), Eclipses.radius(body));
			// The far-off ground, beyond the loaded chunks, is hidden by a hothouse's haze as much as their edge is.
			float hazed = onFace ? Haze.over(level, minecraft.gameRenderer.mainCamera(), loadedChunks(minecraft, level) * 16.0) : 0;
			// Standing on it, the loaded chunks round the camera are the ground there; its model is left out
			// of them, where its coarse tiles (a hilltop sampled every so many blocks) could stand above the
			// real ground behind a crest and show over it.
			// Only as far as they are all drawn yet, though: while they arrive, the far ground stands in for them.
			long patchesStart = PATCHES_COST.start();

			if (onFace) {
				drawnChunks(level, camera, minecraft.options.getEffectiveRenderDistance());
			} else if (ground && chunkMap == null) {
				// (Joined in space: the map is bound, though nothing in it is asked.)
				chunkMap = new net.minecraft.client.renderer.texture.DynamicTexture(() -> "OuterCraft drawn chunks", CHUNK_MAP, CHUNK_MAP, true);
			}

			float realGround = onFace ? Math.max(0, Math.min(loadedChunks(minecraft, level), drawnAround) - 2) * 16f : 0;
			// Standing on it, its ground is drawn in patches finer the nearer they are, once they are ready:
			// last of all, at their true distances (see drawRings).
			List<GroundRings.Piece> rings = null;

			if (ground) {
				Vector3d eye = new Matrix3d(bodyToMap).transpose().transform(new Vector3d(draw.center()).negate());
				rings = GroundRings.pieces(body, eye, realGround, GROUND_CHANGES.get(body.number()));
				groundRings = true;
			}

			if (rings != null) {
				// Where in its section the camera is, in its face's map: the game draws the loaded chunks' sections by how far they are from the camera's.
				Vector3f inSection = new Vector3f((float) (camera.x - Math.floor(camera.x / 16) * 16), (float) (camera.y - Math.floor(camera.y / 16) * 16),
						(float) (camera.z - Math.floor(camera.z / 16) * 16));
				// From space, the face under the camera counts as its own, and nothing is drawn by the game (no sections: -1).
				Vector3d eye = new Matrix3d(bodyToMap).transpose().transform(new Vector3d(draw.center()).negate());
				CubeFace own = onFace ? frame.face() : CubeFace.owner(eye.x, eye.y, eye.z);
				double cameraLight = cameraDaylight(body, own, eye, lightInBody);
				ringsToDraw = new GroundDraw(rings, draw.center(), mesh.boundingRadius(), bodyToMap, lightInBody, new Vector3f(HORIZON).mul(hazed), 1 - hazed,
						own, onFace ? minecraft.options.getEffectiveRenderDistance() : -1, inSection, cameraLight, dev.outercraft.environment.FaceBlend.band(body),
						body.halfWidth() - dev.outercraft.worldgen.PlanetTerrain.of(body).maxDepth() - CORE_MARGIN);

				for (CubeFace face : CubeFace.ALL) {
					FACE_LIGHT[face.ordinal()] = (float) Math.min(1, lit(face, lightInBody) / cameraLight);
				}

				PATCHES_COST.stop(patchesStart);
			} else if (body.isStar() && !onFace) {
				// A star seen from off it (asked for on 2026-12-19): from afar its disk is all shine, its ground coming out
				// from behind it only on the way in (by the ground, its glare takes over: see StarGlare).
				float shine = shine(draw.distance() / body.halfWidth());
				Vector3f glow = new Vector3f(PHOTOSPHERE).mul(starTint).min(new Vector3f(1)).mul(shine).max(haze(draw));
				drawBody(target, mesh, draw.center(), bodyToMap, null, new Vector3f(1 - shine), 0, glow, 1, null, realGround, true, 0);

				if (!remote) {
					starShine = shine;
				}
			} else {
				// A star's far ground, from its own: its lava sea's glow, as far as it goes (Phase 7d).
				boolean lavaSea = onFace && body.isStar();
				drawBody(target, mesh, draw.center(), bodyToMap, lightInBody, lavaSea ? new Vector3f(LAVA_SEA) : sunlight(shadow), (float) (NIGHT_SIDE * (1 - 0.9 * inFront)),
						ground ? new Vector3f(HORIZON).mul(hazed) : haze(draw), ground ? 1 - hazed : body.isStar() ? 1 : exposure, null, realGround, lavaSea,
						body.isStar() ? 0 : dev.outercraft.environment.FaceBlend.band(body));
			}

			// Its clouds over it, lit as it is; standing on it (or above it, in its space), they are drawn at their true size instead.
			if (ground && !onFace) {
				CloudShellRenderer.fromSpace(body, draw.center(), bodyToMap);
			}

			if (!ground && !body.isStar()) {
				float shrink = (float) Math.min(1, DRAW_DISTANCE / (draw.center().length() + mesh.boundingRadius()));
				Vector3d center = draw.center();
				Matrix4f modelView = RenderSystem.getModelViewMatrixCopy().translate((float) center.x * shrink, (float) center.y * shrink, (float) center.z * shrink)
						.scale(shrink).mul(new Matrix4f().set(ClientSky.toFloat(bodyToMap)));
				Vector3d eye = new Matrix3d(bodyToMap).transpose().transform(new Vector3d(center).negate());
				CloudShellRenderer.renderFar(target, body, modelView, eye, lightInBody, sunlight(shadow), 1 - NIGHT_SIDE, (float) (NIGHT_SIDE * (1 - 0.9 * inFront)), exposure, haze(draw));
			}

			drawn++;
		}

		bodiesDrawn += drawn;
		clustersDrawn += clusters;

		if (!remote) {
			ownBodiesDrawn = drawn;
		}
	}

	/**
	 * The ground underfoot in patches, to be drawn once everything else in the sky is.
	 *
	 * @param sun which way the star is, in the body's own axes; null for none
	 * @param own the face the camera is on
	 * @param sections how many sections above and below the camera's the game draws
	 * @param inSection where the camera is in its section, in its face's map
	 */
	private record GroundDraw(List<GroundRings.Piece> pieces, Vector3d center, double boundingRadius, Matrix3d bodyToMap, @Nullable Vector3d sun, Vector3f haze,
			float exposure, CubeFace own, int sections, Vector3f inSection, double cameraLight, double band, double core) {
	}

	/** How far under the body's deepest ground its core is taken to begin, for {@link #inView} (blocks). */
	private static final int CORE_MARGIN = 4;
	/** How much wider than the camera's view the patches are kept within, for the view's bobbing and the like. */
	private static final float VIEW_MARGIN = 1.25f;

	/**
	 * What OuterCraft's far ground shader is lit by (see far_ground.vsh, 2026-12-19): each face's light, two to a
	 * number (the first in thousandths, the second as what is over), and how far from an edge they are mixed, as the
	 * daylight on the ground is (see FaceBlend), its sign saying whether it is the water.
	 */
	private static Vector4f faceLights(GroundDraw ground, double ownLight, boolean water) {
		float[] light = new float[CubeFace.ALL.length];

		for (CubeFace face : CubeFace.ALL) {
			light[face.ordinal()] = (float) Math.min(1, lit(face, ground.sun()) / ownLight) * ground.exposure();
		}

		return new Vector4f(twoInOne(light[0], light[1]), twoInOne(light[2], light[3]), twoInOne(light[4], light[5]), (float) ((water ? -1 : 1) * (1 + ground.band())));
	}

	private static float twoInOne(float first, float second) {
		return Math.round(Math.clamp(first, 0, 1) * 1000) + Math.min(Math.clamp(second, 0, 1), 0.999f);
	}

	/** How lit each face of the ground underfoot is, against the daylight the camera's lightmap has (for the clouds over it: see CloudShellRenderer). */
	private static final float[] FACE_LIGHT = {1, 1, 1, 1, 1, 1};

	public static float faceLight(CubeFace face) {
		return FACE_LIGHT[face.ordinal()];
	}

	/**
	 * How lit the camera's lightmap has the ground, as a face is ({@link #lit}): its day is that of its up,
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
		dev.outercraft.environment.FaceBlend.Weights mix = dev.outercraft.environment.FaceBlend.at(body, own, eye.x, eye.y, eye.z, new dev.outercraft.environment.FaceBlend.Weights());
		double light = 0;

		for (int i = 0; i < mix.count; i++) {
			Vector3d up = dev.outercraft.universe.SolarTime.up(body, mix.faces[i], eye.x, eye.y, eye.z, sun, new Vector3d());
			light += mix.shares[i] * (NIGHT_SIDE + (1 - NIGHT_SIDE) * Math.max(0, up.dot(sun)));
		}

		return light;
	}

	/** Chunks a side of the map of which chunks round the camera's the game draws (a texture; see far_ground.fsh). */
	private static final int CHUNK_MAP = 72;
	/** Sodium draws the loaded chunks' sections by a rule of its own (see far_ground.fsh). */
	private static final boolean SODIUM = net.fabricmc.loader.api.FabricLoader.getInstance().isModLoaded("sodium");

	/** Where the fog hides everything, as last set up: Sodium draws no section past it (its fog occlusion). */
	public static volatile float fogCull = Float.MAX_VALUE;
	/** Where the fog that ends at {@link #fogCull} begins (blocks): things drawn over the finished picture fade between them as the world does. */
	public static volatile float fogStart = Float.MAX_VALUE;
	private static net.minecraft.client.renderer.texture.@Nullable DynamicTexture chunkMap;
	/** The same, for drawing with a shader pack (see {@link #drawLeavingOutLoaded}), and the chunk in its middle. */
	private static final boolean[] drawnMap = new boolean[CHUNK_MAP * CHUNK_MAP];
	private static int drawnMapX, drawnMapZ;
	private static int chunkMapAge;

	/**
	 * Marks in the map of chunks round the camera's which ones the game draws: those within its render
	 * distance (a chunk's grace given, as {@code ChunkTrackingView.isInViewDistance} has it) that are
	 * loaded, with all eight round them loaded too (it builds none before). Of the camera's own face only:
	 * the neighboring faces' are drawn folded (see {@link #drawLeavingOutLoaded}). Every few frames, as chunks arrive.
	 */
	private static void drawnChunks(ClientLevel level, Vec3 camera, int distance) {
		int cx = (int) Math.floor(camera.x / 16), cz = (int) Math.floor(camera.z / 16), half = CHUNK_MAP / 2, w = CHUNK_MAP + 2;
		long here = net.minecraft.world.level.ChunkPos.pack(cx, cz);

		if (chunkMap == null) {
			chunkMap = new net.minecraft.client.renderer.texture.DynamicTexture(() -> "OuterCraft drawn chunks", CHUNK_MAP, CHUNK_MAP, true);
		} else if (++chunkMapAge % 4 != 0 && here == mappedAt) {
			// (Measured again at once in a new chunk: after a teleport, what was drawn round the old one says nothing.)
			return;
		}

		mappedAt = here;
		boolean[] loaded = new boolean[w * w];

		for (int dx = -half - 1; dx <= half; dx++) {
			for (int dz = -half - 1; dz <= half; dz++) {
				loaded[(dx + half + 1) * w + dz + half + 1] = level.getChunkSource().getChunk(cx + dx, cz + dz, net.minecraft.world.level.chunk.status.ChunkStatus.FULL, false) != null;
			}
		}

		com.mojang.blaze3d.platform.NativeImage pixels = chunkMap.getPixels();
		double reach = Math.min(distance, half);

		for (int dx = -half; dx < half; dx++) {
			for (int dz = -half; dz < half; dz++) {
				long offX = Math.max(0, Math.abs(dx) - 1), offZ = Math.max(0, Math.abs(dz) - 1);
				boolean within = offX * offX + offZ * offZ < (long) distance * distance, drawn = within;

				for (int nx = -1; nx <= 1 && drawn; nx++) {
					for (int nz = -1; nz <= 1 && drawn; nz++) {
						drawn = loaded[(dx + nx + half + 1) * w + dz + nz + half + 1];
					}
				}

				if (within && !drawn) {
					// Its nearest point can be this many chunks from the camera, wherever in its chunk the camera is.
					reach = Math.min(reach, Math.max(0, Math.sqrt((double) dx * dx + (double) dz * dz) - 1));
				}

				pixels.setPixel(dx + half, dz + half, drawn ? -1 : 0);
				drawnMap[(dx + half) * CHUNK_MAP + dz + half] = drawn;
			}
		}

		chunkMap.upload();
		drawnAround = (int) reach;
		drawnMapX = cx;
		drawnMapZ = cz;
	}

	/**
	 * How many chunks round the camera's are all drawn, as last measured ({@link #drawnChunks}): the far
	 * ground's patches are left out only within them, so that while chunks are still arriving (just after
	 * joining, say) it is drawn where they are not yet, rather than nothing (found on 2026-12-02).
	 */
	private static int drawnAround;
	/** The camera's chunk when they were measured. */
	private static long mappedAt = Long.MIN_VALUE;

	private static @Nullable GroundDraw ringsToDraw;

	/** For tests: leaves the far ground underfoot out, to tell what is the real ground's. */
	public static volatile boolean hideGround;

	/**
	 * How far the far ground reaches, for the camera's far plane (see {@code CameraMixin}); 0 when it is
	 * not drawn. Read as the next frame is set up.
	 */
	private static volatile float groundFar;

	public static float groundFar() {
		return groundFar;
	}

	/** The ground underfoot is drawn this much farther than it is (scaled about the camera: where it is on the screen is unchanged), so that the real ground, where it is the same, wins. */
	private static final float PUSH = 1.002f;

	/** The ground underfoot past the loaded chunks: blocks lit by the lightmap, as the real ground is, with their true depths. */
	private static final RenderPipeline GROUND = RenderPipelines.register(RenderPipeline.builder(RenderPipelines.GLOBALS_SNIPPET)
			.withBindGroupLayout(BindGroupLayouts.PROJECTION)
			.withBindGroupLayout(BindGroupLayouts.FOG)
			.withBindGroupLayout(BindGroupLayouts.DYNAMIC_TRANSFORMS)
			.withBindGroupLayout(BindGroupLayouts.SAMPLER0_SAMPLER1_SAMPLER2)
			.withLocation(OuterCraft.id("pipeline/far_ground"))
			.withVertexShader(OuterCraft.id("core/far_ground"))
			.withFragmentShader(OuterCraft.id("core/far_ground"))
			.withColorTargetState(ColorTargetState.DEFAULT)
			.withVertexBinding(0, DefaultVertexFormat.BLOCK)
			.withPrimitiveTopology(PrimitiveTopology.QUADS)
			.withDepthStencilState(DepthStencilState.DEFAULT)
			.withCull(true)
			.build());

	/**
	 * How many chunks round the player are loaded: the render distance, but in a very tall world no more
	 * than the server keeps (see {@link dev.outercraft.universe.WorldScale#viewCap}), which it does not tell the client.
	 */
	static int loadedChunks(Minecraft minecraft, ClientLevel level) {
		return Math.min(minecraft.options.getEffectiveRenderDistance(), dev.outercraft.universe.WorldScale.viewCap(level.getHeight()));
	}

	/** Whether this frame has drawn (or tried to draw) the ground underfoot in patches. */
	private static boolean groundRings;

	/** For tests: how many patches of far ground the last frame drew (0 while the whole model stands in for them), and the finest level among them. */
	public static int groundPiecesDrawn() {
		return GroundRings.piecesDrawn;
	}

	/** For tests: how many chunks round the camera's are all drawn, as far as the far ground knows. */
	public static int chunksDrawnAround() {
		return drawnAround;
	}

	public static int finestGroundLevel() {
		return GroundRings.finestLevel;
	}

	/** For tests: how many of the far ground's patches were left out last frame, being out of the camera's view, and being past the horizon. */
	public static volatile int piecesBehind, piecesPastHorizon;

	/**
	 * The far ground's patches not wholly behind the camera (by a ball round each one's box, in the view): about half
	 * of them are, and drawing them cost the client their draws and the graphics card their vertices for nothing (the
	 * performance pass, 2026-12-19).
	 */
	/**
	 * The patches the camera can see (the performance pass, 2026-12-19: every patch round the planet was drawn, a draw
	 * or more each, which with a shader pack, that sets up its program again for every draw, cost milliseconds a
	 * frame). Those wholly outside its view are left out (its sides widened by {@link #VIEW_MARGIN}; its near and far
	 * ends never: the far ground is drawn past the game's), and those wholly behind the body's core, a cube {@code core}
	 * from its middle under all its ground: from above the ground, nothing past the horizon is seen. (A box is behind
	 * it where the lines to its eight corners all pass through it: what is in the core's shadow, as seen from a point,
	 * is a convex shape.)
	 *
	 * @param eye the camera, in the body's own coordinates
	 */
	private static List<GroundRings.Piece> inView(List<GroundRings.Piece> pieces, Matrix4f modelView, Vector3d eye, double core) {
		Camera camera = Minecraft.getInstance().gameRenderer.mainCamera();
		// The camera's projection, its turn taken back out (the model view has it).
		Matrix4f projection = camera.getViewRotationProjectionMatrix(new Matrix4f()).mul(camera.getViewRotationMatrix(new Matrix4f()).transpose());
		projection.m00(projection.m00() / VIEW_MARGIN).m11(projection.m11() / VIEW_MARGIN);
		Matrix4f clip = projection.mul(modelView);
		// Its four sides, in the body's coordinates: a point is inside where each is 0 or more.
		float[][] sides = new float[4][];

		for (int i = 0; i < 4; i++) {
			float sign = (i & 1) == 0 ? 1 : -1;
			int row = i / 2;
			sides[i] = new float[] {clip.m03() + sign * (row == 0 ? clip.m00() : clip.m01()), clip.m13() + sign * (row == 0 ? clip.m10() : clip.m11()),
					clip.m23() + sign * (row == 0 ? clip.m20() : clip.m21()), clip.m33() + sign * (row == 0 ? clip.m30() : clip.m31())};
		}

		// From inside the core (or near it: deep underground), nothing is taken as behind it.
		boolean overCore = core > 0 && Math.max(Math.abs(eye.x), Math.max(Math.abs(eye.y), Math.abs(eye.z))) > core + 16;
		List<GroundRings.Piece> kept = new ArrayList<>(pieces.size());
		int outOfView = 0, pastHorizon = 0;

		pieces:
		for (GroundRings.Piece piece : pieces) {
			float[] box = piece.bounds();

			if (box[0] <= box[3]) {
				for (float[] side : sides) {
					// The box's corner farthest in along the side's inward way.
					float in = side[0] * (side[0] > 0 ? box[3] : box[0]) + side[1] * (side[1] > 0 ? box[4] : box[1]) + side[2] * (side[2] > 0 ? box[5] : box[2]) + side[3];

					if (in < 0) {
						outOfView++;
						continue pieces;
					}
				}

				if (overCore && behindCore(eye, box, core)) {
					pastHorizon++;
					continue;
				}
			}

			kept.add(piece);
		}

		piecesBehind = outOfView;
		piecesPastHorizon = pastHorizon;
		return kept;
	}

	/** Whether the lines from the eye to all eight corners of the box pass through the cube {@code core} from the middle each way. */
	private static boolean behindCore(Vector3d eye, float[] box, double core) {
		for (int corner = 0; corner < 8; corner++) {
			double x = (corner & 1) == 0 ? box[0] : box[3], y = (corner & 2) == 0 ? box[1] : box[4], z = (corner & 4) == 0 ? box[2] : box[5];

			if (!throughCube(eye.x, eye.y, eye.z, x, y, z, core)) {
				return false;
			}
		}

		return true;
	}

	/** Whether the line from a to b passes through the cube from -c to c each way (slabs). */
	private static boolean throughCube(double ax, double ay, double az, double bx, double by, double bz, double c) {
		double enter = 0, leave = 1;
		double[] from = {ax, ay, az}, way = {bx - ax, by - ay, bz - az};

		for (int i = 0; i < 3; i++) {
			if (Math.abs(way[i]) < 1e-12) {
				if (Math.abs(from[i]) > c) {
					return false;
				}

				continue;
			}

			double t1 = (-c - from[i]) / way[i], t2 = (c - from[i]) / way[i];
			enter = Math.max(enter, Math.min(t1, t2));
			leave = Math.min(leave, Math.max(t1, t2));

			if (enter > leave) {
				return false;
			}
		}

		return true;
	}

	/**
	 * The ground underfoot in patches (see {@link GroundRings}), at its true distances (the camera's far
	 * plane is moved out to take it in) and keeping its depths: drawn before the real ground and
	 * everything else, it is hidden by them where they are nearer and hides them (clouds behind a hill)
	 * where it is. Lit as the real ground is, by the lightmap; a face turned further from the star than
	 * the camera's own is dimmed by as much. Left out where the loaded chunks are, which are the real
	 * ground: in the sections the game draws (the chunks it draws, from a map of them, and the sections
	 * within its render distance above and below the camera's), so the two meet exactly; on the neighboring
	 * faces, the chunks drawn folded over the edge.
	 */
	private static void drawRings(RenderTarget target, GroundDraw ground) {
		Vector3d center = ground.center();
		Matrix4f view = RenderSystem.getModelViewMatrixCopy();
		Matrix4f modelView = new Matrix4f(view).scale(PUSH)
				.translate((float) center.x, (float) center.y, (float) center.z)
				.mul(new Matrix4f().set(ClientSky.toFloat(ground.bodyToMap())));
		groundFar = (float) ((center.length() + ground.boundingRadius()) * PUSH) + 16;
		List<GroundRings.Piece> pieces = inView(ground.pieces(), modelView, new Matrix3d(ground.bodyToMap()).transpose().transform(new Vector3d(center).negate()), ground.core());
		RenderSystem.AutoStorageIndexBuffer quadIndices = RenderSystem.getSequentialBuffer(PrimitiveTopology.QUADS);
		int most = pieces.stream().mapToInt(piece -> Math.max(piece.quads(), Math.max(piece.waterQuads(), piece.cutOutQuads()))).max().orElse(0);

		if (most == 0) {
			return;
		}

		// With a shader pack, through its terrain and water programs (see compat/iris), into the game's target as
		// the game's terrain is: the pack lights, shadows and fogs it, and keeps its depths. Those programs cannot
		// tell where the loaded chunks are, so the patches' quads over them are left out here instead (by chunk).
		boolean pack = PackTargets.throughPack.getAsBoolean();
		RenderTarget into = pack ? Minecraft.getInstance().gameRenderer.mainRenderTarget() : target;
		// From space (no sections drawn by the game), nothing is drawn as real blocks.
		boolean fromSpace = ground.sections() < 0;

		ownDrawnByTheGame = !fromSpace;

		if (fromSpace) {
			folded.clear();
		} else {
			gatherFolded();
		}

		GpuBuffer arena = GroundRings.arenaBuffer();

		if (into.getColorTextureView() == null || into.getDepthTextureView() == null || arena == null) {
			return;
		}

		GpuBuffer indices = quadIndices.getBuffer(most * 6);
		GpuBufferSlice[] uniforms = new GpuBufferSlice[CubeFace.ALL.length];
		// How the shader tells where the loaded chunks are (see far_ground.fsh): a turn from the view back into
		// the camera's map, where the camera is in its section, the middle of the map of drawn chunks, and how
		// many sections above and below the camera's are drawn; and whether the camera is in water (or another fluid), when the game's fog for
		// it (which covers the loaded chunks, the game's fog wall at their edge being taken away) covers the far ground too.
		// A pack's programs take this as the texture's matrix, and the haze as an offset: neither, there.
		Vector3f in = ground.inSection();
		Matrix4f loaded = pack ? new Matrix4f() : new Matrix4f().set(new Matrix3f(view).transpose().scale(1 / PUSH)).m30(in.x).m31(in.y).m32(in.z).m33(CHUNK_MAP / 2).m03(ground.sections())
				.m13(SODIUM ? Math.min(ground.sections() * 16f, fogCull + 0.5f) : 0)
				.m23(Minecraft.getInstance().gameRenderer.mainCamera().getFluidInCamera() == net.minecraft.world.level.material.FogType.NONE ? 0 : 1);
		Vector3f haze = pack ? new Vector3f() : ground.haze();
		double ownLight = ground.cameraLight();
		var atlas = Minecraft.getInstance().getTextureManager().getTexture(net.minecraft.client.renderer.texture.TextureAtlas.LOCATION_BLOCKS).getTextureView();

		// Each face lit as it is.
		java.util.function.Function<CubeFace, GpuBufferSlice> faceUniforms = face -> {
			int f = face.ordinal();

			if (uniforms[f] == null) {
				float light = (float) Math.min(1, lit(face, ground.sun()) / ownLight) * ground.exposure();
				uniforms[f] = RenderSystem.getDynamicUniforms().writeTransform(modelView, pack ? new Vector4f(light, light, light, 1) : faceLights(ground, ownLight, false), haze,
						face == ground.own() ? loaded : otherFace(loaded));
			}

			return uniforms[f];
		};

		try (RenderPass pass = farGroundPass(into, atlas, indices, quadIndices)) {
			pass.setVertexBuffer(0, arena.slice());
			pass.setPipeline(RenderSystem.getCompiledPipeline(pack ? GROUND : PackTargets.pipeline(GROUND, into)));
			drawFaces(pass, pieces, faceUniforms, piece -> piece.ground, piece -> piece.vertices, pack, ground.own());
			// Leaves (and anything else with holes), cut out as the game draws them: what is under them shows through.
			pass.setPipeline(RenderSystem.getCompiledPipeline(pack ? GROUND_CUT_OUT : PackTargets.pipeline(GROUND_CUT_OUT, into)));
			drawFaces(pass, pieces, faceUniforms, piece -> piece.cutOut, piece -> piece.cutOutVertices, pack, ground.own());

			if (!pack) {
				drawWater(pass, into, pieces, ground, modelView, haze, loaded, ownLight, false);
			}
		}

		// With a pack, the water is drawn after the world's solid ground, as the game's own water is (see
		// #drawWaterAfterTheWorld): the pack keeps what is see-through apart, and would lay it over everything.
		pendingWater = pack ? () -> {
			GpuBuffer arenaNow = GroundRings.arenaBuffer();

			if (arenaNow != null) {
				try (RenderPass pass = farGroundPass(into, atlas, quadIndices.getBuffer(most * 6), quadIndices)) {
					pass.setVertexBuffer(0, arenaNow.slice());
					drawWater(pass, into, pieces, ground, modelView, haze, loaded, ownLight, true);
				}
			}
		} : null;
	}

	/**
	 * The far ground drawn in the last frame, and where the camera was then, for a shader pack's shadow pass
	 * in this one, which comes before it is drawn (see {@link #drawShadow}). Its patches are let go of only as
	 * it is drawn, after the pass.
	 */
	private static @Nullable GroundDraw shadowGround;
	private static @Nullable Vec3 shadowCamera;

	/**
	 * Draws the far ground's solid ground and leaves into a shader pack's shadow map, from the star
	 * ({@code shadowModelView}, about the camera now at x, y, z), as the pack draws its terrain there (the pack's
	 * shadow programs draw it, see compat/iris): its hills and trees cast shadows on the ground and are shaded
	 * by what is round them. Over the chunks the game draws, its own terrain casts them. With the far ground
	 * of the last frame (this frame's is worked out as the sky is drawn, after the pass).
	 */
	public static void drawShadow(Matrix4fc shadowModelView, Matrix4fc shadowProjection, double x, double y, double z) {
		GroundDraw ground = shadowGround;
		Vec3 then = shadowCamera;
		RenderTarget into = Minecraft.getInstance().gameRenderer.mainRenderTarget();

		if (ground == null || then == null || chunkMap == null || into.getColorTextureView() == null || into.getDepthTextureView() == null) {
			return;
		}

		List<GroundRings.Piece> pieces = ground.pieces();
		int most = pieces.stream().mapToInt(piece -> Math.max(piece.quads(), piece.cutOutQuads())).max().orElse(0);
		ownDrawnByTheGame = ground.sections() >= 0;
		GpuBuffer arena = GroundRings.arenaBuffer();

		if (most == 0 || arena == null) {
			return;
		}

		Vector3d center = ground.center();
		Matrix4f modelView = new Matrix4f(shadowModelView).translate((float) (center.x + then.x - x), (float) (center.y + then.y - y), (float) (center.z + then.z - z))
				.mul(new Matrix4f().set(ClientSky.toFloat(ground.bodyToMap())));
		GpuBufferSlice uniforms = RenderSystem.getDynamicUniforms().writeTransform(modelView, new Vector4f(1, 1, 1, 1), new Vector3f(), new Matrix4f());
		RenderSystem.AutoStorageIndexBuffer quadIndices = RenderSystem.getSequentialBuffer(PrimitiveTopology.QUADS);
		var atlas = Minecraft.getInstance().getTextureManager().getTexture(net.minecraft.client.renderer.texture.TextureAtlas.LOCATION_BLOCKS).getTextureView();
		int drawn = 0;
		// Only the patches the shadow map sees (the performance pass, 2026-12-19): it reaches only as far as the pack's
		// shadow distance, and the rest of the planet's far ground, drawn into it every frame, was thrown away after
		// all its vertices were worked out.
		org.joml.FrustumIntersection seen = new org.joml.FrustumIntersection(new Matrix4f(shadowProjection).mul(modelView));
		List<GroundRings.Piece> inView = new java.util.ArrayList<>(pieces.size());
		// Nor those wholly farther from the star than anything near enough the camera to be shaded by the map (twice the
		// map's half-width), which shade nothing seen: the map's view reaches along the starlight right through the
		// planet. (Its view looks down its -z, the way the game's does, if its projection's depth falls as z does.)
		float toStar = shadowProjection.m22() < 0 ? 1 : -1;
		float shaded = 2 / Math.abs(shadowProjection.m00());
		float cameraDepth = toStar * shadowModelView.m32();

		for (GroundRings.Piece piece : pieces) {
			float[] box = piece.bounds();

			if (box[0] <= box[3] && seen.testAab(box[0], box[1], box[2], box[3], box[4], box[5])) {
				float nearest = toStar * modelView.m32() + Math.max(toStar * modelView.m02() * box[0], toStar * modelView.m02() * box[3])
						+ Math.max(toStar * modelView.m12() * box[1], toStar * modelView.m12() * box[4]) + Math.max(toStar * modelView.m22() * box[2], toStar * modelView.m22() * box[5]);

				if (nearest >= cameraDepth - shaded) {
					inView.add(piece);
				}
			}
		}

		shadowPiecesCulled = pieces.size() - inView.size();
		pieces = inView;

		try (RenderPass pass = farGroundPass(into, atlas, quadIndices.getBuffer(most * 6), quadIndices)) {
			pass.setVertexBuffer(0, arena.slice());
			pass.setUniform("DynamicTransforms", uniforms);
			pass.setPipeline(RenderSystem.getCompiledPipeline(GROUND));

			for (GroundRings.Piece piece : pieces) {
				if (piece.vertices != null && piece.ground != null) {
					drawLeavingOutLoaded(piece, piece.ground, piece.vertices, true, ground.own());
					drawn++;
				}
			}

			Gathered.flush(pass);
			pass.setPipeline(RenderSystem.getCompiledPipeline(GROUND_CUT_OUT));

			for (GroundRings.Piece piece : pieces) {
				if (piece.cutOutVertices != null && piece.cutOut != null) {
					drawLeavingOutLoaded(piece, piece.cutOut, piece.cutOutVertices, true, ground.own());
				}
			}

			Gathered.flush(pass);
		}

		shadowPiecesDrawn = drawn;
	}

	/** For tests: how many patches of far ground the last shadow pass drew, and how many it left out as out of its view. */
	public static volatile int shadowPiecesDrawn, shadowPiecesCulled;

	/** The far ground's water, waiting to be drawn after the world's solid ground (with a shader pack). */
	private static @Nullable Runnable pendingWater;

	/** Draws the far ground's water now, if it waits (with a shader pack: after the world's solid ground, before the clouds). */
	public static void drawWaterAfterTheWorld() {
		Runnable water = pendingWater;
		pendingWater = null;

		if (water != null) {
			water.run();
		}
	}

	private static RenderPass farGroundPass(RenderTarget into, com.mojang.renderpearl.api.textures.GpuTextureView atlas, GpuBuffer indices,
			RenderSystem.AutoStorageIndexBuffer quadIndices) {
		RenderPass pass = RenderSystem.getDevice().createCommandEncoder()
				.createRenderPass(() -> "OuterCraft far ground", into.getColorTextureView(), Optional.empty(), into.getDepthTextureView(), OptionalDouble.empty());
		RenderSystem.bindDefaultUniforms(pass);
		pass.setUniform("Sampler0", atlas, RenderSystem.getSamplerCache().getClampToEdge(com.mojang.renderpearl.api.textures.FilterMode.NEAREST, true));
		pass.setUniform("Sampler1", chunkMap.getTextureView(), RenderSystem.getSamplerCache().getClampToEdge(com.mojang.renderpearl.api.textures.FilterMode.NEAREST));
		pass.setUniform("Sampler2", Minecraft.getInstance().gameRenderer.lightmap(),
				RenderSystem.getSamplerCache().getClampToEdge(com.mojang.renderpearl.api.textures.FilterMode.LINEAR));
		pass.setIndexBuffer(indices, quadIndices.type());
		return pass;
	}

	/** The water over the far ground, see-through (its color modulator's alpha 0 tells OuterCraft's shader so). */
	private static void drawWater(RenderPass pass, RenderTarget into, List<GroundRings.Piece> pieces, GroundDraw ground, Matrix4f modelView, Vector3f haze, Matrix4f loaded,
			double ownLight, boolean pack) {
		pass.setPipeline(RenderSystem.getCompiledPipeline(pack ? WATER : PackTargets.pipeline(WATER, into)));
		drawFaces(pass, pieces, face -> {
			float light = (float) Math.min(1, lit(face, ground.sun()) / ownLight) * ground.exposure();
			return RenderSystem.getDynamicUniforms().writeTransform(modelView, pack ? new Vector4f(light, light, light, 1) : faceLights(ground, ownLight, true), haze,
					face == ground.own() ? loaded : otherFace(loaded));
		}, piece -> piece.water, piece -> piece.waterVertices, pack, ground.own());
	}

	/**
	 * Draws one kind of the patches' meshes (their vertices bound, from {@link GroundRings#arenaBuffer}), a call a face
	 * at most, each face with its own uniforms (asked for only for a face with something to draw).
	 */
	private static void drawFaces(RenderPass pass, List<GroundRings.Piece> pieces, java.util.function.Function<CubeFace, GpuBufferSlice> uniforms,
			java.util.function.Function<GroundRings.Piece, @Nullable FarGroundMesh> meshOf, java.util.function.Function<GroundRings.Piece, VertexArena.@Nullable Range> rangeOf,
			boolean pack, CubeFace own) {
		for (CubeFace face : CubeFace.ALL) {
			for (GroundRings.Piece piece : pieces) {
				FarGroundMesh mesh = meshOf.apply(piece);
				VertexArena.Range range = rangeOf.apply(piece);

				if (piece.face() == face && mesh != null && range != null) {
					drawLeavingOutLoaded(piece, mesh, range, pack, own);
				}
			}

			if (Gathered.waiting() > 0) {
				pass.setUniform("DynamicTransforms", uniforms.apply(face));
				Gathered.flush(pass);
			}
		}
	}

	/**
	 * Runs of the far ground's quads gathered to be drawn in one call (the performance pass, 2026-12-19: drawn one by
	 * one, with a shader pack, which sets up its program again for every draw call, they took milliseconds a frame),
	 * each from the vertex buffer every patch is in. Where the device cannot draw many at once, they are drawn one by one.
	 */
	private static final class Gathered {
		private static java.nio.IntBuffer counts = org.lwjgl.system.MemoryUtil.memAllocInt(512), bases = org.lwjgl.system.MemoryUtil.memAllocInt(512);
		private static org.lwjgl.PointerBuffer offsets = org.lwjgl.system.MemoryUtil.memCallocPointer(512);
		private static int waiting;
		private static @Nullable Boolean together;

		static int waiting() {
			return waiting;
		}

		/** A run of quads, {@code indices} of them (six a quad), its first vertex {@code baseVertex} from the buffer's start. */
		static void add(int indices, int baseVertex) {
			if (waiting == counts.capacity()) {
				int more = waiting * 2;
				counts = org.lwjgl.system.MemoryUtil.memRealloc(counts, more);
				bases = org.lwjgl.system.MemoryUtil.memRealloc(bases, more);
				org.lwjgl.PointerBuffer grown = org.lwjgl.system.MemoryUtil.memCallocPointer(more);
				org.lwjgl.system.MemoryUtil.memFree(offsets);
				offsets = grown;
			}

			counts.put(waiting, indices);
			bases.put(waiting, baseVertex);
			waiting++;
		}

		/** Draws what was gathered, in one call where the device can. */
		static void flush(RenderPass pass) {
			if (waiting == 0) {
				return;
			}

			if (together == null) {
				together = RenderSystem.getDevice().getDeviceInfo().features().multiDrawDirectSeparate() && !"false".equals(System.getProperty("outercraft.multidraw"));
			}

			long start = DRAW_COST.start();

			if (together) {
				counts.clear().limit(waiting);
				bases.clear().limit(waiting);
				offsets.clear().limit(waiting);
				pass.multiDrawIndexed(offsets, counts, bases, waiting);
				counts.clear();
				bases.clear();
				offsets.clear();
			} else {
				for (int i = 0; i < waiting; i++) {
					pass.drawIndexed(counts.get(i), 1, 0, bases.get(i), 0);
				}
			}

			DRAW_COST.stop(start);
			drawRuns += waiting;
			waiting = 0;
		}
	}

	/** For tests: how many runs of far ground quads have been drawn (they are drawn many to a call, see {@link Gathered}). */
	public static volatile long drawRuns;

	/** For tests: how many bytes of graphics memory the far ground's patches take, and how big the buffer they are in is. */
	public static long groundArenaUsed() {
		return GroundRings.arenaUsed();
	}

	public static long groundArenaSize() {
		return GroundRings.arenaSize();
	}

	/** How many times the far ground's buffer has been packed into a smaller one. */
	public static int groundArenaCompactions() {
		return GroundRings.arenaCompactions();
	}

	/** The shader's map of what the game draws is of the camera's own face: for another face's patches, it is not asked (see far_ground.fsh). */
	private static Matrix4f otherFace(Matrix4f loaded) {
		return new Matrix4f(loaded).m03(-1);
	}

	/** The chunks of the neighboring faces the client holds and draws folded (see {@code FoldedFaces}), gathered once a frame. */
	private static final it.unimi.dsi.fastutil.longs.LongOpenHashSet folded = new it.unimi.dsi.fastutil.longs.LongOpenHashSet();

	/** Whether the game draws any of the camera's own face's chunks (not from space, where all of the ground is the far ground's). */
	private static boolean ownDrawnByTheGame = true;

	private static void gatherFolded() {
		folded.clear();
		ClientLevel level = Minecraft.getInstance().level;

		if (level != null && (Object) level.getChunkSource() instanceof FarChunks far) {
			for (long key : far.outercraft$farChunkKeys()) {
				if (!dev.outercraft.client.render.seam.FoldedFaces.waitsToBeBuilt(key)) {
					folded.add(key);
				}
			}
		}
	}

	/**
	 * Draws a patch's quads, but for those over chunks drawn as real blocks: on the camera's own face, the
	 * chunks the game draws, when asked ({@code pack}: a shader pack's programs cannot tell; OuterCraft's own
	 * shader leaves them out itself); on the neighboring faces, always, the chunks drawn folded over the edge
	 * (found on 2026-12-08: with a pack, the neighboring face's far trees stood among its real ones). Its quads
	 * are sorted by chunk, and drawn in runs between those left out.
	 */
	private static void drawLeavingOutLoaded(GroundRings.Piece piece, FarGroundMesh mesh, VertexArena.Range range, boolean pack, CubeFace own) {
		int[] bounds = piece.chunks;
		int half = CHUNK_MAP / 2;
		boolean ownFace = piece.face() == own;

		if (ownFace ? !pack || !ownDrawnByTheGame || bounds[2] < drawnMapX - half || bounds[0] >= drawnMapX + half || bounds[3] < drawnMapZ - half || bounds[1] >= drawnMapZ + half
				: folded.isEmpty()) {
			Gathered.add(mesh.quads() * 6, range.baseVertex());
			return;
		}

		int[] chunks = mesh.groupChunk(), first = mesh.groupFirst();
		float[] heights = mesh.groupHeights();
		Vec3 camera = Minecraft.getInstance().gameRenderer.mainCamera().position();
		int sections = Minecraft.getInstance().options.getEffectiveRenderDistance();
		int from = -1;

		for (int g = 0; g <= mesh.groups(); g++) {
			boolean drawn = g < mesh.groups() && (ownFace ? drawnByTheGame(chunks[g * 2], chunks[g * 2 + 1], heights[g * 2], heights[g * 2 + 1], camera, sections)
					: folded.contains(net.minecraft.world.level.ChunkPos.pack(chunks[g * 2], chunks[g * 2 + 1])));

			if (g < mesh.groups() && !drawn) {
				if (from < 0) {
					from = first[g];
				}

				continue;
			}

			if (from >= 0) {
				Gathered.add((first[g] - from) * 6, range.baseVertex() + from * 4);
				from = -1;
			}
		}
	}

	/**
	 * Whether the game draws the ground of a chunk of the camera's map from {@code low} to {@code high}, as
	 * last measured ({@link #drawnChunks}), as far up and down as it draws sections round the camera's
	 * ({@code sections} of them; Sodium, as far as its render distance reaches in any direction, and none
	 * past where its fog hides everything). From high up, the loaded ground below may be out of the game's
	 * reach (found on 2026-12-07: with a shader pack, flying up past the render distance, the ground
	 * beneath went, neither drawn by the game nor by this).
	 */
	private static boolean drawnByTheGame(int chunkX, int chunkZ, float low, float high, Vec3 camera, int sections) {
		int half = CHUNK_MAP / 2, dx = chunkX - drawnMapX, dz = chunkZ - drawnMapZ;

		if (dx < -half || dx >= half || dz < -half || dz >= half || !drawnMap[(dx + half) * CHUNK_MAP + dz + half]) {
			return false;
		}

		int cameraSection = Math.floorDiv((int) Math.floor(camera.y), 16);

		if (Math.floorDiv((int) Math.floor(low), 16) < cameraSection - sections || Math.floorDiv((int) Math.floor(high), 16) > cameraSection + sections) {
			return false;
		}

		if (SODIUM) {
			// Its farthest point from the camera, from its chunk's corner nearest it, as Sodium judges a section (its sections being whole: a block's grace).
			double nearX = Math.max(0, Math.abs(dx) - 1) * 16.0, nearZ = Math.max(0, Math.abs(dz) - 1) * 16.0;
			double below = Math.max(0, camera.y - (Math.floorDiv((int) Math.floor(low), 16) * 16 + 16)), above = Math.max(0, Math.floorDiv((int) Math.floor(high), 16) * 16 - camera.y);
			double up = Math.max(below, above);
			return Math.sqrt(nearX * nearX + up * up + nearZ * nearZ) < Math.min(sections * 16.0, fogCull);
		}

		return true;
	}

	/** The far ground's water: see-through, over the ground under it, hiding nothing behind it from what is drawn later. */
	private static final RenderPipeline WATER = RenderPipelines.register(RenderPipeline.builder(RenderPipelines.GLOBALS_SNIPPET)
			.withBindGroupLayout(BindGroupLayouts.PROJECTION)
			.withBindGroupLayout(BindGroupLayouts.FOG)
			.withBindGroupLayout(BindGroupLayouts.DYNAMIC_TRANSFORMS)
			.withBindGroupLayout(BindGroupLayouts.SAMPLER0_SAMPLER1_SAMPLER2)
			.withLocation(OuterCraft.id("pipeline/far_water"))
			.withVertexShader(OuterCraft.id("core/far_ground"))
			.withFragmentShader(OuterCraft.id("core/far_ground"))
			.withColorTargetState(new ColorTargetState(BlendFunction.TRANSLUCENT))
			.withVertexBinding(0, DefaultVertexFormat.BLOCK)
			.withPrimitiveTopology(PrimitiveTopology.QUADS)
			.withDepthStencilState(new DepthStencilState(DepthStencilState.DEFAULT.depthTest(), false))
			.withCull(true)
			.build());

	/** The far ground's leaves (and anything else with holes): as {@link #GROUND}, cut out (see far_ground.fsh). */
	private static final RenderPipeline GROUND_CUT_OUT = RenderPipelines.register(RenderPipeline.builder(RenderPipelines.GLOBALS_SNIPPET)
			.withBindGroupLayout(BindGroupLayouts.PROJECTION)
			.withBindGroupLayout(BindGroupLayouts.FOG)
			.withBindGroupLayout(BindGroupLayouts.DYNAMIC_TRANSFORMS)
			.withBindGroupLayout(BindGroupLayouts.SAMPLER0_SAMPLER1_SAMPLER2)
			.withLocation(OuterCraft.id("pipeline/far_ground_cut_out"))
			.withVertexShader(OuterCraft.id("core/far_ground"))
			.withFragmentShader(OuterCraft.id("core/far_ground"))
			.withColorTargetState(ColorTargetState.DEFAULT)
			.withVertexBinding(0, DefaultVertexFormat.BLOCK)
			.withPrimitiveTopology(PrimitiveTopology.QUADS)
			.withDepthStencilState(DepthStencilState.DEFAULT)
			.withCull(true)
			.build());

	/** The pipelines the far ground, its leaves and its water are drawn with: a shader pack draws them with its terrain and water programs instead (see {@code compat/iris}). */
	public static RenderPipeline groundPipeline() {
		return GROUND;
	}

	public static RenderPipeline cutOutPipeline() {
		return GROUND_CUT_OUT;
	}

	public static RenderPipeline waterPipeline() {
		return WATER;
	}

	/** How lit a face of the body is by the star: as the whole model's faces are (see {@link #drawBody}), without the starlight's color. */
	private static double lit(CubeFace face, @Nullable Vector3d sun) {
		if (sun == null) {
			return 1;
		}

		double facing = face.normalX() * sun.x + face.normalY() * sun.y + face.normalZ() * sun.z;
		return NIGHT_SIDE + (1 - NIGHT_SIDE) * Math.max(0, facing);
	}

	/** Lets go of a vertex buffer at the start of the next frame, once nothing drawn can still be using it. */
	static void retire(GpuBuffer buffer) {
		RETIRED.add(buffer);
	}

	/**
	 * Puts textured quads of far ground into the buffer they are drawn from, laid out as blocks are: for the game's own
	 * drawing, or ({@code extended}) for a shader pack's, which wants more of each vertex and fills it in itself.
	 */
	static VertexArena.Range uploadTextured(FarGroundMesh mesh, boolean extended, boolean opaque, VertexArena arena) {
		VertexArena.Range[] made = new VertexArena.Range[1];
		Runnable upload = () -> {
			// (Growable: laid out for a pack, each vertex takes more than the game's own layout says.)
			try (ByteBufferBuilder bytes = new ByteBufferBuilder(mesh.colors().length * DefaultVertexFormat.BLOCK.getVertexSize())) {
				BufferBuilder builder = new BufferBuilder(bytes, PrimitiveTopology.QUADS, DefaultVertexFormat.BLOCK);
				float[] positions = mesh.positions(), uvs = mesh.uvs();
				int[] colors = mesh.colors(), light = mesh.light(), blocks = mesh.blocks();
				PackTargets.BlockMarker marker = extended ? PackTargets.blockMarker : null;
				// A sea's floor is marked for OuterCraft's own shader by its alpha (see far_ground.fsh); a pack would take it as see-through.
				int solid = extended && opaque ? 0xFF000000 : 0;

				Vector3f normal = new Vector3f();

				for (int v = 0; v < colors.length; v++) {
					// Each quad's facing (a pack's layout has room for it; the game's has none, and leaves it out), and its block (for a pack).
					if (v % 4 == 0) {
						if (marker != null) {
							marker.mark(builder, blocks[v / 4]);
						}

						int p = v * 3;
						float ux = positions[p + 3] - positions[p], uy = positions[p + 4] - positions[p + 1], uz = positions[p + 5] - positions[p + 2];
						float wx = positions[p + 9] - positions[p], wy = positions[p + 10] - positions[p + 1], wz = positions[p + 11] - positions[p + 2];
						normal.set(uy * wz - uz * wy, uz * wx - ux * wz, ux * wy - uy * wx);

						if (normal.lengthSquared() > 0) {
							normal.normalize();
						}
					}

					builder.addVertex(positions[v * 3], positions[v * 3 + 1], positions[v * 3 + 2]).setColor(colors[v] | solid).setUv(uvs[v * 2], uvs[v * 2 + 1])
							.setLight(net.minecraft.util.LightCoordsUtil.pack(light[v] >> 4, light[v] & 15)).setNormal(normal.x, normal.y, normal.z);
				}

				if (marker != null) {
					marker.mark(builder, -1);
				}

				try (MeshData data = builder.buildOrThrow()) {
					java.nio.ByteBuffer vertices = data.vertexBuffer();
					made[0] = arena.put(vertices, vertices.remaining() / colors.length);
				}
			}
		};

		if (extended) {
			PackTargets.extendedBlocks.accept(upload);
		} else {
			PackTargets.plainBlocks.accept(upload);
		}

		return made[0];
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
	private static boolean drawCluster(RenderTarget target, ClientLevel level, Universe universe, Frame frame, Draw draw, Matrix3d spaceToMap, double t, float exposure) {
		OrbitingPlot plot = draw.plot();
		boolean inside = plot.equals(frame.plot());
		boolean coarse = !inside && plot.buildRadius() < COARSE_BELOW * draw.distance();
		Mesh mesh = clusterMesh(plot, coarse);

		if (mesh == null && !coarse) {
			mesh = clusterMesh(plot, true);
		}

		if (mesh == null) {
			return false;
		}

		Vector3d sun = new Vector3d();
		universe.stateOf(plot, t, sun, null);
		sun.negate().normalize();
		boolean[] left = inside ? rocksInLoadedChunks(level, plot) : null;
		boolean ground = frame.isFace();
		drawBody(target, mesh, draw.center(), spaceToMap, sun, new Vector3f(1), NIGHT_SIDE, haze(draw), ground ? exposure : 1, left, 0, false, 0);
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

	private static void requestCluster(OrbitingPlot plot, boolean coarse) {
		CLUSTER_MODELS.computeIfAbsent(plot.number() * 2L + (coarse ? 1 : 0),
				k -> CompletableFuture.supplyAsync(() -> AsteroidLod.build(plot, coarse ? AsteroidLod.COARSE : AsteroidLod.DETAILED)));
	}

	/** A cluster's mesh, uploading it first if its model has just finished; null while it is still being worked out. */
	private static @Nullable Mesh clusterMesh(OrbitingPlot plot, boolean coarse) {
		long key = plot.number() * 2L + (coarse ? 1 : 0);
		Mesh mesh = CLUSTER_MESHES.get(key);

		if (mesh != null) {
			return mesh;
		}

		requestCluster(plot, coarse);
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
	private static GpuBuffer upload(float[] positions, int[] colors, String name) {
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

	/**
	 * The color of the starlight reaching a body: white, less what other bodies hide, plus a dim red
	 * where it is hidden by a planet, whose air bends some reddened light round it into the shadow (as
	 * our Moon looks in a lunar eclipse).
	 */
	/** A star's far ground from its own: in its own colors (its model has its lava's and outcrops'), at full light. */
	private static final Vector3f LAVA_SEA = new Vector3f(1, 1, 1);
	/** A star's shine, before its tint: what its disk shows from afar over its ground, white-hot. */
	private static final Vector3f PHOTOSPHERE = new Vector3f(1.0f, 0.96f, 0.88f);
	/**
	 * Within this many of its half-widths of its middle a star's ground shows all through its shine, past this none of
	 * it; between, by how far on a log scale (as it grows in view), half of it at 4.
	 */
	private static final double SHINE_CLEARS = 2, SHINE_COVERS = 8;
	/** For tests: how much of the camera's own star's ground its shine covered when last drawn (0 to 1). */
	public static volatile float starShine = -1;

	/** How much of a star's ground its shine covers seen from this many of its half-widths off its middle (2026-12-19). */
	static float shine(double halfWidths) {
		double t = Math.clamp(Math.log(Math.max(halfWidths, 1e-9) / SHINE_CLEARS) / Math.log(SHINE_COVERS / SHINE_CLEARS), 0, 1);
		return (float) (t * t * (3 - 2 * t));
	}

	private static Vector3f sunlight(Eclipses.Shadow shadow) {
		float clear = (float) (1 - shadow.hidden()), red = (float) shadow.red();
		return new Vector3f(starTint).mul(clear).fma(red, SHADOW_RED);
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
		glow(target, center, glowRadius(distance, boundingRadius, GLARE), glare * GLARE.strength() * (1 - ring), GLARE.falloff(), new Vector3f(1.0f, 0.82f, 0.55f).mul(starTint));
		glow(target, center, Mth.lerp(ring, glowRadius(distance, boundingRadius, BLOOM), CORONA_SIZE * boundingRadius), Mth.lerp(ring, glare * BLOOM.strength(), CORONA_STRENGTH * haloFade),
				BLOOM.falloff(), new Vector3f(1.0f, 0.9f, 0.72f).lerp(CORONA, ring).mul(starTint));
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
		Matrix4f modelView = new Matrix4f().translation(inView).scale((float) (radius * shrink));
		RenderSystem.AutoStorageIndexBuffer quadIndices = RenderSystem.getSequentialBuffer(PrimitiveTopology.QUADS);

		try (RenderPass pass = RenderSystem.getDevice().createCommandEncoder()
				.createRenderPass(() -> "OuterCraft body glow", target.getColorTextureView(), Optional.empty(), target.getDepthTextureView(), OptionalDouble.empty())) {
			pass.setPipeline(RenderSystem.getCompiledPipeline(PackTargets.pipeline(HALO, target)));
			RenderSystem.bindDefaultUniforms(pass);
			pass.setVertexBuffer(0, haloQuad().slice());
			pass.setIndexBuffer(quadIndices.getBuffer(6), quadIndices.type());
			pass.setUniform("DynamicTransforms", RenderSystem.getDynamicUniforms().writeTransform(modelView, new Vector4f(color.mul(strength), falloff)));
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
	 * @param leftOut which of the mesh's parts not to draw, or null to draw it all
	 * @param leftOutWithin none of it is drawn closer to the camera than this, in blocks (0: all of it)
	 */
	private static void drawBody(RenderTarget target, Mesh mesh, Vector3d center, Matrix3d bodyToMap, @Nullable Vector3d sun, Vector3f sunlight, float nightSide,
			Vector3f haze, float exposure, boolean @Nullable [] leftOut, float leftOutWithin, boolean tinted, double band) {
		float shrink = (float) Math.min(1, DRAW_DISTANCE / (center.length() + mesh.boundingRadius()));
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
			pass.setVertexBuffer(0, mesh.vertices().slice());
			pass.setIndexBuffer(indices, quadIndices.type());
			CubeFace[] faces = CubeFace.ALL;

			// Each face lit by how squarely it looks at the star; since 2026-12-19 by the vertex (see distant_body.vsh),
			// mixed with the next face's light toward an edge as the daylight on the ground there is ({@code band} wide,
			// see FaceBlend), so that between a lit face and a dark one the light fades. Each vertex's face is told by the
			// shader, so all six are drawn at once (one draw a face, each with its own uniforms, until the performance
			// pass, 2026-12-19). Unlit (a star's), it is as bright as it is, or tinted so.
			Vector3f light = tinted ? new Vector3f(sunlight).mul(exposure) : new Vector3f(1);
			Matrix4f extra = new Matrix4f().m00(leftOutWithin * shrink);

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

		// The shrunken body has left depths that mean nothing to anything else; wipe them so that the
		// next body, and everything drawn after the sky, lands in front of it.
		RenderSystem.getDevice().createCommandEncoder().clearDepthTexture(target.getDepthTexture(), FARTHEST_DEPTH);
	}

	/** The body's mesh, uploading it first if its model has just finished; null while it is still being worked out. */
	private static @Nullable Mesh meshFor(BodySpec body, boolean coarse) {
		long key = key(body, coarse);

		if (!coarse) {
			Mesh remade = remade(body, key);

			if (remade != null) {
				return remade;
			}
		}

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
			request(body, false);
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
		return frame != null && (frame.isPlot() || MESHES.containsKey(key(frame.body(), false)));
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
			return dev.outercraft.universe.Interstellar.isIn(at.x, at.y, at.z) ? 1 : 0;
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

		// Deep in a frozen world: a dark sky where the far ground runs out, without sunset or stars.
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
