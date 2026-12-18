package dev.outercraft.worldgen.alien;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;

import dev.outercraft.universe.PlanetType;

class AlienKindTest {
	@Test
	void harderWorldsHaveMore() {
		for (AlienKind kind : new AlienKind[] {AlienKind.CRASHED_SHIP, AlienKind.MONOLITH}) {
			assertTrue(kind.chance(PlanetType.TEMPERATE) < kind.chance(PlanetType.DESERT));
			assertTrue(kind.chance(PlanetType.DESERT) < kind.chance(PlanetType.ROCKY_MOON));
			assertEquals(kind.chance(PlanetType.HOTHOUSE), kind.chance(PlanetType.SCORCHED));
		}
	}

	@Test
	void noneOnGasGiantsOrTheStar() {
		for (AlienKind kind : AlienKind.values()) {
			assertEquals(0, kind.chance(PlanetType.GAS_GIANT));
			assertEquals(0, kind.chance((PlanetType) null));
		}
	}

	@Test
	void outpostsOnlyWhereThereIsNoAir() {
		assertTrue(AlienKind.OUTPOST.chance(PlanetType.ROCKY_MOON) > 0);
		assertTrue(AlienKind.OUTPOST.chance(PlanetType.SCORCHED) > 0);
		assertEquals(0, AlienKind.OUTPOST.chance(PlanetType.TEMPERATE));
		assertEquals(0, AlienKind.OUTPOST.chance(PlanetType.DESERT));
		assertEquals(0, AlienKind.OUTPOST.chance(PlanetType.HOTHOUSE));
	}
}
