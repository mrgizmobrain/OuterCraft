package dev.outercraft.worldgen;

import java.awt.Color;
import java.awt.Font;
import java.awt.Graphics2D;
import java.awt.RenderingHints;
import java.awt.image.BufferedImage;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.EnumMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.TreeMap;
import java.util.stream.IntStream;

import javax.imageio.ImageIO;

import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;

import net.minecraft.SharedConstants;
import net.minecraft.server.Bootstrap;

import dev.outercraft.galaxy.Galaxy;
import dev.outercraft.lod.BodyLod;
import dev.outercraft.text.English;
import dev.outercraft.universe.BodySpec;
import dev.outercraft.universe.PlanetDescription;
import dev.outercraft.universe.PlanetTraits;
import dev.outercraft.universe.PlanetType;
import dev.outercraft.universe.SystemGenerator;
import dev.outercraft.universe.Universe;

/**
 * Not a check: draws many of a galaxy's worlds on one sheet, build/worlds-preview/sheet.png: each as a cube seen from a
 * corner, its colors as from afar and its slopes shaded, with a cut through the middle of its near face (heights twice
 * as high) and what it is in words. For tuning what the generators make by eye: worlds should not all look alike.
 *
 * <p>Runs only when the environment variable OUTERCRAFT_PREVIEWWORLDS is set, to
 * {@code seed,rules,first system,systems,planets|moons|all[,wanted text]}: the text, if any, must be in what
 * {@link PlanetDescription#lines} says of a world (as "ocean" or "mesas"). "1" stands for {@code 1,<current>,0,8,planets}.
 */
@EnabledIfEnvironmentVariable(named = "OUTERCRAFT_PREVIEWWORLDS", matches = ".+")
class WorldsPreview {
	private static final double SCALE = 1.5;
	private static final int ACROSS = 6, TILE = 250, CUT = 46, WORDS = 46, MOST = 48;

	@BeforeAll
	static void bootstrap() {
		SharedConstants.tryDetectVersion();
		Bootstrap.bootStrap();
		English.load();
	}

	private record World(Universe universe, BodySpec body) {
	}

	@Test
	void drawWorlds() throws IOException {
		String wanted = System.getenv("OUTERCRAFT_PREVIEWWORLDS");
		String[] how = (wanted.equals("1") ? "1," + SystemGenerator.RULES_CURRENT + ",0,8,planets" : wanted).split(",");
		long seed = Long.parseLong(how[0]);
		int first = Integer.parseInt(how[2]), count = Integer.parseInt(how[3]);
		String text = how.length > 5 ? how[5] : "";
		Universe home = Universe.forSeed(seed, SCALE, 1, Integer.parseInt(how[1]));
		List<World> worlds = Universe.within(home, () -> {
			List<World> found = new ArrayList<>();

			for (int s = first; s < first + count && found.size() < MOST; s++) {
				Universe system = Universe.system(s);

				if (system == null) {
					break;
				}

				for (BodySpec body : system.bodies()) {
					PlanetTraits world = system.traits(body);

					if (world == null || body.kind() == BodySpec.Kind.STAR || body.kind() == BodySpec.Kind.MOON && how[4].equals("planets")
							|| body.kind() == BodySpec.Kind.PLANET && how[4].equals("moons") || !String.join("\n", PlanetDescription.lines(world)).contains(text)) {
						continue;
					}

					if (found.size() < MOST) {
						found.add(new World(system, body));
					}
				}
			}

			return found;
		});

		int down = (worlds.size() + ACROSS - 1) / ACROSS, high = TILE + CUT + WORDS;
		BufferedImage sheet = new BufferedImage(ACROSS * TILE, Math.max(1, down) * high, BufferedImage.TYPE_INT_RGB);
		List<BufferedImage> tiles = IntStream.range(0, worlds.size()).parallel().mapToObj(i -> {
			World w = worlds.get(i);
			return Universe.within(w.universe(), () -> tile(w));
		}).toList();
		Graphics2D g = sheet.createGraphics();

		for (int i = 0; i < tiles.size(); i++) {
			g.drawImage(tiles.get(i), i % ACROSS * TILE, i / ACROSS * high, null);
		}

		g.dispose();
		Path out = Path.of("build", "worlds-preview");
		Files.createDirectories(out);
		ImageIO.write(sheet, "png", out.resolve("sheet.png").toFile());
		System.out.printf("%d worlds -> %s%n", worlds.size(), out.resolve("sheet.png").toAbsolutePath());
	}

	/** What a galaxy's systems hold: how many worlds of each kind round each kind of star, how warm, how big. */
	@Test
	void countWorlds() {
		String wanted = System.getenv("OUTERCRAFT_PREVIEWWORLDS");
		String[] how = (wanted.equals("1") ? "1," + SystemGenerator.RULES_CURRENT + ",0,8,planets" : wanted).split(",");
		Universe home = Universe.forSeed(Long.parseLong(how[0]), SCALE, 1, Integer.parseInt(how[1]));
		Universe.within(home, () -> {
			Map<String, Tally> tallies = new TreeMap<>();
			Tally all = new Tally();
			int systems = Math.min(400, Galaxy.of(home).systems().size());

			for (int s = 1; s < systems; s++) {
				Universe system = Universe.system(s);

				if (system == null) {
					continue;
				}

				Tally tally = tallies.computeIfAbsent(system.starSystem().kind().name().toLowerCase(Locale.ROOT), k -> new Tally());
				tally.add(system);
				all.add(system);
			}

			tallies.forEach((kind, tally) -> System.out.println("~ " + kind + ": " + tally));
			System.out.println("~ all: " + all);
			return null;
		});
	}

	/** Worlds counted. */
	private static final class Tally {
		int systems, belts, planets, moons, locked;
		double luminosity;
		final Map<PlanetType, Integer> kinds = new EnumMap<>(PlanetType.class);
		final List<Double> warmths = new ArrayList<>();
		final Map<Integer, Integer> sizes = new TreeMap<>(), perSystem = new TreeMap<>();

		void add(Universe system) {
			systems++;
			belts += system.belts().size();
			luminosity += system.starSystem().luminosity();
			int here = 0;

			for (BodySpec body : system.bodies()) {
				PlanetTraits world = system.traits(body);

				if (world == null) {
					continue;
				}

				kinds.merge(world.type(), 1, Integer::sum);

				if (body.kind() == BodySpec.Kind.MOON) {
					moons++;
				} else {
					planets++;
					here++;
					warmths.add(world.warmth());
					sizes.merge((int) Math.round(body.halfWidth() / SCALE), 1, Integer::sum);
					locked += world.has(PlanetTraits.Feature.LOCKED) ? 1 : 0;
				}
			}

			perSystem.merge(here, 1, Integer::sum);
		}

		@Override
		public String toString() {
			warmths.sort(null);
			StringBuilder told = new StringBuilder(String.format(Locale.ROOT, "%d systems (light %.3f), %.1f planets and %.1f moons each, %.2f belts, %.0f%% locked;", systems, luminosity / systems,
					(double) planets / systems, (double) moons / systems, (double) belts / systems, 100.0 * locked / Math.max(1, planets)));
			told.append(" warmth");

			for (double q : new double[] {0.05, 0.25, 0.5, 0.75, 0.95}) {
				told.append(String.format(Locale.ROOT, " %.2f", warmths.isEmpty() ? 0 : warmths.get((int) (q * (warmths.size() - 1)))));
			}

			told.append("; ");
			kinds.forEach((kind, n) -> told.append(String.format(Locale.ROOT, "%s %.0f%%, ", kind.name().toLowerCase(Locale.ROOT), 100.0 * n / (kind.isMoon() ? moons : planets))));
			return told + "sizes " + sizes + ", planets a system " + perSystem;
		}
	}

	private static BufferedImage tile(World w) {
		BodySpec body = w.body();
		PlanetTerrain terrain = PlanetTerrain.of(body);
		PlanetClimate climate = PlanetClimate.of(w.universe(), body);
		BufferedImage image = new BufferedImage(TILE, TILE + CUT + WORDS, BufferedImage.TYPE_INT_RGB);
		int r = body.halfWidth();
		// Seen from a corner, a little from above; planets to scale with each other, moons larger.
		double[] ahead = {-1, -0.85, -1.25};
		normalize(ahead);
		double[] right = {-ahead[2], 0, ahead[0]};
		normalize(right);
		double[] up = {right[1] * ahead[2] - right[2] * ahead[1], right[2] * ahead[0] - right[0] * ahead[2], right[0] * ahead[1] - right[1] * ahead[0]};
		double span = body.kind() == BodySpec.Kind.MOON ? 48 * SCALE * 1.75 : 192 * SCALE * 1.75, step = 2 * span / TILE;
		int[][] heights = new int[TILE + 1][TILE + 1];
		int[][] colors = new int[TILE][TILE];

		for (int px = 0; px <= TILE; px++) {
			for (int py = 0; py <= TILE; py++) {
				double a = (px - TILE / 2.0) * step, b = (TILE / 2.0 - py) * step;
				double[] at = new double[3];
				double enter = Double.NEGATIVE_INFINITY, leave = Double.POSITIVE_INFINITY;

				for (int k = 0; k < 3; k++) {
					at[k] = a * right[k] + b * up[k];
					double t0 = (r - at[k]) / ahead[k], t1 = (-r - at[k]) / ahead[k];
					enter = Math.max(enter, Math.min(t0, t1));
					leave = Math.min(leave, Math.max(t0, t1));
				}

				if (enter >= leave) {
					heights[px][py] = PlanetTerrain.NO_GROUND;
					continue;
				}

				double x = at[0] + enter * ahead[0], y = at[1] + enter * ahead[1], z = at[2] + enter * ahead[2];
				heights[px][py] = terrain.heightAt(x, y, z);

				if (px < TILE && py < TILE) {
					// (Darker on the side away from the light, so the cube reads as one.)
					double side = Math.abs(y) >= Math.max(Math.abs(x), Math.abs(z)) ? 1 : Math.abs(x) >= Math.abs(z) ? 0.86 : 0.72;
					colors[px][py] = shade(BodyLod.groundColor(body, terrain, climate, x, y, z, heights[px][py]) & 0xFFFFFF, side);
				}
			}
		}

		for (int px = 0; px < TILE; px++) {
			for (int py = 0; py < TILE; py++) {
				int h = heights[px][py];

				if (h == PlanetTerrain.NO_GROUND) {
					continue;
				}

				boolean sea = terrain.hasSeas() && h < PlanetTerrain.SEA_LEVEL_OFFSET;
				double slope = sea || heights[px + 1][py] == PlanetTerrain.NO_GROUND || heights[px][py + 1] == PlanetTerrain.NO_GROUND ? 0
						: (heights[px + 1][py] - h + heights[px][py + 1] - h) / step;
				image.setRGB(px, py, shade(colors[px][py], Math.clamp(1 - 0.18 * slope, 0.55, 1.35)));
			}
		}

		// A cut through the middle of the near face, twice as high as wide.
		int[] cut = new int[TILE];

		for (int px = 0; px < TILE; px++) {
			double lx = (px + 0.5) / TILE * 2 * r - r;
			cut[px] = terrain.heightAt(lx, 0.07 * r, r);
		}

		double high = 2.0 * TILE / (2 * r);

		for (int px = 0; px < TILE; px++) {
			double top = CUT * 0.62 - cut[px] * high, water = CUT * 0.62 - PlanetTerrain.SEA_LEVEL_OFFSET * high;

			for (int py = 0; py < CUT; py++) {
				int color = py >= top ? 0x8A7050 : terrain.hasSeas() && py >= water ? terrain.seasAreLava() ? 0xE06020 : 0x3F76E4 : 0x202428;
				image.setRGB(px, TILE + py, color);
			}
		}

		Graphics2D g = image.createGraphics();
		g.setRenderingHint(RenderingHints.KEY_TEXT_ANTIALIASING, RenderingHints.VALUE_TEXT_ANTIALIAS_ON);
		g.setFont(new Font(Font.SANS_SERIF, Font.PLAIN, 11));
		g.setColor(Color.WHITE);
		PlanetTraits world = w.universe().traits(body);
		List<String> lines = PlanetDescription.lines(world);
		g.drawString(body.name() + ", " + 2 * r + " wide, warmth " + String.format(Locale.ROOT, "%.2f", world.warmth()), 4, TILE + CUT + 12);
		String phrase = lines.getFirst();
		g.drawString(phrase.substring(0, phrase.lastIndexOf('(')), 4, TILE + CUT + 25);
		TerrainRecipe recipe = world.terrain();
		g.setColor(new Color(0xC0C8D0));
		g.drawString(recipe == null ? "" : String.join(", ", recipe.landforms().stream().map(l -> l.name().toLowerCase(Locale.ROOT).replace('_', ' ')).toList()), 4, TILE + CUT + 38);
		g.dispose();
		return image;
	}

	private static void normalize(double[] v) {
		double length = Math.sqrt(v[0] * v[0] + v[1] * v[1] + v[2] * v[2]);

		for (int k = 0; k < 3; k++) {
			v[k] /= length;
		}
	}

	private static int shade(int color, double light) {
		int red = (int) Math.min(255, (color >> 16 & 0xFF) * light), green = (int) Math.min(255, (color >> 8 & 0xFF) * light), blue = (int) Math.min(255, (color & 0xFF) * light);
		return red << 16 | green << 8 | blue;
	}
}
