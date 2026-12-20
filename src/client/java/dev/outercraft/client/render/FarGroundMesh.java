package dev.outercraft.client.render;

import java.util.Arrays;

import org.joml.Vector3d;
import org.jspecify.annotations.Nullable;

import net.minecraft.core.Direction;
import net.minecraft.util.ARGB;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.state.BlockState;

import dev.outercraft.lod.GroundPatch;
import dev.outercraft.math.FaceTransform;

/**
 * A patch of far ground ({@link GroundPatch}) made ready to draw textured: each quad shows its block's
 * texture from the block atlas (so resource packs show in it too), tiled once a column's width (so a
 * texture covers about as much of the screen at every distance), its color divided by the texture's
 * average (so it looks, on average, just as the flat-colored patch did: biome tints and shading kept).
 * A quad with no texture of its own shows a plain white one ({@link BlockTones#plainSprite}), in its color.
 *
 * <p>Its quads are sorted by the chunk of the face's map their column is in ({@link #groupChunk}), so that
 * those over chunks the game draws can be left out with no shader's help (a shader pack's own program
 * draws it, see {@link DistantBodies}).
 *
 * <p>Plain arrays, made on the far ground's worker threads.
 *
 * @param positions x, y, z of each corner, in the body's own coordinates
 * @param colors each corner's color
 * @param uvs u, v of each corner in the block atlas
 * @param light each corner's light: its sky light, 0 to 15, plus 16 times the light given off there (see GroundPatch)
 * @param blocks each quad's block ({@link net.minecraft.world.level.block.Block#getId}; -1 for none), for a shader pack, which tells blocks apart
 * @param groupChunk for each group of quads, its chunk in the face's map (x, then z)
 * @param groupFirst for each group, its first quad (and one more entry: the number of quads)
 * @param groupHeights for each group, how low and how high its quads reach in the face's map
 */
record FarGroundMesh(float[] positions, int[] colors, float[] uvs, int[] light, int[] blocks, int[] groupChunk, int[] groupFirst, float[] groupHeights) {
	/** Which of a patch's quads: its solid ground, its blocks with holes (leaves), drawn cut out, or its water. */
	enum Kind {
		SOLID, CUT_OUT, WATER
	}

	/** A quad is cut into at most this many tiles along a side; past it, its texture is stretched. */
	private static final int MOST_TILES = 8;

	int quads() {
		return colors.length / 4;
	}

	int groups() {
		return groupFirst.length - 1;
	}

	/** The chunks (in the face's map) the patch covers: x0, z0, x1, z1, inclusive. */
	static int[] chunkBounds(GroundPatch patch, int extent, int originX, int originZ) {
		int size = GroundPatch.size(patch.level()), x0 = -extent + patch.i() * size + originX, z0 = -extent + patch.j() * size + originZ;
		return new int[] {Math.floorDiv(x0, 16), Math.floorDiv(z0, 16), Math.floorDiv(x0 + size - 1, 16), Math.floorDiv(z0 + size - 1, 16)};
	}

	/**
	 * The ground's quads of a patch (solid, or with holes), or its water's, textured.
	 *
	 * @param extent the face's patch grid starts this far from its middle ({@link GroundPatch#extent})
	 * @param map the face's map (its chunks are counted from its middle; textures run along its axes, as on its real blocks)
	 */
	static @Nullable FarGroundMesh of(GroundPatch patch, Kind kind, BlockTones tones, int extent, FaceTransform map) {
		int originX = map.originX(), originZ = map.originZ();
		boolean water = kind == Kind.WATER;
		float[] positions = water ? patch.waterPositions() : patch.positions();
		int[] colors = water ? patch.waterColors() : patch.colors(), light = water ? patch.waterLight() : patch.light();
		int[] sprites = water ? patch.waterSprites() : patch.sprites(), cells = water ? patch.waterCells() : patch.cells();
		int count = colors.length / 4;

		if (count == 0) {
			return null;
		}

		int c = 1 << patch.level(), size = GroundPatch.size(patch.level());
		int x0 = -extent + patch.i() * size + originX, z0 = -extent + patch.j() * size + originZ;
		int plain = tones.plainSprite();

		// The quads of this kind, in order of their column's chunk.
		long[] order = new long[count];
		int kept = 0;

		for (int q = 0; q < count; q++) {
			if (!water && tones.cutOut(sprites[q] >= 0 ? sprites[q] : plain) != (kind == Kind.CUT_OUT)) {
				continue;
			}

			int a = cells[q] / GroundPatch.CELLS, b = cells[q] % GroundPatch.CELLS;
			long cx = Math.floorDiv(x0 + a * c, 16), cz = Math.floorDiv(z0 + b * c, 16);
			order[kept++] = ((cx + (1 << 20)) << 42) | ((cz + (1 << 20)) << 21) | q;
		}

		if (kept == 0) {
			return null;
		}

		order = Arrays.copyOf(order, kept);
		Arrays.sort(order);

		Out out = new Out(count * 2);
		int[] groupChunk = new int[16], groupFirst = new int[9];
		float[] groupHeights = new float[16];
		int groups = 0;
		long lastChunk = Long.MIN_VALUE;

		for (long entry : order) {
			int q = (int) (entry & ((1 << 21) - 1));
			long chunk = entry >>> 21;

			if (chunk != lastChunk) {
				if (groups * 2 + 2 > groupChunk.length) {
					groupChunk = Arrays.copyOf(groupChunk, groupChunk.length * 2);
					groupFirst = Arrays.copyOf(groupFirst, groupFirst.length * 2);
					groupHeights = Arrays.copyOf(groupHeights, groupHeights.length * 2);
				}

				groupHeights[groups * 2] = Float.MAX_VALUE;
				groupHeights[groups * 2 + 1] = -Float.MAX_VALUE;

				groupChunk[groups * 2] = (int) ((chunk >>> 21) - (1 << 20));
				groupChunk[groups * 2 + 1] = (int) ((chunk & ((1 << 21) - 1)) - (1 << 20));
				groupFirst[groups] = out.quads;
				groups++;
				lastChunk = chunk;
			}

			tile(out, positions, q, colors[q * 4], light[q * 4], tones, sprites[q] >= 0 ? sprites[q] : plain, map, c);
			groupHeights[groups * 2 - 2] = Math.min(groupHeights[groups * 2 - 2], out.low);
			groupHeights[groups * 2 - 1] = Math.max(groupHeights[groups * 2 - 1], out.high);
		}

		groupFirst = Arrays.copyOf(groupFirst, groups + 1);
		groupFirst[groups] = out.quads;
		return new FarGroundMesh(Arrays.copyOf(out.positions, out.quads * 12), Arrays.copyOf(out.colors, out.quads * 4), Arrays.copyOf(out.uvs, out.quads * 8),
				Arrays.copyOf(out.light, out.quads * 4), Arrays.copyOf(out.blocks, out.quads), Arrays.copyOf(groupChunk, groups * 2), groupFirst, Arrays.copyOf(groupHeights, groups * 2));
	}

	/** A color divided by a texture's average, so that the two multiplied give it back (as near as a color's channels allow). */
	static int divided(int color, int average) {
		return ARGB.color(channel(ARGB.alpha(color), Math.max(1, ARGB.alpha(average))), channel(ARGB.red(color), ARGB.red(average)),
				channel(ARGB.green(color), ARGB.green(average)), channel(ARGB.blue(color), ARGB.blue(average)));
	}

	private static int channel(int value, int average) {
		return average <= 0 ? value : Math.min(255, Math.round(value * 255f / average));
	}

	/**
	 * Cuts quad {@code q} into tiles about a column's width square, each showing the whole texture as the
	 * block's own face shows it: run along the face's map's axes as the block's model runs it (a top's u along
	 * the map's x and v along its z, turned as the model turns it; on a side, its top at the upper end), so
	 * the far ground's textures line up with the real blocks' beside it on every face.
	 */
	private static void tile(Out out, float[] positions, int q, int shaded, int sky, BlockTones tones, int number, FaceTransform map, int c) {
		int p = q * 12;
		float ox = positions[p], oy = positions[p + 1], oz = positions[p + 2];
		float ux = positions[p + 3] - ox, uy = positions[p + 4] - oy, uz = positions[p + 5] - oz;
		float vx = positions[p + 9] - ox, vy = positions[p + 10] - oy, vz = positions[p + 11] - oz;
		double lu = Math.sqrt(ux * ux + uy * uy + uz * uz), lv = Math.sqrt(vx * vx + vy * vy + vz * vz);
		int nu = Math.clamp((int) Math.ceil(lu / c - 0.01), 1, MOST_TILES), nv = Math.clamp((int) Math.ceil(lv / c - 0.01), 1, MOST_TILES);
		// Which way the quad faces in the map, for how its block's face looks that way.
		Vector3d alongU = map.directionToPlot(new Vector3d(ux, uy, uz), new Vector3d()), alongV = map.directionToPlot(new Vector3d(vx, vy, vz), new Vector3d());
		Vector3d normal = alongU.cross(alongV, new Vector3d());
		Direction facing = Direction.getApproximateNearest(normal.x, normal.y, normal.z);
		BlockTones.Look look = tones.look(number, facing);
		int color = divided(shaded, look.average());
		BlockState block = tones.blockOf(number);
		int blockId = block == null ? -1 : Block.getId(block);
		Vector3d corner = new Vector3d();
		double[] a = new double[4], b = new double[4];
		out.low = Float.MAX_VALUE;
		out.high = -Float.MAX_VALUE;

		for (int s = 0; s < nu; s++) {
			for (int t = 0; t < nv; t++) {
				out.ensure();
				double fewestA = Double.MAX_VALUE, mostA = -Double.MAX_VALUE, fewestB = Double.MAX_VALUE, mostB = -Double.MAX_VALUE;

				for (int k = 0; k < 4; k++) {
					// Corners in the quad's own order: (0, 0), (1, 0), (1, 1), (0, 1) along u and v.
					int du = k == 1 || k == 2 ? 1 : 0, dv = k >= 2 ? 1 : 0;
					float fu = (s + du) / (float) nu, fv = (t + dv) / (float) nv;
					int at = out.quads * 4 + k;
					float x = ox + ux * fu + vx * fv, y = oy + uy * fu + vy * fv, z = oz + uz * fu + vz * fv;
					out.positions[at * 3] = x;
					out.positions[at * 3 + 1] = y;
					out.positions[at * 3 + 2] = z;
					out.colors[at] = color;
					out.light[at] = sky;
					map.bodyToPlot(corner.set(x, y, z), corner);
				out.low = Math.min(out.low, (float) corner.y);
				out.high = Math.max(out.high, (float) corner.y);
					a[k] = facing.getAxis() == Direction.Axis.X ? corner.z : corner.x;
					b[k] = facing.getAxis().isVertical() ? corner.z : corner.y;
					fewestA = Math.min(fewestA, a[k]);
					mostA = Math.max(mostA, a[k]);
					fewestB = Math.min(fewestB, b[k]);
					mostB = Math.max(mostB, b[k]);
				}

				// Each corner's place on the tile along the face's axes, 0 to 1: the tile stands for one block's face.
				for (int k = 0; k < 4; k++) {
					int at = out.quads * 4 + k;
					float fa = mostA - fewestA < 1e-6 ? 0 : (float) ((a[k] - fewestA) / (mostA - fewestA));
					float fb = mostB - fewestB < 1e-6 ? 0 : (float) ((b[k] - fewestB) / (mostB - fewestB));
					out.uvs[at * 2] = look.u(fa, fb);
					out.uvs[at * 2 + 1] = look.v(fa, fb);
				}

				out.blocks[out.quads] = blockId;

				out.quads++;
			}
		}
	}

	private static final class Out {
		float[] positions, uvs;
		int[] colors, light, blocks;
		int quads;
		/** How low and high in the map the last quad tiled reaches. */
		float low, high;

		Out(int capacity) {
			positions = new float[capacity * 12];
			uvs = new float[capacity * 8];
			colors = new int[capacity * 4];
			light = new int[capacity * 4];
			blocks = new int[capacity];
		}

		void ensure() {
			if (quads == colors.length / 4) {
				int more = Math.max(16, quads * 2);
				positions = Arrays.copyOf(positions, more * 12);
				uvs = Arrays.copyOf(uvs, more * 8);
				colors = Arrays.copyOf(colors, more * 4);
				light = Arrays.copyOf(light, more * 4);
				blocks = Arrays.copyOf(blocks, more);
			}
		}
	}
}
