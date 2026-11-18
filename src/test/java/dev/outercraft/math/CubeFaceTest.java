package dev.outercraft.math;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.HashMap;
import java.util.Map;

import org.joml.Vector3d;
import org.joml.Vector3i;
import org.junit.jupiter.api.Test;

class CubeFaceTest {
	private static final double EPS = 1e-12;

	@Test
	void everyFaceRotationIsProperAndPointsLocalUpOutOfTheFace() {
		for (CubeFace face : CubeFace.values()) {
			assertEquals(1, face.localToBody().determinant(), face + " must not mirror");

			Vector3d up = face.localToBody().apply(new Vector3d(0, 1, 0), new Vector3d());
			assertEquals(face.normalX(), up.x, EPS, face + " normal x");
			assertEquals(face.normalY(), up.y, EPS, face + " normal y");
			assertEquals(face.normalZ(), up.z, EPS, face + " normal z");
		}
	}

	@Test
	void facesCanBeNamedTwoWaysAndKnowTheirOpposite() {
		for (CubeFace face : CubeFace.values()) {
			assertEquals(face, CubeFace.parse(face.friendlyName()));
			assertEquals(face, CubeFace.parse(face.axisLabel().toUpperCase()));
			assertEquals(face.axis(), face.opposite().axis());
			assertEquals(-face.sign(), face.opposite().sign());
		}

		assertEquals(CubeFace.POS_Y, CubeFace.parse("top"));
		assertEquals(CubeFace.NEG_X, CubeFace.parse("-x"));
		assertEquals(null, CubeFace.parse("sideways"));
	}

	@Test
	void mirrorsAreRejected() {
		assertThrows(IllegalArgumentException.class, () -> Rot90.of(0, -1, 1, 1, 2, 1));
		assertThrows(IllegalArgumentException.class, () -> Rot90.of(0, 1, 0, 1, 2, 1));
	}

	@Test
	void inverseUndoesRotationForPointsAndCells() {
		Vector3d p = new Vector3d(3.25, -7.5, 11.125);

		for (CubeFace face : CubeFace.values()) {
			Rot90 r = face.localToBody();
			assertEquals(Rot90.IDENTITY, r.then(r.inverse()), face.toString());

			Vector3d back = r.inverse().apply(r.apply(p, new Vector3d()), new Vector3d());
			assertEquals(0, back.distance(p), EPS, face.toString());

			Vector3i cell = r.applyCell(4, -9, 2, new Vector3i());
			Vector3i cellBack = r.inverse().applyCell(cell.x, cell.y, cell.z, new Vector3i());
			assertEquals(new Vector3i(4, -9, 2), cellBack, face.toString());
		}
	}

	@Test
	void rotatedCellContainsTheRotatedCellCentre() {
		for (CubeFace face : CubeFace.values()) {
			Rot90 r = face.localToBody();

			for (int x = -3; x <= 3; x++) {
				for (int y = -3; y <= 3; y++) {
					for (int z = -3; z <= 3; z++) {
						Vector3i cell = r.applyCell(x, y, z, new Vector3i());
						Vector3d centre = r.apply(new Vector3d(x + 0.5, y + 0.5, z + 0.5), new Vector3d());
						assertEquals(cell.x + 0.5, centre.x, EPS);
						assertEquals(cell.y + 0.5, centre.y, EPS);
						assertEquals(cell.z + 0.5, centre.z, EPS);
					}
				}
			}
		}
	}

	@Test
	void ownerIsTheFaceWithTheLargestCoordinate() {
		assertEquals(CubeFace.POS_Y, CubeFace.owner(1, 5, -2));
		assertEquals(CubeFace.NEG_Y, CubeFace.owner(1, -5, -2));
		assertEquals(CubeFace.POS_X, CubeFace.owner(9, 5, -2));
		assertEquals(CubeFace.NEG_X, CubeFace.owner(-9, 5, -2));
		assertEquals(CubeFace.POS_Z, CubeFace.owner(1, 5, 7));
		assertEquals(CubeFace.NEG_Z, CubeFace.owner(1, 5, -7));
		// Ties: Y beats X beats Z.
		assertEquals(CubeFace.POS_Y, CubeFace.owner(5, 5, 5));
		assertEquals(CubeFace.NEG_X, CubeFace.owner(-5, 1, 5));
	}

	/**
	 * The property the whole six-map design rests on: if every face keeps only the cells it owns, then
	 * together the six maps contain every block cell of the planet exactly once.
	 */
	@Test
	void sixFaceMapsPartitionEveryCellExactlyOnce() {
		int n = 7; // covers the planet interior, the surface, and air beyond it
		Map<Vector3i, CubeFace> seen = new HashMap<>();

		for (CubeFace face : CubeFace.values()) {
			// Each face gets a different plot origin, as it will in the real world.
			FaceTransform t = new FaceTransform(face, 1000 * face.ordinal(), -40, 17);

			for (int x = -n; x < n; x++) {
				for (int y = -n; y < n; y++) {
					for (int z = -n; z < n; z++) {
						int px = x + t.originX(), py = y + t.originY(), pz = z + t.originZ();

						if (t.ownsPlotCell(px, py, pz)) {
							Vector3i body = t.plotCellToBody(px, py, pz, new Vector3i());
							CubeFace previous = seen.put(body, face);
							assertEquals(null, previous, "cell " + body + " stored in two maps");
							assertEquals(face, CubeFace.ownerOfCell(body.x, body.y, body.z));

							Vector3i roundTrip = t.bodyCellToPlot(body.x, body.y, body.z, new Vector3i());
							assertEquals(new Vector3i(px, py, pz), roundTrip);
						}
					}
				}
			}
		}

		assertEquals((2 * n) * (2 * n) * (2 * n), seen.size(), "every cell must be stored somewhere");
	}

	@Test
	void topFaceKeepsItsWholeSurfaceLayerAndOwnedCellsAreAPyramid() {
		int r = 8;
		FaceTransform top = new FaceTransform(CubeFace.POS_Y, 0, 0, 0);

		// The full 2R x 2R top layer belongs to the top face, corners included.
		for (int x = -r; x < r; x++) {
			for (int z = -r; z < r; z++) {
				assertTrue(top.ownsPlotCell(x, r - 1, z), "surface cell " + x + "," + z);
			}
		}

		// One layer down, the outermost ring has been handed to the side faces.
		assertTrue(top.ownsPlotCell(r - 2, r - 2, 0));
		assertTrue(!top.ownsPlotCell(r - 1, r - 2, 0));
		// Above the surface the region flares outwards at 45 degrees.
		assertTrue(top.ownsPlotCell(r + 3, r + 3, 0));
		assertTrue(!top.ownsPlotCell(r + 4, r + 3, 0));
	}

	@Test
	void walkingOffTheTopEdgeLandsOnTheSideFaceWithRotatedVelocity() {
		int r = 16;
		// Both maps put the planet centre at y = 64 - r so the surface is at y = 64, like the real layout.
		FaceTransform top = new FaceTransform(CubeFace.POS_Y, 0, 64 - r, 0);
		FaceTransform side = new FaceTransform(CubeFace.POS_X, 5000, 64 - r, 0);

		// Standing on the top face, half a block past its +X edge, feet on the surface plane.
		Vector3d onTop = new Vector3d(r + 0.5, 64, 3);
		Vector3d body = top.plotToBody(onTop, new Vector3d());
		assertEquals(CubeFace.POS_X, CubeFace.owner(body.x, body.y, body.z), "past the edge the side face takes over");

		Vector3d onSide = top.plotToPlot(side, onTop, new Vector3d());
		// Half a block above the side face's surface, right at that face's edge nearest the top face.
		assertEquals(64.5, onSide.y, EPS);
		assertEquals(side.originX() - r, onSide.x, EPS);
		assertEquals(3, onSide.z, EPS);

		// Walking "east" on the top face becomes moving "up" in the side face's map, so gravity there
		// pulls the player straight back towards the side face.
		Vector3d velocity = top.rotationTo(side).apply(new Vector3d(1, 0, 0), new Vector3d());
		assertEquals(0, velocity.distance(0, 1, 0), EPS);
		// And what was "down" on top is now "sideways, away from the edge".
		Vector3d down = top.rotationTo(side).apply(new Vector3d(0, -1, 0), new Vector3d());
		assertEquals(0, down.distance(1, 0, 0), EPS);
	}

	@Test
	void goingAroundTheCubeReturnsToTheStart() {
		FaceTransform[] loop = {
				new FaceTransform(CubeFace.POS_Y, 0, 10, 0),
				new FaceTransform(CubeFace.POS_X, 4096, 10, 0),
				new FaceTransform(CubeFace.NEG_Y, 8192, 10, 0),
				new FaceTransform(CubeFace.NEG_X, 12288, 10, 0),
		};

		Vector3d start = new Vector3d(1.5, 80.25, -6.75);
		Vector3d p = new Vector3d(start);
		Rot90 total = Rot90.IDENTITY;

		for (int i = 0; i < loop.length; i++) {
			FaceTransform from = loop[i];
			FaceTransform to = loop[(i + 1) % loop.length];
			from.plotToPlot(to, p, p);
			total = total.then(from.rotationTo(to));

			if (i < loop.length - 1) {
				assertNotEquals(Rot90.IDENTITY, total, "partway round the view must be rotated");
			}
		}

		assertEquals(0, p.distance(start), EPS);
		assertEquals(Rot90.IDENTITY, total);
	}
}
