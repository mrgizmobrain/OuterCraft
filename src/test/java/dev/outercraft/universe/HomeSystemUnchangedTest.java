package dev.outercraft.universe;

import java.nio.charset.StandardCharsets;
import java.util.zip.CRC32;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;


/**
 * The home system stays exactly as it was made before other stars' systems joined the world (Phase 7b): its
 * bodies, belt, clusters and stations, at every world size, orbit size and set of rules. Where each one's maps and
 * space are is not counted since Phase 7c.4, which moved them all on purpose (the whole galaxy the whole world): the
 * fingerprints were taken again then, without them.
 */
class HomeSystemUnchangedTest {
	private static final long[] SEEDS = {0, 1, -987654321L, 0x5EED_CAFE_F00DL};
	private static final double[] SCALES = {0.25, 0.5, 1, 1.5, 2, 3, 5, 10};
	private static final double[] ORBITS = {WorldScale.ORBITS_MIN, WorldScale.ORBITS_DEFAULT, WorldScale.ORBITS_MAX};

	/**
	 * One fingerprint per rule set, over every seed, size and orbit size. Phase 8's (rules 2) are 1's: its worlds differ in
	 * what they are like, not in their sizes and orbits. Phase 9's (rules 4) have twin planets, and rules 5 planets by a plan of the system
	 * (6 are 5's: only their frozen ground differs).
	 */
	private static final long[] EXPECTED = {471466708L, 2882520420L, 2882520420L, 2882520420L, 2206287759L, 3576509470L, 3576509470L};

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
			crc.update(all.toString().getBytes(StandardCharsets.UTF_8));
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
			for (BodySpec b : universe.bodies()) {
				out.append(b.index()).append(' ').append(b.name()).append(' ').append(b.halfWidth()).append(' ').append(b.seed()).append(' ')
						.append(b.terrainAmplitude()).append(' ').append(b.kind()).append(' ').append(b.orbit()).append(' ').append(b.scale()).append(' ')
						.append(b.influence()).append(' ').append(b.mu()).append(' ').append(b.spin()).append(' ').append(b.orbits())
						.append(b.isTwin() ? " twin " + b.twin() : "").append('\n');
			}

			for (Belt belt : universe.belts()) {
				out.append(belt).append('\n');
			}

			for (OrbitingPlot p : universe.plots()) {
				out.append(p.index()).append(' ').append(p.name()).append(' ').append(p.kind()).append(' ').append(p.orbit()).append(' ').append(p.reach())
						.append(' ').append(p.seed()).append(' ').append(p.scale()).append('\n');
			}
		}

		return out.toString();
	}
}
