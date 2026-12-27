package dev.outercraft.client.render;

import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.Iterator;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

import org.joml.Vector3d;
import org.jspecify.annotations.Nullable;

import com.mojang.renderpearl.api.buffers.GpuBuffer;

import it.unimi.dsi.fastutil.longs.Long2LongMap;
import it.unimi.dsi.fastutil.longs.Long2LongOpenHashMap;
import it.unimi.dsi.fastutil.longs.Long2ObjectMap;
import it.unimi.dsi.fastutil.longs.Long2ObjectOpenHashMap;
import it.unimi.dsi.fastutil.longs.LongArrayList;
import it.unimi.dsi.fastutil.longs.LongIterator;
import it.unimi.dsi.fastutil.longs.LongOpenHashSet;
import it.unimi.dsi.fastutil.longs.LongSet;
import it.unimi.dsi.fastutil.longs.LongSets;
import net.minecraft.client.Minecraft;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.phys.Vec3;

import dev.outercraft.OuterCraft;
import dev.outercraft.client.ClientSystem;
import dev.outercraft.client.render.FarGroundMesh.Kind;
import dev.outercraft.client.round.RoundBounds;
import dev.outercraft.client.settings.ClientSettings.GroundDetail;
import dev.outercraft.client.settings.ClientSettings;
import dev.outercraft.lod.GroundPatch;
import dev.outercraft.math.CubeFace;
import dev.outercraft.math.FaceTransform;
import dev.outercraft.round.RoundSkyline;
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
 * worked out from the body's description on worker threads; until those now wanted over some part of the
 * ground are ready, what was drawn there goes on being drawn, so there are never holes or overlaps while
 * they are being made. Until the first set is ready the body's whole model stands in.
 *
 * <p>Render thread only, but for the workers.
 */
final class GroundRings {
	/** A patch is split into four finer ones while the camera is nearer to it than this many times its size (and as the player sets it, {@link ClientSettings#FAR_GROUND}). */
	private static final double SPLIT = 3;
	/** And the four are put together again only this much farther off than that: going to and fro just there had them made over and over (2026-12-23). */
	private static final double REJOIN = 1.15;

	/** Which patches are wanted is worked out again once the camera has moved this far, in blocks. */
	private static final double MOVE = 4;
	/** Or at most this often (nanoseconds), as the game builds its own ground, or lets go of it. */
	private static final long CHOOSE_EVERY = 100_000_000L;

	/**
	 * At most this many finished patches are put into graphics memory in one frame, and no more once this long
	 * (nanoseconds) has gone on it (but always one): just after a crossing many are finished at once, and putting
	 * them all in one frame made it the slowest of the crossing (found on 2026-12-02).
	 */
	private static final int UPLOADS_PER_FRAME = 48;
	private static final long UPLOAD_NANOS_PER_FRAME = 3_000_000L;
	/** Those that only take another's place (made again as the server tells of real chunks) can wait: no more of them once this long has gone. */
	private static final long RENEW_NANOS_PER_FRAME = 1_000_000L;

	/**
	 * One patch ready to draw: its quads by their kind (ground, leaves, water, see {@link FarGroundMesh.Kind}), textured;
	 * and the chunks of its face's map it covers (x0, z0, x1, z1). Its vertices are laid out for the game's own
	 * drawing, or for a shader pack's (which wants more of each vertex, see {@link PackTargets#extendedBlocks}),
	 * and are made again when that changes.
	 */
	static final class Piece {
		final CubeFace face;
		/** By kind, null for one it has none of. */
		private final @Nullable FarGroundMesh[] meshes;
		final int[] chunks;
		/** How many quads at most are drawn of any of its meshes (asked of every patch a few times a frame). */
		private final int mostQuads;
		/** Where each of its meshes is in {@link #ARENA} (since the performance pass, 2026-12-19: each had a buffer of its own). */
		private final VertexArena.@Nullable Range[] ranges = new VertexArena.Range[Kind.ALL.length];
		boolean extended;
		/** How far from the camera it was when last looked at, squared, on a planet drawn as a ball (see {@code FarGroundRenderer#inView}). */
		double away;
		/** Its ground is otherwise by now: it is made again as soon as it is wanted. */
		boolean outdated;
		/** How high up its ground is, square by square ({@link GroundPatch#solid}), where it begins on its face, and how wide it is. */
		private final int[] solid;
		private final int x0, z0, size;

		Piece(CubeFace face, @Nullable FarGroundMesh[] meshes, int[] chunks, int[] solid, int x0, int z0, int size) {
			this.face = face;
			this.meshes = meshes;
			this.chunks = chunks;
			this.solid = solid;
			this.x0 = x0;
			this.z0 = z0;
			this.size = size;
			int most = 0;

			for (Kind kind : Kind.ALL) {
				FarGroundMesh mesh = meshes[kind.ordinal()];
				most = mesh == null ? most : Math.max(most, mesh.quads() * kind.sides(true));
			}

			mostQuads = most;
		}

		CubeFace face() {
			return face;
		}

		@Nullable FarGroundMesh mesh(Kind kind) {
			return meshes[kind.ordinal()];
		}

		/** Where its quads of a kind are in graphics memory; null for none. */
		VertexArena.@Nullable Range range(Kind kind) {
			return ranges[kind.ordinal()];
		}

		int mostQuads() {
			return mostQuads;
		}

		/** For a face next to the camera's: the runs of its quads of each kind over no chunk the game draws, and as of when (see {@link #runsNotDrawn}). */
		private final int[][] runs = new int[Kind.ALL.length][];
		private final int[] runsAt = new int[Kind.ALL.length];

		/**
		 * The quads of one of its meshes over no chunk the game draws, as runs: the first quad, and how many, in turn. Kept until
		 * something is built or let go of there (until 2026-12-23 every chunk of every patch was looked up every frame).
		 *
		 * @param version when anything last was ({@link DrawnSections#versionIn} of its chunks)
		 */
		int[] runsNotDrawn(Kind kind, int version) {
			int k = kind.ordinal();

			if (runs[k] == null || runsAt[k] != version) {
				runs[k] = meshes[k].runs((x, z) -> !DrawnSections.groundDrawn(x, z));
				runsAt[k] = version;
			}

			return runs[k];
		}

		/** The box its quads fill, in the body's axes (min x, y, z, max x, y, z), worked out once. */
		private float @Nullable [] bounds;

		float[] bounds() {
			if (bounds == null) {
				float[] box = {Float.MAX_VALUE, Float.MAX_VALUE, Float.MAX_VALUE, -Float.MAX_VALUE, -Float.MAX_VALUE, -Float.MAX_VALUE};

				for (FarGroundMesh mesh : meshes) {
					for (int i = 0; mesh != null && i < 3; i++) {
						box[i] = Math.min(box[i], mesh.box()[i]);
						box[3 + i] = Math.max(box[3 + i], mesh.box()[3 + i]);
					}
				}

				bounds = box;
			}

			return bounds;
		}

		/** The ball round them on a planet drawn as one, and what it was worked out by. */
		private float @Nullable [] ball;
		private @Nullable RoundBounds ballBy;

		float[] ball(RoundBounds by) {
			if (ball == null || ballBy != by) {
				ball = by.ball(face, bounds());
				ballBy = by;
			}

			return ball;
		}

		/** Whether it has none: ground wholly under a neighboring face's. */
		boolean isEmpty() {
			return bounds()[0] > bounds()[3];
		}

		/** How it lies there: all of it, for what hides it, and then square by square, for what it hides (null for one with no ground); and what that was worked out by. */
		private RoundSkyline.@Nullable Part @Nullable [] parts;
		private @Nullable RoundBounds partsBy;

		private RoundSkyline.@Nullable Part[] parts(RoundBounds by) {
			if (parts == null || partsBy != by) {
				int count = solid.length / 2, squares = (int) Math.sqrt(count), wide = size / squares;
				float[] box = bounds();
				Vector3d one = face.bodyToLocal().apply(new Vector3d(box[0], box[1], box[2]), new Vector3d()), other = face.bodyToLocal().apply(new Vector3d(box[3], box[4], box[5]), new Vector3d());
				parts = new RoundSkyline.Part[count + 1];
				parts[0] = by.part(face, Math.min(one.x, other.x), Math.min(one.z, other.z), Math.max(one.x, other.x), Math.max(one.z, other.z), 0, 0, Math.max(one.y, other.y));
				partsBy = by;

				for (int k = 0; k < count; k++) {
					int x = x0 + k / squares * wide, z = z0 + k % squares * wide;
					parts[k + 1] = solid[k * 2] == 0 ? null : by.part(face, x, z, x + wide, z + wide, solid[k * 2], solid[k * 2 + 1], 0);
				}
			}

			return parts;
		}

		/** How all of it lies there. */
		RoundSkyline.Part part(RoundBounds by) {
			return parts(by)[0];
		}

		/** Adds its ground to what hides the ground past it: solid all the way down, but where the game draws real blocks, with their caves. */
		void addTo(RoundSkyline skyline, RoundBounds by) {
			RoundSkyline.@Nullable Part[] parts = parts(by);

			if (!skyline.isNear(parts[0])) {
				return;
			}

			boolean anyReal = DrawnSections.versionIn(chunks[0], chunks[1], chunks[2], chunks[3]) > 0;
			int squares = (int) Math.sqrt(parts.length - 1), wide = size / squares / 16;

			for (int k = 0; k < parts.length - 1; k++) {
				if (parts[k + 1] != null) {
					skyline.add(parts[k + 1], !anyReal || !isReal(chunks[0] + k / squares * wide, chunks[1] + k % squares * wide, wide));
				}
			}
		}

		/** Whether the game draws the ground of any chunk of a square of them. */
		private static boolean isReal(int chunkX, int chunkZ, int wide) {
			for (int k = 0; k < wide * wide; k++) {
				if (DrawnSections.groundDrawn(chunkX + k / wide, chunkZ + k % wide)) {
					return true;
				}
			}

			return false;
		}

		/** Puts its quads into graphics memory, laid out as now wanted (letting go of any it had). */
		void upload(boolean extendedNow) {
			retire(this);
			extended = extendedNow;

			for (Kind kind : Kind.ALL) {
				FarGroundMesh mesh = mesh(kind);
				ranges[kind.ordinal()] = mesh == null ? null : FarGroundRenderer.uploadTextured(mesh, kind, extendedNow, ARENA);
			}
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
	private record Built(CubeFace face, @Nullable FarGroundMesh[] meshes, int[] chunks, int[] solid) {
	}

	private static final ExecutorService WORKERS = Executors.newFixedThreadPool(Math.max(1, Runtime.getRuntime().availableProcessors() / 2), task -> {
		Thread thread = new Thread(task, "OuterCraft far ground");
		thread.setDaemon(true);
		thread.setPriority(Thread.MIN_PRIORITY);
		return thread;
	});

	private static final Long2ObjectOpenHashMap<CompletableFuture<@Nullable Built>> BUILDING = new Long2ObjectOpenHashMap<>();
	private static final Long2ObjectOpenHashMap<Piece> PIECES = new Long2ObjectOpenHashMap<>();

	/** The patches now wanted; read by the workers, which skip a patch no longer wanted by the time they come to it. */
	private static volatile LongSet wanted = LongSets.EMPTY_SET;
	/** The coarser ones finer ones are wanted of instead. */
	private static LongSet split = LongSets.EMPTY_SET;
	/** Whether there has been something to draw all over the body since it was come to: until then its whole model stands in. */
	private static boolean begun;
	/**
	 * The patches drawn, as a list, kept until what is wanted or the patches change (bumped then): working it out
	 * afresh every frame took a tenth of a millisecond a frame (the performance pass, 2026-12-19). And whether they
	 * were laid out for a shader pack, last frame, and by which numbers for the blocks (see {@link PackTargets#blockNumbers}).
	 */
	private static @Nullable List<Piece> drawnList;
	private static @Nullable LongSet drawnListFor;
	private static int piecesChanged, drawnListAt;
	/** How often that list has been made. */
	private static int arranged;
	private static boolean laidOutExtended;
	private static @Nullable Object laidOutNumbers;
	private static int body = -1;
	private static int @Nullable [] changesHeard;
	private static GroundPatch.@Nullable Edits edits;
	private static @Nullable Vector3d chosenAt;
	private static float chosenCut;
	private static GroundDetail chosenDetail = GroundDetail.NORMAL;
	private static int chosenBuilt;
	private static long chosenNanos;
	private static boolean failed;
	/** What blocks look like, for the patches' colors; made afresh for each body (and so after a change of resources once the body is left). */
	private static @Nullable BlockTones tones;
	/** What the patches are worked out from, as last chosen. */
	private static @Nullable PlanetTerrain terrain;
	private static @Nullable PlanetClimate climate;
	/** Chunks the server has said what they look like since that was last looked at ({@link #heard}). */
	private static final LongArrayList HEARD = new LongArrayList();
	/** Parts of the body's faces whose ground is otherwise than it was when patches were made there: the face, the first of its columns (x, z from the face's middle), how many a side. */
	private static final List<int[]> OTHERWISE = new ArrayList<>();
	/** The patches over them, and when each is to be made again (nanoseconds). */
	private static final Long2LongOpenHashMap DUE = new Long2LongOpenHashMap();
	private static long heardNanos;
	/** What has been heard is looked at this often (nanoseconds). */
	private static final long HEAR_EVERY = 100_000_000L;
	/**
	 * How long after it is first heard that its ground is otherwise a patch is made again (nanoseconds), and a coarse one, from
	 * {@link #COARSE} up: the server tells of a few dozen chunks at a time, and a coarse patch has hundreds.
	 */
	private static final long REMAKE_AFTER = 400_000_000L, REMAKE_COARSE_AFTER = 2_000_000_000L;
	private static final int COARSE = 2;

	/** For tests: how many patches the last frame drew, and of which levels at the finest. */
	static volatile int piecesDrawn, finestLevel;

	private GroundRings() {
	}

	/** Changes with every other list of patches to draw. */
	static int arranged() {
		return arranged;
	}

	/** For tests: how many planes the plants on the patches now drawn come to. */
	static int plantPlanes() {
		int planes = 0;

		for (Piece piece : drawnList == null ? List.<Piece>of() : drawnList) {
			FarGroundMesh plants = piece.mesh(Kind.PLANT);
			planes += plants == null ? 0 : plants.quads();
		}

		return planes;
	}

	/** For tests: see {@link FarGroundRenderer#highestWithPack}. */
	static float highestWithPack(CubeFace own, int chunkX, int chunkZ, Vec3 camera, int sections) {
		float highest = -Float.MAX_VALUE;

		for (Piece piece : drawnList == null ? List.<Piece>of() : drawnList) {
			for (Kind kind : new Kind[] {Kind.SOLID, Kind.CUT_OUT}) {
				FarGroundMesh mesh = piece.face() == own ? piece.mesh(kind) : null;

				for (int g = 0; mesh != null && g < mesh.groups(); g++) {
					float low = mesh.groupHeights()[g * 2], high = mesh.groupHeights()[g * 2 + 1];

					if (mesh.groupChunk()[g * 2] == chunkX && mesh.groupChunk()[g * 2 + 1] == chunkZ
							&& !(FarGroundRenderer.drawnByTheGame(chunkX, chunkZ) && FarGroundRenderer.inReach(chunkX, chunkZ, low, high, camera, sections))) {
						highest = Math.max(highest, high);
					}
				}
			}
		}

		return highest;
	}

	/** For tests: how many patches now wanted are not drawn yet (being made, or made again), and one more until any are. */
	static int waiting() {
		return BUILDING.size() + (begun ? 0 : 1);
	}

	/**
	 * The patches to draw this frame, or null while none are ready yet.
	 *
	 * @param eye the camera, in the body's own coordinates
	 * @param leftOutWithin the loaded chunks reach this far from the camera: patches wholly within it are not wanted (where it is
	 *     known which chunks the game has built, once it has built all of theirs)
	 * @param changes what has changed on the body's ground, as the server last said (null: nothing)
	 */
	static @Nullable List<Piece> pieces(BodySpec spec, Vector3d eye, float leftOutWithin, int @Nullable [] changes) {
		if (spec.number() != body) {
			reset();
			body = spec.number();
		}

		if (changes != changesHeard) {
			GroundPatch.Edits before = edits;
			changesHeard = changes;
			edits = GroundPatch.Edits.of(spec, changes);
			OTHERWISE.addAll(GroundPatch.Edits.between(before, edits));
		}

		long nanos = System.nanoTime();

		if (chosenAt == null || chosenAt.distance(eye) > MOVE || leftOutWithin != chosenCut || chosenDetail != ClientSettings.FAR_GROUND.get() || chosenBuilt != DrawnSections.version() && nanos - chosenNanos > CHOOSE_EVERY) {
			choose(spec, eye, leftOutWithin);
			chosenNanos = nanos;
		}

		if (nanos - heardNanos > HEAR_EVERY) {
			heardNanos = nanos;
			heard(spec, nanos);
			makeDueAgain(nanos);
		}

		upload();
		// Laid out again for a shader pack switched on or off, or for another pack (each has numbers of its own for the blocks:
		// with the last one's, Bliss drew no water and glowing leaves, found on 2026-12-23).
		boolean extended = PackTargets.throughPack.getAsBoolean();
		Object numbers = extended ? PackTargets.blockNumbers.get() : null;

		if (extended != laidOutExtended || numbers != laidOutNumbers) {
			boolean another = numbers != laidOutNumbers;
			laidOutExtended = extended;
			laidOutNumbers = numbers;

			for (Piece piece : PIECES.values()) {
				if (another || piece.extended != extended) {
					piece.upload(extended);
				}
			}
		}

		if (drawnList == null || drawnListFor != wanted || drawnListAt != piecesChanged) {
			arrange();
		}

		return drawnList == null || drawnList.isEmpty() ? null : drawnList;
	}

	/**
	 * Works out which patches to draw: over each part of the ground those wanted there, once they are made, and until then
	 * whatever there is (see {@link #cover}). Those neither wanted nor standing in are let go of. (Until 2026-12-23 what was drawn
	 * changed only when every patch wanted all round the body was made: flying on, it was always a few seconds behind, or never
	 * caught up.)
	 */
	private static void arrange() {
		drawnListFor = wanted;
		drawnListAt = piecesChanged;
		arranged++;

		if (terrain == null) {
			return;
		}

		List<Piece> result = new ArrayList<>(wanted.size());
		LongArrayList keys = new LongArrayList(wanted.size());
		boolean whole = true;
		int top = GroundPatch.topLevel(terrain);

		for (CubeFace face : CubeFace.ALL) {
			whole &= cover(key(face, top, 0, 0), result, keys);
		}

		if (!whole && !begun) {
			drawnList = List.of();
			piecesDrawn = 0;
			return;
		}

		begun = true;
		int finest = Integer.MAX_VALUE;

		for (int k = 0; k < keys.size(); k++) {
			finest = Math.min(finest, level(keys.getLong(k)));
		}

		drawnList = Collections.unmodifiableList(result);
		piecesDrawn = result.size();
		finestLevel = finest;
		LongOpenHashSet used = new LongOpenHashSet(keys);
		var pieces = PIECES.long2ObjectEntrySet().fastIterator();

		while (pieces.hasNext()) {
			Long2ObjectMap.Entry<Piece> entry = pieces.next();

			if (!wanted.contains(entry.getLongKey()) && !used.contains(entry.getLongKey())) {
				retire(entry.getValue());
				pieces.remove();
			}
		}
	}

	/**
	 * Adds the patches to draw over one patch's part of the ground: itself, if it is wanted and made; while it is not made, the
	 * finer ones left there from before; and where finer ones are wanted instead, those, or itself, if it is left from before,
	 * until they are all there.
	 *
	 * @return whether nothing is missing
	 */
	private static boolean cover(long key, List<Piece> out, LongArrayList keys) {
		Piece own = PIECES.get(key);

		if (wanted.contains(key)) {
			if (own == null) {
				return finer(key, out, keys);
			}

			out.add(own);
			keys.add(key);
			return true;
		}

		if (!split.contains(key)) {
			// The real ground is there, or it is past the face's edge.
			return true;
		}

		int mark = out.size();
		boolean whole = true;

		for (int k = 0; k < 4; k++) {
			whole &= cover(child(key, k), out, keys);
		}

		if (whole || own == null) {
			return whole;
		}

		out.subList(mark, out.size()).clear();
		keys.removeElements(mark, keys.size());
		out.add(own);
		keys.add(key);
		return true;
	}

	/** Adds the patches there are finer than one over its part of the ground; whether they cover all of it. */
	private static boolean finer(long key, List<Piece> out, LongArrayList keys) {
		if (level(key) == 0) {
			return false;
		}

		boolean whole = true;

		for (int k = 0; k < 4; k++) {
			long child = child(key, k);
			Piece piece = PIECES.get(child);

			if (piece != null) {
				out.add(piece);
				keys.add(child);
			} else if (!pastEdge(child)) {
				whole &= finer(child, out, keys);
			}
		}

		return whole;
	}

	/** One of the four patches a level finer over a patch's part of the ground. */
	private static long child(long key, int k) {
		return key(CubeFace.ALL[face(key)], level(key) - 1, 2 * i(key) + (k >> 1), 2 * j(key) + (k & 1));
	}

	/** Whether a patch lies wholly past where its face can have ground. */
	private static boolean pastEdge(long key) {
		int size = GroundPatch.size(level(key)), across = 2 * GroundPatch.extent(terrain);
		return i(key) * size >= across || j(key) * size >= across;
	}

	/** Lets go of every patch (left the body, or the world). */
	static void reset() {
		PIECES.values().forEach(GroundRings::retire);
		PIECES.clear();
		piecesChanged++;
		drawnList = null;
		drawnListFor = null;
		BUILDING.clear();
		wanted = LongSets.EMPTY_SET;
		split = LongSets.EMPTY_SET;
		begun = false;
		body = -1;
		changesHeard = null;
		edits = null;
		chosenAt = null;
		tones = null;
		terrain = null;
		climate = null;
		HEARD.clear();
		OTHERWISE.clear();
		DUE.clear();
		piecesDrawn = 0;
	}

	/** The server has said what some chunks look like (by {@link net.minecraft.world.level.ChunkPos#pack}): the patches over them are made again. */
	static void heardReal(long[] chunks) {
		HEARD.addElements(HEARD.size(), chunks);
	}

	/** Notes which patches are over what has been heard of: those wanted, to be made again soon, and those there are for want of others, for when they are. */
	private static void heard(BodySpec spec, long nanos) {
		Universe universe = ClientSystem.current();

		// Each chunk heard of on this body, as the face it is on and where on that face's map.
		for (LongIterator it = HEARD.iterator(); it.hasNext();) {
			long chunk = it.nextLong();
			int x = ChunkPos.getX(chunk) * 16, z = ChunkPos.getZ(chunk) * 16;
			Frame frame = universe.groundFrameAt(x + 8, z + 8);

			if (frame != null && frame.isFace() && frame.body().equals(spec)) {
				OTHERWISE.add(new int[] {frame.face().ordinal(), x - frame.transform().originX(), z - frame.transform().originZ(), 16});
			}
		}

		HEARD.clear();

		if (OTHERWISE.isEmpty() || terrain == null) {
			return;
		}

		int e = GroundPatch.extent(terrain);

		for (LongIterator it = wanted.iterator(); it.hasNext();) {
			long key = it.nextLong();

			if (isOtherwise(key, e)) {
				DUE.putIfAbsent(key, nanos + (level(key) < COARSE ? REMAKE_AFTER : REMAKE_COARSE_AFTER));
			}
		}

		// (Until 2026-12-25 these were not looked at: wanted again, they went on showing the ground as it had been.)
		for (Long2ObjectMap.Entry<Piece> entry : PIECES.long2ObjectEntrySet()) {
			if (!wanted.contains(entry.getLongKey()) && isOtherwise(entry.getLongKey(), e)) {
				entry.getValue().outdated = true;
			}
		}

		OTHERWISE.clear();
	}

	/** Whether any of what was heard of is in a patch's part of the ground, or beside it: its outer columns have sides down to their neighbors'. */
	private static boolean isOtherwise(long key, int extent) {
		int size = GroundPatch.size(level(key)), x0 = -extent + i(key) * size, z0 = -extent + j(key) * size;

		for (int[] area : OTHERWISE) {
			if (area[0] == face(key) && area[1] <= x0 + size && area[1] + area[3] >= x0 && area[2] <= z0 + size && area[2] + area[3] >= z0) {
				return true;
			}
		}

		return false;
	}

	/** Makes again the patches due to be; the old ones are drawn until the new are ready. */
	private static void makeDueAgain(long nanos) {
		if (DUE.isEmpty()) {
			return;
		}

		var due = DUE.long2LongEntrySet().fastIterator();

		while (due.hasNext()) {
			Long2LongMap.Entry entry = due.next();

			if (nanos - entry.getLongValue() >= 0) {
				long key = entry.getLongKey();
				Piece old = PIECES.get(key);

				// (Until another is in its place, whatever comes of making it: it may be wanted no more by the time it is made.)
				if (old != null) {
					old.outdated = true;
				}

				if (wanted.contains(key)) {
					submit(key);
				}

				due.remove();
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
		boolean planted = level <= chosenDetail.planted;
		BUILDING.put(key, CompletableFuture.supplyAsync(() -> {
			if (!wanted.contains(key) || palette == null || terrainNow == null) {
				return null;
			}

			GroundPatch patch = GroundPatch.build(universe, terrainNow, climateNow, palette, KnownGround.INSTANCE, face, level, i, j, editsNow, planted);
			FaceTransform map = terrainNow.body().faceTransform(face);
			int extent = GroundPatch.extent(terrainNow);
			int[] chunks = FarGroundMesh.chunkBounds(patch, extent, map.originX(), map.originZ());
			return new Built(face, FarGroundMesh.of(patch, palette, chunks, extent, map), chunks, patch.solid());
		}, WORKERS));
	}

	private static void retire(Piece piece) {
		for (int k = 0; k < piece.ranges.length; k++) {
			ARENA.letGo(piece.ranges[k]);
			piece.ranges[k] = null;
		}
	}

	/** Works out which patches are wanted with the camera where it is, and starts making those not made yet, nearest first. */
	private static void choose(BodySpec spec, Vector3d eye, float leftOutWithin) {
		chosenAt = new Vector3d(eye);
		chosenCut = leftOutWithin;
		plantedAnew(ClientSettings.FAR_GROUND.get());
		chosenDetail = ClientSettings.FAR_GROUND.get();
		chosenBuilt = DrawnSections.version();
		PlanetTerrain chosen = PlanetTerrain.of(spec);
		terrain = chosen;
		int top = GroundPatch.topLevel(chosen);
		List<long[]> found = new ArrayList<>();
		LongOpenHashSet splitNow = new LongOpenHashSet();

		// Only the camera's own face's patches are left out round it: near an edge the neighboring faces' far
		// ground can show where the real one is not (their sea's floor, deep below the camera).
		CubeFace own = CubeFace.owner(eye.x, eye.y, eye.z);

		for (CubeFace face : CubeFace.ALL) {
			Vector3d local = face.bodyToLocal().apply(eye, new Vector3d());
			visit(chosen, face, top, 0, 0, local, face == own ? leftOutWithin : 0, found, splitNow);
		}

		// (Of primitive longs: asked of by the workers for every patch, boxed each time it made garbage, 2026-12-20.)
		LongSet now = new LongOpenHashSet(found.size());
		found.forEach(entry -> now.add(entry[0]));
		wanted = now;
		split = splitNow;
		BUILDING.keySet().removeIf(key -> !now.contains(key));
		found.sort(Comparator.comparingLong(entry -> entry[1]));
		climate = spec.isStar() ? null : PlanetClimate.of(ClientSystem.current(), spec);
		Minecraft minecraft = Minecraft.getInstance();

		if (tones == null && minecraft.level != null) {
			tones = new BlockTones(minecraft, minecraft.level);
		}

		for (long[] entry : found) {
			long key = entry[0];
			Piece there = PIECES.get(key);

			if ((there == null || there.outdated && !DUE.containsKey(key)) && !BUILDING.containsKey(key)) {
				submit(key);
			}
		}
	}

	/** Has the patches that plants come to, or go from, made again, once the player has chosen another detail. */
	private static void plantedAnew(GroundDetail detail) {
		if (detail.planted == chosenDetail.planted) {
			return;
		}

		int least = Math.min(detail.planted, chosenDetail.planted), most = Math.max(detail.planted, chosenDetail.planted);
		BUILDING.keySet().removeIf(key -> level(key) > least && level(key) <= most);

		for (Long2ObjectMap.Entry<Piece> entry : PIECES.long2ObjectEntrySet()) {
			if (level(entry.getLongKey()) > least && level(entry.getLongKey()) <= most) {
				entry.getValue().outdated = true;
			}
		}
	}

	/**
	 * Adds the patches of one patch's area that are wanted: itself, or its four finer ones while the
	 * camera is near it; nothing if it lies wholly within the loaded chunks.
	 *
	 * @param found each wanted patch's key, and how near the camera it is (for working them out nearest first)
	 * @param splitNow those whose finer ones are wanted instead
	 */
	private static void visit(PlanetTerrain terrain, CubeFace face, int level, int i, int j, Vector3d eye, float leftOutWithin, List<long[]> found, LongSet splitNow) {
		int e = GroundPatch.extent(terrain), size = GroundPatch.size(level);
		double x0 = -e + (double) i * size, z0 = -e + (double) j * size;

		if (x0 >= e || z0 >= e) {
			return;
		}

		double x1 = Math.min(x0 + size, e), z1 = Math.min(z0 + size, e);
		int r = terrain.body().halfWidth();
		double y0 = terrain.lowestTop(), y1 = r + terrain.maxRise(face, x0, z0, x1, z1);
		double nearX = Math.max(0, Math.max(x0 - eye.x, eye.x - x1)), nearY = Math.max(0, Math.max(y0 - eye.y, eye.y - y1)), nearZ = Math.max(0, Math.max(z0 - eye.z, eye.z - z1));
		double farX = Math.max(Math.abs(eye.x - x0), Math.abs(eye.x - x1)), farY = Math.max(Math.abs(eye.y - y0), Math.abs(eye.y - y1)), farZ = Math.max(Math.abs(eye.z - z0), Math.abs(eye.z - z1));
		double near = Math.sqrt(nearX * nearX + nearY * nearY + nearZ * nearZ);

		if (Math.sqrt(farX * farX + farY * farY + farZ * farZ) < leftOutWithin && builtOver(terrain, face, (int) x0, (int) z0, (int) x1, (int) z1)) {
			return;
		}

		long key = key(face, level, i, j);

		if (level > 0 && near < SPLIT * chosenDetail.reach * size * (split.contains(key) ? REJOIN : 1)) {
			splitNow.add(key);

			for (int k = 0; k < 4; k++) {
				visit(terrain, face, level - 1, 2 * i + (k >> 1), 2 * j + (k & 1), eye, leftOutWithin, found, splitNow);
			}

			return;
		}

		found.add(new long[] {key, (long) near});
	}

	/** Whether the game has built its own ground all over a part of a face's (from (x0, z0) to before (x1, z1), from the face's middle), as far as is known. */
	private static boolean builtOver(PlanetTerrain terrain, CubeFace face, int x0, int z0, int x1, int z1) {
		if (!DrawnSections.KNOWN) {
			return true;
		}

		FaceTransform map = terrain.body().faceTransform(face);
		int r = terrain.body().halfWidth();

		for (int cx = Math.floorDiv(map.originX() + x0, 16); cx * 16 < map.originX() + x1; cx++) {
			for (int cz = Math.floorDiv(map.originZ() + z0, 16); cz * 16 < map.originZ() + z1; cz++) {
				int lx = cx * 16 - map.originX(), lz = cz * 16 - map.originZ();

				if (!DrawnSections.groundBuilt(cx, cz, lx >= r || lx + 16 <= -r || lz >= r || lz + 16 <= -r)) {
					return false;
				}
			}
		}

		return true;
	}

	/** Puts finished patches into graphics memory. */
	private static void upload() {
		int uploads = 0;
		long start = System.nanoTime();
		Iterator<Long2ObjectMap.Entry<CompletableFuture<@Nullable Built>>> building = BUILDING.long2ObjectEntrySet().iterator();
		boolean extended = PackTargets.throughPack.getAsBoolean();

		while (building.hasNext() && uploads < UPLOADS_PER_FRAME && (uploads == 0 || System.nanoTime() - start < UPLOAD_NANOS_PER_FRAME)) {
			Long2ObjectMap.Entry<CompletableFuture<@Nullable Built>> entry = building.next();
			long key = entry.getLongKey();
			CompletableFuture<@Nullable Built> future = entry.getValue();

			if (!future.isDone() || uploads > 0 && PIECES.containsKey(key) && System.nanoTime() - start > RENEW_NANOS_PER_FRAME) {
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

			if (patch == null || !wanted.contains(key)) {
				continue;
			}

			int size = GroundPatch.size(level(key)), extent = GroundPatch.extent(terrain);
			Piece piece = new Piece(patch.face(), patch.meshes(), patch.chunks(), patch.solid(), -extent + i(key) * size, -extent + j(key) * size, size);
			piece.upload(extended);
			Piece old = PIECES.put(key, piece);
			piecesChanged++;

			// Made again with what the server has said: the old one goes.
			if (old != null) {
				retire(old);
			}

			uploads++;
		}
	}

	private static long key(CubeFace face, int level, int i, int j) {
		return (long) face.ordinal() << 36 | (long) level << 30 | (long) i << 15 | j;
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
