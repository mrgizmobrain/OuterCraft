package dev.outercraft.galaxy;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.EnumMap;
import java.util.Map;

import org.joml.Vector3d;
import org.junit.jupiter.api.Test;

/** Other galaxies' kinds and sizes (Phase 7f). */
class GalaxyShapeTest {
	private static final long SEED = 12345;

	@Test
	void homeIsHome() {
		assertSame(GalaxyShape.HOME, GalaxyShape.of(SEED, 0));
		assertEquals(Galaxy.RADIUS, GalaxyShape.HOME.radius());
		assertEquals(Galaxy.of(Galaxy.seedFor(1), 1, 1).systems(), Galaxy.of(Galaxy.seedFor(1), 1, 1, GalaxyShape.HOME).systems());
	}

	@Test
	void everyKindComesUpInItsSizes() {
		Map<GalaxyShape.Type, Integer> counts = new EnumMap<>(GalaxyShape.Type.class);

		for (int n = 1; n <= 400; n++) {
			GalaxyShape shape = GalaxyShape.of(SEED, n);
			assertEquals(shape, GalaxyShape.of(SEED, n), "the same every time");
			counts.merge(shape.type(), 1, Integer::sum);
			double[] range = switch (shape.type()) {
				case BARRED_SPIRAL, SPIRAL -> new double[] {8_000, 25_000};
				case ELLIPTICAL -> new double[] {5_000, 30_000};
				case IRREGULAR -> new double[] {2_000, 6_000};
			};
			assertTrue(shape.radius() >= range[0] && shape.radius() <= range[1], n + ": " + shape.type() + " " + shape.radius());
		}

		System.out.println("400 galaxies: " + counts);
		assertTrue(counts.get(GalaxyShape.Type.BARRED_SPIRAL) > 80 && counts.get(GalaxyShape.Type.SPIRAL) > 80);
		assertTrue(counts.get(GalaxyShape.Type.ELLIPTICAL) > 50 && counts.get(GalaxyShape.Type.IRREGULAR) > 50);
	}

	@Test
	void everyKindFillsItsWorldInItsShape() {
		for (GalaxyShape.Type type : GalaxyShape.Type.values()) {
			GalaxyShape shape = first(type);
			long start = System.nanoTime();
			Galaxy galaxy = Galaxy.of(Galaxy.seedFor(7), 1, 1, shape);
			double seconds = (System.nanoTime() - start) / 1e9;
			Map<Galaxy.Kind, Integer> kinds = new EnumMap<>(Galaxy.Kind.class);
			double r = shape.radius();
			int young = 0;

			for (Galaxy.StarSystem s : galaxy.systems()) {
				kinds.merge(s.kind(), 1, Integer::sum);
				young += s.kind().young() ? 1 : 0;
				assertTrue(Math.hypot(s.x(), s.z()) <= r + 1e-6, type + ": within its radius");

				if (type == GalaxyShape.Type.ELLIPTICAL && s.index() > 0) {
					assertTrue(s.y() * s.y() <= shape.flattening() * r * shape.flattening() * r + 1e-6, type + ": within its height");
				}

				if (type == GalaxyShape.Type.IRREGULAR && s.index() > 0) {
					assertTrue(shape.clumping(s.x(), s.z()) > 0.15, type + ": in its lumps");
				}
			}

			double youngShare = (double) young / galaxy.systems().size();
			System.out.printf("%s, %.0f pc: %,d systems in %.2f s, %.0f blocks a parsec, %.1f%% young, %s%n", type, r, galaxy.systems().size(), seconds,
					galaxy.blocksPerParsec(), 100 * youngShare, kinds);
			assertEquals(Galaxy.of(Galaxy.seedFor(7), 1, 1, shape).systems(), galaxy.systems(), "the same every time");
			assertEquals(galaxy.blocksPerParsec(), Galaxy.of(Galaxy.seedFor(7), 1, 1).blocksPerParsec() * Galaxy.RADIUS / r, 1e-9, "fills its world");
			assertTrue(galaxy.systems().size() >= (type == GalaxyShape.Type.IRREGULAR ? 10_000 : 50_000), type + ": " + galaxy.systems().size());
			assertTrue(galaxy.systems().size() <= shape.target());
			// (About 1 on the computer this was written on; far more only if it stopped growing in step with the systems. GitHub's are slow.)
			assertTrue(seconds < 20, type + " took " + seconds + " s");

			switch (type) {
				case ELLIPTICAL -> assertEquals(0, young, "an elliptical has no young stars");
				case IRREGULAR -> assertTrue(youngShare > 0.04, "an irregular is young: " + youngShare);
				default -> assertTrue(young > 0, type + " has young stars on its arms");
			}

			// Its glow from its arrival: an elliptical's is round, a spiral's a band.
			Vector3d at = galaxy.home().position(new Vector3d());
			double up = sum(galaxy.glow(at, new Vector3d(0, 1, 0), 120)), along = sum(galaxy.glow(at, new Vector3d(at).negate().normalize(), 120));
			System.out.printf("  from its arrival: %.3g toward the center, %.3g straight up%n", along, up);
			assertTrue(along > up, type + ": brighter toward its center than up");
		}
	}

	private static GalaxyShape first(GalaxyShape.Type type) {
		for (int n = 1; ; n++) {
			GalaxyShape shape = GalaxyShape.of(SEED, n);

			if (shape.type() == type) {
				return shape;
			}
		}
	}

	private static double sum(double[] light) {
		return light[0] + light[1] + light[2];
	}
}
