package dev.outercraft.universe;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;

import org.joml.Vector3i;
import org.junit.jupiter.api.Test;

import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;

import dev.outercraft.math.CubeFace;
import dev.outercraft.math.FaceTransform;

class SharedCellsTest {
	private static final BodySpec HOME = Universe.layout().bodies().getFirst();
	private static final int R = HOME.halfWidth();

	private static BlockPos inMap(CubeFace face, int bx, int by, int bz) {
		Vector3i at = HOME.faceTransform(face).bodyCellToPlot(bx, by, bz, new Vector3i());
		return new BlockPos(at.x, at.y, at.z);
	}

	@Test
	void holdingIsOwningOrTying() {
		// Exactly on the boundary between +Y and +X: both hold it, +Y owns it.
		assertTrue(CubeFace.holds(CubeFace.POS_Y, 10.5, 10.5, 0.5));
		assertTrue(CubeFace.holds(CubeFace.POS_X, 10.5, 10.5, 0.5));
		assertEquals(CubeFace.POS_Y, CubeFace.owner(10.5, 10.5, 0.5));
		// A little inside +Y's wedge: only +Y.
		assertTrue(CubeFace.holds(CubeFace.POS_Y, 9.5, 10.5, 0.5));
		assertFalse(CubeFace.holds(CubeFace.POS_X, 9.5, 10.5, 0.5));
		assertFalse(CubeFace.holds(CubeFace.NEG_Y, 10.5, 10.5, 0.5));
	}

	@Test
	void aCellOnAnEdgeIsKeptInBothMaps() {
		// The ground's top cell right on the edge between the top and east faces.
		BlockPos owner = inMap(CubeFace.POS_Y, R - 1, R - 1, 3);
		List<Seams.Copy> fromOwner = Seams.copiesOf(owner.getX(), owner.getY(), owner.getZ());
		assertEquals(1, fromOwner.size());
		assertFalse(fromOwner.getFirst().owner());
		assertEquals(inMap(CubeFace.POS_X, R - 1, R - 1, 3), fromOwner.getFirst().pos());
		assertTrue(Seams.shared(owner.getX(), owner.getY(), owner.getZ()));
		assertTrue(Seams.ownsCell(owner.getX(), owner.getY(), owner.getZ()));

		// From the east face's map, the copy: the top face's map owns it.
		BlockPos copy = fromOwner.getFirst().pos();
		List<Seams.Copy> fromCopy = Seams.copiesOf(copy.getX(), copy.getY(), copy.getZ());
		assertEquals(1, fromCopy.size());
		assertTrue(fromCopy.getFirst().owner());
		assertEquals(owner, fromCopy.getFirst().pos());
		assertFalse(Seams.ownsCell(copy.getX(), copy.getY(), copy.getZ()));
		assertTrue(Seams.holdsCell(copy.getX(), copy.getY(), copy.getZ()));
	}

	@Test
	void aCornerCellIsKeptInThree() {
		BlockPos corner = inMap(CubeFace.POS_Y, R - 1, R - 1, R - 1);
		assertEquals(2, Seams.copiesOf(corner.getX(), corner.getY(), corner.getZ()).size());
	}

	@Test
	void cellsOffTheBoundaryAreNotShared() {
		BlockPos inside = inMap(CubeFace.POS_Y, 5, R - 1, 3);
		assertTrue(Seams.copiesOf(inside.getX(), inside.getY(), inside.getZ()).isEmpty());
		assertFalse(Seams.shared(inside.getX(), inside.getY(), inside.getZ()));
		// The next cell out from the boundary, in the east face's map: not its at all.
		BlockPos beyond = inMap(CubeFace.POS_X, R - 2, R - 1, 3);
		assertFalse(Seams.holdsCell(beyond.getX(), beyond.getY(), beyond.getZ()));
	}

	@Test
	void directionsTurnBetweenMaps() {
		FaceTransform top = HOME.faceTransform(CubeFace.POS_Y), east = HOME.faceTransform(CubeFace.POS_X);
		// The top face's up is the body's +Y; in the east face's map that is not up (its up is the body's +X).
		Direction up = SharedCells.turned(Direction.UP, top.rotationTo(east));
		assertTrue(up.getAxis().isHorizontal());
		// And back.
		assertEquals(Direction.UP, SharedCells.turned(up, east.rotationTo(top)));
	}
}
