package dev.outercraft.round;

import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;

import org.joml.Vector3dc;
import org.jspecify.annotations.Nullable;

import net.minecraft.util.Util;

import dev.outercraft.WorldMemory;
import dev.outercraft.math.CubeFace;
import dev.outercraft.physics.GravityField;
import dev.outercraft.universe.BodySpec;
import dev.outercraft.universe.Frame;
import dev.outercraft.worldgen.PlanetTerrain;

/**
 * How bodies are drawn as balls: their shapes ({@link RoundShape}), and how the one someone is at is laid for them, by where their feet
 * are ({@link RoundPicture}). Their own client works that out for every frame, and the server where it looks along their sight as they do.
 */
public final class RoundPictures {
	/** From so many blocks under the ground on, the picture goes by the viewer's own depth: fully after so many more. */
	private static final double UNDER_FROM = 4, UNDER_OVER = 20;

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

	/** The shape of a body seen from somewhere else. */
	public static RoundShape shape(BodySpec body) {
		return shape(body, body.halfWidth(), 0);
	}

	private static RoundShape shape(BodySpec body, double level, double under) {
		return new RoundShape(body.halfWidth(), edges(body), level, under, body.aloneRadius());
	}

	/**
	 * How a body is laid for someone at it.
	 *
	 * @param frame the frame they are in, and {@code feet} where their feet are, from the body's middle, in its own coordinates
	 * @param under how far the picture goes by their depth ({@link #under})
	 * @return null if all is drawn where it is
	 */
	public static @Nullable RoundPicture of(Frame frame, Vector3dc feet, double under) {
		BodySpec body = frame.body();
		CubeFace face = frame.face();
		double fade = face == null ? 1 : GravityField.blend(body, feet.x(), feet.y(), feet.z()), amount = 1;

		if (face != null && body.hasSurface()) {
			// The hollow core is a ball as it is, with no up in it: there everything is drawn where it is.
			amount = RoundShape.smooth((feet.length() / body.coreHalfWidth() - 1) * 2);

			if (amount == 0) {
				return null;
			}
		}

		double height = face == null ? body.halfWidth() : feet.dot(face.normalX(), face.normalY(), face.normalZ());
		RoundShape shape = shape(body, height, face == null ? 0 : under);
		return new RoundPicture(shape, feet, face, fade, amount);
	}

	/**
	 * How far the picture goes by the depth of someone under the ground, 0 to 1.
	 *
	 * @param ground how high the ground over them is ({@link PlanetTerrain#groundOffset})
	 * @param height how high their feet are over the body's middle, along their face's axis
	 */
	public static double under(BodySpec body, int ground, double height) {
		return ground == PlanetTerrain.NO_GROUND ? 0 : RoundShape.smooth((body.halfWidth() + ground - height - UNDER_FROM) / UNDER_OVER);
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
