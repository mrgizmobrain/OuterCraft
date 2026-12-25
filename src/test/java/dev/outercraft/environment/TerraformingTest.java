package dev.outercraft.environment;

import static dev.outercraft.universe.PlanetType.Air.BREATHABLE;
import static dev.outercraft.universe.PlanetType.Air.GAS;
import static dev.outercraft.universe.PlanetType.Air.NONE;
import static dev.outercraft.universe.PlanetType.Air.THIN;
import static dev.outercraft.universe.PlanetType.Air.TOXIC;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.Map;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

import dev.outercraft.environment.Terraforming.Growth;
import dev.outercraft.text.English;
import dev.outercraft.universe.BodySpec;
import dev.outercraft.universe.PlanetType;
import dev.outercraft.universe.Universe;

/**
 * Terraforming: which worlds can be, how much each needs, their air, rain, cold, clouds and haze by how
 * far along they are, and what growth counts for.
 */
class TerraformingTest {
	private static final Universe UNIVERSE = Universe.forSeed(1, 1.5);

	@AfterEach
	void forget() {
		Terraforming.forget();
	}

	private static BodySpec named(String name) {
		return UNIVERSE.bodies().stream().filter(b -> b.name().equals(name)).findFirst().orElseThrow();
	}

	@Test
	void worldsWithGroundCanBeTerraformed() {
		for (PlanetType type : PlanetType.values()) {
			boolean likeCradle = type == PlanetType.TEMPERATE || type == PlanetType.OCEAN;
			assertEquals(!likeCradle && type != PlanetType.GAS_GIANT, Terraforming.terraformable(type), type.name());
		}

		assertFalse(Terraforming.terraformable((PlanetType) null), "not the star");
	}

	@Test
	void biggerWorldsNeedMoreTrees() {
		// Three trees for every 2,000 square blocks of all six faces (one until 2026-12-21).
		for (BodySpec body : UNIVERSE.bodies()) {
			double across = 2.0 * body.halfWidth();
			assertEquals(Math.max(Terraforming.FEWEST, 3 * 6 * across * across / 2000), Terraforming.treesNeeded(body), 1e-9, body.name());
		}

		// Lumor is 96 across, Cradle 384.
		assertEquals(82.9, Terraforming.treesNeeded(named("Lumor")), 0.1);
		assertEquals(1327, Terraforming.treesNeeded(UNIVERSE.home()), 1);
	}

	@Test
	void airThickensInStages() {
		// Airless worlds: none, thin from 30%, breathable at the end.
		for (PlanetType type : new PlanetType[] {PlanetType.SCORCHED, PlanetType.ROCKY_MOON, PlanetType.ICY_MOON, PlanetType.VOLCANIC_MOON}) {
			assertEquals(NONE, Terraforming.air(type, 0), type.name());
			assertEquals(NONE, Terraforming.air(type, 0.29), type.name());
			assertEquals(THIN, Terraforming.air(type, 0.3), type.name());
			assertEquals(THIN, Terraforming.air(type, 0.99), type.name());
			assertEquals(BREATHABLE, Terraforming.air(type, 1), type.name());
		}

		// A hothouse's poison: thin from 30% as well.
		assertEquals(TOXIC, Terraforming.air(PlanetType.HOTHOUSE, 0.29));
		assertEquals(THIN, Terraforming.air(PlanetType.HOTHOUSE, 0.3));
		assertEquals(BREATHABLE, Terraforming.air(PlanetType.HOTHOUSE, 1));

		// Deserts and frozen worlds are thin from the start.
		for (PlanetType type : new PlanetType[] {PlanetType.DESERT, PlanetType.FROZEN}) {
			assertEquals(THIN, Terraforming.air(type, 0), type.name());
			assertEquals(THIN, Terraforming.air(type, 0.99), type.name());
			assertEquals(BREATHABLE, Terraforming.air(type, 1), type.name());
		}

		// The rest never change.
		for (double progress : new double[] {0, 0.5, 1}) {
			assertEquals(BREATHABLE, Terraforming.air(PlanetType.TEMPERATE, progress));
			assertEquals(BREATHABLE, Terraforming.air(PlanetType.OCEAN, progress));
			assertEquals(GAS, Terraforming.air(PlanetType.GAS_GIANT, progress));
		}
	}

	@Test
	void airAndHazeTurnSmoothlyTowardCradles() {
		for (PlanetType type : PlanetType.values()) {
			if (!Terraforming.terraformable(type)) {
				assertEquals(type.air().density(), Terraforming.density(type, 0.7), 1e-9, type.name());
				continue;
			}

			assertEquals(type.air().density(), Terraforming.density(type, 0), 1e-9, type.name());
			assertEquals(1, Terraforming.density(type, 1), 1e-9, type.name());
			double last = Terraforming.density(type, 0);

			for (int i = 1; i <= 100; i++) {
				double progress = i / 100.0, density = Terraforming.density(type, progress);
				// Thin air thickening, a hothouse's thinning: always toward Cradle's, and once there is any, without a jump.
				assertTrue(Math.abs(density - 1) <= Math.abs(last - 1) + 1e-12, type.name() + " at " + progress);

				if (progress > Terraforming.THIN_AT + 1e-9) {
					assertTrue(Math.abs(density - last) < 0.05, type.name() + " jumps at " + progress);
				}

				last = density;
			}
		}

		// An airless world's first air is thin air.
		assertEquals(0, Terraforming.density(PlanetType.ROCKY_MOON, 0.29));
		assertEquals(PlanetType.Air.THIN.density(), Terraforming.density(PlanetType.ROCKY_MOON, 0.3), 1e-9);

		// A hothouse's haze clears all along; there is none anywhere else.
		assertEquals(1, Terraforming.haze(PlanetType.HOTHOUSE, 0), 1e-9);
		assertEquals(0.5, Terraforming.haze(PlanetType.HOTHOUSE, 0.5), 1e-9);
		assertEquals(0, Terraforming.haze(PlanetType.HOTHOUSE, 1), 1e-9);
		assertEquals(0, Terraforming.haze(PlanetType.DESERT, 0), 1e-9);
	}

	@Test
	void rainColdCloudsAndAnimalsFollowTheAir() {
		// Rain from halfway, on terraformed worlds only.
		assertFalse(Terraforming.wet(PlanetType.DESERT, 0.49));
		assertTrue(Terraforming.wet(PlanetType.DESERT, 0.5));
		assertTrue(Terraforming.wet(PlanetType.ICY_MOON, 0.5));
		assertFalse(Terraforming.wet(PlanetType.TEMPERATE, 1));

		// A frozen world's cold eases, and is gone at the end.
		assertEquals(1, Terraforming.cold(0), 1e-9);
		assertEquals(0.25, Terraforming.cold(0.75), 1e-9);
		assertEquals(0, Cold.perTick(0, 140) * Terraforming.cold(1), 1e-9);

		// Clouds turn toward Cradle's: a desert's few and a hothouse's overcast; an airless world's first air has few.
		assertEquals(CloudShell.clearer(PlanetType.DESERT), CloudShell.clearer(PlanetType.DESERT, 0), 1e-9);
		assertEquals(0, CloudShell.clearer(PlanetType.DESERT, 1), 1e-9);
		assertEquals(CloudShell.clearer(PlanetType.HOTHOUSE) / 2, CloudShell.clearer(PlanetType.HOTHOUSE, 0.5), 1e-9);
		assertEquals(CloudShell.FIRST_AIR, CloudShell.clearer(PlanetType.ROCKY_MOON, Terraforming.THIN_AT), 1e-9);
		assertEquals(0, CloudShell.clearer(PlanetType.ROCKY_MOON, 1), 1e-9);
		assertEquals(CloudShell.clearer(PlanetType.OCEAN), CloudShell.clearer(PlanetType.OCEAN, 1), 1e-9);

		// Animals come only once the air is breathable.
		assertFalse(Terraforming.welcomesAnimals(PlanetType.SCORCHED, 0.99));
		assertTrue(Terraforming.welcomesAnimals(PlanetType.SCORCHED, 1));
		assertFalse(Terraforming.welcomesAnimals(PlanetType.TEMPERATE, 1));
	}

	@Test
	void growthCountsInTrees() {
		assertEquals(1, Growth.TREE.trees());
		assertEquals(4, Growth.BIG_TREE.trees(), "a big tree from four saplings");
		assertEquals(0.01, Growth.CROP.trees(), 1e-12);
		assertEquals(0.01, Growth.BLOOM.trees(), 1e-12);

		// Grass over all the ground a tree stands for counts as that tree, so grass over a whole world takes it a third of the way.
		assertEquals(1, Growth.GRASS.trees() * Terraforming.BLOCKS_PER_TREE, 1e-9);
		BodySpec lumor = named("Lumor");
		assertEquals(Terraforming.treesNeeded(lumor) / Terraforming.TREES_PER_PATCH, 6 * Math.pow(2 * lumor.halfWidth(), 2) * Growth.GRASS.trees(), 1e-6);
	}

	@Test
	void progressIsWhatHasGrownOverWhatIsNeeded() {
		BodySpec lumor = named("Lumor");
		assertEquals(0, Terraforming.progress(lumor));
		assertEquals(NONE, LocalAir.air(lumor));

		Terraforming.heard(Map.of(Terraforming.key(0, lumor.number()), 30.0));
		assertEquals(30 / Terraforming.treesNeeded(lumor), Terraforming.progress(lumor), 1e-9);
		assertEquals(THIN, LocalAir.air(lumor));
		assertTrue(LocalAir.hasAir(lumor));

		Terraforming.heard(Map.of(Terraforming.key(0, lumor.number()), 3000.0));
		assertEquals(1, Terraforming.progress(lumor), 1e-9);
		assertEquals(BREATHABLE, LocalAir.air(lumor));
		assertEquals(1, LocalAir.density(lumor), 1e-9);

		Terraforming.forget();
		assertEquals(NONE, LocalAir.air(lumor));
	}

	@Test
	void eachGalaxysBodiesAreKeptApart() {
		BodySpec lumor = named("Lumor");
		// Home's are kept by their numbers, as they always were; another galaxy's apart, even where its numbers are the same.
		assertEquals(lumor.number(), Terraforming.key(0, lumor.number()));
		assertNotEquals(Terraforming.key(0, lumor.number()), Terraforming.key(2, lumor.number()));
		assertEquals(Integer.toString(lumor.number()), Terraforming.name(Terraforming.key(0, lumor.number())));
		assertEquals("2:" + lumor.number(), Terraforming.name(Terraforming.key(2, lumor.number())));
		assertEquals(Terraforming.key(2, 70001), Terraforming.parse("2:70001"));
		assertEquals(Terraforming.key(0, 5), Terraforming.parse("5"));
		assertNull(Terraforming.parse("two"));

		Terraforming.heard(Map.of(Terraforming.key(2, lumor.number()), 3000.0));
		assertEquals(1, Terraforming.progress(2, lumor), 1e-9);
		assertEquals(0, Terraforming.progress(0, lumor));
		assertEquals(0, Terraforming.progress(lumor), "the galaxy run here is home's");
		Terraforming.forget();
	}

	@Test
	void everyoneHearsOfEachStage() {
		assertNull(Terraforming.news("Lumor", PlanetType.ICY_MOON, 0, 0.2));
		English.load();
		assertEquals("Life on Lumor has given it thin air.", Terraforming.news("Lumor", PlanetType.ICY_MOON, 0.29, 0.3).getString());
		assertEquals("The air life has made on Lumor is thick enough for rain.", Terraforming.news("Lumor", PlanetType.ICY_MOON, 0.49, 0.5).getString());
		assertEquals("Life on Lumor has made its air breathable.", Terraforming.news("Lumor", PlanetType.ICY_MOON, 0.99, 1).getString());
		// A desert's air was thin all along; going back tells nothing.
		assertNull(Terraforming.news("Dune", PlanetType.DESERT, 0.29, 0.31));
		assertNull(Terraforming.news("Lumor", PlanetType.ICY_MOON, 1, 0.2));
	}
}
