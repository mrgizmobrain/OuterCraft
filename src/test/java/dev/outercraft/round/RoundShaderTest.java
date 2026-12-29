package dev.outercraft.round;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.io.InputStream;
import java.lang.reflect.Method;
import java.net.URL;
import java.net.URLClassLoader;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Random;

import javax.tools.ToolProvider;

import org.joml.Vector3d;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import dev.outercraft.math.CubeFace;

/** What the graphics card works out ({@code round.glsl}) is what the processor does ({@link RoundShape}): the shader's own text is read as Java, and the two are held against each other. */
class RoundShaderTest {
	/** The functions GLSL has of its own, and what the test asks. */
	private static final String HOST = """
			public class RoundShader {
				static float[] heights;
				static float outercraft_edge(int edge, int step) { return heights[edge * 17 + step]; }
				static float sqrt(float x) { return (float) Math.sqrt(x); }
				static float exp(float x) { return (float) Math.exp(x); }
				static float log(float x) { return (float) Math.log(x); }
				static float pow(float x, float y) { return (float) Math.pow(x, y); }
				static float cos(float x) { return (float) Math.cos(x); }
				static float sin(float x) { return (float) Math.sin(x); }
				static float atan(float y, float x) { return (float) Math.atan2(y, x); }
				static float abs(float x) { return Math.abs(x); }
				static float min(float x, float y) { return Math.min(x, y); }
				static int min(int x, int y) { return Math.min(x, y); }
				static float max(float x, float y) { return Math.max(x, y); }
				static float clamp(float x, float from, float to) { return Math.clamp(x, from, to); }

				public static float[] find(float x, float y, float z) {
					ocr_find(x, y, z);
					return new float[] {ocr_x, ocr_y, ocr_z, ocr_wayX, ocr_wayY, ocr_wayZ, ocr_high};
				}

				public static float aside(float from, float away, float layer, float width, float thinner) {
					ocr_layer = layer;
					ocr_layerWidth = width;
					ocr_thinner = thinner;
					return ocr_aside(from, away);
				}

				public static void set(float r, float face, float sea, float[] edges) {
					ocr_r = r;
					ocr_face = face;
					ocr_sea = sea;
					heights = edges;
				}
			""";

	@Test
	void theShaderDoesTheSame(@TempDir Path folder) throws Exception {
		Class<?> shader = compiled(folder);
		Method set = shader.getMethod("set", float.class, float.class, float.class, float[].class), find = shader.getMethod("find", float.class, float.class, float.class);
		Random random = new Random(3);

		for (double r : new double[] {48, 192, 1920}) {
			// Any place at all, by which face it is over; and the blocks of a face, which stand out over the next ones.
			for (CubeFace face : new CubeFace[] {null, CubeFace.ALL[random.nextInt(6)], CubeFace.ALL[random.nextInt(6)]}) {
				EdgeHeights edges = RoundShapeTest.hills(random.nextLong(), r);
				RoundShape shape = new RoundShape(r, edges);
				float[] heights = new float[EdgeHeights.EDGES * (EdgeHeights.STEPS + 1)];

				for (int edge = 0; edge < EdgeHeights.EDGES; edge++) {
					for (int step = 0; step <= EdgeHeights.STEPS; step++) {
						heights[edge * (EdgeHeights.STEPS + 1) + step] = edges.height(edge, step);
					}
				}

				// (As for a sea's water, half of the time: it ends at the edge.)
				float sea = face == null || random.nextBoolean() ? 0 : (float) (r * 1.1);
				set.invoke(null, (float) r, face == null ? 0F : face.sign() * (face.axis() + 1F), sea, heights);
				RoundShape.Spot spot = new RoundShape.Spot();
				double sum = 0;
				int tried = 0;

				for (int i = 0; i < 40000; i++) {
					double far = (i % 3 == 0 ? 1.2 : i % 3 == 1 ? 3 : 8) * r;
					float x = (float) ((random.nextDouble() * 2 - 1) * far), y = i % 5 == 0 ? x : (float) ((random.nextDouble() * 2 - 1) * far), z = i % 25 == 0 ? -x : (float) ((random.nextDouble() * 2 - 1) * far);

					if (Math.max(Math.abs(x), Math.max(Math.abs(y), Math.abs(z))) < r * 0.3) {
						continue;
					}

					if (face != null) {
						// (By its own places, and those a little past the plane between it and the next.)
						double h = face.sign() * (face.axis() == 0 ? x : face.axis() == 1 ? y : z);

						if (h < Math.max(Math.abs(x), Math.max(Math.abs(y), Math.abs(z))) - 1) {
							continue;
						}
					}

					float[] found = (float[]) find.invoke(null, x, y, z);

					if (face == null) {
						shape.find(x, y, z, spot);
					} else if (face.sign() * (face.axis() == 0 ? x : face.axis() == 1 ? y : z) > sea) {
						shape.findOfBlock(face, x, y, z, spot);
					} else {
						shape.find(x, y, z, spot);

						if (Math.max(Math.abs(x), Math.max(Math.abs(y), Math.abs(z))) > face.sign() * (face.axis() == 0 ? x : face.axis() == 1 ? y : z)) {
							continue; // (Past the plane between the faces it is drawn at the edge or on the next face, by the ground's height.)
						}
					}

					double off = spot.at.distance(found[0], found[1], found[2]);
					assertTrue(off < r * 2e-4, "off by " + off + " blocks at " + x + " " + y + " " + z + ", half-width " + r);
					assertEquals(0, spot.way.distance(found[3], found[4], found[5]), 2e-4);
					assertEquals(spot.high, found[6], 1e-4);
					sum += off;
					tried++;
				}

				// On average some ten times as near as the finest a float has at that distance.
				assertTrue(sum / tried < r * 4e-7, "off by " + sum / tried + " on average, half-width " + r);
			}
		}
	}

	/** For who is down in the ground by an edge their column is drawn upright by both: see {@link Upright}. */
	@Test
	void theirColumnIsAsUpright(@TempDir Path folder) throws Exception {
		Class<?> shader = compiled(folder);
		Method set = shader.getMethod("set", float.class, float.class, float.class, float[].class), find = shader.getMethod("find", float.class, float.class, float.class);
		Method aside = shader.getMethod("aside", float.class, float.class, float.class, float.class, float.class);
		Random random = new Random(5);
		double r = 192, most = 0;
		RoundShape shape = new RoundShape(r, EdgeHeights.LEVEL);
		set.invoke(null, (float) r, 0F, 0F, new float[EdgeHeights.EDGES * (EdgeHeights.STEPS + 1)]);

		for (int i = 0; i < 20000; i++) {
			double deep = random.nextDouble() * 40, height = r - deep;
			Vector3d feet = new Vector3d((random.nextDouble() * 60 - 60) + height, height, i % 2 == 0 ? height - random.nextDouble() * 30 : random.nextDouble() * 80);
			Upright upright = new RoundPicture(shape, feet, CubeFace.POS_Y, 0, 1).upright();

			if (upright == null) {
				continue;
			}

			double x = feet.x + random.nextDouble() * 60 - 30, y = feet.y + random.nextDouble() * 60 - 30, z = feet.z + random.nextDouble() * 60 - 30, away = feet.distance(x, y, z);
			RoundShape.Spot spot = shape.find(x, y, z, new RoundShape.Spot());
			Vector3d moved = new Vector3d(), there = new Vector3d();
			upright.move(spot.deep, away, moved);
			find.invoke(null, (float) x, (float) y, (float) z);
			there.fma((float) aside.invoke(null, (float) upright.fromNext(), (float) away, (float) upright.deep(), (float) upright.width(), (float) upright.thinner()), upright.next());
			there.fma((float) aside.invoke(null, (float) upright.fromAfter(), (float) away, (float) upright.deep(), (float) upright.width(), (float) upright.thinner()), upright.after());
			assertEquals(0, moved.distance(there), 1e-3, "from " + feet + " at " + x + " " + y + " " + z);
			assertTrue(moved.length() <= upright.most() + 1e-6, moved.length() + " of " + upright.most());
			most = Math.max(most, moved.length());
		}

		assertTrue(most > 5, "only " + most);
	}

	/** The shader's text as a Java class: written so that only its numbers, casts and headings differ. */
	private static Class<?> compiled(Path folder) throws IOException, ClassNotFoundException {
		String text;

		try (InputStream in = RoundShaderTest.class.getResourceAsStream("/assets/outercraft/shaders/include/round.glsl")) {
			text = new String(in.readAllBytes(), StandardCharsets.UTF_8);
		}

		String java = text.replaceAll("(?m)//.*$", "").replaceAll("(?<![\\w.])(\\d+\\.\\d+(?:e-?\\d+)?)", "$1f").replaceAll("(?m)^(float|int|void) ", "static $1 ")
				.replaceAll("\\bfloat\\(", "(float) (").replaceAll("\\bint\\(", "(int) (");
		Path file = folder.resolve("RoundShader.java");
		Files.writeString(file, HOST + java + "}\n");
		assertEquals(0, ToolProvider.getSystemJavaCompiler().run(null, null, null, "-d", folder.toString(), file.toString()), "the shader's text is no longer readable as Java");
		return new URLClassLoader(new URL[] {folder.toUri().toURL()}).loadClass("RoundShader");
	}
}
