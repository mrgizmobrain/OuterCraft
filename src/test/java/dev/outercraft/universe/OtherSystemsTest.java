package dev.outercraft.universe;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.EnumMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.regex.Pattern;
import java.util.stream.IntStream;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

import dev.outercraft.galaxy.Galaxy;
import dev.outercraft.math.CubeFace;
import dev.outercraft.math.FaceTransform;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** The systems round the galaxy's other stars (Phase 7b): made on demand, by the same rules as home's, by their star's kind. */
class OtherSystemsTest {
	private static final long SEED = 0x7B_5EEDL;

	@AfterEach
	void backToTheDefault() {
		Universe.setCurrent(null);
	}

	private static Universe home(double scale, double orbits) {
		Universe home = Universe.forSeed(SEED, scale, orbits, SystemGenerator.RULES_CURRENT);
		Universe.setCurrent(home);
		return home;
	}

	/** The first few systems of each kind of star, of those that are systems (those that can be flown to; the rest are only in the sky). */
	private static Map<Galaxy.Kind, List<Integer>> byKind(Galaxy galaxy, int each) {
		Map<Galaxy.Kind, List<Integer>> found = new EnumMap<>(Galaxy.Kind.class);

		for (Galaxy.StarSystem star : galaxy.systems()) {
			if (star.index() > 0 && Interstellar.of(Universe.layout()).reachable(star.index())) {
				List<Integer> list = found.computeIfAbsent(star.kind(), k -> new ArrayList<>());

				if (list.size() < each) {
					list.add(star.index());
				}
			}
		}

		return found;
	}

	@Test
	void otherSystemsAreNamedByCatalog() {
		Universe home = home(1, 1);
		assertEquals("Lantern", home.star().name());
		assertTrue(home.bodies().stream().anyMatch(b -> b.name().equals("Cradle")), "home keeps its names");

		for (List<Integer> numbers : byKind(Galaxy.of(home), 2).values()) {
			for (int number : numbers) {
				Universe system = Universe.system(number);
				String star = SystemGenerator.CATALOG + "-" + number;
				assertEquals(star, system.star().name());
				// Twin planets (Phase 9) go round it as one: they share a letter, A and B.
				List<BodySpec> planets = system.bodies().stream().filter(b -> b.kind() == BodySpec.Kind.PLANET && !b.isSecondTwin())
						.sorted(Comparator.comparingDouble(b -> b.orbit().semiMajorAxis())).toList();

				for (int i = 0; i < planets.size(); i++) {
					BodySpec planet = planets.get(i);
					assertEquals(star + "-" + (char) ('b' + i) + (planet.isTwin() ? "A" : ""), planet.name(), "planets b, c, d outward");

					if (planet.isTwin()) {
						assertEquals(star + "-" + (char) ('b' + i) + "B", system.twin(planet).name());
					}
				}

				for (BodySpec moon : system.bodies().stream().filter(b -> b.kind() == BodySpec.Kind.MOON).toList()) {
					assertTrue(moon.name().matches(Pattern.quote(system.body(moon.orbit().parent()).name()) + "-\\d+"), "a moon after its planet: " + moon.name());
				}

				for (OrbitingPlot plot : system.plots()) {
					assertTrue(plot.name().startsWith(star + "-"), "every plot after the star or a planet: " + plot.name());
				}

				Set<String> names = new HashSet<>();
				system.bodies().forEach(b -> assertTrue(names.add(b.name().toLowerCase(Locale.ROOT)), "names differ: " + b.name()));
			}
		}
	}

	@Test
	void everyStarHasASystemMadeOnceTheSameWay() {
		Universe home = home(1.5, 1);
		Galaxy galaxy = Galaxy.of(home);

		for (List<Integer> numbers : byKind(galaxy, 3).values()) {
			for (int number : numbers) {
				Universe system = Universe.system(number);
				assertNotNull(system);
				assertSame(system, Universe.system(number), "made once and kept");
				assertEquals(number, system.system());
				assertEquals(home.galaxySeed(), system.galaxySeed());
				assertEquals(galaxy.systems().get(number), system.starSystem());

				SystemGenerator.Generated again = SystemGenerator.otherSystem(SEED, number, galaxy.systems().get(number), 1.5, 1, galaxy.seed(),
						SystemGenerator.RULES_CURRENT);
				// (By Phase 8's rules the planets close in are then locked to their star.)
				assertEquals(system.bodies(), system.rules() >= SystemGenerator.RULES_TRAITS ? Universe.lockSpins(again.bodies(), system.systemTraits()) : again.bodies(),
						"the same from the same seed");
				assertEquals(system.plots(), again.plots());

				BodySpec star = system.star();
				assertTrue(star.isStar() && star.index() == PlotLayout.OTHER_STAR);
				assertEquals(galaxy.name(number), star.name());
				assertTrue(system.bodies().size() <= BodySpec.PER_SYSTEM && system.plots().size() <= OrbitingPlot.PER_SYSTEM);
				assertTrue(system.bodies().stream().allMatch(b -> b.system() == number) && system.plots().stream().allMatch(p -> p.system() == number));
				// (One at least, to come to: few round some, since RULES_VARIED; before, never less than two.)
				assertTrue(system.bodies().stream().anyMatch(b -> b.kind() == BodySpec.Kind.PLANET), "planets round " + star.name());
				// Pulling by its mass: a year at Cradle's distance as long as round a star that heavy.
				assertEquals(home.star().mu() * galaxy.systems().get(number).mass(), star.mu(), 1e-9 * star.mu());

				Set<String> names = new HashSet<>();
				system.bodies().forEach(b -> assertTrue(names.add(b.name().toLowerCase(Locale.ROOT)), "names in a system differ"));
				assertTrue(system.home().kind() == BodySpec.Kind.PLANET, "arrivals come to a planet");
			}
		}
	}

	@Test
	void planetsFollowTheirStarsLight() {
		home(1.5, 1);
		Galaxy galaxy = Galaxy.of(Universe.layout());
		Map<Galaxy.Kind, List<Integer>> kinds = byKind(galaxy, 25);
		int cold = 0, redPlanets = 0, hot = 0, bluePlanets = 0;

		for (int number : kinds.get(Galaxy.Kind.RED_DWARF)) {
			Universe system = Universe.system(number);

			for (BodySpec body : system.bodies()) {
				if (body.kind() == BodySpec.Kind.PLANET && !body.isTwin()) {
					redPlanets++;
					PlanetType type = system.type(body);
					cold += type == PlanetType.FROZEN || type == PlanetType.GAS_GIANT ? 1 : 0;
					// Crowded in, nearer than any of home's.
					assertTrue(body.orbit().semiMajorAxis() < SystemGenerator.OUTERMOST * 1.5, body.name());
				}
			}
		}

		assertTrue(cold > 0.4 * redPlanets && cold < 0.75 * redPlanets, "about half of red dwarfs' planets are cold: " + cold + " of " + redPlanets);

		for (int number : kinds.get(Galaxy.Kind.BLUE_GIANT)) {
			Universe system = Universe.system(number);

			for (BodySpec body : system.bodies()) {
				if (body.kind() == BodySpec.Kind.PLANET) {
					bluePlanets++;
					PlanetType type = system.type(body);
					hot += type == PlanetType.SCORCHED || type == PlanetType.HOTHOUSE || type == PlanetType.DESERT ? 1 : 0;
				}
			}
		}

		// (All of them, before RULES_VARIED.)
		assertTrue(hot > 0.55 * bluePlanets, "most of a blue giant's planets are hot: " + hot + " of " + bluePlanets);

		// The most temperate planet is where arrivals come, as near Cradle's warmth as the system has.
		for (List<Integer> numbers : kinds.values()) {
			for (int number : numbers) {
				Universe system = Universe.system(number);
				double luminosity = system.light();
				double arrival = Math.abs(Math.log(PlanetType.warmth(system.home(), luminosity)));

				for (BodySpec body : system.bodies()) {
					if (body.kind() == BodySpec.Kind.PLANET && !body.isSecondTwin()) {
						assertTrue(arrival <= Math.abs(Math.log(PlanetType.warmth(body, luminosity))) + 1e-12);
					}
				}
			}
		}
	}

	@Test
	void everyBodyIsFoundAgainWhereItIs() {
		for (double scale : new double[] {0.25, 1.5, 10}) {
			for (double orbits : new double[] {WorldScale.ORBITS_MIN, WorldScale.ORBITS_MAX}) {
				Universe home = home(scale, orbits);
				Interstellar map = Interstellar.of(home);
				int count = map.count();
				// Only the systems that can be flown to are systems at all, numbered first; the rest are only in the sky.
				int[] real = IntStream.range(1, count).toArray();
				System.out.printf("%.2fx, orbits %.2f: %d systems can be flown to%n", scale, orbits, real.length);
				assertTrue(real.length >= 500, scale + "x, orbits " + orbits + ": only " + real.length);
				IntStream.range(count, count + 3).forEach(i -> assertEquals(null, Universe.system(i), "far off: " + i));

				for (int number : new int[] {real[0], real[Math.min(1, real.length - 1)], real[real.length / 2], real[real.length - 1]}) {
					Universe system = Universe.system(number);

					for (BodySpec body : system.bodies()) {
						if (body.hasSurface()) {
							for (CubeFace face : CubeFace.ALL) {
								FaceTransform t = body.faceTransform(face);
								assertEquals(body, home.bodyAt(t.originX(), t.originZ()), body.name() + " at " + scale + "x");
								assertEquals(new Frame(body, face), home.frameAt(t.originX(), t.originY(), t.originZ()));
							}
						}

						FaceTransform space = body.spaceTransform();
						assertEquals(body, home.spaceBodyAt(space.originX(), space.originY(), space.originZ()), body.name() + "'s space at " + scale + "x, orbits " + orbits);
					}

					for (OrbitingPlot plot : system.plots()) {
						FaceTransform t = plot.transform();
						assertEquals(plot, home.plotAt(t.originX(), t.originZ()));
						assertEquals(system.body(plot.parent()), home.frameAt(t.originX(), t.originY(), t.originZ()).body());
					}

					// Asked about one of its bodies, any system answers as that system would.
					BodySpec planet = system.home();
					assertEquals(system.parent(planet), home.parent(planet));
					assertEquals(system.children(planet), home.children(planet));
					assertEquals(system.type(planet), home.type(planet));
				}

				// Home is where it always was.
				assertEquals(home.home(), home.bodyAt(home.home().faceTransform(CubeFace.POS_Y).originX(), home.home().faceTransform(CubeFace.POS_Y).originZ()));
			}
		}
	}

	@Test
	void everyStarHasItsOwnName() {
		Galaxy galaxy = Galaxy.of(home(1.5, 1));
		Set<String> names = new HashSet<>();

		for (String name : galaxy.names()) {
			assertTrue(names.add(name.toLowerCase(Locale.ROOT)), "only one star is called " + name);
			assertTrue(name.matches("[A-Za-z]+(-[0-9]+)?"), "a name a command can take: " + name);
		}

		assertEquals("Lantern", galaxy.name(0));
		assertEquals(17, galaxy.byName(galaxy.name(17).toUpperCase(Locale.ROOT)));
	}
}
