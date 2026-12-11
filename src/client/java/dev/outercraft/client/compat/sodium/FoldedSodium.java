package dev.outercraft.client.compat.sodium;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Function;

import org.joml.FrustumIntersection;
import org.joml.Matrix4f;
import org.joml.Matrix4fc;
import org.joml.Vector3d;
import org.jspecify.annotations.Nullable;

import net.caffeinemc.mods.sodium.client.render.chunk.RenderSectionManager;
import net.caffeinemc.mods.sodium.client.render.chunk.UniformBufferManager;
import net.caffeinemc.mods.sodium.client.render.chunk.compile.executor.ChunkBuilder;
import net.caffeinemc.mods.sodium.client.render.chunk.vertex.format.ChunkVertexType;
import net.caffeinemc.mods.sodium.client.render.viewport.Viewport;
import net.caffeinemc.mods.sodium.client.render.viewport.frustum.SimpleFrustum;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.world.phys.Vec3;

import dev.outercraft.client.render.seam.FoldedFaces;
import dev.outercraft.math.CubeFace;
import dev.outercraft.universe.BodySpec;
import dev.outercraft.universe.Frame;
import dev.outercraft.universe.Universe;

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

	/** Which manager a chunk belongs to: a face of a body, or (both null) everything else. */
	public record Key(@Nullable BodySpec body, @Nullable CubeFace face) {
		static final Key OTHER = new Key(null, null);
	}

	/** One face's terrain. */
	public static final class FaceTerrain {
		public final Key key;
		public final RenderSectionManager manager;
		public final UniformBufferManager uniforms;
		/** While drawn folded: how it is turned into the camera's map, and the camera as seen from its own. */
		public @Nullable Matrix4f rotation;
		public @Nullable Vector3d there;
		/** The camera as last seen, for the usual lists [0] and Iris's shadow pass's [1], which are updated apart. */
		final Vector3d[] lastThere = new Vector3d[2];
		final float[] lastYaw = {Float.NaN, Float.NaN}, lastPitch = {Float.NaN, Float.NaN};
		/** The block entities of the sections it showed in the last frame (see {@link #gatherBlockEntities}). */
		public final List<net.minecraft.world.level.block.entity.BlockEntity> blockEntities = new ArrayList<>();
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
	/** For tests: sections Sodium built for the camera's face, and those of them near the camera (see FoldedFaces#NEARBY). */
	public static final java.util.concurrent.atomic.LongAdder builds = new java.util.concurrent.atomic.LongAdder(), buildsNearby = new java.util.concurrent.atomic.LongAdder();
	public static volatile int foldedSectionsLastFrame;
	/** For tests: sections drawn folded in Iris's last shadow pass (cast shadows). */
	public static volatile int foldedShadowSectionsLastFrame;

	/** For tests: each manager, its sections, and whether it is drawn folded. */
	public static String describe() {
		StringBuilder out = new StringBuilder();

		for (FaceTerrain terrain : terrains.values()) {
			out.append(terrain.key.face() == null ? "other" : terrain.key.body().name() + " " + terrain.key.face()).append(": ").append(terrain.manager.getTotalSections())
					.append(" sections").append(folded.contains(terrain) ? ", folded, " + terrain.manager.getVisibleChunkCount() + " drawn (" + terrain.manager.getChunksDebugString()
							+ ", " + String.join(", ", terrain.manager.getDebugStrings(false)) + (terrain.inShadowScope ? ", in the shadow pass's lists" : "") + ")" : "").append("; ");
		}

		return out.toString();
	}

	public static void countBuild(int sectionX, int sectionY, int sectionZ) {
		builds.increment();
		Vec3 camera = net.minecraft.client.Minecraft.getInstance().gameRenderer.mainCamera().position();
		double dx = sectionX * 16 + 8 - camera.x, dy = sectionY * 16 + 8 - camera.y, dz = sectionZ * 16 + 8 - camera.z;

		if (dx * dx + dy * dy + dz * dz < FoldedFaces.NEARBY * FoldedFaces.NEARBY) {
			buildsNearby.increment();
		}
	}

	/** A neighboring face's chunk was kept aside (Sodium hears of a chunk only where the game stores it): its own face's manager builds it. */
	public static void onKeptChunk(ClientLevel level, int chunkX, int chunkZ) {
		net.caffeinemc.mods.sodium.client.render.chunk.map.ChunkTrackerHolder.get(level).onChunkStatusAdded(chunkX, chunkZ, 1);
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
	}

	public static Key keyOf(int chunkX, int chunkZ) {
		Frame frame = dev.outercraft.client.ClientSystem.current().groundFrameAt(chunkX << 4, chunkZ << 4);
		return frame == null || frame.face() == null ? Key.OTHER : new Key(frame.body(), frame.face());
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

	// ---- Iris's shadow pass ----

	private static final boolean IRIS = net.fabricmc.loader.api.FabricLoader.getInstance().isModLoaded("iris");

	/** Whether Iris is drawing its shadow map now (the terrain is culled and drawn again, from the star). */
	public static boolean shadowPass() {
		return IRIS && dev.outercraft.client.compat.iris.IrisShadows.active();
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
			dev.outercraft.client.compat.iris.IrisShadows.scope(terrain.manager, terrain.uniforms, shadow);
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

			FoldedFaces.Folding folding = FoldedFaces.folding(view, terrain.key.face(), camera);
			terrain.rotation = folding.rotation();
			terrain.there = new Vector3d(folding.there().x, folding.there().y, folding.there().z);
			folded.add(terrain);
		}
	}

	/** Whether the camera has moved or turned for a face since its last frame (and notes it). */
	public static boolean cameraChanged(FaceTerrain terrain, float yaw, float pitch) {
		// Each pass on its own: Iris's shadow pass comes first, and would otherwise use up the change for the usual lists.
		int pass = shadowPass() ? 1 : 0;
		Vector3d last = terrain.lastThere[pass];
		boolean changed = last == null || !last.equals(terrain.there) || yaw != terrain.lastYaw[pass] || pitch != terrain.lastPitch[pass];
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
		terrain.blockEntities.clear();

		Vector3d there = terrain.there;
		ClientLevel level = net.minecraft.client.Minecraft.getInstance().level;

		if (there == null || level == null) {
			return;
		}

		// Sodium's lists for a folded face are made without its walk through the sections, which is
		// what notes their block entities; they are taken from the face's chunks near the camera instead.
		int cx = (int) Math.floor(there.x) >> 4, cz = (int) Math.floor(there.z) >> 4;
		int reach = BLOCK_ENTITY_REACH >> 4;

		for (int x = cx - reach; x <= cx + reach; x++) {
			for (int z = cz - reach; z <= cz + reach; z++) {
				net.minecraft.world.level.chunk.LevelChunk chunk = level.getChunkSource().getChunk(x, z, false);

				if (chunk == null || !terrain.key.equals(keyOf(x, z))) {
					continue;
				}

				for (net.minecraft.world.level.block.entity.BlockEntity blockEntity : chunk.getBlockEntities().values()) {
					if (blockEntity.getBlockPos().distToCenterSqr(there.x, there.y, there.z) < (double) BLOCK_ENTITY_REACH * BLOCK_ENTITY_REACH) {
						terrain.blockEntities.add(blockEntity);
					}
				}
			}
		}
	}

	/** How far from the camera a folded face's block entities are looked for (the game draws most out to 64 blocks). */
	private static final int BLOCK_ENTITY_REACH = 80;

	/** What a face sees:the camera's view turned into its axes, from the camera as seen from its map. */
	public static Viewport viewport(FaceTerrain terrain, Matrix4fc cullMatrix) {
		// In Iris's shadow pass, what the shadow map sees (from the star): the face's sections there cast its shadows.
		Matrix4fc sees = shadowPass() ? dev.outercraft.client.compat.iris.IrisShadows.cullMatrix() : cullMatrix;
		Matrix4f turned = new Matrix4f(sees).mul(terrain.rotation);
		return new Viewport(new SimpleFrustum(new FrustumIntersection(turned)), terrain.there);
	}

	/** The model-view matrix a face is drawn with. */
	public static Matrix4f modelView(FaceTerrain terrain, Matrix4fc modelView) {
		return new Matrix4f(modelView).mul(terrain.rotation);
	}
}
