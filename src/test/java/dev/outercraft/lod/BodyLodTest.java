package dev.outercraft.lod;

import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;

import org.junit.jupiter.api.Test;

import dev.outercraft.math.CubeFace;
import dev.outercraft.universe.BodySpec;
import dev.outercraft.universe.Universe;
import dev.outercraft.worldgen.PlanetTerrain;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class BodyLodTest {
	private static final BodySpec HOME = Universe.forSeed(42).home();
	private static final BodySpec MOON = Universe.forSeed(42).body(1);

	@Test
	void everyFaceIsCoveredByAWholeGridOfTiles() {
		// The moon is small enough for one tile per block; the home planet gets two-block tiles.
		assertEquals(6 * 128 * 128, BodyLod.build(MOON).tileCount());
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

		// The top face comes first and its map uses the body's own axes. Each corner is a grid point of the
		// face (x, r, z) moved out from the center to the ground there: y is its height above the center.
		for (int corner = 0; corner < 128 * 128 * 4; corner += 97) {
			float px = p[corner * 3], py = p[corner * 3 + 1], pz = p[corner * 3 + 2];
			int x = Math.round(px * r / py), z = Math.round(pz * r / py);
			int expected = r + Math.max(terrain.heightAt(x, r, z), PlanetTerrain.SEA_LEVEL_OFFSET);
			assertEquals(expected, py, 1e-3, "height at " + x + ", " + z);
			assertEquals(x * (double) expected / r, px, 1e-3, "x of the corner over " + x + ", " + z);
		}
	}

	/** Every corner on the border of one face's grid is exactly a corner of the neighboring face's grid too, so there are no cracks. */
	@Test
	void neighboringFacesMeetExactlyAtTheEdges() {
		for (BodySpec body : new BodySpec[] {HOME, MOON}) {
			BodyLod model = BodyLod.build(body);
			float[] p = model.positions();
			int n = (int) Math.round(Math.sqrt(model.tilesPerFace()));
			Map<String, Set<Integer>> faces = new HashMap<>();
			int heights = 0;
			float lowest = Float.MAX_VALUE, highest = -Float.MAX_VALUE;

			for (int tile = 0; tile < model.tileCount(); tile++) {
				int face = tile / (n * n), i = tile % (n * n) / n, j = tile % n;

				for (int corner = 0; corner < 4; corner++) {
					int ci = i + (corner >> 1), cj = j + ((corner == 1 || corner == 2) ? 1 : 0);

					if (ci == 0 || ci == n || cj == 0 || cj == n) {
						int at = (tile * 4 + corner) * 3;
						faces.computeIfAbsent((p[at] + 0f) + "," + (p[at + 1] + 0f) + "," + (p[at + 2] + 0f), k -> new HashSet<>()).add(face);
						float height = Math.max(Math.abs(p[at]), Math.max(Math.abs(p[at + 1]), Math.abs(p[at + 2])));
						lowest = Math.min(lowest, height);
						highest = Math.max(highest, height);
						heights++;
					}
				}
			}

			for (Map.Entry<String, Set<Integer>> e : faces.entrySet()) {
				assertTrue(e.getValue().size() >= 2, body.name() + ": the edge corner at " + e.getKey() + " belongs to only one face");
			}

			// And the edges are not all flat any more.
			assertTrue(heights > 0 && highest - lowest >= 3, body.name() + ": the edges should rise and fall, ranged " + lowest + " to " + highest);
		}
	}

	@Test
	void nothingSticksOutPastTheTallestPeakOrDipsBelowTheSea() {
		for (BodySpec body : new BodySpec[] {HOME, MOON}) {
			BodyLod model = BodyLod.build(body);
			float[] p = model.positions();
			int r = body.halfWidth();
			// The sea's level on planets; moons hold no water, and their crater floors go deeper.
			int lowest = PlanetTerrain.of(body).hasSeas() ? PlanetTerrain.SEA_LEVEL_OFFSET : -PlanetTerrain.of(body).maxDepth();

			for (int i = 0; i < p.length; i += 3) {
				float height = Math.max(Math.abs(p[i]), Math.max(Math.abs(p[i + 1]), Math.abs(p[i + 2])));
				assertTrue(height >= r + lowest - 1e-3 && height <= r + PlanetTerrain.of(body).maxRise() + 1e-3, body.name() + " corner at height " + height);
			}

			assertTrue(model.boundingRadius() <= Math.sqrt(3) * (r + PlanetTerrain.of(body).maxRise()));
			assertTrue(model.boundingRadius() >= Math.sqrt(3) * (r + lowest) - 1e-3, "the cube's corners should be in the model");
		}
	}

	@Test
	void landIsGreenAndLakesAreBlue() {
		BodyLod model = BodyLod.build(HOME);
		int green = 0, blue = 0;

		for (int color : model.colors()) {
			assertEquals(0xFF, color >>> 24, "tiles must be opaque");
			int r = (color >> 16) & 0xFF, g = (color >> 8) & 0xFF, b = color & 0xFF;

			if (g > r && g > b) {
				green++;
			} else if (b > r && b > g) {
				blue++;
			}
		}

		assertTrue(green > model.tileCount() / 2, "mostly land");
		assertTrue(blue > 0, "some water");
	}

	@Test
	void changedGroundIsLaidOverTheModel() {
		BodyLod model = BodyLod.build(HOME);
		int n = (int) Math.round(Math.sqrt(model.tilesPerFace())), face = 2;
		// Four tiles in a square, wholly changed to red and 8 blocks higher; one more half changed, not moved.
		int[] square = {tile(n, face, 60, 60), tile(n, face, 60, 61), tile(n, face, 61, 60), tile(n, face, 61, 61)};
		int half = tile(n, face, 90, 90);
		int[] changes = new int[3 * 5];

		for (int k = 0; k < 4; k++) {
			changes[3 * k] = square[k];
			changes[3 * k + 1] = 0xFFFF0000;
			changes[3 * k + 2] = 8;
		}

		changes[12] = half;
		changes[13] = 0x80000000 | 0x0000FF;
		changes[14] = 0;
		BodyLod patched = model.patched(changes);

		assertEquals(0xFFFF0000, patched.colors()[square[0]]);
		int was = model.colors()[half], now = patched.colors()[half];
		assertTrue((now & 0xFF) > (was & 0xFF) && (now & 0xFF) < 0xFF, "a tile half changed should be half way to its new color");
		int[] before = model.colors();
		int changed = 0;

		for (int tile = 0; tile < before.length; tile++) {
			changed += before[tile] != patched.colors()[tile] ? 1 : 0;
		}

		assertEquals(5, changed, "only the changed tiles' colors should change");
		// The model itself is left as it was.
		assertEquals(was, BodyLod.build(HOME).colors()[half]);

		// The corner shared by the four is wholly raised, 8 blocks straight out from the center; the
		// corners round the square partly; corners farther off not at all.
		assertEquals(8, height(patched, square[3], 0) - height(model, square[3], 0), 1e-3);
		double edge = height(patched, square[0], 0) - height(model, square[0], 0);
		assertEquals(2, edge, 1e-3, "a corner of the square's border is shared with three unchanged tiles");
		int far = tile(n, face, 63, 63);
		assertEquals(height(model, far, 0), height(patched, far, 0), 1e-6);
	}

	@Test
	void changesAtAFacesEdgeLeaveItsEdgeWhereItIs() {
		BodyLod model = BodyLod.build(HOME);
		int n = (int) Math.round(Math.sqrt(model.tilesPerFace()));
		int corner = tile(n, 0, 0, 0);
		BodyLod patched = model.patched(new int[] {corner, 0xFF00FF00, 20});

		// The tile's corner at (1, 1) is inside the face and moves; the other three are on its edges and stay, so the faces still meet.
		for (int c = 0; c < 4; c++) {
			double moved = height(patched, corner, c) - height(model, corner, c);
			assertEquals(c == 2 ? 5 : 0, moved, 1e-3, "corner " + c);
		}
	}

	private static int tile(int n, int face, int i, int j) {
		return (face * n + i) * n + j;
	}

	/** How far out from the center one corner of a tile is, as the ground is measured. */
	private static double height(BodyLod model, int tile, int corner) {
		float[] p = model.positions();
		int at = (tile * 4 + corner) * 3;
		return CubeFace.height(p[at], p[at + 1], p[at + 2]);
	}
}
