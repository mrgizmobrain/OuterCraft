package dev.outercraft.worldgen;

import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.ArrayList;
import java.util.EnumMap;
import java.util.List;
import java.util.Map;

import org.joml.Vector3d;
import org.joml.Vector3i;
import org.junit.jupiter.api.Test;

import dev.outercraft.environment.Geysers;
import dev.outercraft.math.CubeFace;
import dev.outercraft.universe.BodySpec;
import dev.outercraft.universe.PlanetType;
import dev.outercraft.universe.Universe;

/** Icy and volcanic moons (6c.4 milestone 6): ice over a hidden ocean, cracks and geysers; sulfur plains, volcanoes and their lakes and riches. */
class MoonsTest {
	private static final double SCALE = 1.5;

	/** Bodies of a type among the first seeds' worlds. */
	private static List<BodySpec> of(PlanetType type, int seeds) {
		List<BodySpec> found = new ArrayList<>();

		for (long seed = 1; seed <= seeds; seed++) {
			Universe universe = Universe.forSeed(seed, SCALE);

			for (BodySpec body : universe.bodies()) {
				if (universe.type(body) == type) {
					found.add(body);
				}
			}
		}

		return found;
	}

	/** How many craters an old surface (a rocky moon's) of this size would keep. */
	private static double oldCraters(BodySpec body) {
		double largest = CraterField.LARGEST * body.halfWidth(), smallest = Math.min(largest / 2, CraterField.SMALLEST * Math.sqrt(body.scale()));
		return CraterField.DENSITY * (largest / smallest) * (largest / smallest);
	}

	/** Icy moons keep few craters, and shallow ones; volcanic moons fewer still. */
	@Test
	void youngSurfacesKeepFewCraters() {
		for (PlanetType type : new PlanetType[] {PlanetType.ICY_MOON, PlanetType.VOLCANIC_MOON}) {
			for (BodySpec body : of(type, 12)) {
				CraterField craters = PlanetTerrain.of(body).craters();
				double old = oldCraters(body), share = craters.craters().size() / old;
				System.out.printf("%s (%s, %d across): %d craters (an old surface %.0f), deepest %.1f%n", body.name(), type, 2 * body.halfWidth(), craters.craters().size(), old,
						craters.deepest());
				assertTrue(share < (type == PlanetType.ICY_MOON ? 0.25 : 0.1), body.name() + " should keep few craters: " + share);
				assertTrue(craters.deepest() < 3, body.name() + "'s craters should be shallow: " + craters.deepest());
			}
		}
	}

	/**
	 * An icy moon's crust is 12 to 20 blocks of snow and ice (stained brown along its cracks), and
	 * under it is an ocean down to a floor with vents, outcrops of prismarine and nodules of ore.
	 */
	@Test
	void iceCoversAHiddenOcean() {
		for (BodySpec body : of(PlanetType.ICY_MOON, 8)) {
			PlanetTerrain terrain = PlanetTerrain.of(body);
			IcyMoon icy = terrain.icy();
			MoonGround ground = MoonGround.of(body);
			int r = body.halfWidth(), columns = 0, oceans = 0, deep = 0;
			Map<IcyMoon.Cell, Integer> cells = new EnumMap<>(IcyMoon.Cell.class);
			Map<MoonGround.Block, Integer> crust = new EnumMap<>(MoonGround.Block.class);
			Vector3d s = new Vector3d();
			Vector3i b = new Vector3i();
			int inner = (int) icy.highestFloor() - 10;

			for (CubeFace face : CubeFace.values()) {
				for (int lx = -inner; lx < inner; lx += 2) {
					for (int lz = -inner; lz < inner; lz += 2) {
						int offset = terrain.groundOffset(face, lx, lz);
						terrain.surfacePoint(face, lx, lz, offset, s);
						MoonGround.Column column = ground.column(face, lx, lz, s.x, s.y, s.z);
						int thickness = column.icy().thickness(), top = r + offset - 1, water = 0;
						columns++;
						assertTrue(thickness >= IcyMoon.THINNEST && thickness <= IcyMoon.THICKEST, "crust " + thickness);

						for (int depth = 0; depth < thickness; depth++) {
							face.localToBody().applyCell(lx, top - depth, lz, b);
							crust.merge(ground.blockAt(column, b.x, b.y, b.z, depth), 1, Integer::sum);
						}

						for (int ly = top - thickness; ly > body.coreHalfWidth(); ly--) {
							face.localToBody().applyCell(lx, ly, lz, b);
							IcyMoon.Cell cell = icy.under(face, lx, ly, lz, b.x, b.y, b.z);
							cells.merge(cell, 1, Integer::sum);

							if (cell == IcyMoon.Cell.WATER || cell == IcyMoon.Cell.BUBBLES) {
								water++;
							} else if (cell == IcyMoon.Cell.ROCK) {
								break;
							}
						}

						oceans += water > 0 ? 1 : 0;
						deep += water >= 8 ? 1 : 0;
					}
				}
			}

			System.out.printf("%s (%d across): ocean under %d of %d columns, 8 deep or more under %d; crust %s; under it %s%n", body.name(), 2 * r, oceans, columns, deep, crust,
					cells);
			assertTrue(oceans > 0.95 * columns, body.name() + " should have its ocean under nearly all its crust");
			assertTrue(deep > 0.7 * columns, body.name() + "'s ocean should be deep");
			assertTrue(crust.getOrDefault(MoonGround.Block.SNOW, 0) > 0 && crust.getOrDefault(MoonGround.Block.PACKED_ICE, 0) > 0 && crust.getOrDefault(MoonGround.Block.BLUE_ICE, 0) > 0,
					body.name() + "'s crust should be snow, packed ice and blue ice: " + crust);
			assertTrue(crust.getOrDefault(MoonGround.Block.BROWN_TERRACOTTA, 0) > 0, body.name() + "'s cracks should be stained brown");

			for (IcyMoon.Cell cell : new IcyMoon.Cell[] {IcyMoon.Cell.FLOOR, IcyMoon.Cell.NODULE, IcyMoon.Cell.PRISMARINE, IcyMoon.Cell.CHIMNEY, IcyMoon.Cell.CHIMNEY_TOP,
					IcyMoon.Cell.BUBBLES}) {
				assertTrue(cells.getOrDefault(cell, 0) > 0, body.name() + "'s ocean floor should have " + cell + ": " + cells);
			}
		}
	}

	/** Cracks cross an icy moon, a fair share of it but far from all; geysers stand on them, over the ocean, each erupting now and then. */
	@Test
	void geysersStandOnTheCracks() {
		for (BodySpec body : of(PlanetType.ICY_MOON, 12)) {
			PlanetTerrain terrain = PlanetTerrain.of(body);
			IcyMoon icy = terrain.icy();
			int r = body.halfWidth(), points = 0, stained = 0;
			Vector3d p = new Vector3d();
			Vector3i b = new Vector3i();

			for (CubeFace face : CubeFace.values()) {
				for (int x = -r; x < r; x += 3) {
					for (int z = -r; z < r; z += 3) {
						face.localToBody().apply(p.set(x + 0.5, r, z + 0.5), p);
						points++;
						stained += icy.crack(p.x, p.y, p.z) < icy.stain() ? 1 : 0;
					}
				}
			}

			double share = stained / (double) points;
			System.out.printf("%s (%d across): cracks stain %.2f of it; %d geysers%n", body.name(), 2 * r, share, icy.geysers().size());
			assertTrue(share > 0.06 && share < 0.35, body.name() + "'s cracks should cross a fair share of it: " + share);
			assertTrue(icy.geysers().size() >= 2, body.name() + " should have geysers");

			for (IcyMoon.Geyser g : icy.geysers()) {
				assertTrue(icy.crack(g.sx(), g.sy(), g.sz()) < IcyMoon.ON_CRACK, "a geyser should stand on a crack: " + g);
				int lx = (int) Math.floor(g.lx()), lz = (int) Math.floor(g.lz()), top = r + terrain.groundOffset(g.face(), lx, lz) - 1;
				assertTrue(Math.max(Math.abs(g.lx()), Math.abs(g.lz())) + IcyMoon.SHAFT < top - IcyMoon.THICKEST, "its shaft should be its face's all the way down: " + g);
				Vector3d s = terrain.surfacePoint(g.face(), lx, lz, top - r + 1, new Vector3d());
				int ly = top - icy.thicknessAt(s.x, s.y, s.z);
				g.face().localToBody().applyCell(lx, ly, lz, b);
				assertTrue(icy.under(g.face(), lx, ly, lz, b.x, b.y, b.z) == IcyMoon.Cell.WATER, "its shaft should open into the ocean: " + g);
				assertTrue(g.duration() < g.period() / 4, "it should erupt now and then: " + g);
			}
		}
	}

	/** A geyser throws hard enough to leave a light moon: an icy moon's gravity is light, and the throw reaches the ceiling. */
	@Test
	void geysersThrowOffTheMoon() {
		for (BodySpec body : of(PlanetType.ICY_MOON, 12)) {
			double least = Geysers.leastToLeave(body), speed = Geysers.speed(body);
			System.out.printf("%s (%d across): leaving takes %.2f blocks a tick; geysers throw at %.2f%n", body.name(), 2 * body.halfWidth(), least, speed);
			assertTrue(speed >= least, body.name() + "'s geysers should throw hard enough to leave it: " + speed + " < " + least);
		}
	}

	/** Volcanic moons and hothouses have fields of volcanoes, never overlapping; the biggest of each holds a lake of lava. */
	@Test
	void volcanoesStandOnVolcanicWorlds() {
		for (PlanetType type : new PlanetType[] {PlanetType.VOLCANIC_MOON, PlanetType.HOTHOUSE}) {
			for (BodySpec body : of(type, 12)) {
				List<VolcanoField.Volcano> volcanoes = PlanetTerrain.of(body).volcanoes().volcanoes();
				long lakes = volcanoes.stream().filter(VolcanoField.Volcano::hasLake).count();
				System.out.printf("%s (%s, %d across): %d volcanoes, %d with lakes, the biggest %.0f across and %.0f high%n", body.name(), type, 2 * body.halfWidth(),
						volcanoes.size(), lakes, 2 * volcanoes.get(0).radius(), volcanoes.get(0).height());
				assertTrue(volcanoes.size() >= (type == PlanetType.HOTHOUSE ? 10 : 2), body.name() + " should have a field of volcanoes");
				assertTrue(volcanoes.get(0).hasLake(), body.name() + "'s biggest volcano should hold a lake of lava");

				for (int i = 0; i < volcanoes.size(); i++) {
					for (int j = 0; j < i; j++) {
						VolcanoField.Volcano a = volcanoes.get(i), c = volcanoes.get(j);
						double d = Math.sqrt((a.x() - c.x()) * (a.x() - c.x()) + (a.y() - c.y()) * (a.y() - c.y()) + (a.z() - c.z()) * (a.z() - c.z()));
						assertTrue(d >= a.reach() + c.reach(), "volcanoes should not overlap: " + a + " " + c);
					}
				}
			}
		}
	}

	/**
	 * Every lake of lava is held: each column of lava has round it ground (or lava) at least as high as
	 * its lava, so none can spill.
	 */
	@Test
	void lavaLakesAreHeldByTheirRims() {
		List<BodySpec> bodies = new ArrayList<>(of(PlanetType.VOLCANIC_MOON, 8));
		bodies.addAll(of(PlanetType.HOTHOUSE, 12));

		for (BodySpec body : bodies) {
			PlanetTerrain terrain = PlanetTerrain.of(body);
			int lakes = 0;

			for (VolcanoField.Volcano v : terrain.volcanoes().volcanoes()) {
				if (!v.hasLake()) {
					continue;
				}

				int reach = (int) Math.ceil(v.crater()) + 3, cx = (int) Math.floor(v.lx()), cz = (int) Math.floor(v.lz()), lava = 0;

				for (int lx = cx - reach; lx <= cx + reach; lx++) {
					for (int lz = cz - reach; lz <= cz + reach; lz++) {
						int top = lavaTop(terrain, v.face(), lx, lz), ground = terrain.groundOffset(v.face(), lx, lz);

						if (top == PlanetTerrain.NO_GROUND || top <= ground) {
							continue;
						}

						lava++;

						for (int[] d : new int[][] {{1, 0}, {-1, 0}, {0, 1}, {0, -1}}) {
							int around = Math.max(terrain.groundOffset(v.face(), lx + d[0], lz + d[1]), lavaTop(terrain, v.face(), lx + d[0], lz + d[1]));
							assertTrue(around >= top, body.name() + ": lava at " + lx + ", " + lz + " (top " + top + ") would spill to a side " + around + " high, " + v);
						}
					}
				}

				lakes += lava >= 4 ? 1 : 0;
			}

			System.out.printf("%s (%d across): %d lakes of lava, all held%n", body.name(), 2 * body.halfWidth(), lakes);
			assertTrue(lakes > 0, body.name() + " should have lakes of lava");
		}
	}

	private static int lavaTop(PlanetTerrain terrain, CubeFace face, int lx, int lz) {
		int ground = terrain.groundOffset(face, lx, lz);
		return terrain.lavaTop(face, lx, lz, ground);
	}

	/** A volcanic moon's plains are mostly sulfur in every shade, white to red (the rest dark flows); its crust under them is streaked with sulfur and cinnabar. */
	@Test
	void volcanicMoonsAreSulfurPlains() {
		for (BodySpec body : of(PlanetType.VOLCANIC_MOON, 8)) {
			PlanetTerrain terrain = PlanetTerrain.of(body);
			MoonGround ground = MoonGround.of(body);
			int r = body.halfWidth(), plains = 0, shades = 0, sulfur = 0, veins = 0, below = 0;
			Vector3d s = new Vector3d();
			Vector3i b = new Vector3i();

			for (CubeFace face : CubeFace.values()) {
				for (int lx = -r + 2; lx < r - 2; lx += 3) {
					for (int lz = -r + 2; lz < r - 2; lz += 3) {
						int offset = terrain.groundOffset(face, lx, lz);
						terrain.surfacePoint(face, lx, lz, offset, s);

						if (terrain.volcanoes().spotAt(s.x, s.y, s.z, false) != null) {
							continue;
						}

						MoonGround.Column column = ground.column(face, lx, lz, s.x, s.y, s.z);
						face.localToBody().applyCell(lx, r + offset - 1, lz, b);
						MoonGround.Block top = ground.blockAt(column, b.x, b.y, b.z, 0);
						plains++;
						shades += switch (top) {
							case SULFUR, WHITE_TERRACOTTA, CALCITE, YELLOW_TERRACOTTA, ORANGE_TERRACOTTA, RED_TERRACOTTA, RED_SAND -> 1;
							default -> 0;
						};
						sulfur += top == MoonGround.Block.SULFUR ? 1 : 0;

						for (int depth = 2; depth < MoonGround.CRUST; depth++) {
							face.localToBody().applyCell(lx, r + offset - 1 - depth, lz, b);
							MoonGround.Block block = ground.blockAt(column, b.x, b.y, b.z, depth);
							below++;
							veins += block == MoonGround.Block.SULFUR || block == MoonGround.Block.CINNABAR ? 1 : 0;
						}
					}
				}
			}

			System.out.printf("%s (%d across): %.2f of its plains sulfur's shades, %.2f sulfur itself; %.2f of its crust sulfur and cinnabar%n", body.name(), 2 * r,
					shades / (double) plains, sulfur / (double) plains, veins / (double) below);
			assertTrue(shades > 0.5 * plains, body.name() + "'s plains should be mostly sulfur's shades");
			assertTrue(sulfur > 0.1 * plains, body.name() + "'s plains should have sulfur itself");
			assertTrue(veins > 0.2 * below, body.name() + "'s crust should be streaked with sulfur and cinnabar");
		}
	}

	/** The biggest volcanoes hold gold and obsidian in their upper slopes, and over a chamber of magma whose walls hold ancient debris. */
	@Test
	void volcanoesHoldGoldObsidianAndAncientDebris() {
		List<BodySpec> bodies = new ArrayList<>(of(PlanetType.VOLCANIC_MOON, 4));
		bodies.addAll(of(PlanetType.HOTHOUSE, 8));

		for (BodySpec body : bodies) {
			VolcanoField field = PlanetTerrain.of(body).volcanoes();
			VolcanoField.Volcano biggest = field.volcanoes().get(0);
			Map<VolcanoField.Block, Integer> slopes = new EnumMap<>(VolcanoField.Block.class), chamber = new EnumMap<>(VolcanoField.Block.class);
			int r = body.halfWidth();

			// Its slopes, as a column's top few blocks.
			for (double out = 0.25; out < VolcanoField.RICH_OUT; out += 0.02) {
				for (double angle = 0; angle < 2 * Math.PI; angle += 0.05) {
					double x = biggest.x() + biggest.radius() * out * (Math.cos(angle) * biggest.ux() + Math.sin(angle) * biggest.vx());
					double y = biggest.y() + biggest.radius() * out * (Math.cos(angle) * biggest.uy() + Math.sin(angle) * biggest.vy());
					double z = biggest.z() + biggest.radius() * out * (Math.cos(angle) * biggest.uz() + Math.sin(angle) * biggest.vz());
					VolcanoField.Spot spot = field.spotAt(x, y, z, false);

					for (int depth = 0; depth <= VolcanoField.RICH_DOWN && spot != null; depth++) {
						VolcanoField.Block block = field.blockAt(spot, (int) Math.floor(x * 7 + depth), (int) Math.floor(y * 7), (int) Math.floor(z * 7), depth);
						slopes.merge(block == null ? VolcanoField.Block.LAVA : block, 1, Integer::sum);
					}
				}
			}

			double[] c = biggest.chamberCenter(r);

			for (int dx = -(int) biggest.chamber(); dx <= biggest.chamber(); dx++) {
				for (int dy = -(int) biggest.chamber(); dy <= biggest.chamber(); dy++) {
					for (int dz = -(int) biggest.chamber(); dz <= biggest.chamber(); dz++) {
						VolcanoField.Block block = field.chamberAt((int) Math.floor(c[0]) + dx, (int) Math.floor(c[1]) + dy, (int) Math.floor(c[2]) + dz);

						if (block != null) {
							chamber.merge(block, 1, Integer::sum);
						}
					}
				}
			}

			System.out.printf("%s (%d across), its biggest volcano %.0f across: slopes %s; chamber %s%n", body.name(), 2 * r, 2 * biggest.radius(), slopes, chamber);
			assertTrue(slopes.getOrDefault(VolcanoField.Block.GOLD_ORE, 0) > 0, body.name() + "'s biggest volcano should hold gold");
			assertTrue(slopes.getOrDefault(VolcanoField.Block.OBSIDIAN, 0) > 0, body.name() + "'s biggest volcano should hold obsidian");
			assertTrue(chamber.getOrDefault(VolcanoField.Block.ANCIENT_DEBRIS, 0) > 0, body.name() + "'s biggest volcano's chamber should hold ancient debris");
			assertTrue(chamber.getOrDefault(VolcanoField.Block.LAVA, 0) > 0, body.name() + "'s biggest volcano's chamber should hold lava");
		}
	}
}
