package dev.outercraft.client.compat.sodium;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.LongAdder;
import java.util.function.Function;

import org.joml.FrustumIntersection;
import org.joml.Matrix4f;
import org.joml.Matrix4fc;
import org.joml.Vector3d;
import org.joml.Vector3dc;
import org.jspecify.annotations.Nullable;

import net.caffeinemc.mods.sodium.client.model.quad.properties.ModelQuadFacing;
import net.caffeinemc.mods.sodium.client.render.chunk.RenderSectionManager;
import net.caffeinemc.mods.sodium.client.render.chunk.UniformBufferManager;
import net.caffeinemc.mods.sodium.client.render.chunk.compile.executor.ChunkBuilder;
import net.caffeinemc.mods.sodium.client.render.chunk.map.ChunkTrackerHolder;
import net.caffeinemc.mods.sodium.client.render.chunk.region.RenderRegion;
import net.caffeinemc.mods.sodium.client.render.chunk.vertex.format.ChunkVertexType;
import net.caffeinemc.mods.sodium.client.render.viewport.Viewport;
import net.caffeinemc.mods.sodium.client.render.viewport.frustum.Frustum;
import net.caffeinemc.mods.sodium.client.render.viewport.frustum.SimpleFrustum;
import net.caffeinemc.mods.sodium.client.util.FogParameters;
import net.fabricmc.loader.api.FabricLoader;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.core.SectionPos;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.chunk.LevelChunk;
import net.minecraft.world.phys.Vec3;

import dev.outercraft.client.ClientSystem;
import dev.outercraft.client.compat.iris.IrisShadows;
import dev.outercraft.client.render.DrawnSections;
import dev.outercraft.client.render.seam.FoldedFaces;
import dev.outercraft.client.render.seam.SeamMeshing;
import dev.outercraft.client.round.RoundView;
import dev.outercraft.math.CubeFace;
import dev.outercraft.math.FaceTransform;
import dev.outercraft.nether.NetherLayers;
import dev.outercraft.tracking.BlockColumns;
import dev.outercraft.universe.BodySpec;
import dev.outercraft.universe.Frame;
import dev.outercraft.universe.UniverseDimension;

/**
 * Neighboring faces drawn folded with Sodium (as {@link FoldedFaces} does with the game's own renderer).
 * Sodium keeps its terrain in a section manager, by position; here there is one per face (and one for
 * everything else: space, orbiting plots), each given only its own face's chunks, which it builds once,
 * in its own map. The camera's face's manager is Sodium's own, used as Sodium uses it; crossing an edge
 * only swaps which manager that is, so nothing is built again. The faces next to the camera's are culled
 * and drawn by their own managers, from the camera as seen from their maps, turned into place.
 *
 * <p>The managers share one set of builder threads (each would otherwise start its own).
 */
public final class FoldedSodium {
	/** Whether Sodium is drawing the terrain, and so this is in use. */
	public static final boolean ACTIVE = FoldedFaces.SODIUM;

	private FoldedSodium() {
	}

	/** Which manager a chunk belongs to: a face of a body, a layer of the Nether (Phase 7d), or (all null) everything else. */
	public record Key(@Nullable BodySpec body, @Nullable CubeFace face, NetherLayers.@Nullable Layer layer) {
		static final Key OTHER = new Key(null, null, null);

		public Key(@Nullable BodySpec body, @Nullable CubeFace face) {
			this(body, face, null);
		}

		static Key of(NetherLayers.Layer layer) {
			return new Key(null, null, layer);
		}

		/**
		 * By the body's seed and place in its system alone: the record's own would hash the whole body, its orbit and
		 * spin, for every section marked to be built again, thousands as a chunk's light arrives (found on 2026-12-20,
		 * with Iris some 20 ms in a frame). Equal keys still have equal hashes.
		 */
		@Override
		public int hashCode() {
			int hash = body == null ? 0 : Long.hashCode(body.seed()) * 31 + body.index();
			hash = hash * 31 + (face == null ? 0 : face.ordinal());
			return hash * 31 + (layer == null ? 0 : layer.ordinal() + 1);
		}
	}

	/** One face's terrain. */
	public static final class FaceTerrain {
		public final Key key;
		public final RenderSectionManager manager;
		public final UniformBufferManager uniforms;
		/** While drawn folded: how it is turned into the camera's map, and the camera as seen from its own. */
		public @Nullable Matrix4f rotation;
		public @Nullable Vector3d there;
		/** For a layer of the Nether: how far above or below the camera its edge with the band (or the band's with it) is, in blocks. */
		public double netherGap;
		/** The camera as last seen, for the usual lists [0] and Iris's shadow pass's [1], which are updated apart. */
		final Vector3d[] lastThere = new Vector3d[2];
		final float[] lastYaw = {Float.NaN, Float.NaN}, lastPitch = {Float.NaN, Float.NaN};
		/** The block entities of the sections it showed in the last frame (see {@link #gatherBlockEntities}). */
		public final List<BlockEntity> blockEntities = new ArrayList<>();
		/** The chunk they were gathered round, and when (see {@link #gatherBlockEntities}). */
		long gatheredAround = Long.MIN_VALUE, gatheredAt;
		/** Whether its lists are Iris's shadow pass's set now (see {@link #matchShadowPass}). */
		boolean inShadowScope;

		FaceTerrain(Key key, RenderSectionManager manager, UniformBufferManager uniforms) {
			this.key = key;
			this.manager = manager;
			this.uniforms = uniforms;
		}
	}

	private static final Map<Key, FaceTerrain> terrains = new LinkedHashMap<>();
	/** The faces drawn folded this frame. */
	private static final List<FaceTerrain> folded = new ArrayList<>();
	private static @Nullable ChunkBuilder sharedBuilder;
	private static boolean builderShut;

	/** For tests: crossings that swapped which face's manager is Sodium's own; sections drawn folded in the last frame. */
	public static int swaps;
	/** For tests: sections Sodium built for the camera's face, those of them near the camera (see FoldedFaces#NEARBY), and for the faces drawn folded. */
	public static final LongAdder builds = new LongAdder(), buildsNearby = new LongAdder(), foldedBuilds = new LongAdder();
	public static volatile int foldedSectionsLastFrame;
	/** For tests: sections drawn folded in Iris's last shadow pass (cast shadows). */
	public static volatile int foldedShadowSectionsLastFrame;

	/** For tests: each manager, its sections, and whether it is drawn folded. */
	public static String describe() {
		StringBuilder out = new StringBuilder();

		for (FaceTerrain terrain : terrains.values()) {
			out.append(terrain.key.layer() != null ? "Nether " + terrain.key.layer() : terrain.key.face() == null ? "other" : terrain.key.body().name() + " " + terrain.key.face()).append(": ").append(terrain.manager.getTotalSections())
					.append(" sections").append(folded.contains(terrain) ? ", folded, " + terrain.manager.getVisibleChunkCount() + " drawn (" + terrain.manager.getChunksDebugString()
							+ ", " + String.join(", ", terrain.manager.getDebugStrings(false)) + (terrain.inShadowScope ? ", in the shadow pass's lists" : "") + ")" : "").append("; ");
		}

		return out.toString();
	}

	public static void countBuild(int sectionX, int sectionY, int sectionZ) {
		builds.increment();
		Vec3 camera = Minecraft.getInstance().gameRenderer.mainCamera().position();
		double dx = sectionX * 16 + 8 - camera.x, dy = sectionY * 16 + 8 - camera.y, dz = sectionZ * 16 + 8 - camera.z;

		if (dx * dx + dy * dy + dz * dz < FoldedFaces.NEARBY * FoldedFaces.NEARBY) {
			buildsNearby.increment();
		}
	}

	/** A neighboring face's chunk was kept aside (Sodium hears of a chunk only where the game stores it): its own face's manager builds it. */
	public static void onKeptChunk(ClientLevel level, int chunkX, int chunkZ) {
		ChunkTrackerHolder.get(level).onChunkStatusAdded(chunkX, chunkZ, 1);
	}

	// ---- Builder threads, shared ----

	public static ChunkBuilder builder(ClientLevel level, ChunkVertexType vertexType) {
		if (sharedBuilder == null || builderShut) {
			sharedBuilder = new ChunkBuilder(level, vertexType);
			builderShut = false;
		}

		return sharedBuilder;
	}

	/** A manager is being destroyed: the shared threads are stopped with the first (all are destroyed together). */
	public static void shutdown(ChunkBuilder builder) {
		if (builder != sharedBuilder) {
			builder.shutdown();
		} else if (!builderShut) {
			builder.shutdown();
			builderShut = true;
		}
	}

	// ---- The managers ----

	/** Sodium made its renderer's state anew: {@code main} is its new manager, for everything but faces until the camera is on one. */
	public static void begin(RenderSectionManager main, UniformBufferManager uniforms) {
		terrains.clear();
		folded.clear();
		DrawnSections.forget();
		terrains.put(Key.OTHER, new FaceTerrain(Key.OTHER, main, uniforms));
	}

	/** Sodium is letting its state go; every manager but {@code main} (which it destroys itself) is destroyed here. */
	public static void end(@Nullable RenderSectionManager main) {
		for (FaceTerrain terrain : terrains.values()) {
			if (terrain.manager != main) {
				terrain.manager.destroy();
				terrain.uniforms.delete();
			}
		}

		terrains.clear();
		folded.clear();
		DrawnSections.forget();
	}

	/**
	 * Whether a chunk is sent with all eight round it, so that Sodium can wait for them before building it: a face's (past its
	 * edge, those with anything in them) and a layer of the Nether's are, an orbiting plot's are not.
	 */
	public static boolean comesWithNeighbors(int chunkX, int chunkZ) {
		return inNether() || !UniverseDimension.is(Minecraft.getInstance().level) || ClientSystem.current().groundFrameAt(chunkX << 4, chunkZ << 4) instanceof Frame frame && frame.isFace();
	}

	/** The ground of the face whose map a column of sections is in and the ring of chunks round it, in sections: its first x and z, and past its last. Null in other dimensions, in space and round orbiting plots. */
	public static int @Nullable [] groundOf(Level level, int sectionX, int sectionZ) {
		Frame frame = UniverseDimension.is(level) ? ClientSystem.current().groundFrameAt(sectionX << 4, sectionZ << 4) : null;

		if (frame == null || frame.face() == null) {
			return null;
		}

		int r = frame.body().halfWidth(), x = (int) Math.round(frame.transform().originX()), z = (int) Math.round(frame.transform().originZ());
		return new int[] {(x - r >> 4) - 1, (z - r >> 4) - 1, (x + r + 15 >> 4) + 1, (z + r + 15 >> 4) + 1};
	}

	/**
	 * Whether what can be seen from a column of sections can be found by walking from it through the sections round it: over a
	 * face's ground or in an orbiting plot, where every chunk comes (and in other dimensions). Farther out, chunks with nothing
	 * in them are never sent: there may be no way through to the ground (seen on 2026-12-23: its far corner was a hole).
	 */
	public static boolean canWalk(Level level, int sectionX, int sectionZ) {
		return !UniverseDimension.is(level) || BlockColumns.always(ClientSystem.current(), sectionX, sectionZ, Integer.MAX_VALUE);
	}

	public static Key keyOf(int chunkX, int chunkZ) {
		if (inNether()) {
			return Key.of(NetherLayers.layerAt(chunkZ << 4));
		}

		Frame frame = ClientSystem.current().groundFrameAt(chunkX << 4, chunkZ << 4);
		return frame == null || frame.face() == null ? Key.OTHER : new Key(frame.body(), frame.face());
	}

	/** Whether the level being drawn is the Nether, laid out in layers. */
	public static boolean inNether() {
		return NetherLayers.is(Minecraft.getInstance().level);
	}

	/** The manager of the Nether's layer the camera is in. */
	public static Key keyOfNether(Vec3 camera) {
		return Key.of(NetherLayers.layerAt(camera.z));
	}

	/** For tests: the Nether's layers drawn folded in the last frame, and how far each was slid then. */
	public static volatile int netherLayersFolded;

	/**
	 * In the Nether: the other two layers, each drawn from the camera as seen from its map now, as far as
	 * it has slid by this moment of the frame (so the slide is smooth, with nothing built again), and the
	 * roof turned upside down (or, from the roof, the others).
	 */
	public static void prepareNether(Vec3 camera, RenderSectionManager main) {
		folded.clear();
		Minecraft minecraft = Minecraft.getInstance();

		if (minecraft.level == null) {
			return;
		}

		double ticks = minecraft.level.getGameTime() + minecraft.getDeltaTracker().getGameTimeDeltaPartialTick(false);
		NetherLayers.Layer own = NetherLayers.layerAt(camera.z);

		for (FaceTerrain terrain : terrains.values()) {
			NetherLayers.Layer layer = terrain.key.layer();

			if (terrain.manager == main || layer == null || layer == own) {
				continue;
			}

			// Turning y and z round is a half turn about x: its own inverse.
			terrain.rotation = NetherLayers.turned(own, layer) ? new Matrix4f().scaling(1, -1, -1) : new Matrix4f();
			terrain.there = NetherLayers.between(own, layer, camera.x, camera.y, camera.z, ticks, new Vector3d());
			terrain.netherGap = netherGap(own, layer, camera, ticks);
			folded.add(terrain);
		}

		netherLayersFolded = folded.size();
	}

	/** How far the camera is from where a layer begins, up or down, in the Nether's space. */
	private static double netherGap(NetherLayers.Layer own, NetherLayers.Layer layer, Vec3 camera, double ticks) {
		double y = NetherLayers.toSpace(own, camera.x, camera.y, camera.z, ticks, new Vector3d()).y;
		return switch (layer) {
			case ROOF -> Math.max(0, NetherLayers.ROOF_BOTTOM - y);
			case FLOOR -> Math.max(0, y - NetherLayers.FLOOR_TOP);
			case BAND -> y < NetherLayers.FLOOR_TOP ? NetherLayers.FLOOR_TOP - y
					: Math.max(0, y - NetherLayers.ROOF_BOTTOM);
		};
	}

	/**
	 * The fog another of the Nether's layers is drawn in. The game's fog for the render distance counts
	 * height as distance too, so a layer farther above or below than that would be lost in it; instead it
	 * has none of that, and its own haze, by plain distance, ends where its chunks end round the camera
	 * (as far across as they are sent, and as far up or down as the layer is), so its edge is never seen.
	 */
	public static FogParameters netherFog(FogParameters usual, FaceTerrain terrain,
			int renderDistanceChunks) {
		double across = Math.min(renderDistanceChunks, NetherLayers.OTHER_LAYERS_VIEW) * 16.0;
		float start = (float) Math.max(usual.environmentalStart(), terrain.netherGap);
		float end = (float) Math.max(start + 16, Math.min(usual.environmentalEnd(), Math.hypot(across, terrain.netherGap)));
		return new FogParameters(usual.red(), usual.green(), usual.blue(), usual.alpha(), start, end, Float.MAX_VALUE / 4,
				Float.MAX_VALUE / 2, Math.max(usual.cullDistance(), end));
	}

	public static Key keyOf(@Nullable Frame frame) {
		return frame == null || frame.face() == null ? Key.OTHER : new Key(frame.body(), frame.face());
	}

	/** The manager of a key, made (with {@code make}) when first needed. */
	public static FaceTerrain terrain(Key key, Function<Key, FaceTerrain> make) {
		return terrains.computeIfAbsent(key, make);
	}

	public static FaceTerrain newTerrain(Key key, RenderSectionManager manager, UniformBufferManager uniforms) {
		return new FaceTerrain(key, manager, uniforms);
	}

	public static @Nullable FaceTerrain existing(Key key) {
		return terrains.get(key);
	}

	public static Iterable<FaceTerrain> all() {
		return terrains.values();
	}

	/** Sections farther than this (in blocks) from where two faces meet are nothing to the next one. */
	private static final int COPIED = 48;

	/**
	 * A section of a face has changed. Its own manager drops its copy of it; but beside an edge the next face's has one too, for what
	 * of its own ground lies against it (see {@link SeamMeshing#viewFor}), and built by that for some seconds more: a block taken away
	 * there left a hole (found on 2026-12-26).
	 */
	public static void forgetCopies(FaceTerrain changed, int x, int y, int z) {
		if (changed.key.face() == null) {
			return;
		}

		FaceTransform map = changed.key.body().faceTransform(changed.key.face());
		int out = Math.max(Math.abs((x << 4) + 8 - map.originX()), Math.abs((z << 4) + 8 - map.originZ()));

		if ((y << 4) + 8 - map.originY() - out > COPIED) {
			return;
		}

		for (FaceTerrain terrain : terrains.values()) {
			if (terrain != changed && terrain.key.body() == changed.key.body()) {
				((SectionCopies) terrain.manager).outercraft$forget(SectionPos.asLong(x, y, z));
			}
		}
	}

	// ---- Iris's shadow pass ----

	private static final boolean IRIS = FabricLoader.getInstance().isModLoaded("iris");

	/** Whether Iris is drawing its shadow map now (the terrain is culled and drawn again, from the star). */
	public static boolean shadowPass() {
		return IRIS && IrisShadows.active();
	}

	/**
	 * Iris keeps a second set of a manager's lists for its shadow pass, and swaps them in on Sodium's
	 * own manager only: a folded face's manager is swapped to match before it is used.
	 */
	public static void matchShadowPass(FaceTerrain terrain) {
		if (!IRIS) {
			return;
		}

		boolean shadow = shadowPass();

		if (terrain.inShadowScope != shadow) {
			IrisShadows.scope(terrain.manager, terrain.uniforms, shadow);
			terrain.inShadowScope = shadow;
		}
	}

	/** Out of the shadow pass, every manager but Sodium's own back to its usual lists (a face may have stopped being folded during one). */
	public static void leaveShadowPass(RenderSectionManager main) {
		if (!IRIS || shadowPass()) {
			return;
		}

		for (FaceTerrain terrain : terrains.values()) {
			if (terrain.manager != main) {
				matchShadowPass(terrain);
			}
		}
	}

	/** How much farther a folded face's manager reaches across its own ground (at least the square root of two: see RenderSectionManagerMixin). */
	public static final float FOLDED_REACH = 1.5f;

	public static boolean isFolded(RenderSectionManager manager) {
		for (int i = 0; i < folded.size(); i++) {
			if (folded.get(i).manager == manager) {
				return true;
			}
		}

		return false;
	}

	/** The faces drawn folded this frame (set by {@link #prepareFolded}). */
	public static List<FaceTerrain> folded() {
		return folded;
	}

	/**
	 * Picks the faces of the camera's body other than its own, and works out how each is folded into
	 * place this frame. {@code main} is the camera's face's manager.
	 */
	public static void prepareFolded(@Nullable Frame view, Vec3 camera, RenderSectionManager main) {
		folded.clear();

		// (From a body's space its ground is all far ground, drawn by OuterCraft: no circle of real blocks below, Phase 6m.)
		if (view == null || view.face() == null) {
			return;
		}

		for (FaceTerrain terrain : terrains.values()) {
			if (terrain.manager == main || terrain.key.body() != view.body() || terrain.key.face() == null || terrain.key.face() == view.face()) {
				continue;
			}

			// (On a ball the far side is out of sight from anywhere near the ground.)
			if (RoundView.now() != null && terrain.key.face() == view.face().opposite()) {
				continue;
			}

			FoldedFaces.Folding folding = FoldedFaces.folding(view, terrain.key.face(), camera);
			terrain.rotation = folding.rotation();
			terrain.there = new Vector3d(folding.there().x, folding.there().y, folding.there().z);
			folded.add(terrain);
		}
	}

	private static int roundAt;
	private static boolean roundChanged;

	/** Whether planets have come to be drawn otherwise since the last frame (as balls, or no longer; see {@link RoundView#changes}). Noted for the whole of this one. */
	public static boolean roundChanged() {
		roundChanged = roundAt != RoundView.changes();
		roundAt = RoundView.changes();
		return roundChanged;
	}

	/** Whether the camera has moved or turned for a face since its last frame (and notes it). */
	public static boolean cameraChanged(FaceTerrain terrain, float yaw, float pitch) {
		// Each pass on its own: Iris's shadow pass comes first, and would otherwise use up the change for the usual lists.
		int pass = shadowPass() ? 1 : 0;
		Vector3d last = terrain.lastThere[pass];
		boolean changed = last == null || !last.equals(terrain.there) || yaw != terrain.lastYaw[pass] || pitch != terrain.lastPitch[pass] || roundChanged;
		terrain.lastYaw[pass] = yaw;
		terrain.lastPitch[pass] = pitch;
		return changed;
	}

	public static @Nullable Vector3d lastThere(FaceTerrain terrain) {
		return terrain.lastThere[shadowPass() ? 1 : 0];
	}

	public static void noteThere(FaceTerrain terrain) {
		terrain.lastThere[shadowPass() ? 1 : 0] = terrain.there;
	}

	/**
	 * Notes the block entities of a folded face near the camera this frame (gathered for drawing in the
	 * next frame, as with the game's own renderer; the game then leaves out those too far off).
	 */
	public static void gatherBlockEntities(FaceTerrain terrain) {
		Vector3d there = terrain.there;
		ClientLevel level = Minecraft.getInstance().level;

		// (Not yet for the Nether's layers: those are drawn turned only where faces are, see FoldedBlockEntities.)
		if (there == null || level == null || terrain.key.layer() != null) {
			terrain.blockEntities.clear();
			terrain.gatheredAround = Long.MIN_VALUE;
			return;
		}

		// Sodium's lists for a folded face are made without its walk through the sections, which is
		// what notes their block entities; they are taken from the face's chunks near the camera instead.
		int cx = (int) Math.floor(there.x) >> 4, cz = (int) Math.floor(there.z) >> 4;
		int reach = BLOCK_ENTITY_REACH >> 4;
		long around = ChunkPos.pack(cx, cz), now = System.nanoTime();

		// Gathered again only from another chunk, or a fifth of a second on (every frame, it was a tenth of a frame's work).
		if (around == terrain.gatheredAround && now - terrain.gatheredAt < 200_000_000L) {
			return;
		}

		terrain.gatheredAround = around;
		terrain.gatheredAt = now;
		terrain.blockEntities.clear();

		for (int x = cx - reach; x <= cx + reach; x++) {
			for (int z = cz - reach; z <= cz + reach; z++) {
				LevelChunk chunk = level.getChunkSource().getChunk(x, z, false);

				if (chunk == null || !terrain.key.equals(keyOf(x, z))) {
					continue;
				}

				for (BlockEntity blockEntity : chunk.getBlockEntities().values()) {
					if (blockEntity.getBlockPos().distToCenterSqr(there.x, there.y, there.z) < (double) BLOCK_ENTITY_REACH * BLOCK_ENTITY_REACH) {
						terrain.blockEntities.add(blockEntity);
					}
				}
			}
		}
	}

	/** How far from the camera a folded face's block entities are looked for (the game draws most out to 64 blocks). */
	private static final int BLOCK_ENTITY_REACH = 80;

	/** What a face sees: the camera's view turned into its axes, from the camera as seen from its map. */
	public static Viewport viewport(FaceTerrain terrain, Matrix4fc cullMatrix) {
		RoundView round = RoundView.now();

		if (round != null && terrain.key.face() != null) {
			return RoundFrustum.viewport(round, shadowPass() ? IrisShadows.castingOnABall(round, false) : round.sight(cullMatrix), terrain.key.face(), terrain.there, terrain.rotation);
		}

		// In Iris's shadow pass, what goes into the shadow map (from the star): the face's sections there cast its shadows.
		Frustum sees = shadowPass() ? IrisShadows.casting(terrain.rotation) : new SimpleFrustum(new FrustumIntersection(new Matrix4f(cullMatrix).mul(terrain.rotation)));
		return new Viewport(sees, terrain.there);
	}

	/** What of the camera's own face is in view, or goes into Iris's shadow map: as Sodium has it, but for a planet drawn as a ball. */
	public static Viewport ownViewport(Viewport usual, Vec3 camera, Matrix4fc cullMatrix) {
		RoundView round = RoundView.now();

		if (round == null || round.frame().face() == null) {
			return usual;
		}

		return RoundFrustum.viewport(round, shadowPass() ? IrisShadows.castingOnABall(round, true) : round.sight(cullMatrix), round.frame().face(), new Vector3d(camera.x, camera.y, camera.z), null);
	}

	/** The face whose draws are being put together, but for the camera's own. */
	private static @Nullable CubeFace preparing;

	public static void preparing(@Nullable CubeFace face) {
		preparing = face;
	}

	/**
	 * Which sides of a section's blocks can be seen on a planet drawn as a ball, in Sodium's bits ({@link ModelQuadFacing}); 0 where it is
	 * not drawn as one.
	 */
	public static int sidesOnABall(int x, int y, int z) {
		RoundView round = RoundView.now();

		if (round == null || round.frame().face() == null || shadowPass()) {
			return 0;
		}

		// (Its ways, too, are the three axes', then the other way along them; and what faces no way in particular.)
		return round.sidesSeen(preparing != null ? preparing : round.frame().face(), x, y, z) | 1 << ModelQuadFacing.UNASSIGNED.ordinal();
	}

	/** Where on the ball the camera was when the sides that can be seen were last worked out; null while they went by the cube. */
	private static @Nullable Vector3d sidesFrom;
	private static int sidesAt;
	/** How far the camera may go before they are again: {@link RoundView#sidesSeen} leaves that much room, on top of the block that shapes may stand out by. */
	private static final double SIDES_FOR = 1.5;

	/**
	 * Has the lists of what to draw made anew where the sides that can be seen may be others now. Sodium itself keeps a list for as long
	 * as the camera is in the same section, which is enough for blocks on their grid; on a ball sides turn to and from the camera
	 * all the way.
	 */
	public static void listSidesAnew() {
		if (shadowPass()) {
			return;
		}

		RoundView round = RoundView.now();
		Vector3dc eye = round == null || round.frame().face() == null ? null : round.eyeOnBall();

		if (eye == null && sidesFrom == null || eye != null && sidesFrom != null && sidesAt == RoundView.changes() && sidesFrom.distanceSquared(eye) < SIDES_FOR * SIDES_FOR) {
			return;
		}

		sidesFrom = eye == null ? null : new Vector3d(eye);
		sidesAt = RoundView.changes();

		for (FaceTerrain terrain : all()) {
			terrain.manager.regions.getLoadedRegions().forEach(RenderRegion::clearAllCachedBatches);
		}
	}

	/** The model-view matrix a face is drawn with. */
	public static Matrix4f modelView(FaceTerrain terrain, Matrix4fc modelView) {
		return new Matrix4f(modelView).mul(terrain.rotation);
	}
}
