package dev.outercraft.client.round;

import org.joml.Matrix3d;
import org.joml.Vector3d;

import dev.outercraft.round.RoundPicture;
import dev.outercraft.round.Upright;

/**
 * What of a planet drawn as a ball goes into a shader pack's shadow map: what is drawn where it can shade something in the picture, by the
 * balls round its sections and the like ({@link RoundBounds}), as {@link RoundSight} has it for what can be seen. Also what is under the
 * horizon: the evening's long shadows come from there.
 */
public final class RoundShadow implements RoundBounds.Test {
	private final Balls casts;
	/** From a place on the ball, in its own size, to where it is drawn, from the camera in its map's axes. */
	private final float xx, xy, xz, yx, yy, yz, zx, zy, zz, middleX, middleY, middleZ;
	/** How much of the ball there is, and how much bigger things are drawn than on the ball in its own size. */
	private final float amount, bigger;
	/** How far from where the ball has them things are drawn, at most ({@link Upright}). */
	private final float aside;

	/** How much of what is within so far of a place can shade anything ({@link RoundBounds.Test}), from the camera, along its map's axes. */
	@FunctionalInterface
	public interface Balls {
		int seen(float x, float y, float z, float out);
	}

	public RoundShadow(RoundView view, Balls casts) {
		RoundPicture picture = view.picture();
		Matrix3d lies = new Matrix3d(view.mapToBody()).transpose().mul(picture.laid());
		Vector3d middle = view.middle();
		this.casts = casts;
		this.amount = (float) picture.amount();
		this.bigger = (float) (1 / picture.size());
		this.aside = picture.upright() == null ? 0 : (float) picture.upright().most();
		this.xx = (float) lies.m00;
		this.xy = (float) lies.m01;
		this.xz = (float) lies.m02;
		this.yx = (float) lies.m10;
		this.yy = (float) lies.m11;
		this.yz = (float) lies.m12;
		this.zx = (float) lies.m20;
		this.zy = (float) lies.m21;
		this.zz = (float) lies.m22;
		this.middleX = (float) middle.x;
		this.middleY = (float) middle.y;
		this.middleZ = (float) middle.z;
	}

	@Override
	public int seen(float x, float y, float z, float out, float fromX, float fromY, float fromZ, float flatOut) {
		float atX = xx * x + yx * y + zx * z + middleX, atY = xy * x + yy * y + zy * z + middleY, atZ = xz * x + yz * y + zz * z + middleZ, far = out * bigger + aside;

		if (amount < 1) {
			atX = atX * amount + fromX * (1 - amount);
			atY = atY * amount + fromY * (1 - amount);
			atZ = atZ * amount + fromZ * (1 - amount);
			far = far * amount + flatOut * (1 - amount);
		}

		return casts.seen(atX, atY, atZ, far);
	}

	/** {@link #sees(float, float, float, float, float, float, float, float)} for one given as {@link RoundBounds#ball(dev.outercraft.math.CubeFace, float[])} gives it. */
	public boolean sees(float[] ball) {
		return amount < 1 || sees(ball[0], ball[1], ball[2], ball[3], 0, 0, 0, 0);
	}
}
