package dev.outercraft.client.round;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

import it.unimi.dsi.fastutil.longs.Long2ObjectOpenHashMap;
import org.joml.Vector3d;

import net.minecraft.core.SectionPos;
import net.minecraft.util.Mth;

import dev.outercraft.WorldMemory;
import dev.outercraft.math.CubeFace;
import dev.outercraft.math.FaceTransform;
import dev.outercraft.math.Rot90;
import dev.outercraft.round.RoundShape;
import dev.outercraft.round.RoundSkyline;
import dev.outercraft.universe.BodySpec;

/**
 * How much room a planet's sections take up as they are drawn on its ball, and which way the sides of their blocks face there: what
 * tells which of them are in view ({@link RoundSight}). Worked out once for each section and kept, as neither changes while the
 * planet turns under a player (but for one deep under the ground, whose depth the ball goes by: then roughly, with room to spare).
 *
 * <p>All from the ball's middle, in its own axes and its own size ({@link RoundShape.Spot#at}).
 */
public final class RoundBounds {
	/** How deep a player is goes by steps of so many blocks and how far the ball has followed them down by so many parts, and how much room is left for the rest. */
	private static final double DEPTH_STEP = 8, UNDER_PARTS = 8, UNDER_ROOM = 8;
	/** The biggest cubes of sections that are measured as one: 2 to this sections across. */
	public static final int LEVELS = 3;
	/** Regions of 4 sections each way are kept together; and how many of them at most. */
	private static final int REGION = 2, MOST = 4096;
	/** A center is kept to this share of the body's half-width, how far out from it to this many blocks. */
	private static final double UNIT = 1.0 / 16384, OUT_UNIT = 1.0 / 16;
	/** The last few there were: a player who goes up and down a little finds the same again. */
	private static final List<RoundBounds> KEPT = WorldMemory.ofClient(new ArrayList<>());

	private final BodySpec body;
	private final RoundShape shape;
	private final double room, unit;
	/** By region, for each of its sections and the cubes of 2 and 4 sections that begin at it: the ball round it, all in one number (0: not worked out). The same whoever works it out, on whatever thread. */
	private final Map<Long, Region> regions = new ConcurrentHashMap<>();
	/** Of them, those asked for last, by a part of their keys: nearly all that a frame asks for. */
	private final Region[] recent = new Region[1 << 14];
	/** By section, how the sides of its blocks lie. Render thread only. */
	private final Long2ObjectOpenHashMap<float[]> sides = new Long2ObjectOpenHashMap<>();

	private record Region(long key, long[] balls) {
	}

	/** How much of something is to be drawn, by the ball round it. */
	@FunctionalInterface
	public interface Test {
		/** None of it; some of it, it may be; or all of it, so that what is in it need not be asked for. */
		int NONE = 0, SOME = 1, ALL = 2;

		/**
		 * @param x its middle on the planet's ball, in that one's own size, as {@code out} is, which is how far out it goes
		 * @param fromX where its middle is if nothing were bent, from the camera in its map's axes, and {@code flatOut} how far out it goes then
		 */
		int seen(float x, float y, float z, float out, float fromX, float fromY, float fromZ, float flatOut);

		/** Whether any of it may be. */
		default boolean sees(float x, float y, float z, float out, float fromX, float fromY, float fromZ, float flatOut) {
			return seen(x, y, z, out, fromX, fromY, fromZ, flatOut) != NONE;
		}
	}

	private RoundBounds(BodySpec body, RoundShape shape, double room) {
		this.body = body;
		this.shape = shape;
		this.room = room;
		this.unit = body.halfWidth() * UNIT;
	}

	/** For a body as it is drawn now. Render thread. */
	static RoundBounds of(BodySpec body, RoundShape shape) {
		double level = shape.under() > 0 ? Math.round(shape.level() / DEPTH_STEP) * DEPTH_STEP : shape.halfWidth(), under = Math.ceil(shape.under() * UNDER_PARTS) / UNDER_PARTS;

		for (int i = 0; i < KEPT.size(); i++) {
			RoundBounds kept = KEPT.get(i);

			if (kept.body.equals(body) && kept.shape.edges() == shape.edges() && kept.shape.level() == level && kept.shape.under() == under) {
				KEPT.add(0, KEPT.remove(i));
				return kept;
			}
		}

		if (KEPT.size() >= 4) {
			KEPT.remove(KEPT.size() - 1);
		}

		RoundBounds made = new RoundBounds(body, new RoundShape(shape.halfWidth(), shape.edges(), level, under), under > 0 ? UNDER_ROOM : 0);
		KEPT.add(0, made);
		return made;
	}

	/**
	 * The ball round a cube of sections of a face's map, {@code 1 << size} of them each way from this one on: its middle ({@link #x}
	 * and so on) and how far out it goes ({@link #out}).
	 */
	public long ball(CubeFace face, int size, int x, int y, int z) {
		long key = (long) (x >> REGION & 0xFFFFFF) << 40 | (long) (z >> REGION & 0xFFFFFF) << 16 | y >> REGION & 0xFFFF;
		int spot = (int) (key * 0x9E3779B97F4A7C15L >>> 50);
		Region region = recent[spot];

		if (region == null || region.key != key) {
			region = regions.get(key);

			if (region == null) {
				if (regions.size() > MOST) {
					regions.clear();
				}

				region = regions.computeIfAbsent(key, k -> new Region(k, new long[LEVELS << 3 * REGION]));
			}

			recent[spot] = region;
		}

		int mask = (1 << REGION) - 1, at = ((size << REGION | x & mask) << REGION | y & mask) << REGION | z & mask;
		long ball = region.balls[at];

		if (ball == 0) {
			ball = measure(face, size, x, y, z);
			region.balls[at] = ball;
		}

		return ball;
	}

	public float x(long ball) {
		return (float) ((int) (ball >> 47) * unit);
	}

	public float y(long ball) {
		return (float) ((int) (ball << 17 >> 47) * unit);
	}

	public float z(long ball) {
		return (float) ((int) (ball << 34 >> 47) * unit);
	}

	public static float out(long ball) {
		return (float) ((ball & 0x1FFF) * OUT_UNIT);
	}

	private static final ThreadLocal<RoundShape.Spot> SPOT = ThreadLocal.withInitial(RoundShape.Spot::new);

	private long measure(CubeFace face, int size, int x, int y, int z) {
		double[] places = places(face, size == 0 ? 2 : 3, 16 << size, x, y, z);
		double[] low = {Double.MAX_VALUE, Double.MAX_VALUE, Double.MAX_VALUE}, high = {-Double.MAX_VALUE, -Double.MAX_VALUE, -Double.MAX_VALUE};

		for (int i = 0; i < places.length; i++) {
			low[i % 3] = Math.min(low[i % 3], places[i]);
			high[i % 3] = Math.max(high[i % 3], places[i]);
		}

		long cx = Math.round((low[0] + high[0]) / 2 / unit), cy = Math.round((low[1] + high[1]) / 2 / unit), cz = Math.round((low[2] + high[2]) / 2 / unit);
		double out = 0;

		for (int i = 0; i < places.length; i += 3) {
			out = Math.max(out, Vector3d.distanceSquared(places[i], places[i + 1], places[i + 2], cx * unit, cy * unit, cz * unit));
		}

		// Between the places measured it bulges out by as much as the ball does over half the way from one to the next.
		double half = 8 << size, bulge = half * half / (4 * shape.halfWidth());
		long far = Math.min((long) Math.ceil((Math.sqrt(out) * 1.05 + 0.5 + bulge + room) / OUT_UNIT), 0x1FFF);
		return (cx & 0x1FFFF) << 47 | (cy & 0x1FFFF) << 30 | (cz & 0x1FFFF) << 13 | far;
	}

	/**
	 * The ball round a box on a face, in the body's own coordinates (its least x, y and z, then its greatest): its middle and how far
	 * out it goes.
	 */
	public float[] ball(CubeFace face, float[] box) {
		int up = face.axis(), across = Math.max(box[3 + (up + 1) % 3] - box[(up + 1) % 3], box[3 + (up + 2) % 3] - box[(up + 2) % 3]) > 40 ? 5 : 3;
		RoundShape.Spot spot = SPOT.get();
		double[] places = new double[2 * across * across * 3], at = new double[3];
		Vector3d middle = new Vector3d();
		int p = 0;

		for (int i = 0; i < 2; i++) {
			for (int j = 0; j < across; j++) {
				for (int k = 0; k < across; k++) {
					at[up] = box[up + 3 * i];
					at[(up + 1) % 3] = Mth.lerp(j / (across - 1.0), box[(up + 1) % 3], box[3 + (up + 1) % 3]);
					at[(up + 2) % 3] = Mth.lerp(k / (across - 1.0), box[(up + 2) % 3], box[3 + (up + 2) % 3]);
					shape.find(face, at[0], at[1], at[2], spot);
					places[p++] = spot.at.x;
					places[p++] = spot.at.y;
					places[p++] = spot.at.z;
					middle.add(spot.at);
				}
			}
		}

		middle.div(p / 3.0);
		double out = 0;

		for (int i = 0; i < p; i += 3) {
			out = Math.max(out, middle.distanceSquared(places[i], places[i + 1], places[i + 2]));
		}

		double half = Math.max(box[3 + (up + 1) % 3] - box[(up + 1) % 3], box[3 + (up + 2) % 3] - box[(up + 2) % 3]) / (across - 1) / 2;
		return new float[] {(float) middle.x, (float) middle.y, (float) middle.z, (float) (Math.sqrt(out) * 1.05 + 1 + half * half / shape.halfWidth() + room)};
	}

	/**
	 * How a part of the ground lies on the ball, for what is hidden by it ({@link RoundSkyline}).
	 *
	 * @param x0 where on its face it begins, with z0, and where it ends ({@code x1} and {@code z1}), in the face's own coordinates from its middle
	 * @param to how high up, along the face's axis from the body's middle, it is solid all the way down (0: it isn't known), {@code ground} how high its
	 *     ground is but for a few holes, and {@code high} the highest of it
	 */
	public RoundSkyline.Part part(CubeFace face, double x0, double z0, double x1, double z1, double to, double ground, double high) {
		double wide = Math.max(x1 - x0, z1 - z0);
		int across = wide > 40 ? 5 : wide > 16 ? 3 : 2;
		double[] levels = {to, ground, high}, least = {Double.MAX_VALUE, Double.MAX_VALUE, Double.MAX_VALUE}, most = new double[3];
		RoundShape.Spot spot = SPOT.get();
		Rot90 turn = face.localToBody();
		List<Vector3d> ways = new ArrayList<>(3 * across * across);
		Vector3d middle = new Vector3d();

		for (int level = 0; level < 3; level++) {
			double height = levels[level];

			for (int k = 0; height > 0 && k < across * across; k++) {
				double x = Mth.lerp(k / across / (across - 1.0), x0, x1), z = Mth.lerp(k % across / (across - 1.0), z0, z1);
				shape.find(face, turn.applyX(x, height, z), turn.applyY(x, height, z), turn.applyZ(x, height, z), spot);
				double far = spot.at.length();
				least[level] = Math.min(least[level], far);
				most[level] = Math.max(most[level], far);
				Vector3d way = new Vector3d(spot.at).div(far);
				ways.add(way);
				middle.add(way);
			}
		}

		middle.normalize();
		// Between the places measured it may be a little farther out, or in.
		double half = 0, spare = wide / 64;

		for (Vector3d way : ways) {
			half = Math.max(half, middle.angle(way));
		}

		return new RoundSkyline.Part((float) middle.x, (float) middle.y, (float) middle.z, (float) (half * 1.02), to > 0 ? (float) (least[0] - spare) : 0, ground > 0 ? (float) (least[1] - spare) : 0,
				(float) (most[2] + spare));
	}

	/** Where the places of a cube of blocks are drawn, {@code across} each way from corner to corner: x, y and z of each, by the map's z, then y, then x. */
	private double[] places(CubeFace face, int across, double blocks, int x, int y, int z) {
		FaceTransform map = body.faceTransform(face);
		RoundShape.Spot spot = SPOT.get();
		Vector3d at = new Vector3d();
		double[] places = new double[across * across * across * 3];
		double step = blocks / (across - 1);

		for (int i = 0, p = 0; i < across; i++) {
			for (int j = 0; j < across; j++) {
				for (int k = 0; k < across; k++) {
					map.plotToBody(at.set(x * 16 + i * step, y * 16 + j * step, z * 16 + k * step), at);
					shape.find(at.x, at.y, at.z, spot);
					places[p++] = spot.at.x;
					places[p++] = spot.at.y;
					places[p++] = spot.at.z;
				}
			}
		}

		return places;
	}

	/** What {@link #sides} keeps of a section: its middle first, then for each of its map's axes which way it faces there, how much that changes within it, and how far out it goes along it. */
	static final int WAY = 3, CHANGES = 12, REACHES = 15, SIDES_SIZE = 18;

	/** How the sides of a section's blocks lie. */
	float[] sides(CubeFace face, int x, int y, int z) {
		long key = SectionPos.asLong(x, y, z);
		float[] found = sides.get(key);

		if (found == null) {
			if (sides.size() > MOST * 8) {
				sides.clear();
			}

			found = measureSides(face, x, y, z);
			sides.put(key, found);
		}

		return found;
	}

	private float[] measureSides(CubeFace face, int x, int y, int z) {
		double[] places = places(face, 2, 16, x, y, z);
		float[] found = new float[SIDES_SIZE];

		for (int i = 0; i < 24; i++) {
			found[i % 3] += (float) (places[i] / 8);
		}

		// At each corner, across from the two edges that run along the other two axes.
		Vector3d[][] ways = new Vector3d[3][8];

		for (int corner = 0; corner < 8; corner++) {
			Vector3d[] edges = {edge(places, corner, 4), edge(places, corner, 2), edge(places, corner, 1)};

			for (int axis = 0; axis < 3; axis++) {
				ways[axis][corner] = edges[(axis + 1) % 3].cross(edges[(axis + 2) % 3], new Vector3d());
			}
		}

		for (int axis = 0; axis < 3; axis++) {
			Vector3d mean = new Vector3d();
			double least = Double.MAX_VALUE;

			for (Vector3d way : ways[axis]) {
				double length = way.length();
				least = Math.min(least, length);
				mean.add(way.div(Math.max(length, 1e-9)));
			}

			mean.normalize();
			double changes = 0, reaches = 0;

			for (int corner = 0; corner < 8; corner++) {
				changes = Math.max(changes, ways[axis][corner].distance(mean));
				reaches = Math.max(reaches, Math.abs((places[corner * 3] - found[0]) * mean.x + (places[corner * 3 + 1] - found[1]) * mean.y + (places[corner * 3 + 2] - found[2]) * mean.z));
			}

			// (Drawn next to flat, by an edge: any way at all.)
			boolean any = !(least > 16);
			found[WAY + axis * 3] = any ? 0 : (float) mean.x;
			found[WAY + axis * 3 + 1] = any ? 0 : (float) mean.y;
			found[WAY + axis * 3 + 2] = any ? 0 : (float) mean.z;
			found[CHANGES + axis] = any ? 2 : (float) (changes * 1.1 + 0.01 + (room > 0 ? 0.05 : 0));
			// (Blocks' shapes may stand out of them a little: Sodium, too, leaves room for three blocks.)
			found[REACHES + axis] = (float) (reaches + 3 + room);
		}

		return found;
	}

	/** From one corner of a cube to the next along an axis, always the same way. */
	private static Vector3d edge(double[] places, int corner, int bit) {
		int from = (corner & ~bit) * 3, to = (corner | bit) * 3;
		return new Vector3d(places[to] - places[from], places[to + 1] - places[from + 1], places[to + 2] - places[from + 2]);
	}
}
