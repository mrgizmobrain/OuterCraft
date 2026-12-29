package dev.outercraft.round;

import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;

import org.joml.Vector3d;
import org.joml.Vector3dc;
import org.jspecify.annotations.Nullable;

import net.minecraft.util.Util;

import dev.outercraft.WorldMemory;
import dev.outercraft.math.CubeFace;
import dev.outercraft.physics.GravityField;
import dev.outercraft.universe.BodySpec;
import dev.outercraft.universe.Frame;

/**
 * How bodies are drawn as balls: their shapes ({@link RoundShape}), and how the one someone is at is laid for them, by where their feet
 * are ({@link RoundPicture}). Their own client works that out for every frame, and the server where it looks along their sight as they do.
 */
public final class RoundPictures {
	/** The ground along the edges of the bodies that have been asked for: a kilobyte each. (By the body itself: in each galaxy they are numbered from 0.) */
	private static final Map<BodySpec, CompletableFuture<EdgeHeights>> EDGES = WorldMemory.ofWorld(new ConcurrentHashMap<>());
	private static final int MOST_KEPT = 1000;

	private RoundPictures() {
	}

	/** The ground along a body's edges: level until it has been measured, which is done in the background. */
	public static EdgeHeights edges(BodySpec body) {
		if (EDGES.size() > MOST_KEPT) {
			EDGES.clear();
		}

		CompletableFuture<EdgeHeights> found = EDGES.computeIfAbsent(body, b -> CompletableFuture.supplyAsync(() -> EdgeHeights.of(b), Util.backgroundExecutor()));
		return found.isDone() && !found.isCompletedExceptionally() ? found.join() : EdgeHeights.LEVEL;
	}

	/** The shape of a body. */
	public static RoundShape shape(BodySpec body) {
		return new RoundShape(body.halfWidth(), edges(body), body.aloneRadius());
	}

	/**
	 * How a body is laid for someone at it.
	 *
	 * @param frame the frame they are in, and {@code feet} where their feet are, from the body's middle, in its own coordinates
	 * @param eyes how high over them their eyes are
	 * @param ball how much of the ball there is to be over a face, 0 to 1
	 * @return null if all is drawn where it is
	 */
	public static @Nullable RoundPicture of(Frame frame, Vector3dc feet, double eyes, double ball) {
		BodySpec body = frame.body();
		CubeFace face = frame.face();
		double fade = face == null ? 1 : GravityField.blend(body, feet.x(), feet.y(), feet.z()), amount = face == null ? 1 : ball;

		if (face != null && body.hasSurface()) {
			// The hollow core is a ball as it is, with no up in it: there everything is drawn where it is.
			amount *= RoundShape.smooth((feet.length() / body.coreHalfWidth() - 1) * 2);
		}

		if (amount == 0) {
			return null;
		}

		RoundShape shape = shape(body);
		Vector3dc at = face == null ? feet : laidAt(shape, face, feet, eyes);
		return new RoundPicture(shape, at, at == feet ? feet : Upright.over(shape, face, feet, at), face, fade, amount);
	}

	/**
	 * How much of the ball there is over a face for who sees planets as balls from space only: none from near the ground, all of it from right under the
	 * ceiling, and on the way up it turns round. Only where up is already on its way to where it points in space, or places to where they really are:
	 * from there on one goes about as one sees it, whichever that is.
	 */
	public static double fromHighUp(BodySpec body, Vector3dc feet) {
		double from = Math.min(body.blendStartRadius(), shape(body).highFrom()), to = body.ceilingRadius() - UNDER_THE_CEILING;
		return RoundShape.smooth((feet.length() - from) / (to - from));
	}

	/** So many blocks below the ceiling all of the ball is there. */
	private static final double UNDER_THE_CEILING = 4;

	/**
	 * Where the picture is laid against the map for someone on a face: at their feet. Under the height the ground has at an edge columns lean, though, as
	 * they are drawn, and one's eyes would be in the wall beside one: there it is laid as high up as those are, if that is no higher.
	 *
	 * @param feet from the body's middle, in its own coordinates, and {@code eyes} how high over them the eyes are
	 */
	static Vector3dc laidAt(RoundShape shape, CubeFace face, Vector3dc feet, double eyes) {
		RoundShape.Spot spot = shape.findPast(face, feet.x(), feet.y(), feet.z(), new RoundShape.Spot());
		double up = Math.clamp(spot.width() - (feet.x() * face.normalX() + feet.y() * face.normalY() + feet.z() * face.normalZ()), 0, Math.max(eyes, 0));
		return up == 0 ? feet : new Vector3d(face.normalX(), face.normalY(), face.normalZ()).mul(up).add(feet);
	}

	/** The faces round an edge as they lie flat, by the ground there nearest a place on one of them, given from the body's middle in its map's axes. */
	public static FlatFaces flat(BodySpec body, CubeFace face, Vector3dc place) {
		return new FlatFaces(face, spot(body, face, place).width());
	}

	/** Where a place on a face is on the ball. */
	public static RoundShape.Spot spot(BodySpec body, CubeFace face, Vector3dc place) {
		double x = face.localToBody().applyX(place.x(), place.y(), place.z()), y = face.localToBody().applyY(place.x(), place.y(), place.z());
		return shape(body).findPast(face, x, y, face.localToBody().applyZ(place.x(), place.y(), place.z()), new RoundShape.Spot());
	}
}
