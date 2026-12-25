package dev.outercraft.test;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.function.Predicate;

import org.joml.Vector3d;
import org.joml.Vector3f;
import org.jspecify.annotations.Nullable;

import net.fabricmc.fabric.api.client.gametest.v1.context.ClientGameTestContext;
import net.fabricmc.fabric.api.client.gametest.v1.context.TestServerConnection;
import net.fabricmc.fabric.api.client.gametest.v1.context.TestServerContext;
import net.fabricmc.fabric.api.client.gametest.v1.context.TestSingleplayerContext;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.BiomeColors;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.level.ClipContext;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.Vec3;

import dev.outercraft.OuterCraft;
import dev.outercraft.client.ClientSystem;
import dev.outercraft.client.render.ClientSky;
import dev.outercraft.client.render.Haze;
import dev.outercraft.client.render.PlanetTints;
import dev.outercraft.environment.LocalAir;
import dev.outercraft.galaxy.Galaxy;
import dev.outercraft.math.CubeFace;
import dev.outercraft.universe.BodySpec;
import dev.outercraft.universe.Interstellar;
import dev.outercraft.universe.PlanetDescription;
import dev.outercraft.universe.PlanetTraits;
import dev.outercraft.universe.PlanetTraits.Feature;
import dev.outercraft.universe.SystemGenerator;
import dev.outercraft.universe.Universe;
import dev.outercraft.universe.UniverseDimension;
import dev.outercraft.worldgen.CrystalField;
import dev.outercraft.worldgen.FrozenCaverns;
import dev.outercraft.worldgen.PlanetBiome;
import dev.outercraft.worldgen.PlanetClimate;
import dev.outercraft.worldgen.PlanetTerrain;

import static dev.outercraft.test.OuterCraftClientGameTest.check;
import static dev.outercraft.test.OuterCraftClientGameTest.command;
import static dev.outercraft.test.OuterCraftClientGameTest.settle;
import static dev.outercraft.test.OuterCraftClientGameTest.waitToLand;

/**
 * Phase 8 (8e to 8g): worlds made by the generator, visited in a world made by Phase 8's rules. Among the stars nearest
 * home: a world locked to its star (the star standing still overhead on its day side, under the ground on its night
 * side; hot under it, frozen opposite), a metal-rich world's crystal field, a hollow world's lit caverns, a fungal world's
 * huge fungi, a red dwarf's world (its plants dark) and a hot star's (its plants blue-green). Each is told in words on
 * arrival; screenshots of each.
 */
final class WorldsChecks {
	private WorldsChecks() {
	}

	/** Ticks skipped on a locked world, to see its star stand still. */
	private static final int SKIPPED = 3000;
	/** How many of the nearest reachable systems are searched for the worlds wanted. */
	private static final int SEARCHED = 700;

	/** A world wanted, found: its system's number and the body. */
	private record Found(int system, BodySpec body) {
	}

	static void run(ClientGameTestContext context) {
		try (TestSingleplayerContext world = context.worldBuilder().adjustSettings(GroundChecks::useTraitsRules).create()) {
			TestServerContext server = world.getServer();
			TestServerConnection connection = world.getConnection();
			command(server, "gamerule advance_time false");
			command(server, "gamerule spawn_mobs false");
			command(server, "execute as @p at @s run oc time until noon");
			connection.waitForChunksRender();
			Universe universe = server.computeOnServer(s -> UniverseDimension.universe(s.overworld()));
			check(universe.rules() >= SystemGenerator.RULES_TRAITS, "the world should be made by the rules of Phase 8 or since, is by " + universe.rules());
			Galaxy galaxy = Galaxy.of(universe);
			Map<String, Found> found = server.computeOnServer(s -> find(universe, galaxy, Interstellar.of(universe)));
			OuterCraft.LOGGER.info("Worlds of Phase 8 to visit: {}", found.entrySet().stream().map(e -> e.getKey() + " " + e.getValue().body().name() + " ("
					+ PlanetDescription.phrase(universe.systemFor(e.getValue().system()).traits(e.getValue().body())).getString() + ")").toList());

			for (String wanted : List.of("locked", "crystals", "hollow", "fungal", "red", "hot")) {
				check(found.containsKey(wanted), "a " + wanted + " world should be among the " + SEARCHED + " stars nearest home");
			}

			locked(context, server, connection, universe, galaxy, found.get("locked"));
			crystals(context, server, connection, universe, galaxy, found.get("crystals"));
			hollow(context, server, connection, universe, galaxy, found.get("hollow"));
			fungal(context, server, connection, universe, galaxy, found.get("fungal"));
			plants(context, server, connection, universe, galaxy, found.get("red"), "red");
			plants(context, server, connection, universe, galaxy, found.get("hot"), "hot");
			command(server, "execute as @p at @s run oc go home");
			context.waitFor(mc -> ClientSystem.current().isHome(), 400);
			settle(context, connection);
		}
	}

	/** The worlds wanted, each the first of its kind among the nearest reachable stars. */
	private static Map<String, Found> find(Universe universe, Galaxy galaxy, Interstellar map) {
		Vector3d home = galaxy.home().position(new Vector3d());
		List<Galaxy.StarSystem> near = galaxy.systems().subList(1, Math.min(galaxy.reachable(), galaxy.systems().size())).stream()
				.filter(s -> map.reachable(s.index())).sorted(Comparator.comparingDouble(s -> s.position(new Vector3d()).distance(home))).limit(SEARCHED).toList();
		Map<String, Predicate<PlanetTraits>> wanted = new LinkedHashMap<>();
		// With land to stand on, for the views.
		wanted.put("locked", w -> w.has(Feature.LOCKED) && !w.lifeless() && !w.giant() && !w.oceanWorld());
		wanted.put("crystals", w -> w.has(Feature.CRYSTALS) && !w.giant() && !w.hasLavaSeas());
		wanted.put("hollow", w -> w.has(Feature.HOLLOW));
		wanted.put("fungal", w -> w.has(Feature.FUNGAL) && !w.giant() && !w.oceanWorld());
		Map<String, Found> found = new LinkedHashMap<>();

		for (Galaxy.StarSystem star : near) {
			Universe system = universe.systemFor(star.index());

			for (BodySpec body : system.bodies()) {
				PlanetTraits world = system.traits(body);

				if (world == null || body.kind() != BodySpec.Kind.PLANET) {
					continue;
				}

				for (Map.Entry<String, Predicate<PlanetTraits>> entry : wanted.entrySet()) {
					if (!found.containsKey(entry.getKey()) && entry.getValue().test(world)) {
						found.put(entry.getKey(), new Found(star.index(), body));
					}
				}

				boolean green = !world.lifeless() && !world.giant() && !world.has(Feature.FUNGAL) && !world.dry() && !world.frozen() && world.toxicity() == 0
						&& !world.oceanWorld();

				if (green && star.kind() == Galaxy.Kind.RED_DWARF && !found.containsKey("red")) {
					found.put("red", new Found(star.index(), body));
				}

				if (green && star.temperature() > 7500 && !found.containsKey("hot")) {
					found.put("hot", new Found(star.index(), body));
				}
			}

			if (found.size() == 6) {
				break;
			}
		}

		return found;
	}

	/** Flies to a world's system, lands on a column of one of its faces (face-local, the middle 0, 0), and tells of the world. */
	private static Universe go(ClientGameTestContext context, TestServerContext server, TestServerConnection connection, Universe universe, Galaxy galaxy, Found found,
			CubeFace face, int lx, int lz) {
		Universe system = server.computeOnServer(s -> universe.systemFor(found.system()));

		if (context.computeOnClient(mc -> ClientSystem.current().system()) != found.system()) {
			command(server, "execute as @p at @s run oc go " + galaxy.name(found.system()));
			context.waitFor(mc -> ClientSystem.current().system() == found.system(), 400);
			settle(context, connection);
			waitToLand(context, server, 400);
		}

		String name = found.body().name().toLowerCase(Locale.ROOT);
		command(server, "execute as @p at @s run oc tp " + name + " " + face.friendlyName() + " " + lx + " " + lz);
		settle(context, connection);
		waitToLand(context, server, 400);
		context.waitTicks(40);
		command(server, "execute as @p at @s run oc planet traits " + name);
		context.runOnClient(mc -> mc.gui.hud.getChat().clearMessages(false));
		PlanetTraits world = system.traits(found.body());
		OuterCraft.LOGGER.info("On {}, {}: {} {}", found.body().name(), galaxy.name(found.system()), PlanetDescription.phrase(world).getString(),
				PlanetDescription.sentences(world).getString());
		return system;
	}

	/** The face and face-local column (x, z) of the cube's surface in a direction from a body's middle. */
	private static int[] column(BodySpec body, Vector3d direction) {
		int r = body.halfWidth();
		double most = Math.max(Math.abs(direction.x), Math.max(Math.abs(direction.y), Math.abs(direction.z)));
		Vector3d surface = new Vector3d(direction).mul(r / most);
		CubeFace face = CubeFace.owner(surface.x, surface.y, surface.z);
		Vector3d local = face.bodyToLocal().apply(surface, new Vector3d());
		return new int[] {face.ordinal(), Math.clamp((int) Math.floor(local.x), -r + 2, r - 3), Math.clamp((int) Math.floor(local.z), -r + 2, r - 3)};
	}

	/**
	 * A locked world: on its day side the star stands still overhead, the ground hot; on its night side the star is under the
	 * ground, the ground frozen.
	 */
	private static void locked(ClientGameTestContext context, TestServerContext server, TestServerConnection connection, Universe universe, Galaxy galaxy, Found found) {
		BodySpec body = found.body();
		Vector3d toward = PlanetClimate.sunward(body);
		float[] temperatures = new float[2];

		for (int side = 0; side < 2; side++) {
			int[] at = column(body, side == 0 ? toward : new Vector3d(toward).negate());
			CubeFace face = CubeFace.ALL[at[0]];
			go(context, server, connection, universe, galaxy, found, face, at[1], at[2]);
			// A turning world's day would carry its star well across the sky in this long; a locked world's star stays.
			Vector3f first = context.computeOnClient(mc -> ClientSky.starDirection());
			command(server, "execute as @p at @s run oc time skip " + SKIPPED);
			context.waitTicks(30);
			Vector3f later = context.computeOnClient(mc -> ClientSky.starDirection());
			temperatures[side] = server.computeOnServer(s -> {
				ServerPlayer player = s.getPlayerList().getPlayers().get(0);
				return s.overworld().getBiome(player.blockPosition()).value().getBaseTemperature();
			});
			String biome = server.computeOnServer(s -> {
				ServerPlayer player = s.getPlayerList().getPlayers().get(0);
				return s.overworld().getBiome(player.blockPosition()).getRegisteredName();
			});
			OuterCraft.LOGGER.info("{}'s {} side ({} {}, {}): the star at {} and " + SKIPPED + " ticks later {}; {} ({})", body.name(), side == 0 ? "day" : "night", face, at[1], at[2],
					first, later, biome, temperatures[side]);
			check(first != null && later != null && first.dot(later) > 0.99, body.name() + "'s star should stand still in its sky: " + first + ", then " + later);
			check(side == 0 ? first.y > 0.3 : first.y < -0.3, body.name() + "'s star should be " + (side == 0 ? "up on its day side" : "down on its night side") + ": " + first);
			// Waiting for another time of day would take forever: the command says so.
			List<String> answer = TwinChecks.said(server, "oc time until " + (side == 0 ? "midnight" : "noon"));
			check(answer.size() == 1 && answer.getFirst().contains("never changes here"), "/oc time until should tell that " + body.name() + " is locked: " + answer);

			if (side == 0) {
				context.runOnClient(mc -> {
					OuterCraftClientGameTest.aim(mc, new Vec3(later.x, later.y * 0.5, later.z));
					mc.gui.hud.getChat().clearMessages(false);
				});
			} else {
				context.runOnClient(mc -> {
					mc.player.setXRot(-25);
					mc.gui.hud.getChat().clearMessages(false);
				});
			}

			context.waitTicks(20);
			context.takeScreenshot("phase8f-locked-" + (side == 0 ? "day" : "night") + "-side");
		}

		check(temperatures[1] < 0.15 && temperatures[0] > temperatures[1] + 0.4,
				body.name() + " should be hot under its star and frozen opposite: " + temperatures[0] + " and " + temperatures[1]);
	}

	/** A crystal field: its ground amethyst and calcite, spires and clusters standing in it. */
	private static void crystals(ClientGameTestContext context, TestServerContext server, TestServerConnection connection, Universe universe, Galaxy galaxy, Found found) {
		BodySpec body = found.body();
		int[] at = server.computeOnServer(s -> Universe.within(universe.systemFor(found.system()), () -> crystalColumn(universe.systemFor(found.system()), body)));
		check(at != null, body.name() + " should have a crystal field on dry land");
		go(context, server, connection, universe, galaxy, found, CubeFace.ALL[at[0]], at[1], at[2]);
		int crystals = count(server, 12, Blocks.AMETHYST_BLOCK, Blocks.BUDDING_AMETHYST, Blocks.AMETHYST_CLUSTER, Blocks.CALCITE, Blocks.QUARTZ_BLOCK, Blocks.TINTED_GLASS);
		OuterCraft.LOGGER.info("{}'s crystal field: {} blocks of crystal within 12", body.name(), crystals);
		check(crystals >= 12, body.name() + "'s crystal field should be crystal: " + crystals + " blocks within 12");
		overlook(context, server, connection, 18, 50);
		context.takeScreenshot("phase8f-crystal-field");
	}

	/** A column of a body's faces in one of its crystal fields, on dry land, with a spire near: its face, x and z; null if none. */
	private static int @Nullable [] crystalColumn(Universe system, BodySpec body) {
		CrystalField field = CrystalField.of(body, system.traits(body));
		PlanetTerrain terrain = PlanetTerrain.of(body);
		int r = body.halfWidth();
		Vector3d p = new Vector3d();

		for (CubeFace face : CubeFace.ALL) {
			for (int lx = -r + 16; lx < r - 16; lx += 3) {
				for (int lz = -r + 16; lz < r - 16; lz += 3) {
					int ground = terrain.groundOffset(face, lx, lz);

					if (ground == PlanetTerrain.NO_GROUND || terrain.hasSeas() && ground < PlanetTerrain.SEA_LEVEL_OFFSET) {
						continue;
					}

					terrain.surfacePoint(face, lx, lz, ground, p);
					CrystalField.Spot spot = field.spotAt(p.x, p.y, p.z);

					if (spot != null && field.spireAt(spot, p.x, p.y, p.z).height() == 0 && spot.radius() >= 14) {
						return new int[] {face.ordinal(), lx, lz};
					}
				}
			}
		}

		return null;
	}

	/** A hollow world: down in its caverns, lit, green and open overhead, under a lifeless crust. */
	private static void hollow(ClientGameTestContext context, TestServerContext server, TestServerConnection connection, Universe universe, Galaxy galaxy, Found found) {
		BodySpec body = found.body();
		Universe system = server.computeOnServer(s -> universe.systemFor(found.system()));
		go(context, server, connection, universe, galaxy, found, CubeFace.POS_Y, 0, 0);
		String surface = server.computeOnServer(s -> s.overworld().getBiome(s.getPlayerList().getPlayers().get(0).blockPosition()).getRegisteredName());
		context.runOnClient(mc -> mc.player.setXRot(15));
		context.waitTicks(10);
		float outside = context.computeOnClient(mc -> Haze.depths(mc.level, mc.gameRenderer.mainCamera()));
		check(outside == 0, body.name() + "'s open ground should have no dark haze over it: depths " + outside);
		context.takeScreenshot("phase8f-hollow-crust");
		// A cavern floor near the top face's middle, open a good way up.
		int[] floor = server.computeOnServer(s -> Universe.within(system, () -> cavernFloor(body)));
		check(floor != null, body.name() + " should have a cavern under its top face");
		var plot = body.faceTransform(CubeFace.POS_Y);
		server.runOnServer(OuterCraftClientGameTest::letPlayerHover);
		OuterCraftClientGameTest.teleport(server, plot.originX() + floor[0] + 0.5, plot.originY() + floor[1], plot.originZ() + floor[2] + 0.5, 0, -10);
		settle(context, connection);
		waitToLand(context, server, 200);
		context.waitTicks(60);
		String[] below = server.computeOnServer(s -> {
			ServerLevel level = s.overworld();
			ServerPlayer player = s.getPlayerList().getPlayers().get(0);
			BlockPos feet = player.blockPosition();
			return new String[] {level.getBiome(feet).getRegisteredName(), String.valueOf(level.canSeeSky(feet)), level.getBlockState(feet.below()).getBlock().getName().getString(),
					String.valueOf(player.isInWall()), LocalAir.airAround(player).name()};
		});
		int lights = count(server, 32, Blocks.SHROOMLIGHT, Blocks.OCHRE_FROGLIGHT, Blocks.VERDANT_FROGLIGHT, Blocks.PEARLESCENT_FROGLIGHT, Blocks.CAVE_VINES, Blocks.CAVE_VINES_PLANT);
		int green = count(server, 16, Blocks.GRASS_BLOCK, Blocks.MOSS_BLOCK, Blocks.MOSS_CARPET, Blocks.SHORT_GRASS, Blocks.AZALEA, Blocks.FLOWERING_AZALEA);
		OuterCraft.LOGGER.info("{}'s caverns (crust {}): standing on {} at {} below the top ({}; open to the sky {}), {} lights within 32, {} green within 16", body.name(), surface,
				below[2], body.halfWidth() - floor[1], below[0], below[1], lights, green);
		check(below[0].equals("minecraft:lush_caves"), body.name() + "'s caverns should be lush caves, are " + below[0]);
		check(below[1].equals("false"), body.name() + "'s caverns should be under its crust");
		check(below[3].equals("false"), body.name() + "'s caverns should be open where they are said to be, but the player stands in rock");
		check(below[4].equals("BREATHABLE"), body.name() + "'s caverns, green with life, should have air: " + below[4]);
		check(lights >= 3 && green >= 20, body.name() + "'s caverns should be lit and green: " + lights + " lights, " + green + " green");
		context.runOnClient(mc -> {
			mc.player.setYRot(longestView(mc));
			mc.player.setXRot(0);
			mc.gui.hud.getChat().clearMessages(false);
		});
		context.waitTicks(10);
		float depths = context.computeOnClient(mc -> Haze.depths(mc.level, mc.gameRenderer.mainCamera()));
		check(depths == 1, body.name() + "'s caverns' far ends should fade into the dark, not into daylight: depths " + depths);
		context.takeScreenshot("phase8f-hollow-cavern");
		context.runOnClient(mc -> mc.player.setXRot(-35));
		context.waitTicks(10);
		context.takeScreenshot("phase8f-hollow-cavern-ceiling");
	}

	/**
	 * A cavern floor cell under a hollow world's top face, near its middle, with at least 12 open cells over it: x, the cell over the floor
	 * (face-local y), z. By the ground really over it: under a deep valley the caverns are closed.
	 */
	private static int @Nullable [] cavernFloor(BodySpec body) {
		FrozenCaverns caverns = FrozenCaverns.of(body, true);
		PlanetTerrain terrain = PlanetTerrain.of(body);
		int r = body.halfWidth();

		for (int ring = 0; ring < r - 24; ring += 4) {
			for (int k = -ring; k <= ring; k += 4) {
				for (int[] spot : new int[][] {{k, -ring}, {k, ring}, {-ring, k}, {ring, k}}) {
					int ground = terrain.groundOffset(CubeFace.POS_Y, spot[0], spot[1]);
					int[] runs = terrain.column(CubeFace.POS_Y, spot[0], spot[1]);

					for (int ly = caverns.lowestCell(); ground != PlanetTerrain.NO_GROUND && ly < r - FrozenCaverns.ROOF; ly++) {
						int depth = terrain.depthBelow(runs, ly, ground);
						FrozenCaverns.Cell cell = caverns.at(spot[0] + 0.5, ly + 0.5, spot[1] + 0.5, 0, 1, 0, ly, depth);

						if (cell == FrozenCaverns.Cell.ON_FLOOR && caverns.openAbove(spot[0] + 0.5, ly + 0.5, spot[1] + 0.5, 0, 1, 0, ly, depth, 12) >= 12) {
							return new int[] {spot[0], ly, spot[1]};
						}
					}
				}
			}
		}

		return null;
	}

	/** A fungal world's fungal forest: nylium and mycelium, huge fungi and giant mushrooms. */
	private static void fungal(ClientGameTestContext context, TestServerContext server, TestServerConnection connection, Universe universe, Galaxy galaxy, Found found) {
		BodySpec body = found.body();
		Universe system = server.computeOnServer(s -> universe.systemFor(found.system()));
		int[] at = server.computeOnServer(s -> Universe.within(system, () -> biomeColumn(system, body, PlanetBiome.FUNGAL_FOREST, null)));
		check(at != null, body.name() + " should have a fungal forest");
		go(context, server, connection, universe, galaxy, found, CubeFace.ALL[at[0]], at[1], at[2]);
		context.waitTicks(60);
		int ground = count(server, 20, Blocks.CRIMSON_NYLIUM, Blocks.WARPED_NYLIUM, Blocks.MYCELIUM);
		int fungi = count(server, 28, Blocks.CRIMSON_STEM, Blocks.WARPED_STEM, Blocks.MUSHROOM_STEM, Blocks.NETHER_WART_BLOCK, Blocks.WARPED_WART_BLOCK,
				Blocks.RED_MUSHROOM_BLOCK, Blocks.BROWN_MUSHROOM_BLOCK);
		int trees = count(server, 28, Blocks.OAK_LOG, Blocks.BIRCH_LOG, Blocks.SPRUCE_LOG, Blocks.JUNGLE_LOG, Blocks.DARK_OAK_LOG);
		OuterCraft.LOGGER.info("{}'s fungal forest: {} blocks of nylium and mycelium within 20, {} of huge fungi and mushrooms within 28, {} logs", body.name(), ground, fungi, trees);
		check(ground >= 40, body.name() + "'s fungal forest should be on nylium and mycelium: " + ground);
		check(fungi >= 20, body.name() + "'s fungal forest should have huge fungi: " + fungi);
		overlook(context, server, connection, 12, 30);
		context.takeScreenshot("phase8f-fungal-forest");
	}

	/**
	 * A dry column of a body's faces in a biome, nearest a face's middle, with that biome's dry land all round it too if there is
	 * such a place (or it may be a strip of beach, or a rock in the sea): its face, x and z; null if none.
	 *
	 * @param facing if not null, only where the ground faces within 60 degrees of this way (a locked world's day side)
	 */
	private static int @Nullable [] biomeColumn(Universe system, BodySpec body, PlanetBiome wanted, @Nullable Vector3d facing) {
		PlanetTerrain terrain = PlanetTerrain.of(body);
		PlanetClimate climate = PlanetClimate.of(system, body);
		int r = body.halfWidth();
		int[] first = null;

		for (CubeFace face : CubeFace.ALL) {
			for (int ring = 0; ring < r - 20; ring += 4) {
				for (int k = -ring; k <= ring; k += 4) {
					for (int[] spot : new int[][] {{k, -ring}, {k, ring}, {-ring, k}, {ring, k}}) {
						int ground = terrain.groundOffset(face, spot[0], spot[1]);

						if (ground <= PlanetTerrain.SEA_LEVEL_OFFSET) {
							continue;
						}

						if (facing != null && terrain.surfacePoint(face, spot[0], spot[1], ground, new Vector3d()).normalize().dot(facing) < 0.5) {
							continue;
						}

						if (climate.surfaceBiome(face, spot[0], spot[1], ground) == wanted) {
							int[] here = {face.ordinal(), spot[0], spot[1]};
							first = first == null ? here : first;

							if (allRound(terrain, climate, face, spot[0], spot[1], wanted)) {
								return here;
							}
						}
					}
				}
			}
		}

		return first;
	}

	/** Whether the land 6 and 12 blocks from a column, every way, is of a biome and well over the sea. */
	private static boolean allRound(PlanetTerrain terrain, PlanetClimate climate, CubeFace face, int x, int z, PlanetBiome wanted) {
		for (int dx = -12; dx <= 12; dx += 6) {
			for (int dz = -12; dz <= 12; dz += 6) {
				int ground = terrain.groundOffset(face, x + dx, z + dz);

				if (ground <= PlanetTerrain.SEA_LEVEL_OFFSET + 1 || climate.surfaceBiome(face, x + dx, z + dz, ground) != wanted) {
					return false;
				}
			}
		}

		return true;
	}

	/** A red dwarf's world, its plants dark, or a hot star's, its plants blue-green: the grass at one's feet tinted so. */
	private static void plants(ClientGameTestContext context, TestServerContext server, TestServerConnection connection, Universe universe, Galaxy galaxy, Found found,
			String which) {
		BodySpec body = found.body();
		Universe system = server.computeOnServer(s -> universe.systemFor(found.system()));
		int[] at = server.computeOnServer(s -> Universe.within(system, () -> {
			for (PlanetBiome biome : List.of(PlanetBiome.PLAINS, PlanetBiome.FOREST, PlanetBiome.MEADOW, PlanetBiome.SAVANNA, PlanetBiome.TAIGA, PlanetBiome.JUNGLE,
					PlanetBiome.SUNFLOWER_PLAINS, PlanetBiome.BIRCH_FOREST, PlanetBiome.SPARSE_JUNGLE, PlanetBiome.FLOWER_FOREST)) {
				// A locked world's grass on its day side, to be seen.
				int[] column = biomeColumn(system, body, biome, system.traits(body).has(Feature.LOCKED) ? PlanetClimate.sunward(body) : null);

				if (column != null) {
					return column;
				}
			}

			return null;
		}));
		check(at != null, body.name() + " should have grassland or woods");
		go(context, server, connection, universe, galaxy, found, CubeFace.ALL[at[0]], at[1], at[2]);
		boolean wrapped = BiomeColors.GRASS_COLOR_RESOLVER instanceof PlanetTints.Tinting;
		int tint = context.computeOnClient(mc -> mc.level.getBlockTint(mc.player.blockPosition().below(), BiomeColors.GRASS_COLOR_RESOLVER));
		int red = (tint >> 16) & 0xFF, green = (tint >> 8) & 0xFF, blue = tint & 0xFF;
		double luma = (0.299 * red + 0.587 * green + 0.114 * blue) / 255;
		OuterCraft.LOGGER.info("{}'s world {} ({} K): grass tinted #{} (luma {}), the game's colors wrapped {}", galaxy.name(found.system()), body.name(),
				Math.round(galaxy.systems().get(found.system()).temperature()), String.format("%06X", tint & 0xFFFFFF), String.format("%.2f", luma), wrapped);
		check(wrapped, "the game's grass colors should be OuterCraft's, by the world");

		// Birch leaves: the game gives them a color of their own, not their biome's, tinted by the world all the same.
		int birch = context.computeOnClient(mc -> {
			BlockState leaves = Blocks.BIRCH_LEAVES.defaultBlockState();
			return mc.getBlockColors().getTintSource(leaves, 0).colorInWorld(leaves, mc.level, mc.player.blockPosition());
		});
		double birchLuma = (0.299 * ((birch >> 16) & 0xFF) + 0.587 * ((birch >> 8) & 0xFF) + 0.114 * (birch & 0xFF)) / 255;
		OuterCraft.LOGGER.info("{}'s birch leaves tinted #{} (luma {})", body.name(), String.format("%06X", birch & 0xFFFFFF), String.format("%.2f", birchLuma));
		check((birch & 0xFFFFFF) != BIRCH, body.name() + "'s birch leaves should be tinted by the world: #" + String.format("%06X", birch & 0xFFFFFF));

		if (which.equals("red")) {
			check(luma < 0.4, body.name() + "'s plants round a red dwarf should be dark: #" + String.format("%06X", tint & 0xFFFFFF));
			check(birchLuma < 0.45, body.name() + "'s birch leaves round a red dwarf should be dark: #" + String.format("%06X", birch & 0xFFFFFF));
		} else {
			check(blue > red + 20, body.name() + "'s plants round a hot star should be blue-green: #" + String.format("%06X", tint & 0xFFFFFF));
		}

		context.runOnClient(mc -> mc.player.setXRot(12));
		context.waitTicks(20);
		context.takeScreenshot("phase8e-" + which + "-star-plants");
	}

	/** The game's own color for birch leaves. */
	private static final int BIRCH = 0x80A755;

	/** Up over where the player stands, hovering there, looking down on what stands round them. */
	private static void overlook(ClientGameTestContext context, TestServerContext server, TestServerConnection connection, int up, float pitch) {
		double[] at = server.computeOnServer(s -> {
			ServerPlayer player = s.getPlayerList().getPlayers().get(0);
			return new double[] {player.getX(), player.getY(), player.getZ()};
		});
		server.runOnServer(OuterCraftClientGameTest::letPlayerHover);
		OuterCraftClientGameTest.teleport(server, at[0], at[1] + up, at[2], 135, pitch);
		settle(context, connection);
		context.waitTicks(40);
		context.runOnClient(mc -> mc.gui.hud.getChat().clearMessages(false));
		context.waitTicks(2);
	}

	/** Which way (of twelve) one sees farthest from where the player stands, level: its yaw. */
	private static float longestView(Minecraft mc) {
		Vec3 eyes = mc.player.getEyePosition();
		float best = 0;
		double farthest = -1;

		for (int yaw = 0; yaw < 360; yaw += 30) {
			Vec3 end = eyes.add(Vec3.directionFromRotation(0, yaw).scale(64));
			double far = mc.level.clip(new ClipContext(eyes, end, ClipContext.Block.VISUAL, ClipContext.Fluid.NONE, mc.player)).getLocation().distanceTo(eyes);

			if (far > farthest) {
				farthest = far;
				best = yaw;
			}
		}

		return best;
	}

	/** How many blocks of the given kinds are within a cube this far round the player. */
	private static int count(TestServerContext server, int reach, Block... kinds) {
		List<Block> wanted = new ArrayList<>(List.of(kinds));
		return server.computeOnServer(s -> {
			ServerLevel level = s.overworld();
			BlockPos at = s.getPlayerList().getPlayers().get(0).blockPosition();
			int n = 0;

			for (BlockPos pos : BlockPos.betweenClosed(at.offset(-reach, -reach, -reach), at.offset(reach, reach, reach))) {
				if (level.isLoaded(pos) && wanted.contains(level.getBlockState(pos).getBlock())) {
					n++;
				}
			}

			return n;
		});
	}
}
