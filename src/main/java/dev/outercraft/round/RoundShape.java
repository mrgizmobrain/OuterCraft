package dev.outercraft.round;

import org.joml.Matrix3d;
import org.joml.Vector3d;
import org.joml.Vector3dc;

import dev.outercraft.math.CubeFace;

/**
 * Where the places of a cube planet are drawn when it is shown as a ball (Phase 10). Only the picture is bent: the blocks stay
 * where they are, on their grid.
 *
 * <p>Each face is laid on its sixth of the ball so that blocks stay as near square as they can and none has a crease in it
 * ({@link #lay}). Over the ground, columns stay upright: they stand on the ball side by side as they do on the face. Going up at
 * an edge there is ever more room between two faces' columns (each goes straight up on its own side of a cube's edge), which has no
 * place on a ball: it is drawn closed up, within a little way of the edge ({@link #fromEdge}). It closes at the height the ground
 * has there ({@link EdgeHeights}), so the ground runs over the edge as if there were none. High up, and so out in space, everything
 * goes to where it really is: the ball is seen from there, but orbits and what else is there are not bent.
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

	/** How fast the way a column by an edge is moved in grows with its height, at first (blocks) and far up. */
	private static final double UPRIGHT = 4, LEAN = 0.3;
	/** Under the hinge the room by an edge is spread over this many blocks at most, and this many times the depth. */
	private static final double UNDER = 8, UNDER_TIMES = 2;
	/** From how far from the middle, in half-widths, places go to where they really are, and over how much more, at most and at least: from over the corners' hills on. */
	private static final double HIGH_FROM = 2, HIGH_OVER = 1.1, HIGH_LEAST = 0.2;
	/** From how high up, in half-widths, blocks grow no more with height than their distance from the middle does, and over how much more. */
	private static final double TALL_FROM = 0.1, TALL_OVER = 0.6;

	/** The body's half-width. */
	private final double r;
	private final EdgeHeights edges;
	/** Underground: how far ({@code under}, 0 to 1) the ball is that of the shell this far from the middle ({@code level}), where the player is, and how big it is for that. */
	private final double level, under, shell;
	private final double alone;
	/** Over how much places go to where they really are, in half-widths. */
	private final double highOver;

	public RoundShape(double halfWidth, EdgeHeights edges) {
		this(halfWidth, edges, halfWidth, 0);
	}

	public RoundShape(double halfWidth, EdgeHeights edges, double level, double under) {
		this(halfWidth, edges, level, under, Double.POSITIVE_INFINITY);
	}

	/**
	 * @param level how far from the middle, along their face's axis, a player under the ground is: what is as deep as they are is drawn as
	 *     the ground is from the ground, and the ground, which they don't see, less well
	 * @param under how far under the ground they are, 0 (not at all, or barely) to 1
	 * @param alone how far from the middle another body's space may begin: there everything has to be where it really is, so that neither body
	 *     jumps for whoever goes from the one to the other. (Only for them: the graphics card draws nothing of a body so high up, and goes by the usual.)
	 */
	public RoundShape(double halfWidth, EdgeHeights edges, double level, double under, double alone) {
		this.r = halfWidth;
		this.edges = edges;
		this.level = level;
		this.under = under;
		this.alone = alone;
		this.shell = halfWidth + (Math.min(halfWidth, level) - halfWidth) * under;
		this.highOver = Math.clamp(alone / halfWidth - HIGH_FROM, HIGH_LEAST, HIGH_OVER);
	}

	/** The same for a player this far from the middle, if they are under the ground. */
	public RoundShape at(double height) {
		return under == 0 || height == level ? this : new RoundShape(r, edges, height, under, alone);
	}

	public double halfWidth() {
		return r;
	}

	public EdgeHeights edges() {
		return edges;
	}

	public double level() {
		return level;
	}

	public double under() {
		return under;
	}

	/** How far from the middle the ground is taken to be, for how big the ball is: the body's half-width, but for a player under the ground. */
	public double shell() {
		return shell;
	}

	/** A place of the body and where it is drawn, worked out by {@link #find}: to be used again and again. */
	public static final class Spot {
		/** The axis its face is square to, and which way it is along it and the next two. */
		int up;
		double sign, signNext, signAfter;
		/** Where it is drawn on its face: how far from the edges it is nearest along the next two axes, 1 in the middle. */
		double p, q;
		/** How far from the middle the edges of its face are taken to be, and how much it is where it really is. */
		double width, high;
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

	/** Works out where a place is drawn. */
	public Spot find(double x, double y, double z, Spot spot) {
		double ax = Math.abs(x), ay = Math.abs(y), az = Math.abs(z);
		int up = ay >= ax && ay >= az ? 1 : ax >= az ? 0 : 2;
		return find(up, (up == 0 ? x : up == 1 ? y : z) >= 0 ? 1 : -1, x, y, z, false, spot);
	}

	/** {@link #find(double, double, double, Spot)} for a place taken to be this face's, which may be a little past its edge: it is drawn at the edge then. */
	public Spot find(CubeFace face, double x, double y, double z, Spot spot) {
		return find(face.axis(), face.sign(), x, y, z, false, spot);
	}

	/** The same, but one past the edge is drawn past it: where the next face's place is that lies as far past it, flat (see {@link FlatFaces}). */
	public Spot findPast(CubeFace face, double x, double y, double z, Spot spot) {
		return find(face.axis(), face.sign(), x, y, z, true, spot);
	}

	private Spot find(int up, int sign, double x, double y, double z, boolean past, Spot spot) {
		double h = up == 0 ? x : up == 1 ? y : z, p = up == 0 ? y : up == 1 ? z : x, q = up == 0 ? z : up == 1 ? x : y;
		double height = Math.max(h * sign, 1e-6), across = Math.abs(p), beside = Math.abs(q);
		spot.up = up;
		spot.sign = sign;
		spot.signNext = p >= 0 ? 1 : -1;
		spot.signAfter = q >= 0 ? 1 : -1;
		// The two edges it is nearest: the one across from it along the next axis, which runs along the one after, and the other.
		int first = EdgeHeights.edge((up + 2) % 3, sign > 0, p >= 0), second = EdgeHeights.edge((up + 1) % 3, q >= 0, sign > 0);
		double corner = edges.along(first, spot.signAfter), a = across / height, b = beside / height, w = r, fromP = 0, fromQ = 0;

		if (past) {
			a = 1 - Math.abs(1 - a);
			b = 1 - Math.abs(1 - b);
		}

		// Where it is on its face and how high the ground is at the edges there go by each other: twice over is near enough, and the
		// same from both sides of an edge.
		for (int k = 0; k < 2; k++) {
			double fa = a * a, fb = b * b;
			w = r + edges.along(first, b * spot.signAfter) * fa + edges.along(second, a * spot.signNext) * fb - corner * fa * fb;
			w += (Math.min(w, level) - w) * under;
			fromP = Math.min((past ? pastEdge(w - across, height - w) : fromEdge(w - across, height - w)) / w, 1);
			fromQ = Math.min((past ? pastEdge(w - beside, height - w) : fromEdge(w - beside, height - w)) / w, 1);
			a = 1 - Math.abs(fromP);
			b = 1 - Math.abs(fromQ);
		}

		spot.p = fromP;
		spot.q = fromQ;
		spot.width = w;
		double[] laid = spot.laid;
		lay(fromP, fromQ, laid);
		turn(up, laid[1] * spot.sign, laid[0] * spot.signNext, laid[2] * spot.signAfter, spot.way);
		spot.far = out(height, size(fromP, fromQ, laid));
		spot.high = smooth((Math.sqrt(x * x + y * y + z * z) / r - HIGH_FROM) / highOver);
		spot.at.set(spot.way).mul(spot.far).lerp(new Vector3d(x, y, z), spot.high);
		return spot;
	}

	/** How far from the ball's middle what is this far out along its face's axis is drawn, where blocks are drawn this big against the middle's of the face. */
	public double out(double height, double size) {
		double over = (height - shell) / shell, tall = smooth((over - TALL_FROM) / TALL_OVER);
		return BALL * shell * Math.exp(size * MIDDLE * (over * (1 - tall) + Math.log(Math.max(1 + over, 1e-6)) * tall));
	}

	/**
	 * The place of a cube this big round the body's, laid on the ball as the body's own surface is, that lies the way a spot does: for the
	 * layer of clouds, which is laid so, whole, not squeezed where its edges stand out over the ground's.
	 */
	public static Vector3d onCube(Spot spot, double halfWidth, Vector3d out) {
		return turn(spot.up, spot.sign * halfWidth, spot.signNext * (1 - spot.p) * halfWidth, spot.signAfter * (1 - spot.q) * halfWidth, out);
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

	/** Within how many blocks of a place there is none that is moved in by an edge ({@link #fromEdge}). */
	double clear(Spot spot, Vector3dc at) {
		double h = at.get(spot.up) * spot.sign, inside = h - Math.max(Math.abs(at.get((spot.up + 1) % 3)), Math.abs(at.get((spot.up + 2) % 3))), over = h - spot.width;
		return Math.max(0, Math.min((inside - 1.3 * Math.max(over, 0)) / 2.8, (inside - Math.min(Math.max(-over, 0) * UNDER_TIMES, UNDER)) / 3.5));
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
	 * How far from its face's edge a place is drawn, at the edge's height.
	 *
	 * @param s how far from it the place is: over that height less than nothing too, where its face reaches out over the edge
	 * @param t how far over that height it is
	 */
	static double fromEdge(double s, double t) {
		double from = band(t);
		return s >= from ? s : Math.max(0, s + t) * from / Math.max(from + t, 1e-9);
	}

	/** From how far from an edge on places are drawn as far from it as they are, at so far over its height. */
	static double band(double t) {
		return t >= 0 ? t * t / (UPRIGHT + t / LEAN) : -t + Math.min(-t * UNDER_TIMES, UNDER);
	}

	/** {@link #fromEdge}, going on past the edge as it does on the next face: as much less than nothing. */
	static double pastEdge(double s, double t) {
		return s + t >= 0 ? fromEdge(s, t) : -fromEdge(-s - 2 * t, t);
	}

	/** {@link #pastEdge} the other way round: how far from the edge the place is that is drawn this far from it. */
	static double toEdge(double drawn, double t) {
		if (drawn < 0) {
			return -toEdge(-drawn, t) - 2 * t;
		}

		double from = band(t);
		return drawn >= from ? drawn : drawn * (from + t) / from - t;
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
