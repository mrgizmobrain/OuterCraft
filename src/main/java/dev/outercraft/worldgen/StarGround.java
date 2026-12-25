package dev.outercraft.worldgen;

import java.util.EnumSet;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

import org.jspecify.annotations.Nullable;

import net.minecraft.core.BlockPos;
import net.minecraft.util.RandomSource;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.chunk.ChunkAccess;
import net.minecraft.world.level.levelgen.Heightmap;
import net.minecraft.world.level.levelgen.synth.SimplexNoise;

import dev.outercraft.WorldMemory;
import dev.outercraft.math.CubeFace;
import dev.outercraft.math.FaceTransform;
import dev.outercraft.math.Rot90;
import dev.outercraft.universe.BodySpec;
import dev.outercraft.universe.PlotLayout;

/**
 * A star's ground (Phase 7d): on each of its six faces, a sea of lava, with outcrops of netherrack
 * standing out of it here and there, rooted under the sea. Only a thin shell: the face's map holds
 * {@link #SHELL} blocks above the sea and {@link #DEPTH} below it, and past {@link #DIVE} down, swimming or
 * digging, comes out of the star's gateway in the Nether ({@code NetherService}).
 */
public final class StarGround {
	/** How far above the sea a star's face map reaches; beyond, the star's space. */
	public static final int SHELL = 96;
	/** How deep the lava is where nothing stands out of it; past {@link #DIVE} down, the Nether. */
	public static final int DEPTH = 12, DIVE = 8;
	/** The top block of the lava: at the height of a planet's sea's top block (see {@code PlanetTerrain#SEA_LEVEL_OFFSET}). */
	public static final int SEA = PlotLayout.SURFACE_Y - 2;
	/** How high the tallest outcrops stand over the sea. */
	public static final int RISE = 12;
	/** The share of the sea that is outcrops, about (where the noise is above this). */
	private static final double OUTCROP = 0.45;

	/** Its blocks, apart: the rest is used where the game's blocks are not set up (handing off, in unit tests). */
	private static final class States {
		static final BlockState LAVA = Blocks.LAVA.defaultBlockState(), NETHERRACK = Blocks.NETHERRACK.defaultBlockState(),
				MAGMA = Blocks.MAGMA_BLOCK.defaultBlockState(), BLACKSTONE = Blocks.BLACKSTONE.defaultBlockState();
	}

	private StarGround() {
	}

	/** Whether a star's ground fits its plots (only the biggest stars of the biggest worlds' do not). */
	public static boolean fits(BodySpec star) {
		return star.halfWidth() + SHELL + 32 <= star.geometry().plotSize() / 2;
	}

	/** The height of an outcrop's top over the sea at a place on a face (face-local, from its middle), or 0 for none. */
	public static int outcrop(BodySpec star, CubeFace face, double lx, double lz) {
		Rot90 toBody = face.localToBody();
		int r = star.halfWidth();
		return outcropAt(star, toBody.applyX(lx, r, lz), toBody.applyY(lx, r, lz), toBody.applyZ(lx, r, lz));
	}

	/**
	 * The height of an outcrop's top over the sea at a point of the star's cube (its own axes, from its center), or 0
	 * for none: worked out where the point is on the cube, so outcrops run on across its edges.
	 */
	public static int outcropAt(BodySpec star, double bx, double by, double bz) {
		SimplexNoise noise = noise(star.seed());
		double n = noise.get(bx / 28, by / 28, bz / 28) * 0.8 + noise.get(bx / 9 + 100, by / 9, bz / 9) * 0.2;

		if (n < OUTCROP) {
			return 0;
		}

		return 1 + (int) Math.round((n - OUTCROP) / (1 - OUTCROP) * RISE * 1.6);
	}

	private static final Map<Long, SimplexNoise> NOISES = WorldMemory.ofWorld(new ConcurrentHashMap<>());

	private static SimplexNoise noise(long seed) {
		return NOISES.computeIfAbsent(seed, s -> new SimplexNoise(RandomSource.create(s)));
	}

	/** Fills a chunk of one of a star's faces. */
	public static void fill(ChunkAccess chunk, BodySpec star, CubeFace face) {
		FaceTransform transform = star.faceTransform(face);
		int r = star.halfWidth();
		int x0 = chunk.getPos().getMinBlockX(), z0 = chunk.getPos().getMinBlockZ();
		int bottom = SEA - DEPTH;
		BlockPos.MutableBlockPos pos = new BlockPos.MutableBlockPos();

		for (int i = 0; i < 16; i++) {
			for (int j = 0; j < 16; j++) {
				int x = x0 + i, z = z0 + j;
				double lx = x + 0.5 - transform.originX(), lz = z + 0.5 - transform.originZ();

				// Only the face's own square: past its edges are its neighbors'.
				if (Math.abs(lx) > r || Math.abs(lz) > r) {
					continue;
				}

				int top = SEA + outcrop(star, face, lx, lz);

				// Only the cells this face's wedge holds, as on a planet: near an edge, the rest are its neighbor's, and
				// the sea runs on round the edge onto it.
				for (int y = bottom - 1; y <= top; y++) {
					if (!transform.holdsPlotCell(x, y, z)) {
						continue;
					}

					pos.set(x, y, z);
					chunk.setBlockState(pos, y < bottom ? States.MAGMA : top > SEA ? rock(star, x, y, z) : States.LAVA, 0);
				}
			}
		}

		Heightmap.primeHeightmaps(chunk, EnumSet.of(Heightmap.Types.OCEAN_FLOOR_WG, Heightmap.Types.WORLD_SURFACE_WG));
	}

	private static BlockState rock(BodySpec star, int x, int y, int z) {
		long h = (x * 3129871L) ^ (z * 116129781L) ^ (y * 0x5DEECE66DL) ^ star.seed();
		h = h * h * 42317861L + h * 11L;
		int roll = (int) ((h >>> 16) & 63);
		return roll < 3 ? States.MAGMA : roll < 5 ? States.BLACKSTONE : States.NETHERRACK;
	}

	/**
	 * Where to stand on a star's face near a place (face-local), on the nearest outcrop's top: a block
	 * position in the face's plot, or null if there is none within reach.
	 */
	public static @Nullable BlockPos standingNear(BodySpec star, CubeFace face, int lx, int lz, int reach) {
		FaceTransform transform = star.faceTransform(face);
		int r = star.halfWidth() - 2;

		for (int ring = 0; ring <= reach; ring++) {
			for (int dx = -ring; dx <= ring; dx++) {
				for (int dz = -ring; dz <= ring; dz++) {
					if (Math.max(Math.abs(dx), Math.abs(dz)) != ring) {
						continue;
					}

					int x = lx + dx, z = lz + dz;

					if (Math.abs(x) > r || Math.abs(z) > r) {
						continue;
					}

					int rise = outcrop(star, face, x + 0.5, z + 0.5);

					// Wide enough to stand on: the four round it stand out too.
					if (rise >= 2 && outcrop(star, face, x + 1.5, z + 0.5) >= 1 && outcrop(star, face, x - 0.5, z + 0.5) >= 1
							&& outcrop(star, face, x + 0.5, z + 1.5) >= 1 && outcrop(star, face, x + 0.5, z - 0.5) >= 1) {
						return new BlockPos(transform.originX() + x, SEA + rise + 1, transform.originZ() + z);
					}
				}
			}
		}

		return null;
	}
}
