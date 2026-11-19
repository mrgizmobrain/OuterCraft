package dev.outercraft.lod;

import dev.outercraft.math.CubeFace;
import dev.outercraft.math.Rot90;
import dev.outercraft.universe.BodySpec;
import dev.outercraft.universe.Universe;
import dev.outercraft.worldgen.PlanetBiome;
import dev.outercraft.worldgen.PlanetClimate;
import dev.outercraft.worldgen.PlanetTerrain;

/**
 * A simplified model of a whole body, worked out from its description alone (no chunks needed): each
 * face is a grid of flat-coloured tiles following the height of the terrain. This is what a planet
 * looks like from far away. It knows nothing of what players have built or dug.
 *
 * <p>Plain arrays only, so it can be built off the render thread.
 *
 * @param positions x, y, z of every corner of every tile, in the body's own coordinates (four corners per tile)
 * @param colours one ARGB colour per tile
 * @param boundingRadius distance from the centre to the farthest corner
 */
public record BodyLod(BodySpec body, float[] positions, int[] colours, double boundingRadius) {
	/** Most tiles along one side of a face for the detailed model; bigger bodies get bigger tiles rather than more of them. */
	public static final int DETAILED = 128;

	/** Tiles along one side of a face for the model used when a body is only a few pixels across. */
	public static final int COARSE = 16;

	/** What the star looks like: plain glowing light. */
	private static final int STARLIGHT = 0xFFF4D6;

	// Roughly what these look like from above. Land takes its biome's colour.
	private static final int SAND = 0xDBCFA3, RED_SAND = 0xBE6630, GRAVEL = 0x8A8580, ICE = 0xB8CCE6, SHALLOW_WATER = 0x4071D8, DEEP_WATER = 0x2A4BA6;

	public int tileCount() {
		return colours.length;
	}

	public int tilesPerFace() {
		return colours.length / CubeFace.values().length;
	}

	public static BodyLod build(BodySpec body) {
		return build(body, DETAILED);
	}

	/** @param maxTilesPerSide at most this many tiles along one side of each face */
	public static BodyLod build(BodySpec body, int maxTilesPerSide) {
		PlanetTerrain terrain = PlanetTerrain.of(body);
		PlanetClimate climate = body.isStar() ? null : PlanetClimate.of(Universe.layout(), body);
		int r = body.halfWidth();
		int tile = Math.max(1, (int) Math.ceil(2.0 * r / maxTilesPerSide));

		// Whole tiles only, so that faces meet exactly at the edges.
		while ((2 * r) % tile != 0) {
			tile++;
		}

		int n = 2 * r / tile;
		CubeFace[] faces = CubeFace.values();
		float[] positions = new float[faces.length * n * n * 4 * 3];
		int[] colours = new int[faces.length * n * n];
		int[] heights = new int[(n + 1) * (n + 1)];
		int p = 0, c = 0;
		double farthest = 0;

		for (CubeFace face : faces) {
			Rot90 toBody = face.localToBody();

			// Height above the centre at every grid corner. Lakes are drawn at their water level.
			for (int i = 0; i <= n; i++) {
				for (int j = 0; j <= n; j++) {
					int offset = terrain.groundOffset(face, -r + i * tile, -r + j * tile);
					heights[i * (n + 1) + j] = r + (offset == PlanetTerrain.NO_GROUND ? 0 : Math.max(offset, PlanetTerrain.SEA_LEVEL_OFFSET));
				}
			}

			for (int i = 0; i < n; i++) {
				for (int j = 0; j < n; j++) {
					int x0 = -r + i * tile, z0 = -r + j * tile;
					int cx = x0 + tile / 2, cz = z0 + tile / 2;
					colours[c++] = climate == null ? 0xFF000000 | STARLIGHT : colourOf(body, climate, face, cx, cz, terrain.groundOffset(face, cx, cz));

					// Counter-clockwise seen from outside the body.
					for (int corner = 0; corner < 4; corner++) {
						int di = corner >> 1, dj = (corner == 1 || corner == 2) ? 1 : 0;
						double lx = x0 + di * tile, ly = heights[(i + di) * (n + 1) + j + dj], lz = z0 + dj * tile;
						positions[p++] = (float) toBody.applyX(lx, ly, lz);
						positions[p++] = (float) toBody.applyY(lx, ly, lz);
						positions[p++] = (float) toBody.applyZ(lx, ly, lz);
						farthest = Math.max(farthest, lx * lx + ly * ly + lz * lz);
					}
				}
			}
		}

		return new BodyLod(body, positions, colours, Math.sqrt(farthest));
	}

	private static int colourOf(BodySpec body, PlanetClimate climate, CubeFace face, int lx, int lz, int groundOffset) {
		double amplitude = Math.max(1, body.terrainAmplitude());

		if (groundOffset == PlanetTerrain.NO_GROUND) {
			return 0xFF000000 | SAND;
		}

		PlanetBiome biome = climate.surfaceBiome(face, lx, lz, groundOffset);

		if (groundOffset < PlanetTerrain.SEA_LEVEL_OFFSET) {
			if (biome == PlanetBiome.BARREN || biome == PlanetBiome.FROZEN_OCEAN) {
				return 0xFF000000 | ICE;
			}

			return 0xFF000000 | mix(SHALLOW_WATER, DEEP_WATER, Math.min(1, (PlanetTerrain.SEA_LEVEL_OFFSET - groundOffset) / (amplitude * 0.5)));
		}

		if (groundOffset == PlanetTerrain.SEA_LEVEL_OFFSET) {
			// The waterline: a beach of whatever the shore is made of.
			return 0xFF000000 | switch (biome.surface()) {
				case RED_SAND -> RED_SAND;
				case GRAVEL, STONE -> GRAVEL;
				default -> SAND;
			};
		}

		// Higher ground a little lighter, so hills read as hills from above.
		return 0xFF000000 | scale(biome.colour(), 0.92 + 0.16 * Math.min(1, groundOffset / amplitude));
	}

	private static int mix(int a, int b, double t) {
		int red = (int) Math.round(((a >> 16) & 0xFF) * (1 - t) + ((b >> 16) & 0xFF) * t);
		int green = (int) Math.round(((a >> 8) & 0xFF) * (1 - t) + ((b >> 8) & 0xFF) * t);
		int blue = (int) Math.round((a & 0xFF) * (1 - t) + (b & 0xFF) * t);
		return red << 16 | green << 8 | blue;
	}

	private static int scale(int colour, double factor) {
		int red = (int) Math.min(255, Math.round(((colour >> 16) & 0xFF) * factor));
		int green = (int) Math.min(255, Math.round(((colour >> 8) & 0xFF) * factor));
		int blue = (int) Math.min(255, Math.round((colour & 0xFF) * factor));
		return red << 16 | green << 8 | blue;
	}
}
