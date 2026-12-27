package dev.outercraft.universe;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.joml.Vector3i;
import org.junit.jupiter.api.Test;

import net.minecraft.world.phys.Vec3;

import dev.outercraft.math.CubeFace;
import dev.outercraft.math.FaceTransform;

class SeamsTest {
	private static final BodySpec HOME = Universe.layout().home();
	private static final int R = HOME.halfWidth();
	private static final FaceTransform TOP = HOME.faceTransform(CubeFace.POS_Y);
	private static final FaceTransform EAST = HOME.faceTransform(CubeFace.POS_X);

	@Test
	void everyCellAroundAnEdgeMayHoldABlockInExactlyOneMap() {
		Vector3i plot = new Vector3i();

		for (int bx = R - 4; bx <= R + 4; bx++) {
			for (int by = R - 4; by <= R + 4; by++) {
				for (int bz = -2; bz <= 2; bz++) {
					int owners = 0;

					for (CubeFace face : CubeFace.values()) {
						HOME.faceTransform(face).bodyCellToPlot(bx, by, bz, plot);

						if (Seams.ownsCell(plot.x, plot.y, plot.z)) {
							owners++;
						}
					}

					assertEquals(1, owners, "cell " + bx + "," + by + "," + bz);
				}
			}
		}
	}

	@Test
	void cellsOutsideAnyPlanetAreNotRestricted() {
		assertTrue(Seams.ownsCell(-500, 70, -500));
	}

	@Test
	void sameFaceNeedsNoConversion() {
		assertNull(Seams.between(TOP.originX(), 70, TOP.originZ(), TOP.originX() + 5, 70, TOP.originZ() - 5));
		Vec3 p = new Vec3(TOP.originX() + 1.5, 70, TOP.originZ() + 2.5);
		assertSame(p, Seams.mapInto(p, TOP.originX() + 9, 70, TOP.originZ()));
	}

	@Test
	void differentPlanetsNeedNoConversion() {
		FaceTransform moon = Universe.layout().body(1).faceTransform(CubeFace.POS_X);
		assertNull(Seams.between(TOP.originX(), 70, TOP.originZ(), moon.originX(), 70, moon.originZ()));
	}

	@Test
	void aPointJustPastTheTopEdgeIsJustAboveTheEastFace() {
		// Half a block beyond the top face's +X edge, one block below its surface level...
		Vec3 inTop = new Vec3(TOP.originX() + R + 0.5, PlotLayout.SURFACE_Y - 1, TOP.originZ() + 3.25);
		Seams.Pair pair = Seams.between(inTop, new Vec3(EAST.originX(), 0, EAST.originZ()));
		assertNotNull(pair);
		Vec3 inEast = pair.map(inTop);
		// ...is half a block above the east face's ground, one block in from its edge.
		assertEquals(PlotLayout.SURFACE_Y + 0.5, inEast.y, 1e-9);
		assertEquals(R - 1, Math.abs(inEast.x - EAST.originX()), 1e-9);
		// And converting back returns to the start.
		Vec3 back = Seams.mapInto(inEast, inTop.x, inTop.y, inTop.z);
		assertEquals(0, back.distanceTo(inTop), 1e-9);
		// "Down" on the top face points sideways on the east face.
		assertEquals(0, pair.rotate(new Vec3(0, -1, 0)).y, 1e-9);
	}

	@Test
	void aPairIsOfFacesUnlessOneIsSpace() {
		Vec3 onTop = new Vec3(TOP.originX(), 70, TOP.originZ()), onEast = new Vec3(EAST.originX(), 70, EAST.originZ());
		FaceTransform space = HOME.spaceTransform();
		Vec3 above = new Vec3(space.originX(), space.originY() + 3 * R, space.originZ());
		assertTrue(Seams.between(onTop, onEast).isOfFaces());
		assertFalse(Seams.between(onTop, above).isOfFaces());
		assertFalse(Seams.between(above, onEast).isOfFaces());
	}
}
