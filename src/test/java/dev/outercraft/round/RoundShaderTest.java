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

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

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

				public static void set(float r, float level, float under, float shell, float[] edges) {
					ocr_r = r;
					ocr_level = level;
					ocr_under = under;
					ocr_shell = shell;
					heights = edges;
				}
			""";

	@Test
	void theShaderDoesTheSame(@TempDir Path folder) throws Exception {
		Class<?> shader = compiled(folder);
		Method set = shader.getMethod("set", float.class, float.class, float.class, float.class, float[].class), find = shader.getMethod("find", float.class, float.class, float.class);
		Random random = new Random(3);

		for (double r : new double[] {48, 192, 1920}) {
			for (double under : new double[] {0, 0.4, 1}) {
				EdgeHeights edges = RoundShapeTest.hills(random.nextLong(), r);
				double level = r * 0.8;
				RoundShape shape = new RoundShape(r, edges, level, under);
				float[] heights = new float[EdgeHeights.EDGES * (EdgeHeights.STEPS + 1)];

				for (int edge = 0; edge < EdgeHeights.EDGES; edge++) {
					for (int step = 0; step <= EdgeHeights.STEPS; step++) {
						heights[edge * (EdgeHeights.STEPS + 1) + step] = edges.height(edge, step);
					}
				}

				set.invoke(null, (float) r, (float) level, (float) under, (float) shape.shell(), heights);
				RoundShape.Spot spot = new RoundShape.Spot();
				double sum = 0;
				int tried = 0;

				for (int i = 0; i < 40000; i++) {
					double far = (i % 3 == 0 ? 1.2 : i % 3 == 1 ? 3 : 8) * r;
					float x = (float) ((random.nextDouble() * 2 - 1) * far), y = i % 5 == 0 ? x : (float) ((random.nextDouble() * 2 - 1) * far), z = i % 25 == 0 ? -x : (float) ((random.nextDouble() * 2 - 1) * far);

					if (Math.max(Math.abs(x), Math.max(Math.abs(y), Math.abs(z))) < r * 0.3) {
						continue;
					}

					float[] found = (float[]) find.invoke(null, x, y, z);
					shape.find(x, y, z, spot);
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
