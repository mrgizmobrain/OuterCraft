package dev.outercraft.environment;

import org.joml.Vector3d;
import org.joml.Vector3dc;
import org.jspecify.annotations.Nullable;

import dev.outercraft.math.CubeFace;
import dev.outercraft.universe.BodySpec;
import dev.outercraft.universe.Frame;
import dev.outercraft.universe.Universe;

/**
 * How much of each face's daylight a place gets. Each face has its own time of day, so at an edge the
 * daylight of one face meets that of the next. Near an edge it is a mix of both faces' (near a corner,
 * of three), evenly at the edge itself, so walking up to an edge and over it the light, sky and fog
 * change smoothly instead of all at once. The mix is the same seen from either face, so it does not
 * change as a crossing moves a player from one face's map to the other's.
 *
 * <p>The client also lights a neighboring face's terrain with a mix of its own (see {@link #folded}):
 * its own daylight, turning into the camera's as the camera nears the edge between them, so the light
 * on both faces is the same as the camera crosses.
 */
public final class FaceBlend {
	/** How far from an edge (in blocks along the ground) daylight starts to mix, at most. */
	public static final double BAND = 32;

	private FaceBlend() {
	}

	/** A mix of faces' daylight: up to six faces of one body and their shares, which add up to one. */
	public static final class Weights {
		public @Nullable BodySpec body;
		public final CubeFace[] faces = new CubeFace[CubeFace.ALL.length];
		public final double[] shares = new double[CubeFace.ALL.length];
		public int count;
		/** The place asked about, in the body's axes. */
		public final Vector3d place = new Vector3d();

		public Weights set(Weights other) {
			body = other.body;
			count = other.count;
			place.set(other.place);
			System.arraycopy(other.faces, 0, faces, 0, count);
			System.arraycopy(other.shares, 0, shares, 0, count);
			return this;
		}

		/** The share of a face (0 if it is not in the mix). */
		public double shareOf(CubeFace face) {
			for (int i = 0; i < count; i++) {
				if (faces[i] == face) {
					return shares[i];
				}
			}

			return 0;
		}

		void add(CubeFace face, double share) {
			for (int i = 0; i < count; i++) {
				if (faces[i] == face) {
					shares[i] += share;
					return;
				}
			}

			faces[count] = face;
			shares[count] = share;
			count++;
		}

		void normalize() {
			double total = 0;

			for (int i = 0; i < count; i++) {
				total += shares[i];
			}

			for (int i = 0; i < count; i++) {
				shares[i] /= total;
			}
		}
	}

	/** A mix to use instead of the place's own while working something out on this thread (see {@link #forcing}). */
	private static final ThreadLocal<@Nullable Weights> FORCED = new ThreadLocal<>();

	/** The width of the band on a body: narrower on small bodies, so the middle of a face keeps its own daylight. */
	public static double band(BodySpec body) {
		return Math.min(BAND, body.halfWidth() / 3.0);
	}

	/** How much a face whose edge is {@code distance} away counts against the place's own face (1 at the edge, 0 from the band out). */
	static double reach(double distance, double band) {
		if (distance >= band) {
			return 0;
		}

		double x = 1 - Math.max(distance, 0) / band;
		return x * x * (3 - 2 * x);
	}

	/**
	 * The mix at a place on {@code face} of {@code body}, at {@code (bx, by, bz)} in the body's axes. How
	 * far it is from a neighboring face is measured to the plane between their pyramids (along the
	 * ground, about the distance to the edge), so it is the same from either side.
	 */
	public static Weights at(BodySpec body, CubeFace face, double bx, double by, double bz, Weights out) {
		out.body = body;
		out.count = 0;
		out.place.set(bx, by, bz);
		out.add(face, 1);
		double band = band(body);
		double own = bx * face.normalX() + by * face.normalY() + bz * face.normalZ();

		for (CubeFace other : CubeFace.ALL) {
			if (other == face || other == face.opposite()) {
				continue;
			}

			double share = reach(own - (bx * other.normalX() + by * other.normalY() + bz * other.normalZ()), band);

			if (share > 0) {
				out.add(other, share);
			}
		}

		out.normalize();
		return out;
	}

	/**
	 * The mix at a place given by its world (plot) coordinates, or null where there is no face (space,
	 * orbiting plots, other dimensions' coordinates). A mix set with {@link #forcing} on this thread wins.
	 */
	public static @Nullable Weights at(double x, double y, double z, Weights out) {
		Weights forced = FORCED.get();

		if (forced != null) {
			return forced;
		}

		Frame frame = Universe.layout().frameAt(x, y, z);

		if (frame == null || !frame.isFace() || !frame.body().hasSurface()) {
			return null;
		}

		Vector3d p = frame.transform().plotToBody(new Vector3d(x, y, z), new Vector3d());
		return at(frame.body(), frame.face(), p.x, p.y, p.z, out);
	}

	/**
	 * The mix a neighboring face's terrain is lit with, for a camera whose own mix is {@code camera}: the
	 * face's own daylight, turning into the camera's as the camera nears the edge between them (all of
	 * it at the edge, where the camera's mix is half of each), so nothing changes as the camera crosses.
	 */
	public static Weights folded(Weights camera, CubeFace face, CubeFace cameraFace, Weights out) {
		BodySpec body = camera.body;
		Vector3d p = camera.place;
		double toward = 0;

		if (body != null && face != cameraFace && face != cameraFace.opposite()) {
			double own = p.x * cameraFace.normalX() + p.y * cameraFace.normalY() + p.z * cameraFace.normalZ();
			toward = reach(own - (p.x * face.normalX() + p.y * face.normalY() + p.z * face.normalZ()), band(body));
		}

		out.body = body;
		out.count = 0;
		out.place.set(p);
		out.add(face, 1 - toward);

		for (int i = 0; i < camera.count; i++) {
			out.add(camera.faces[i], toward * camera.shares[i]);
		}

		out.normalize();
		return out;
	}

	/** A face's own daylight alone, as in its middle, for a place (the client's lightmap of that face, see FaceLightmaps). */
	public static Weights only(@Nullable BodySpec body, CubeFace face, Vector3dc place, Weights out) {
		out.body = body;
		out.count = 0;
		out.place.set(place);
		out.add(face, 1);
		return out;
	}

	/** Makes {@code weights} the mix used on this thread until {@link #stopForcing}. */
	public static void forcing(Weights weights) {
		FORCED.set(weights);
	}

	public static void stopForcing() {
		FORCED.remove();
	}
}
