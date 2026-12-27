package dev.outercraft.round;

import org.joml.Matrix3d;
import org.joml.Matrix3dc;
import org.joml.Quaterniond;
import org.joml.Vector3d;
import org.joml.Vector3dc;
import org.jspecify.annotations.Nullable;

import dev.outercraft.math.CubeFace;

/**
 * A body drawn as a ball ({@link RoundShape}) as one viewer sees it: laid against the body's own axes where the viewer's feet are,
 * level there and turned as the map is, blocks as wide as they are. So what is close by is drawn where the game has it, and the
 * ball turns under whoever walks on it. High up it comes to lie as the body does, and so it does from its space.
 *
 * <p>All in the body's own coordinates, from its middle; what is drawn is in them too, as they are at the viewer's feet.
 */
public final class RoundPicture {
	/** Within this many blocks of the feet, and this share of the body's half-width, the ball is taken to be as it is at the feet: worked out from there, for the graphics card's few digits. */
	private static final double NEAR = 12, NEAR_SHARE = 1.0 / 16;

	private final RoundShape shape;
	private final Vector3d feet, drawnFeet;
	/** The ball's axes to the body's as it is laid, the same with blocks made as big as they are at the feet, and how it all runs at the feet. */
	private final Matrix3d turn = new Matrix3d(), laid = new Matrix3d(), nearby = new Matrix3d();
	private final double size, near, amount;
	private final RoundShape.Spot spot = new RoundShape.Spot();
	private final Matrix3d frame = new Matrix3d();

	/**
	 * @param feet where the viewer's feet are
	 * @param face the face whose map they are in; null in the body's space
	 * @param fade how far, 0 to 1, up has turned there from the map's to straight away from the body's middle (always 1 in its space)
	 * @param amount how much of the ball there is, from 0 (everything where it is) to 1
	 */
	public RoundPicture(RoundShape shape, Vector3dc feet, @Nullable CubeFace face, double fade, double amount) {
		this.shape = shape;
		this.feet = new Vector3d(feet);
		this.amount = amount;

		if (face == null) {
			shape.find(feet.x(), feet.y(), feet.z(), spot);
		} else {
			shape.findPast(face, feet.x(), feet.y(), feet.z(), spot);
		}

		this.drawnFeet = new Vector3d(spot.at);
		this.size = shape.frame(spot, frame);
		Vector3d out = new Vector3d(drawnFeet).normalize();
		// (Away from the ball's middle: but for places that go to where they really are, the way they are laid to.)
		new Matrix3d().rotation(new Quaterniond().rotationTo(spot.way, out)).mul(frame, frame);
		frame.transpose(turn);

		if (fade > 0) {
			// As the body lies, but for the little the ball has the feet somewhere else over it.
			Vector3d up = new Vector3d(feet).normalize();
			Quaterniond whole = new Quaterniond().rotationTo(out, up);

			if (fade < 1) {
				turn.transform(out, new Vector3d()).lerp(up, fade, up).normalize();
				new Quaterniond().setFromNormalized(turn).slerp(whole, fade, whole);
				whole.premul(new Quaterniond().rotationTo(whole.transform(new Vector3d(out)), up));
			}

			turn.rotation(whole.normalize());
		}

		laid.set(turn).scale(1 / size);
		this.near = Math.min(Math.min(NEAR, shape.halfWidth() * NEAR_SHARE), shape.clear(spot, feet));

		if (near > 0) {
			Vector3d[] columns = new Vector3d[3];
			double e = 1e-3;

			for (int k = 0; k < 3; k++) {
				double x = k == 0 ? e : 0, y = k == 1 ? e : 0, z = k == 2 ? e : 0;
				columns[k] = new Vector3d(shape.find(feet.x() + x, feet.y() + y, feet.z() + z, spot).at)
						.sub(shape.find(feet.x() - x, feet.y() - y, feet.z() - z, spot).at).div(2 * e);
			}

			laid.mul(new Matrix3d(columns[0], columns[1], columns[2]), nearby);
		}
	}

	public RoundShape shape() {
		return shape;
	}

	public Vector3dc feet() {
		return feet;
	}

	/** Where the feet are on the ball ({@link RoundShape.Spot#at}). */
	public Vector3dc drawnFeet() {
		return drawnFeet;
	}

	/** Turns the ball's own axes to the body's, as it is laid. */
	public Matrix3dc turn() {
		return turn;
	}

	/** {@link #turn}, with everything made as much bigger as blocks at the feet are drawn smaller. */
	public Matrix3dc laid() {
		return laid;
	}

	/** How big blocks are drawn on the ball at the feet, before they are made as big as they are. */
	public double size() {
		return size;
	}

	public double amount() {
		return amount;
	}

	/** Within how many blocks of the feet everything goes by {@link #nearby}: fully up to a third of it. None by an edge, where there is no such rule. */
	public double near() {
		return near;
	}

	/** Which way and how far from the feet a place close to them is drawn, by which way and how far it is. */
	public Matrix3dc nearby() {
		return nearby;
	}

	/** Where the middle of the ball is drawn. */
	public Vector3d middle(Vector3d out) {
		return laid.transform(out.set(drawnFeet).negate()).add(feet).mul(amount);
	}

	/** A place round the viewer as if it were one on the ball: where on that it would have to be to be drawn there. */
	public Vector3d onBall(Vector3dc place) {
		return new Matrix3d(laid).invert().transform(new Vector3d(place).sub(feet)).add(drawnFeet);
	}

	/** Where a place of the body is drawn. */
	public Vector3d place(double x, double y, double z, Vector3d out) {
		shape.find(x, y, z, spot);
		return laid(spot, x, y, z, out);
	}

	/** Where a place of a face's map, in its axes, is drawn, or one past the face's edge ({@link RoundShape#findPast}). */
	Vector3d placePast(CubeFace face, Vector3dc place, RoundShape.Spot spot, Vector3d out) {
		face.localToBody().apply(place, out);
		double x = out.x, y = out.y, z = out.z;
		return laid(shape.findPast(face, x, y, z, spot), x, y, z, out);
	}

	private Vector3d laid(RoundShape.Spot spot, double x, double y, double z, Vector3d out) {
		laid.transform(out.set(spot.at).sub(drawnFeet));
		double away = Vector3d.distance(x, y, z, feet.x, feet.y, feet.z);

		if (away < near) {
			out.lerp(nearby.transform(new Vector3d(x, y, z).sub(feet)), 1 - RoundShape.smooth((away / near - 1.0 / 3) * 1.5));
		}

		out.add(feet);
		return amount < 1 ? out.set(x + (out.x - x) * amount, y + (out.y - y) * amount, z + (out.z - z) * amount) : out;
	}

	/**
	 * How a thing at a place of the body is drawn: turned from the body's axes as they are there, and moved to where the place is
	 * drawn ({@code at}).
	 *
	 * @return how much bigger or smaller than it is it is drawn, as the blocks there are
	 */
	public double thing(double x, double y, double z, Quaterniond turned, Vector3d at) {
		shape.find(x, y, z, spot);
		double here = shape.frame(spot, frame);
		laid(spot, x, y, z, at);
		turned.setFromNormalized(frame).slerp(new Quaterniond(), spot.high);
		turned.premul(new Quaterniond().setFromNormalized(turn));

		if (amount < 1) {
			new Quaterniond().slerp(turned, amount, turned);
		}

		return 1 + (here / size - 1) * amount;
	}

	/** How the body's axes run at a place of it as it is drawn: which way, and how far for each block. */
	public Matrix3d slope(Vector3dc at, Matrix3d out) {
		double e = 1e-3;

		for (int k = 0; k < 3; k++) {
			Vector3d way = new Vector3d().setComponent(k, e), on = new Vector3d(at).add(way), back = new Vector3d(at).sub(way);
			place(on.x, on.y, on.z, on);
			place(back.x, back.y, back.z, back);
			out.setColumn(k, on.sub(back).div(2 * e));
		}

		return out;
	}

	/** Which way is up from the ball at a place of the body, as it is drawn: how high the star stands there is taken against that. */
	public Vector3d upAt(double x, double y, double z, Vector3d out) {
		shape.find(x, y, z, spot);
		return turn.transform(out.set(spot.way));
	}

	/**
	 * The place of the body that is drawn at a place.
	 *
	 * @param out where to start looking: near it
	 * @return whether it was found to within {@code within} blocks
	 */
	public boolean back(double x, double y, double z, double within, Vector3d out) {
		Vector3d at = place(out.x, out.y, out.z, new Vector3d()), a = new Vector3d(), b = new Vector3d(), c = new Vector3d(), step = new Vector3d();
		Matrix3d slope = new Matrix3d();
		double off = at.distance(x, y, z), e = 1e-3, most = 4;

		for (int k = 0; k < 24 && off > within; k++) {
			place(out.x + e, out.y, out.z, a).sub(at).div(e);
			place(out.x, out.y + e, out.z, b).sub(at).div(e);
			place(out.x, out.y, out.z + e, c).sub(at).div(e);
			slope.set(a, b, c);

			if (Math.abs(slope.determinant()) < 1e-6) {
				return false;
			}

			slope.invert().transform(step.set(x, y, z).sub(at));

			if (step.length() > most) {
				step.normalize(most);
			}

			// (By an edge how it runs changes at once: a step that leads farther off is taken half as far, and so on.)
			for (int half = 0; half < 8; half++, step.mul(0.5)) {
				double there = place(out.x + step.x, out.y + step.y, out.z + step.z, a).distance(x, y, z);

				if (there < off || half == 7) {
					out.add(step);
					at.set(a);
					off = there;
					break;
				}
			}
		}

		return off <= within;
	}
}
