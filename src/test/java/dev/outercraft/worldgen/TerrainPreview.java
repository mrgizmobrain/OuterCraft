package dev.outercraft.worldgen;

import java.awt.image.BufferedImage;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.EnumMap;
import java.util.Map;

import javax.imageio.ImageIO;

import org.joml.Vector3d;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;

import dev.outercraft.math.CubeFace;
import dev.outercraft.universe.BodySpec;
import dev.outercraft.universe.Universe;

/**
 * Not a check: draws whole planets' ground, face by face, to pictures under build/terrain-preview,
 * shaded by height and colored by biome, and prints what they are made of. For tuning landforms by
 * eye. Runs only when the environment variable OUTERCRAFT_PREVIEW is set, to a comma-separated list
 * of world seeds (or "1" for a few).
 */
@EnabledIfEnvironmentVariable(named = "OUTERCRAFT_PREVIEW", matches = ".+")
class TerrainPreview {
	private static final double SCALE = 1.5;

	@Test
	void drawPlanets() throws IOException {
		String wanted = System.getenv("OUTERCRAFT_PREVIEW");
		long[] seeds = wanted.equals("1") ? new long[] {0, 42, 20261121} : Arrays.stream(wanted.split(",")).mapToLong(Long::parseLong).toArray();
		Path out = Path.of("build", "terrain-preview");
		Files.createDirectories(out);

		for (long seed : seeds) {
			Universe universe = Universe.forSeed(seed, SCALE);

			for (BodySpec body : universe.bodies()) {
				if (body.kind() == BodySpec.Kind.PLANET && (body.index() == 0 || seeds.length == 1) || body.kind() == BodySpec.Kind.MOON && (body.index() == 1 || seeds.length == 1)) {
					draw(universe, body, out.resolve("seed" + seed + "-" + body.name() + ".png"));
				}
			}
		}
	}

	private static void draw(Universe universe, BodySpec body, Path file) throws IOException {
		PlanetTerrain terrain = new PlanetTerrain(body);
		PlanetClimate climate = new PlanetClimate(body, PlanetClimate.starDistance(universe, body));
		int r = body.halfWidth(), n = 2 * r;
		BufferedImage image = new BufferedImage(4 * n, 3 * n, BufferedImage.TYPE_INT_RGB), relief = new BufferedImage(4 * n, 3 * n, BufferedImage.TYPE_INT_RGB);
		// Where each face goes in the picture: the four round the middle in a row, the top above, the bottom below.
		int[][] at = {{2, 1}, {0, 1}, {1, 0}, {1, 2}, {1, 1}, {3, 1}};
		Map<PlanetBiome, Integer> biomes = new EnumMap<>(PlanetBiome.class);
		long cells = 0, ocean = 0, belowSea = 0, steep = 0, cliffs = 0, ranges = 0;
		int highest = Integer.MIN_VALUE, lowest = Integer.MAX_VALUE, biggestStep = 0;
		Vector3d s = new Vector3d();

		for (CubeFace face : CubeFace.values()) {
			int[][] h = new int[n][n];

			for (int i = 0; i < n; i++) {
				for (int j = 0; j < n; j++) {
					face.localToBody().apply(s.set(-r + i + 0.5, r, -r + j + 0.5), s);
					h[i][j] = terrain.heightAt(s.x, s.y, s.z);
				}
			}

			for (int i = 0; i < n; i++) {
				for (int j = 0; j < n; j++) {
					face.localToBody().apply(s.set(-r + i + 0.5, r, -r + j + 0.5), s);
					int height = h[i][j];
					PlanetBiome biome = climate.surfaceBiomeAt(s.x, s.y, s.z, height);
					biomes.merge(biome, 1, Integer::sum);
					cells++;
					ocean += terrain.hasSeas() && terrain.inland(s.x, s.y, s.z) < 0 ? 1 : 0;
					belowSea += height < PlanetTerrain.SEA_LEVEL_OFFSET ? 1 : 0;
					highest = Math.max(highest, height);
					lowest = Math.min(lowest, height);
					ranges += height > 1.5 * body.terrainAmplitude() ? 1 : 0;
					int dx = i + 1 < n ? h[i + 1][j] - height : 0, dz = j + 1 < n ? h[i][j + 1] - height : 0;
					biggestStep = Math.max(biggestStep, Math.max(Math.abs(dx), Math.abs(dz)));
					cliffs += Math.max(Math.abs(dx), Math.abs(dz)) >= 3 ? 1 : 0;
					steep += height > 0 && (i % 4 == 0 && j % 4 == 0) && terrain.steepness(s.x, s.y, s.z) >= 1 ? 16 : 0;
					image.setRGB(at[face.ordinal()][0] * n + i, at[face.ordinal()][1] * n + j, shade(terrain.craters() != null ? MoonGround.of(body).colorAt(s.x, s.y, s.z) : color(biome, height, body.terrainAmplitude()), dx, dz));
					relief.setRGB(at[face.ordinal()][0] * n + i, at[face.ordinal()][1] * n + j, shade(heightColor(height, body.terrainAmplitude()), dx, dz));
				}
			}
		}

		ImageIO.write(image, "png", file.toFile());
		ImageIO.write(relief, "png", file.resolveSibling(file.getFileName().toString().replace(".png", "-relief.png")).toFile());
		StringBuilder line = new StringBuilder();
		long all = cells;
		biomes.entrySet().stream().sorted(Map.Entry.<PlanetBiome, Integer>comparingByValue().reversed())
				.forEach(e -> line.append(e.getKey().name().toLowerCase()).append(' ').append(String.format("%.1f%%", 100.0 * e.getValue() / all)).append(", "));
		System.out.printf("%s (half-width %d, hills %d, rise %d, depth %d): ocean %.1f%%, below sea %.1f%%, heights %d to %d, above 1.5 hills %.2f%%, steep %.1f%%, cliffs of 3+ %.2f%%, biggest step %d%n  %s%n  -> %s%n",
				body.name(), r, body.terrainAmplitude(), terrain.maxRise(), terrain.maxDepth(), 100.0 * ocean / cells, 100.0 * belowSea / cells, lowest, highest, 100.0 * ranges / cells,
				100.0 * steep / cells, 100.0 * cliffs / cells, biggestStep, line, file.toAbsolutePath());
	}

	private static int color(PlanetBiome biome, int height, int amplitude) {
		if (height < PlanetTerrain.SEA_LEVEL_OFFSET) {
			double deep = Math.min(1, (PlanetTerrain.SEA_LEVEL_OFFSET - height) / (2.0 * amplitude));
			return mix(0x4A86E8, 0x14306E, deep);
		}

		return biome.color();
	}

	/** By height alone: sea blue, lowland green, then brown, gray and white toward the highest peaks. */
	private static int heightColor(int height, int amplitude) {
		if (height < PlanetTerrain.SEA_LEVEL_OFFSET) {
			return mix(0x4A86E8, 0x14306E, Math.min(1, (PlanetTerrain.SEA_LEVEL_OFFSET - height) / (2.0 * amplitude)));
		}

		double t = height / (double) amplitude;
		return t < 0.6 ? mix(0x5DA845, 0xA8B060, t / 0.6) : t < 1.4 ? mix(0xA8B060, 0x8A6A48, (t - 0.6) / 0.8) : t < 2.2 ? mix(0x8A6A48, 0x9A9A9A, (t - 1.4) / 0.8)
				: mix(0x9A9A9A, 0xFFFFFF, Math.min(1, (t - 2.2) / 0.8));
	}

	/** Lit from the north-west, so slopes show. */
	private static int shade(int color, int dx, int dz) {
		double light = Math.max(0.45, Math.min(1.4, 1 - 0.12 * (dx + dz)));
		int red = (int) Math.min(255, ((color >> 16) & 0xFF) * light), green = (int) Math.min(255, ((color >> 8) & 0xFF) * light), blue = (int) Math.min(255, (color & 0xFF) * light);
		return red << 16 | green << 8 | blue;
	}

	private static int mix(int a, int b, double t) {
		int red = (int) Math.round(((a >> 16) & 0xFF) * (1 - t) + ((b >> 16) & 0xFF) * t);
		int green = (int) Math.round(((a >> 8) & 0xFF) * (1 - t) + ((b >> 8) & 0xFF) * t);
		int blue = (int) Math.round((a & 0xFF) * (1 - t) + (b & 0xFF) * t);
		return red << 16 | green << 8 | blue;
	}
}
