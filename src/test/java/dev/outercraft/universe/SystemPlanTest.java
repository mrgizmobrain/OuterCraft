package dev.outercraft.universe;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

import dev.outercraft.galaxy.Galaxy;

import static org.junit.jupiter.api.Assertions.assertTrue;

/** How systems are laid out since 2026-12-23 ({@link SystemPlan}): each after its star, unlike the next, with nothing in anything's way. */
class SystemPlanTest {
	private static final double[] SCALES = {WorldScale.MIN, 1, 1.5, 4, WorldScale.MAX}, ORBITS = {WorldScale.ORBITS_MIN, 1, WorldScale.ORBITS_MAX};

	@AfterEach
	void backToTheDefault() {
		Universe.setCurrent(null);
	}

	@Test
	void nothingIsInAnythingsWayAtAnySize() {
		for (double scale : SCALES) {
			for (double orbits : ORBITS) {
				Universe home = Universe.forSeed(11, scale, orbits, SystemGenerator.RULES_VARIED);
				Universe.setCurrent(home);

				for (int n = 0; n <= 60; n++) {
					Universe system = n == 0 ? home : home.systemFor(n);
					List<BodySpec> bodies = system.bodies();
					String where = "system " + n + " at " + scale + "x, orbits " + orbits + "x: ";
					assertTrue(bodies.size() <= BodySpec.PER_SYSTEM && system.plots().size() <= OrbitingPlot.PER_SYSTEM, where + bodies.size() + " bodies, " + system.plots().size() + " plots");

					for (BodySpec body : bodies) {
						// (Among those placed before it, by the generator's own rules.)
						if (body.index() > system.star().index() && !body.isTwin()) {
							assertTrue(SystemGenerator.fits(bodies.subList(0, body.index()), body), where + body.name() + " does not fit");
						}
					}

					belts(system, where);
				}
			}
		}
	}

	/** Each belt clear of the planets' skies and of the next belt. */
	private static void belts(Universe system, String where) {
		double clearance = SystemGenerator.CLEARANCE * system.star().scale();
		List<double[]> rings = new ArrayList<>();

		for (OrbitingPlot plot : system.plotsAround(system.star())) {
			double r = plot.orbit().semiMajorAxis();
			rings.add(new double[] {r, plot.reach(), plot.orbit().meanAnomalyAtEpoch()});

			for (BodySpec body : system.bodies()) {
				if (body.orbit() != null && body.orbit().parent() == system.star().index()) {
					double influence = Universe.influenceRadius(body);
					assertTrue(r + plot.reach() + clearance <= body.orbit().periapsis() - influence + 1e-6 || r - plot.reach() - clearance >= body.orbit().apoapsis() + influence - 1e-6,
							where + plot.name() + " runs into " + body.name());
				}
			}
		}

		for (int i = 0; i < rings.size(); i++) {
			for (int j = 0; j < i; j++) {
				double[] a = rings.get(i), b = rings.get(j);

				// On one lane they keep their places in it; else the lanes are apart.
				if (Math.abs(a[0] - b[0]) < 1e-6) {
					double turn = Math.abs(Math.IEEEremainder(a[2] - b[2], 2 * Math.PI));
					assertTrue(2 * a[0] * Math.sin(turn / 2) > a[1] + b[1], where + "two clusters of one lane");
				} else {
					assertTrue(Math.abs(a[0] - b[0]) > a[1] + b[1], where + "two lanes of clusters " + Math.abs(a[0] - b[0]) + " apart");
				}
			}
		}
	}

	@Test
	void systemsDifferAndFollowTheirStars() {
		Universe home = Universe.forSeed(1, 1.5, 1, SystemGenerator.RULES_VARIED);
		Universe.setCurrent(home);
		int systems = 400, few = 0, many = 0;
		int[] belts = new int[4];
		List<Double> dim = new ArrayList<>(), sunlike = new ArrayList<>();
		int mild = 0, giants = 0, dimPlanets = 0;

		for (int n = 1; n <= systems; n++) {
			Universe system = home.systemFor(n);
			List<BodySpec> planets = system.bodies().stream().filter(b -> b.kind() == BodySpec.Kind.PLANET && !b.isSecondTwin()).toList();
			assertTrue(!planets.isEmpty(), "somewhere to go in system " + n);
			few += planets.size() <= 2 ? 1 : 0;
			many += planets.size() >= 6 ? 1 : 0;
			belts[system.belts().size()]++;
			Galaxy.Kind kind = system.systemTraits().kind();

			for (BodySpec planet : planets) {
				double out = planet.orbit().semiMajorAxis();
				PlanetTraits world = system.traits(planet);

				if (kind == Galaxy.Kind.RED_DWARF) {
					dim.add(out);
					dimPlanets++;
					mild += world.warmth() > PlanetType.COOL ? 1 : 0;
				} else if (kind == Galaxy.Kind.YELLOW_DWARF || kind == Galaxy.Kind.WHITE) {
					sunlike.add(out);
				}

				if (world.giant()) {
					giants++;
					assertTrue(world.warmth() < 1.05 * PlanetType.FROST_LINE, planet.name() + " a giant at warmth " + world.warmth());
				}
			}
		}

		Collections.sort(dim);
		Collections.sort(sunlike);
		System.out.printf("%d systems: %d with one or two planets, %d with six or more; belts %s; %d giants; red dwarfs' planets %.0f out on average, sunlike stars' %.0f; %d of %d of red dwarfs' mild or warm%n",
				systems, few, many, java.util.Arrays.toString(belts), giants, dim.get(dim.size() / 2), sunlike.get(sunlike.size() / 2), mild, dimPlanets);
		assertTrue(few > 0.05 * systems && many > 0.1 * systems, few + " systems with few planets, " + many + " with many");
		assertTrue(belts[0] > 0.1 * systems && belts[1] > 0.2 * systems && belts[2] + belts[3] > 0.05 * systems, "belts: " + java.util.Arrays.toString(belts));
		assertTrue(dim.get(dim.size() / 2) < sunlike.get(sunlike.size() / 2), "red dwarfs' planets are the nearer in");
		// (Before, nine in ten round a red dwarf were frozen or giants, by its light alone.)
		assertTrue(mild > 0.3 * dimPlanets, "red dwarfs have mild and warm worlds: " + mild + " of " + dimPlanets);
		assertTrue(giants > 100, giants + " giants");
	}
}
