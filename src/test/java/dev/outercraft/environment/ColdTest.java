package dev.outercraft.environment;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;

import dev.outercraft.universe.BodySpec;
import dev.outercraft.universe.PlanetType;
import dev.outercraft.universe.Universe;
import dev.outercraft.worldgen.FrozenCaverns;

/** A frozen world's cold (6c.4 milestone 4): how fast it freezes, what leather does, where it is warm. */
class ColdTest {
	/** The game's mark for frozen through. */
	private static final int REQUIRED = 140;

	/** Bare, a player freezes through in 30 seconds; each piece of leather takes a quarter off; four keep the cold out. */
	@Test
	void leatherSlowsTheColdAndAFullSetStopsIt() {
		assertEquals(30 * 20, REQUIRED / Cold.perTick(0, REQUIRED), 1e-9);
		assertEquals(0.75 * Cold.perTick(0, REQUIRED), Cold.perTick(1, REQUIRED), 1e-12);
		assertEquals(0.25 * Cold.perTick(0, REQUIRED), Cold.perTick(3, REQUIRED), 1e-12);
		assertEquals(0, Cold.perTick(4, REQUIRED), 1e-12);
	}

	/** The crust is cold down to about where the caverns' ceilings are, never less than their roof's thickness; the depths below are warm. */
	@Test
	void theDepthsAreWarm() {
		for (long seed = 1; seed <= 8; seed++) {
			Universe universe = Universe.forSeed(seed, 1.5);

			for (BodySpec body : universe.bodies()) {
				if (body.kind() == BodySpec.Kind.PLANET && universe.type(body) == PlanetType.FROZEN) {
					FrozenCaverns caverns = FrozenCaverns.of(body);
					double warm = caverns.warmBelow();
					assertTrue(warm >= 14 && warm < caverns.middle(), body.name() + ": warm from " + warm + " down, the caverns' middle " + caverns.middle());
				}
			}
		}
	}
}
