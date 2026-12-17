package dev.outercraft.nether;

import java.util.function.IntConsumer;

import org.joml.Vector3d;
import org.joml.Vector3dc;
import org.joml.Vector3f;

import dev.outercraft.galaxy.Galaxy;
import dev.outercraft.galaxy.StarColor;
import dev.outercraft.universe.Interstellar;
import dev.outercraft.universe.Universe;

/**
 * Where each star's gateway floats in the Nether's band ({@link NetherLayers}), which holds the galaxy's
 * map: across, its star's place between the stars ({@link Interstellar}) shrunk so that neighbors are a few
 * hundred blocks apart, home's at x = z = 0; up and down, its star's height, squeezed into the band.
 * Every system that can be flown to has one; its size and color are its star's.
 */
public final class NetherGateways {
	/** A system's sphere between the stars is this many blocks of the band across its radius: neighbors are some 400 apart at every world size. */
	public static final double BLOCKS_PER_SPHERE = 96;
	/** The middle of the band, home's gateway's height, and how far above or below it the highest and lowest stars' are. */
	public static final double MIDDLE = (NetherLayers.FLOOR_TOP + NetherLayers.ROOF_BOTTOM) / 2.0, SPREAD = 32;
	/** How far above or below home's star the highest and lowest stars' places are, about: the galaxy's half-thickness at most (Phase 7c.4). */
	private static final double HEIGHTS = Interstellar.TOP;
	/** Gateways' radii, for the dimmest stars and the brightest. */
	public static final double SMALLEST = 1.5, BIGGEST = 6;
	/** How far round the black hole (band blocks) no gateway is: past its pull. */
	private static final double HOLE_CLEARING = BlackHole.REACH + 100;
	/** How far round a gateway islands keep clear. */
	public static final double CLEARING = 20;

	private final Interstellar map;
	private final double shrink;
	private final Vector3d home;

	/** The gateways' places across, in cells of {@link #GRID} blocks: each cell's systems. */
	private final it.unimi.dsi.fastutil.longs.Long2ObjectMap<int[]> grid = new it.unimi.dsi.fastutil.longs.Long2ObjectOpenHashMap<>();
	private final double[] placeX, placeY, placeZ;
	private static final int GRID = 512;
	/** How far apart gateways' spheres keep at least, and the cells they are checked in (wider than any two need). */
	public static final double APART = 24;
	private static final int NEAR_CELL = 64;

	private NetherGateways(Interstellar map, double edge) {
		this.map = map;
		this.shrink = edge / BLOCKS_PER_SPHERE;
		this.home = map.place(0, new Vector3d());
		int count = map.galaxy().reachable();
		placeX = new double[count];
		placeY = new double[count];
		placeZ = new double[count];
		it.unimi.dsi.fastutil.longs.Long2ObjectMap<it.unimi.dsi.fastutil.ints.IntArrayList> cells = new it.unimi.dsi.fastutil.longs.Long2ObjectOpenHashMap<>();
		Vector3d place = new Vector3d();

		// Kept apart: stars near each other across but at different heights would otherwise have their gateways
		// one on top of another, squeezed into the band. Each, in turn, is moved off sideways from any placed before
		// it that it is too near (so home's never moves).
		it.unimi.dsi.fastutil.longs.Long2ObjectMap<it.unimi.dsi.fastutil.ints.IntArrayList> near = new it.unimi.dsi.fastutil.longs.Long2ObjectOpenHashMap<>();

		for (int system = 0; system < count; system++) {
			placeOf(system, place);
			placeX[system] = place.x;
			placeY[system] = place.y;
			placeZ[system] = place.z;
			double radius = radius(system);

			// Off each one it is too near in turn; if that keeps it among them (a crowd), on out the same way until clear.
			double wayX = 0, wayZ = 0;

			for (int tries = 0; tries < 200; tries++) {
				int other = tooNear(near, system, radius);

				if (other < 0) {
					break;
				}

				if (tries >= 8) {
					placeX[system] += wayX * 4;
					placeZ[system] += wayZ * 4;
					continue;
				}

				double dx = placeX[system] - placeX[other], dz = placeZ[system] - placeZ[other];
				double across = Math.hypot(dx, dz);

				if (across < 1e-3) {
					double angle = (system * 0x9E3779B97F4A7C15L >>> 11) * 0x1.0p-53 * 2 * Math.PI;
					dx = Math.cos(angle);
					dz = Math.sin(angle);
					across = 1;
				}

				double apart = radius + radius(other) + APART;
				double dy = placeY[system] - placeY[other];
				double outward = Math.sqrt(Math.max(0, apart * apart - dy * dy)) + 0.5;
				placeX[system] = placeX[other] + dx / across * outward;
				placeZ[system] = placeZ[other] + dz / across * outward;
				wayX = dx / across;
				wayZ = dz / across;
			}

			// Never moved into the black hole's clearing.
			double hx = -home.x / shrink, hz = -home.z / shrink, fromHole = Math.hypot(placeX[system] - hx, placeZ[system] - hz);

			if (fromHole < HOLE_CLEARING) {
				double out = HOLE_CLEARING / Math.max(1e-9, fromHole);
				placeX[system] = hx + (placeX[system] - hx) * out;
				placeZ[system] = hz + (placeZ[system] - hz) * out;
			}

			near.computeIfAbsent(nearCell(placeX[system], placeZ[system]), k -> new it.unimi.dsi.fastutil.ints.IntArrayList()).add(system);
			place.set(placeX[system], placeY[system], placeZ[system]);
			cells.computeIfAbsent(cell(place.x, place.z), k -> new it.unimi.dsi.fastutil.ints.IntArrayList()).add(system);
		}

		cells.forEach((key, systems) -> grid.put((long) key, systems.toIntArray()));
	}

	/** Any gateway placed already, before this one, that it is too near; or -1. */
	private int tooNear(it.unimi.dsi.fastutil.longs.Long2ObjectMap<it.unimi.dsi.fastutil.ints.IntArrayList> near, int system, double radius) {
		int cx = (int) Math.floor(placeX[system] / NEAR_CELL), cz = (int) Math.floor(placeZ[system] / NEAR_CELL);

		for (int x = cx - 1; x <= cx + 1; x++) {
			for (int z = cz - 1; z <= cz + 1; z++) {
				it.unimi.dsi.fastutil.ints.IntArrayList others = near.get(net.minecraft.world.level.ChunkPos.pack(x, z));

				if (others == null) {
					continue;
				}

				for (int i = 0; i < others.size(); i++) {
					int other = others.getInt(i);
					double apart = radius + radius(other) + APART;
					double dx = placeX[system] - placeX[other], dy = placeY[system] - placeY[other], dz = placeZ[system] - placeZ[other];

					if (dx * dx + dy * dy + dz * dz < apart * apart) {
						return other;
					}
				}
			}
		}

		return -1;
	}

	private static long nearCell(double x, double z) {
		return net.minecraft.world.level.ChunkPos.pack((int) Math.floor(x / NEAR_CELL), (int) Math.floor(z / NEAR_CELL));
	}

	private static long cell(double x, double z) {
		return net.minecraft.world.level.ChunkPos.pack((int) Math.floor(x / GRID), (int) Math.floor(z / GRID));
	}

	/** By home system (one for each galaxy, Phase 7f: several are played in at once); forgotten with the world's universes. */
	private static final java.util.Map<Universe, NetherGateways> MADE = java.util.Collections.synchronizedMap(new java.util.WeakHashMap<>());

	public static NetherGateways of(Universe universe) {
		// One map for the whole world, whichever of its systems is asked from.
		Universe home = universe.systemFor(0);

		if (home != null) {
			universe = home;
		}

		NetherGateways gateways = MADE.get(universe);

		if (gateways == null) {
			gateways = new NetherGateways(Interstellar.of(universe), universe.geometry().spaceRadius());
			MADE.put(universe, gateways);
		}

		return gateways;
	}

	public Galaxy galaxy() {
		return map.galaxy();
	}

	/** How many systems have a gateway: those that can be flown to. */
	public int count() {
		return map.galaxy().reachable();
	}

	private volatile Vector3d blackHole;

	/** Where the galaxy's black hole is in the band ({@link BlackHole}). */
	public Vector3dc blackHole() {
		Vector3d place = blackHole;

		if (place == null) {
			place = BlackHole.placeFor(this, map);
			blackHole = place;
		}

		return place;
	}

	/** How many blocks between the stars one block of the band stands for. */
	public double shrink() {
		return shrink;
	}

	/** The system whose gateway is nearest a place in the band, across; -1 if none is within some thousands of blocks. */
	public int nearest(double x, double z) {
		int[] best = {-1};
		double[] nearest = {Double.MAX_VALUE};
		Vector3d at = new Vector3d();

		for (double reach = 256; reach <= 16_384 && best[0] < 0; reach *= 4) {
			near(x, z, reach, system -> {
				place(system, at);
				double d = (at.x - x) * (at.x - x) + (at.z - z) * (at.z - z);

				if (d < nearest[0]) {
					nearest[0] = d;
					best[0] = system;
				}
			});
		}

		return best[0];
	}

	/**
	 * A place between the stars (the galaxy's circle in the world), in the band (the Nether's own space): by the
	 * nearest system, its gateway standing for its star's place, everything round it shrunk by {@link #shrink()}.
	 */
	public Vector3d toBand(Vector3dc betweenStars, Vector3d into) {
		int system = map.nearest(betweenStars.x(), betweenStars.y(), betweenStars.z());

		if (system < 0) {
			system = 0;
		}

		Vector3d star = map.place(system, new Vector3d());
		place(system, into);
		return into.add((betweenStars.x() - star.x) / shrink, (betweenStars.y() - star.y) / shrink, (betweenStars.z() - star.z) / shrink);
	}

	/** The other way: a place in the band, between the stars, by the nearest gateway. */
	public Vector3d fromBand(Vector3dc band, Vector3d into) {
		int system = nearest(band.x(), band.z());

		if (system < 0) {
			system = 0;
		}

		Vector3d gate = place(system, new Vector3d());
		map.place(system, into);
		return into.add((band.x() - gate.x) * shrink, (band.y() - gate.y) * shrink, (band.z() - gate.z) * shrink);
	}

	/** Where a system's gateway is, in the band's map (the Nether's own space). */
	public Vector3d place(int system, Vector3d into) {
		return system < placeX.length ? into.set(placeX[system], placeY[system], placeZ[system]) : placeOf(system, into);
	}

	private Vector3d placeOf(int system, Vector3d into) {
		map.place(system, into);
		double up = Math.max(-1, Math.min(1, (into.y - home.y) / HEIGHTS));
		double x = (into.x - home.x) / shrink, z = (into.z - home.z) / shrink;
		// Round the black hole, at the galaxy's center (Phase 7c.4): what is within twice its clearing is drawn out to
		// between its clearing and that, so that no gateway is within its pull.
		double hx = -home.x / shrink, hz = -home.z / shrink, dx = x - hx, dz = z - hz, d = Math.hypot(dx, dz);

		if (d < 2 * HOLE_CLEARING) {
			double out = d < 1e-9 ? 0 : (HOLE_CLEARING + d / 2) / d;

			if (out == 0) {
				dx = 1;
				out = HOLE_CLEARING;
			}

			x = hx + dx * out;
			z = hz + dz * out;
		}

		return into.set(x, MIDDLE + up * SPREAD, z);
	}

	/** Each system whose gateway is within {@code reach} blocks of a place in the band, across (height not counted). */
	public void near(double x, double z, double reach, IntConsumer each) {
		int x0 = (int) Math.floor((x - reach) / GRID), x1 = (int) Math.floor((x + reach) / GRID);
		int z0 = (int) Math.floor((z - reach) / GRID), z1 = (int) Math.floor((z + reach) / GRID);

		for (int cx = x0; cx <= x1; cx++) {
			for (int cz = z0; cz <= z1; cz++) {
				int[] systems = grid.get(net.minecraft.world.level.ChunkPos.pack(cx, cz));

				if (systems == null) {
					continue;
				}

				for (int system : systems) {
					if (Math.hypot(placeX[system] - x, placeZ[system] - z) <= reach) {
						each.accept(system);
					}
				}
			}
		}
	}

	/** A gateway's radius, from its star's size and brightness. */
	public double radius(int system) {
		Galaxy.StarSystem star = map.galaxy().systems().get(system);
		double size = Math.log10(Math.max(1e-3, star.luminosity())) / 5 + 0.5;
		return SMALLEST + (BIGGEST - SMALLEST) * Math.max(0, Math.min(1, size));
	}

	/** A gateway's color, its star's. */
	public Vector3f color(int system) {
		return StarColor.tint(map.galaxy().systems().get(system).temperature(), map.galaxy().home().temperature());
	}
}
