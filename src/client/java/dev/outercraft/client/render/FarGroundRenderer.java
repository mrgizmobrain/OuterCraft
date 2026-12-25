package dev.outercraft.client.render;

import java.nio.ByteBuffer;
import java.nio.IntBuffer;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.OptionalDouble;
import java.util.concurrent.atomic.AtomicLong;
import java.util.function.Consumer;
import java.util.function.Function;
import java.util.stream.Stream;

import org.joml.FrustumIntersection;
import org.joml.Matrix3d;
import org.joml.Matrix3f;
import org.joml.Matrix4f;
import org.joml.Matrix4fc;
import org.joml.Vector3d;
import org.joml.Vector3f;
import org.joml.Vector4f;
import org.jspecify.annotations.Nullable;
import org.lwjgl.PointerBuffer;
import org.lwjgl.system.MemoryUtil;

import com.mojang.blaze3d.pipeline.RenderTarget;
import com.mojang.blaze3d.platform.NativeImage;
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
import com.mojang.renderpearl.api.GpuFormat;
import com.mojang.renderpearl.api.pipeline.RenderPipeline;
import com.mojang.renderpearl.api.vertex.VertexFormat;
import com.mojang.renderpearl.api.textures.FilterMode;
import com.mojang.renderpearl.api.textures.GpuTextureView;

import it.unimi.dsi.fastutil.longs.LongOpenHashSet;

import net.fabricmc.loader.api.FabricLoader;
import net.minecraft.client.Camera;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.renderer.BindGroupLayouts;
import net.minecraft.client.renderer.RenderPipelines;
import net.minecraft.client.renderer.texture.DynamicTexture;
import net.minecraft.client.renderer.texture.TextureAtlas;
import net.minecraft.util.LightCoordsUtil;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.chunk.status.ChunkStatus;
import net.minecraft.world.level.material.FogType;
import net.minecraft.world.phys.Vec3;

import dev.outercraft.OuterCraft;
import dev.outercraft.client.render.FarGroundMesh.Kind;
import dev.outercraft.client.render.seam.FaceLightmaps;
import dev.outercraft.client.render.seam.FoldedFaces;
import dev.outercraft.compat.shaderpacks.PackSourcePatches;
import dev.outercraft.math.CubeFace;
import dev.outercraft.universe.BodySpec;
import dev.outercraft.universe.WorldScale;

import static dev.outercraft.client.render.DistantBodies.*;

/**
 * The far ground (its patches kept by {@link GroundRings}) drawn round the camera: left out where the loaded chunks
 * are; through a shader pack's programs and into its shadow map when one is in use; from one shared buffer
 * ({@link VertexArena}), many runs of quads to a draw call. Split out of {@link DistantBodies}, which works out where it
 * is drawn (2026-12-19).
 */
public final class FarGroundRenderer {
	private FarGroundRenderer() {
	}

	/** Makes sure its pipelines are registered as the game starts (they are made as the class is). */
	static void init() {
	}

	/**
	 * The ground underfoot in patches, to be drawn once everything else in the sky is.
	 *
	 * @param sun which way the star is, in the body's own axes; null for none
	 * @param own the face the camera is on
	 * @param sections how many sections above and below the camera's the game draws
	 * @param inSection where the camera is in its section, in its face's map
	 * @param section which section the camera is in, counted from the world's bottom
	 */
	record GroundDraw(BodySpec body, List<GroundRings.Piece> pieces, Vector3d center, double boundingRadius, Matrix3d bodyToMap, @Nullable Vector3d sun, CubeFace own,
			int sections, Vector3f inSection, int section, double cameraLight, double band, double core) {
	}

	/** (No offset, in what its programs are handed.) */
	private static final Vector3f NO_OFFSET = new Vector3f();

	/** How far under the body's deepest ground its core is taken to begin, for {@link #inView} (blocks). */
	static final int CORE_MARGIN = 4;
	/** How much wider than the camera's view the patches are kept within, for the view's bobbing and the like. */
	static final float VIEW_MARGIN = 1.25f;

	/**
	 * What OuterCraft's far ground shader is lit by (see far_ground.vsh, 2026-12-19): each face's light, two to a
	 * number (the first in thousandths, the second as what is over), and how far from an edge they are mixed, as the
	 * daylight on the ground is (see FaceBlend), its sign saying whether it is the water.
	 */
	static Vector4f faceLights(GroundDraw ground, CubeFace face, double ownLight, boolean water) {
		// From the ground, by its light atlas, as the real ground is (see #drawFaces): which face it is.
		if (FaceLightmaps.atlas(ground.body(), face) != null) {
			return new Vector4f(face.ordinal(), 0, 0, water ? -1 : 1);
		}

		float[] light = new float[CubeFace.ALL.length];

		for (CubeFace each : CubeFace.ALL) {
			light[each.ordinal()] = (float) Math.min(1, lit(each, ground.sun()) / ownLight);
		}

		return new Vector4f(twoInOne(light[0], light[1]), twoInOne(light[2], light[3]), twoInOne(light[4], light[5]), (float) ((water ? -1 : 1) * (1 + ground.band())));
	}

	/**
	 * Likewise for a shader pack's programs, which take one color for a face: its light against the camera's, or 1 with a pack
	 * that lights each face by its own daylight already (see {@link PackSourcePatches#lightsFaces}; darkened by both, the ground
	 * past the loaded chunks was darker than theirs, 2026-12-23).
	 */
	static Vector4f packLight(GroundDraw ground, CubeFace face, double ownLight) {
		float light = PackSourcePatches.lightsFaces() ? 1 : (float) Math.min(1, lit(face, ground.sun()) / ownLight);
		return new Vector4f(light, light, light, 1);
	}

	/**
	 * How much the undersides of seas are darkened with a shader pack, which lights them as the solid blocks they pass for. Near an
	 * edge, where there is little of the sea in front of them, they shone through it brighter and bluer than the deep sea beside
	 * them: a bright strip along the horizon (seen with Complementary, Photon and MakeUp, measured in nine packs, 2026-12-23).
	 */
	private static final Vector3f PACK_DEEP = new Vector3f(0.7f, 0.68f, 0.56f);

	static float twoInOne(float first, float second) {
		return Math.round(Math.clamp(first, 0, 1) * 1000) + Math.min(Math.clamp(second, 0, 1), 0.999f);
	}

	/** Chunks a side of the map of which sections round the camera's the game draws (a texture; see far_ground.fsh). */
	static final int CHUNK_MAP = 72;
	/** Sodium draws the loaded chunks' sections by a rule of its own (see far_ground.fsh). */
	static final boolean SODIUM = FabricLoader.getInstance().isModLoaded("sodium");

	/** Where the fog hides everything, as last set up: Sodium draws no section past it (its fog occlusion). */
	public static volatile float fogCull = Float.MAX_VALUE;
	/** Where the fog that ends at {@link #fogCull} begins (blocks): things drawn over the finished picture fade between them as the world does. */
	public static volatile float fogStart = Float.MAX_VALUE;
	static @Nullable DynamicTexture chunkMap;
	/** The same, for drawing with a shader pack (see {@link #drawLeavingOutLoaded}), and the chunk in its middle. */
	static final boolean[] drawnMap = new boolean[CHUNK_MAP * CHUNK_MAP];
	static int drawnMapX, drawnMapZ;
	/** When the map was last made, and how often it is made again (as chunks arrive; once every few frames until 2026-12-19, which at a thousand frames a second was hundreds of times a second). */
	static long mappedNanos;
	static final long MAP_EVERY = 50_000_000L;

	/** The map of drawn sections as it was last filled in with those built (see {@link #drawnSections}): the camera's chunk, the version, and when. */
	private static long sectionsAt = Long.MIN_VALUE, sectionsNanos;
	private static int sectionsVersion, sectionsRemovals;
	/** Sections newly built are taken into the map at most this often (nanoseconds); those let go of, at once. */
	private static final long SECTIONS_EVERY = 16_000_000L;

	/** Makes the map of drawn sections, if there is none (or of another height). */
	static void ensureMap(ClientLevel level) {
		int rows = (level.getSectionsCount() + 31) / 32;

		if (chunkMap == null || chunkMap.getPixels().getHeight() != CHUNK_MAP * rows) {
			if (chunkMap != null) {
				chunkMap.close();
			}

			chunkMap = new DynamicTexture(() -> "OuterCraft drawn sections", CHUNK_MAP, CHUNK_MAP * rows, true);
			mappedAt = sectionsAt = Long.MIN_VALUE;
		}
	}

	/**
	 * The map of the sections round the camera's which the game draws, as they are now: those it has built (told by
	 * {@link DrawnSections}), or where that is not known, all of the chunks it has what it needs to build ({@link
	 * #drawnChunks}). Of the camera's own face only: the neighboring faces' are drawn folded (see {@link
	 * #drawLeavingOutLoaded}).
	 */
	static void drawnSections(ClientLevel level, Vec3 camera, int distance) {
		ensureMap(level);
		drawnChunks(level, camera, distance);

		if (!DrawnSections.KNOWN) {
			return;
		}

		int cx = (int) Math.floor(camera.x / 16), cz = (int) Math.floor(camera.z / 16), half = CHUNK_MAP / 2;
		long here = ChunkPos.pack(cx, cz), now = System.nanoTime();

		if (here == sectionsAt && sectionsRemovals == DrawnSections.removals()
				&& (sectionsVersion == DrawnSections.version() || now - sectionsNanos < SECTIONS_EVERY)) {
			return;
		}

		sectionsAt = here;
		sectionsNanos = now;
		sectionsVersion = DrawnSections.version();
		sectionsRemovals = DrawnSections.removals();
		NativeImage pixels = chunkMap.getPixels();

		for (int row = 0; row < pixels.getHeight() / CHUNK_MAP; row++) {
			for (int dx = -half; dx < half; dx++) {
				for (int dz = -half; dz < half; dz++) {
					pixels.setPixel(dx + half, dz + half + row * CHUNK_MAP, DrawnSections.bits(cx + dx, cz + dz, row));
				}
			}
		}

		chunkMap.upload();
	}

	/**
	 * Marks which chunks round the camera's the game has what it needs to draw: those within its render
	 * distance (a chunk's grace given, as {@code ChunkTrackingView.isInViewDistance} has it) that are
	 * loaded, with all eight round them loaded too (it builds none before). Every few frames, as chunks arrive.
	 */
	private static void drawnChunks(ClientLevel level, Vec3 camera, int distance) {
		int cx = (int) Math.floor(camera.x / 16), cz = (int) Math.floor(camera.z / 16), half = CHUNK_MAP / 2, w = CHUNK_MAP + 2;
		long here = ChunkPos.pack(cx, cz);

		if (here == mappedAt && System.nanoTime() - mappedNanos < MAP_EVERY) {
			// (Measured again at once in a new chunk: after a teleport, what was drawn round the old one says nothing.)
			return;
		}

		mappedAt = here;
		mappedNanos = System.nanoTime();
		boolean[] loaded = new boolean[w * w];

		for (int dx = -half - 1; dx <= half; dx++) {
			for (int dz = -half - 1; dz <= half; dz++) {
				loaded[(dx + half + 1) * w + dz + half + 1] = level.getChunkSource().getChunk(cx + dx, cz + dz, ChunkStatus.FULL, false) != null;
			}
		}

		NativeImage pixels = chunkMap.getPixels();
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

				drawnMap[(dx + half) * CHUNK_MAP + dz + half] = drawn;

				if (!DrawnSections.KNOWN) {
					for (int row = 0; row < pixels.getHeight() / CHUNK_MAP; row++) {
						pixels.setPixel(dx + half, dz + half + row * CHUNK_MAP, drawn ? -1 : 0);
					}
				}
			}
		}

		if (!DrawnSections.KNOWN) {
			chunkMap.upload();
		}

		drawnAround = (int) reach;
		drawnMapX = cx;
		drawnMapZ = cz;
	}

	/**
	 * How many chunks round the camera's the game has what it needs to draw, as last measured ({@link #drawnChunks}): the
	 * far ground's patches are left out only within them, so that while chunks are still arriving (just after
	 * joining, say) it is drawn where they are not yet, rather than nothing (found on 2026-12-02). Where it is known
	 * which are drawn, patch by patch instead (see {@link GroundRings}).
	 */
	static int drawnAround;
	/** The camera's chunk when they were measured. */
	static long mappedAt = Long.MIN_VALUE;

	static @Nullable GroundDraw ringsToDraw;

	/** For tests: leaves the far ground underfoot out, to tell what is the real ground's. */
	public static volatile boolean hideGround;

	/**
	 * How far the far ground reaches, for the camera's far plane (see {@code CameraMixin}); 0 when it is
	 * not drawn. Read as the next frame is set up.
	 */
	static volatile float groundFar;

	public static float groundFar() {
		return groundFar;
	}

	/** The ground underfoot is drawn this much farther than it is (scaled about the camera: where it is on the screen is unchanged), so that the real ground, where it is the same, wins. */
	static final float PUSH = 1.002f;

	/**
	 * The far ground's vertices for OuterCraft's own drawing, packed (the performance pass, round 3, 2026-12-19: in the
	 * game's block layout each took 28 bytes, some 280 MB round the middle of Cradle's top face): its place in the body
	 * to the nearest eighth of a block (within a sixteenth: a fraction of a pixel this far off; corners shared by quads
	 * round alike, so nothing cracks) and its light (block light times 16 plus sky light) as four 16-bit numbers, its
	 * color, and its place in the block atlas as two 16-bit fractions, 16 bytes in all. A shader pack's programs want the
	 * game's layout, and have it.
	 */
	static final VertexFormat PACKED = VertexFormat.builder(0).addAttribute("Position", GpuFormat.RGBA16_SINT).addAttribute("Color", GpuFormat.RGBA8_UNORM)
			.addAttribute("UV0", GpuFormat.RG16_UNORM).build();
	static final int PACKED_SIZE = 16;
	/** Steps of a packed place, a block (see far_ground.vsh): a place packs to a 16-bit number up to 4,095 blocks from the body's middle. */
	static final int PACKED_STEPS = 8;
	/** For tests: vertices too far from the body's middle to pack (there should be none: no body is that big). */
	public static final AtomicLong packedOutOfReach = new AtomicLong();

	/** The ground underfoot past the loaded chunks: blocks lit by the lightmap, as the real ground is, with their true depths. */
	static final RenderPipeline GROUND = RenderPipelines.register(RenderPipeline.builder(RenderPipelines.GLOBALS_SNIPPET)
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
		return Math.min(minecraft.options.getEffectiveRenderDistance(), WorldScale.viewCap(level.getHeight()));
	}

	/** Whether this frame has drawn (or tried to draw) the ground underfoot in patches. */
	static boolean groundRings;

	/** For tests: how many patches of far ground the last frame drew (0 while the whole model stands in for them), and the finest level among them. */
	public static int groundPiecesDrawn() {
		return GroundRings.piecesDrawn;
	}

	/** For tests: how many planes the grass, flowers and shrubs on the far ground now drawn come to. */
	public static int plantPlanes() {
		return GroundRings.plantPlanes();
	}

	/**
	 * For tests: how high up in the map the far ground's solid blocks and leaves reach in a chunk of the camera's face, of what a shader
	 * pack is given to draw; {@code -Float.MAX_VALUE} for none of it.
	 */
	public static float highestWithPack(CubeFace own, int chunkX, int chunkZ) {
		return GroundRings.highestWithPack(own, chunkX, chunkZ, Minecraft.getInstance().gameRenderer.mainCamera().position(),
				Minecraft.getInstance().options.getEffectiveRenderDistance());
	}

	/** For tests: how many patches of far ground are wanted but not drawn as they should be yet. */
	public static int groundWaiting() {
		return GroundRings.waiting();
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
	static List<GroundRings.Piece> inView(List<GroundRings.Piece> pieces, Matrix4f modelView, Vector3d eye, double core) {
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
	static boolean behindCore(Vector3d eye, float[] box, double core) {
		for (int corner = 0; corner < 8; corner++) {
			double x = (corner & 1) == 0 ? box[0] : box[3], y = (corner & 2) == 0 ? box[1] : box[4], z = (corner & 4) == 0 ? box[2] : box[5];

			if (!throughCube(eye.x, eye.y, eye.z, x, y, z, core)) {
				return false;
			}
		}

		return true;
	}

	/** Whether the line from a to b passes through the cube from -c to c each way (slabs). */
	static boolean throughCube(double ax, double ay, double az, double bx, double by, double bz, double c) {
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
	 * ground: in the sections the game draws (those it has built, from a map of them, within its render
	 * distance), so the two meet exactly; on the neighboring faces, the chunks drawn folded over the edge.
	 */
	static void drawRings(RenderTarget target, GroundDraw ground) {
		Vector3d center = ground.center();
		Matrix4f view = RenderSystem.getModelViewMatrixCopy();
		Matrix4f modelView = new Matrix4f(view).scale(PUSH)
				.translate((float) center.x, (float) center.y, (float) center.z)
				.mul(new Matrix4f().set(ClientSky.toFloat(ground.bodyToMap())));
		groundFar = (float) ((center.length() + ground.boundingRadius()) * PUSH) + 16;
		List<GroundRings.Piece> pieces = inView(ground.pieces(), modelView, new Matrix3d(ground.bodyToMap()).transpose().transform(new Vector3d(center).negate()), ground.core());
		RenderSystem.AutoStorageIndexBuffer quadIndices = RenderSystem.getSequentialBuffer(PrimitiveTopology.QUADS);
		int most = pieces.stream().mapToInt(GroundRings.Piece::mostQuads).max().orElse(0);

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
		inFluid = Minecraft.getInstance().gameRenderer.mainCamera().getFluidInCamera() != FogType.NONE;

		ownDrawnByTheGame = !fromSpace;

		foldedDrawn = !fromSpace;

		if (fromSpace || DrawnSections.KNOWN) {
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
		// the camera's map, where the camera is in its section, which section that is of the world's from the bottom, and how
		// many sections above and below the camera's are drawn; and whether the camera is on the ground, when the game's fog there (a hothouse's haze,
		// a storm, under water: the game's fog wall at the loaded chunks' edge is taken away) covers the far ground as it covers them.
		// A pack's programs take this as the texture's matrix: none, there.
		Vector3f in = ground.inSection();
		Matrix4f loaded = pack ? new Matrix4f() : new Matrix4f().set(new Matrix3f(view).transpose().scale(1 / PUSH)).m30(in.x).m31(in.y).m32(in.z).m33(ground.section()).m03(ground.sections())
				.m13(SODIUM ? Math.min(ground.sections() * 16f, fogCull + 0.5f) : 0)
				.m23(fromSpace ? 0 : 1);
		double ownLight = ground.cameraLight();
		var atlas = Minecraft.getInstance().getTextureManager().getTexture(TextureAtlas.LOCATION_BLOCKS).getTextureView();

		// Each face lit as it is.
		Function<CubeFace, GpuBufferSlice> faceUniforms = face -> {
			int f = face.ordinal();

			if (uniforms[f] == null) {
				uniforms[f] = RenderSystem.getDynamicUniforms().writeTransform(modelView, pack ? packLight(ground, face, ownLight) : faceLights(ground, face, ownLight, false), NO_OFFSET,
						face == ground.own() ? loaded : otherFace(loaded));
			}

			return uniforms[f];
		};

		try (RenderPass pass = farGroundPass(into, atlas, indices, quadIndices)) {
			pass.setVertexBuffer(0, arena.slice());
			pass.setPipeline(RenderSystem.getCompiledPipeline(pack ? GROUND : PackTargets.pipeline(GROUND_PACKED, into)));
			drawFaces(pass, pieces, faceUniforms, Kind.SOLID, pack, ground);
			drawFaces(pass, pieces, !pack ? faceUniforms : face -> RenderSystem.getDynamicUniforms().writeTransform(modelView,
					packLight(ground, face, ownLight).mul(PACK_DEEP.x, PACK_DEEP.y, PACK_DEEP.z, 1), NO_OFFSET, face == ground.own() ? loaded : otherFace(loaded)), Kind.UNDERSIDE, pack, ground);
			// Leaves (and anything else with holes), cut out as the game draws them: what is under them shows through.
			pass.setPipeline(RenderSystem.getCompiledPipeline(pack ? GROUND_CUT_OUT : PackTargets.pipeline(GROUND_CUT_OUT_PACKED, into)));
			drawFaces(pass, pieces, faceUniforms, Kind.CUT_OUT, pack, ground);

			if (!fromSpace) {
				pass.setPipeline(RenderSystem.getCompiledPipeline(pack ? PLANTS : PackTargets.pipeline(PLANTS_PACKED, into)));
				drawFaces(pass, pieces, faceUniforms, Kind.PLANT, pack, ground);
			}

			// From space there is nothing of the world's among it, and what stands in front of the planet is drawn next.
			if (fromSpace && !pack) {
				drawWater(pass, PackTargets.pipeline(WATER_PACKED, into), pieces, ground, modelView, loaded, ownLight, false);
			}
		}

		waterInTheWorld = fromSpace || pack ? null : pass -> {
			GpuBuffer arenaNow = GroundRings.arenaBuffer();

			if (arenaNow != null) {
				bind(pass, atlas, quadIndices.getBuffer(most * 6), quadIndices);
				pass.setVertexBuffer(0, arenaNow.slice());
				drawWater(pass, PackTargets.pipeline(WATER_IN_THE_WORLD, into), pieces, ground, modelView, loaded, ownLight, false);
			}
		};

		// With a pack, the water is drawn after the world's solid ground, as the game's own water is (see
		// #drawWaterAfterTheWorld): the pack keeps what is see-through apart, and would lay it over everything.
		pendingWater = pack ? () -> {
			GpuBuffer arenaNow = GroundRings.arenaBuffer();

			if (arenaNow != null) {
				try (RenderPass pass = farGroundPass(into, atlas, quadIndices.getBuffer(most * 6), quadIndices)) {
					pass.setVertexBuffer(0, arenaNow.slice());
					drawWater(pass, WATER, pieces, ground, modelView, loaded, ownLight, true);
				}
			}
		} : null;
	}

	/**
	 * The far ground drawn in the last frame, and where the camera was then, for a shader pack's shadow pass
	 * in this one, which comes before it is drawn (see {@link #drawShadow}). Its patches are let go of only as
	 * it is drawn, after the pass.
	 */
	static @Nullable GroundDraw shadowGround;
	static @Nullable Vec3 shadowCamera;
	/** The patches the shadow map sees in the pass being drawn, and where they are, for their water (see {@link #drawShadowWater}). */
	private static List<GroundRings.Piece> shadowPieces = List.of();
	private static @Nullable GpuBufferSlice shadowPlace;

	/**
	 * Draws the far ground's solid ground and leaves into a shader pack's shadow map, from the star
	 * ({@code shadowModelView}, about the camera now at x, y, z), as the pack draws its terrain there (the pack's
	 * shadow programs draw it, see compat/iris): its hills and trees cast shadows on the ground and are shaded
	 * by what is round them. Over the chunks the game draws, its own terrain casts them. With the far ground
	 * of the last frame (this frame's is worked out as the sky is drawn, after the pass).
	 *
	 * @param casts whether a box can shade anything in the picture
	 */
	public static void drawShadow(Matrix4fc shadowModelView, Matrix4fc shadowProjection, double x, double y, double z, BoxTest casts) {
		GroundDraw ground = shadowGround;
		Vec3 then = shadowCamera;
		RenderTarget into = Minecraft.getInstance().gameRenderer.mainRenderTarget();
		shadowPlace = null;

		if (ground == null || then == null || chunkMap == null || into.getColorTextureView() == null || into.getDepthTextureView() == null) {
			return;
		}

		List<GroundRings.Piece> pieces = ground.pieces();
		int most = pieces.stream().mapToInt(GroundRings.Piece::mostQuads).max().orElse(0);
		ownDrawnByTheGame = ground.sections() >= 0;
		GpuBuffer arena = GroundRings.arenaBuffer();

		if (most == 0 || arena == null) {
			return;
		}

		Vector3d center = ground.center();
		// From the body's coordinates to the camera, along its map's axes.
		Matrix4f place = new Matrix4f().translation((float) (center.x + then.x - x), (float) (center.y + then.y - y), (float) (center.z + then.z - z))
				.mul(new Matrix4f().set(ClientSky.toFloat(ground.bodyToMap())));
		Matrix4f modelView = new Matrix4f(shadowModelView).mul(place);
		GpuBufferSlice uniforms = RenderSystem.getDynamicUniforms().writeTransform(modelView, new Vector4f(1, 1, 1, 1), new Vector3f(), new Matrix4f());
		RenderSystem.AutoStorageIndexBuffer quadIndices = RenderSystem.getSequentialBuffer(PrimitiveTopology.QUADS);
		var atlas = Minecraft.getInstance().getTextureManager().getTexture(TextureAtlas.LOCATION_BLOCKS).getTextureView();
		// Only the patches the shadow map sees (the performance pass, 2026-12-19): it reaches only as far as the pack's
		// shadow distance, and the rest of the planet's far ground, drawn into it every frame, was thrown away after
		// all its vertices were worked out.
		FrustumIntersection seen = new FrustumIntersection(new Matrix4f(shadowProjection).mul(modelView));
		List<GroundRings.Piece> inView = new ArrayList<>(pieces.size());
		// Nor those wholly farther from the star than anything near enough the camera to be shaded by the map (twice the
		// map's half-width), which shade nothing seen: the map's view reaches along the starlight right through the
		// planet. (Its view looks down its -z, the way the game's does, if its projection's depth falls as z does.)
		float toStar = shadowProjection.m22() < 0 ? 1 : -1;
		float shaded = 2 / Math.abs(shadowProjection.m00());
		float cameraDepth = toStar * shadowModelView.m32();
		Vector3f least = new Vector3f(), greatest = new Vector3f();

		for (GroundRings.Piece piece : pieces) {
			float[] box = piece.bounds();

			if (box[0] <= box[3] && seen.testAab(box[0], box[1], box[2], box[3], box[4], box[5])) {
				float nearest = toStar * modelView.m32() + Math.max(toStar * modelView.m02() * box[0], toStar * modelView.m02() * box[3])
						+ Math.max(toStar * modelView.m12() * box[1], toStar * modelView.m12() * box[4]) + Math.max(toStar * modelView.m22() * box[2], toStar * modelView.m22() * box[5]);

				place.transformAab(box[0], box[1], box[2], box[3], box[4], box[5], least, greatest);

				if (nearest >= cameraDepth - shaded && casts.test(least.x, least.y, least.z, greatest.x, greatest.y, greatest.z)) {
					inView.add(piece);
				}
			}
		}

		shadowPiecesCulled = pieces.size() - inView.size();
		shadowPieces = inView;
		shadowPlace = uniforms;

		try (RenderPass pass = farGroundPass(into, atlas, quadIndices.getBuffer(most * 6), quadIndices)) {
			pass.setVertexBuffer(0, arena.slice());
			pass.setUniform("DynamicTransforms", uniforms);
			shadowPiecesDrawn = drawShadowOf(pass, GROUND, Kind.SOLID, ground.own());
			drawShadowOf(pass, GROUND_CUT_OUT, Kind.CUT_OUT, ground.own());
		}
	}

	/**
	 * Draws the far ground's water into a shader pack's shadow map, once all that is solid is in it and the pack has kept a copy, as the
	 * game's own see-through terrain is: a pack takes from there how deep the water over a floor is, and the light's color through it. (Until 2026-12-23
	 * there was none, and the undersides of far seas were in the map as solid ground: their floors were in shade, in a straight line where the loaded chunks end.)
	 */
	public static void drawShadowWater() {
		GroundDraw ground = shadowGround;
		GpuBufferSlice place = shadowPlace;
		RenderTarget into = Minecraft.getInstance().gameRenderer.mainRenderTarget();
		GpuBuffer arena = GroundRings.arenaBuffer();
		shadowPlace = null;
		int most = shadowPieces.stream().mapToInt(GroundRings.Piece::mostQuads).max().orElse(0);

		if (ground == null || place == null || most == 0 || arena == null || into.getColorTextureView() == null || into.getDepthTextureView() == null) {
			return;
		}

		RenderSystem.AutoStorageIndexBuffer quadIndices = RenderSystem.getSequentialBuffer(PrimitiveTopology.QUADS);
		var atlas = Minecraft.getInstance().getTextureManager().getTexture(TextureAtlas.LOCATION_BLOCKS).getTextureView();

		try (RenderPass pass = farGroundPass(into, atlas, quadIndices.getBuffer(most * 6), quadIndices)) {
			pass.setVertexBuffer(0, arena.slice());
			pass.setUniform("DynamicTransforms", place);
			drawShadowOf(pass, WATER, Kind.WATER, ground.own());
		}
	}

	/** Draws the quads of a kind of the patches the shadow map sees; how many patches have any. */
	private static int drawShadowOf(RenderPass pass, RenderPipeline pipeline, Kind kind, CubeFace own) {
		int drawn = 0;
		pass.setPipeline(RenderSystem.getCompiledPipeline(pipeline));

		for (GroundRings.Piece piece : shadowPieces) {
			VertexArena.Range range = piece.range(kind);

			if (range != null && range.stride() != PACKED_SIZE) {
				drawLeavingOutLoaded(piece, kind, range, true, own);
				drawn++;
			}
		}

		Gathered.flush(pass);
		return drawn;
	}

	/** For tests: how many patches of far ground the last shadow pass drew, and how many it left out as out of its view. */
	public static volatile int shadowPiecesDrawn, shadowPiecesCulled;

	/** A test of a box from its least to its greatest corner, from the camera, along its map's axes. */
	@FunctionalInterface
	public interface BoxTest {
		boolean test(float minX, float minY, float minZ, float maxX, float maxY, float maxZ);
	}

	/** The far ground's water, waiting to be drawn after the world's solid ground (with a shader pack). */
	static @Nullable Runnable pendingWater;

	/** Draws the far ground's water now, if it waits (with a shader pack: after the world's solid ground, before the clouds). */
	public static void drawWaterAfterTheWorld() {
		Runnable water = pendingWater;
		pendingWater = null;

		if (water != null) {
			water.run();
		}
	}

	static RenderPass farGroundPass(RenderTarget into, GpuTextureView atlas, GpuBuffer indices,
			RenderSystem.AutoStorageIndexBuffer quadIndices) {
		RenderPass pass = RenderSystem.getDevice().createCommandEncoder()
				.createRenderPass(() -> "OuterCraft far ground", into.getColorTextureView(), Optional.empty(), into.getDepthTextureView(), OptionalDouble.empty());
		RenderSystem.bindDefaultUniforms(pass);
		bind(pass, atlas, indices, quadIndices);
		return pass;
	}

	/** What every drawing of the far ground's quads needs. */
	private static void bind(RenderPass pass, GpuTextureView atlas, GpuBuffer indices, RenderSystem.AutoStorageIndexBuffer quadIndices) {
		pass.setUniform("Sampler0", atlas, RenderSystem.getSamplerCache().getClampToEdge(FilterMode.NEAREST, true));
		pass.setUniform("Sampler1", chunkMap.getTextureView(), RenderSystem.getSamplerCache().getClampToEdge(FilterMode.NEAREST));
		pass.setUniform("Sampler2", Minecraft.getInstance().gameRenderer.lightmap(),
				RenderSystem.getSamplerCache().getClampToEdge(FilterMode.LINEAR));
		pass.setIndexBuffer(indices, quadIndices.type());
	}

	/** The far ground's water, waiting for its place in the world's own drawing (on the ground, without a shader pack). */
	private static @Nullable Consumer<RenderPass> waterInTheWorld;

	/**
	 * Draws the far ground's water, if it waits: after all that is solid in the world and before what is see-through, as the
	 * game's own is, so that what is behind it is seen through it, and any water behind it, drawn after it, is hidden by it. (Until
	 * 2026-12-23 it was drawn with the rest of the far ground, under the world: the neighboring face's real chunks, drawn farther off
	 * than the camera's own face's, lay over the far sea in front of them, a strip of another color past the loaded chunks.)
	 *
	 * @param open the game's own pass, if it has one open; else one is made
	 */
	public static void drawWaterInTheWorld(@Nullable RenderPass open) {
		Consumer<RenderPass> water = waterInTheWorld;
		waterInTheWorld = null;

		if (water == null) {
			return;
		}

		if (open != null) {
			water.accept(open);
			return;
		}

		RenderTarget into = Minecraft.getInstance().gameRenderer.mainRenderTarget();

		if (into.getColorTextureView() != null && into.getDepthTextureView() != null) {
			try (RenderPass pass = RenderSystem.getDevice().createCommandEncoder()
					.createRenderPass(() -> "OuterCraft far water", into.getColorTextureView(), Optional.empty(), into.getDepthTextureView(), OptionalDouble.empty())) {
				RenderSystem.bindDefaultUniforms(pass);
				water.accept(pass);
			}
		}
	}

	/** The water over the far ground, see-through (its color modulator's alpha 0 tells OuterCraft's shader so). */
	static void drawWater(RenderPass pass, RenderPipeline pipeline, List<GroundRings.Piece> pieces, GroundDraw ground, Matrix4f modelView, Matrix4f loaded,
			double ownLight, boolean pack) {
		pass.setPipeline(RenderSystem.getCompiledPipeline(pipeline));
		drawFaces(pass, pieces,
				face -> RenderSystem.getDynamicUniforms().writeTransform(modelView, pack ? packLight(ground, face, ownLight) : faceLights(ground, face, ownLight, true), NO_OFFSET,
						face == ground.own() ? loaded : otherFace(loaded)),
				Kind.WATER, pack, ground);
	}

	/**
	 * Draws the patches' quads of one kind (their vertices bound, from {@link GroundRings#arenaBuffer}), a call a face
	 * at most, each face with its own uniforms (asked for only for a face with something to draw).
	 */
	static void drawFaces(RenderPass pass, List<GroundRings.Piece> pieces, Function<CubeFace, GpuBufferSlice> uniforms, Kind kind, boolean pack, GroundDraw ground) {
		for (GroundRings.Piece piece : pieces) {
			BY_FACE[piece.face().ordinal()].add(piece);
		}

		for (CubeFace face : CubeFace.ALL) {
			List<GroundRings.Piece> ofFace = BY_FACE[face.ordinal()];

			for (GroundRings.Piece piece : ofFace) {
				VertexArena.Range range = piece.range(kind);

				// (Only those laid out for this drawing: as a pack comes or goes, patches are laid out again a few at a time.)
				if (range != null && (range.stride() == PACKED_SIZE) != pack) {
					drawLeavingOutLoaded(piece, kind, range, pack, ground.own());
				}
			}

			ofFace.clear();

			if (Gathered.waiting() > 0) {
				pass.setUniform("DynamicTransforms", uniforms.apply(face));
				GpuTextureView light = pack ? null : FaceLightmaps.atlas(ground.body(), face);
				pass.setUniform("Sampler2", light != null ? light : Minecraft.getInstance().gameRenderer.lightmap(), RenderSystem.getSamplerCache().getClampToEdge(FilterMode.LINEAR));
				Gathered.flush(pass);
			}
		}
	}

	/** The patches of each face, sorted out once a draw (render thread only). */
	@SuppressWarnings("unchecked")
	static final List<GroundRings.Piece>[] BY_FACE = Stream.generate(ArrayList::new).limit(CubeFace.values().length).toArray(List[]::new);

	/**
	 * Runs of the far ground's quads gathered to be drawn in one call (the performance pass, 2026-12-19: drawn one by
	 * one, with a shader pack, which sets up its program again for every draw call, they took milliseconds a frame),
	 * each from the vertex buffer every patch is in. Where the device cannot draw many at once, they are drawn one by one.
	 */
	static final class Gathered {
		private static IntBuffer counts = MemoryUtil.memAllocInt(512), bases = MemoryUtil.memAllocInt(512);
		private static PointerBuffer offsets = MemoryUtil.memCallocPointer(512);
		private static int waiting;
		private static @Nullable Boolean together;

		static int waiting() {
			return waiting;
		}

		/** A run of quads, {@code indices} of them (six a quad), its first vertex {@code baseVertex} from the buffer's start. */
		static void add(int indices, int baseVertex) {
			if (waiting == counts.capacity()) {
				int more = waiting * 2;
				counts = MemoryUtil.memRealloc(counts, more);
				bases = MemoryUtil.memRealloc(bases, more);
				PointerBuffer grown = MemoryUtil.memCallocPointer(more);
				MemoryUtil.memFree(offsets);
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
	static Matrix4f otherFace(Matrix4f loaded) {
		return new Matrix4f(loaded).m03(-1);
	}

	/** The chunks of the neighboring faces the client holds and draws folded (see {@code FoldedFaces}), gathered once a frame where {@link DrawnSections} does not know. */
	static final LongOpenHashSet folded = new LongOpenHashSet();
	/** Whether the neighboring faces' chunks are drawn folded at all (not from space). */
	private static boolean foldedDrawn = true;

	/** Whether the camera is in water (or another fluid). */
	private static boolean inFluid;

	/** Whether the game draws any of the camera's own face's chunks (not from space, where all of the ground is the far ground's). */
	static boolean ownDrawnByTheGame = true;

	static void gatherFolded() {
		folded.clear();
		ClientLevel level = Minecraft.getInstance().level;

		if (level != null && (Object) level.getChunkSource() instanceof FarChunks far) {
			for (long key : far.outercraft$farChunkKeys()) {
				if (!FoldedFaces.waitsToBeBuilt(key)) {
					folded.add(key);
				}
			}
		}
	}

	/**
	 * Draws a patch's quads of a kind, but for those over chunks drawn as real blocks: on the camera's own face, the
	 * chunks the game draws, when asked ({@code pack}: a shader pack's programs cannot tell; OuterCraft's own
	 * shader leaves them out itself), section by section, as that does; on the neighboring faces, always, the chunks drawn folded over the edge
	 * (found on 2026-12-08: with a pack, the neighboring face's far trees stood among its real ones). Its quads
	 * are sorted by chunk and section, and drawn in runs between those left out. The undersides of their seas are drawn in those
	 * chunks too, but for a camera in the water: seen through this face's sea at the edge, the sky shone through theirs
	 * (a border across the sea where the loaded chunks end, until 2026-12-23).
	 */
	static void drawLeavingOutLoaded(GroundRings.Piece piece, Kind kind, VertexArena.Range range, boolean pack, CubeFace own) {
		FarGroundMesh mesh = piece.mesh(kind);
		int[] bounds = piece.chunks;
		int half = CHUNK_MAP / 2;
		boolean ownFace = piece.face() == own;

		int sides = kind.sides(pack);

		if (kind == Kind.UNDERSIDE && !ownFace && !inFluid) {
			gather(range, 0, mesh.quads(), sides);
			return;
		}

		if (ownFace ? !pack || !ownDrawnByTheGame || bounds[2] < drawnMapX - half || bounds[0] >= drawnMapX + half || bounds[3] < drawnMapZ - half || bounds[1] >= drawnMapZ + half
				: !foldedDrawn || !DrawnSections.KNOWN && folded.isEmpty()) {
			gather(range, 0, mesh.quads(), sides);
			return;
		}

		if (DrawnSections.KNOWN) {
			int last = DrawnSections.versionIn(bounds[0], bounds[1], bounds[2], bounds[3]);

			if (last == 0) {
				gather(range, 0, mesh.quads(), sides);
				return;
			}

			if (!ownFace) {
				int[] runs = piece.runsNotDrawn(kind, last);

				for (int i = 0; i < runs.length; i += 2) {
					gather(range, runs[i], runs[i + 1], sides);
				}

				return;
			}
		}

		int[] chunks = mesh.groupChunk(), first = mesh.groupFirst();
		float[] heights = mesh.groupHeights();
		Vec3 camera = Minecraft.getInstance().gameRenderer.mainCamera().position();
		int sections = Minecraft.getInstance().options.getEffectiveRenderDistance();
		int from = -1;
		boolean chunkDrawn = false;

		for (int g = 0; g <= mesh.groups(); g++) {
			if (g < mesh.groups() && (g == 0 || chunks[g * 2] != chunks[g * 2 - 2] || chunks[g * 2 + 1] != chunks[g * 2 - 1])) {
				chunkDrawn = ownFace ? drawnByTheGame(chunks[g * 2], chunks[g * 2 + 1]) : folded.contains(ChunkPos.pack(chunks[g * 2], chunks[g * 2 + 1]));
			}

			boolean drawn = g < mesh.groups() && chunkDrawn && (!ownFace || inReach(chunks[g * 2], chunks[g * 2 + 1], heights[g * 2], heights[g * 2 + 1], camera, sections));

			if (g < mesh.groups() && !drawn) {
				if (from < 0) {
					from = first[g];
				}

				continue;
			}

			if (from >= 0) {
				gather(range, from, first[g] - from, sides);
				from = -1;
			}
		}
	}

	/** Gathers so many of a mesh's quads from one on, each there once for each of its {@code sides}. */
	private static void gather(VertexArena.Range range, int first, int quads, int sides) {
		Gathered.add(quads * sides * 6, range.baseVertex() + first * sides * 4);
	}

	/** Whether the game draws the ground of a chunk of the camera's map, as last measured ({@link #drawnChunks}), where it is {@link #inReach}. */
	static boolean drawnByTheGame(int chunkX, int chunkZ) {
		int half = CHUNK_MAP / 2, dx = chunkX - drawnMapX, dz = chunkZ - drawnMapZ;
		return dx >= -half && dx < half && dz >= -half && dz < half
				&& (DrawnSections.KNOWN ? DrawnSections.groundDrawn(chunkX, chunkZ) : drawnMap[(dx + half) * CHUNK_MAP + dz + half]);
	}

	/**
	 * Whether the game draws a chunk of the camera's map from {@code low} to {@code high}: as far up and down as it draws sections round the camera's
	 * ({@code sections} of them; Sodium, as far as its render distance reaches in any direction, and none
	 * past where its fog hides everything). From high up, the loaded ground below may be out of the game's
	 * reach (found on 2026-12-07: with a shader pack, flying up past the render distance, the ground
	 * beneath went, neither drawn by the game nor by this).
	 */
	static boolean inReach(int chunkX, int chunkZ, float low, float high, Vec3 camera, int sections) {
		int cameraSection = Math.floorDiv((int) Math.floor(camera.y), 16);

		if (Math.floorDiv((int) Math.floor(low), 16) < cameraSection - sections || Math.floorDiv((int) Math.floor(high), 16) > cameraSection + sections) {
			return false;
		}

		if (SODIUM) {
			// As Sodium judges a section, for its lowest and its highest: within a cylinder round the camera, the section taken a block larger each way.
			double nearX = past(camera.x, chunkX * 16), nearZ = past(camera.z, chunkZ * 16), reach = Math.min(sections * 16.0, fogCull + 0.5);
			double up = Math.max(past(camera.y, Math.floorDiv((int) Math.floor(low), 16) * 16), past(camera.y, Math.floorDiv((int) Math.floor(high), 16) * 16));
			return nearX * nearX + nearZ * nearZ < reach * reach && up < reach;
		}

		return true;
	}

	/** How far along an axis a section from here on is from a place, taken a block larger each way: 0 beside or within it. */
	private static double past(double place, int from) {
		return Math.max(0, Math.max(from - 1 - place, place - from - 17));
	}

	/**
	 * The far ground's water, for a shader pack: see-through, over the ground under it. It leaves its depth, as the game's own water does:
	 * packs tell what is under water, and how deep, from the depths with and without what is see-through (Bliss, which colors water by
	 * nothing else, drew seas seen from space as their bare floors, found on 2026-12-23).
	 */
	static final RenderPipeline WATER = RenderPipelines.register(RenderPipeline.builder(RenderPipelines.GLOBALS_SNIPPET)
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
			.withDepthStencilState(DepthStencilState.DEFAULT)
			.withCull(true)
			.build());

	/** The far ground's leaves (and anything else with holes): as {@link #GROUND}, cut out (see far_ground.fsh). */
	static final RenderPipeline GROUND_CUT_OUT = RenderPipelines.register(RenderPipeline.builder(RenderPipelines.GLOBALS_SNIPPET)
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

	/** The plants on the far ground: as {@link #GROUND_CUT_OUT}, each of their planes there twice, once from each side (see {@link FarGroundMesh.Kind#sides}). */
	static final RenderPipeline PLANTS = RenderPipelines.register(RenderPipeline.builder(RenderPipelines.GLOBALS_SNIPPET)
			.withBindGroupLayout(BindGroupLayouts.PROJECTION)
			.withBindGroupLayout(BindGroupLayouts.FOG)
			.withBindGroupLayout(BindGroupLayouts.DYNAMIC_TRANSFORMS)
			.withBindGroupLayout(BindGroupLayouts.SAMPLER0_SAMPLER1_SAMPLER2)
			.withLocation(OuterCraft.id("pipeline/far_plants"))
			.withVertexShader(OuterCraft.id("core/far_ground"))
			.withFragmentShader(OuterCraft.id("core/far_ground"))
			.withShaderDefine("ALPHA_CUTOUT", 0.5f)
			.withColorTargetState(ColorTargetState.DEFAULT)
			.withVertexBinding(0, DefaultVertexFormat.BLOCK)
			.withPrimitiveTopology(PrimitiveTopology.QUADS)
			.withDepthStencilState(DepthStencilState.DEFAULT)
			.withCull(true)
			.build());

	/** {@link #PLANTS}, from packed vertices, each plane there once and seen from both its sides. */
	static final RenderPipeline PLANTS_PACKED = RenderPipelines.register(RenderPipeline.builder(RenderPipelines.GLOBALS_SNIPPET)
			.withBindGroupLayout(BindGroupLayouts.PROJECTION)
			.withBindGroupLayout(BindGroupLayouts.FOG)
			.withBindGroupLayout(BindGroupLayouts.DYNAMIC_TRANSFORMS)
			.withBindGroupLayout(BindGroupLayouts.SAMPLER0_SAMPLER1_SAMPLER2)
			.withLocation(OuterCraft.id("pipeline/far_plants_packed"))
			.withVertexShader(OuterCraft.id("core/far_ground"))
			.withFragmentShader(OuterCraft.id("core/far_ground"))
			.withShaderDefine("PACKED")
			.withShaderDefine("ALPHA_CUTOUT", 0.5f)
			.withColorTargetState(ColorTargetState.DEFAULT)
			.withVertexBinding(0, PACKED)
			.withPrimitiveTopology(PrimitiveTopology.QUADS)
			.withDepthStencilState(DepthStencilState.DEFAULT)
			.withCull(false)
			.build());

	/** {@link #GROUND}, from packed vertices (see {@link #PACKED}). */
	static final RenderPipeline GROUND_PACKED = RenderPipelines.register(RenderPipeline.builder(RenderPipelines.GLOBALS_SNIPPET)
			.withBindGroupLayout(BindGroupLayouts.PROJECTION)
			.withBindGroupLayout(BindGroupLayouts.FOG)
			.withBindGroupLayout(BindGroupLayouts.DYNAMIC_TRANSFORMS)
			.withBindGroupLayout(BindGroupLayouts.SAMPLER0_SAMPLER1_SAMPLER2)
			.withLocation(OuterCraft.id("pipeline/far_ground_packed"))
			.withVertexShader(OuterCraft.id("core/far_ground"))
			.withFragmentShader(OuterCraft.id("core/far_ground"))
			.withShaderDefine("PACKED")
			.withColorTargetState(ColorTargetState.DEFAULT)
			.withVertexBinding(0, PACKED)
			.withPrimitiveTopology(PrimitiveTopology.QUADS)
			.withDepthStencilState(DepthStencilState.DEFAULT)
			.withCull(true)
			.build());

	/** {@link #GROUND_CUT_OUT}, from packed vertices. */
	static final RenderPipeline GROUND_CUT_OUT_PACKED = RenderPipelines.register(RenderPipeline.builder(RenderPipelines.GLOBALS_SNIPPET)
			.withBindGroupLayout(BindGroupLayouts.PROJECTION)
			.withBindGroupLayout(BindGroupLayouts.FOG)
			.withBindGroupLayout(BindGroupLayouts.DYNAMIC_TRANSFORMS)
			.withBindGroupLayout(BindGroupLayouts.SAMPLER0_SAMPLER1_SAMPLER2)
			.withLocation(OuterCraft.id("pipeline/far_ground_cut_out_packed"))
			.withVertexShader(OuterCraft.id("core/far_ground"))
			.withFragmentShader(OuterCraft.id("core/far_ground"))
			.withShaderDefine("PACKED")
			.withColorTargetState(ColorTargetState.DEFAULT)
			.withVertexBinding(0, PACKED)
			.withPrimitiveTopology(PrimitiveTopology.QUADS)
			.withDepthStencilState(DepthStencilState.DEFAULT)
			.withCull(true)
			.build());

	/** Likewise for OuterCraft's own drawing, from packed vertices: from space, hiding nothing behind it from what is drawn later; and on the ground, hiding it ({@link #drawWaterInTheWorld}). */
	static final RenderPipeline WATER_PACKED = packedWater("pipeline/far_water_packed", new DepthStencilState(DepthStencilState.DEFAULT.depthTest(), false)),
			WATER_IN_THE_WORLD = packedWater("pipeline/far_water_in_the_world", DepthStencilState.DEFAULT);

	private static RenderPipeline packedWater(String location, DepthStencilState depth) {
		return RenderPipelines.register(RenderPipeline.builder(RenderPipelines.GLOBALS_SNIPPET)
				.withBindGroupLayout(BindGroupLayouts.PROJECTION)
				.withBindGroupLayout(BindGroupLayouts.FOG)
				.withBindGroupLayout(BindGroupLayouts.DYNAMIC_TRANSFORMS)
				.withBindGroupLayout(BindGroupLayouts.SAMPLER0_SAMPLER1_SAMPLER2)
				.withLocation(OuterCraft.id(location))
				.withVertexShader(OuterCraft.id("core/far_ground"))
				.withFragmentShader(OuterCraft.id("core/far_ground"))
				.withShaderDefine("PACKED")
				.withColorTargetState(new ColorTargetState(BlendFunction.TRANSLUCENT))
				.withVertexBinding(0, PACKED)
				.withPrimitiveTopology(PrimitiveTopology.QUADS)
				.withDepthStencilState(depth)
				.withCull(true)
				.build());
	}

	/** The pipelines the far ground, its leaves, its plants and its water are drawn with: a shader pack draws them with its terrain and water programs instead (see {@code compat/iris}). */
	public static RenderPipeline groundPipeline() {
		return GROUND;
	}

	public static RenderPipeline cutOutPipeline() {
		return GROUND_CUT_OUT;
	}

	public static RenderPipeline plantsPipeline() {
		return PLANTS;
	}

	public static RenderPipeline waterPipeline() {
		return WATER;
	}

	/** How lit a face of the body is by the star: as the whole model's faces are (see {@link DistantBodies#drawBody}), without the starlight's color. */
	public static double lit(CubeFace face, @Nullable Vector3d sun) {
		if (sun == null) {
			return 1;
		}

		double facing = face.normalX() * sun.x + face.normalY() * sun.y + face.normalZ() * sun.z;
		return NIGHT_SIDE + (1 - NIGHT_SIDE) * Math.max(0, facing);
	}

	/**
	 * Puts textured quads of far ground into the buffer they are drawn from, laid out as blocks are: for the game's own
	 * drawing, or ({@code extended}) for a shader pack's, which wants more of each vertex and fills it in itself.
	 */
	static VertexArena.Range uploadTextured(FarGroundMesh mesh, Kind kind, boolean extended, VertexArena arena) {
		if (!extended) {
			return uploadPacked(mesh, arena);
		}

		VertexArena.Range[] made = new VertexArena.Range[1];
		PackTargets.extendedBlocks.accept(() -> {
			int[] vertices = mesh.vertices(), blocks = mesh.blocks();
			int sides = kind.sides(true), count = mesh.quads() * sides * 4;

			// (Growable: laid out for a pack, each vertex takes more than the game's own layout says.)
			try (ByteBufferBuilder bytes = new ByteBufferBuilder(count * DefaultVertexFormat.BLOCK.getVertexSize())) {
				BufferBuilder builder = new BufferBuilder(bytes, PrimitiveTopology.QUADS, DefaultVertexFormat.BLOCK);
				PackTargets.BlockMarker marker = PackTargets.blockMarker;
				// A sea's floor is marked for OuterCraft's own shader by its alpha (see far_ground.fsh); a pack would take it as see-through.
				int solid = kind == Kind.WATER ? 0 : 0xFF000000;
				Vector3f normal = new Vector3f(), along = new Vector3f();

				for (int n = 0; n < count; n++) {
					// (From behind, a quad's corners go round the other way.)
					boolean behind = n / 4 % sides == 1;
					int quad = n / (4 * sides), v = quad * 4 + (behind ? (4 - n % 4) % 4 : n % 4);
					float x = mesh.place(v, 0), y = mesh.place(v, 1), z = mesh.place(v, 2);

					// Each quad's facing (a pack's layout has room for it), and its block.
					if (n % 4 == 0) {
						int next = behind ? v + 3 : v + 1, last = behind ? v + 1 : v + 3;
						marker.mark(builder, blocks[quad]);
						normal.set(mesh.place(next, 0) - x, mesh.place(next, 1) - y, mesh.place(next, 2) - z)
								.cross(along.set(mesh.place(last, 0) - x, mesh.place(last, 1) - y, mesh.place(last, 2) - z));

						if (normal.lengthSquared() > 0) {
							normal.normalize();
						}
					}

					int light = vertices[v * FarGroundMesh.VERTEX + 1] >>> 16, color = vertices[v * FarGroundMesh.VERTEX + 2], uv = vertices[v * FarGroundMesh.VERTEX + 3];
					builder.addVertex(x, y, z).setColor(color & 0xFF00FF00 | color >> 16 & 0xFF | (color & 0xFF) << 16 | solid).setUv((uv & 0xFFFF) / 65535f, (uv >>> 16) / 65535f)
							.setLight(LightCoordsUtil.pack(light >> 4, light & 15)).setNormal(normal.x, normal.y, normal.z);
				}

				marker.mark(builder, -1);

				try (MeshData data = builder.buildOrThrow()) {
					ByteBuffer laidOut = data.vertexBuffer();
					made[0] = arena.put(laidOut, laidOut.remaining() / count);
				}
			}
		});

		return made[0];
	}

	/** {@link #uploadTextured} for OuterCraft's own drawing: packed (see {@link #PACKED}), as its mesh is already. */
	private static VertexArena.Range uploadPacked(FarGroundMesh mesh, VertexArena arena) {
		ByteBuffer bytes = MemoryUtil.memAlloc(mesh.vertices().length * Integer.BYTES);

		try {
			bytes.asIntBuffer().put(mesh.vertices());
			return arena.put(bytes, PACKED_SIZE);
		} finally {
			MemoryUtil.memFree(bytes);
		}
	}
}
