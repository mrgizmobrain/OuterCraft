package dev.outercraft.worldgen;

import java.awt.image.BufferedImage;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.EnumMap;
import java.util.Map;

import javax.imageio.ImageIO;

import org.joml.Vector3d;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;

import net.minecraft.SharedConstants;
import net.minecraft.server.Bootstrap;

import dev.outercraft.math.CubeFace;
import dev.outercraft.universe.BodySpec;
import dev.outercraft.universe.SystemGenerator;
import dev.outercraft.universe.Universe;

/**
 * Not a check: draws a new world's Cradle, whose ground is the game's own recipe in 3D (Phase 8b), to pictures under
 * build/ground-preview: its top face by face, shaded and colored by biome, and slices down through it showing its
 * overhangs; and prints what it is made of and how long it took. For tuning by eye. Runs only when the environment
 * variable OUTERCRAFT_PREVIEW3D is set, to a comma-separated list of world seeds (or "1" for a few).
 */
@EnabledIfEnvironmentVariable(named = "OUTERCRAFT_PREVIEW3D", matches = ".+")
class GroundPreview {
	private static final double SCALE = 1.5;

	@BeforeAll
	static void bootstrap() {
		SharedConstants.tryDetectVersion();
		Bootstrap.bootStrap();
	}

	@Test
	void drawCradles() throws IOException {
		String wanted = System.getenv("OUTERCRAFT_PREVIEW3D");
		long[] seeds = wanted.equals("1") ? new long[] {0, 42, 20261121} : Arrays.stream(wanted.split(",")).mapToLong(Long::parseLong).toArray();
		Path out = Path.of("build", "ground-preview");
		Files.createDirectories(out);

		for (long seed : seeds) {
			Universe universe = Universe.forSeed(seed, SCALE, 1, SystemGenerator.RULES_TRAITS);
			Universe.within(universe, () -> {
				try {
					draw(universe, universe.bodies().get(SystemGenerator.HOME), out, "seed" + seed);
				} catch (IOException e) {
					throw new UncheckedIOException(e);
				}

				return null;
			});
		}
	}

	private static void draw(Universe universe, BodySpec body, Path out, String name) throws IOException {
		long start = System.nanoTime();
		PlanetTerrain terrain = PlanetTerrain.of(body);
		PlanetClimate climate = PlanetClimate.of(universe, body);
		long made = System.nanoTime();

		if (terrain.density() == null) {
			throw new IllegalStateException("Cradle has no terrain recipe by the rules of Phase 8");
		}

		int r = body.halfWidth(), n = 2 * r;
		BufferedImage image = new BufferedImage(4 * n, 3 * n, BufferedImage.TYPE_INT_RGB);
		int[][] at = {{2, 1}, {0, 1}, {1, 0}, {1, 2}, {1, 1}, {3, 1}};
		Map<PlanetBiome, Integer> biomes = new EnumMap<>(PlanetBiome.class);
		long cells = 0, belowSea = 0, overhung = 0, floating = 0, cliffs = 0;
		int highest = Integer.MIN_VALUE, lowest = Integer.MAX_VALUE, mostRuns = 0, biggestStep = 0, offFromHeight = 0;
		String stepAt = "", offAt = "";
		long heightNanos = 0, groundNanos = 0, biomeNanos = 0;
		Vector3d s = new Vector3d();

		for (CubeFace face : CubeFace.values()) {
			int[][] h = new int[n][n];
			long t0 = System.nanoTime();

			for (int i = 0; i < n; i++) {
				for (int j = 0; j < n; j++) {
					face.localToBody().apply(s.set(-r + i + 0.5, r, -r + j + 0.5), s);
					terrain.heightAt(s.x, s.y, s.z);
				}
			}

			long t1 = System.nanoTime();

			for (int i = 0; i < n; i++) {
				for (int j = 0; j < n; j++) {
					h[i][j] = terrain.groundOffset(face, -r + i, -r + j);
				}
			}

			long t2 = System.nanoTime();
			heightNanos += t1 - t0;
			groundNanos += t2 - t1;

			for (int i = 0; i < n; i++) {
				for (int j = 0; j < n; j++) {
					int height = h[i][j], lx = -r + i, lz = -r + j;
					int[] runs = terrain.column(face, lx, lz);
					long b0 = System.nanoTime();
					PlanetBiome biome = climate.surfaceBiome(face, lx, lz, height);
					biomeNanos += System.nanoTime() - b0;
					biomes.merge(biome, 1, Integer::sum);
					cells++;
					belowSea += height < PlanetTerrain.SEA_LEVEL_OFFSET ? 1 : 0;
					highest = Math.max(highest, height);
					lowest = Math.min(lowest, height);
					mostRuns = Math.max(mostRuns, runs.length / 2);
					overhung += runs.length > 2 && runs[runs.length - 2] < r + height - 1 ? 1 : 0;
					floating += runs[0] > r + height - 1 ? 1 : 0;
					face.localToBody().apply(s.set(lx + 0.5, r, lz + 0.5), s);
					int off = Math.abs(terrain.heightAt(s.x, s.y, s.z) - height);

					if (off > offFromHeight) {
						offFromHeight = off;
						offAt = face + " " + lx + "," + lz + " ground " + height + " 2D " + terrain.heightAt(s.x, s.y, s.z) + " runs " + Arrays.toString(runs);
					}

					int dx = i + 1 < n ? h[i + 1][j] - height : 0, dz = j + 1 < n ? h[i][j + 1] - height : 0;

					if (Math.max(Math.abs(dx), Math.abs(dz)) > biggestStep) {
						biggestStep = Math.max(Math.abs(dx), Math.abs(dz));
						stepAt = face + " " + lx + "," + lz + " ground " + height + " next " + (height + dx) + "/" + (height + dz) + " runs " + Arrays.toString(runs);
					}
					cliffs += Math.max(Math.abs(dx), Math.abs(dz)) >= 3 ? 1 : 0;
					image.setRGB(at[face.ordinal()][0] * n + i, at[face.ordinal()][1] * n + j, shade(color(biome, height, body.terrainAmplitude()), dx, dz));
				}
			}
		}

		Path file = out.resolve(name + "-" + body.name() + ".png");
		ImageIO.write(image, "png", file.toFile());

		// Slices down through the top face, and one through an edge onto the next face.
		for (int k = 0; k < 3; k++) {
			int lz = (k - 1) * r / 2;
			slice(terrain, body, CubeFace.POS_Y, lz, out.resolve(name + "-slice" + k + ".png"));
		}

		StringBuilder line = new StringBuilder();
		long all = cells;
		biomes.entrySet().stream().sorted(Map.Entry.<PlanetBiome, Integer>comparingByValue().reversed()).limit(16)
				.forEach(e -> line.append(e.getKey().name().toLowerCase()).append(' ').append(String.format("%.1f%%", 100.0 * e.getValue() / all)).append(", "));
		System.out.printf("%s %s (half-width %d, hills %d, rise %d, depth %d): made in %d ms; whole surface's heights %d ms, ground %d ms (%.1f us a column), biomes %d ms%n"
				+ "  below sea %.1f%%, ground %d to %d, overhung columns %.2f%%, ledges or floating rock over the ground %.2f%%, most runs %d, cliffs of 3+ %.2f%%, biggest step %d, most off the 2D height %d%n  step at %s%n  off at %s%n  %s%n  -> %s%n",
				name, body.name(), r, body.terrainAmplitude(), terrain.maxRise(), terrain.maxDepth(), (made - start) / 1_000_000, heightNanos / 1_000_000, groundNanos / 1_000_000,
				groundNanos / 1000.0 / cells, biomeNanos / 1_000_000, 100.0 * belowSea / cells, lowest, highest, 100.0 * overhung / cells, 100.0 * floating / cells, mostRuns,
				100.0 * cliffs / cells, biggestStep, offFromHeight, stepAt, offAt, line, file.toAbsolutePath());
	}

	/** A slice down through a face at one local z: every cell's material, two pixels a cell. */
	private static void slice(PlanetTerrain terrain, BodySpec body, CubeFace face, int lz, Path file) throws IOException {
		int r = body.halfWidth(), from = r - terrain.maxDepth() - 4, to = r + terrain.maxRise() + 4, width = 2 * (r + 24);
		BufferedImage image = new BufferedImage(2 * width, 2 * (to - from), BufferedImage.TYPE_INT_RGB);

		for (int i = 0; i < width; i++) {
			int lx = -r - 24 + i;
			int[] runs = terrain.column(face, lx, lz);
			int ground = terrain.groundOffset(face, lx, lz);

			for (int ly = from; ly < to; ly++) {
				boolean held = ly >= PlanetTerrain.lowestHeld(lx, lz);
				PlanetTerrain.Material material = terrain.materialAt(runs, lx, ly, lz, ground == PlanetTerrain.NO_GROUND ? 0 : ground);
				int color = switch (material) {
					case AIR -> 0xBFD9F2;
					case WATER -> 0x3F76E4;
					case TOP -> 0x5DA845;
					case FILLER -> 0x8A6A48;
					case SHORE -> 0xDCCF9E;
					case ROCK -> 0x7F7F7F;
					case CORE -> 0x222222;
				};

				if (!held) {
					color = mix(color, 0x000000, 0.45);
				}

				int y = 2 * (to - 1 - ly);
				image.setRGB(2 * i, y, color);
				image.setRGB(2 * i + 1, y, color);
				image.setRGB(2 * i, y + 1, color);
				image.setRGB(2 * i + 1, y + 1, color);
			}
		}

		ImageIO.write(image, "png", file.toFile());
	}

	private static int color(PlanetBiome biome, int height, int amplitude) {
		if (height < PlanetTerrain.SEA_LEVEL_OFFSET) {
			double deep = Math.min(1, (PlanetTerrain.SEA_LEVEL_OFFSET - height) / (1.0 * amplitude));
			return mix(0x4A86E8, 0x14306E, deep);
		}

		return biome.color();
	}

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
