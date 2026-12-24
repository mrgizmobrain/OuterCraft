package dev.outercraft.universe;

import java.nio.charset.StandardCharsets;
import java.util.stream.Collectors;
import java.util.zip.CRC32;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;

/**
 * The systems round other stars, and other galaxies' first systems, stay exactly as they were made before twin planets
 * joined them (Phase 9), by every set of rules a saved world can have: their bodies, belts, clusters and stations, and
 * what each world is like. Someone may have built there. (Home's own are {@link HomeSystemUnchangedTest}'s.)
 */
class OtherSystemsUnchangedTest {
	private static final long[] SEEDS = {1, -987654321L};
	private static final double[][] SIZES = {{1.5, 1}, {1.5, WorldScale.ORBITS_MIN}, {0.25, WorldScale.ORBITS_MAX}, {10, 1}};
	private static final int SYSTEMS = 60, GALAXIES = 6;

	/** One fingerprint per rule set: those before Phase 9's (rules 4, with twin planets) taken from the code as it was before it (2026-12-22). */
	private static final long[] EXPECTED = {2839324353L, 2643925552L, 1298018005L, 1411385994L, 2820495996L, 663091697L};

	@AfterEach
	void backToTheDefault() {
		Universe.setCurrent(null);
	}

	@Test
	void otherSystemsAreAsTheyWere() {
		long[] found = new long[EXPECTED.length];

		for (int rules = 0; rules < EXPECTED.length; rules++) {
			CRC32 crc = new CRC32();

			for (long seed : SEEDS) {
				for (double[] size : SIZES) {
					Universe home = Universe.forSeed(seed, size[0], size[1], rules);
					Universe.setCurrent(home);
					int count = Interstellar.of(home).count();

					for (int k = 0; k < SYSTEMS; k++) {
						// The nearest ones, which are likeliest to have been gone to, and some all through the galaxy.
						int number = k < SYSTEMS / 2 ? k + 1 : 1 + (int) ((count - 2L) * k / SYSTEMS);
						describe(Universe.system(number), crc);
					}

					for (int galaxy = 1; galaxy <= GALAXIES; galaxy++) {
						describe(Universe.forSeed(seed, size[0], size[1], rules, galaxy), crc);
					}
				}
			}

			found[rules] = crc.getValue();
			System.out.println("Other systems' fingerprint, rules " + rules + ": " + found[rules]);
		}

		for (int rules = 0; rules < EXPECTED.length; rules++) {
			assertEquals(EXPECTED[rules], found[rules], "other systems by rules " + rules + " should be as they were");
		}
	}

	private static void describe(Universe universe, CRC32 crc) {
		StringBuilder out = new StringBuilder();

		for (BodySpec b : universe.bodies()) {
			out.append(b.index()).append(' ').append(b.name()).append(' ').append(b.halfWidth()).append(' ').append(b.seed()).append(' ').append(b.terrainAmplitude())
					.append(' ').append(b.kind()).append(' ').append(b.orbit()).append(' ').append(b.scale()).append(' ').append(b.influence()).append(' ')
					.append(b.mu()).append(' ').append(b.spin()).append(' ').append(b.orbits()).append(' ').append(b.system()).append(' ').append(b.galaxy())
					.append(b.isTwin() ? " twin " + b.twin() : "");
			PlanetTraits world = universe.traits(b);

			if (world != null) {
				// (A set's order is its own each time the game is run, so the features are put in order.)
				out.append(' ').append(world.type()).append(' ').append(world.warmth()).append(' ').append(world.air()).append(' ').append(world.airDensity())
						.append(' ').append(world.sea()).append(' ').append(world.oceanShare()).append(' ').append(world.ice()).append(' ').append(world.life()).append(' ')
						.append(world.metals()).append(' ').append(world.features().stream().sorted().map(Enum::name).collect(Collectors.joining(",")));
			}

			out.append('\n');
		}

		universe.belts().forEach(belt -> out.append(belt).append('\n'));

		for (OrbitingPlot p : universe.plots()) {
			out.append(p.index()).append(' ').append(p.name()).append(' ').append(p.kind()).append(' ').append(p.orbit()).append(' ').append(p.reach()).append(' ')
					.append(p.seed()).append(' ').append(p.scale()).append('\n');
		}

		crc.update(out.toString().getBytes(StandardCharsets.UTF_8));
	}
}
