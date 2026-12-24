package dev.outercraft.universe;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;

import org.joml.Vector3d;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

import dev.outercraft.galaxy.Galaxy;
import dev.outercraft.handoff.Handoff;
import dev.outercraft.math.CubeFace;
import dev.outercraft.physics.BodyGravity;
import dev.outercraft.physics.GravityField;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** Twin planets (Phase 9, {@link TwinPlanets}): where a pair is, how the two move, what they are like, and their eclipses. */
class TwinPlanetsTest {
	private static final double[] SCALES = {0.25, 0.5, 1, 1.5, 3, 10};
	private static final double[] ORBITS = {WorldScale.ORBITS_MIN, WorldScale.ORBITS_DEFAULT, WorldScale.ORBITS_MAX};

	@AfterEach
	void backToTheDefault() {
		Universe.setCurrent(null);
	}

	private static Universe home(long seed, double scale, double orbits) {
		return Universe.forSeed(seed, scale, orbits, SystemGenerator.RULES_CURRENT);
	}

	/** A system's pair, the first of the two first; null if it has none. */
	private static BodySpec[] pairOf(Universe system) {
		List<BodySpec> twins = system.bodies().stream().filter(BodySpec::isTwin).toList();

		if (twins.isEmpty()) {
			return null;
		}

		assertEquals(2, twins.size(), "one pair at most");
		BodySpec first = twins.getFirst(), second = twins.getLast();
		assertSame(second, system.twin(first));
		assertSame(first, system.twin(second));
		assertFalse(first.isSecondTwin());
		assertTrue(second.isSecondTwin());
		assertSame(system.star(), system.parent(first));
		assertSame(first, system.parent(second));
		assertSame(first, system.aroundStar(second));
		assertSame(first, system.aroundStar(first));
		assertEquals(BodySpec.Kind.PLANET, first.kind());
		assertEquals(BodySpec.Kind.PLANET, second.kind());
		assertEquals(List.of(second), system.children(first), "no moons");
		assertEquals(List.of(), system.children(second), "no moons");
		return new BodySpec[] {first, second};
	}

	@Test
	void homeAlwaysHasAPairNextOutFromCradle() {
		for (double scale : SCALES) {
			for (double orbits : ORBITS) {
				double nearest = Double.POSITIVE_INFINITY, farthest = 0;

				for (long seed = 0; seed < 40; seed++) {
					Universe home = home(seed, scale, orbits);
					BodySpec[] pair = pairOf(home);
					String where = "seed " + seed + ", " + scale + "x, orbits " + orbits;
					assertTrue(pair != null, "a pair at home, " + where);
					double cradle = home.home().orbit().semiMajorAxis(), out = pair[0].orbit().semiMajorAxis() / cradle;
					nearest = Math.min(nearest, out);
					farthest = Math.max(farthest, out);
					assertEquals(WorldScale.halfWidth(128, scale), pair[0].halfWidth());
					assertEquals(WorldScale.halfWidth(96, scale), pair[1].halfWidth());

					for (BodySpec body : home.bodies()) {
						if (body.kind() == BodySpec.Kind.PLANET && !body.isTwin() && !body.isCradle()) {
							double other = body.orbit().semiMajorAxis();
							assertTrue(other < cradle || other > pair[0].orbit().semiMajorAxis(), body.name() + " comes between Cradle and the pair, " + where);
						}
					}
				}

				System.out.printf("Home's pair at %.2fx, orbits %.1f: %.2f to %.2f times as far out as Cradle%n", scale, orbits, nearest, farthest);
			}
		}
	}

	@Test
	void worldsMadeBeforeHaveNone() {
		for (int rules = SystemGenerator.RULES_ORIGINAL; rules < SystemGenerator.RULES_TWINS; rules++) {
			Universe home = Universe.forSeed(7, 1.5, 1, rules);
			assertNull(pairOf(home));
			Universe.setCurrent(home);

			for (int number = 1; number <= 100; number++) {
				assertNull(pairOf(Universe.system(number)));
			}
		}
	}

	/** At moments all through some years, no body's region of influence touches another's, but for a planet's holding its own moons' (and a first twin its second's). */
	@Test
	void nothingIsInAnythingsWay() {
		for (double scale : SCALES) {
			for (double orbits : ORBITS) {
				for (long seed = 0; seed < 6; seed++) {
					Universe home = home(seed, scale, orbits);
					checkApart(home, seed + ", " + scale + "x, orbits " + orbits);
				}
			}
		}
	}

	private static void checkApart(Universe system, String where) {
		double clearance = SystemGenerator.CLEARANCE * system.scale(), edge = system.geometry().spaceRadius();
		int n = system.bodies().size();
		Vector3d[] at = new Vector3d[n];

		for (int moment = 0; moment < 40; moment++) {
			double t = moment * 987_654.321;

			for (BodySpec body : system.bodies()) {
				at[body.index()] = new Vector3d();
				system.stateOf(body, t, at[body.index()], null);
			}

			for (BodySpec a : system.bodies()) {
				if (a.isStar()) {
					continue;
				}

				// Home's planets have bigger spaces of their own; a pair's fit any planet's.
				double space = system.isHome() && !a.isTwin() ? system.geometry().homeCube() / 2.0 - 512 : SystemGenerator.largestRegion(system.scale(), system.orbits());
				assertTrue(a.influence() <= space, a.name() + "'s region fits its space, " + where);
				assertTrue(at[a.index()].length() + a.influence() < edge, a.name() + "'s region is inside the star's space, " + where);
				BodySpec parent = system.parent(a);

				if (!parent.isStar()) {
					double apart = at[a.index()].distance(at[parent.index()]);
					assertTrue(apart + a.influence() < parent.influence() - clearance * 0.99, a.name() + "'s region is inside " + parent.name() + "'s, " + where);
					assertTrue(apart - a.influence() > parent.ceilingRadius() + clearance * 0.99, a.name() + "'s region is clear of " + parent.name() + "'s sky, " + where);
				}

				for (BodySpec b : system.bodies()) {
					if (b.index() < a.index() && !b.isStar() && system.parent(b) == parent) {
						double apart = at[a.index()].distance(at[b.index()]);
						assertTrue(apart > a.influence() + b.influence() + clearance * 0.99, a.name() + " and " + b.name() + " keep apart, " + where);
					}
				}
			}
		}
	}

	@Test
	void bothHaveOneDay() {
		for (double scale : SCALES) {
			for (double orbits : ORBITS) {
				Universe home = home(3, scale, orbits);
				BodySpec[] pair = pairOf(home);
				double dayTicks = dayOf(home, pair);

				if (orbits == 1) {
					System.out.printf("At %.2fx they are %.0f blocks apart, the second's region %.0f (its sky %.0f), a day %.1f minutes%n", scale, pair[1].orbit().semiMajorAxis(),
							pair[1].influence(), pair[1].ceilingRadius(), dayTicks / 1200);
				}

				assertTrue(dayTicks > 5 * 1200 * Math.sqrt(scale / 1.5) * 0.7 && dayTicks < 24000, "a short day, " + dayTicks + " at " + scale + "x");

				for (BodySpec twin : pair) {
					assertEquals(dayTicks, SolarTime.dayLength(home, twin), 1e-6, twin.name() + " at " + scale + "x");
					// By where the star really is over the near side: about as long, a little more or less as the pair swings round.
					double h = twin.halfWidth(), noon = SolarTime.ticksUntil(home, twin, TwinPlanets.NEAR, 0, h, 0, 5000, SolarTime.NOON);
					double next = SolarTime.ticksUntil(home, twin, TwinPlanets.NEAR, 0, h, 0, 5000 + noon + 100, SolarTime.NOON) + 100;
					assertEquals(dayTicks, next, 0.02 * dayTicks, twin.name() + "'s noon to noon at " + scale + "x, orbits " + orbits);
				}

				// And they are once round each other in the same time, against the star.
				double lap = pair[1].orbit().period(home.orbitMu(pair[1]));
				double year = pair[0].orbit().period(home.orbitMu(pair[0]));
				assertEquals(dayTicks, 1 / (1 / lap - 1 / year), 1e-6);
			}
		}
	}

	private static double dayOf(Universe system, BodySpec[] pair) {
		return SolarTime.dayLength(system, pair[0]);
	}

	/** No nearer would leave room between the first's sky and the second's region, or over the second's sky in it; no farther is needed. */
	@Test
	void theyAreAsNearAsTheyCanBe() {
		for (double scale : SCALES) {
			BodySpec[] pair = pairOf(home(3, scale, 1));
			double clearance = SystemGenerator.CLEARANCE * scale;
			double overFirst = pair[1].orbit().semiMajorAxis() - pair[1].influence() - pair[0].ceilingRadius() - clearance;
			double overSecond = pair[1].influence() - pair[1].ceilingRadius() - clearance / 2;
			assertTrue(overFirst >= 0 && overSecond >= -1e-6, "room at " + scale + "x: " + overFirst + ", " + overSecond);
			assertTrue(Math.min(overFirst, overSecond) < 1.01, "none to spare at " + scale + "x: " + overFirst + ", " + overSecond);
		}
	}

	/** Each is lighter under the other and heavier on its far side, at every size, but always holds what is on it. */
	@Test
	void eachPullsAtTheOthersGround() {
		for (double scale : SCALES) {
			Universe home = home(3, scale, 1);
			BodySpec[] pair = pairOf(home);
			double day = dayOf(home, pair);

			for (BodySpec twin : pair) {
				double own = BodyGravity.factor(twin), h = twin.halfWidth();
				Map<CubeFace, double[]> felt = new TreeMap<>();

				for (double t = 0; t < day; t += day / 50) {
					for (CubeFace face : CubeFace.ALL) {
						Frame frame = twin.frame(face);
						Vector3d ground = frame.transform().bodyToPlot(new Vector3d(face.normalX(), face.normalY(), face.normalZ()).mul(h), new Vector3d());
						double g = BodyGravity.factorIn(home, frame, ground.x, ground.y, ground.z, t);
						double[] range = felt.computeIfAbsent(face, f -> new double[] {9, 0});
						range[0] = Math.min(range[0], g);
						range[1] = Math.max(range[1], g);
					}

					// To the top of its sky under the other there is always some pull left.
					Vector3d high = new Vector3d(0, twin.ceilingRadius(), 0);
					assertTrue(own - BodyGravity.lift(home, twin, high, CubeFace.POS_Y, t) > 0.05, twin.name() + " holds what is over it at " + scale + "x");
				}

				System.out.printf("Gravity on %s at %.2fx, alone %.2f: %s%n", twin.isSecondTwin() ? "the smaller" : "the bigger", scale, own,
						felt.entrySet().stream().map(e -> String.format("%s %.2f to %.2f", e.getKey(), e.getValue()[0], e.getValue()[1])).toList());
				assertTrue(felt.get(CubeFace.POS_Y)[1] < 0.98 * own && felt.get(CubeFace.POS_Y)[0] > 0.3 * own, "lighter under the other");
				assertTrue(felt.get(CubeFace.NEG_Y)[0] > 1.01 * own, "heavier on the far side");
			}
		}

		Universe home = home(3, 1.5, 1);
		assertEquals(0, BodyGravity.lift(home, home.home(), new Vector3d(0, 200, 0), CubeFace.POS_Y, 5), "nothing on Cradle");
	}

	@Test
	void theyCircleTheMiddleTheyShare() {
		for (long seed = 0; seed < 10; seed++) {
			Universe home = home(seed, 1.5, 1);
			BodySpec[] pair = pairOf(home);
			double first = GravityField.mu(pair[0]), second = GravityField.mu(pair[1]);
			Vector3d p1 = new Vector3d(), p2 = new Vector3d(), middle = new Vector3d(), orbit = new Vector3d(), apart = new Vector3d(), moving = new Vector3d();

			for (double t = 0; t < 3e6; t += 123_456.7) {
				home.stateOf(pair[0], t, p1, null);
				home.stateOf(pair[1], t, p2, null);
				p1.mul(first, middle).fma(second, p2).div(first + second);
				pair[0].orbit().stateAt(home.star().mu(), t, orbit, null);
				assertEquals(0, middle.distance(orbit), 1e-5, "the middle they share goes round the star");
				home.relativeState(pair[1], pair[0], t, apart, moving);
				assertEquals(pair[1].orbit().semiMajorAxis(), apart.length(), 1e-5, "always as far apart");
				assertEquals(0, moving.dot(apart) / apart.length(), 1e-7, "neither nearing nor leaving");
				// Each is on its own side of it, the heavier nearer.
				assertEquals(TwinPlanets.swing(home.bodies(), pair[0]), p1.distance(orbit), 1e-5);
				assertTrue(p1.distance(orbit) < p2.distance(orbit));
			}
		}
	}

	/** How fast each body of a system with a pair, and what goes round it, is said to move is how fast it does. */
	@Test
	void speedsMatchPlaces() {
		Universe home = home(11, 1.5, 1);
		Vector3d before = new Vector3d(), after = new Vector3d(), speed = new Vector3d();

		for (double t : new double[] {0, 77_777, 1_234_567, 9_876_543}) {
			for (BodySpec body : home.bodies()) {
				home.stateOf(body, t - 1, before, null);
				home.stateOf(body, t + 1, after, null);
				home.stateOf(body, t, null, speed);
				assertEquals(0, after.sub(before).div(2).distance(speed), 1e-5, body.name());
			}

			for (OrbitingPlot plot : home.plots()) {
				home.stateOf(plot, t - 1, before, null);
				home.stateOf(plot, t + 1, after, null);
				home.stateOf(plot, t, null, speed);
				assertEquals(0, after.sub(before).div(2).distance(speed), 1e-5, plot.name());
			}
		}
	}

	/**
	 * Each keeps its top face toward the other: from the middle of it the other never sets, from the two faces beside it (the
	 * ones on its side of the turn) it stands lower, dipping under the horizon for some of the day at most, and from the other
	 * three it is never seen.
	 */
	@Test
	void eachKeepsOneSideTowardTheOther() {
		Vector3d to = new Vector3d(), up = new Vector3d(), at = new Vector3d();

		for (double scale : SCALES) {
			for (long seed = 0; seed < 5; seed++) {
				Universe home = home(seed, scale, 1);
				BodySpec[] pair = pairOf(home);
				double dayTicks = dayOf(home, pair);

				for (int i = 0; i < 2; i++) {
					BodySpec from = pair[i], other = pair[1 - i];
					Map<CubeFace, double[]> heights = new TreeMap<>();

					for (double t = 0; t < 3 * dayTicks; t += 250) {
						home.relativeState(other, from, t, to, null);

						for (CubeFace face : CubeFace.ALL) {
							from.spin().toSpace(up.set(face.normalX(), face.normalY(), face.normalZ()), t, up);
							at.set(up).mul(from.halfWidth());
							Vector3d seen = new Vector3d(to).sub(at);
							double height = Math.toDegrees(Math.asin(seen.dot(up) / seen.length()));
							double[] range = heights.computeIfAbsent(face, f -> new double[] {90, -90});
							range[0] = Math.min(range[0], height);
							range[1] = Math.max(range[1], height);
						}
					}

					int seen = 0;

					for (Map.Entry<CubeFace, double[]> entry : heights.entrySet()) {
						double low = entry.getValue()[0], high = entry.getValue()[1];

						if (entry.getKey() == TwinPlanets.NEAR) {
							assertTrue(low > 15 && high > 65 && high < 82, "over the near side at " + scale + "x: " + low + " to " + high);
						} else if (high > 0) {
							assertTrue(low > -10 && high < 42, "from beside it at " + scale + "x: " + low + " to " + high);
							seen++;
						}

						if (seed == 0) {
							System.out.printf("%s from %s's %s: %.0f to %.0f degrees up%n", other.name(), from.name(), entry.getKey(), low, high);
						}
					}

					assertEquals(2, seen, "seen from two faces beside the near one, at " + scale + "x");
				}
			}
		}
	}

	@Test
	void homesPairIsGreenAndSomethingElse() {
		for (double scale : SCALES) {
			for (double orbits : ORBITS) {
				Map<String, Integer> kinds = new TreeMap<>();
				int green = 0, differ = 0, dry = 0, desert = 0, seeds = 300;
				double warmth = 0;

				for (long seed = 0; seed < seeds; seed++) {
					Universe home = Universe.of(SystemGenerator.generate(seed, scale, orbits, SystemGenerator.RULES_CURRENT), List.of(), List.of());
					BodySpec[] pair = pairOf(home);
					double warm = PlanetType.warmth(pair[0], 1);
					PlanetTraits first = PlanetGenerator.planet(pair[0], warm, SystemTraits.HOME, SystemGenerator.RULES_CURRENT), second = PlanetGenerator.planet(pair[1], warm, SystemTraits.HOME, SystemGenerator.RULES_CURRENT);
					assertFalse(first.giant() || second.giant(), "never giants");
					assertEquals(first.type(), PlanetGenerator.kind(pair[0], warm));
					assertEquals(second.type(), PlanetGenerator.kind(pair[1], warm));
					warmth = warm;
					green += TwinPlanets.green(first) ? 1 : 0;
					desert += second.type() == PlanetType.DESERT ? 1 : 0;
					differ += first.type() != second.type() ? 1 : 0;
					dry += second.dry() ? 1 : 0;
					assertTrue(second.type() != PlanetType.DESERT || second.dry(), "deserts are dry");
					kinds.merge(first.type() + " + " + second.type(), 1, Integer::sum);
				}

				System.out.printf("Home's pair at %.2fx, orbits %.1f, warmth %.3f: %d of %d green, %d differ, %d with a real desert: %s%n", scale, orbits, warmth, green, seeds, differ,
						dry, kinds);

				if (warmth > 0.769) {
					assertEquals(seeds, green, "the bigger is green at " + scale + "x, orbits " + orbits);
					assertEquals(seeds, differ, "the two differ at " + scale + "x, orbits " + orbits);
					// (Others may be as dry, since RULES_VARIED.)
					assertTrue(dry >= desert, dry + " dry, " + desert + " deserts");
					assertTrue(dry > 0.3 * seeds && dry < 0.7 * seeds, "a desert about as often as not: " + dry + " of " + seeds);
				}
			}
		}
	}

	/** What a client works out from what it is sent is what the server has. */
	@Test
	void traitsAreTheSameThroughTheUniverse() {
		for (long seed = 0; seed < 20; seed++) {
			Universe home = home(seed, 1.5, 1);
			BodySpec[] pair = pairOf(home);
			double warm = PlanetType.warmth(pair[0], 1);

			for (BodySpec twin : pair) {
				PlanetTraits world = home.traits(twin);
				assertEquals(warm, world.warmth(), 1e-12, "both as warm as the pair is far from the star");
				assertEquals(PlanetGenerator.planet(twin, warm, SystemTraits.HOME, SystemGenerator.RULES_CURRENT).type(), world.type());
				assertFalse(world.has(PlanetTraits.Feature.LOCKED));
			}
		}
	}

	@Test
	void aboutOneOtherSystemInFiveHasAPair() {
		Universe home = home(20_261_222L, 1.5, 1);
		Universe.setCurrent(home);
		Galaxy galaxy = Galaxy.of(home);
		int systems = 1500, pairs = 0, differ = 0, bothFrozen = 0, planets = 0, alone = 0;
		Map<PlanetType, Integer> kinds = new TreeMap<>();

		for (int number = 1; number <= systems; number++) {
			Universe system = Universe.system(number);
			BodySpec[] pair = pairOf(system);
			int count = (int) system.bodies().stream().filter(b -> b.kind() == BodySpec.Kind.PLANET && !b.isSecondTwin()).count();

			if (pair == null) {
				planets += count;
				alone++;
				continue;
			}

			pairs++;
			PlanetTraits first = system.traits(pair[0]), second = system.traits(pair[1]);
			assertFalse(first.giant() || second.giant(), "never giants: " + pair[0].name());
			assertFalse(first.has(PlanetTraits.Feature.LOCKED) || second.has(PlanetTraits.Feature.LOCKED), "never locked to the star: " + pair[0].name());
			assertEquals(dayOf(system, pair), SolarTime.dayLength(system, pair[1]), 1e-6);
			differ += first.type() != second.type() ? 1 : 0;
			bothFrozen += first.type() == PlanetType.FROZEN && second.type() == PlanetType.FROZEN ? 1 : 0;
			kinds.merge(first.type(), 1, Integer::sum);
			kinds.merge(second.type(), 1, Integer::sum);
			assertTrue(pair[0].name().matches("OC-" + number + "-[b-z]A"), pair[0].name());
			assertEquals(pair[0].name().substring(0, pair[0].name().length() - 1) + "B", pair[1].name());
			assertNotEquals(pair[1], system.home(), "arrivals come to the first of a pair, if to one");
			assertTrue(system.bodies().size() <= BodySpec.PER_SYSTEM);

			if (pairs <= 25) {
				checkApart(system, galaxy.name(number));
			}
		}

		double share = pairs / (double) systems;
		System.out.printf("Other systems: %d of %d have a pair (%.1f%%), %d of them two kinds of world, %d both frozen: %s; %.2f planets in those without%n", pairs, systems,
				100 * share, differ, bothFrozen, kinds, planets / (double) alone);
		assertTrue(share > 0.15 && share < 0.25, "about one in five: " + share);
		assertTrue(differ > 0.5 * pairs, "mostly two kinds of world: " + differ + " of " + pairs);
	}

	/** Making room for a pair does not empty a system: the pair counting as one, home has about as many planets as before. */
	@Test
	void theRestOfTheSystemKeepsItsPlanets() {
		for (double[] size : new double[][] {{1.5, 1}, {1.5, 0.5}, {0.5, 1}, {10, 1}}) {
			int before = 0, now = 0, moonsBefore = 0, moonsNow = 0, seeds = 200, fewest = 99;

			for (long seed = 0; seed < seeds; seed++) {
				List<BodySpec> then = SystemGenerator.generate(seed, size[0], size[1], SystemGenerator.RULES_LIFE_SETS_AIR);
				List<BodySpec> with = SystemGenerator.generate(seed, size[0], size[1], SystemGenerator.RULES_CURRENT);
				int planets = (int) with.stream().filter(b -> b.kind() == BodySpec.Kind.PLANET && !b.isSecondTwin()).count();
				before += (int) then.stream().filter(b -> b.kind() == BodySpec.Kind.PLANET).count();
				now += planets;
				fewest = Math.min(fewest, planets);
				moonsBefore += (int) then.stream().filter(b -> b.kind() == BodySpec.Kind.MOON).count();
				moonsNow += (int) with.stream().filter(b -> b.kind() == BodySpec.Kind.MOON).count();
				assertTrue(with.size() <= BodySpec.PER_SYSTEM);
			}

			System.out.printf("Home at %.2fx, orbits %.1f: %.2f planets and %.2f moons before twins, %.2f (the pair one) and %.2f with, %d at the fewest%n", size[0], size[1],
					before / (double) seeds, moonsBefore / (double) seeds, now / (double) seeds, moonsNow / (double) seeds, fewest);
			assertTrue(now > 0.8 * before, "about as many planets: " + now + " of " + before);
		}
	}

	@Test
	void homesTwinsHaveNamesAlike() {
		for (long seed = 0; seed < 50; seed++) {
			BodySpec[] pair = pairOf(home(seed, 1.5, 1));
			assertNotEquals(pair[0].name(), pair[1].name());
			assertEquals(pair[0].name().substring(0, 2), pair[1].name().substring(0, 2), "the same beginning");
		}
	}

	/** Over a year, seen from the middle of each twin's near side, the other hides the star on some days of two seasons, and never between them. */
	@Test
	void eclipsesComeInTwoSeasons() {
		for (long seed = 0; seed < 4; seed++) {
			Universe home = home(seed, 1.5, 1);
			BodySpec[] pair = pairOf(home);
			double year = pair[0].orbit().period(home.orbitMu(pair[0])), dayTicks = dayOf(home, pair);

			for (int i = 0; i < 2; i++) {
				BodySpec from = pair[i];
				Vector3d place = new Vector3d(0, from.halfWidth(), 0);
				List<Double> total = new ArrayList<>(), any = new ArrayList<>();
				double longest = 0;

				for (double t = 0; t < year;) {
					Eclipses.Eclipse next = Eclipses.next(home, from, TwinPlanets.NEAR, place, t, year - t);

					if (next == null) {
						break;
					}

					if (next.kind() == Eclipses.Kind.SOLAR) {
						assertSame(pair[1 - i], next.by(), "hidden by the twin");
						any.add(next.peak() / dayTicks);

						if (next.total()) {
							total.add(next.peak() / dayTicks);
							longest = Math.max(longest, next.totalTo() - next.totalFrom());
						}
					}

					t = next.end() + 100;
				}

				// Days more than a few apart start another season; one over the year's end is both its first and its last.
				List<List<Double>> seasons = new ArrayList<>();

				for (double day : any) {
					if (seasons.isEmpty() || day - seasons.getLast().getLast() > 5) {
						seasons.add(new ArrayList<>());
					}

					seasons.getLast().add(day);
				}

				if (seasons.size() > 1 && seasons.getFirst().getFirst() + year / dayTicks - seasons.getLast().getLast() <= 5) {
					seasons.getFirst().addAll(seasons.removeLast());
				}

				System.out.printf("Seen from %s (seed %d), a year of %.0f days: %d total eclipses, %s days in each season with any, the longest total %.0f s%n", from.name(), seed,
						year / dayTicks, total.size(), seasons.stream().map(List::size).toList(), longest / 20);
				assertEquals(2, seasons.size(), "two seasons a year: " + any);
				assertTrue(total.size() >= 6, "total ones among them: " + total.size());
				assertTrue(any.size() < 0.45 * year / dayTicks, "most of the year has none: " + any.size() + " days");
				assertTrue(longest > 15 * 20 && longest < 60 * 20, "as long as told: " + longest / 20 + " s");
			}
		}
	}

	/** Each goes through phases in the other's sky: full at its near side's midnight, new at its noon, all in a day. */
	@Test
	void eachIsTheOthersMoon() {
		Universe home = home(9, 1.5, 1);
		BodySpec[] pair = pairOf(home);

		for (int i = 0; i < 2; i++) {
			BodySpec from = pair[i];
			assertSame(pair[1 - i], MoonPhases.companion(home, from));
			double h = from.halfWidth();
			double noon = SolarTime.ticksUntil(home, from, TwinPlanets.NEAR, 0, h, 0, 0, SolarTime.NOON);
			double midnight = SolarTime.ticksUntil(home, from, TwinPlanets.NEAR, 0, h, 0, 0, SolarTime.MIDNIGHT);
			assertEquals(MoonPhases.NEW, MoonPhases.phase(home, from, noon));
			assertEquals(MoonPhases.FULL, MoonPhases.phase(home, from, midnight));
		}
	}

	/** On the way from one to the other: out of the one's space into the other's where they pull equally hard, and back a little further. */
	@Test
	void oneIsLeftForTheOtherWhereTheyPullEqually() {
		Universe home = home(5, 1.5, 1);
		BodySpec[] pair = pairOf(home);
		double t = 54_321, reach = Universe.influenceRadius(pair[1]);
		Vector3d to = new Vector3d();
		home.relativeState(pair[1], pair[0], t, to, null);
		double apart = to.length();
		assertEquals(GravityField.mu(pair[0]) / Math.pow(apart - reach, 2), GravityField.mu(pair[1]) / (reach * reach), 1e-9, "as hard from both sides");

		Frame first = pair[0].spaceFrame(), second = pair[1].spaceFrame();
		Vector3d way = to.normalize(new Vector3d());

		for (double beyond : new double[] {-0.05, 0.05}) {
			Vector3d inFirst = first.transform().bodyToPlot(way.mul(apart - reach * (1 - beyond), new Vector3d()), new Vector3d());
			Frame there = Handoff.target(home, first, inFirst.x, inFirst.y, inFirst.z, t);
			assertEquals(beyond < 0 ? second.id() : first.id(), there.id(), "from the first's space, " + beyond);
			Vector3d inSecond = second.transform().bodyToPlot(way.mul(-reach * (1 + beyond), new Vector3d()), new Vector3d());
			there = Handoff.target(home, second, inSecond.x, inSecond.y, inSecond.z, t);
			assertEquals(beyond > 0 ? first.id() : second.id(), there.id(), "from the second's space, " + beyond);
		}
	}
}
