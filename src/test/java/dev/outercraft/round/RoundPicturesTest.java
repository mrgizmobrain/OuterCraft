package dev.outercraft.round;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.Arrays;
import java.util.List;

import org.joml.Vector3d;
import org.junit.jupiter.api.Test;

import dev.outercraft.universe.BodySpec;
import dev.outercraft.universe.SystemGenerator;
import dev.outercraft.universe.Universe;
import dev.outercraft.universe.WorldScale;

/** What is kept of how bodies are drawn as balls. */
class RoundPicturesTest {
	/** Each galaxy numbers its planets from the start again: one there must not be given the hills along the edges of the one here that has its number. */
	@Test
	void planetsOfTwoGalaxiesHaveTheirOwnEdges() throws InterruptedException {
		List<BodySpec> here = inGalaxy(0), there = inGalaxy(1);
		int looked = 0;

		for (int i = 0; i < Math.min(here.size(), there.size()) && looked < 2; i++) {
			BodySpec one = here.get(i), other = there.get(i);

			if (!one.hasSurface() || !other.hasSurface()) {
				continue;
			}

			assertEquals(one.number(), other.number());
			float[] first = measured(one), second = measured(other);
			assertArrayEquals(heights(EdgeHeights.of(one)), first, one.name());
			assertArrayEquals(heights(EdgeHeights.of(other)), second, other.name());
			assertFalse(Arrays.equals(first, second), one.name() + " and " + other.name());
			looked++;
		}

		assertTrue(looked > 0);
	}

	/** Where a moon's or a twin's space begins, whatever the size of the world, both bodies are drawn where they really are: neither jumps as one goes from the one's to the other's. */
	@Test
	void nothingJumpsFromOneBodysSpaceToAnothers() {
		int looked = 0;
		BodySpec tightest = null;

		for (double scale : new double[] {1, 1.5, 4, WorldScale.MAX}) {
			for (long seed = 0; seed < 12; seed++) {
				List<BodySpec> bodies = SystemGenerator.generate(seed, scale);

				for (BodySpec body : bodies) {
					if (body.orbit() == null || bodies.get(body.orbit().parent()).kind() == BodySpec.Kind.STAR) {
						continue;
					}

					BodySpec round = bodies.get(body.orbit().parent());
					assertTrue(isWhereItIs(level(round), body.orbit().periapsis() - body.influence()), body.name() + " by " + round.name() + " at " + scale + "x");
					assertTrue(isWhereItIs(level(body), body.influence()), body.name() + " at " + scale + "x");
					tightest = tightest == null || round.aloneRadius() / round.halfWidth() < tightest.aloneRadius() / tightest.halfWidth() ? round : tightest;
					looked++;
				}
			}
		}

		assertTrue(looked > 50, "only " + looked);
		// The shape bodies are given has that in it, and it is not so for the usual one there.
		assertTrue(isWhereItIs(RoundPictures.shape(tightest), tightest.aloneRadius()), tightest.name());
		assertFalse(isWhereItIs(new RoundShape(tightest.halfWidth(), EdgeHeights.LEVEL), tightest.aloneRadius()), tightest.name());
	}

	/** (Without its hills measured: up there they make no difference.) */
	private static RoundShape level(BodySpec body) {
		return new RoundShape(body.halfWidth(), EdgeHeights.LEVEL, body.halfWidth(), 0, body.aloneRadius());
	}

	/** Whether what is drawn this far out is where it really is, over the middles of the faces and over edges and corners. */
	private static boolean isWhereItIs(RoundShape shape, double out) {
		for (Vector3d way : List.of(new Vector3d(0, 1, 0), new Vector3d(1, 1, 0), new Vector3d(1, 1, 1), new Vector3d(-0.3, 0.2, 1))) {
			Vector3d place = way.normalize(out);

			if (shape.find(place.x, place.y, place.z, new RoundShape.Spot()).at.distance(place) > 1e-6) {
				return false;
			}
		}

		return true;
	}

	private static List<BodySpec> inGalaxy(int galaxy) {
		return Universe.forSeed(20261224L, 1, WorldScale.ORBITS_DEFAULT, SystemGenerator.RULES_CURRENT, galaxy).bodies();
	}

	/** A body's as they are kept, once they have been measured, which is done in the background. */
	private static float[] measured(BodySpec body) throws InterruptedException {
		for (int i = 0; i < 2000 && RoundPictures.edges(body) == EdgeHeights.LEVEL; i++) {
			Thread.sleep(10);
		}

		return heights(RoundPictures.edges(body));
	}

	private static float[] heights(EdgeHeights edges) {
		float[] out = new float[EdgeHeights.EDGES * (EdgeHeights.STEPS + 1)];

		for (int i = 0; i < out.length; i++) {
			out[i] = edges.height(i / (EdgeHeights.STEPS + 1), i % (EdgeHeights.STEPS + 1));
		}

		return out;
	}
}
