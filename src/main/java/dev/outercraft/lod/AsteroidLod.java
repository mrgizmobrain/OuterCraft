package dev.outercraft.lod;

import java.util.List;

import org.jspecify.annotations.Nullable;

import dev.outercraft.math.CubeFace;
import dev.outercraft.math.Rot90;
import dev.outercraft.universe.OrbitingPlot;
import dev.outercraft.worldgen.AsteroidField;
import dev.outercraft.worldgen.PlanetUnderground;

/**
 * A simplified model of one of the asteroid belt's clusters, worked out from its description alone:
 * each rock is a small cube-sphere whose corners sit on the rock's own surface
 * ({@link AsteroidField#surface}), the same one its blocks are generated from, colored by what that
 * surface is made of.
 *
 * <p>Laid out the way {@link BodyLod} is, face by face: first every rock's tiles that face the way of
 * the cube's first face, then the second, and so on, so that it can be drawn and lit the way bodies
 * are. Within a face it goes rock by rock, so single rocks can be left out.
 *
 * @param positions x, y, z of every corner of every tile, from the cluster's middle in space's axes (four corners per tile)
 * @param colors one ARGB color per tile
 * @param rocks how many rocks
 * @param tilesPerRock how many tiles each rock has on each of the six faces
 * @param boundingRadius distance from the middle to the farthest corner
 */
public record AsteroidLod(OrbitingPlot plot, float[] positions, int[] colors, int rocks, int tilesPerRock, double boundingRadius) {
	/** Tiles along one side of each face of a rock in the detailed model. */
	public static final int DETAILED = 8;

	/** Tiles along one side of each face of a rock when the whole cluster is only a few pixels across. */
	public static final int COARSE = 2;

	public int tileCount() {
		return colors.length;
	}

	/** How many tiles there are on each of the six faces, all rocks together. */
	public int tilesPerFace() {
		return rocks * tilesPerRock;
	}

	/** @param tilesPerSide tiles along one side of each face of each rock */
	public static AsteroidLod build(OrbitingPlot plot, int tilesPerSide) {
		AsteroidField field = AsteroidField.of(plot);
		List<AsteroidField.Rock> rocks = field.rocks();
		int n = tilesPerSide;
		CubeFace[] faces = CubeFace.values();
		float[] positions = new float[faces.length * rocks.size() * n * n * 4 * 3];
		int[] colors = new int[faces.length * rocks.size() * n * n];
		double[] corners = new double[(n + 1) * (n + 1) * 3];
		double[] direction = new double[3];
		int p = 0, c = 0;
		double farthest = 0;

		for (CubeFace face : faces) {
			Rot90 toBody = face.localToBody();

			for (AsteroidField.Rock rock : rocks) {
				for (int i = 0; i <= n; i++) {
					for (int j = 0; j <= n; j++) {
						direction(toBody, n, i, j, direction);
						double s = field.surface(rock, direction[0], direction[1], direction[2]);
						int at = (i * (n + 1) + j) * 3;
						corners[at] = rock.x() + direction[0] * s;
						corners[at + 1] = rock.y() + direction[1] * s;
						corners[at + 2] = rock.z() + direction[2] * s;
					}
				}

				for (int i = 0; i < n; i++) {
					for (int j = 0; j < n; j++) {
						direction(toBody, n, i + 0.5, j + 0.5, direction);
						colors[c++] = colorOf(field, rock, direction);

						// Counter-clockwise seen from outside, as in BodyLod.
						for (int corner = 0; corner < 4; corner++) {
							int di = corner >> 1, dj = (corner == 1 || corner == 2) ? 1 : 0;
							int at = ((i + di) * (n + 1) + j + dj) * 3;
							positions[p++] = (float) corners[at];
							positions[p++] = (float) corners[at + 1];
							positions[p++] = (float) corners[at + 2];
							farthest = Math.max(farthest, corners[at] * corners[at] + corners[at + 1] * corners[at + 1] + corners[at + 2] * corners[at + 2]);
						}
					}
				}
			}
		}

		return new AsteroidLod(plot, positions, colors, rocks.size(), n * n, Math.sqrt(farthest));
	}

	/**
	 * The direction through a point of a face's grid, as a unit vector. The grid is spaced by angle
	 * rather than evenly across the face, so tiles near the face's corners are no smaller than the rest.
	 */
	static void direction(Rot90 toBody, int n, double i, double j, double[] out) {
		double a = Math.tan(Math.PI / 4 * (2 * i / n - 1)), b = Math.tan(Math.PI / 4 * (2 * j / n - 1));
		double x = toBody.applyX(a, 1, b), y = toBody.applyY(a, 1, b), z = toBody.applyZ(a, 1, b);
		double length = Math.sqrt(x * x + y * y + z * z);
		out[0] = x / length;
		out[1] = y / length;
		out[2] = z / length;
	}

	/** The color of a rock's surface in a direction: what it is made of just inside, a little lighter or darker from tile to tile. */
	private static int colorOf(AsteroidField field, AsteroidField.Rock rock, double[] direction) {
		double s = field.surface(rock, direction[0], direction[1], direction[2]);
		AsteroidField.Material material = null;

		for (double depth = 0.6; material == null && depth < 3; depth += 0.8) {
			material = materialAt(field, rock, direction, s - depth);
		}

		int x = (int) Math.floor(rock.x() + direction[0] * s), y = (int) Math.floor(rock.y() + direction[1] * s), z = (int) Math.floor(rock.z() + direction[2] * s);
		double speckle = 0.94 + 0.12 * PlanetUnderground.unit(PlanetUnderground.hash(rock.seed(), x, y, z));
		return 0xFF000000 | scale(material == null ? colorOf(rock.type()) : colorOf(material), speckle);
	}

	private static AsteroidField.@Nullable Material materialAt(AsteroidField field, AsteroidField.Rock rock, double[] direction, double distance) {
		double px = rock.x() + direction[0] * distance, py = rock.y() + direction[1] * distance, pz = rock.z() + direction[2] * distance;
		int x = (int) Math.floor(px), y = (int) Math.floor(py), z = (int) Math.floor(pz);
		AsteroidField.Material material = field.at(rock, x, y, z, x + 0.5 - rock.x(), y + 0.5 - rock.y(), z + 0.5 - rock.z());
		return material == AsteroidField.Material.HOLLOW ? null : material;
	}

	/** Roughly what each block looks like from a distance. Ores look like the rock round them. */
	static int colorOf(AsteroidField.Material material) {
		return switch (material) {
			case STONE, COAL_ORE, IRON_ORE, COPPER_ORE, GOLD_ORE, REDSTONE_ORE, LAPIS_ORE, DIAMOND_ORE -> 0x7F7F7F;
			case ANDESITE -> 0x88888A;
			case TUFF -> 0x6C6D66;
			case BASALT -> 0x515156;
			case SMOOTH_BASALT -> 0x48484E;
			case DEEPSLATE, DEEPSLATE_COAL_ORE, DEEPSLATE_IRON_ORE, DEEPSLATE_COPPER_ORE, DEEPSLATE_GOLD_ORE, DEEPSLATE_REDSTONE_ORE, DEEPSLATE_LAPIS_ORE,
					DEEPSLATE_DIAMOND_ORE -> 0x505054;
			case PACKED_ICE -> 0x8DB3F5;
			case BLUE_ICE -> 0x74A7FB;
			case CALCITE -> 0xDFE0DB;
			case AMETHYST, BUDDING_AMETHYST -> 0x8661C0;
			case HOLLOW -> 0x000000;
		};
	}

	private static int colorOf(AsteroidField.Type type) {
		return switch (type) {
			case STONY -> 0x7F7F7F;
			case BASALTIC -> 0x515156;
			case ICY -> 0x8DB3F5;
			case METALLIC -> 0x505054;
		};
	}

	private static int scale(int color, double factor) {
		int red = (int) Math.min(255, Math.round(((color >> 16) & 0xFF) * factor));
		int green = (int) Math.min(255, Math.round(((color >> 8) & 0xFF) * factor));
		int blue = (int) Math.min(255, Math.round((color & 0xFF) * factor));
		return red << 16 | green << 8 | blue;
	}
}
