package dev.outercraft.compat.shaderpacks;

import org.joml.Matrix3d;
import org.joml.Matrix3dc;
import org.joml.Quaterniond;
import org.joml.Quaterniondc;
import org.joml.Vector3d;
import org.joml.Vector3dc;
import org.jspecify.annotations.Nullable;

/**
 * The turn between the camera's map and the world as a shader pack is given it, from frame to frame. A pack takes the
 * world's y for up in all it does: whether it is day (how high the sun stands over it), its sky, its light from above,
 * its fog, its water. On the ground of a face that is so, and the pack is given the map as it is. In space the map's
 * axes are no one's: a pack had night wherever the star was below them, and lit a planet's day side as by night. There
 * it is given the world turned so that the star stands high, as at noon, and everything else is where it is from
 * it: all it works things out from (its view and shadow matrices, where the camera is) is turned alike.
 *
 * <ul>
 * <li>In space by one of the 24 quarter turns, and moved by whole blocks, so that blocks stay on the pack's grid (packs
 * that light a place by the blocks near it keep a map of them), and by the same one for as long as the star stands high.</li>
 * <li>On the way up over a face, as the time of day goes over to space's noon (SolarTime.up), as far as that.</li>
 * <li>Where the turn has to jump (into a body's space or out of it, or as the star comes over another side of the map) it
 * goes over in {@link #EASE_SECONDS}: a pack's light from above and its day never change at once.</li>
 * </ul>
 *
 * <p>In space the pack is also told that it is very high up ({@link #HIGH}), above whatever fog, clouds or haze it keeps
 * at some height of its world, and on the way up more and more so.
 *
 * <p>It also carries the last frame over whatever has changed since, for packs that take the picture before this one into
 * it (nearly all: for smoother edges, motion blur, light kept from frame to frame): over a cube's edge the camera is in
 * another map from one frame to the next, a quarter turn from the last and far off in the world, and those packs
 * smeared or lost the picture there. A pack is told where the last frame's camera was, and which way it looked, in this
 * frame's world ({@link #cameraBefore}, {@link #fromSteady}), so what stood still stands still.
 *
 * <p>Pure math, so it can be tested alone; the client's PackAxes says each frame where the camera is.
 */
public final class PackTurn {
	/** How high a pack is told the camera is in space, and how far from that it may come to be before it is told so anew. */
	static final double HIGH = 10_000, LOWEST = 6_000, HIGHEST = 16_000;
	/** How long the turn takes to go over where it has to jump. */
	public static final double EASE_SECONDS = 1.5;
	/** How high the star has to stand for a quarter turn to be kept (the sine of its height: 30 degrees; the best is never under 35). */
	static final double STAR_KEPT = 0.5;
	/** How near two turns are to count as going on from one another: 5 degrees apart (as quaternions' product, the cosine of half of it). */
	private static final double SAME = Math.cos(Math.toRadians(5) / 2);
	/** As Iris has it: a camera's place along x and z is given to a pack less whole steps of this, to keep the numbers fine, and anew where it has jumped by more than that. */
	private static final double STEP = 30_000, JUMP = 1_000;

	/** The 24 quarter turns, as matrices of whole numbers and as quaternions. */
	static final Matrix3d[] QUARTERS = new Matrix3d[24];
	private static final Quaterniond[] QUARTER_TURNS = new Quaterniond[24];

	static {
		int[][] orders = {{0, 1, 2}, {0, 2, 1}, {1, 0, 2}, {1, 2, 0}, {2, 0, 1}, {2, 1, 0}};
		int n = 0;

		for (int[] order : orders) {
			for (int signs = 0; signs < 8; signs++) {
				Matrix3d m = new Matrix3d().zero();

				for (int column = 0; column < 3; column++) {
					m.set(column, order[column], (signs >> column & 1) == 0 ? 1 : -1);
				}

				if (m.determinant() > 0) {
					QUARTERS[n] = m;
					QUARTER_TURNS[n++] = new Quaterniond().setFromNormalized(m);
				}
			}
		}
	}

	/** From the map's axes to the pack's: now, as it should be where the camera is, and where it was as it last began to go over. */
	private final Quaterniond turn = new Quaterniond(), wanted = new Quaterniond(), from = new Quaterniond();
	/** {@link #turn} as a matrix: in space, once settled, of whole numbers. */
	private final Matrix3d matrix = new Matrix3d();
	/** From axes that stay the same whichever map the camera is in to the map's. */
	private final Quaterniond steady = new Quaterniond();
	/** The camera in its map, this frame, and the last frame's as a place in this frame's map. */
	private final Vector3d camera = new Vector3d(), before = new Vector3d();
	/** The camera in the pack's world, this frame, and where the last frame's is in it. */
	private final Vector3d told = new Vector3d(), toldBefore = new Vector3d();
	/** In space: what the pack's world is moved by. */
	private final Vector3d offset = new Vector3d();
	/** What the places along x and z are given less (see {@link #STEP}). */
	private final Vector3d shift = new Vector3d();
	private boolean started, turned, settled, easing;
	private double easedFrom;
	private int version;

	/** Nothing is known of the frame before (the first in a world). */
	public void start() {
		started = false;
	}

	/** A frame on the ground of a face, or anywhere else a pack is given the map as it is. */
	public void onGround(Vector3dc at) {
		begin(at);
		turn.identity();
		wanted.identity();
		easing = settled = false;
		end(new Matrix3d(), camera);
	}

	/**
	 * A frame on the way between a face's ground and space.
	 *
	 * @param up which way is up for the time of day there, in the map's axes
	 * @param share how far up it is, 0 at the ground's end and 1 at space's
	 * @param now the time, in seconds
	 */
	public void climbing(Vector3dc at, Vector3dc up, double share, double now) {
		begin(at);
		Quaterniond target = new Quaterniond().rotationTo(up.x(), up.y(), up.z(), 0, 1, 0);
		goOver(target, now);
		// Low down, as it should be there at once, as on the ground.
		target.slerp(turn, Math.min(1, 4 * share), turn);
		settled = false;
		end(new Matrix3d().set(turn), new Vector3d(camera).add(0, HIGH * share * share, 0));
	}

	/**
	 * A frame in space.
	 *
	 * @param star which way the star is, in the map's axes; null where there is none (between the stars): then the turn stays as it is
	 * @param now the time, in seconds
	 */
	public void inSpace(Vector3dc at, @Nullable Vector3dc star, double now) {
		begin(at);
		int quarter = quarter(star, wanted);
		goOver(QUARTER_TURNS[quarter], now);
		Matrix3d matrix = easing ? new Matrix3d().set(turn) : QUARTERS[quarter];

		// Going on from where the pack was told the camera was; once the turn has gone over, moved by whole blocks from then on.
		if (easing || !settled) {
			offset.set(told).sub(matrix.transform(new Vector3d(before)));
			settled = !easing;

			if (settled) {
				offset.set(Math.rint(offset.x), Math.rint(offset.y), Math.rint(offset.z));
			}
		}

		Vector3d place = matrix.transform(new Vector3d(camera)).add(offset);

		if (place.y < LOWEST || place.y > HIGHEST) {
			double more = Math.rint(HIGH - place.y);
			offset.y += more;
			place.y += more;
		}

		end(matrix, place);
	}

	private void begin(Vector3dc at) {
		if (!started) {
			camera.set(at);
			told.set(at);
			started = true;
		}

		before.set(camera);
		camera.set(at);
	}

	private void end(Matrix3dc matrix, Vector3dc place) {
		if (!this.matrix.equals(matrix)) {
			this.matrix.set(matrix);
			turned = !matrix.equals(new Matrix3d(), 0);
			version++;
		}

		told.set(place);
		toldBefore.set(camera).sub(before);
		this.matrix.transform(toldBefore);
		told.sub(toldBefore, toldBefore);
		shift.x = shift(told.x, toldBefore.x, shift.x);
		shift.z = shift(told.z, toldBefore.z, shift.z);
	}

	private static double shift(double place, double before, double shift) {
		return Math.abs(place + shift) > STEP || Math.abs(place - before) > JUMP ? -(place - place % STEP) : shift;
	}

	/** Takes the turn toward what it should be: there at once if that goes on from what it was, over a while from where it is if it has jumped. */
	private void goOver(Quaterniondc to, double now) {
		if (Math.abs(to.dot(wanted)) < SAME) {
			from.set(turn);
			easedFrom = now;
			easing = true;
		}

		wanted.set(to);
		double along = easing ? (now - easedFrom) / EASE_SECONDS : 1;

		if (along >= 1 || along < 0) {
			easing = false;
			turn.set(to);
		} else {
			from.slerp(to, along * along * (3 - 2 * along), turn);
		}
	}

	/**
	 * Which quarter turn: the one that was wanted, while it leaves the star high enough; otherwise of those that put the star
	 * highest, the one nearest to how the turn is.
	 */
	static int quarter(@Nullable Vector3dc star, Quaterniondc wanted) {
		int nearest = 0;

		for (int i = 1; i < QUARTERS.length; i++) {
			if (Math.abs(QUARTER_TURNS[i].dot(wanted)) > Math.abs(QUARTER_TURNS[nearest].dot(wanted))) {
				nearest = i;
			}
		}

		if (star == null || Math.abs(QUARTER_TURNS[nearest].dot(wanted)) > 1 - 1e-9 && height(star, QUARTERS[nearest]) >= STAR_KEPT) {
			return nearest;
		}

		double highest = Math.max(Math.abs(star.x()), Math.max(Math.abs(star.y()), Math.abs(star.z())));
		int best = -1;

		for (int i = 0; i < QUARTERS.length; i++) {
			if (height(star, QUARTERS[i]) >= highest - 1e-9
					&& (best < 0 || Math.abs(QUARTER_TURNS[i].dot(wanted)) > Math.abs(QUARTER_TURNS[best].dot(wanted)) + 1e-9)) {
				best = i;
			}
		}

		return best;
	}

	/** How high a direction in the map stands in the pack's world, turned so. */
	private static double height(Vector3dc direction, Matrix3dc turn) {
		return turn.m01() * direction.x() + turn.m11() * direction.y() + turn.m21() * direction.z();
	}

	/**
	 * The camera has gone from one map into another since the last frame.
	 *
	 * @param turned the turn from the old map's axes to the new one's
	 * @param here a place in the old map, and {@code there} the same in the new
	 */
	public void mapChanged(Matrix3dc turned, Vector3dc here, Vector3dc there) {
		if (!started) {
			return;
		}

		turned.transform(camera.sub(here)).add(there);
		Quaterniond over = new Quaterniond().setFromNormalized(turned), back = new Quaterniond(over).conjugate();
		turn.mul(back).normalize();
		wanted.mul(back).normalize();
		from.mul(back).normalize();
		steady.premul(over).normalize();
		settled = false;
		version++;
	}

	/** Whether the pack's axes are other than the map's. */
	public boolean turned() {
		return turned;
	}

	/** From the map's axes to the pack's. */
	public Matrix3dc turn() {
		return matrix;
	}

	/** Which way is up in the pack's world, in the map's axes. */
	public Vector3d up(Vector3d out) {
		return out.set(matrix.m01, matrix.m11, matrix.m21);
	}

	/** Where the camera is in the pack's world, not less any steps ({@link #shift}). */
	public Vector3dc camera() {
		return told;
	}

	/** Where the last frame's camera is in this frame's world of the pack, likewise. */
	public Vector3dc cameraBefore() {
		return toldBefore;
	}

	/** What a pack is given places along x and z less (added to them), to keep the numbers fine. */
	public Vector3dc shift() {
		return shift;
	}

	/** A place in the map, in the pack's world (as {@link #camera}). */
	public Vector3d place(Vector3dc inMap, Vector3d out) {
		inMap.sub(camera, out);
		return matrix.transform(out).add(told);
	}

	/** From axes that stay the same whichever map the camera is in and however the pack's world is turned, to the pack's. */
	public Matrix3d fromSteady(Matrix3d out) {
		return new Matrix3d().set(steady).mulLocal(matrix, out);
	}

	/** Counts each change of {@link #fromSteady}. */
	public int version() {
		return version;
	}
}
