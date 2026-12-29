package dev.outercraft.round;

import org.joml.Matrix3d;
import org.joml.Vector3d;
import org.joml.Vector3dc;

import dev.outercraft.math.CubeFace;
import dev.outercraft.universe.BodySpec;

/**
 * Where the places of a cube planet are drawn when it is shown as a ball (Phase 10). Only the picture is bent: the blocks stay
 * where they are, on their grid.
 *
 * <p>Each face is laid on its sixth of the ball so that blocks stay as near square as they can and none has a crease in it
 * ({@link #lay}). Over the ground, columns stay upright: they stand on the ball side by side as they do on the face. Going up at
 * an edge there is ever more room between two faces' columns (each goes straight up on its own side of a cube's edge), which has no
 * place on a ball. It is left out ({@link #fromEdge}): the two meet at the edge, blocks as wide there as anywhere. What a face has
 * out in that room (the crown of a tree by the edge) is drawn as wide as it is too, standing out over the next face, among what is
 * there: asked for on 2026-12-28, until when it was all squeezed in on its own side, tall things to thin blades. Faces meet at the
 * height the ground has there ({@link EdgeHeights}), so the ground runs over the edge as if there were none. High up, and so out in
 * space, everything goes to where it really is: the ball is seen from there, but orbits and what else is there are not bent.
 *
 * <p>The same is worked out by the graphics card for what is drawn there: {@code shaders/include/round.glsl}, which a test holds
 * against this.
 *
 * <p>All in the body's own coordinates, from its middle.
 */
public final class RoundShape {
	/** The ball's radius in the body's half-widths: so that blocks in the middle of a face are drawn a block wide. */
	public static final double BALL = 1.2294584886;
	/** How much of a turn the ball's surface makes in a half-width in the middle of a face, in half-widths. */
	static final double MIDDLE = 1 / BALL;

	/** Rančić's series for laying a square on a sixth of a ball with every angle kept, as far as it can be told apart. */
	private static final double[] SERIES = {1.47713062600964, -0.38183510510174, -0.05573058001191, -0.00895883606818, -0.00791315785221, -0.00486625437708, -0.00329251751279};

	/** Up to this share of the way up from an edge's ground to where places begin to go to where they really are, the room over the edge is left out; above, more and more of it is squeezed in, up to all of it there. */
	private static final double OPEN = 0.58;
	/** Within how far of the edge it is squeezed in up there: how fast that grows with the height, at first (blocks) and far up. */
	private static final double UPRIGHT = 4, LEAN = 0.3;
	/**
	 * Under the ground's height at an edge a face ends before it comes to there, by as much as it is deep, and what there is is spread out to it: over so
	 * many times as many blocks. The most at the edge, and evenly less and less from there.
	 */
	private static final double UNDER_TIMES = 4;
	/** From how far from the middle places go to where they really are: this share of the way to the body's ceiling, but at least so many half-widths, over the corners' hills; and over how much more, at most and at least. */
	private static final double HIGH_SHARE = 0.82, HIGH_FROM = 2.1, HIGH_OVER = 1, HIGH_LEAST = 0.2;
	/** From how high up, in half-widths, blocks grow no more with height than their distance from the middle does, and over how much more. */
	private static final double TALL_FROM = 0.1, TALL_OVER = 0.6;

	/** How far past an edge a creature or the like is drawn at most (blocks), that is out in the room over it: on its way through there it comes back to the edge, and is on the next face. */
	private static final double THINGS_OVER = 2;

	/** The body's half-width. */
	private final double r;
	private final EdgeHeights edges;
	/** From how far from the middle on and over how much places go to where they really are, in half-widths. */
	private final double highFrom, highOver;

	public RoundShape(double halfWidth, EdgeHeights edges) {
		this(halfWidth, edges, Double.POSITIVE_INFINITY);
	}

	/**
	 * @param alone how far from the middle another body's space may begin: there everything has to be where it really is, so that neither body
	 *     jumps for whoever goes from the one to the other. (Only for them: the graphics card draws nothing of a body so high up, and goes by the usual.)
	 */
	public RoundShape(double halfWidth, EdgeHeights edges, double alone) {
		this.r = halfWidth;
		this.edges = edges;
		this.highFrom = highFrom(halfWidth);
		this.highOver = Math.clamp(alone / halfWidth - highFrom, HIGH_LEAST, HIGH_OVER);
	}

	public double halfWidth() {
		return r;
	}

	public EdgeHeights edges() {
		return edges;
	}

	/** From how far from the middle on, in blocks, places go to where they really are. */
	double highFrom() {
		return highFrom * r;
	}

	/** A place of the body and where it is drawn, worked out by {@link #find}: to be used again and again. */
	public static final class Spot {
		/** The axis its face is square to, and which way it is along it and the next two. */
		int up;
		double sign, signNext, signAfter;
		/** Where it is drawn on its face: how far from the edges it is nearest along the next two axes, 1 in the middle; less than nothing past one. */
		double p, q;
		/** How far from the middle the edges of its face are taken to be, and how much it is where it really is. */
		double width, high;
		/** How deep it is under that height; 0 over it. */
		double deep;
		/** How far from the ball's middle it is drawn, if nothing of it were where it really is. */
		public double far;
		/** Which way from the ball's middle that is, and where it is drawn, in the body's coordinates. */
		public final Vector3d way = new Vector3d(), at = new Vector3d();
		private final double[] laid = new double[3];

		/** How far from the middle the ground at the edges of its face is taken to be there. */
		public double width() {
			return width;
		}

		/** How far, 0 to 1, it is drawn where it really is: only high up. */
		public double high() {
			return high;
		}
	}

	/** Works out where a place is drawn: all the room over an edge at the edge itself, so that there is no gap in what runs through it. */
	public Spot find(double x, double y, double z, Spot spot) {
		return find(x, y, z, 0, spot);
	}

	/** The same for a creature or the like, which may stand on what a face has out there. */
	public Spot findThing(double x, double y, double z, Spot spot) {
		return find(x, y, z, THINGS_OVER, spot);
	}

	private Spot find(double x, double y, double z, double over, Spot spot) {
		double ax = Math.abs(x), ay = Math.abs(y), az = Math.abs(z);
		int up = ay >= ax && ay >= az ? 1 : ax >= az ? 0 : 2;
		return find(up, (up == 0 ? x : up == 1 ? y : z) >= 0 ? 1 : -1, x, y, z, over, spot);
	}

	/** {@link #find(double, double, double, Spot)} for a place taken to be this face's, which may be a little past its edge: it is drawn at the edge then. */
	public Spot find(CubeFace face, double x, double y, double z, Spot spot) {
		return find(face.axis(), face.sign(), x, y, z, 0, spot);
	}

	/**
	 * The same, but one past the edge is drawn past it: where the next face's place is that lies as far past it, flat (see {@link FlatFaces}).
	 */
	public Spot findPast(CubeFace face, double x, double y, double z, Spot spot) {
		return find(face.axis(), face.sign(), x, y, z, Double.POSITIVE_INFINITY, spot);
	}

	/**
	 * The same for a place of one of the face's blocks. Only over the ground's height at the edge does it stand out so: under that there is no room for it
	 * there. What of it is past the plane between the faces is the next one's place then, and drawn there: half of a block that lies on that plane.
	 * (Without that there was a gap beside it, through which one saw into the planet: found on 2026-12-28.)
	 */
	public Spot findOfBlock(CubeFace face, double x, double y, double z, Spot spot) {
		findPast(face, x, y, z, spot);
		double height = (face.axis() == 0 ? x : face.axis() == 1 ? y : z) * face.sign();
		return height < spot.width && Math.max(Math.abs(x), Math.max(Math.abs(y), Math.abs(z))) > height ? find(x, y, z, spot) : spot;
	}

	/** @param over how far past an edge it is drawn, at most: without end for a place of this face's that may be past the plane between it and the next, else less and less toward that */
	private Spot find(int up, int sign, double x, double y, double z, double over, Spot spot) {
		double h = up == 0 ? x : up == 1 ? y : z, p = up == 0 ? y : up == 1 ? z : x, q = up == 0 ? z : up == 1 ? x : y;
		double height = Math.max(h * sign, 1e-6), across = Math.abs(p), beside = Math.abs(q);
		spot.up = up;
		spot.sign = sign;
		spot.signNext = p >= 0 ? 1 : -1;
		spot.signAfter = q >= 0 ? 1 : -1;
		// The two edges it is nearest: the one across from it along the next axis, which runs along the one after, and the other.
		int first = EdgeHeights.edge((up + 2) % 3, sign > 0, p >= 0), second = EdgeHeights.edge((up + 1) % 3, q >= 0, sign > 0);
		double most = over == Double.POSITIVE_INFINITY ? over : Math.clamp(height - Math.max(across, beside), 0, over);

		double one = edges.along(first, Math.clamp(1 - Math.abs(1 - beside / r), 0, 1) * spot.signAfter), other = edges.along(second, Math.clamp(1 - Math.abs(1 - across / r), 0, 1) * spot.signNext);

		// How high the ground is at each edge goes by how far along that it is drawn, and that by how high the ground is there: soon near enough.
		// (Each by itself, for it to be the same from both sides of the edge.)
		for (int k = 0; k < 2; k++) {
			one = edges.along(first, (1 - Math.abs(drawnFrom(beside, height, r + one, most))) * spot.signAfter);
			other = edges.along(second, (1 - Math.abs(drawnFrom(across, height, r + other, most))) * spot.signNext);
		}

		// On the face it goes by the two of them, the more the nearer; at an edge by that one alone, and past both by the one it is farther past.
		double a = 1 - Math.abs(drawnFrom(across, height, r + one, most)), b = 1 - Math.abs(drawnFrom(beside, height, r + other, most)), offA = 1 - a * a, offB = 1 - b * b;
		double byOne = a * a * offB, byOther = b * b * offA, all = byOne + byOther + offA * offB, w = r + (all > 0 ? (one * byOne + other * byOther) / all : across >= beside ? one : other);
		double fromP = drawnFrom(across, height, w, most), fromQ = drawnFrom(beside, height, w, most);

		if (fromP < 0 && fromQ < 0) {
			// (Past both, at a corner, where there is nothing beyond: back to it.)
			double less = fromP - fromQ;
			fromP = Math.min(less, 0);
			fromQ = Math.min(-less, 0);
		}

		spot.p = fromP;
		spot.q = fromQ;
		spot.width = w;
		spot.deep = Math.max(w - height, 0);
		double[] laid = spot.laid;
		lay(fromP, fromQ, laid);
		turn(up, laid[1] * spot.sign, laid[0] * spot.signNext, laid[2] * spot.signAfter, spot.way);
		spot.far = out(height, size(fromP, fromQ, laid));
		spot.high = smooth((Math.sqrt(x * x + y * y + z * z) / r - highFrom) / highOver);
		spot.at.set(spot.way).mul(spot.far).lerp(new Vector3d(x, y, z), spot.high);
		return spot;
	}

	/** How far from an edge that is {@code w} from the body's middle something is drawn, against that: at most {@code most} blocks past it, and no farther from it than the middle of the face. */
	private static double drawnFrom(double across, double height, double w, double most) {
		return Math.clamp(pastEdge(w - across, height - w, w), -Math.min(most, w), w) / w;
	}

	/** How far from the ball's middle what is this far out along its face's axis is drawn, where blocks are drawn this big against the middle's of the face. */
	public double out(double height, double size) {
		double over = (height - r) / r, tall = smooth((over - TALL_FROM) / TALL_OVER);
		return BALL * r * Math.exp(size * MIDDLE * (over * (1 - tall) + Math.log(Math.max(1 + over, 1e-6)) * tall));
	}

	/**
	 * The place of a cube this big round the body's, laid on the ball as the body's own surface is, that lies the way a spot does: for the
	 * layer of clouds, which is laid so, whole, not squeezed where its edges stand out over the ground's.
	 */
	public static Vector3d onCube(Spot spot, double halfWidth, Vector3d out) {
		return turn(spot.up, spot.sign * halfWidth, spot.signNext * (1 - Math.max(spot.p, 0)) * halfWidth, spot.signAfter * (1 - Math.max(spot.q, 0)) * halfWidth, out);
	}

	/** Which way the ball's surface runs where a spot is drawn, and how much bigger or smaller than they are its blocks are drawn there sideways. */
	public double frame(Spot spot, Matrix3d toBall) {
		double e = 1e-4, p = spot.p, q = spot.q;
		double[] low = new double[3], high = new double[3];
		lay(Math.min(p + e, 1), q, low);
		lay(p - e, q, high);
		// (On the middle line of a face the other side is the same mirrored.)
		boolean middle = p > 1 - e;
		double x = high[0] - (middle ? -high[0] : low[0]), y = middle ? 0 : high[1] - low[1], z = middle ? 0 : high[2] - low[2];
		Vector3d next = new Vector3d(x, y, z).normalize();
		lay(p, Math.min(q + e, 1), low);
		lay(p, q - e, high);
		middle = q > 1 - e;
		x = middle ? 0 : high[0] - low[0];
		y = middle ? 0 : high[1] - low[1];
		z = high[2] - (middle ? -high[2] : low[2]);
		Vector3d after = new Vector3d(x, y, z).normalize();
		// Made square, each giving as much.
		Vector3d both = new Vector3d(next).add(after).normalize(), apart = next.sub(after).normalize();
		next = new Vector3d(both).add(apart).mul(Math.sqrt(0.5));
		after = both.sub(apart).mul(Math.sqrt(0.5));

		// As the body's own axes: along the next two, and out.
		Vector3d alongNext = turn(spot.up, next.y * spot.sign, next.x * spot.signNext, next.z * spot.signAfter, new Vector3d()).mul(spot.signNext);
		Vector3d alongAfter = turn(spot.up, after.y * spot.sign, after.x * spot.signNext, after.z * spot.signAfter, new Vector3d()).mul(spot.signAfter);
		toBall.setColumn(spot.up, new Vector3d(spot.way).mul(spot.sign));
		toBall.setColumn((spot.up + 1) % 3, alongNext);
		toBall.setColumn((spot.up + 2) % 3, alongAfter);
		lay(p, q, low);
		double size = size(p, q, low) * MIDDLE * spot.far / spot.width;
		return size + (1 - size) * spot.high;
	}

	/** Which way on the ball, and how far there, a place moves for each block it is drawn farther out toward the edge along the axis after its face's ({@code next}), or the one after that. */
	Vector3d outward(Spot spot, boolean next) {
		double e = 1e-4;
		double[] in = new double[3], out = new double[3];
		lay(next ? spot.p + e : spot.p, next ? spot.q : spot.q + e, in);
		lay(next ? spot.p - e : spot.p, next ? spot.q : spot.q - e, out);
		return turn(spot.up, (out[1] - in[1]) * spot.sign, (out[0] - in[0]) * spot.signNext, (out[2] - in[2]) * spot.signAfter, new Vector3d()).mul(spot.far / (2 * e * spot.width));
	}

	/** Within how many blocks of a place there is none that is moved in by an edge ({@link #fromEdge}), and none past the plane between its face and the next. */
	double clear(Spot spot, Vector3dc at) {
		double h = at.get(spot.up) * spot.sign, inside = h - Math.max(Math.abs(at.get((spot.up + 1) % 3)), Math.abs(at.get((spot.up + 2) % 3))), over = h - spot.width;
		// (From a little under where the room over the edge begins to be squeezed in on.)
		double closed = smooth(over * 2 / (OPEN * highOverEdge(spot.width)) - 1);
		return Math.max(0, Math.min((inside - 1.3 * Math.max(over, 0) * closed) / 2.8, (inside - (over < 0 ? spread(-over, spot.width) : 0)) / (UNDER_TIMES + 1.5)));
	}

	/** Coordinates along an axis and the next two as the body's x, y and z. */
	private static Vector3d turn(int axis, double along, double next, double after, Vector3d out) {
		return axis == 0 ? out.set(along, next, after) : axis == 1 ? out.set(after, along, next) : out.set(next, after, along);
	}

	static double smooth(double x) {
		x = Math.clamp(x, 0, 1);
		return x * x * (3 - 2 * x);
	}

	/**
	 * How far out from an edge the places are that are drawn at it: none that are out over it at first, all of the room there is far up. Under
	 * the edge's height it is the other way round, there faces end before they come to where it is: what there is is spread out to it.
	 *
	 * @param t how far over the edge's height, which is {@code w} from the body's middle
	 */
	static double left(double t, double w) {
		if (t <= 0 || t <= OPEN * (HIGH_FROM / Math.sqrt(2) - 1) * w) {
			return Math.min(t, 0);
		}

		double high = highOverEdge(w);
		return t * smooth((t - OPEN * high) / ((1 - OPEN) * high));
	}

	/** How high over the ground at an edge, which is so far from the body's middle, places begin to go to where they really are. */
	private static double highOverEdge(double w) {
		return (highFrom(w) / Math.sqrt(2) - 1) * w;
	}

	/** From how far from the middle they do, in half-widths. */
	private static double highFrom(double halfWidth) {
		return Math.max(HIGH_SHARE * BodySpec.ceilingRadius(halfWidth) / halfWidth, HIGH_FROM);
	}

	/**
	 * How far from its face's edge a place over the edge's height is drawn, at that height.
	 *
	 * @param s how far from it the place is: less than nothing too, where its face reaches out over the edge
	 * @param t how far over that height it is
	 * @param out {@link #left} there
	 */
	private static double fromEdge(double s, double t, double out) {
		double from = bandOver(t, out);
		return s >= from ? s : (s + out) * from / Math.max(from + out, 1e-9);
	}

	/** How far into a face, from where it ends, it is spread out so deep under its edge's height: no farther than there is of it, down at the body's middle. */
	private static double spread(double deep, double w) {
		return Math.max(Math.min(UNDER_TIMES * deep, w - deep), 1e-6);
	}

	/** {@link #fromEdge} under the edge's height, so deep: at the edge where the face ends, and as far from it as it is from where it is no longer spread out. */
	private static double fromEdgeUnder(double s, double deep, double w) {
		double left = Math.clamp(1 - (s - deep) / spread(deep, w), 0, 1);
		return s - deep * left * left;
	}

	/** How much wider blocks are drawn there, one way, than they are. */
	static double wider(double s, double deep, double w) {
		double over = spread(deep, w);
		return 1 + 2 * deep / over * Math.clamp(1 - (s - deep) / over, 0, 1);
	}

	/** From how far from an edge on, which is {@code w} from the body's middle, places are drawn as far from it as they are, at so far over its height. */
	static double band(double t, double w) {
		return t < 0 ? -t + spread(-t, w) : bandOver(t, left(t, w));
	}

	private static double bandOver(double t, double out) {
		return out == 0 ? 0 : t * t / (UPRIGHT + t / LEAN);
	}

	/** How far from the edge a place is drawn that is {@code s} from it, going on past it as it does on the next face: as much less than nothing. */
	static double pastEdge(double s, double t, double w) {
		double out = left(t, w);

		if (out == 0) {
			return s;
		}

		double side = s + out >= 0 ? s : -s - 2 * out, drawn = t < 0 ? fromEdgeUnder(side, -t, w) : fromEdge(side, t, out);
		return s + out >= 0 ? drawn : -drawn;
	}

	/** {@link #pastEdge} the other way round: how far from the edge the place is that is drawn this far from it. */
	static double toEdge(double drawn, double t, double w) {
		double out = left(t, w);

		if (drawn < 0) {
			return -toEdge(-drawn, t, w) - 2 * out;
		}

		if (t < 0) {
			double over = spread(-t, w), much = 1 - 2 * t / over;
			return drawn >= over - t ? drawn : 2 * drawn / (much + Math.sqrt(Math.max(much * much + 4 * t * drawn / (over * over), 0))) - t;
		}

		double from = bandOver(t, out);
		return drawn >= from ? drawn : drawn * (from + out) / from - out;
	}

	/**
	 * Lays a face on the ball: from how far a place on it is from the edges across from it along each of its axes (1 in the middle) to a
	 * direction, along the first axis, out and along the second. In between all angles are kept but within a face's half-width of a corner, where blocks would shrink to
	 * nothing: they are spread out there, to three quarters of their size at the very corner, at the cost of a little of their squareness.
	 */
	static void lay(double p, double q, double[] out) {
		if (p < 0 || q < 0) {
			// Past an edge the ball goes on as on this side of it, mirrored.
			lay(Math.abs(p), Math.abs(q), out);
			int over = p < 0 ? 0 : 2;
			double along = out[1];
			out[1] = out[over];
			out[over] = along;
			return;
		}

		double near = Math.min(p, q), far = Math.max(p, q), corner = Math.sqrt(p * p + q * q);
		// ((near + i far) / 2)^4, spread out.
		double re = (near * near - far * far) / 4, im = near * far / 2, zr = re * re - im * im, zi = 2 * re * im;

		if (corner < 1) {
			double spread = Math.exp((corner * corner - 1) / 2) / Math.max(corner, 1e-6);
			zr *= spread;
			zi *= spread;
		}

		double wr = 0, wi = 0;

		for (int k = SERIES.length - 1; k >= 0; k--) {
			double next = (wr + SERIES[k]) * zr - wi * zi;
			wi = (wr + SERIES[k]) * zi + wi * zr;
			wr = next;
		}

		// The third root of i times that, a sixth of a turn on; then from the flat plane through a corner to the ball.
		double size = Math.cbrt(Math.sqrt(wr * wr + wi * wi)), turn = Math.atan2(wr, Math.max(-wi, 1e-30)) / 3 + Math.PI / 6;
		wr = size * Math.cos(turn);
		wi = size * Math.sin(turn);
		double tr = wr - ROOT, pr = 1 + ROOT / 2 * wr, pi = ROOT / 2 * wi, dr = -pr - pi, di = pr - pi, d = dr * dr + di * di;
		double x = (tr * dr + wi * di) / d, y = (wi * dr - tr * di) / d, h = 2 / (1 + x * x + y * y);
		x = Math.abs(x * h);
		y = Math.abs(y * h);
		out[0] = p <= q ? x : y;
		out[1] = h - 1;
		out[2] = p <= q ? y : x;
	}

	private static final double ROOT = Math.sqrt(3) - 1;

	/**
	 * How big blocks are drawn at a place on a face, against the middle's: each of the eight corners pulls it down, by the angle to it
	 * of the way the place is laid to ({@link #lay}). (To the nearest one from differences, which is right however near it is.)
	 */
	static double size(double p, double q, double[] laid) {
		double x = laid[0], y = laid[1], z = laid[2], corner = p * p + q * q;
		double nearest = ((x - y) * (x - y) + (y - z) * (y - z) + (z - x) * (z - x)) / 3;
		double others = off(y + z - x) * off(x + y - z) * off(y - x - z) * 5.0625;

		if (corner >= 1) {
			return Math.sqrt(Math.sqrt(Math.sqrt(others * nearest)));
		}

		return Math.sqrt(Math.sqrt(Math.sqrt(others * (corner > 1e-8 ? nearest / corner : AT_CORNER)))) * Math.exp((corner - 1) / 8) * Math.sqrt((3 + corner) / 4);
	}

	/** The square of how far (a sine) a direction is from a corner's, by what its coordinates come to along it. */
	private static double off(double along) {
		return 1 - along * along / 3;
	}

	/** What the square of the angle to a corner comes to beside the square of the distance to it, there. */
	private static final double AT_CORNER = 0.252;
}
