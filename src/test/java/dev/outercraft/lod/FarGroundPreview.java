package dev.outercraft.lod;

import java.awt.image.BufferedImage;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.EnumMap;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.zip.ZipEntry;
import java.util.zip.ZipFile;

import javax.imageio.ImageIO;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;

import org.joml.Vector3d;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;

import net.minecraft.SharedConstants;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.server.Bootstrap;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.BlockStateProperties;

import dev.outercraft.math.CubeFace;
import dev.outercraft.universe.BodySpec;
import dev.outercraft.universe.PlanetDescription;
import dev.outercraft.universe.PlotLayout;
import dev.outercraft.universe.SystemGenerator;
import dev.outercraft.universe.Universe;
import dev.outercraft.worldgen.LandformPlaces;
import dev.outercraft.worldgen.PlanetBiome;
import dev.outercraft.worldgen.PlanetClimate;
import dev.outercraft.worldgen.PlanetTerrain;
import dev.outercraft.worldgen.TerrainRecipe;
import dev.outercraft.worldgen.UniverseChunkGenerator;

/**
 * Not a check: draws the far ground, as worked out from the seed, to pictures under build/far-preview, with a small renderer of
 * its own and the game's textures' average colors; and prints how long its patches took to make and how many quads they have. For
 * tuning by eye, and for seeing what a change costs, without the game. Runs only when the environment variable OUTERCRAFT_PREVIEWFAR
 * is set, to views separated by "|", each "seed,FACE,lx,up,lz,yaw,pitch" (up: blocks over the face's nominal surface), or to "1"
 * for a few. OUTERCRAFT_PREVIEWFAR_BODY: which body of the system (Cradle if not set). A view may also be the name of a landform or
 * of a kind of frozen ground, with ":" and how many worlds with it to pass over: the first other world with it, looked at from where
 * it shows ("KARST:2"); then ":low" from near the ground, ":high" from high up.
 */
@EnabledIfEnvironmentVariable(named = "OUTERCRAFT_PREVIEWFAR", matches = ".+")
class FarGroundPreview {
	private static final double SCALE = 1.5, SPLIT = 3;
	private static final int WIDTH = 1280, HEIGHT = 720;
	private static final String VIEWS = "1,NEG_X,-96,60,-96,-45,14|1,POS_Z,-96,40,-96,-45,14|1,POS_Y,0,700,0,0,89|1,POS_Y,-150,260,-150,-45,35";

	@BeforeAll
	static void bootstrap() {
		SharedConstants.tryDetectVersion();
		Bootstrap.bootStrap();
	}

	@Test
	void drawFarGround() throws IOException {
		String wanted = System.getenv("OUTERCRAFT_PREVIEWFAR"), which = System.getenv("OUTERCRAFT_PREVIEWFAR_BODY");
		Path out = Path.of("build", "far-preview");
		Files.createDirectories(out);
		OfflinePalette palette = new OfflinePalette();
		int number = 0;

		for (String view : (wanted.equals("1") ? VIEWS : wanted).split("\\|")) {
			Path file = out.resolve("view" + number++ + ".png");

			if (!view.contains(",")) {
				landform(view, palette, file);
				continue;
			}

			String[] v = view.split(",");
			Universe universe = Universe.forSeed(Long.parseLong(v[0]), SCALE, 1, SystemGenerator.RULES_CURRENT);
			BodySpec body = universe.bodies().get(which == null ? SystemGenerator.HOME : Integer.parseInt(which));
			Universe.within(universe, () -> {
				try {
					draw(universe, body, palette, CubeFace.valueOf(v[1]), Double.parseDouble(v[2]), Double.parseDouble(v[3]), Double.parseDouble(v[4]), Double.parseDouble(v[5]),
							Double.parseDouble(v[6]), file);
				} catch (IOException e) {
					throw new UncheckedIOException(e);
				}

				return null;
			});
		}
	}

	/** A landform, or a kind of frozen ground, on a world that has it. */
	private static void landform(String view, OfflinePalette palette, Path file) throws IOException {
		String name = view.split(":")[0];
		int before = view.contains(":") ? Integer.parseInt(view.split(":")[1]) : 0;
		Universe home = Universe.forSeed(1, SCALE, 1, SystemGenerator.RULES_CURRENT);
		boolean frost = Arrays.stream(TerrainRecipe.Frost.values()).anyMatch(f -> f.name().equals(name));
		LandformPlaces.Place place = frost ? LandformPlaces.frozen(home, TerrainRecipe.Frost.valueOf(name), before, 400)
				: LandformPlaces.find(home, TerrainRecipe.Landform.valueOf(name), before, 400);

		if (place == null) {
			System.out.println("~ no world with " + view);
			return;
		}

		int r = place.body().halfWidth();
		boolean big = name.equals("RIFT") || name.equals("BASIN") || name.equals("GREAT_PEAK");
		// From nearer the middle of the face, looking outward past it.
		boolean low = view.endsWith(":low"), high = view.endsWith(":high");
		double away = low ? 24 : high ? 90 : big ? 1.05 * r : 55, up = low ? 9 : high ? 110 : big ? 0.75 * r : 30, out = Math.hypot(place.lx(), place.lz());
		double dx = out < 20 ? 1 : place.lx() / out, dz = out < 20 ? 0 : place.lz() / out;
		System.out.printf("~ %s: %s, %d wide, at %s %d %d, %d up; %s%n", view, place.body().name(), 2 * r, place.face(), place.lx(), place.lz(), place.ground(),
				String.join(" | ", PlanetDescription.lines(place.system().traits(place.body()))));
		System.out.printf("~ lab: face %s %.0f %.0f %.0f %.0f %.0f %d/%d%n", place.face().friendlyName(), place.lx() - dx * away, Math.max(0, place.ground()) + up, place.lz() - dz * away,
				Math.toDegrees(Math.atan2(-dx, dz)), Math.toDegrees(Math.atan2(up, away)) - 4, place.body().system(), place.body().index());
		Universe.within(place.system(), () -> {
			try {
				draw(place.system(), place.body(), palette, place.face(), place.lx() - dx * away, Math.max(0, place.ground()) + up, place.lz() - dz * away,
						Math.toDegrees(Math.atan2(-dx, dz)), Math.toDegrees(Math.atan2(up, away)) - 4, file, false);
			} catch (IOException e) {
				throw new UncheckedIOException(e);
			}

			return null;
		});
	}

	private static void draw(Universe universe, BodySpec body, OfflinePalette palette, CubeFace face, double lx, double up, double lz, double yaw, double pitch, Path file) throws IOException {
		draw(universe, body, palette, face, lx, up, lz, yaw, pitch, file, true);
	}

	/** @param timed whether to make the patches twice, for a fair time the second time */
	private static void draw(Universe universe, BodySpec body, OfflinePalette palette, CubeFace face, double lx, double up, double lz, double yaw, double pitch, Path file, boolean timed) throws IOException {
		PlanetTerrain terrain = PlanetTerrain.of(body);
		PlanetClimate climate = PlanetClimate.of(universe, body);
		int r = body.halfWidth();
		Vector3d eye = face.localToBody().apply(new Vector3d(lx, r + up, lz), new Vector3d());
		double cosPitch = Math.cos(Math.toRadians(pitch));
		Vector3d ahead = new Vector3d(-Math.sin(Math.toRadians(yaw)) * cosPitch, -Math.sin(Math.toRadians(pitch)), Math.cos(Math.toRadians(yaw)) * cosPitch);
		Vector3d right = new Vector3d(-Math.cos(Math.toRadians(yaw)), 0, -Math.sin(Math.toRadians(yaw)));
		Vector3d above = right.cross(ahead, new Vector3d());
		face.localToBody().apply(ahead, ahead);
		face.localToBody().apply(right, right);
		face.localToBody().apply(above, above);

		List<int[]> wanted = new ArrayList<>();

		for (CubeFace other : CubeFace.ALL) {
			visit(terrain, other, GroundPatch.topLevel(terrain), 0, 0, other.bodyToLocal().apply(eye, new Vector3d()), wanted);
		}

		Raster raster = new Raster(eye, ahead, right, above);
		Map<Integer, long[]> byLevel = new TreeMap<>();
		List<GroundPatch> patches = new ArrayList<>();

		for (int pass = timed ? 0 : 1; pass < 2; pass++) {
			for (int[] w : wanted) {
				long start = System.nanoTime();
				GroundPatch patch = GroundPatch.build(universe, terrain, climate, palette, null, CubeFace.ALL[w[0]], w[1], w[2], w[3], null);
				long took = System.nanoTime() - start;

				if (pass == 1) {
					long[] sums = byLevel.computeIfAbsent(w[1], l -> new long[4]);
					sums[0]++;
					sums[1] += took;
					sums[2] += patch.ground().count();
					sums[3] += patch.water().count();
					patches.add(patch);
				}
			}
		}

		for (GroundPatch patch : patches) {
			raster.quads(patch.ground(), patch.face(), false);
		}

		for (GroundPatch patch : patches) {
			raster.quads(patch.water(), patch.face(), true);
		}

		ImageIO.write(raster.image, "png", file.toFile());
		StringBuilder told = new StringBuilder();
		long quads = 0, nanos = 0;

		for (Map.Entry<Integer, long[]> level : byLevel.entrySet()) {
			long[] sums = level.getValue();
			told.append(String.format("  level %d: %d patches, %.2f ms and %d quads (%d of water) each%n", level.getKey(), sums[0], sums[1] / 1e6 / sums[0], sums[2] / sums[0], sums[3] / sums[0]));
			quads += sums[2] + sums[3];
			nanos += sums[1];
		}

		System.out.printf("%s %s: %d patches, %d quads, %.0f ms in all%n%s  -> %s%n", body.name(), face, wanted.size(), quads, nanos / 1e6, told, file.toAbsolutePath());
	}

	/** What the parts of a column cost at each level, in microseconds: its ground's height, its biome, the biome at its top cell, and its top block. */
	@Test
	void whatColumnsCost() {
		Universe universe = Universe.forSeed(1, SCALE, 1, SystemGenerator.RULES_CURRENT);
		BodySpec body = universe.bodies().get(SystemGenerator.HOME);
		Universe.within(universe, () -> {
			PlanetTerrain terrain = PlanetTerrain.of(body);
			PlanetClimate climate = PlanetClimate.of(universe, body);
			int r = body.halfWidth();

			for (int c = 1; c <= 8; c *= 2) {
				double[] nanos = new double[4];
				int columns = 0;

				for (int pass = 0; pass < 2; pass++) {
					Arrays.fill(nanos, 0);
					columns = 0;

					for (CubeFace face : new CubeFace[] {CubeFace.NEG_X, CubeFace.POS_Y}) {
						for (int patch = 0; patch < 4; patch++) {
							int n = 32, x0 = -r + 8 + (patch & 1) * 40, z0 = -r + 8 + (patch >> 1) * 40;
							int[] ground = new int[n * n];
							PlanetBiome[] biomes = new PlanetBiome[n * n];
							long t0 = System.nanoTime();

							for (int k = 0; k < n * n; k++) {
								ground[k] = terrain.groundOffset(face, x0 + k / n * c, z0 + k % n * c);
							}

							long t1 = System.nanoTime();

							for (int k = 0; k < n * n; k++) {
								biomes[k] = climate.surfaceBiome(face, x0 + k / n * c, z0 + k % n * c, ground[k]);
							}

							long t2 = System.nanoTime();

							for (int k = 0; k < n * n; k++) {
								int lx = x0 + k / n * c, lz = z0 + k % n * c;
								double y = r + ground[k] - 0.5;
								biomes[k] = climate.biomeAt(face.localToBody().applyX(lx + 0.5, y, lz + 0.5), face.localToBody().applyY(lx + 0.5, y, lz + 0.5), face.localToBody().applyZ(lx + 0.5, y, lz + 0.5));
							}

							long t3 = System.nanoTime();
							UniverseChunkGenerator.Tops tops = new UniverseChunkGenerator.Tops(universe, body, face);

							for (int k = 0; k < n * n; k++) {
								tops.at(x0 + k / n * c, z0 + k % n * c, ground[k], biomes[k], false, c <= 2);
							}

							long t4 = System.nanoTime();
							nanos[0] += t1 - t0;
							nanos[1] += t2 - t1;
							nanos[2] += t3 - t2;
							nanos[3] += t4 - t3;
							columns += n * n;
						}
					}
				}

				System.out.printf("~ columns %d wide: ground %.2f us, biome %.2f us, biome at the top %.2f us, top block %.2f us%n", c, nanos[0] / 1000 / columns, nanos[1] / 1000 / columns,
						nanos[2] / 1000 / columns, nanos[3] / 1000 / columns);
			}

			return null;
		});
	}

	/**
	 * How far the quick heights of coarse columns ({@link PlanetTerrain#roughOffset}) are from the true ones, and how much of the ground
	 * is a crag at each level, by how steep it is there against {@link UniverseChunkGenerator#STEEP_RISE}.
	 */
	@Test
	void howRoughHeightsAre() {
		Universe universe = Universe.forSeed(1, SCALE, 1, SystemGenerator.RULES_CURRENT);
		BodySpec body = universe.bodies().get(SystemGenerator.HOME);
		Universe.within(universe, () -> {
			PlanetTerrain terrain = PlanetTerrain.of(body);
			int r = body.halfWidth(), columns = 0;
			int[] off = new int[6];
			double sum = 0;
			long nanos = 0;

			for (CubeFace face : CubeFace.ALL) {
				for (int x = -r + 3; x < r; x += 7) {
					for (int z = -r + 3; z < r; z += 7) {
						long start = System.nanoTime();
						int rough = terrain.roughOffset(face, x, z);
						nanos += System.nanoTime() - start;
						int by = rough - terrain.groundOffset(face, x, z);
						sum += by;
						off[Math.min(5, Math.abs(by))]++;
						columns++;
					}
				}
			}

			long patches = System.nanoTime();
			int made = 0;

			for (int x = -r; x < r; x += 16) {
				for (int z = -r; z < r; z += 16) {
					PlanetTerrain fresh = terrain;
					fresh.density().column(CubeFace.POS_Z, x + 1024, z);
					made++;
				}
			}

			System.out.printf("~ patches of the ground's 256 columns: %.0f us each%n", (System.nanoTime() - patches) / 1000.0 / made);
			System.out.printf("~ rough heights of %d columns: %.2f us each, off by %.2f on average; by 0: %.1f%%, 1: %.1f%%, 2: %.1f%%, 3: %.1f%%, 4: %.1f%%, 5 or more: %.1f%%%n", columns, nanos / 1000.0 / columns,
					sum / columns, 100.0 * off[0] / columns, 100.0 * off[1] / columns, 100.0 * off[2] / columns, 100.0 * off[3] / columns, 100.0 * off[4] / columns, 100.0 * off[5] / columns);

			for (int c = 1; c <= 16; c *= 2) {
				int[] steep = new int[7];
				int dry = 0;

				for (CubeFace face : CubeFace.ALL) {
					for (int x = -r + 16; x < r - 16; x += 5) {
						for (int z = -r + 16; z < r - 16; z += 5) {
							if (terrain.groundOffset(face, x, z) <= PlanetTerrain.SEA_LEVEL_OFFSET + 1) {
								continue;
							}

							int rise = Math.max(Math.abs(terrain.groundOffset(face, x + c, z) - terrain.groundOffset(face, x - c, z)),
									Math.abs(terrain.groundOffset(face, x, z + c) - terrain.groundOffset(face, x, z - c)));
							dry++;

							for (int k = 0; k < steep.length; k++) {
								steep[k] += rise >= UniverseChunkGenerator.STEEP_RISE * c * (1 - 0.1 * k) ? 1 : 0;
							}
						}
					}
				}

				StringBuilder told = new StringBuilder("~ crags of columns " + c + " wide, by how much of STEEP_RISE makes one:");

				for (int k = 0; k < steep.length; k++) {
					told.append(String.format("  %.1f: %.1f%%", 1 - 0.1 * k, 100.0 * steep[k] / dry));
				}

				System.out.println(told);
			}

			return null;
		});
	}

	/** As the client chooses its patches (GroundRings), but for the loaded chunks. */
	private static void visit(PlanetTerrain terrain, CubeFace face, int level, int i, int j, Vector3d eye, List<int[]> found) {
		int e = GroundPatch.extent(terrain), size = GroundPatch.size(level);
		double x0 = -e + (double) i * size, z0 = -e + (double) j * size;

		if (x0 >= e || z0 >= e) {
			return;
		}

		double x1 = Math.min(x0 + size, e), z1 = Math.min(z0 + size, e);
		int r = terrain.body().halfWidth();
		double y0 = terrain.lowestTop(), y1 = r + terrain.maxRise(face, x0, z0, x1, z1);
		double nearX = Math.max(0, Math.max(x0 - eye.x, eye.x - x1)), nearY = Math.max(0, Math.max(y0 - eye.y, eye.y - y1)), nearZ = Math.max(0, Math.max(z0 - eye.z, eye.z - z1));

		if (level > 0 && Math.sqrt(nearX * nearX + nearY * nearY + nearZ * nearZ) < SPLIT * size) {
			for (int k = 0; k < 4; k++) {
				visit(terrain, face, level - 1, 2 * i + (k >> 1), 2 * j + (k & 1), eye, found);
			}

			return;
		}

		found.add(new int[] {face.ordinal(), level, i, j});
	}

	/** A picture drawn quad by quad, the nearest kept. */
	private static final class Raster {
		final BufferedImage image = new BufferedImage(WIDTH, HEIGHT, BufferedImage.TYPE_INT_RGB);
		private final float[] depth = new float[WIDTH * HEIGHT];
		private final Vector3d eye, ahead, right, above;
		private final double focal = HEIGHT / 2.0 / Math.tan(Math.toRadians(35));

		Raster(Vector3d eye, Vector3d ahead, Vector3d right, Vector3d above) {
			this.eye = eye;
			this.ahead = ahead;
			this.right = right;
			this.above = above;
			Arrays.fill(depth, Float.MAX_VALUE);

			for (int y = 0; y < HEIGHT; y++) {
				for (int x = 0; x < WIDTH; x++) {
					image.setRGB(x, y, 0x9FC0F5);
				}
			}
		}

		void quads(GroundPatch.Quads quads, CubeFace face, boolean blended) {
			double[][] at = new double[4][3];
			float[] corner = new float[3];
			Vector3d place = new Vector3d();

			for (int q = 0; q < quads.count(); q++) {
				boolean before = true;

				for (int k = 0; k < 4; k++) {
					quads.corner(q, k, corner);
					face.localToBody().apply(place.set(corner[0], corner[1], corner[2]), place);
					double x = place.x - eye.x, y = place.y - eye.y, z = place.z - eye.z;
					double away = x * ahead.x + y * ahead.y + z * ahead.z;
					before &= away > 0.5;
					at[k][0] = WIDTH / 2.0 + focal * (x * right.x + y * right.y + z * right.z) / away;
					at[k][1] = HEIGHT / 2.0 - focal * (x * above.x + y * above.y + z * above.z) / away;
					at[k][2] = 1 / away;
				}

				// Seen from behind (its corners go the other way round).
				double turn = (at[1][0] - at[0][0]) * (at[2][1] - at[0][1]) - (at[2][0] - at[0][0]) * (at[1][1] - at[0][1]);

				if (!before || turn >= 0) {
					continue;
				}

				int sky = quads.light()[q] & 15;
				double shine = 0.05 + 0.95 * (sky / 15.0) / (4 - 3 * (sky / 15.0));
				int color = BodyLod.mix(0, quads.colors()[q] & 0xFFFFFF, shine);
				double alpha = blended ? (quads.colors()[q] >>> 24) / 255.0 : 1;
				triangle(at[0], at[1], at[2], color, alpha);
				triangle(at[0], at[2], at[3], color, alpha);
			}
		}

		private void triangle(double[] a, double[] b, double[] c, int color, double alpha) {
			int x0 = Math.max(0, (int) Math.floor(Math.min(a[0], Math.min(b[0], c[0])))), x1 = Math.min(WIDTH - 1, (int) Math.ceil(Math.max(a[0], Math.max(b[0], c[0]))));
			int y0 = Math.max(0, (int) Math.floor(Math.min(a[1], Math.min(b[1], c[1])))), y1 = Math.min(HEIGHT - 1, (int) Math.ceil(Math.max(a[1], Math.max(b[1], c[1]))));
			double area = (b[0] - a[0]) * (c[1] - a[1]) - (c[0] - a[0]) * (b[1] - a[1]);

			if (area == 0) {
				return;
			}

			for (int y = y0; y <= y1; y++) {
				for (int x = x0; x <= x1; x++) {
					double px = x + 0.5, py = y + 0.5;
					double wa = ((b[0] - px) * (c[1] - py) - (c[0] - px) * (b[1] - py)) / area, wb = ((c[0] - px) * (a[1] - py) - (a[0] - px) * (c[1] - py)) / area, wc = 1 - wa - wb;

					if (wa < 0 || wb < 0 || wc < 0) {
						continue;
					}

					float away = (float) (1 / (wa * a[2] + wb * b[2] + wc * c[2]));
					int at = y * WIDTH + x;

					if (away < depth[at]) {
						if (alpha == 1) {
							depth[at] = away;
						}

						image.setRGB(x, y, alpha == 1 ? color : BodyLod.mix(image.getRGB(x, y) & 0xFFFFFF, color, alpha));
					}
				}
			}
		}
	}

	/** The colors of blocks from the game's own textures, tinted by its own biomes' numbers, read from the client's jar. */
	static final class OfflinePalette implements GroundPatch.Palette {
		private record Tints(int grass, int foliage, int water, float temperature) {
		}

		private final ZipFile jar;
		private final Map<PlanetBiome, Tints> tints = new EnumMap<>(PlanetBiome.class);
		private final Map<String, Integer> averages = new HashMap<>();
		private final Map<Long, Integer> tones = new HashMap<>();
		private final BufferedImage grass, foliage;

		OfflinePalette() throws IOException {
			jar = new ZipFile(Path.of(System.getProperty("user.home"), ".gradle", "caches", "fabric-loom", "26.3", "minecraft-client.jar").toFile());
			grass = picture("assets/minecraft/textures/colormap/grass.png");
			foliage = picture("assets/minecraft/textures/colormap/foliage.png");

			for (PlanetBiome biome : PlanetBiome.values()) {
				String[] key = biome.key().split(":");
				String path = "data/" + key[0] + "/worldgen/biome/" + key[1] + ".json";
				JsonObject json;

				try (InputStream in = key[0].equals("minecraft") ? jar.getInputStream(jar.getEntry(path)) : FarGroundPreview.class.getClassLoader().getResourceAsStream(path)) {
					json = JsonParser.parseReader(new InputStreamReader(in, StandardCharsets.UTF_8)).getAsJsonObject();
				}

				JsonObject effects = json.getAsJsonObject("effects");
				float temperature = json.get("temperature").getAsFloat(), downfall = json.get("downfall").getAsFloat();
				int grassColor = color(effects, "grass_color", mapped(grass, temperature, downfall)), foliageColor = color(effects, "foliage_color", mapped(foliage, temperature, downfall));
				String modifier = effects.has("grass_color_modifier") ? effects.get("grass_color_modifier").getAsString() : "none";
				grassColor = modifier.equals("dark_forest") ? (grassColor & 0xFEFEFE) + 0x28340A >> 1 : modifier.equals("swamp") ? 0x6A7039 : grassColor;
				tints.put(biome, new Tints(grassColor, foliageColor, color(effects, "water_color", 0x3F76E4), temperature));
			}
		}

		private static int color(JsonObject effects, String name, int otherwise) {
			return effects.has(name) ? Integer.parseInt(effects.get(name).getAsString().substring(1), 16) : otherwise;
		}

		private static int mapped(BufferedImage map, float temperature, float downfall) {
			double warm = Math.clamp(temperature, 0, 1), wet = Math.clamp(downfall, 0, 1) * warm;
			return map.getRGB((int) ((1 - warm) * 255), (int) ((1 - wet) * 255)) & 0xFFFFFF;
		}

		private @Nullable BufferedImage picture(String path) throws IOException {
			ZipEntry entry = jar.getEntry(path);

			if (entry == null) {
				return null;
			}

			try (InputStream in = jar.getInputStream(entry)) {
				return ImageIO.read(in);
			}
		}

		/** A texture's average color, its alpha how much of it is not see-through; 0 for one there is none of. */
		private int average(String name) {
			return averages.computeIfAbsent(name, n -> {
				BufferedImage image;

				try {
					image = picture("assets/minecraft/textures/block/" + n + ".png");
				} catch (IOException e) {
					throw new UncheckedIOException(e);
				}

				if (image == null) {
					return 0;
				}

				int side = Math.min(image.getWidth(), image.getHeight());
				long red = 0, green = 0, blue = 0, weight = 0;

				for (int y = 0; y < side; y++) {
					for (int x = 0; x < side; x++) {
						int pixel = image.getRGB(x, y), alpha = pixel >>> 24;
						red += (long) (pixel >> 16 & 0xFF) * alpha;
						green += (long) (pixel >> 8 & 0xFF) * alpha;
						blue += (long) (pixel & 0xFF) * alpha;
						weight += alpha;
					}
				}

				return weight == 0 ? 0 : (int) Math.max(1, weight / ((long) side * side)) << 24 | (int) (red / weight) << 16 | (int) (green / weight) << 8 | (int) (blue / weight);
			});
		}

		private int texture(String... names) {
			for (String name : names) {
				int average = average(name);

				if (average != 0) {
					return average;
				}
			}

			return 0xFFFF00FF;
		}

		private int tone(BlockState state, PlanetBiome biome, boolean top) {
			return tones.computeIfAbsent((long) net.minecraft.world.level.block.Block.getId(state) << 16 | biome.ordinal() << 1 | (top ? 1 : 0), k -> work(state, biome, top));
		}

		private int work(BlockState state, PlanetBiome biome, boolean top) {
			String name = BuiltInRegistries.BLOCK.getKey(state.getBlock()).getPath();
			Tints tint = tints.get(biome);

			if (state.is(Blocks.WATER)) {
				int still = texture("water_still");
				return still & 0xFF000000 | times(still, tint.water());
			}

			if (state.is(Blocks.LAVA)) {
				return texture("lava_still");
			}

			if (state.is(Blocks.BAMBOO)) {
				return 0xFF000000 | texture("bamboo_large_leaves");
			}

			if (state.is(Blocks.SNOW) || state.is(Blocks.SNOW_BLOCK)) {
				return 0xFF000000 | texture("snow");
			}

			if (state.is(Blocks.GRASS_BLOCK)) {
				return 0xFF000000 | (top ? times(texture("grass_block_top"), tint.grass()) : state.getValue(BlockStateProperties.SNOWY) ? texture("grass_block_snow") : texture("grass_block_side"));
			}

			int plain = top ? texture(name + "_top", name, name.replace("_wood", "_log"), name.replace("infested_", "")) : texture(name + "_side", name, name.replace("_wood", "_log"), name.replace("infested_", ""));

			if (name.endsWith("_leaves")) {
				int leaves = name.equals("birch_leaves") ? 0x80A755 : name.equals("spruce_leaves") ? 0x619961
						: name.equals("oak_leaves") || name.equals("jungle_leaves") || name.equals("acacia_leaves") || name.equals("dark_oak_leaves") || name.equals("mangrove_leaves") ? tint.foliage() : 0xFFFFFF;
				return 0xFF000000 | times(plain, leaves);
			}

			return 0xFF000000 | plain;
		}

		/** (As the game's rule has it, but for its noise, and for the seas that freeze in patches.) */
		private boolean cold(PlanetBiome biome, int y) {
			return biome.key().startsWith("minecraft:") && !biome.key().endsWith("frozen_ocean")
					&& tints.get(biome).temperature() - Math.max(0, y - (PlotLayout.SURFACE_Y + PlanetTerrain.SEA_LEVEL_OFFSET) - 17) * 0.00125 < 0.15;
		}

		@Override
		public int water() {
			return texture("water_still") & 0xFFFFFF;
		}

		@Override
		public boolean freezes(PlanetBiome biome, int realBiome, int x, int y, int z) {
			return cold(biome, y);
		}

		@Override
		public boolean snows(PlanetBiome biome, int realBiome, int x, int y, int z) {
			return cold(biome, y);
		}

		private static int times(int a, int b) {
			return (a >> 16 & 0xFF) * (b >> 16 & 0xFF) / 255 << 16 | (a >> 8 & 0xFF) * (b >> 8 & 0xFF) / 255 << 8 | (a & 0xFF) * (b & 0xFF) / 255;
		}

		@Override
		public int top(BlockState state, PlanetBiome biome) {
			return tone(state, biome, true);
		}

		@Override
		public int side(BlockState state, PlanetBiome biome) {
			return tone(state, biome, false);
		}
	}
}
