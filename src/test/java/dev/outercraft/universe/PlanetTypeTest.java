package dev.outercraft.universe;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.EnumMap;
import java.util.Map;

import org.junit.jupiter.api.Test;

/** Which kind of world each body is, across many worlds. */
class PlanetTypeTest {
	@Test
	void typesAcrossManyWorlds() {
		Map<PlanetType, Integer> seen = new EnumMap<>(PlanetType.class);

		for (long seed = 0; seed < 200; seed++) {
			Universe universe = Universe.forSeed(seed * 7919, 1.5);
			StringBuilder line = new StringBuilder();

			for (BodySpec body : universe.bodies()) {
				PlanetType type = PlanetType.of(universe, body);

				if (body.isStar()) {
					assertNull(type);
					continue;
				}

				seen.merge(type, 1, Integer::sum);

				if (body.kind() == BodySpec.Kind.PLANET) {
					line.append(String.format(" %s(%d, %.2f)=%s", body.name(), PlanetType.size(body), PlanetType.warmth(body), type.name().toLowerCase()));
				}
			}

			assertEquals(PlanetType.TEMPERATE, PlanetType.of(universe, universe.home()), "Cradle is always temperate");
			assertEquals(PlanetType.ROCKY_MOON, PlanetType.of(universe, universe.body(SystemGenerator.HOME_MOON)), "Pebble is always rocky");

			if (seed < 6) {
				System.out.println("seed " + seed * 7919 + ":" + line);
			}
		}

		System.out.println("Over 200 worlds: " + seen);

		for (PlanetType type : PlanetType.values()) {
			assertTrue(seen.getOrDefault(type, 0) > 0, type + " should turn up in some world");
		}
	}

	/** Each type sits where its physics puts it: by warmth, size, and for moons their planet. */
	@Test
	void typesFollowTheirRules() {
		int withThinAir = 0, withOcean = 0, withUnbreathable = 0;

		for (long seed = 0; seed < 200; seed++) {
			Universe universe = Universe.forSeed(seed * 7919, 1.5);
			boolean thin = false, ocean = false, unbreathable = false;

			for (BodySpec body : universe.bodies()) {
				PlanetType type = PlanetType.of(universe, body);

				if (type == null) {
					continue;
				}

				String about = "seed " + seed * 7919 + " " + body.name() + " (" + type + ")";
				thin |= type.air() == PlanetType.Air.THIN;
				ocean |= type == PlanetType.OCEAN;
				unbreathable |= type.air() == PlanetType.Air.TOXIC || type.air() == PlanetType.Air.GAS;
				assertEquals(body.kind() == BodySpec.Kind.MOON, type.isMoon(), about);

				if (type.isMoon()) {
					BodySpec parent = universe.parent(body);
					PlanetType around = PlanetType.of(universe, parent);
					assertTrue(type != PlanetType.ICY_MOON || around == PlanetType.GAS_GIANT, "icy moons go round gas giants: " + about);
					assertTrue(around != PlanetType.GAS_GIANT || type != PlanetType.ROCKY_MOON, "a gas giant's moons are icy or volcanic: " + about);
					assertTrue(type != PlanetType.VOLCANIC_MOON || body.orbit().semiMajorAxis() <= PlanetType.TIDAL * parent.ceilingRadius(),
							"volcanic moons orbit close: " + about);
					continue;
				}

				if (body.index() == SystemGenerator.HOME) {
					continue;
				}

				double warmth = PlanetType.warmth(body);
				int size = PlanetType.size(body);

				switch (type) {
					case SCORCHED, HOTHOUSE -> assertTrue(warmth > PlanetType.WARM, "scorched worlds and hothouses lie close to the star: " + about);
					case OCEAN, TEMPERATE -> assertTrue(warmth > PlanetType.COOL && warmth <= PlanetType.WARM, "water stays liquid only so far out: " + about);
					case GAS_GIANT -> assertTrue(warmth <= PlanetType.FROST_LINE && size >= PlanetType.BIG, "gas giants are big and past the frost line: " + about);
					case FROZEN -> assertTrue(warmth <= PlanetType.COOL, "frozen worlds lie out where it is cold: " + about);
					default -> {
					}
				}

				assertTrue(type != PlanetType.HOTHOUSE || size >= PlanetType.BIG, "only big worlds keep air that thick that close in: " + about);
				assertTrue(type != PlanetType.SCORCHED || size < PlanetType.BIG, "big worlds that close in are hothouses: " + about);
			}

			withThinAir += thin ? 1 : 0;
			withOcean += ocean ? 1 : 0;
			withUnbreathable += unbreathable ? 1 : 0;
		}

		System.out.printf("Of 200 worlds, %d have a world of thin air, %d an ocean world, %d one of toxic air or gas%n", withThinAir, withOcean, withUnbreathable);
	}

	/** A client, sent the bodies, works out the same types as the server. */
	@Test
	void clientsAgree() {
		for (long seed : new long[] {0, 1, 42, 20261121}) {
			Universe server = Universe.forSeed(seed, 1.5);
			Universe client = Universe.of(server.bodies(), server.belts(), server.plots());

			for (BodySpec body : server.bodies()) {
				assertEquals(PlanetType.of(server, body), PlanetType.of(client, body), body.name());
			}
		}
	}

	/**
	 * Air like Cradle's can be breathed, and (for now) thin air; any air at all carries sound and burns
	 * what comes in fast; thin air is less dense than Cradle's, toxic air and gas more. Every world of
	 * air that cannot be breathed is lifeless, and frozen worlds' life is all below.
	 */
	@Test
	void airs() {
		for (PlanetType.Air air : PlanetType.Air.values()) {
			assertEquals(air == PlanetType.Air.BREATHABLE || air == PlanetType.Air.THIN, air.breathable(), air.name());
			assertEquals(air != PlanetType.Air.NONE, air.any(), air.name());
			assertEquals(air.any(), air.density() > 0, air.name());
		}

		assertTrue(PlanetType.Air.THIN.density() < 1 && PlanetType.Air.TOXIC.density() > 1 && PlanetType.Air.GAS.density() > PlanetType.Air.TOXIC.density());

		for (PlanetType type : PlanetType.values()) {
			assertTrue(!type.isMoon() || !type.air().any(), "moons have no air: " + type);
			assertTrue(type.air().breathable() || type.lifeless(), "worlds of air that cannot be breathed are lifeless: " + type);
			assertEquals(type == PlanetType.FROZEN, type.livesBelow(), "only frozen worlds' life is below: " + type);
			assertTrue(!type.air().breathable() || !type.lifeless() || type.livesBelow(), "worlds of good air are alive, if only below: " + type);
			assertTrue(!type.hasWater() || type.air().any(), "water needs air over it: " + type);
		}
	}
}
