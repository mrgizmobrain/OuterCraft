package dev.outercraft.lod;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;

import dev.outercraft.math.CubeFace;
import dev.outercraft.universe.BodySpec;
import dev.outercraft.universe.Universe;
import dev.outercraft.worldgen.PlanetTerrain;

class BodyLodTest {
	private static final BodySpec HOME = Universe.forSeed(42).home();
	private static final BodySpec MOON = Universe.forSeed(42).body(1);

	@Test
	void everyFaceIsCoveredByAWholeGridOfTiles() {
		// The moon is small enough for one tile per block; the home planet gets two-block tiles.
		assertEquals(6 * 96 * 96, BodyLod.build(MOON).tileCount());
		BodyLod home = BodyLod.build(HOME);
		assertEquals(6 * 128 * 128, home.tileCount());
		assertEquals(home.tileCount() * 12, home.positions().length);
	}

	@Test
	void theModelFollowsTheRealTerrain() {
		BodyLod model = BodyLod.build(HOME);
		PlanetTerrain terrain = PlanetTerrain.of(HOME);
		int r = HOME.halfWidth();
		float[] p = model.positions();

		// The top face comes first and its map uses the body's own axes, so its corners can be compared
		// with the terrain directly: x and z are the block column, y is the height above the centre.
		for (int corner = 0; corner < 128 * 128 * 4; corner += 97) {
			int x = Math.round(p[corner * 3]), z = Math.round(p[corner * 3 + 2]);
			int offset = terrain.groundOffset(CubeFace.POS_Y, x, z);
			int expected = r + (offset == PlanetTerrain.NO_GROUND ? 0 : Math.max(offset, PlanetTerrain.SEA_LEVEL_OFFSET));
			assertEquals(expected, p[corner * 3 + 1], 1e-3, "height at " + x + ", " + z);
		}
	}

	@Test
	void nothingSticksOutPastTheTallestHillOrDipsBelowTheLakes() {
		for (BodySpec body : new BodySpec[] {HOME, MOON}) {
			BodyLod model = BodyLod.build(body);
			float[] p = model.positions();
			int r = body.halfWidth();

			for (int i = 0; i < p.length; i += 3) {
				float height = Math.max(Math.abs(p[i]), Math.max(Math.abs(p[i + 1]), Math.abs(p[i + 2])));
				assertTrue(height >= r + PlanetTerrain.SEA_LEVEL_OFFSET - 1e-3 && height <= r + body.terrainAmplitude() + 1e-3, body.name() + " corner at height " + height);
			}

			assertTrue(model.boundingRadius() <= Math.sqrt(3) * (r + body.terrainAmplitude()));
			assertTrue(model.boundingRadius() >= Math.sqrt(3) * r - 1, "the cube's corners should be in the model");
		}
	}

	@Test
	void landIsGreenAndLakesAreBlue() {
		BodyLod model = BodyLod.build(HOME);
		int green = 0, blue = 0;

		for (int colour : model.colours()) {
			assertEquals(0xFF, colour >>> 24, "tiles must be opaque");
			int r = (colour >> 16) & 0xFF, g = (colour >> 8) & 0xFF, b = colour & 0xFF;

			if (g > r && g > b) {
				green++;
			} else if (b > r && b > g) {
				blue++;
			}
		}

		assertTrue(green > model.tileCount() / 2, "mostly land");
		assertTrue(blue > 0, "some water");
	}
}
