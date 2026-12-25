package dev.outercraft.worldgen;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

import dev.outercraft.WorldMemory;
import dev.outercraft.math.CubeFace;
import dev.outercraft.universe.BodySpec;

/**
 * The jagged shards of ice and obsidian strewn over a frozen world, as pure math in a face's own
 * block coordinates.
 *
 * <p>Each face is cut into a grid of squares; some squares hold a cluster: one leaning spike, mostly a
 * few blocks high and now and then a tower, with up to three smaller spikes splaying out from its
 * foot. A cluster is all ice (packed and blue) or all obsidian. Clusters keep away from the edges of
 * their face, so none is cut off by one.
 */
public final class FrozenShards {
	/** One leaning cone of a cluster, standing on the ground at the cluster's foot. */
	public record Spike(double x, double z, double height, double radius, double leanX, double leanZ, boolean obsidian, int footX, int footZ) {
		/**
		 * Whether the spike fills a cell.
		 *
		 * @param cx the cell's middle, face-local
		 * @param rise how high the cell's middle is above the top of the ground at the cluster's foot
		 */
		public boolean fills(double cx, double rise, double cz) {
			if (rise < -BURIED || rise > height) {
				return false;
			}

			double up = Math.max(0, rise), t = up / height;
			double radiusHere = radius * Math.pow(1 - t, 1.3);
			double dx = cx - (x + leanX * up), dz = cz - (z + leanZ * up);
			return dx * dx + dz * dz <= radiusHere * radiusHere;
		}

		/** The farthest it reaches from its own foot, sideways. */
		double reach() {
			return radius + Math.hypot(leanX, leanZ) * height;
		}
	}

	/** Spikes go this far into the ground, so none stands on a corner of air. */
	static final double BURIED = 2;
	/** The grid's squares, in blocks. */
	private static final int CELL = 11;
	/** The share of squares that hold a cluster, and of clusters that are obsidian. */
	private static final double CLUSTERS = 0.3, OBSIDIAN = 0.4;
	/** No cluster reaches farther than this from its square's corner (used to find those near a chunk). */
	private static final int MOST_REACH = 36;

	private static final Map<BodySpec, FrozenShards> CACHE = WorldMemory.ofWorld(new ConcurrentHashMap<>());

	private final int r;
	private final long seed;

	public static FrozenShards of(BodySpec body) {
		return CACHE.computeIfAbsent(body, FrozenShards::new);
	}

	FrozenShards(BodySpec body) {
		this.r = body.halfWidth();
		this.seed = body.seed() ^ 0x5A2D_0B51L;
	}

	/** The spikes of every cluster that may reach into a square of a face (face-local blocks, from {@code (lx0, lz0)} on). */
	public List<Spike> near(CubeFace face, int lx0, int lz0, int size) {
		List<Spike> spikes = new ArrayList<>();
		int from = Math.floorDiv(lx0 - MOST_REACH, CELL), to = Math.floorDiv(lx0 + size + MOST_REACH, CELL);
		int fromZ = Math.floorDiv(lz0 - MOST_REACH, CELL), toZ = Math.floorDiv(lz0 + size + MOST_REACH, CELL);

		for (int gx = from; gx <= to; gx++) {
			for (int gz = fromZ; gz <= toZ; gz++) {
				cluster(face, gx, gz, spikes);
			}
		}

		return spikes;
	}

	/** Adds the spikes of the cluster in one square of the grid, if it has one. */
	private void cluster(CubeFace face, int gx, int gz, List<Spike> out) {
		long h = PlanetUnderground.hash(seed, face.ordinal(), gx, gz);

		if (PlanetUnderground.unit(h) >= CLUSTERS) {
			return;
		}

		boolean obsidian = PlanetUnderground.unit(h * 3 + 1) < OBSIDIAN;
		double size = PlanetUnderground.unit(h * 5 + 2);
		// Mostly a few blocks high; one in twelve a tower.
		double height = PlanetUnderground.unit(h * 7 + 3) < 1.0 / 12 ? 14 + 16 * size : 3 + 10 * size * size;
		double radius = 0.8 + 0.17 * height;
		double angle = 2 * Math.PI * PlanetUnderground.unit(h * 11 + 4), lean = 0.25 * PlanetUnderground.unit(h * 13 + 5);
		double x = gx * CELL + CELL * PlanetUnderground.unit(h * 17 + 6), z = gz * CELL + CELL * PlanetUnderground.unit(h * 19 + 7);
		int footX = (int) Math.floor(x), footZ = (int) Math.floor(z);
		List<Spike> cluster = new ArrayList<>();
		cluster.add(new Spike(x, z, height, radius, lean * Math.cos(angle), lean * Math.sin(angle), obsidian, footX, footZ));
		int more = (int) (4 * PlanetUnderground.unit(h * 23 + 8));

		for (int i = 0; i < more; i++) {
			long s = h * 29 + 31L * i + 9;
			double around = 2 * Math.PI * PlanetUnderground.unit(s), out1 = radius * (0.4 + 0.6 * PlanetUnderground.unit(s * 3 + 1));
			double smaller = height * (0.35 + 0.35 * PlanetUnderground.unit(s * 5 + 2)), splay = 0.25 + 0.35 * PlanetUnderground.unit(s * 7 + 3);
			cluster.add(new Spike(x + out1 * Math.cos(around), z + out1 * Math.sin(around), smaller, 0.8 + 0.17 * smaller, splay * Math.cos(around), splay * Math.sin(around),
					obsidian, footX, footZ));
		}

		// Keep clear of the face's edges.
		for (Spike spike : cluster) {
			double far = spike.reach() + 2;

			if (Math.abs(spike.x) + far > r || Math.abs(spike.z) + far > r) {
				return;
			}
		}

		out.addAll(cluster);
	}
}
