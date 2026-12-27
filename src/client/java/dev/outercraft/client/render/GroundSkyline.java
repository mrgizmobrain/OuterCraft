package dev.outercraft.client.render;

import java.util.List;

import org.jspecify.annotations.Nullable;

import dev.outercraft.WorldMemory;
import dev.outercraft.client.round.RoundBounds;
import dev.outercraft.client.round.RoundView;
import dev.outercraft.round.RoundShape;
import dev.outercraft.round.RoundSkyline;

/**
 * What the ground round the camera hides of the far ground, on a planet drawn as a ball ({@link RoundSkyline}): by the far ground's own
 * patches, which know how high the ground is under the chunks the game draws too. Worked out again as the camera goes about, and as either change.
 * Without Sodium it is not known which chunks are drawn ({@link DrawnSections#KNOWN}), and only what is past the horizon is left out. Render thread only.
 */
final class GroundSkyline {
	private static final RoundSkyline SKYLINE = new RoundSkyline();
	/** As chunks come in, it is worked out again at most this often (nanoseconds). And it stays right while the camera goes as far as it will in that time, within bounds (blocks). */
	private static final long EVERY = 50_000_000L;
	private static final double LEAST_ROOM = 0.5, MOST_ROOM = 4;

	/** For tests: nothing is known to be hidden. */
	static boolean off;
	/** What it was worked out by last, as of which patches and chunks, and when. */
	private static @Nullable RoundBounds by;
	private static int arranged, version;
	private static long worked;

	static {
		WorldMemory.ofClient(() -> by = null);
	}

	private GroundSkyline() {
	}

	/** @param pieces all of the far ground that is drawn, round the whole planet; null where nothing is known to be hidden */
	static @Nullable RoundSkyline now(RoundView round, List<GroundRings.Piece> pieces) {
		// (From under the ground, or where it is only partly a ball, it is another shape.)
		if (off || !DrawnSections.KNOWN || !round.body().hasSurface() || round.picture().shape().under() > 0 || round.picture().amount() < 1) {
			return null;
		}

		long now = System.nanoTime();
		double moved = SKYLINE.eye().distance(round.eyeOnBall());

		if (by != round.bounds() || arranged != GroundRings.arranged() || moved > SKYLINE.room() || version != DrawnSections.version() && now - worked > EVERY) {
			double core = round.horizon().ball(), most = core;

			for (GroundRings.Piece piece : pieces) {
				most = Math.max(most, piece.isEmpty() ? 0 : piece.part(round.bounds()).high());
			}

			SKYLINE.begin(round.eyeOnBall(), Math.clamp(moved * EVERY / Math.max(now - worked, 1), LEAST_ROOM, MOST_ROOM), RoundShape.BALL * round.body().halfWidth(), core, most);
			by = round.bounds();
			arranged = GroundRings.arranged();
			version = DrawnSections.version();
			worked = now;

			for (GroundRings.Piece piece : pieces) {
				if (!piece.isEmpty()) {
					piece.addTo(SKYLINE, by);
				}
			}

			SKYLINE.finish();
		}

		return SKYLINE;
	}
}
