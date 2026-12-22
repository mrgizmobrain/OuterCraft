package dev.outercraft.client.render;

import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Iterator;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

import org.joml.Vector3d;
import org.jspecify.annotations.Nullable;

import com.mojang.renderpearl.api.buffers.GpuBuffer;

import it.unimi.dsi.fastutil.longs.LongOpenHashSet;
import it.unimi.dsi.fastutil.longs.LongSet;
import it.unimi.dsi.fastutil.longs.LongSets;
import net.minecraft.client.Minecraft;
import net.minecraft.world.level.ChunkPos;

import dev.outercraft.OuterCraft;
import dev.outercraft.client.ClientSystem;
import dev.outercraft.lod.GroundPatch;
import dev.outercraft.math.CubeFace;
import dev.outercraft.math.FaceTransform;
import dev.outercraft.universe.BodySpec;
import dev.outercraft.universe.Frame;
import dev.outercraft.universe.Universe;
import dev.outercraft.worldgen.PlanetClimate;
import dev.outercraft.worldgen.PlanetTerrain;

/**
 * The ground of the body the camera is on, past the loaded chunks, drawn in more detail the nearer it
 * is, as Distant Horizons and Voxy draw theirs: each face is split into square {@link GroundPatch
 * patches}, a patch into four finer ones while the camera is near it, so that just past the loaded
 * chunks the columns are single blocks and each step farther out they are twice as wide. Patches are
 * worked out from the body's description on worker threads; what is drawn changes only once every
 * patch now wanted is ready, so there are never holes or overlaps while they are being made. Until
 * the first set is ready the body's whole model stands in.
 *
 * <p>Render thread only, but for the workers.
 */
final class GroundRings {
	/** A patch is split into four finer ones while the camera is nearer to it than this many times its size. */
	private static final double SPLIT = 3;

	/** Which patches are wanted is worked out again once the camera has moved this far, in blocks. */
	private static final double MOVE = 4;

	/**
	 * At most this many finished patches are put into graphics memory in one frame, and no more once this long
	 * (nanoseconds) has gone on it (but always one): just after a crossing many are finished at once, and putting
	 * them all in one frame made it the slowest of the crossing (found on 2026-12-02).
	 */
	private static final int UPLOADS_PER_FRAME = 48;
	private static final long UPLOAD_NANOS_PER_FRAME = 3_000_000L;

	/**
	 * One patch ready to draw: its ground, and its water's surfaces (each null when there are none), textured;
	 * and the chunks of its face's map it covers (x0, z0, x1, z1). Its vertices are laid out for the game's own
	 * drawing, or for a shader pack's (which wants more of each vertex, see {@link PackTargets#extendedBlocks}),
	 * and are made again when that changes.
	 */
	static final class Piece {
		final CubeFace face;
		/** Its solid ground, its leaves (and anything else with holes, drawn cut out), and its water. */
		final @Nullable FarGroundMesh ground, cutOut, water;
		final int[] chunks;
		/** Where each of its meshes is in {@link #ARENA} (since the performance pass, 2026-12-19: each had a buffer of its own). */
		VertexArena.@Nullable Range vertices, cutOutVertices, waterVertices;
		boolean extended;

		Piece(CubeFace face, @Nullable FarGroundMesh ground, @Nullable FarGroundMesh cutOut, @Nullable FarGroundMesh water, int[] chunks) {
			this.face = face;
			this.ground = ground;
			this.cutOut = cutOut;
			this.water = water;
			this.chunks = chunks;
		}

		CubeFace face() {
			return face;
		}

		int quads() {
			return ground == null ? 0 : ground.quads();
		}

		int waterQuads() {
			return water == null ? 0 : water.quads();
		}

		int cutOutQuads() {
			return cutOut == null ? 0 : cutOut.quads();
		}

		/** The box its solid ground, leaves and water fill, in the body's axes (min x, y, z, max x, y, z), worked out once. */
		private float @Nullable [] bounds;

		float[] bounds() {
			if (bounds == null) {
				float[] box = {Float.MAX_VALUE, Float.MAX_VALUE, Float.MAX_VALUE, -Float.MAX_VALUE, -Float.MAX_VALUE, -Float.MAX_VALUE};

				for (FarGroundMesh mesh : new FarGroundMesh[] {ground, cutOut, water}) {
					if (mesh != null) {
						float[] positions = mesh.positions();

						for (int i = 0; i < positions.length; i++) {
							box[i % 3] = Math.min(box[i % 3], positions[i]);
							box[3 + i % 3] = Math.max(box[3 + i % 3], positions[i]);
						}
					}
				}

				bounds = box;
			}

			return bounds;
		}

		/** Puts its quads into graphics memory, laid out as now wanted (letting go of any it had). */
		void upload(boolean extendedNow) {
			retire(this);
			extended = extendedNow;
			vertices = ground == null ? null : FarGroundRenderer.uploadTextured(ground, extendedNow, true, ARENA);
			cutOutVertices = cutOut == null ? null : FarGroundRenderer.uploadTextured(cutOut, extendedNow, true, ARENA);
			waterVertices = water == null ? null : FarGroundRenderer.uploadTextured(water, extendedNow, false, ARENA);
		}
	}

	/** Every patch's solid ground, leaves and water, in one buffer, so that many are drawn in one call (see {@link VertexArena}). */
	private static final VertexArena ARENA = new VertexArena("OuterCraft far ground");

	/** The buffer every patch's quads are in (null while there are none); it changes as it grows. */
	static @Nullable GpuBuffer arenaBuffer() {
		return ARENA.buffer();
	}

	/** How many bytes of graphics memory the patches take, and how big their buffer is. */
	static long arenaUsed() {
		return ARENA.used();
	}

	static long arenaSize() {
		return ARENA.size();
	}

	static int arenaCompactions() {
		return ARENA.compactions();
	}

	/** Frees the places of patches let go of until now (once a frame, before anything is drawn). */
	static void releaseLetGo() {
		ARENA.releaseLetGo();
	}

	/** A patch worked out, made ready to draw textured. */
	private record Built(GroundPatch patch, @Nullable FarGroundMesh ground, @Nullable FarGroundMesh cutOut, @Nullable FarGroundMesh water, int[] chunks) {
	}

	private static final ExecutorService WORKERS = Executors.newFixedThreadPool(Math.max(1, Runtime.getRuntime().availableProcessors() / 2), task -> {
		Thread thread = new Thread(task, "OuterCraft far ground");
		thread.setDaemon(true);
		thread.setPriority(Thread.MIN_PRIORITY);
		return thread;
	});

	private static final Map<Long, CompletableFuture<@Nullable Built>> BUILDING = new HashMap<>();
	private static final Map<Long, Piece> PIECES = new HashMap<>();

	/** The patches now wanted; read by the workers, which skip a patch no longer wanted by the time they come to it. */
	private static volatile LongSet wanted = LongSets.EMPTY_SET;
	private static LongSet drawn = LongSets.EMPTY_SET;
	/**
	 * The patches drawn, as a list, kept until what is drawn or the patches change (bumped then): working it out
	 * afresh every frame, and asking every frame whether all those wanted were made, took a tenth of a millisecond a
	 * frame (the performance pass, 2026-12-19). And whether they were laid out for a shader pack, last frame.
	 */
	private static @Nullable List<Piece> drawnList;
	private static @Nullable LongSet drawnListFor;
	private static int piecesChanged, drawnListAt;
	private static boolean laidOutExtended;
	private static int body = -1;
	/** Bumped whenever what has changed on the ground is heard of, so that every patch is made again. */
	private static int generation;
	private static int @Nullable [] changesHeard;
	private static GroundPatch.@Nullable Edits edits;
	private static @Nullable Vector3d chosenAt;
	private static float chosenCut;
	private static boolean failed;
	/** What blocks look like, for the patches' colors; made afresh for each body (and so after a change of resources once the body is left). */
	private static @Nullable BlockTones tones;
	/** What the patches are worked out from, as last chosen. */
	private static @Nullable PlanetTerrain terrain;
	private static @Nullable PlanetClimate climate;
	/** Chunks the server has said what they look like since patches were last made again for them. */
	private static final List<Long> HEARD = new ArrayList<>();
	/** Patches are made again for what has been heard at most this often, in frames. */
	private static final int REMAKE_EVERY = 20;
	private static int frames;

	/** For tests: how many patches the last frame drew, and of which levels at the finest. */
	static volatile int piecesDrawn, finestLevel;

	private GroundRings() {
	}

	/**
	 * The patches to draw this frame, or null while none are ready yet.
	 *
	 * @param eye the camera, in the body's own coordinates
	 * @param leftOutWithin the loaded chunks reach this far from the camera: patches wholly within it are not wanted
	 * @param changes what has changed on the body's ground, as the server last said (null: nothing)
	 */
	static @Nullable List<Piece> pieces(BodySpec spec, Vector3d eye, float leftOutWithin, int @Nullable [] changes) {
		if (spec.number() != body) {
			reset();
			body = spec.number();
		}

		if (changes != changesHeard) {
			changesHeard = changes;
			edits = GroundPatch.Edits.of(spec, changes);
			generation++;
			chosenAt = null;
		}

		if (chosenAt == null || chosenAt.distance(eye) > MOVE || leftOutWithin != chosenCut) {
			choose(spec, eye, leftOutWithin);
		}

		if (++frames % REMAKE_EVERY == 0 && !HEARD.isEmpty()) {
			remake(spec);
		}

		upload();
		LongSet now = wanted;
		// Laid out again for a shader pack switched on or off.
		boolean extended = PackTargets.throughPack.getAsBoolean();

		if (extended != laidOutExtended) {
			laidOutExtended = extended;

			for (Piece piece : PIECES.values()) {
				if (piece.extended != extended) {
					piece.upload(extended);
				}
			}
		}

		// Once every patch now wanted is made, those are drawn, and the rest let go of. (Asked only while what is
		// wanted is not what is drawn.)
		if (now != drawn && !now.isEmpty() && PIECES.keySet().containsAll(now)) {
			boolean same = drawn.equals(now);
			drawn = now;

			if (!same) {
				Iterator<Map.Entry<Long, Piece>> pieces = PIECES.entrySet().iterator();

				while (pieces.hasNext()) {
					Map.Entry<Long, Piece> entry = pieces.next();

					if (!now.contains(entry.getKey().longValue())) {
						retire(entry.getValue());
						pieces.remove();
						piecesChanged++;
					}
				}
			}
		}

		if (drawn.isEmpty()) {
			piecesDrawn = 0;
			return null;
		}

		if (drawnList == null || drawnListFor != drawn || drawnListAt != piecesChanged) {
			List<Piece> result = new ArrayList<>(drawn.size());
			int finest = Integer.MAX_VALUE;

			for (long key : drawn) {
				Piece piece = PIECES.get(key);

				if (piece != null) {
					result.add(piece);
					finest = Math.min(finest, level(key));
				}
			}

			drawnList = Collections.unmodifiableList(result);
			drawnListFor = drawn;
			drawnListAt = piecesChanged;
			piecesDrawn = result.size();
			finestLevel = finest;
		}

		return drawnList;
	}

	/** Lets go of every patch (left the body, or the world). */
	static void reset() {
		PIECES.values().forEach(GroundRings::retire);
		PIECES.clear();
		piecesChanged++;
		drawnList = null;
		BUILDING.clear();
		wanted = LongSets.EMPTY_SET;
		drawn = LongSets.EMPTY_SET;
		body = -1;
		changesHeard = null;
		edits = null;
		chosenAt = null;
		tones = null;
		terrain = null;
		climate = null;
		HEARD.clear();
		piecesDrawn = 0;
	}

	/** The server has said what some chunks look like (by {@link net.minecraft.world.level.ChunkPos#pack}): the patches over them are made again. */
	static void heardReal(long[] chunks) {
		for (long chunk : chunks) {
			HEARD.add(chunk);
		}
	}

	/** Makes again the patches (made or being made) over the chunks heard of; the old ones are drawn until the new are ready. */
	private static void remake(BodySpec spec) {
		Universe universe = ClientSystem.current();
		// Each chunk heard of on this body, as the face it is on and where on that face's map.
		List<int[]> areas = new ArrayList<>();

		for (long chunk : HEARD) {
			int x = ChunkPos.getX(chunk) * 16, z = ChunkPos.getZ(chunk) * 16;
			Frame frame = universe.groundFrameAt(x + 8, z + 8);

			if (frame != null && frame.isFace() && frame.body().equals(spec)) {
				areas.add(new int[] {frame.face().ordinal(), x - frame.transform().originX(), z - frame.transform().originZ()});
			}
		}

		HEARD.clear();

		if (areas.isEmpty() || terrain == null) {
			return;
		}

		int e = GroundPatch.extent(terrain);
		Set<Long> keys = new HashSet<>(PIECES.keySet());
		keys.addAll(BUILDING.keySet());

		for (long key : keys) {
			int size = GroundPatch.size(level(key)), x0 = -e + i(key) * size, z0 = -e + j(key) * size;

			for (int[] area : areas) {
				if (area[0] == face(key) && area[1] < x0 + size && area[1] + 16 > x0 && area[2] < z0 + size && area[2] + 16 > z0) {
					submit(key);
					break;
				}
			}
		}
	}

	/** Starts working out a patch (again). */
	private static void submit(long key) {
		PlanetTerrain terrainNow = terrain;
		PlanetClimate climateNow = climate;
		GroundPatch.Edits editsNow = edits;
		BlockTones palette = tones;
		Universe universe = ClientSystem.current();
		CubeFace face = CubeFace.ALL[face(key)];
		int level = level(key), i = i(key), j = j(key);
		BUILDING.put(key, CompletableFuture.supplyAsync(() -> {
			if (!wanted.contains(key) || palette == null || terrainNow == null) {
				return null;
			}

			GroundPatch patch = GroundPatch.build(universe, terrainNow, climateNow, palette, KnownGround.INSTANCE, face, level, i, j, editsNow);
			FaceTransform map = terrainNow.body().faceTransform(face);
			int extent = GroundPatch.extent(terrainNow);
			return new Built(patch, FarGroundMesh.of(patch, FarGroundMesh.Kind.SOLID, palette, extent, map), FarGroundMesh.of(patch, FarGroundMesh.Kind.CUT_OUT, palette, extent, map),
					FarGroundMesh.of(patch, FarGroundMesh.Kind.WATER, palette, extent, map), FarGroundMesh.chunkBounds(patch, extent, map.originX(), map.originZ()));
		}, WORKERS));
	}

	private static void retire(Piece piece) {
		ARENA.letGo(piece.vertices);
		ARENA.letGo(piece.waterVertices);
		ARENA.letGo(piece.cutOutVertices);
		piece.vertices = null;
		piece.waterVertices = null;
		piece.cutOutVertices = null;
	}

	/** Works out which patches are wanted with the camera where it is, and starts making those not made yet, nearest first. */
	private static void choose(BodySpec spec, Vector3d eye, float leftOutWithin) {
		chosenAt = new Vector3d(eye);
		chosenCut = leftOutWithin;
		PlanetTerrain chosen = PlanetTerrain.of(spec);
		terrain = chosen;
		int top = GroundPatch.topLevel(chosen);
		List<long[]> found = new ArrayList<>();

		// Only the camera's own face's patches are left out round it: near an edge the neighboring faces' far
		// ground can show where the real one is not (their sea's floor, deep below the camera).
		CubeFace own = CubeFace.owner(eye.x, eye.y, eye.z);

		for (CubeFace face : CubeFace.ALL) {
			Vector3d local = face.bodyToLocal().apply(eye, new Vector3d());
			visit(chosen, face, top, 0, 0, local, face == own ? leftOutWithin : 0, found);
		}

		// (Of primitive longs: asked of by the workers for every patch, boxed each time it made garbage, 2026-12-20.)
		LongSet now = new LongOpenHashSet(found.size());
		found.forEach(entry -> now.add(entry[0]));
		wanted = now;
		BUILDING.keySet().removeIf(key -> !now.contains(key.longValue()));
		found.sort(Comparator.comparingLong(entry -> entry[1]));
		climate = spec.isStar() ? null : PlanetClimate.of(ClientSystem.current(), spec);
		Minecraft minecraft = Minecraft.getInstance();

		if (tones == null && minecraft.level != null) {
			tones = new BlockTones(minecraft, minecraft.level);
		}

		for (long[] entry : found) {
			long key = entry[0];

			if (!PIECES.containsKey(key) && !BUILDING.containsKey(key)) {
				submit(key);
			}
		}
	}

	/**
	 * Adds the patches of one patch's area that are wanted: itself, or its four finer ones while the
	 * camera is near it; nothing if it lies wholly within the loaded chunks.
	 *
	 * @param found each wanted patch's key, and how near the camera it is (for working them out nearest first)
	 */
	private static void visit(PlanetTerrain terrain, CubeFace face, int level, int i, int j, Vector3d eye, float leftOutWithin, List<long[]> found) {
		int e = GroundPatch.extent(terrain), size = GroundPatch.size(level);
		double x0 = -e + (double) i * size, z0 = -e + (double) j * size;

		if (x0 >= e || z0 >= e) {
			return;
		}

		double x1 = Math.min(x0 + size, e), z1 = Math.min(z0 + size, e);
		int r = terrain.body().halfWidth();
		double y0 = r - terrain.maxDepth(), y1 = r + terrain.maxRise();
		double nearX = Math.max(0, Math.max(x0 - eye.x, eye.x - x1)), nearY = Math.max(0, Math.max(y0 - eye.y, eye.y - y1)), nearZ = Math.max(0, Math.max(z0 - eye.z, eye.z - z1));
		double farX = Math.max(Math.abs(eye.x - x0), Math.abs(eye.x - x1)), farY = Math.max(Math.abs(eye.y - y0), Math.abs(eye.y - y1)), farZ = Math.max(Math.abs(eye.z - z0), Math.abs(eye.z - z1));
		double near = Math.sqrt(nearX * nearX + nearY * nearY + nearZ * nearZ);

		if (Math.sqrt(farX * farX + farY * farY + farZ * farZ) < leftOutWithin) {
			return;
		}

		if (level > 0 && near < SPLIT * size) {
			for (int k = 0; k < 4; k++) {
				visit(terrain, face, level - 1, 2 * i + (k >> 1), 2 * j + (k & 1), eye, leftOutWithin, found);
			}

			return;
		}

		found.add(new long[] {key(face, level, i, j), (long) near});
	}

	/** Puts finished patches into graphics memory. */
	private static void upload() {
		int uploads = 0;
		long start = System.nanoTime();
		Iterator<Map.Entry<Long, CompletableFuture<@Nullable Built>>> building = BUILDING.entrySet().iterator();
		boolean extended = PackTargets.throughPack.getAsBoolean();

		while (building.hasNext() && uploads < UPLOADS_PER_FRAME && (uploads == 0 || System.nanoTime() - start < UPLOAD_NANOS_PER_FRAME)) {
			Map.Entry<Long, CompletableFuture<@Nullable Built>> entry = building.next();
			CompletableFuture<@Nullable Built> future = entry.getValue();

			if (!future.isDone()) {
				continue;
			}

			building.remove();
			Built patch;

			try {
				patch = future.join();
			} catch (RuntimeException e) {
				if (!failed) {
					failed = true;
					OuterCraft.LOGGER.error("Could not work out a patch of far ground", e);
				}

				continue;
			}

			if (patch == null || !wanted.contains(entry.getKey().longValue())) {
				continue;
			}

			Piece piece = new Piece(patch.patch().face(), patch.ground(), patch.cutOut(), patch.water(), patch.chunks());
			piece.upload(extended);
			Piece old = PIECES.put(entry.getKey(), piece);
			piecesChanged++;

			// Made again with what the server has said: the old one goes.
			if (old != null) {
				retire(old);
			}

			uploads++;
		}
	}

	private static long key(CubeFace face, int level, int i, int j) {
		return (long) generation << 40 | (long) face.ordinal() << 36 | (long) level << 30 | (long) i << 15 | j;
	}

	private static int face(long key) {
		return (int) (key >>> 36 & 0xF);
	}

	private static int level(long key) {
		return (int) (key >>> 30 & 0x3F);
	}

	private static int i(long key) {
		return (int) (key >>> 15 & 0x7FFF);
	}

	private static int j(long key) {
		return (int) (key & 0x7FFF);
	}
}
