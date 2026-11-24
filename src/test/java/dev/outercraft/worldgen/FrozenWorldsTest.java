package dev.outercraft.worldgen;

import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.ArrayList;
import java.util.List;

import org.joml.Vector3d;
import org.junit.jupiter.api.Test;

import dev.outercraft.math.CubeFace;
import dev.outercraft.universe.BodySpec;
import dev.outercraft.universe.PlanetType;
import dev.outercraft.universe.Universe;

/** Frozen worlds (6c.4 milestone 4): the buried sea under the crust, its islands, its monuments. */
class FrozenWorldsTest {
	private static final double SCALE = 1.5;

	/** The frozen worlds of the first seeds' worlds. */
	private static List<BodySpec> frozen(int seeds) {
		List<BodySpec> found = new ArrayList<>();

		for (long seed = 1; seed <= seeds; seed++) {
			Universe universe = Universe.forSeed(seed, SCALE);

			for (BodySpec body : universe.bodies()) {
				if (body.kind() == BodySpec.Kind.PLANET && universe.type(body) == PlanetType.FROZEN) {
					found.add(body);
				}
			}
		}

		return found;
	}

	/**
	 * Under a good share of a frozen world lies its buried sea, deep enough for a monument in places,
	 * with islands standing out of it; the water never comes nearer the roof than the caverns' water line.
	 */
	@Test
	void theBuriedSeaIsWideAndDeepWithIslands() {
		for (BodySpec body : frozen(6)) {
			FrozenCaverns caverns = FrozenCaverns.of(body);
			PlanetTerrain terrain = PlanetTerrain.of(body);
			int r = body.halfWidth(), span = (int) (0.9 * r), columns = 0, sea = 0, islands = 0;
			double deepest = 0;
			Vector3d p = new Vector3d(), c = new Vector3d(), up = new Vector3d();

			for (CubeFace face : CubeFace.values()) {
				face.localToBody().apply(up.set(0, 1, 0), up);

				for (int x = -span; x < span; x += 5) {
					for (int z = -span; z < span; z += 5) {
						face.localToBody().apply(p.set(x + 0.5, r, z + 0.5), p);
						columns++;

						if (caverns.seaAt(p.x, p.y, p.z) <= 0.5) {
							continue;
						}

						sea++;
						deepest = Math.max(deepest, caverns.seaDepthAt(p.x, p.y, p.z));
						int ground = terrain.groundOffset(face, x, z);

						// Land over the water line: an island.
						for (int ly = caverns.topWaterCell() + 1; ly < caverns.topWaterCell() + 10; ly++) {
							face.localToBody().apply(c.set(x + 0.5, ly + 0.5, z + 0.5), c);

							if (caverns.at(c.x, c.y, c.z, (int) Math.round(up.x), (int) Math.round(up.y), (int) Math.round(up.z), ly, r + ground - 1 - ly) == FrozenCaverns.Cell.FLOOR) {
								islands++;
								break;
							}
						}
					}
				}
			}

			double share = sea / (double) columns;
			System.out.printf("%s (%d across, middle %.0f): buried sea under %.2f of it, %d island columns of %d, deepest %.1f%n", body.name(), 2 * r, caverns.middle(), share,
					islands, sea, deepest);
			assertTrue(share > 0.05 && share < 0.5, body.name() + "'s buried sea should be under a good share of it: " + share);
			assertTrue(deepest > BuriedMonuments.DEEP, body.name() + "'s buried sea should be deep in places: " + deepest);
			assertTrue(islands > 0, body.name() + "'s buried sea should have islands");
		}
	}

	/**
	 * Ocean monuments are sunk in buried seas: one in the basin round the middle of one face of every
	 * frozen world, now and then more, each inside its face's own wedge of the planet.
	 */
	@Test
	void monumentsAreSunkInTheBuriedSeas() {
		int worlds = 0, with = 0, total = 0;

		for (BodySpec body : frozen(12)) {
			int r = body.halfWidth(), sites = 0;
			worlds++;
			FrozenCaverns caverns = FrozenCaverns.of(body);
			BuriedMonuments.Site basin = BuriedMonuments.site(body, caverns.basinFace(), 0, 0);
			assertTrue(basin != null, body.name() + " should have a monument in its basin, on its " + caverns.basinFace() + " face");

			for (CubeFace face : CubeFace.values()) {
				for (int cx = BuriedMonuments.cellOf(-r); cx <= BuriedMonuments.cellOf(r - 1); cx++) {
					for (int cz = BuriedMonuments.cellOf(-r); cz <= BuriedMonuments.cellOf(r - 1); cz++) {
						BuriedMonuments.Site site = BuriedMonuments.site(body, face, cx, cz);

						if (site != null) {
							sites++;
							assertTrue(Math.max(Math.abs(site.x()), Math.abs(site.z())) + BuriedMonuments.HALF < site.baseCell(), "a monument should stand inside its face's own wedge: " + site);
						}
					}
				}
			}

			System.out.printf("%s (%d across): %d monuments%n", body.name(), 2 * r, sites);
			with += sites > 0 ? 1 : 0;
			total += sites;
		}

		System.out.printf("%d of %d frozen worlds have monuments, %d in all%n", with, worlds, total);
		assertTrue(total > worlds, "some frozen worlds should have more than their basin's monument: " + total + " on " + worlds);
	}
}
