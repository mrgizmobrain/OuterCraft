package dev.outercraft.compat.shaderpacks;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.Random;

import org.joml.Matrix3d;
import org.joml.Quaterniond;
import org.joml.Vector3d;
import org.junit.jupiter.api.Test;

/** The world as a shader pack is given it: right on the ground, the star high in space, nothing jumping where maps change. */
class PackTurnTest {
	private static final double FRAME = 1 / 60.0;

	private static Vector3d direction(Random random) {
		return new Vector3d(random.nextGaussian(), random.nextGaussian(), random.nextGaussian()).normalize();
	}

	private static Quaterniond turn(Random random) {
		return new Quaterniond(random.nextGaussian(), random.nextGaussian(), random.nextGaussian(), random.nextGaussian()).normalize();
	}

	private static double starHeight(PackTurn pack, Vector3d star) {
		return pack.turn().transform(new Vector3d(star)).y;
	}

	private static boolean onTheGrid(PackTurn pack) {
		Matrix3d turn = new Matrix3d(pack.turn());

		for (int column = 0; column < 3; column++) {
			for (int row = 0; row < 3; row++) {
				if (turn.get(column, row) != Math.rint(turn.get(column, row))) {
					return false;
				}
			}
		}

		// A block's corner in the map is a block's corner in the pack's world.
		Vector3d corner = pack.place(new Vector3d(17, -4, 230), new Vector3d());
		return new Vector3d(Math.rint(corner.x), Math.rint(corner.y), Math.rint(corner.z)).distance(corner) < 1e-6;
	}

	@Test
	void there_are_24_quarter_turns() {
		for (int i = 0; i < 24; i++) {
			assertEquals(1, PackTurn.QUARTERS[i].determinant(), 0);

			for (int j = 0; j < i; j++) {
				assertFalse(PackTurn.QUARTERS[i].equals(PackTurn.QUARTERS[j]));
			}
		}
	}

	@Test
	void on_the_ground_a_pack_is_given_the_map_as_it_is() {
		PackTurn pack = new PackTurn();
		Vector3d at = new Vector3d(21_170_328.5, 70.62, -4_000_017.25);
		pack.onGround(at);
		Vector3d next = new Vector3d(at).add(0.1, 0.02, -0.3);
		pack.onGround(next);
		assertFalse(pack.turned());
		assertEquals(0, pack.camera().distance(next), 0);
		assertEquals(0, pack.cameraBefore().distance(at), 1e-8);
		// As Iris has it: less whole steps of 30,000.
		assertEquals(21_170_328.6 % 30_000, pack.camera().x() + pack.shift().x(), 1e-6);
		assertEquals(-4_000_017.55 % 30_000, pack.camera().z() + pack.shift().z(), 1e-6);
	}

	/** What a pack works out for motion blur and the like: where a place was on the last frame's screen, from what it is given in this one. */
	private static void check_the_frame_before(PackTurn pack, Matrix3d viewBefore, Vector3d cameraBefore, Vector3d placeBefore, Matrix3d givenBefore, Vector3d placeNow) {
		Vector3d really = viewBefore.transform(new Vector3d(placeBefore).sub(cameraBefore));
		// The matrix of the frame before as the client's hook gives it: kept from steady axes, now from the pack's as they are.
		Matrix3d previous = new Matrix3d(givenBefore).mul(pack.fromSteady(new Matrix3d()).transpose());
		Vector3d worked = previous.transform(pack.place(placeNow, new Vector3d()).sub(pack.cameraBefore()));
		assertEquals(0, really.distance(worked), 1e-6);
	}

	@Test
	void what_stood_still_stands_still_over_an_edge_and_into_space() {
		Random random = new Random(5);

		for (int run = 0; run < 200; run++) {
			PackTurn pack = new PackTurn();
			Vector3d camera = new Vector3d(1000 + random.nextInt(100), 70, -500), place = new Vector3d(camera).fma(20, direction(random));
			Matrix3d view = new Matrix3d().set(turn(random)), given = null;
			Vector3d star = direction(random);
			int way = run % 4;

			for (int frame = 0; frame < 60; frame++) {
				Vector3d cameraBefore = new Vector3d(camera), placeBefore = new Vector3d(place);
				Matrix3d viewBefore = new Matrix3d(view);

				// Into another map now and then: a quarter turn over an edge, any turn between a face and space.
				if (frame % 13 == 12) {
					Matrix3d over = way == 0 ? new Matrix3d(PackTurn.QUARTERS[random.nextInt(24)]) : new Matrix3d().set(turn(random));
					Vector3d there = new Vector3d(random.nextInt(30_000_000), 80, random.nextInt(30_000_000));
					pack.mapChanged(over, camera, there);
					over.transform(place.sub(camera)).add(there);
					over.transform(star);
					camera.set(there);
					view.mul(new Matrix3d(over).transpose());
				}

				camera.fma(0.2, direction(random));
				view.rotateLocalX(0.01).rotateLocalY(0.02);

				if (way == 0 || way == 3 && frame < 20) {
					pack.onGround(camera);
				} else if (way == 1 || way == 3 && frame < 40) {
					double share = frame / 60.0;
					pack.climbing(camera, new Vector3d(0, 1 - share, 0).fma(share, star).normalize(), share, frame * FRAME);
				} else {
					pack.inSpace(camera, star, frame * FRAME);
				}

				if (given != null) {
					check_the_frame_before(pack, viewBefore, cameraBefore, placeBefore, given, place);
				}

				// (view times the turn undone, as the pack is given it, times from steady axes: the view from steady axes.)
				given = new Matrix3d(view).mul(new Matrix3d(pack.turn()).transpose()).mul(pack.fromSteady(new Matrix3d()));
			}
		}
	}

	@Test
	void in_space_the_star_stands_high_and_blocks_are_on_the_grid() {
		Random random = new Random(7);

		for (int run = 0; run < 300; run++) {
			PackTurn pack = new PackTurn();
			Vector3d star = direction(random), axis = direction(random), camera = new Vector3d(5_000_000, 300, 7_000_000);
			boolean settled = false;

			// Going round the star's sky once in a while, as on a station.
			for (int frame = 0; frame < 3000; frame++) {
				star.rotateAxis(2 * Math.PI / 3000, axis.x, axis.y, axis.z);
				camera.fma(3, direction(random));
				double before = pack.camera().y();
				pack.inSpace(camera, star, frame * FRAME);

				if (settled) {
					assertTrue(starHeight(pack, star) > 0.35, "the star at " + starHeight(pack, star));
				}

				if (frame > 100 && onTheGrid(pack)) {
					settled = true;
				}

				assertTrue(pack.camera().y() >= PackTurn.LOWEST && pack.camera().y() <= PackTurn.HIGHEST, "told " + pack.camera().y() + " after " + before);
			}

			assertTrue(settled);
		}
	}

	@Test
	void in_space_the_turn_stays_while_the_star_stays_high() {
		PackTurn pack = new PackTurn();
		Vector3d star = new Vector3d(0.6, 0.5, 0.62).normalize(), camera = new Vector3d(100, 100, 100);

		for (int frame = 0; frame < 200; frame++) {
			pack.inSpace(camera, star, frame * FRAME);
		}

		assertTrue(onTheGrid(pack));
		Matrix3d turn = new Matrix3d(pack.turn());
		// The star now nearer another axis, but still high over this one: nothing changes.
		star.set(0.58, 0.64, 0.6).normalize();

		for (int frame = 200; frame < 400; frame++) {
			pack.inSpace(camera, star, frame * FRAME);
			assertEquals(turn, new Matrix3d(pack.turn()));
		}
	}

	@Test
	void up_goes_over_a_little_at_a_time_from_the_ground_into_space() {
		Random random = new Random(11);

		for (int run = 0; run < 200; run++) {
			PackTurn pack = new PackTurn();
			Vector3d star = direction(random);
			Matrix3d faceToSpace = new Matrix3d().set(turn(random));
			Vector3d camera = new Vector3d(4000, 70, 4000), up = new Vector3d(0, 1, 0);
			// Which way is up in the pack's world, in axes that stay the same.
			Vector3d last = null;
			boolean inSpace = false;

			for (int frame = 0; frame < 1500; frame++) {
				double share = frame / 1000.0;
				share = share * share * (3 - 2 * share);

				if (frame == 1000) {
					Vector3d there = new Vector3d(-9_000_000, 800, 30);
					pack.mapChanged(faceToSpace, camera, there);
					camera.set(there);
					faceToSpace.transform(star);
					inSpace = true;
				}

				camera.y += 0.1;

				if (frame == 0) {
					pack.onGround(camera);
				} else if (!inSpace) {
					up.set(0, 1 - share, 0).fma(share, star).normalize();
					pack.climbing(camera, up, share, frame * FRAME);
				} else {
					pack.inSpace(camera, star, frame * FRAME);
				}

				Vector3d now = pack.fromSteady(new Matrix3d()).transpose().transform(new Vector3d(0, 1, 0));

				// (By night the time of day goes over to noon itself, faster than this, where the star is nearly straight below.)
				if (last != null && (inSpace || star.y > -0.7)) {
					assertTrue(now.angle(last) < Math.toRadians(4), "frame " + frame + ": " + Math.toDegrees(now.angle(last)));
				}

				last = now;
			}

			assertTrue(starHeight(pack, star) >= PackTurn.STAR_KEPT);
			assertTrue(onTheGrid(pack));
		}
	}

	@Test
	void coming_down_it_is_right_again_on_the_ground() {
		PackTurn pack = new PackTurn();
		Vector3d star = new Vector3d(0.3, -0.8, 0.5).normalize(), camera = new Vector3d(100, 900, 100);

		for (int frame = 0; frame < 200; frame++) {
			pack.inSpace(camera, star, frame * FRAME);
		}

		assertTrue(pack.turned());

		for (int frame = 200; frame <= 400; frame++) {
			double share = 1 - (frame - 200) / 200.0;
			pack.climbing(camera, new Vector3d(0, 1 - share, 0).fma(share, star).normalize(), share, frame * FRAME);
		}

		pack.onGround(camera);
		assertFalse(pack.turned());
		assertEquals(0, pack.camera().distance(camera), 0);
	}
}
