package dev.outercraft.client.round;

import org.joml.Matrix3d;
import org.joml.Matrix4fc;
import org.joml.Vector3d;

import net.minecraft.world.phys.Vec3;

import dev.outercraft.math.CubeFace;
import dev.outercraft.round.RoundPicture;
import dev.outercraft.round.RoundShape;
import dev.outercraft.round.Upright;

/**
 * What can be seen, in one view of one frame, of a planet drawn as a ball: by the balls round its sections and the like
 * ({@link RoundBounds}), which stay as they are while the view goes round them. Neither what is out of the view, nor what is under
 * the horizon.
 */
public final class RoundSight implements RoundBounds.Test {
	private final RoundView view;
	/** The view's four sides, from the ball's middle in its own axes and size, each way in and how far in (blocks as they are at the feet); and the same for places as they are, round the camera. */
	private final float[] sides = new float[16], flat = new float[16];
	/** How much of the ball there is, and how much bigger things are drawn than on the ball in its own size. */
	private final float amount, bigger;
	/** How far from where the ball has them things are drawn, at most ({@link Upright}): as they are drawn, and in the ball's own size. */
	private final float aside, asideOnBall;
	private final RoundHorizon horizon;
	private final RoundShape.Spot spot = new RoundShape.Spot();

	/** @param cull from places round the camera in its map's axes to the view's clip space */
	RoundSight(RoundView view, Matrix4fc cull) {
		this.view = view;
		this.horizon = view.horizon();
		RoundPicture picture = view.picture();
		this.amount = (float) picture.amount();
		this.bigger = (float) (1 / picture.size());
		this.aside = picture.upright() == null ? 0 : (float) picture.upright().most();
		this.asideOnBall = aside / bigger;
		Matrix3d mapToBody = new Matrix3d(view.mapToBody());
		// Where the ball's middle is drawn from the eye, in the body's axes.
		Vector3d middle = picture.laid().transform(new Vector3d(picture.drawnFeet()).negate()).add(picture.feet()).sub(view.eye()), way = new Vector3d();

		for (int i = 0; i < 4; i++) {
			float sign = (i & 1) == 0 ? 1 : -1;
			boolean across = i < 2;
			double x = cull.m03() + sign * (across ? cull.m00() : cull.m01()), y = cull.m13() + sign * (across ? cull.m10() : cull.m11()),
					z = cull.m23() + sign * (across ? cull.m20() : cull.m21()), in = cull.m33() + sign * (across ? cull.m30() : cull.m31()), length = Math.sqrt(x * x + y * y + z * z);
			flat[i * 4] = (float) (x / length);
			flat[i * 4 + 1] = (float) (y / length);
			flat[i * 4 + 2] = (float) (z / length);
			flat[i * 4 + 3] = (float) (in / length);
			mapToBody.transform(way.set(x, y, z).div(length));
			sides[i * 4 + 3] = (float) (in / length + way.dot(middle));
			picture.laid().transformTranspose(way);
			sides[i * 4] = (float) way.x;
			sides[i * 4 + 1] = (float) way.y;
			sides[i * 4 + 2] = (float) way.z;
		}
	}

	/** Whether what is drawn is only partly on the ball ({@link RoundPicture#amount}). */
	public boolean partly() {
		return amount < 1;
	}

	/** How much of a ball as it is drawn is in view. */
	@Override
	public int seen(float x, float y, float z, float out, float fromX, float fromY, float fromZ, float flatOut) {
		float reach = out * bigger + aside, onBall = out + asideOnBall;
		boolean all = true;

		if (amount < 1) {
			reach = reach * amount + flatOut * (1 - amount);
		}

		for (int i = 0; i < 16; i += 4) {
			float in = sides[i] * x + sides[i + 1] * y + sides[i + 2] * z + sides[i + 3];

			if (amount < 1) {
				in = in * amount + (flat[i] * fromX + flat[i + 1] * fromY + flat[i + 2] * fromZ + flat[i + 3]) * (1 - amount);
			}

			if (in < -reach) {
				return NONE;
			}

			all &= in >= reach;
		}

		return horizon.hides(x, y, z, onBall) ? NONE : all && horizon.clears(x, y, z, onBall) ? ALL : SOME;
	}

	/** Whether a section of a face's map may be in view. */
	public boolean seesSection(CubeFace face, int x, int y, int z) {
		long ball = view.bounds().ball(face, 0, x, y, z);
		return partly() || sees(view.bounds().x(ball), view.bounds().y(ball), view.bounds().z(ball), RoundBounds.out(ball), 0, 0, 0, 0);
	}

	/** How much of a box in the camera's map is: a creature's, a section's, or that of a cube of 2, 4 and more of them each way. */
	public int seenOf(double minX, double minY, double minZ, double maxX, double maxY, double maxZ) {
		double across = maxX - minX;
		CubeFace face = view.frame().face();

		if (face == null || across < 16 || across != maxY - minY || across != maxZ - minZ) {
			return seesPlace((minX + maxX) / 2, (minY + maxY) / 2, (minZ + maxZ) / 2, Math.sqrt(across * across + (maxY - minY) * (maxY - minY) + (maxZ - minZ) * (maxZ - minZ)) / 2)
					? SOME : NONE;
		}

		int size = Integer.numberOfTrailingZeros((int) across >> 4);

		if (size >= RoundBounds.LEVELS) {
			return SOME;
		}

		RoundBounds bounds = view.bounds();
		long ball = bounds.ball(face, size, (int) Math.floor(minX / 16), (int) Math.floor(minY / 16), (int) Math.floor(minZ / 16));
		Vec3 camera = view.camera();
		return seen(bounds.x(ball), bounds.y(ball), bounds.z(ball), RoundBounds.out(ball), (float) ((minX + maxX) / 2 - camera.x), (float) ((minY + maxY) / 2 - camera.y),
				(float) ((minZ + maxZ) / 2 - camera.z), (float) (across * 0.875 + 2));
	}

	/** Whether what is within so many blocks of a place in the universe's maps may be in view. */
	public boolean seesPlace(double x, double y, double z, double out) {
		Vector3d from = view.fromCamera(x, y, z);

		if (from == null) {
			return false;
		}

		Vector3d at = view.mapToBody().transform(from, new Vector3d()).add(view.eye());
		RoundShape shape = view.picture().shape();
		shape.find(at.x, at.y, at.z, spot);
		// (High up things are drawn bigger than on the ground.)
		double bigger = Math.max(1, spot.at.length() / (RoundShape.BALL * shape.halfWidth()));
		return sees((float) spot.at.x, (float) spot.at.y, (float) spot.at.z, (float) (out * bigger * 1.2 + 0.5), (float) from.x, (float) from.y, (float) from.z, (float) out);
	}

	/** {@link #sees(float, float, float, float, float, float, float, float)} for one given as {@link RoundBounds#ball(CubeFace, float[])} gives it. */
	public boolean sees(float[] ball) {
		return partly() || sees(ball[0], ball[1], ball[2], ball[3], 0, 0, 0, 0);
	}
}
