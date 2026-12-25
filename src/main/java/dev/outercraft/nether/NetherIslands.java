package dev.outercraft.nether;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

import org.joml.Vector3d;
import org.joml.Vector3dc;
import org.jspecify.annotations.Nullable;

import net.minecraft.core.BlockPos;
import net.minecraft.core.Holder;
import net.minecraft.util.RandomSource;
import net.minecraft.world.level.biome.Biome;
import net.minecraft.world.level.biome.Biomes;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.chunk.ChunkAccess;
import net.minecraft.world.level.levelgen.Heightmap;
import net.minecraft.world.level.levelgen.synth.SimplexNoise;

import dev.outercraft.WorldMemory;

/**
 * The floating islands of the Nether's band ({@link NetherLayers}): lumps of Nether rock scattered through
 * it, none nearer its edges than a few blocks. An island's coat is chosen by the Nether biome there: crimson
 * or warped nylium over their wart blocks (on its tops only, as the map has them), soul soil, basalt and
 * blackstone, or bare netherrack with magma. Glowstone shows in pockets, and quartz and gold ore lie
 * inside. There are no fluids (they would flow toward the map's own down, and show it).
 *
 * <p>Each cell of {@link #CELL} blocks a side may hold one island, placed and sized from the world seed and
 * the cell alone, so any chunk is made without looking at others.
 */
public final class NetherIslands {
	/** Each cell of this many blocks a side holds at most one island. */
	static final int CELL = 48;
	/** How likely a cell is to hold an island. */
	private static final double CHANCE = 0.4;
	/** Islands' sizes (their radius before shaping), and how far from the band's edges they keep. */
	private static final int SMALLEST = 4, BIGGEST = 15, CLEAR = 6;
	/** How deep an island's coat is, and below it the sub-coat (nylium over wart, and so on). */
	private static final int COAT = 1, UNDERCOAT = 3;

	private final long seed;
	private final SimplexNoise noise;

	private NetherIslands(long seed) {
		this.seed = seed;
		this.noise = new SimplexNoise(RandomSource.create(seed ^ 0x6e65746865726c4cL));
	}

	/** By seed: one for each galaxy's Nether (Phase 7f), as several may be made at once. */
	private static final Map<Long, NetherIslands> MADE = WorldMemory.ofWorld(new ConcurrentHashMap<>());

	public static NetherIslands of(long seed) {
		return MADE.computeIfAbsent(seed, NetherIslands::new);
	}

	/** One island: its center, radius and stretch along each axis. */
	private record Island(double x, double y, double z, double radius, double sx, double sy, double sz) {
	}

	/** The island of a cell, or null if it has none. */
	private Island island(int cx, int cy, int cz) {
		RandomSource random = RandomSource.create(seed ^ (cx * 341873128712L + cy * 132897987541L + cz * 2654435761L));

		if (random.nextDouble() >= CHANCE) {
			return null;
		}

		double radius = SMALLEST + (BIGGEST - SMALLEST) * Math.pow(random.nextDouble(), 1.6);
		double sx = 0.7 + 0.6 * random.nextDouble(), sy = 0.7 + 0.6 * random.nextDouble(), sz = 0.7 + 0.6 * random.nextDouble();
		double reach = radius * Math.max(sx, Math.max(sy, sz)) * 1.4;
		double x = cx * CELL + reach + random.nextDouble() * Math.max(0, CELL - 2 * reach);
		double y = cy * CELL + reach + random.nextDouble() * Math.max(0, CELL - 2 * reach);
		double z = cz * CELL + reach + random.nextDouble() * Math.max(0, CELL - 2 * reach);

		// Clear of the band's edges, so nothing of an island is ever in another layer's reach.
		if (y - reach < NetherLayers.FLOOR_TOP + CLEAR || y + reach > NetherLayers.ROOF_BOTTOM - CLEAR) {
			return null;
		}

		return new Island(x, y, z, radius, sx, sy, sz);
	}

	/** How solid a place is: above 0 inside an island. */
	private double density(Island island, double x, double y, double z) {
		double dx = (x - island.x) / island.sx, dy = (y - island.y) / island.sy, dz = (z - island.z) / island.sz;
		double d = Math.sqrt(dx * dx + dy * dy + dz * dz) / island.radius;
		return 1 - d + 0.35 * noise.get(x / 9, y / 9, z / 9) + 0.12 * noise.get(x / 3.5, y / 3.5, z / 3.5);
	}

	private static double densityAt(Island[] near, NetherIslands islands, double x, double y, double z) {
		double best = -1;

		for (Island island : near) {
			best = Math.max(best, islands.density(island, x, y, z));
		}

		return best;
	}

	/** Fills a chunk of the band's area with its islands, kept clear round the gateways (if known). */
	public void fill(ChunkAccess chunk, @Nullable NetherGateways gateways) {
		int minX = chunk.getPos().getMinBlockX(), minZ = chunk.getPos().getMinBlockZ();
		List<double[]> clearings = new ArrayList<>();

		if (gateways != null) {
			Vector3dc hole = gateways.blackHole();

			if (Math.abs(hole.x() - (minX + 8)) < BlackHole.CLEARING + 24 && Math.abs(hole.z() - (minZ + 8)) < BlackHole.CLEARING + 24) {
				clearings.add(new double[] {hole.x(), hole.y(), hole.z(), BlackHole.CLEARING});
			}

			Vector3d place = new Vector3d();
			gateways.near(minX + 8, minZ + 8, 12 + NetherGateways.CLEARING + NetherGateways.BIGGEST, system -> {
				gateways.place(system, place);
				clearings.add(new double[] {place.x, place.y, place.z, gateways.radius(system) + NetherGateways.CLEARING});
			});
		}
		List<Island> found = new ArrayList<>();

		for (int cx = Math.floorDiv(minX - CELL, CELL); cx <= Math.floorDiv(minX + 16 + CELL, CELL); cx++) {
			for (int cz = Math.floorDiv(minZ - CELL, CELL); cz <= Math.floorDiv(minZ + 16 + CELL, CELL); cz++) {
				for (int cy = NetherLayers.FLOOR_TOP / CELL; cy <= NetherLayers.ROOF_BOTTOM / CELL; cy++) {
					Island island = island(cx, cy, cz);

					if (island == null) {
						continue;
					}

					double reach = island.radius * Math.max(island.sx, Math.max(island.sy, island.sz)) * 1.4 + UNDERCOAT + 1;

					if (island.x + reach >= minX && island.x - reach < minX + 16 && island.z + reach >= minZ && island.z - reach < minZ + 16) {
						found.add(island);
					}
				}
			}
		}

		if (found.isEmpty()) {
			return;
		}

		Island[] near = found.toArray(new Island[0]);
		Heightmap ocean = chunk.getOrCreateHeightmapUnprimed(Heightmap.Types.OCEAN_FLOOR_WG), world = chunk.getOrCreateHeightmapUnprimed(Heightmap.Types.WORLD_SURFACE_WG);
		BlockPos.MutableBlockPos pos = new BlockPos.MutableBlockPos();

		for (Island island : near) {
			double reach = island.radius * Math.max(island.sx, Math.max(island.sy, island.sz)) * 1.4;
			int y0 = (int) Math.floor(island.y - reach), y1 = (int) Math.ceil(island.y + reach);
			int x0 = Math.max(minX, (int) Math.floor(island.x - reach)), x1 = Math.min(minX + 15, (int) Math.ceil(island.x + reach));
			int z0 = Math.max(minZ, (int) Math.floor(island.z - reach)), z1 = Math.min(minZ + 15, (int) Math.ceil(island.z + reach));

			for (int x = x0; x <= x1; x++) {
				for (int z = z0; z <= z1; z++) {
					for (int y = y0; y <= y1; y++) {
						double cx = x + 0.5, cy = y + 0.5, cz = z + 0.5;

						if (density(island, cx, cy, cz) <= 0 || cleared(clearings, cx, cy, cz)) {
							continue;
						}

						int depth = depth(near, cx, cy, cz);
						// Open above (in the map's up, the way it was made): only there is it grown over with nylium.
						boolean top = depth <= COAT && densityAt(near, this, cx, cy + 1, cz) <= 0;
						BlockState state = material(chunk.getNoiseBiome(x >> 2, y >> 2, z >> 2), depth, top, x, y, z);
						pos.set(x, y, z);
						chunk.setBlockState(pos, state, 0);
						ocean.update(x & 15, y, z & 15, state);
						world.update(x & 15, y, z & 15, state);
					}
				}
			}
		}
	}

	private static boolean cleared(List<double[]> clearings, double x, double y, double z) {
		for (double[] c : clearings) {
			double dx = x - c[0], dy = y - c[1], dz = z - c[2];

			if (dx * dx + dy * dy + dz * dz < c[3] * c[3]) {
				return true;
			}
		}

		return false;
	}

	/** How far in from an island's surface a block is, in any direction (1 for the outermost), up to past the undercoat. */
	private int depth(Island[] near, double x, double y, double z) {
		for (int d = 1; d <= COAT + UNDERCOAT; d++) {
			if (densityAt(near, this, x + d, y, z) <= 0 || densityAt(near, this, x - d, y, z) <= 0 || densityAt(near, this, x, y + d, z) <= 0
					|| densityAt(near, this, x, y - d, z) <= 0 || densityAt(near, this, x, y, z + d) <= 0 || densityAt(near, this, x, y, z - d) <= 0) {
				return d;
			}
		}

		return COAT + UNDERCOAT + 1;
	}

	/**
	 * An island's block, by its biome and how far in from its surface it is. Only blocks alike on every side (2026-12-19):
	 * the band has no up or down, and a block with a top of its own (nylium, blackstone) or a grain along one way
	 * (basalt, bone blocks) gave away which way the floor's up is.
	 */
	private BlockState material(Holder<Biome> biome, int depth, boolean top, int x, int y, int z) {
		double spot = noise.get(x / 5.0 + 1000, y / 5.0, z / 5.0);
		boolean coat = depth <= COAT, under = !coat && depth <= COAT + UNDERCOAT;

		if (!coat && !under) {
			// Inside: netherrack with quartz and gold, and glowstone pockets near the middle of some.
			double ore = noise.get(x / 2.5, y / 2.5 + 500, z / 2.5);
			return ore > 0.86 ? Blocks.NETHER_QUARTZ_ORE.defaultBlockState() : ore < -0.9 ? Blocks.NETHER_GOLD_ORE.defaultBlockState()
					: spot > 0.88 ? Blocks.GLOWSTONE.defaultBlockState() : Blocks.NETHERRACK.defaultBlockState();
		}

		if (coat && spot > 0.93) {
			return Blocks.GLOWSTONE.defaultBlockState();
		}

		// The forests: their warts all over, in patches, round netherrack, shroomlights among them (no nylium, whose top is its own).
		if (biome.is(Biomes.CRIMSON_FOREST) || biome.is(Biomes.WARPED_FOREST)) {
			BlockState wart = biome.is(Biomes.CRIMSON_FOREST) ? Blocks.NETHER_WART_BLOCK.defaultBlockState() : Blocks.WARPED_WART_BLOCK.defaultBlockState();

			if (depth == 1) {
				return spot > 0.9 ? Blocks.SHROOMLIGHT.defaultBlockState() : spot > -0.35 ? wart : Blocks.NETHERRACK.defaultBlockState();
			}

			return depth == 2 && spot > 0.2 ? wart : Blocks.NETHERRACK.defaultBlockState();
		}

		if (biome.is(Biomes.SOUL_SAND_VALLEY)) {
			return coat && spot <= 0 ? Blocks.SOUL_SAND.defaultBlockState() : Blocks.SOUL_SOIL.defaultBlockState();
		}

		// The deltas: smooth basalt, magma in it (no basalt or blackstone, whose ends are their own).
		if (biome.is(Biomes.BASALT_DELTAS)) {
			return coat && spot < -0.75 ? Blocks.MAGMA_BLOCK.defaultBlockState() : Blocks.SMOOTH_BASALT.defaultBlockState();
		}

		return coat && spot < -0.8 ? Blocks.MAGMA_BLOCK.defaultBlockState() : Blocks.NETHERRACK.defaultBlockState();
	}
}
