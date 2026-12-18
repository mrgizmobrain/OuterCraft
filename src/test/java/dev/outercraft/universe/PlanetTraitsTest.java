package dev.outercraft.universe;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.EnumSet;
import java.util.Set;

import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import net.minecraft.SharedConstants;
import net.minecraft.server.Bootstrap;

import dev.outercraft.universe.PlanetTraits.Feature;

/** Phase 8a: every kind of world's own traits answer every question as the kind of world itself used to. */
class PlanetTraitsTest {
	@BeforeAll
	static void startMinecraft() {
		SharedConstants.tryDetectVersion();
		Bootstrap.bootStrap();
	}

	@Test
	void eachTypesTraitsAnswerAsTheTypeDid() {
		for (PlanetType type : PlanetType.values()) {
			PlanetTraits world = PlanetTraits.of(type, 0.9);
			String about = type.name();
			assertEquals(type, world.type(), about);
			assertEquals(0.9, world.warmth(), about);
			assertEquals(type.air(), world.air(), about);
			assertEquals(type.air().density(), world.airDensity(), 1e-12, about);
			assertEquals(Set.of(PlanetType.TEMPERATE, PlanetType.OCEAN, PlanetType.DESERT, PlanetType.FROZEN).contains(type), world.hasWater(), about);
			assertEquals(type == PlanetType.HOTHOUSE, world.hasLavaSeas(), about);
			assertEquals(world.hasWater() || world.hasLavaSeas(), world.hasSeas(), about);
			assertEquals(type == PlanetType.HOTHOUSE, world.has(Feature.SULFUR_CAVES), about);
			assertEquals(type == PlanetType.SCORCHED, world.cratered(), about);
			assertEquals(!type.air().breathable() || type == PlanetType.FROZEN, world.lifeless(), about);
			assertEquals(type == PlanetType.FROZEN, world.livesBelow(), about);
			assertEquals(type == PlanetType.FROZEN, world.has(Feature.FROZEN_CAVERNS), about);
			assertEquals(type == PlanetType.FROZEN, world.frozen(), about);
			assertEquals(type == PlanetType.DESERT, world.dry(), about);
			assertEquals(type == PlanetType.DESERT, world.has(Feature.DUNES), about);
			assertEquals(type == PlanetType.OCEAN, world.oceanWorld(), about);
			assertEquals(type == PlanetType.GAS_GIANT, world.giant(), about);
			assertEquals(type == PlanetType.HOTHOUSE, world.hazy(), about);
			assertEquals(type == PlanetType.ICY_MOON, world.has(Feature.ICY_CRUST), about);
			assertEquals(type == PlanetType.HOTHOUSE || type == PlanetType.VOLCANIC_MOON, world.has(Feature.VOLCANOES), about);
			assertEquals(type == PlanetType.SCORCHED ? 2 : 1, world.metals(), about);
		}
	}

	@Test
	void oceanSharesAreTheOldOnes() {
		assertEquals(0.85, PlanetType.OCEAN.traits().oceanShare());
		assertEquals(0.12, PlanetType.DESERT.traits().oceanShare());
		assertEquals(0.25, PlanetType.FROZEN.traits().oceanShare());
		assertEquals(0.2, PlanetType.SCORCHED.traits().oceanShare());
		assertEquals(0.3, PlanetType.HOTHOUSE.traits().oceanShare());
		assertEquals(1.0 / 3, PlanetType.TEMPERATE.traits().oceanShare());
		assertEquals(1, PlanetType.OCEAN.traits().oceanic());
		assertEquals(0, PlanetType.TEMPERATE.traits().oceanic());
		assertEquals(0, PlanetType.DESERT.traits().oceanic());
	}

	@Test
	void featuresCannotBeChangedAfterwards() {
		EnumSet<Feature> some = EnumSet.of(Feature.DUNES);
		PlanetTraits world = new PlanetTraits(PlanetType.DESERT, 1, PlanetType.Air.THIN, 0.37, 0, PlanetTraits.Sea.WATER, 0.12, 0, 1, 0, 1, 1, 0, some);
		some.add(Feature.GIANT);
		assertEquals(Set.of(Feature.DUNES), world.features());
		assertEquals(PlanetType.DESERT.traits(), world);
	}

	@Test
	void everyBodyHasItsTypesTraitsAndItsWarmth() {
		for (long seed = 1; seed <= 40; seed++) {
			Universe universe = Universe.forSeed(seed * 7919, 1.5, 1, SystemGenerator.RULES_SHRINK);

			for (BodySpec body : universe.bodies()) {
				PlanetTraits world = universe.traits(body);

				if (body.isStar()) {
					assertNull(world);
					continue;
				}

				assertNotNull(world, body.name());
				assertEquals(universe.type(body), world.type(), body.name());
				BodySpec planet = body.kind() == BodySpec.Kind.MOON ? universe.parent(body) : body;
				double warmth = planet.isCradle() || planet.orbit() == null ? 1 : PlanetType.warmth(planet);
				assertEquals(warmth, world.warmth(), 1e-12, body.name());
				assertEquals(PlanetTraits.of(world.type(), warmth), world, body.name());
			}
		}
	}

	@Test
	void aClientWorksOutTheSameTraitsFromWhatItIsSent() {
		Universe server = Universe.forSeed(-55_555L, 1.5, 1, SystemGenerator.RULES_CURRENT);
		Universe client = new UniversePayload(server).universe();
		assertEquals(server.rules(), client.rules());

		for (BodySpec body : server.bodies()) {
			assertEquals(server.traits(body), client.traits(client.body(body.index())), body.name());
		}

		assertTrue(server.bodies().stream().anyMatch(b -> !b.isStar() && server.traits(b).type() != PlanetType.TEMPERATE));
	}
}
