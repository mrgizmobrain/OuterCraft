package dev.outercraft.worldgen;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.EnumMap;
import java.util.List;
import java.util.Map;

import org.joml.Vector3d;
import org.junit.jupiter.api.Test;

import dev.outercraft.math.CubeFace;
import dev.outercraft.universe.BodySpec;
import dev.outercraft.universe.Universe;

/** Moons' craters, their buried meteorites and what the ground round them is made of. */
class CraterFieldTest {
	private static final long[] SEEDS = {0, 42, 20261121};

	private static BodySpec pebble(long seed) {
		return Universe.forSeed(seed, 1.5).body(1);
	}

	/** Many small craters and a few big ones, in the sizes the power law gives, the biggest a set share of the moon. */
	@Test
	void manySmallCratersAndAFewBigOnes() {
		for (long seed : SEEDS) {
			BodySpec moon = pebble(seed);
			List<CraterField.Crater> craters = new PlanetTerrain(moon).craters().craters();
			double largest = CraterField.LARGEST * moon.halfWidth(), smallest = CraterField.SMALLEST * Math.sqrt(moon.scale());
			long over2 = craters.stream().filter(c -> c.radius() > 2 * smallest).count(), over4 = craters.stream().filter(c -> c.radius() > 4 * smallest).count();
			long complex = craters.stream().filter(CraterField.Crater::complex).count(), meteorites = craters.stream().filter(c -> c.meteorite() > 0).count();
			System.out.printf("seed %d %s: %d craters, %d over %.1f, %d over %.1f, %d complex, %d with meteorites, biggest %.1f%n", seed, moon.name(), craters.size(), over2,
					2 * smallest, over4, 4 * smallest, complex, meteorites, craters.get(0).radius());

			assertEquals(largest, craters.get(0).radius(), 1e-9, "the first crater is the biggest");
			assertTrue(craters.size() > 150, "a moon should be covered in craters: " + craters.size());
			assertTrue(craters.stream().allMatch(c -> c.radius() >= smallest - 1e-9 && c.radius() <= largest + 1e-9), "every crater within the size range");

			for (int i = 1; i < craters.size(); i++) {
				assertTrue(craters.get(i).radius() <= craters.get(i - 1).radius(), "craters run from biggest (oldest) to smallest");
			}

			// Twice the radius, about a quarter as many (the dark seas thin out small ones a little more).
			double ratio = over2 / (double) over4;
			assertTrue(ratio > 2.5 && ratio < 6.5, "craters over twice the smallest size should be about four times those over four times it: " + ratio);
			assertTrue(meteorites >= 3 && meteorites < complex, "a few of the big craters hold meteorites: " + meteorites + " of " + complex);
		}
	}

	/** Round the biggest craters the rim stands well above the floor, and the floor lies below the ground outside. */
	@Test
	void rimsStandAboveFloors() {
		for (long seed : SEEDS) {
			BodySpec moon = pebble(seed);
			PlanetTerrain terrain = new PlanetTerrain(moon);
			CraterField field = terrain.craters();

			for (CraterField.Crater c : field.craters().subList(0, 3)) {
				double rim = Double.NEGATIVE_INFINITY, floor = Double.POSITIVE_INFINITY, outside = 0;

				for (int i = 0; i < 16; i++) {
					double angle = i * Math.PI / 8;
					rim = Math.max(rim, height(terrain, around(moon, c, 1.0, angle)));
					floor = Math.min(floor, height(terrain, around(moon, c, 0.3, angle)));
					outside += height(terrain, around(moon, c, 2.5, angle)) / 16.0;
				}

				System.out.printf("seed %d crater %d (radius %.1f, depth %.1f, rim %.1f): rim up to %.0f, floor down to %.0f, ground outside %.1f%n", seed, c.order(), c.radius(),
						c.depth(), c.rim(), rim, floor, outside);
				assertTrue(rim >= floor + 0.6 * c.depth(), "the rim should stand well above the floor");
				assertTrue(floor < outside, "the floor should lie below the ground round the crater");
			}
		}
	}

	private static int height(PlanetTerrain terrain, double[] p) {
		return terrain.heightAt(p[0], p[1], p[2]);
	}

	/** A point of the cube's surface {@code out} radii from a crater's middle, in the direction {@code angle} along its face. */
	private static double[] around(BodySpec moon, CraterField.Crater c, double out, double angle) {
		int r = moon.halfWidth();
		double ax = Math.abs(c.x()), ay = Math.abs(c.y()), az = Math.abs(c.z());
		int normal = ax >= ay && ax >= az ? 0 : ay >= az ? 1 : 2;
		double[] p = {c.x(), c.y(), c.z()};
		p[(normal + 1) % 3] += out * c.radius() * Math.cos(angle);
		p[(normal + 2) % 3] += out * c.radius() * Math.sin(angle);
		double k = r / CubeFace.height(p[0], p[1], p[2]);
		return new double[] {p[0] * k, p[1] * k, p[2] * k};
	}

	/**
	 * Under the middle of every crater with a meteorite, it lies in the ground, with its unsmelted core
	 * in the middle: wholly buried under most, partly dug out where a younger crater came down on it.
	 */
	@Test
	void meteoritesLieBuriedUnderTheirCraters() {
		int meteorites = 0, buriedWhole = 0;

		for (long seed : SEEDS) {
			BodySpec moon = pebble(seed);
			PlanetTerrain terrain = new PlanetTerrain(moon);
			MoonGround ground = new MoonGround(moon);
			int r = moon.halfWidth();

			for (CraterField.Crater c : terrain.craters().craters()) {
				if (c.meteorite() <= 0) {
					continue;
				}

				Vector3d m = c.meteoriteCenter(r, new Vector3d());
				int above = terrain.heightAt(c.x(), c.y(), c.z());
				double buried = r + above - CubeFace.height(m.x, m.y, m.z);
				meteorites++;
				buriedWhole += buried >= c.meteorite() ? 1 : 0;
				assertTrue(buried >= c.meteorite(), "a meteorite should be buried under its crater: its middle is " + buried + " below the ground, radius " + c.meteorite());

				// Its core, at the middle, is unsmelted.
				int bx = (int) Math.floor(m.x), by = (int) Math.floor(m.y), bz = (int) Math.floor(m.z);
				Meteorite.Material middle = Meteorite.at(bx + 0.5 - m.x, by + 0.5 - m.y, bz + 0.5 - m.z, c.meteorite(), ground.meteoriteSeed(c), bx, by, bz, true);
				assertNotNull(middle);
				assertTrue(middle.raw() || middle.diamond() || middle == Meteorite.Material.COAL_BLOCK, "the middle should be raw ore, coal or a diamond, not " + middle);
				// The columns above it know it is there.
				assertNotNull(ground.column(c.x(), c.y(), c.z()).meteorite());
			}
		}

		System.out.println(meteorites + " meteorites, " + buriedWhole + " wholly buried");
		assertTrue(buriedWhole >= 0.7 * meteorites, "most meteorites should be wholly buried: " + buriedWhole + " of " + meteorites);
	}

	/**
	 * A meteorite is of one kind of ore (2026-12-21): an unsmelted core in a smelted rind, and nothing outside its lumpy
	 * ball; diamonds only in coal ones; a buried one is leaner than a live impact's.
	 */
	@Test
	void meteoritesAreOfOneOreEachARawCoreInASmeltedRind() {
		Map<Meteorite.Material, Integer> fallen = meteorite(false), buried = meteorite(true);
		int fallenMetal = metal(fallen), buriedMetal = metal(buried);
		System.out.println("Metal blocks: " + fallenMetal + " in live impacts', " + buriedMetal + " in buried ones");
		assertTrue(buriedMetal < 0.5 * fallenMetal, "a buried meteorite should have far less metal: " + buriedMetal + " against " + fallenMetal);
		assertTrue(buried.containsKey(Meteorite.Material.IRON_ORE) && buried.containsKey(Meteorite.Material.COAL_ORE), "a buried meteorite's core should be mostly ore: " + buried.keySet());
		assertTrue(fallen.keySet().stream().filter(Meteorite.Material::ore).allMatch(m -> m == Meteorite.Material.COAL_ORE),
				"a live impact's metal core should be raw blocks: " + fallen.keySet());
	}

	private static int metal(Map<Meteorite.Material, Integer> counts) {
		return counts.entrySet().stream().filter(e -> e.getKey().metal()).mapToInt(Map.Entry::getValue).sum();
	}

	/** Every block of 120 meteorites of one kind, checked as it goes. */
	private static Map<Meteorite.Material, Integer> meteorite(boolean buried) {
		Map<Meteorite.Material, Integer> core = new EnumMap<>(Meteorite.Material.class), rind = new EnumMap<>(Meteorite.Material.class);
		Map<Meteorite.Kind, Integer> kinds = new EnumMap<>(Meteorite.Kind.class);
		double radius = 4;
		int diamondBlocks = 0, withDiamondOre = 0, coal = 0;

		for (long seed = 0; seed < 120; seed++) {
			Meteorite.Kind kind = Meteorite.kind(seed);
			kinds.merge(kind, 1, Integer::sum);
			coal += kind == Meteorite.Kind.COAL ? 1 : 0;
			boolean diamondOre = false;

			for (int x = -6; x <= 6; x++) {
				for (int y = -6; y <= 6; y++) {
					for (int z = -6; z <= 6; z++) {
						double d = Math.sqrt(x * x + y * y + z * z);
						Meteorite.Material m = Meteorite.at(x, y, z, radius, seed, x, y, z, buried);

						if (m != null) {
							assertTrue(m.kind() == null || m.kind() == kind, "a " + kind + " meteorite should have no " + m);
							assertTrue(!m.diamond() || kind == Meteorite.Kind.COAL, "only coal meteorites hold diamonds, not a " + kind + " one");
							diamondOre |= m == Meteorite.Material.DIAMOND_ORE;
							diamondBlocks += m == Meteorite.Material.DIAMOND_BLOCK ? 1 : 0;
						}

						if (d > radius * 1.13) {
							assertNull(m, "nothing outside the ball");
						} else if (d < radius * 0.45) {
							assertNotNull(m);
							core.merge(m, 1, Integer::sum);
						} else if (m != null && d > radius * 0.75) {
							rind.merge(m, 1, Integer::sum);
						}
					}
				}
			}

			withDiamondOre += diamondOre ? 1 : 0;
		}

		System.out.println((buried ? "Buried" : "Live impacts'") + " meteorites " + kinds + ": cores " + core + ", rinds " + rind + "; of " + coal + " coal ones " + withDiamondOre
				+ " with diamond ore, " + diamondBlocks + " diamond blocks");
		assertTrue(kinds.size() == Meteorite.Kind.values().length, "meteorites of every kind: " + kinds);
		assertTrue(core.keySet().stream().allMatch(m -> m.raw() || m.diamond() || m == Meteorite.Material.COAL_BLOCK), "the core is unsmelted: " + core.keySet());
		assertTrue(core.containsKey(buried ? Meteorite.Material.IRON_ORE : Meteorite.Material.RAW_IRON_BLOCK) && core.containsKey(Meteorite.Material.RAW_COPPER_BLOCK)
				&& core.containsKey(Meteorite.Material.RAW_GOLD_BLOCK) && core.containsKey(Meteorite.Material.COAL_ORE), "cores of every kind: " + core.keySet());
		assertTrue(rind.keySet().stream().noneMatch(Meteorite.Material::raw), "the rind is smelted: " + rind.keySet());

		for (Meteorite.Material m : new Meteorite.Material[] {Meteorite.Material.IRON_BLOCK, Meteorite.Material.COPPER_BLOCK, Meteorite.Material.GOLD_BLOCK, Meteorite.Material.MAGMA,
				Meteorite.Material.OBSIDIAN, Meteorite.Material.BLACKSTONE, Meteorite.Material.COAL_BLOCK}) {
			assertTrue(rind.containsKey(m), "the rind should have " + m);
		}

		assertTrue(withDiamondOre > 0 && withDiamondOre < coal, "now and then diamond ore at a coal meteorite's heart: " + withDiamondOre + " of " + coal);
		assertTrue(diamondBlocks < Math.max(3, coal / 3), "a diamond block in the middle only rarely: " + diamondBlocks + " of " + coal);
		Map<Meteorite.Material, Integer> all = new EnumMap<>(core);
		rind.forEach((m, n) -> all.merge(m, n, Integer::sum));
		return all;
	}

	/** The crust round craters: melt and ore on big craters' floors, bright rubble round fresh ones, deepslate below. */
	@Test
	void groundRoundCratersIsMadeOfWhatTheyLeft() {
		Map<MoonGround.Block, Integer> floors = new EnumMap<>(MoonGround.Block.class), ejecta = new EnumMap<>(MoonGround.Block.class), plains = new EnumMap<>(MoonGround.Block.class);

		for (long seed : SEEDS) {
			BodySpec moon = pebble(seed);
			MoonGround ground = new MoonGround(moon);
			int r = moon.halfWidth();

			for (CubeFace face : CubeFace.values()) {
				for (int i = -r; i < r; i += 2) {
					for (int j = -r; j < r; j += 2) {
						Vector3d s = face.localToBody().apply(new Vector3d(i + 0.5, r, j + 0.5), new Vector3d());
						MoonGround.Column column = ground.column(s.x, s.y, s.z);
						int bx = (int) Math.floor(s.x), by = (int) Math.floor(s.y), bz = (int) Math.floor(s.z);
						assertNull(ground.blockAt(column, bx, by, bz, MoonGround.CRUST), "below the crust is deepslate");

						for (int depth = 0; depth < 3; depth++) {
							MoonGround.Block block = ground.blockAt(column, bx, by - depth, bz, depth);
							Map<MoonGround.Block, Integer> into = switch (column.spot().zone()) {
								case FLOOR -> column.spot().crater().complex() ? floors : null;
								case EJECTA -> ejecta;
								case PLAIN -> plains;
								default -> null;
							};

							if (into != null) {
								into.merge(block, 1, Integer::sum);
							}
						}
					}
				}
			}
		}

		System.out.println("Big craters' floors: " + floors + "; bright ejecta: " + ejecta + "; plains: " + plains);
		assertTrue(floors.containsKey(MoonGround.Block.BLACKSTONE) && floors.containsKey(MoonGround.Block.SMOOTH_BASALT), "big craters' floors are melt");
		assertTrue(floors.containsKey(MoonGround.Block.IRON_ORE) && floors.containsKey(MoonGround.Block.GOLD_ORE), "big craters' floors hold ore");
		assertTrue(floors.containsKey(MoonGround.Block.PACKED_ICE), "some big craters' floors are icy");
		assertTrue(ejecta.containsKey(MoonGround.Block.GRAVEL) && ejecta.containsKey(MoonGround.Block.TUFF), "ejecta is gravel and tuff");

		for (MoonGround.Block b : new MoonGround.Block[] {MoonGround.Block.STONE, MoonGround.Block.ANDESITE, MoonGround.Block.TUFF, MoonGround.Block.CALCITE, MoonGround.Block.GRAVEL,
				MoonGround.Block.BASALT, MoonGround.Block.SMOOTH_BASALT}) {
			assertTrue(plains.containsKey(b), "highlands and dark seas should have " + b);
		}
	}

	/** The same moon has the same craters every time; another seed, other craters. */
	@Test
	void sameSeedSameCraters() {
		BodySpec moon = pebble(42);
		List<CraterField.Crater> a = new PlanetTerrain(moon).craters().craters(), b = new PlanetTerrain(moon).craters().craters();
		assertEquals(a, b);
		assertNotEquals(a.get(5), new PlanetTerrain(pebble(43)).craters().craters().get(5));
	}
}
