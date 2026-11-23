package dev.outercraft.worldgen;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;

import org.junit.jupiter.api.Test;

import dev.outercraft.math.CubeFace;
import dev.outercraft.universe.BodySpec;
import dev.outercraft.universe.PlanetType;
import dev.outercraft.universe.Universe;

/** The ground of lifeless worlds: frozen worlds' caverns and shards, gas giants' holes. */
class LifelessGroundTest {
	/** The first planet of a type in the worlds of seeds 0, 1, 2 and so on. */
	private static BodySpec first(PlanetType type) {
		for (long seed = 0; seed < 64; seed++) {
			Universe universe = Universe.forSeed(seed);

			for (BodySpec body : universe.bodies()) {
				// Planets only: a planet's type needs no other body, so the generator types it the same from any universe.
				if (body.kind() == BodySpec.Kind.PLANET && PlanetType.of(universe, body) == type) {
					return body;
				}
			}
		}

		throw new AssertionError("no " + type + " in 64 worlds");
	}

	/**
	 * A frozen world's caverns are open under a good share of it, often high, with lakes; never within
	 * the roof's thickness of the ground over them; and every floor has open air over it.
	 */
	@Test
	void frozenCavernsAreWideAndHoldLakes() {
		BodySpec body = first(PlanetType.FROZEN);
		FrozenCaverns caverns = FrozenCaverns.of(body);
		PlanetTerrain terrain = PlanetTerrain.of(body);
		int r = body.halfWidth(), span = (int) (0.7 * r), columns = 0, open = 0, lakes = 0, highest = 0;

		for (int x = -span; x < span; x += 3) {
			for (int z = -span; z < span; z += 3) {
				int ground = terrain.groundOffset(CubeFace.POS_Y, x, z);
				boolean anyOpen = false, anyLake = false;
				int run = 0;
				FrozenCaverns.Cell above = null;
				columns++;

				// Down the top face's column, whose up is the body's y.
				for (int ly = caverns.highestCell(); ly >= caverns.lowestCell(); ly--) {
					int groundDepth = r + ground - 1 - ly;
					FrozenCaverns.Cell cell = caverns.at(x + 0.5, ly + 0.5, z + 0.5, 0, 1, 0, ly, groundDepth);
					boolean air = cell == FrozenCaverns.Cell.OPEN || cell == FrozenCaverns.Cell.ON_FLOOR;
					String at = " at " + x + " " + ly + " " + z + " under " + above;

					if (air || cell == FrozenCaverns.Cell.WATER) {
						assertTrue(groundDepth >= FrozenCaverns.ROOF, "a cavern under too thin a roof" + at);
					}

					if (cell == FrozenCaverns.Cell.FLOOR) {
						assertTrue(above == FrozenCaverns.Cell.ON_FLOOR, "a floor should have air with plants over it" + at);
					}

					if (cell == FrozenCaverns.Cell.LAKE_BED) {
						assertTrue(above == FrozenCaverns.Cell.WATER, "a lake bed should have water over it" + at);
					}

					if (above == FrozenCaverns.Cell.ON_FLOOR) {
						assertTrue(cell == FrozenCaverns.Cell.FLOOR, "plants should stand on a floor" + at + ": " + cell);
					}

					if (above == FrozenCaverns.Cell.WATER) {
						assertTrue(cell == FrozenCaverns.Cell.WATER || cell == FrozenCaverns.Cell.LAKE_BED, "a lake should not leak" + at + ": " + cell);
					}

					anyOpen |= air;
					anyLake |= cell == FrozenCaverns.Cell.WATER;
					run = air || cell == FrozenCaverns.Cell.WATER ? run + 1 : 0;
					highest = Math.max(highest, run);
					above = cell;
				}

				open += anyOpen ? 1 : 0;
				lakes += anyLake ? 1 : 0;
			}
		}

		double openShare = open / (double) columns, lakeShare = lakes / (double) columns;
		System.out.printf("%s (%d across): caverns under %.2f of it, lakes under %.2f, the highest %d blocks%n", body.name(), 2 * r, openShare, lakeShare, highest);
		assertTrue(openShare > 0.3 && openShare < 0.8, "caverns should be under a good share of a frozen world: " + openShare);
		assertTrue(lakeShare > 0.05, "caverns should hold lakes: " + lakeShare);
		assertTrue(highest >= 15, "some caverns should be high: " + highest);
	}

	/**
	 * A gas giant, from the outside in: a deck of cloud in clumps, flat-based and billowing, with clear
	 * sky between them; under it a deep open sky where islands are as rare as caves are in rock, banded
	 * by depth; a lava sea; a small rocky core.
	 */
	@Test
	void gasGiantsAreCloudOverOpenSky() {
		BodySpec body = first(PlanetType.GAS_GIANT);
		GiantClouds clouds = GiantClouds.of(body);
		int r = body.halfWidth();
		assertTrue(clouds.rockTop() > body.coreHalfWidth() && clouds.rockTop() < r / 2, "the rocky core should be small: " + clouds.rockTop() + " of " + r);
		assertTrue(clouds.rockTop() < clouds.seaTop() && clouds.seaTop() < clouds.deckBase() - 100 && clouds.deckBase() < r && r < clouds.deckTop(),
				"the layers should be in order with a deep sky: " + clouds.rockTop() + ", " + clouds.seaTop() + ", " + clouds.deckBase() + ", " + clouds.deckTop());

		int columns = 0, clouded = 0, based = 0, highest = 0, islands = 0, sky = 0;
		java.util.EnumSet<GiantClouds.Band> bands = java.util.EnumSet.noneOf(GiantClouds.Band.class);

		for (int x = -r / 2; x < r / 2; x += 3) {
			for (int z = -r / 2; z < r / 2; z += 3) {
				boolean any = false;

				for (int ly = clouds.deckBase(); ly < clouds.deckTop(); ly++) {
					if (clouds.at(x + 0.5, ly + 0.5, z + 0.5, ly) == GiantClouds.Cell.CLOUD) {
						any = true;
						highest = Math.max(highest, ly - r);
					}
				}

				columns++;
				clouded += any ? 1 : 0;
				based += clouds.at(x + 0.5, clouds.deckBase() + 0.5, z + 0.5, clouds.deckBase()) == GiantClouds.Cell.CLOUD ? 1 : 0;

				for (int ly = clouds.seaTop(); ly < clouds.deckBase(); ly += 3) {
					GiantClouds.Cell cell = clouds.at(x + 0.5, ly + 0.5, z + 0.5, ly);

					if (cell == GiantClouds.Cell.ISLAND) {
						islands++;
						bands.add(clouds.band(ly));
					} else {
						sky++;
					}
				}
			}
		}

		double cloudShare = clouded / (double) columns, baseShare = based / (double) columns, islandShare = islands / (double) (islands + sky);
		System.out.printf("%s (%d across): deck over %.2f of it (base %.2f), billows up to %d; islands %.2f of the sky under it; rock to %d, lava to %d, deck from %d%n",
				body.name(), 2 * r, cloudShare, baseShare, highest, islandShare, clouds.rockTop(), clouds.seaTop(), clouds.deckBase());
		assertTrue(cloudShare > 0.45 && cloudShare < 0.8, "the deck should cover most of the giant, with clear sky between clumps: " + cloudShare);
		assertTrue(highest >= 10, "clumps should billow high: " + highest);
		assertTrue(islandShare > 0.05 && islandShare < 0.16, "islands should be as rare as caves: " + islandShare);
		assertEquals(java.util.EnumSet.allOf(GiantClouds.Band.class), bands);
	}

	/** Shards: clusters of ice and of obsidian, mostly small with some towers, none reaching over a face's edge. */
	@Test
	void shardsAreStrewnClearOfEdges() {
		BodySpec body = first(PlanetType.FROZEN);
		int r = body.halfWidth(), ice = 0, obsidian = 0, towers = 0;
		List<FrozenShards.Spike> spikes = FrozenShards.of(body).near(CubeFace.POS_Y, -r, -r, 2 * r);

		for (FrozenShards.Spike spike : spikes) {
			assertTrue(Math.abs(spike.x()) + spike.reach() < r && Math.abs(spike.z()) + spike.reach() < r, "a shard reaches over an edge: " + spike);
			ice += spike.obsidian() ? 0 : 1;
			obsidian += spike.obsidian() ? 1 : 0;
			towers += spike.height() >= 14 ? 1 : 0;
		}

		double perSquare = spikes.size() / (4.0 * r * r / 121);
		System.out.printf("%s's top face: %d spikes (%.2f a square of the grid), %d ice, %d obsidian, %d towers%n", body.name(), spikes.size(), perSquare, ice, obsidian, towers);
		assertTrue(ice > 0 && obsidian > 0 && towers > 0, "there should be ice, obsidian and towers");
		assertTrue(perSquare > 0.2 && perSquare < 1.5, "shards should be strewn, not crowded: " + perSquare);
	}
}
