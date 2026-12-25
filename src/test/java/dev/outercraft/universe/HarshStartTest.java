package dev.outercraft.universe;

import java.util.HashSet;
import java.util.List;
import java.util.Random;
import java.util.Set;

import org.joml.Vector3d;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

import dev.outercraft.math.CubeFace;
import dev.outercraft.math.FaceTransform;
import dev.outercraft.worldgen.PlanetClimate;
import dev.outercraft.worldgen.PlanetTerrain;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** Where a world with a harsh start begins (2026-12-25): on a desert planet of a star near home's, by trees, in the morning. */
class HarshStartTest {
	@AfterEach
	void backToTheDefault() {
		Universe.setCurrent(null);
	}

	private static HarshStart.Place place(long seed, double scale, double orbits) {
		Universe home = Universe.forSeed(seed, scale, orbits, SystemGenerator.RULES_CURRENT);
		Universe.setCurrent(home);
		HarshStart.Place place = HarshStart.of(home);
		assertNotNull(place, "a world of seed " + seed + " at " + scale + "x should have a harsh start");
		PlanetTraits world = place.system().traits(place.body());
		Vector3d homesStar = Interstellar.of(home).place(0);
		System.out.printf("Seed %d at %.2fx: %s, half-width %d, %s, air %.2f, face %s at %d, %d; %.0f blocks from home's star%n", seed, scale, place.body().name(), place.body().halfWidth(),
				world.type(), world.airDensity(), place.face(), place.x(), place.z(), Interstellar.of(home).place(place.system().system()).distance(homesStar));
		return place;
	}

	/** Thin air, but not cold to kill, dark for good, or lifeless: and one begins on dry ground with trees about, in the morning. */
	private static void check(HarshStart.Place place) {
		Universe home = Universe.layout();
		PlanetTraits world = place.system().traits(place.body());
		assertTrue(!place.system().isHome(), "another star's");
		assertEquals(PlanetType.Air.THIN, world.air());
		assertTrue(world.dry() && !world.frozen() && !world.lifeless() && !world.has(PlanetTraits.Feature.LOCKED), "a living desert with days and nights");
		assertTrue(HarshStart.near(home, new Random(0)).contains(place.system().system()), "near home");
		PlanetClimate climate = PlanetClimate.of(place.system(), place.body());
		PlanetTerrain terrain = PlanetTerrain.of(place.body());
		assertTrue(HarshStart.wooded(climate, terrain, place.face(), place.x(), place.z()), "trees grow there");
		assertTrue(HarshStart.morning(place.system(), place.body(), place.face(), place.x(), place.z()), "it is morning there");
		// The chunk the game is told is that place's, on that face of that body.
		FaceTransform map = place.body().faceTransform(place.face());
		assertTrue(place.chunk().getMinBlockX() <= map.originX() + place.x() && place.chunk().getMaxBlockX() >= map.originX() + place.x()
				&& place.chunk().getMinBlockZ() <= map.originZ() + place.z() && place.chunk().getMaxBlockZ() >= map.originZ() + place.z(), "the chunk of the place");
		assertEquals(place.body(), home.bodyAt(map.originX() + place.x(), map.originZ() + place.z()));
	}

	@Test
	void everyWorldHasOneAndTheyDiffer() {
		Set<String> bodies = new HashSet<>();
		Set<CubeFace> faces = new HashSet<>();

		for (long seed = 1; seed <= 6; seed++) {
			HarshStart.Place place = place(seed, 1.5, 1);
			check(place);
			bodies.add(place.body().name());
			faces.add(place.face());
		}

		assertTrue(bodies.size() >= 5, "worlds should start in different places: " + bodies);
		assertTrue(faces.size() >= 2, "and on different faces: " + faces);
	}

	@Test
	void worldsOfEverySizeHaveOne() {
		for (double[] size : List.of(new double[] {WorldScale.MIN, 1}, new double[] {1, WorldScale.ORBITS_MIN}, new double[] {4, WorldScale.ORBITS_MAX},
				new double[] {WorldScale.MAX, 1})) {
			check(place(5, size[0], size[1]));
		}
	}

	@Test
	void theSameSeedGivesTheSamePlace() {
		HarshStart.Place first = place(3, 1.5, 1);
		Universe.setCurrent(null);
		HarshStart.Place again = place(3, 1.5, 1);
		assertEquals(first.body(), again.body());
		assertEquals(List.of(first.face(), first.x(), first.z()), List.of(again.face(), again.x(), again.z()));
	}
}
