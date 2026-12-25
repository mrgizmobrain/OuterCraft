package dev.outercraft.client.render;

import java.util.Arrays;

import org.jspecify.annotations.Nullable;

import net.minecraft.core.Direction;
import net.minecraft.util.ARGB;
import net.minecraft.world.phys.Vec3;

import dev.outercraft.lod.GroundPatch;
import dev.outercraft.lod.GroundPatch.Quads;
import dev.outercraft.math.FaceTransform;
import dev.outercraft.math.Rot90;

/**
 * A patch of far ground ({@link GroundPatch}) made ready to draw textured: each quad shows its block's
 * texture from the block atlas (so resource packs show in it too), tiled once a column's width (so a
 * texture covers about as much of the screen at every distance), its color divided by the texture's
 * average (so it looks, on average, just as the flat-colored patch did: biome tints and shading kept).
 * A quad with no texture of its own shows a plain white one ({@link BlockTones#plainSprite}), in its color.
 *
 * <p>Its quads are sorted by the chunk of the face's map their column is in ({@link #groupChunk}), and in each by the section
 * (16 blocks up) they begin in, so that those the game draws the real blocks of can be left out with no shader's help (a shader pack's
 * own program draws it, see {@link DistantBodies}). By chunk alone, until 2026-12-25: what a chunk near its face's edge has deep down, its
 * columns' undersides, is out of the game's reach with a short view, and all of the chunk was drawn twice for it, an outpost's
 * stairs and fences buried in the full blocks they are from afar.
 *
 * <p>Plain arrays, made on the far ground's worker threads: its corners as OuterCraft's own drawing takes them, so that the
 * render thread has only to pass them on (until 2026-12-23 it packed them itself).
 *
 * @param vertices each quad's four corners, {@link #VERTEX} numbers each, laid out as {@link FarGroundRenderer#PACKED} has them in
 *     memory: x (low half) and y in the body's own coordinates, z and the light (its sky light, 0 to 15, plus 16 times
 *     the light given off there, see GroundPatch), the color (red lowest), the place in the block atlas (u low, v high)
 * @param blocks each quad's block ({@link net.minecraft.world.level.block.Block#getId}; -1 for none), for a shader pack, which tells blocks apart
 * @param groupChunk for each group of quads, its chunk in the face's map (x, then z)
 * @param groupFirst for each group, its first quad (and one more entry: the number of quads)
 * @param groupHeights for each group, how low and how high the blocks its quads are the surfaces of reach in the face's map
 * @param box the box its quads fill, in the body's own coordinates (min x, y, z, max x, y, z)
 */
record FarGroundMesh(int[] vertices, int[] blocks, int[] groupChunk, int[] groupFirst, float[] groupHeights, float[] box) {
	/** Numbers a corner in {@link #vertices}. */
	static final int VERTEX = 4;

	/** Which of a patch's quads: its solid ground, its blocks with holes (leaves), drawn cut out, its water, its seas' undersides (see {@link GroundPatch#UNDERSIDE}), or the plants on it. */
	enum Kind {
		SOLID, CUT_OUT, WATER, UNDERSIDE, PLANT;

		static final Kind[] ALL = values();

		/**
		 * How many times each of its quads is in graphics memory. A shader pack lights a thing by which way it faces, and a plant's plane
		 * faces whoever looks at it: it is there for it once from each side, as the game has it. (There once and
		 * seen from behind toward the sun, Complementary burns it out white.)
		 */
		int sides(boolean pack) {
			return pack && this == PLANT ? 2 : 1;
		}
	}

	/** A quad is cut into at most this many tiles along a side; past it, its texture is stretched. */
	private static final int MOST_TILES = 8;

	/** The way a quad faces, as the game names it, in its face's map (whose axes are the face's own). */
	private static final Direction[] FACING = {Direction.UP, Direction.DOWN, Direction.EAST, Direction.WEST, Direction.SOUTH, Direction.NORTH};

	int quads() {
		return blocks.length;
	}

	int groups() {
		return groupFirst.length - 1;
	}

	/** One of a corner's x, y and z (0 to 2) in the body's own coordinates, by its place in {@link #vertices}. */
	float place(int vertex, int axis) {
		int number = vertices[vertex * VERTEX + axis / 2];
		return (short) (axis == 1 ? number >> 16 : number) / (float) FarGroundRenderer.PACKED_STEPS;
	}

	/** Which chunks (of the face's map) to keep. */
	interface OfChunks {
		boolean test(int chunkX, int chunkZ);
	}

	/** The quads over some chunks, as runs of them: the first, and how many, in turn. */
	int[] runs(OfChunks kept) {
		int[] runs = new int[8];
		int count = 0, from = -1;

		for (int g = 0; g <= groups(); g++) {
			if (g < groups() && kept.test(groupChunk[g * 2], groupChunk[g * 2 + 1])) {
				from = from < 0 ? groupFirst[g] : from;
			} else if (from >= 0 && groupFirst[g] == from) {
				from = -1;
			} else if (from >= 0) {
				if (count == runs.length) {
					runs = Arrays.copyOf(runs, count * 2);
				}

				runs[count++] = from;
				runs[count++] = groupFirst[g] - from;
				from = -1;
			}
		}

		return Arrays.copyOf(runs, count);
	}

	/** The chunks (in the face's map) the patch covers: x0, z0, x1, z1, inclusive. */
	static int[] chunkBounds(GroundPatch patch, int extent, int originX, int originZ) {
		int size = GroundPatch.size(patch.level()), x0 = -extent + patch.i() * size + originX, z0 = -extent + patch.j() * size + originZ;
		return new int[] {Math.floorDiv(x0, 16), Math.floorDiv(z0, 16), Math.floorDiv(x0 + size - 1, 16), Math.floorDiv(z0 + size - 1, 16)};
	}

	/**
	 * A patch's quads, textured: a mesh for each {@link Kind} (null for none of it).
	 *
	 * @param chunks the chunks it covers ({@link #chunkBounds})
	 * @param extent the face's patch grid starts this far from its middle ({@link GroundPatch#extent})
	 * @param map the face's map (its chunks are counted from its middle; textures run along its axes, as on its real blocks)
	 */
	static @Nullable FarGroundMesh[] of(GroundPatch patch, BlockTones tones, int[] chunks, int extent, FaceTransform map) {
		@Nullable FarGroundMesh[] meshes = new FarGroundMesh[Kind.ALL.length];
		Bench bench = BENCH.get();
		int c = 1 << patch.level(), size = GroundPatch.size(patch.level()), plain = tones.plainSprite();
		int x0 = -extent + patch.i() * size + map.originX(), z0 = -extent + patch.j() * size + map.originZ();
		int across = chunks[3] - chunks[1] + 1, count = (chunks[2] - chunks[0] + 1) * across;

		for (Quads quads : new Quads[] {patch.ground(), patch.water(), patch.plants()}) {
			if (quads.count() == 0) {
				continue;
			}

			// The quads of each kind, in order of their column's chunk: how many are in each, then where each goes.
			int[] starts = new int[Kind.ALL.length * count + 1], places = bench.places(quads.count()), order = bench.order(quads.count());

			for (int q = 0; q < quads.count(); q++) {
				int sprite = quads.sprites()[q], a = quads.cells()[q] / GroundPatch.CELLS, b = quads.cells()[q] % GroundPatch.CELLS;
				Kind kind = quads == patch.water() ? Kind.WATER : quads == patch.plants() ? Kind.PLANT : sprite == GroundPatch.UNDERSIDE ? Kind.UNDERSIDE : tones.cutOut(sprite >= 0 ? sprite : plain) ? Kind.CUT_OUT : Kind.SOLID;
				places[q] = kind.ordinal() * count + (Math.floorDiv(x0 + a * c, 16) - chunks[0]) * across + Math.floorDiv(z0 + b * c, 16) - chunks[1];
				starts[places[q] + 1]++;
			}

			for (int n = 1; n < starts.length; n++) {
				starts[n] += starts[n - 1];
			}

			int[] next = Arrays.copyOf(starts, starts.length);

			for (int q = 0; q < quads.count(); q++) {
				order[next[places[q]]++] = q;
			}

			for (Kind kind : Kind.ALL) {
				int first = kind.ordinal() * count;

				if (starts[first] < starts[first + count]) {
					meshes[kind.ordinal()] = tiled(bench, quads, order, starts, first, chunks, across, tones, map, c);
				}
			}
		}

		return meshes;
	}

	/** One kind's quads, cut into tiles, chunk by chunk: those of chunk {@code n} of the patch's from {@code starts[first + n]} in {@code order}; null if nothing of them is to be drawn. */
	private static @Nullable FarGroundMesh tiled(Bench out, Quads quads, int[] order, int[] starts, int first, int[] chunks, int across, BlockTones tones, FaceTransform map, int c) {
		int count = (chunks[2] - chunks[0] + 1) * across, groups = 0;

		for (int n = 0; n < count; n++) {
			groups += starts[first + n] < starts[first + n + 1] ? 1 : 0;
		}

		// (As many as there are chunks with any, and more as their quads turn out to be in several sections.)
		int[] groupChunk = new int[groups * 2], groupFirst = new int[groups + 1];
		float[] groupHeights = new float[groups * 2], places = quads.places();
		float x0 = Float.MAX_VALUE, y0 = Float.MAX_VALUE, z0 = Float.MAX_VALUE, x1 = -Float.MAX_VALUE, y1 = -Float.MAX_VALUE, z1 = -Float.MAX_VALUE;
		int plain = tones.plainSprite(), g = 0;
		Rot90 toBody = map.face().localToBody();
		out.begin(toBody);

		for (int n = 0; n < count; n++) {
			if (starts[first + n] == starts[first + n + 1]) {
				continue;
			}

			int from = starts[first + n], to = starts[first + n + 1], highest = bySection(quads, order, from, to, map.originY(), out.sections(to - from));

			for (int at = from, section = 0; at < to; at++) {
				int q = order[at], sprite = quads.sprites()[q], way = quads.ways()[q], p = q * Quads.PLACE;
				float x = places[p], y = places[p + 1], z = places[p + 2], along = places[p + 3], second = places[p + 4];
				int its = sprite == GroundPatch.WALL ? highest : section(way, y, map.originY());

				if (at == from || its != section) {
					if (g == groupFirst.length - 1) {
						groupChunk = Arrays.copyOf(groupChunk, g * 4);
						groupFirst = Arrays.copyOf(groupFirst, g * 2 + 1);
						groupHeights = Arrays.copyOf(groupHeights, g * 4);
					}

					section = its;
					groupChunk[g * 2] = chunks[0] + n / across;
					groupChunk[g * 2 + 1] = chunks[1] + n % across;
					groupHeights[g * 2] = Float.MAX_VALUE;
					groupHeights[g * 2 + 1] = -Float.MAX_VALUE;
					groupFirst[g++] = out.quads;
				}

				if (way == GroundPatch.PLANT) {
					out.plant(x, y, z, quads.colors()[q], quads.light()[q], tones.plant(sprite), map, c == 1);
				} else {
					out.tile(x, y, z, along, second, way, quads.colors()[q], quads.light()[q], tones, sprite >= 0 ? sprite : plain, sprite >= 0 ? MOST_TILES : 1, c);
				}

				float top = way < GroundPatch.EAST ? y : y + second;

				if (sprite != GroundPatch.WALL) {
					groupHeights[g * 2 - 2] = Math.min(groupHeights[g * 2 - 2], y - (way == GroundPatch.UP ? BEHIND : 0) + map.originY());
					groupHeights[g * 2 - 1] = Math.max(groupHeights[g * 2 - 1], top - (way == GroundPatch.DOWN ? 0 : BEHIND) + map.originY());
					y1 = Math.max(y1, top);
				}

				y0 = Math.min(y0, y);
				x0 = Math.min(x0, x);
				z0 = Math.min(z0, z);
				x1 = Math.max(x1, way == GroundPatch.EAST || way == GroundPatch.WEST ? x : x + along);
				z1 = Math.max(z1, way < GroundPatch.EAST ? z + second : way < GroundPatch.SOUTH || way == GroundPatch.PLANT ? z + along : z);
			}
		}

		groupFirst[g] = out.quads;
		return out.quads == 0 ? null : new FarGroundMesh(Arrays.copyOf(out.vertices, out.quads * 4 * VERTEX), Arrays.copyOf(out.blocks, out.quads), Arrays.copyOf(groupChunk, g * 2),
				Arrays.copyOf(groupFirst, g + 1), Arrays.copyOf(groupHeights, g * 2), box(toBody, x0, y0, z0, x1, y1, z1));
	}

	/** How far behind a surface the block it is the surface of is taken to be: a top at a section's border is that of a block in the one below. */
	private static final float BEHIND = 0.05f;

	/** The section of the face's map (counted from its height 0) with the lowest block a quad is the surface of. */
	private static int section(int way, float y, int originY) {
		return Math.floorDiv((int) Math.floor(y - (way == GroundPatch.UP ? BEHIND : 0)) + originY, 16);
	}

	/**
	 * Sorts one chunk's quads ({@code order}, from {@code from} to {@code to}) by their section, the lowest first. Walls in the ground,
	 * which are for where the chunk is not drawn at all, go with the highest, which is returned.
	 *
	 * @param room for as many numbers as there are quads
	 */
	private static int bySection(Quads quads, int[] order, int from, int to, int originY, int[] room) {
		int lowest = Integer.MAX_VALUE, highest = Integer.MIN_VALUE;

		for (int at = from; at < to; at++) {
			int q = order[at];

			if (quads.sprites()[q] != GroundPatch.WALL) {
				int section = section(quads.ways()[q], quads.places()[q * Quads.PLACE + 1], originY);
				lowest = Math.min(lowest, section);
				highest = Math.max(highest, section);
			}
		}

		if (lowest >= highest) {
			return highest;
		}

		System.arraycopy(order, from, room, 0, to - from);

		for (int section = lowest, next = from; section <= highest; section++) {
			for (int k = 0; k < to - from; k++) {
				int q = room[k];

				if ((quads.sprites()[q] == GroundPatch.WALL ? highest : section(quads.ways()[q], quads.places()[q * Quads.PLACE + 1], originY)) == section) {
					order[next++] = q;
				}
			}
		}

		return highest;
	}

	/** A box of a face's own coordinates in the body's. */
	private static float[] box(Rot90 toBody, float x0, float y0, float z0, float x1, float y1, float z1) {
		float ax = (float) toBody.applyX(x0, y0, z0), ay = (float) toBody.applyY(x0, y0, z0), az = (float) toBody.applyZ(x0, y0, z0);
		float bx = (float) toBody.applyX(x1, y1, z1), by = (float) toBody.applyY(x1, y1, z1), bz = (float) toBody.applyZ(x1, y1, z1);
		return new float[] {Math.min(ax, bx), Math.min(ay, by), Math.min(az, bz), Math.max(ax, bx), Math.max(ay, by), Math.max(az, bz)};
	}

	/** A color divided by a texture's average, so that the two multiplied give it back (as near as a color's channels allow). */
	static int divided(int color, int average) {
		return ARGB.color(channel(ARGB.alpha(color), Math.max(1, ARGB.alpha(average))), channel(ARGB.red(color), ARGB.red(average)),
				channel(ARGB.green(color), ARGB.green(average)), channel(ARGB.blue(color), ARGB.blue(average)));
	}

	private static int channel(int value, int average) {
		return average <= 0 ? value : Math.min(255, Math.round(value * 255f / average));
	}

	private static final ThreadLocal<Bench> BENCH = ThreadLocal.withInitial(Bench::new);

	/** What a thread makes its meshes with, used again for the next. */
	private static final class Bench {
		private int[] places = {}, order = {}, sections = {};
		int[] vertices = new int[4096 * 4 * VERTEX], blocks = new int[4096];
		int quads;
		/** Where each of the face's own axes goes in the body's. */
		private final int[] turned = new int[9];
		private final int[] uv = new int[4], along = new int[MOST_TILES + 1], up = new int[MOST_TILES + 1];

		int[] places(int count) {
			return places = places.length < count ? new int[count * 2] : places;
		}

		int[] order(int count) {
			return order = order.length < count ? new int[count * 2] : order;
		}

		int[] sections(int count) {
			return sections = sections.length < count ? new int[count * 2] : sections;
		}

		void begin(Rot90 toBody) {
			quads = 0;

			for (int axis = 0; axis < 3; axis++) {
				double x = axis == 0 ? 1 : 0, y = axis == 1 ? 1 : 0, z = axis == 2 ? 1 : 0;
				turned[axis] = (int) toBody.applyX(x, y, z);
				turned[3 + axis] = (int) toBody.applyY(x, y, z);
				turned[6 + axis] = (int) toBody.applyZ(x, y, z);
			}
		}

		/**
		 * Cuts a quad (from a corner, reaching so far along its two axes, see {@link Quads}) into tiles about a column's width square,
		 * each showing the whole texture as the block's own face shows it: run along the face's map's axes as the block's model
		 * runs it (a top's u along the map's x and v along its z, turned as the model turns it; on a side, its top at the
		 * upper end), so the far ground's textures line up with the real blocks' beside it on every face.
		 */
		void tile(float x, float y, float z, float first, float second, int way, int shaded, int light, BlockTones tones, int number, int most, int c) {
			BlockTones.Look look = tones.look(number, FACING[way]);
			int color = redLowest(divided(shaded, look.average())), block = tones.markOf(number);
			int na = Math.clamp((int) Math.ceil(first / c - 0.01), 1, most), nb = Math.clamp((int) Math.ceil(second / c - 0.01), 1, most);
			room(na * nb);

			// Each corner's place on the tile along the map's axes: the tile stands for one block's face.
			for (int k = 0; k < 4; k++) {
				int a = Quads.alongFirst(way, k), b = Quads.alongSecond(way, k);
				uv[k] = inAtlas(look.u(a, b), look.v(a, b));
			}

			// Which of the face's axes the quad's two are, and where its tiles' edges are along them.
			int axisA = way == GroundPatch.EAST || way == GroundPatch.WEST ? 2 : 0, axisB = way < GroundPatch.EAST ? 2 : 1;
			float fromA = axisA == 0 ? x : z, fromB = axisB == 1 ? y : z;

			for (int s = 0; s <= na; s++) {
				along[s] = steps(fromA + first * s / na);
			}

			for (int t = 0; t <= nb; t++) {
				up[t] = steps(fromB + second * t / nb);
			}

			int px = steps(x), py = steps(y), pz = steps(z);

			for (int s = 0; s < na; s++) {
				for (int t = 0; t < nb; t++) {
					for (int k = 0; k < 4; k++) {
						int a = along[s + Quads.alongFirst(way, k)], b = up[t + Quads.alongSecond(way, k)];
						int lx = axisA == 0 ? a : px, ly = axisB == 1 ? b : py, lz = axisA == 2 ? a : axisB == 2 ? b : pz;
						corner(k, lx, ly, lz, light, color, uv[k]);
					}

					blocks[quads++] = block;
				}
			}
		}

		/** A plant in the block from (x, y, z) on: its planes as its model has them, moved about in its block as the game moves it there; what lies flat on the ground only near enough to be seen ({@code flats}). */
		void plant(float x, float y, float z, int tint, int light, BlockTones.Plant plant, FaceTransform map, boolean flats) {
			Vec3 offset = plant.offset(map.originX() + (int) x, map.originZ() + (int) z);
			float dx = offset == null ? 0 : (float) offset.x, dy = offset == null ? 0 : (float) offset.y, dz = offset == null ? 0 : (float) offset.z;
			int tinted = redLowest(0xFF000000 | tint), ground = steps(y);
			room(plant.planes.length);

			for (BlockTones.Plane plane : plant.planes) {
				float[] at = plane.places();
				boolean flat = at[1] == at[4] && at[1] == at[7];

				if (flat && !flats) {
					continue;
				}

				for (int k = 0; k < 4; k++) {
					// (What lies flat on the ground, over it by as little as a place can tell.)
					int up = flat ? ground + Math.max(1, Math.round(at[1] * FarGroundRenderer.PACKED_STEPS)) : steps(y + at[3 * k + 1] + dy);
					corner(k, steps(x + at[3 * k] + dx), up, steps(z + at[3 * k + 2] + dz), light, plane.tinted() ? tinted : -1, plane.uv()[k]);
				}

				blocks[quads++] = plant.mark;
			}
		}

		/** Makes room for some more quads. */
		private void room(int more) {
			while (blocks.length < quads + more) {
				blocks = Arrays.copyOf(blocks, blocks.length * 2);
				vertices = Arrays.copyOf(vertices, vertices.length * 2);
			}
		}

		/** One corner of the quad being made, in steps along the face's own axes. */
		private void corner(int k, int lx, int ly, int lz, int light, int color, int uv) {
			int v = (quads * 4 + k) * VERTEX;
			int bx = turned[0] * lx + turned[1] * ly + turned[2] * lz, by = turned[3] * lx + turned[4] * ly + turned[5] * lz,
					bz = turned[6] * lx + turned[7] * ly + turned[8] * lz;
			vertices[v] = bx & 0xFFFF | by << 16;
			vertices[v + 1] = bz & 0xFFFF | (light & 0xFF) << 16;
			vertices[v + 2] = color;
			vertices[v + 3] = uv;
		}

		/** A place in the body as a 16-bit number of {@link FarGroundRenderer#PACKED_STEPS} a block, to the nearest. */
		private static int steps(float place) {
			int steps = Math.round(place * FarGroundRenderer.PACKED_STEPS);

			if (Math.abs(steps) > Short.MAX_VALUE) {
				FarGroundRenderer.packedOutOfReach.incrementAndGet();
				steps = Math.clamp(steps, -Short.MAX_VALUE, Short.MAX_VALUE);
			}

			return steps;
		}

	}

	/** A place in the atlas (u and v, 0 to 1) as a vertex has it: two 16-bit fractions, u low. */
	static int inAtlas(float u, float v) {
		return Math.round(Math.clamp(u, 0, 1) * 65535) | Math.round(Math.clamp(v, 0, 1) * 65535) << 16;
	}

	/** A color (ARGB) as a vertex has it, its red lowest. */
	private static int redLowest(int color) {
		return color & 0xFF00FF00 | color >> 16 & 0xFF | (color & 0xFF) << 16;
	}
}
