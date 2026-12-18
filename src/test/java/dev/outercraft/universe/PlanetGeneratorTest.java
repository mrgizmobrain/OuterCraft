package dev.outercraft.universe;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.ArrayList;
import java.util.EnumSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

import net.minecraft.SharedConstants;
import net.minecraft.server.Bootstrap;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import dev.outercraft.galaxy.Galaxy;
import dev.outercraft.galaxy.GalaxyShape;
import dev.outercraft.universe.PlanetTraits.Sea;
import dev.outercraft.universe.PlanetType.Air;

/** Phase 8c: worlds made procedurally, by their warmth, size, star and place in the galaxy. */
class PlanetGeneratorTest {
	private static final long WORLD = 8_675_309L;
	private static final int SYSTEMS = 400;

	@BeforeAll
	static void bootstrap() {
		SharedConstants.tryDetectVersion();
		Bootstrap.bootStrap();
	}

	/** Home and the first {@link #SYSTEMS} other systems of a world made by the rules of Phase 8, at 1x. */
	private static List<Universe> systems() {
		Universe home = Universe.forSeed(WORLD, 1, WorldScale.ORBITS_DEFAULT, SystemGenerator.RULES_TRAITS);
		List<Universe> all = new ArrayList<>(List.of(home));

		for (int n = 1; n <= SYSTEMS; n++) {
			all.add(home.systemFor(n));
		}

		return all;
	}

	/** A world's traits without its terrain recipe, to set beside a type's own. */
	private static PlanetTraits bare(PlanetTraits world) {
		return world.withTerrain(null);
	}

	@Test
	void cradleAndPebbleKeepTheirTraitsAndEveryBodyItsSizeAndOrbit() {
		for (long seed = 1; seed <= 30; seed++) {
			Universe before = Universe.forSeed(seed * 104_729, 1.5, 1, SystemGenerator.RULES_SHRINK);
			Universe now = Universe.forSeed(seed * 104_729, 1.5, 1, SystemGenerator.RULES_TRAITS);
			assertEquals(before.bodies(), now.bodies(), "seed " + seed);

			for (BodySpec body : now.bodies()) {
				if (body.isCradle()) {
					assertEquals(PlanetType.TEMPERATE.traits(), bare(now.traits(body)));
				} else if (body.isPebble()) {
					assertEquals(PlanetType.ROCKY_MOON.traits(), bare(now.traits(body)));
				}
			}
		}
	}

	@Test
	void everyWorldsTraitsAreInRangeAndAgreeWithEachOther() {
		for (Universe system : systems()) {
			for (BodySpec body : system.bodies()) {
				PlanetTraits world = system.traits(body);

				if (body.isStar()) {
					continue;
				}

				assertNotNull(world, body.name());
				String name = body.name() + " (" + world + ")";
				for (double share : new double[] {world.toxicity(), world.oceanShare(), world.ice(), world.dryness(), world.volcanism(), world.lifeBelow()}) {
					assertTrue(share >= 0 && share <= 1, name);
				}

				// Life round an old star can be richer than Cradle's (Phase 8g).
				assertTrue(world.life() >= 0 && world.life() <= PlanetGenerator.MOST_LIFE, name);
				assertTrue(world.airDensity() >= 0 && world.airDensity() <= 6, name);
				assertTrue(world.metals() >= 0.1 && world.metals() <= 6, name);
				assertEquals(body.kind() == BodySpec.Kind.MOON, world.type().isMoon(), name);
				assertEquals(world.type() == PlanetType.GAS_GIANT, world.giant(), name);
				assertTrue(world.life() == 0 || world.air().breathable(), "life only in air it can breathe: " + name);
				assertTrue(world.sea() != Sea.LAVA || world.air() == Air.TOXIC, "lava seas under toxic haze: " + name);
				assertTrue(world.air() != Air.NONE || world.sea() != Sea.WATER && world.airDensity() == 0, "no air, no open water: " + name);
				assertTrue(!world.cratered() || world.air() == Air.NONE || world.type().isMoon(), "craters only where no air wears them: " + name);
			}
		}
	}

	@Test
	void everyKindOfWorldStillOccursAndManyWorldsAreBetweenThem() {
		Set<PlanetType> seen = EnumSet.noneOf(PlanetType.class);
		int rocky = 0, between = 0;

		for (Universe system : systems()) {
			for (BodySpec body : system.bodies()) {
				PlanetTraits world = system.traits(body);

				if (world == null) {
					continue;
				}

				seen.add(world.type());

				if (body.kind() == BodySpec.Kind.PLANET && !world.giant() && !body.isCradle()) {
					rocky++;
					Map<PlanetType, Double> shares = PlanetGenerator.shares(body, world.warmth());
					between += shares.values().stream().filter(s -> s >= 0.2).count() >= 2 ? 1 : 0;
				}
			}
		}

		assertEquals(EnumSet.allOf(PlanetType.class), seen);
		assertTrue(between > 0.1 * rocky, between + " of " + rocky + " rocky planets between two kinds");
	}

	@Test
	void metalsFallFromCoreToRimAndHomeIsTheSun() {
		Universe home = Universe.forSeed(WORLD, 1, WorldScale.ORBITS_DEFAULT, SystemGenerator.RULES_TRAITS);
		Galaxy galaxy = Galaxy.of(home);
		GalaxyShape shape = home.shape();
		assertEquals(SystemTraits.HOME, home.systemTraits());
		assertEquals(1, Galaxy.metals(shape, galaxy.home()));
		assertEquals(Galaxy.HOME_AGE, Galaxy.age(shape, galaxy.home()));
		double inner = 0, outer = 0;
		int inners = 0, outers = 0;

		for (Galaxy.StarSystem star : galaxy.systems()) {
			double out = Math.hypot(star.x(), star.z()) / shape.radius(), metals = Galaxy.metals(shape, star);

			if (star.index() == 0) {
				continue;
			}

			if (out < 0.3) {
				inner += metals;
				inners++;
			} else if (out > 0.7) {
				outer += metals;
				outers++;
			}
		}

		assertTrue(inners > 0 && outers > 0);
		assertTrue(inner / inners > 2 * outer / outers, "inner " + inner / inners + ", outer " + outer / outers);
	}

	@Test
	void youngStarsWorldsAreRestlessAndOldOnesQuiet() {
		double young = 0, old = 0;
		int youngs = 0, olds = 0;

		for (Universe system : systems()) {
			SystemTraits stars = system.systemTraits();
			assertNotNull(stars);

			for (BodySpec body : system.bodies()) {
				PlanetTraits world = system.traits(body);

				if (world == null || body.kind() != BodySpec.Kind.PLANET || world.giant()) {
					continue;
				}

				if (stars.age() < 1) {
					young += world.volcanism();
					youngs++;
				} else if (stars.age() > 6) {
					old += world.volcanism();
					olds++;
				}
			}
		}

		assertTrue(youngs > 0 && olds > 0, youngs + " young, " + olds + " old");
		assertTrue(young / youngs > old / olds + 0.2, "young " + young / youngs + ", old " + old / olds);
	}

	@Test
	void theSameSeedMakesTheSameWorldsAndAClientWorksThemOut() {
		List<Universe> systems = systems();

		for (int n : new int[] {0, 1, 17, 222}) {
			Universe server = systems.get(n);
			Universe client = new UniversePayload(server).universe();
			assertEquals(server.rules(), client.rules());
			assertEquals(server.systemTraits(), client.systemTraits(), "system " + n);

			for (BodySpec body : server.bodies()) {
				assertEquals(server.traits(body), client.traits(client.body(body.index())), "system " + n + ", " + body.name());
			}
		}

		// Not every world of a system the same: its star and their seeds make them differ.
		assertNotEquals(systems.get(1).traits(systems.get(1).bodies().get(1)), systems.get(2).traits(systems.get(2).bodies().get(1)));
	}
}
