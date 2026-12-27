package dev.outercraft.client.round;

import org.joml.Vector3dc;

import dev.outercraft.round.RoundShape;

/** What a planet drawn as a ball hides from one place: all that is behind it, past its horizon. In the ball's own coordinates and size. */
public final class RoundHorizon {
	/** From under the ground on: how far one can see through what would be solid ground without caves, blocks. */
	private static final double THROUGH = 128;

	/** The eye, how far it is from the ball's middle, the ball that hides things (0: none), and how the cone of what it covers opens at the eye. */
	private final double eyeX, eyeY, eyeZ, eyeFar, ball, sin, cos, behind;

	/** @param ball how far from the middle what hides things reaches (0, or as far as the eye or farther: nothing is hidden) */
	public RoundHorizon(Vector3dc eye, double ball) {
		this.eyeX = eye.x();
		this.eyeY = eye.y();
		this.eyeZ = eye.z();
		this.eyeFar = eye.length();
		this.ball = eyeFar > ball ? ball : 0;
		this.sin = this.ball / eyeFar;
		this.cos = Math.sqrt(1 - sin * sin);
		this.behind = this.ball * sin;
	}

	/** The ball that is under all of a planet's ground as it is drawn, for so many blocks of it at most below its half-width. */
	public static double underGround(RoundShape shape, double deepest) {
		return RoundShape.BALL * shape.halfWidth() * Math.exp(-(deepest + 8) / shape.halfWidth() / RoundShape.BALL);
	}

	/** How far from the ball's middle all is ground (0: nowhere, for this eye). */
	public double ball() {
		return ball;
	}

	/** Whether nothing of something can be behind it: of what is within {@code out} of a place. */
	public boolean clears(double x, double y, double z, double out) {
		if (ball == 0) {
			return true;
		}

		double toMiddle = -(x * eyeX + y * eyeY + z * eyeZ) / eyeFar;

		// All of it nearer than where the horizon touches that ball; or outside the cone of what the ball covers.
		if (-toMiddle - out > behind) {
			return true;
		}

		double wayX = x - eyeX, wayY = y - eyeY, wayZ = z - eyeZ, along = toMiddle + eyeFar;
		return Math.sqrt(Math.max(wayX * wayX + wayY * wayY + wayZ * wayZ - along * along, 0)) * cos - along * sin > out;
	}

	/** Whether all of something is behind it: what is within {@code out} of a place. */
	public boolean hides(double x, double y, double z, double out) {
		if (ball == 0) {
			return false;
		}

		double toMiddle = -(x * eyeX + y * eyeY + z * eyeZ) / eyeFar;

		// Not past where the horizon touches that ball.
		if (-toMiddle + out > behind) {
			return false;
		}

		double wayX = x - eyeX, wayY = y - eyeY, wayZ = z - eyeZ, away2 = wayX * wayX + wayY * wayY + wayZ * wayZ, along = toMiddle + eyeFar;
		double beside = Math.sqrt(Math.max(away2 - along * along, 0));

		// All of it within the cone of what the ball covers.
		if (beside * cos - along * sin > -out) {
			return false;
		}

		if (x * x + y * y + z * z > (ball + out) * (ball + out)) {
			return true;
		}

		// In the ground: how far the way to it leads through that.
		double away = Math.sqrt(away2), nearest = along * eyeFar / away, half = ball * ball - (eyeFar * eyeFar - nearest * nearest);
		return half > 0 && away - out - (nearest - Math.sqrt(half)) > THROUGH;
	}
}
