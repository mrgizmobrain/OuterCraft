package dev.outercraft.lod;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;

import org.junit.jupiter.api.Test;

import dev.outercraft.universe.OrbitingPlot;
import dev.outercraft.universe.Universe;
import dev.outercraft.worldgen.AsteroidField;

class AsteroidLodTest {
	private static final Universe UNIVERSE = Universe.forSeed(20261120L, 1.5);

	@Test
	void everyRockHasTheSameTilesOnEachFaceOneAfterAnother() {
		OrbitingPlot plot = UNIVERSE.plots().get(1);
		AsteroidLod model = AsteroidLod.build(plot, AsteroidLod.DETAILED);
		int rocks = AsteroidField.of(plot).rocks().size();
		assertEquals(rocks, model.rocks());
		assertEquals(AsteroidLod.DETAILED * AsteroidLod.DETAILED, model.tilesPerRock());
		assertEquals(6 * rocks * model.tilesPerRock(), model.tileCount());
		assertEquals(model.tileCount() * 4 * 3, model.positions().length);

		for (int color : model.colors()) {
			assertEquals(0xFF, color >>> 24, "opaque");
		}
	}

	/**
	 * Every corner of the model lies on its rock's real surface: a block's length inside it there is
	 * rock, and a block's length outside it there is none (of that rock). From afar the model is the
	 * rock, and close up the model and the blocks agree.
	 */
	@Test
	void theModelFollowsTheGeneratedBlocks() {
		for (OrbitingPlot plot : UNIVERSE.plots().subList(0, 6)) {
			AsteroidField field = AsteroidField.of(plot);
			List<AsteroidField.Rock> rocks = field.rocks();
			AsteroidLod model = AsteroidLod.build(plot, AsteroidLod.DETAILED);
			float[] p = model.positions();
			int checked = 0;

			for (int tile = 0; tile < model.tileCount(); tile++) {
				AsteroidField.Rock rock = rocks.get(tile % model.tilesPerFace() / model.tilesPerRock());
				int v = tile * 4 * 3;
				double dx = p[v] - rock.x(), dy = p[v + 1] - rock.y(), dz = p[v + 2] - rock.z();
				double s = Math.sqrt(dx * dx + dy * dy + dz * dz);
				dx /= s;
				dy /= s;
				dz /= s;
				assertEquals(field.surface(rock, dx, dy, dz), s, 1e-3, "the corner sits on the surface");
				assertNotNull(cell(field, rock, dx, dy, dz, s - 1.2), plot.name() + ": rock just inside the model");
				assertNull(cell(field, rock, dx, dy, dz, s + 1.2), plot.name() + ": nothing just outside the model");
				checked++;
			}

			assertTrue(checked > 1000);
		}
	}

	private static AsteroidField.Material cell(AsteroidField field, AsteroidField.Rock rock, double dx, double dy, double dz, double distance) {
		int x = (int) Math.floor(rock.x() + dx * distance), y = (int) Math.floor(rock.y() + dy * distance), z = (int) Math.floor(rock.z() + dz * distance);
		return field.at(rock, x, y, z, x + 0.5 - rock.x(), y + 0.5 - rock.y(), z + 0.5 - rock.z());
	}

	@Test
	void theCoarseModelIsMuchSmaller() {
		OrbitingPlot plot = UNIVERSE.plots().get(0);
		AsteroidLod coarse = AsteroidLod.build(plot, AsteroidLod.COARSE), detailed = AsteroidLod.build(plot, AsteroidLod.DETAILED);
		assertTrue(coarse.tileCount() * 10 < detailed.tileCount());
		assertEquals(detailed.boundingRadius(), coarse.boundingRadius(), detailed.boundingRadius() * 0.1);
		assertTrue(detailed.boundingRadius() < plot.buildRadius());
		AsteroidLod tiny = AsteroidLod.build(plot, AsteroidLod.TINY);
		assertEquals(coarse.tileCount(), tiny.tileCount() * 4);
		assertEquals(detailed.boundingRadius(), tiny.boundingRadius(), detailed.boundingRadius() * 0.2);
	}
}
