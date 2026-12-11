package dev.outercraft.api;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.joml.Vector3d;
import org.junit.jupiter.api.Test;

import net.minecraft.core.Direction;
import net.minecraft.world.phys.Vec3;

import dev.outercraft.math.CubeFace;
import dev.outercraft.math.FaceTransform;
import dev.outercraft.universe.BodySpec;
import dev.outercraft.universe.PlotLayout;
import dev.outercraft.universe.SolarTime;
import dev.outercraft.universe.Universe;

/** The public API's answers about places, edges, the star and space. */
class OuterCraftApiTest {
	private static final Universe UNIVERSE = Universe.layout();
	private static final BodySpec HOME = UNIVERSE.home();

	private static Vec3 inMap(CubeFace face, double bx, double by, double bz) {
		Vector3d p = HOME.faceTransform(face).bodyToPlot(new Vector3d(bx, by, bz), new Vector3d());
		return new Vec3(p.x, p.y, p.z);
	}

	private static void assertNear(Vec3 expected, Vec3 actual) {
		assertTrue(expected.distanceTo(actual) < 1e-6, expected + " but was " + actual);
	}

	@Test
	void placeOnTheTopFace() {
		int h = HOME.halfWidth();
		Place place = OuterCraftApi.placeAt(UNIVERSE, inMap(CubeFace.POS_Y, 3, h + 2, -4)).orElseThrow();
		assertEquals(Place.Kind.SURFACE, place.kind());
		assertEquals(HOME.name(), place.body());
		assertEquals(HOME.index(), place.bodyIndex());
		assertEquals(Direction.UP, place.face());
		assertNear(new Vec3(3, h + 2, -4), place.positionInBody());
		assertNear(new Vec3(0, 1, 0), OuterCraftApi.up(UNIVERSE, inMap(CubeFace.POS_Y, 3, h + 2, -4)));
	}

	@Test
	void eachFaceNamedByWhichWayItFaces() {
		int h = HOME.halfWidth();
		assertEquals(Direction.EAST, OuterCraftApi.placeAt(UNIVERSE, inMap(CubeFace.POS_X, h, 0, 0)).orElseThrow().face());
		assertEquals(Direction.NORTH, OuterCraftApi.placeAt(UNIVERSE, inMap(CubeFace.NEG_Z, 0, 0, -h)).orElseThrow().face());
		assertEquals(Direction.DOWN, OuterCraftApi.placeAt(UNIVERSE, inMap(CubeFace.NEG_Y, 0, -h, 0)).orElseThrow().face());
	}

	@Test
	void pastTheEdgeLandsOnTheNeighboringFace() {
		int h = HOME.halfWidth();
		// In the top face's map, five blocks past its east edge and three below the ground's level there.
		Vector3d body = new Vector3d(h + 5, h - 3, 7);
		Crossing crossing = OuterCraftApi.across(UNIVERSE, inMap(CubeFace.POS_Y, body.x, body.y, body.z)).orElseThrow();
		assertTrue(crossing.crossed());
		assertEquals(Direction.EAST, crossing.face());
		assertNear(inMap(CubeFace.POS_X, body.x, body.y, body.z), crossing.position());

		// Directions turn as the maps do: each map's axes taken through the body's.
		FaceTransform top = HOME.faceTransform(CubeFace.POS_Y), east = HOME.faceTransform(CubeFace.POS_X);

		for (Direction direction : Direction.values()) {
			Vector3d v = top.directionToBody(new Vector3d(direction.getStepX(), direction.getStepY(), direction.getStepZ()), new Vector3d());
			east.directionToPlot(v, v);
			assertNear(new Vec3(v.x, v.y, v.z), crossing.turn(new Vec3(direction.getStepX(), direction.getStepY(), direction.getStepZ())));
			assertEquals(Direction.getApproximateNearest(v.x, v.y, v.z), crossing.turn(direction));
		}

		// The top face's up is level on the east face, pointing away from the edge it came over.
		assertEquals(crossing.turn(Direction.UP).getAxis().isHorizontal(), true);
	}

	@Test
	void onTheFaceNothingCrosses() {
		int h = HOME.halfWidth();
		Vec3 position = inMap(CubeFace.POS_Y, h - 1, h, 0);
		Crossing crossing = OuterCraftApi.across(UNIVERSE, position).orElseThrow();
		assertFalse(crossing.crossed());
		assertEquals(Direction.UP, crossing.face());
		assertNear(position, crossing.position());
		assertEquals(Direction.NORTH, crossing.turn(Direction.NORTH));
	}

	@Test
	void starDirectionMatchesTheBodysSky() {
		int h = HOME.halfWidth();

		for (long t = 0; t < 48000; t += 4000) {
			Vec3 star = OuterCraftApi.starDirection(UNIVERSE, t, inMap(CubeFace.POS_Y, 0, h, 0)).orElseThrow();
			assertEquals(1, star.length(), 1e-6);

			// The same star, worked out in the body's turned axes and then in the top face's map.
			Vector3d sun = SolarTime.sunInBody(UNIVERSE, HOME, t, new Vector3d());
			HOME.faceTransform(CubeFace.POS_Y).directionToPlot(sun, sun);
			assertNear(new Vec3(sun.x, sun.y, sun.z), star);
		}
	}

	@Test
	void spaceAroundABody() {
		Vec3 above = new Vec3(PlotLayout.Geometry.of(1).spaceOrigin(0, HOME.index())[0], PlotLayout.Geometry.of(1).spaceOriginY() + 300, PlotLayout.Geometry.of(1).spaceOrigin(0, HOME.index())[2]);
		Place place = OuterCraftApi.placeAt(UNIVERSE, above).orElseThrow();
		assertEquals(Place.Kind.SPACE, place.kind());
		assertEquals(null, place.face());
		assertTrue(OuterCraftApi.across(UNIVERSE, above).isEmpty());
		// Up is away from the body's center.
		assertNear(place.positionInBody().normalize(), OuterCraftApi.up(UNIVERSE, above));
	}
}
