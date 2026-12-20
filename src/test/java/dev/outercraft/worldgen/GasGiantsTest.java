package dev.outercraft.worldgen;

import java.util.EnumMap;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.TreeSet;

import org.joml.Vector3d;
import org.junit.jupiter.api.Test;

import dev.outercraft.math.CubeFace;
import dev.outercraft.universe.BodySpec;
import dev.outercraft.universe.PlanetType;
import dev.outercraft.universe.Universe;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** Gas giants (6c.4 milestone 5): what their islands and their rocky core hold. */
class GasGiantsTest {
	/** The first seeds' first gas giant. */
	private static BodySpec giant() {
		for (long seed = 1; seed <= 16; seed++) {
			Universe universe = Universe.forSeed(seed, 1.5);

			for (BodySpec body : universe.bodies()) {
				if (body.kind() == BodySpec.Kind.PLANET && universe.type(body) == PlanetType.GAS_GIANT) {
					return body;
				}
			}
		}

		throw new AssertionError("no gas giant in 16 worlds");
	}

	/**
	 * Islands hold ore by their band: none in the white ice under the deck, copper, gold and redstone in
	 * the belts, lapis and diamonds in the blue ice, gilded blackstone over the lava, and there now and
	 * then ancient debris (netherite), which only the deep islands have.
	 */
	@Test
	void islandsHoldOreByTheirBand() {
		BodySpec body = giant();
		GiantClouds clouds = GiantClouds.of(body);
		int r = body.halfWidth();
		Map<GiantClouds.Band, Integer> cells = new EnumMap<>(GiantClouds.Band.class);
		Map<GiantClouds.Band, Map<GiantClouds.IslandOre, Integer>> ores = new EnumMap<>(GiantClouds.Band.class);
		Vector3d p = new Vector3d();

		for (int x = -r / 2; x < r / 2; x += 2) {
			for (int z = -r / 2; z < r / 2; z += 2) {
				for (int ly = clouds.seaTop(); ly < clouds.deckBase(); ly++) {
					CubeFace.POS_Y.localToBody().apply(p.set(x + 0.5, ly + 0.5, z + 0.5), p);

					if (clouds.at(p.x, p.y, p.z, ly) != GiantClouds.Cell.ISLAND) {
						continue;
					}

					GiantClouds.Band band = clouds.band(ly);
					cells.merge(band, 1, Integer::sum);
					GiantClouds.IslandOre ore = clouds.islandOre(band, x, ly, z);

					if (ore != null) {
						ores.computeIfAbsent(band, b -> new EnumMap<>(GiantClouds.IslandOre.class)).merge(ore, 1, Integer::sum);
					}
				}
			}
		}

		System.out.printf("%s (%d across): island cells by band %s; ore %s%n", body.name(), 2 * r, cells, ores);
		assertTrue(!ores.containsKey(GiantClouds.Band.AMMONIA), "the white ice under the deck should hold no ore");
		Map<GiantClouds.IslandOre, Integer> belts = ores.getOrDefault(GiantClouds.Band.BELTS, Map.of()), ice = ores.getOrDefault(GiantClouds.Band.WATER_ICE, Map.of()),
				deep = ores.getOrDefault(GiantClouds.Band.DEEP, Map.of());
		assertTrue(belts.containsKey(GiantClouds.IslandOre.COPPER) && belts.containsKey(GiantClouds.IslandOre.GOLD) && belts.containsKey(GiantClouds.IslandOre.REDSTONE),
				"the belts should hold copper, gold and redstone: " + belts);
		assertTrue(ice.containsKey(GiantClouds.IslandOre.LAPIS) && ice.containsKey(GiantClouds.IslandOre.DIAMOND), "the blue ice should hold lapis and diamonds: " + ice);
		assertTrue(deep.containsKey(GiantClouds.IslandOre.GILDED_BLACKSTONE) && deep.containsKey(GiantClouds.IslandOre.ANCIENT_DEBRIS),
				"the deep islands should hold gilded blackstone and ancient debris: " + deep);
		int debris = deep.get(GiantClouds.IslandOre.ANCIENT_DEBRIS), deepCells = cells.get(GiantClouds.Band.DEEP);
		assertTrue(debris < 0.003 * deepCells, "ancient debris should be only now and then: " + debris + " in " + deepCells);
	}

	/**
	 * The deck's underside hangs in lumps (cloud below its base in places, lowest at different heights,
	 * every lump joined to the deck above it); under the lowest a clear layer of air with no islands; and
	 * the white ice thins out into that air, fewer islands toward it but some.
	 */
	@Test
	void theDeckHangsInLumpsOverAClearLayer() {
		BodySpec body = giant();
		GiantClouds clouds = GiantClouds.of(body);
		int r = body.halfWidth(), base = clouds.deckBase(), top = clouds.islandTop();
		Set<Integer> lowest = new TreeSet<>();
		int hanging = 0, underCloud = 0;
		Map<Integer, Integer> islandsAt = new TreeMap<>();
		Vector3d p = new Vector3d();

		for (int x = -r / 2; x < r / 2; x += 2) {
			for (int z = -r / 2; z < r / 2; z += 2) {
				CubeFace.POS_Y.localToBody().apply(p.set(x + 0.5, base + 0.5, z + 0.5), p);

				if (clouds.at(p.x, p.y, p.z, base) != GiantClouds.Cell.CLOUD) {
					continue;
				}

				underCloud++;
				int low = base;
				boolean joined = true;

				for (int ly = base - 1; ly >= base - GiantClouds.SAG - 2; ly--) {
					CubeFace.POS_Y.localToBody().apply(p.set(x + 0.5, ly + 0.5, z + 0.5), p);
					GiantClouds.Cell cell = clouds.at(p.x, p.y, p.z, ly);

					if (cell == GiantClouds.Cell.CLOUD) {
						joined &= low == ly + 1;
						low = ly;
					}

					if (ly >= top) {
						assertTrue(cell != GiantClouds.Cell.ISLAND, "no island in the clear air under the deck, at " + x + " " + ly + " " + z);
					}
				}

				assertTrue(joined, "a lump should hang from the deck, not float under it, at " + x + " " + z);
				assertTrue(low >= base - GiantClouds.SAG, "a lump should hang no lower than " + GiantClouds.SAG + " under the deck, at " + x + " " + z);
				lowest.add(low);
				hanging += low < base ? 1 : 0;
			}
		}

		for (int ly = top - GiantClouds.FADE - 6; ly < top + 2; ly++) {
			int found = 0;

			for (int x = -r / 2; x < r / 2; x += 2) {
				for (int z = -r / 2; z < r / 2; z += 2) {
					CubeFace.POS_Y.localToBody().apply(p.set(x + 0.5, ly + 0.5, z + 0.5), p);
					found += clouds.at(p.x, p.y, p.z, ly) == GiantClouds.Cell.ISLAND ? 1 : 0;
				}
			}

			islandsAt.put(ly, found);
		}

		System.out.printf("%s: of %d columns under the deck's base, %d hang lower, the lowest at %s (base %d); islands by height up to the clear air (from %d): %s%n", body.name(),
				underCloud, hanging, lowest, base, top, islandsAt);
		assertTrue(lowest.size() >= 3 && hanging > 0.2 * underCloud, "the deck's underside should hang in lumps: " + lowest + ", " + hanging + " of " + underCloud);
		int deep = islandsAt.get(top - GiantClouds.FADE - 4), near = islandsAt.get(top - 2), middle = islandsAt.get(top - GiantClouds.FADE / 2);
		assertEquals(0, islandsAt.get(top), "no islands in the clear air");
		assertTrue(near < 0.6 * deep && middle > 0, "the white ice should thin out into the air: " + islandsAt);
	}

	/**
	 * Bands blend where they meet: at a height a little either side of the line between two, island
	 * cells of both are found; well away from it, only the one.
	 */
	@Test
	void bandsBlendIntoEachOther() {
		BodySpec body = giant();
		GiantClouds clouds = GiantClouds.of(body);
		int depth = clouds.deckBase() - clouds.seaTop();
		// Where the belts meet the blue ice (0.6 of the way down), and well above it.
		int meet = (int) Math.round(clouds.deckBase() - 0.5 - 0.6 * depth), clear = meet + (int) Math.ceil(2 * GiantClouds.BAND_BLEND * depth);

		for (int[] at : new int[][] {{meet + 2, 2}, {meet - 2, 2}, {clear, 1}}) {
			Map<GiantClouds.Band, Integer> found = new EnumMap<>(GiantClouds.Band.class);

			for (int x = -100; x < 100; x++) {
				for (int z = -100; z < 100; z++) {
					found.merge(clouds.bandAt(at[0], x, at[0], z), 1, Integer::sum);
				}
			}

			System.out.printf("%s at %d (bands meet at %d): %s%n", body.name(), at[0], meet, found);
			assertEquals(at[1], found.size(), "bands at " + at[0] + ": " + found);
		}
	}

	/**
	 * The deep islands put roots down through the lava sea to the core: rock stands in the sea in
	 * places, and where a root reaches down from its island it carries on to the core.
	 */
	@Test
	void theDeepIslandsAreRootedInTheCore() {
		BodySpec body = giant();
		GiantClouds clouds = GiantClouds.of(body);
		// Only columns the top face holds all the way down to the core (its wedge narrows toward the center).
		int reach = clouds.rockTop() - 2, columns = 0, inTheSea = 0, rooted = 0, reachDown = 0;
		Vector3d p = new Vector3d();

		for (int x = -reach; x < reach; x += 2) {
			for (int z = -reach; z < reach; z += 2) {
				columns++;
				boolean sea = false, top = false, whole = true;

				for (int ly = clouds.seaTop() + 6; ly >= clouds.rockTop(); ly--) {
					CubeFace.POS_Y.localToBody().apply(p.set(x + 0.5, ly + 0.5, z + 0.5), p);
					boolean rock = clouds.at(p.x, p.y, p.z, ly) == GiantClouds.Cell.ISLAND;

					if (ly == clouds.seaTop() + 6) {
						top = rock;
					} else {
						whole &= rock;
					}

					sea |= rock && ly < clouds.seaTop();
				}

				inTheSea += sea ? 1 : 0;
				rooted += top ? 1 : 0;
				reachDown += top && whole ? 1 : 0;
			}
		}

		System.out.printf("%s: rock in the lava sea in %d of %d columns; of %d with rock just over the sea, %d reach down whole to the core%n", body.name(), inTheSea, columns,
				rooted, reachDown);
		assertTrue(inTheSea > 0.05 * columns && inTheSea < 0.6 * columns, "the deep islands' roots should stand in the lava sea in places: " + inTheSea + " of " + columns);
		assertTrue(reachDown > 0.7 * rooted, "rock over the sea should reach down to the core: " + reachDown + " of " + rooted);
	}

	/**
	 * The outer layer of the rocky core is rich: veins of raw iron and gold, and ore, diamonds three
	 * times as common as usual and gold twice; under it plain rock.
	 */
	@Test
	void theCoreIsRichInMetal() {
		BodySpec body = giant();
		GiantClouds clouds = GiantClouds.of(body);
		PlanetUnderground under = new PlanetUnderground(body);
		Map<GiantClouds.Metal, Integer> metals = new EnumMap<>(GiantClouds.Metal.class);
		Map<PlanetUnderground.Ore, Integer> ores = new EnumMap<>(PlanetUnderground.Ore.class);
		int cells = 0;

		for (int x = -40; x < 40; x++) {
			for (int z = -40; z < 40; z++) {
				for (int ly = clouds.rockTop() - GiantClouds.RICH_LAYER; ly < clouds.rockTop(); ly++) {
					assertTrue(clouds.inRichCore(ly), "a cell of the core's rich layer at " + ly);
					cells++;
					GiantClouds.Metal metal = clouds.metalAt(x, ly, z);

					if (metal != null) {
						metals.merge(metal, 1, Integer::sum);
						continue;
					}

					PlanetUnderground.Ore ore = under.oreAt(x, ly, z, GiantClouds.CORE_SHARE);

					if (ore != null) {
						ores.merge(ore, 1, Integer::sum);
					}
				}
			}
		}

		System.out.printf("%s's core (%d cells of its rich layer): raw metal %s; ore %s%n", body.name(), cells, metals, ores);
		assertTrue(metals.getOrDefault(GiantClouds.Metal.RAW_IRON, 0) > metals.getOrDefault(GiantClouds.Metal.RAW_GOLD, 0) && metals.getOrDefault(GiantClouds.Metal.RAW_GOLD, 0) > 0,
				"the core should have veins of raw iron and, fewer, of raw gold: " + metals);
		assertTrue(ores.containsKey(PlanetUnderground.Ore.DIAMOND) && ores.containsKey(PlanetUnderground.Ore.IRON) && ores.containsKey(PlanetUnderground.Ore.ANCIENT_DEBRIS),
				"the core should hold iron, diamonds and ancient debris: " + ores);
		assertTrue(!clouds.inRichCore(clouds.rockTop()) && !clouds.inRichCore(clouds.rockTop() - GiantClouds.RICH_LAYER - 1), "only the core's outer layer is rich");
		assertEquals(3 * PlanetUnderground.Ore.DIAMOND.chance, PlanetUnderground.chance(PlanetUnderground.Ore.DIAMOND, PlanetType.GAS_GIANT), 1e-12);
		assertEquals(2 * PlanetUnderground.Ore.GOLD.chance, PlanetUnderground.chance(PlanetUnderground.Ore.GOLD, PlanetType.GAS_GIANT), 1e-12);
	}
}
