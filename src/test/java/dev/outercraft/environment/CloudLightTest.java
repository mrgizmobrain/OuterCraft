package dev.outercraft.environment;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

import org.joml.Vector3d;
import org.junit.jupiter.api.Test;

import dev.outercraft.compat.shaderpacks.PackSourcePatches;

class CloudLightTest {
	private static final double HALF = 192, OUT = 260, NIGHT_SIDE = 0.1;

	@Test
	void cloudsLookAlikeFromBothSidesOfAnEdge() {
		// The star over the top, a little toward the east.
		Vector3d sun = new Vector3d(-0.2, 0.9, 0.1).normalize();
		double top = CloudLight.byTheGame(sun.y), east = CloudLight.byTheGame(sun.x);
		CloudLight fromTop = CloudLight.against(top, sun, HALF, 0, NIGHT_SIDE), fromEast = CloudLight.against(east, sun, HALF, 0, NIGHT_SIDE);

		for (double[] p : new double[][] {{0, OUT, 0}, {OUT, OUT, 0}, {OUT, 0, 0}, {OUT, 200, 30}, {0, -OUT, 0}}) {
			assertEquals(fromTop.at(p[0], p[1], p[2]) * top, fromEast.at(p[0], p[1], p[2]) * east, 1e-9);
		}

		assertEquals(1, fromTop.at(0, OUT, 0), 1e-9, "over the camera's own face, as the game has them");
		assertEquals(1, fromEast.at(OUT, 0, 0), 1e-9);
	}

	@Test
	void theyDarkenAlongTheLayerWithoutAStep() {
		Vector3d sun = new Vector3d(-0.35, 0.92, 0).normalize();

		for (double space : new double[] {0, 0.5, 1}) {
			CloudLight light = CloudLight.against(1, sun, HALF, space, NIGHT_SIDE);
			double last = light.at(0, OUT, 0);

			// Along the top, over its east edge and down the side.
			for (int step = 1; step <= 4 * OUT; step++) {
				double x = Math.min(step / 2.0, OUT), y = OUT - Math.max(0, step / 2.0 - OUT), now = light.at(x, y, 0);
				assertTrue(Math.abs(now - last) < 0.03, "a step of " + (now - last) + " at " + x + ", " + y);
				last = now;
			}

			assertEquals(light.at(OUT, 0, 0), last, 1e-9);
			assertTrue(last < 0.8 * light.at(0, OUT, 0));
		}
	}

	@Test
	void theyShineFromTheNightSideAndAreDarkFromSpaceOverTheNight() {
		Vector3d sun = new Vector3d(0, -1, 0);
		assertEquals(CloudLight.BRIGHTEST, CloudLight.against(CloudLight.byTheGame(-1), sun, HALF, 0, NIGHT_SIDE).at(0, -OUT, 0), 1e-9);
		assertEquals(NIGHT_SIDE, CloudLight.against(1, sun, HALF, 1, NIGHT_SIDE).at(0, OUT, 0), 1e-9);
		assertEquals(1, CloudLight.against(1, sun, HALF, 1, NIGHT_SIDE).at(0, -OUT, 0), 1e-9);
		assertEquals(1, CloudLight.EVEN.at(OUT, 0, 0), 1e-9);
		assertEquals(0.05 + 0.8, CloudLight.fromSpace(sun, HALF, 0.05, 0.8).at(0, -OUT, 0), 1e-9);
	}

	/** The shaders' own numbers for the game's dawn are the ones here. */
	@Test
	void theShadersAreOfTheSameMind() throws IOException {
		String dawn = "clamp((height + " + -CloudLight.FROM + ") / " + Math.round((CloudLight.TO - CloudLight.FROM) * 1000) / 1000.0 + ", 0.0, 1.0)", brightest = "max(height, 0.0), " + CloudLight.BRIGHTEST + ");";

		for (String shader : List.of(Files.readString(Path.of(System.getProperty("outercraft.project"), "src/client/resources/assets/outercraft/shaders/core/cloud_shell.vsh")),
				PackSourcePatches.patch("gbuffers_clouds", "varying vec4 color;\nvoid main() {\n\tcolor = gl_Color;\n\tgl_Position = ftransform();\n}\n"))) {
			assertTrue(shader.contains(dawn) && shader.contains(brightest), shader);
		}
	}
}
