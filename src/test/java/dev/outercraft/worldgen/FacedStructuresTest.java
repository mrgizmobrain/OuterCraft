package dev.outercraft.worldgen;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;

import net.minecraft.world.level.levelgen.structure.BoundingBox;

import dev.outercraft.math.CubeFace;
import dev.outercraft.math.FaceTransform;
import dev.outercraft.universe.BodySpec;
import dev.outercraft.universe.PlanetType;
import dev.outercraft.universe.PlotLayout;
import dev.outercraft.universe.Universe;

class FacedStructuresTest {
	private static final Universe UNIVERSE = Universe.layout();
	private static final BodySpec HOME = UNIVERSE.bodies().getFirst();
	private static final int R = HOME.halfWidth();
	private static final FaceTransform TOP = HOME.faceTransform(CubeFace.POS_Y);
	private static final int GROUND = PlotLayout.SURFACE_Y;

	@Test
	void setsAreSpacedCloser() {
		// Villages: 34 and 8 chunks in the game.
		assertArrayEquals(new int[] {20, 5}, FacedStructures.scaled(34, 8));
		// Never closer than 2, and the separation always under the spacing.
		assertArrayEquals(new int[] {2, 1}, FacedStructures.scaled(2, 1));
		// Sets tried in every chunk (mineshafts, buried treasure) stay so.
		assertArrayEquals(new int[] {1, 0}, FacedStructures.scaled(1, 0));
		assertArrayEquals(new int[] {3, 2}, FacedStructures.scaled(5, 4));
	}

	@Test
	void villagesCloserStill() {
		assertArrayEquals(new int[] {17, 4}, FacedStructures.scaled(34, 8, FacedStructures.VILLAGE_SPACING));
	}

	@Test
	void deepStructuresLessDeepInSmallBodies() {
		// Trial chambers' deepest start (-40, 104 under the ground) in a big body, Cradle's size at 1.5x, and a small moon.
		org.junit.jupiter.api.Assertions.assertEquals(-40, FacedStructures.deepStart(-40, 400));
		org.junit.jupiter.api.Assertions.assertEquals(-40, FacedStructures.deepStart(-40, FacedStructures.FULL_DEPTH_HALF_WIDTH));
		org.junit.jupiter.api.Assertions.assertEquals(64 - 67, FacedStructures.deepStart(-40, 192));
		org.junit.jupiter.api.Assertions.assertEquals(64 - 21, FacedStructures.deepStart(-40, 60));
		// Above the ground, as it was.
		org.junit.jupiter.api.Assertions.assertEquals(90, FacedStructures.deepStart(90, 60));
	}

	@Test
	void someMustBeWhole() {
		assertTrue(FacedStructures.whole("trial_chambers"));
		assertTrue(FacedStructures.whole("mansion"));
		assertTrue(FacedStructures.whole("igloo"));
		assertFalse(FacedStructures.whole("village_plains"));
		assertFalse(FacedStructures.whole("mineshaft"));
	}

	@Test
	void worldsAllow() {
		assertTrue(FacedStructures.allows("village_plains", PlanetType.TEMPERATE, 1.5));
		assertTrue(FacedStructures.allows("ruined_portal", PlanetType.ROCKY_MOON, 1.5));
		assertFalse(FacedStructures.allows("ruined_portal", PlanetType.GAS_GIANT, 1.5));
		assertTrue(FacedStructures.allows("trial_chambers", PlanetType.TEMPERATE, 1.5));
		assertTrue(FacedStructures.allows("trial_chambers", PlanetType.TEMPERATE, 0.25));
		assertFalse(FacedStructures.allows("trial_chambers", PlanetType.TEMPERATE, 2));
		assertTrue(FacedStructures.allows("ancient_city", PlanetType.TEMPERATE, 10));
	}

	private static BoundingBox around(int x, int y, int z, int half, int height) {
		int px = TOP.originX() + x, pz = TOP.originZ() + z;
		return new BoundingBox(px - half, y, pz - half, px + half, y + height, pz + half);
	}

	@Test
	void fitsInsideAFace() {
		// A village-sized box in the middle of the top face, on the ground.
		assertTrue(FacedStructures.fits(UNIVERSE, around(0, GROUND - 4, 0, 40, 20)));
		// Near an edge but inside it.
		assertTrue(FacedStructures.fits(UNIVERSE, around(R - 30, GROUND - 2, 0, 20, 10)));
		// Just over the margin from the seam.
		assertTrue(FacedStructures.fits(UNIVERSE, around(R - 25, GROUND - 2, 0, 20, 10)));
	}

	@Test
	void notAcrossAnEdge() {
		// Over the edge into the next face's ground.
		assertFalse(FacedStructures.fits(UNIVERSE, around(R - 10, GROUND - 2, 0, 20, 10)));
		// Nor up to the seam within the margin.
		assertFalse(FacedStructures.fits(UNIVERSE, around(R - 23, GROUND - 2, 0, 20, 10)));
		// Near a corner.
		assertFalse(FacedStructures.fits(UNIVERSE, around(R - 8, GROUND - 2, R - 8, 12, 10)));
	}

	@Test
	void notTooDeepForItsWedge() {
		// The face's wedge narrows toward the center: a wide box deep down sticks out of it.
		int center = TOP.originY();
		assertFalse(FacedStructures.fits(UNIVERSE, around(0, center + 20, 0, 40, 10)));
		// A small one deep down, well inside, is fine.
		assertTrue(FacedStructures.fits(UNIVERSE, around(0, center + 40, 0, 10, 10)));
	}

	@Test
	void notInSpace() {
		// Space plots are at negative z.
		assertFalse(FacedStructures.fits(UNIVERSE, new BoundingBox(0, 64, -5000, 20, 80, -4980)));
		// Nor out past the body's own plot.
		int plot = PlotLayout.Geometry.of(1).plotSize();
		assertFalse(FacedStructures.fits(UNIVERSE, around(plot / 2 - 5, GROUND, 0, 10, 10)));
	}
}
