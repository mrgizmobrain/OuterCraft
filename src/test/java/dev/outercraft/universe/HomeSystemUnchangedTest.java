package dev.outercraft.universe;

import static org.junit.jupiter.api.Assertions.assertEquals;

import java.util.zip.CRC32;

import org.junit.jupiter.api.Test;

import dev.outercraft.math.CubeFace;
import dev.outercraft.math.FaceTransform;

/**
 * The home system stays exactly as it was made before other stars' systems joined the world (Phase 7b): its
 * bodies, belt, clusters and stations, and where each one's maps and space are, at every world size, orbit size
 * and set of rules. The fingerprints were taken from the code as it was on 2026-12-09, before the change.
 */
class HomeSystemUnchangedTest {
	private static final long[] SEEDS = {0, 1, -987654321L, 0x5EED_CAFE_F00DL};
	private static final double[] SCALES = {0.25, 0.5, 1, 1.5, 2, 3, 5, 10};
	private static final double[] ORBITS = {WorldScale.ORBITS_MIN, WorldScale.ORBITS_DEFAULT, WorldScale.ORBITS_MAX};

	/** One fingerprint per rule set, over every seed, size and orbit size. */
	private static final long[] EXPECTED = {449741271L, 3823495314L};

	@Test
	void homeIsWhereItWas() {
		long[] found = new long[EXPECTED.length];

		for (int rules = SystemGenerator.RULES_ORIGINAL; rules <= SystemGenerator.RULES_CURRENT; rules++) {
			StringBuilder all = new StringBuilder();

			for (long seed : SEEDS) {
				for (double scale : SCALES) {
					for (double orbits : ORBITS) {
						all.append(describe(seed, scale, orbits, rules));
					}
				}
			}

			CRC32 crc = new CRC32();
			crc.update(all.toString().getBytes(java.nio.charset.StandardCharsets.UTF_8));
			System.out.println("Home system fingerprint, rules " + rules + ": " + crc.getValue() + " over " + all.length() + " characters");
			found[rules] = crc.getValue();
		}

		for (int rules = SystemGenerator.RULES_ORIGINAL; rules <= SystemGenerator.RULES_CURRENT; rules++) {
			assertEquals(EXPECTED[rules], found[rules], "the home system by rules " + rules + " should be as it was");
		}
	}

	private static String describe(long seed, double scale, double orbits, int rules) {
		Universe universe = Universe.forSeed(seed, scale, orbits, rules);
		StringBuilder out = new StringBuilder();

		{
			PlotLayout.Geometry g = PlotLayout.Geometry.of(scale, orbits);
			out.append(g.plotSize()).append(' ').append(g.minY()).append(' ').append(g.maxY()).append(' ').append(g.spacePlotSize()).append(' ')
					.append(g.spaceOriginY()).append(' ').append(g.spaceRadius()).append('\n');

			for (BodySpec b : universe.bodies()) {
				out.append(b.index()).append(' ').append(b.name()).append(' ').append(b.halfWidth()).append(' ').append(b.seed()).append(' ')
						.append(b.terrainAmplitude()).append(' ').append(b.kind()).append(' ').append(b.orbit()).append(' ').append(b.scale()).append(' ')
						.append(b.influence()).append(' ').append(b.mu()).append(' ').append(b.spin()).append(' ').append(b.orbits()).append('\n');

				if (b.hasSurface()) {
					for (CubeFace face : CubeFace.ALL) {
						FaceTransform t = b.faceTransform(face);
						out.append(' ').append(t.originX()).append(',').append(t.originY()).append(',').append(t.originZ());
					}
				}

				// The star's space alone has moved, to its sphere between the stars (Phase 7c.3: see InterstellarTest); here,
				// where it was, so that all else is checked to be as it was.
				int[] space = b.isStar() ? g.spaceOrigin(0, b.index())
						: new int[] {b.spaceTransform().originX(), b.spaceTransform().originY(), b.spaceTransform().originZ()};
				out.append(" space ").append(space[0]).append(',').append(space[1]).append(',').append(space[2]).append('\n');
			}

			for (Belt belt : universe.belts()) {
				out.append(belt).append('\n');
			}

			for (OrbitingPlot p : universe.plots()) {
				FaceTransform t = p.transform();
				out.append(p.index()).append(' ').append(p.name()).append(' ').append(p.kind()).append(' ').append(p.orbit()).append(' ').append(p.reach())
						.append(' ').append(p.seed()).append(' ').append(p.scale()).append(" at ").append(t.originX()).append(',').append(t.originY()).append(',')
						.append(t.originZ()).append('\n');
			}
		}

		return out.toString();
	}
}
