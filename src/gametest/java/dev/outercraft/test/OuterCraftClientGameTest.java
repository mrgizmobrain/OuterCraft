package dev.outercraft.test;

import org.joml.Vector3i;

import net.fabricmc.fabric.api.client.gametest.v1.FabricClientGameTest;
import net.fabricmc.fabric.api.client.gametest.v1.context.ClientGameTestContext;
import net.fabricmc.fabric.api.client.gametest.v1.context.TestServerConnection;
import net.fabricmc.fabric.api.client.gametest.v1.context.TestServerContext;
import net.fabricmc.fabric.api.client.gametest.v1.context.TestSingleplayerContext;
import net.fabricmc.loader.api.FabricLoader;

import net.minecraft.client.gui.screens.worldselection.WorldCreationUiState;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Holder;
import net.minecraft.core.registries.Registries;
import net.minecraft.resources.ResourceKey;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.level.biome.Biome;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.level.levelgen.presets.WorldPreset;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.HitResult;

import dev.outercraft.OuterCraft;
import dev.outercraft.math.CubeFace;
import dev.outercraft.math.FaceTransform;
import dev.outercraft.physics.GravityField;
import dev.outercraft.physics.SpacePhysics;
import dev.outercraft.universe.BodySpec;
import dev.outercraft.universe.Eclipses;
import dev.outercraft.universe.Frame;
import dev.outercraft.universe.PlotLayout;
import dev.outercraft.universe.Universe;
import dev.outercraft.worldgen.PlanetTerrain;
import dev.outercraft.worldgen.UniverseChunkGenerator;

/**
 * Tests that drive a real Minecraft client. Run with {@code gradlew runClientGameTest}; screenshots
 * are written to {@code build/run/clientGameTest/screenshots}.
 *
 * <p>These are how each phase's "you can see it working" claim gets checked without a human at the
 * keyboard: script the situation, check the real generated blocks, take screenshots, look at them.
 */
public class OuterCraftClientGameTest implements FabricClientGameTest {
	/**
	 * The test's sections, each of which can be run on its own:
	 * {@code gradlew runClientGameTest -Ptests=survival,fixes}. With no {@code -Ptests}, all of them.
	 * Starting the game and making the world (about a minute) happens either way.
	 */
	private static final String[] SECTIONS = {"faces", "edges", "climb", "terrain", "space", "speed", "system", "belt", "pack", "day", "eclipses", "fixes", "survival", "planets", "performance", "moon", "impacts", "clouds", "types", "frozen", "giants", "moons", "terraform", "structures", "rooms", "aliens", "core", "far", "seaedges", "stations", "reach", "server", "caverns", "hot", "oceans", "sizes", "memory", "bigworld", "mods", "orbit", "lod", "galaxy", "systems", "interstellar", "nether", "galaxies", "ground", "worlds"};

	/** Sections too slow for every run: only when asked for by name. */
	private static final java.util.Set<String> ONLY_WHEN_ASKED = java.util.Set.of("bigworld");

	private static final java.util.Set<String> CHOSEN = java.util.Arrays.stream(System.getProperty("outercraft.tests", "").split(","))
			.map(String::trim).filter(s -> !s.isEmpty()).collect(java.util.stream.Collectors.toSet());

	/** Sections started so far, so how long each takes can be told from the log. */
	private static final java.util.Set<String> STARTED = new java.util.HashSet<>();

	private static boolean wanted(String section) {
		boolean wanted = CHOSEN.isEmpty() ? !ONLY_WHEN_ASKED.contains(section) : CHOSEN.contains(section);

		if (wanted && STARTED.add(section)) {
			OuterCraft.LOGGER.info("Test section {} starting", section);
		}

		return wanted;
	}

	@Override
	public void runTest(ClientGameTestContext context) {
		check(FabricLoader.getInstance().isModLoaded("outercraft"), "OuterCraft is not loaded in the test client");
		check(java.util.Arrays.asList(SECTIONS).containsAll(CHOSEN), "unknown test section in " + CHOSEN + "; known: " + String.join(", ", SECTIONS));
		OuterCraft.LOGGER.info("Running test sections: {}", CHOSEN.isEmpty() ? "all" : CHOSEN);

		try (TestSingleplayerContext world = context.worldBuilder().adjustSettings(OuterCraftClientGameTest::useUniverseWorldType).create()) {
			TestServerContext server = world.getServer();
			TestServerConnection connection = world.getConnection();

			// The world clock no longer sets the time of day in the universe (the star does), but sleeping
			// only skips the night with it running; it is switched on just for that check.
			command(server, "gamerule advance_time false");
			command(server, "execute as @p at @s run oc time until noon");
			connection.waitForChunksRender();
			server.runOnServer(OuterCraftClientGameTest::checkUniverse);
			// No natural meteors landing in the middle of other checks; the impacts section brings them on itself.
			server.runOnServer(s -> dev.outercraft.environment.Impacts.rateForTests = 0);
			checkBodies(context, server, true);
			server.runOnServer(OuterCraftClientGameTest::letPlayerHover);
			Universe universe = server.computeOnServer(s -> dev.outercraft.universe.UniverseDimension.universe(s.overworld()));
			OuterCraft.LOGGER.info("World size {}x: Cradle {} blocks across", universe.scale(), 2 * universe.home().halfWidth());
			check(universe.scale() == dev.outercraft.universe.WorldScale.DEFAULT, "a new world should be " + dev.outercraft.universe.WorldScale.DEFAULT + "x unless customized, is " + universe.scale());

			if (wanted("faces")) {
				context.takeScreenshot("phase1-spawn");

				// Stand in the middle of each of the home planet's six faces, at its noon, so screenshots are
				// comparable from run to run.
				for (CubeFace face : CubeFace.values()) {
					command(server, "execute as @p run oc tp cradle " + face.friendlyName());
					command(server, "execute as @p at @s run oc time until noon");
					settle(context, connection);
					context.takeScreenshot("phase1-cradle-" + face.friendlyName());
				}
			}

			if (wanted("edges")) {
				flattenHomeEdge(server, universe.home());
				checkSharedCells(context, server, universe.home());
				checkNeighboringFaceChunksArrive(context, server, connection, universe.home());
				checkBuildingAcrossAnEdge(context, server, connection, universe.home());
				checkStepsOnAnEdge(context, server, connection, universe.home());
				command(server, "execute as @p run oc tp cradle top");
				checkWalkingOverAnEdge(context, server, connection, universe.home());
				checkBoatingOverAnEdge(context, server, connection, universe.home());
				checkDiggingDownIntoAnEdge(context, server, connection, universe.home());
				checkFlyingOverAnEdge(context, server, connection, universe.home());
				checkStickyFrames(context, server, connection, universe.home());
				checkDaylightOverAnEdge(context, server, connection, universe.home());
			}

			if (wanted("climb")) {
				flattenHomeEdge(server, universe.home());
				checkClimbingOverAnEdge(context, server, connection, universe.home());
				checkJumpingOnAHeavyPlanet(context, server, connection, universe);
			}

			if (wanted("terrain")) {
				checkGroundOverEdges(context, server, connection, universe.home());
				checkLandforms(context, server, connection, universe.home());
			}

			if (wanted("orbit")) {
				checkGroundFromOrbit(context, server, universe.home(), "phase6m-ground-from-orbit");
				command(server, "execute as @p run oc tp cradle top");
				settle(context, connection);
			}

			if (wanted("space")) {
				checkSpaceFlight(context, server);
				server.runOnServer(OuterCraftClientGameTest::letPlayerHover);
				checkBodiesAreVisibleFromSpace(context, server, connection);
			}

			if (wanted("speed")) {
				checkNoTopSpeedInSpace(context, server, connection, universe);
			}

			if (wanted("system")) {
				checkTheSolarSystem(context, server, connection);
			}

			if (wanted("belt")) {
				checkAsteroidCluster(context, server, connection, universe);
			}

			if (wanted("pack")) {
				checkRocketPack(context, server, connection, universe);
				checkClingingToRock(context, server, connection, universe);
				checkPackLift(context, server, connection);
			}

			if (wanted("day")) {
				checkDayAndNight(context, server, connection);
				checkApi(context, server, connection);
			}

			if (wanted("eclipses")) {
				checkEclipses(context, server, connection);
			}

			if (wanted("fixes")) {
				checkQuickFixes(context, server, connection);
			}

			if (wanted("survival")) {
				checkSurvivingSpace(context, server, connection);
				checkRecipeBookPicksTheLevel(server);
				checkRecipeBookRefuels(server);
			}

			if (wanted("planets")) {
				checkLivingPlanets(context, server, connection);
			}

			if (wanted("performance")) {
				measurePerformance(context, server, connection);
			}

			if (wanted("memory")) {
				checkMemoryAfterTravelling(context, server, connection, universe);
			}

			if (wanted("moon")) {
				// Look straight down on a whole face of the small moon: it should be a square island.
				// (Kept low so the ground is inside the fog-free part of the default render distance.)
				BodySpec moon = universe.byName("pebble").orElseThrow();
				FaceTransform moonEast = moon.faceTransform(CubeFace.POS_X);
				teleport(server, moonEast.originX() + 25.5, PlotLayout.SURFACE_Y + 40, moonEast.originZ() + 0.5, 0, 90);
				settle(context, connection);
				context.takeScreenshot("phase1-pebble-east-from-above");

				// Look at the moon's top face from the side, below ground level: the blocks this face owns
				// should form an upside-down pyramid pointing at the planet's center.
				FaceTransform moonTop = moon.faceTransform(CubeFace.POS_Y);
				teleport(server, moonTop.originX() + moon.halfWidth() + 60, PlotLayout.SURFACE_Y - 20, moonTop.originZ() + 0.5, 90, 0);
				settle(context, connection);
				context.takeScreenshot("phase1-pebble-top-from-the-side");

				checkCraters(context, server, connection, moon);
			}

			if (wanted("impacts")) {
				checkImpacts(context, server, connection, universe);
			}

			if (wanted("clouds")) {
				checkClouds(context, server, connection, universe);
			}

			if (wanted("types")) {
				checkPlanetTypes(context, server, connection, universe);
			}

			if (wanted("frozen")) {
				checkFrozenDepths(context, server, connection, universe);
				checkBlizzardAndCold(context, server, connection, universe);
			}

			if (wanted("giants")) {
				checkGasGiantRewards(context, server, connection, universe);
			}

			if (wanted("moons")) {
				checkIcyMoon(context, server, connection, universe);
				checkVolcanicMoon(context, server, connection, universe);
			}

			if (wanted("terraform")) {
				checkTerraforming(context, server, connection, universe);
			}

			if (wanted("structures")) {
				checkStructures(context, server, connection, universe);
				checkDungeons(context, server, connection, universe);
			}

			if (wanted("rooms")) {
				checkSealedRooms(context, server, connection, universe);
			}

			if (wanted("aliens")) {
				checkAlienStructures(context, server, connection, universe);
			}

			if (wanted("core")) {
				checkHollowCore(context, server, connection, universe);
			}

			if (wanted("far")) {
				checkFarGroundDetail(context, server, connection);
				checkFarBuilds(context, server, connection, universe);
			}

			if (wanted("lod")) {
				checkLodBorder(context, server, connection);
			}

			if (wanted("seaedges")) {
				checkSeaAtEdges(context, server, connection);
			}

			if (wanted("stations")) {
				checkStations(context, server, connection, universe);
			}

			if (wanted("reach")) {
				checkReachAcrossEdge(context, server, connection, universe);
			}

			if (wanted("mods")) {
				OtherModsChecks.run(context, server, connection, universe);
			}

			if (wanted("galaxy")) {
				checkGalaxySky(context, server, connection, universe);
			}

			if (wanted("systems")) {
				checkOtherSystems(context, server, connection, universe);
			}

			if (wanted("interstellar")) {
				checkInterstellar(context, server, connection, universe);
			}

			if (wanted("nether")) {
				checkNetherStructures(server);
				checkNetherLayers(context, server);
			}

			if (wanted("galaxies")) {
				GalaxiesChecks.run(context, server, connection, universe);
			}
		}

		// A second world, with a hothouse and an ocean world.
		if (wanted("hot") || wanted("oceans") || wanted("moons") || wanted("terraform") || wanted("structures")) {
			checkHothouse(context);
		}

		if (wanted("sizes") || wanted("caverns")) {
			checkWorldSizes(context);
		}

		if (wanted("bigworld")) {
			checkBiggestWorld(context);
		}

		// Phase 8b: a world by the rules of Phase 8, its Cradle's ground in 3D.
		if (wanted("ground")) {
			GroundChecks.run(context);
		}

		// Phase 8e to 8g: worlds made by the generator, visited.
		if (wanted("worlds")) {
			WorldsChecks.run(context);
		}

		if (wanted("galaxies")) {
			GalaxiesChecks.checkReopened(context);
		}

		if (wanted("server")) {
			checkOnDedicatedServer(context);
		}
	}

	/**
	 * 6c.3 milestone 3: Pebble's biggest crater, as built. Its rim stands above its floor, the floor
	 * is impact melt (or ice), and under its middle lies a meteorite, an unsmelted core in a smelted
	 * rind. A trench cut through the meteorite shows it in section. Screenshots of the crater from its
	 * rim and of the meteorite.
	 */
	private static void checkCraters(ClientGameTestContext context, TestServerContext server, TestServerConnection connection, BodySpec moon) {
		dev.outercraft.worldgen.CraterField.Crater crater = PlanetTerrain.of(moon).craters().biggest();
		int r = moon.halfWidth();
		CubeFace face = CubeFace.owner(crater.x(), crater.y(), crater.z());
		org.joml.Vector3d local = face.bodyToLocal().apply(new org.joml.Vector3d(crater.x(), crater.y(), crater.z()), new org.joml.Vector3d());
		int cx = (int) Math.floor(local.x), cz = (int) Math.floor(local.z);
		OuterCraft.LOGGER.info("Pebble's biggest crater: {} blocks across, {} deep, on its {} face at {}, {}, a meteorite {} across under its middle", Math.round(2 * crater.radius()),
				Math.round(crater.depth()), face.friendlyName(), cx, cz, Math.round(2 * crater.meteorite()));

		command(server, "gamemode creative @p");
		command(server, "execute as @p run oc tp pebble " + face.friendlyName() + " " + cx + " " + cz);
		settle(context, connection);
		command(server, "execute as @p at @s run oc time until noon");

		// The rim against the floor, and what the floor is made of, in the face's own columns.
		PlanetTerrain terrain = PlanetTerrain.of(moon);
		String[] shape = server.computeOnServer(s -> {
			ServerLevel level = s.overworld();
			int rim = Integer.MIN_VALUE, floor = Integer.MAX_VALUE, floorColumns = 0, melt = 0;
			java.util.Map<String, Integer> tops = new java.util.TreeMap<>();

			for (int i = 0; i < 48; i++) {
				double angle = i * Math.PI / 24;

				for (double out : new double[] {0.15, 0.3, 1.0}) {
					int x = (int) Math.floor(local.x + out * crater.radius() * Math.cos(angle)), z = (int) Math.floor(local.z + out * crater.radius() * Math.sin(angle));

					if (Math.max(Math.abs(x), Math.abs(z)) >= r) {
						continue;
					}

					int g = terrain.groundOffset(face, x, z);

					if (out > 0.5) {
						rim = Math.max(rim, g);
						continue;
					}

					floor = Math.min(floor, g);
					// Only columns that are this crater's floor (younger craters pock it), by the same math the generator uses.
					org.joml.Vector3d point = terrain.surfacePoint(face, x, z, g, new org.joml.Vector3d());
					dev.outercraft.worldgen.CraterField.Spot spot = terrain.craters().spotAt(point.x, point.y, point.z);

					if (spot.crater() == null || spot.crater().order() != crater.order() || spot.zone() != dev.outercraft.worldgen.CraterField.Zone.FLOOR) {
						continue;
					}

					// Near an edge a deep floor can lie below the cells a column holds; the neighboring face
					// builds that ground from its own columns.
					if (r + g - 1 < PlanetTerrain.lowestHeld(x, z)) {
						continue;
					}

					// The top cell, in whichever face's map holds it.
					Vector3i cell = face.localToBody().applyCell(x, r + g - 1, z, new Vector3i());
					Vector3i plot = moon.faceTransform(CubeFace.ownerOfCell(cell.x, cell.y, cell.z)).bodyCellToPlot(cell.x, cell.y, cell.z, new Vector3i());
					BlockState top = level.getBlockState(new BlockPos(plot.x, plot.y, plot.z));
					String name = net.minecraft.core.registries.BuiltInRegistries.BLOCK.getKey(top.getBlock()).getPath();
					tops.merge(name, 1, Integer::sum);
					floorColumns++;
					melt += top.is(Blocks.BLACKSTONE) || top.is(Blocks.SMOOTH_BASALT) || top.is(Blocks.PACKED_ICE) || name.endsWith("_ore") ? 1 : 0;
				}
			}

			return new String[] {String.valueOf(rim), String.valueOf(floor), String.valueOf(melt), String.valueOf(floorColumns), tops.toString()};
		});
		OuterCraft.LOGGER.info("The crater's rim up to {}, its floor down to {}; floor tops {} ({} of {} melt, ice or ore)", shape[0], shape[1], shape[4], shape[2], shape[3]);
		check(Integer.parseInt(shape[0]) >= Integer.parseInt(shape[1]) + crater.depth() / 2, "the rim should stand well above the floor");
		check(Integer.parseInt(shape[3]) >= 10 && Integer.parseInt(shape[2]) * 4 >= Integer.parseInt(shape[3]) * 3, "the floor should be impact melt, ice or ore: " + shape[4]);

		// The meteorite, as built, block by block.
		org.joml.Vector3d m = crater.meteoriteCenter(r, new org.joml.Vector3d());
		FaceTransform owner = moon.faceTransform(CubeFace.owner(m.x, m.y, m.z));
		org.joml.Vector3d middle = owner.bodyToPlot(m, new org.joml.Vector3d());
		String found = server.computeOnServer(s -> {
			ServerLevel level = s.overworld();
			java.util.Map<String, Integer> blocks = new java.util.TreeMap<>();
			int reach = (int) Math.ceil(crater.meteorite() * 1.2);

			for (int dx = -reach; dx <= reach; dx++) {
				for (int dy = -reach; dy <= reach; dy++) {
					for (int dz = -reach; dz <= reach; dz++) {
						BlockState state = level.getBlockState(BlockPos.containing(middle.x + dx, middle.y + dy, middle.z + dz));
						String name = net.minecraft.core.registries.BuiltInRegistries.BLOCK.getKey(state.getBlock()).getPath();

						if (name.startsWith("raw_") || name.equals("iron_block") || name.equals("copper_block") || name.equals("gold_block") || name.equals("magma_block")
								|| name.equals("obsidian") || name.equals("diamond_block")) {
							blocks.merge(name, 1, Integer::sum);
						}
					}
				}
			}

			return blocks.toString();
		});
		OuterCraft.LOGGER.info("The meteorite under the crater's middle: {}", found);
		check(found.contains("raw_iron_block"), "the meteorite should have an unsmelted core of raw iron: " + found);
		check(found.contains("iron_block=") || found.contains("magma_block") || found.contains("obsidian"), "the meteorite should have a smelted rind: " + found);

		// From the rim, across the crater.
		server.runOnServer(OuterCraftClientGameTest::letPlayerHover);
		org.joml.Vector3d from = face.localToBody().apply(new org.joml.Vector3d(local.x + 1.15 * crater.radius(), r + crater.rim() + 6, local.z + 0.3 * crater.radius()), new org.joml.Vector3d());
		org.joml.Vector3d at = face.localToBody().apply(new org.joml.Vector3d(local.x - 0.3 * crater.radius(), r - crater.depth(), local.z), new org.joml.Vector3d());
		viewFrom(server, moon, from, at);
		settle(context, connection);
		context.waitTicks(40);
		context.runOnClient(mc -> mc.gui.hud.getChat().clearMessages(false));
		context.takeScreenshot("phase6c3-pebbles-biggest-crater");

		// Cut a trench through the meteorite toward the middle of its face, open to the sky, and look at the cut.
		int toward = middle.x > owner.originX() ? -1 : 1, reach = (int) Math.ceil(crater.meteorite()) + 1;
		int surface = owner.originY() + r + terrain.heightAt(crater.x(), crater.y(), crater.z()) + 2;
		server.runOnServer(s -> {
			ServerLevel level = s.overworld();
			int x0 = (int) Math.floor(middle.x), y0 = (int) Math.floor(middle.y), z0 = (int) Math.floor(middle.z);

			for (int dx = 0; dx <= reach + 6; dx++) {
				for (int y = y0 - reach; y <= surface + 4; y++) {
					for (int dz = -reach - 1; dz <= reach + 1; dz++) {
						level.setBlock(new BlockPos(x0 + toward * dx, y, z0 + dz), Blocks.AIR.defaultBlockState(), Block.UPDATE_CLIENTS | Block.UPDATE_KNOWN_SHAPE);
					}
				}
			}
		});
		// Hovering, eyes level with its middle.
		teleport(server, Math.floor(middle.x) + 0.5 + toward * (reach + 5), Math.floor(middle.y) - 1.1, Math.floor(middle.z) + 0.5, toward > 0 ? 90 : -90, 0);
		settle(context, connection);
		context.waitTicks(20);
		context.runOnClient(mc -> mc.gui.hud.getChat().clearMessages(false));
		context.takeScreenshot("phase6c3-a-meteorite-in-section");
	}

	/**
	 * 6c.3 milestone 4: meteors coming down during play. One called down onto Pebble falls for a few
	 * seconds, strikes, and leaves a crater lined with melt with a meteorite in its middle; one onto
	 * Cradle comes down as a fireball. Sites keep away from campfires, beds, lightning rods, lived-in
	 * chunks and players (only from players with the game rule sparing bases off). With impacts made
	 * very common, none come down while their game rule is off, and some do once it is on. Shooting
	 * stars cross Cradle's night sky, and never airless Pebble's. Screenshots of a meteor and a fireball
	 * falling, a fresh crater and shooting stars.
	 */
	private static void checkImpacts(ClientGameTestContext context, TestServerContext server, TestServerConnection connection, Universe universe) {
		BodySpec pebble = universe.byName("pebble").orElseThrow(), cradle = universe.home();
		command(server, "gamemode creative @p");
		server.runOnServer(s -> dev.outercraft.environment.Impacts.rateForTests = 0);

		// A meteor onto Pebble's top face, watched from 40 blocks off.
		FaceTransform moonTop = pebble.faceTransform(CubeFace.POS_Y);
		int[] site = {moonTop.originX() + 30, 0, moonTop.originZ() - 20};
		watchImpact(context, server, connection, "pebble", site, moonTop, "phase6c3-a-meteor-falling-on-pebble", "phase6c3-a-fresh-crater-on-pebble", true);

		// A fireball onto Cradle, near the middle of its top face (land, where players first appear).
		FaceTransform homeTop = cradle.faceTransform(CubeFace.POS_Y);
		int[] fireball = {homeTop.originX() + 12, 0, homeTop.originZ() + 6};
		watchImpact(context, server, connection, "cradle", fireball, homeTop, "phase6c3-a-fireball-falling-on-cradle", null, false);

		// Bases are spared: on Pebble (all dry ground), with the player 80 blocks off.
		int bx = moonTop.originX() - 40, bz = moonTop.originZ() + 30;
		command(server, "execute as @p run oc tp pebble top " + (bx - moonTop.originX() + 80) + " " + (bz - moonTop.originZ()));
		settle(context, connection);
		int[] ground = server.computeOnServer(s -> {
			int[] heights = new int[5];

			for (int i = 0; i < 5; i++) {
				BlockPos g = dev.outercraft.environment.Impacts.ground(s.overworld(), bx + 10 * i, bz);
				heights[i] = g == null ? Integer.MIN_VALUE : g.getY();
			}

			return heights;
		});
		check(java.util.Arrays.stream(ground).allMatch(h -> h != Integer.MIN_VALUE), "there should be ground along the base test's line: " + java.util.Arrays.toString(ground));
		BlockPos base = new BlockPos(bx, ground[0] + 1, bz);
		java.util.function.IntPredicate allowedAt = i -> server.computeOnServer(s -> dev.outercraft.environment.Impacts.siteAllowed(s.overworld(), new BlockPos(bx + 10 * i, ground[i], bz)));

		check(allowedAt.test(1) && allowedAt.test(4), "with nothing there, sites 10 and 40 blocks along should be allowed");
		command(server, "setblock " + base.getX() + " " + base.getY() + " " + base.getZ() + " minecraft:campfire");
		boolean nearCampfire = allowedAt.test(1), clearOfCampfire = allowedAt.test(4);
		command(server, "gamerule outercraft:impacts_spare_bases false");
		boolean anywhere = allowedAt.test(1);
		command(server, "gamerule outercraft:impacts_spare_bases true");
		command(server, "setblock " + base.getX() + " " + base.getY() + " " + base.getZ() + " minecraft:air");
		command(server, "setblock " + base.getX() + " " + base.getY() + " " + base.getZ() + " minecraft:red_bed[part=head,facing=north]");
		boolean nearBed = allowedAt.test(3);
		command(server, "setblock " + base.getX() + " " + base.getY() + " " + base.getZ() + " minecraft:air");
		command(server, "setblock " + base.getX() + " " + base.getY() + " " + base.getZ() + " minecraft:lightning_rod");
		boolean nearRod = allowedAt.test(2);
		command(server, "setblock " + base.getX() + " " + base.getY() + " " + base.getZ() + " minecraft:air");
		server.runOnServer(s -> s.overworld().getChunkAt(new BlockPos(bx + 20, 0, bz)).setInhabitedTime(dev.outercraft.environment.ImpactSites.LIVED_IN));
		boolean livedIn = allowedAt.test(2);
		server.runOnServer(s -> s.overworld().getChunkAt(new BlockPos(bx + 20, 0, bz)).setInhabitedTime(0));
		boolean nextToPlayer = server.computeOnServer(s -> {
			ServerPlayer player = s.getPlayerList().getPlayers().get(0);
			BlockPos g = dev.outercraft.environment.Impacts.ground(s.overworld(), player.getBlockX() + 10, player.getBlockZ());
			s.overworld().getGameRules().set(dev.outercraft.environment.Impacts.SPARE_BASES, false, s);
			boolean allowed = g != null && dev.outercraft.environment.Impacts.siteAllowed(s.overworld(), g);
			s.overworld().getGameRules().set(dev.outercraft.environment.Impacts.SPARE_BASES, true, s);
			return allowed;
		});
		OuterCraft.LOGGER.info("Impact sites: 10 from a campfire {}, 40 from it {}, 10 from it with bases not spared {}; 30 from a bed {}; 20 from a lightning rod {}; in a lived-in chunk {}; 10 from a player (bases not spared) {}",
				nearCampfire, clearOfCampfire, anywhere, nearBed, nearRod, livedIn, nextToPlayer);
		check(!nearCampfire && clearOfCampfire, "a site should keep 32 blocks from a campfire");
		check(anywhere, "with bases not spared, a site near a campfire should be allowed");
		check(!nearBed, "a site should keep 48 blocks from a bed");
		check(!nearRod, "a site should keep 32 blocks from a lightning rod");
		check(!livedIn, "a site should not be in a chunk players have spent an hour in");
		check(!nextToPlayer, "a site should never be right by a player");

		// The game rule: with impacts made very common, none while it is off, some once it is on.
		command(server, "execute as @p run oc tp pebble top");
		settle(context, connection);
		server.runOnServer(OuterCraftClientGameTest::letPlayerHover);
		command(server, "gamerule outercraft:asteroid_impacts false");
		server.runOnServer(s -> dev.outercraft.environment.Impacts.rateForTests = 1e6);
		context.waitTicks(40);
		int whileOff = server.computeOnServer(s -> dev.outercraft.environment.Impacts.falling());
		command(server, "gamerule outercraft:asteroid_impacts true");
		int whileOn = 0;

		for (int i = 0; i < 40 && whileOn == 0; i++) {
			context.waitTick();
			whileOn = server.computeOnServer(s -> dev.outercraft.environment.Impacts.falling());
		}

		server.runOnServer(s -> dev.outercraft.environment.Impacts.rateForTests = 0);
		OuterCraft.LOGGER.info("With impacts made very common: {} falling while the game rule was off, {} once it was on", whileOff, whileOn);
		check(whileOff == 0, "no meteor should come down while the game rule is off");
		check(whileOn > 0, "meteors should come down once the game rule is on");
		waitForImpacts(context, server);
		server.runOnServer(s -> dev.outercraft.environment.Impacts.rateForTests = 0);

		// Shooting stars: none over airless Pebble, some over Cradle at night.
		context.runOnClient(mc -> dev.outercraft.client.render.ShootingStars.launchForTests = 3);
		context.waitTicks(5);
		int onPebble = context.computeOnClient(mc -> dev.outercraft.client.render.ShootingStars.showing());
		context.runOnClient(mc -> dev.outercraft.client.render.ShootingStars.launchForTests = 0);
		command(server, "execute as @p run oc tp cradle top");
		settle(context, connection);
		server.runOnServer(OuterCraftClientGameTest::letPlayerHover);
		command(server, "execute as @p at @s run tp @s ~ ~30 ~");
		command(server, "execute as @p at @s run oc time until midnight");
		context.waitTicks(20);
		context.runOnClient(mc -> {
			mc.player.setXRot(-60);
			mc.gui.hud.getChat().clearMessages(false);
			dev.outercraft.client.render.ShootingStars.launchForTests = 6;
		});
		context.waitTicks(8);
		int onCradle = context.computeOnClient(mc -> dev.outercraft.client.render.ShootingStars.showing());
		context.takeScreenshot("phase6c3-shooting-stars-over-cradle");
		OuterCraft.LOGGER.info("Shooting stars set off: {} over Pebble, {} over Cradle", onPebble, onCradle);
		check(onPebble == 0, "there should be no shooting stars where there is no air");
		check(onCradle > 0, "shooting stars should cross Cradle's night sky");
	}

	/**
	 * Calls a meteor down onto the ground of a column (x, _, z) of a body's face, watched from 40
	 * blocks off; screenshots it mid-fall and (if named) the crater after; checks it struck there, dug
	 * a crater and, if asked, left a meteorite.
	 */
	private static void watchImpact(ClientGameTestContext context, TestServerContext server, TestServerConnection connection, String body, int[] site, FaceTransform map,
			String fallingShot, @org.jspecify.annotations.Nullable String craterShot, boolean checkMeteorite) {
		command(server, "execute as @p run oc tp " + body + " top " + (site[0] - map.originX() - 40) + " " + (site[2] - map.originZ()));
		settle(context, connection);
		server.runOnServer(OuterCraftClientGameTest::letPlayerHover);
		command(server, "execute as @p at @s run oc time until noon");
		Integer before = server.computeOnServer(s -> {
			BlockPos g = dev.outercraft.environment.Impacts.ground(s.overworld(), site[0], site[2]);
			return g == null ? null : g.getY();
		});
		check(before != null, "there should be dry ground to call a meteor down on at " + site[0] + ", " + site[2]);
		teleport(server, site[0] - 39.5, before + 20, site[2] + 0.5, -90, 20);
		settle(context, connection);
		command(server, "execute as @p at @s run oc impact at " + site[0] + " " + site[2]);
		check(server.computeOnServer(s -> dev.outercraft.environment.Impacts.falling()) == 1, "one meteor should be falling");

		// Mid-fall, look at it.
		context.waitTicks(45);
		boolean seen = context.computeOnClient(mc -> {
			net.minecraft.world.phys.Vec3 eye = mc.player.getEyePosition();
			java.util.Optional<net.minecraft.world.entity.Entity> rock = java.util.stream.StreamSupport.stream(mc.level.entitiesForRendering().spliterator(), false)
					.filter(e -> e instanceof net.minecraft.world.entity.Display.BlockDisplay).min(java.util.Comparator.comparingDouble(e -> e.distanceToSqr(eye)));
			rock.ifPresent(e -> aim(mc, e.position().subtract(eye).normalize()));
			mc.gui.hud.getChat().clearMessages(false);
			return rock.isPresent();
		});
		context.waitTicks(2);
		context.takeScreenshot(fallingShot);
		check(seen, "the falling meteor should be seen from the client");

		waitForImpacts(context, server);
		String[] after = server.computeOnServer(s -> {
			ServerLevel level = s.overworld();
			BlockPos strike = dev.outercraft.environment.Impacts.lastStrike;

			if (strike == null) {
				return new String[] {"none", "", ""};
			}

			BlockPos g = dev.outercraft.environment.Impacts.ground(level, site[0], site[2]);
			java.util.Map<String, Integer> blocks = new java.util.TreeMap<>();

			for (BlockPos at : BlockPos.betweenClosed(strike.offset(-3, -4, -3), strike.offset(3, 3, 3))) {
				String name = net.minecraft.core.registries.BuiltInRegistries.BLOCK.getKey(level.getBlockState(at).getBlock()).getPath();

				if (name.startsWith("raw_") || name.endsWith("_block") || name.equals("obsidian") || name.equals("blackstone") || name.equals("smooth_basalt") || name.endsWith("_ore")) {
					blocks.merge(name, 1, Integer::sum);
				}
			}

			return new String[] {strike.getX() + " " + strike.getY() + " " + strike.getZ(), String.valueOf(g == null ? Integer.MIN_VALUE : g.getY()), blocks.toString()};
		});
		OuterCraft.LOGGER.info("The meteor onto {} struck at {} (ground there {} before, {} after); round its middle: {}", body, after[0], before, after[1], after[2]);
		check(!after[0].equals("none"), "the meteor should have struck");
		String[] at = after[0].split(" ");
		check(Math.abs(Integer.parseInt(at[0]) - site[0]) <= 1 && Math.abs(Integer.parseInt(at[2]) - site[2]) <= 1, "the meteor should strike where it was called down");
		// (The meteorite pokes up from the middle of the floor; the floor is where it struck.)
		check(Integer.parseInt(at[1]) < before, "the strike should leave a crater: the ground at its middle was " + before + ", its floor is " + at[1]);
		check(after[2].contains("blackstone") || after[2].contains("smooth_basalt") || after[2].contains("magma_block"), "the crater should be lined with melt: " + after[2]);

		if (checkMeteorite) {
			check(after[2].contains("raw_"), "a meteorite with a raw core should lie in the crater's middle: " + after[2]);
		}

		if (craterShot != null) {
			teleport(server, site[0] - 9.5, before + 9, site[2] + 0.5, -90, 45);
			settle(context, connection);
			context.waitTicks(10);
			context.runOnClient(mc -> mc.gui.hud.getChat().clearMessages(false));
			context.takeScreenshot(craterShot);
		}
	}

	/**
	 * 6c.4 milestone 1: planet types and their rules. Server and client agree on every body's type. On
	 * one planet of each type this universe has: in survival, the air bar holds in breathable air, goes
	 * down a third as fast in thin air as in none, and at full speed in toxic air or gas; a pig keeps its
	 * air in thin air; sound carries in any air; thin air's sky is dark; lifeless worlds are bare rock
	 * with no water. Screenshots of each type's ground at noon.
	 */
	private static void checkPlanetTypes(ClientGameTestContext context, TestServerContext server, TestServerConnection connection, Universe universe) {
		String serverTypes = server.computeOnServer(s -> {
			Universe u = dev.outercraft.universe.UniverseDimension.universe(s.overworld());
			return u.bodies().stream().map(b -> b.name() + "=" + u.type(b)).toList().toString();
		});
		String clientTypes = context.computeOnClient(mc -> Universe.layout().bodies().stream().map(b -> b.name() + "=" + Universe.layout().type(b)).toList().toString());
		OuterCraft.LOGGER.info("Types: {}", serverTypes);
		check(serverTypes.equals(clientTypes), "the client should see the same types as the server: " + clientTypes);

		java.util.Map<dev.outercraft.universe.PlanetType, BodySpec> oneOfEach = new java.util.EnumMap<>(dev.outercraft.universe.PlanetType.class);

		for (BodySpec body : universe.bodies()) {
			dev.outercraft.universe.PlanetType type = universe.type(body);

			if (type != null && !type.isMoon()) {
				oneOfEach.putIfAbsent(type, body);
			}
		}

		command(server, "weather clear");
		command(server, "effect clear @p");

		for (var entry : oneOfEach.entrySet()) {
			dev.outercraft.universe.PlanetType type = entry.getKey();
			BodySpec body = entry.getValue();
			dev.outercraft.universe.PlanetType.Air air = type.air();
			String name = type.name().toLowerCase(java.util.Locale.ROOT);
			command(server, "gamemode creative @p");
			server.runOnServer(OuterCraftClientGameTest::letPlayerHover);
			command(server, "execute as @p run oc tp " + body.name().toLowerCase(java.util.Locale.ROOT) + " top");
			command(server, "execute as @p at @s run oc time until noon");
			settle(context, connection);
			context.waitTicks(40);

			// Breathing, in survival (creative players never run out), on a stone pad laid on the ground
			// or the sea in the middle of the top face, so no one stands in water.
			FaceTransform top = body.faceTransform(CubeFace.POS_Y);
			int pad = server.computeOnServer(s -> {
				ServerLevel level = s.overworld();
				int y = level.getHeightmapPos(net.minecraft.world.level.levelgen.Heightmap.Types.MOTION_BLOCKING, new BlockPos(top.originX(), 0, top.originZ())).getY();

				for (int dx = -3; dx <= 3; dx++) {
					for (int dz = -3; dz <= 3; dz++) {
						level.setBlock(new BlockPos(top.originX() + dx, y, top.originZ() + dz), Blocks.STONE.defaultBlockState(), 2);

						for (int dy = 1; dy <= 3; dy++) {
							level.setBlock(new BlockPos(top.originX() + dx, y + dy, top.originZ() + dz), Blocks.AIR.defaultBlockState(), 2);
						}
					}
				}

				return y + 1;
			});
			teleport(server, top.originX() + 0.5, pad, top.originZ() + 0.5, 0, 0);
			command(server, "summon minecraft:pig " + (top.originX() + 2.5) + " " + pad + " " + (top.originZ() + 2.5) + " {Tags:[\"outercraft_type_test\"],NoAI:1b}");
			command(server, "gamemode survival @p");
			context.waitTicks(10);
			server.runOnServer(s -> s.getPlayerList().getPlayers().get(0).setAirSupply(300));
			context.waitTicks(2);
			int before = server.computeOnServer(s -> s.getPlayerList().getPlayers().get(0).getAirSupply());
			context.waitTicks(45);
			int after = server.computeOnServer(s -> s.getPlayerList().getPlayers().get(0).getAirSupply());
			int pigAir = server.computeOnServer(s -> s.overworld().getEntities(net.minecraft.world.entity.EntityTypes.PIG, e -> e.entityTags().contains("outercraft_type_test")).stream()
					.mapToInt(net.minecraft.world.entity.Entity::getAirSupply).min().orElse(-1000));
			command(server, "kill @e[tag=outercraft_type_test]");
			server.runOnServer(s -> s.getPlayerList().getPlayers().get(0).setAirSupply(300));
			command(server, "gamemode creative @p");
			int used = before - after;

			// Hearing, the sky, the ground.
			boolean vacuum = context.computeOnClient(mc -> dev.outercraft.environment.LocalAir.isAirless(mc.player));
			float sky = context.computeOnClient(mc -> dev.outercraft.client.render.DistantBodies.spaceness(mc.level, mc.gameRenderer.mainCamera()));
			// The ground's biome; water in the ground near the top, and how much of it is under the open sky.
			Object[] ground = server.computeOnServer(s -> {
				ServerLevel level = s.overworld();
				BlockPos at = level.getHeightmapPos(net.minecraft.world.level.levelgen.Heightmap.Types.MOTION_BLOCKING, new BlockPos(top.originX() + 5, 0, top.originZ() + 5));
				int water = 0, open = 0, inSulfurCaves = 0;
				String firstWet = "none";

				for (int x = top.originX() - 40; x < top.originX() + 40; x += 2) {
					for (int z = top.originZ() - 40; z < top.originZ() + 40; z += 2) {
						int surface = level.getHeight(net.minecraft.world.level.levelgen.Heightmap.Types.WORLD_SURFACE, x, z);

						for (int y = PlotLayout.SURFACE_Y - 12; y < PlotLayout.SURFACE_Y; y++) {
							BlockPos cell = new BlockPos(x, y, z);

							if (!level.getFluidState(cell).is(net.minecraft.tags.FluidTags.WATER)) {
								continue;
							}

							// A hothouse's sulfur caves have the game's own springs and pools in them; on a small one they come near the
							// top. Their water counts as theirs within a biome cell (4 blocks) of them, where it runs out of a spring.
							var sulfur = net.minecraft.resources.Identifier.parse(dev.outercraft.worldgen.PlanetBiome.SULFUR_CAVES.key());

							if (java.util.stream.Stream.of(cell, cell.below(4), cell.above(4), cell.north(4), cell.south(4), cell.east(4), cell.west(4)).anyMatch(c -> level.getBiome(c).is(sulfur))) {
								inSulfurCaves++;
								continue;
							}

							if (water++ == 0) {
								firstWet = cell.toShortString() + " in " + level.getBiome(cell).getRegisteredName() + ", " + (surface - 1 - y) + " under the top";
							}

							open += y == surface - 1 ? 1 : 0;
						}
					}
				}

				return new Object[] {level.getBiome(at).getRegisteredName(), water, open, inSulfurCaves, firstWet};
			});
			String biome = (String) ground[0];
			int water = (int) ground[1], openWater = (int) ground[2];
			OuterCraft.LOGGER.info("On {} ({}, {} air): air {} -> {} in 45 ticks, a pig's air {}; vacuum hearing {}, sky like space {}; ground {}, water {} ({} under the open sky, first {}), {} more in sulfur caves",
					body.name(), name, air, before, after, pigAir, vacuum, sky, biome, water, openWater, ground[4], ground[3]);

			if (air == dev.outercraft.universe.PlanetType.Air.THIN) {
				// Standing, a player's air runs down eight times slower than under water (5 or 6 in 45 ticks); animals breathe it.
				check(used >= 3 && used <= 8, body.name() + ": in thin air a player's air should run down slowly, the air bar went " + before + " -> " + after);
				check(pigAir == 300, body.name() + ": animals breathe " + air + ", the pig's is " + pigAir);
			} else if (air.breathable()) {
				check(used == 0, body.name() + ": " + air + " can be breathed, but the air bar went " + before + " -> " + after);
				check(pigAir == 300, body.name() + ": animals breathe " + air + ", the pig's is " + pigAir);
			} else {
				check(used >= 40, body.name() + ": " + air + " cannot be breathed at all, the air bar went " + before + " -> " + after);
			}

			check(vacuum == !air.any(), body.name() + ": sound should carry in any air and not in none");
			check(air == dev.outercraft.universe.PlanetType.Air.THIN ? sky > 0.3 && sky < 0.6 : air.any() ? sky < 0.05 : sky == 1,
					body.name() + ": its sky should be " + (air == dev.outercraft.universe.PlanetType.Air.THIN ? "dark blue" : air.any() ? "the day's" : "space's") + ", is " + sky);

			// Each lifeless type on its own lifeless ground: frozen worlds' seas iced over, the rest dry.
			dev.outercraft.worldgen.PlanetBiome waste = dev.outercraft.worldgen.PlanetClimate.wasteOf(type);

			if (waste != null) {
				check(biome.equals(waste.key()), body.name() + " should be " + waste.key() + ": " + biome);
				check(type.hasWater() ? openWater == 0 : water == 0, body.name() + " should have no water " + (type.hasWater() ? "under the open sky: " + openWater : "at all: " + water));
			} else {
				check(java.util.Arrays.stream(dev.outercraft.worldgen.PlanetBiome.values()).noneMatch(b -> b.lifeless() && b.key().equals(biome)), body.name() + " should not be lifeless: " + biome);
			}

			context.runOnClient(mc -> {
				mc.player.setYRot(0);
				mc.player.setXRot(-8);
				mc.gui.hud.getChat().clearMessages(false);
			});
			context.waitTicks(20);
			// The commands' replies can arrive after the first clearing.
			context.runOnClient(mc -> mc.gui.hud.getChat().clearMessages(false));
			context.waitTicks(2);
			context.takeScreenshot("phase6c4-" + name + "-" + body.name().toLowerCase(java.util.Locale.ROOT));

			if (type == dev.outercraft.universe.PlanetType.FROZEN) {
				checkFrozenWorld(context, server, connection, body, top, pad);
			}

			if (type == dev.outercraft.universe.PlanetType.SCORCHED) {
				checkScorchedWorld(context, server, connection, body, top);
			}

			if (type == dev.outercraft.universe.PlanetType.DESERT) {
				checkDesertWorld(context, server, connection, body, top);
			}

			if (type == dev.outercraft.universe.PlanetType.GAS_GIANT) {
				checkGasGiant(context, server, connection, body, top, pad);
			}
		}

		OuterCraft.LOGGER.info("Types checked on the ground: {}", oneOfEach.keySet());
		check(oneOfEach.containsKey(dev.outercraft.universe.PlanetType.TEMPERATE), "Cradle should be temperate");
		server.runOnServer(OuterCraftClientGameTest::letPlayerHover);
		command(server, "execute as @p run oc tp cradle top");
		settle(context, connection);
	}

	/**
	 * 6c.4 milestone 3: a desert world. A cold one is mostly rusty cold desert; fields of dunes stand on
	 * its plains; at its pole (the corner of the cube it spins about) is a cap of ice; and in a
	 * thunderstorm a dust storm closes in. Screenshots of dunes from above, the polar cap and the storm.
	 */
	private static void checkDesertWorld(ClientGameTestContext context, TestServerContext server, TestServerConnection connection, BodySpec body, FaceTransform top) {
		dev.outercraft.worldgen.PlanetTerrain terrain = dev.outercraft.worldgen.PlanetTerrain.of(body);
		double base = dev.outercraft.worldgen.PlanetClimate.of(Universe.layout(), body).baseTemperature();
		String name = body.name().toLowerCase(java.util.Locale.ROOT);
		int r = body.halfWidth();

		// The ground round the middle of the top face: rusty on a cold desert.
		int[] ground = server.computeOnServer(s -> {
			ServerLevel level = s.overworld();
			int columns = 0, rust = 0, sand = 0, azaleas = 0;

			for (int x = top.originX() - 40; x <= top.originX() + 40; x += 2) {
				for (int z = top.originZ() - 40; z <= top.originZ() + 40; z += 2) {
					BlockPos at = new BlockPos(x, level.getHeight(net.minecraft.world.level.levelgen.Heightmap.Types.WORLD_SURFACE, x, z) - 1, z);
					String biome = level.getBiome(at).getRegisteredName();
					columns++;
					rust += "outercraft:cold_desert".equals(biome) ? 1 : 0;
					sand += level.getBlockState(at).is(Blocks.RED_SAND) || level.getBlockState(at).is(Blocks.SAND) ? 1 : 0;
					azaleas += level.getBlockState(at).is(Blocks.AZALEA_LEAVES) || level.getBlockState(at).is(Blocks.FLOWERING_AZALEA_LEAVES) ? 1 : 0;
				}
			}

			return new int[] {columns, rust, sand, azaleas};
		});
		OuterCraft.LOGGER.info("{} (temperature {}): cold desert under {} of {} columns, sand on top of {}, azalea trees on {}", body.name(), base, ground[1], ground[0], ground[2],
				ground[3]);
		check(ground[3] == 0, body.name() + " should have no azalea trees (grown up from lush caves): " + java.util.Arrays.toString(ground));

		if (base < 0) {
			check(ground[1] > ground[0] / 3, body.name() + " is a cold desert and should be mostly rusty ground: " + java.util.Arrays.toString(ground));
		}

		// The highest dune within reach of the top face's middle, seen from above.
		int[] dune = null;
		double highest = 0;

		for (int lx = -(int) (0.7 * r); lx <= 0.7 * r; lx += 4) {
			for (int lz = -(int) (0.7 * r); lz <= 0.7 * r; lz += 4) {
				org.joml.Vector3d p = CubeFace.POS_Y.localToBody().apply(new org.joml.Vector3d(lx + 0.5, r, lz + 0.5), new org.joml.Vector3d());
				double height = terrain.duneAt(p.x, p.y, p.z);

				if (height > highest) {
					highest = height;
					dune = new int[] {lx, lz};
				}
			}
		}

		check(dune != null && highest > 3, body.name() + " should have dunes on its top face: the highest " + highest);
		int duneGround = terrain.groundOffset(CubeFace.POS_Y, dune[0], dune[1]);
		OuterCraft.LOGGER.info("{}: a dune {} blocks high at {} {}", body.name(), highest, dune[0], dune[1]);
		server.runOnServer(OuterCraftClientGameTest::letPlayerHover);
		teleport(server, top.originX() + dune[0] - 24.5, top.originY() + r + duneGround + 22, top.originZ() + dune[1] - 24.5, -45, 32);
		settle(context, connection);
		context.runOnClient(mc -> mc.gui.hud.getChat().clearMessages(false));
		context.waitTicks(20);
		context.takeScreenshot("phase6c4-desert-dunes-" + name);

		// The pole on the top face: whichever of its corners the planet spins about.
		int[] pole = poleCorner(body, r - 12);
		int poleGround = terrain.groundOffset(CubeFace.POS_Y, pole[0], pole[1]);
		int poleY = top.originY() + r + Math.max(poleGround, dev.outercraft.worldgen.PlanetTerrain.SEA_LEVEL_OFFSET);
		// Looking back toward the face's middle.
		teleport(server, top.originX() + pole[0] + 0.5, poleY + 4, top.originZ() + pole[1] + 0.5, (float) Math.toDegrees(Math.atan2(pole[0], -pole[1])), 15);
		settle(context, connection);
		Object[] cap = server.computeOnServer(s -> {
			ServerLevel level = s.overworld();
			int columns = 0, icy = 0;

			for (int x = top.originX() + pole[0] - 10; x <= top.originX() + pole[0] + 10; x++) {
				for (int z = top.originZ() + pole[1] - 10; z <= top.originZ() + pole[1] + 10; z++) {
					BlockState state = level.getBlockState(new BlockPos(x, level.getHeight(net.minecraft.world.level.levelgen.Heightmap.Types.WORLD_SURFACE, x, z) - 1, z));
					columns++;
					icy += state.is(Blocks.SNOW_BLOCK) || state.is(Blocks.SNOW) || state.is(net.minecraft.tags.BlockTags.ICE) || state.is(Blocks.POWDER_SNOW) ? 1 : 0;
				}
			}

			return new Object[] {level.getBiome(new BlockPos(top.originX() + pole[0], poleY, top.originZ() + pole[1])).getRegisteredName(), icy, columns};
		});
		OuterCraft.LOGGER.info("{}'s pole: biome {}, snow or ice on top of {} of {} columns", body.name(), cap[0], cap[1], cap[2]);
		check("minecraft:ice_spikes".equals(cap[0]) || "minecraft:frozen_ocean".equals(cap[0]), body.name() + "'s pole should be a cap of ice: " + cap[0]);
		check((int) cap[1] > (int) cap[2] / 2, body.name() + "'s pole should be snow and ice: " + java.util.Arrays.toString(cap));
		// Its cap would snow, but nothing falls on a desert world.
		String[] falls = context.computeOnClient(mc -> {
			BlockPos at = mc.player.blockPosition();
			return new String[] {mc.level.getPrecipitationAt(at).name(), mc.level.getBiome(at).value().getPrecipitationAt(at, mc.level.getSeaLevel()).name()};
		});
		OuterCraft.LOGGER.info("{}'s pole: {} falls there (its biome alone would give {})", body.name(), falls[0], falls[1]);
		check("NONE".equals(falls[0]) && !"NONE".equals(falls[1]), body.name() + "'s pole should have no rain or snow, though its biome would: " + java.util.Arrays.toString(falls));
		context.runOnClient(mc -> mc.gui.hud.getChat().clearMessages(false));
		context.waitTicks(10);
		context.takeScreenshot("phase6c4-desert-pole-" + name);

		// A dust storm, in a thunderstorm, back over the middle of the top face.
		command(server, "execute as @p run oc tp " + name + " top");
		settle(context, connection);
		float[] calm = context.computeOnClient(mc -> dev.outercraft.client.render.Haze.distances(mc.level, mc.gameRenderer.mainCamera()));
		int calmParticles = context.computeOnClient(OuterCraftClientGameTest::particleCount);
		command(server, "weather thunder");
		context.waitTicks(160);
		float[] storm = context.computeOnClient(mc -> dev.outercraft.client.render.Haze.distances(mc.level, mc.gameRenderer.mainCamera()));
		int stormParticles = context.computeOnClient(OuterCraftClientGameTest::particleCount);
		boolean raining = server.computeOnServer(s -> s.overworld().isRainingAt(s.getPlayerList().getPlayers().getFirst().blockPosition().above(2)));
		context.runOnClient(mc -> {
			mc.player.setXRot(5);
			mc.gui.hud.getChat().clearMessages(false);
		});
		context.waitTicks(5);
		context.takeScreenshot("phase6c4-desert-dust-storm-" + name);
		command(server, "weather clear");
		context.waitTicks(160);
		OuterCraft.LOGGER.info("{}: dust calm {}, in a thunderstorm from {} to {} blocks; particles {} calm, {} in the storm; raining {}", body.name(), java.util.Arrays.toString(calm),
				storm == null ? "-" : storm[0], storm == null ? "-" : storm[1], calmParticles, stormParticles, raining);
		check(calm == null, body.name() + " should have no dust in fair weather: " + java.util.Arrays.toString(calm));
		check(storm != null && storm[1] < 80, body.name() + " should have a thick dust storm in a thunderstorm: " + java.util.Arrays.toString(storm));
		check(stormParticles - calmParticles > 500, body.name() + "'s dust storm should blow sand past: particles " + calmParticles + " calm, " + stormParticles + " in the storm");
		check(!raining, body.name() + " should have no rain in a thunderstorm, only dust");
	}

	/** Of the top face's corners {@code out} blocks out along both of its axes, the one nearest a pole (local x, z). */
	private static int[] poleCorner(BodySpec body, int out) {
		int[] best = null;
		double highest = -1;

		for (int sx = -1; sx <= 1; sx += 2) {
			for (int sz = -1; sz <= 1; sz += 2) {
				org.joml.Vector3d p = CubeFace.POS_Y.localToBody().apply(new org.joml.Vector3d(sx * out + 0.5, body.halfWidth(), sz * out + 0.5), new org.joml.Vector3d());
				double latitude = dev.outercraft.worldgen.PlanetTerrain.latitude(p.x, p.y, p.z);

				if (latitude > highest) {
					highest = latitude;
					best = new int[] {sx * out, sz * out};
				}
			}
		}

		return best;
	}

	/**
	 * 6c.4 milestone 3: an ocean world. Its seas are deep (the game's deep oceans), their floors with
	 * nodules of ore; its pole (on its top face) is frozen sea; its land is scattered in islands.
	 * Screenshots of an archipelago from high up and of the frozen sea at the pole.
	 */
	private static void checkOceanWorld(ClientGameTestContext context, TestServerContext server, TestServerConnection connection, Universe universe) {
		BodySpec body = universe.bodies().stream().filter(b -> universe.type(b) == dev.outercraft.universe.PlanetType.OCEAN).findFirst().orElse(null);
		check(body != null, "the world of seed " + HOTHOUSE_SEED + " should have an ocean world");
		String name = body.name().toLowerCase(java.util.Locale.ROOT);
		dev.outercraft.worldgen.PlanetTerrain terrain = dev.outercraft.worldgen.PlanetTerrain.of(body);
		FaceTransform top = body.faceTransform(CubeFace.POS_Y);
		int r = body.halfWidth(), deep = -(int) Math.ceil(dev.outercraft.worldgen.PlanetClimate.DEEP_SEA * body.terrainAmplitude()) - 3;

		// The nearest deep sea floor to the top face's middle.
		int[] spot = null;

		for (int ring = 0; ring < r - 30 && spot == null; ring += 4) {
			for (int lx = -ring; lx <= ring && spot == null; lx += 4) {
				for (int lz = -ring; lz <= ring && spot == null; lz += 4) {
					if (Math.max(Math.abs(lx), Math.abs(lz)) == ring && terrain.groundOffset(CubeFace.POS_Y, lx, lz) < deep) {
						spot = new int[] {lx, lz};
					}
				}
			}
		}

		check(spot != null, body.name() + "'s top face should have deep sea");
		int seaY = top.originY() + r + dev.outercraft.worldgen.PlanetTerrain.SEA_LEVEL_OFFSET - 1;
		int sx = top.originX() + spot[0], sz = top.originZ() + spot[1];
		server.runOnServer(OuterCraftClientGameTest::letPlayerHover);
		command(server, "gamemode creative @p");
		teleport(server, sx + 0.5, seaY + 20, sz + 0.5, 0, 30);
		settle(context, connection);
		command(server, "execute as @p at @s run oc time until noon");
		context.waitTicks(20);
		Object[] floor = server.computeOnServer(s -> {
			ServerLevel level = s.overworld();
			int cells = 0, ore = 0;

			for (int x = sx - 24; x <= sx + 24; x++) {
				for (int z = sz - 24; z <= sz + 24; z++) {
					int g = terrain.groundOffset(CubeFace.POS_Y, x - top.originX(), z - top.originZ());

					if (g >= deep + 2) {
						continue;
					}

					for (int y = top.originY() + r + g - 2; y < top.originY() + r + g; y++) {
						BlockState state = level.getBlockState(new BlockPos(x, y, z));
						cells++;
						ore += state.is(net.minecraft.tags.BlockTags.IRON_ORES) || state.is(net.minecraft.tags.BlockTags.COPPER_ORES) || state.is(net.minecraft.tags.BlockTags.GOLD_ORES)
								|| state.is(Blocks.LAPIS_ORE) || state.is(Blocks.REDSTONE_ORE) || state.is(Blocks.DIAMOND_ORE) ? 1 : 0;
					}
				}
			}

			int g = terrain.groundOffset(CubeFace.POS_Y, sx - top.originX(), sz - top.originZ());
			// The biome made there, not the game's blurred look-up (which, by where in the world it is, may take a
			// neighbor's: the spot is at the deep sea's edge nearest the face's middle).
			return new Object[] {cells, ore, level.getNoiseBiome(net.minecraft.core.QuartPos.fromBlock(sx), net.minecraft.core.QuartPos.fromBlock(top.originY() + r + g + 1),
					net.minecraft.core.QuartPos.fromBlock(sz)).getRegisteredName(), g};
		});
		OuterCraft.LOGGER.info("{}: deep sea at {} {} (floor {}): biome {}, {} ore nodules in {} cells of its floor", body.name(), spot[0], spot[1], floor[3], floor[2], floor[1], floor[0]);
		check(((String) floor[2]).startsWith("minecraft:deep_"), body.name() + "'s deep sea should be a deep ocean: " + floor[2]);
		check((int) floor[1] > 0.01 * (int) floor[0] && (int) floor[1] < 0.06 * (int) floor[0], body.name() + "'s deep sea floor should hold nodules of ore: " + java.util.Arrays.toString(floor));

		// Its caves are flooded: under the sea floor, down to 60 blocks below it, caves are water and none is air.
		int[] caves = server.computeOnServer(s -> {
			ServerLevel level = s.overworld();
			int air = 0, water = 0;

			for (int x = sx - 24; x <= sx + 24; x++) {
				for (int z = sz - 24; z <= sz + 24; z++) {
					int g = terrain.groundOffset(CubeFace.POS_Y, x - top.originX(), z - top.originZ());

					if (g >= dev.outercraft.worldgen.PlanetTerrain.SEA_LEVEL_OFFSET) {
						continue;
					}

					for (int y = top.originY() + r + g - 2; y > top.originY() + r + g - 62; y--) {
						// Deep down a face's own wedge of the planet narrows; what is past it is the neighboring faces', and empty in this map.
						if (!top.ownsPlotCell(x, y, z)) {
							continue;
						}

						BlockState state = level.getBlockState(new BlockPos(x, y, z));
						air += state.isAir() ? 1 : 0;
						water += state.is(Blocks.WATER) ? 1 : 0;
					}
				}
			}

			return new int[] {air, water};
		});
		OuterCraft.LOGGER.info("{}: under its sea floor, {} cells of cave water and {} of air", body.name(), caves[1], caves[0]);
		check(caves[1] > 0 && caves[0] == 0, body.name() + "'s caves should all be flooded: " + java.util.Arrays.toString(caves));

		// An archipelago from high up, over the middle of the top face.
		teleport(server, top.originX() + 0.5, seaY + 160, top.originZ() - 80.5, 0, 50);
		settle(context, connection);
		context.runOnClient(mc -> mc.gui.hud.getChat().clearMessages(false));
		context.waitTicks(20);
		context.takeScreenshot("phase6c4-ocean-islands-" + name);

		// The pole: frozen sea, or snow on an island.
		int[] pole = poleCorner(body, r - 12);
		int px = top.originX() + pole[0], pz = top.originZ() + pole[1];
		teleport(server, px + 0.5, seaY + 10, pz + 0.5, (float) Math.toDegrees(Math.atan2(pole[0], -pole[1])), 15);
		settle(context, connection);
		Object[] cap = server.computeOnServer(s -> {
			ServerLevel level = s.overworld();
			int columns = 0, icy = 0;

			for (int x = px - 10; x <= px + 10; x++) {
				for (int z = pz - 10; z <= pz + 10; z++) {
					BlockState state = level.getBlockState(new BlockPos(x, level.getHeight(net.minecraft.world.level.levelgen.Heightmap.Types.WORLD_SURFACE, x, z) - 1, z));
					columns++;
					icy += state.is(Blocks.SNOW_BLOCK) || state.is(Blocks.SNOW) || state.is(net.minecraft.tags.BlockTags.ICE) ? 1 : 0;
				}
			}

			return new Object[] {level.getBiome(new BlockPos(px, seaY, pz)).getRegisteredName(), icy, columns};
		});
		OuterCraft.LOGGER.info("{}'s pole: biome {}, snow or ice on top of {} of {} columns", body.name(), cap[0], cap[1], cap[2]);
		check(((String) cap[0]).contains("frozen") || ((String) cap[0]).contains("snowy") || ((String) cap[0]).contains("ice"), body.name() + "'s pole should be frozen: " + cap[0]);
		check((int) cap[1] > (int) cap[2] / 2, body.name() + "'s pole should be iced over: " + java.util.Arrays.toString(cap));
		context.runOnClient(mc -> mc.gui.hud.getChat().clearMessages(false));
		context.waitTicks(10);
		context.takeScreenshot("phase6c4-ocean-pole-" + name);
	}

	/** A world (at the default size) with a hothouse and an ocean world in it; the test's own world has neither. */
	private static final long HOTHOUSE_SEED = 6;

	/**
	 * A second world, for the types the test's own world lacks: its ocean world (section {@code oceans},
	 * see {@link #checkOceanWorld}) and its hothouse (section {@code hot}).
	 *
	 * <p>6c.4 milestone 2: a hothouse, in a world of its own. Its toxic air cannot be breathed, but monsters
	 * breathe it; its basins hold seas of lava with sulfur crusting their shores; a thick haze hides the
	 * distance near its ground and thins higher up; deep below are the game's own sulfur caves, their
	 * rock banded with sulfur and cinnabar, with the game's sulfur spikes in them. Sulfur crafts into
	 * gunpowder. Screenshots of a lava sea in the haze, the haze from high up, and a sulfur cave.
	 */
	private static void checkHothouse(ClientGameTestContext context) {
		try (TestSingleplayerContext world = context.worldBuilder().adjustSettings(state -> {
			useUniverseWorldType(state);
			state.setSeed(String.valueOf(HOTHOUSE_SEED));
		}).create()) {
			TestServerContext server = world.getServer();
			TestServerConnection connection = world.getConnection();
			command(server, "gamerule advance_time false");
			command(server, "weather clear");
			server.runOnServer(s -> dev.outercraft.environment.Impacts.rateForTests = 0);
			Universe universe = server.computeOnServer(s -> dev.outercraft.universe.UniverseDimension.universe(s.overworld()));

			if (wanted("oceans")) {
				checkOceanWorld(context, server, connection, universe);
			}

			if (wanted("moons")) {
				checkHothouseVolcano(context, server, connection, universe);
			}

			if (wanted("terraform")) {
				checkHothouseClearing(context, server, connection, universe);
			}

			if (wanted("structures")) {
				checkOtherWorldsStructures(server, universe);
			}

			if (!wanted("hot")) {
				return;
			}

			BodySpec body = universe.bodies().stream().filter(b -> universe.type(b) == dev.outercraft.universe.PlanetType.HOTHOUSE).findFirst().orElse(null);
			check(body != null, "the world of seed " + HOTHOUSE_SEED + " should have a hothouse");
			String name = body.name().toLowerCase(java.util.Locale.ROOT);
			int r = body.halfWidth();
			dev.outercraft.worldgen.PlanetTerrain terrain = dev.outercraft.worldgen.PlanetTerrain.of(body);
			check(terrain.seasAreLava(), body.name() + "'s seas should be lava");

			// A deep spot of lava sea on the top face, as near its middle as there is one, and the shore east of it.
			FaceTransform top = body.faceTransform(CubeFace.POS_Y);
			int[] sea = null;

			for (int ring = 0; ring < r - 40 && sea == null; ring += 4) {
				for (int lx = -ring; lx <= ring && sea == null; lx += 4) {
					for (int lz = -ring; lz <= ring && sea == null; lz += 4) {
						if (Math.max(Math.abs(lx), Math.abs(lz)) == ring && terrain.groundOffset(CubeFace.POS_Y, lx, lz) < dev.outercraft.worldgen.PlanetTerrain.SEA_LEVEL_OFFSET - 4) {
							sea = new int[] {lx, lz};
						}
					}
				}
			}

			check(sea != null, body.name() + "'s top face should have a lava sea");
			int shoreX = sea[0];

			while (shoreX < r - 8 && terrain.groundOffset(CubeFace.POS_Y, shoreX, sea[1]) < dev.outercraft.worldgen.PlanetTerrain.SEA_LEVEL_OFFSET + 1) {
				shoreX++;
			}

			int seaX = top.originX() + sea[0], seaZ = top.originZ() + sea[1], landX = top.originX() + shoreX + 3, shoreAt = top.originX() + shoreX;
			int seaY = top.originY() + r + dev.outercraft.worldgen.PlanetTerrain.SEA_LEVEL_OFFSET - 1;
			server.runOnServer(OuterCraftClientGameTest::letPlayerHover);
			command(server, "gamemode creative @p");
			teleport(server, landX + 0.5, seaY + 12, seaZ + 0.5, 90, 10);
			settle(context, connection);
			command(server, "execute as @p at @s run oc time until noon");
			context.waitTicks(40);

			// The sea and its shore, round where they meet.
			Object[] shore = server.computeOnServer(s -> {
				ServerLevel level = s.overworld();
				int lava = 0, water = 0, sulfur = 0, magma = 0;

				for (int x = shoreAt - 32; x <= shoreAt + 32; x++) {
					for (int z = seaZ - 32; z <= seaZ + 32; z++) {
						net.minecraft.world.level.material.FluidState fluid = level.getFluidState(new BlockPos(x, seaY, z));
						lava += fluid.is(net.minecraft.tags.FluidTags.LAVA) && fluid.isSource() ? 1 : 0;
						water += fluid.is(net.minecraft.tags.FluidTags.WATER) ? 1 : 0;
						BlockState ground = level.getBlockState(new BlockPos(x, level.getHeight(net.minecraft.world.level.levelgen.Heightmap.Types.WORLD_SURFACE, x, z) - 1, z));
						sulfur += ground.is(Blocks.SULFUR) ? 1 : 0;
						magma += ground.is(Blocks.MAGMA_BLOCK) ? 1 : 0;
					}
				}

				String biome = level.getBiome(new BlockPos(landX, seaY + 4, seaZ)).getRegisteredName();
				return new Object[] {lava, water, sulfur, magma, biome};
			});
			OuterCraft.LOGGER.info("{}: a lava sea at {} {} (sea level y {}), shore at local x {}: {} lava sources, {} water, on top {} sulfur and {} magma; biome {}", body.name(),
					sea[0], sea[1], seaY, shoreX, shore[0], shore[1], shore[2], shore[3], shore[4]);
			check((int) shore[0] > 200 && (int) shore[1] == 0, body.name() + " should have a sea of lava, and no water: " + java.util.Arrays.toString(shore));
			check((int) shore[2] > 10, "sulfur should crust " + body.name() + "'s shores: " + java.util.Arrays.toString(shore));
			check("outercraft:red_waste".equals(shore[4]), body.name() + "'s ground should be red waste: " + shore[4]);

			// The haze: near the ground everything fades out within a couple of hundred blocks.
			float[] low = context.computeOnClient(mc -> dev.outercraft.client.render.Haze.distances(mc.level, mc.gameRenderer.mainCamera()));
			context.runOnClient(mc -> mc.gui.hud.getChat().clearMessages(false));
			context.waitTicks(5);
			context.takeScreenshot("phase6c4-hothouse-lava-sea-" + name);

			// Breathing: toxic for the player and a pig, not for a creeper.
			summonForAir(server, landX + 2.5, seaY + 12, seaZ + 2.5);
			command(server, "gamemode survival @p");
			context.waitTicks(10);
			server.runOnServer(s -> s.getPlayerList().getPlayers().get(0).setAirSupply(300));
			context.waitTicks(45);
			int playerAir = server.computeOnServer(s -> s.getPlayerList().getPlayers().get(0).getAirSupply());
			int[] mobAir = server.computeOnServer(s -> new int[] {airOf(s, net.minecraft.world.entity.EntityTypes.CREEPER), airOf(s, net.minecraft.world.entity.EntityTypes.PIG)});
			command(server, "kill @e[tag=outercraft_air_test]");
			server.runOnServer(s -> s.getPlayerList().getPlayers().get(0).setAirSupply(300));
			command(server, "gamemode creative @p");
			OuterCraft.LOGGER.info("In {}'s toxic air for 45 ticks: the player's air {}, a creeper's {}, a pig's {}", body.name(), playerAir, mobAir[0], mobAir[1]);
			check(playerAir <= 260, "the player cannot breathe " + body.name() + "'s air: " + playerAir);
			check(mobAir[0] == 300 && mobAir[1] < 300 && mobAir[1] > -1000, "a creeper breathes the fumes and a pig does not: " + java.util.Arrays.toString(mobAir));

			// Higher up, the haze thins.
			server.runOnServer(OuterCraftClientGameTest::letPlayerHover);
			int highY = seaY + 120;
			teleport(server, landX + 0.5, highY, seaZ + 0.5, 90, 35);
			settle(context, connection);
			context.waitTicks(20);
			float[] high = context.computeOnClient(mc -> dev.outercraft.client.render.Haze.distances(mc.level, mc.gameRenderer.mainCamera()));
			context.runOnClient(mc -> mc.gui.hud.getChat().clearMessages(false));
			context.waitTicks(5);
			context.takeScreenshot("phase6c4-hothouse-from-high-up-" + name);
			OuterCraft.LOGGER.info("{}'s haze: near the ground from {} to {} blocks, {} blocks up from {} to {}", body.name(), low == null ? "-" : low[0], low == null ? "-" : low[1],
					highY - seaY, high == null ? "-" : high[0], high == null ? "-" : high[1]);
			check(low != null && low[1] < 220, "near " + body.name() + "'s ground the haze should be thick: " + java.util.Arrays.toString(low));
			check(high != null && high[1] > 1.3 * low[1], "high up the haze should thin: " + java.util.Arrays.toString(high));

			// Just under the overcast near a corner of the top face, looking up at where three faces' clouds
			// meet: the layer turns each edge with no line along it (it used to be doubled there).
			dev.outercraft.environment.CloudShell shell = dev.outercraft.environment.CloudShell.of(body);
			// (Near a corner the layer may come lower, where the ceiling is nearer.)
			double half = shell.lowest();
			org.joml.Vector3d under = top.bodyToPlot(new org.joml.Vector3d(half - 40.5, half - 22.5, half - 40.5), new org.joml.Vector3d());
			server.runOnServer(OuterCraftClientGameTest::letPlayerHover);
			teleport(server, under.x, under.y, under.z, 0, 0);
			settle(context, connection);
			context.waitTicks(40);
			context.runOnClient(mc -> {
				aim(mc, new net.minecraft.world.phys.Vec3(40.5, 22.5, 40.5).normalize());
				mc.gui.hud.getChat().clearMessages(false);
			});
			context.waitTicks(10);
			int quads = context.computeOnClient(mc -> dev.outercraft.client.render.CloudShellRenderer.nearQuadsDrawn);
			OuterCraft.LOGGER.info("Under {}'s overcast near a corner ({} blocks up): {} cloud quads drawn", body.name(), (int) shell.height(), quads);
			check(quads > 0, "the overcast should be drawn overhead");
			context.takeScreenshot("phase6c4-hothouse-cloud-corner-" + name);

			checkSulfurCave(context, server, connection, body, top);

			// Sulfur, charcoal and two bone meal (for saltpeter) make gunpowder.
			net.minecraft.world.item.ItemStack gunpowder = server.computeOnServer(s -> craft(s, s.overworld(), "SCBB     ",
					java.util.Map.of('S', new net.minecraft.world.item.ItemStack(net.minecraft.world.item.Items.SULFUR), 'C',
							new net.minecraft.world.item.ItemStack(net.minecraft.world.item.Items.CHARCOAL), 'B', new net.minecraft.world.item.ItemStack(net.minecraft.world.item.Items.BONE_MEAL))));
			net.minecraft.world.item.ItemStack withCoal = server.computeOnServer(s -> craft(s, s.overworld(), "SCBB     ",
					java.util.Map.of('S', new net.minecraft.world.item.ItemStack(net.minecraft.world.item.Items.SULFUR), 'C',
							new net.minecraft.world.item.ItemStack(net.minecraft.world.item.Items.COAL), 'B', new net.minecraft.world.item.ItemStack(net.minecraft.world.item.Items.BONE_MEAL))));
			OuterCraft.LOGGER.info("Sulfur, charcoal and two bone meal make {}; with coal instead, {}", gunpowder, withCoal);
			check(gunpowder.is(net.minecraft.world.item.Items.GUNPOWDER) && gunpowder.getCount() == 3, "sulfur, charcoal and two bone meal should make 3 gunpowder: " + gunpowder);
			check(withCoal.isEmpty(), "gunpowder takes charcoal, not coal: " + withCoal);
		}
	}

	/** A creeper and a pig, standing still, for checking who breathes what. */
	private static void summonForAir(TestServerContext server, double x, double y, double z) {
		command(server, "setblock " + (int) Math.floor(x) + " " + ((int) y - 1) + " " + (int) Math.floor(z) + " minecraft:stone");
		command(server, "setblock " + ((int) Math.floor(x) + 2) + " " + ((int) y - 1) + " " + (int) Math.floor(z) + " minecraft:stone");
		command(server, "summon minecraft:creeper " + x + " " + y + " " + z + " {Tags:[\"outercraft_air_test\"],NoAI:1b}");
		command(server, "summon minecraft:pig " + (x + 2) + " " + y + " " + z + " {Tags:[\"outercraft_air_test\"],NoAI:1b}");
	}

	/** The least air among the test's creatures of a kind, or -1000 if there are none. */
	private static int airOf(MinecraftServer server, net.minecraft.world.entity.EntityType<?> type) {
		return server.overworld().getEntities(type, e -> e.entityTags().contains("outercraft_air_test")).stream().mapToInt(net.minecraft.world.entity.Entity::getAirSupply).min()
				.orElse(-1000);
	}

	/**
	 * Down in a hothouse's sulfur caves: a cave floor found from the planet's own math, in the sulfur
	 * caves, where the game's biome is its sulfur caves, the rock round about is banded with sulfur
	 * and cinnabar, and the game's own decoration has added sulfur spikes. Screenshot with night vision.
	 */
	private static void checkSulfurCave(ClientGameTestContext context, TestServerContext server, TestServerConnection connection, BodySpec body, FaceTransform top) {
		dev.outercraft.worldgen.PlanetTerrain terrain = dev.outercraft.worldgen.PlanetTerrain.of(body);
		dev.outercraft.worldgen.PlanetUnderground under = dev.outercraft.worldgen.PlanetUnderground.of(body);
		dev.outercraft.worldgen.SulfurCaves sulfur = dev.outercraft.worldgen.SulfurCaves.of(body);
		int r = body.halfWidth();
		org.joml.Vector3i b = new org.joml.Vector3i();
		int[] spot = null;

		// A cave cell with floor under it and room over it, in the sulfur caves, near the top face's middle.
		search:
		for (int ring = 0; ring < 60; ring += 3) {
			for (int lx = -ring; lx <= ring; lx += 3) {
				for (int lz = -ring; lz <= ring; lz += 3) {
					if (Math.max(Math.abs(lx), Math.abs(lz)) != ring) {
						continue;
					}

					// Under a lava sea too: its bed is sealed, but there are caves well below it.
					int ground = terrain.groundOffset(CubeFace.POS_Y, lx, lz);
					boolean underSea = ground < dev.outercraft.worldgen.PlanetTerrain.SEA_LEVEL_OFFSET;

					for (int depth = 24; depth < 80; depth++) {
						int ly = r + ground - 1 - depth;
						int x = top.originX() + lx, y = top.originY() + ly, z = top.originZ() + lz;
						boolean open = true;

						for (int up = 0; up < 3 && open; up++) {
							top.plotCellToBody(x, y + up, z, b);
							open = under.isCave(b.x, b.y, b.z, depth - up, ly + up, underSea);
						}

						top.plotCellToBody(x, y - 1, z, b);

						if (open && !under.isCave(b.x, b.y, b.z, depth + 1, ly - 1, underSea) && sulfur.contains(b.x + 0.5, b.y + 0.5, b.z + 0.5, depth + 1)) {
							spot = new int[] {x, y, z};
							break search;
						}
					}
				}
			}
		}

		check(spot != null, "there should be a sulfur cave near the middle of " + body.name() + "'s top face");
		int[] at = spot;
		command(server, "effect give @p night_vision 120 0 true");
		teleport(server, at[0] + 0.5, at[1], at[2] + 0.5, 45, 10);
		settle(context, connection);
		context.waitTicks(20);
		Object[] cave = server.computeOnServer(s -> {
			ServerLevel level = s.overworld();
			int sulfurBlocks = 0, cinnabar = 0, spikes = 0, potent = 0;

			for (int x = at[0] - 20; x <= at[0] + 20; x++) {
				for (int y = at[1] - 20; y <= at[1] + 20; y++) {
					for (int z = at[2] - 20; z <= at[2] + 20; z++) {
						BlockState state = level.getBlockState(new BlockPos(x, y, z));
						sulfurBlocks += state.is(Blocks.SULFUR) ? 1 : 0;
						cinnabar += state.is(Blocks.CINNABAR) ? 1 : 0;
						spikes += state.is(Blocks.SULFUR_SPIKE) ? 1 : 0;
						potent += state.is(Blocks.POTENT_SULFUR) ? 1 : 0;
					}
				}
			}

			return new Object[] {level.getBiome(new BlockPos(at[0], at[1], at[2])).getRegisteredName(), sulfurBlocks, cinnabar, spikes, potent};
		});
		OuterCraft.LOGGER.info("A sulfur cave in {} at {} ({} blocks down): biome {}, within 20 blocks {} sulfur, {} cinnabar, {} sulfur spikes, {} potent sulfur", body.name(),
				java.util.Arrays.toString(at), top.originY() + r - at[1], cave[0], cave[1], cave[2], cave[3], cave[4]);
		check("minecraft:sulfur_caves".equals(cave[0]), "the biome should be the game's sulfur caves: " + cave[0]);
		check((int) cave[1] > 500 && (int) cave[2] > 500, "the rock should be banded with sulfur and cinnabar: " + java.util.Arrays.toString(cave));
		check((int) cave[3] > 0, "the game's sulfur spikes should grow there: " + java.util.Arrays.toString(cave));
		context.runOnClient(mc -> mc.gui.hud.getChat().clearMessages(false));
		context.waitTicks(5);
		context.takeScreenshot("phase6c4-hothouse-sulfur-cave-" + body.name().toLowerCase(java.util.Locale.ROOT));
		command(server, "effect clear @p");
	}

	/**
	 * 6c.4 milestone 2: a scorched world. Its ground is dark baked rock, cratered, with no ice, water or
	 * snow; down through the middle of its top face to the core it is rich in metal (and the ancient
	 * debris deep down is counted). Screenshot looking down over its craters.
	 */
	private static void checkScorchedWorld(ClientGameTestContext context, TestServerContext server, TestServerConnection connection, BodySpec body, FaceTransform top) {
		int[] found = server.computeOnServer(s -> {
			ServerLevel level = s.overworld();
			int lowest = Integer.MAX_VALUE, highest = Integer.MIN_VALUE, columns = 0, baked = 0, cold = 0, metal = 0, coal = 0, debris = 0, magma = 0;

			for (int x = top.originX() - 40; x <= top.originX() + 40; x++) {
				for (int z = top.originZ() - 40; z <= top.originZ() + 40; z++) {
					int surface = level.getHeight(net.minecraft.world.level.levelgen.Heightmap.Types.WORLD_SURFACE, x, z) - 1;
					BlockState ground = level.getBlockState(new BlockPos(x, surface, z));
					lowest = Math.min(lowest, surface);
					highest = Math.max(highest, surface);
					columns++;
					baked += ground.is(Blocks.STONE) || ground.is(Blocks.TUFF) || ground.is(Blocks.ANDESITE) || ground.is(Blocks.BASALT) || ground.is(Blocks.SMOOTH_BASALT)
							|| ground.is(Blocks.BLACKSTONE) || ground.is(Blocks.GRAVEL) || ground.is(Blocks.CALCITE) || ground.is(Blocks.MAGMA_BLOCK) ? 1 : 0;
					magma += ground.is(Blocks.MAGMA_BLOCK) ? 1 : 0;

					for (int y = top.originY() + body.coreHalfWidth(); y <= surface; y++) {
						BlockState state = level.getBlockState(new BlockPos(x, y, z));
						cold += state.is(net.minecraft.tags.BlockTags.ICE) || state.is(Blocks.SNOW_BLOCK) || state.getFluidState().is(net.minecraft.tags.FluidTags.WATER) ? 1 : 0;
						metal += state.is(net.minecraft.tags.BlockTags.IRON_ORES) || state.is(net.minecraft.tags.BlockTags.GOLD_ORES) || state.is(net.minecraft.tags.BlockTags.COPPER_ORES) ? 1 : 0;
						coal += state.is(Blocks.COAL_ORE) || state.is(Blocks.DEEPSLATE_COAL_ORE) ? 1 : 0;
						debris += state.is(Blocks.ANCIENT_DEBRIS) ? 1 : 0;
					}
				}
			}

			return new int[] {columns, baked, cold, highest - lowest, metal, coal, debris, magma};
		});
		OuterCraft.LOGGER.info("{}: baked rock on top of {} of {} columns ({} glowing), ground {} blocks from lowest to highest; {} cold blocks; ore: metal {}, coal {}, ancient debris {}",
				body.name(), found[1], found[0], found[7], found[3], found[2], found[4], found[5], found[6]);
		check(found[1] > 0.9 * found[0], body.name() + " should be bare baked rock: " + java.util.Arrays.toString(found));
		check(found[2] == 0, body.name() + " should have no ice, snow or water: " + java.util.Arrays.toString(found));
		check(found[4] > found[5], body.name() + " should be richer in metal than in coal: " + java.util.Arrays.toString(found));

		// From above, looking down over its craters.
		server.runOnServer(OuterCraftClientGameTest::letPlayerHover);
		teleport(server, top.originX() - 20.5, PlotLayout.SURFACE_Y + 45, top.originZ() - 20.5, -45, 50);
		settle(context, connection);
		context.runOnClient(mc -> mc.gui.hud.getChat().clearMessages(false));
		context.waitTicks(20);
		context.takeScreenshot("phase6c4-scorched-craters-" + body.name().toLowerCase(java.util.Locale.ROOT));
	}

	/**
	 * A frozen world: shards of obsidian and ice stand on its ground; water and lava set down under the
	 * open sky freeze (to ice and obsidian), but under a roof stay liquid; and deep below are warm
	 * caverns of grass and moss, lush caves, lit, with trees. Screenshots of the shards and of a cavern.
	 */
	private static void checkFrozenWorld(ClientGameTestContext context, TestServerContext server, TestServerConnection connection, BodySpec body, FaceTransform top, int pad) {
		int[] shards = server.computeOnServer(s -> {
			ServerLevel level = s.overworld();
			int obsidian = 0, blueIce = 0;

			for (int x = top.originX() - 40; x < top.originX() + 40; x++) {
				for (int z = top.originZ() - 40; z < top.originZ() + 40; z++) {
					for (int y = PlotLayout.SURFACE_Y - 6; y < PlotLayout.SURFACE_Y + 34; y++) {
						BlockState state = level.getBlockState(new BlockPos(x, y, z));
						obsidian += state.is(Blocks.OBSIDIAN) || state.is(Blocks.CRYING_OBSIDIAN) ? 1 : 0;
						blueIce += state.is(Blocks.BLUE_ICE) ? 1 : 0;
					}
				}
			}

			return new int[] {obsidian, blueIce};
		});

		// Water and lava on the pad, under the sky; and water under a stone roof.
		BlockPos waterPos = new BlockPos(top.originX() + 2, pad, top.originZ() - 2), lavaPos = new BlockPos(top.originX() - 2, pad, top.originZ() - 2);
		BlockPos roofed = new BlockPos(top.originX() + 2, pad, top.originZ() + 2);
		server.runOnServer(s -> {
			ServerLevel level = s.overworld();
			level.setBlock(roofed.above(2), Blocks.STONE.defaultBlockState(), 3);
			level.setBlock(waterPos, Blocks.WATER.defaultBlockState(), 3);
			level.setBlock(lavaPos, Blocks.LAVA.defaultBlockState(), 3);
			level.setBlock(roofed, Blocks.WATER.defaultBlockState(), 3);
		});
		context.waitTicks(45);
		String[] frozen = server.computeOnServer(s -> new String[] {s.overworld().getBlockState(waterPos).getBlock().getName().getString(),
				s.overworld().getBlockState(lavaPos).getBlock().getName().getString(), s.overworld().getBlockState(roofed).getBlock().getName().getString()});
		OuterCraft.LOGGER.info("On {}: {} obsidian and {} blue ice in shards nearby; water under the sky became {}, lava {}, water under a roof {}", body.name(), shards[0], shards[1],
				frozen[0], frozen[1], frozen[2]);
		check(shards[0] > 0 && shards[1] > 0, body.name() + " should have shards of obsidian and ice: " + java.util.Arrays.toString(shards));
		check(frozen[0].equals(Blocks.ICE.getName().getString()) && frozen[1].equals(Blocks.OBSIDIAN.getName().getString()),
				"water and lava under the open sky should freeze to ice and obsidian: " + java.util.Arrays.toString(frozen));
		check(frozen[2].equals(Blocks.WATER.getName().getString()), "water under a roof should stay water: " + frozen[2]);
		server.runOnServer(s -> {
			for (BlockPos at : new BlockPos[] {waterPos, lavaPos, roofed, roofed.above(2)}) {
				s.overworld().setBlock(at, Blocks.AIR.defaultBlockState(), 3);
			}
		});

		// The shards, looking along the ground.
		context.runOnClient(mc -> {
			mc.player.setYRot(135);
			mc.player.setXRot(-5);
			mc.gui.hud.getChat().clearMessages(false);
		});
		context.waitTicks(10);
		context.takeScreenshot("phase6c4-frozen-shards-" + body.name().toLowerCase(java.util.Locale.ROOT));

		// Down into a cavern: the greenest grass or moss floor with room over it near the middle of the face. (Room
		// that vines and plants hang or stand in counts. Not just the first floor found: the game's own lush cave
		// decoration lands elsewhere whenever the game's biomes change, and the first can be a bare pocket by the
		// buried sea.)
		dev.outercraft.worldgen.FrozenCaverns caverns = dev.outercraft.worldgen.FrozenCaverns.of(body);
		int highest = top.originY() + caverns.highestCell(), lowest = top.originY() + caverns.lowestCell();
		BlockPos floor = server.computeOnServer(s -> {
			ServerLevel level = s.overworld();
			java.util.function.Predicate<BlockPos> open = at -> level.getBlockState(at).getCollisionShape(level, at).isEmpty();
			java.util.function.Predicate<BlockState> green = state -> state.is(Blocks.GRASS_BLOCK) || state.is(Blocks.MOSS_BLOCK);
			BlockPos best = null;
			int bestGreen = -1;

			for (int ring = 0; ring < 64 && (best == null || ring <= 16); ring += 4) {
				for (int dx = -ring; dx <= ring; dx += 4) {
					for (int dz = -ring; dz <= ring; dz += 4) {
						if (Math.max(Math.abs(dx), Math.abs(dz)) != ring) {
							continue;
						}

						int x = top.originX() + dx, z = top.originZ() + dz;
						level.getChunk(x >> 4, z >> 4);

						for (int y = highest; y > lowest; y--) {
							if (!green.test(level.getBlockState(new BlockPos(x, y, z))) || !open.test(new BlockPos(x, y + 1, z)) || !open.test(new BlockPos(x, y + 2, z))
									|| !open.test(new BlockPos(x, y + 3, z)) || !open.test(new BlockPos(x, y + 6, z))) {
								continue;
							}

							int around = 0;

							for (int ax = -6; ax <= 6; ax++) {
								for (int az = -6; az <= 6; az++) {
									for (int ay = -2; ay <= 2; ay++) {
										around += green.test(level.getBlockState(new BlockPos(x + ax, y + ay, z + az))) ? 1 : 0;
									}
								}
							}

							if (around > bestGreen) {
								best = new BlockPos(x, y + 1, z);
								bestGreen = around;
							}

							break;
						}
					}
				}
			}

			return best;
		});
		check(floor != null, body.name() + " should have a cavern floor of grass or moss near the middle of its top face");

		command(server, "effect give @p night_vision 60 0 true");
		teleport(server, floor.getX() + 0.5, floor.getY(), floor.getZ() + 0.5, 30, 10);
		settle(context, connection);
		context.waitTicks(40);
		Object[] cavern = server.computeOnServer(s -> {
			ServerLevel level = s.overworld();
			int green = 0, plants = 0, logs = 0, lights = 0, water = 0;

			for (int x = floor.getX() - 40; x <= floor.getX() + 40; x++) {
				for (int z = floor.getZ() - 40; z <= floor.getZ() + 40; z++) {
					for (int y = floor.getY() - 12; y <= floor.getY() + 20; y++) {
						BlockState state = level.getBlockState(new BlockPos(x, y, z));
						green += state.is(Blocks.GRASS_BLOCK) || state.is(Blocks.MOSS_BLOCK) ? 1 : 0;
						plants += state.is(Blocks.SHORT_GRASS) || state.is(Blocks.FERN) || state.is(Blocks.AZALEA) || state.is(Blocks.FLOWERING_AZALEA) || state.is(Blocks.MOSS_CARPET) ? 1 : 0;
						logs += state.is(net.minecraft.tags.BlockTags.LOGS) ? 1 : 0;
						lights += state.is(Blocks.SHROOMLIGHT) || state.is(Blocks.CAVE_VINES) || state.is(Blocks.CAVE_VINES_PLANT) ? 1 : 0;
						water += state.is(Blocks.WATER) ? 1 : 0;
					}
				}
			}

			return new Object[] {level.getBiome(floor).getRegisteredName(), green, plants, logs, lights, water};
		});
		OuterCraft.LOGGER.info("A cavern on {} at {}: biome {}, within 40 blocks {} grass and moss, {} plants, {} logs, {} lights and vines, {} water", body.name(), floor.toShortString(),
				cavern[0], cavern[1], cavern[2], cavern[3], cavern[4], cavern[5]);
		check(cavern[0].equals("minecraft:lush_caves") || cavern[0].equals("minecraft:warm_ocean"), "a frozen world's caverns should be lush caves (or an island in its buried sea): " + cavern[0]);
		check((int) cavern[1] > 40 && (int) cavern[2] > 10 && (int) cavern[3] > 0 && (int) cavern[4] > 0, "a frozen world's caverns should be green, wooded and lit: " + java.util.Arrays.toString(cavern));
		context.runOnClient(mc -> mc.gui.hud.getChat().clearMessages(false));
		context.waitTicks(2);
		context.takeScreenshot("phase6c4-frozen-cavern-" + body.name().toLowerCase(java.util.Locale.ROOT));
		command(server, "effect clear @p");
	}

	/** The test world's first frozen world. */
	private static BodySpec firstFrozen(Universe universe) {
		BodySpec body = universe.bodies().stream().filter(b -> b.kind() == BodySpec.Kind.PLANET && universe.type(b) == dev.outercraft.universe.PlanetType.FROZEN).findFirst()
				.orElse(null);
		check(body != null, "the test world should have a frozen world");
		return body;
	}

	/**
	 * 6c.4 milestone 4: a frozen world's buried sea, round the middle of the face with its basin: the
	 * game's warm ocean there, with its reef (coral, kelp, seagrass) and chests of sunken treasure (the
	 * game's buried treasure, with a Heart of the Sea) on its floor; and the ocean monument in the
	 * basin, built at the sea's depth (its prismarine and gold, its elder guardians), with no water over
	 * the sea's line (the game's own sea level would have put water up through the crust over it).
	 * Down there it is warm: a player swimming in the sea does not freeze. A screenshot of the monument
	 * across the sea.
	 */
	private static void checkFrozenDepths(ClientGameTestContext context, TestServerContext server, TestServerConnection connection, Universe universe) {
		BodySpec body = firstFrozen(universe);
		dev.outercraft.worldgen.FrozenCaverns caverns = dev.outercraft.worldgen.FrozenCaverns.of(body);
		CubeFace face = caverns.basinFace();
		FaceTransform plot = body.faceTransform(face);
		dev.outercraft.worldgen.BuriedMonuments.Site site = dev.outercraft.worldgen.BuriedMonuments.site(body, face, 0, 0);
		check(site != null, body.name() + " should have a monument in its buried sea's basin");
		int waterY = plot.originY() + caverns.topWaterCell();
		int mx = plot.originX() + site.x(), mz = plot.originZ() + site.z(), base = plot.originY() + site.baseCell();
		String name = body.name().toLowerCase(java.util.Locale.ROOT);

		server.runOnServer(OuterCraftClientGameTest::letPlayerHover);
		command(server, "gamemode creative @p");
		command(server, "effect give @p night_vision 120 0 true");
		// Over the sea, looking back across at the monument.
		teleport(server, mx + 44.5, waterY + 5, mz + 0.5, 90, 12);
		settle(context, connection);
		context.waitTicks(40);
		Object[] monument = server.computeOnServer(s -> {
			ServerLevel level = s.overworld();
			int prismarine = 0, gold = 0, waterOver = 0;

			for (int x = mx - 29; x <= mx + 29; x++) {
				for (int z = mz - 29; z <= mz + 29; z++) {
					for (int y = base; y <= waterY; y++) {
						BlockState state = level.getBlockState(new BlockPos(x, y, z));
						prismarine += state.is(Blocks.PRISMARINE) || state.is(Blocks.PRISMARINE_BRICKS) || state.is(Blocks.DARK_PRISMARINE) || state.is(Blocks.SEA_LANTERN) ? 1 : 0;
						gold += state.is(Blocks.GOLD_BLOCK) ? 1 : 0;
					}

					// Still water: the game's water box would fill the space up to its sea level; a spring in the ceiling only sends falls down.
					for (int y = waterY + 1; y <= waterY + 12; y++) {
						net.minecraft.world.level.material.FluidState fluid = level.getFluidState(new BlockPos(x, y, z));
						waterOver += fluid.is(net.minecraft.tags.FluidTags.WATER) && fluid.isSource() ? 1 : 0;
					}
				}
			}

			int elders = level.getEntitiesOfClass(net.minecraft.world.entity.monster.ElderGuardian.class,
					new net.minecraft.world.phys.AABB(mx - 40, base - 10, mz - 40, mx + 40, waterY + 10, mz + 40)).size();
			return new Object[] {level.getBiome(new BlockPos(mx + 44, waterY - 4, mz)).getRegisteredName(), prismarine, gold, waterOver, elders};
		});
		OuterCraft.LOGGER.info("{}'s buried sea on its {} face (water to {}): biome {}; a monument at {} {} from {} up: {} prismarine, {} gold, {} still water over the sea's line, {} elder guardians",
				body.name(), face, waterY, monument[0], mx, mz, base, monument[1], monument[2], monument[3], monument[4]);
		check("minecraft:warm_ocean".equals(monument[0]), body.name() + "'s buried sea should be warm ocean: " + monument[0]);
		check((int) monument[1] > 2000 && (int) monument[2] >= 4, body.name() + "'s buried sea should hold an ocean monument: " + java.util.Arrays.toString(monument));
		check((int) monument[3] <= 4, "a buried monument should put no still water above its sea's line (a spring or two aside): " + monument[3]);
		check((int) monument[4] >= 1, "a buried monument should have its elder guardians: " + monument[4]);
		// Down here the far end of the sea fades into a dark haze, not daylight.
		float[] dark = context.computeOnClient(mc -> {
			float[] haze = dev.outercraft.client.render.Haze.distances(mc.level, mc.gameRenderer.mainCamera());
			return new float[] {dev.outercraft.client.render.Haze.depths(mc.level, mc.gameRenderer.mainCamera()), haze == null ? -1 : haze[1]};
		});
		OuterCraft.LOGGER.info("Over {}'s buried sea: depths {}, hazed out from {} blocks", body.name(), dark[0], dark[1]);
		check(dark[0] == 1 && dark[1] > 0 && dark[1] <= dev.outercraft.client.render.Haze.DEPTHS_END + 1, "deep in a frozen world the far end of its sea should fade into a dark haze: "
				+ java.util.Arrays.toString(dark));
		context.runOnClient(mc -> mc.gui.hud.getChat().clearMessages(false));
		context.waitTicks(2);
		context.takeScreenshot("phase6c4-frozen-monument-" + name);

		// Its floor round about: the reef, and the sunken treasure (looked for in the chunks round the monument).
		int[] floor = server.computeOnServer(s -> {
			ServerLevel level = s.overworld();
			ServerPlayer player = s.getPlayerList().getPlayers().get(0);
			int coral = 0, kelp = 0, seagrass = 0, pickles = 0, chests = 0, hearts = 0, due = 0;

			for (int cx = (mx - 96) >> 4; cx <= (mx + 96) >> 4; cx++) {
				for (int cz = (mz - 96) >> 4; cz <= (mz + 96) >> 4; cz++) {
					net.minecraft.world.level.chunk.LevelChunk chunk = level.getChunk(cx, cz);
					// Treasure is a roll in each chunk: where it came up over a floor of sand, gravel or clay, in warm ocean (the
					// biome at the floor; deep down it can be the caverns') three or more blocks deep, a chest is due.
					int[] spot = dev.outercraft.worldgen.UniverseChunkGenerator.treasureSpot(body, cx, cz);

					if (spot != null) {
						int floorY = waterY;

						while (floorY > base - 40 && (level.getBlockState(new BlockPos(spot[0], floorY, spot[1])).is(Blocks.WATER) || level.getBlockState(new BlockPos(spot[0], floorY, spot[1])).is(Blocks.CHEST))) {
							floorY--;
						}

						BlockState bed = level.getBlockState(new BlockPos(spot[0], floorY, spot[1]));

						if (floorY < waterY && waterY - floorY >= 3 && (bed.is(Blocks.SAND) || bed.is(Blocks.GRAVEL) || bed.is(Blocks.CLAY))
								&& level.getBiome(new BlockPos(spot[0], floorY + 1, spot[1])).is(net.minecraft.world.level.biome.Biomes.WARM_OCEAN)) {
							due++;
						}
					}

					for (net.minecraft.world.level.block.entity.BlockEntity entity : java.util.List.copyOf(chunk.getBlockEntities().values())) {
						if (entity instanceof net.minecraft.world.level.block.entity.ChestBlockEntity chest && entity.getBlockPos().getY() <= waterY
								&& net.minecraft.world.level.storage.loot.BuiltInLootTables.BURIED_TREASURE.equals(chest.getLootTable())) {
							chests++;
							chest.unpackLootTable(player);

							for (int i = 0; i < chest.getContainerSize(); i++) {
								hearts += chest.getItem(i).is(net.minecraft.world.item.Items.HEART_OF_THE_SEA) ? 1 : 0;
							}
						}
					}
				}
			}

			for (int x = mx - 96; x <= mx + 96; x++) {
				for (int z = mz - 96; z <= mz + 96; z++) {
					for (int y = base - 12; y < waterY; y++) {
						BlockState state = level.getBlockState(new BlockPos(x, y, z));
						coral += state.is(net.minecraft.tags.BlockTags.CORAL_BLOCKS) ? 1 : 0;
						kelp += state.is(Blocks.KELP) || state.is(Blocks.KELP_PLANT) ? 1 : 0;
						seagrass += state.is(Blocks.SEAGRASS) || state.is(Blocks.TALL_SEAGRASS) ? 1 : 0;
						pickles += state.is(Blocks.SEA_PICKLE) ? 1 : 0;
					}
				}
			}

			return new int[] {coral, kelp, seagrass, pickles, chests, hearts, due};
		});
		OuterCraft.LOGGER.info("{}'s buried sea floor within 96 blocks of its monument: {} coral blocks, {} kelp, {} seagrass, {} sea pickles; {} chests of sunken treasure ({} due where it rolled), {} Hearts of the Sea",
				body.name(), floor[0], floor[1], floor[2], floor[3], floor[4], floor[6], floor[5]);
		check(floor[0] > 20 && floor[1] > 20 && floor[2] > 20, body.name() + "'s buried sea should have a reef: " + java.util.Arrays.toString(floor));
		// Whether any is near depends on the rolls: where one came up over deep sea there should be a chest; every chest has its Heart of the Sea.
		check((floor[6] == 0 || floor[4] > 0) && floor[5] == floor[4], body.name() + "'s buried sea should have sunken treasure where it rolled, each with a Heart of the Sea: " + java.util.Arrays.toString(floor));

		// Warm down here: swimming in the sea, a player does not freeze.
		command(server, "gamemode survival @p");
		teleport(server, mx + 44.5, waterY - 3, mz + 0.5, 90, 0);
		context.waitTicks(10);
		server.runOnServer(s -> s.getPlayerList().getPlayers().get(0).setTicksFrozen(0));
		context.waitTicks(100);
		int frozen = server.computeOnServer(s -> s.getPlayerList().getPlayers().get(0).getTicksFrozen());
		OuterCraft.LOGGER.info("Swimming in {}'s buried sea for 5 seconds: frozen {}", body.name(), frozen);
		check(frozen == 0, "a frozen world's depths should be warm: frozen " + frozen);
		command(server, "gamemode creative @p");
		command(server, "effect clear @p");
	}

	/**
	 * 6c.4 milestone 4: up on a frozen world's ice. In a thunderstorm a blizzard closes in, snow blows
	 * past, and its wind pushes a player standing in it along; in full leather the cold is kept out.
	 * Bare, the cold freezes a player (about 30 seconds to frozen through) and once frozen through it
	 * hurts; a campfire beside them thaws them. A screenshot of the blizzard.
	 */
	private static void checkBlizzardAndCold(ClientGameTestContext context, TestServerContext server, TestServerConnection connection, Universe universe) {
		BodySpec body = firstFrozen(universe);
		FaceTransform plot = body.faceTransform(dev.outercraft.worldgen.FrozenCaverns.of(body).basinFace());
		int x = plot.originX(), z = plot.originZ() - 60;
		String name = body.name().toLowerCase(java.util.Locale.ROOT);
		int y = server.computeOnServer(s -> {
			s.overworld().getChunk(x >> 4, z >> 4);
			return s.overworld().getHeight(net.minecraft.world.level.levelgen.Heightmap.Types.MOTION_BLOCKING, x, z);
		});

		command(server, "weather clear");
		command(server, "gamemode survival @p");
		server.runOnServer(s -> dress(s.getPlayerList().getPlayers().get(0), true));
		teleport(server, x + 0.5, y, z + 0.5, 0, 5);
		settle(context, connection);
		context.waitTicks(20);
		float[] calm = context.computeOnClient(mc -> dev.outercraft.client.render.Haze.distances(mc.level, mc.gameRenderer.mainCamera()));
		int calmParticles = context.computeOnClient(OuterCraftClientGameTest::particleCount);
		command(server, "weather thunder");
		context.waitTicks(160);
		float[] storm = context.computeOnClient(mc -> dev.outercraft.client.render.Haze.distances(mc.level, mc.gameRenderer.mainCamera()));
		int stormParticles = context.computeOnClient(OuterCraftClientGameTest::particleCount);
		double[] before = context.computeOnClient(mc -> new double[] {mc.player.getX(), mc.player.getZ()});
		context.waitTicks(60);
		double[] after = context.computeOnClient(mc -> new double[] {mc.player.getX(), mc.player.getZ()});
		double drift = Math.hypot(after[0] - before[0], after[1] - before[1]);
		int frozenInLeather = server.computeOnServer(s -> s.getPlayerList().getPlayers().get(0).getTicksFrozen());
		context.runOnClient(mc -> mc.gui.hud.getChat().clearMessages(false));
		context.takeScreenshot("phase6c4-frozen-blizzard-" + name);
		command(server, "weather clear");
		OuterCraft.LOGGER.info("{}: calm {}, in a blizzard from {} to {} blocks; particles {} calm, {} in the storm; blown {} blocks in 3 seconds; frozen {} in leather", body.name(),
				java.util.Arrays.toString(calm), storm == null ? "-" : storm[0], storm == null ? "-" : storm[1], calmParticles, stormParticles, drift, frozenInLeather);
		check(calm == null, body.name() + " should have clear air in fair weather: " + java.util.Arrays.toString(calm));
		check(storm != null && storm[1] < 80, body.name() + " should have a blizzard in a thunderstorm: " + java.util.Arrays.toString(storm));
		check(stormParticles - calmParticles > 500, body.name() + "'s blizzard should blow snow past: particles " + calmParticles + " calm, " + stormParticles + " in the storm");
		check(drift > 1 && drift < 8, "a blizzard's wind should push a player along a little: " + drift + " blocks in 3 seconds");
		check(frozenInLeather == 0, "full leather should keep the cold out: frozen " + frozenInLeather);
		context.waitTicks(100);

		// Bare: freezing, then hurting once frozen through, then thawing by a campfire.
		server.runOnServer(s -> {
			ServerPlayer player = s.getPlayerList().getPlayers().get(0);
			dress(player, false);
			player.setTicksFrozen(0);
		});
		context.waitTicks(200);
		int frozen = server.computeOnServer(s -> s.getPlayerList().getPlayers().get(0).getTicksFrozen());
		server.runOnServer(s -> {
			ServerPlayer player = s.getPlayerList().getPlayers().get(0);
			player.setTicksFrozen(player.getTicksRequiredToFreeze() + 2);
			player.setHealth(20);
			// Hungry enough not to heal, which a well-fed player does faster than the cold hurts.
			player.getFoodData().setFoodLevel(10);
			player.getFoodData().setSaturation(0);
		});
		context.waitTicks(85);
		float health = server.computeOnServer(s -> s.getPlayerList().getPlayers().get(0).getHealth());
		BlockPos fire = server.computeOnServer(s -> s.getPlayerList().getPlayers().get(0).blockPosition().east(2));
		server.runOnServer(s -> s.overworld().setBlock(fire, Blocks.CAMPFIRE.defaultBlockState(), 3));
		context.waitTicks(60);
		int thawed = server.computeOnServer(s -> s.getPlayerList().getPlayers().get(0).getTicksFrozen());
		OuterCraft.LOGGER.info("{}, bare: frozen {} after 10 seconds; frozen through, health {} after 4 seconds; by a campfire, frozen {} after 3 seconds", body.name(), frozen, health,
				thawed);
		check(frozen > 25 && frozen < 75, "bare on a frozen world's ice, a player should freeze through in about 30 seconds: frozen " + frozen + " after 10");
		check(health < 20, "frozen through, the cold should hurt: health " + health);
		check(thawed < 100, "a campfire should thaw a freezing player: frozen " + thawed);
		server.runOnServer(s -> {
			s.overworld().setBlock(fire, Blocks.AIR.defaultBlockState(), 3);
			ServerPlayer player = s.getPlayerList().getPlayers().get(0);
			player.setTicksFrozen(0);
			player.setHealth(20);
			player.getFoodData().setFoodLevel(20);
		});
		command(server, "gamemode creative @p");
		server.runOnServer(OuterCraftClientGameTest::letPlayerHover);
	}

	/**
	 * 6c.4 milestone 5: what a gas giant gives. Its islands hold ore by their band (copper, gold and
	 * redstone in the belts, lapis and diamonds in the blue ice, gilded blackstone and ancient debris
	 * over the lava); the outer layer of its rocky core has veins of raw iron and gold and plenty of
	 * deep ore. Squid and glow squid come round a player down in its gas, swim there without falling or
	 * running out of air. Screenshots of a room cut in the core and of squid in the gas.
	 */
	private static void checkGasGiantRewards(ClientGameTestContext context, TestServerContext server, TestServerConnection connection, Universe universe) {
		BodySpec body = universe.bodies().stream().filter(b -> b.kind() == BodySpec.Kind.PLANET && universe.type(b) == dev.outercraft.universe.PlanetType.GAS_GIANT).findFirst()
				.orElse(null);
		check(body != null, "the test world should have a gas giant");
		dev.outercraft.worldgen.GiantClouds clouds = dev.outercraft.worldgen.GiantClouds.of(body);
		FaceTransform top = body.faceTransform(CubeFace.POS_Y);
		String name = body.name().toLowerCase(java.util.Locale.ROOT);
		int ox = top.originX(), oy = top.originY(), oz = top.originZ();

		// The islands round the middle of the top face.
		int[] islands = server.computeOnServer(s -> {
			ServerLevel level = s.overworld();
			int belts = 0, ice = 0, gilded = 0, debris = 0, island = 0;

			for (int x = ox - 64; x < ox + 64; x++) {
				for (int z = oz - 64; z < oz + 64; z++) {
					for (int ly = clouds.seaTop(); ly < clouds.deckBase(); ly++) {
						BlockState state = level.getBlockState(new BlockPos(x, oy + ly, z));

						if (state.isAir() || state.is(Blocks.LAVA)) {
							continue;
						}

						island++;
						belts += state.is(Blocks.COPPER_ORE) || state.is(Blocks.GOLD_ORE) || state.is(Blocks.REDSTONE_ORE) ? 1 : 0;
						ice += state.is(Blocks.LAPIS_ORE) || state.is(Blocks.DIAMOND_ORE) ? 1 : 0;
						gilded += state.is(Blocks.GILDED_BLACKSTONE) ? 1 : 0;
						debris += state.is(Blocks.ANCIENT_DEBRIS) ? 1 : 0;
					}
				}
			}

			return new int[] {island, belts, ice, gilded, debris};
		});
		OuterCraft.LOGGER.info("{}'s islands within 64 blocks of its top face's middle: {} blocks; {} copper, gold and redstone ore; {} lapis and diamond ore; {} gilded blackstone; {} ancient debris",
				body.name(), islands[0], islands[1], islands[2], islands[3], islands[4]);
		check(islands[1] > 0 && islands[2] > 0 && islands[3] > 0 && islands[4] > 0, body.name() + "'s islands should hold ore by their band, and ancient debris deep down: "
				+ java.util.Arrays.toString(islands));

		// The deck's lumpy underside and the clear air under it.
		int[] underside = server.computeOnServer(s -> {
			ServerLevel level = s.overworld();
			int hanging = 0, inTheAir = 0;

			for (int x = ox - 64; x < ox + 64; x++) {
				for (int z = oz - 64; z < oz + 64; z++) {
					for (int ly = clouds.islandTop(); ly < clouds.deckBase(); ly++) {
						BlockState state = level.getBlockState(new BlockPos(x, oy + ly, z));
						hanging += state.is(Blocks.POWDER_SNOW) ? 1 : 0;
						inTheAir += !state.isAir() && !state.is(Blocks.POWDER_SNOW) ? 1 : 0;
					}
				}
			}

			return new int[] {hanging, inTheAir};
		});
		OuterCraft.LOGGER.info("Under {}'s deck within 64 blocks of its top face's middle: {} powder snow hanging below its base, {} other blocks in the clear air", body.name(),
				underside[0], underside[1]);
		check(underside[0] > 0 && underside[1] == 0, body.name() + "'s deck should hang in lumps over clear air: " + java.util.Arrays.toString(underside));
		server.runOnServer(OuterCraftClientGameTest::letPlayerHover);
		command(server, "gamemode creative @p");
		teleport(server, ox + 0.5, oy + clouds.islandTop() - 3, oz + 0.5, 0, -20);
		settle(context, connection);
		context.runOnClient(mc -> mc.gui.hud.getChat().clearMessages(false));
		context.waitTicks(10);
		context.takeScreenshot("phase6c5-giant-deck-underside-" + name);

		// The core's rich outer layer under the middle of the top face, and a room cut in it.
		int[] core = server.computeOnServer(s -> {
			ServerLevel level = s.overworld();
			int iron = 0, gold = 0, diamonds = 0, debris = 0, lava = 0;

			for (int x = ox - 40; x < ox + 40; x++) {
				for (int z = oz - 40; z < oz + 40; z++) {
					for (int ly = clouds.rockTop() - dev.outercraft.worldgen.GiantClouds.RICH_LAYER; ly < clouds.rockTop(); ly++) {
						BlockState state = level.getBlockState(new BlockPos(x, oy + ly, z));
						iron += state.is(Blocks.RAW_IRON_BLOCK) ? 1 : 0;
						gold += state.is(Blocks.RAW_GOLD_BLOCK) ? 1 : 0;
						diamonds += state.is(Blocks.DEEPSLATE_DIAMOND_ORE) ? 1 : 0;
						debris += state.is(Blocks.ANCIENT_DEBRIS) ? 1 : 0;
						lava += state.is(Blocks.LAVA) ? 1 : 0;
					}
				}
			}

			return new int[] {iron, gold, diamonds, debris, lava};
		});
		OuterCraft.LOGGER.info("{}'s core within 40 blocks of the middle of its top face: {} raw iron blocks, {} raw gold blocks, {} diamond ore, {} ancient debris, {} lava in caves",
				body.name(), core[0], core[1], core[2], core[3], core[4]);
		check(core[0] > 0 && core[1] > 0 && core[2] > 0 && core[3] > 0, body.name() + "'s core should be rich in metal: " + java.util.Arrays.toString(core));
		check(core[4] > 0, body.name() + "'s core should have caves of lava: " + core[4]);

		// The deep islands' roots, standing in the lava sea down to the core (within the top face's wedge there).
		int reach = clouds.rockTop() - 2;
		int[] roots = server.computeOnServer(s -> {
			ServerLevel level = s.overworld();
			int columns = 0, whole = 0, nearX = Integer.MIN_VALUE, nearZ = 0;

			for (int x = ox - reach; x < ox + reach; x++) {
				for (int z = oz - reach; z < oz + reach; z++) {
					boolean any = false, all = true;

					for (int ly = clouds.rockTop(); ly < clouds.seaTop(); ly++) {
						boolean rock = !level.getBlockState(new BlockPos(x, oy + ly, z)).is(Blocks.LAVA);
						any |= rock;
						all &= rock;
					}

					columns += any ? 1 : 0;
					whole += all ? 1 : 0;

					if (all && (nearX == Integer.MIN_VALUE || Math.abs(x - ox) + Math.abs(z - oz) < Math.abs(nearX - ox) + Math.abs(nearZ - oz))) {
						nearX = x;
						nearZ = z;
					}
				}
			}

			return new int[] {columns, whole, nearX, nearZ};
		});
		OuterCraft.LOGGER.info("{}'s lava sea within {} blocks of the middle of its top face: rock in {} columns, through the whole sea in {}", body.name(), reach, roots[0], roots[1]);
		check(roots[1] > 0, body.name() + "'s deep islands should have roots through the lava sea to the core: " + java.util.Arrays.toString(roots));
		// A root from beside it, over the lava.
		teleport(server, roots[2] + 14.5, oy + clouds.seaTop() + 6, roots[3] + 0.5, 90, 25);
		settle(context, connection);
		context.runOnClient(mc -> mc.gui.hud.getChat().clearMessages(false));
		context.waitTicks(10);
		context.takeScreenshot("phase6c5-giant-roots-" + name);
		int roomY = oy + clouds.rockTop() - 12;
		server.runOnServer(s -> {
			for (BlockPos pos : BlockPos.betweenClosed(ox - 6, roomY, oz - 6, ox + 6, roomY + 6, oz + 6)) {
				s.overworld().setBlock(pos, Blocks.AIR.defaultBlockState(), 2);
			}
		});
		server.runOnServer(OuterCraftClientGameTest::letPlayerHover);
		command(server, "gamemode creative @p");
		command(server, "effect give @p night_vision 120 0 true");
		teleport(server, ox + 0.5, roomY + 2, oz - 4.5, 0, 10);
		settle(context, connection);
		context.runOnClient(mc -> mc.gui.hud.getChat().clearMessages(false));
		context.waitTicks(10);
		context.takeScreenshot("phase6c5-giant-core-" + name);

		// Squid in the gas, halfway down the sky.
		command(server, "gamerule spawn_mobs true");
		int skyY = oy + (clouds.seaTop() + clouds.deckBase()) / 2;
		teleport(server, ox + 0.5, skyY, oz + 0.5, 0, 0);
		settle(context, connection);
		context.waitTicks(200);
		Object[] squid = server.computeOnServer(s -> {
			ServerLevel level = s.overworld();
			ServerPlayer player = s.getPlayerList().getPlayers().get(0);
			java.util.List<net.minecraft.world.entity.animal.squid.Squid> found = level.getEntitiesOfClass(net.minecraft.world.entity.animal.squid.Squid.class,
					player.getBoundingBox().inflate(64));
			int glow = 0, short_of_air = 0;
			double[] ys = new double[found.size()];

			for (int i = 0; i < found.size(); i++) {
				glow += found.get(i) instanceof net.minecraft.world.entity.animal.squid.GlowSquid ? 1 : 0;
				short_of_air += found.get(i).getAirSupply() < 280 ? 1 : 0;
				ys[i] = found.get(i).getY();
			}

			return new Object[] {found, glow, short_of_air, ys};
		});
		@SuppressWarnings("unchecked")
		java.util.List<net.minecraft.world.entity.animal.squid.Squid> found = (java.util.List<net.minecraft.world.entity.animal.squid.Squid>) squid[0];
		double[] before = (double[]) squid[3];
		// Looking at the nearest one.
		context.runOnClient(mc -> {
			net.minecraft.world.entity.animal.squid.Squid nearest = mc.level.getEntitiesOfClass(net.minecraft.world.entity.animal.squid.Squid.class,
					mc.player.getBoundingBox().inflate(64)).stream().min(java.util.Comparator.comparingDouble(e -> e.distanceToSqr(mc.player))).orElse(null);

			if (nearest != null) {
				mc.player.lookAt(net.minecraft.commands.arguments.EntityAnchorArgument.Anchor.EYES, nearest.position());
			}

			mc.gui.hud.getChat().clearMessages(false);
		});
		context.waitTicks(40);
		double fell = server.computeOnServer(s -> {
			double most = 0;

			for (int i = 0; i < found.size(); i++) {
				most = Math.max(most, found.get(i).isAlive() ? before[i] - found.get(i).getY() : 0);
			}

			return most;
		});
		boolean alive = server.computeOnServer(s -> found.stream().allMatch(net.minecraft.world.entity.Entity::isAlive));
		context.takeScreenshot("phase6c5-giant-squid-" + name);
		command(server, "gamerule spawn_mobs false");
		command(server, "kill @e[type=minecraft:squid]");
		command(server, "kill @e[type=minecraft:glow_squid]");
		command(server, "effect clear @p");
		OuterCraft.LOGGER.info("In {}'s gas for 10 seconds: {} squid round, {} of them glow squid, {} short of air; in 2 seconds more the most any went down {} blocks, all alive {}",
				body.name(), found.size(), squid[1], squid[2], fell, alive);
		check(found.size() >= 3, body.name() + "'s gas should have squid swimming in it: " + found.size());
		check((int) squid[2] == 0 && alive, "squid should breathe a gas giant's gas: " + squid[2] + " short of air, all alive " + alive);
		check(fell < 6, "squid should swim in a gas giant's gas, not fall: the most any went down in 2 seconds " + fell);

		// Sinking through the deck's powder snow, bare-footed: a column of it, high over the deck, dropped into.
		int snowTop = oy + clouds.deckTop() + 30;
		server.runOnServer(s -> {
			for (BlockPos pos : BlockPos.betweenClosed(ox - 1, snowTop - 24, oz - 1, ox + 1, snowTop, oz + 1)) {
				s.overworld().setBlock(pos, Blocks.POWDER_SNOW.defaultBlockState(), 2);
			}
		});
		command(server, "gamemode survival @p");
		server.runOnServer(s -> dress(s.getPlayerList().getPlayers().get(0), false));
		teleport(server, ox + 0.5, snowTop - 1, oz + 0.5, 0, 0);
		context.waitTicks(10);
		double startY = context.computeOnClient(mc -> mc.player.getY());
		context.waitTicks(20);
		double sank = startY - context.computeOnClient(mc -> mc.player.getY());
		server.runOnServer(s -> {
			for (BlockPos pos : BlockPos.betweenClosed(ox - 1, snowTop - 24, oz - 1, ox + 1, snowTop, oz + 1)) {
				s.overworld().setBlock(pos, Blocks.AIR.defaultBlockState(), 2);
			}

			s.getPlayerList().getPlayers().get(0).setTicksFrozen(0);
		});
		command(server, "gamemode creative @p");
		server.runOnServer(OuterCraftClientGameTest::letPlayerHover);
		OuterCraft.LOGGER.info("Sinking through {}'s powder snow: {} blocks in a second (the game's own powder snow lets a player sink about 2.4 at the usual gravity)", body.name(), sank);
		check(sank > 4.5 && sank < 20, "a gas giant's deck should let a player sink about three times as fast as the game's powder snow: " + sank + " blocks in a second");
	}

	/**
	 * Moves the game's clock on (never back) to {@code lead} ticks before something that happens every
	 * {@code period} ticks at {@code phase} next starts (a geyser's or volcano's eruption), and tells the
	 * client at once.
	 */
	/**
	 * 6c.4 milestone 7: terraforming an airless icy moon. Plant blocks placed by hand count for nothing;
	 * trees grown from saplings with bone meal (and a little: grass spreading, a crop ripening, bone meal
	 * on grass) give it thin air at 30% (sound carries, the sky turns dark blue, clouds form, and a
	 * player's air runs down slowly), rain from halfway, and air like Cradle's at the end, when animals
	 * come to grass. Then a frozen world terraformed all the way: no cold, and water stays water under
	 * the open sky. Screenshots of the moon at each stage.
	 */
	/** Every valid structure start made in the chunks of one face's square (out to its ground's edge), by name, and how many of them do not fit that face. */
	private static Object[] startsOnFace(ServerLevel level, Universe universe, BodySpec body, CubeFace face) {
		FaceTransform map = body.faceTransform(face);
		int reach = body.halfWidth() + body.terrainAmplitude() + 16;
		var structures = level.registryAccess().lookupOrThrow(Registries.STRUCTURE);
		java.util.Map<String, Integer> kinds = new java.util.TreeMap<>();
		int misfits = 0;

		for (int cx = (map.originX() - reach) >> 4; cx <= (map.originX() + reach) >> 4; cx++) {
			for (int cz = (map.originZ() - reach) >> 4; cz <= (map.originZ() + reach) >> 4; cz++) {
				var chunk = level.getChunk(cx, cz, net.minecraft.world.level.chunk.status.ChunkStatus.STRUCTURE_STARTS, true);

				for (var entry : chunk.getAllStarts().entrySet()) {
					if (entry.getValue().isValid()) {
						kinds.merge(structures.getKey(entry.getKey()).getPath(), 1, Integer::sum);

						for (var piece : entry.getValue().getPieces()) {
							var box = piece.getBoundingBox();

							if (!dev.outercraft.worldgen.FacedStructures.fits(universe, box)) {
								misfits++;
								OuterCraft.LOGGER.warn("A piece of {} on {}'s {} face does not fit it: {}, local to the face {} {} {} to {} {} {}", structures.getKey(entry.getKey()),
										body.name(), face, box, box.minX() - map.originX(), box.minY() - map.originY(), box.minZ() - map.originZ(), box.maxX() - map.originX(),
										box.maxY() - map.originY(), box.maxZ() - map.originZ());
							}
						}
					}
				}
			}
		}

		return new Object[] {kinds, misfits};
	}

	/**
	 * 6e milestone 1, in the world of seed {@link #HOTHOUSE_SEED}: the structures started on each kind of
	 * world in it, none on a gas giant, and the game's own ocean monuments in an ocean world's deep seas
	 * standing on the sea floor (its base no more than a little above it, its top under the water).
	 */
	private static void checkOtherWorldsStructures(TestServerContext server, Universe universe) {
		for (BodySpec body : universe.bodies()) {
			var type = universe.type(body);

			if (type == null || body.halfWidth() > 400) {
				continue;
			}

			java.util.Map<String, Integer> all = new java.util.TreeMap<>();
			int misfits = 0;

			for (CubeFace face : CubeFace.values()) {
				Object[] starts = server.computeOnServer(s -> startsOnFace(s.overworld(), universe, body, face));
				@SuppressWarnings("unchecked")
				java.util.Map<String, Integer> kinds = (java.util.Map<String, Integer>) starts[0];
				kinds.forEach((kind, n) -> all.merge(kind, n, Integer::sum));
				misfits += (int) starts[1];
			}

			OuterCraft.LOGGER.info("Structures started on {} ({}): {}; {} pieces not fitting their face", body.name(), type, all, misfits);
			check(misfits == 0, misfits + " structure pieces on " + body.name() + " do not fit their face");
			check(type != dev.outercraft.universe.PlanetType.GAS_GIANT || all.isEmpty(), "a gas giant should have none of the game's structures: " + all);

			if (type == dev.outercraft.universe.PlanetType.OCEAN) {
				int[] monuments = server.computeOnServer(s -> {
					ServerLevel level = s.overworld();
					var monument = level.registryAccess().lookupOrThrow(Registries.STRUCTURE).getValueOrThrow(net.minecraft.world.level.levelgen.structure.BuiltinStructures.OCEAN_MONUMENT);
					int found = 0, wrong = 0;

					for (CubeFace face : CubeFace.values()) {
						FaceTransform map = body.faceTransform(face);
						int reach = body.halfWidth();

						for (int cx = (map.originX() - reach) >> 4; cx <= (map.originX() + reach) >> 4; cx++) {
							for (int cz = (map.originZ() - reach) >> 4; cz <= (map.originZ() + reach) >> 4; cz++) {
								var start = level.getChunk(cx, cz, net.minecraft.world.level.chunk.status.ChunkStatus.STRUCTURE_STARTS, true).getStartForStructure(monument);

								if (start != null && start.isValid()) {
									var box = start.getBoundingBox();
									int floor = level.getChunkSource().getGenerator().getBaseHeight(box.getCenter().getX(), box.getCenter().getZ(),
											net.minecraft.world.level.levelgen.Heightmap.Types.OCEAN_FLOOR_WG, level, level.getChunkSource().randomState());
									found++;
									OuterCraft.LOGGER.info("An ocean monument on {}'s {} face: base {}, top {}, sea floor under its middle {}", body.name(), face, box.minY(), box.maxY(), floor);

									if (floor > box.minY() + 6 || box.maxY() >= level.getSeaLevel()) {
										wrong++;
									}
								}
							}
						}
					}

					return new int[] {found, wrong};
				});
				OuterCraft.LOGGER.info("Ocean monuments on {}: {}", body.name(), monuments[0]);
				check(monuments[0] > 0, body.name() + ", an ocean world, should have ocean monuments");
				check(monuments[1] == 0, monuments[1] + " of " + monuments[0] + " ocean monuments on " + body.name() + " are buried or stand out of the sea");
			}
		}
	}

	/**
	 * 6e milestone 4: alien structures. Each kind is found somewhere in the system by the game's own
	 * locating (outposts only on airless bodies), fits its face, and holds its chests' loot (the end
	 * city's in ships and monoliths, supplies in outposts); inside an outpost on its airless moon the
	 * air is breathable and the player loses none, outside it they do. Screenshots of each.
	 */
	private static void checkAlienStructures(ClientGameTestContext context, TestServerContext server, TestServerConnection connection, Universe universe) {
		java.util.Map<String, Integer> all = new java.util.TreeMap<>();

		for (BodySpec body : universe.bodies()) {
			if (universe.type(body) == null || body.halfWidth() > 400) {
				continue;
			}

			for (CubeFace face : CubeFace.values()) {
				Object[] starts = server.computeOnServer(s -> startsOnFace(s.overworld(), universe, body, face));
				@SuppressWarnings("unchecked")
				java.util.Map<String, Integer> kinds = (java.util.Map<String, Integer>) starts[0];
				kinds.forEach((kind, n) -> {
					if (kind.equals("crashed_ship") || kind.equals("monolith") || kind.equals("alien_outpost")) {
						all.merge(kind + " on " + body.name() + " (" + universe.type(body) + ")", n, Integer::sum);
					}
				});
				check((int) starts[1] == 0, "structures on " + body.name() + " should fit their faces");
			}
		}

		OuterCraft.LOGGER.info("Alien structures started: {}", all);
		command(server, "gamemode creative @p");
		server.runOnServer(OuterCraftClientGameTest::letPlayerHover);
		command(server, "weather clear");

		for (String kind : new String[] {"crashed_ship", "monolith", "alien_outpost"}) {
			// The first of this kind on any face of any body, by the game's locating from each face's middle.
			BlockPos found = null;
			BodySpec on = null;

			for (BodySpec body : universe.bodies()) {
				if (universe.type(body) == null || found != null) {
					continue;
				}

				for (CubeFace face : CubeFace.values()) {
					FaceTransform map = body.faceTransform(face);
					BlockPos at = server.computeOnServer(s -> {
						ServerLevel level = s.overworld();
						var structures = level.registryAccess().lookupOrThrow(Registries.STRUCTURE);
						var holder = structures.getOrThrow(ResourceKey.create(Registries.STRUCTURE, OuterCraft.id(kind)));
						var nearest = level.getChunkSource().getGenerator().findNearestMapStructure(level, net.minecraft.core.HolderSet.direct(holder),
								new BlockPos(map.originX(), PlotLayout.SURFACE_Y, map.originZ()), 1, false);
						return nearest == null ? null : nearest.getFirst();
					});

					if (at != null && universe.bodyAt(at.getX(), at.getZ()) == body) {
						found = at;
						on = body;
						break;
					}
				}
			}

			check(found != null, "there should be a " + kind + " somewhere in the system: " + all);
			BlockPos start = found;
			BodySpec body = on;
			teleport(server, start.getX() + 0.5, PlotLayout.SURFACE_Y + 40, start.getZ() + 0.5, 0, 90);
			settle(context, connection);
			command(server, "execute as @p at @s run oc time until noon");
			context.waitTicks(5);
			outOfShadow(context, server, universe, body);
			// Its box, its own frame's origin, and its chests' loot.
			Object[] seen = server.computeOnServer(s -> {
				ServerLevel level = s.overworld();
				var structure = level.registryAccess().lookupOrThrow(Registries.STRUCTURE).getValueOrThrow(ResourceKey.create(Registries.STRUCTURE, OuterCraft.id(kind)));
				var startHere = level.getChunk(start.getX() >> 4, start.getZ() >> 4).getStartForStructure(structure);
				var box = startHere.getBoundingBox();

				// Every chunk it reaches built, so its blocks are all there.
				for (int cx = box.minX() >> 4; cx <= box.maxX() >> 4; cx++) {
					for (int cz = box.minZ() >> 4; cz <= box.maxZ() >> 4; cz++) {
						level.getChunk(cx, cz);
					}
				}

				int endCity = 0, supplies = 0, stronghold = 0;

				for (BlockPos pos : BlockPos.betweenClosed(box.minX(), box.minY(), box.minZ(), box.maxX(), box.maxY(), box.maxZ())) {
					if (level.getBlockEntity(pos) instanceof net.minecraft.world.level.block.entity.ChestBlockEntity chest && chest.getLootTable() != null) {
						if (chest.getLootTable().equals(net.minecraft.world.level.storage.loot.BuiltInLootTables.END_CITY_TREASURE)) {
							endCity++;
						} else if (chest.getLootTable().identifier().getPath().startsWith("chests/stronghold")) {
							stronghold++;
						} else if (chest.getLootTable().equals(dev.outercraft.worldgen.alien.AlienBlueprints.OUTPOST_SUPPLIES)) {
							supplies++;
						}
					}
				}

				var piece = (dev.outercraft.worldgen.alien.AlienPiece) startHere.getPieces().getFirst();
				BlockPos origin = piece.origin();
				boolean hidden = level.getBlockEntity(piece.place(new BlockPos(0, 19, 0))) instanceof net.minecraft.world.level.block.entity.ChestBlockEntity;
				return new Object[] {box, origin, endCity, supplies, dev.outercraft.worldgen.FacedStructures.fits(universe, box), stronghold, hidden};
			});
			OuterCraft.LOGGER.info("A {} on {} ({}): box {}, origin {}, {} chests of the end city's loot, {} of supplies, fits its face {}", kind, body.name(), universe.type(body), seen[0],
					seen[1], seen[2], seen[3], seen[4]);
			check((boolean) seen[4], "the " + kind + " should fit its face");
			check(kind.equals("alien_outpost") ? (int) seen[3] >= 1 : (int) seen[2] >= 1, "the " + kind + " should hold its loot: " + java.util.Arrays.toString(seen));

			if (kind.equals("monolith")) {
				check((int) seen[5] == 2, "the monolith's chamber should hold a stronghold's loot: " + java.util.Arrays.toString(seen));
				check((boolean) seen[6] && (int) seen[2] == 1, "the monolith's pillar should have the end city's loot sealed in it: " + java.util.Arrays.toString(seen));
			}
			BlockPos origin = (BlockPos) seen[1];

			if (!kind.equals("alien_outpost")) {
				var box = (net.minecraft.world.level.levelgen.structure.BoundingBox) seen[0];
				teleport(server, box.getCenter().getX() + 0.5, box.maxY() + 14, box.minZ() - 10.5, 0, 40);
				settle(context, connection);
				context.runOnClient(mc -> mc.gui.hud.getChat().clearMessages(false));
				context.waitTicks(2);
				context.takeScreenshot("phase6e-" + kind.replace('_', '-'));

				if (kind.equals("monolith")) {
					// Its hidden way down: marked stone flush with the ground a couple of blocks from the pillar, a ladder under it all the way to the chamber's floor.
					Object[] shaft = server.computeOnServer(s -> {
						ServerLevel level = s.overworld();
						var structure = level.registryAccess().lookupOrThrow(Registries.STRUCTURE).getValueOrThrow(ResourceKey.create(Registries.STRUCTURE, OuterCraft.id(kind)));
						var piece = (dev.outercraft.worldgen.alien.AlienPiece) level.getChunk(start.getX() >> 4, start.getZ() >> 4).getStartForStructure(structure).getPieces().getFirst();
						int ladders = 0;

						for (int y = -11; y <= -2; y++) {
							if (level.getBlockState(piece.place(new BlockPos(4, y, 0))).is(net.minecraft.world.level.block.Blocks.LADDER)) {
								ladders++;
							}
						}

						return new Object[] {level.getBlockState(piece.place(new BlockPos(4, -1, 0))), ladders, piece.place(new BlockPos(4, -3, 0))};
					});
					OuterCraft.LOGGER.info("The monolith's way down: {} over it, {} of its 10 ladders", shaft[0], shaft[1]);
					check(((net.minecraft.world.level.block.state.BlockState) shaft[0]).is(net.minecraft.world.level.block.Blocks.CHISELED_POLISHED_BLACKSTONE),
							"the monolith's ladder should be hidden under chiseled blackstone: " + shaft[0]);
					check((int) shaft[1] == 10, "the monolith's ladder should go all the way down: " + shaft[1]);
					BlockPos inShaft = (BlockPos) shaft[2];
					teleport(server, inShaft.getX() + 0.5, inShaft.getY(), inShaft.getZ() + 0.5, 0, 90);
					settle(context, connection);
					context.runOnClient(mc -> mc.gui.hud.getChat().clearMessages(false));
					context.waitTicks(2);
					context.takeScreenshot("phase6e-monolith-ladder");
				}

				continue;
			}

			// Inside the outpost: its own air.
			check(server.computeOnServer(s -> dev.outercraft.environment.LocalAir.air(body)) == dev.outercraft.universe.PlanetType.Air.NONE, "an outpost should be on an airless body");
			teleport(server, origin.getX() + 0.5, origin.getY(), origin.getZ() + 0.5, 180, 10);
			settle(context, connection);
			command(server, "gamemode survival @p");
			context.waitTicks(20);
			Object[] room = roomAroundPlayer(server);
			int inside = airUsed(context, server, 40);
			context.runOnClient(mc -> mc.gui.hud.getChat().clearMessages(false));
			context.waitTicks(2);
			context.takeScreenshot("phase6e-alien-outpost-inside");
			command(server, "gamemode creative @p");
			OuterCraft.LOGGER.info("Inside the outpost: room {}, {} air used in 40 ticks", room == null ? "none" : java.util.Arrays.toString(room), inside);
			check(room != null && room[3] == dev.outercraft.universe.PlanetType.Air.BREATHABLE, "an outpost's dome should be a sealed room with breathable air: "
					+ (room == null ? null : java.util.Arrays.toString(room)));
			check(inside <= 0, "the player should lose no air inside the outpost: " + inside);
			server.runOnServer(s -> s.getPlayerList().getPlayers().get(0).setAirSupply(300));
			teleport(server, origin.getX() + 0.5, origin.getY() + 14, origin.getZ() - 22.5, 0, 25);
			settle(context, connection);
			context.runOnClient(mc -> mc.gui.hud.getChat().clearMessages(false));
			context.waitTicks(2);
			context.takeScreenshot("phase6e-alien-outpost");
		}
	}

	/** The sealed room round the player's eyes, on the server: {volume, plants, made, air (or null), leaking}, or null for none. */
	private static Object[] roomAroundPlayer(TestServerContext server) {
		return server.computeOnServer(s -> {
			ServerPlayer player = s.getPlayerList().getPlayers().get(0);
			var room = dev.outercraft.environment.SealedRooms.roomAt(player.level(), BlockPos.containing(player.getEyePosition()));
			return room == null ? null : new Object[] {room.volume(), room.plants(), room.made(), room.air(), room.leaking()};
		});
	}

	/** How much air the player (in survival) uses in this many ticks, from a full bar. */
	private static int airUsed(ClientGameTestContext context, TestServerContext server, int ticks) {
		server.runOnServer(s -> s.getPlayerList().getPlayers().get(0).setAirSupply(300));
		context.waitTicks(2);
		int before = server.computeOnServer(s -> s.getPlayerList().getPlayers().get(0).getAirSupply());
		context.waitTicks(ticks);
		return before - server.computeOnServer(s -> s.getPlayerList().getPlayers().get(0).getAirSupply());
	}

	/**
	 * 6e milestone 3: sealed air rooms, on airless Pebble. A glass room built round the player is found but
	 * starts empty (just closed); four grass blocks in its floor are the plants its 75 blocks of air need,
	 * and over about a minute its air turns thin, then breathable (on the client too): the player stops
	 * losing air, a torch set in it stays lit. A pane broken lets the air out at once: the torch burns out
	 * and the player's air runs down. Closed again, it starts empty and fills again. Screenshots.
	 */
	/**
	 * 6g: past the loaded chunks, the ground is drawn in patches finer the nearer they are, as Distant
	 * Horizons and Voxy draw theirs: single blocks just past the loaded chunks. Standing over Cradle's
	 * top face at noon, looking out over it, then from high over it. Screenshots.
	 */
	private static void checkFarGroundDetail(ClientGameTestContext context, TestServerContext server, TestServerConnection connection) {
		command(server, "gamemode creative @p");
		server.runOnServer(OuterCraftClientGameTest::letPlayerHover);
		command(server, "execute as @p run oc tp cradle top");
		settle(context, connection);
		command(server, "execute as @p at @s run oc time until noon");
		command(server, "execute as @p at @s run tp @s ~ ~20 ~ 45 15");
		// Long enough for a server running behind after the clock is moved on (it catches the solar system up).
		context.waitFor(mc -> dev.outercraft.client.render.DistantBodies.groundPiecesDrawn() > 0, 1200);
		context.waitTicks(60);
		int pieces = context.computeOnClient(mc -> dev.outercraft.client.render.DistantBodies.groundPiecesDrawn());
		int finest = context.computeOnClient(mc -> dev.outercraft.client.render.DistantBodies.finestGroundLevel());
		OuterCraft.LOGGER.info("Far ground over Cradle's top face: {} patches drawn, the finest of {}-block columns", pieces, 1 << finest);
		check(finest == 0, "the far ground just past the loaded chunks should be single blocks");

		// The server sums up the chunks it has (each column's ground as the world's own heightmap has it,
		// leaves and plants aside), makes more round the player in the background, and sends them.
		int[] matching = server.computeOnServer(s -> {
			ServerLevel level = s.overworld();
			net.minecraft.server.level.ServerPlayer player = s.getPlayerList().getPlayers().getFirst();
			net.minecraft.world.level.chunk.LevelChunk chunk = level.getChunkAt(player.blockPosition());
			int[] summary = dev.outercraft.lod.RealGround.summary(chunk.getPos().pack());
			dev.outercraft.universe.Frame frame = dev.outercraft.universe.UniverseDimension.universe(level).frameAt(player.getX(), player.getY(), player.getZ());
			int surface = frame.transform().originY() + frame.body().halfWidth(), same = 0, tinted = 0;

			for (int column = 0; summary != null && column < 256; column++) {
				int height = chunk.getHeight(net.minecraft.world.level.levelgen.Heightmap.Types.MOTION_BLOCKING_NO_LEAVES, column & 15, column >> 4);
				same += summary[column * dev.outercraft.lod.RealGround.PER_COLUMN] + surface == height + 1 ? 1 : 0;
				int at = column * dev.outercraft.lod.RealGround.PER_COLUMN, top = summary[at] + surface - 1;
				String biome = level.getBiome(new BlockPos(chunk.getPos().getMinBlockX() + (column & 15), top, chunk.getPos().getMinBlockZ() + (column >> 4))).getRegisteredName();
				int tint = dev.outercraft.lod.RealGround.biomeOf(summary[at + 7]);
				tinted += tint > 0 && dev.outercraft.worldgen.PlanetBiome.values()[tint - 1].key().equals(biome) ? 1 : 0;
			}

			return new int[] {summary == null ? 0 : 1, same, tinted};
		});
		check(matching[0] == 1, "the chunk the player is in should be summed up");
		OuterCraft.LOGGER.info("Real far ground: the biome at the top of {} of 256 columns of the player's chunk as the world has it", matching[2]);
		check(matching[2] >= 200, "the summary's biomes should be the world's own: " + matching[2]);
		check(matching[1] >= 200, "the summary's ground should be the world's own in most columns: " + matching[1]);
		context.waitFor(mc -> dev.outercraft.client.render.KnownGround.heard() >= 200, 1200);
		context.waitTicks(600);
		int[] counts = server.computeOnServer(s -> new int[] {dev.outercraft.lod.RealGround.summed, dev.outercraft.lod.RealGround.made});
		int heard = context.computeOnClient(mc -> dev.outercraft.client.render.KnownGround.heard());
		OuterCraft.LOGGER.info("Real far ground: {} of 256 columns of the player's chunk as the heightmap has them; {} chunks summed up, {} made for it, {} heard of by the client",
				matching[1], counts[0], counts[1], heard);
		String odd = server.computeOnServer(s -> {
			ServerLevel level = s.overworld();
			net.minecraft.server.level.ServerPlayer player = s.getPlayerList().getPlayers().getFirst();
			dev.outercraft.universe.Frame frame = dev.outercraft.universe.UniverseDimension.universe(level).frameAt(player.getX(), player.getY(), player.getZ());
			PlanetTerrain terrain = PlanetTerrain.of(frame.body());
			StringBuilder out = new StringBuilder();
			int count = 0, total = 0, empty = 0;
			java.util.Map<String, Integer> seaTops = new java.util.TreeMap<>();

			for (int dx = -32; dx <= 32; dx++) {
				for (int dz = -32; dz <= 32; dz++) {
					int cx = player.chunkPosition().x() + dx, cz = player.chunkPosition().z() + dz;
					int[] summary = dev.outercraft.lod.RealGround.summary(net.minecraft.world.level.ChunkPos.pack(cx, cz));

					for (int column = 0; summary != null && column < 256; column++) {
						int lx = cx * 16 + (column & 15) - frame.transform().originX(), lz = cz * 16 + (column >> 4) - frame.transform().originZ();
						int seed = terrain.groundOffset(frame.face(), lx, lz);
						int real = summary[column * dev.outercraft.lod.RealGround.PER_COLUMN];
						total++;

						if (seed != PlanetTerrain.NO_GROUND && seed < PlanetTerrain.SEA_LEVEL_OFFSET && Math.abs(lx) < frame.body().halfWidth() && Math.abs(lz) < frame.body().halfWidth()) {
							seaTops.merge(summary[column * dev.outercraft.lod.RealGround.PER_COLUMN + 1] == 0 ? "nothing" : net.minecraft.world.level.block.Block.stateById(summary[column * dev.outercraft.lod.RealGround.PER_COLUMN + 1]).getBlock().toString() + " at " + summary[column * dev.outercraft.lod.RealGround.PER_COLUMN], 1, Integer::sum);
						}

						if (summary[column * dev.outercraft.lod.RealGround.PER_COLUMN + 1] == 0 && Math.abs(lx) < frame.body().halfWidth() && Math.abs(lz) < frame.body().halfWidth() && empty++ < 6) {
							out.append(String.format("%n  nothing found at %d, %d (seed %d); top block at %d", lx, lz, seed, level.getChunk(cx, cz).getHeight(net.minecraft.world.level.levelgen.Heightmap.Types.WORLD_SURFACE, column & 15, column >> 4) - frame.transform().originY() - frame.body().halfWidth()));
						}

						if (seed != PlanetTerrain.NO_GROUND && Math.abs(Math.max(seed, PlanetTerrain.SEA_LEVEL_OFFSET) - real) > 6 && summary[column * dev.outercraft.lod.RealGround.PER_COLUMN + 1] != 0) {
							if (count++ < 12) {
								out.append(String.format("%n  %d, %d: seed %d, real %d, %s", lx, lz, seed, real, net.minecraft.world.level.block.Block.stateById(summary[column * dev.outercraft.lod.RealGround.PER_COLUMN + 1])));
							}
						}
					}
				}
			}

			return count + " of " + total + " columns far from the seed's ground, " + empty + " with nothing found; over the sea: " + seaTops + out;
		});
		OuterCraft.LOGGER.info("Real far ground: {}", odd);
		String[] tally = odd.split(" ");
		// Trees' trunks and caves open at the top are all that should differ.
		check(Integer.parseInt(tally[0]) * 100 < Integer.parseInt(tally[2]), "the summaries' ground should be the seed's nearly everywhere: " + odd);
		check(counts[1] > 0, "chunks never made round the player should be made for the far ground");
		check(heard >= 200, "the client should hear what the chunks round it look like");
		// Over the face's edges too, and kept on disk.
		long otherFaces = context.computeOnClient(mc -> dev.outercraft.client.render.KnownGround.heardChunks().stream().filter(chunk -> {
			dev.outercraft.universe.Frame at = Universe.layout().groundFrameAt(net.minecraft.world.level.ChunkPos.getX(chunk) * 16 + 8, net.minecraft.world.level.ChunkPos.getZ(chunk) * 16 + 8);
			return at != null && at.isFace() && at.face() != CubeFace.POS_Y;
		}).count());
		java.nio.file.Path kept = context.computeOnClient(mc -> dev.outercraft.client.render.KnownGround.saveNow());
		long files = 0;

		try (var listing = java.nio.file.Files.list(kept)) {
			files = listing.filter(file -> file.toString().endsWith(".bin")).count();
		} catch (java.io.IOException e) {
			throw new AssertionError("the far ground should be kept on disk in " + kept, e);
		}

		OuterCraft.LOGGER.info("Real far ground: {} chunks heard of on the neighboring faces; {} files kept in {}", otherFaces, files, kept);
		check(otherFaces > 0, "the client should hear what the neighboring faces' chunks look like");
		check(files > 0, "what the client heard should be kept on disk");
		// Kept by the universe the world was made with too, so a new world in an old one's folder starts without its ground.
		check(kept.getFileName().toString().matches(".+-[0-9a-f]+"), "the far ground should be kept by world and universe: " + kept);

		context.runOnClient(mc -> mc.gui.hud.getChat().clearMessages(false));
		context.takeScreenshot("phase6g-far-ground-detail");

		command(server, "execute as @p at @s run tp @s ~ ~150 ~ 45 35");
		context.waitTicks(100);
		// Long enough for a server running behind after the clock is moved on (it catches the solar system up).
		context.waitFor(mc -> dev.outercraft.client.render.DistantBodies.groundPiecesDrawn() > 0, 1200);
		context.waitTicks(40);
		context.takeScreenshot("phase6g-far-ground-from-high");

		// Off to ground not loaded yet: the far ground is drawn round the camera until the chunks there are, not left out as if they were.
		int fullyDrawn = context.computeOnClient(mc -> dev.outercraft.client.render.DistantBodies.chunksDrawnAround());
		// Across the same face (faces lie side by side along x), as far as it goes: z mirrored about its middle.
		double[] jump = server.computeOnServer(s -> {
			ServerPlayer player = s.getPlayerList().getPlayers().get(0);
			dev.outercraft.universe.Frame frame = dev.outercraft.universe.UniverseDimension.universe(s.overworld()).frameAt(player.getX(), player.getY(), player.getZ());
			int r = frame.body().halfWidth(), oz = frame.transform().originZ();
			double local = player.getZ() - oz, to = Math.abs(local) > 100 ? -local : local >= 0 ? -(r - 48) : r - 48;
			return new double[] {player.getZ(), oz + Math.clamp(to, -(r - 48), r - 48)};
		});
		double jumpBy = jump[1] - jump[0];
		command(server, "execute as @p at @s run tp @s ~ ~ ~" + jumpBy);
		check(Math.abs(jumpBy) > 100,"the jump across the face should be a long one: " + jumpBy);
		// Each tick until they are all there: whenever some chunk within the render distance is still missing, the far ground knows.
		int missingTicks = 0, knownTicks = 0;

		for (int tick = 0; tick < 40; tick++) {
			context.waitTicks(1);
			int[] now = context.computeOnClient(mc -> {
				int distance = mc.options.getEffectiveRenderDistance(), cx = mc.player.chunkPosition().x(), cz = mc.player.chunkPosition().z();
				boolean missing = false;

				for (int dx = -distance; dx <= distance && !missing; dx++) {
					for (int dz = -distance; dz <= distance && !missing; dz++) {
						missing = dx * dx + dz * dz < (distance - 1) * (distance - 1)
								&& mc.level.getChunkSource().getChunk(cx + dx, cz + dz, net.minecraft.world.level.chunk.status.ChunkStatus.FULL, false) == null;
					}
				}

				return new int[] {missing ? 1 : 0, dev.outercraft.client.render.DistantBodies.chunksDrawnAround()};
			});

			if (now[0] == 1) {
				missingTicks++;
				knownTicks += now[1] < fullyDrawn ? 1 : 0;
			}

			if (tick == 2) {
				context.takeScreenshot("phase6h-far-ground-while-chunks-arrive");
			}
		}

		context.waitFor(mc -> dev.outercraft.client.render.DistantBodies.chunksDrawnAround() >= fullyDrawn, 1200);
		OuterCraft.LOGGER.info("Far ground: {} chunks all drawn round the camera before a jump; after it, chunks missing for {} ticks, known to be in {} of them", fullyDrawn,
				missingTicks, knownTicks);
		check(missingTicks == 0 || knownTicks >= missingTicks - 1, "while chunks are missing after a jump the far ground should know: " + knownTicks + " of " + missingTicks + " ticks");
		command(server, "execute as @p at @s run tp @s ~ ~ ~" + (-jumpBy));
		context.waitTicks(40);

		// At the lowest render distance, from just over the ground and from high up: the far ground and the
		// loaded chunks meet with nothing to see through between them.
		int distance = context.computeOnClient(mc -> mc.options.renderDistance().get());
		context.runOnClient(mc -> mc.options.renderDistance().set(2));

		for (int up : new int[] {2, 40}) {
			command(server, "execute as @p run oc tp cradle top");
			settle(context, connection);
			command(server, "execute as @p at @s run tp @s ~ ~" + up + " ~ 45 " + (up < 10 ? 10 : 35));
			context.waitTicks(100);
			context.runOnClient(mc -> mc.gui.hud.getChat().clearMessages(false));
			context.takeScreenshot("phase6g-far-ground-short-view-" + up + "-up");
		}

		// Over the deepest sea near by, looking down, at the usual render distance and the lowest: the sea's
		// floor is seen through its water, the real one or the far ground's; then across it toward the edge.
		int[] deepest = server.computeOnServer(s -> {
			PlanetTerrain terrain = PlanetTerrain.of(Universe.layout().home());
			int[] best = {0, 0, Integer.MAX_VALUE};

			for (int x = -150; x <= 150; x += 3) {
				for (int z = -150; z <= 150; z += 3) {
					int ground = terrain.groundOffset(CubeFace.POS_Y, x, z);

					if (ground != PlanetTerrain.NO_GROUND && ground < best[2]) {
						best = new int[] {x, z, ground};
					}
				}
			}

			return best;
		});
		OuterCraft.LOGGER.info("The deepest sea near the top face's middle: {} deep at {}, {}", -deepest[2], deepest[0], deepest[1]);

		for (int view : new int[] {12, 2}) {
			context.runOnClient(mc -> mc.options.renderDistance().set(view));
			command(server, "execute as @p run oc tp cradle top " + deepest[0] + " " + deepest[1]);
			context.waitTicks(100);
			command(server, "execute as @p at @s run tp @s ~ ~25 ~ 0 70");
			context.waitTicks(250);
			context.runOnClient(mc -> mc.gui.hud.getChat().clearMessages(false));
			context.takeScreenshot("phase6g-far-ground-over-the-sea-view-" + view);
			// (The edge is the way the sea deepens, east.)
			command(server, "execute as @p at @s run tp @s ~ ~ ~ -90 25");
			context.waitTicks(20);
			context.takeScreenshot("phase6g-far-ground-over-the-sea-toward-the-edge-view-" + view);
		}

		// Just over the sea next to the edge, looking steeply down into it; then high over the sea well short of
		// the edge, looking across it to the edge.
		context.runOnClient(mc -> mc.options.renderDistance().set(12));
		FaceTransform topMap = Universe.layout().home().faceTransform(CubeFace.POS_Y);
		int half = Universe.layout().home().halfWidth();
		int edgeZ = seaAlongTheEdge(server, half, deepest[1]);
		String[] views = {"into-the-sea-at-the-edge", "across-the-sea-to-the-edge"};
		double[][] spots = {{half - 8, half + PlanetTerrain.SEA_LEVEL_OFFSET + 6, 65}, {half - 70, half + 40, 30}};

		for (int k = 0; k < spots.length; k++) {
			float pitch = (float) spots[k][2];
			teleport(server, topMap.originX() + spots[k][0] + 0.5, topMap.originY() + spots[k][1], topMap.originZ() + edgeZ + 0.5, -90, pitch);
			context.waitTicks(200);
			context.runOnClient(mc -> {
				mc.player.setYRot(-90);
				mc.player.setXRot(pitch);
				mc.gui.hud.getChat().clearMessages(false);
			});
			context.waitTicks(10);
			context.takeScreenshot("phase6g-far-ground-" + views[k]);
		}

		// Under the sea short of the edge at render distance 2, looking toward it and away from it (where past the
		// loaded chunks there is only the far ground): the water's fog covers the far ground as it does the loaded chunks.
		context.runOnClient(mc -> mc.options.renderDistance().set(2));
		teleport(server, topMap.originX() + half - 30 + 0.5, topMap.originY() + half + PlanetTerrain.SEA_LEVEL_OFFSET - 8, topMap.originZ() + edgeZ + 0.5, -90, 20);
		context.waitTicks(200);

		for (float yaw : new float[] {-90, 90}) {
			context.runOnClient(mc -> {
				mc.player.setYRot(yaw);
				mc.player.setXRot(yaw < 0 ? 20 : 10);
				mc.gui.hud.getChat().clearMessages(false);
			});
			context.waitTicks(10);
			context.takeScreenshot("phase6g-far-ground-under-the-sea-" + (yaw < 0 ? "toward" : "away-from") + "-the-edge");
		}

		String under = context.computeOnClient(mc -> String.format("%.1f %.1f %.1f, fluid in camera %s, %d far ground pieces drawn",
				mc.player.getX(), mc.player.getY(), mc.player.getZ(), mc.gameRenderer.mainCamera().getFluidInCamera(), dev.outercraft.client.render.DistantBodies.groundPiecesDrawn()));
		OuterCraft.LOGGER.info("Under the sea toward the edge: {}", under);
		check(context.computeOnClient(mc -> mc.gameRenderer.mainCamera().getFluidInCamera() == net.minecraft.world.level.material.FogType.WATER),
				"the camera should be under the sea: " + under);

		// Under the sea well short of a corner of the top face, looking at it: past the loaded chunks there the far
		// ground has only water (its floor is the neighboring faces'), hidden by the water's fog as the rest is.
		int[] off = server.computeOnServer(s -> {
			PlanetTerrain terrain = PlanetTerrain.of(Universe.layout().home());
			int[] best = {0, 0, Integer.MAX_VALUE};

			for (int x = -half + 40; x <= half - 40; x += 2) {
				for (int z = -half + 40; z <= half - 40; z += 2) {
					int ground = half - Math.abs(x) > 110 || half - Math.abs(z) > 110 || inFlattenedStretch(z) && x > 0 ? PlanetTerrain.NO_GROUND
							: terrain.groundOffset(CubeFace.POS_Y, x, z);

					if (ground != PlanetTerrain.NO_GROUND && ground < best[2]) {
						best = new int[] {x, z, ground};
					}
				}
			}

			return best;
		});
		OuterCraft.LOGGER.info("The deepest sea off a corner of the top face: {} deep at {}, {}", -off[2], off[0], off[1]);
		float offYaw = (float) Math.toDegrees(Math.atan2(-(Integer.signum(off[0]) * half - off[0]), Integer.signum(off[1]) * half - off[1]));
		teleport(server, topMap.originX() + off[0] + 0.5, topMap.originY() + half + PlanetTerrain.SEA_LEVEL_OFFSET - 6, topMap.originZ() + off[1] + 0.5, offYaw, 10);
		context.waitTicks(200);
		context.runOnClient(mc -> {
			mc.player.setYRot(offYaw);
			mc.player.setXRot(10);
			mc.gui.hud.getChat().clearMessages(false);
		});
		context.waitTicks(10);
		context.takeScreenshot("phase6g-far-ground-under-the-sea-off-a-corner");
		context.runOnClient(mc -> mc.options.renderDistance().set(distance));
	}

	/**
	 * Whether a place along the home planet's top face's +x edge (by its z) is in the stretch the edges section
	 * flattens into a plain (see {@link #flattenHomeEdge}), with a margin, if it has.
	 */
	private static boolean inFlattenedStretch(int z) {
		return homeEdgeFlattened && z >= -8 - 16 && z <= 70 + 16;
	}

	/**
	 * Where along the top face's +x edge (by z) to look at its sea: {@code wanted}, unless the edges section has
	 * flattened it; then the deepest sea 30 short of the edge outside that stretch.
	 */
	private static int seaAlongTheEdge(TestServerContext server, int half, int wanted) {
		return inFlattenedStretch(wanted) ? deepestSeaAlongTheEdge(server, half) : wanted;
	}

	/** The deepest sea 30 short of the top face's +x edge, by its z (outside the stretch the edges section flattens, if it has). */
	private static int deepestSeaAlongTheEdge(TestServerContext server, int half) {
		return server.computeOnServer(s -> {
			PlanetTerrain terrain = PlanetTerrain.of(Universe.layout().home());
			int best = 0, lowest = Integer.MAX_VALUE;

			for (int z = -half + 48; z <= half - 48; z++) {
				int ground = inFlattenedStretch(z) ? PlanetTerrain.NO_GROUND : terrain.groundOffset(CubeFace.POS_Y, half - 30, z);

				if (ground != PlanetTerrain.NO_GROUND && ground < lowest) {
					lowest = ground;
					best = z;
				}
			}

			return best;
		});
	}

	/**
	 * The seas where the top face meets its +x neighbor, over the deepest of them along the edge. From over the
	 * water 40 blocks short of the edge, looking across it to the edge, at the usual render distance and the
	 * lowest: at the lowest, the sections the game draws near the edge hold the neighbor's cells farther away
	 * than the sphere of its chunks once sent, which showed as strips one saw out of the world through (the
	 * server now sends what is in those sections and can be seen). Then the water's surface right at the edge,
	 * close up from either face: folded over the edge (see WaterFold), where the edge's own water once stood up
	 * from the other face's sea along it, a strip flowing sideways.
	 */
	private static void checkSeaAtEdges(ClientGameTestContext context, TestServerContext server, TestServerConnection connection) {
		command(server, "gamemode creative @p");
		server.runOnServer(OuterCraftClientGameTest::letPlayerHover);
		command(server, "execute as @p run oc tp cradle top");
		settle(context, connection);
		command(server, "execute as @p at @s run oc time until noon");
		BodySpec home = Universe.layout().home();
		int half = home.halfWidth(), z = deepestSeaAlongTheEdge(server, half);
		FaceTransform top = home.faceTransform(CubeFace.POS_Y), east = home.faceTransform(CubeFace.POS_X);
		int distance = context.computeOnClient(mc -> mc.options.renderDistance().get());
		org.joml.Vector3d toEdge = top.directionToPlot(new org.joml.Vector3d(1, 0, 0), new org.joml.Vector3d());
		float edgeYaw = (float) Math.toDegrees(Math.atan2(-toEdge.x, toEdge.z));

		for (int view : new int[] {12, 2}) {
			context.runOnClient(mc -> mc.options.renderDistance().set(view));
			org.joml.Vector3d at = top.bodyToPlot(new org.joml.Vector3d(half - 40 + 0.5, half + 3, z + 0.5), new org.joml.Vector3d());
			teleport(server, at.x, at.y, at.z, edgeYaw, 30);
			context.waitTicks(200);
			context.runOnClient(mc -> {
				mc.player.setYRot(edgeYaw);
				mc.player.setXRot(30);
				mc.gui.hud.getChat().clearMessages(false);
			});
			context.waitTicks(10);
			context.takeScreenshot("seaedges-across-the-sea-to-the-edge-view-" + view);
		}

		context.runOnClient(mc -> mc.options.renderDistance().set(12));
		String[] sides = {"top-face", "neighbor"};

		for (int k = 0; k < 2; k++) {
			FaceTransform map = k == 0 ? top : east;
			// Two and a half blocks short of the edge, the eye two over the water; facing the edge, 25 degrees along it.
			org.joml.Vector3d at = map.bodyToPlot(k == 0 ? new org.joml.Vector3d(half - 2.5, half + 0.4, z + 0.5) : new org.joml.Vector3d(half + 0.4, half - 2.5, z + 0.5),
					new org.joml.Vector3d());
			org.joml.Vector3d toward = map.directionToPlot(k == 0 ? new org.joml.Vector3d(1, 0, 0) : new org.joml.Vector3d(0, 1, 0), new org.joml.Vector3d());
			float yaw = (float) Math.toDegrees(Math.atan2(-toward.x, toward.z)) + 25;
			teleport(server, at.x, at.y, at.z, yaw, 55);
			context.waitTicks(150);
			context.runOnClient(mc -> {
				mc.player.setYRot(yaw);
				mc.player.setXRot(55);
				mc.gui.hud.getChat().clearMessages(false);
			});
			context.waitTicks(10);
			context.takeScreenshot("seaedges-surface-at-the-edge-from-the-" + sides[k]);
		}

		long folded = context.computeOnClient(mc -> dev.outercraft.client.render.seam.SeamMeshing.watersFolded.sum());
		OuterCraft.LOGGER.info("Sea at the edges: at z {}; {} water cells on the edge folded over it", z, folded);
		check(folded > 0, "the sea's water on the edge should be folded over it");

		if (dev.outercraft.client.render.seam.FoldedFaces.ACTIVE) {
			long resorted = context.computeOnClient(mc -> dev.outercraft.client.render.seam.FoldedFaces.resorted.sum());
			OuterCraft.LOGGER.info("  folded sections' water sorted again as the camera moved: {}", resorted);
			check(resorted > 0, "the folded faces' water should be sorted from the camera as seen from their own maps");
		}
		context.runOnClient(mc -> mc.options.renderDistance().set(distance));
	}

	/**
	 * 6f milestone 1: what is built shows on the far model. On Cradle's west face, a big platform of red
	 * concrete 6 blocks over the ground, and a small house well away from it. Once measured, the
	 * platform shows on the far model (red, its ground 6 higher) and the house does not; the client
	 * hears of it and makes Cradle's mesh again; it is all still there as saved. Screenshot from high
	 * above it.
	 */
	private static void checkFarBuilds(ClientGameTestContext context, TestServerContext server, TestServerConnection connection, Universe universe) {
		BodySpec cradle = universe.home();
		CubeFace west = CubeFace.NEG_X;
		FaceTransform face = cradle.faceTransform(west);
		int r = cradle.halfWidth(), tile = dev.outercraft.lod.BodyLod.tileSize(r, dev.outercraft.lod.BodyLod.DETAILED), n = 2 * r / tile;
		// The platform's corner and the house's, in blocks from the face's middle.
		int wide = 64, px = 30, pz = 30, hx = -90, hz = -90;
		int x0 = face.originX() + px, z0 = face.originZ() + pz;
		double midX = x0 + wide / 2 + 0.5, midZ = z0 + wide / 2 + 0.5;
		command(server, "gamemode creative @p");
		server.runOnServer(OuterCraftClientGameTest::letPlayerHover);
		teleport(server, midX, face.originY() + r + 60, midZ, 0, 90);
		settle(context, connection);
		int before = context.computeOnClient(mc -> dev.outercraft.client.render.DistantBodies.groundRemade);

		server.runOnServer(s -> {
			ServerLevel level = s.overworld();
			BlockState red = Blocks.CONCRETE.red().defaultBlockState(), air = Blocks.AIR.defaultBlockState();

			for (int x = x0; x < x0 + wide; x++) {
				for (int z = z0; z < z0 + wide; z++) {
					int ground = level.getHeight(net.minecraft.world.level.levelgen.Heightmap.Types.MOTION_BLOCKING_NO_LEAVES, x, z);

					for (int y = ground; y < ground + 40; y++) {
						level.setBlock(new BlockPos(x, y, z), y < ground + 6 ? red : air, 2);
					}
				}
			}

			int hx0 = face.originX() + hx, hz0 = face.originZ() + hz;

			for (int x = hx0; x < hx0 + 5; x++) {
				for (int z = hz0; z < hz0 + 5; z++) {
					int ground = level.getHeight(net.minecraft.world.level.levelgen.Heightmap.Types.MOTION_BLOCKING_NO_LEAVES, x, z);

					for (int y = ground; y < ground + 4; y++) {
						boolean wall = x == hx0 || x == hx0 + 4 || z == hz0 || z == hz0 + 4 || y == ground + 3;
						level.setBlock(new BlockPos(x, y, z), wall ? Blocks.OAK_PLANKS.defaultBlockState() : air, 2);
					}
				}
			}

			dev.outercraft.lod.FarGround.flush(s);
		});

		// The far model's tiles under the platform's middle and the house's.
		int mi = (int) ((midX - face.originX() + r) / tile), mj = (int) ((midZ - face.originZ() + r) / tile);
		int middle = (west.ordinal() * n + mi) * n + mj;
		int hi = (hx + 2 + r) / tile, hj = (hz + 2 + r) / tile;
		int[] shown = server.computeOnServer(s -> dev.outercraft.lod.FarGround.payload(cradle.index()).changes());
		int[] atMiddle = null;
		boolean houseShown = false;

		for (int k = 0; k < shown.length; k += 3) {
			int i = shown[k] % (n * n) / n, j = shown[k] % n;

			if (shown[k] == middle) {
				atMiddle = new int[] {shown[k + 1], shown[k + 2]};
			}

			houseShown |= shown[k] / (n * n) == west.ordinal() && Math.abs(i - hi) <= 2 && Math.abs(j - hj) <= 2;
		}

		int redColor = net.minecraft.world.level.material.MapColor.COLOR_RED.col;
		OuterCraft.LOGGER.info("Far builds on {}: {} tiles shown; under the platform's middle {}; the house shown {}", cradle.name(), shown.length / 3,
				atMiddle == null ? "nothing" : String.format("color %08x, ground moved %d", atMiddle[0], atMiddle[1]), houseShown);
		check(atMiddle != null, "the platform's middle should show on the far model");
		check(atMiddle[0] >>> 24 == 255 && (atMiddle[0] & 0xFFFFFF) == redColor, "the platform's middle should be all red concrete: " + Integer.toHexString(atMiddle[0]));
		check(atMiddle[1] == 6, "the platform's ground should be 6 higher: " + atMiddle[1]);
		check(!houseShown, "a small house should be under the far model's detail");

		// The client hears of it and makes Cradle's mesh again.
		context.waitFor(mc -> java.util.Arrays.stream(dev.outercraft.client.render.DistantBodies.groundChanges(cradle.index())).anyMatch(v -> v == middle), 200);
		context.waitFor(mc -> dev.outercraft.client.render.DistantBodies.groundRemade > before, 200);

		// As saved with the world: what is shown is worked out again from it, the same.
		server.runOnServer(dev.outercraft.lod.FarGround::load);
		int[] again = server.computeOnServer(s -> dev.outercraft.lod.FarGround.payload(cradle.index()).changes());
		check(java.util.Arrays.equals(shown, again), "what changed should be worked out the same from what was saved");

		// From high above, at noon there: the far model's red square.
		command(server, "execute as @p at @s run oc time until noon");
		context.waitTicks(5);
		org.joml.Vector3d up = cradle.frame(west).plotToSpace(new org.joml.Vector3d(midX, face.originY() + r, midZ), clientTime(context), new org.joml.Vector3d()).normalize();
		org.joml.Vector3d from = new org.joml.Vector3d(up).mul(cradle.ceilingRadius() + 250);
		FaceTransform space = cradle.spaceTransform();
		launch(server, space.originX() + from.x, space.originY() + from.y, space.originZ() + from.z, 0, 0, 0);
		server.runOnServer(OuterCraftClientGameTest::letPlayerHover);
		context.waitFor(mc -> isIn(mc.player.getX(), mc.player.getY(), mc.player.getZ(), cradle.spaceFrame()), 100);
		context.waitTicks(60);
		context.runOnClient(mc -> {
			aim(mc, new net.minecraft.world.phys.Vec3(-up.x, -up.y, -up.z));
			mc.gui.hud.getChat().clearMessages(false);
		});
		context.waitTicks(10);
		context.takeScreenshot("phase6f-far-builds-from-above");
	}

	/**
	 * Phase 6l: where the loaded chunks end, the far ground should be hard to tell from them (asked for on
	 * 2026-12-07: "turn my view distance all the way down to 2 and barely notice"). A flat strip of magenta
	 * glazed terracotta (all facing one way: arrows that show any turn of the texture) and one of grass run out
	 * from the player past the loaded chunks; the same view is taken at render distance 12 (the strip far out is
	 * real blocks) and at 2 (the far ground), and the far stretch compared: the far ground's terracotta pixel by
	 * pixel (its arrows the same way round), its grass by its average color.
	 */
	private static void checkLodBorder(ClientGameTestContext context, TestServerContext server, TestServerConnection connection) {
		BodySpec cradle = Universe.layout().home();
		FaceTransform top = cradle.faceTransform(CubeFace.POS_Y);
		PlanetTerrain terrain = PlanetTerrain.of(cradle);
		// On dry land on the top face, the strip running east from well west of its middle (all of it on the face, 384 blocks across).
		int lx = -120, lz = -120;

		while (lz < 120 && terrain.groundOffset(CubeFace.POS_Y, lx, lz) < 3) {
			lz += 7;
		}

		int px = top.originX() + lx, pz = top.originZ() + lz;
		int floor = top.originY() + cradle.halfWidth() + Math.max(3, terrain.groundOffset(CubeFace.POS_Y, lx, lz)) + 2;
		int length = 110;
		command(server, "gamemode creative @p");
		server.runOnServer(OuterCraftClientGameTest::letPlayerHover);
		teleport(server, px + 0.5, floor + 8, pz + 8.5, -90, 15);
		settle(context, connection);
		// In full daylight, clear: the shots are some way apart in time, and nearer dusk the light would change between them.
		command(server, "execute as @p at @s run oc time until noon");
		command(server, "weather clear");
		server.runOnServer(s -> {
			ServerLevel level = s.overworld();
			BlockState glazed = Blocks.GLAZED_TERRACOTTA.pick(net.minecraft.world.item.DyeColor.MAGENTA).defaultBlockState().setValue(net.minecraft.world.level.block.HorizontalDirectionalBlock.FACING, net.minecraft.core.Direction.NORTH);
			BlockState grass = Blocks.GRASS_BLOCK.defaultBlockState(), dirt = Blocks.DIRT.defaultBlockState(), air = Blocks.AIR.defaultBlockState();

			for (int x = px - 8; x < px + length; x++) {
				for (int z = pz - 2; z < pz + 18; z++) {
					int ground = level.getHeight(net.minecraft.world.level.levelgen.Heightmap.Types.MOTION_BLOCKING_NO_LEAVES, x, z);

					for (int y = Math.min(ground, floor) - 1; y < floor + 30; y++) {
						BlockState state = y < floor ? dirt : y > floor ? air : z < pz + 8 ? glazed : grass;
						level.setBlock(new BlockPos(x, y, z), state, 2);
					}
				}
			}

			dev.outercraft.lod.FarGround.flush(s);
		});

		int distance = context.computeOnClient(mc -> mc.options.renderDistance().get());
		double fovEffect = context.computeOnClient(mc -> mc.options.fovEffectScale().get());
		context.runOnClient(mc -> mc.options.fovEffectScale().set(0.0));
		// Real blocks (render distance 12), and the far ground (2).
		java.nio.file.Path[] shots = new java.nio.file.Path[2];
		double[][] views = new double[2][];
		int[] distances = {12, 2};
		String[] names = {"real", "far-ground"};

		for (int k = 0; k < 2; k++) {
			int view = distances[k];
			// Told to the server too, as the video settings do (it sends real blocks only as far as it was told).
			context.runOnClient(mc -> {
				mc.options.renderDistance().set(view);
				mc.options.broadcastOptions();
			});
			// Away and back, so the server works out what it sends anew.
			teleport(server, px + 0.5, floor + 8, pz - 60.5, -90, 15);
			context.waitTicks(40);
			teleport(server, px + 0.5, floor + 8, pz + 8.5, -90, 15);
			// Time for the chunks to come and be built, and the far ground to hear of the strip and be made again.
			context.waitTicks(300);
			context.runOnClient(mc -> {
				mc.player.setYRot(-90);
				mc.player.setXRot(15);
			});
			context.waitTicks(5);
			// The camera, for finding the strip on the screen: where it is, its forward, up and left.
			views[k] = context.computeOnClient(mc -> {
				net.minecraft.client.Camera camera = mc.gameRenderer.mainCamera();
				net.minecraft.world.phys.Vec3 at = camera.position();
				org.joml.Vector3fc f = camera.forwardVector(), u = camera.upVector(), l = camera.leftVector();
				return new double[] {at.x, at.y, at.z, f.x(), f.y(), f.z(), u.x(), u.y(), u.z(), l.x(), l.y(), l.z()};
			});
			shots[k] = closeUpScreenshot(context, "phase6l-lod-border-" + names[k]);
			String drawing = context.computeOnClient(mc -> "render distance " + mc.options.renderDistance().get() + ", drawn to " + mc.options.getEffectiveRenderDistance()
					+ ", far ground drawn " + dev.outercraft.client.render.DistantBodies.groundPiecesDrawn()
					+ ", fog cull " + dev.outercraft.client.render.DistantBodies.fogCull);
			OuterCraft.LOGGER.info("The {} shot: {}", names[k], drawing);
		}

		context.runOnClient(mc -> {
			mc.options.renderDistance().set(distance);
			mc.options.broadcastOptions();
			mc.options.fovEffectScale().set(fovEffect);
		});

		// The far stretch, from 4 chunks out (past what render distance 2 draws), to 6.
		double[] terracotta = compareShots(shots[1], shots[0], views[0], 30, px + 64, px + 96, pz + 1, pz + 7, floor + 1);
		double[] grass = compareShots(shots[1], shots[0], views[0], 30, px + 64, px + 96, pz + 9, pz + 15, floor + 1);
		OuterCraft.LOGGER.info("The far ground against the real blocks past render distance 2: terracotta pixels {} apart on average, its average color {} apart; grass {} and {}",
				terracotta[0], terracotta[1], grass[0], grass[1]);
		check(terracotta[0] < 45, "the far ground's terracotta should look as the real blocks do, its arrows the same way round: " + terracotta[0] + " apart");
		check(grass[1] < 20, "the far ground's grass should be the color of the real grass: " + grass[1] + " apart");
	}

	/**
	 * How alike two screenshots are over a flat rectangle of blocks (x0 to x1, z0 to z1, its top at y), found on
	 * the screen from the camera ({@code view}: where it is, its forward, up and left) and its vertical field of
	 * view in degrees: the average difference of their pixels (0 to 255, over red, green and blue), and of
	 * their average colors.
	 */
	private static double[] compareShots(java.nio.file.Path a, java.nio.file.Path b, double[] view, double fov, double x0, double x1, double z0, double z1, double y) {
		try {
			java.awt.image.BufferedImage one = javax.imageio.ImageIO.read(a.toFile()), two = javax.imageio.ImageIO.read(b.toFile());
			int width = one.getWidth(), height = one.getHeight();
			double scale = height / 2.0 / Math.tan(Math.toRadians(fov / 2));
			double left = Double.MAX_VALUE, right = -Double.MAX_VALUE, upper = Double.MAX_VALUE, lower = -Double.MAX_VALUE;

			for (double[] corner : new double[][] {{x0, z0}, {x1, z0}, {x0, z1}, {x1, z1}}) {
				double dx = corner[0] - view[0], dy = y - view[1], dz = corner[1] - view[2];
				double ahead = dx * view[3] + dy * view[4] + dz * view[5];
				double sx = width / 2.0 - (dx * view[9] + dy * view[10] + dz * view[11]) / ahead * scale;
				double sy = height / 2.0 - (dx * view[6] + dy * view[7] + dz * view[8]) / ahead * scale;
				left = Math.min(left, sx);
				right = Math.max(right, sx);
				upper = Math.min(upper, sy);
				lower = Math.max(lower, sy);
			}

			// Kept well inside it (the corners' box is wider than the rectangle seen at a slant).
			double w = right - left, h = lower - upper;
			int fromX = (int) Math.max(0, left + w * 0.3), toX = (int) Math.min(width - 1, right - w * 0.3);
			int fromY = (int) Math.max(0, upper + h * 0.2), toY = (int) Math.min(height - 1, lower - h * 0.2);
			double apart = 0;
			long[] sumOne = new long[3], sumTwo = new long[3];
			int count = 0;

			for (int sy = fromY; sy <= toY; sy++) {
				for (int sx = fromX; sx <= toX; sx++) {
					int p = one.getRGB(sx, sy), q = two.getRGB(sx, sy);

					for (int c = 0; c < 3; c++) {
						int u = p >> (c * 8) & 0xFF, v = q >> (c * 8) & 0xFF;
						apart += Math.abs(u - v) / 3.0;
						sumOne[c] += u;
						sumTwo[c] += v;
					}

					count++;
				}
			}

			OuterCraft.LOGGER.info("Comparing {} and {} over {} to {} by {} to {} on the screen ({} pixels)", a.getFileName(), b.getFileName(), fromX, toX, fromY, toY, count);

			if (count == 0) {
				return new double[] {255, 255};
			}

			double colors = 0;

			for (int c = 0; c < 3; c++) {
				colors += Math.abs(sumOne[c] - sumTwo[c]) / (double) count / 3;
			}

			return new double[] {apart / count, colors};
		} catch (java.io.IOException e) {
			throw new java.io.UncheckedIOException(e);
		}
	}

	/**
	 * 6f milestone 3: playing on a dedicated server. The test starts one (in this process, so it shares
	 * the game's code with the client, unlike {@code gradlew runServerCheck}'s) and the client joins it
	 * over a real connection, so everything the client knows comes from the server's packets. It is told
	 * the universe; stands on Cradle; walks over an edge of Pebble; goes to space and back; and the
	 * far-builds and sealed-rooms checks run as on singleplayer (what they check on the client, it only
	 * knows from the server's packets).
	 */
	private static void checkOnDedicatedServer(ClientGameTestContext context) {
		java.util.Properties properties = new java.util.Properties();
		properties.setProperty("view-distance", "10");
		properties.setProperty("spawn-protection", "0");

		try (net.fabricmc.fabric.api.client.gametest.v1.context.TestDedicatedServerContext server = context.worldBuilder()
				.adjustSettings(OuterCraftClientGameTest::useUniverseWorldType).createServer(properties)) {
			command(server, "gamerule advance_time false");
			server.runOnServer(s -> dev.outercraft.environment.Impacts.rateForTests = 0);
			Universe universe = server.computeOnServer(s -> dev.outercraft.universe.UniverseDimension.universe(s.overworld()));

			try (net.fabricmc.fabric.api.client.gametest.v1.context.TestDedicatedServerConnection connection = server.connect()) {
				connection.waitForChunksRender();
				boolean dedicated = server.computeOnServer(MinecraftServer::isDedicatedServer);
				boolean told = context.computeOnClient(mc -> dev.outercraft.client.render.DistantBodies.knowsUniverse());
				String home = context.computeOnClient(mc -> Universe.layout().home().name());
				OuterCraft.LOGGER.info("On a dedicated server ({}): the client was told the universe {}, home {}", dedicated, told, home);
				check(dedicated, "the server should be a dedicated one");
				check(told && home.equals(universe.home().name()), "the client should be told the server's universe");
				server.runOnServer(OuterCraftClientGameTest::letPlayerHover);

				// On Cradle's top face, on the ground.
				command(server, "gamemode creative @p");
				command(server, "execute as @p run oc tp cradle top");
				command(server, "execute as @p at @s run oc time until noon");
				settle(context, connection);
				Frame top = universe.home().frame(CubeFace.POS_Y);
				check(context.computeOnClient(mc -> isIn(mc.player.getX(), mc.player.getY(), mc.player.getZ(), top)), "the client should be on Cradle's top face");
				command(server, "execute as @p at @s run tp @s ~ ~30 ~ 30 25");
				settle(context, connection);
				context.runOnClient(mc -> mc.gui.hud.getChat().clearMessages(false));
				context.takeScreenshot("phase6f-dedicated-server-cradle");
				// The traffic each way, by packet (the performance pass, 2026-12-19; see Costs): standing still, then on the move.
				dev.outercraft.debug.Costs.reset();
				context.waitTicks(200);
				OuterCraft.LOGGER.info("On a dedicated server, standing on Cradle for 10 s, the client's traffic:{}", dev.outercraft.debug.Costs.traffic("client"));
				dev.outercraft.debug.Costs.reset();

				// Over an edge of Pebble on foot: handed from one face's map to the next.
				BodySpec pebble = universe.body(1);
				FaceTransform pebbleTop = pebble.faceTransform(CubeFace.POS_Y);
				flattenEdge(server, pebble, CubeFace.POS_Y, CubeFace.POS_X, -4, 4);
				server.runOnServer(s -> {
					ServerPlayer player = s.getPlayerList().getPlayers().get(0);
					player.getAbilities().flying = false;
					player.onUpdateAbilities();
				});
				teleport(server, pebbleTop.originX() + pebble.halfWidth() - 3.5, PlotLayout.SURFACE_Y, pebbleTop.originZ() + 0.5, -90, 0);
				context.waitTicks(60);
				context.getInput().holdKey(options -> options.keyUp);
				context.waitFor(mc -> dev.outercraft.universe.Universe.layout().geometry().faceAt(mc.player.getBlockX()) == CubeFace.POS_X, 200);
				context.waitTicks(20);
				context.getInput().releaseKey(options -> options.keyUp);
				CubeFace serverFace = server.computeOnServer(s -> dev.outercraft.universe.Universe.layout().geometry().faceAt(s.getPlayerList().getPlayers().get(0).getBlockX()));
				OuterCraft.LOGGER.info("On a dedicated server: walked over Pebble's edge onto its {} face (the server says {})", CubeFace.POS_X.friendlyName(), serverFace);
				check(serverFace == CubeFace.POS_X, "the server should have the player on Pebble's east face too");

				// To space and back.
				server.runOnServer(OuterCraftClientGameTest::letPlayerHover);
				command(server, "execute as @p run oc tp cradle space");
				context.waitFor(mc -> isIn(mc.player.getX(), mc.player.getY(), mc.player.getZ(), universe.home().spaceFrame()), 200);
				context.waitTicks(40);
				FaceTransform cradleSpace = universe.home().spaceTransform();
				context.runOnClient(mc -> {
					aim(mc, new net.minecraft.world.phys.Vec3(cradleSpace.originX() - mc.player.getX(), cradleSpace.originY() - mc.player.getY(), cradleSpace.originZ() - mc.player.getZ()));
					mc.gui.hud.getChat().clearMessages(false);
				});
				context.waitTicks(10);
				context.takeScreenshot("phase6f-dedicated-server-space");
				OuterCraft.LOGGER.info("On a dedicated server, over Pebble's edge on foot and out to Cradle's space, the client's traffic:{}", dev.outercraft.debug.Costs.traffic("client"));
				command(server, "execute as @p run oc tp cradle top");
				context.waitFor(mc -> isIn(mc.player.getX(), mc.player.getY(), mc.player.getZ(), top), 200);
				settle(context, connection);

				// (Terraforming is not checked here: in this process the client shares the server's record of it.)
				checkFarBuilds(context, server, connection, universe);
				checkSealedRooms(context, server, connection, universe);
				checkPlayersApart(context, server, connection, universe);
				// Other galaxies on a dedicated server, with players in two of them at once (Phase 7f).
				GalaxiesChecks.checkTwoAtOnce(context, server, connection, universe);
			}
		}
	}

	/**
	 * 6f milestone 3: players apart, each seen rightly by the others. The test can drive only one client,
	 * so the others are stand-ins: players the server holds (with no client of their own), told to this
	 * client as any other player is. One stands on Cradle's east face just past the edge; one floats in
	 * the space above Cradle, turned on its side (its tilt told as a client tells its own); one stands on
	 * Cradle's top face. From the top face the client draws the first, across the edge, and the one in
	 * space overhead; from space, the one on the ground below; and it is told the floating one's tilt.
	 * Screenshot of the floating one, turned, from close by in space.
	 */
	private static void checkPlayersApart(ClientGameTestContext context, TestServerContext server, TestServerConnection connection, Universe universe) {
		BodySpec cradle = universe.home();
		int r = cradle.halfWidth();
		FaceTransform top = cradle.faceTransform(CubeFace.POS_Y), east = cradle.faceTransform(CubeFace.POS_X);
		server.runOnServer(OuterCraftClientGameTest::letPlayerHover);
		command(server, "execute as @p run oc tp cradle top");
		command(server, "execute as @p at @s run oc time until noon");
		settle(context, connection);
		// The client hovering over the top face, a little in from its east edge.
		double hereX = top.originX() + r - 20.5, hereZ = top.originZ() + 0.5;
		int ground = server.computeOnServer(s -> groundAt(s, (int) Math.floor(hereX), (int) Math.floor(hereZ)));
		teleport(server, hereX, ground + 6, hereZ, -90, 0);
		settle(context, connection);

		// On the east face, just past the edge (in its own map: 8 blocks down from the edge, on its ground).
		Vector3i onEast = east.bodyCellToPlot(r + 4, r - 8, 0, new Vector3i());
		int eastGround = server.computeOnServer(s -> groundAt(s, onEast.x, onEast.z));
		int edgeWalker = server.computeOnServer(s -> standIn(s, "EdgeWalker", onEast.x + 0.5, eastGround, onEast.z + 0.5).getId());
		// In the space above Cradle, over the client, 60 blocks past the ceiling.
		org.joml.Vector3d up = cradle.frame(CubeFace.POS_Y).plotToSpace(new org.joml.Vector3d(hereX, top.originY() + r, hereZ), clientTime(context), new org.joml.Vector3d()).normalize();
		org.joml.Vector3d aloft = new org.joml.Vector3d(up).mul(cradle.ceilingRadius() + 60);
		FaceTransform space = cradle.spaceTransform();
		int floater = server.computeOnServer(s -> {
			ServerPlayer player = standIn(s, "Floater", space.originX() + aloft.x, space.originY() + aloft.y, space.originZ() + aloft.z);
			// On its side: a quarter turn about its frame's x axis.
			dev.outercraft.players.Tilts.set(player, (float) Math.sin(Math.PI / 4), 0, 0, (float) Math.cos(Math.PI / 4));
			return player.getId();
		});
		context.waitTicks(60);
		String tracking = server.computeOnServer(s -> {
			ServerPlayer viewer = s.getPlayerList().getPlayers().get(0);
			net.minecraft.world.entity.Entity f = s.overworld().getEntity(floater);
			return f == null ? "the floater is not in the world" : "the floater at " + f.blockPosition() + " in " + Universe.layout().frameAt(f.getX(), f.getY(), f.getZ()) + ", tracked by "
					+ net.fabricmc.fabric.api.networking.v1.PlayerLookup.tracking(f).size() + " (the viewer " + net.fabricmc.fabric.api.networking.v1.PlayerLookup.tracking(f).contains(viewer)
					+ "), mapped distance " + (int) dev.outercraft.universe.Seams.mapInto(s.overworld(), viewer.position(), f.getX(), f.getY(), f.getZ()).distanceTo(f.position());
		});
		OuterCraft.LOGGER.info("Players apart: {}", tracking);
		int[] seen = context.computeOnClient(mc -> new int[] {mc.level.getEntity(edgeWalker) != null ? 1 : 0, mc.level.getEntity(floater) != null ? 1 : 0,
				dev.outercraft.client.render.ForeignFaceRenderer.foreignPlayersDrawn});
		org.joml.Quaternionf tilt = context.computeOnClient(mc -> dev.outercraft.client.view.PlayerTilts.other(floater));
		OuterCraft.LOGGER.info("Players apart, from Cradle's top face: the one on the east face sent {}, the one in space sent {}; {} drawn from other frames; the floater's tilt {}",
				seen[0] == 1, seen[1] == 1, seen[2], tilt);
		check(seen[0] == 1, "a player just over the edge should be sent to the client");
		check(seen[1] == 1, "a player in space overhead should be sent to the client");
		check(seen[2] >= 2, "both should be drawn, from their own frames: " + seen[2]);
		check(tilt != null && Math.abs(tilt.x - Math.sin(Math.PI / 4)) < 1e-4, "the client should be told the floater's tilt: " + tilt);
		context.runOnClient(mc -> mc.player.setXRot(10));
		context.waitTicks(5);
		context.takeScreenshot("phase6f-player-over-the-edge");

		// One on the top face below; the client goes up beside the floater in space.
		int lander = server.computeOnServer(s -> standIn(s, "Lander", hereX + 4, ground, hereZ).getId());
		org.joml.Vector3d beside = new org.joml.Vector3d(up).mul(cradle.ceilingRadius() + 60).add(4, 0, 0);
		launch(server, space.originX() + beside.x, space.originY() + beside.y, space.originZ() + beside.z, 0, 0, 0);
		server.runOnServer(OuterCraftClientGameTest::letPlayerHover);
		context.waitFor(mc -> isIn(mc.player.getX(), mc.player.getY(), mc.player.getZ(), cradle.spaceFrame()), 100);
		context.waitTicks(60);
		int[] fromSpace = context.computeOnClient(mc -> new int[] {mc.level.getEntity(lander) != null ? 1 : 0, dev.outercraft.client.render.ForeignFaceRenderer.foreignPlayersDrawn});
		OuterCraft.LOGGER.info("Players apart, from the space above Cradle: the one on the ground below sent {}; {} drawn from other frames", fromSpace[0] == 1, fromSpace[1]);
		check(fromSpace[0] == 1, "a player on the ground below should be sent to a client in space");
		check(fromSpace[1] >= 1, "the one on the ground should be drawn, from its face's map: " + fromSpace[1]);
		context.runOnClient(mc -> {
			org.joml.Vector3d to = new org.joml.Vector3d(-4, 0, 0);
			aim(mc, new net.minecraft.world.phys.Vec3(to.x, to.y, to.z));
			mc.gui.hud.getChat().clearMessages(false);
		});
		context.waitTicks(10);
		context.takeScreenshot("phase6f-player-floating-on-its-side");

		// Sleeping with others about: the client goes to bed in the dark on Cradle's bottom face while the
		// stand-in on its top face is in daylight (and the one in space can sleep nowhere); they do not
		// count as awake, so the night is skipped all the same. (The one on the east face goes first: it may
		// be in the dark there, and someone in the dark awake rightly keeps the night from being skipped.)
		server.runOnServer(s -> removeStandIn(s, "EdgeWalker"));
		command(server, "difficulty peaceful");
		command(server, "execute as @p run oc tp cradle bottom");
		settle(context, connection);
		server.runOnServer(s -> {
			ServerPlayer player = s.getPlayerList().getPlayers().get(0);
			player.getAbilities().flying = false;
			player.onUpdateAbilities();
		});
		context.waitTicks(20);
		BlockPos bed = placeBed(server);
		long skippedBefore = server.computeOnServer(s -> dev.outercraft.universe.UniverseClock.skipped());
		command(server, "gamerule advance_time true");
		String slept = trySleeping(server, bed);
		check(slept.equals("asleep"), "the client should be able to sleep in the dark on Cradle's bottom face: " + slept);
		context.waitFor(mc -> mc.player.isSleeping(), 40);
		OuterCraft.LOGGER.info("Players apart: in bed; who could sleep: {}", (Object) server.computeOnServer(s -> s.overworld().players().stream()
				.map(p -> p.getName().getString() + (p.isSleeping() ? " asleep" : dev.outercraft.environment.NightSkip.couldSleep(s.overworld(), p) ? " awake in the dark" : " not counted"))
				.toList().toString()));
		context.waitFor(mc -> !mc.player.isSleeping(), 400);
		command(server, "gamerule advance_time false");
		long skipped = server.computeOnServer(s -> dev.outercraft.universe.UniverseClock.skipped()) - skippedBefore;
		OuterCraft.LOGGER.info("Players apart: slept on Cradle's bottom face with a player in daylight on its top and one in space; the system moved {} ticks forward", skipped);
		check(skipped > 0, "the night should be skipped though others are in daylight or in space");
		server.runOnServer(OuterCraftClientGameTest::letPlayerHover);

		server.runOnServer(s -> {
			for (String name : new String[] {"Floater", "Lander"}) {
				removeStandIn(s, name);
			}
		});
		command(server, "execute as @p run oc tp cradle top");
		settle(context, connection);
	}

	/** The first free cell over the ground of a column, its chunk made if need be (the level's own answer is the bottom of the world for a chunk not loaded). */
	private static int groundAt(MinecraftServer s, int x, int z) {
		return s.overworld().getChunkAt(new BlockPos(x, 0, z)).getHeight(net.minecraft.world.level.levelgen.Heightmap.Types.MOTION_BLOCKING, x, z) + 1;
	}

	/** A player held by the server with no client of its own, told to every client as any player is, at a place. */
	private static ServerPlayer standIn(MinecraftServer s, String name, double x, double y, double z) {
		ServerLevel level = s.overworld();
		com.mojang.authlib.GameProfile profile = new com.mojang.authlib.GameProfile(java.util.UUID.nameUUIDFromBytes(("outercraft-stand-in-" + name).getBytes()), name);
		net.fabricmc.fabric.api.entity.FakePlayer player = net.fabricmc.fabric.api.entity.FakePlayer.get(level, profile);
		player.setPos(x, y, z);
		// Its chunk loaded, as a real player's is round them (the game only sends things in loaded chunks).
		level.setChunkForced(net.minecraft.core.SectionPos.blockToSectionCoord(x), net.minecraft.core.SectionPos.blockToSectionCoord(z), true);
		s.getPlayerList().broadcastAll(net.minecraft.network.protocol.game.ClientboundPlayerInfoUpdatePacket.createPlayerInitializing(java.util.List.of(player)));
		level.addNewPlayer(player);
		return player;
	}

	private static void removeStandIn(MinecraftServer s, String name) {
		ServerLevel level = s.overworld();
		java.util.UUID id = java.util.UUID.nameUUIDFromBytes(("outercraft-stand-in-" + name).getBytes());

		if (level.getPlayerByUUID(id) instanceof ServerPlayer player) {
			level.removePlayerImmediately(player, net.minecraft.world.entity.Entity.RemovalReason.DISCARDED);
			level.setChunkForced(player.chunkPosition().x(), player.chunkPosition().z(), false);
		}

		s.getPlayerList().broadcastAll(new net.minecraft.network.protocol.game.ClientboundPlayerInfoRemovePacket(java.util.List.of(id)));
	}

	private static void checkSealedRooms(ClientGameTestContext context, TestServerContext server, TestServerConnection connection, Universe universe) {
		BodySpec pebble = universe.bodies().get(dev.outercraft.universe.SystemGenerator.HOME_MOON);
		FaceTransform top = pebble.faceTransform(CubeFace.POS_Y);
		int x0 = top.originX() + 10, z0 = top.originZ() + 10;
		command(server, "gamemode creative @p");
		server.runOnServer(OuterCraftClientGameTest::letPlayerHover);
		teleport(server, x0 + 2.5, PlotLayout.SURFACE_Y + 30, z0 + 2.5, 0, 0);
		settle(context, connection);
		command(server, "execute as @p at @s run oc time until noon");
		context.waitTicks(5);
		outOfShadow(context, server, universe, pebble);

		// Stone under it, a floor of stone, 5 by 3 by 5 of air inside glass walls and roof.
		int floor = server.computeOnServer(s -> {
			ServerLevel level = s.overworld();
			int highest = Integer.MIN_VALUE;

			for (int x = x0 - 1; x <= x0 + 5; x++) {
				for (int z = z0 - 1; z <= z0 + 5; z++) {
					highest = Math.max(highest, level.getHeight(net.minecraft.world.level.levelgen.Heightmap.Types.MOTION_BLOCKING, x, z));
				}
			}

			int y = highest;

			for (int x = x0 - 1; x <= x0 + 5; x++) {
				for (int z = z0 - 1; z <= z0 + 5; z++) {
					for (int dy = -4; dy <= 4; dy++) {
						boolean wall = x == x0 - 1 || x == x0 + 5 || z == z0 - 1 || z == z0 + 5 || dy == 4;
						net.minecraft.world.level.block.state.BlockState state = dy <= 0 ? net.minecraft.world.level.block.Blocks.STONE.defaultBlockState()
								: wall ? net.minecraft.world.level.block.Blocks.GLASS.defaultBlockState() : net.minecraft.world.level.block.Blocks.AIR.defaultBlockState();
						level.setBlock(new BlockPos(x, y + dy, z), state, 3);
					}
				}
			}

			return y;
		});
		check(server.computeOnServer(s -> dev.outercraft.environment.LocalAir.air(pebble)) == dev.outercraft.universe.PlanetType.Air.NONE, pebble.name() + " should be airless");
		teleport(server, x0 + 2.5, floor + 1, z0 + 2.5, 0, 10);
		settle(context, connection);
		Object[] empty = roomAroundPlayer(server);
		OuterCraft.LOGGER.info("A glass room just built on {}: {}", pebble.name(), empty == null ? "none found" : java.util.Arrays.toString(empty));
		check(empty != null && (int) empty[0] == 75 && (int) empty[1] == 0 && empty[3] == null, "a room just built should be found, 75 blocks of air, no plants, no air yet: "
				+ (empty == null ? null : java.util.Arrays.toString(empty)));

		// Four plants: grass in the floor's corners.
		server.runOnServer(s -> {
			for (int[] c : new int[][] {{0, 0}, {4, 0}, {0, 4}, {4, 4}}) {
				s.overworld().setBlock(new BlockPos(x0 + c[0], floor, z0 + c[1]), net.minecraft.world.level.block.Blocks.GRASS_BLOCK.defaultBlockState(), 3);
			}
		});
		// Puffs rising from the grass while it fills (the player looking across at a corner, the sky behind).
		teleport(server, x0 + 2.5, floor + 1, z0 + 2.5, 135, 5);
		context.waitTicks(40);
		context.runOnClient(mc -> mc.gui.hud.getChat().clearMessages(false));
		context.takeScreenshot("phase6e-sealed-room-filling");
		teleport(server, x0 + 2.5, floor + 1, z0 + 2.5, 0, 10);
		context.waitTicks(360);
		Object[] thin = roomAroundPlayer(server);
		OuterCraft.LOGGER.info("The room with four grass blocks, 400 ticks on: {}", thin == null ? "none" : java.util.Arrays.toString(thin));
		check(thin != null && (int) thin[1] == 4 && thin[3] == dev.outercraft.universe.PlanetType.Air.THIN, "the room's air should be thin by now: " + java.util.Arrays.toString(thin));
		context.waitTicks(820);
		Object[] full = roomAroundPlayer(server);
		OuterCraft.LOGGER.info("The room, 1220 ticks on: {}", java.util.Arrays.toString(full));
		check(full != null && full[3] == dev.outercraft.universe.PlanetType.Air.BREATHABLE, "the room's air should be breathable by now: " + java.util.Arrays.toString(full));
		check(context.computeOnClient(mc -> dev.outercraft.environment.LocalAir.airAround(mc.player)) == dev.outercraft.universe.PlanetType.Air.BREATHABLE,
				"the client should be told the room's air is breathable");

		// A torch in it stays lit; the player breathes.
		BlockPos torch = new BlockPos(x0 + 1, floor + 1, z0 + 3);
		server.runOnServer(s -> s.overworld().setBlock(torch, net.minecraft.world.level.block.Blocks.TORCH.defaultBlockState(), 3));
		check(server.computeOnServer(s -> s.overworld().getBlockState(torch).is(net.minecraft.world.level.block.Blocks.TORCH)), "a torch in the breathable room should stay lit");
		command(server, "gamemode survival @p");
		int breathing = airUsed(context, server, 40);
		context.runOnClient(mc -> mc.gui.hud.getChat().clearMessages(false));
		context.waitTicks(2);
		context.takeScreenshot("phase6e-sealed-room");

		// A pane broken: the air leaks out (75 blocks of it in under 2 seconds), then the torch goes out and breath runs down.
		BlockPos pane = new BlockPos(x0 + 5, floor + 2, z0 + 2);
		server.runOnServer(s -> s.overworld().setBlock(pane, net.minecraft.world.level.block.Blocks.AIR.defaultBlockState(), 3));
		context.waitTicks(6);
		Object[] leaking = roomAroundPlayer(server);
		boolean litWhileLeaking = server.computeOnServer(s -> s.overworld().getBlockState(torch).is(net.minecraft.world.level.block.Blocks.TORCH));
		context.runOnClient(mc -> mc.gui.hud.getChat().clearMessages(false));
		context.takeScreenshot("phase6e-sealed-room-leaking");
		// Tick by tick: how fast the player goes, and whether they crawl, on the way out.
		boolean crawled = false;
		double fastest = 0;
		StringBuilder speeds = new StringBuilder();

		for (int tick = 0; tick < 80; tick++) {
			context.waitTicks(1);
			Object[] now = context.computeOnClient(mc -> new Object[] {mc.player.getPose(), mc.player.getDeltaMovement().length(), mc.player.getX()});
			crawled |= now[0] == net.minecraft.world.entity.Pose.SWIMMING;
			fastest = Math.max(fastest, (double) now[1]);

			if (tick < 30) {
				speeds.append(String.format(java.util.Locale.ROOT, " %.2f%s", (double) now[1], now[0] == net.minecraft.world.entity.Pose.SWIMMING ? "c" : ""));
			}
		}

		// The player, standing off the line of the hole a block across at head height, thrown out through it crawling, not caught on its side.
		double[] blown = context.computeOnClient(mc -> new double[] {mc.player.getX(), mc.player.getY(), mc.player.getZ()});
		OuterCraft.LOGGER.info("The rush of air out of the room: the player from {}, {}, {} to {}, {}, {}, the hole at {}; crawled {}, at most {} blocks a tick; speeds (c: crawling){}",
				x0 + 2.5, floor + 1, z0 + 2.5, blown[0], blown[1], blown[2], pane, crawled, fastest, speeds);
		check(blown[0] > pane.getX() + 1, "the rush of air should throw the player out through the hole, not catch them on its side: " + java.util.Arrays.toString(blown));
		check(crawled, "the player should crawl through a hole a block across");
		Object[] broken = roomAroundPlayer(server);
		boolean torchOut = server.computeOnServer(s -> dev.outercraft.block.BurntOut.lit(s.overworld().getBlockState(torch)) != null);
		int choking = airUsed(context, server, 40);
		boolean vacuum = context.computeOnClient(mc -> dev.outercraft.environment.LocalAir.isAirless(mc.player));
		OuterCraft.LOGGER.info("In the room: {} air used in 40 ticks; broken open: 6 ticks on {} (torch lit {}), 86 ticks on {}, torch burnt out {}, {} air used in 40 ticks, a vacuum on the client {}",
				breathing, leaking == null ? "gone" : java.util.Arrays.toString(leaking), litWhileLeaking, broken == null ? "gone" : java.util.Arrays.toString(broken), torchOut, choking,
				vacuum);
		check(breathing <= 0, "the player should not lose air in the breathable room: " + breathing);
		check(leaking != null && (boolean) leaking[4] && (double) leaking[2] > 0.5 && (double) leaking[2] < 1, "a room just broken open should be leaking its air: "
				+ java.util.Arrays.toString(leaking));
		check(litWhileLeaking, "the torch should stay lit while there is still air");
		check(broken == null, "a room broken open should be empty and gone after its time");
		check(torchOut, "the torch should burn out when the room's air is gone");
		check(choking > 10, "the player should lose air once the room is broken open: " + choking);
		check(vacuum, "the client should be told the air is gone");
		context.runOnClient(mc -> mc.gui.hud.getChat().clearMessages(false));
		context.waitTicks(2);
		context.takeScreenshot("phase6e-sealed-room-broken");

		// Closed again: empty at first, then filling. (The rush of air out may have thrown the player out through the
		// break, and hurt them landing: back in, whole, in creative so the vacuum does not finish them while it fills.)
		command(server, "gamemode creative @p");
		teleport(server, x0 + 2.5, floor + 1, z0 + 2.5, 0, 10);
		server.runOnServer(s -> {
			ServerPlayer player = s.getPlayerList().getPlayers().get(0);
			player.setDeltaMovement(net.minecraft.world.phys.Vec3.ZERO);
			player.setHealth(player.getMaxHealth());
			player.setAirSupply(player.getMaxAirSupply());
			player.connection.send(new net.minecraft.network.protocol.game.ClientboundSetEntityMotionPacket(player));
		});
		context.waitTicks(5);
		server.runOnServer(s -> s.overworld().setBlock(pane, net.minecraft.world.level.block.Blocks.GLASS.defaultBlockState(), 3));
		context.waitTicks(15);
		Object[] closed = roomAroundPlayer(server);
		context.waitTicks(400);
		Object[] refilled = roomAroundPlayer(server);
		OuterCraft.LOGGER.info("Closed again: {}; 400 ticks on: {}", closed == null ? "none" : java.util.Arrays.toString(closed), refilled == null ? "none" : java.util.Arrays.toString(refilled));
		check(closed != null && (double) closed[2] < 0.05, "a room closed again should start empty: " + java.util.Arrays.toString(closed));
		check(refilled != null && refilled[3] == dev.outercraft.universe.PlanetType.Air.THIN, "a room closed again should fill again: " + java.util.Arrays.toString(refilled));
		server.runOnServer(s -> s.getPlayerList().getPlayers().get(0).setAirSupply(300));
		command(server, "gamemode creative @p");
	}

	/**
	 * 6e milestone 2: creeper dungeons. Under the middle of Cradle's top face there are dungeons, some
	 * with creeper spawners, as {@code Dungeons.creeper} says, and those rooms' chests hold the creeper
	 * dungeon's loot (gunpowder); the others the game's. A screenshot inside a creeper dungeon.
	 */
	private static void checkDungeons(ClientGameTestContext context, TestServerContext server, TestServerConnection connection, Universe universe) {
		BodySpec home = universe.bodies().get(dev.outercraft.universe.SystemGenerator.HOME);
		FaceTransform top = home.faceTransform(CubeFace.POS_Y);
		// (Few of the game's tries land in rock round a cave: some 2 to 7 in 256 chunks, by the world's seed and where it lies. 8 chunks
		// across held 5 at home's old place before Phase 7c.4, and 2 to 3 at its new one.)
		int across = 16;
		// Each dungeon's spawner, whether a creeper's, whether Dungeons says so, and how many of its chests have the creeper loot or the game's.
		java.util.List<Object[]> rooms = server.computeOnServer(s -> {
			ServerLevel level = s.overworld();
			java.util.List<Object[]> found = new java.util.ArrayList<>();

			for (int cx = (top.originX() >> 4) - across / 2; cx < (top.originX() >> 4) + across / 2; cx++) {
				for (int cz = (top.originZ() >> 4) - across / 2; cz < (top.originZ() >> 4) + across / 2; cz++) {
					var chunk = level.getChunk(cx, cz);

					for (var entity : java.util.List.copyOf(chunk.getBlockEntities().values())) {
						if (entity instanceof net.minecraft.world.level.block.entity.SpawnerBlockEntity spawner) {
							BlockPos pos = spawner.getBlockPos();
							var shown = spawner.getSpawner().getOrCreateDisplayEntity(level, pos);
							boolean creeper = shown != null && shown.getType() == net.minecraft.world.entity.EntityTypes.CREEPER;

							// (A mineshaft's cave spiders' spawner is no dungeon's.)
							if (shown != null && shown.getType() == net.minecraft.world.entity.EntityTypes.CAVE_SPIDER) {
								continue;
							}

							int gunpowder = 0, plain = 0;

							for (BlockPos near : BlockPos.betweenClosed(pos.offset(-4, -1, -4), pos.offset(4, 1, 4))) {
								if (level.getBlockEntity(near) instanceof net.minecraft.world.level.block.entity.ChestBlockEntity chest && chest.getLootTable() != null) {
									if (chest.getLootTable().equals(dev.outercraft.worldgen.Dungeons.CREEPER_CHEST)) {
										gunpowder++;
									} else if (chest.getLootTable().equals(net.minecraft.world.level.storage.loot.BuiltInLootTables.SIMPLE_DUNGEON)) {
										plain++;
									}
								}
							}

							found.add(new Object[] {pos.immutable(), creeper, dev.outercraft.worldgen.Dungeons.creeper(level.getSeed(), pos.getX(), pos.getY(), pos.getZ()), gunpowder, plain});
						}
					}
				}
			}

			return found;
		});

		long creepers = rooms.stream().filter(r -> (boolean) r[1]).count();
		OuterCraft.LOGGER.info("Dungeons under {} chunks across the middle of {}'s top face: {}, {} with creeper spawners", across, home.name(), rooms.size(), creepers);

		for (Object[] room : rooms) {
			OuterCraft.LOGGER.info("  a dungeon at {}: creeper spawner {} (expected {}), {} chests of the creeper loot, {} of the game's", room[0], room[1], room[2], room[3], room[4]);
			check(room[1] == room[2], "a dungeon's spawner should be a creeper's exactly when Dungeons says so: " + java.util.Arrays.toString(room));
			check((boolean) room[1] ? (int) room[4] == 0 : (int) room[3] == 0, "a dungeon's chests should match its spawner: " + java.util.Arrays.toString(room));
		}

		// (Since Phase 7c.4 home is somewhere else in the world, and fewer fall round the middle of its top face: 2 in 16 chunks
		// across, against 5 in 8 where it was.)
		check(rooms.size() >= 2, "there should be dungeons under Cradle: " + rooms.size());
		check(creepers >= 1, "some dungeons should have creeper spawners");
		Object[] room = rooms.stream().filter(r -> (boolean) r[1] && (int) r[3] > 0).findFirst().orElse(rooms.stream().filter(r -> (boolean) r[1]).findFirst().orElseThrow());
		BlockPos at = (BlockPos) room[0];
		teleport(server, at.getX() + 2.5, at.getY(), at.getZ() + 0.5, 90, 15);
		settle(context, connection);
		context.runOnClient(mc -> mc.gui.hud.getChat().clearMessages(false));
		context.waitTicks(2);
		context.takeScreenshot("phase6e-creeper-dungeon");
	}

	/**
	 * 6e milestone 1: the game's structures on faces. Every structure started on Cradle's faces lies
	 * wholly inside its face; Cradle has villages, and one visited stands on the ground, inside its face,
	 * with villagers; mineshafts are there too. A moon's ruined portals and anything else on it are
	 * counted. A screenshot of the village from above.
	 */
	private static void checkStructures(ClientGameTestContext context, TestServerContext server, TestServerConnection connection, Universe universe) {
		BodySpec home = universe.bodies().get(dev.outercraft.universe.SystemGenerator.HOME);
		BodySpec pebble = universe.bodies().get(dev.outercraft.universe.SystemGenerator.HOME_MOON);
		java.util.Map<String, Integer> all = new java.util.TreeMap<>();
		java.util.Map<String, Integer> onPebble = new java.util.TreeMap<>();
		int misfits = 0;

		for (CubeFace face : CubeFace.values()) {
			for (BodySpec body : java.util.List.of(home, pebble)) {
				Object[] starts = server.computeOnServer(s -> startsOnFace(s.overworld(), universe, body, face));
				@SuppressWarnings("unchecked")
				java.util.Map<String, Integer> kinds = (java.util.Map<String, Integer>) starts[0];
				kinds.forEach((kind, n) -> (body == home ? all : onPebble).merge(kind, n, Integer::sum));
				misfits += (int) starts[1];
			}
		}

		OuterCraft.LOGGER.info("Structures started on {}: {}; on {}: {}; {} not fitting their face", home.name(), all, pebble.name(), onPebble, misfits);
		check(misfits == 0, misfits + " structures were started that do not fit their face");
		check(all.keySet().stream().anyMatch(k -> k.startsWith("village")), home.name() + " should have a village: " + all);
		check(all.containsKey("mineshaft"), home.name() + " should have mineshafts: " + all);
		check(all.containsKey("pillager_outpost"), home.name() + " should have a pillager outpost: " + all);
		check(!all.containsKey("stronghold"), "no strongholds on planets: " + all);

		// The nearest village to the middle of each face, as the game's own locating finds it.
		BlockPos village = null;

		for (CubeFace face : CubeFace.values()) {
			FaceTransform map = home.faceTransform(face);
			BlockPos found = server.computeOnServer(s -> {
				ServerLevel level = s.overworld();
				var villages = level.registryAccess().lookupOrThrow(Registries.STRUCTURE).getOrThrow(net.minecraft.tags.StructureTags.VILLAGE);
				var nearest = level.getChunkSource().getGenerator().findNearestMapStructure(level, villages, new BlockPos(map.originX(), PlotLayout.SURFACE_Y, map.originZ()), 2, false);
				return nearest == null ? null : nearest.getFirst();
			});

			if (found != null && universe.bodyAt(found.getX(), found.getZ()) == home && village == null) {
				village = found;
			}
		}

		check(village != null, "locating should find a village on " + home.name());
		BlockPos at = village;
		command(server, "gamemode creative @p");
		server.runOnServer(OuterCraftClientGameTest::letPlayerHover);
		command(server, "weather clear");
		teleport(server, at.getX() + 0.5, PlotLayout.SURFACE_Y + 60, at.getZ() + 0.5, 0, 80);
		settle(context, connection);
		command(server, "execute as @p at @s run oc time until noon");
		context.waitTicks(40);
		connection.waitForChunksRender();

		Object[] seen = server.computeOnServer(s -> {
			ServerLevel level = s.overworld();
			var chunk = level.getChunk(at.getX() >> 4, at.getZ() >> 4);
			var start = chunk.getAllStarts().values().stream().filter(net.minecraft.world.level.levelgen.structure.StructureStart::isValid).findFirst().orElse(null);

			if (start == null) {
				return new Object[] {false, 0, 0, 0, 0.0};
			}

			var box = start.getBoundingBox();
			int villagers = level.getEntitiesOfClass(net.minecraft.world.entity.npc.villager.Villager.class,
					net.minecraft.world.phys.AABB.of(box).inflate(16)).size();
			int ground = level.getHeight(net.minecraft.world.level.levelgen.Heightmap.Types.WORLD_SURFACE, box.getCenter().getX(), box.getCenter().getZ());
			StringBuilder heights = new StringBuilder();

			for (int dx = -1; dx <= 1; dx++) {
				for (int dz = -1; dz <= 1; dz++) {
					int hx = box.getCenter().getX() + dx * box.getXSpan() / 3, hz = box.getCenter().getZ() + dz * box.getZSpan() / 3;
					heights.append(' ').append(level.getHeight(net.minecraft.world.level.levelgen.Heightmap.Types.OCEAN_FLOOR, hx, hz));
				}
			}

			// Each piece on the ground beside it (a village on a hillside follows the slope, its box far taller than any piece).
			int onGround = 0;

			for (var piece : start.getPieces()) {
				var pb = piece.getBoundingBox();
				int beside = level.getHeight(net.minecraft.world.level.levelgen.Heightmap.Types.OCEAN_FLOOR, pb.minX() - 1, pb.getCenter().getZ());
				onGround += Math.abs(beside - pb.minY()) <= 6 ? 1 : 0;
			}

			OuterCraft.LOGGER.info("  the village's box {}; ground heights across it{}; {} of its {} pieces on the ground beside them", box, heights, onGround, start.getPieces().size());
			return new Object[] {dev.outercraft.worldgen.FacedStructures.fits(universe, box), villagers, ground - box.minY(), box.getXSpan(), (double) onGround / start.getPieces().size()};
		});
		OuterCraft.LOGGER.info("A village on {} at {}: fits its face {}, {} villagers, ground {} over its box's bottom, {} across", home.name(), at, seen[0], seen[1], seen[2], seen[3]);
		check((boolean) seen[0], "the village should fit its face");
		check((int) seen[1] >= 1, "the village should have villagers: " + seen[1]);
		check((double) seen[4] >= 0.6, "the village should stand on the ground: " + seen[4] + " of its pieces on the ground beside them");
		context.runOnClient(mc -> mc.gui.hud.getChat().clearMessages(false));
		context.waitTicks(2);
		context.takeScreenshot("phase6e-village");
	}

	private static void checkTerraforming(ClientGameTestContext context, TestServerContext server, TestServerConnection connection, Universe universe) {
		BodySpec body = universe.bodies().stream().filter(b -> universe.type(b) == dev.outercraft.universe.PlanetType.ICY_MOON)
				.min(java.util.Comparator.comparingInt(BodySpec::halfWidth)).orElse(null);
		check(body != null, "the test world should have an icy moon");
		String name = body.name().toLowerCase(java.util.Locale.ROOT);
		double need = dev.outercraft.environment.Terraforming.treesNeeded(body);
		FaceTransform top = body.faceTransform(CubeFace.POS_Y);
		// A corner of the top face away from its geysers, where the trees are grown.
		dev.outercraft.worldgen.IcyMoon icy = PlanetTerrain.of(body).icy();
		int[] corner = java.util.stream.Stream.of(new int[] {-20, -20}, new int[] {-20, 20}, new int[] {20, -20}, new int[] {20, 20})
				.max(java.util.Comparator.comparingDouble(c -> icy.geysers().stream().filter(g -> g.face() == CubeFace.POS_Y)
						.mapToDouble(g -> Math.hypot(g.lx() - c[0], g.lz() - c[1])).min().orElse(1e9))).orElseThrow();
		int cx = top.originX() + corner[0], cz = top.originZ() + corner[1];

		command(server, "gamemode creative @p");
		server.runOnServer(OuterCraftClientGameTest::letPlayerHover);
		command(server, "weather clear");
		// Nothing grows by itself meanwhile (grass spreading over the dirt floor), so what is counted is known.
		command(server, "gamerule random_tick_speed 0");
		command(server, "execute as @p run oc tp " + name + " top " + corner[0] + " " + corner[1]);
		settle(context, connection);
		// Noon where the player now is (a teleport lands a tick or so later than the command), out of the planet's shadow.
		command(server, "execute as @p at @s run oc time until noon");
		context.waitTicks(5);
		outOfShadow(context, server, universe, body);
		check(server.computeOnServer(s -> dev.outercraft.environment.LocalAir.air(body)) == dev.outercraft.universe.PlanetType.Air.NONE, body.name() + " should start airless");
		check(context.computeOnClient(mc -> dev.outercraft.environment.LocalAir.isAirless(mc.player)), body.name() + " should start airless on the client");

		// A floor of dirt over the ground, 33 across, with open space over it; saplings on it every 5 blocks.
		int floor = server.computeOnServer(s -> {
			ServerLevel level = s.overworld();
			int highest = Integer.MIN_VALUE;

			for (int x = cx - 16; x <= cx + 16; x++) {
				for (int z = cz - 16; z <= cz + 16; z++) {
					highest = Math.max(highest, level.getHeight(net.minecraft.world.level.levelgen.Heightmap.Types.MOTION_BLOCKING, x, z));
				}
			}

			int y = highest + 2;

			for (int x = cx - 16; x <= cx + 16; x++) {
				for (int z = cz - 16; z <= cz + 16; z++) {
					level.setBlock(new BlockPos(x, y, z), Blocks.DIRT.defaultBlockState(), 2);

					for (int dy = 1; dy <= 14; dy++) {
						level.setBlock(new BlockPos(x, y + dy, z), Blocks.AIR.defaultBlockState(), 2);
					}
				}
			}

			return y;
		});
		java.util.List<BlockPos> spots = new java.util.ArrayList<>();

		for (int i = -3; i <= 3; i++) {
			for (int j = -3; j <= 3; j++) {
				spots.add(new BlockPos(cx + 5 * i, floor + 1, cz + 5 * j));
			}
		}

		java.util.concurrent.atomic.AtomicInteger next = new java.util.concurrent.atomic.AtomicInteger();
		// Off the grid, at the floor's edges on the side where no trees grow (only the first 28 spots, x up to cx, are used):
		// a stand for the player and the places for the hand-placed blocks, the grass and the crop.
		BlockPos stand = new BlockPos(cx + 16, floor + 1, cz + 16), patch = new BlockPos(cx + 16, floor, cz), crop = new BlockPos(cx + 16, floor, cz - 16);

		// Plant blocks placed by hand: a tree's trunk and leaves, grass and a ripe crop. None of it counts.
		double handPlaced = server.computeOnServer(s -> {
			ServerLevel level = s.overworld();
			BlockPos base = new BlockPos(cx + 12, floor + 1, cz - 8);

			for (int dy = 0; dy < 5; dy++) {
				level.setBlock(base.above(dy), Blocks.OAK_LOG.defaultBlockState(), 3);
			}

			for (int dx = -2; dx <= 2; dx++) {
				for (int dz = -2; dz <= 2; dz++) {
					level.setBlock(base.offset(dx, 5, dz), Blocks.OAK_LEAVES.defaultBlockState(), 3);
				}
			}

			level.setBlock(base.offset(2, -1, 0), Blocks.GRASS_BLOCK.defaultBlockState(), 3);
			level.setBlock(base.offset(0, -1, 2), Blocks.FARMLAND.defaultBlockState(), 3);
			level.setBlock(base.offset(0, 0, 2), ((net.minecraft.world.level.block.CropBlock) Blocks.WHEAT).getStateForAge(7), 3);
			return dev.outercraft.environment.Terraforming.grown(body);
		});
		check(handPlaced == 0, body.name() + ": blocks placed by hand should count for nothing, counted " + handPlaced);

		// Nothing burns in a vacuum: torches and lanterns go out as they are set down (and give themselves back when broken), and
		// nothing relights them; redstone torches work.
		java.util.Map<String, Integer> airless = lightFires(context, server, new BlockPos(cx + 8, floor, cz + 8), "terraform-" + name + "-burnt-out");
		OuterCraft.LOGGER.info("{} airless: {}", body.name(), airless);
		check(airless.get("torch") == 0 && airless.get("lantern") == 0 && airless.get("wall torch") == 0 && airless.get("fire") == 0 && airless.get("campfire lit") == 0
				&& airless.get("furnace lit") == 0 && airless.get("raw iron left") == 8 && airless.get("relit torch") == 0 && airless.get("relit lantern") == 0,
				body.name() + ": nothing should burn in a vacuum: " + airless);
		check(airless.get("burnt-out torch") == 1 && airless.get("burnt-out lantern") == 1 && airless.get("burnt-out wall torch") == 1 && airless.get("light at the torch") < 8,
				body.name() + ": torches and lanterns should go out where they are set down in a vacuum: " + airless);
		check(airless.get("torch spot drops a torch") == 1 && airless.get("lantern spot drops a lantern") == 1, body.name() + ": a burnt-out torch or lantern should give itself back: " + airless);
		check(airless.get("redstone torch") == 1, body.name() + ": a redstone torch should still be placed in a vacuum");

		// Trees until its air turns thin.
		int thinTrees = (int) Math.ceil(dev.outercraft.environment.Terraforming.THIN_AT * need);
		int grew = growTrees(server, spots, next, thinTrees);
		double[] thin = server.computeOnServer(s -> new double[] {dev.outercraft.environment.Terraforming.grown(body), dev.outercraft.environment.Terraforming.progress(body)});
		check(grew == thinTrees && thin[0] == grew, body.name() + ": " + thinTrees + " trees should have grown and counted, " + grew + " grew and " + thin[0] + " counted");
		check(server.computeOnServer(s -> dev.outercraft.environment.LocalAir.air(body)) == dev.outercraft.universe.PlanetType.Air.THIN,
				body.name() + " should have thin air at " + thin[1]);
		teleport(server, stand.getX() + 0.5, stand.getY() + 2, stand.getZ() + 0.5, 135, -10);
		settle(context, connection);
		context.waitTicks(30);
		double clientThin = context.computeOnClient(mc -> dev.outercraft.environment.Terraforming.progress(body));
		boolean vacuum = context.computeOnClient(mc -> dev.outercraft.environment.LocalAir.isAirless(mc.player));
		float thinSky = context.computeOnClient(mc -> dev.outercraft.client.render.DistantBodies.spaceness(mc.level, mc.gameRenderer.mainCamera()));
		boolean clouds = context.computeOnClient(mc -> dev.outercraft.environment.CloudShell.of(body) != null);
		context.takeScreenshot("terraform-" + name + "-thin");

		// A player's air in thin air, standing: five times slower than under water.
		command(server, "gamemode survival @p");
		context.waitTicks(10);
		server.runOnServer(s -> s.getPlayerList().getPlayers().get(0).setAirSupply(300));
		context.waitTicks(100);
		int thinAir = server.computeOnServer(s -> s.getPlayerList().getPlayers().get(0).getAirSupply());
		// Five jumps (as the server counts them) cost a little air each, on top of resting's.
		server.runOnServer(s -> s.getPlayerList().getPlayers().get(0).setAirSupply(300));
		context.waitTicks(2);
		server.runOnServer(s -> {
			ServerPlayer player = s.getPlayerList().getPlayers().get(0);
			player.setSprinting(false);

			for (int i = 0; i < 5; i++) {
				player.jumpFromGround();
			}
		});
		context.waitTicks(16);
		int jumped = server.computeOnServer(s -> s.getPlayerList().getPlayers().get(0).getAirSupply());
		server.runOnServer(s -> s.getPlayerList().getPlayers().get(0).setAirSupply(300));
		command(server, "gamemode creative @p");
		server.runOnServer(OuterCraftClientGameTest::letPlayerHover);
		OuterCraft.LOGGER.info("{} with {} trees grown ({} of the way; the client hears {}): vacuum hearing {}, sky like space {}, clouds {}, a player's air 300 -> {} in 100 ticks "
				+ "standing, 300 -> {} in 16 ticks after five jumps", body.name(), grew, thin[1], clientThin, vacuum, thinSky, clouds, thinAir, jumped);
		check(Math.abs(clientThin - thin[1]) < 1e-6, body.name() + ": the client should hear how far along it is, " + clientThin + " for " + thin[1]);
		check(!vacuum && clouds && thinSky > 0.2f && thinSky < 0.9f, body.name() + "'s thin air should carry sound, hold clouds and darken the sky to deep blue: "
				+ vacuum + ", " + clouds + ", " + thinSky);
		check(300 - thinAir >= 9 && 300 - thinAir <= 16, body.name() + ": thin air should take about 12 air in 100 ticks standing, took " + (300 - thinAir));
		// 5.5 for the jumps, 2 at rest.
		check(300 - jumped >= 6 && 300 - jumped <= 9, body.name() + ": five jumps in thin air should take about 5 air more than resting, took " + (300 - jumped) + " in 16 ticks");

		// Thin air lets fire burn, and flint and steel lights burnt-out torches and lanterns again.
		java.util.Map<String, Integer> burning = lightFires(context, server, new BlockPos(cx + 8, floor, cz + 11), "terraform-" + name + "-relit");
		OuterCraft.LOGGER.info("{} with thin air: {}", body.name(), burning);
		check(burning.get("torch") == 1 && burning.get("lantern") == 1 && burning.get("wall torch") == 1 && burning.get("redstone torch") == 1 && burning.get("fire") == 1
				&& burning.get("campfire lit") == 1 && burning.get("furnace lit") == 1 && burning.get("light at the torch") >= 13,
				body.name() + ": everything should burn in thin air: " + burning);
		check(burning.get("relit torch") == 1 && burning.get("relit lantern") == 1, body.name() + ": flint and steel should light burnt-out torches and lanterns where there is air: " + burning);

		// What else grows counts a little: grass spreading onto dirt, a crop ripening, bone meal on grass.
		double[] small = server.computeOnServer(s -> {
			ServerLevel level = s.overworld();
			double before = dev.outercraft.environment.Terraforming.grown(body);
			level.setBlock(patch, Blocks.GRASS_BLOCK.defaultBlockState(), 3);

			for (int i = 0; i < 400; i++) {
				level.getBlockState(patch).randomTick(level, patch, level.getRandom());
			}

			int spread = -1;

			for (BlockPos at : BlockPos.betweenClosed(patch.offset(-1, -3, -1), patch.offset(1, 1, 1))) {
				spread += level.getBlockState(at).is(Blocks.GRASS_BLOCK) ? 1 : 0;
			}

			double afterGrass = dev.outercraft.environment.Terraforming.grown(body);
			level.setBlock(crop, Blocks.FARMLAND.defaultBlockState(), 3);
			net.minecraft.world.level.block.CropBlock wheat = (net.minecraft.world.level.block.CropBlock) Blocks.WHEAT;
			level.setBlock(crop.above(), wheat.getStateForAge(6), 3);
			wheat.growCrops(level, crop.above(), wheat.getStateForAge(6));
			double afterCrop = dev.outercraft.environment.Terraforming.grown(body);
			net.minecraft.world.item.BoneMealItem.growCrop(new net.minecraft.world.item.ItemStack(net.minecraft.world.item.Items.BONE_MEAL), level, patch);
			double afterBloom = dev.outercraft.environment.Terraforming.grown(body);
			return new double[] {spread, afterGrass - before, afterCrop - afterGrass, afterBloom - afterCrop, level.getMaxLocalRawBrightness(patch.above()),
					level.getBrightness(net.minecraft.world.level.LightLayer.SKY, patch.above())};
		});
		OuterCraft.LOGGER.info("{}: grass spread onto {} blocks (light over it {}, sky light {}), counted {}; a crop ripening {}; bone meal on grass {}", body.name(), (int) small[0],
				(int) small[4], (int) small[5], small[1], small[2], small[3]);
		check(small[0] > 0 && Math.abs(small[1] - small[0] / dev.outercraft.environment.Terraforming.BLOCKS_PER_TREE) < 1e-9,
				body.name() + ": grass spreading onto " + small[0] + " blocks should count " + small[0] / dev.outercraft.environment.Terraforming.BLOCKS_PER_TREE + ", counted " + small[1]);
		check(Math.abs(small[2] - 0.01) < 1e-9 && Math.abs(small[3] - 0.01) < 1e-9, body.name() + ": a crop ripening and bone meal on grass should count 0.01 each: " + small[2] + ", " + small[3]);

		// Trees until halfway: rain.
		int wetTrees = (int) Math.ceil(dev.outercraft.environment.Terraforming.WET_AT * need - server.computeOnServer(s -> dev.outercraft.environment.Terraforming.grown(body)));
		growTrees(server, spots, next, wetTrees);
		command(server, "weather rain");
		context.waitTicks(80);
		Object[] rain = server.computeOnServer(s -> {
			ServerLevel level = s.overworld();
			BlockPos open = level.getHeightmapPos(net.minecraft.world.level.levelgen.Heightmap.Types.MOTION_BLOCKING, stand.offset(0, 0, -3));
			return new Object[] {dev.outercraft.environment.Terraforming.progress(body), level.precipitationAt(open), open};
		});
		Object clientRain = context.computeOnClient(mc -> mc.level.getPrecipitationAt((BlockPos) rain[2]));
		float rainLevel = context.computeOnClient(mc -> mc.level.getRainLevel(1));
		context.takeScreenshot("terraform-" + name + "-rain");
		command(server, "weather clear");
		OuterCraft.LOGGER.info("{} {} of the way: rain {} on the server, {} on the client, rain level {}", body.name(), rain[0], rain[1], clientRain, rainLevel);
		check(rain[1] == Biome.Precipitation.RAIN && clientRain == Biome.Precipitation.RAIN && rainLevel > 0.3f,
				body.name() + " should have rain from halfway (" + rain[0] + "): " + rain[1] + ", " + clientRain + ", " + rainLevel);

		// Trees until its air is breathable.
		int lastTrees = (int) Math.ceil(need - server.computeOnServer(s -> dev.outercraft.environment.Terraforming.grown(body)));
		growTrees(server, spots, next, lastTrees);
		check(server.computeOnServer(s -> dev.outercraft.environment.Terraforming.progress(body)) >= 1
				&& server.computeOnServer(s -> dev.outercraft.environment.LocalAir.air(body)) == dev.outercraft.universe.PlanetType.Air.BREATHABLE,
				body.name() + "'s air should be breathable once " + need + " trees' worth has grown (" + next.get() + " saplings planted)");
		context.waitTicks(30);
		float clearSky = context.computeOnClient(mc -> dev.outercraft.client.render.DistantBodies.spaceness(mc.level, mc.gameRenderer.mainCamera()));
		command(server, "gamemode survival @p");
		context.waitTicks(10);
		server.runOnServer(s -> s.getPlayerList().getPlayers().get(0).setAirSupply(280));
		context.waitTicks(45);
		int breathing = server.computeOnServer(s -> s.getPlayerList().getPlayers().get(0).getAirSupply());
		command(server, "gamemode creative @p");
		server.runOnServer(OuterCraftClientGameTest::letPlayerHover);
		context.takeScreenshot("terraform-" + name + "-breathable");
		// Its own clouds overhead, and its planet in the day sky.
		teleport(server, stand.getX() + 0.5, stand.getY() + 1, stand.getZ() + 0.5, 135, -35);
		context.waitTicks(20);
		context.runOnClient(mc -> mc.gui.hud.getChat().clearMessages(false));
		context.takeScreenshot("terraform-" + name + "-clouds");
		OuterCraft.LOGGER.info("{} terraformed: sky like space {} (thin air's {}), a player's air 280 -> {}", body.name(), clearSky, thinSky, breathing);
		check(clearSky < thinSky - 0.1f, body.name() + "'s sky should be bluer with breathable air: " + clearSky + " against " + thinSky);
		check(breathing == 300, body.name() + ": a player's air should fill up in breathable air, is " + breathing);

		// Animals come to grass round the player: grass laid over the face's ground, looked round every second.
		server.runOnServer(s -> {
			ServerLevel level = s.overworld();
			int edge = body.halfWidth() - 4;

			for (int x = top.originX() - edge; x <= top.originX() + edge; x++) {
				for (int z = top.originZ() - edge; z <= top.originZ() + edge; z++) {
					if (Math.abs(x - cx) <= 17 && Math.abs(z - cz) <= 17) {
						continue;
					}

					BlockPos at = level.getHeightmapPos(net.minecraft.world.level.levelgen.Heightmap.Types.MOTION_BLOCKING_NO_LEAVES, new BlockPos(x, 0, z)).below();

					if (!level.getBlockState(at).isAir() && level.getFluidState(at).isEmpty()) {
						level.setBlock(at, Blocks.GRASS_BLOCK.defaultBlockState(), 2);
					}
				}
			}

			dev.outercraft.environment.Herds.every = 20;
		});
		command(server, "gamerule spawn_mobs true");
		context.waitTicks(200);
		int animals = server.computeOnServer(s -> {
			ServerPlayer player = s.getPlayerList().getPlayers().get(0);
			return s.overworld().getEntitiesOfClass(net.minecraft.world.entity.animal.Animal.class, player.getBoundingBox().inflate(64)).size();
		});
		context.takeScreenshot("terraform-" + name + "-animals");
		server.runOnServer(s -> dev.outercraft.environment.Herds.every = 200);
		command(server, "gamerule spawn_mobs false");
		OuterCraft.LOGGER.info("{} terraformed: {} animals came round in 200 ticks", body.name(), animals);
		check(animals >= 2, body.name() + ": animals should come to grass once its air is breathable, " + animals + " came");
		server.runOnServer(s -> s.overworld().getEntitiesOfClass(net.minecraft.world.entity.animal.Animal.class,
				s.getPlayerList().getPlayers().get(0).getBoundingBox().inflate(96)).forEach(net.minecraft.world.entity.Entity::discard));
		command(server, "oc terraform " + name + " 0");
		command(server, "gamerule random_tick_speed 3");

		// A frozen world terraformed all the way: no cold, and water stays water under the open sky.
		BodySpec frozen = universe.bodies().stream().filter(b -> universe.type(b) == dev.outercraft.universe.PlanetType.FROZEN).findFirst().orElse(null);

		if (frozen == null) {
			OuterCraft.LOGGER.info("No frozen world in this test world to warm");
			return;
		}

		String frozenName = frozen.name().toLowerCase(java.util.Locale.ROOT);
		FaceTransform frozenTop = frozen.faceTransform(CubeFace.POS_Y);
		command(server, "oc terraform " + frozenName + " 100");
		command(server, "execute as @p run oc tp " + frozenName + " top");
		settle(context, connection);
		int ground = server.computeOnServer(s -> {
			ServerLevel level = s.overworld();
			int y = level.getHeight(net.minecraft.world.level.levelgen.Heightmap.Types.MOTION_BLOCKING, frozenTop.originX(), frozenTop.originZ());

			for (int dx = -3; dx <= 3; dx++) {
				for (int dz = -3; dz <= 3; dz++) {
					level.setBlock(new BlockPos(frozenTop.originX() + dx, y, frozenTop.originZ() + dz), Blocks.STONE.defaultBlockState(), 2);

					for (int dy = 1; dy <= 3; dy++) {
						level.setBlock(new BlockPos(frozenTop.originX() + dx, y + dy, frozenTop.originZ() + dz), Blocks.AIR.defaultBlockState(), 2);
					}
				}
			}

			level.setBlock(new BlockPos(frozenTop.originX() + 3, y + 1, frozenTop.originZ() + 3), Blocks.WATER.defaultBlockState(), 3);
			return y + 1;
		});
		teleport(server, frozenTop.originX() + 0.5, ground, frozenTop.originZ() + 0.5, 0, 0);
		command(server, "gamemode survival @p");
		context.waitTicks(100);
		// The game's own freezing of water in a cold biome comes on a random tick now and then: here, made to come 50 times.
		server.runOnServer(s -> {
			for (int i = 0; i < 50; i++) {
				s.overworld().tickPrecipitation(new BlockPos(frozenTop.originX() + 3, ground, frozenTop.originZ() + 3));
			}
		});
		int[] warm = server.computeOnServer(s -> new int[] {s.getPlayerList().getPlayers().get(0).getTicksFrozen(),
				s.overworld().getBlockState(new BlockPos(frozenTop.originX() + 3, ground, frozenTop.originZ() + 3)).is(Blocks.WATER) ? 1 : 0});
		command(server, "gamemode creative @p");
		command(server, "oc terraform " + frozenName + " 0");
		OuterCraft.LOGGER.info("{} terraformed all the way: frost {} after 100 ticks bare, water under the open sky {}", frozen.name(), warm[0], warm[1] == 1 ? "stays" : "froze");
		check(warm[0] == 0 && warm[1] == 1, frozen.name() + " terraformed should be warm: frost " + warm[0] + ", water " + (warm[1] == 1 ? "stays" : "froze"));
	}

	/**
	 * Moves the system forward a little at a time while the player is in a shadow: a moon that keeps
	 * a face toward its planet has the planet in front of its star at that face's noon.
	 */
	private static void outOfShadow(ClientGameTestContext context, TestServerContext server, Universe universe, BodySpec body) {
		long step = Math.max(1, (long) (dev.outercraft.universe.SolarTime.dayLength(universe, body) / 30));

		for (int i = 0; i < 10; i++) {
			double[] sky = server.computeOnServer(s -> {
				ServerPlayer player = s.getPlayerList().getPlayers().get(0);
				double dark = Eclipses.darkness(Eclipses.hiddenAt(universe, player.getX(), player.getY(), player.getZ(), dev.outercraft.universe.UniverseClock.time(s.overworld())));
				return new double[] {dark, s.overworld().environmentAttributes().getValue(net.minecraft.world.attribute.EnvironmentAttributes.SKY_LIGHT_LEVEL, player.position())};
			});
			OuterCraft.LOGGER.info("On {}: eclipse darkness {}, sky light {}", body.name(), sky[0], sky[1]);

			if (sky[0] <= 0) {
				return;
			}

			command(server, "oc time skip " + step);
			context.waitTicks(5);
		}
	}

	/**
	 * Lights what there is to light on a row of the floor eastward from {@code start}, as a player does
	 * (through the game's own handling of a click on a block): a torch and a lantern set on the ground, a
	 * torch on the side of a pillar, a redstone torch, flint and steel struck on the ground, a campfire,
	 * and a furnace with coal and raw iron in it; then flint and steel struck on a burnt-out torch and a
	 * burnt-out lantern. Two seconds on, what each spot holds (1 if so), the raw iron left, the light at
	 * the torch, and whether the torch and lantern spots would drop a torch and a lantern; a screenshot of
	 * the row. The row is cleared after.
	 */
	private static java.util.Map<String, Integer> lightFires(ClientGameTestContext context, TestServerContext server, BlockPos start, String screenshot) {
		BlockPos pillar = start.east(6).above(), wallTorch = pillar.south(), burntTorch = start.east(7).above(), burntLantern = start.east(8).above();
		java.util.Map<String, Integer> what = new java.util.LinkedHashMap<>();
		server.runOnServer(s -> {
			ServerLevel level = s.overworld();
			ServerPlayer player = s.getPlayerList().getPlayers().get(0);

			for (int i = 0; i < 9; i++) {
				level.setBlock(start.east(i), Blocks.DIRT.defaultBlockState(), 3);

				for (int dy = 1; dy <= 2; dy++) {
					level.setBlock(start.east(i).above(dy), Blocks.AIR.defaultBlockState(), 3);
					level.setBlock(start.east(i).above(dy).south(), Blocks.AIR.defaultBlockState(), 3);
				}
			}

			level.setBlock(pillar, Blocks.STONE.defaultBlockState(), 3);
			level.setBlock(burntTorch, dev.outercraft.block.BurntOut.TORCH.defaultBlockState(), 3);
			level.setBlock(burntLantern, dev.outercraft.block.BurntOut.LANTERN.defaultBlockState(), 3);
			net.minecraft.world.item.Item[] items = {net.minecraft.world.item.Items.TORCH, net.minecraft.world.item.Items.LANTERN, net.minecraft.world.item.Items.REDSTONE_TORCH,
					net.minecraft.world.item.Items.FLINT_AND_STEEL, net.minecraft.world.item.Items.CAMPFIRE};

			for (int i = 0; i < items.length; i++) {
				click(player, level, items[i], start.east(i), net.minecraft.core.Direction.UP);
			}

			click(player, level, net.minecraft.world.item.Items.TORCH, pillar, net.minecraft.core.Direction.SOUTH);
			click(player, level, net.minecraft.world.item.Items.FLINT_AND_STEEL, burntTorch, net.minecraft.core.Direction.UP);
			click(player, level, net.minecraft.world.item.Items.FLINT_AND_STEEL, burntLantern, net.minecraft.core.Direction.UP);
			BlockPos furnace = start.east(5).above();
			level.setBlock(furnace, Blocks.FURNACE.defaultBlockState(), 3);

			if (level.getBlockEntity(furnace) instanceof net.minecraft.world.level.block.entity.AbstractFurnaceBlockEntity oven) {
				oven.setItem(0, new net.minecraft.world.item.ItemStack(net.minecraft.world.item.Items.RAW_IRON, 8));
				oven.setItem(1, new net.minecraft.world.item.ItemStack(net.minecraft.world.item.Items.COAL, 4));
			}

			// Fire on the ground goes out by itself in a while, so it is looked for at once.
			what.put("fire", level.getBlockState(start.east(3).above()).is(Blocks.FIRE) ? 1 : 0);
		});
		teleport(server, start.getX() + 4.5, start.getY() + 2.2, start.getZ() - 2, 0, 32);
		context.waitTicks(40);
		// Without the chat over the row.
		context.runOnClient(mc -> mc.gui.hud.getChat().clearMessages(false));
		context.waitTicks(2);
		context.takeScreenshot(screenshot);
		server.runOnServer(s -> {
			ServerLevel level = s.overworld();
			java.util.function.BiFunction<BlockPos, Block, Integer> is = (at, block) -> level.getBlockState(at).is(block) ? 1 : 0;
			java.util.function.Predicate<BlockState> lit = state -> state.getValue(net.minecraft.world.level.block.state.properties.BlockStateProperties.LIT);
			java.util.function.BiFunction<BlockPos, net.minecraft.world.item.Item, Integer> drops = (at, item) ->
					Block.getDrops(level.getBlockState(at), level, at, null).stream().anyMatch(stack -> stack.is(item)) ? 1 : 0;
			BlockState campfire = level.getBlockState(start.east(4).above()), furnace = level.getBlockState(start.east(5).above());
			what.put("torch", is.apply(start.above(), Blocks.TORCH));
			what.put("burnt-out torch", is.apply(start.above(), dev.outercraft.block.BurntOut.TORCH));
			what.put("lantern", is.apply(start.east(1).above(), Blocks.LANTERN));
			what.put("burnt-out lantern", is.apply(start.east(1).above(), dev.outercraft.block.BurntOut.LANTERN));
			what.put("wall torch", is.apply(wallTorch, Blocks.WALL_TORCH));
			what.put("burnt-out wall torch", is.apply(wallTorch, dev.outercraft.block.BurntOut.WALL_TORCH));
			what.put("redstone torch", is.apply(start.east(2).above(), Blocks.REDSTONE_TORCH));
			what.put("campfire lit", campfire.is(Blocks.CAMPFIRE) && lit.test(campfire) ? 1 : 0);
			what.put("furnace lit", furnace.is(Blocks.FURNACE) && lit.test(furnace) ? 1 : 0);
			what.put("raw iron left", level.getBlockEntity(start.east(5).above()) instanceof net.minecraft.world.level.block.entity.AbstractFurnaceBlockEntity f ? f.getItem(0).getCount() : -1);
			what.put("relit torch", is.apply(burntTorch, Blocks.TORCH));
			what.put("relit lantern", is.apply(burntLantern, Blocks.LANTERN));
			what.put("light at the torch", level.getBrightness(net.minecraft.world.level.LightLayer.BLOCK, start.above()));
			what.put("torch spot drops a torch", drops.apply(start.above(), net.minecraft.world.item.Items.TORCH));
			what.put("lantern spot drops a lantern", drops.apply(start.east(1).above(), net.minecraft.world.item.Items.LANTERN));

			for (int i = 0; i < 9; i++) {
				level.setBlock(start.east(i).above(), Blocks.AIR.defaultBlockState(), 3);
				level.setBlock(start.east(i).above().south(), Blocks.AIR.defaultBlockState(), 3);
			}
		});
		return what;
	}

	/** A player using an item on a block's face, as a click does (the block first, then the item). */
	static void click(ServerPlayer player, ServerLevel level, net.minecraft.world.item.Item item, BlockPos on, net.minecraft.core.Direction face) {
		net.minecraft.world.item.ItemStack stack = new net.minecraft.world.item.ItemStack(item);
		player.setItemInHand(InteractionHand.MAIN_HAND, stack);
		net.minecraft.world.phys.Vec3 hit = net.minecraft.world.phys.Vec3.atCenterOf(on).add(face.getStepX() * 0.5, face.getStepY() * 0.5, face.getStepZ() * 0.5);
		player.gameMode.useItemOn(player, level, stack, InteractionHand.MAIN_HAND, new BlockHitResult(hit, face, on, false));
		player.setItemInHand(InteractionHand.MAIN_HAND, net.minecraft.world.item.ItemStack.EMPTY);
	}

	/** Grows trees from oak saplings with bone meal at the spots in turn until {@code count} have grown or the spots run out; how many grew. */
	private static int growTrees(TestServerContext server, java.util.List<BlockPos> spots, java.util.concurrent.atomic.AtomicInteger next, int count) {
		return server.computeOnServer(s -> {
			ServerLevel level = s.overworld();
			int grown = 0;

			while (grown < count && next.get() < spots.size()) {
				BlockPos at = spots.get(next.getAndIncrement());
				level.setBlock(at, Blocks.OAK_SAPLING.defaultBlockState(), 3);

				for (int i = 0; i < 60 && level.getBlockState(at).is(Blocks.OAK_SAPLING); i++) {
					net.minecraft.world.item.BoneMealItem.growCrop(new net.minecraft.world.item.ItemStack(net.minecraft.world.item.Items.BONE_MEAL), level, at);
				}

				grown += level.getBlockState(at).is(Blocks.OAK_LOG) ? 1 : 0;
			}

			return grown;
		});
	}

	/**
	 * 6c.4 milestone 7: a hothouse terraformed. Its toxic haze thins as life grows (the fog reaching
	 * farther), its air turns thin at 30% and its orange sky Cradle's blue; at the end the haze is gone
	 * and the air breathable. Screenshots before, partway and after.
	 */
	private static void checkHothouseClearing(ClientGameTestContext context, TestServerContext server, TestServerConnection connection, Universe universe) {
		BodySpec body = universe.bodies().stream().filter(b -> universe.type(b) == dev.outercraft.universe.PlanetType.HOTHOUSE).findFirst().orElse(null);
		check(body != null, "the world of seed " + HOTHOUSE_SEED + " should have a hothouse");
		String name = body.name().toLowerCase(java.util.Locale.ROOT);
		command(server, "gamemode creative @p");
		server.runOnServer(OuterCraftClientGameTest::letPlayerHover);
		command(server, "execute as @p run oc tp " + name + " top");
		settle(context, connection);
		command(server, "execute as @p at @s run oc time until noon");
		context.waitTicks(20);
		float[][] haze = new float[3][];
		org.joml.Vector3fc[] sky = new org.joml.Vector3fc[3];
		dev.outercraft.universe.PlanetType.Air[] air = new dev.outercraft.universe.PlanetType.Air[3];
		String[] stages = {"haze", "clearing", "clear"};
		int[] percent = {0, 60, 100};

		for (int i = 0; i < 3; i++) {
			command(server, "oc terraform " + name + " " + percent[i]);
			context.waitTicks(40);
			haze[i] = context.computeOnClient(mc -> dev.outercraft.client.render.Haze.distances(mc.level, mc.gameRenderer.mainCamera()));
			sky[i] = context.computeOnClient(mc -> new org.joml.Vector3f(mc.level.environmentAttributes().getValue(net.minecraft.world.attribute.EnvironmentAttributes.SKY_COLOR,
					mc.gameRenderer.mainCamera().position())));
			air[i] = context.computeOnClient(mc -> dev.outercraft.environment.LocalAir.air(body));
			context.takeScreenshot("terraform-" + name + "-" + stages[i]);
			OuterCraft.LOGGER.info("{} {}% terraformed: {} on the client, haze {}, sky {}", body.name(), percent[i], air[i], haze[i] == null ? "none" : java.util.Arrays.toString(haze[i]), sky[i]);
		}

		command(server, "oc terraform " + name + " 0");
		check(air[0] == dev.outercraft.universe.PlanetType.Air.TOXIC && air[1] == dev.outercraft.universe.PlanetType.Air.THIN
				&& air[2] == dev.outercraft.universe.PlanetType.Air.BREATHABLE, body.name() + "'s air should go toxic, thin, breathable: " + java.util.Arrays.toString(air));
		check(haze[0] != null && haze[1] != null && haze[1][1] >= 2 * haze[0][1], body.name() + "'s haze should thin as it is terraformed");
		check(haze[2] == null || haze[2][1] > 10 * haze[0][1], body.name() + "'s haze should be gone once terraformed");
		check(sky[0].x() > sky[0].z() && sky[2].z() > sky[2].x(), body.name() + "'s sky should turn from orange to blue: " + sky[0] + " to " + sky[2]);
	}

	private static void startSoon(TestServerContext server, int period, int phase, int lead) {
		server.runOnServer(s -> {
			ServerLevel level = s.overworld();
			long time = level.getGameTime(), until = (period - Math.floorMod(time + phase, period)) % period;

			if (until < lead) {
				until += period;
			}

			((net.minecraft.world.level.storage.ServerLevelData) level.getLevelData()).setGameTime(time + until - lead);
			s.forceGameTimeSynchronization();
		});
		// The sun moves on with the clock; back to noon where the player is, for the screenshots.
		command(server, "execute as @p at @s run oc time until noon");
	}

	/**
	 * 6c.4 milestone 6: an icy moon. Its crust is snow and ice, stained brown along its cracks; a
	 * geyser's shaft goes down through it to the ocean under it; on the ocean's floor are vents (soul
	 * sand on a chimney, bubbles streaming up), prismarine and nodules of ore, and glow squid come to
	 * a swimmer. The geyser erupts and throws a player off the moon. Screenshots of the geyser, its
	 * eruption and the ocean.
	 */
	private static void checkIcyMoon(ClientGameTestContext context, TestServerContext server, TestServerConnection connection, Universe universe) {
		BodySpec body = universe.bodies().stream().filter(b -> universe.type(b) == dev.outercraft.universe.PlanetType.ICY_MOON).findFirst().orElse(null);
		check(body != null, "the test world should have an icy moon");
		String name = body.name().toLowerCase(java.util.Locale.ROOT);
		dev.outercraft.worldgen.PlanetTerrain terrain = dev.outercraft.worldgen.PlanetTerrain.of(body);
		dev.outercraft.worldgen.IcyMoon icy = terrain.icy();
		check(icy != null && !icy.geysers().isEmpty(), body.name() + " should be an icy moon with geysers");
		// A geyser, on the top face if one is there.
		dev.outercraft.worldgen.IcyMoon.Geyser geyser = icy.geysers().stream().min(java.util.Comparator.comparingInt(g -> g.face() == CubeFace.POS_Y ? 0 : 1)).orElseThrow();
		FaceTransform face = body.faceTransform(geyser.face());
		int r = body.halfWidth(), oy = face.originY(), glx = (int) Math.floor(geyser.lx()), glz = (int) Math.floor(geyser.lz());
		int gx = face.originX() + glx, gz = face.originZ() + glz, mouth = oy + r + terrain.groundOffset(geyser.face(), glx, glz);

		// The crust and ocean round the geyser, as built, and its shaft down to the water.
		int[] round = server.computeOnServer(s -> {
			ServerLevel level = s.overworld();
			int snow = 0, packed = 0, blue = 0, brown = 0, water = 0, shaft = 0;

			for (int x = gx - 24; x <= gx + 24; x++) {
				for (int z = gz - 24; z <= gz + 24; z++) {
					for (int y = mouth + 4; y > oy + r - dev.outercraft.worldgen.IcyMoon.THICKEST - 20; y--) {
						BlockState state = level.getBlockState(new BlockPos(x, y, z));
						snow += state.is(Blocks.SNOW_BLOCK) ? 1 : 0;
						packed += state.is(Blocks.PACKED_ICE) ? 1 : 0;
						blue += state.is(Blocks.BLUE_ICE) ? 1 : 0;
						brown += state.is(Blocks.DYED_TERRACOTTA.pick(net.minecraft.world.item.DyeColor.BROWN)) ? 1 : 0;
						water += state.is(Blocks.WATER) ? 1 : 0;
					}
				}
			}

			int y = mouth - 1;

			while (y > oy + r - 40 && level.getBlockState(new BlockPos(gx, y, gz)).isAir()) {
				shaft++;
				y--;
			}

			return new int[] {snow, packed, blue, brown, water, shaft, level.getBlockState(new BlockPos(gx, y, gz)).is(Blocks.WATER) ? 1 : 0};
		});
		OuterCraft.LOGGER.info("{}'s crust round a geyser on its {} face: {} snow, {} packed ice, {} blue ice, {} brown terracotta; {} water under it; the shaft {} blocks down to water {}",
				body.name(), geyser.face().friendlyName(), round[0], round[1], round[2], round[3], round[4], round[5], round[6] == 1);
		check(round[0] > 0 && round[1] > 0 && round[2] > 0, body.name() + "'s crust should be snow, packed ice and blue ice: " + java.util.Arrays.toString(round));
		check(round[3] > 0, body.name() + "'s cracks should be stained brown: " + java.util.Arrays.toString(round));
		check(round[4] > 1000, "an ocean should lie under " + body.name() + "'s crust: " + round[4]);
		check(round[5] >= dev.outercraft.worldgen.IcyMoon.THINNEST && round[6] == 1, "a geyser's shaft should go down through the crust to the water: " + java.util.Arrays.toString(round));

		// The geyser from beside it, at noon, a while before it erupts.
		server.runOnServer(OuterCraftClientGameTest::letPlayerHover);
		command(server, "gamemode creative @p");
		teleport(server, gx + 0.5, mouth + 7, gz + 22.5, 180, 15);
		settle(context, connection);
		command(server, "execute as @p at @s run oc time until noon");
		startSoon(server, geyser.period(), geyser.phase(), 300);
		context.waitTicks(40);
		context.runOnClient(mc -> mc.gui.hud.getChat().clearMessages(false));
		context.waitTicks(5);
		context.takeScreenshot("phase6c4m6-icy-geyser-" + name);

		// Erupting.
		startSoon(server, geyser.period(), geyser.phase(), 20);
		context.waitTicks(60);
		boolean seen = context.computeOnClient(mc -> geyser.erupting(mc.level.getGameTime()));
		context.takeScreenshot("phase6c4m6-icy-geyser-erupting-" + name);
		check(seen, "the client should see the geyser erupting at the moment the server does");

		// Thrown off the moon: dropped into the shaft just before it erupts, not flying.
		startSoon(server, geyser.period(), geyser.phase(), 30);
		server.runOnServer(s -> {
			ServerPlayer player = s.getPlayerList().getPlayers().get(0);
			player.getAbilities().flying = false;
			player.onUpdateAbilities();
		});
		teleport(server, gx + 0.5, mouth + 1, gz + 0.5, 0, 0);
		context.waitTicks(30);
		double highest = Double.NEGATIVE_INFINITY;
		boolean left = false;

		for (int i = 0; i < 100; i++) {
			context.waitTicks(2);
			double[] at = context.computeOnClient(mc -> new double[] {mc.player.getX(), mc.player.getY(), mc.player.getZ()});
			Frame frame = universe.frameAt(at[0], at[1], at[2]);
			left |= frame != null && frame.isSpace();

			if (frame != null && frame.isFace() && frame.body().equals(body)) {
				highest = Math.max(highest, at[1]);
			}
		}

		OuterCraft.LOGGER.info("Thrown by a geyser on {} (throwing at {} blocks a tick): rose {} blocks over its mouth while on the moon; left the moon {}", body.name(),
				dev.outercraft.environment.Geysers.speed(body), highest - mouth, left);
		check(highest - mouth > 40, "an erupting geyser should throw a player high: " + (highest - mouth));
		check(left, "a geyser should throw a player off a light moon");

		// Down in the ocean by a vent: soul sand on a chimney, bubbles rising over it, and glow squid.
		int[] vent = null;
		CubeFace ventFace = null;
		int inner = (int) icy.highestFloor() - 3;

		for (CubeFace f : CubeFace.values()) {
			for (int lx = -inner; lx < inner && vent == null; lx++) {
				for (int lz = -inner; lz < inner && vent == null; lz++) {
					for (int ly = (int) icy.highestFloor() + 8; ly > (int) icy.highestFloor() - 12 && vent == null; ly--) {
						org.joml.Vector3i b = f.localToBody().applyCell(lx, ly, lz, new org.joml.Vector3i());

						if (icy.under(f, lx, ly, lz, b.x, b.y, b.z) == dev.outercraft.worldgen.IcyMoon.Cell.CHIMNEY_TOP) {
							vent = new int[] {lx, ly, lz};
						}
					}
				}
			}

			if (vent != null) {
				ventFace = f;
				break;
			}
		}

		check(vent != null, body.name() + "'s ocean floor should have a vent");
		FaceTransform vf = body.faceTransform(ventFace);
		int vx = vf.originX() + vent[0], vy = vf.originY() + vent[1], vz = vf.originZ() + vent[2];
		Object[] floor = server.computeOnServer(s -> {
			ServerLevel level = s.overworld();
			int prismarine = 0, lanterns = 0, nodules = 0, magma = 0;
			// Every face's share of the floor.
			for (CubeFace f : CubeFace.values()) {
				FaceTransform ft = body.faceTransform(f);
				int lowest = ft.originY() + (int) icy.highestFloor() - 12, ceiling = ft.originY() + (int) icy.highestFloor() + 8;

				for (int x = ft.originX() - inner; x < ft.originX() + inner; x++) {
					for (int z = ft.originZ() - inner; z < ft.originZ() + inner; z++) {
						for (int y = lowest; y < ceiling; y++) {
							BlockState state = level.getBlockState(new BlockPos(x, y, z));
							prismarine += state.is(Blocks.PRISMARINE) || state.is(Blocks.PRISMARINE_BRICKS) || state.is(Blocks.DARK_PRISMARINE) ? 1 : 0;
							lanterns += state.is(Blocks.SEA_LANTERN) ? 1 : 0;
							nodules += state.is(Blocks.IRON_ORE) || state.is(Blocks.COPPER_ORE) || state.is(Blocks.GOLD_ORE) || state.is(Blocks.LAPIS_ORE)
									|| state.is(Blocks.REDSTONE_ORE) || state.is(Blocks.DIAMOND_ORE) ? 1 : 0;
							magma += state.is(Blocks.MAGMA_BLOCK) ? 1 : 0;
						}
					}
				}
			}

			BlockState top = level.getBlockState(new BlockPos(vx, vy, vz)), above = level.getBlockState(new BlockPos(vx, vy + 3, vz));
			return new Object[] {prismarine, lanterns, nodules, magma, top.getBlock().toString(), above.toString()};
		});
		OuterCraft.LOGGER.info("{}'s ocean floor, all round: {} prismarine, {} sea lanterns, {} nodules of ore, {} magma; a vent on its {} face at {} {} {} topped with {}, over it {}",
				body.name(), floor[0], floor[1], floor[2], floor[3], ventFace.friendlyName(), vx, vy, vz, floor[4], floor[5]);
		check((int) floor[0] > 0 && (int) floor[2] > 0 && (int) floor[3] > 0, body.name() + "'s ocean floor should have prismarine, ore and warm vents: " + java.util.Arrays.toString(floor));
		check(((String) floor[4]).contains("soul_sand") && ((String) floor[5]).contains("bubble_column") && ((String) floor[5]).contains("drag=false"),
				"a vent should be soul sand with bubbles rising over it: " + java.util.Arrays.toString(floor));
		command(server, "gamerule spawn_mobs true");
		command(server, "effect give @p night_vision 120 0 true");
		server.runOnServer(OuterCraftClientGameTest::letPlayerHover);
		teleport(server, vx + 6.5, vy + 2, vz + 0.5, 90, 10);
		settle(context, connection);
		context.waitTicks(300);
		int glow = server.computeOnServer(s -> s.overworld().getEntitiesOfClass(net.minecraft.world.entity.animal.squid.GlowSquid.class,
				s.getPlayerList().getPlayers().get(0).getBoundingBox().inflate(48)).size());

		// Mobs come at random: given longer when few have yet.
		for (int wait = 0; wait < 6 && glow < 2; wait++) {
			context.waitTicks(50);
			glow = server.computeOnServer(s -> s.overworld().getEntitiesOfClass(net.minecraft.world.entity.animal.squid.GlowSquid.class,
					s.getPlayerList().getPlayers().get(0).getBoundingBox().inflate(48)).size());
		}

		context.runOnClient(mc -> mc.gui.hud.getChat().clearMessages(false));
		context.waitTicks(5);
		context.takeScreenshot("phase6c4m6-icy-ocean-vent-" + name);
		command(server, "gamerule spawn_mobs false");
		command(server, "kill @e[type=minecraft:glow_squid]");
		command(server, "effect clear @p");
		OuterCraft.LOGGER.info("Swimming in {}'s ocean for 15 seconds or more: {} glow squid came", body.name(), glow);
		check(glow >= 2, "glow squid should swim in " + body.name() + "'s ocean: " + glow);
	}

	/**
	 * 6c.4 milestone 6: a volcanic moon. Its plains are sulfur in every shade; its biggest volcano holds
	 * a lake of lava in its crater, gold and obsidian in its slopes, ancient debris in the walls of its
	 * chamber of magma; it erupts, throwing bombs of magma. Screenshots of the volcano, its lake, the
	 * plains and an eruption.
	 */
	private static void checkVolcanicMoon(ClientGameTestContext context, TestServerContext server, TestServerConnection connection, Universe universe) {
		BodySpec body = universe.bodies().stream().filter(b -> universe.type(b) == dev.outercraft.universe.PlanetType.VOLCANIC_MOON).findFirst().orElse(null);
		check(body != null, "the test world should have a volcanic moon");
		checkVolcano(context, server, connection, body, true);
	}

	/** 6c.4 milestone 6: a hothouse's biggest volcano, as {@link #checkVolcanicMoon}'s, with smoke rising from it in the thick air. */
	private static void checkHothouseVolcano(ClientGameTestContext context, TestServerContext server, TestServerConnection connection, Universe universe) {
		BodySpec body = universe.bodies().stream().filter(b -> universe.type(b) == dev.outercraft.universe.PlanetType.HOTHOUSE).findFirst().orElse(null);
		check(body != null, "the world of seed " + HOTHOUSE_SEED + " should have a hothouse");
		checkVolcano(context, server, connection, body, false);
	}

	/** A body's biggest volcano, as built, and erupting (see {@link #checkVolcanicMoon}). */
	private static void checkVolcano(ClientGameTestContext context, TestServerContext server, TestServerConnection connection, BodySpec body, boolean moon) {
		String name = body.name().toLowerCase(java.util.Locale.ROOT);
		dev.outercraft.worldgen.PlanetTerrain terrain = dev.outercraft.worldgen.PlanetTerrain.of(body);
		dev.outercraft.worldgen.VolcanoField.Volcano v = terrain.volcanoes().volcanoes().get(0);
		FaceTransform face = body.faceTransform(v.face());
		// The crater's middle: up there a column leans out from the cone's foot (see Eruptions#mouth).
		double[] mouth = dev.outercraft.environment.Eruptions.mouth(terrain, v);
		int r = body.halfWidth(), cx = face.originX() + (int) Math.floor(mouth[0]), cz = face.originZ() + (int) Math.floor(mouth[2]);
		int summit = face.originY() + r + (int) mouth[1], reach = (int) Math.ceil(v.radius());
		// Every column round the mouth, out to most of the crater, is no lower than it: the mouth is at the bottom of the crater, not on its side.
		int craterReach = Math.max(1, (int) (0.6 * v.crater()));
		int lowestRound = Integer.MAX_VALUE;

		for (int dx = -craterReach; dx <= craterReach; dx += Math.max(1, craterReach / 3)) {
			for (int dz = -craterReach; dz <= craterReach; dz += Math.max(1, craterReach / 3)) {
				int g = terrain.groundOffset(v.face(), (int) Math.floor(mouth[0]) + dx, (int) Math.floor(mouth[2]) + dz);
				int lava = terrain.lavaTop(v.face(), (int) Math.floor(mouth[0]) + dx, (int) Math.floor(mouth[2]) + dz, g);
				lowestRound = Math.min(lowestRound, lava == dev.outercraft.worldgen.PlanetTerrain.NO_GROUND ? g : Math.max(g, lava));
			}
		}

		OuterCraft.LOGGER.info("{}'s biggest volcano: its foot's middle column {} {}, its mouth's {} {} at {} (lowest round it {})", body.name(), v.lx(), v.lz(), mouth[0], mouth[2],
				mouth[1], lowestRound);
		check(mouth[1] <= lowestRound + 1, body.name() + "'s volcano's mouth should be at the bottom of its crater: " + mouth[1] + " against " + lowestRound);
		double[] chamber = v.chamberCenter(r);
		org.joml.Vector3d chamberAt = face.bodyToPlot(new org.joml.Vector3d(chamber[0], chamber[1], chamber[2]), new org.joml.Vector3d());

		int[] built = server.computeOnServer(s -> {
			ServerLevel level = s.overworld();
			int lava = 0, dark = 0, gold = 0, obsidian = 0, plains = 0, shades = 0, debris = 0, chamberLava = 0;

			for (int x = cx - 3 * reach; x <= cx + 3 * reach; x++) {
				for (int z = cz - 3 * reach; z <= cz + 3 * reach; z++) {
					// Only the face's own square; its chunks made first (the level's own height lookup takes unloaded ones as empty).
					if (Math.abs(x - face.originX()) >= r - 1 || Math.abs(z - face.originZ()) >= r - 1) {
						continue;
					}

					double out = Math.sqrt((x - cx) * (x - cx) + (z - cz) * (z - cz)) / v.radius();
					int top = level.getChunk(x >> 4, z >> 4).getHeight(net.minecraft.world.level.levelgen.Heightmap.Types.WORLD_SURFACE, x & 15, z & 15);

					if (out < 1) {
						for (int y = top; y > top - 4; y--) {
							BlockState state = level.getBlockState(new BlockPos(x, y, z));
							lava += state.is(Blocks.LAVA) ? 1 : 0;
							dark += state.is(Blocks.BASALT) || state.is(Blocks.BLACKSTONE) || state.is(Blocks.MAGMA_BLOCK) ? 1 : 0;
							gold += state.is(Blocks.GOLD_ORE) ? 1 : 0;
							obsidian += state.is(Blocks.OBSIDIAN) ? 1 : 0;
						}
					} else if (out > 1.6) {
						BlockState state = level.getBlockState(new BlockPos(x, top, z));
						plains++;
						shades += state.is(Blocks.SULFUR) || state.is(Blocks.DYED_TERRACOTTA.pick(net.minecraft.world.item.DyeColor.YELLOW)) || state.is(Blocks.DYED_TERRACOTTA.pick(net.minecraft.world.item.DyeColor.ORANGE)) || state.is(Blocks.DYED_TERRACOTTA.pick(net.minecraft.world.item.DyeColor.WHITE))
								|| state.is(Blocks.DYED_TERRACOTTA.pick(net.minecraft.world.item.DyeColor.RED)) || state.is(Blocks.RED_SAND) || state.is(Blocks.CALCITE) ? 1 : 0;
					}
				}
			}

			int c = (int) Math.ceil(v.chamber());

			for (BlockPos pos : BlockPos.betweenClosed(BlockPos.containing(chamberAt.x - c, chamberAt.y - c, chamberAt.z - c), BlockPos.containing(chamberAt.x + c, chamberAt.y + c,
					chamberAt.z + c))) {
				BlockState state = level.getBlockState(pos);
				debris += state.is(Blocks.ANCIENT_DEBRIS) ? 1 : 0;
				chamberLava += state.is(Blocks.LAVA) ? 1 : 0;
			}

			return new int[] {lava, dark, gold, obsidian, plains, shades, debris, chamberLava};
		});
		OuterCraft.LOGGER.info("{}'s biggest volcano ({} across, {} high, on its {} face, summit y {}): {} lava, {} dark rock, {} gold ore, {} obsidian at its top; {} of {} plains round it sulfur's shades; its chamber {} ancient debris, {} lava",
				body.name(), (int) (2 * v.radius()), (int) v.height(), v.face().friendlyName(), summit, built[0], built[1], built[2], built[3], built[5], built[4], built[6], built[7]);
		check(built[0] >= 4, body.name() + "'s biggest volcano should hold a lake of lava: " + java.util.Arrays.toString(built));
		check(built[1] > 0 && built[2] > 0 && built[3] > 0, body.name() + "'s biggest volcano should have dark flows, gold and obsidian: " + java.util.Arrays.toString(built));
		check(built[6] > 0 && built[7] > 0, body.name() + "'s biggest volcano should have a chamber of lava with ancient debris in its walls: " + java.util.Arrays.toString(built));

		if (moon) {
			check(built[5] > 0.5 * built[4], body.name() + "'s plains should be mostly sulfur's shades: " + java.util.Arrays.toString(built));
		}

		server.runOnServer(OuterCraftClientGameTest::letPlayerHover);
		command(server, "gamemode creative @p");
		command(server, "execute as @p at @s run oc time until noon");
		// From afar (from toward the middle of its face, so on the same face), then over its lake.
		double back = Math.min(moon ? 2.4 * v.radius() : 1.6 * v.radius(), Math.max(Math.abs(v.lx()), Math.abs(v.lz())) + r - 8), length = Math.max(1, Math.hypot(v.lx(), v.lz()));
		double ux = v.lx() / length, uz = v.lz() / length, viewX = cx + 0.5 - ux * back, viewZ = cz + 0.5 - uz * back;
		float yaw = (float) Math.toDegrees(Math.atan2(-ux, uz));
		teleport(server, viewX, summit + 6, viewZ, yaw, 12);
		settle(context, connection);
		context.runOnClient(mc -> mc.gui.hud.getChat().clearMessages(false));
		context.waitTicks(20);
		context.takeScreenshot("phase6c4m6-volcano-" + name);
		teleport(server, cx + 0.5 - ux * (v.crater() + 4), summit + 9, cz + 0.5 - uz * (v.crater() + 4), yaw, 55);
		settle(context, connection);
		context.waitTicks(10);
		context.takeScreenshot("phase6c4m6-volcano-lake-" + name);

		// Erupting, from afar.
		startSoon(server, v.period(), v.phase(), 20);
		teleport(server, viewX, summit + 6, viewZ, yaw, 8);
		context.waitTicks(100);
		boolean seen = context.computeOnClient(mc -> v.erupting(mc.level.getGameTime()));
		int bombs = server.computeOnServer(s -> s.overworld().getEntitiesOfClass(net.minecraft.world.entity.item.FallingBlockEntity.class,
				new net.minecraft.world.phys.AABB(cx - 4 * reach, summit - 40, cz - 4 * reach, cx + 4 * reach, summit + 120, cz + 4 * reach)).size());
		context.runOnClient(mc -> mc.gui.hud.getChat().clearMessages(false));
		context.takeScreenshot("phase6c4m6-volcano-erupting-" + name);
		OuterCraft.LOGGER.info("{}'s biggest volcano erupting: {} lava bombs in the air; the client sees it erupting {}", body.name(), bombs, seen);
		check(seen, "the client should see the volcano erupting at the moment the server does");
		check(bombs > 0, body.name() + "'s volcano should throw lava bombs as it erupts");
		context.waitTicks(Math.max(20, v.duration() - 100 + 120));
		command(server, "kill @e[type=minecraft:falling_block]");
	}

	/** Puts a full set of leather armor on a player, or takes off whatever they wear. */
	private static void dress(ServerPlayer player, boolean leather) {
		player.setItemSlot(net.minecraft.world.entity.EquipmentSlot.HEAD, leather ? new net.minecraft.world.item.ItemStack(net.minecraft.world.item.Items.LEATHER_HELMET) : net.minecraft.world.item.ItemStack.EMPTY);
		player.setItemSlot(net.minecraft.world.entity.EquipmentSlot.CHEST, leather ? new net.minecraft.world.item.ItemStack(net.minecraft.world.item.Items.LEATHER_CHESTPLATE) : net.minecraft.world.item.ItemStack.EMPTY);
		player.setItemSlot(net.minecraft.world.entity.EquipmentSlot.LEGS, leather ? new net.minecraft.world.item.ItemStack(net.minecraft.world.item.Items.LEATHER_LEGGINGS) : net.minecraft.world.item.ItemStack.EMPTY);
		player.setItemSlot(net.minecraft.world.entity.EquipmentSlot.FEET, leather ? new net.minecraft.world.item.ItemStack(net.minecraft.world.item.Items.LEATHER_BOOTS) : net.minecraft.world.item.ItemStack.EMPTY);
	}

	/**
	 * A gas giant: a deck of powder snow in clumps with clear sky between; under it an open sky with
	 * islands as rare as caves, in their bands; a lava sea over a rocky core. Deep inside, the other
	 * faces' chunks are sent and drawn, though their ground is far away. Screenshots of the deck from
	 * above, of the sky under it, and of another face from deep inside.
	 */
	private static void checkGasGiant(ClientGameTestContext context, TestServerContext server, TestServerConnection connection, BodySpec body, FaceTransform top, int pad) {
		dev.outercraft.worldgen.GiantClouds clouds = dev.outercraft.worldgen.GiantClouds.of(body);
		int originY = top.originY();
		Object[] found = server.computeOnServer(s -> {
			ServerLevel level = s.overworld();
			int columns = 0, clouded = 0, snow = 0, islands = 0, sky = 0, belts = 0;

			for (int x = top.originX() - 40; x < top.originX() + 40; x += 2) {
				for (int z = top.originZ() - 40; z < top.originZ() + 40; z += 2) {
					boolean any = false;

					for (int y = originY + clouds.deckBase(); y < originY + clouds.deckTop(); y++) {
						BlockState state = level.getBlockState(new BlockPos(x, y, z));
						any |= state.is(Blocks.POWDER_SNOW);
						snow += state.is(Blocks.SNOW_BLOCK) ? 1 : 0;
					}

					columns++;
					clouded += any ? 1 : 0;

					for (int y = originY + clouds.seaTop(); y < originY + clouds.deckBase(); y += 3) {
						BlockState state = level.getBlockState(new BlockPos(x, y, z));
						islands += state.isAir() ? 0 : 1;
						sky += state.isAir() ? 1 : 0;
						belts += state.is(net.minecraft.tags.BlockTags.TERRACOTTA) ? 1 : 0;
					}
				}
			}

			BlockPos middle = new BlockPos(top.originX(), 0, top.originZ());
			boolean lava = level.getFluidState(middle.atY(originY + clouds.seaTop() - 1)).is(net.minecraft.tags.FluidTags.LAVA);
			boolean core = !level.getBlockState(middle.atY(originY + clouds.rockTop() - 3)).isAir();
			return new Object[] {clouded / (double) columns, snow, islands / (double) (islands + sky), belts, lava, core};
		});
		double deck = (double) found[0], islandShare = (double) found[2];
		OuterCraft.LOGGER.info("{}: powder snow over {} of it ({} snow blocks in the deck); islands {} of the sky under it ({} of the belts' colors); lava sea {}, rocky core {}",
				body.name(), deck, found[1], islandShare, found[3], found[4], found[5]);
		check(deck > 0.4 && deck < 0.9 && (int) found[1] == 0, body.name() + "'s deck should be clumps of powder snow with clear sky between: " + java.util.Arrays.toString(found));
		check(islandShare > 0.03 && islandShare < 0.2 && (int) found[3] > 0, body.name() + "'s sky should hold rare islands, some in its belts' colors: " + java.util.Arrays.toString(found));
		check((boolean) found[4] && (boolean) found[5], body.name() + " should have a lava sea over a rocky core: " + java.util.Arrays.toString(found));

		// From over the deck, off to one side of the test's pad, looking across its clumps.
		server.runOnServer(OuterCraftClientGameTest::letPlayerHover);
		teleport(server, top.originX() - 30.5, originY + clouds.deckTop() + 10, top.originZ() - 30.5, -45, 25);
		settle(context, connection);
		context.runOnClient(mc -> mc.gui.hud.getChat().clearMessages(false));
		context.waitTicks(20);
		context.takeScreenshot("phase6c4-gas-giant-deck-" + body.name().toLowerCase(java.util.Locale.ROOT));

		// Over the deck, looking out level at its far reaches: billows past the loaded chunks, not a level plain.
		teleport(server, top.originX() - 30.5, originY + clouds.deckTop() + 30, top.originZ() - 30.5, -45, 3);
		// Long enough for a server running behind after the clock is moved on (it catches the solar system up).
		context.waitFor(mc -> dev.outercraft.client.render.DistantBodies.groundPiecesDrawn() > 0, 1200);
		context.waitTicks(40);
		context.takeScreenshot("phase6k-gas-giant-far-deck-" + body.name().toLowerCase(java.util.Locale.ROOT));

		// Inside the deck, between its base and its top, looking level: no lines of the far model across the view.
		teleport(server, top.originX() - 30.5, originY + (clouds.deckBase() + clouds.deckTop()) / 2, top.originZ() - 30.5, -45, 0);
		context.waitTicks(40);
		context.takeScreenshot("phase6k-gas-giant-in-the-deck-" + body.name().toLowerCase(java.util.Locale.ROOT));

		// In the open sky under the deck, with night vision, looking down across the islands to the lava.
		command(server, "effect give @p night_vision 120 0 true");
		teleport(server, top.originX() + 0.5, originY + (clouds.seaTop() + clouds.deckBase()) / 2, top.originZ() + 0.5, 30, 35);
		settle(context, connection);
		context.runOnClient(mc -> mc.gui.hud.getChat().clearMessages(false));
		context.waitTicks(20);
		context.takeScreenshot("phase6c4-gas-giant-sky-" + body.name().toLowerCase(java.util.Locale.ROOT));

		// Deep inside, just over the lava in the middle of the face: every neighboring face's chunks near the
		// player are sent, though their own ground is a long way off (it used to be only near it).
		int deepY = originY + clouds.seaTop() + 10;
		teleport(server, top.originX() + 0.5, deepY, top.originZ() + 0.5, -90, 20);
		settle(context, connection);
		org.joml.Vector3d player = top.plotToBody(new org.joml.Vector3d(top.originX() + 0.5, deepY, top.originZ() + 0.5), new org.joml.Vector3d());
		CubeFace[] sides = {CubeFace.POS_X, CubeFace.NEG_X, CubeFace.POS_Z, CubeFace.NEG_Z};
		boolean[] sent = new boolean[sides.length];
		long[] chunks = new long[sides.length];

		for (int i = 0; i < sides.length; i++) {
			// The nearest cells of that face, about 55 blocks off: halfway up, a little farther out along its axis than that.
			CubeFace side = sides[i];
			double half = player.y / 2;
			org.joml.Vector3d near = new org.joml.Vector3d(player.x, half, player.z);
			near.setComponent(side.axis(), side.sign() * (half + 2));
			org.joml.Vector3d there = body.faceTransform(side).bodyToPlot(near, new org.joml.Vector3d());
			chunks[i] = net.minecraft.world.level.ChunkPos.pack(Math.floorDiv((int) Math.floor(there.x), 16), Math.floorDiv((int) Math.floor(there.z), 16));
		}

		for (int tick = 0; tick < 200 && !(sent[0] && sent[1] && sent[2] && sent[3]); tick += 10) {
			context.waitTicks(10);

			for (int i = 0; i < sides.length; i++) {
				long key = chunks[i];
				sent[i] = context.computeOnClient(mc -> mc.level.getChunkSource().getChunk(net.minecraft.world.level.ChunkPos.getX(key), net.minecraft.world.level.ChunkPos.getZ(key), false) != null);
			}
		}

		int view = server.computeOnServer(s -> s.getPlayerList().getViewDistance());
		OuterCraft.LOGGER.info("Deep in {}, {} blocks from its center (view {} chunks): the neighboring faces' chunks near the player sent {}", body.name(), clouds.seaTop() + 10, view,
				java.util.Arrays.toString(sent));
		check(sent[0] && sent[1] && sent[2] && sent[3], "deep inside a giant, the neighboring faces near the player should be sent: " + java.util.Arrays.toString(sent));
		context.runOnClient(mc -> mc.gui.hud.getChat().clearMessages(false));
		context.waitTicks(40);
		context.takeScreenshot("phase6c4-gas-giant-deep-" + body.name().toLowerCase(java.util.Locale.ROOT));
		command(server, "effect clear @p");
	}

	/**
	 * 6c.3 milestone 5: clouds as a shell round each planet with air. On Cradle the game's own flat
	 * layer is gone and the shell is drawn overhead, thicker in rain; airless Pebble has none; from
	 * space Cradle's shell is drawn over it. Screenshots of the clouds overhead, bending over an edge at
	 * the horizon, and seen from space.
	 */
	private static void checkClouds(ClientGameTestContext context, TestServerContext server, TestServerConnection connection, Universe universe) {
		BodySpec cradle = universe.home();
		dev.outercraft.environment.CloudShell shell = dev.outercraft.environment.CloudShell.of(cradle);
		check(shell != null, "Cradle should have clouds");
		command(server, "gamemode creative @p");
		command(server, "weather clear");

		// Overhead, at midday, in the middle of the top face.
		command(server, "execute as @p run oc tp cradle top 20 20");
		settle(context, connection);
		// Above the treetops.
		server.runOnServer(OuterCraftClientGameTest::letPlayerHover);
		command(server, "execute as @p at @s run tp @s ~ ~25 ~");
		settle(context, connection);
		command(server, "execute as @p at @s run oc time until noon");
		context.waitTicks(60);
		context.runOnClient(mc -> {
			mc.player.setXRot(-50);
			mc.gui.hud.getChat().clearMessages(false);
		});
		context.waitTicks(5);
		int dryQuads = context.computeOnClient(mc -> dev.outercraft.client.render.CloudShellRenderer.nearQuadsDrawn);
		int flatColor = context.computeOnClient(mc -> net.minecraft.util.ARGB.alpha(dev.outercraft.client.render.CloudShellRenderer.frameColor));
		context.takeScreenshot("phase6c3-clouds-overhead");

		// Toward an edge, from high up: the layer turns down over it with the ground.
		FaceTransform top = cradle.faceTransform(CubeFace.POS_Y);
		server.runOnServer(OuterCraftClientGameTest::letPlayerHover);
		teleport(server, top.originX() + cradle.halfWidth() - 140.5, PlotLayout.SURFACE_Y + shell.height() + 30, top.originZ() + 0.5, -90, 12);
		settle(context, connection);
		context.waitTicks(40);
		context.runOnClient(mc -> mc.gui.hud.getChat().clearMessages(false));
		context.takeScreenshot("phase6c3-clouds-bending-over-an-edge");

		// In rain, thicker.
		command(server, "execute as @p run oc tp cradle top 20 20");
		settle(context, connection);
		command(server, "weather rain");
		context.waitTicks(300);
		int wetQuads = context.computeOnClient(mc -> dev.outercraft.client.render.CloudShellRenderer.nearQuadsDrawn);
		command(server, "weather clear");

		// None over airless Pebble.
		command(server, "execute as @p run oc tp pebble top");
		settle(context, connection);
		context.waitTicks(10);
		int onPebble = context.computeOnClient(mc -> dev.outercraft.client.render.CloudShellRenderer.nearQuadsDrawn);

		// From space, over Cradle's top face, high above its ceiling.
		FaceTransform space = cradle.spaceTransform();
		org.joml.Vector3d up = cradle.frame(CubeFace.POS_Y).plotToSpace(new org.joml.Vector3d(top.originX() + 0.5, top.originY() + cradle.halfWidth(), top.originZ() + 0.5),
				clientTime(context), new org.joml.Vector3d()).normalize();
		org.joml.Vector3d from = new org.joml.Vector3d(up).mul(cradle.ceilingRadius() + 500);
		command(server, "execute as @p at @s run oc time until noon");
		launch(server, space.originX() + from.x, space.originY() + from.y, space.originZ() + from.z, 0, 0, 0);
		server.runOnServer(OuterCraftClientGameTest::letPlayerHover);
		context.waitFor(mc -> isIn(mc.player.getX(), mc.player.getY(), mc.player.getZ(), cradle.spaceFrame()), 100);
		context.waitTicks(60);
		context.runOnClient(mc -> {
			aim(mc, new net.minecraft.world.phys.Vec3(-up.x, -up.y, -up.z));
			mc.gui.hud.getChat().clearMessages(false);
		});
		context.waitTicks(10);
		int farShells = context.computeOnClient(mc -> dev.outercraft.client.render.CloudShellRenderer.farShellsDrawn);
		context.takeScreenshot("phase6c3-clouds-from-space");

		OuterCraft.LOGGER.info("Clouds: {} quads overhead on Cradle in clear weather, {} in rain; the game's own cloud color kept (alpha {}); {} over Pebble; {} shells drawn from space",
				dryQuads, wetQuads, flatColor, onPebble, farShells);
		check(dryQuads > 1000, "Cradle's cloud shell should be drawn overhead");
		check(flatColor > 100, "the clouds should be drawn in a color that shows (the game's cloud color, alpha " + flatColor + ")");
		check(wetQuads > dryQuads * 1.2, "rain should thicken the clouds: " + dryQuads + " -> " + wetQuads);
		check(onPebble == 0, "airless Pebble should have no clouds");
		check(farShells >= 1, "from space, Cradle's clouds should be drawn over it");

		command(server, "execute as @p run oc tp cradle top");
		settle(context, connection);
	}

	/** Waits (up to ten seconds) until no meteor is falling. */
	private static void waitForImpacts(ClientGameTestContext context, TestServerContext server) {
		for (int i = 0; i < 200 && server.computeOnServer(s -> dev.outercraft.environment.Impacts.falling()) > 0; i++) {
			context.waitTick();
		}

		context.waitTicks(20);
	}

	/**
	 * The biggest world (10x), seen with a long render distance (16) as a player might have it: it must
	 * fit in the game's memory, and leaving it (which saves every loaded chunk) must not run out.
	 */
	private static void checkBiggestWorld(ClientGameTestContext context) {
		int[] distances = context.computeOnClient(mc -> new int[] {mc.options.renderDistance().get(), mc.options.simulationDistance().get()});
		context.runOnClient(mc -> {
			mc.options.renderDistance().set(16);
			mc.options.simulationDistance().set(12);
		});

		try (TestSingleplayerContext world = context.worldBuilder().adjustSettings(state -> {
			useUniverseWorldType(state);
			dev.outercraft.client.gui.WorldSizeScreen.useSize(state, dev.outercraft.universe.WorldScale.MAX);
		}).create()) {
			TestServerContext server = world.getServer();
			TestServerConnection connection = world.getConnection();
			OuterCraft.LOGGER.info("A 10x world, just made: {}", memory(context, server));
			server.runOnServer(OuterCraftClientGameTest::letPlayerHover);
			String profile = System.getProperty("outercraft.profile", "");

			if (!profile.isEmpty()) {
				diagnose("jfrStart", "name=bigworld", "settings=profile", "filename=" + profile);
			}

			// Generating this much takes a while; watch it rather than wait for it to finish.
			for (int second = 10; second <= 90; second += 10) {
				context.waitTicks(200);
				OuterCraft.LOGGER.info("  {} s on Cradle: {}", second, memory(context, server));
			}

			if (!profile.isEmpty()) {
				diagnose("jfrStop", "name=bigworld");
				heapHistogram("after 90 s on Cradle");
			}

			// Cradle's clouds at 10x: well over its (ten times taller) hills, lower toward the cube's corners.
			dev.outercraft.environment.CloudShell clouds = dev.outercraft.environment.CloudShell.of(server.computeOnServer(s -> dev.outercraft.universe.UniverseDimension.universe(s.overworld())).home());
			OuterCraft.LOGGER.info("Cradle's clouds at 10x: {} blocks up over a face's middle, {} at the corners; hills up to {}", (int) clouds.height(),
					(int) (clouds.lowest() - clouds.body().halfWidth()), clouds.body().terrainAmplitude());
			check(clouds.height() > clouds.body().terrainAmplitude() + 40, "the clouds should be well over the hills");
			command(server, "execute as @p at @s run oc time until noon");
			command(server, "execute as @p at @s run tp @s ~ ~ ~ 30 -20");
			context.waitTicks(60);
			context.runOnClient(mc -> mc.gui.hud.getChat().clearMessages(false));
			context.takeScreenshot("phase6f-clouds-at-10x");

			command(server, "execute as @p run oc tp cradle east");

			for (int second = 10; second <= 40; second += 10) {
				context.waitTicks(200);
				OuterCraft.LOGGER.info("  {} s on Cradle's east face: {}", second, memory(context, server));
			}

			// Then round every body, as a player trying the world out would (this is how it first ran out).
			Universe universe = server.computeOnServer(s -> dev.outercraft.universe.UniverseDimension.universe(s.overworld()));

			for (BodySpec body : universe.bodies()) {
				if (body.hasSurface()) {
					command(server, "execute as @p run oc tp " + body.name().toLowerCase(java.util.Locale.ROOT) + " top");
					context.waitTicks(400);
					OuterCraft.LOGGER.info("  20 s on {}: {}", body.name(), memory(context, server));
				}
			}

			if (!profile.isEmpty()) {
				heapHistogram("after going round every body");
			}
		}

		Runtime rt = Runtime.getRuntime();
		OuterCraft.LOGGER.info("Left the 10x world: {} MB in use", (rt.totalMemory() - rt.freeMemory()) >> 20);
		context.runOnClient(mc -> {
			mc.options.renderDistance().set(distances[0]);
			mc.options.simulationDistance().set(distances[1]);
		});
	}

	/** Runs one of the JVM's diagnostic commands (as jcmd does), for profiling; returns what it says. */
	private static String diagnose(String command, String... arguments) {
		try {
			Object said = java.lang.management.ManagementFactory.getPlatformMBeanServer().invoke(new javax.management.ObjectName("com.sun.management:type=DiagnosticCommand"),
					command, new Object[] {arguments}, new String[] {String[].class.getName()});
			return String.valueOf(said);
		} catch (Exception e) {
			OuterCraft.LOGGER.warn("Diagnostic command {} failed", command, e);
			return "";
		}
	}

	/** Logs the 40 kinds of object taking the most memory, after collecting garbage. */
	private static void heapHistogram(String when) {
		String[] lines = diagnose("gcClassHistogram").split("\\R");
		OuterCraft.LOGGER.info("What fills memory {}:\n{}", when, String.join("\n", java.util.Arrays.copyOf(lines, Math.min(lines.length, 43))));
	}

	/** Chunks the server and the client hold, and the memory in use once garbage is collected. */
	private static String memory(ClientGameTestContext context, TestServerContext server) {
		int client = context.computeOnClient(mc -> mc.level.getChunkSource().getLoadedChunksCount());
		return server.computeOnServer(s -> {
			System.gc();
			Runtime rt = Runtime.getRuntime();
			long nanos = UniverseChunkGenerator.TERRAIN_NANOS.sum(), chunks = Math.max(1, UniverseChunkGenerator.TERRAIN_CHUNKS.sum());
			return s.overworld().getChunkSource().getLoadedChunksCount() + " server chunks, " + client + " client chunks, "
					+ ((rt.totalMemory() - rt.freeMemory()) >> 20) + " MB in use; " + sections(s) + "; terrain " + UniverseChunkGenerator.TERRAIN_CHUNKS.sum()
					+ " chunks at " + String.format("%.2f", nanos / 1e6 / chunks) + " ms each";
		});
	}

	/**
	 * The sub-chunks of the server's chunks round the player, by how they are stored: only air, one block
	 * throughout (stored as one value), or block by block (with the megabytes their blocks take).
	 */
	private static String sections(MinecraftServer s) {
		ServerPlayer player = s.getPlayerList().getPlayers().get(0);
		int view = s.getPlayerList().getViewDistance() + 2, cx = player.chunkPosition().x(), cz = player.chunkPosition().z();
		long air = 0, single = 0, packed = 0, bytes = 0;

		for (int x = cx - view; x <= cx + view; x++) {
			for (int z = cz - view; z <= cz + view; z++) {
				net.minecraft.world.level.chunk.LevelChunk chunk = s.overworld().getChunkSource().getChunkNow(x, z);

				if (chunk == null) {
					continue;
				}

				for (net.minecraft.world.level.chunk.LevelChunkSection section : chunk.getSections()) {
					int bits = section.getStates().bitsPerEntry();

					if (section.hasOnlyAir()) {
						air++;
					} else if (bits == 0) {
						single++;
					} else {
						packed++;
						bytes += 4096L * bits / 8;
					}
				}
			}
		}

		return String.format("sub-chunks: %d air, %d one block, %d block by block (%.0f MB)", air, single, packed, bytes / 1048576.0);
	}

	/**
	 * Travelling round the whole system and coming home must not leave the chunks of everywhere visited
	 * loaded: after a while back on Cradle the server holds about what it held before setting out.
	 */
	private static void checkMemoryAfterTravelling(ClientGameTestContext context, TestServerContext server, TestServerConnection connection, Universe universe) {
		server.runOnServer(OuterCraftClientGameTest::letPlayerHover);
		command(server, "execute as @p run oc tp cradle top");
		settle(context, connection);
		context.waitTicks(200);
		int before = server.computeOnServer(s -> s.overworld().getChunkSource().getLoadedChunksCount());
		OuterCraft.LOGGER.info("Before travelling: {}", memory(context, server));

		for (BodySpec body : universe.bodies()) {
			String where = body.name().toLowerCase(java.util.Locale.ROOT) + (body.hasSurface() ? " east" : " space");
			command(server, "execute as @p run oc tp " + where);

			if (body.hasSurface()) {
				settle(context, connection);
			}

			context.waitTicks(40);
			OuterCraft.LOGGER.info("  at {}: {}", where, memory(context, server));
		}

		command(server, "execute as @p run oc tp cradle top");
		settle(context, connection);
		context.waitTicks(600);
		int after = server.computeOnServer(s -> s.overworld().getChunkSource().getLoadedChunksCount());
		OuterCraft.LOGGER.info("Back on Cradle 30 s later: {}", memory(context, server));
		check(after < 2 * before + 500, "travelling should not leave chunks loaded: " + before + " before, " + after + " after");
	}

	/**
	 * Phase 6c.1: worlds of other sizes, made the way the world-size slider makes them. Everything is
	 * the right size, the world is tall enough, and every body can be stood on.
	 */
	private static void checkWorldSizes(ClientGameTestContext context) {
		// Only the 4x world when just the deep caverns are wanted (it has them; 6d).
		for (double scale : wanted("sizes") ? new double[] {0.25, 4} : new double[] {4}) {
			boolean[] customizable = {false};

			try (TestSingleplayerContext world = context.worldBuilder().adjustSettings(state -> {
				useUniverseWorldType(state);
				customizable[0] = state.getPresetEditor() == dev.outercraft.client.gui.WorldSizeScreen.EDITOR;
				dev.outercraft.client.gui.WorldSizeScreen.useSize(state, scale);
			}).create()) {
				TestServerContext server = world.getServer();
				TestServerConnection connection = world.getConnection();
				check(customizable[0], "the OuterCraft world type should have a Customize button for its size");
				server.runOnServer(OuterCraftClientGameTest::checkUniverse);
				checkBodies(context, server, false);
				Universe universe = server.computeOnServer(s -> dev.outercraft.universe.UniverseDimension.universe(s.overworld()));
				int height = server.computeOnServer(s -> s.overworld().getHeight());
				OuterCraft.LOGGER.info("A {}x world: Cradle {} blocks across, world {} blocks tall, {} bodies", scale, 2 * universe.home().halfWidth(), height,
						universe.bodies().size());
				check(universe.scale() == scale, "the world should be " + scale + "x, is " + universe.scale());
				check(universe.home().halfWidth() == dev.outercraft.universe.WorldScale.halfWidth(128, scale), "Cradle is the wrong size: " + universe.home().halfWidth());
				check(context.computeOnClient(mc -> Universe.layout().scale()) == scale, "the client should know the world's size");
				server.runOnServer(OuterCraftClientGameTest::letPlayerHover);

				for (BodySpec body : universe.bodies()) {
					if (!body.hasSurface()) {
						continue;
					}

					command(server, "execute as @p run oc tp " + body.name().toLowerCase(java.util.Locale.ROOT) + " top");
					settle(context, connection);
					Frame top = body.frame(CubeFace.POS_Y);
					String where = context.computeOnClient(mc -> describe(mc.player.getX(), mc.player.getY(), mc.player.getZ(), mc.player.onGround()));
					OuterCraft.LOGGER.info("  On {} ({} blocks across): {}", body.name(), 2 * body.halfWidth(), where);
					check(context.computeOnClient(mc -> isIn(mc.player.getX(), mc.player.getY(), mc.player.getZ(), top)), "should be on " + body.name() + "'s top face: " + where);
				}

				if (scale == 4 && (wanted("caverns") || wanted("sizes"))) {
					checkDeepCaverns(context, server, connection, universe);
				}

				command(server, "execute as @p run oc tp cradle top");
				command(server, "execute as @p at @s run oc time until noon");
				settle(context, connection);
				command(server, "execute as @p at @s run tp @s ~ ~40 ~ 30 20");
				settle(context, connection);
				context.takeScreenshot("phase6c-cradle-at-" + scale + "x");
			}
		}
	}

	/**
	 * Phase 6i.3: at sunset over the top face its east neighbor is in full day or deep night. Walking over
	 * the edge between them, the daylight changes a little at a time, never all at once; and the east
	 * face, drawn folded, is lit by its own daylight from the middle of the top face, and by the same as
	 * the camera right at the edge.
	 */
	private static void checkDaylightOverAnEdge(ClientGameTestContext context, TestServerContext server, TestServerConnection connection, BodySpec home) {
		int r = home.halfWidth();
		FaceTransform top = home.faceTransform(CubeFace.POS_Y);
		FaceTransform east = home.faceTransform(CubeFace.POS_X);
		server.runOnServer(OuterCraftClientGameTest::letPlayerHover);
		teleport(server, top.originX() + 0.5, PlotLayout.SURFACE_Y + 2, top.originZ() + 0.5, -90, 10);
		command(server, "execute as @p at @s run oc time until sunset");
		settle(context, connection);
		context.waitTicks(20);

		// The sky's light along a walk over the edge, a block at a time (up to 60 blocks either side).
		double[] light = context.computeOnClient(mc -> {
			double[] out = new double[121];

			for (int i = 0; i <= 120; i++) {
				int d = i - 60;
				org.joml.Vector3d body = d < 0 ? new org.joml.Vector3d(r + d + 0.5, r + 1.5, 0.5) : new org.joml.Vector3d(r + 1.5, r - d - 0.5, 0.5);
				org.joml.Vector3d plot = (d < 0 ? top : east).bodyToPlot(body, new org.joml.Vector3d());
				out[i] = mc.level.environmentAttributes().getValue(net.minecraft.world.attribute.EnvironmentAttributes.SKY_LIGHT_FACTOR,
						new net.minecraft.world.phys.Vec3(plot.x, plot.y, plot.z));
			}

			return out;
		});
		double biggestStep = 0;

		for (int i = 1; i < light.length; i++) {
			biggestStep = Math.max(biggestStep, Math.abs(light[i] - light[i - 1]));
		}

		OuterCraft.LOGGER.info("Sky light walking over the top face's east edge at its sunset: {} 60 blocks before, {} at the edge, {} 60 blocks past; biggest step {}",
				light[0], light[60], light[120], biggestStep);
		check(Math.abs(light[0] - light[120]) > 0.2, "at the top face's sunset the east face should be lit differently: " + light[0] + " and " + light[120]);
		check(biggestStep < 0.05, "the daylight should change a little at a time over the edge, changed " + biggestStep + " in one block");

		// From the middle of the top face, the east face's lightmap is its own daylight.
		float[] fromMiddle = context.computeOnClient(mc -> {
			org.joml.Vector3d eastMiddle = east.bodyToPlot(new org.joml.Vector3d(r + 1.5, 0.5, 0.5), new org.joml.Vector3d());
			net.minecraft.world.phys.Vec3 camera = mc.gameRenderer.mainCamera().position();
			return new float[] {dev.outercraft.client.render.seam.FaceLightmaps.skyFactors[CubeFace.POS_X.ordinal()],
					mc.level.environmentAttributes().getValue(net.minecraft.world.attribute.EnvironmentAttributes.SKY_LIGHT_FACTOR,
							new net.minecraft.world.phys.Vec3(eastMiddle.x, eastMiddle.y, eastMiddle.z)),
					mc.level.environmentAttributes().getValue(net.minecraft.world.attribute.EnvironmentAttributes.SKY_LIGHT_FACTOR, camera)};
		});
		OuterCraft.LOGGER.info("From the middle of the top face: the east face lit with {} (its own {}), the camera's {}", fromMiddle[0], fromMiddle[1], fromMiddle[2]);
		check(Math.abs(fromMiddle[0] - fromMiddle[1]) < 0.03, "the east face should be lit by its own daylight: " + java.util.Arrays.toString(fromMiddle));

		// Right at the edge, it is lit as the camera is.
		teleport(server, top.originX() + r - 0.5, PlotLayout.SURFACE_Y + 3, top.originZ() + 0.5, 90, 30);
		settle(context, connection);
		context.waitTicks(10);
		float[] atEdge = context.computeOnClient(mc -> new float[] {dev.outercraft.client.render.seam.FaceLightmaps.skyFactors[CubeFace.POS_X.ordinal()],
				mc.level.environmentAttributes().getValue(net.minecraft.world.attribute.EnvironmentAttributes.SKY_LIGHT_FACTOR, mc.gameRenderer.mainCamera().position())});
		OuterCraft.LOGGER.info("At the edge: the east face lit with {}, the camera's {}", atEdge[0], atEdge[1]);
		check(Math.abs(atEdge[0] - atEdge[1]) < 0.03, "at the edge the east face should be lit as the camera is: " + java.util.Arrays.toString(atEdge));
		context.takeScreenshot("phase6i-sunset-at-the-east-edge");

		// Out past the edge, looking back at it, for the eye: each face lit by its own daylight.
		teleport(server, top.originX() + r + 14, PlotLayout.SURFACE_Y + 22, top.originZ() + 0.5, 90, 62);
		settle(context, connection);
		context.waitTicks(20);
		context.takeScreenshot("phase6i-sunset-looking-at-the-east-edge");
		command(server, "execute as @p run oc tp cradle top");
	}

	/**
	 * Phase 2a: standing near a cube edge, the client must hold the neighboring face's real chunks
	 * (which live thousands of blocks away), and must let go of them after walking away.
	 */
	/**
	 * 7a: the galaxy in the sky. From Cradle's space, on the side facing the galaxy's core: the sky shows
	 * (nearly) every system in the catalog as a star (a cell of the sky holds a few; past that the fainter are
	 * left to the glow), and the Milky Way is bright toward the core and dark toward the galaxy's pole (unless
	 * the star is near one of them). Then the night sky from over Cradle's top face. Screenshots.
	 */
	private static void checkGalaxySky(ClientGameTestContext context, TestServerContext server, TestServerConnection connection, Universe universe) {
		BodySpec cradle = universe.home();
		dev.outercraft.galaxy.Galaxy galaxy = dev.outercraft.galaxy.Galaxy.of(universe);
		check(galaxy != null, "the universe should have a galaxy");
		dev.outercraft.universe.Frame frame = cradle.spaceFrame();
		org.joml.Vector3d home = galaxy.home().position(new org.joml.Vector3d());
		org.joml.Vector3d core = galaxy.toSpace().transform(new org.joml.Vector3d(home).negate().normalize(), new org.joml.Vector3d());
		org.joml.Vector3d pole = galaxy.north(new org.joml.Vector3d());
		double t = clientTime(context);
		org.joml.Vector3d from = frame.spaceToPlot(new org.joml.Vector3d(core).mul(cradle.ceilingRadius() + 3000), t, new org.joml.Vector3d());
		launch(server, from.x, from.y, from.z, 0, 0, 0);
		server.runOnServer(OuterCraftClientGameTest::letPlayerHover);
		context.waitFor(mc -> isIn(mc.player.getX(), mc.player.getY(), mc.player.getZ(), cradle.spaceFrame()), 100);
		context.waitFor(mc -> dev.outercraft.client.render.GalaxySky.starsPlaced > 0, 600);
		int placed = context.computeOnClient(mc -> dev.outercraft.client.render.GalaxySky.starsPlaced);
		int seen = context.computeOnClient(mc -> dev.outercraft.client.render.GalaxySky.systemsSeen);
		OuterCraft.LOGGER.info("The galaxy: {} systems, {} of the others shown as stars in the sky", seen, placed);
		check(seen == galaxy.systems().size(), "the client's galaxy should be the server's: " + seen + " systems, not " + galaxy.systems().size());
		// (Each cell of the sky keeps its 6 brightest; with 150,000 stars (Phase 7c.4), nearly all far off along the Milky
		// Way's band, the cells there are full, and the faintest, most of them, are left to its glow.)
		check(placed >= Math.min(0.75 * (seen - 1), 35_000), "the sky should show its cells' worth of other systems as stars: " + placed + " of " + (seen - 1));

		org.joml.Vector3d sun = new org.joml.Vector3d();
		universe.stateOf(cradle, clientTime(context), sun, null);
		sun.negate().normalize();
		double[] toCore = galaxyView(context, frame, core, "phase7a-galaxy-core-from-space");
		double[] toPole = galaxyView(context, frame, pole, "phase7a-galaxy-pole-from-space");
		double coreSun = Math.toDegrees(core.angle(sun)), poleSun = Math.toDegrees(pole.angle(sun));
		OuterCraft.LOGGER.info("  looking at the core: brightness {}; at the galaxy's pole: {} (the star {} and {} degrees from them)",
				Math.round(toCore[0] * 10) / 10.0, Math.round(toPole[0] * 10) / 10.0, Math.round(coreSun), Math.round(poleSun));

		if (coreSun > 40 && poleSun > 40) {
			check(toCore[0] > toPole[0] + 5 && toCore[0] > 2 * toPole[0], "the Milky Way's core should be bright and the galaxy's pole dark: " + toCore[0] + " against " + toPole[0]);
		}

		// Cradle's air from space: a thin shell, lit on the star's side and dark in Cradle's shadow (asked for on
		// 2026-12-08, when the whole of it glowed blue round the night side). Looking at Cradle from over its
		// night side and then over its day side, how bright it and its air are.
		double[] round = new double[2];

		for (int side = 0; side < 2; side++) {
			org.joml.Vector3d out = new org.joml.Vector3d(sun).mul(side == 0 ? -1 : 1);
			double at = clientTime(context);
			org.joml.Vector3d place = frame.spaceToPlot(new org.joml.Vector3d(out).mul(cradle.ceilingRadius() * 1.15), at, new org.joml.Vector3d());
			launch(server, place.x, place.y, place.z, 0, 0, 0);
			server.runOnServer(OuterCraftClientGameTest::letPlayerHover);
			context.waitTicks(40);
			round[side] = middleBrightness(galaxyLook(context, frame, new org.joml.Vector3d(out).negate(), side == 0 ? "phase7a-cradle-night-side-from-space" : "phase7a-cradle-day-side-from-space"))[0];
		}

		OuterCraft.LOGGER.info("  round Cradle from space: brightness {} over its night side, {} over its day side", Math.round(round[0] * 10) / 10.0, Math.round(round[1] * 10) / 10.0);
		// (A shader pack lights the night side's ground and clouds with its own moonlight, brighter than the game's.)
		boolean pack = net.fabricmc.loader.api.FabricLoader.getInstance().isModLoaded("iris")
				&& context.computeOnClient(mc -> dev.outercraft.client.compat.iris.IrisSky.shaderPackInUse());
		check(round[0] < (pack ? 45 : 30) && round[1] > (pack ? 2 : 3) * round[0],
				"Cradle's air should be dark over its night side and lit over its day side: " + round[0] + " against " + round[1]);

		command(server, "execute as @p run oc tp cradle top");
		settle(context, connection);
		server.runOnServer(OuterCraftClientGameTest::letPlayerHover);
		command(server, "execute as @p at @s run tp @s ~ ~30 ~");
		command(server, "execute as @p at @s run oc time until midnight");
		context.waitTicks(20);
		context.runOnClient(mc -> {
			mc.player.setXRot(-70);
			mc.gui.hud.getChat().clearMessages(false);
		});
		context.waitTicks(10);
		context.takeScreenshot("phase7a-night-sky-over-cradle");

		// The sky from the ground at sunset, toward the star; and at noon going up, from a quarter of the clouds'
		// height to past the air's top (to space's black there), looking a little above the horizon.
		double cloudHeight = dev.outercraft.environment.CloudShell.of(cradle).height();
		command(server, "execute as @p at @s run oc time until sunset");
		context.waitTicks(20);
		context.runOnClient(mc -> {
			org.joml.Vector3f star = dev.outercraft.client.render.ClientSky.starDirection();

			if (star != null) {
				aim(mc, new net.minecraft.world.phys.Vec3(star.x, Math.max(star.y, 0.05), star.z));
			}

			mc.gui.hud.getChat().clearMessages(false);
		});
		context.waitTicks(10);
		context.takeScreenshot("phase7a-sunset-over-cradle");
		command(server, "execute as @p at @s run oc time until noon");

		for (double share : new double[] {0.25, 1, 1.5, 2.2}) {
			command(server, "execute as @p at @s run tp @s ~ " + Math.round(dev.outercraft.universe.PlotLayout.SURFACE_Y + share * cloudHeight) + " ~");
			context.waitTicks(20);
			context.runOnClient(mc -> {
				mc.player.setXRot(-10);
				mc.gui.hud.getChat().clearMessages(false);
			});
			context.waitTicks(10);
			context.takeScreenshot("phase7a-noon-sky-at-" + Math.round(share * 100) + "-percent-of-the-clouds-height");
		}
	}

	/**
	 * Phase 7b: other stars' systems. Goes to a red dwarf's and to a hot star's ({@code /oc go}): the client is told
	 * the system and draws it (only it), its star in its color; ground is made on the planet arrived at, and it has
	 * gravity, day and night; past the system's edge nothing goes farther; a pig left there is still there after a
	 * trip home; and back home, everything is as it was.
	 */
	private static void checkOtherSystems(ClientGameTestContext context, TestServerContext server, TestServerConnection connection, Universe universe) {
		dev.outercraft.galaxy.Galaxy galaxy = dev.outercraft.galaxy.Galaxy.of(universe);
		int room = galaxy.reachable();
		org.joml.Vector3d home = galaxy.home().position(new org.joml.Vector3d());
		dev.outercraft.universe.Interstellar map = server.computeOnServer(s -> dev.outercraft.universe.Interstellar.of(universe));
		java.util.List<dev.outercraft.galaxy.Galaxy.StarSystem> near = galaxy.systems().subList(1, Math.min(room, galaxy.systems().size())).stream()
				.filter(s -> map.reachable(s.index())).sorted(java.util.Comparator.comparingDouble(s -> s.position(new org.joml.Vector3d()).distance(home))).toList();
		dev.outercraft.galaxy.Galaxy.StarSystem red = near.stream().filter(s -> s.kind() == dev.outercraft.galaxy.Galaxy.Kind.RED_DWARF).findFirst().orElseThrow();
		dev.outercraft.galaxy.Galaxy.StarSystem hot = near.stream().filter(s -> s.temperature() > 9000).findFirst().orElseThrow();
		command(server, "execute as @p run oc stars");

		for (dev.outercraft.galaxy.Galaxy.StarSystem star : java.util.List.of(red, hot)) {
			String name = galaxy.name(star.index());
			String shot = "phase7b-" + (star == red ? "red-dwarf" : "hot-star") + "-" + name.toLowerCase(java.util.Locale.ROOT);
			command(server, "execute as @p run oc go " + name);
			Universe system = server.computeOnServer(s -> universe.systemFor(star.index()));
			BodySpec arrival = system.body(dev.outercraft.universe.SystemGenerator.arrival(system));
			context.waitFor(mc -> dev.outercraft.client.ClientSystem.current().system() == star.index(), 200);
			settle(context, connection);
			waitToLand(context, server, 400);
			Frame frame = context.computeOnClient(mc -> Universe.layout().frameAt(mc.player.getX(), mc.player.getY(), mc.player.getZ()));
			check(frame != null && frame.isFace() && frame.body().equals(arrival), "the player should be on " + arrival.name() + " in " + name + "'s system, not " + frame);
			check(context.computeOnClient(mc -> dev.outercraft.client.ClientSystem.current().bodies().stream().allMatch(b -> b.system() == star.index())),
					"the client should draw only " + name + "'s bodies");
			org.joml.Vector3f tint = dev.outercraft.galaxy.StarColor.tint(system);
			check(star == red ? tint.x == 1 && tint.z < 0.7 : tint.z == 1 && tint.x < 0.9, name + "'s light should be " + (star == red ? "red" : "blue") + ": " + tint);
			OuterCraft.LOGGER.info("{} ({}, {} K, light {}): arrived on {} ({}, {} across), {} bodies, {} drawn", name, star.kind(), Math.round(star.temperature()), tint,
					arrival.name(), system.type(arrival), 2 * arrival.halfWidth(), system.bodies().size(), context.computeOnClient(mc -> dev.outercraft.client.render.DistantBodies.bodiesDrawn));

			// Gravity: dropped from a few blocks up, back on the ground.
			command(server, "execute as @p at @s run tp @s ~ ~6 ~");
			context.waitTicks(5);
			waitToLand(context, server, 200);

			// Day and night: the star up at noon and down at midnight, and drawn in its color from the ground at sunset.
			command(server, "execute as @p at @s run oc time until noon");
			context.waitTicks(20);
			org.joml.Vector3f noon = context.computeOnClient(mc -> dev.outercraft.client.render.ClientSky.starDirection());
			command(server, "execute as @p at @s run oc time until midnight");
			context.waitTicks(20);
			org.joml.Vector3f midnight = context.computeOnClient(mc -> dev.outercraft.client.render.ClientSky.starDirection());
			check(noon != null && midnight != null && noon.y > 0.3 && midnight.y < -0.3, "the star should be up at noon and down at midnight on " + arrival.name() + ": " + noon + ", " + midnight);
			context.runOnClient(mc -> {
				mc.player.setXRot(-70);
				mc.gui.hud.getChat().clearMessages(false);
			});
			context.waitTicks(10);
			context.takeScreenshot(shot + "-night-sky");
			command(server, "execute as @p at @s run oc time until sunset");
			context.waitTicks(20);
			context.runOnClient(mc -> {
				org.joml.Vector3f sun = dev.outercraft.client.render.ClientSky.starDirection();

				if (sun != null) {
					aim(mc, new net.minecraft.world.phys.Vec3(sun.x, Math.max(sun.y, 0.05), sun.z));
				}

				mc.gui.hud.getChat().clearMessages(false);
			});
			context.waitTicks(10);
			context.takeScreenshot(shot + "-sunset");

			// From space, the star and the planet arrived at.
			BodySpec sun = system.star();
			double t = clientTime(context);
			org.joml.Vector3d planet = new org.joml.Vector3d();
			system.relativeState(arrival, sun, t, planet, null);
			org.joml.Vector3d out = new org.joml.Vector3d(planet).normalize();
			org.joml.Vector3d place = sun.spaceFrame().spaceToPlot(new org.joml.Vector3d(planet).fma(-arrival.ceilingRadius() * 4.0, out), t, new org.joml.Vector3d());
			launch(server, place.x, place.y, place.z, 0, 0, 0);
			server.runOnServer(OuterCraftClientGameTest::letPlayerHover);
			context.waitTicks(40);
			galaxyLook(context, sun.spaceFrame(), new org.joml.Vector3d(out).negate(), shot + "-star-from-space");
			galaxyLook(context, sun.spaceFrame(), out, shot + "-planet-from-space");
		}

		// The edge: anything but a player on their own (who goes on out, see the interstellar section) is held in.
		Universe system = server.computeOnServer(s -> universe.systemFor(hot.index()));
		checkEdgeHolds(context, server, system.star());

		// A pig left on the red dwarf's planet is still there after a trip home.
		command(server, "execute as @p run oc go " + galaxy.name(red.index()));
		settle(context, connection);
		waitToLand(context, server, 400);
		command(server, "execute as @p at @s run summon pig ~2 ~ ~ {Tags:[\"oc_systems_pig\"],PersistenceRequired:1b}");
		context.waitTicks(5);
		command(server, "execute as @p run oc go home");
		context.waitFor(mc -> dev.outercraft.client.ClientSystem.current().isHome(), 200);
		settle(context, connection);
		waitToLand(context, server, 400);
		BodySpec cradle = universe.home();
		Frame back = context.computeOnClient(mc -> Universe.layout().frameAt(mc.player.getX(), mc.player.getY(), mc.player.getZ()));
		check(back != null && back.isFace() && back.body().equals(cradle), "/oc go home should land on Cradle, not " + back);
		check(context.computeOnClient(mc -> dev.outercraft.client.ClientSystem.current().bodies().equals(universe.bodies())), "back home, the client should draw home's bodies");
		context.runOnClient(mc -> {
			mc.player.setXRot(-20);
			mc.gui.hud.getChat().clearMessages(false);
		});
		context.waitTicks(40);
		context.takeScreenshot("phase7b-back-home-on-cradle");
		command(server, "execute as @p run oc go " + galaxy.name(red.index()));
		settle(context, connection);
		waitToLand(context, server, 400);
		context.waitTicks(40);
		int pigs = server.computeOnServer(s -> s.overworld().getEntities(net.minecraft.world.level.entity.EntityTypeTest.forClass(net.minecraft.world.entity.animal.pig.Pig.class),
				p -> p.entityTags().contains("oc_systems_pig")).size());
		check(pigs == 1, "the pig left on " + galaxy.name(red.index()) + "'s planet should still be there: " + pigs);
		command(server, "kill @e[tag=oc_systems_pig]");
		command(server, "execute as @p run oc go home");
		context.waitFor(mc -> dev.outercraft.client.ClientSystem.current().isHome(), 200);
		settle(context, connection);
	}

	/**
	 * Phases 7c to 7c.3: between the stars, one full-size space with the systems in it, each star's space its sphere
	 * there. Just inside home's edge and just outside it, Lantern looks the same; out past the edge one goes on just as
	 * one was, the way one was going, at the same speed, and coasts on with nothing slowing one down; far below the world's
	 * blocks out there nothing is hurt for being under the world; the stars in the sky glide as one goes, never far from
	 * where they were worked out; a Thruster pushes ahead and, fired in reverse with attack, back, burning fuel both ways;
	 * the readout names the star in one's sights; a fast flight to a neighbor keeps the server and the frames up with no
	 * chunks made, and coming in keeps one's speed and the star's look; and anything but a player is still held at an edge.
	 */
	/**
	 * Phase 7d: the Nether's three layers. From the floor, the roof is drawn upside down overhead and the
	 * band between; flying up, one is handed into the band (no gravity) and then into the roof, whose gravity
	 * pulls the other way, the view rolling over; and back down again; and an item drifting down out of the
	 * band is handed to the floor. The server agrees on each move. Screenshots up from the floor and down
	 * (up) from the roof.
	 */
	/** Sections of the Nether's other layers drawn in the last frame, by Sodium or the game's own renderer. */
	private static int netherSectionsDrawn() {
		return dev.outercraft.client.render.seam.FoldedFaces.ACTIVE ? dev.outercraft.client.render.seam.FoldedFaces.drawnLastFrame
				: dev.outercraft.client.compat.sodium.FoldedSodium.foldedSectionsLastFrame;
	}

	private static void checkNetherStructures(TestServerContext server) {
		String found = server.computeOnServer(s -> {
			net.minecraft.server.level.ServerLevel nether = s.getLevel(net.minecraft.world.level.Level.NETHER);
			net.minecraft.core.Registry<net.minecraft.world.level.levelgen.structure.Structure> registry = s.registryAccess().lookupOrThrow(net.minecraft.core.registries.Registries.STRUCTURE);
			StringBuilder out = new StringBuilder();
			int area = dev.outercraft.nether.NetherLayers.AREA;
			for (int z : new int[] {-area, area}) {
				for (var key : java.util.List.of(net.minecraft.world.level.levelgen.structure.BuiltinStructures.FORTRESS, net.minecraft.world.level.levelgen.structure.BuiltinStructures.BASTION_REMNANT)) {
					var set = net.minecraft.core.HolderSet.direct(registry.getOrThrow(key));
					var at = nether.getChunkSource().getGenerator().findNearestMapStructure(nether, set, new net.minecraft.core.BlockPos(0, 64, z), 100, false);
					if (at == null) {
						out.append(key.identifier().getPath()).append(" none near z ").append(z).append("; ");
						continue;
					}
					net.minecraft.core.BlockPos pos = at.getFirst();
					var chunk = nether.getChunk(pos.getX() >> 4, pos.getZ() >> 4, net.minecraft.world.level.chunk.status.ChunkStatus.STRUCTURE_STARTS);
					var start = chunk.getStartForStructure(at.getSecond().value());
					String box = start == null ? "no start" : start.getBoundingBox().toString();
					boolean inside = start != null && start.getBoundingBox().maxY() < dev.outercraft.nether.NetherLayers.FLOOR_TOP && start.getBoundingBox().minY() >= 0;
					out.append(key.identifier().getPath()).append(" at ").append(pos.toShortString()).append(' ').append(box).append(inside ? "" : " OUT").append("; ");
				}
			}
			return out.toString();
		});
		OuterCraft.LOGGER.info("Nether structures: {}", found);
		if (found.contains("none") || found.contains("OUT") || found.contains("no start")) {
			throw new AssertionError("Nether structures missing or outside their layer: " + found);
		}
	}

	private static void checkNetherLayers(ClientGameTestContext context, TestServerContext server) {
		net.minecraft.world.phys.Vec3 home = server.computeOnServer(s -> s.getPlayerList().getPlayers().get(0).position());
		int renderDistance = context.computeOnClient(mc -> mc.options.renderDistance().get());
		context.runOnClient(mc -> mc.options.renderDistance().set(12));
		// A column of the band clear of islands, all the way up, to fly through.
		double[] clear = server.computeOnServer(s -> {
			net.minecraft.server.level.ServerLevel nether = s.getLevel(net.minecraft.world.level.Level.NETHER);

			dev.outercraft.nether.NetherGateways near = dev.outercraft.nether.NetherGateways.of(dev.outercraft.universe.UniverseDimension.universe(s.overworld()));

			for (int i = 0; i < 400; i++) {
				int x = i * 23, z = (i * 7) % 61;
				// Clear of the gateways too, which would take the player off to their stars.
				boolean[] gate = {false};
				near.near(x, z, dev.outercraft.nether.NetherGateways.BIGGEST + 4, system -> gate[0] = true);
				boolean open = !gate[0];

				for (int y = dev.outercraft.nether.NetherLayers.FLOOR_TOP; y < dev.outercraft.nether.NetherLayers.ROOF_BOTTOM && open; y++) {
					for (int dx = -1; dx <= 1 && open; dx++) {
						for (int dz = -1; dz <= 1 && open; dz++) {
							open = nether.getBlockState(new net.minecraft.core.BlockPos(x + dx, y, z + dz)).isAir();
						}
					}
				}

				if (open) {
					return new double[] {x + 0.5, z + 0.5};
				}
			}

			return new double[] {0.5, 0.5};
		});
		double islands = server.computeOnServer(s -> {
			net.minecraft.server.level.ServerLevel nether = s.getLevel(net.minecraft.world.level.Level.NETHER);
			int solid = 0;

			for (int x = -32; x < 32; x++) {
				for (int z = -32; z < 32; z++) {
					for (int y = dev.outercraft.nether.NetherLayers.FLOOR_TOP; y < dev.outercraft.nether.NetherLayers.ROOF_BOTTOM; y += 2) {
						solid += nether.getBlockState(new net.minecraft.core.BlockPos(x * 2, y, z * 2)).isAir() ? 0 : 1;
					}
				}
			}

			return solid / (64.0 * 64 * 80);
		});
		OuterCraft.LOGGER.info("The Nether's band: {} of it solid (islands); flying up through it at {} {}", islands, clear[0], clear[1]);
		check(islands > 0.002 && islands < 0.2, "the band should have islands, scattered: " + islands + " of it solid");
		double ticks = server.computeOnServer(s -> (double) s.getLevel(net.minecraft.world.level.Level.NETHER).getGameTime());
		org.joml.Vector3d floor = dev.outercraft.nether.NetherLayers.toMap(dev.outercraft.nether.NetherLayers.Layer.FLOOR, clear[0], dev.outercraft.nether.NetherLayers.FLOOR_TOP - 4, clear[1], ticks, new org.joml.Vector3d());
		netherLaunch(server, floor.x, floor.y, floor.z, 0, 0, 0, -70);
		context.waitFor(mc -> netherSectionsDrawn() > 50, 1200);
		context.waitTicks(40);
		int drawn = context.computeOnClient(mc -> netherSectionsDrawn());
		String described = context.computeOnClient(mc -> dev.outercraft.client.render.seam.FoldedFaces.ACTIVE ? "the game's own renderer"
				: dev.outercraft.client.compat.sodium.FoldedSodium.describe());
		context.takeScreenshot("phase7d-roof-from-the-floor");
		OuterCraft.LOGGER.info("The Nether's layers from the floor: {} sections of the other layers drawn; {}", drawn, described);
		String column = server.computeOnServer(s -> {
			net.minecraft.server.level.ServerLevel nether = s.getLevel(net.minecraft.world.level.Level.NETHER);
			StringBuilder out = new StringBuilder("height " + nether.getHeight() + ":");
			net.minecraft.world.level.block.Block last = null;

			for (int y = nether.getMinY(); y < nether.getMaxY(); y++) {
				net.minecraft.world.level.block.Block block = nether.getBlockState(net.minecraft.core.BlockPos.containing(floor.x, y, floor.z)).getBlock();

				if (block != last) {
					out.append(" ").append(y).append(" ").append(net.minecraft.core.registries.BuiltInRegistries.BLOCK.getKey(block).getPath());
					last = block;
				}
			}

			return out.toString();
		});
		OuterCraft.LOGGER.info("  the floor's column there: {}", column);
		check(drawn > 50, "from the Nether's floor the band and roof should be drawn: " + drawn + " sections");

		// A pig and a chest in the band just over the floor's top, seen from the floor.
		int thingY = dev.outercraft.nether.NetherLayers.FLOOR_TOP + 6;
		command(server, "execute in minecraft:the_nether run summon minecraft:pig " + (clear[0] + 0.5) + " " + thingY + " " + (clear[1] + 3.5) + " {Tags:[\"outercraft_layer_test\"],NoAI:1b,NoGravity:1b}");
		command(server, "execute in minecraft:the_nether run setblock " + (int) Math.floor(clear[0] + 3) + " " + thingY + " " + (int) Math.floor(clear[1] + 3) + " minecraft:chest");
		context.waitFor(mc -> dev.outercraft.client.nether.NetherLayerThings.entitiesDrawn > 0 && dev.outercraft.client.nether.NetherLayerThings.blockEntitiesDrawn > 0, 200);
		String things = context.computeOnClient(mc -> dev.outercraft.client.nether.NetherLayerThings.entitiesDrawn + " entities, "
				+ dev.outercraft.client.nether.NetherLayerThings.blockEntitiesDrawn + " block entities");
		context.takeScreenshot("phase7d-band-things-from-the-floor");
		OuterCraft.LOGGER.info("  things in the band drawn from the floor: {}", things);
		command(server, "kill @e[tag=outercraft_layer_test]");
		command(server, "execute in minecraft:the_nether run setblock " + (int) Math.floor(clear[0] + 3) + " " + thingY + " " + (int) Math.floor(clear[1] + 3) + " minecraft:air");

		// Floating in the band, nearer the roof: it overhead, the floor below.
		netherLaunch(server, clear[0], dev.outercraft.nether.NetherLayers.ROOF_BOTTOM - 40, clear[1], 0, 0, 0, -60);
		context.waitTicks(60);
		String fromBand = context.computeOnClient(mc -> netherSectionsDrawn() + " sections drawn, render distance "
				+ mc.options.renderDistance().get() + ", gravity " + mc.player.getGravity() + ", moving " + mc.player.getDeltaMovement());
		context.takeScreenshot("phase7d-roof-from-the-band");
		context.runOnClient(mc -> mc.player.setXRot(60));
		context.waitTicks(10);
		context.takeScreenshot("phase7d-floor-from-the-band");
		context.runOnClient(mc -> mc.player.setXRot(0));
		context.waitTicks(10);
		context.takeScreenshot("phase7d-the-band");
		OuterCraft.LOGGER.info("  in the band, 40 blocks under the roof: {}", fromBand);

		// Up out of the floor, through the band, into the roof.
		int before = context.computeOnClient(mc -> dev.outercraft.client.nether.ClientNetherCrossing.crossings);
		// (The floor has slid on since: under the clear column now.)
		double ticksNow = server.computeOnServer(s -> (double) s.getLevel(net.minecraft.world.level.Level.NETHER).getGameTime());
		org.joml.Vector3d up = dev.outercraft.nether.NetherLayers.toMap(dev.outercraft.nether.NetherLayers.Layer.FLOOR, clear[0], dev.outercraft.nether.NetherLayers.FLOOR_TOP - 4, clear[1], ticksNow, new org.joml.Vector3d());
		netherLaunch(server, up.x, up.y, up.z, 0, 4, 0, -70);
		context.waitFor(mc -> dev.outercraft.nether.NetherLayers.layerAt(mc.player.getZ()) == dev.outercraft.nether.NetherLayers.Layer.BAND, 300);
		// The band's thick air slows one down: across it to near the roof, and on up into it.
		netherLaunch(server, clear[0], dev.outercraft.nether.NetherLayers.ROOF_BOTTOM - 2, clear[1], 0, 1, 0, -70);
		context.waitFor(mc -> Math.abs(mc.player.getY() - (dev.outercraft.nether.NetherLayers.ROOF_BOTTOM - 2)) < 0.5, 100);
		context.runOnClient(mc -> mc.player.setDeltaMovement(0, 1, 0));
		// Keeping one's up (asked for on 2026-12-16): the view goes on unchanged into the roof, and its gravity swings one
		// upright as it fades in, done by the time one lands. (Recorded every tick, to compare with the way back.)
		double[] upTrip = netherSwing(context, dev.outercraft.nether.NetherLayers.Layer.ROOF);
		String crossed = context.computeOnClient(mc -> dev.outercraft.client.nether.ClientNetherCrossing.crossings - before + " crossings, the last " + dev.outercraft.client.nether.ClientNetherCrossing.last);
		context.waitTicks(10);
		boolean serverInRoof = server.computeOnServer(s -> dev.outercraft.nether.NetherLayers.layerAt(s.getPlayerList().getPlayers().get(0).getZ()) == dev.outercraft.nether.NetherLayers.Layer.ROOF);
		OuterCraft.LOGGER.info("  flown up out of the floor: {}; the server has the player in the roof: {}", crossed, serverInRoof);
		check(crossed.endsWith("the last BAND to ROOF"), "flying up from the floor should go through the band into the roof: " + crossed);
		check(serverInRoof, "the server should have the player in the roof too");

		// The roof's gravity pulls toward it: once out of the band, one falls onto it.
		context.waitFor(mc -> mc.player.onGround(), 600);
		OuterCraft.LOGGER.info("  into the roof: the view turned {} degrees at the edge, at most {} a tick, {} in all; tilted on landing: {}",
				upTrip[2], upTrip[0], upTrip[1], upTrip[3] > 0);
		check(upTrip[2] < 1, "the view should not change crossing from the band into the roof: " + upTrip[2] + " degrees");
		check(upTrip[0] < 15.5, "the roof's gravity should swing one upright gently: " + upTrip[0] + " degrees in a tick");
		// (Looking steeply up at the roof, turning over is mostly a turn about the vertical, which goes into the yaw.)
		check(upTrip[1] > 20, "into the roof the view should turn over: " + upTrip[1] + " degrees");
		check(upTrip[3] == 0, "one should be upright on the roof's ground");
		double[] landed = context.computeOnClient(mc -> new double[] {mc.player.getY(), mc.player.getDeltaMovement().y});
		context.runOnClient(mc -> mc.player.setXRot(-70));
		context.waitTicks(20);
		context.takeScreenshot("phase7d-floor-from-the-roof");
		OuterCraft.LOGGER.info("  landed on the roof at its map's y {}", landed[0]);
		check(landed[0] < dev.outercraft.nether.NetherLayers.FLOOR_TOP, "one should land on the roof's ground: y " + landed[0]);

		// And back down (up, in the roof's map) into the floor.
		double ticksBack = server.computeOnServer(s -> (double) s.getLevel(net.minecraft.world.level.Level.NETHER).getGameTime());
		org.joml.Vector3d roof = dev.outercraft.nether.NetherLayers.toMap(dev.outercraft.nether.NetherLayers.Layer.ROOF, clear[0], dev.outercraft.nether.NetherLayers.ROOF_BOTTOM + 4, clear[1],
				ticksBack, new org.joml.Vector3d());
		// Looking down 40 degrees, at a slant (2026-12-19: leaving the roof at an angle left one's up crooked).
		netherLaunch(server, roof.x, roof.y, roof.z, 0, 4, 0, 40);
		double[] leftRoof = netherSwing(context, dev.outercraft.nether.NetherLayers.Layer.BAND);
		float ownUp = context.computeOnClient(mc -> dev.outercraft.client.view.PlayerOrientation.up(new org.joml.Vector3f()).y);
		OuterCraft.LOGGER.info("  out of the roof into the band looking down 40 degrees: the view turned {} degrees at the edge; one's own up {} along the band's y", leftRoof[2], ownUp);
		check(leftRoof[2] < 1, "the view should not change crossing from the roof into the band: " + leftRoof[2] + " degrees");
		check(ownUp < -0.9995f, "out of the roof at a slant one should stay its way up in the band, straight: " + ownUp);
		// Floating the roof's way up, jump goes along one's own up: toward the floor.
		netherLaunch(server, clear[0], dev.outercraft.nether.NetherLayers.FLOOR_TOP + 40, clear[1], 0, 0, 0, 0);
		context.waitFor(mc -> Math.abs(mc.player.getY() - (dev.outercraft.nether.NetherLayers.FLOOR_TOP + 40)) < 0.5, 100);
		double jumpFrom = context.computeOnClient(mc -> mc.player.getY());
		context.runOnClient(mc -> mc.options.keyJump.setDown(true));
		context.waitTicks(15);
		context.runOnClient(mc -> mc.options.keyJump.setDown(false));
		double jumped = context.computeOnClient(mc -> mc.player.getY()) - jumpFrom;
		OuterCraft.LOGGER.info("  the roof's way up in the band, jump moved {} blocks along the band's y", jumped);
		check(jumped < -0.5, "the roof's way up in the band, jump should go toward the floor: " + jumped);
		// Looking as steeply up as on the way up (their own up, the roof's: toward the floor).
		netherLaunch(server, clear[0], dev.outercraft.nether.NetherLayers.FLOOR_TOP + 2, clear[1], 0, -1, 0, -70);
		context.waitFor(mc -> Math.abs(mc.player.getY() - (dev.outercraft.nether.NetherLayers.FLOOR_TOP + 2)) < 0.5, 100);
		context.runOnClient(mc -> mc.player.setDeltaMovement(0, -1, 0));
		double[] downTrip = netherSwing(context, dev.outercraft.nether.NetherLayers.Layer.FLOOR);
		OuterCraft.LOGGER.info("  into the floor the roof's way up: the view turned {} degrees at the edge, at most {} a tick, {} in all; tilted on landing: {}",
				downTrip[2], downTrip[0], downTrip[1], downTrip[3] > 0);
		check(downTrip[2] < 1, "the view should not change crossing from the band into the floor: " + downTrip[2] + " degrees");
		check(Math.abs(downTrip[1] - upTrip[1]) < 0.25 * upTrip[1] + 3 && downTrip[0] < 1.5 * upTrip[0] + 1 && upTrip[0] < 1.5 * downTrip[0] + 1,
				"floor to roof and roof to floor should feel the same: " + java.util.Arrays.toString(upTrip) + " and " + java.util.Arrays.toString(downTrip));
		check(downTrip[3] == 0, "one should be upright on the floor's ground");
		check(context.computeOnClient(mc -> dev.outercraft.client.nether.ClientNetherCrossing.last).equals("BAND to FLOOR"), "flying out of the roof should come back down to the floor");

		// In the band the keys paddle slowly, and the air slows one to a stop.
		netherLaunch(server, clear[0], dev.outercraft.nether.NetherLayers.ROOF_BOTTOM - 30, clear[1], 0, 0, 0, 0);
		context.waitFor(mc -> dev.outercraft.nether.NetherLayers.layerAt(mc.player.getZ()) == dev.outercraft.nether.NetherLayers.Layer.BAND
				&& Math.abs(mc.player.getY() - (dev.outercraft.nether.NetherLayers.ROOF_BOTTOM - 30)) < 1, 100);
		context.waitTicks(20);
		context.runOnClient(mc -> mc.options.keyUp.setDown(true));
		context.waitTicks(40);
		double paddling = context.computeOnClient(mc -> mc.player.getDeltaMovement().horizontalDistance());
		context.runOnClient(mc -> mc.options.keyUp.setDown(false));
		context.waitTicks(100);
		double stopped = context.computeOnClient(mc -> mc.player.getDeltaMovement().length());
		OuterCraft.LOGGER.info("  in the band: paddling {} blocks a tick, then {}", paddling, stopped);
		check(paddling > 0.1 && paddling < 0.45, "in the band the keys should paddle slowly: " + paddling);
		check(stopped < 0.01, "in the band the air should slow one to a stop: " + stopped);

		// Compasses across maps: a lodestone on Cradle's ground is pointed to from each layer of the Nether, round home's
		// gateway (as each layer is slid now); and a plain compass on Cradle's ground points to its north pole.
		String compasses = context.computeOnClient(mc -> {
			dev.outercraft.nether.NetherGateways gates = dev.outercraft.nether.NetherGateways.of(dev.outercraft.universe.Universe.layout());
			org.joml.Vector3d homeGate = gates.place(0, new org.joml.Vector3d());
			dev.outercraft.math.FaceTransform cradleTop = dev.outercraft.universe.Universe.layout().body(dev.outercraft.universe.SystemGenerator.HOME).faceTransform(dev.outercraft.math.CubeFace.POS_Y);
			net.minecraft.core.GlobalPos lodestone = net.minecraft.core.GlobalPos.of(net.minecraft.world.level.Level.OVERWORLD,
					new net.minecraft.core.BlockPos(cradleTop.originX(), cradleTop.originY() + 70, cradleTop.originZ()));
			double t = mc.level.getGameTime() + mc.getDeltaTracker().getGameTimeDeltaPartialTick(false);
			StringBuilder out = new StringBuilder();
			double worst = 0;

			for (dev.outercraft.nether.NetherLayers.Layer layer : dev.outercraft.nether.NetherLayers.Layer.values()) {
				double y = layer == dev.outercraft.nether.NetherLayers.Layer.BAND ? homeGate.y : layer == dev.outercraft.nether.NetherLayers.Layer.FLOOR ? 100 : 380;
				org.joml.Vector3d holder = dev.outercraft.nether.NetherLayers.toMap(layer, homeGate.x + 300, y, homeGate.z + 200, t, new org.joml.Vector3d());
				org.joml.Vector3d gate = dev.outercraft.nether.NetherLayers.toMap(layer, homeGate.x, homeGate.y, homeGate.z, t, new org.joml.Vector3d());
				net.minecraft.core.BlockPos aim = dev.outercraft.client.item.CompassAim.toward(mc.level, new net.minecraft.world.phys.Vec3(holder.x, holder.y, holder.z), lodestone);

				if (aim == null) {
					return "no aim from the " + layer;
				}

				double off = Math.abs(net.minecraft.util.Mth.wrapDegrees(Math.toDegrees(Math.atan2(aim.getZ() - holder.z, aim.getX() - holder.x)
						- Math.atan2(gate.z - holder.z, gate.x - holder.x))));
				worst = Math.max(worst, off);
				out.append(layer).append(' ').append(Math.round(off)).append(" degrees off; ");
			}

			net.minecraft.world.phys.Vec3 onCradle = new net.minecraft.world.phys.Vec3(cradleTop.originX() + 0.5, cradleTop.originY() + 70, cradleTop.originZ() + 0.5);
			net.minecraft.core.BlockPos north = dev.outercraft.client.item.CompassAim.northPole(onCradle);
			org.joml.Vector3d pole = cradleTop.directionToPlot(new org.joml.Vector3d(dev.outercraft.universe.Spin.AXIS), new org.joml.Vector3d());
			double northOff = north == null ? 180 : Math.abs(net.minecraft.util.Mth.wrapDegrees(Math.toDegrees(Math.atan2(north.getZ() - onCradle.z, north.getX() - onCradle.x) - Math.atan2(pole.z, pole.x))));
			return out.append("north on Cradle ").append(Math.round(northOff)).append(" degrees off").append(worst < 12 && northOff < 2 ? "" : " BAD").toString();
		});
		OuterCraft.LOGGER.info("  compasses: {}", compasses);
		check(!compasses.contains("BAD") && !compasses.startsWith("no aim"), "compasses should point across maps: " + compasses);

		// Home's gateway, floating in the band: drawn, with the islands kept clear round it.
		dev.outercraft.nether.NetherGateways gateways = dev.outercraft.nether.NetherGateways.of(dev.outercraft.universe.Universe.layout());
		org.joml.Vector3d gate = gateways.place(0, new org.joml.Vector3d());
		double gateRadius = gateways.radius(0);
		netherLaunch(server, gate.x, gate.y, gate.z - 24, 0, 0, 0, 0);
		context.waitTicks(60);
		context.runOnClient(mc -> {
			mc.player.setYRot(0);
			mc.player.setXRot(0);
		});
		context.waitTicks(5);
		String seen = context.computeOnClient(mc -> dev.outercraft.client.nether.GatewayRenderer.drawnLastFrame + " gateways drawn, the nearest system "
				+ dev.outercraft.client.nether.GatewayRenderer.nearest + " at " + Math.round(dev.outercraft.client.nether.GatewayRenderer.nearestDistance));
		// Their spheres and flares, and coronas, drawn over the finished picture (so that shader packs show them).
		int[] overPicture = context.computeOnClient(mc -> new int[] {dev.outercraft.client.nether.GatewaysOverPicture.spheresLastFrame,
				dev.outercraft.client.nether.GatewaysOverPicture.flaresLastFrame, dev.outercraft.client.nether.GlowOverPicture.coronasLastFrame});
		OuterCraft.LOGGER.info("  over the picture: {} spheres, {} with flares, {} coronas", overPicture[0], overPicture[1], overPicture[2]);
		check(overPicture[0] >= 1 && overPicture[1] >= 1 && overPicture[2] >= 1, "the gateway's sphere, flares and corona should be drawn over the picture: "
				+ java.util.Arrays.toString(overPicture));
		context.takeScreenshot("phase7d-home-gateway");
		// Off to one side of the view, its corona still lines up with it.
		context.runOnClient(mc -> mc.player.setXRot(32));
		context.waitTicks(3);
		context.takeScreenshot("phase7d-gateway-off-to-one-side");
		context.runOnClient(mc -> mc.player.setXRot(0));
		int inClearing = server.computeOnServer(s -> {
			net.minecraft.server.level.ServerLevel nether = s.getLevel(net.minecraft.world.level.Level.NETHER);
			int blocks = 0;
			int r = (int) (gateRadius + dev.outercraft.nether.NetherGateways.CLEARING - 2);

			for (int x = -r; x <= r; x++) {
				for (int y = -r; y <= r; y++) {
					for (int z = -r; z <= r; z++) {
						if (x * x + y * y + z * z <= r * r && !nether.getBlockState(net.minecraft.core.BlockPos.containing(gate.x + x, gate.y + y, gate.z + z)).isAir()) {
							blocks++;
						}
					}
				}
			}

			return blocks;
		});
		OuterCraft.LOGGER.info("  home's gateway at {} {} {} (radius {}): {}; {} blocks in its clearing", Math.round(gate.x), Math.round(gate.y), Math.round(gate.z), gateRadius, seen, inClearing);
		check(seen.contains("nearest system 0 at 24") || seen.contains("nearest system 0 at 23") || seen.contains("nearest system 0 at 25"), "home's gateway should be drawn, the nearest: " + seen);
		check(inClearing == 0, "islands should keep clear round a gateway: " + inClearing + " blocks");

		// Close below it, looking up: its flares about its edge, soft, with no dark wedges cut in its corona.
		netherLaunch(server, gate.x + 2, gate.y - 3 * gateRadius, gate.z - 1, 0, 0, 0, 0);
		context.waitTicks(20);
		context.runOnClient(mc -> {
			mc.player.setYRot(0);
			mc.player.setXRot(-75);
		});
		context.waitTicks(5);
		context.takeScreenshot("phase7d-gateway-from-below");
		context.runOnClient(mc -> mc.player.setXRot(0));

		// An item drifting down out of the band is handed to the floor.
		int handed = server.computeOnServer(s -> {
			net.minecraft.server.level.ServerLevel nether = s.getLevel(net.minecraft.world.level.Level.NETHER);
			net.minecraft.world.entity.item.ItemEntity item = new net.minecraft.world.entity.item.ItemEntity(nether, clear[0], dev.outercraft.nether.NetherLayers.FLOOR_TOP + 3, clear[1],
					new net.minecraft.world.item.ItemStack(net.minecraft.world.item.Items.GOLD_INGOT));
			item.setDeltaMovement(0, -0.5, 0);
			item.addTag("outercraft_nether_test");
			nether.addFreshEntity(item);
			return 0;
		});
		context.waitTicks(40);
		String item = server.computeOnServer(s -> {
			for (net.minecraft.world.entity.Entity e : s.getLevel(net.minecraft.world.level.Level.NETHER).getAllEntities()) {
				if (e.entityTags().contains("outercraft_nether_test")) {
					String where = dev.outercraft.nether.NetherLayers.layerAt(e.getZ()) + " at y " + Math.round(e.getY());
					e.discard();
					return where;
				}
			}

			return "gone";
		});
		OuterCraft.LOGGER.info("  an item let go in the band, drifting down: {}", item + handed);
		check(item.startsWith("FLOOR"), "an item drifting down out of the band should be handed to the floor: " + item);

		// Into home's gateway: out standing on an outcrop of Lantern's lava sea (Fire Resistance, as the star burns).
		server.runOnServer(s -> s.getPlayerList().getPlayers().get(0).addEffect(new net.minecraft.world.effect.MobEffectInstance(
				net.minecraft.world.effect.MobEffects.FIRE_RESISTANCE, 20 * 120, 0, false, false)));
		netherLaunch(server, gate.x, gate.y - gateRadius - 3, gate.z, 0, 0.3, 0, 0);
		context.waitTicks(60);
		String onStar = server.computeOnServer(s -> {
			ServerPlayer player = s.getPlayerList().getPlayers().get(0);
			dev.outercraft.universe.Frame frame = dev.outercraft.universe.Universe.layout().frameAt(player.getX(), player.getY(), player.getZ());
			net.minecraft.core.BlockPos under = player.blockPosition().below();
			return player.level().dimension().identifier().getPath() + " " + (frame == null ? "nowhere" : frame.body().name() + " " + frame.friendlyName()) + ", standing " + player.onGround() + " on "
					+ net.minecraft.core.registries.BuiltInRegistries.BLOCK.getKey(player.level().getBlockState(under).getBlock()).getPath() + " at y " + player.getBlockY();
		});
		context.runOnClient(mc -> mc.player.setXRot(20));
		context.waitTicks(20);
		context.takeScreenshot("phase7d-on-the-star");
		OuterCraft.LOGGER.info("  into home's gateway: {}", onStar);
		check(onStar.startsWith("overworld Lantern") && onStar.contains("standing true") && !onStar.contains(" on lava") && !onStar.contains(" on air"),
				"home's gateway should put the player standing on an outcrop of Lantern: " + onStar);
		double[] stoodAt = server.computeOnServer(s -> {
			ServerPlayer player = s.getPlayerList().getPlayers().get(0);
			return new double[] {player.getX(), player.getY(), player.getZ()};
		});

		// On it, its glare: little else can be made out.
		float glare = context.computeOnClient(mc -> dev.outercraft.client.render.StarGlare.lastShown);
		OuterCraft.LOGGER.info("  Lantern's glare on its ground: {}", glare);
		check(glare > 0.5f, "on a star its glare should cover most of the view: " + glare);
		// Under the glare: its far ground is its lava sea and outcrops (not plain gray), and its edge runs on round onto the next face.
		context.runOnClient(mc -> {
			dev.outercraft.client.render.StarGlare.hiddenForTests = true;
			mc.player.setYRot(-90);
			mc.player.setXRot(4);
		});
		context.waitTicks(10);
		context.takeScreenshot("phase7d-star-far-ground");
		dev.outercraft.universe.BodySpec lantern = dev.outercraft.universe.Universe.layout().star();
		dev.outercraft.math.FaceTransform lanternTop = lantern.faceTransform(dev.outercraft.math.CubeFace.POS_Y);
		// (Held there, a spectator.)
		net.minecraft.world.level.GameType wasMode = server.computeOnServer(s -> s.getPlayerList().getPlayers().get(0).gameMode());
		server.runOnServer(s -> {
			ServerPlayer player = s.getPlayerList().getPlayers().get(0);
			player.setGameMode(net.minecraft.world.level.GameType.SPECTATOR);
			player.teleportTo(player.level(), lanternTop.originX() + lantern.halfWidth() - 12.5, dev.outercraft.worldgen.StarGround.SEA + 9, lanternTop.originZ() + 0.5, java.util.Set.of(), -90, 35, true);
		});
		context.waitTicks(100);
		context.runOnClient(mc -> {
			mc.player.setDeltaMovement(net.minecraft.world.phys.Vec3.ZERO);
			mc.player.setYRot(-90);
			mc.player.setXRot(35);
		});
		context.waitTicks(5);
		String atEdge = context.computeOnClient(mc -> {
			dev.outercraft.universe.Frame frame = dev.outercraft.client.ClientSystem.current().frameAt(mc.player.getX(), mc.player.getY(), mc.player.getZ());
			return mc.level.dimension().identifier().getPath() + " " + (frame == null ? "nowhere" : frame.body().name() + " " + frame.friendlyName()) + " at "
					+ Math.round(mc.player.getX() - lanternTop.originX()) + " " + Math.round(mc.player.getY()) + " " + Math.round(mc.player.getZ() - lanternTop.originZ());
		});
		OuterCraft.LOGGER.info("  at Lantern's edge: {}", atEdge);
		context.takeScreenshot("phase7d-star-edge");
		// Things burning to death in the star's heat leave the level, and drop things into it, as its entities are gone
		// through (this crashed the game once).
		int burning = server.computeOnServer(s -> {
			ServerPlayer player = s.getPlayerList().getPlayers().get(0);
			net.minecraft.server.level.ServerLevel level = (net.minecraft.server.level.ServerLevel) player.level();
			int spawned = 0;

			for (int i = 0; i < 12; i++) {
				net.minecraft.world.entity.animal.chicken.Chicken chicken = net.minecraft.world.entity.EntityTypes.CHICKEN.create(level, net.minecraft.world.entity.EntitySpawnReason.COMMAND);

				if (chicken != null) {
					chicken.setPos(player.getX() - 3 - i % 4, player.getY() - 2, player.getZ() - 2 + i / 4 * 2);
					chicken.setHealth(1);
					chicken.addTag("outercraft_burning_test");
					level.addFreshEntity(chicken);
					spawned++;
				}
			}

			return spawned;
		});
		context.waitTicks(80);
		int stillBurning = server.computeOnServer(s -> {
			int left = 0;

			for (net.minecraft.world.entity.Entity e : s.getPlayerList().getPlayers().get(0).level().getAllEntities()) {
				if (e.entityTags().contains("outercraft_burning_test")) {
					left++;
					e.discard();
				}
			}

			return left;
		});
		OuterCraft.LOGGER.info("  {} chickens on Lantern's edge, {} left after its heat", burning, stillBurning);
		check(burning > 0 && stillBurning < burning, "the star's heat should burn things up without trouble: " + stillBurning + " of " + burning + " left");
		// From its space: its surface, its corona and its flares.
		server.runOnServer(s -> {
			ServerPlayer player = s.getPlayerList().getPlayers().get(0);
			org.joml.Vector3d above = lantern.spaceTransform().bodyToPlot(new org.joml.Vector3d(0, 6 * lantern.halfWidth(), 0), new org.joml.Vector3d());
			player.teleportTo(player.level(), above.x, above.y, above.z, java.util.Set.of(), 0, 90, true);
			player.setDeltaMovement(net.minecraft.world.phys.Vec3.ZERO);
		});
		context.waitTicks(30);
		context.runOnClient(mc -> mc.player.setXRot(90));
		context.waitTicks(5);
		context.takeScreenshot("phase7d-star-from-space");
		context.runOnClient(mc -> dev.outercraft.client.render.StarGlare.hiddenForTests = false);
		server.runOnServer(s -> {
			ServerPlayer player = s.getPlayerList().getPlayers().get(0);
			player.setGameMode(wasMode);
			player.teleportTo(player.level(), stoodAt[0], stoodAt[1], stoodAt[2], java.util.Set.of(), 0, 0, true);
		});
		context.waitTicks(40);

		// Down through the lava: out of the gateway's underside.
		server.runOnServer(s -> {
			ServerPlayer player = s.getPlayerList().getPlayers().get(0);
			player.teleportTo(player.level(), player.getX() + 0.0, dev.outercraft.worldgen.StarGround.SEA - dev.outercraft.worldgen.StarGround.DIVE - 0.5, player.getZ(),
					java.util.Set.of(), 0, 0, true);
		});
		context.waitTicks(30);
		String dove = server.computeOnServer(s -> {
			ServerPlayer player = s.getPlayerList().getPlayers().get(0);
			return player.level().dimension().identifier().getPath() + " " + Math.round(player.position().distanceTo(new net.minecraft.world.phys.Vec3(gate.x, gate.y, gate.z)))
					+ " from home's gateway";
		});
		OuterCraft.LOGGER.info("  down through Lantern's sea: {}", dove);
		check(dove.startsWith("the_nether") && Integer.parseInt(dove.split(" ")[1]) < gateRadius + 12, "diving through a star should come out of its gateway: " + dove);

		server.runOnServer(s -> {
			ServerPlayer player = s.getPlayerList().getPlayers().get(0);
			player.teleportTo(s.overworld(), home.x, home.y, home.z, java.util.Set.of(), 0, 0, true);
		});
		context.runOnClient(mc -> mc.options.renderDistance().set(renderDistance));
		context.waitTicks(40);

		// No Nether portals: a frame of obsidian, set alight, stays a frame with fire in it.
		String lit = server.computeOnServer(s -> {
			net.minecraft.server.level.ServerLevel level = s.overworld();
			net.minecraft.core.BlockPos base = net.minecraft.core.BlockPos.containing(home.x + 3, home.y + 1, home.z + 3);

			for (int x = 0; x < 4; x++) {
				for (int y = 0; y < 5; y++) {
					boolean frame = x == 0 || x == 3 || y == 0 || y == 4;
					level.setBlockAndUpdate(base.offset(x, y, 0), frame ? net.minecraft.world.level.block.Blocks.OBSIDIAN.defaultBlockState()
							: net.minecraft.world.level.block.Blocks.AIR.defaultBlockState());
				}
			}

			level.setBlockAndUpdate(base.offset(1, 1, 0), net.minecraft.world.level.block.Blocks.FIRE.defaultBlockState());
			String inside = net.minecraft.core.registries.BuiltInRegistries.BLOCK.getKey(level.getBlockState(base.offset(1, 2, 0)).getBlock()).getPath();

			for (int x = 0; x < 4; x++) {
				for (int y = 0; y < 5; y++) {
					level.setBlockAndUpdate(base.offset(x, y, 0), net.minecraft.world.level.block.Blocks.AIR.defaultBlockState());
				}
			}

			return inside;
		});
		OuterCraft.LOGGER.info("  an obsidian frame set alight holds: {}", lit);
		check(!lit.equals("nether_portal"), "an obsidian frame should not light into a Nether portal");

		checkBlackHole(context, server);
	}

	/**
	 * Phase 7e: the black hole at the galaxy's center, in the band past the farthest gateway toward the center. Drawn
	 * from far off and near, with the islands kept clear round it; it pulls a player in, and past its horizon they die.
	 */
	private static void checkBlackHole(ClientGameTestContext context, TestServerContext server) {
		dev.outercraft.nether.NetherGateways gateways = dev.outercraft.nether.NetherGateways.of(dev.outercraft.universe.Universe.layout());
		org.joml.Vector3dc hole = gateways.blackHole();
		org.joml.Vector3d home = gateways.place(0, new org.joml.Vector3d());
		org.joml.Vector3d back = new org.joml.Vector3d(home.x - hole.x(), 0, home.z - hole.z()).normalize();
		float yaw = (float) Math.toDegrees(Math.atan2(back.x, -back.z));
		OuterCraft.LOGGER.info("  the black hole at {} {} {}, {} blocks from home's gateway", Math.round(hole.x()), Math.round(hole.y()), Math.round(hole.z()),
				Math.round(Math.hypot(hole.x() - home.x, hole.z() - home.z)));

		java.util.List<String> seen = new java.util.ArrayList<>();

		for (double off : new double[] {900, 120, 60}) {
			// Held still there in creative, to look.
			command(server, "gamemode creative @p");
			netherLaunch(server, hole.x() + back.x * off, hole.y() + 4, hole.z() + back.z * off, 0, 0, 0, 0);

			// Held there: near it its pull (real gravity, 2026-12-16) would soon have one in, flying or not.
			for (int held = 0; held < (off > 500 ? 80 : 40); held += 4) {
				context.waitTicks(4);
				netherLaunch(server, hole.x() + back.x * off, hole.y() + 4, hole.z() + back.z * off, 0, 0, 0, 0);
			}

			context.waitTicks(2);
			context.runOnClient(mc -> {
				mc.player.getAbilities().flying = true;
				mc.player.setDeltaMovement(0, 0, 0);
				mc.player.setYRot(yaw);
				mc.player.setXRot(off < 100 ? 6 : 1);
			});
			context.waitTicks(5);
			seen.add(context.computeOnClient(mc -> Math.round(off) + " off: drawn " + dev.outercraft.client.nether.BlackHoleRenderer.drawnLastFrame + " at "
					+ Math.round(dev.outercraft.client.nether.BlackHoleRenderer.distance)));
			context.takeScreenshot("phase7e-black-hole-" + Math.round(off));
		}

		int inClearing = server.computeOnServer(s -> {
			net.minecraft.server.level.ServerLevel nether = s.getLevel(net.minecraft.world.level.Level.NETHER);
			int blocks = 0, r = 60;

			for (int x = -r; x <= r; x += 2) {
				for (int y = -r; y <= r; y += 2) {
					for (int z = -r; z <= r; z += 2) {
						if (x * x + y * y + z * z <= r * r && !nether.getBlockState(net.minecraft.core.BlockPos.containing(hole.x() + x, hole.y() + y, hole.z() + z)).isAir()) {
							blocks++;
						}
					}
				}
			}

			return blocks;
		});

		// A block put in the band near it, however lone, is torn up into it too (2026-12-19), the player held nearby.
		net.minecraft.core.BlockPos lone = net.minecraft.core.BlockPos.containing(hole.x() + back.x * 90, hole.y() + 3, hole.z() + back.z * 90);
		server.runOnServer(s -> s.getLevel(net.minecraft.world.level.Level.NETHER).setBlockAndUpdate(lone, net.minecraft.world.level.block.Blocks.COBBLESTONE.defaultBlockState()));
		String loneGone = "still there";

		for (int held = 0; held < 200; held += 4) {
			netherLaunch(server, hole.x() + back.x * 120, hole.y() + 4, hole.z() + back.z * 120, 0, 0, 0, 0);
			context.waitTicks(4);

			if (server.computeOnServer(s -> s.getLevel(net.minecraft.world.level.Level.NETHER).getBlockState(lone).isAir())) {
				loneGone = "torn up after " + (held + 4) + " ticks";
				break;
			}
		}

		OuterCraft.LOGGER.info("  a block put in the band 90 blocks from the black hole: {}", loneGone);
		check(loneGone.startsWith("torn"), "a block put in the band near the black hole should be torn up into it: " + loneGone);

		// Far off, 450 blocks: a slow drift toward it.
		command(server, "gamemode survival @p");
		netherLaunch(server, hole.x() + back.x * 450, hole.y(), hole.z() + back.z * 450, 0, 0, 0, 0);
		context.waitTicks(20);
		double farFrom = server.computeOnServer(s -> hole.distance(s.getPlayerList().getPlayers().get(0).position().x, s.getPlayerList().getPlayers().get(0).position().y + 0.9,
				s.getPlayerList().getPlayers().get(0).position().z));
		context.waitTicks(100);
		double farTo = server.computeOnServer(s -> hole.distance(s.getPlayerList().getPlayers().get(0).position().x, s.getPlayerList().getPlayers().get(0).position().y + 0.9,
				s.getPlayerList().getPlayers().get(0).position().z));

		// On the floor's ground under it: its jet burns a channel down through the ground, and blocks are torn up into it.
		command(server, "gamemode creative @p");
		double nowTicks = server.computeOnServer(s -> (double) s.getLevel(net.minecraft.world.level.Level.NETHER).getGameTime());
		org.joml.Vector3d under = dev.outercraft.nether.NetherLayers.toMap(dev.outercraft.nether.NetherLayers.Layer.FLOOR, hole.x(), hole.y(), hole.z(), nowTicks, new org.joml.Vector3d());
		netherLaunch(server, under.x + 70, 168, under.z, 0, 0, 0, 0);
		context.waitTicks(5);
		context.runOnClient(mc -> {
			mc.player.getAbilities().flying = true;
			mc.player.setDeltaMovement(0, 0, 0);
			mc.player.setYRot(90);
			mc.player.setXRot(-25);
		});
		context.waitTicks(240);
		context.runOnClient(mc -> mc.player.setDeltaMovement(0, 0, 0));
		context.takeScreenshot("phase7e-black-hole-from-the-floor");
		context.runOnClient(mc -> mc.player.setXRot(35));
		context.waitTicks(5);
		context.takeScreenshot("phase7e-black-hole-jet-burning-the-floor");
		String ground = server.computeOnServer(s -> {
			net.minecraft.server.level.ServerLevel nether = s.getLevel(net.minecraft.world.level.Level.NETHER);
			double t0 = nether.getGameTime();
			org.joml.Vector3d down = new org.joml.Vector3d(dev.outercraft.nether.BlackHole.JET_AXIS).negate();
			org.joml.Vector3d at = new org.joml.Vector3d(), map = new org.joml.Vector3d();
			int onJet = 0, beside = 0, torn = 0;

			for (double t = 60; t < 230; t += 1) {
				at.set(down).mul(t).add(hole);
				dev.outercraft.nether.NetherLayers.toMap(dev.outercraft.nether.NetherLayers.Layer.FLOOR, at.x, at.y, at.z, t0, map);

				if (map.y < 6 || map.y >= dev.outercraft.nether.NetherLayers.FLOOR_TOP) {
					continue;
				}

				net.minecraft.world.level.block.state.BlockState on = nether.getBlockState(net.minecraft.core.BlockPos.containing(map.x, map.y, map.z));
				net.minecraft.world.level.block.state.BlockState off = nether.getBlockState(net.minecraft.core.BlockPos.containing(map.x, map.y, map.z + 12));
				onJet += !on.isAir() && on.getFluidState().isEmpty() ? 1 : 0;
				beside += !off.isAir() && off.getFluidState().isEmpty() ? 1 : 0;
			}

			for (net.minecraft.world.entity.Entity e : nether.getAllEntities()) {
				if (e instanceof net.minecraft.world.entity.item.FallingBlockEntity) {
					torn++;
				}
			}

			return onJet + " solid on the jet, " + beside + " beside it, " + torn + " torn blocks flying";
		});

		// Let go 100 blocks off, in survival: pulled in, ever faster (real gravity, 2026-12-16), and killed at the horizon,
		// whatever one wears.
		command(server, "gamemode survival @p");
		netherLaunch(server, hole.x() + back.x * 100, hole.y(), hole.z() + back.z * 100, 0, 0, 0, 0);
		context.waitTicks(5);
		double[] fall = {Double.NaN, Double.NaN, -1};

		for (int t = 0; t < 600; t += 5) {
			context.waitTicks(5);
			double[] now = server.computeOnServer(s -> {
				ServerPlayer player = s.getPlayerList().getPlayers().get(0);
				return new double[] {hole.distance(player.getX(), player.getY() + player.getBbHeight() / 2, player.getZ()), player.isDeadOrDying() ? 1 : 0};
			});

			if (t == 20) {
				fall[0] = now[0];
			}

			if (now[1] > 0) {
				fall[2] = t;

				if (Double.isNaN(fall[0])) {
					fall[0] = 0;
				}

				break;
			}

			fall[1] = now[0];
		}

		String killedBy = server.computeOnServer(s -> {
			ServerPlayer player = s.getPlayerList().getPlayers().get(0);
			return player.getLastDamageSource() == null ? "nothing" : player.getLastDamageSource().getMsgId();
		});
		OuterCraft.LOGGER.info("  black hole: {}; {} blocks in its clearing; 450 off, drifted from {} to {} in 5 seconds; under it, {}; let go 100 off, {} off after a second, {} just before; dead after {} ticks, by {}",
				seen, inClearing, farFrom, farTo, ground, fall[0], fall[1], fall[2], killedBy);
		check(farTo < farFrom - 0.2, "the black hole should pull from far off, slowly: " + farFrom + " to " + farTo + " in 5 seconds");
		int[] numbers = java.util.Arrays.stream(ground.replaceAll("[^0-9 ]", " ").trim().split(" +")).mapToInt(Integer::parseInt).toArray();
		check(numbers[0] <= 2 && numbers[1] > 10, "the black hole's jet should burn through the floor's ground: " + ground);
		check(numbers[2] > 0, "the black hole should tear blocks up off the floor and roof: " + ground);
		check(seen.stream().allMatch(line -> line.contains("drawn true")), "the black hole should be drawn from far off and near: " + seen);
		check(inClearing == 0, "islands should keep clear round the black hole: " + inClearing + " blocks");
		check(fall[0] < 97, "the black hole should pull a player in: " + fall[0] + " after a second");
		check(fall[2] > 0 && killedBy.equals("outercraft.black_hole"), "the black hole should kill a player at its horizon: dead after " + fall[2] + " ticks, by " + killedBy);

		context.runOnClient(mc -> mc.player.respawn());
		context.waitTicks(40);
		command(server, "gamemode creative @p");
	}

	/**
	 * The client player's view's up in the Nether, in the space the layers slide through (the roof's map is upside
	 * down in it), so it can be compared across layers.
	 */
	private static double[] netherUp(net.minecraft.client.Minecraft mc) {
		org.joml.Quaternionf view = dev.outercraft.physics.Orientation.cameraRotation(mc.player.getYRot(), mc.player.getXRot(), new org.joml.Quaternionf())
				.premul(dev.outercraft.client.view.PlayerOrientation.tilt(new org.joml.Quaternionf()));
		org.joml.Vector3f up = dev.outercraft.physics.Orientation.upOf(view, new org.joml.Vector3f());
		boolean roof = dev.outercraft.nether.NetherLayers.layerAt(mc.player.getZ()) == dev.outercraft.nether.NetherLayers.Layer.ROOF;
		return new double[] {up.x, roof ? -up.y : up.y, roof ? -up.z : up.z};
	}

	/**
	 * Follows the client player's view every tick until they are in {@code into} (and, unless that is the band, on
	 * its ground for 10 ticks): the most it turned in a tick (degrees), how far in all, how far on the tick of the
	 * crossing, and whether it is tilted at the end (1) or not (0).
	 */
	private static double[] netherSwing(ClientGameTestContext context, dev.outercraft.nether.NetherLayers.Layer into) {
		double most = 0, total = 0, atEdge = 0;
		double[] last = context.computeOnClient(OuterCraftClientGameTest::netherUp);
		dev.outercraft.nether.NetherLayers.Layer was = context.computeOnClient(mc -> dev.outercraft.nether.NetherLayers.layerAt(mc.player.getZ()));
		int grounded = 0;

		for (int tick = 0; tick < 600; tick++) {
			context.waitTicks(1);
			double[] up = context.computeOnClient(OuterCraftClientGameTest::netherUp);
			dev.outercraft.nether.NetherLayers.Layer layer = context.computeOnClient(mc -> dev.outercraft.nether.NetherLayers.layerAt(mc.player.getZ()));
			double step = Math.toDegrees(Math.acos(Math.clamp(up[0] * last[0] + up[1] * last[1] + up[2] * last[2], -1, 1)));
			most = Math.max(most, step);
			total += step;

			if (layer != was) {
				atEdge = step;
			}

			last = up;
			was = layer;

			if (layer == into) {
				if (into == dev.outercraft.nether.NetherLayers.Layer.BAND) {
					break;
				}

				grounded = context.computeOnClient(mc -> mc.player.onGround()) ? grounded + 1 : 0;

				if (grounded >= 10) {
					break;
				}
			}
		}

		return new double[] {most, total, atEdge, context.computeOnClient(mc -> dev.outercraft.client.view.PlayerOrientation.isTilted()) ? 1 : 0};
	}

	/** Puts the player in the Nether at a place in its map, moving so, looking at a pitch. */
	private static void netherLaunch(TestServerContext server, double x, double y, double z, double vx, double vy, double vz, float pitch) {
		server.runOnServer(s -> {
			ServerPlayer player = s.getPlayerList().getPlayers().get(0);
			player.getAbilities().flying = false;
			player.onUpdateAbilities();
			player.teleportTo(s.getLevel(net.minecraft.world.level.Level.NETHER), x, y, z, java.util.Set.of(), 0, pitch, true);
			player.setDeltaMovement(vx, vy, vz);
			player.connection.send(new net.minecraft.network.protocol.game.ClientboundSetEntityMotionPacket(player));
		});
	}

	private static void checkInterstellar(ClientGameTestContext context, TestServerContext server, TestServerConnection connection, Universe universe) {
		dev.outercraft.universe.Interstellar map = server.computeOnServer(s -> dev.outercraft.universe.Interstellar.of(universe));
		BodySpec lantern = universe.star();
		double edge = dev.outercraft.universe.Universe.layout().geometry().spaceRadius();
		org.joml.Vector3d outward = new org.joml.Vector3d(0.6, 0.2, -0.77).normalize();
		net.minecraft.world.phys.Vec3 back = new net.minecraft.world.phys.Vec3(-outward.x, -outward.y, -outward.z);
		net.minecraft.world.phys.Vec3 ahead = new net.minecraft.world.phys.Vec3(outward.x, outward.y, outward.z);
		org.joml.Vector3d place = map.place(0, new org.joml.Vector3d());

		// Near Lantern, 4 of its half-widths from its middle, its ground coming out from behind its shine (2026-12-19).
		org.joml.Vector3d near = lantern.spaceTransform().bodyToPlot(new org.joml.Vector3d(outward).mul(4 * lantern.halfWidth()), new org.joml.Vector3d());
		launch(server, near.x, near.y, near.z, 0, 0, 0);
		context.waitTicks(40);
		context.runOnClient(mc -> aim(mc, back));
		context.waitTicks(5);
		float nearShine = context.computeOnClient(mc -> dev.outercraft.client.render.DistantBodies.starShine);
		context.takeScreenshot("phase8-lantern-near-shine");

		// Just inside the edge, at rest, looking back at Lantern.
		org.joml.Vector3d inside = lantern.spaceTransform().bodyToPlot(new org.joml.Vector3d(outward).mul(edge - 12), new org.joml.Vector3d());
		launch(server, inside.x, inside.y, inside.z, 0, 0, 0);
		context.waitTicks(3);
		context.runOnClient(mc -> {
			aim(mc, back);
			mc.gui.hud.getChat().clearMessages(false);
		});
		context.waitFor(mc -> dev.outercraft.client.render.GalaxySky.starsPlaced > 0, 600);
		context.waitTicks(20);
		context.runOnClient(mc -> aim(mc, back));
		context.waitTicks(3);
		double insideAngle = context.computeOnClient(mc -> dev.outercraft.client.render.DistantBodies.STAR_SIZES.getOrDefault(0, 0.0));
		float farShine = context.computeOnClient(mc -> dev.outercraft.client.render.DistantBodies.starShine);
		context.takeScreenshot("phase7c-lantern-just-inside");
		OuterCraft.LOGGER.info("Lantern's shine over its ground: {} from 4 half-widths off, {} from the system's edge", nearShine, farShine);
		check(nearShine > 0.05f && nearShine < 0.95f, "near a star its ground should be coming out from behind its shine: " + nearShine);
		check(farShine > 0.999f, "from afar a star's shine should hide its ground: " + farShine);

		// Drifting outward at 3 blocks a tick, still looking back: out, just past the edge, as fast and the same way.
		launch(server, inside.x, inside.y, inside.z, outward.x * 3, outward.y * 3, outward.z * 3);
		context.waitTick();
		context.runOnClient(mc -> aim(mc, back));
		context.waitFor(mc -> dev.outercraft.client.ClientSystem.interstellar(), 100);
		context.waitTicks(2);
		double outsideAngle = context.computeOnClient(mc -> dev.outercraft.client.render.DistantBodies.STAR_SIZES.getOrDefault(0, 0.0));
		int systems = context.computeOnClient(mc -> dev.outercraft.client.render.DistantBodies.systemsDrawn);
		context.takeScreenshot("phase7c-lantern-just-outside");
		org.joml.Vector3d at = context.computeOnClient(mc -> new org.joml.Vector3d(mc.player.getX(), mc.player.getY(), mc.player.getZ()));
		net.minecraft.world.phys.Vec3 velocity = context.computeOnClient(mc -> mc.player.getDeltaMovement());
		org.joml.Vector3d away = new org.joml.Vector3d(at).sub(place);
		String readout = context.computeOnClient(mc -> dev.outercraft.client.render.InterstellarStars.readout);
		OuterCraft.LOGGER.info("Out of home's system: {} blocks from Lantern's place ({} degrees off the way out), {} blocks a tick; Lantern {} radians across inside, {} outside; {} systems drawn; \"{}\"",
				Math.round(away.length() * 100) / 100.0, Math.round(Math.toDegrees(away.angle(outward)) * 100) / 100.0, velocity.length(), insideAngle, outsideAngle, systems, readout);
		check(away.length() > edge && away.length() < edge + 30 && away.angle(outward) < Math.toRadians(0.1),
				"leaving home's system should come out just past Lantern's edge, the way one left: " + away.length() + " blocks, " + Math.toDegrees(away.angle(outward)) + " degrees off");
		check(Math.abs(velocity.length() - 3) < 0.01 && velocity.normalize().dot(ahead) > 0.9999, "leaving should keep one's speed and heading: " + velocity);
		check(insideAngle > 0 && Math.abs(outsideAngle / insideAngle - 1) < 0.03, "Lantern should look the same just inside and just outside: " + insideAngle + " and " + outsideAngle);
		check(systems >= 1, "out there, Lantern's system should be drawn");
		check(readout.startsWith(map.galaxy().name(0) + ","), "the readout should name Lantern, in one's sights: " + readout);
		check(server.computeOnServer(s -> {
			ServerPlayer player = s.getPlayerList().getPlayers().get(0);
			return dev.outercraft.universe.Interstellar.isIn(player.getX(), player.getY(), player.getZ()) && map.within(player.getX(), player.getY(), player.getZ()) < 0;
		}), "the server should have the player out between the stars too");

		// Coasting: nothing out there speeds one up or slows one down.
		context.waitTicks(40);
		double coasting = context.computeOnClient(mc -> mc.player.getDeltaMovement().length());
		check(Math.abs(coasting - 3) < 1e-3, "out there one should coast on at the same speed: " + coasting);

		// The stars glide as one goes: at 500 blocks a tick, none shifts far from where it was worked out, and they are worked out again as one goes.
		org.joml.Vector3d coastFrom = context.computeOnClient(mc -> new org.joml.Vector3d(mc.player.getX(), mc.player.getY(), mc.player.getZ()));
		launch(server, coastFrom.x, coastFrom.y, coastFrom.z, outward.x * 500, outward.y * 500, outward.z * 500);
		context.waitTicks(5);
		context.runOnClient(mc -> mc.gui.hud.getChat().clearMessages(false));
		context.runOnClient(mc -> {
			dev.outercraft.client.render.GalaxySky.mostShift = 0;
			dev.outercraft.client.render.GalaxySky.bakes = 0;
			aim(mc, ahead);
		});
		context.waitTicks(60);
		double mostShift = context.computeOnClient(mc -> dev.outercraft.client.render.GalaxySky.mostShift);
		int bakes = context.computeOnClient(mc -> dev.outercraft.client.render.GalaxySky.bakes);
		OuterCraft.LOGGER.info("  at 500 blocks a tick for 3 seconds: the stars worked out {} times, none shifted more than {} radians between", bakes, mostShift);
		check(bakes >= 3 && mostShift > 0 && mostShift < 0.006, "the stars should glide, worked out again before any is a cell off: " + bakes + " times, " + mostShift + " radians");

		// Far below the world's blocks between the stars (Phase 7c.3: the whole height is space there), nothing hurts; out past the
		// galaxy's black hole's pull (2,000,000 blocks since 7f.1), nothing pulls either.
		org.joml.Vector3d stopAt = context.computeOnClient(mc -> new org.joml.Vector3d(mc.player.getX(), mc.player.getY(), mc.player.getZ()));
		check(map.within(-1_600_000, -50_000, -1_600_000) < 0, "no star's sphere should be so near the world's blocks");
		launch(server, -1_600_000, -50_000, -1_600_000, 0, 0, 0);
		command(server, "gamemode survival @p");
		context.waitTicks(10);
		float healthBefore = server.computeOnServer(s -> s.getPlayerList().getPlayers().get(0).getHealth());
		context.waitTicks(60);
		float healthAfter = server.computeOnServer(s -> s.getPlayerList().getPlayers().get(0).getHealth());
		double belowAt = server.computeOnServer(s -> s.getPlayerList().getPlayers().get(0).getY());
		command(server, "gamemode creative @p");
		OuterCraft.LOGGER.info("  50,000 blocks below the world between the stars: health {} then {}, at y {}", healthBefore, healthAfter, belowAt);
		check(healthAfter >= healthBefore && Math.abs(belowAt + 50_000) < 2, "far below the world between the stars, nothing should hurt or pull: " + healthBefore + " then "
				+ healthAfter + " at y " + belowAt);

		// A Thruster pushes ahead, and with attack held, back; both burn fuel.
		launch(server, stopAt.x, stopAt.y, stopAt.z, 0, 0, 0);
		command(server, "gamemode survival @p");
		server.runOnServer(s -> s.getPlayerList().getPlayers().get(0).setItemInHand(net.minecraft.world.InteractionHand.MAIN_HAND, dev.outercraft.item.ThrusterItem.full(4)));
		context.waitTicks(10);
		context.runOnClient(mc -> aim(mc, ahead));
		context.getInput().holdKey(options -> options.keyUse);
		context.waitTicks(40);
		context.getInput().releaseKey(options -> options.keyUse);
		context.waitTicks(2);
		double pushed = context.computeOnClient(mc -> mc.player.getDeltaMovement().dot(ahead));
		context.getInput().holdKey(options -> options.keyAttack);
		context.waitTicks(20);
		boolean reversed = context.computeOnClient(mc -> dev.outercraft.client.pack.ReverseThrustControl.firing);
		context.getInput().releaseKey(options -> options.keyAttack);
		context.waitTicks(5);
		double slowed = context.computeOnClient(mc -> mc.player.getDeltaMovement().dot(ahead));
		int fuelLeft = server.computeOnServer(s -> dev.outercraft.item.ThrusterItem.fuel(s.getPlayerList().getPlayers().get(0).getMainHandItem()));
		int burned = dev.outercraft.item.ThrusterItem.capacity(4) - fuelLeft;
		command(server, "gamemode creative @p");
		OuterCraft.LOGGER.info("  a tier IV Thruster: {} blocks a tick after 2 seconds ahead, {} after 1 second in reverse; {} ticks of fuel burned", pushed, slowed, burned);
		check(Math.abs(pushed - 0.2 * 40) < 0.8, "two seconds of a tier IV Thruster should make 8 blocks a tick: " + pushed);
		check(reversed && Math.abs(pushed - slowed - 0.2 * 20) < 0.6, "a second in reverse should take 4 blocks a tick off: " + pushed + " then " + slowed);
		check(burned >= 55 && burned <= 66, "both ways should burn fuel, a tick a tick: " + burned);

		// The galaxy's core from between the stars.
		org.joml.Vector3d core = map.galaxy().toSpace().transform(map.galaxy().home().position(new org.joml.Vector3d()).negate().normalize(), new org.joml.Vector3d());
		context.runOnClient(mc -> aim(mc, new net.minecraft.world.phys.Vec3(core.x, core.y, core.z)));
		context.waitTicks(3);
		context.takeScreenshot("phase7c-galaxy-core-from-between-the-stars");

		// To the nearest neighbor, fast: some 25 seconds' flight at a steady speed, aimed at it.
		int neighbor = -1;
		double nearest = Double.POSITIVE_INFINITY;

		for (int i = 1; i < map.count(); i++) {
			double d = map.place(i, new org.joml.Vector3d()).distance(place);

			if (map.reachable(i) && d < nearest) {
				nearest = d;
				neighbor = i;
			}
		}

		int n = neighbor;
		String name = map.galaxy().name(n);
		org.joml.Vector3d there = map.place(n, new org.joml.Vector3d());
		org.joml.Vector3d start = context.computeOnClient(mc -> new org.joml.Vector3d(mc.player.getX(), mc.player.getY(), mc.player.getZ()));
		org.joml.Vector3d toThere = new org.joml.Vector3d(there).sub(start);
		double speed = (toThere.length() - edge) / 500;
		toThere.normalize();
		launch(server, start.x, start.y, start.z, toThere.x * speed, toThere.y * speed, toThere.z * speed);
		context.waitTick();
		context.runOnClient(mc -> aim(mc, new net.minecraft.world.phys.Vec3(toThere.x, toThere.y, toThere.z)));
		int chunksBefore = server.computeOnServer(s -> s.overworld().getChunkSource().getLoadedChunksCount());
		long started = System.nanoTime();
		int ticks = 0;
		boolean approached = false;
		double lastOutAngle = 0, lastOutDistance = 0;

		while (ticks < 800 && !context.computeOnClient(mc -> !dev.outercraft.client.ClientSystem.interstellar() && dev.outercraft.client.ClientSystem.current().system() == n)) {
			double[] state = context.computeOnClient(mc -> new double[] {there.distance(mc.player.getX(), mc.player.getY(), mc.player.getZ()),
					dev.outercraft.client.render.DistantBodies.STAR_SIZES.getOrDefault(n, 0.0)});

			if (!approached && state[0] < 2 * edge) {
				approached = true;
				context.takeScreenshot("phase7c-" + name.toLowerCase(java.util.Locale.ROOT) + "-approaching");
			}

			lastOutDistance = state[0];
			lastOutAngle = state[1];
			context.waitTick();
			ticks++;
		}

		double millisPerTick = (System.nanoTime() - started) / 1e6 / Math.max(ticks, 1);
		double serverTick = server.computeOnServer(s -> s.getAverageTickTimeNanos() / 1e6);
		int chunksAfter = server.computeOnServer(s -> s.overworld().getChunkSource().getLoadedChunksCount());
		double inAngle = context.computeOnClient(mc -> dev.outercraft.client.render.DistantBodies.STAR_SIZES.getOrDefault(n, 0.0));
		double inSpeed = context.computeOnClient(mc -> mc.player.getDeltaMovement().length());
		Universe system = server.computeOnServer(s -> universe.systemFor(n));
		BodySpec star = system.star();
		double inAt = context.computeOnClient(mc -> star.spaceTransform().plotToBody(new org.joml.Vector3d(mc.player.getX(), mc.player.getY(), mc.player.getZ()), new org.joml.Vector3d())
				.length());
		// Stopped there, to look about.
		org.joml.Vector3d arrived = context.computeOnClient(mc -> new org.joml.Vector3d(mc.player.getX(), mc.player.getY(), mc.player.getZ()));
		launch(server, arrived.x, arrived.y, arrived.z, 0, 0, 0);
		boolean serverAgrees = false;

		for (int i = 0; i < 20 && !serverAgrees; i++) {
			context.waitTick();
			serverAgrees = server.computeOnServer(s -> {
				ServerPlayer player = s.getPlayerList().getPlayers().get(0);
				return map.within(player.getX(), player.getY(), player.getZ()) == n
						&& star.spaceTransform().plotToBody(new org.joml.Vector3d(player.getX(), player.getY(), player.getZ()), new org.joml.Vector3d()).length() < edge;
			});
		}

		check(serverAgrees, "the server should have the player in " + name + "'s system too");
		// The star's size goes as one over the distance: out at lastOutDistance, in at inAt.
		double expected = lastOutAngle * lastOutDistance / inAt;
		OuterCraft.LOGGER.info("Flew to {} ({} blocks off) at {} blocks a tick in {} ticks, {} ms a tick (the server {} ms), chunks loaded {} then {}; in {} blocks from {} (edge {}) at {} blocks a tick, drawn {} radians across, expected {}",
				name, Math.round(nearest), Math.round(speed), ticks, Math.round(millisPerTick), Math.round(serverTick * 10) / 10.0, chunksBefore, chunksAfter, Math.round(inAt),
				star.name(), Math.round(edge), Math.round(inSpeed * 100) / 100.0, inAngle, expected);
		check(ticks < 600, "flying to " + name + " should take some 25 seconds: " + ticks + " ticks");
		check(inAt < edge && inAt > edge - 2 * speed - 10, "coming in should be just inside " + name + "'s edge: " + inAt);
		check(Math.abs(inSpeed / speed - 1) < 0.01, "coming in should keep one's speed: " + inSpeed + " against " + speed);
		check(Math.abs(inAngle / expected - 1) < 0.05, name + "'s star should look the same coming in as just before: " + inAngle + " against " + expected);
		check(millisPerTick < 80, "the frames should keep up flying between the stars: " + millisPerTick + " ms a tick");
		check(serverTick < 50, "the server should keep up flying between the stars: " + serverTick + " ms a tick");
		check(chunksAfter <= chunksBefore + 64, "flying between the stars should not make chunks on the way: " + chunksBefore + " then " + chunksAfter);
		server.runOnServer(OuterCraftClientGameTest::letPlayerHover);
		context.runOnClient(mc -> {
			org.joml.Vector3d toStar = star.spaceTransform().bodyToPlot(new org.joml.Vector3d(), new org.joml.Vector3d()).sub(mc.player.getX(), mc.player.getY(), mc.player.getZ());
			aim(mc, new net.minecraft.world.phys.Vec3(toStar.x, toStar.y, toStar.z).normalize());
			mc.gui.hud.getChat().clearMessages(false);
		});
		context.waitTicks(20);
		context.takeScreenshot("phase7c-into-" + name.toLowerCase(java.util.Locale.ROOT));

		// Anything but a player is still held at the edge.
		checkEdgeHolds(context, server, star);
		checkNeighborsSteady(context, server, connection, map);
		checkGalacticCenter(context, server, map);
		command(server, "execute as @p run oc go home");
		context.waitFor(mc -> dev.outercraft.client.ClientSystem.current().isHome() && !dev.outercraft.client.ClientSystem.interstellar(), 300);
		settle(context, connection);
	}

	/**
	 * The black hole at the galaxy's center between the stars (Phase 7e), at the world's middle (Phase 7c.4): drawn from
	 * out there, its light bent; near it time runs slower, so one moves that much slower; and past its horizon one dies.
	 */
	private static void checkGalacticCenter(ClientGameTestContext context, TestServerContext server, dev.outercraft.universe.Interstellar map) {
		org.joml.Vector3dc hole = map.blackHole();
		org.joml.Vector3d out = map.place(0, new org.joml.Vector3d()).sub(hole).normalize();
		net.minecraft.world.phys.Vec3 toward = new net.minecraft.world.phys.Vec3(-out.x, -out.y, -out.z);
		java.util.List<String> seen = new java.util.ArrayList<>();

		for (double off : new double[] {2_000_000, 400_000, 40_000}) {
			double rho = off;
			launch(server, hole.x() + out.x * rho, hole.y() + out.y * rho - 0.9, hole.z() + out.z * rho, 0, 0, 0);
			context.waitFor(mc -> dev.outercraft.client.ClientSystem.interstellar() && Math.abs(dev.outercraft.client.nether.BlackHoleRenderer.distance - off) < off * 0.01, 200);
			context.runOnClient(mc -> aim(mc, toward));
			context.waitTicks(30);
			context.runOnClient(mc -> aim(mc, toward));
			context.waitTicks(3);
			String line = context.computeOnClient(mc -> String.format(java.util.Locale.ROOT, "%.0f as seen: drawn %s, bent %s (Einstein radius %.4f), sky %.1f parsecs from the galaxy's center, \"%s\"", off,
					dev.outercraft.client.nether.BlackHoleRenderer.drawnLastFrame, dev.outercraft.client.nether.BlackHoleLens.bentLastFrame, dev.outercraft.client.nether.BlackHoleLens.einsteinRadius,
					dev.outercraft.client.ClientSystem.inGalaxy(mc.gameRenderer.mainCamera().position(), new org.joml.Vector3d()).length(), dev.outercraft.client.render.InterstellarStars.readout));
			seen.add(line);
			context.takeScreenshot("phase7e-galactic-center-" + (long) off);
		}

		// Time runs slower: 200,000 blocks off, moving 50 blocks a tick, one goes only time's share of that.
		double rho = 200_000, shrink = dev.outercraft.universe.GalacticCenter.timeRate(rho);
		launch(server, hole.x() + out.x * rho, hole.y() + out.y * rho - 0.9, hole.z() + out.z * rho, toward.x * 50, toward.y * 50, toward.z * 50);
		context.waitTicks(5);
		org.joml.Vector3d from = context.computeOnClient(mc -> new org.joml.Vector3d(mc.player.getX(), mc.player.getY(), mc.player.getZ()));
		context.waitTicks(40);
		org.joml.Vector3d to = context.computeOnClient(mc -> new org.joml.Vector3d(mc.player.getX(), mc.player.getY(), mc.player.getZ()));
		double speed = context.computeOnClient(mc -> mc.player.getDeltaMovement().length());
		// Pulled in all the while (the pull too only time's share a tick), so a little faster each tick.
		double gain = dev.outercraft.universe.GalacticCenter.pull(rho) * shrink;
		double went = to.distance(from), expected = shrink * (50 * 40 + gain * 40 * 40 / 2), expectedSpeed = 50 + gain * 45;

		// Within its horizon (asked for on 2026-12-17): the view goes on, bent; looking in, its singularity; looking out,
		// the universe behind. One falls on in, and dies at its singularity.
		double within = dev.outercraft.universe.GalacticCenter.HORIZON * 0.7;
		launch(server, hole.x() + out.x * within, hole.y() + out.y * within - 0.9, hole.z() + out.z * within, 0, 0, 0);
		context.waitFor(mc -> dev.outercraft.client.ClientSystem.interstellar() && dev.outercraft.client.nether.BlackHoleRenderer.distance < dev.outercraft.universe.GalacticCenter.HORIZON, 200);
		context.runOnClient(mc -> aim(mc, toward));
		context.waitTicks(2);
		boolean bentWithin = context.computeOnClient(mc -> dev.outercraft.client.nether.BlackHoleLens.bentLastFrame);
		double seenFrom = context.computeOnClient(mc -> dev.outercraft.client.nether.BlackHoleRenderer.distance);
		context.takeScreenshot("phase7e2-within-looking-in");
		context.runOnClient(mc -> aim(mc, toward.reverse()));
		context.waitTicks(2);
		context.takeScreenshot("phase7e2-within-looking-out");
		int fell = -1;

		for (int t = 0; t < 400; t += 5) {
			context.waitTicks(5);

			if (server.computeOnServer(s -> s.getPlayerList().getPlayers().get(0).isDeadOrDying())) {
				fell = t;
				break;
			}
		}

		OuterCraft.LOGGER.info("Within the galaxy's black hole's horizon, {} blocks from its middle: bent {}; fell to its singularity in {} ticks", Math.round(seenFrom), bentWithin, fell);
		check(bentWithin, "within its horizon, its light should still be bent");
		check(fell > 0, "within its horizon, one should fall on in to its singularity and die there, not at once: " + fell);
		context.runOnClient(mc -> mc.player.respawn());
		context.waitTicks(40);

		// Near its singularity, its tesseract filling the view.
		double deep = dev.outercraft.universe.GalacticCenter.HORIZON * 0.2;
		launch(server, hole.x() + out.x * deep, hole.y() + out.y * deep - 0.9, hole.z() + out.z * deep, 0, 0, 0);
		context.waitFor(mc -> dev.outercraft.client.ClientSystem.interstellar() && dev.outercraft.client.nether.BlackHoleRenderer.distance < deep * 1.2, 200);
		context.runOnClient(mc -> {
			aim(mc, toward);
			mc.gui.hud.getChat().clearMessages(false);
		});
		context.waitTicks(2);
		context.takeScreenshot("phase7e2-near-the-singularity");
		context.waitTicks(40);

		if (server.computeOnServer(s -> s.getPlayerList().getPlayers().get(0).isDeadOrDying())) {
			context.runOnClient(mc -> mc.player.respawn());
			context.waitTicks(40);
		}

		// Let go just past its horizon, in survival: pulled in and killed.
		command(server, "gamemode survival @p");
		double near = dev.outercraft.universe.GalacticCenter.HORIZON + 2500;
		launch(server, hole.x() + out.x * near, hole.y() + out.y * near - 0.9, hole.z() + out.z * near, 0, 0, 0);
		int dead = -1;

		for (int t = 0; t < 1200; t += 10) {
			context.waitTicks(10);

			if (server.computeOnServer(s -> s.getPlayerList().getPlayers().get(0).isDeadOrDying())) {
				dead = t;
				break;
			}
		}

		String killedBy = server.computeOnServer(s -> {
			ServerPlayer player = s.getPlayerList().getPlayers().get(0);
			return player.getLastDamageSource() == null ? "nothing" : player.getLastDamageSource().getMsgId();
		});
		OuterCraft.LOGGER.info("The galaxy's black hole at {}: {}; time running at {} 200,000 off, went {} blocks in 40 ticks at 50 a tick (expected {}), still {} a tick; let go {} off, dead after {} ticks by {}",
				hole, seen, shrink, went, expected, speed, dev.outercraft.universe.GalacticCenter.HORIZON + 2500, dead, killedBy);
		check(seen.stream().allMatch(line -> line.contains("drawn true")), "the galaxy's black hole should be drawn from out there: " + seen);
		check(seen.get(2).contains("bent true"), "near it, its light should be bent: " + seen.get(2));
		check(seen.stream().allMatch(line -> line.contains("The black hole at the galaxy's center")), "the readout should name the black hole: " + seen);
		double skyNear = Double.parseDouble(seen.get(2).replaceAll(".*sky ([0-9.]+) parsecs.*", "$1"));
		check(skyNear < 60, "near it, the sky should be seen from near the galaxy's center: " + seen.get(2));
		check(Math.abs(went / expected - 1) < 0.05 && Math.abs(speed / expectedSpeed - 1) < 0.05, "near it one should move only time's share of one's speed: went " + went + ", expected " + expected
				+ ", speed " + speed + ", expected " + expectedSpeed);
		check(dead >= 0 && killedBy.equals("outercraft.black_hole"), "the galaxy's black hole should kill at its singularity: dead after " + dead + " ticks by " + killedBy);
		context.runOnClient(mc -> mc.player.respawn());
		context.waitTicks(40);
		command(server, "gamemode creative @p");
	}

	/**
	 * A neighboring system seen from inside another (Phase 7c.3) is where it really is in the sky: from a planet's face and
	 * from its space alike (asked for on 2026-12-10: going over a face's edge or up into space moved it across the sky).
	 */
	private static void checkNeighborsSteady(ClientGameTestContext context, TestServerContext server, TestServerConnection connection,
			dev.outercraft.universe.Interstellar map) {
		// Two systems near enough that each is drawn from the other.
		int from = -1, to = -1;
		double reach = 3.5 * map.edge();

		for (int i = 1; i < map.count() && from < 0; i++) {
			org.joml.Vector3d p = map.place(i);
			int self = i;
			int[] found = {-1};
			map.near(p.x, p.y, p.z, reach, j -> {
				if (j != self && j != 0 && found[0] < 0 && map.place(j).distance(p) < reach) {
					found[0] = j;
				}
			});

			if (found[0] >= 0) {
				from = i;
				to = found[0];
			}
		}

		check(from > 0, "some two systems should be near enough to see each other");
		int a = from, b = to;
		String name = map.galaxy().name(a), other = map.galaxy().name(b);
		command(server, "execute as @p run oc go " + name);
		settle(context, connection);
		waitToLand(context, server, 400);
		context.waitFor(mc -> dev.outercraft.client.ClientSystem.current().system() == a && Universe.layout().known(b) != null, 200);
		context.waitTicks(20);
		double onFace = neighborOffBy(context, map, b, "phase7c3-" + other.toLowerCase(java.util.Locale.ROOT) + "-from-the-ground");
		Universe system = server.computeOnServer(s -> Universe.layout().systemFor(a));
		BodySpec planet = context.computeOnClient(mc -> dev.outercraft.client.ClientSystem.current().frameAt(mc.player.getX(), mc.player.getY(), mc.player.getZ()).body());
		org.joml.Vector3d up = planet.spaceTransform().bodyToPlot(new org.joml.Vector3d(0, planet.ceilingRadius() + 300, 0), new org.joml.Vector3d());
		launch(server, up.x, up.y, up.z, 0, 0, 0);
		server.runOnServer(OuterCraftClientGameTest::letPlayerHover);
		context.waitFor(mc -> isIn(mc.player.getX(), mc.player.getY(), mc.player.getZ(), planet.spaceFrame()), 200);
		context.waitTicks(20);
		double inSpace = neighborOffBy(context, map, b, "phase7c3-" + other.toLowerCase(java.util.Locale.ROOT) + "-from-space");
		OuterCraft.LOGGER.info("  {} seen from {}'s {} ({} blocks apart): drawn {} radians off from the ground, {} from space", other, name, planet.name(),
				Math.round(map.place(a).distance(map.place(b))), onFace, inSpace);
		check(onFace < 0.01 && inSpace < 0.01, other + " should be drawn where it is, from the ground and from space: " + onFace + " and " + inSpace + " radians off");
		check(system != null, name + "'s system should exist");
	}

	/** How far (radians) from where it is a system's star was last drawn, seen from the camera; looking at it, with a screenshot. */
	private static double neighborOffBy(ClientGameTestContext context, dev.outercraft.universe.Interstellar map, int system, String screenshot) {
		org.joml.Vector3d look = context.computeOnClient(mc -> expectedNeighbor(mc, map, system));
		context.runOnClient(mc -> {
			aim(mc, new net.minecraft.world.phys.Vec3(look.x, look.y, look.z));
			mc.gui.hud.getChat().clearMessages(false);
		});
		context.waitTicks(5);
		context.runOnClient(mc -> dev.outercraft.client.render.DistantBodies.REMOTE_STARS.clear());
		context.waitTicks(3);
		context.takeScreenshot(screenshot);
		return context.computeOnClient(mc -> {
			org.joml.Vector3d drawn = dev.outercraft.client.render.DistantBodies.REMOTE_STARS.get(system);
			return drawn == null ? Double.POSITIVE_INFINITY : drawn.angle(expectedNeighbor(mc, map, system));
		});
	}

	/** Which way a system's star is from the camera, in the camera's map's axes. */
	private static org.joml.Vector3d expectedNeighbor(net.minecraft.client.Minecraft mc, dev.outercraft.universe.Interstellar map, int system) {
		net.minecraft.world.phys.Vec3 camera = mc.gameRenderer.mainCamera().position();
		org.joml.Vector3d eye = dev.outercraft.client.ClientSystem.betweenStars(camera, new org.joml.Vector3d());
		dev.outercraft.universe.Frame frame = dev.outercraft.client.ClientSystem.current().frameAt(camera.x, camera.y, camera.z);
		double t = dev.outercraft.universe.UniverseClock.time(mc.level) + mc.getDeltaTracker().getGameTimeDeltaPartialTick(true);
		org.joml.Vector3d toward = map.place(system).sub(eye).normalize();
		return frame.directionFromSpace(toward, t, new org.joml.Vector3d());
	}

	/** Something thrown outward past a system's edge, at 30 blocks a second, is held at it (Phase 7b; players go on out from 7c). */
	private static void checkEdgeHolds(ClientGameTestContext context, TestServerContext server, BodySpec sun) {
		double edge = dev.outercraft.universe.Universe.layout().geometry().spaceRadius();
		org.joml.Vector3d near = sun.spaceTransform().bodyToPlot(new org.joml.Vector3d(edge - 60, 0, 0), new org.joml.Vector3d());
		org.joml.Vector3d beyond = sun.spaceTransform().bodyToPlot(new org.joml.Vector3d(edge + 20, 0, 0), new org.joml.Vector3d());
		launch(server, near.x, near.y, near.z, 0, 0, 0);
		server.runOnServer(OuterCraftClientGameTest::letPlayerHover);
		context.waitTicks(20);
		command(server, String.format(java.util.Locale.ROOT, "summon item %.1f %.1f %.1f {Item:{id:\"minecraft:cobblestone\",count:1},Motion:[1.5d,0d,0d],PickupDelay:32767,Tags:[\"oc_edge_test\"]}",
				beyond.x, beyond.y, beyond.z));
		context.waitTicks(60);
		double outAfter = server.computeOnServer(s -> s.overworld().getEntities(net.minecraft.world.entity.EntityTypes.ITEM, e -> e.entityTags().contains("oc_edge_test")).stream()
				.mapToDouble(e -> sun.spaceTransform().plotToBody(new org.joml.Vector3d(e.getX(), e.getY(), e.getZ()), new org.joml.Vector3d()).length()).max().orElse(-1));
		command(server, "kill @e[tag=oc_edge_test]");
		OuterCraft.LOGGER.info("  the edge of {}'s system, {} blocks out: a block thrown outward at 30 blocks a second, after three seconds {} out", sun.name(), Math.round(edge),
				Math.round(outAfter));
		check(outAfter > 0 && outAfter < edge + 40, "a thrown block should be held at the system's edge: " + outAfter + " out, the edge at " + edge);
	}

	/** Lets the player fall (not flying) and waits until they stand on the ground, saying where they are if they do not. */
	static void waitToLand(ClientGameTestContext context, TestServerContext server, int ticks) {
		server.runOnServer(s -> {
			ServerPlayer player = s.getPlayerList().getPlayers().get(0);
			player.getAbilities().flying = false;
			player.onUpdateAbilities();
		});

		try {
			// (Or on a sea, on a world with no dry land.)
			context.waitFor(mc -> mc.player.onGround() || mc.player.isInWater(), ticks);
		} catch (AssertionError e) {
			String onServer = server.computeOnServer(s -> {
				ServerPlayer player = s.getPlayerList().getPlayers().get(0);
				net.minecraft.core.BlockPos at = player.blockPosition();
				boolean loaded = s.overworld().getChunkSource().getChunkNow(at.getX() >> 4, at.getZ() >> 4) != null;
				return describe(player.getX(), player.getY(), player.getZ(), player.onGround()) + ", chunk " + (loaded ? "loaded, ground at y "
						+ s.overworld().getHeight(net.minecraft.world.level.levelgen.Heightmap.Types.MOTION_BLOCKING, at.getX(), at.getZ()) : "not loaded");
			});
			String onClient = context.computeOnClient(mc -> describe(mc.player.getX(), mc.player.getY(), mc.player.getZ(), mc.player.onGround())
					+ ", chunk " + (mc.level.getChunkSource().hasChunk(mc.player.getBlockX() >> 4, mc.player.getBlockZ() >> 4) ? "loaded" : "not loaded"));
			throw new AssertionError("the player should have landed: on the client " + onClient + "; on the server " + onServer, e);
		}
	}

	/** Looks along a direction in space's axes from a space frame, and how bright the middle of the screen is then (see {@link #middleBrightness}). */
	private static double[] galaxyView(ClientGameTestContext context, dev.outercraft.universe.Frame frame, org.joml.Vector3d spaceDirection, String screenshot) {
		return middleBrightness(galaxyLook(context, frame, spaceDirection, screenshot));
	}

	/** Looks along a direction in space's axes from a space frame, and takes a screenshot. */
	private static java.nio.file.Path galaxyLook(ClientGameTestContext context, dev.outercraft.universe.Frame frame, org.joml.Vector3d spaceDirection, String screenshot) {
		org.joml.Vector3d look = frame.directionFromSpace(spaceDirection, clientTime(context), new org.joml.Vector3d());
		context.runOnClient(mc -> {
			aim(mc, new net.minecraft.world.phys.Vec3(look.x, look.y, look.z));
			mc.gui.hud.getChat().clearMessages(false);
		});
		context.waitTicks(10);
		context.runOnClient(mc -> aim(mc, new net.minecraft.world.phys.Vec3(look.x, look.y, look.z)));
		context.waitTicks(3);
		return context.takeScreenshot(screenshot);
	}

	/** How bright the middle half of a screenshot is on average (0 to 255). */
	private static double[] middleBrightness(java.nio.file.Path shot) {
		try {
			java.awt.image.BufferedImage image = javax.imageio.ImageIO.read(shot.toFile());
			int w = image.getWidth(), h = image.getHeight();
			double sum = 0;
			int n = 0;

			for (int y = h / 4; y < h * 3 / 4; y++) {
				for (int x = w / 4; x < w * 3 / 4; x++) {
					int p = image.getRGB(x, y);
					sum += ((p >> 16 & 0xFF) + (p >> 8 & 0xFF) + (p & 0xFF)) / 3.0;
					n++;
				}
			}

			return new double[] {sum / n};
		} catch (java.io.IOException e) {
			throw new java.io.UncheckedIOException(e);
		}
	}

	/**
	 * From Cradle's space, just above its ceiling over the top face: the server sends the real ground
	 * below (for what is on it), and its ground is drawn as the far ground all round, as from the ground
	 * (Phase 6m: no circle of real blocks below), with its clouds over it as from the ground.
	 */
	static void checkGroundFromOrbit(ClientGameTestContext context, TestServerContext server, BodySpec cradle, String screenshot) {
		FaceTransform top = cradle.faceTransform(CubeFace.POS_Y), space = cradle.spaceTransform();
		command(server, "execute as @p at @s run oc time until noon");
		context.waitTicks(5);
		org.joml.Vector3d up = cradle.frame(CubeFace.POS_Y).plotToSpace(new org.joml.Vector3d(top.originX() + 0.5, top.originY() + cradle.halfWidth(), top.originZ() + 0.5),
				clientTime(context), new org.joml.Vector3d()).normalize();
		// (Space's axes into the space plot's map, which may be turned from them.)
		org.joml.Vector3d from = space.bodyToPlot(new org.joml.Vector3d(up).mul(cradle.ceilingRadius() + 40), new org.joml.Vector3d());
		org.joml.Vector3d down = space.directionToPlot(new org.joml.Vector3d(up).negate(), new org.joml.Vector3d());
		launch(server, from.x, from.y, from.z, 0, 0, 0);
		server.runOnServer(OuterCraftClientGameTest::letPlayerHover);
		context.waitFor(mc -> isIn(mc.player.getX(), mc.player.getY(), mc.player.getZ(), cradle.spaceFrame()), 100);
		context.waitTicks(20);
		context.runOnClient(mc -> {
			aim(mc, new net.minecraft.world.phys.Vec3(down.x, down.y, down.z));
			mc.gui.hud.getChat().clearMessages(false);
		});
		context.waitTicks(100);
		context.runOnClient(mc -> aim(mc, new net.minecraft.world.phys.Vec3(down.x, down.y, down.z)));
		context.waitTicks(5);
		OuterCraft.LOGGER.info("From orbit over Cradle: the camera at {}, looking {}", context.computeOnClient(mc -> mc.gameRenderer.mainCamera().position()),
				context.computeOnClient(mc -> mc.player.getLookAngle()));
		int kept = context.computeOnClient(mc -> ((dev.outercraft.client.render.FarChunks) mc.level.getChunkSource()).outercraft$farChunkKeys().length);
		OuterCraft.LOGGER.info("From orbit over Cradle: {} chunks of its ground kept", kept);
		check(kept > 50, "the ground below is not sent from orbit: " + kept + " chunks");

		try {
			context.waitFor(mc -> dev.outercraft.client.render.DistantBodies.groundPiecesDrawn() > 0, 600);
		} catch (AssertionError | RuntimeException timedOut) {
			// Checked below.
		}

		int pieces = context.computeOnClient(mc -> dev.outercraft.client.render.DistantBodies.groundPiecesDrawn());
		int clouds = context.computeOnClient(mc -> dev.outercraft.client.render.CloudShellRenderer.nearQuadsDrawn);
		int real = !dev.outercraft.client.render.seam.FoldedFaces.SODIUM ? 0 : context.computeOnClient(mc -> dev.outercraft.client.compat.sodium.FoldedSodium.foldedSectionsLastFrame);
		OuterCraft.LOGGER.info("  {} patches of its far ground drawn from orbit, {} cloud quads as from the ground, {} sections of real blocks", pieces, clouds, real);
		check(pieces > 0, "Cradle's ground is not drawn as far ground from orbit");
		check(clouds > 0, "Cradle's clouds are not drawn as from the ground, from orbit");
		check(real == 0, "real blocks of Cradle's ground are drawn from orbit: " + real + " sections");
		// The air thins gradually on going up, to space's black a little above the clouds (Phase 6m; asked for
		// on 2026-12-08: the air "contained to the clouds", blending away to black on the way up to space).
		float sky = context.computeOnClient(mc -> dev.outercraft.client.render.DistantBodies.spaceness(mc.level, mc.gameRenderer.mainCamera()));
		double cloudHeight = dev.outercraft.environment.CloudShell.of(cradle).height();
		double[] thinning = new double[4];

		for (int i = 0; i < thinning.length; i++) {
			// At the ground, halfway to the clouds, at the clouds and halfway on to the air's top, over the top face's middle.
			double height = cloudHeight * i / 2;
			thinning[i] = dev.outercraft.client.render.AtmosphereSky.spaceness(cradle, new org.joml.Vector3d(0, cradle.halfWidth() + height, 0), 0);
		}

		OuterCraft.LOGGER.info("  the sky above the ceiling is {}% of the way to space's; at the ground, half the clouds' height, the clouds and on halfway to the air's top, {}",
				Math.round(sky * 100), java.util.Arrays.toString(java.util.Arrays.stream(thinning).map(s -> Math.round(s * 100)).toArray()));
		check(sky > 0.99f, "the sky above the ceiling should be space's black: " + sky);
		check(thinning[0] < 0.01 && thinning[1] < thinning[2] && thinning[2] < thinning[3] && thinning[1] > 0.02 && thinning[3] < 0.99,
				"the sky should darken gradually from the ground to a little above the clouds: " + java.util.Arrays.toString(thinning));

		context.takeScreenshot(screenshot);
	}

	private static void checkNeighboringFaceChunksArrive(ClientGameTestContext context, TestServerContext server, TestServerConnection connection, BodySpec home) {
		int r = home.halfWidth();
		FaceTransform top = home.faceTransform(CubeFace.POS_Y);
		FaceTransform east = home.faceTransform(CubeFace.POS_X);
		// A surface block of the east face right beside the edge it shares with the top face.
		Vector3i cell = east.bodyCellToPlot(r - 1, r - 2, 0, new Vector3i());
		BlockPos eastEdgeBlock = new BlockPos(cell.x, cell.y, cell.z);
		int chunkX = cell.x >> 4, chunkZ = cell.z >> 4;

		check(context.computeOnClient(mc -> mc.level.getChunkSource().getChunk(chunkX, chunkZ, false) == null), "east face chunk present before going near the edge");

		teleport(server, top.originX() + r - 10, PlotLayout.SURFACE_Y + 2, top.originZ() + 0.5, -90, 20);
		context.waitFor(mc -> mc.level.getChunkSource().getChunk(chunkX, chunkZ, false) != null, 400);
		check(context.computeOnClient(mc -> mc.level.getBlockState(eastEdgeBlock).is(Blocks.GRASS_BLOCK)), "client does not see the east face's edge block as grass");
		settle(context, connection);
		context.waitTicks(100);
		context.takeScreenshot("phase2-at-the-east-edge-of-top");

		// Phase 2d: change a block and put two pigs on the east face; both must show up on the cliff.
		server.runOnServer(s -> s.overworld().setBlockAndUpdate(eastEdgeBlock, Blocks.GOLD_BLOCK.defaultBlockState()));

		// (In the strip of the edge that was flattened, so standing on the nominal surface.)
		for (int[] spot : new int[][] {{-r + 6, 3}, {-r + 10, -3}}) {
			int groundY = PlotLayout.SURFACE_Y;
			command(server, "summon minecraft:pig " + (east.originX() + spot[0] + 0.5) + " " + groundY + " " + (east.originZ() + spot[1] + 0.5) + " {NoAI:1b}");
		}

		// Phase 6i.3: a sign and a skull there too, which the game draws apart from the terrain.
		BlockPos signAt = new BlockPos(east.originX() - r + 7, PlotLayout.SURFACE_Y, east.originZ() + 1);
		BlockPos skullAt = new BlockPos(east.originX() - r + 9, PlotLayout.SURFACE_Y, east.originZ() - 2);
		server.runOnServer(s -> {
			s.overworld().setBlockAndUpdate(signAt, Blocks.OAK_SIGN.defaultBlockState());
			s.overworld().setBlockAndUpdate(skullAt, Blocks.SKELETON_SKULL.defaultBlockState());
		});

		// Hover high above the edge (still the top face's territory, which leans out at 45 degrees) and
		// look down: the east face should hang below the top face as a cliff, pigs and gold block included.
		// (Standing on the ground near the edge switched creative flight off.)
		server.runOnServer(OuterCraftClientGameTest::letPlayerHover);
		teleport(server, top.originX() + r + 14, PlotLayout.SURFACE_Y + 22, top.originZ() + 0.5, 90, 62);
		settle(context, connection);
		context.waitTicks(120);
		context.takeScreenshot("phase2-looking-back-at-the-east-edge");
		// The east face's terrain must be drawn folded into place (the cliff), with the game's renderer or with
		// Sodium's; and the row of blocks right on the edge must show their tops on both sides.
		long[] seam = context.computeOnClient(mc -> new long[] {dev.outercraft.client.render.seam.SeamMeshing.foreignBlocksBuilt.sum(),
				dev.outercraft.client.render.seam.SeamMeshing.foreignQuadsBuilt.sum(), dev.outercraft.client.render.seam.SeamMeshing.edgeSidesReplaced.sum(),
				dev.outercraft.client.render.seam.FoldedFaces.built.sum(), dev.outercraft.client.render.seam.FoldedFaces.drawnLastFrame});
		OuterCraft.LOGGER.info("Built into the terrain of other faces so far: {} blocks, {} quads; edge sides drawn as tops: {}; folded faces: {} sections built, {} drawn in the last frame ({})",
				seam[0], seam[1], seam[2], seam[3], seam[4], context.computeOnClient(mc -> java.util.Arrays.toString(dev.outercraft.client.render.seam.FoldedFaces.counts())));
		check(seam[2] > 100, "the blocks on the edge should show their tops on both sides: " + seam[2]);
		if (dev.outercraft.client.render.seam.FoldedFaces.SODIUM) {
			int foldedSodium = context.computeOnClient(mc -> dev.outercraft.client.compat.sodium.FoldedSodium.foldedSectionsLastFrame);
			OuterCraft.LOGGER.info("  with Sodium: {} sections of neighboring faces drawn folded in the last frame; {}", foldedSodium, context.computeOnClient(mc -> dev.outercraft.client.compat.sodium.FoldedSodium.describe()));
			check(foldedSodium > 20, "neighboring faces are not being drawn: " + foldedSodium);
		} else {
			check(seam[3] > 50 && seam[4] > 20, "neighboring faces are not being drawn: " + java.util.Arrays.toString(seam));
		}
		int pigsDrawn = context.computeOnClient(mc -> dev.outercraft.client.render.ForeignFaceRenderer.foreignEntitiesDrawn);
		String clientPigs = context.computeOnClient(mc -> {
			StringBuilder sb = new StringBuilder();
			for (net.minecraft.world.entity.Entity e : mc.level.entitiesForRendering()) {
				sb.append(e.getType().getDescriptionId()).append("@").append((int) e.getX()).append(",").append((int) e.getY()).append(",").append((int) e.getZ()).append(" ");
			}
			return sb.toString();
		});
		OuterCraft.LOGGER.info("Client entities while hovering past the edge: {}", clientPigs);
		check(pigsDrawn >= 2, "expected the two pigs on the east face to be drawn, drew " + pigsDrawn);
		command(server, "kill @e[type=minecraft:pig]");
		int blockEntitiesDrawn = context.computeOnClient(mc -> dev.outercraft.client.render.seam.FoldedBlockEntities.drawnLastFrame);
		OuterCraft.LOGGER.info("Block entities of neighboring faces drawn in the last frame: {}", blockEntitiesDrawn);
		check(blockEntitiesDrawn >= 2, "expected the sign and skull on the east face to be drawn, drew " + blockEntitiesDrawn);
		server.runOnServer(s -> {
			s.overworld().setBlockAndUpdate(signAt, Blocks.AIR.defaultBlockState());
			s.overworld().setBlockAndUpdate(skullAt, Blocks.AIR.defaultBlockState());
		});

		// A block change over there must reach the client too.
		server.runOnServer(s -> s.overworld().setBlockAndUpdate(eastEdgeBlock, Blocks.GOLD_BLOCK.defaultBlockState()));
		context.waitFor(mc -> mc.level.getBlockState(eastEdgeBlock).is(Blocks.GOLD_BLOCK), 200);

		command(server, "execute as @p run oc tp cradle top");
		context.waitFor(mc -> mc.level.getChunkSource().getChunk(chunkX, chunkZ, false) == null, 400);
	}

	/**
	 * A row of grass standing on the top face's east edge, one block up from the ground: the edge row
	 * of the ground under it shows its top over the edge (the ground goes on level there on both faces),
	 * but the steps stand up out of the ground, so they keep their own sides, grass edged, from both
	 * faces. Seen from each face, for comparing with Sodium and without it.
	 */
	private static void checkStepsOnAnEdge(ClientGameTestContext context, TestServerContext server, TestServerConnection connection, BodySpec home) {
		int r = home.halfWidth();
		FaceTransform top = home.faceTransform(CubeFace.POS_Y);
		FaceTransform east = home.faceTransform(CubeFace.POS_X);
		java.util.List<BlockPos> steps = new java.util.ArrayList<>();

		for (int z = 30; z < 34; z++) {
			Vector3i cell = top.bodyCellToPlot(r, r, z, new Vector3i());
			steps.add(new BlockPos(cell.x, cell.y, cell.z));
		}

		// And a row standing on the east face's ground right by the edge, which from the top face
		// sticks out level with its ground past the edge.
		for (int z = 35; z < 39; z++) {
			Vector3i cell = east.bodyCellToPlot(r, r - 1, z, new Vector3i());
			steps.add(new BlockPos(cell.x, cell.y, cell.z));
		}

		for (BlockPos step : steps) {
			check(server.computeOnServer(s -> s.overworld().setBlockAndUpdate(step, Blocks.GRASS_BLOCK.defaultBlockState())), "the step was not placed at " + step);
		}

		long before = context.computeOnClient(mc -> dev.outercraft.client.render.seam.SeamMeshing.edgeSidesReplaced.sum());
		teleport(server, top.originX() + r - 4.5, PlotLayout.SURFACE_Y, top.originZ() + 31.5, -90, 25);
		settle(context, connection);
		context.waitFor(mc -> steps.stream().allMatch(p -> mc.level.getBlockState(p).is(Blocks.GRASS_BLOCK)), 200);
		context.waitTicks(40);
		context.takeScreenshot("phase3-steps-on-the-edge-from-the-top");
		teleport(server, top.originX() + r - 2.5, PlotLayout.SURFACE_Y, top.originZ() + 34.5, -90, 45);
		settle(context, connection);
		context.runOnClient(mc -> {
			mc.player.setYRot(-60);
			mc.player.setXRot(50);
		});
		context.waitTicks(40);
		context.takeScreenshot("phase3-steps-on-the-east-face-from-the-top");

		teleport(server, east.originX() - r + 4.5, PlotLayout.SURFACE_Y, east.originZ() + 31.5, 90, 25);
		settle(context, connection);
		context.waitTicks(40);
		context.takeScreenshot("phase3-steps-on-the-edge-from-the-east");
		long after = context.computeOnClient(mc -> dev.outercraft.client.render.seam.SeamMeshing.edgeSidesReplaced.sum());
		OuterCraft.LOGGER.info("Steps on the edge: edge sides drawn as tops while looking, {}", after - before);

		// Snowy stone steps on the east face rising away from the edge, snow on each, seen over the edge from
		// the top face: the steps' sides must show (found missing on 2026-12-02, the sky showing through: a
		// side beside a snow layer was compared with the snow's bottom, in the top face's directions).
		java.util.List<BlockPos> snowy = new java.util.ArrayList<>();

		for (int z = 40; z < 46; z++) {
			for (int d = 1; d <= 5; d++) {
				for (int h = 0; h <= d; h++) {
					Vector3i cell = east.bodyCellToPlot(r + h, r - 1 - d, z, new Vector3i());
					BlockPos pos = new BlockPos(cell.x, cell.y, cell.z);
					boolean snow = h == d;
					check(server.computeOnServer(s -> s.overworld().setBlock(pos, snow ? Blocks.SNOW.defaultBlockState() : Blocks.STONE.defaultBlockState(), 2)),
							"the snowy step was not placed at " + pos);
					snowy.add(pos);
				}
			}
		}

		// Hovering past the edge, still over the top face (which leans out at 45 degrees), looking back down at the cliff.
		server.runOnServer(OuterCraftClientGameTest::letPlayerHover);
		teleport(server, top.originX() + r + 6.5, PlotLayout.SURFACE_Y + 10, top.originZ() + 42.5, 90, 68);
		settle(context, connection);
		context.waitTicks(40);
		context.takeScreenshot("phase3-snowy-steps-on-the-east-face-from-the-top");
		server.runOnServer(OuterCraftClientGameTest::stopFlying);
		teleport(server, top.originX() + r - 4.5, PlotLayout.SURFACE_Y, top.originZ() + 42.5, -90, 25);
		settle(context, connection);

		for (BlockPos pos : snowy.reversed()) {
			server.runOnServer(s -> s.overworld().setBlock(pos, Blocks.AIR.defaultBlockState(), 2));
		}

		for (BlockPos step : steps) {
			server.runOnServer(s -> s.overworld().removeBlock(step, false));
		}

		context.waitTicks(10);
	}

	/**
	 * Phase 3: from the top face, point at a block that belongs to the east face, build against it
	 * (the new block lands in whichever map owns that spot), then break it. Also: blocks cannot be
	 * put in cells a map does not own, and water stops at the edge.
	 */
	private static void checkBuildingAcrossAnEdge(ClientGameTestContext context, TestServerContext server, TestServerConnection connection, BodySpec home) {
		int r = home.halfWidth(), z = 20;
		FaceTransform top = home.faceTransform(CubeFace.POS_Y);
		FaceTransform east = home.faceTransform(CubeFace.POS_X);

		// One spot just outside the cube's top-east edge, diagonally out from the corner block. It is
		// east-face territory, so the block has to be stored in the east face's map...
		Vector3i cell = east.bodyCellToPlot(r + 1, r, z, new Vector3i());
		BlockPos inEastMap = new BlockPos(cell.x, cell.y, cell.z);
		top.bodyCellToPlot(r + 1, r, z, cell);
		BlockPos sameSpotInTopMap = new BlockPos(cell.x, cell.y, cell.z);
		// ...while the spot between it and the corner block is top-face territory.
		top.bodyCellToPlot(r, r, z, cell);
		BlockPos between = new BlockPos(cell.x, cell.y, cell.z);

		teleport(server, top.originX() + r - 1.5, PlotLayout.SURFACE_Y, top.originZ() + z + 0.5, -90, 20.5f);
		settle(context, connection);

		boolean wrongMapAccepted = server.computeOnServer(s -> s.overworld().setBlockAndUpdate(sameSpotInTopMap, Blocks.GOLD_BLOCK.defaultBlockState()));
		check(!wrongMapAccepted, "a block was accepted in a cell the top face's map does not own");
		check(server.computeOnServer(s -> s.overworld().getBlockState(sameSpotInTopMap).isAir()), "unowned cell is not air");
		check(server.computeOnServer(s -> s.overworld().setBlockAndUpdate(inEastMap, Blocks.GOLD_BLOCK.defaultBlockState())), "the owning map refused the block");

		// The crosshair must land on the gold block, reported in the east face's coordinates.
		context.waitTicks(40);
		String aim = context.computeOnClient(mc -> "player " + mc.player.position() + " yaw " + mc.player.getYRot() + " pitch " + mc.player.getXRot()
				+ " | target " + inEastMap + " is " + mc.level.getBlockState(inEastMap) + " | hit " + mc.hitResult.getType() + " " + mc.hitResult.getLocation()
				+ (mc.hitResult instanceof BlockHitResult b ? " " + b.getBlockPos() + " " + mc.level.getBlockState(b.getBlockPos()) : ""));
		OuterCraft.LOGGER.info("Aiming across the edge: {}", aim);
		context.waitFor(mc -> mc.hitResult instanceof BlockHitResult hit && hit.getType() != HitResult.Type.MISS && hit.getBlockPos().equals(inEastMap), 200);
		context.waitTicks(20);
		context.takeScreenshot("phase3-aiming-at-a-block-across-the-edge");

		// Right-click it with stone: the stone goes between the gold block and the corner, in the top map.
		command(server, "item replace entity @p weapon.mainhand with minecraft:stone");
		context.waitTicks(10);
		String used = context.computeOnClient(mc -> {
			BlockHitResult hit = (BlockHitResult) mc.hitResult;
			return hit.getDirection() + " -> " + mc.gameMode.useItemOn(mc.player, InteractionHand.MAIN_HAND, hit);
		});
		context.waitTicks(10);
		OuterCraft.LOGGER.info("Used stone on the block across the edge: {}", used);
		String placed = server.computeOnServer(s -> s.overworld().getBlockState(between).toString());
		check(placed.contains("stone"), "expected stone between the gold block and the corner, found " + placed + " (" + used + ")");
		check(context.computeOnClient(mc -> mc.level.getBlockState(between).is(Blocks.STONE)), "client does not show the placed stone");
		context.takeScreenshot("phase3-built-around-the-edge");

		// Break the gold block from here (creative mode: one hit).
		server.runOnServer(s -> s.overworld().removeBlock(between, false));
		context.waitTicks(20);
		String aimAgain = context.computeOnClient(mc -> "player " + mc.player.position() + " | between " + mc.level.getBlockState(between) + " | hit " + mc.hitResult.getType() + " "
				+ mc.hitResult.getLocation() + (mc.hitResult instanceof BlockHitResult b ? " " + b.getBlockPos() + " " + mc.level.getBlockState(b.getBlockPos()) : ""));
		OuterCraft.LOGGER.info("Aiming again after the stone is gone: {}", aimAgain);
		context.waitFor(mc -> mc.level.getBlockState(between).isAir() && mc.hitResult instanceof BlockHitResult hit && hit.getBlockPos().equals(inEastMap), 200);
		context.runOnClient(mc -> {
			BlockHitResult hit = (BlockHitResult) mc.hitResult;
			mc.gameMode.startDestroyBlock(hit.getBlockPos(), hit.getDirection());
		});
		context.waitTicks(10);
		check(server.computeOnServer(s -> s.overworld().getBlockState(inEastMap).isAir()), "the gold block across the edge was not broken");
		command(server, "item replace entity @p weapon.mainhand with minecraft:air");

		// Water poured at the edge fills the last cell the top face owns and goes no further.
		BlockPos source = new BlockPos(top.originX() + r - 1, PlotLayout.SURFACE_Y, top.originZ() + 34);
		server.runOnServer(s -> s.overworld().setBlockAndUpdate(source, Blocks.WATER.defaultBlockState()));
		context.waitTicks(60);
		String water = server.computeOnServer(s -> {
			ServerLevel level = s.overworld();
			return level.getFluidState(source.east()).isEmpty() + " " + level.getFluidState(source.east(2)).isEmpty() + " " + level.getFluidState(source.east().below()).isEmpty();
		});
		check(water.equals("false true true"), "water at the edge (reached last owned cell / beyond / below, as 'isEmpty'): " + water);
		server.runOnServer(s -> s.overworld().removeBlock(source, false));
		context.waitTicks(40);
	}

	/**
	 * Phase 2c: walk east off the top face. The player must end up standing on the east face, in the
	 * east face's map, on both the client and the server.
	 */
	private static void checkWalkingOverAnEdge(ClientGameTestContext context, TestServerContext server, TestServerConnection connection, BodySpec home) {
		int r = home.halfWidth();
		FaceTransform top = home.faceTransform(CubeFace.POS_Y);
		FaceTransform east = home.faceTransform(CubeFace.POS_X);

		server.runOnServer(s -> {
			ServerPlayer player = s.getPlayerList().getPlayers().get(0);
			player.getAbilities().flying = false;
			player.onUpdateAbilities();
		});
		// A clear path over the edge: the world is different every run, and a tree there blocks the way.
		server.runOnServer(s -> {
			Vector3i plot = new Vector3i();

			for (int bx = r - 5; bx <= r + 5; bx++) {
				for (int by = r; by <= r + 6; by++) {
					for (int bz = -1; bz <= 1; bz++) {
						home.faceTransform(CubeFace.ownerOfCell(bx, by, bz)).bodyCellToPlot(bx, by, bz, plot);
						s.overworld().setBlock(new BlockPos(plot.x, plot.y, plot.z), Blocks.AIR.defaultBlockState(), 2);
					}
				}
			}
		});
		teleport(server, top.originX() + r - 3, PlotLayout.SURFACE_Y, top.originZ() + 0.5, -90, 0);
		settle(context, connection);
		context.waitTicks(80);
		context.takeScreenshot("phase2-about-to-walk-off-the-top");

		context.getInput().holdKey(options -> options.keyUp);
		context.waitFor(mc -> dev.outercraft.universe.Universe.layout().geometry().faceAt(mc.player.getBlockX()) == CubeFace.POS_X, 100);
		// Four ticks after crossing: the ground around the player must already be there (no gap).
		context.waitTicks(4);
		context.takeScreenshot("phase2-mid-roll");
		context.getInput().releaseKey(options -> options.keyUp);
		context.waitTicks(80);

		String client = context.computeOnClient(mc -> describe(mc.player.getX(), mc.player.getY(), mc.player.getZ(), mc.player.onGround()));
		String onServer = server.computeOnServer(s -> {
			ServerPlayer p = s.getPlayerList().getPlayers().get(0);
			return describe(p.getX(), p.getY(), p.getZ(), true);
		});
		OuterCraft.LOGGER.info("After walking off the edge: client {} | server {}", client, onServer);
		check(client.startsWith("east grounded"), "client player after the edge: " + client);
		check(onServer.startsWith("east"), "server player after the edge: " + onServer);
		double clientY = context.computeOnClient(mc -> mc.player.getY());
		check(Math.abs(clientY - PlotLayout.SURFACE_Y) < 1.01, "player should stand on the east face's ground, y=" + clientY);
		double distanceFromEdge = context.computeOnClient(mc -> mc.player.getX()) - (east.originX() - r);
		check(Math.abs(distanceFromEdge) < 3, "player should be at the east face's edge, off by " + distanceFromEdge);

		// The row of blocks right on the edge belongs to the top face's map; from the east face it must
		// still look like grass, not like the side of a grass block. (Toward the top face is local -x here.)
		teleport(server, east.originX() - r + 4.5, PlotLayout.SURFACE_Y + 0.5, east.originZ() + 0.5, 90, 50);
		context.waitTicks(60);
		context.takeScreenshot("phase3-edge-row-seen-from-the-east-face");

		// Turn to look back at the face we came from: it should fall away as a cliff on the far side of the edge.
		command(server, "execute as @p at @s run tp @s ~ ~3 ~4 100 35");
		settle(context, connection);
		context.waitTicks(100);
		context.takeScreenshot("phase2-on-east-looking-back-at-top");

		// Mobs cross too: a pig dropped just past the top face's east edge must be moved to the east face.
		command(server, "summon minecraft:pig " + (top.originX() + r + 1.5) + " " + PlotLayout.SURFACE_Y + " " + (top.originZ() + 8.5));
		context.waitTicks(80);
		String pig = server.computeOnServer(s -> {
			for (net.minecraft.world.entity.Entity e : s.overworld().getAllEntities()) {
				if (e.getType() == net.minecraft.world.entity.EntityTypes.PIG) {
					return describe(e.getX(), e.getY(), e.getZ(), e.onGround());
				}
			}

			return "missing";
		});
		OuterCraft.LOGGER.info("Pig after being dropped past the edge: {}", pig);
		check(pig.startsWith("east"), "pig should be standing on the east face: " + pig);
	}

	/**
	 * Refueling from the recipe book (asked for on 2026-12-07): with a full and a half-empty thruster and
	 * plenty of gunpowder, clicking the refuel entry fills the grid with the half-empty one and just the
	 * gunpowder that tops it off, which makes it full; in the 2 by 2 grid, only as much as fits.
	 */
	private static void checkRecipeBookRefuels(TestServerContext server) {
		int[] seen = server.computeOnServer(s -> {
			ServerLevel level = s.overworld();
			ServerPlayer player = s.getPlayerList().getPlayers().get(0);
			net.minecraft.world.entity.player.Inventory inventory = player.getInventory();
			java.util.List<net.minecraft.world.item.ItemStack> kept = new java.util.ArrayList<>();

			for (int i = 0; i < inventory.getContainerSize(); i++) {
				kept.add(inventory.getItem(i).copy());
			}

			try {
				inventory.clearContent();
				int capacity = dev.outercraft.item.ThrusterItem.capacity(2);
				net.minecraft.world.item.ItemStack full = new net.minecraft.world.item.ItemStack(dev.outercraft.item.OuterCraftItems.THRUSTER);
				full.set(dev.outercraft.item.OuterCraftItems.THRUST, 2);
				full.set(dev.outercraft.item.OuterCraftItems.FUEL, capacity);
				// 650 short of full: 7 gunpowder (6.5, rounded up).
				net.minecraft.world.item.ItemStack low = full.copy();
				low.set(dev.outercraft.item.OuterCraftItems.FUEL, capacity - 650);
				inventory.setItem(0, full);
				inventory.setItem(1, low);
				inventory.setItem(2, new net.minecraft.world.item.ItemStack(net.minecraft.world.item.Items.GUNPOWDER, 20));
				var recipe = s.getRecipeManager().byKey(ResourceKey.create(Registries.RECIPE, OuterCraft.id("refuel_thruster"))).orElseThrow();
				net.minecraft.world.inventory.CraftingMenu menu = new net.minecraft.world.inventory.CraftingMenu(999, inventory);
				menu.handlePlacement(false, false, recipe, level, inventory);
				int tanks = 0, gunpowder = 0, tankFuel = -1;
				java.util.List<net.minecraft.world.item.ItemStack> grid = new java.util.ArrayList<>();

				for (net.minecraft.world.inventory.Slot slot : menu.getInputGridSlots()) {
					net.minecraft.world.item.ItemStack stack = slot.getItem();
					grid.add(stack);

					if (stack.is(dev.outercraft.item.OuterCraftItems.THRUSTER)) {
						tanks++;
						tankFuel = dev.outercraft.item.FuelTank.fuel(stack);
					} else if (stack.is(net.minecraft.world.item.Items.GUNPOWDER)) {
						gunpowder += stack.getCount();
					}
				}

				var input = net.minecraft.world.item.crafting.CraftingInput.of(3, 3, grid);
				net.minecraft.world.item.ItemStack made = s.getRecipeManager().getRecipeFor(net.minecraft.world.item.crafting.RecipeType.CRAFTING, input, level)
						.map(r -> r.value().assemble(input)).orElse(net.minecraft.world.item.ItemStack.EMPTY);
				int madeFuel = made.is(dev.outercraft.item.OuterCraftItems.THRUSTER) ? dev.outercraft.item.FuelTank.fuel(made) : -1;

				// The player's own 2 by 2 grid: the tank and 3 gunpowder at most (a fresh half-empty tank, the first went into the table's grid).
				inventory.clearContent();
				net.minecraft.world.item.ItemStack again = full.copyWithCount(1);
				again.set(dev.outercraft.item.OuterCraftItems.FUEL, capacity - 650);
				inventory.setItem(0, again);
				inventory.setItem(1, new net.minecraft.world.item.ItemStack(net.minecraft.world.item.Items.GUNPOWDER, 20));
				net.minecraft.world.inventory.InventoryMenu own = player.inventoryMenu;
				own.handlePlacement(false, false, recipe, level, inventory);
				int ownGunpowder = 0;

				for (net.minecraft.world.inventory.Slot slot : own.getInputGridSlots()) {
					ownGunpowder += slot.getItem().is(net.minecraft.world.item.Items.GUNPOWDER) ? slot.getItem().getCount() : 0;
				}

				own.getInputGridSlots().forEach(slot -> slot.set(net.minecraft.world.item.ItemStack.EMPTY));
				return new int[] {tanks, tankFuel == capacity - 650 ? 1 : 0, gunpowder, madeFuel == capacity ? 1 : 0, ownGunpowder};
			} finally {
				inventory.clearContent();

				for (int i = 0; i < kept.size(); i++) {
					inventory.setItem(i, kept.get(i));
				}
			}
		});
		OuterCraft.LOGGER.info("Refueling from the recipe book: {} tank(s) in the grid, the half-empty one {}, {} gunpowder, made full {}; in the 2 by 2 grid {} gunpowder", seen[0],
				seen[1] == 1, seen[2], seen[3] == 1, seen[4]);
		check(seen[0] == 1 && seen[1] == 1, "the recipe book should put the half-empty thruster in the grid");
		check(seen[2] == 7, "the recipe book should put in just the 7 gunpowder that top it off, not " + seen[2]);
		check(seen[3] == 1, "what the recipe book put in should make the thruster full");
		check(seen[4] == 3, "in the 2 by 2 grid the recipe book should put in 3 gunpowder, as many as fit, not " + seen[4]);
	}

	/**
	 * Clicking a recipe in the recipe book that takes a thruster of one level, with thrusters of two
	 * levels to hand: the grid is filled with the one of the level it takes (the game picks by kind of
	 * item alone, and took the first it found), so it makes the next level up. And gunpowder from
	 * sulfur is 1 sulfur, 1 charcoal and 2 bone meal for 3.
	 */
	private static void checkRecipeBookPicksTheLevel(TestServerContext server) {
		int[] seen = server.computeOnServer(s -> {
			ServerLevel level = s.overworld();
			ServerPlayer player = s.getPlayerList().getPlayers().get(0);
			net.minecraft.world.entity.player.Inventory inventory = player.getInventory();
			java.util.List<net.minecraft.world.item.ItemStack> kept = new java.util.ArrayList<>();

			for (int i = 0; i < inventory.getContainerSize(); i++) {
				kept.add(inventory.getItem(i).copy());
			}

			try {
				inventory.clearContent();
				java.util.function.IntFunction<net.minecraft.world.item.ItemStack> thruster = tier -> {
					net.minecraft.world.item.ItemStack stack = new net.minecraft.world.item.ItemStack(dev.outercraft.item.OuterCraftItems.THRUSTER);
					stack.set(dev.outercraft.item.OuterCraftItems.THRUST, tier);
					stack.set(dev.outercraft.item.OuterCraftItems.FUEL, dev.outercraft.item.ThrusterItem.capacity(tier));
					return stack;
				};
				// The level 1 first, where the game would have looked first.
				inventory.setItem(0, thruster.apply(1));
				inventory.setItem(1, thruster.apply(2));
				inventory.setItem(2, new net.minecraft.world.item.ItemStack(net.minecraft.world.item.Items.IRON_BLOCK, 6));
				inventory.setItem(3, new net.minecraft.world.item.ItemStack(net.minecraft.world.item.Items.BLAZE_ROD, 2));
				net.minecraft.world.inventory.CraftingMenu menu = new net.minecraft.world.inventory.CraftingMenu(999, inventory);
				var recipe = s.getRecipeManager().byKey(ResourceKey.create(Registries.RECIPE, OuterCraft.id("thruster_tier_3"))).orElseThrow();
				menu.handlePlacement(false, false, recipe, level, inventory);
				// "ITI" on top: the thruster goes in the top row's middle.
				net.minecraft.world.item.ItemStack inGrid = menu.getInputGridSlots().get(1).getItem();
				int tierInGrid = inGrid.is(dev.outercraft.item.OuterCraftItems.THRUSTER) ? dev.outercraft.item.ThrusterItem.tier(inGrid) : -1;
				java.util.List<net.minecraft.world.item.ItemStack> grid = new java.util.ArrayList<>();

				for (net.minecraft.world.inventory.Slot slot : menu.getInputGridSlots()) {
					grid.add(slot.getItem());
				}

				var input = net.minecraft.world.item.crafting.CraftingInput.of(3, 3, grid);
				net.minecraft.world.item.ItemStack made = s.getRecipeManager().getRecipeFor(net.minecraft.world.item.crafting.RecipeType.CRAFTING, input, level)
						.map(r -> r.value().assemble(input)).orElse(net.minecraft.world.item.ItemStack.EMPTY);
				int madeTier = made.is(dev.outercraft.item.OuterCraftItems.THRUSTER) ? dev.outercraft.item.ThrusterItem.tier(made) : -1;

				var gunpowderInput = net.minecraft.world.item.crafting.CraftingInput.of(2, 2, java.util.List.of(new net.minecraft.world.item.ItemStack(net.minecraft.world.item.Items.SULFUR),
						new net.minecraft.world.item.ItemStack(net.minecraft.world.item.Items.CHARCOAL), new net.minecraft.world.item.ItemStack(net.minecraft.world.item.Items.BONE_MEAL),
						new net.minecraft.world.item.ItemStack(net.minecraft.world.item.Items.BONE_MEAL)));
				net.minecraft.world.item.ItemStack gunpowder = s.getRecipeManager().getRecipeFor(net.minecraft.world.item.crafting.RecipeType.CRAFTING, gunpowderInput, level)
						.map(r -> r.value().assemble(gunpowderInput)).orElse(net.minecraft.world.item.ItemStack.EMPTY);
				return new int[] {tierInGrid, madeTier, gunpowder.is(net.minecraft.world.item.Items.GUNPOWDER) ? gunpowder.getCount() : 0};
			} finally {
				inventory.clearContent();

				for (int i = 0; i < kept.size(); i++) {
					inventory.setItem(i, kept.get(i));
				}
			}
		});
		OuterCraft.LOGGER.info("The recipe book filled the level 3 thruster's grid with a level {} thruster, making a level {}; gunpowder from sulfur: {}", seen[0], seen[1], seen[2]);
		check(seen[0] == 2, "the recipe book should fill the grid with the level 2 thruster the recipe takes, not " + seen[0]);
		check(seen[1] == 3, "what the recipe book filled in should make a level 3 thruster, not " + seen[1]);
		check(seen[2] == 3, "1 sulfur, 1 charcoal and 2 bone meal should make 3 gunpowder, not " + seen[2]);
	}

	/**
	 * A boat steered over the top face's east edge, on a strip of blue ice that runs on over it and down
	 * the east face: the boat crosses with its rider, onto the east face's ground, on the client and the
	 * server alike, rather than running on into the empty space past the edge in the top face's map.
	 */
	private static void checkBoatingOverAnEdge(ClientGameTestContext context, TestServerContext server, TestServerConnection connection, BodySpec home) {
		int r = home.halfWidth();
		FaceTransform top = home.faceTransform(CubeFace.POS_Y);

		server.runOnServer(s -> {
			Vector3i plot = new Vector3i();

			for (int bz = -2; bz <= 2; bz++) {
				// Along the top face to its edge, and on down the east face's ground from it: ice, with clear air over it.
				for (int i = 0; i < 12; i++) {
					int[] ice = i < 6 ? new int[] {r - 6 + i, r - 1, bz} : new int[] {r - 1, r - 1 - (i - 6), bz};
					home.faceTransform(CubeFace.ownerOfCell(ice[0], ice[1], ice[2])).bodyCellToPlot(ice[0], ice[1], ice[2], plot);
					s.overworld().setBlock(new BlockPos(plot.x, plot.y, plot.z), Blocks.BLUE_ICE.defaultBlockState(), 2);

					for (int up = 1; up <= 4; up++) {
						int[] air = i < 6 ? new int[] {ice[0], ice[1] + up, bz} : new int[] {ice[0] + up, ice[1], bz};
						home.faceTransform(CubeFace.ownerOfCell(air[0], air[1], air[2])).bodyCellToPlot(air[0], air[1], air[2], plot);
						s.overworld().setBlock(new BlockPos(plot.x, plot.y, plot.z), Blocks.AIR.defaultBlockState(), 2);
					}
				}
			}
		});
		teleport(server, top.originX() + r - 6.5, PlotLayout.SURFACE_Y, top.originZ() + 0.5, -90, 0);
		settle(context, connection);
		command(server, "summon minecraft:oak_boat " + (top.originX() + r - 5.5) + " " + PlotLayout.SURFACE_Y + " " + (top.originZ() + 0.5) + " {Rotation:[-90f,0f]}");
		context.waitTicks(10);
		command(server, "ride @p mount @e[type=minecraft:oak_boat,limit=1,sort=nearest]");
		context.waitFor(mc -> mc.player.getVehicle() != null, 60);
		context.waitTicks(20);

		context.getInput().holdKey(options -> options.keyUp);
		boolean crossed = true;

		try {
			context.waitFor(mc -> mc.player.getVehicle() != null && dev.outercraft.universe.Universe.layout().geometry().faceAt(mc.player.getVehicle().getBlockX()) == CubeFace.POS_X, 200);
		} catch (Throwable e) {
			crossed = false;
		}

		context.getInput().releaseKey(options -> options.keyUp);
		context.waitTicks(40);
		context.takeScreenshot("phase2-boat-over-the-edge");

		String client = context.computeOnClient(mc -> mc.player.getVehicle() == null ? "on foot " + describe(mc.player.getX(), mc.player.getY(), mc.player.getZ(), mc.player.onGround())
				: describe(mc.player.getVehicle().getX(), mc.player.getVehicle().getY(), mc.player.getVehicle().getZ(), mc.player.getVehicle().onGround()));
		String onServer = server.computeOnServer(s -> {
			ServerPlayer p = s.getPlayerList().getPlayers().get(0);
			net.minecraft.world.entity.Entity boat = p.getVehicle();
			return boat == null ? "on foot " + describe(p.getX(), p.getY(), p.getZ(), p.onGround()) : describe(boat.getX(), boat.getY(), boat.getZ(), boat.onGround());
		});
		double boatY = context.computeOnClient(mc -> mc.player.getVehicle() == null ? Double.NaN : mc.player.getVehicle().getY());
		OuterCraft.LOGGER.info("After boating over the edge: client {} | server {}", client, onServer);
		command(server, "ride @p dismount");
		command(server, "kill @e[type=minecraft:oak_boat]");
		check(crossed, "the boat should have crossed onto the east face: " + client);
		check(client.startsWith("east"), "client boat after the edge: " + client);
		check(onServer.startsWith("east"), "server boat after the edge: " + onServer);
		check(Math.abs(boatY - PlotLayout.SURFACE_Y) < 1.5, "the boat should be on the east face's ground, y=" + boatY);
	}

	/**
	 * Digging straight down near the top face's east edge, one block at a time, as a player would. The
	 * shaft runs on into the east face's share of the planet, where it is a one-block tunnel lying on its
	 * side. Standing on the first block past the edge (a block of the east face), the player must stay
	 * put, upright on the top face, rather than flip back and forth; once that block is dug out they drop
	 * into the hole and, with sticky frames, keep the top face's gravity there, standing (they used to cross and crawl).
	 */
	private static void checkDiggingDownIntoAnEdge(ClientGameTestContext context, TestServerContext server, TestServerConnection connection, BodySpec home) {
		int r = home.halfWidth(), bx = r - 6, top = r + home.terrainAmplitude() + 4;
		// The shaft has been dug down to where the edge's boundary (x = y) runs through it: the player
		// stands on the block at y = bx - 1, which belongs to the east face.
		server.runOnServer(s -> {
			ServerLevel level = s.overworld();
			Vector3i plot = new Vector3i();

			for (int by = bx - 4; by <= top; by++) {
				for (int dx = -1; dx <= 1; dx++) {
					for (int dz = -1; dz <= 1; dz++) {
						boolean shaft = dx == 0 && dz == 0 && by >= bx;
						int cx = bx + dx, cz = dz;
						home.faceTransform(CubeFace.ownerOfCell(cx, by, cz)).bodyCellToPlot(cx, by, cz, plot);
						level.setBlock(new BlockPos(plot.x, plot.y, plot.z), shaft ? Blocks.AIR.defaultBlockState() : Blocks.STONE.defaultBlockState(), 2);
					}
				}
			}
		});
		Frame topFrame = home.frame(CubeFace.POS_Y), east = home.frame(CubeFace.POS_X);
		check(CubeFace.ownerOfCell(bx, bx - 1, 0) == CubeFace.POS_X, "the block under the shaft should belong to the east face");
		// In creative, so one click digs a block out.
		command(server, "gamemode creative @p");
		org.joml.Vector3d start = topFrame.transform().bodyToPlot(new org.joml.Vector3d(bx + 0.5, bx + 3, 0.5), new org.joml.Vector3d());
		launch(server, start.x, start.y, start.z, 0, 0, 0);
		command(server, "execute as @p at @s run tp @s ~ ~ ~ 0 90");
		// (Give the teleport a moment to arrive before waiting to land.)
		context.waitTicks(5);
		context.waitFor(mc -> mc.player.onGround() && isIn(mc.player.getX(), mc.player.getY(), mc.player.getZ(), topFrame), 100);
		long crossingsBefore = dev.outercraft.client.handoff.ClientHandoff.lastCrossingMillis;
		boolean stayed = true;

		for (int i = 0; i < 8; i++) {
			context.waitTicks(5);
			stayed &= context.computeOnClient(mc -> isIn(mc.player.getX(), mc.player.getY(), mc.player.getZ(), topFrame) && mc.player.onGround() && !mc.player.isInWall());
		}

		String standing = context.computeOnClient(mc -> mc.player.getPose() + " at " + bodyPosition(mc, topFrame));
		OuterCraft.LOGGER.info("Standing on the east face's block at the bottom of the shaft: {}, stayed on the top face: {}", standing, stayed);
		check(stayed && dev.outercraft.client.handoff.ClientHandoff.lastCrossingMillis == crossingsBefore,
				"standing on the first block past the edge, the player should stay upright on the top face: " + standing);

		// Dig out the block underfoot, as the player: it belongs to the east face.
		context.runOnClient(mc -> mc.player.setXRot(90));
		context.waitTicks(2);
		String target = context.computeOnClient(mc -> {
			if (mc.hitResult instanceof BlockHitResult hit && hit.getType() == HitResult.Type.BLOCK) {
				mc.gameMode.startDestroyBlock(hit.getBlockPos(), hit.getDirection());
				return dev.outercraft.universe.Universe.layout().geometry().faceAt(hit.getBlockPos().getX()).friendlyName() + " " + mc.level.getBlockState(hit.getBlockPos());
			}

			return "nothing";
		});
		OuterCraft.LOGGER.info("Digging down: aimed at {}", target);
		Vector3i under = home.faceTransform(CubeFace.POS_X).bodyCellToPlot(bx, bx - 1, 0, new Vector3i());
		context.waitFor(mc -> mc.level.getBlockState(new BlockPos(under.x, under.y, under.z)).isAir(), 100);
		boolean dug = false;

		for (int i = 0; i < 40 && !dug; i++) {
			context.waitTick();
			dug = server.computeOnServer(s -> s.overworld().getBlockState(new BlockPos(under.x, under.y, under.z)).isAir());
		}

		check(dug, "the block underfoot should have been dug out");
		// Sticky frames (2026-12-02): they drop into the hole and keep the top face's gravity, standing in the
		// shaft (before, they crossed and lay in the east face's tunnel, on its side).
		context.waitTicks(10);
		long crossed = dev.outercraft.client.handoff.ClientHandoff.lastCrossingMillis;
		boolean inShaft = true;

		for (int i = 0; i < 8; i++) {
			context.waitTicks(5);
			inShaft &= context.computeOnClient(mc -> isIn(mc.player.getX(), mc.player.getY(), mc.player.getZ(), topFrame) && mc.player.getPose() == net.minecraft.world.entity.Pose.STANDING
					&& mc.player.onGround() && !mc.player.isInWall());
		}

		String client = context.computeOnClient(mc -> mc.player.getPose() + (mc.player.isInWall() ? " in the wall" : " free") + " at " + bodyPosition(mc, topFrame));
		OuterCraft.LOGGER.info("After digging into the east face's share: client {}; kept standing in the shaft on the top face: {}", client, inShaft);
		check(inShaft && dev.outercraft.client.handoff.ClientHandoff.lastCrossingMillis == crossed && crossed == crossingsBefore,
				"digging into the east face's share, the player should drop into the hole and keep the top face's gravity: " + client);
		checkServerAgrees(context, server, topFrame, 2);
		context.takeScreenshot("phase6b-standing-after-digging-down-into-an-edge");
	}

	/**
	 * Ladders and vines that start as low as they can on a face's wall, right at an edge, reached by
	 * walking off the neighboring face: the player must take hold and climb them, and climbing back
	 * down must set them on the face they came from. Both orders of the two faces are tried, since
	 * which face a cell exactly on the edge belongs to depends on the order.
	 */
	private static void checkClimbingOverAnEdge(ClientGameTestContext context, TestServerContext server, TestServerConnection connection, BodySpec home) {
		command(server, "gamemode creative @p");
		server.runOnServer(s -> {
			ServerPlayer player = s.getPlayerList().getPlayers().get(0);
			player.getAbilities().flying = false;
			player.onUpdateAbilities();
		});
		climbOverAnEdge(context, server, connection, home, CubeFace.POS_Y, CubeFace.POS_X, Blocks.LADDER, 24, 15);
		climbOverAnEdge(context, server, connection, home, CubeFace.POS_Y, CubeFace.POS_X, Blocks.VINE, 34, 15);
		climbOverAnEdge(context, server, connection, home, CubeFace.POS_X, CubeFace.POS_Y, Blocks.LADDER, 44, 15);
		climbOverAnEdge(context, server, connection, home, CubeFace.POS_X, CubeFace.POS_Y, Blocks.VINE, 54, 15);
		// Looking up while walking, the quarter turn leaves the view facing away from the wall.
		climbOverAnEdge(context, server, connection, home, CubeFace.POS_Y, CubeFace.POS_X, Blocks.LADDER, 64, -20);
	}

	/**
	 * Builds a stone pillar on face {@code onto}, rising from its edge with face {@code from}, with
	 * {@code climbable} on its side toward {@code from} from as low as it can be; then walks the player
	 * off {@code from} toward it, holding forward only, and checks that they climb it and come back down.
	 */
	private static void climbOverAnEdge(ClientGameTestContext context, TestServerContext server, TestServerConnection connection, BodySpec home, CubeFace from, CubeFace onto,
			Block climbable, int bz, float pitch) {
		int r = home.halfWidth();
		Frame fromFrame = home.frame(from), ontoFrame = home.frame(onto);
		String what = climbable.getName().getString() + " from the " + from.friendlyName() + " face onto the " + onto.friendlyName() + " face" + (pitch < 0 ? ", looking up" : "");
		// Cells are given by a height along from's axis (u), one along onto's axis (w), and z.
		server.runOnServer(s -> {
			ServerLevel level = s.overworld();
			Vector3i plot = new Vector3i();

			for (int u = r - 6; u <= r + 10; u++) {
				for (int w = r - 6; w <= r + 10; w++) {
					for (int z = bz - 3; z <= bz + 3; z++) {
						int[] b = bodyCell(from, onto, u, w, z);
						boolean outside = u >= r || w >= r;
						boolean ground = (u == r - 1 && w < r) || (w == r - 1 && u < r);
						boolean pillar = z == bz && u == r - 1 && w >= r && w <= r + 7;

						if (outside || ground) {
							CubeFace owner = CubeFace.ownerOfCell(b[0], b[1], b[2]);
							home.faceTransform(owner).bodyCellToPlot(b[0], b[1], b[2], plot);
							level.setBlock(new BlockPos(plot.x, plot.y, plot.z), ground || pillar ? Blocks.STONE.defaultBlockState() : Blocks.AIR.defaultBlockState(), 2);
						}
					}
				}
			}

			// On the pillar's side toward the other face, in every cell the pillar's face owns.
			FaceTransform map = home.faceTransform(onto);
			org.joml.Vector3d away = map.directionToPlot(new org.joml.Vector3d(from.normalX(), from.normalY(), from.normalZ()), new org.joml.Vector3d());
			net.minecraft.core.Direction outward = net.minecraft.core.Direction.getApproximateNearest(away.x, away.y, away.z);
			BlockState state = climbable == Blocks.LADDER
					? Blocks.LADDER.defaultBlockState().setValue(net.minecraft.world.level.block.LadderBlock.FACING, outward)
					: Blocks.VINE.defaultBlockState().setValue(net.minecraft.world.level.block.VineBlock.PROPERTY_BY_DIRECTION.get(outward.getOpposite()), true);

			for (int w = r; w <= r + 7; w++) {
				int[] b = bodyCell(from, onto, r, w, bz);

				if (CubeFace.ownerOfCell(b[0], b[1], b[2]) == onto) {
					map.bodyCellToPlot(b[0], b[1], b[2], plot);
					level.setBlock(new BlockPos(plot.x, plot.y, plot.z), state, 2);
				}
			}
		});

		// Stand on the first face a few blocks from the edge, facing it, looking a little down as one does walking.
		int[] startCell = bodyCell(from, onto, r, r - 4, bz);
		org.joml.Vector3d start = fromFrame.transform().bodyToPlot(new org.joml.Vector3d(startCell[0] + 0.5, startCell[1] + 0.5, startCell[2] + 0.5), new org.joml.Vector3d());
		org.joml.Vector3d toward = fromFrame.transform().directionToPlot(new org.joml.Vector3d(onto.normalX(), onto.normalY(), onto.normalZ()), new org.joml.Vector3d());
		teleport(server, start.x, Math.floor(start.y), start.z, dev.outercraft.handoff.Handoff.yawOf(toward), pitch);
		settle(context, connection);
		context.waitFor(mc -> mc.player.onGround(), 60);
		context.takeScreenshot("phase6c2-climb-" + climbable.getName().getString().toLowerCase(java.util.Locale.ROOT) + "-from-" + from.friendlyName() + (pitch < 0 ? "-looking-up" : ""));

		context.getInput().holdKey(options -> options.keyUp);
		double highest = Double.NEGATIVE_INFINITY;
		int crossings = 0;
		boolean wasOnto = false;
		StringBuilder trace = new StringBuilder();

		for (int tick = 0; tick < 160 && highest < r + 4; tick++) {
			context.waitTick();
			boolean onOnto = context.computeOnClient(mc -> isIn(mc.player.getX(), mc.player.getY(), mc.player.getZ(), ontoFrame));

			if (onOnto != wasOnto) {
				crossings++;
				wasOnto = onOnto;
			}

			if (onOnto) {
				double height = context.computeOnClient(mc -> axisOf(ontoFrame.transform().plotToBody(new org.joml.Vector3d(mc.player.getX(), mc.player.getY(), mc.player.getZ()),
						new org.joml.Vector3d()), onto));
				highest = Math.max(highest, height);
			}

			if (tick % 10 == 0) {
				trace.append(context.<String, RuntimeException>computeOnClient(mc -> " | " + (isIn(mc.player.getX(), mc.player.getY(), mc.player.getZ(), ontoFrame) ? onto.friendlyName() : from.friendlyName())
						+ (mc.player.onClimbable() ? " climbing" : "") + " " + bodyPosition(mc, isIn(mc.player.getX(), mc.player.getY(), mc.player.getZ(), ontoFrame) ? ontoFrame : fromFrame)
						+ " " + mc.player.getPose() + (mc.player.horizontalCollision ? " against" : "") + (mc.player.onGround() ? " grounded" : "") + " v " + mc.player.getDeltaMovement()
						+ " yaw " + mc.player.getYRot()));
			}
		}

		context.getInput().releaseKey(options -> options.keyUp);
		OuterCraft.LOGGER.info("Climbing {}: highest {} above the ground on the far face, {} crossings{}", what, highest - r, crossings, trace);
		check(highest >= r + 4, "walking into " + what + " the player should climb at least 4 blocks: got to " + (highest - r) + trace);

		// Let go and slide down: off the bottom of the climbable, the player must end up standing on the first face.
		context.waitFor(mc -> mc.player.onGround() && isIn(mc.player.getX(), mc.player.getY(), mc.player.getZ(), fromFrame), 160);
		context.waitTicks(20);
		String after = context.computeOnClient(mc -> (isIn(mc.player.getX(), mc.player.getY(), mc.player.getZ(), fromFrame) ? from.friendlyName() : "elsewhere") + (mc.player.onGround() ? " grounded" : " airborne")
				+ " at " + bodyPosition(mc, fromFrame));
		OuterCraft.LOGGER.info("Climbing back down {}: {}", what, after);
		check(after.startsWith(from.friendlyName() + " grounded"), "sliding down " + what + " the player should land on the " + from.friendlyName() + " face: " + after);
		checkServerAgrees(context, server, fromFrame, 6);
	}

	/** A body cell given by its height along one face's axis, along another's, and z. */
	private static int[] bodyCell(CubeFace first, CubeFace second, int alongFirst, int alongSecond, int z) {
		int[] cell = {0, 0, 0};
		cell[first.axis()] = alongFirst;
		cell[second.axis()] = alongSecond;
		cell[3 - first.axis() - second.axis()] = z;
		return cell;
	}

	private static double axisOf(org.joml.Vector3d bodyPosition, CubeFace face) {
		return bodyPosition.get(face.axis()) * face.sign();
	}

	/** Whether the strip of Cradle's top-east edge that the edge checks use has been made flat. */
	private static boolean homeEdgeFlattened;

	/**
	 * 6d milestone 4: deep caverns. On the test world's biggest planet, the only one with deep layers at
	 * 1.5x, a cell the caverns' noise opens more than 200 blocks down is open in the world, and so is the
	 * space round it; a screenshot inside.
	 */
	private static void checkDeepCaverns(ClientGameTestContext context, TestServerContext server, TestServerConnection connection, Universe universe) {
		BodySpec big = universe.bodies().stream().filter(b -> universe.type(b) != null && universe.type(b) != dev.outercraft.universe.PlanetType.GAS_GIANT
				&& b.kind() == BodySpec.Kind.PLANET).max(java.util.Comparator.comparingInt(BodySpec::halfWidth)).orElseThrow();
		dev.outercraft.worldgen.PlanetUnderground under = dev.outercraft.worldgen.PlanetUnderground.of(big);
		PlanetTerrain terrain = PlanetTerrain.of(big);
		FaceTransform top = big.faceTransform(CubeFace.POS_Y);
		int r = big.halfWidth();
		int[] found = null;

		// The first open cell down the columns near the top face's middle.
		for (int lx = -40; lx <= 40 && found == null; lx += 4) {
			for (int lz = -40; lz <= 40 && found == null; lz += 4) {
				int ground = terrain.groundOffset(CubeFace.POS_Y, lx, lz);

				// Below where they fade in, so at their full size.
				for (int depth = dev.outercraft.worldgen.PlanetUnderground.PLAIN_BELOW + 60; r + ground - 1 - depth > 2 * big.coreHalfWidth() && found == null; depth++) {
					int ly = r + ground - 1 - depth;

					if (under.isCavern(lx, ly, lz, depth) && under.isCavern(lx, ly + 1, lz, depth - 1)) {
						found = new int[] {lx, ly, lz, depth};
					}
				}
			}
		}

		OuterCraft.LOGGER.info("Deep caverns on {} (half-width {}): first open cell found {}", big.name(), r, found == null ? "none" : java.util.Arrays.toString(found));
		check(found != null, big.name() + " should have deep caverns");
		BlockPos at = new BlockPos(top.originX() + found[0], top.originY() + found[1], top.originZ() + found[2]);
		command(server, "gamemode creative @p");
		command(server, "effect give @p minecraft:night_vision 600 0 true");
		teleport(server, at.getX() + 0.5, at.getY(), at.getZ() + 0.5, 0, 10);
		settle(context, connection);
		int[] open = server.computeOnServer(s -> {
			ServerLevel level = s.overworld();
			int air = 0, cells = 0, lava = 0;

			for (BlockPos pos : BlockPos.betweenClosed(at.offset(-12, -12, -12), at.offset(12, 12, 12))) {
				cells++;
				BlockState state = level.getBlockState(pos);
				air += state.isAir() ? 1 : 0;
				lava += state.is(Blocks.LAVA) ? 1 : 0;
			}

			return new int[] {level.getBlockState(at).isAir() ? 1 : 0, air, cells, lava};
		});
		OuterCraft.LOGGER.info("Round the deep cavern cell at {} ({} below the ground): open {}, {} of {} cells round it open, {} lava", at, found[3], open[0] == 1, open[1], open[2], open[3]);
		check(open[0] == 1, "the cavern cell should be open in the world");
		check(open[1] > open[2] / 6, "a deep cavern should be huge: " + open[1] + " of " + open[2]);
		check(open[3] == 0, "the deep caverns should hold no lava: " + open[3]);
		context.runOnClient(mc -> mc.gui.hud.getChat().clearMessages(false));
		context.waitTicks(2);
		// Deep down the chunks round take a while to come.
		context.waitTicks(60);
		connection.waitForChunksRender();
		context.takeScreenshot("phase6d-deep-cavern");
		command(server, "effect clear @p minecraft:night_vision");
	}

	/**
	 * 6d milestone 3: the way to the End. In Pebble's core floats an End portal frame, twelve blocks facing
	 * in, a few with eyes in. An Eye of Ender thrown on Cradle heads the way Pebble's core really is. The
	 * other frame blocks filled with eyes from inside the chamber, the portal opens. Screenshots.
	 */
	private static void checkWayToTheEnd(ClientGameTestContext context, TestServerContext server, TestServerConnection connection, Universe universe, BodySpec pebble) {
		FaceTransform top = pebble.faceTransform(CubeFace.POS_Y);
		int ring = dev.outercraft.universe.EndPortalCore.height(pebble);
		java.util.function.Function<int[], BlockPos> at = c -> new BlockPos(top.originX() + c[0], top.originY() + ring, top.originZ() + c[1]);
		java.util.List<int[]> frameCells = new java.util.ArrayList<>();

		for (int x = -2; x <= 2; x++) {
			for (int z = -2; z <= 2; z++) {
				if (Math.abs(x) == 2 && Math.abs(z) <= 1 || Math.abs(z) == 2 && Math.abs(x) <= 1) {
					frameCells.add(new int[] {x, z});
				}
			}
		}

		// The Orrery round it: the heart at the middle, and the spoke out to the east wall, built in the east face's map, its pillar standing up there.
		int core = pebble.coreHalfWidth();
		Object[] orrery = server.computeOnServer(s -> {
			ServerLevel level = s.overworld();
			Vector3i plot = new Vector3i();
			pebble.faceTransform(CubeFace.NEG_X).bodyCellToPlot(-2, 0, 0, plot);
			BlockState heart = level.getBlockState(new BlockPos(plot.x, plot.y, plot.z));
			pebble.faceTransform(CubeFace.POS_X).bodyCellToPlot(core - 2, 0, 0, plot);
			BlockState spoke = level.getBlockState(new BlockPos(plot.x, plot.y, plot.z));
			return new Object[] {heart, spoke};
		});
		OuterCraft.LOGGER.info("The Orrery in {}'s core: {} at the heart, {} on the east spoke (in the east face's map)", pebble.name(), orrery[0], orrery[1]);
		check(((BlockState) orrery[0]).is(Blocks.CRYING_OBSIDIAN), "the Orrery's heart should be crying obsidian: " + orrery[0]);
		check(((BlockState) orrery[1]).is(Blocks.PURPUR_PILLAR) && ((BlockState) orrery[1]).getValue(net.minecraft.world.level.block.RotatedPillarBlock.AXIS) == net.minecraft.core.Direction.Axis.Y,
				"the east spoke should be purpur pillar standing up in the east face's map: " + orrery[1]);
		// From a corner of the chamber, looking at the middle.
		double corner = core - 2.5;
		teleport(server, top.originX() + corner, top.originY() + corner, top.originZ() + corner, 135, 35);
		settle(context, connection);
		server.runOnServer(s -> s.getPlayerList().getPlayers().get(0).setDeltaMovement(net.minecraft.world.phys.Vec3.ZERO));
		context.runOnClient(mc -> mc.gui.hud.getChat().clearMessages(false));
		context.waitTicks(2);
		context.takeScreenshot("phase6d-orrery");

		int[] frame = server.computeOnServer(s -> {
			int frames = 0, eyes = 0;

			for (int[] c : frameCells) {
				BlockState state = s.overworld().getBlockState(at.apply(c));

				if (state.is(Blocks.END_PORTAL_FRAME)) {
					frames++;
					eyes += state.getValue(net.minecraft.world.level.block.EndPortalFrameBlock.HAS_EYE) ? 1 : 0;
				}
			}

			return new int[] {frames, eyes};
		});
		OuterCraft.LOGGER.info("The End portal frame in {}'s core: {} frame blocks, {} with eyes", pebble.name(), frame[0], frame[1]);
		check(frame[0] == 12 && frame[1] == dev.outercraft.universe.EndPortalCore.EYES_IN, "Pebble's core should hold a frame of 12 with a few eyes in: "
				+ java.util.Arrays.toString(frame));
		teleport(server, top.originX() + 0.5, top.originY() + ring + 4, top.originZ() + 0.5, 0, 90);
		settle(context, connection);
		context.runOnClient(mc -> mc.gui.hud.getChat().clearMessages(false));
		context.waitTicks(2);
		context.takeScreenshot("phase6d-end-portal-frame");

		// An eye thrown on Cradle's top face: it should go the way Pebble's core is from there.
		FaceTransform home = universe.home().faceTransform(CubeFace.POS_Y);
		teleport(server, home.originX() + 0.5, PlotLayout.SURFACE_Y + 40, home.originZ() + 0.5, 0, 0);
		settle(context, connection);
		double[] eye = server.computeOnServer(s -> {
			ServerLevel level = s.overworld();
			ServerPlayer player = s.getPlayerList().getPlayers().get(0);
			BlockPos aim = dev.outercraft.universe.EndPortalCore.eyeTarget(level, player.getBlockX() + 0.5, player.getBlockY() + 1.0, player.getBlockZ() + 0.5);
			net.minecraft.world.item.ItemStack stack = new net.minecraft.world.item.ItemStack(net.minecraft.world.item.Items.ENDER_EYE);
			player.setItemInHand(InteractionHand.MAIN_HAND, stack);
			player.gameMode.useItem(player, level, stack, InteractionHand.MAIN_HAND);
			player.setItemInHand(InteractionHand.MAIN_HAND, net.minecraft.world.item.ItemStack.EMPTY);
			return new double[] {aim.getX() + 0.5 - player.getX(), aim.getY() - player.getY(), aim.getZ() + 0.5 - player.getZ(), player.getX(), player.getY(), player.getZ()};
		});
		context.waitTicks(15);
		double[] flown = server.computeOnServer(s -> {
			var eyes = s.overworld().getEntitiesOfClass(net.minecraft.world.entity.projectile.EyeOfEnder.class, new net.minecraft.world.phys.AABB(eye[3] - 20, eye[4] - 20, eye[5] - 20,
					eye[3] + 20, eye[4] + 20, eye[5] + 20));
			return eyes.isEmpty() ? null : new double[] {eyes.getFirst().getX() - eye[3], eyes.getFirst().getY() - eye[4], eyes.getFirst().getZ() - eye[5]};
		});
		OuterCraft.LOGGER.info("An Eye of Ender thrown on {}: sent toward {} {} {}, gone {}", universe.home().name(), eye[0], eye[1], eye[2],
				flown == null ? "nowhere (none flew)" : flown[0] + " " + flown[1] + " " + flown[2]);
		check(flown != null, "an Eye of Ender thrown on Cradle should fly");
		double along = (flown[0] * eye[0] + flown[1] * eye[1] + flown[2] * eye[2]) / Math.sqrt((flown[0] * flown[0] + flown[1] * flown[1] + flown[2] * flown[2])
				* (eye[0] * eye[0] + eye[1] * eye[1] + eye[2] * eye[2]));
		check(along > 0.6, "the eye should fly the way Pebble's core is: " + along);

		// The rest of the frame filled with eyes from inside the chamber: the portal opens.
		teleport(server, top.originX() + 0.5, top.originY() + ring + 2, top.originZ() + 0.5, 0, 90);
		settle(context, connection);
		int portal = server.computeOnServer(s -> {
			ServerLevel level = s.overworld();
			ServerPlayer player = s.getPlayerList().getPlayers().get(0);

			for (int[] c : frameCells) {
				if (!level.getBlockState(at.apply(c)).getValue(net.minecraft.world.level.block.EndPortalFrameBlock.HAS_EYE)) {
					click(player, level, net.minecraft.world.item.Items.ENDER_EYE, at.apply(c), net.minecraft.core.Direction.UP);
				}
			}

			int open = 0;

			for (int x = -1; x <= 1; x++) {
				for (int z = -1; z <= 1; z++) {
					open += level.getBlockState(at.apply(new int[] {x, z})).is(Blocks.END_PORTAL) ? 1 : 0;
				}
			}

			return open;
		});
		OuterCraft.LOGGER.info("The frame filled: {} of the 9 portal blocks open", portal);
		check(portal == 9, "filling Pebble's frame should open the End portal: " + portal);
		context.runOnClient(mc -> mc.gui.hud.getChat().clearMessages(false));
		context.waitTicks(10);
		context.takeScreenshot("phase6d-end-portal-open");
	}

	/**
	 * 6d milestone 2: the hollow core. Pebble's core is an open chamber (at least 12 blocks across) in rock;
	 * there is no pull at its middle. A shaft bored straight through the moon along its axis: the player,
	 * dropped down it from the top face, falls into the chamber, floats through, and comes out into the
	 * bottom face's map, going up its side of the shaft. A screenshot down the shaft through the chamber.
	 */
	private static void checkHollowCore(ClientGameTestContext context, TestServerContext server, TestServerConnection connection, Universe universe) {
		BodySpec pebble = universe.bodies().get(dev.outercraft.universe.SystemGenerator.HOME_MOON);
		int core = pebble.coreHalfWidth(), shaft = core + 14;
		FaceTransform top = pebble.faceTransform(CubeFace.POS_Y);

		// The chamber, and the rock round it, as generated.
		Object[] made = server.computeOnServer(s -> {
			ServerLevel level = s.overworld();
			BlockState middle = level.getBlockState(new BlockPos(top.originX(), top.originY() + core - 1, top.originZ()));
			BlockState wall = level.getBlockState(new BlockPos(top.originX(), top.originY() + core + 1, top.originZ()));
			return new Object[] {middle, wall, dev.outercraft.physics.BodyGravity.factorAt(level, top.originX() + 0.5, top.originY() + 1, top.originZ() + 0.5),
					dev.outercraft.physics.BodyGravity.factorAt(level, top.originX() + 0.5, top.originY() + 3 * core, top.originZ() + 0.5)};
		});
		OuterCraft.LOGGER.info("{}'s core ({} across): {} inside, {} in its wall; pull {} at the middle, {} at three times its half-width", pebble.name(), 2 * core, made[0], made[1], made[2],
				made[3]);
		check(((BlockState) made[0]).isAir(), pebble.name() + "'s core should be hollow: " + made[0]);
		check(!((BlockState) made[1]).isAir(), pebble.name() + "'s core should be walled in rock: " + made[1]);
		check((double) made[2] == 0 && (double) made[3] > 0, "no pull in the core, the body's own away from it: " + made[2] + ", " + made[3]);

		// A shaft through the middle along the body's y axis, each cell cleared in the map that has it.
		server.runOnServer(s -> {
			ServerLevel level = s.overworld();
			Vector3i plot = new Vector3i();

			for (int by = -shaft; by <= shaft; by++) {
				for (CubeFace face : CubeFace.values()) {
					for (int bx = -1; bx <= 1; bx++) {
						for (int bz = -1; bz <= 1; bz++) {
							if (CubeFace.holds(face, bx + 0.5, by + 0.5, bz + 0.5)) {
								pebble.faceTransform(face).bodyCellToPlot(bx, by, bz, plot);
								level.setBlock(new BlockPos(plot.x, plot.y, plot.z), Blocks.AIR.defaultBlockState(), Block.UPDATE_CLIENTS);
							}
						}
					}
				}
			}
		});
		command(server, "gamemode creative @p");
		command(server, "effect give @p minecraft:night_vision 600 0 true");
		teleport(server, top.originX() + 0.5, top.originY() + shaft - 1, top.originZ() + 0.5, 0, 90);
		settle(context, connection);
		server.runOnServer(s -> {
			ServerPlayer player = s.getPlayerList().getPlayers().get(0);
			player.getAbilities().flying = false;
			player.onUpdateAbilities();
		});
		context.runOnClient(mc -> mc.gui.hud.getChat().clearMessages(false));
		context.waitTicks(2);
		context.takeScreenshot("phase6d-hollow-core-shaft");

		// Dropped down it: watch which face's map the player is in, and how high above the middle.
		java.util.List<String> path = new java.util.ArrayList<>();
		boolean through = false, goingUp = false;

		for (int t = 0; t < 300 && !(through && goingUp); t++) {
			context.waitTicks(1);
			Object[] at = server.computeOnServer(s -> {
				ServerPlayer player = s.getPlayerList().getPlayers().get(0);
				var frame = universe.frameAt(player.getX(), player.getY(), player.getZ());
				return new Object[] {frame == null || !frame.isFace() ? null : frame.face(), frame == null ? 0.0 : player.getY() - frame.transform().originY(), player.getDeltaMovement().y};
			});

			if (path.isEmpty() || !path.getLast().startsWith(String.valueOf(at[0]))) {
				path.add(at[0] + String.format(java.util.Locale.ROOT, " at %.1f moving %.2f", (double) at[1], (double) at[2]));
			}

			through |= at[0] == CubeFace.NEG_Y;
			goingUp = through && (double) at[2] > 0;
		}

		OuterCraft.LOGGER.info("Dropped down the shaft through {}: {}", pebble.name(), path);
		check(through, "the player should come out in the far face's map: " + path);
		check(goingUp, "the player should be going up the far side's shaft: " + path);

		// Inside the chamber, looking across it, and down into the far side's shaft.
		teleport(server, top.originX() + 0.5, top.originY() + core / 2.0, top.originZ() + 0.5, 0, 0);
		settle(context, connection);
		server.runOnServer(s -> s.getPlayerList().getPlayers().get(0).setDeltaMovement(net.minecraft.world.phys.Vec3.ZERO));
		context.runOnClient(mc -> mc.gui.hud.getChat().clearMessages(false));
		context.waitTicks(2);
		context.takeScreenshot("phase6d-hollow-core-inside");
		checkWayToTheEnd(context, server, connection, universe, pebble);
		command(server, "effect clear @p minecraft:night_vision");
	}

	/**
	 * 6d milestone 1: cells exactly on the boundary between two faces are kept in both faces' maps. Along
	 * the flattened stretch of Cradle's edge between its top and east faces, each such cell in the top
	 * face's map (their owner) and in the east face's is the same block (turned to each map's terms). A
	 * log set in the owner's map appears in the other's, turned; stone set in the other's (the copy) is put back as the
	 * owner's log, which is left as it was; air set in the owner's clears both.
	 */
	private static void checkSharedCells(ClientGameTestContext context, TestServerContext server, BodySpec home) {
		context.waitTicks(20);

		// The chunks loaded round the player put in step (a few milliseconds' worth a tick).
		for (int waited = 0; waited < 600 && server.computeOnServer(s -> dev.outercraft.universe.SharedCells.waiting()) > 0; waited += 10) {
			context.waitTicks(10);
		}

		int r = home.halfWidth();
		int[] counts = server.computeOnServer(s -> {
			ServerLevel level = s.overworld();
			int cells = 0, solid = 0, different = 0;
			Vector3i plot = new Vector3i();

			for (int z = 0; z <= 60; z += 3) {
				for (int u = r - 6; u <= r + 2; u++) {
					int[] b = bodyCell(CubeFace.POS_Y, CubeFace.POS_X, u, u, z);
					home.faceTransform(CubeFace.POS_Y).bodyCellToPlot(b[0], b[1], b[2], plot);
					BlockPos owner = new BlockPos(plot.x, plot.y, plot.z);
					java.util.List<dev.outercraft.universe.Seams.Copy> copies = dev.outercraft.universe.Seams.copiesOf(owner.getX(), owner.getY(), owner.getZ());

					if (copies.size() != 1 || copies.getFirst().owner()) {
						different += 1000;
						continue;
					}

					BlockState there = level.getBlockState(copies.getFirst().pos());
					BlockState expected = dev.outercraft.universe.SharedCells.turned(level.getBlockState(owner), copies.getFirst().rotation());
					cells++;
					solid += expected.isAir() ? 0 : 1;
					different += there.equals(expected) ? 0 : 1;
				}
			}

			return new int[] {cells, solid, different};
		});
		OuterCraft.LOGGER.info("Cells on the edge between {}'s top and east faces: {} looked at, {} solid, {} not the same in both maps", home.name(), counts[0], counts[1], counts[2]);
		check(counts[0] > 100 && counts[1] > 40 && counts[2] == 0, "cells on the boundary should be kept, the same, in both faces' maps: " + java.util.Arrays.toString(counts));

		// Kept in step as they change, from either side.
		Object[] steps = server.computeOnServer(s -> {
			ServerLevel level = s.overworld();
			Vector3i plot = new Vector3i();
			int[] b = bodyCell(CubeFace.POS_Y, CubeFace.POS_X, r, r, 20);
			home.faceTransform(CubeFace.POS_Y).bodyCellToPlot(b[0], b[1], b[2], plot);
			BlockPos owner = new BlockPos(plot.x, plot.y, plot.z);
			var copy = dev.outercraft.universe.Seams.copiesOf(owner.getX(), owner.getY(), owner.getZ()).getFirst();
			BlockState log = Blocks.OAK_LOG.defaultBlockState();
			level.setBlock(owner, log, Block.UPDATE_ALL);
			BlockState logThere = level.getBlockState(copy.pos());
			level.setBlock(copy.pos(), Blocks.STONE.defaultBlockState(), Block.UPDATE_ALL);
			BlockState stoneHere = level.getBlockState(owner);
			BlockState copyAfter = level.getBlockState(copy.pos());
			level.setBlock(owner, Blocks.AIR.defaultBlockState(), Block.UPDATE_ALL);
			BlockState airThere = level.getBlockState(copy.pos());
			return new Object[] {logThere, dev.outercraft.universe.SharedCells.turned(log, copy.rotation()), stoneHere, airThere, copyAfter};
		});
		OuterCraft.LOGGER.info("A log set in the owner's map: {} in the other's (expected {}); stone set there: {} in the owner's, {} there after; cleared: {} there", steps[0], steps[1], steps[2], steps[4], steps[3]);
		check(steps[0].equals(steps[1]), "a log set on the boundary should appear in the other map, turned: " + steps[0] + " vs " + steps[1]);
		check(((BlockState) steps[0]).getValue(net.minecraft.world.level.block.RotatedPillarBlock.AXIS) != net.minecraft.core.Direction.Axis.Y,
				"the top face's upright log should lie along another axis in the east face's map: " + steps[0]);
		check(((BlockState) steps[2]).is(Blocks.OAK_LOG), "stone set in a copy should leave the owner's log: " + steps[2]);
		check(steps[4].equals(steps[1]), "a copy changed should be put back as its owner's: " + steps[4]);
		check(((BlockState) steps[3]).isAir(), "a block cleared in the owner's map should be cleared in the other's: " + steps[3]);

		// A torch set from the east face on the ground right at the edge stands on the copy of that ground: before, the east face's map had nothing there.
		BlockState torch = server.computeOnServer(s -> {
			ServerLevel level = s.overworld();
			Vector3i plot = new Vector3i();
			int[] b = bodyCell(CubeFace.POS_Y, CubeFace.POS_X, r - 1, r - 1, 26);
			home.faceTransform(CubeFace.POS_X).bodyCellToPlot(b[0], b[1], b[2], plot);
			BlockPos onIt = new BlockPos(plot.x, plot.y + 1, plot.z);
			level.setBlock(onIt, Blocks.TORCH.defaultBlockState(), Block.UPDATE_ALL);
			// Something changing beside it makes the game ask whether it can still stand there.
			level.setBlock(onIt.above(), Blocks.STONE.defaultBlockState(), Block.UPDATE_ALL);
			level.setBlock(onIt.above(), Blocks.AIR.defaultBlockState(), Block.UPDATE_ALL);
			BlockState there = level.getBlockState(onIt);
			level.setBlock(onIt, Blocks.AIR.defaultBlockState(), Block.UPDATE_ALL);
			return there;
		});
		OuterCraft.LOGGER.info("A torch set on the edge's ground from the east face: {}", torch);
		check(torch.is(Blocks.TORCH), "a torch set from the east face on the ground at the edge should stand: " + torch);
	}

	/**
	 * Reaching across a cube edge (asked for on 2026-12-01): from the top face, at the edge, looking down over it,
	 * a cow standing on the east face just under it is drawn, picked by the crosshair, and hurt by a hit;
	 * a chest there is drawn and opens, and stays open.
	 */
	private static void checkReachAcrossEdge(ClientGameTestContext context, TestServerContext server, TestServerConnection connection, Universe universe) {
		BodySpec home = universe.home();
		flattenHomeEdge(server, home);
		int r = home.halfWidth();
		FaceTransform top = home.faceTransform(CubeFace.POS_Y), east = home.faceTransform(CubeFace.POS_X);
		// The east face's ground is at body x = r; a step over the edge is body y = r - 1.5 there.
		org.joml.Vector3d cowFeet = east.bodyToPlot(new org.joml.Vector3d(r, r - 1.5, 30.5), new org.joml.Vector3d());
		Vector3i chest = east.bodyCellToPlot(r, r - 1, 33, new Vector3i());
		command(server, "gamemode creative @p");
		server.runOnServer(s -> {
			ServerLevel level = s.overworld();
			level.setBlock(new BlockPos(chest.x, chest.y, chest.z), Blocks.CHEST.defaultBlockState(), Block.UPDATE_ALL);
		});
		command(server, "kill @e[type=minecraft:cow]");
		command(server, String.format(java.util.Locale.ROOT, "summon minecraft:cow %.2f %.2f %.2f {NoAI:1b,Tags:[\"across\"]}", cowFeet.x, cowFeet.y, cowFeet.z));
		org.joml.Vector3d stand = top.bodyToPlot(new org.joml.Vector3d(r - 0.6, r, 30.5), new org.joml.Vector3d());
		// The cow's middle and the chest's, as seen from the top face: down the side, past the edge.
		org.joml.Vector3d cowSeen = top.bodyToPlot(new org.joml.Vector3d(r + 0.7, r - 1.5, 30.5), new org.joml.Vector3d());
		org.joml.Vector3d chestSeen = top.bodyToPlot(new org.joml.Vector3d(r + 0.5, r - 0.5, 33.5), new org.joml.Vector3d());
		org.joml.Vector3d eye = new org.joml.Vector3d(stand.x, stand.y + 1.62, stand.z);
		org.joml.Vector3d toCow = cowSeen.sub(eye, new org.joml.Vector3d());
		teleport(server, stand.x, stand.y, stand.z, lookYaw(toCow), lookPitch(toCow));
		server.runOnServer(OuterCraftClientGameTest::stopFlying);
		settle(context, connection);
		// A tilt left from flying in space eases back upright first; then the look is set again.
		context.waitFor(mc -> dev.outercraft.client.view.PlayerOrientation.isUpright() || dev.outercraft.client.view.PlayerOrientation.heldOverEdge(), 200);
		// So close to the edge the view is held, measured from the up between the faces there: the look is set so the view is on the cow.
		lookThroughTheLean(context, server, stand, cowSeen);
		context.runOnClient(mc -> mc.gui.hud.getChat().clearMessages(false));
		context.takeScreenshot("phase6h-reach-across-edge");
		String where = context.computeOnClient(mc -> String.format(java.util.Locale.ROOT, "%s at %.2f %.2f %.2f looking %.1f %.1f", Universe.layout().frameAt(mc.player.getX(), mc.player.getY(), mc.player.getZ()),
				mc.player.getX(), mc.player.getY(), mc.player.getZ(), mc.player.getYRot(), mc.player.getXRot()) + " camera forward " + mc.gameRenderer.mainCamera().forwardVector()
				+ " camera " + mc.gameRenderer.mainCamera().position() + " upright " + dev.outercraft.client.view.PlayerOrientation.isUpright() + " pose " + mc.player.getPose());
		OuterCraft.LOGGER.info("Reaching over the edge from {}", where);

		String picked = context.computeOnClient(mc -> mc.hitResult instanceof net.minecraft.world.phys.EntityHitResult hit ? hit.getEntity().getType().toShortString() : String.valueOf(mc.hitResult == null ? null : mc.hitResult.getType()));
		OuterCraft.LOGGER.info("Over the edge, aiming for the cow seen at {}: hit {}", cowSeen, context.computeOnClient(mc -> mc.hitResult == null ? "nothing" : mc.hitResult.getLocation()
				+ (mc.hitResult instanceof BlockHitResult b ? " " + b.getBlockPos() + " " + mc.level.getBlockState(b.getBlockPos()) : "") + " from eye " + mc.player.getEyePosition(1) + " view " + mc.player.getViewVector(1)
				+ " camera " + mc.gameRenderer.mainCamera().position() + " forward " + mc.gameRenderer.mainCamera().forwardVector()));
		int[] drawn = context.computeOnClient(mc -> new int[] {dev.outercraft.client.render.ForeignFaceRenderer.foreignEntitiesDrawn, dev.outercraft.client.render.ForeignFaceRenderer.foreignBlockEntitiesDrawn});
		OuterCraft.LOGGER.info("Looking over the edge at a cow on the east face: picked {}; drawn from other faces {} entities, {} block entities", picked, drawn[0], drawn[1]);
		check(picked.equals("cow"), "the crosshair should land on the cow over the edge: " + picked);
		check(drawn[0] > 0 && drawn[1] > 0, "the cow and the chest over the edge should be drawn: " + java.util.Arrays.toString(drawn));

		context.runOnClient(mc -> {
			if (mc.hitResult instanceof net.minecraft.world.phys.EntityHitResult hit) {
				mc.gameMode.attack(mc.player, hit.getEntity());
			}
		});
		context.waitTicks(5);
		float health = server.computeOnServer(s -> s.overworld().getEntitiesOfClass(net.minecraft.world.entity.animal.cow.Cow.class, new net.minecraft.world.phys.AABB(cowFeet.x - 3, cowFeet.y - 3,
				cowFeet.z - 3, cowFeet.x + 3, cowFeet.y + 3, cowFeet.z + 3)).stream().map(c -> c.getHealth()).findFirst().orElse(-1f));
		OuterCraft.LOGGER.info("The cow over the edge after a hit: health {}", health);
		check(health >= 0 && health < 10, "a hit across the edge should hurt the cow: health " + health);

		// The chest: picked, opened, and still open a second later.
		lookThroughTheLean(context, server, stand, chestSeen);
		String chestPicked = context.computeOnClient(mc -> mc.hitResult instanceof BlockHitResult hit && hit.getType() == HitResult.Type.BLOCK
				? mc.level.getBlockState(hit.getBlockPos()).getBlock().getName().getString() : String.valueOf(mc.hitResult == null ? null : mc.hitResult.getType()));
		check(chestPicked.equals("Chest"), "the crosshair should land on the chest over the edge: " + chestPicked);
		context.runOnClient(mc -> mc.gameMode.useItemOn(mc.player, InteractionHand.MAIN_HAND, (BlockHitResult) mc.hitResult));
		context.waitTicks(30);
		String screen = context.computeOnClient(mc -> mc.gui.screen() == null ? "none" : mc.gui.screen().getClass().getSimpleName());
		context.takeScreenshot("phase6h-chest-across-edge");
		OuterCraft.LOGGER.info("Opening the chest over the edge: screen {}", screen);
		check(screen.contains("Container") || screen.contains("Chest"), "the chest over the edge should open and stay open: " + screen);
		context.runOnClient(mc -> mc.player.closeContainer());
		command(server, "kill @e[type=minecraft:cow,tag=across]");
		server.runOnServer(s -> s.overworld().setBlock(new BlockPos(chest.x, chest.y, chest.z), Blocks.AIR.defaultBlockState(), Block.UPDATE_ALL));
		server.runOnServer(OuterCraftClientGameTest::letPlayerHover);
	}

	/**
	 * Satellites and space stations round the planets, and space far from any body (asked for on
	 * 2026-12-01): Cradle's station is built, with its supplies; inside it the air is breathable and the
	 * player floats; a window broken pulls them toward it; a satellite has its parts sealed in; and out
	 * between the planets the star pulls but gives no up.
	 */
	private static void checkStations(ClientGameTestContext context, TestServerContext server, TestServerConnection connection, Universe universe) {
		dev.outercraft.universe.OrbitingPlot station = universe.plotsAround(universe.home()).stream()
				.filter(p -> p.kind() == dev.outercraft.universe.OrbitingPlot.Kind.STATION).findFirst().orElse(null);
		dev.outercraft.universe.OrbitingPlot satellite = universe.plotsAround(universe.home()).stream()
				.filter(p -> p.kind() == dev.outercraft.universe.OrbitingPlot.Kind.SATELLITE).findFirst().orElse(null);
		check(station != null && satellite != null, "Cradle should have a station and satellites: " + universe.plotsAround(universe.home()));
		FaceTransform middle = station.transform();
		OuterCraft.LOGGER.info("{}: {} blocks out from {}, {} satellites", station.name(), Math.round(station.orbit().semiMajorAxis()), universe.home().name(),
				universe.plotsAround(universe.home()).size() - 1);

		command(server, "gamemode survival @p");
		command(server, "execute as @p run oc tp " + station.name());
		settle(context, connection);
		context.waitTicks(20);
		context.runOnClient(mc -> mc.gui.hud.getChat().clearMessages(false));
		context.takeScreenshot("phase6h-station-from-its-edge");

		// Inside the hub, by the supplies.
		teleport(server, middle.originX() + 2.5, middle.originY() - 0.5, middle.originZ() + 0.5, 90, 10);
		settle(context, connection);
		context.waitTicks(40);
		context.runOnClient(mc -> mc.gui.hud.getChat().clearMessages(false));
		context.takeScreenshot("phase6h-station-inside");
		Object[] inside = server.computeOnServer(s -> {
			ServerLevel level = s.overworld();
			ServerPlayer player = s.getPlayerList().getPlayers().get(0);
			int supplies = 0;

			for (BlockPos pos : BlockPos.betweenClosed(middle.originX() - 7, middle.originY() - 4, middle.originZ() - 7, middle.originX() + 7, middle.originY() + 4, middle.originZ() + 7)) {
				if (level.getBlockEntity(pos) instanceof net.minecraft.world.level.block.entity.ChestBlockEntity chest
						&& dev.outercraft.worldgen.Stations.STATION_SUPPLIES.equals(chest.getLootTable())) {
					supplies++;
				}
			}

			return new Object[] {supplies, dev.outercraft.environment.SealedRooms.airAt(level, BlockPos.containing(player.getEyePosition())),
					dev.outercraft.physics.Weightless.of(player), player.getAirSupply()};
		});
		OuterCraft.LOGGER.info("Inside {}: {} chests of supplies, air {}, weightless {}, air supply {}", station.name(), inside[0], inside[1], inside[2], inside[3]);
		check((int) inside[0] == 2, "the station should have its two chests of supplies: " + inside[0]);
		check(inside[1] == dev.outercraft.universe.PlanetType.Air.BREATHABLE, "the station's hub should have breathable air: " + inside[1]);
		check((boolean) inside[2], "the station should be weightless");
		context.waitTicks(40);
		int airAfter = server.computeOnServer(s -> s.getPlayerList().getPlayers().get(0).getAirSupply());
		check(airAfter >= (int) inside[3], "the player should lose no air in the station: " + inside[3] + " then " + airAfter);

		// A window broken: the air rushes out through it, pulling the player along.
		BlockPos window = new BlockPos(middle.originX() - 6, middle.originY(), middle.originZ() + 2);
		double[] before = context.computeOnClient(mc -> new double[] {mc.player.getX(), mc.player.getY(), mc.player.getZ()});
		server.runOnServer(s -> s.overworld().setBlock(window, Blocks.AIR.defaultBlockState(), Block.UPDATE_ALL));
		context.waitTicks(20);
		double[] after = context.computeOnClient(mc -> new double[] {mc.player.getX(), mc.player.getY(), mc.player.getZ()});
		double from = Math.sqrt(Math.pow(before[0] - window.getX() - 0.5, 2) + Math.pow(before[1] - window.getY() - 0.5, 2) + Math.pow(before[2] - window.getZ() - 0.5, 2));
		double to = Math.sqrt(Math.pow(after[0] - window.getX() - 0.5, 2) + Math.pow(after[1] - window.getY() - 0.5, 2) + Math.pow(after[2] - window.getZ() - 0.5, 2));
		context.takeScreenshot("phase6h-station-window-broken");
		OuterCraft.LOGGER.info("A window of the station broken: the player went from {} to {} blocks from it in a second", from, to);
		check(to < from - 0.5, "the rushing air should pull the player toward the broken window: " + from + " then " + to);
		// And on through it, thrown out hard.
		context.waitTicks(20);
		double[] thrown = context.computeOnClient(mc -> new double[] {mc.player.getX(), mc.player.getDeltaMovement().length()});
		boolean outside = thrown[0] < window.getX();
		OuterCraft.LOGGER.info("A second later: thrown out through the window {}, moving {} blocks a tick", outside, thrown[1]);
		check(outside, "the rushing air should throw the player out through the broken window: " + java.util.Arrays.toString(thrown));

		// A satellite's parts, sealed in its middle.
		FaceTransform sat = satellite.transform();
		String parts = server.computeOnServer(s -> {
			ServerLevel level = s.overworld();
			level.getChunk(sat.originX() >> 4, sat.originZ() >> 4);
			return level.getBlockEntity(new BlockPos(sat.originX(), sat.originY(), sat.originZ())) instanceof net.minecraft.world.level.block.entity.ChestBlockEntity chest
					? String.valueOf(chest.getLootTable()) : String.valueOf(level.getBlockState(new BlockPos(sat.originX(), sat.originY(), sat.originZ())));
		});
		check(parts.contains("satellite"), "a satellite should have its parts sealed in its middle: " + parts);
		command(server, "execute as @p run oc tp " + satellite.name());
		settle(context, connection);
		context.waitTicks(20);
		context.runOnClient(mc -> mc.gui.hud.getChat().clearMessages(false));
		context.takeScreenshot("phase6h-satellite");

		// Between the planets: Lantern still pulls (too gently to see in two seconds), but gives no up.
		double t = server.computeOnServer(s -> dev.outercraft.universe.UniverseClock.time(s.overworld()));
		org.joml.Vector3d between = null;

		for (double share : new double[] {0.7, 0.6, 0.8, 0.5, 0.9}) {
			org.joml.Vector3d at = new org.joml.Vector3d();
			universe.home().orbit().stateAt(GravityField.mu(universe.star()), t, at, null);
			at.mul(share);
			universe.star().spaceTransform().bodyToPlot(at, at);
			Frame there = universe.frameAt(at.x, at.y, at.z);

			if (there != null && there.body().isStar() && there.isSpace()) {
				between = at;
				break;
			}
		}

		check(between != null, "there should be open space between Lantern and Cradle");
		// Creative (no running out of air out there), but not flying, so nothing holds the player up.
		command(server, "gamemode creative @p");
		server.runOnServer(OuterCraftClientGameTest::stopFlying);
		teleport(server, between.x, between.y, between.z, 0, 0);
		// Nothing to draw out there: only waits for the teleport to land.
		context.waitTicks(20);
		context.waitTicks(20);
		double[] start = context.computeOnClient(mc -> new double[] {mc.player.getX(), mc.player.getY(), mc.player.getZ()});
		context.waitTicks(40);
		double[] end = context.computeOnClient(mc -> new double[] {mc.player.getX(), mc.player.getY(), mc.player.getZ()});
		double drift = Math.sqrt(Math.pow(end[0] - start[0], 2) + Math.pow(end[1] - start[1], 2) + Math.pow(end[2] - start[2], 2));
		boolean weightless = server.computeOnServer(s -> dev.outercraft.physics.Weightless.of(s.getPlayerList().getPlayers().get(0)));
		boolean viewFree = context.computeOnClient(mc -> dev.outercraft.client.view.PlayerOrientation.isFree());
		OuterCraft.LOGGER.info("Between Lantern and Cradle: weightless {}, view free {}, drifted {} blocks in two seconds from rest", weightless, viewFree, drift);
		check(!weightless && viewFree && drift < 0.05, "between the planets Lantern should pull, gently, and give no up: weightless " + weightless + ", view free " + viewFree + ", drifted " + drift);
		command(server, "gamemode creative @p");
		server.runOnServer(OuterCraftClientGameTest::letPlayerHover);
	}

	private static void flattenHomeEdge(TestServerContext server, BodySpec home) {
		if (!homeEdgeFlattened) {
			flattenEdge(server, home, CubeFace.POS_Y, CubeFace.POS_X, -8, 70);
			homeEdgeFlattened = true;
		}
	}

	/**
	 * Since 6c.3 hills and valleys run on over edges. The checks that need a plain cube edge (walking,
	 * building, digging and climbing over it) first put a stretch of one back: across the edge between
	 * two faces that point along their axes, from {@code zFrom} to {@code zTo} along it, the ground is
	 * made flat at the nominal surface, grass over dirt over stone, and everything above it cleared.
	 */
	private static void flattenEdge(TestServerContext server, BodySpec body, CubeFace first, CubeFace second, int zFrom, int zTo) {
		server.runOnServer(s -> {
			ServerLevel level = s.overworld();
			PlanetTerrain terrain = PlanetTerrain.of(body);
			int r = body.halfWidth(), width = 16, below = terrain.maxDepth() + 2, above = terrain.maxRise() + 12;
			Vector3i plot = new Vector3i();
			BlockPos.MutableBlockPos pos = new BlockPos.MutableBlockPos();

			// Cells by their height along the first face's axis (u) and along the second's (w).
			for (int u = r - Math.max(width, below); u <= r + above; u++) {
				for (int w = r - Math.max(width, below); w <= r + above; w++) {
					// Either face's columns within the stretch, from under the deepest valley up.
					if (!(w >= r - width && u >= r - below || u >= r - width && w >= r - below)) {
						continue;
					}

					int height = Math.max(u, w);
					BlockState state = height >= r ? Blocks.AIR.defaultBlockState() : height == r - 1 ? Blocks.GRASS_BLOCK.defaultBlockState()
							: height >= r - 4 ? Blocks.DIRT.defaultBlockState() : Blocks.STONE.defaultBlockState();

					for (int z = zFrom; z <= zTo; z++) {
						int[] b = bodyCell(first, second, u, w, z);
						body.faceTransform(CubeFace.ownerOfCell(b[0], b[1], b[2])).bodyCellToPlot(b[0], b[1], b[2], plot);
						level.setBlock(pos.set(plot.x, plot.y, plot.z), state, Block.UPDATE_CLIENTS | Block.UPDATE_KNOWN_SHAPE);
					}
				}
			}
		});
	}

	/**
	 * A place on one of the edges of a body's top face: the neighboring face, where along the edge
	 * ({@code t}, along the third axis), and how high the ground stands there.
	 */
	private record EdgeSpot(CubeFace side, int t, int height) {
		/** Along the edge: the axis that is neither the top face's nor the side's. */
		private org.joml.Vector3d along() {
			return side.axis() == 0 ? new org.joml.Vector3d(0, 0, 1) : new org.joml.Vector3d(1, 0, 0);
		}

		/** The body point {@code up} along the top face's axis, {@code out} along the side's, {@code at} along the edge. */
		org.joml.Vector3d point(double up, double out, double at) {
			return new org.joml.Vector3d(0, up, 0).fma(out, new org.joml.Vector3d(side.normalX(), side.normalY(), side.normalZ())).fma(at, along());
		}

		/** The body cell whose minimum corner is at those whole-block distances. */
		Vector3i cell(int up, int out, int at) {
			org.joml.Vector3d p = point(up + 0.5, out + 0.5, at + 0.5);
			return new Vector3i((int) Math.floor(p.x), (int) Math.floor(p.y), (int) Math.floor(p.z));
		}

		static EdgeSpot of(PlanetTerrain terrain, CubeFace side, int t) {
			int r = terrain.body().halfWidth();
			EdgeSpot unmeasured = new EdgeSpot(side, t, 0);
			org.joml.Vector3d onEdge = unmeasured.point(r, r, t + 0.5);
			return new EdgeSpot(side, t, terrain.heightAt(onEdge.x, onEdge.y, onEdge.z));
		}
	}

	/** The ground offset of the column of {@code face} that holds the given body cell. */
	private static int columnGround(PlanetTerrain terrain, CubeFace face, Vector3i cell) {
		Vector3i local = face.bodyToLocal().applyCell(cell.x, cell.y, cell.z, new Vector3i());
		return terrain.groundOffset(face, local.x, local.z);
	}

	/**
	 * Whether a walk straight over an edge spot, from {@code from} blocks short of the edge on the top
	 * face, over the hill's corner and down the side face, never has a step up of more than a block.
	 */
	private static boolean walkable(PlanetTerrain terrain, EdgeSpot spot, int from) {
		int r = terrain.body().halfWidth(), last = Integer.MIN_VALUE;

		for (int out = r - from; out <= r + terrain.maxRise(); out++) {
			int g = columnGround(terrain, CubeFace.POS_Y, spot.cell(r, out, spot.t()));

			if (g != PlanetTerrain.NO_GROUND) {
				if (last != Integer.MIN_VALUE && g - last > 1) {
					return false;
				}

				last = g;
			}
		}

		last = Integer.MIN_VALUE;

		for (int up = r + terrain.maxRise(); up >= r - from; up--) {
			int g = columnGround(terrain, spot.side(), spot.cell(up, r, spot.t()));

			if (g != PlanetTerrain.NO_GROUND) {
				if (last != Integer.MIN_VALUE && g - last > 1) {
					return false;
				}

				last = g;
			}
		}

		return true;
	}

	/**
	 * The highest ground on that walk, as the faces' columns hold it. Near an edge a column's cells
	 * lean outward, so the corner a walker crosses can be lower than the ground's height in the edge's
	 * own direction where the ground climbs toward the edge.
	 */
	private static int pathTop(PlanetTerrain terrain, EdgeSpot spot, int from) {
		int r = terrain.body().halfWidth(), top = Integer.MIN_VALUE;

		for (int out = r - from; out <= r + terrain.maxRise(); out++) {
			top = Math.max(top, columnGround(terrain, CubeFace.POS_Y, spot.cell(r, out, spot.t())));
		}

		for (int up = r + terrain.maxRise(); up >= r - from; up--) {
			top = Math.max(top, columnGround(terrain, spot.side(), spot.cell(up, r, spot.t())));
		}

		return top;
	}

	/** Hovers at a body point of a body, in whichever face's map holds it, looking at another. */
	private static void viewFrom(TestServerContext server, BodySpec body, org.joml.Vector3d from, org.joml.Vector3d at) {
		FaceTransform map = body.faceTransform(CubeFace.owner(from.x, from.y, from.z));
		org.joml.Vector3d plot = map.bodyToPlot(from, new org.joml.Vector3d());
		org.joml.Vector3d look = map.directionToPlot(new org.joml.Vector3d(at).sub(from).normalize(), new org.joml.Vector3d());
		teleport(server, plot.x, plot.y, plot.z, dev.outercraft.handoff.Handoff.yawOf(look), (float) Math.toDegrees(-Math.asin(look.y)));
	}

	/**
	 * 6c.3: the ground is measured from the planet's center, so hills and lakes run on over cube edges
	 * as locally bigger and smaller cubes. Around a hill on an edge of Cradle's top face, every block
	 * is ground, water or air just as the ground's math says, in whichever face's map holds it; then
	 * the player walks over the hill's corner from the top face onto the side, with no gap underfoot
	 * and no flipping back and forth, and the server agrees. Screenshots of the hill and of a lake
	 * running over an edge.
	 */
	private static void checkGroundOverEdges(ClientGameTestContext context, TestServerContext server, TestServerConnection connection, BodySpec home) {
		PlanetTerrain terrain = PlanetTerrain.of(home);
		int r = home.halfWidth();
		EdgeSpot hill = null, lake = null;

		// Along all four edges of the top face, away from the corners and from the stretch the edge checks flatten.
		for (CubeFace side : new CubeFace[] {CubeFace.POS_X, CubeFace.NEG_X, CubeFace.POS_Z, CubeFace.NEG_Z}) {
			for (int t = -r + 40; t <= r - 40; t++) {
				if (side == CubeFace.POS_X && t >= -30 && t <= 90) {
					continue;
				}

				EdgeSpot spot = EdgeSpot.of(terrain, side, t);

				// A hill, not a mountain: a few seconds' walk up.
				if (spot.height() >= 6 && spot.height() <= 16 && (hill == null || spot.height() > hill.height()) && walkable(terrain, spot, 6)) {
					hill = spot;
				}

				if (lake == null || spot.height() < lake.height()) {
					lake = spot;
				}
			}
		}

		check(hill != null, "no hill of 6 to 16 blocks on any edge of Cradle's top face that can be walked over");
		EdgeSpot spot = hill;
		CubeFace side = spot.side();
		Frame topFrame = home.frame(CubeFace.POS_Y), sideFrame = home.frame(side);
		OuterCraft.LOGGER.info("A hill {} blocks high on the edge between the top and {} faces, {} along it; the lowest place on those edges is {} blocks", spot.height(),
				side.friendlyName(), spot.t(), lake.height());

		// The blocks around the hill's corner, in whichever map holds each, are what the ground's math says.
		String wrong = server.computeOnServer(s -> {
			ServerLevel level = s.overworld();
			Vector3i plot = new Vector3i();
			int cells = 0, bad = 0;
			String first = "";

			for (int up = r - 6; up <= r + spot.height() + 3; up++) {
				for (int out = r - 6; out <= r + spot.height() + 3; out++) {
					for (int at = spot.t() - 2; at <= spot.t() + 2; at++) {
						Vector3i b = spot.cell(up, out, at);
						home.faceTransform(CubeFace.ownerOfCell(b.x, b.y, b.z)).bodyCellToPlot(b.x, b.y, b.z, plot);
						BlockState state = level.getBlockState(new BlockPos(plot.x, plot.y, plot.z));
						boolean ground = terrain.isGround(b.x, b.y, b.z), water = terrain.isWater(b.x, b.y, b.z);
						boolean earth = state.is(net.minecraft.tags.BlockTags.DIRT) || state.is(net.minecraft.tags.BlockTags.BASE_STONE_OVERWORLD)
								|| state.is(net.minecraft.tags.BlockTags.SAND) || state.is(Blocks.GRAVEL);
						// (Ground may hold a cave, or a spring the game put there.)
						boolean ok = ground ? !state.is(Blocks.AIR)
								: water ? state.getFluidState().is(net.minecraft.tags.FluidTags.WATER) || state.is(Blocks.ICE) : !earth;
						cells++;

						if (!ok) {
							bad++;

							if (first.isEmpty()) {
								first = " (first at " + b.x + " " + b.y + " " + b.z + ": " + state + ", should be " + (ground ? "ground" : water ? "water" : "empty") + ")";
							}
						}
					}
				}
			}

			OuterCraft.LOGGER.info("Around the hill at the edge: {} cells, {} not as the ground says{}", cells, bad, first);
			return bad == 0 ? "" : bad + " of " + cells + first;
		});
		check(wrong.isEmpty(), "blocks around the hill at the edge are not as the ground says: " + wrong);

		// A clear way over it: trees and anything else standing there taken away, cave mouths filled.
		server.runOnServer(s -> {
			ServerLevel level = s.overworld();
			Vector3i plot = new Vector3i();

			for (int up = r - 12; up <= r + terrain.maxRise() + 12; up++) {
				for (int out = r - 12; out <= r + terrain.maxRise() + 12; out++) {
					for (int at = spot.t() - 1; at <= spot.t() + 1; at++) {
						Vector3i b = spot.cell(up, out, at);
						home.faceTransform(CubeFace.ownerOfCell(b.x, b.y, b.z)).bodyCellToPlot(b.x, b.y, b.z, plot);
						BlockPos pos = new BlockPos(plot.x, plot.y, plot.z);
						BlockState state = level.getBlockState(pos);

						if (terrain.isGround(b.x, b.y, b.z)) {
							if (state.isAir() || !state.getFluidState().isEmpty()) {
								level.setBlock(pos, Blocks.STONE.defaultBlockState(), Block.UPDATE_CLIENTS | Block.UPDATE_KNOWN_SHAPE);
							}
						} else if (!terrain.isWater(b.x, b.y, b.z) && !state.isAir()) {
							level.setBlock(pos, Blocks.AIR.defaultBlockState(), Block.UPDATE_CLIENTS | Block.UPDATE_KNOWN_SHAPE);
						}
					}
				}
			}
		});

		// Stand on the top face six blocks short of the edge, facing it, in survival (holding jump in
		// creative would switch flying on).
		int startGround = columnGround(terrain, CubeFace.POS_Y, spot.cell(r, r - 6, spot.t()));
		org.joml.Vector3d start = topFrame.transform().bodyToPlot(spot.point(r + startGround, r - 5.5, spot.t() + 0.5), new org.joml.Vector3d());
		org.joml.Vector3d toward = topFrame.transform().directionToPlot(new org.joml.Vector3d(side.normalX(), side.normalY(), side.normalZ()), new org.joml.Vector3d());
		command(server, "gamemode survival @p");
		teleport(server, start.x, start.y + 0.05, start.z, dev.outercraft.handoff.Handoff.yawOf(toward), 15);
		settle(context, connection);
		context.waitFor(mc -> mc.player.onGround(), 100);
		context.takeScreenshot("phase6c3-walking-over-a-hill-at-an-edge");

		context.getInput().holdKey(options -> options.keyUp);
		context.getInput().holdKey(options -> options.keyJump);
		int crossings = 0, onSide = 0;
		boolean wasOnSide = false;
		double highest = Double.NEGATIVE_INFINITY, worst = 0;
		// How the view leans over the edge: most before crossing, at the crossing, and the most it turned in a tick.
		double leanAtCrossing = -1, leanSteepest = 0;
		StringBuilder trace = new StringBuilder();

		for (int tick = 0; tick < 200 && onSide < 30; tick++) {
			context.waitTick();
			boolean nowOnSide = context.computeOnClient(mc -> isIn(mc.player.getX(), mc.player.getY(), mc.player.getZ(), sideFrame));

			if (nowOnSide != wasOnSide) {
				crossings++;
				wasOnSide = nowOnSide;
			}

			onSide = nowOnSide ? onSide + 1 : 0;
			Frame frame = nowOnSide ? sideFrame : topFrame;
			double[] state = context.computeOnClient(mc -> {
				org.joml.Vector3d p = frame.transform().plotToBody(new org.joml.Vector3d(mc.player.getX(), mc.player.getY(), mc.player.getZ()), new org.joml.Vector3d());
				double height = CubeFace.height(p.x, p.y, p.z), k = r / height;
				// How far the feet are from the top of the ground in their direction from the center.
				double off = height - (r + terrain.heightAt(p.x * k, p.y * k, p.z * k));
				return new double[] {height, off, mc.player.onGround() ? 1 : 0};
			});
			highest = Math.max(highest, state[0]);

			if (state[2] > 0) {
				worst = Math.max(worst, Math.abs(state[1]));
			}

			// The camera's up, physically (with the player's own pitch): how far it is from the top face's up.
			double leanNow = context.computeOnClient(mc -> {
				org.joml.Vector3f up = mc.gameRenderer.mainCamera().rotation().transform(new org.joml.Vector3f(0, 1, 0));
				org.joml.Vector3d body = frame.transform().directionToBody(new org.joml.Vector3d(up.x, up.y, up.z), new org.joml.Vector3d());
				return Math.toDegrees(Math.acos(Math.clamp(body.dot(CubeFace.POS_Y.normalX(), CubeFace.POS_Y.normalY(), CubeFace.POS_Y.normalZ()), -1, 1)));
			});

			if (leanAtCrossing < 0) {
				// The first look, kept: how far the view ever turns from it.
				leanAtCrossing = leanNow;
			}

			leanSteepest = Math.max(leanSteepest, Math.abs(leanNow - leanAtCrossing));

			if (tick % 10 == 0) {
				trace.append(String.format(java.util.Locale.ROOT, " | %s %.2f above, %+.2f from the ground%s", nowOnSide ? side.friendlyName() : "top", state[0] - r, state[1],
						state[2] > 0 ? " grounded" : ""));
			}
		}

		context.getInput().releaseKey(options -> options.keyJump);
		context.getInput().releaseKey(options -> options.keyUp);
		context.waitTicks(20);
		String after = context.computeOnClient(mc -> (isIn(mc.player.getX(), mc.player.getY(), mc.player.getZ(), sideFrame) ? side.friendlyName() : "top") + (mc.player.onGround() ? " grounded" : " airborne")
				+ " at " + bodyPosition(mc, isIn(mc.player.getX(), mc.player.getY(), mc.player.getZ(), sideFrame) ? sideFrame : topFrame));
		OuterCraft.LOGGER.info("Walking over the hill at the edge: highest {} above the nominal surface (the hill is {}), {} crossings, feet at most {} from the ground's top; now {}{}",
				highest - r, spot.height(), crossings, worst, after, trace);
		int top = pathTop(terrain, spot, 6);
		check(highest >= r + top - 1, "the walk should go over the top of the hill (" + top + " up), got to " + (highest - r) + trace);
		check(crossings == 1, "the player should cross onto the " + side.friendlyName() + " face once, crossed " + crossings + " times" + trace);
		check(after.startsWith(side.friendlyName() + " grounded"), "after walking over the hill the player should stand on the " + side.friendlyName() + " face: " + after);
		check(worst <= 1.6, "standing on the ground, the feet should be on its top, but were " + worst + " off" + trace);
		// Walking over the edge the view does not turn at all (it is held as it was: PlayerOrientation.held). Facing
		// straight over, looking a little down, nothing is rolled sideways: past it the player is simply upright, looking the same way.
		boolean heldAfter = context.computeOnClient(mc -> dev.outercraft.client.view.PlayerOrientation.heldOverEdge());
		boolean uprightAfter = context.computeOnClient(mc -> dev.outercraft.client.view.PlayerOrientation.isUpright());
		OuterCraft.LOGGER.info("The view walking over the edge: turned at most {} degrees from how it started; still held after {}, upright {}", leanSteepest, heldAfter,
				uprightAfter);
		check(leanSteepest < 3, "walking over the edge the view should not turn: " + leanSteepest + " degrees");
		check(uprightAfter, "past the edge, having looked straight over it, the player should be upright again");
		checkServerAgrees(context, server, sideFrame, 2);
		command(server, "gamemode creative @p");
		server.runOnServer(OuterCraftClientGameTest::letPlayerHover);

		// The hill in profile, seen along the edge from a little above it.
		int h = spot.height();
		viewFrom(server, home, spot.point(r + h + 8, r + h + 8, spot.t() + 60.5), spot.point(r + h / 2.0, r + h / 2.0, spot.t() + 0.5));
		settle(context, connection);
		context.waitTicks(60);
		context.runOnClient(mc -> mc.gui.hud.getChat().clearMessages(false));
		context.takeScreenshot("phase6c3-a-hill-over-an-edge");

		// The lowest place on those edges: a lake there runs on over the edge too, if it is below the
		// water. Seen from above and outside the edge, so the water's surface turns the corner.
		if (lake.height() <= PlanetTerrain.SEA_LEVEL_OFFSET - 2) {
			viewFrom(server, home, lake.point(r + 16, r + 16, lake.t() + 24.5), lake.point(r - 2, r - 2, lake.t() + 0.5));
			settle(context, connection);
			context.waitTicks(60);
			context.runOnClient(mc -> mc.gui.hud.getChat().clearMessages(false));
			context.takeScreenshot("phase6c3-a-lake-over-an-edge");
		} else {
			OuterCraft.LOGGER.info("No lake on the edges of Cradle's top face this time (the lowest place is {} blocks)", lake.height());
		}
	}

	/**
	 * 6c.3 milestone 2: Cradle has continents, seas and mountain ranges. Its highest peak, found from
	 * the ground's math, is built in the world as a peak biome, at the height the math says and under
	 * the build limit. Screenshots of the range from beside it and of a coast from out at sea.
	 */
	private static void checkLandforms(ClientGameTestContext context, TestServerContext server, TestServerConnection connection, BodySpec home) {
		PlanetTerrain terrain = PlanetTerrain.of(home);
		int r = home.halfWidth(), hills = home.terrainAmplitude();
		int[] peak = {Integer.MIN_VALUE, 0, 0, 0}; // height, face, x, z
		int[] coast = null; // face, x, z, toward the sea x, z

		for (CubeFace face : CubeFace.values()) {
			for (int x = -r + 12; x < r - 12; x += 3) {
				for (int z = -r + 12; z < r - 12; z += 3) {
					int g = terrain.groundOffset(face, x, z);

					if (g > peak[0]) {
						peak = new int[] {g, face.ordinal(), x, z};
					}

					// A beach well inside the face, open sea one way and land the other.
					if (coast == null && g >= 0 && g <= 2 && Math.max(Math.abs(x), Math.abs(z)) < r - 60) {
						for (int[] d : new int[][] {{1, 0}, {-1, 0}, {0, 1}, {0, -1}}) {
							if (terrain.groundOffset(face, x + 30 * d[0], z + 30 * d[1]) <= -8 && terrain.groundOffset(face, x - 30 * d[0], z - 30 * d[1]) >= 2) {
								coast = new int[] {face.ordinal(), x, z, d[0], d[1]};
								break;
							}
						}
					}
				}
			}
		}

		// The very top, near the best of the coarse search.
		CubeFace peakFace = CubeFace.values()[peak[1]];

		for (int x = peak[2] - 3; x <= peak[2] + 3; x++) {
			for (int z = peak[3] - 3; z <= peak[3] + 3; z++) {
				int g = terrain.groundOffset(peakFace, x, z);

				if (g > peak[0]) {
					peak = new int[] {g, peak[1], x, z};
				}
			}
		}

		int height = peak[0], peakX = peak[2], peakZ = peak[3];
		OuterCraft.LOGGER.info("Cradle's highest peak: {} blocks on its {} face at {}, {} (hills {}, highest allowed {})", height, peakFace.friendlyName(), peakX, peakZ, hills,
				terrain.maxRise());
		check(height >= 2 * hills, "Cradle's mountains should rise at least twice its hills' height, the highest is " + height);

		command(server, "gamemode creative @p");
		command(server, "execute as @p run oc tp cradle " + peakFace.friendlyName() + " " + peakX + " " + peakZ);
		settle(context, connection);
		String[] there = server.computeOnServer(s -> {
			ServerLevel level = s.overworld();
			FaceTransform map = home.faceTransform(peakFace);
			BlockPos top = new BlockPos(map.originX() + peakX, map.originY() + r + height - 1, map.originZ() + peakZ);
			int limit = map.originY() + (int) Math.floor(home.buildRadius());
			return new String[] {level.getBiome(top.above()).getRegisteredName(), String.valueOf(level.getBlockState(top).isSolid()), String.valueOf(!level.getBlockState(top.above()).isSolid() && (level.getBlockState(top.above(2)).isAir() || level.getBlockState(top.above(2)).is(net.minecraft.tags.BlockTags.LEAVES))),
					level.getBlockState(top).toString(), String.valueOf(top.getY()), String.valueOf(limit), level.getBlockState(top.above()) + " " + level.getBlockState(top.above(2)) + " " + level.getBlockState(top.above(3))};
		});
		OuterCraft.LOGGER.info("On the peak: biome {}, top block {} at y {} (solid {}, open above {}; above it {}), build limit y {}", there[0], there[3], there[4], there[1], there[2], there[6], there[5]);
		check(java.util.Set.of("minecraft:frozen_peaks", "minecraft:jagged_peaks", "minecraft:stony_peaks", "minecraft:snowy_slopes").contains(there[0]),
				"the highest peak should be a peak biome, not " + there[0]);
		// (Open above, but for a tree's crown hanging over it: the game's own azaleas grow from lush caves below, anywhere on Cradle.)
		check(there[1].equals("true") && there[2].equals("true"), "the peak's top should be solid ground at the height the ground's math says, open above: " + there[3] + " under " + there[6]);
		check(Integer.parseInt(there[4]) < Integer.parseInt(there[5]), "the peak should be under the build limit");

		// The range, from a little lower down and some way off, in whichever direction the ground falls away most.
		server.runOnServer(OuterCraftClientGameTest::letPlayerHover);
		double[] best = {Double.MAX_VALUE, 1, 0};

		for (int i = 0; i < 8; i++) {
			double angle = i * Math.PI / 4, dx = Math.cos(angle), dz = Math.sin(angle);
			int x = (int) Math.round(peakX + 90 * dx), z = (int) Math.round(peakZ + 90 * dz);

			if (Math.max(Math.abs(x), Math.abs(z)) < r - 4 && terrain.groundOffset(peakFace, x, z) < best[0]) {
				best = new double[] {terrain.groundOffset(peakFace, x, z), dx, dz};
			}
		}

		org.joml.Vector3d from = peakFace.localToBody().apply(new org.joml.Vector3d(peakX + 90 * best[1], r + height - 6, peakZ + 90 * best[2]), new org.joml.Vector3d());
		org.joml.Vector3d at = peakFace.localToBody().apply(new org.joml.Vector3d(peakX + 0.5, r + height - 18, peakZ + 0.5), new org.joml.Vector3d());
		viewFrom(server, home, from, at);
		settle(context, connection);
		command(server, "execute as @p at @s run oc time until noon");
		context.waitTicks(80);
		context.runOnClient(mc -> mc.gui.hud.getChat().clearMessages(false));
		context.takeScreenshot("phase6c3-a-mountain-range");

		// A coast, from out at sea a little above the water.
		check(coast != null, "Cradle should have a coast with open sea on one side and land on the other");
		CubeFace coastFace = CubeFace.values()[coast[0]];
		int[] c = coast;
		from = coastFace.localToBody().apply(new org.joml.Vector3d(c[1] + 40 * c[3] + 0.5, r + 10, c[2] + 40 * c[4] + 0.5), new org.joml.Vector3d());
		at = coastFace.localToBody().apply(new org.joml.Vector3d(c[1] - 10 * c[3] + 0.5, r + 2, c[2] - 10 * c[4] + 0.5), new org.joml.Vector3d());
		OuterCraft.LOGGER.info("A coast on Cradle's {} face at {}, {}, the sea toward {}, {}", coastFace.friendlyName(), c[1], c[2], c[3], c[4]);
		viewFrom(server, home, from, at);
		settle(context, connection);
		command(server, "execute as @p at @s run oc time until noon");
		context.waitTicks(80);
		context.runOnClient(mc -> mc.gui.hud.getChat().clearMessages(false));
		context.takeScreenshot("phase6c3-a-coast");
		String seaBlock = server.computeOnServer(s -> {
			FaceTransform map = home.faceTransform(coastFace);
			return s.overworld().getBlockState(new BlockPos(map.originX() + c[1] + 30 * c[3], map.originY() + r + PlanetTerrain.SEA_LEVEL_OFFSET - 1, map.originZ() + c[2] + 30 * c[4])).toString();
		});
		check(seaBlock.contains("water") || seaBlock.contains("ice"), "out from the coast should be sea, found " + seaBlock);
	}

	/**
	 * On the heaviest planet in the system, a jump must still clear one block, so a one-block step can be
	 * walked up by jumping.
	 */
	private static void checkJumpingOnAHeavyPlanet(ClientGameTestContext context, TestServerContext server, TestServerConnection connection, Universe universe) {
		BodySpec heavy = universe.bodies().stream().filter(b -> b.kind() == BodySpec.Kind.PLANET)
				.max(java.util.Comparator.comparingDouble(dev.outercraft.physics.BodyGravity::factor)).orElseThrow();
		double factor = dev.outercraft.physics.BodyGravity.factor(heavy);
		int r = heavy.halfWidth(), floor = r + heavy.terrainAmplitude() + 4;
		FaceTransform top = heavy.faceTransform(CubeFace.POS_Y);
		server.runOnServer(s -> {
			ServerLevel level = s.overworld();
			Vector3i plot = new Vector3i();

			for (int bx = -4; bx <= 4; bx++) {
				for (int bz = -3; bz <= 3; bz++) {
					for (int by = floor; by <= floor + 6; by++) {
						boolean stone = by == floor || (by == floor + 1 && bx == 2);
						top.bodyCellToPlot(bx, by, bz, plot);
						level.setBlock(new BlockPos(plot.x, plot.y, plot.z), stone ? Blocks.STONE.defaultBlockState() : Blocks.AIR.defaultBlockState(), 2);
					}
				}
			}
		});
		command(server, "gamemode survival @p");
		org.joml.Vector3d start = top.bodyToPlot(new org.joml.Vector3d(-2.5, floor + 1, 0.5), new org.joml.Vector3d());
		org.joml.Vector3d toward = top.directionToPlot(new org.joml.Vector3d(1, 0, 0), new org.joml.Vector3d());
		teleport(server, start.x, start.y, start.z, dev.outercraft.handoff.Handoff.yawOf(toward), 0);
		settle(context, connection);
		context.waitFor(mc -> mc.player.onGround(), 60);

		// One standing jump: how high do the feet get?
		double ground = context.computeOnClient(mc -> mc.player.getY());
		context.getInput().holdKey(options -> options.keyJump);
		context.waitTicks(2);
		context.getInput().releaseKey(options -> options.keyJump);
		double peak = ground;

		for (int tick = 0; tick < 30; tick++) {
			context.waitTick();
			peak = Math.max(peak, context.computeOnClient(mc -> mc.player.getY()));
		}

		// Then walk into the step while jumping.
		context.getInput().holdKey(options -> options.keyUp);
		context.getInput().holdKey(options -> options.keyJump);
		context.waitTicks(40);
		context.getInput().releaseKey(options -> options.keyJump);
		context.getInput().releaseKey(options -> options.keyUp);
		context.waitTicks(20);
		double onStep = context.computeOnClient(mc -> mc.player.getY()) - ground;
		OuterCraft.LOGGER.info("On {} (gravity {}x) a jump lifts the feet {} blocks; after jumping at a one-block step the feet are {} up", heavy.name(), factor, peak - ground, onStep);
		check(peak - ground >= 1.03, "a jump on " + heavy.name() + " at " + factor + "x gravity should clear a block: " + (peak - ground));
		check(Math.abs(onStep - 1) < 0.01, "jumping at a one-block step on " + heavy.name() + " should get the player on top of it: " + onStep);
		command(server, "gamemode creative @p");
	}

	/** Where the client player's feet are, in the body's coordinates, as seen from a frame's map. */
	private static String bodyPosition(net.minecraft.client.Minecraft mc, Frame frame) {
		return frame.transform().plotToBody(new org.joml.Vector3d(mc.player.getX(), mc.player.getY(), mc.player.getZ()), new org.joml.Vector3d())
				.toString(java.text.NumberFormat.getInstance(java.util.Locale.ROOT));
	}

	/**
	 * Phase 4a: orbit the moon, fire a rocket while in orbit, fall back in through the ceiling, and
	 * fly back out through it. Client and server must agree where the player is throughout.
	 */
	private static void checkSpaceFlight(ClientGameTestContext context, TestServerContext server) {
		BodySpec moon = Universe.layout().byName("pebble").orElseThrow();
		Frame space = moon.spaceFrame();
		FaceTransform spaceMap = moon.spaceTransform();
		double radius = moon.ceilingRadius() + 32;
		double speed = GravityField.circularSpeed(moon, radius);

		// A circular orbit: the distance from the center and the speed must hold, and the player must
		// sweep round at the rate the math says.
		command(server, "execute as @p run oc orbit pebble");
		context.waitFor(mc -> isIn(mc.player.getX(), mc.player.getY(), mc.player.getZ(), space), 200);
		context.waitTicks(20);
		double[] start = flightState(context, spaceMap);
		context.waitTicks(300);
		double[] later = flightState(context, spaceMap);
		double ticks = later[4] - start[4];
		double swept = Math.atan2(later[2], later[0]) - Math.atan2(start[2], start[0]);
		OuterCraft.LOGGER.info("Orbit of {}: wanted radius {} speed {}; after {} ticks radius {} -> {}, speed {} -> {}, height off the orbit's plane {}, swept {} degrees (expected {})",
				moon.name(), radius, speed, ticks, len(start), len(later), start[3], later[3], later[1], Math.toDegrees(swept), Math.toDegrees(speed / radius * ticks));
		check(Math.abs(len(start) - radius) < radius * 0.01 && Math.abs(len(later) - radius) < radius * 0.01, "orbit radius drifted: " + len(start) + " then " + len(later) + ", wanted " + radius);
		check(Math.abs(later[3] - speed) < speed * 0.02, "orbit speed is " + later[3] + ", wanted " + speed);
		check(Math.abs(later[1]) < 1, "orbit left its plane by " + later[1]);
		check(Math.abs(swept / ticks - speed / radius) < 0.05 * speed / radius, "swept " + swept + " radians in " + ticks + " ticks, expected " + speed / radius * ticks);
		checkServerAgrees(context, server, space, 8);

		// Phase 4c: all the way round, the camera keeps the moon underfoot and keeps facing the way the
		// player is going (they started out facing that way).
		double upright = cameraUpAwayFromCenter(context, spaceMap);
		double ahead = context.computeOnClient(mc -> {
			net.minecraft.world.phys.Vec3 v = mc.player.getDeltaMovement().normalize();
			org.joml.Vector3fc forward = mc.gameRenderer.mainCamera().forwardVector();
			return forward.x() * v.x + forward.y() * v.y + forward.z() * v.z;
		});
		OuterCraft.LOGGER.info("In orbit the camera's up is {} aligned with 'away from the moon' and its forward {} aligned with the direction of travel (1 is perfect)", upright, ahead);
		check(upright > 0.999, "in orbit the camera's up should point away from the moon, alignment " + upright);
		check(ahead > 0.99, "in orbit the camera should still face the direction of travel, alignment " + ahead);

		// Open the elytra and fire one rocket along the direction of travel: in space that is plain
		// thrust, so the player ends up faster by the rocket's burn time (20 to 31 ticks), not at the fixed
		// speed the game would normally force (which here would be a gain of over 1.1).
		command(server, "item replace entity @p armor.chest with minecraft:elytra");
		command(server, "item replace entity @p weapon.mainhand with minecraft:firework_rocket");
		context.waitTicks(10);
		context.runOnClient(mc -> {
			aim(mc, mc.player.getDeltaMovement().normalize());

			if (mc.player.tryToStartFallFlying()) {
				mc.player.connection.send(new net.minecraft.network.protocol.game.ServerboundPlayerCommandPacket(mc.player, net.minecraft.network.protocol.game.ServerboundPlayerCommandPacket.Action.START_FALL_FLYING));
			}
		});
		context.waitTicks(10);
		check(context.computeOnClient(mc -> mc.player.isFallFlying()), "elytra did not open in space");
		double before = flightState(context, spaceMap)[3];
		context.runOnClient(mc -> mc.gameMode.useItem(mc.player, InteractionHand.MAIN_HAND));
		context.waitTicks(50);
		double gained = flightState(context, spaceMap)[3] - before;
		OuterCraft.LOGGER.info("One rocket in space added {} blocks a tick ({} per tick of burn)", gained, SpacePhysics.ROCKET_THRUST);
		check(gained > SpacePhysics.ROCKET_THRUST * 17 && gained < SpacePhysics.ROCKET_THRUST * 34, "one rocket changed the speed by " + gained);
		checkServerAgrees(context, server, space, 8);
		command(server, "clear @p");

		// Falling in: start just outside the ceiling on the home planet's east side (in space's fixed
		// axes), moving inwards. The planet turns, so which face is below depends on the moment; passing
		// the ceiling must put the player in that face's map, at the same place, still falling.
		BodySpec home = Universe.layout().home();
		FaceTransform homeSpace = home.spaceTransform();
		launch(server, homeSpace.originX() + home.ceilingRadius() + 40, homeSpace.originY() + 20, homeSpace.originZ() - 30, -1, 0, 0);
		context.waitFor(mc -> {
			Frame f = Universe.layout().frameAt(mc.player.getX(), mc.player.getY(), mc.player.getZ());
			return f != null && f.body().index() == home.index() && f.isFace();
		}, 200);
		Frame landedIn = context.computeOnClient(mc -> Universe.layout().frameAt(mc.player.getX(), mc.player.getY(), mc.player.getZ()));
		double[] fell = spaceState(context);
		double sinking = (fell[0] * fell[3] + fell[1] * fell[4] + fell[2] * fell[5]) / Math.sqrt(fell[0] * fell[0] + fell[1] * fell[1] + fell[2] * fell[2]);
		// The view must not snap: "up" was away from the planet in space and still is, now in the
		// face's axes, the instant after crossing.
		double uprightBelow = cameraUpAwayFromCenter(context, landedIn.transform());
		check(uprightBelow > 0.995, "after falling in, the camera's up should still point away from the planet, alignment " + uprightBelow);
		OuterCraft.LOGGER.info("Fell in through the ceiling into the {} face: position in space's axes {} {} {}, speed toward the center {}",
				landedIn.friendlyName(), fell[0], fell[1], fell[2], -sinking);
		check(Math.abs(fell[1] - 20) < 3 && Math.abs(fell[2] + 30) < 3 && fell[0] > home.ceilingRadius() - 12, "arrived in the wrong place: " + fell[0] + " " + fell[1] + " " + fell[2]);
		check(sinking < -0.5, "should still be moving toward the ground, speed " + sinking);
		context.waitTicks(10);
		checkServerAgrees(context, server, landedIn, 8);

		// Flying out: from just under the ceiling above the top face, moving up fast. Out in space it is
		// still over the same spot of the turning planet, now moving with the ground as well.
		Frame top = home.frame(CubeFace.POS_Y);
		FaceTransform topMap = top.transform();
		launch(server, topMap.originX() + 40.5, topMap.originY() + home.ceilingRadius() - 12, topMap.originZ() + 0.5, 0, 1.5, 0);
		context.waitFor(mc -> isIn(mc.player.getX(), mc.player.getY(), mc.player.getZ(), home.spaceFrame()), 200);
		double[] out = bodyState(context);
		OuterCraft.LOGGER.info("Flew out through the ceiling: over the planet at {} {} {}, speed {}", out[0], out[1], out[2], out[3]);
		check(Math.abs(out[0] - 40.5) < 3 && out[1] > home.ceilingRadius() - 12 && Math.abs(out[2] - 0.5) < 3, "left in the wrong place: " + out[0] + " " + out[1] + " " + out[2]);
		check(out[3] > 1.0, "should have kept most of its speed, has " + out[3]);
		// Over the ground it is still going straight up the top face (its +y): the ground's own speed came
		// along into space, so nothing is left over sideways.
		double[] leaving = spaceState(context);
		double leftAt = clientTime(context);
		org.joml.Vector3d at = new org.joml.Vector3d(leaving[0], leaving[1], leaving[2]);
		org.joml.Vector3d overGround = new org.joml.Vector3d(leaving[3], leaving[4], leaving[5]).sub(home.spin().groundVelocity(at, new org.joml.Vector3d()));
		home.spin().toBody(overGround, leftAt, overGround);
		double sideways = Math.hypot(overGround.x, overGround.z);
		OuterCraft.LOGGER.info("Leaving the turning planet: {} {} {} a tick over the ground (in its own axes); the ground there moves {} a tick", overGround.x, overGround.y,
				overGround.z, home.spin().groundVelocity(at, new org.joml.Vector3d()).length());
		check(sideways < 0.03 && overGround.y > 1, "leaving straight up, nothing should drift sideways over the ground, drifts " + sideways);
		context.waitTicks(10);
		checkServerAgrees(context, server, home.spaceFrame(), 8);
		double uprightOutside = cameraUpAwayFromCenter(context, homeSpace);
		check(uprightOutside > 0.995, "after flying out, the camera's up should point away from the planet, alignment " + uprightOutside);

		// What an orbit looks like from the inside: facing along it, the planet below.
		command(server, "execute as @p run oc orbit cradle 40");
		context.waitFor(mc -> isIn(mc.player.getX(), mc.player.getY(), mc.player.getZ(), home.spaceFrame()) && mc.player.getDeltaMovement().length() > 0.5, 200);
		context.waitTicks(60);
		double uprightInOrbit = cameraUpAwayFromCenter(context, homeSpace);
		check(uprightInOrbit > 0.999, "in orbit of the home planet the camera's up should point away from it, alignment " + uprightInOrbit);
		// Tip the view well down so the screenshot shows the planet (from here it is over 60 degrees below
		// the horizon) as well as some of the way ahead.
		context.runOnClient(mc -> mc.player.setXRot(58));
		context.waitTicks(5);
		context.takeScreenshot("phase4-in-orbit-looking-ahead");

		// Back on the ground the tilt must be gone altogether.
		command(server, "execute as @p run oc tp cradle top");
		context.waitFor(mc -> isIn(mc.player.getX(), mc.player.getY(), mc.player.getZ(), top) && mc.player.onGround(), 200);
		context.waitTicks(40);
		check(context.computeOnClient(mc -> dev.outercraft.client.view.PlayerOrientation.isUpright()), "the player should be upright again after landing");

		// Creative flight in space follows the view, even under the planet, where the player's own up is
		// the map's down: forward goes where the camera faces, jump goes toward the camera's up.
		server.runOnServer(OuterCraftClientGameTest::letPlayerHover);
		teleport(server, homeSpace.originX() + 0.5, homeSpace.originY() - home.ceilingRadius() - 150, homeSpace.originZ() + 0.5, 0, 0);
		context.waitFor(mc -> isIn(mc.player.getX(), mc.player.getY(), mc.player.getZ(), home.spaceFrame()), 200);
		context.waitTicks(60);
		checkFlyingFollowsTheView(context, options -> options.keyUp, false, "forward");
		checkFlyingFollowsTheView(context, options -> options.keyJump, true, "up");
		checkFlyingFollowsTheView(context, options -> options.keyLeft, false, "left");
		command(server, "execute as @p run oc tp cradle top");
		context.waitFor(mc -> isIn(mc.player.getX(), mc.player.getY(), mc.player.getZ(), top), 200);
	}

	/**
	 * Holds a movement key for a second while flying and checks the player moved the way the camera
	 * says: along its forward (or up), or for left, along its left.
	 */
	private static void checkFlyingFollowsTheView(ClientGameTestContext context, java.util.function.Function<net.minecraft.client.Options, net.minecraft.client.KeyMapping> key,
			boolean up, String what) {
		double[] before = context.computeOnClient(mc -> {
			org.joml.Vector3fc forward = mc.gameRenderer.mainCamera().forwardVector(), cameraUp = mc.gameRenderer.mainCamera().upVector();
			org.joml.Vector3f wanted = up ? new org.joml.Vector3f(cameraUp) : "left".equals(what) ? new org.joml.Vector3f(cameraUp).cross(forward) : new org.joml.Vector3f(forward);
			return new double[] {mc.player.getX(), mc.player.getY(), mc.player.getZ(), wanted.x, wanted.y, wanted.z};
		});
		context.getInput().holdKeyFor(key, 20);
		double[] after = context.computeOnClient(mc -> new double[] {mc.player.getX(), mc.player.getY(), mc.player.getZ()});
		org.joml.Vector3d moved = new org.joml.Vector3d(after[0] - before[0], after[1] - before[1], after[2] - before[2]);
		double along = moved.dot(before[3], before[4], before[5]) / Math.max(moved.length(), 1e-9);
		OuterCraft.LOGGER.info("Flying {} under Cradle: moved {} blocks, {} of the way along the camera's {}", what, moved.length(), along, what);
		check(moved.length() > 1 && along > 0.95, "flying " + what + " in space should follow the camera, but only " + along + " of the movement did");
		context.waitTicks(20);
	}

	/** How well the camera's up lines up with the direction from the body's center to the player: 1 is exactly. */
	private static double cameraUpAwayFromCenter(ClientGameTestContext context, FaceTransform map) {
		return context.computeOnClient(mc -> {
			org.joml.Vector3d away = new org.joml.Vector3d(mc.player.getX() - map.originX(), mc.player.getY() - map.originY(), mc.player.getZ() - map.originZ()).normalize();
			org.joml.Vector3fc up = mc.gameRenderer.mainCamera().upVector();
			return up.x() * away.x + up.y() * away.y + up.z() * away.z;
		});
	}

	/** Points the client player's view along a direction given in their map's axes, allowing for their tilt. */
	static void aim(net.minecraft.client.Minecraft mc, net.minecraft.world.phys.Vec3 direction) {
		// Turning freely (weightless), the yaw and pitch are where the player really looks.
		net.minecraft.world.phys.Vec3 local = dev.outercraft.client.view.PlayerOrientation.isFree() ? direction : dev.outercraft.client.view.PlayerOrientation.toLocal(direction);
		float yaw = (float) Math.toDegrees(Math.atan2(-local.x, local.z));
		float pitch = (float) -Math.toDegrees(Math.asin(Math.clamp(local.y, -1, 1)));
		mc.player.setYRot(yaw);
		mc.player.setXRot(pitch);
		mc.player.yRotO = yaw;
		mc.player.xRotO = pitch;
	}

	/**
	 * Phase 4b: hover in space (creative flight, so nothing moves) and look back at each body. With no
	 * chunks anywhere near, what is on screen is the simplified model drawn as part of the sky.
	 */
	private static void checkBodiesAreVisibleFromSpace(ClientGameTestContext context, TestServerContext server, TestServerConnection connection) {
		BodySpec home = Universe.layout().home();
		BodySpec moon = Universe.layout().byName("pebble").orElseThrow();

		lookAtBodyFrom(context, server, home.spaceFrame(), 430, 330, 380);
		context.takeScreenshot("phase4-cradle-from-space");
		int bodies = Universe.layout().bodies().size();
		// (Far bodies' models are worked out in the background, some after the first frames.)
		for (int i = 0; i < 200 && context.computeOnClient(mc -> dev.outercraft.client.render.DistantBodies.bodiesDrawn) < bodies; i++) { // (neighbors near enough are drawn too, Phase 7c.4)
			context.waitTicks(1);
		}

		int drawn = context.computeOnClient(mc -> dev.outercraft.client.render.DistantBodies.bodiesDrawn);
		check(drawn >= bodies, "not every body was drawn from space: " + drawn + " of " + bodies);

		lookAtBodyFrom(context, server, home.spaceFrame(), 0, 60, -620);
		context.takeScreenshot("phase4-cradle-north-face-from-space");

		lookAtBodyFrom(context, server, moon.spaceFrame(), 190, -110, 150);
		context.takeScreenshot("phase4-pebble-from-space");

		// From high inside the atmosphere: real chunks below, the simplified planet beyond them, and
		// a sky already most of the way to black.
		lookAtBodyFrom(context, server, home.frame(CubeFace.POS_Y), 70, home.halfWidth() + 215, 110);
		settle(context, connection);
		context.waitTicks(60);
		context.takeScreenshot("phase4-high-above-the-top-face");

		// Lower down, real terrain fills the middle of the view and the simplified model carries on
		// beyond it; coastlines must run straight from one into the other.
		lookAtBodyFrom(context, server, home.frame(CubeFace.POS_Y), 60, home.halfWidth() + 90, 100);
		settle(context, connection);
		context.waitTicks(100);
		context.takeScreenshot("phase4-real-terrain-meets-the-simplified-planet");
	}

	/** Puts the hovering player at a spot given relative to the body's center (in the frame's own axes), facing the center. */
	static void lookAtBodyFrom(ClientGameTestContext context, TestServerContext server, Frame frame, double x, double y, double z) {
		FaceTransform map = frame.transform();
		teleport(server, map.originX() + x, map.originY() + y, map.originZ() + z, 0, 0);
		context.waitFor(mc -> isIn(mc.player.getX(), mc.player.getY(), mc.player.getZ(), frame), 200);
		context.waitFor(mc -> dev.outercraft.client.render.DistantBodies.bodiesDrawn >= 1, 400);
		// Give the player's tilt time to settle for the new place before aiming with it.
		context.waitTicks(30);
		context.runOnClient(mc -> aim(mc, new net.minecraft.world.phys.Vec3(map.originX() - mc.player.getX(), map.originY() - mc.player.getY(), map.originZ() - mc.player.getZ()).normalize()));
		context.waitTicks(10);
	}

	/**
	 * Phase 5: crossing into the moon's region, out of the home planet's region into the star's, and
	 * back; the star burning what comes too close; and screenshots of the system.
	 */
	private static void checkTheSolarSystem(ClientGameTestContext context, TestServerContext server, TestServerConnection connection) {
		Universe universe = Universe.layout();
		BodySpec cradle = universe.home(), pebble = universe.body(1), lantern = universe.star();
		FaceTransform cradleSpace = cradle.spaceTransform();
		OuterCraft.LOGGER.info("The system: {}", universe.bodies().stream().map(b -> b.name() + " (" + b.kind() + ")").toList());

		// Into Pebble's region: start just outside it on the side facing Cradle, keeping pace with
		// Pebble and drifting toward it.
		double t = clientTime(context);
		org.joml.Vector3d moon = new org.joml.Vector3d(), moonSpeed = new org.joml.Vector3d();
		universe.relativeState(pebble, cradle, t, moon, moonSpeed);
		org.joml.Vector3d inwards = new org.joml.Vector3d(moon).normalize();
		org.joml.Vector3d start = new org.joml.Vector3d(moon).fma(-(Universe.influenceRadius(pebble) + 8), inwards);
		launch(server, cradleSpace.originX() + start.x, cradleSpace.originY() + start.y, cradleSpace.originZ() + start.z,
				moonSpeed.x + inwards.x, moonSpeed.y + inwards.y, moonSpeed.z + inwards.z);
		context.waitFor(mc -> isIn(mc.player.getX(), mc.player.getY(), mc.player.getZ(), pebble.spaceFrame()), 300);
		double[] atPebble = flightState(context, pebble.spaceTransform());
		OuterCraft.LOGGER.info("Entered Pebble's reach: {} blocks from it, moving at {} relative to it", len(atPebble), atPebble[3]);
		check(Math.abs(len(atPebble) - Universe.influenceRadius(pebble) * (1 - dev.outercraft.handoff.Handoff.INFLUENCE_HYSTERESIS)) < 8, "entered Pebble's reach at the wrong distance: " + len(atPebble));
		check(Math.abs(atPebble[3] - 1.0) < 0.15, "relative to Pebble the speed should be about 1 block a tick, is " + atPebble[3]);
		context.waitTicks(10);
		checkServerAgrees(context, server, pebble.spaceFrame(), 12);
		checkGravityNotice(context, "Entering Pebble's gravity");

		// Out of Cradle's region into the star's: start just inside the edge, on the far side from
		// Pebble, heading out.
		t = clientTime(context);
		universe.relativeState(pebble, cradle, t, moon, null);
		org.joml.Vector3d away = new org.joml.Vector3d(moon).normalize().negate();
		start.set(away).mul(Universe.influenceRadius(cradle) - 8);
		launch(server, cradleSpace.originX() + start.x, cradleSpace.originY() + start.y, cradleSpace.originZ() + start.z, away.x * 1.5, away.y * 1.5, away.z * 1.5);
		context.waitFor(mc -> isIn(mc.player.getX(), mc.player.getY(), mc.player.getZ(), lantern.spaceFrame()), 300);
		double escapedAt = clientTime(context);
		double[] inStarSpace = flightState(context, lantern.spaceTransform());
		org.joml.Vector3d home = new org.joml.Vector3d(), homeSpeed = new org.joml.Vector3d();
		universe.stateOf(cradle, escapedAt, home, homeSpeed);
		double fromHome = home.distance(inStarSpace[0], inStarSpace[1], inStarSpace[2]);
		OuterCraft.LOGGER.info("Left Cradle's reach: {} blocks from Cradle, speed relative to the star {} (Cradle's own {})", fromHome, inStarSpace[3], homeSpeed.length());
		check(Math.abs(fromHome - Universe.influenceRadius(cradle) * (1 + dev.outercraft.handoff.Handoff.INFLUENCE_HYSTERESIS)) < 8, "left Cradle's reach at the wrong distance: " + fromHome);
		check(Math.abs(inStarSpace[3] - homeSpeed.length()) < 1.6, "speed relative to the star should be Cradle's give or take the 1.5 added, is " + inStarSpace[3]);
		context.waitTicks(10);
		checkServerAgrees(context, server, lantern.spaceFrame(), 16);
		checkGravityNotice(context, "Leaving Cradle's gravity for Lantern's");

		// And back in, from the star's space.
		t = clientTime(context);
		universe.stateOf(cradle, t, home, homeSpeed);
		FaceTransform starSpace = lantern.spaceTransform();
		start.set(home).fma(Universe.influenceRadius(cradle) + 8, away);
		launch(server, starSpace.originX() + start.x, starSpace.originY() + start.y, starSpace.originZ() + start.z,
				homeSpeed.x - away.x * 1.5, homeSpeed.y - away.y * 1.5, homeSpeed.z - away.z * 1.5);
		context.waitFor(mc -> isIn(mc.player.getX(), mc.player.getY(), mc.player.getZ(), cradle.spaceFrame()), 300);
		double[] backHome = flightState(context, cradleSpace);
		OuterCraft.LOGGER.info("Back in Cradle's reach: {} blocks from it, moving at {} relative to it", len(backHome), backHome[3]);
		check(Math.abs(len(backHome) - Universe.influenceRadius(cradle) * (1 - dev.outercraft.handoff.Handoff.INFLUENCE_HYSTERESIS)) < 8, "entered Cradle's reach at the wrong distance: " + len(backHome));
		check(Math.abs(backHome[3] - 1.5) < 0.2, "relative to Cradle the speed should be about 1.5, is " + backHome[3]);
		context.waitTicks(10);
		checkServerAgrees(context, server, cradle.spaceFrame(), 12);
		checkGravityNotice(context, "Entering Cradle's gravity");

		// The star burns what comes too close. (A creative player cannot be hurt, so a pig goes with them.)
		server.runOnServer(OuterCraftClientGameTest::letPlayerHover);
		teleport(server, starSpace.originX() + lantern.burnRadius() - 40, starSpace.originY(), starSpace.originZ() + 0.5, 90, 0);
		context.waitFor(mc -> isIn(mc.player.getX(), mc.player.getY(), mc.player.getZ(), lantern.spaceFrame()), 200);
		context.waitTicks(20);
		command(server, "execute as @p at @s run summon minecraft:pig ~ ~ ~2");
		context.waitTicks(40);
		String pigState = server.computeOnServer(s -> s.overworld().getEntities(net.minecraft.world.entity.EntityTypes.PIG, e -> true).stream()
				.map(e -> "pig alive=" + e.isAlive() + " fire=" + e.getRemainingFireTicks() + " health=" + ((net.minecraft.world.entity.LivingEntity) e).getHealth() + " at " + e.position()).toList().toString());
		OuterCraft.LOGGER.info("Pigs by the star: {}", pigState);
		int pigs = server.computeOnServer(s -> s.overworld().getEntities(net.minecraft.world.entity.EntityTypes.PIG, net.minecraft.world.entity.Entity::isAlive).size());
		check(pigs == 0, "a pig next to the star should have burned up, " + pigs + " left");

		// Screenshots. The star close up (from a safe distance), lighting the side of Cradle it faces.
		server.runOnServer(OuterCraftClientGameTest::letPlayerHover);
		lookAtBodyFrom(context, server, lantern.spaceFrame(), lantern.scorchRadius() * 1.6, lantern.scorchRadius() * 0.5, 300);
		context.takeScreenshot("phase5-lantern-from-close-by");

		// Cradle half lit, with the star behind it: from Cradle's space, out beyond its night side.
		t = clientTime(context);
		universe.stateOf(cradle, t, home, null);
		org.joml.Vector3d night = new org.joml.Vector3d(home).normalize().mul(1100).add(0, 250, 0);
		lookAtBodyFrom(context, server, cradle.spaceFrame(), night.x, night.y, night.z);
		context.takeScreenshot("phase5-cradle-and-lantern");

		// Pebble in Cradle's sky: stand on whichever face of Cradle Pebble is over (Cradle turns, so that
		// depends on the moment), and look up at it.
		t = clientTime(context);
		universe.relativeState(pebble, cradle, t, moon, null);
		cradle.spin().toBody(moon, t, moon);
		CubeFace under = CubeFace.owner(moon.x, moon.y, moon.z);
		command(server, "execute as @p run oc tp cradle " + under.friendlyName());
		settle(context, connection);
		context.waitTicks(40);
		context.runOnClient(mc -> aimAtPebble(mc, cradle, pebble));
		context.waitTicks(10);
		closeUpScreenshot(context, "phase5-pebble-in-cradles-sky");
		check(context.computeOnClient(mc -> dev.outercraft.client.render.DistantBodies.bodiesDrawn) >= universe.bodies().size(), "every body should be drawn in Cradle's sky (and neighbors near enough, Phase 7c.4)");
	}

	/**
	 * Frame times in four places, with the frame-rate cap and vsync off and the render distance the
	 * playtest used, so the mod's own cost shows. Logged, not checked: machines differ.
	 */
	private static void measurePerformance(ClientGameTestContext context, TestServerContext server, TestServerConnection connection) {
		int[] before = context.computeOnClient(mc -> new int[] {mc.options.framerateLimit().get(), mc.options.renderDistance().get()});
		boolean vsyncBefore = context.computeOnClient(mc -> mc.options.enableVsync().get());
		net.minecraft.client.InactivityFpsLimit inactivityBefore = context.computeOnClient(mc -> mc.options.inactivityFpsLimit().get());
		context.runOnClient(mc -> {
			mc.options.framerateLimit().set(260);
			mc.options.enableVsync().set(false);
			mc.options.renderDistance().set(12);
			// Otherwise the game drops to 30 frames a second when nobody has touched the keyboard for a while.
			mc.options.inactivityFpsLimit().set(net.minecraft.client.InactivityFpsLimit.MINIMIZED);
		});
		BodySpec cradle = Universe.layout().home(), pebble = Universe.layout().body(1);
		FaceTransform cradleTop = cradle.faceTransform(CubeFace.POS_Y), pebbleTop = pebble.faceTransform(CubeFace.POS_Y);
		server.runOnServer(OuterCraftClientGameTest::letPlayerHover);

		teleport(server, cradleTop.originX() + 0.5, PlotLayout.SURFACE_Y + 4, cradleTop.originZ() + 0.5, 0, 10);
		measureFrames(context, server, connection, "middle of Cradle's top face");
		// The same with the far ground hidden: what it costs (with a shader pack, drawn into its picture and its shadows).
		context.runOnClient(mc -> dev.outercraft.client.render.DistantBodies.hideGround = true);
		measureFrames(context, server, connection, "middle of Cradle's top face, its far ground hidden");
		context.runOnClient(mc -> dev.outercraft.client.render.DistantBodies.hideGround = false);

		teleport(server, cradleTop.originX() + cradle.halfWidth() - 6.5, PlotLayout.SURFACE_Y + 4, cradleTop.originZ() + 0.5, -90, 25);
		measureFrames(context, server, connection, "near Cradle's east edge, looking over it");
		// What falls and lies about there (the performance pass, 2026-12-19: hundreds of items piled up near the edge).
		String pile = server.computeOnServer(s -> {
			ServerLevel level = s.overworld();
			java.util.Map<String, Integer> kinds = new java.util.TreeMap<>();
			StringBuilder some = new StringBuilder();
			int shown = 0;

			for (net.minecraft.world.entity.Entity entity : level.getAllEntities()) {
				String kind = entity instanceof net.minecraft.world.entity.item.ItemEntity item ? "item " + item.getItem().getItem()
						: entity instanceof net.minecraft.world.entity.item.FallingBlockEntity falling ? "falling " + falling.getBlockState() : null;

				if (kind == null) {
					continue;
				}

				kinds.merge(kind, 1, Integer::sum);

				if (shown < 12 && (entity instanceof net.minecraft.world.entity.item.FallingBlockEntity || shown < 6)) {
					shown++;
					dev.outercraft.universe.Frame frame = Universe.layout().frameAt(entity.getX(), entity.getY(), entity.getZ());
					org.joml.Vector3d local = frame == null ? null : new org.joml.Vector3d(entity.getX() - frame.transform().originX(), entity.getY() - frame.transform().originY(), entity.getZ() - frame.transform().originZ());
					some.append(String.format(java.util.Locale.ROOT, "%n    %s at %.1f %.1f %.1f (%s, local %s), moving %s, %d ticks old", kind, entity.getX(), entity.getY(), entity.getZ(),
							frame == null ? "no frame" : frame.body().name() + " " + frame.face(), local == null ? "-" : String.format(java.util.Locale.ROOT, "%.1f %.1f %.1f", local.x, local.y, local.z),
							entity.getDeltaMovement(), entity.tickCount));
				}
			}

			return " " + kinds + some;
		});
		OuterCraft.LOGGER.info("  near Cradle's east edge: {}", pile);

		teleport(server, pebbleTop.originX() + 0.5, PlotLayout.SURFACE_Y + 4, pebbleTop.originZ() + 0.5, 0, 10);
		measureFrames(context, server, connection, "middle of Pebble's top face");

		// Walk off Pebble's top face onto its east face, measuring from just before the crossing (over a
		// stretch of the edge made flat, so no hill is in the way).
		flattenEdge(server, pebble, CubeFace.POS_Y, CubeFace.POS_X, -4, 4);
		server.runOnServer(s -> {
			ServerPlayer player = s.getPlayerList().getPlayers().get(0);
			player.getAbilities().flying = false;
			player.onUpdateAbilities();
		});
		teleport(server, pebbleTop.originX() + pebble.halfWidth() - 3.5, PlotLayout.SURFACE_Y, pebbleTop.originZ() + 0.5, -90, 0);
		context.waitTicks(40);
		context.waitTicks(100);
		dev.outercraft.client.debug.FrameProbe.reset();
		context.runOnClient(mc -> {
			dev.outercraft.client.render.seam.SeamMeshing.builtAtOnce.set(0);
			dev.outercraft.client.render.seam.SeamMeshing.buildAtOnceNanos.set(0);
			dev.outercraft.client.render.seam.SeamMeshing.slowestBuildFrameNanos.set(0);
			dev.outercraft.client.render.seam.SeamMeshing.viewNanos.set(0);
			dev.outercraft.client.render.seam.FoldedFaces.gameBuildsNearby.reset();
			dev.outercraft.client.render.seam.FoldedFaces.handedOver.reset();
			dev.outercraft.client.render.seam.FoldedFaces.takenBack.reset();
			dev.outercraft.client.render.seam.FoldedFaces.missedEmpty.reset();
			dev.outercraft.client.render.seam.FoldedFaces.handedStale.reset();
			dev.outercraft.client.render.seam.FoldedFaces.missedNoChunk.reset();
			dev.outercraft.client.render.seam.FoldedFaces.missedNotHeld.reset();
			dev.outercraft.client.render.seam.FoldedFaces.missedNotBuilt.reset();

			if (dev.outercraft.client.render.seam.FoldedFaces.SODIUM) {
				dev.outercraft.client.compat.sodium.FoldedSodium.swaps = 0;
				dev.outercraft.client.compat.sodium.FoldedSodium.builds.reset();
				dev.outercraft.client.compat.sodium.FoldedSodium.buildsNearby.reset();
			}
		});
		dev.outercraft.client.debug.SlowFrames.arm(true);
		context.getInput().holdKey(options -> options.keyUp);
		context.waitFor(mc -> dev.outercraft.universe.Universe.layout().geometry().faceAt(mc.player.getBlockX()) == CubeFace.POS_X, 100);
		context.waitTicks(60);
		context.getInput().releaseKey(options -> options.keyUp);
		dev.outercraft.client.debug.SlowFrames.arm(false);
		OuterCraft.LOGGER.info("  slow frames written to debug/: {}; the client's own work at most {} ms in a frame (leaving out waiting for the server's tick, which the test framework keeps in step)",
				dev.outercraft.client.debug.SlowFrames.saved.get(), dev.outercraft.client.debug.SlowFrames.slowestOwn.get() / 1e6);
		OuterCraft.LOGGER.info("Performance, walking over an edge of Pebble (3 s from just before crossing): {}", (Object) context.computeOnClient(mc -> dev.outercraft.client.debug.FrameProbe.stats().toString()));
		OuterCraft.LOGGER.info("  crossed at {} (epoch ms); the crossing itself took {} ms (placing the player {} ms, turning and fitting them {} ms)",
				context.computeOnClient(mc -> dev.outercraft.client.handoff.ClientHandoff.lastCrossingMillis), context.computeOnClient(mc -> dev.outercraft.client.handoff.ClientHandoff.lastCrossingNanos / 1e6),
				context.computeOnClient(mc -> dev.outercraft.client.handoff.ClientHandoff.lastCrossingPlaceNanos / 1e6), context.computeOnClient(mc -> dev.outercraft.client.handoff.ClientHandoff.lastCrossingFitNanos / 1e6));
		OuterCraft.LOGGER.info("  slowest frames: {}; re-sorting chunks took {} ms; sections built at once: {} taking {} ms (at most {} ms in a frame); neighboring-face snapshots {} ms in all",
				context.computeOnClient(mc -> dev.outercraft.client.debug.FrameProbe.worst(5)),
				context.computeOnClient(mc -> dev.outercraft.client.handoff.ClientHandoff.lastChunkReorganizeNanos / 1e6),
				context.computeOnClient(mc -> dev.outercraft.client.render.seam.SeamMeshing.builtAtOnce.get()),
				context.computeOnClient(mc -> dev.outercraft.client.render.seam.SeamMeshing.buildAtOnceNanos.get() / 1e6),
				context.computeOnClient(mc -> dev.outercraft.client.render.seam.SeamMeshing.slowestBuildFrameNanos.get() / 1e6),
				context.computeOnClient(mc -> dev.outercraft.client.render.seam.SeamMeshing.viewNanos.get() / 1e6));
		// Folded faces (6i): crossing hands the terrain already built for the new face to the game's sections,
		// and keeps the old face's, so nothing near the player has to be built.
		long[] folding = context.computeOnClient(mc -> new long[] {dev.outercraft.client.render.seam.FoldedFaces.handedOver.sum(),
				dev.outercraft.client.render.seam.FoldedFaces.takenBack.sum(), dev.outercraft.client.render.seam.FoldedFaces.gameBuildsNearby.sum()});
		OuterCraft.LOGGER.info("  folded faces: {} sections' terrain handed to the game at the crossing, {} kept from the face left; the game built {} sections within {} blocks",
				folding[0], folding[1], folding[2], dev.outercraft.client.render.seam.FoldedFaces.NEARBY);
		String missed = context.computeOnClient(mc -> java.util.Arrays.toString(new long[] {dev.outercraft.client.render.seam.FoldedFaces.missedEmpty.sum(), dev.outercraft.client.render.seam.FoldedFaces.missedNoChunk.sum(), dev.outercraft.client.render.seam.FoldedFaces.missedNotHeld.sum(), dev.outercraft.client.render.seam.FoldedFaces.missedNotBuilt.sum()}));
		OuterCraft.LOGGER.info("  nearby sections with nothing to take (all air, no chunk, not held, not built yet): {}", missed);
		OuterCraft.LOGGER.info("  handed over though changed since built: {}", dev.outercraft.client.render.seam.FoldedFaces.handedStale.sum());

		if (dev.outercraft.client.render.seam.FoldedFaces.ACTIVE) {
			check(folding[0] > 50 && folding[1] > 50, "crossing should hand over the terrain built for the new face and keep the old face's: " + java.util.Arrays.toString(folding));
		}

		if (dev.outercraft.client.render.seam.FoldedFaces.SODIUM) {
			long[] sodium = context.computeOnClient(mc -> new long[] {dev.outercraft.client.compat.sodium.FoldedSodium.swaps, dev.outercraft.client.compat.sodium.FoldedSodium.builds.sum(),
					dev.outercraft.client.compat.sodium.FoldedSodium.buildsNearby.sum()});
			OuterCraft.LOGGER.info("  with Sodium: {} swaps of the face drawn as its own; it built {} sections of the camera's face, {} within {} blocks", sodium[0], sodium[1], sodium[2],
					dev.outercraft.client.render.seam.FoldedFaces.NEARBY);
			check(sodium[0] >= 1, "crossing should swap which face's terrain Sodium draws as its own");
		}

		Runtime runtime = Runtime.getRuntime();
		OuterCraft.LOGGER.info("Memory: {} MB in use of {} MB allowed", (runtime.totalMemory() - runtime.freeMemory()) >> 20, runtime.maxMemory() >> 20);

		// More places (2026-12-19): in orbit, out between the stars, in the Nether by its black hole, and the End's main
		// island, which OuterCraft leaves as it is (no sky of bodies, no far ground, no folded faces): as near a plain
		// world as this one has, to set the rest against.
		server.runOnServer(OuterCraftClientGameTest::letPlayerHover);
		command(server, "execute as @p at @s run oc orbit cradle 40");
		context.waitTicks(20);
		context.runOnClient(mc -> mc.player.setXRot(58));
		measureFrames(context, server, connection, "in orbit over Cradle, looking down at it");
		dev.outercraft.galaxy.Galaxy galaxy = server.computeOnServer(s -> dev.outercraft.galaxy.Galaxy.of(Universe.layout()));
		command(server, "execute as @p at @s run oc go " + galaxy.name(1) + " outside");
		context.waitTicks(20);
		measureFrames(context, server, connection, "out between the stars, by a system");
		command(server, "gamemode creative @p");
		command(server, "execute as @p at @s run oc blackhole 400");
		context.waitTicks(20);
		measureFrames(context, server, connection, "in the Nether's band, 400 blocks from the black hole, looking at it");
		// Its pull draws one in meanwhile, flying or not: how near it was by the end, and how much of the view it filled.
		OuterCraft.LOGGER.info("  the black hole {} blocks off by the end", (Object) context.computeOnClient(mc -> Math.round(dev.outercraft.client.nether.BlackHoleRenderer.distance)));
		// (A spectator, as it would have one in within the fifteen seconds otherwise.)
		command(server, "gamemode spectator @p");
		command(server, "execute as @p at @s run oc blackhole 120");
		context.waitTicks(20);
		measureFrames(context, server, connection, "in the Nether's band, 120 blocks from the black hole, its lens filling much of the view");
		OuterCraft.LOGGER.info("  the black hole {} blocks off by the end", (Object) context.computeOnClient(mc -> Math.round(dev.outercraft.client.nether.BlackHoleRenderer.distance)));
		command(server, "gamemode creative @p");
		server.runOnServer(s -> {
			ServerPlayer player = s.getPlayerList().getPlayers().get(0);
			player.teleportTo(s.getLevel(net.minecraft.world.level.Level.END), 0.5, 90, 70.5, java.util.Set.of(), 180, 15, true);
			player.getAbilities().flying = true;
			player.onUpdateAbilities();
		});
		measureFrames(context, server, connection, "the End's main island (no OuterCraft sky, far ground or folded faces)");
		server.runOnServer(s -> {
			ServerPlayer player = s.getPlayerList().getPlayers().get(0);
			player.teleportTo(s.overworld(), cradleTop.originX() + 0.5, PlotLayout.SURFACE_Y + 4, cradleTop.originZ() + 0.5, java.util.Set.of(), 0, 10, true);
		});
		context.waitFor(mc -> mc.level != null && mc.level.dimension() == net.minecraft.world.level.Level.OVERWORLD, 600);
		context.waitTicks(40);
		server.runOnServer(OuterCraftClientGameTest::letPlayerHover);
		context.runOnClient(mc -> {
			mc.options.framerateLimit().set(before[0]);
			mc.options.renderDistance().set(before[1]);
			mc.options.enableVsync().set(vsyncBefore);
			mc.options.inactivityFpsLimit().set(inactivityBefore);
		});
		context.waitTicks(40);
	}

	/** How many places measureFrames has measured, to number their recordings. */
	private static int measuredPlaces;

	/**
	 * Sets the client's game clock back to just after the server's tick. After a stall the server drops the ticks it
	 * fell behind by ("Can't keep up!") while the client's clock keeps them, and in the tests' lockstep (each client
	 * tick waits for the server's) the client then has a tick due in every frame and waits most of 50 ms in each: held
	 * to 20 frames a second, which a game never is (found on 2026-12-19, in the Nether and between the stars).
	 */
	private static void realignClientClock(net.minecraft.client.Minecraft minecraft) {
		try {
			java.lang.reflect.Field residual = net.minecraft.client.DeltaTracker.Timer.class.getDeclaredField("deltaTickResidual");
			residual.setAccessible(true);
			residual.setFloat(minecraft.getDeltaTracker(), -0.9f);
		} catch (ReflectiveOperationException e) {
			OuterCraft.LOGGER.warn("Couldn't set the client's game clock back", e);
		}
	}

	/**
	 * Lets a teleport settle and the surroundings load and draw, then logs frame times over five seconds. A game tick
	 * here waits for the test's step with the server, so the frames with no tick in them tell what drawing takes.
	 */
	private static void measureFrames(ClientGameTestContext context, TestServerContext server, TestServerConnection connection, String where) {
		// Time to load and draw the surroundings (waiting for every chunk to be drawn can take minutes at this distance).
		context.waitTicks(200);
		context.runOnClient(OuterCraftClientGameTest::realignClientClock);
		context.waitTicks(5);
		dev.outercraft.client.debug.FrameProbe.reset();
		// OuterCraft's own hooks on both sides (see Costs; the performance pass, 2026-12-19).
		dev.outercraft.debug.Costs.reset();
		// With -Pprofile=<file>, where each thread's time goes while measuring, a recording a place (<file>-<n>.jfr).
		String profile = System.getProperty("outercraft.profile", "");
		int place = ++measuredPlaces;
		long runsBefore = dev.outercraft.client.render.DistantBodies.drawRuns;
		int readoutsBefore = dev.outercraft.client.render.InterstellarStars.readoutsWorkedOut;

		if (!profile.isEmpty()) {
			diagnose("jfrStart", "name=place" + place, "settings=profile", "filename=" + profile.replace(".jfr", "") + "-" + place + ".jfr");
		}

		context.waitTicks(100);

		if (!profile.isEmpty()) {
			diagnose("jfrStop", "name=place" + place);
		}

		OuterCraft.LOGGER.info("Performance, {}: {}", where, (Object) context.computeOnClient(mc -> dev.outercraft.client.debug.FrameProbe.stats().toString()));
		long runs = dev.outercraft.client.render.DistantBodies.drawRuns - runsBefore;
		// Out between the stars, standing still, the readout is worked out once a tick, not every frame (2026-12-19).
		int readouts = dev.outercraft.client.render.InterstellarStars.readoutsWorkedOut - readoutsBefore;
		check(readouts <= 2 * 100 + 20, "Performance, " + where + ": the stars readout worked out " + readouts + " times in 100 ticks");
		OuterCraft.LOGGER.info("  far ground: {} patches, {} of them out of view and {} past the horizon; in a shader pack's shadow pass {} drawn, {} out of its view; "
				+ "{} runs of quads drawn a second; {} MB of graphics memory in a buffer of {} MB (packed smaller {} times so far)",
				dev.outercraft.client.render.DistantBodies.groundPiecesDrawn(), dev.outercraft.client.render.DistantBodies.piecesBehind,
				dev.outercraft.client.render.DistantBodies.piecesPastHorizon, dev.outercraft.client.render.DistantBodies.shadowPiecesDrawn,
				dev.outercraft.client.render.DistantBodies.shadowPiecesCulled, runs / 5, dev.outercraft.client.render.DistantBodies.groundArenaUsed() >> 20,
				dev.outercraft.client.render.DistantBodies.groundArenaSize() >> 20, dev.outercraft.client.render.DistantBodies.groundArenaCompactions());
		long arenaUsed = dev.outercraft.client.render.DistantBodies.groundArenaUsed(), arenaSize = dev.outercraft.client.render.DistantBodies.groundArenaSize();
		check(arenaSize <= 2 * arenaUsed + (64L << 20), "Performance, " + where + ": the far ground's buffer is " + (arenaSize >> 20) + " MB for " + (arenaUsed >> 20) + " MB in it");
		OuterCraft.LOGGER.info("  the client's OuterCraft hooks:{}", dev.outercraft.debug.Costs.report("client"));
		OuterCraft.LOGGER.info("  {}", server.computeOnServer(dev.outercraft.command.OuterCraftCommands::perfReport));
	}

	/**
	 * Phase 6j: the public API answers the same on the server and the client, in a real world: which
	 * level is the universe, what a place is, where a place past an edge lands, the local time, and the
	 * star low in the sky at sunset.
	 */
	private static void checkApi(ClientGameTestContext context, TestServerContext server, TestServerConnection connection) {
		BodySpec home = Universe.layout().home();
		int r = home.halfWidth();
		FaceTransform top = home.faceTransform(CubeFace.POS_Y);
		net.minecraft.world.phys.Vec3 middle = new net.minecraft.world.phys.Vec3(top.originX() + 0.5, PlotLayout.SURFACE_Y + 2, top.originZ() + 0.5);
		org.joml.Vector3d past = top.bodyToPlot(new org.joml.Vector3d(r + 6.5, r - 4.5, 10.5), new org.joml.Vector3d());
		net.minecraft.world.phys.Vec3 pastEdge = new net.minecraft.world.phys.Vec3(past.x, past.y, past.z);
		net.minecraft.world.phys.Vec3 inSpace = new net.minecraft.world.phys.Vec3(dev.outercraft.universe.Universe.layout().geometry().spaceOrigin(0, home.index())[0], dev.outercraft.universe.Universe.layout().geometry().spaceOriginY() + 400, dev.outercraft.universe.Universe.layout().geometry().spaceOrigin(0, home.index())[2]);
		teleport(server, middle.x, middle.y, middle.z, -90, 10);
		command(server, "execute as @p at @s run oc time until sunset");
		settle(context, connection);
		context.waitTicks(10);

		java.util.function.Function<net.minecraft.world.level.Level, String> ask = level -> {
			dev.outercraft.api.Place place = dev.outercraft.api.OuterCraftApi.placeAt(level, middle).orElseThrow();
			dev.outercraft.api.Crossing crossing = dev.outercraft.api.OuterCraftApi.across(level, pastEdge).orElseThrow();
			net.minecraft.world.phys.Vec3 star = dev.outercraft.api.OuterCraftApi.starDirection(level, middle).orElseThrow();
			return place.body() + " " + place.kind() + " " + place.face() + " | " + crossing.crossed() + " " + crossing.face() + " " + crossing.blockPos() + " | "
					+ dev.outercraft.api.OuterCraftApi.inSpace(level, middle) + " " + dev.outercraft.api.OuterCraftApi.inSpace(level, inSpace) + " | "
					+ String.format(java.util.Locale.ROOT, "%.2f", star.y) + " | " + Math.round(dev.outercraft.api.OuterCraftApi.localTime(level, middle) / 100);
		};
		String onServer = server.computeOnServer(s -> ask.apply(s.overworld()));
		boolean netherIsNot = server.computeOnServer(s -> !dev.outercraft.api.OuterCraftApi.isUniverse(s.getLevel(net.minecraft.world.level.Level.NETHER))
				&& dev.outercraft.api.OuterCraftApi.placeAt(s.getLevel(net.minecraft.world.level.Level.NETHER), middle).isEmpty());
		String onClient = context.computeOnClient(mc -> ask.apply(mc.level));
		OuterCraft.LOGGER.info("API on the server: {}; on the client: {}", onServer, onClient);

		String[] parts = onServer.split(" \\| ");
		check(parts[0].equals(home.name() + " SURFACE up"), "API: the top face's middle is " + parts[0]);
		org.joml.Vector3d landing = home.faceTransform(CubeFace.POS_X).bodyToPlot(new org.joml.Vector3d(r + 6.5, r - 4.5, 10.5), new org.joml.Vector3d());
		check(parts[1].equals("true east " + net.minecraft.core.BlockPos.containing(landing.x, landing.y, landing.z)), "API: past the top face's east edge lands at " + parts[1]);
		check(parts[2].equals("false true"), "API: in space on the ground and in space: " + parts[2]);
		// Low in the sky (not exactly on the horizon: the body's axis is tilted, as the Earth's is).
		check(Math.abs(Double.parseDouble(parts[3])) < 0.45, "API: the star at sunset is " + parts[3] + " up in the sky");
		long hundreds = Long.parseLong(parts[4]);
		check(hundreds >= 115 && hundreds <= 125, "API: local time at sunset is about " + hundreds * 100);
		check(netherIsNot, "API: the Nether is taken for the universe");

		// The client's clock may be a tick or two behind the server's.
		String[] client = onClient.split(" \\| ");
		check(String.join(" | ", java.util.Arrays.copyOf(client, 3)).equals(String.join(" | ", java.util.Arrays.copyOf(parts, 3)))
				&& Math.abs(Double.parseDouble(client[3]) - Double.parseDouble(parts[3])) < 0.02 && Math.abs(Long.parseLong(client[4]) - hundreds) <= 1,
				"API: the client says " + onClient + " but the server " + onServer);
	}

	/**
	 * Phase 5b: each face has its own time of day, set by where the star really is. Checks that the
	 * light follows the local time (a face at midnight while the opposite one has noon), that you can
	 * only sleep at night and that sleeping fast-forwards the system to sunrise, and that only planets
	 * have weather.
	 */
	private static void checkDayAndNight(ClientGameTestContext context, TestServerContext server, TestServerConnection connection) {
		BodySpec cradle = Universe.layout().home(), pebble = Universe.layout().body(1);
		FaceTransform top = cradle.faceTransform(CubeFace.POS_Y), bottom = cradle.faceTransform(CubeFace.NEG_Y);
		server.runOnServer(OuterCraftClientGameTest::letPlayerHover);

		// Noon on the top face: full daylight there.
		command(server, "execute as @p run oc tp cradle top");
		command(server, "execute as @p at @s run oc time until noon");
		settle(context, connection);
		double[] noon = localSky(server, top.originX() + 0.5, PlotLayout.SURFACE_Y + 2, top.originZ() + 0.5);
		OuterCraft.LOGGER.info("Cradle's top face at noon: time of day {}, sky darkening {}", noon[0], noon[1]);
		// (Waiting for the chunks to draw takes a few seconds, more in bigger worlds.)
		check(Math.abs(noon[0] - dev.outercraft.universe.SolarTime.NOON) < 200 && noon[1] == 0, "the top face should be in full daylight at noon: " + java.util.Arrays.toString(noon));
		context.runOnClient(mc -> {
			mc.player.setYRot(0);
			mc.player.setXRot(-10);
		});
		context.waitTicks(5);
		context.takeScreenshot("phase5b-cradle-top-at-noon");

		// You cannot sleep in daylight.
		BlockPos bed = placeBed(server);
		String atNoon = trySleeping(server, bed);
		OuterCraft.LOGGER.info("Going to bed at noon: {}", atNoon);
		check(!atNoon.equals("asleep"), "nobody should be able to sleep at noon");

		// Sunset: the glow on the horizon sits under the star.
		command(server, "execute as @p at @s run oc time until sunset");
		context.waitTicks(10);
		context.runOnClient(mc -> {
			org.joml.Vector3f star = dev.outercraft.client.render.ClientSky.starDirection();
			aim(mc, new net.minecraft.world.phys.Vec3(star.x, 0.15, star.z).normalize());
		});
		context.waitTicks(5);
		context.takeScreenshot("phase5b-cradle-top-at-sunset-looking-at-the-star");

		// Midnight on the top face, which is noon on the bottom face, on the far side of the planet.
		command(server, "execute as @p at @s run oc time until midnight");
		context.waitTicks(10);
		double[] midnight = localSky(server, top.originX() + 0.5, PlotLayout.SURFACE_Y + 2, top.originZ() + 0.5);
		double[] underneath = localSky(server, bottom.originX() + 0.5, PlotLayout.SURFACE_Y + 2, bottom.originZ() + 0.5);
		OuterCraft.LOGGER.info("At midnight on the top face (time {}, darkening {}), the bottom face has time {}, darkening {}",
				midnight[0], midnight[1], underneath[0], underneath[1]);
		check(midnight[1] >= 10, "the top face should be dark at midnight, darkening " + midnight[1]);
		check(Math.abs(underneath[0] - dev.outercraft.universe.SolarTime.NOON) < 300 && underneath[1] == 0, "the bottom face should have noon when the top has midnight: " + underneath[0]);
		float clientLight = context.computeOnClient(mc -> mc.level.environmentAttributes().getValue(net.minecraft.world.attribute.EnvironmentAttributes.SKY_LIGHT_LEVEL, mc.gameRenderer.mainCamera().position()));
		check(clientLight < 5, "the client should see night on the top face, sky light " + clientLight);
		context.runOnClient(mc -> {
			mc.player.setYRot(0);
			mc.player.setXRot(-35);
		});
		context.waitTicks(5);
		context.takeScreenshot("phase5b-cradle-top-at-midnight");

		// Cradle turns, so the stars wheel overhead: in 10 seconds by a little more than 1/120 of a turn.
		org.joml.Matrix4f starsBefore = context.computeOnClient(mc -> dev.outercraft.client.render.ClientSky.starRotation());
		context.waitTicks(200);
		org.joml.Matrix4f starsAfter = context.computeOnClient(mc -> dev.outercraft.client.render.ClientSky.starRotation());
		context.takeScreenshot("phase6c-cradle-top-stars-ten-seconds-later");
		org.joml.Vector3f star = starsBefore.transformDirection(new org.joml.Vector3f(1, 0, 0)), later = starsAfter.transformDirection(new org.joml.Vector3f(1, 0, 0));
		double turned = Math.toDegrees(star.angle(later));
		OuterCraft.LOGGER.info("In 200 ticks the stars turned {} degrees about Cradle's axis", turned);
		// (Up to a tick or two of extra waiting, and a star off the axis moves less than the full angle.)
		check(turned > 1.5 && turned < 4, "the stars should turn a few degrees in 10 seconds, turned " + turned);

		// Now you can sleep, and sleeping fast-forwards everything to sunrise on this face.
		long skippedBefore = server.computeOnServer(s -> dev.outercraft.universe.UniverseClock.skipped());
		command(server, "gamerule advance_time true");
		String atMidnight = trySleeping(server, bed);
		OuterCraft.LOGGER.info("Going to bed at midnight: {}", atMidnight);
		check(atMidnight.equals("asleep"), "the player should be able to sleep at midnight: " + atMidnight);
		context.waitFor(mc -> mc.player.isSleeping(), 40);
		context.waitFor(mc -> !mc.player.isSleeping(), 400);
		command(server, "gamerule advance_time false");
		long skipped = server.computeOnServer(s -> dev.outercraft.universe.UniverseClock.skipped()) - skippedBefore;
		double[] morning = localSky(server, top.originX() + 0.5, PlotLayout.SURFACE_Y + 2, top.originZ() + 0.5);
		long clientSkipped = context.computeOnClient(mc -> dev.outercraft.universe.UniverseClock.skipped());
		OuterCraft.LOGGER.info("Slept: the system moved {} ticks forward; on the top face it is now {}, darkening {}", skipped, morning[0], morning[1]);
		double quarter = dev.outercraft.universe.SolarTime.dayLength(Universe.layout(), cradle) / 4;
		check(skipped > 0.66 * quarter && skipped < 1.17 * quarter, "a night's sleep from midnight should skip about a quarter of a day (" + quarter + "), skipped " + skipped);
		check(morning[0] < 300 && morning[1] < 4, "after sleeping it should be just after sunrise and bright: " + java.util.Arrays.toString(morning));
		check(clientSkipped == skippedBefore + skipped, "the client should have been told how far the system moved");
		context.waitTicks(20);
		context.takeScreenshot("phase5b-cradle-top-after-sleeping");
		command(server, "execute as @p at @s run fill ~1 ~ ~-1 ~4 ~2 ~1 minecraft:air");

		// Rain falls on planets only: not on the moon, not in space.
		command(server, "weather rain");
		context.waitTicks(80);
		FaceTransform moonTop = pebble.faceTransform(CubeFace.POS_Y);
		FaceTransform space = cradle.spaceTransform();
		boolean[] rain = server.computeOnServer(s -> {
			ServerLevel level = s.overworld();
			// Somewhere on Cradle's top face whose biome has rain or snow at all (deserts and savannas have none).
			BlockPos onCradle = null;

			for (int dx = 0; dx < 64 && onCradle == null; dx += 8) {
				for (int dz = 0; dz < 64 && onCradle == null; dz += 8) {
					BlockPos p = level.getHeightmapPos(net.minecraft.world.level.levelgen.Heightmap.Types.MOTION_BLOCKING, new BlockPos(top.originX() + dx, 0, top.originZ() + dz));

					if (level.getBiome(p).value().hasPrecipitation()) {
						onCradle = p;
					}
				}
			}

			BlockPos onPebble = level.getHeightmapPos(net.minecraft.world.level.levelgen.Heightmap.Types.MOTION_BLOCKING, new BlockPos(moonTop.originX(), 0, moonTop.originZ()));
			BlockPos inSpace = new BlockPos(space.originX(), space.originY() + (int) cradle.ceilingRadius() + 20, space.originZ());
			Biome.Precipitation none = Biome.Precipitation.NONE;
			return new boolean[] {onCradle != null && level.precipitationAt(onCradle) != none, level.precipitationAt(onPebble) != none, level.precipitationAt(inSpace) != none};
		});
		OuterCraft.LOGGER.info("Rain or snow falling on Cradle {}, on Pebble {}, in space {}", rain[0], rain[1], rain[2]);
		check(rain[0] && !rain[1] && !rain[2], "rain or snow should fall on Cradle only");
		float rainOnCradle = context.computeOnClient(mc -> mc.level.getRainLevel(1));
		context.takeScreenshot("phase5b-rain-on-cradle");
		command(server, "execute as @p run oc tp pebble top");
		settle(context, connection);
		float rainOnPebble = context.computeOnClient(mc -> mc.level.getRainLevel(1));
		OuterCraft.LOGGER.info("Rain seen on Cradle {}, on Pebble {}", rainOnCradle, rainOnPebble);
		check(rainOnCradle > 0.5 && rainOnPebble == 0, "rain should be seen on Cradle and not on Pebble");
		command(server, "weather clear");

		// Pebble seen through Cradle's air: half lit in a daylight sky (its dark half should fade into the
		// sky, not show black), and full at night.
		lookAtPebbleFromCradle(context, server, connection, true, 70, 110);
		closeUpScreenshot(context, "phase5b-half-pebble-in-the-day-sky");
		lookAtPebbleFromCradle(context, server, connection, false, 150, 180);
		closeUpScreenshot(context, "phase5b-full-pebble-at-night");

		// Leave the home face in daylight for whatever comes next.
		command(server, "execute as @p run oc tp cradle top");
		command(server, "execute as @p at @s run oc time until noon");
		settle(context, connection);
	}

	/**
	 * Phase 6c.1 milestone 3: eclipses. Stands right under the middle of Pebble's shadow on Cradle, with
	 * the star well up, and lets {@code /oc eclipse until peak} move the system to the middle of the total
	 * eclipse: it must be as dark as night there, on the server (monsters stop burning) and in what the
	 * client draws. Then Pebble passing right through Cradle's shadow, seen from Cradle's night side.
	 */
	private static void checkEclipses(ClientGameTestContext context, TestServerContext server, TestServerConnection connection) {
		Universe universe = Universe.layout();
		BodySpec cradle = universe.home(), pebble = universe.body(1);
		double now = clientTime(context);

		// The next time the middle of Pebble's shadow crosses a face of Cradle with the star high over it,
		// taking the moment in that crossing when the star is highest.
		double best = -1, when = 0;

		for (double t = now + 600; t < now + 4e6 && (best < 0 || t < when + 3000); t += 25) {
			org.joml.Vector3d spot = dev.outercraft.universe.Eclipses.shadowCenter(universe, pebble, cradle, t);

			if (spot == null) {
				continue;
			}

			CubeFace face = CubeFace.owner(spot.x, spot.y, spot.z);
			org.joml.Vector3d sun = dev.outercraft.universe.SolarTime.sunInBody(universe, cradle, t, new org.joml.Vector3d());
			double high = sun.dot(face.normalX(), face.normalY(), face.normalZ());
			org.joml.Vector3d local = new org.joml.Vector3d(face.bodyToLocal().applyX(spot.x, spot.y, spot.z), 0, face.bodyToLocal().applyZ(spot.x, spot.y, spot.z));
			boolean inside = Math.abs(local.x) < cradle.halfWidth() - 32 && Math.abs(local.z) < cradle.halfWidth() - 32;

			if (inside && high > 0.5 && high > best) {
				best = high;
				when = t;
			}
		}

		check(best > 0, "Pebble's shadow should fall on Cradle under a high star within a few months");
		double central = when;
		org.joml.Vector3d spot = dev.outercraft.universe.Eclipses.shadowCenter(universe, pebble, cradle, central);
		CubeFace face = CubeFace.owner(spot.x, spot.y, spot.z);
		FaceTransform map = cradle.faceTransform(face);
		org.joml.Vector3d plot = map.bodyToPlot(spot, new org.joml.Vector3d());
		OuterCraft.LOGGER.info("The middle of Pebble's shadow crosses Cradle's {} face at {}, {} in {} ticks, the star {} degrees up", face.friendlyName(),
				(int) Math.floor(plot.x) - map.originX(), (int) Math.floor(plot.z) - map.originZ(), central - now, Math.round(Math.toDegrees(Math.asin(best))));

		// Some time before it, go there and hover above the treetops.
		command(server, "oc time skip " + (long) (central - 3000 - now));
		command(server, "execute as @p run oc tp cradle " + face.friendlyName() + " " + ((int) Math.floor(plot.x) - map.originX()) + " " + ((int) Math.floor(plot.z) - map.originZ()));
		server.runOnServer(OuterCraftClientGameTest::letPlayerHover);
		command(server, "execute as @p at @s run tp @s ~ ~20 ~");
		settle(context, connection);

		// Then move to exactly where the shadow's middle will cross that height.
		double[] standing = server.computeOnServer(s -> {
			ServerPlayer player = s.getPlayerList().getPlayers().get(0);
			return new double[] {player.getX(), player.getY(), player.getZ()};
		});
		org.joml.Vector3d height = map.plotToBody(new org.joml.Vector3d(standing[0], standing[1], standing[2]), new org.joml.Vector3d());
		org.joml.Vector3d onAxis = shadowAxisAt(universe, pebble, cradle, central, face, height);
		map.bodyToPlot(onAxis, plot);
		teleport(server, plot.x, plot.y, plot.z, 0, 0);
		context.waitTicks(10);

		// Since the ground became one solid (6c.3), the shadow's middle crosses open sea, where no Watcher can
		// stand: give them a floor of stone at sea level, on this face's own square.
		int seaTop = server.computeOnServer(s -> s.overworld().getSeaLevel()) - 1, reach = 30, half = cradle.halfWidth() - 2;
		int footX = (int) Math.floor(plot.x), footZ = (int) Math.floor(plot.z);
		command(server, "fill " + Math.max(footX - reach, map.originX() - half) + " " + seaTop + " " + Math.max(footZ - reach, map.originZ() - half) + " "
				+ Math.min(footX + reach, map.originX() + half) + " " + seaTop + " " + Math.min(footZ + reach, map.originZ() + half) + " minecraft:stone");
		double[] before = server.computeOnServer(s -> {
			ServerPlayer player = s.getPlayerList().getPlayers().get(0);
			Eclipses.Eclipse coming = Eclipses.next(universe, cradle, face, map.plotToBody(new org.joml.Vector3d(player.getX(), player.getY(), player.getZ()), new org.joml.Vector3d()),
					dev.outercraft.universe.UniverseClock.time(s.overworld()), 20000);
			return coming == null ? new double[0] : new double[] {coming.peak(), coming.greatest(), coming.totalFrom(), coming.totalTo(), coming.start(), coming.end()};
		});
		check(before.length > 0, "an eclipse should be coming");
		OuterCraft.LOGGER.info("Eclipse coming at {} (shadow's middle at {}): greatest {}, total from {} to {}, seen from {} to {}", before[0], central, before[1], before[2], before[3],
				before[4], before[5]);
		check(before[1] >= Eclipses.TOTAL && Math.abs(before[0] - central) < 60, "right under the shadow's middle it should be total, at the middle of the crossing");

		// Before it starts it is plain day.
		double[] day = localSky(server, plot.x, plot.y, plot.z);
		check(day[1] < 4, "it should be day before the eclipse, darkening " + day[1]);

		// Partway in, Pebble has taken a bite out of the star.
		command(server, "oc time skip " + (long) Math.ceil(before[4] + 0.7 * (before[2] - before[4]) - clientTime(context)));
		context.waitTicks(5);
		context.runOnClient(mc -> {
			org.joml.Vector3f star = dev.outercraft.client.render.ClientSky.starDirection();
			aim(mc, new net.minecraft.world.phys.Vec3(star.x, star.y, star.z));
		});
		closeUpScreenshot(context, "phase6c-partial-solar-eclipse-close-up");

		command(server, "execute as @p at @s run oc eclipse until peak");
		context.waitTicks(10);
		double hiddenThere = server.computeOnServer(s -> {
			ServerPlayer player = s.getPlayerList().getPlayers().get(0);
			return Eclipses.hiddenAt(universe, player.getX(), player.getY(), player.getZ(), dev.outercraft.universe.UniverseClock.time(s.overworld()));
		});
		double[] dark = localSky(server, plot.x, plot.y, plot.z);
		boolean burning = server.computeOnServer(s -> s.overworld().environmentAttributes().getValue(net.minecraft.world.attribute.EnvironmentAttributes.MONSTERS_BURN,
				new net.minecraft.world.phys.Vec3(plot.x, plot.y, plot.z)));
		float clientLight = context.computeOnClient(mc -> mc.level.environmentAttributes().getValue(net.minecraft.world.attribute.EnvironmentAttributes.SKY_LIGHT_LEVEL,
				mc.gameRenderer.mainCamera().position()));
		OuterCraft.LOGGER.info("At the peak: {} of the star hidden, time of day {}, darkening {}, monsters burn {}, client sky light {}", hiddenThere, dark[0], dark[1], burning,
				clientLight);
		check(hiddenThere >= 0.99, "the star should be hidden at the peak: " + hiddenThere);
		check(dark[0] < dev.outercraft.universe.SolarTime.SUNSET && dark[1] >= 9, "a total eclipse should be about as dark as night in the middle of the day: " + java.util.Arrays.toString(dark));
		check(!burning, "monsters should not burn in a total eclipse");
		check(clientLight < 6, "the client should see it dark: sky light " + clientLight);

		context.runOnClient(mc -> {
			org.joml.Vector3f star = dev.outercraft.client.render.ClientSky.starDirection();
			aim(mc, new net.minecraft.world.phys.Vec3(star.x, star.y, star.z));
			mc.gui.hud.getChat().clearMessages(false);
		});
		context.waitTicks(5);
		java.nio.file.Path wide = context.takeScreenshot("phase6c-total-solar-eclipse");
		int[] skyNearTheStar = colorAt(wide, 0.5, 0.15);
		closeUpScreenshot(context, "phase6c-total-solar-eclipse-close-up");
		OuterCraft.LOGGER.info("Sky near the eclipsed star: {}", java.util.Arrays.toString(skyNearTheStar));
		check(skyNearTheStar[0] + skyNearTheStar[1] + skyNearTheStar[2] < 150, "the sky should be dark in a total eclipse: " + java.util.Arrays.toString(skyNearTheStar));
		checkEclipseWatchers(context, server, cradle, face, before[3]);

		// Pebble right through Cradle's shadow: a total lunar eclipse, seen from a face of Cradle in the
		// night with Pebble well up.
		double start = clientTime(context) + 600;
		double[] lunar = null;

		for (double t = start; t < start + 4e6 && lunar == null; t += 100) {
			if (Eclipses.shadowOn(universe, pebble, t).hidden() < Eclipses.TOTAL) {
				continue;
			}

			org.joml.Vector3d moon = new org.joml.Vector3d();
			universe.relativeState(pebble, cradle, t, moon, null);
			cradle.spin().toBody(moon, t, moon);

			for (CubeFace f : CubeFace.values()) {
				org.joml.Vector3d n = new org.joml.Vector3d(f.normalX(), f.normalY(), f.normalZ());

				if (new org.joml.Vector3d(moon).fma(-cradle.halfWidth(), n).normalize().dot(n) > 0.5) {
					lunar = new double[] {t, f.ordinal()};
					break;
				}
			}
		}

		check(lunar != null, "Pebble should pass right through Cradle's shadow, well up in some face's sky, within a few months");
		CubeFace night = CubeFace.values()[(int) lunar[1]];
		command(server, "oc time skip " + (long) Math.ceil(lunar[0] - clientTime(context)));
		command(server, "execute as @p run oc tp cradle " + night.friendlyName());
		server.runOnServer(OuterCraftClientGameTest::letPlayerHover);
		command(server, "execute as @p at @s run tp @s ~ ~30 ~");
		settle(context, connection);
		context.runOnClient(mc -> aimAtPebble(mc, cradle, pebble));
		context.waitTicks(5);
		context.takeScreenshot("phase6c-total-lunar-eclipse");
		int[] moonColor = skyColorAtTheCenter(closeUpScreenshot(context, "phase6c-total-lunar-eclipse-close-up"));
		double shaded = Eclipses.shadowOn(universe, pebble, clientTime(context)).hidden();
		OuterCraft.LOGGER.info("Pebble in Cradle's shadow from the {} face: {} shaded, looking {}", night.friendlyName(), shaded, java.util.Arrays.toString(moonColor));
		check(shaded > 0.9, "Pebble should still be in Cradle's shadow: " + shaded);
		check(moonColor[0] > 1.3 * moonColor[2] && moonColor[0] > 25, "Pebble should look dark red in Cradle's shadow: " + java.util.Arrays.toString(moonColor));

		// Leave the home face in daylight for whatever comes next.
		command(server, "execute as @p run oc tp cradle top");
		command(server, "execute as @p at @s run oc time until noon");
		settle(context, connection);
	}

	/**
	 * A cluster of the asteroid belt, reached by teleport: its rocks are where the generator says, and
	 * nothing pulls on anything there. A player at rest stays at rest and one moving keeps moving; mining
	 * is not slowed for being off the ground; a mined block's item floats off and slows without falling;
	 * sand stays where it is put; water boils away.
	 */
	private static void checkAsteroidCluster(ClientGameTestContext context, TestServerContext server, TestServerConnection connection, Universe universe) {
		check(universe.belts().size() == 1 && universe.plots().size() >= 12, "the system should have a belt of clusters: " + universe.plots().size());
		dev.outercraft.universe.OrbitingPlot plot = universe.plots().get(0);
		Frame frame = Frame.of(universe.star(), plot);
		FaceTransform middle = plot.transform();
		dev.outercraft.worldgen.AsteroidField field = dev.outercraft.worldgen.AsteroidField.of(plot);
		OuterCraft.LOGGER.info("Belt {}: {} clusters, {} rocks in {}, reach {}", universe.belts().get(0).name(), universe.plots().size(), field.rocks().size(), plot.name(),
				plot.reach());

		command(server, "gamemode survival @p");
		command(server, "execute as @p run oc tp " + plot.name());
		settle(context, connection);
		context.waitTicks(20);
		context.runOnClient(mc -> mc.gui.hud.getChat().clearMessages(false));
		context.takeScreenshot("phase6c2-asteroid-cluster-from-its-edge");
		String state = context.computeOnClient(mc -> (isIn(mc.player.getX(), mc.player.getY(), mc.player.getZ(), frame) ? "in the cluster" : "elsewhere") + " " + mc.player.getPose()
				+ " gravity " + mc.player.getGravity());
		OuterCraft.LOGGER.info("After teleporting to {}: {}", plot.name(), state);
		check(state.startsWith("in the cluster SWIMMING gravity 0.0"), "the player should float curled up with no gravity in a cluster: " + state);

		// At rest, they stay at rest.
		double[] before = context.computeOnClient(mc -> new double[] {mc.player.getX(), mc.player.getY(), mc.player.getZ()});
		context.waitTicks(20);
		double[] after = context.computeOnClient(mc -> new double[] {mc.player.getX(), mc.player.getY(), mc.player.getZ()});
		double moved = Math.sqrt(Math.pow(after[0] - before[0], 2) + Math.pow(after[1] - before[1], 2) + Math.pow(after[2] - before[2], 2));
		check(moved < 0.01, "a player at rest in a cluster should stay where they are, moved " + moved);

		// The generated rocks are where the field says: the middle of the biggest is solid.
		dev.outercraft.worldgen.AsteroidField.Rock big = field.rocks().stream().max(java.util.Comparator.comparingDouble(dev.outercraft.worldgen.AsteroidField.Rock::radius)).orElseThrow();
		int[] center = {(int) Math.floor(big.x()), (int) Math.floor(big.y()), (int) Math.floor(big.z())};
		dev.outercraft.worldgen.AsteroidField.Material expected = field.at(center[0], center[1], center[2]);

		// Go to the near side of it, just off its surface, facing it.
		org.joml.Vector3d outward = new org.joml.Vector3d(-1, 0.2, 0.3).normalize();
		double surface = field.surface(big, outward.x, outward.y, outward.z);
		org.joml.Vector3d stand = new org.joml.Vector3d(outward).mul(surface + 2.5).add(big.x(), big.y(), big.z()).add(middle.originX(), middle.originY(), middle.originZ());
		org.joml.Vector3d toRock = new org.joml.Vector3d(outward).negate();
		teleport(server, stand.x, stand.y, stand.z, dev.outercraft.handoff.Handoff.yawOf(toRock), dev.outercraft.handoff.Handoff.pitchOf(toRock));
		settle(context, connection);
		context.waitTicks(10);
		context.takeScreenshot("phase6c2-asteroid-cluster");

		String atCenter = server.computeOnServer(s -> s.overworld().getBlockState(new BlockPos(middle.originX() + center[0], middle.originY() + center[1], middle.originZ() + center[2]))
				.getBlock().getName().getString());
		OuterCraft.LOGGER.info("The middle of {}'s biggest rock ({} across, {}): {} (expected {})", plot.name(), Math.round(2 * big.radius()), big.type(), atCenter, expected);
		check(expected == dev.outercraft.worldgen.AsteroidField.Material.HOLLOW ? atCenter.equals("Air") : !atCenter.equals("Air"), "the rock should be generated: " + atCenter);
		boolean emptyOutside = server.computeOnServer(s -> s.overworld().getBlockState(new BlockPos(middle.originX() + plot.buildRadius() + 1, middle.originY(), middle.originZ())).isAir());
		check(emptyOutside, "nothing should be outside a cluster's build sphere");

		// Mining is not slowed for being off the ground; a mined block's item floats off without falling.
		BlockPos target = context.computeOnClient(mc -> mc.hitResult instanceof BlockHitResult hit && hit.getType() == HitResult.Type.BLOCK ? hit.getBlockPos() : null);
		check(target != null, "the player should be looking at the rock");
		float[] speeds = server.computeOnServer(s -> {
			ServerPlayer player = s.getPlayerList().getPlayers().get(0);
			BlockState rock = s.overworld().getBlockState(target);
			return new float[] {player.getDestroySpeed(rock), player.getInventory().getSelectedItem().getDestroySpeed(rock), player.onGround() ? 1 : 0};
		});
		check(speeds[2] == 0 && speeds[0] == speeds[1], "mining off the ground in a cluster should not be slowed: " + speeds[0] + " against " + speeds[1]);
		java.util.UUID item = server.computeOnServer(s -> {
			ServerLevel level = s.overworld();
			level.setBlock(target, Blocks.IRON_ORE.defaultBlockState(), 3);
			level.destroyBlock(target, true, s.getPlayerList().getPlayers().get(0));
			java.util.List<net.minecraft.world.entity.item.ItemEntity> drops = level.getEntitiesOfClass(net.minecraft.world.entity.item.ItemEntity.class,
					new net.minecraft.world.phys.AABB(target).inflate(2));
			return drops.isEmpty() ? null : drops.get(0).getUUID();
		});
		check(item != null, "mining should drop an item");
		// Its speed only fades with the item's own air drag (2% a tick, every way alike); nothing pulls it down.
		double[] start = itemState(server, item);
		long startTick = server.computeOnServer(s -> s.overworld().getGameTime());
		context.waitTicks(40);
		double[] end = itemState(server, item);
		long ticks = server.computeOnServer(s -> s.overworld().getGameTime()) - startTick;
		double dragOnly = start[4] * Math.pow(0.98, ticks);
		double drift = Math.sqrt(Math.pow(end[0] - start[0], 2) + Math.pow(end[1] - start[1], 2) + Math.pow(end[2] - start[2], 2));
		OuterCraft.LOGGER.info("A mined item in {} over {} ticks: vertical speed from {} to {} (drag alone would leave {}), drifted {} blocks", plot.name(), ticks, start[4], end[4],
				dragOnly, drift);
		check(Math.abs(end[4] - dragOnly) < 0.01, "a mined item should not fall: vertical speed " + end[4] + ", drag alone would leave " + dragOnly);
		check(drift > 1 && isIn(end[0], end[1], end[2], frame), "the item should drift off and stay in the cluster: " + drift);

		// Sand stays where it is put, with nothing under it.
		BlockPos sand = new BlockPos((int) Math.floor(stand.x), (int) Math.floor(stand.y) + 3, (int) Math.floor(stand.z));
		server.runOnServer(s -> {
			s.overworld().setBlock(sand.below(), Blocks.AIR.defaultBlockState(), 3);
			s.overworld().setBlock(sand, Blocks.SAND.defaultBlockState(), 3);
		});
		context.waitTicks(10);
		boolean stayed = server.computeOnServer(s -> s.overworld().getBlockState(sand).is(Blocks.SAND));
		boolean[] boils = server.computeOnServer(s -> new boolean[] {
				s.overworld().environmentAttributes().getValue(net.minecraft.world.attribute.EnvironmentAttributes.WATER_EVAPORATES, net.minecraft.world.phys.Vec3.atCenterOf(sand)),
				s.overworld().environmentAttributes().getValue(net.minecraft.world.attribute.EnvironmentAttributes.WATER_EVAPORATES,
						new net.minecraft.world.phys.Vec3(universe.home().faceTransform(CubeFace.POS_Y).originX(), PlotLayout.SURFACE_Y, universe.home().faceTransform(CubeFace.POS_Y).originZ()))});
		OuterCraft.LOGGER.info("In {}: sand stayed {}, water boils away {} (on Cradle {})", plot.name(), stayed, boils[0], boils[1]);
		check(stayed, "sand should not fall in a cluster");
		check(boils[0] && !boils[1], "water should boil away in a cluster and not on Cradle");

		command(server, "gamemode creative @p");
		checkFlyingToAndFromACluster(context, server, connection, universe, universe.plots().get(1));
		command(server, "execute as @p run oc tp cradle top");
		server.runOnServer(OuterCraftClientGameTest::letPlayerHover);
		settle(context, connection);
	}

	/**
	 * Out in the star's space beside a cluster, moving with it: its near side has been sent ahead. Drift
	 * in, and it takes over (weightless, at rest relative to it but for the push in, the server agreeing,
	 * drawn against black space). Then out again past its reach, back into the star's space at the
	 * cluster's speed plus the push out, where nothing turns "up" (no up between the planets).
	 */
	private static void checkFlyingToAndFromACluster(ClientGameTestContext context, TestServerContext server, TestServerConnection connection, Universe universe,
			dev.outercraft.universe.OrbitingPlot plot) {
		BodySpec star = universe.star();
		Frame inside = Frame.of(star, plot), space = star.spaceFrame();
		FaceTransform middle = plot.transform();
		server.runOnServer(s -> {
			ServerPlayer player = s.getPlayerList().getPlayers().get(0);
			player.getAbilities().flying = false;
			player.onUpdateAbilities();
		});
		command(server, "execute as @p run oc tp " + plot.name() + " space");
		context.waitFor(mc -> isIn(mc.player.getX(), mc.player.getY(), mc.player.getZ(), space), 100);
		context.waitTicks(10);

		// Moving with it, out in the star's space, a little outside its reach.
		double[] alongside = relativeToCluster(context, plot);
		OuterCraft.LOGGER.info("Beside {} in {}'s space: {} blocks from its middle (reach {}), moving {} a tick relative to it ({} a tick in all)", plot.name(), star.name(),
				len(alongside), plot.reach(), Math.sqrt(alongside[3] * alongside[3] + alongside[4] * alongside[4] + alongside[5] * alongside[5]),
				len(java.util.Arrays.copyOfRange(spaceState(context), 3, 6)));
		check(len(alongside) > plot.reach() && len(alongside) < plot.reach() + 40, "the player should be just outside the cluster's reach: " + len(alongside));
		check(Math.abs(alongside[3]) + Math.abs(alongside[4]) + Math.abs(alongside[5]) < 0.05, "the player should be moving with the cluster");

		// The near side of the cluster has been sent ahead, before going in.
		int sentX = Math.floorDiv(middle.originX() - plot.buildRadius() + 24, 16), sentZ = Math.floorDiv(middle.originZ(), 16);
		boolean sentAhead = false;

		for (int tick = 0; tick < 100 && !sentAhead; tick++) {
			context.waitTick();
			sentAhead = context.computeOnClient(mc -> mc.level.getChunkSource().hasChunk(sentX, sentZ));
		}

		check(sentAhead, "the cluster's near side should be sent before going in");

		// Drift in at a block a tick relative to it.
		push(server, space, plot, 1, 0, 0);
		dev.outercraft.client.handoff.ClientHandoff.lastGravityNotice = "";
		context.waitFor(mc -> isIn(mc.player.getX(), mc.player.getY(), mc.player.getZ(), inside), 200);
		String notice = dev.outercraft.client.handoff.ClientHandoff.lastGravityNotice;
		double[] arrived = context.computeOnClient(mc -> {
			org.joml.Vector3d p = middle.plotToBody(new org.joml.Vector3d(mc.player.getX(), mc.player.getY(), mc.player.getZ()), new org.joml.Vector3d());
			net.minecraft.world.phys.Vec3 v = mc.player.getDeltaMovement();
			return new double[] {p.x, p.y, p.z, v.x, v.y, v.z, mc.player.getGravity(), mc.player.getPose() == net.minecraft.world.entity.Pose.SWIMMING ? 1 : 0};
		});
		OuterCraft.LOGGER.info("Drifted into {}: \"{}\", {} blocks from its middle, moving {} {} {} in it, gravity {}", plot.name(), notice, len(arrived), arrived[3], arrived[4],
				arrived[5], arrived[6]);
		check(notice.equals("Entering " + plot.name() + " · weightless"), "going in should say so: " + notice);
		check(len(arrived) < plot.reach() && len(arrived) > plot.reach() - 8, "the player should arrive just inside the reach: " + len(arrived));
		check(Math.abs(arrived[3] - 1) < 0.05 && Math.abs(arrived[4]) < 0.05 && Math.abs(arrived[5]) < 0.05, "only the push in should be left over: " + arrived[3] + " " + arrived[4] + " " + arrived[5]);
		check(arrived[6] == 0, "nothing should pull on the player in the cluster");
		context.waitTicks(10);
		checkServerAgrees(context, server, inside, 8);
		boolean curledUp = context.computeOnClient(mc -> mc.player.getPose() == net.minecraft.world.entity.Pose.SWIMMING);
		check(curledUp, "the player should float curled up in the cluster");

		// Seen inside: the cluster's rocks (those beyond its loaded chunks from their model) against black space.
		context.runOnClient(mc -> aim(mc, new net.minecraft.world.phys.Vec3(1, -0.1, 0.05).normalize()));
		connection.waitForChunksRender();
		context.waitTicks(5);
		context.takeScreenshot("phase6c2-drifting-into-a-cluster");
		int[] drawn = context.computeOnClient(mc -> new int[] {dev.outercraft.client.render.DistantBodies.clustersDrawn, dev.outercraft.client.render.DistantBodies.rocksLeftToBlocks,
				Math.round(dev.outercraft.client.render.DistantBodies.spaceness(mc.level, mc.gameRenderer.mainCamera()) * 100)});
		OuterCraft.LOGGER.info("Inside {}: {} clusters drawn, {} of its {} rocks left to their blocks, spaceness {}%", plot.name(), drawn[0], drawn[1],
				dev.outercraft.worldgen.AsteroidField.of(plot).rocks().size(), drawn[2]);
		check(drawn[0] >= 1 && drawn[2] == 100, "inside a cluster it and the others in sight should be drawn against black space");

		// Out again the way it came, faster.
		server.runOnServer(s -> {
			ServerPlayer player = s.getPlayerList().getPlayers().get(0);
			player.setDeltaMovement(-2, 0, 0);
			player.connection.send(new net.minecraft.network.protocol.game.ClientboundSetEntityMotionPacket(player));
		});
		dev.outercraft.client.handoff.ClientHandoff.lastGravityNotice = "";
		context.waitFor(mc -> isIn(mc.player.getX(), mc.player.getY(), mc.player.getZ(), space), 300);
		notice = dev.outercraft.client.handoff.ClientHandoff.lastGravityNotice;
		double[] left = relativeToCluster(context, plot);
		OuterCraft.LOGGER.info("Drifted out of {}: \"{}\", {} blocks from its middle, moving {} {} {} relative to it", plot.name(), notice, len(left), left[3], left[4], left[5]);
		check(notice.equals("Leaving " + plot.name()), "coming out should say so: " + notice);
		check(Math.abs(left[3] + 2) < 0.05 && Math.abs(left[4]) < 0.05 && Math.abs(left[5]) < 0.05, "the cluster's own speed should come along: " + left[3] + " " + left[4] + " " + left[5]);
		context.waitTicks(10);
		checkServerAgrees(context, server, space, 24);

		// Out in the star's space nothing gives an up either (asked for on 2026-12-01): the player's "up" (not
		// the camera's, which also leans with the pitch) stays as it was.
		org.joml.Vector3f upBefore = context.computeOnClient(mc -> dev.outercraft.client.view.PlayerOrientation.up(new org.joml.Vector3f()));
		context.waitTicks(40);
		org.joml.Vector3f upAfter = context.computeOnClient(mc -> dev.outercraft.client.view.PlayerOrientation.up(new org.joml.Vector3f()));
		check(upBefore.dot(upAfter) > 0.999, "out in the star's space, nothing should turn the player's up: " + upBefore + " then " + upAfter);

		// From out here, the cluster.
		context.runOnClient(mc -> {
			double t = dev.outercraft.universe.UniverseClock.time(mc.level);
			org.joml.Vector3d toMiddle = plot.offset(star, t, new org.joml.Vector3d()).sub(star.spaceTransform().plotToBody(
					new org.joml.Vector3d(mc.player.getX(), mc.player.getEyeY(), mc.player.getZ()), new org.joml.Vector3d()));
			aim(mc, new net.minecraft.world.phys.Vec3(toMiddle.x, toMiddle.y, toMiddle.z).normalize());
		});
		context.waitTicks(10);
		context.takeScreenshot("phase6c2-cluster-from-space");
		check(context.computeOnClient(mc -> dev.outercraft.client.render.DistantBodies.clustersDrawn) >= 1, "the cluster should be drawn from space");
	}

	/** Sets the player moving relative to a cluster: its own speed plus this, in the star's space. */
	private static void push(TestServerContext server, Frame space, dev.outercraft.universe.OrbitingPlot plot, double vx, double vy, double vz) {
		server.runOnServer(s -> {
			double t = dev.outercraft.universe.UniverseClock.time(s.overworld());
			org.joml.Vector3d v = plot.velocity(space.body(), t, new org.joml.Vector3d()).add(vx, vy, vz);
			ServerPlayer player = s.getPlayerList().getPlayers().get(0);
			player.setDeltaMovement(v.x, v.y, v.z);
			player.connection.send(new net.minecraft.network.protocol.game.ClientboundSetEntityMotionPacket(player));
		});
	}

	/** Where the client player is from a cluster's middle and how fast they move relative to it, in space's axes, from either side of its reach. */
	private static double[] relativeToCluster(ClientGameTestContext context, dev.outercraft.universe.OrbitingPlot plot) {
		double[] state = spaceState(context);
		return context.computeOnClient(mc -> {
			double t = dev.outercraft.universe.UniverseClock.time(mc.level);
			BodySpec star = Universe.layout().star();
			org.joml.Vector3d p = plot.offset(star, t, new org.joml.Vector3d()), v = plot.velocity(star, t, new org.joml.Vector3d());
			return new double[] {state[0] - p.x, state[1] - p.y, state[2] - p.z, state[3] - v.x, state[4] - v.y, state[5] - v.z};
		});
	}

	/**
	 * The rocket pack, weightless in a cluster: a second of forward thrust gives the speed it should and
	 * the server burns that much fuel; the brake stops it; the mouse turns the view on over the top, and
	 * the server sees the same look; the roll key rolls it; upside down the crosshair still finds the
	 * rock in front, and breaking it works; drifting out, the view stays free with no jump.
	 */
	private static void checkRocketPack(ClientGameTestContext context, TestServerContext server, TestServerConnection connection, Universe universe) {
		// Crafting: two tier III thrusters, four flight-3 rockets, two levers and a leather chestplate make a full pack (tier II thrusters
		// make nothing); gunpowder refuels it as it does a thruster.
		int[] made = server.computeOnServer(s -> {
			ServerLevel level = s.overworld();
			net.minecraft.world.item.ItemStack none = net.minecraft.world.item.ItemStack.EMPTY;
			java.util.function.IntFunction<java.util.Map<Character, net.minecraft.world.item.ItemStack>> keys = tier -> java.util.Map.of(
					'L', new net.minecraft.world.item.ItemStack(net.minecraft.world.item.Items.LEVER), 'R', rocket(3),
					'C', new net.minecraft.world.item.ItemStack(net.minecraft.world.item.Items.LEATHER_CHESTPLATE), 'T', dev.outercraft.item.ThrusterItem.full(tier));
			net.minecraft.world.item.ItemStack pack = craft(s, level, "LRL" + "RCR" + "TRT", keys.apply(3));
			boolean weakerMakesNothing = craft(s, level, "LRL" + "RCR" + "TRT", keys.apply(2)).isEmpty();
			net.minecraft.world.item.ItemStack gunpowder = new net.minecraft.world.item.ItemStack(net.minecraft.world.item.Items.GUNPOWDER);
			var refuel = net.minecraft.world.item.crafting.CraftingInput.of(2, 2, java.util.List.of(new net.minecraft.world.item.ItemStack(dev.outercraft.item.OuterCraftItems.ROCKET_PACK),
					gunpowder, gunpowder.copy(), none));
			net.minecraft.world.item.ItemStack refueled = s.getRecipeManager().getRecipeFor(net.minecraft.world.item.crafting.RecipeType.CRAFTING, refuel, level)
					.map(recipe -> recipe.value().assemble(refuel)).orElse(none);
			return new int[] {pack.is(dev.outercraft.item.OuterCraftItems.ROCKET_PACK) ? 1 : 0, dev.outercraft.item.FuelTank.fuel(pack), dev.outercraft.item.FuelTank.fuel(refueled),
					weakerMakesNothing ? 1 : 0};
		});
		OuterCraft.LOGGER.info("Crafted a rocket pack: {} with {} ticks of fuel; an empty one with 2 gunpowder has {}; tier II thrusters make nothing: {}", made[0] == 1, made[1],
				made[2], made[3] == 1);
		check(made[0] == 1 && made[1] == dev.outercraft.item.RocketPackItem.CAPACITY && made[2] == 2 * dev.outercraft.item.FuelTank.PER_GUNPOWDER && made[3] == 1,
				"rocket pack crafting is wrong: " + java.util.Arrays.toString(made));

		dev.outercraft.universe.OrbitingPlot plot = universe.plots().get(2);
		Frame inside = Frame.of(universe.star(), plot);
		command(server, "gamemode survival @p");
		command(server, "effect give @p water_breathing 600 0 true");
		command(server, "effect give @p resistance 600 4 true");
		command(server, "item replace entity @p armor.chest with outercraft:rocket_pack[outercraft:fuel=1200]");
		command(server, "execute as @p run oc tp " + plot.name());
		settle(context, connection);
		context.waitTicks(10);
		boolean free = context.computeOnClient(mc -> dev.outercraft.client.view.PlayerOrientation.isFree() && isIn(mc.player.getX(), mc.player.getY(), mc.player.getZ(), inside));
		check(free, "the view should be free in a cluster");

		// A second of forward thrust: 20 ticks of THRUST, burning a tick of fuel each.
		int fuelBefore = packFuel(server);
		context.getInput().holdKey(options -> options.keyUp);
		context.waitTicks(20);
		context.getInput().releaseKey(options -> options.keyUp);
		context.waitTicks(3);
		double[] moving = context.computeOnClient(mc -> {
			net.minecraft.world.phys.Vec3 v = mc.player.getDeltaMovement();
			return new double[] {v.length(), v.normalize().dot(mc.player.getLookAngle())};
		});
		int burned = fuelBefore - packFuel(server);
		OuterCraft.LOGGER.info("A second of the rocket pack: {} blocks a tick along the look ({}), {} ticks of fuel burned", moving[0], moving[1], burned);
		check(Math.abs(moving[0] - 20 * dev.outercraft.pack.RocketPack.THRUST) < 3 * dev.outercraft.pack.RocketPack.THRUST && moving[1] > 0.99,
				"a second of thrust should give about 0.4 blocks a tick forward: " + moving[0]);
		check(burned >= 17 && burned <= 24, "the server should burn about a tick of fuel per tick of thrust: " + burned);

		// The brake stops it.
		context.getInput().holdKey(dev.outercraft.client.pack.RocketPackControl.BRAKE);
		context.waitTicks(15);
		context.getInput().releaseKey(dev.outercraft.client.pack.RocketPackControl.BRAKE);
		double stopped = context.computeOnClient(mc -> mc.player.getDeltaMovement().length());
		check(stopped < 1e-3, "the brake should bring the player to rest: " + stopped);

		// Looking up 120 degrees in one go carries on over the top: looking up and back, upside down by half.
		float[][] before = context.computeOnClient(OuterCraftClientGameTest::clientView);
		context.runOnClient(mc -> mc.player.turn(0, -800));
		context.waitTicks(5);
		float[][] over = context.computeOnClient(OuterCraftClientGameTest::clientView);
		double turned = Math.toDegrees(Math.acos(Math.clamp(dot(before[0], over[0]), -1, 1)));
		double[] serverLook = server.computeOnServer(s -> {
			net.minecraft.world.phys.Vec3 look = s.getPlayerList().getPlayers().get(0).getLookAngle();
			return new double[] {look.x, look.y, look.z};
		});
		double agree = serverLook[0] * over[0][0] + serverLook[1] * over[0][1] + serverLook[2] * over[0][2];
		OuterCraft.LOGGER.info("Looked up 120 degrees: turned {}, now looking {} {} {} with up {} {} {}; the server's look agrees by {}", turned, over[0][0], over[0][1],
				over[0][2], over[1][0], over[1][1], over[1][2], agree);
		check(Math.abs(turned - 120) < 2 && over[1][1] < -0.4, "the view should go on over the top: turned " + turned + ", up " + over[1][1]);
		check(agree > 0.99, "the server should see the same look: " + agree);

		// The roll key: a second of it is 80 degrees about the look.
		context.getInput().holdKey(dev.outercraft.client.pack.RocketPackControl.ROLL_RIGHT);
		context.waitTicks(20);
		context.getInput().releaseKey(dev.outercraft.client.pack.RocketPackControl.ROLL_RIGHT);
		context.waitTicks(2);
		float[][] rolled = context.computeOnClient(OuterCraftClientGameTest::clientView);
		double rollAngle = Math.toDegrees(Math.acos(Math.clamp(dot(over[1], rolled[1]), -1, 1)));
		OuterCraft.LOGGER.info("Rolled {} degrees; the look moved by {}", rollAngle, Math.toDegrees(Math.acos(Math.clamp(dot(over[0], rolled[0]), -1, 1))));
		check(Math.abs(rollAngle - 80) < 9 && dot(over[0], rolled[0]) > 0.9999, "a second of rolling should roll about 80 degrees about the look: " + rollAngle);

		// Upside down beside a rock, facing it: the crosshair is on it, and it can be broken.
		dev.outercraft.worldgen.AsteroidField field = dev.outercraft.worldgen.AsteroidField.of(plot);
		dev.outercraft.worldgen.AsteroidField.Rock big = field.rocks().stream().max(java.util.Comparator.comparingDouble(dev.outercraft.worldgen.AsteroidField.Rock::radius)).orElseThrow();
		FaceTransform middle = plot.transform();
		org.joml.Vector3d outward = new org.joml.Vector3d(0.3, -0.2, -1).normalize();
		double surface = field.surface(big, outward.x, outward.y, outward.z);
		org.joml.Vector3d stand = new org.joml.Vector3d(outward).mul(surface + 2.5).add(big.x(), big.y(), big.z()).add(middle.originX(), middle.originY(), middle.originZ());
		org.joml.Vector3d toRock = new org.joml.Vector3d(outward).negate();
		command(server, "gamemode creative @p");
		teleport(server, stand.x, stand.y, stand.z, dev.outercraft.handoff.Handoff.yawOf(toRock), dev.outercraft.handoff.Handoff.pitchOf(toRock));
		settle(context, connection);
		context.runOnClient(mc -> {
			for (int i = 0; i < 72 && clientView(mc)[1][1] > -0.9f; i++) {
				dev.outercraft.client.view.PlayerOrientation.roll(mc.player, 5);
			}
		});
		context.waitTicks(5);
		Object[] aimed = context.computeOnClient(mc -> new Object[] {clientView(mc), mc.hitResult instanceof BlockHitResult hit && hit.getType() == HitResult.Type.BLOCK ? hit : null});
		float[][] upsideDown = (float[][]) aimed[0];
		BlockHitResult hit = (BlockHitResult) aimed[1];
		context.takeScreenshot("phase6c2-upside-down-at-a-rock");
		check(upsideDown[1][1] < -0.9f, "the view should be upside down: up " + upsideDown[1][1]);
		check(hit != null, "upside down, the crosshair should be on the rock in front");
		BlockPos broken = hit.getBlockPos();
		String was = server.computeOnServer(s -> s.overworld().getBlockState(broken).getBlock().getName().getString());
		context.runOnClient(mc -> mc.gameMode.startDestroyBlock(broken, hit.getDirection()));
		context.waitTicks(5);
		boolean gone = server.computeOnServer(s -> s.overworld().getBlockState(broken).isAir());
		OuterCraft.LOGGER.info("Upside down, broke the {} at {}: gone on the server {}", was, broken, gone);
		check(gone, "breaking the block in front, upside down, should work: " + was);

		// Chips off a block float here: no hop and no fall, so on average they go nowhere.
		double drift = particleDrift(context, 0);
		OuterCraft.LOGGER.info("Block particles in the cluster rose {} blocks on average in 10 ticks", drift);
		check(Math.abs(drift) < 0.1, "particles should float in a weightless cluster, but rose " + drift);

		// Running out of air while drifting away from the rock keeps the drift: no knockback, no stop.
		command(server, "gamemode survival @p");
		command(server, "effect clear @p");
		float healthBefore = context.computeOnClient(mc -> mc.player.getHealth());
		context.runOnClient(mc -> mc.player.setDeltaMovement(outward.x * 0.2, outward.y * 0.2, outward.z * 0.2));
		server.runOnServer(s -> s.getPlayerList().getPlayers().get(0).setAirSupply(-15));
		context.waitTicks(15);
		double[] drowning = context.computeOnClient(mc -> {
			net.minecraft.world.phys.Vec3 v = mc.player.getDeltaMovement();
			return new double[] {v.x, v.y, v.z, mc.player.getHealth()};
		});
		double outwardSpeed = drowning[0] * outward.x + drowning[1] * outward.y + drowning[2] * outward.z;
		double sideways = Math.sqrt(Math.max(0, drowning[0] * drowning[0] + drowning[1] * drowning[1] + drowning[2] * drowning[2] - outwardSpeed * outwardSpeed));
		OuterCraft.LOGGER.info("Out of air while drifting at 0.2: health {} -> {}, now drifting {} away and {} sideways", healthBefore, drowning[3], outwardSpeed, sideways);
		check(drowning[3] < healthBefore, "running out of air should hurt");
		check(Math.abs(outwardSpeed - 0.2) < 0.005 && sideways < 0.005, "running out of air should not change the drift: " + outwardSpeed + " away, " + sideways + " sideways");
		command(server, "gamemode creative @p");

		// The star from the belt: its glare stands out from the band of specks behind it.
		context.runOnClient(mc -> {
			Frame here = Universe.layout().frameAt(mc.player.getX(), mc.player.getY(), mc.player.getZ());
			double t = dev.outercraft.universe.UniverseClock.time(mc.level);
			org.joml.Vector3d toStar = here.plotToSpace(new org.joml.Vector3d(mc.player.getX(), mc.player.getY(), mc.player.getZ()), t, new org.joml.Vector3d()).negate().normalize();
			here.fromSpace(t, new org.joml.Matrix3d()).transform(toStar);
			aim(mc, new net.minecraft.world.phys.Vec3(toStar.x, toStar.y, toStar.z).normalize());
			mc.gui.hud.getChat().clearMessages(false);
		});
		context.waitTicks(5);
		context.takeScreenshot("phase6c2-the-star-from-the-belt");

		// Out of the cluster: looking along its orbit with up rolled 30 degrees off pointing away from the
		// star, drift out. The view is kept whole across the crossing, then levels a little each tick.
		command(server, "execute as @p run oc tp " + plot.name());
		settle(context, connection);
		double[] at = spaceState(context);
		org.joml.Vector3f away = new org.joml.Vector3f((float) at[0], (float) at[1], (float) at[2]).normalize();
		org.joml.Vector3d along = plot.velocity(universe.star(), clientTime(context), new org.joml.Vector3d()).normalize();
		context.runOnClient(mc -> {
			aim(mc, new net.minecraft.world.phys.Vec3(along.x, along.y, along.z));
			mc.player.yRotO = mc.player.getYRot();
			mc.player.xRotO = mc.player.getXRot();
		});
		context.waitTick();
		context.runOnClient(mc -> {
			float[][] view = clientView(mc);
			org.joml.Vector3f forward = new org.joml.Vector3f(view[0][0], view[0][1], view[0][2]), up = new org.joml.Vector3f(view[1][0], view[1][1], view[1][2]);
			org.joml.Vector3f level = new org.joml.Vector3f(away).sub(new org.joml.Vector3f(forward).mul(away.dot(forward))).normalize();
			float toLevel = (float) Math.toDegrees(Math.atan2(new org.joml.Vector3f(up).cross(level).dot(forward), up.dot(level)));
			dev.outercraft.client.view.PlayerOrientation.roll(mc.player, toLevel + 30);
		});
		context.waitTick();
		server.runOnServer(s -> {
			ServerPlayer player = s.getPlayerList().getPlayers().get(0);
			player.setDeltaMovement(-1.5, 0, 0);
			player.connection.send(new net.minecraft.network.protocol.game.ClientboundSetEntityMotionPacket(player));
		});
		float[][] last = context.computeOnClient(OuterCraftClientGameTest::clientView);
		double biggestStep = 0;
		int outFor = 0;

		for (int tick = 0; tick < 200 && outFor < 40; tick++) {
			context.waitTick();
			float[][] now = context.computeOnClient(OuterCraftClientGameTest::clientView);
			biggestStep = Math.max(biggestStep, Math.toDegrees(Math.max(Math.acos(Math.clamp(dot(last[0], now[0]), -1, 1)), Math.acos(Math.clamp(dot(last[1], now[1]), -1, 1)))));
			last = now;
			// Out in the star's space, still free: nothing there gives an up (asked for on 2026-12-01).
			outFor += context.computeOnClient(mc -> {
				Frame here = Universe.layout().frameAt(mc.player.getX(), mc.player.getY(), mc.player.getZ());
				return here != null && here.body().isStar() && here.isSpace();
			}) ? 1 : 0;
		}

		double level = context.computeOnClient(mc -> {
			FaceTransform starSpace = universe.star().spaceTransform();
			org.joml.Vector3f up = dev.outercraft.client.view.PlayerOrientation.up(new org.joml.Vector3f());
			org.joml.Vector3d out = new org.joml.Vector3d(mc.player.getX() - starSpace.originX(), mc.player.getY() - starSpace.originY(), mc.player.getZ() - starSpace.originZ()).normalize();
			return up.x * out.x + up.y * out.y + up.z * out.z;
		});
		boolean stillFree = context.computeOnClient(mc -> dev.outercraft.client.view.PlayerOrientation.isFree());
		OuterCraft.LOGGER.info("Drifted out of {} rolled 30 degrees: the view turned at most {} degrees in a tick, up away from the star by {}, free {}", plot.name(), biggestStep, level, stillFree);
		check(outFor >= 40, "the player should have drifted out of the cluster");
		check(biggestStep < 10, "the view should not jump: " + biggestStep + " degrees in one tick");
		check(stillFree, "out in the star's space the view should stay free, with no up");

		command(server, "item replace entity @p armor.chest with air");
		command(server, "effect clear @p");
	}

	/**
	 * Weightless, without a pack (asked for on 2026-12-02): sneaking presses the player to the rock they are
	 * on, square to it, whichever way they look. Drifting off a wall looking away from it, they come back
	 * to it and stay; clambering away from it while sneaking does not take them off; crawling into a corner they
	 * go on onto the other wall, and past a wall's end, round onto its end, holding on.
	 */
	private static void checkClingingToRock(ClientGameTestContext context, TestServerContext server, TestServerConnection connection, Universe universe) {
		dev.outercraft.universe.OrbitingPlot plot = universe.plots().get(2);
		Frame inside = Frame.of(universe.star(), plot);
		command(server, "gamemode survival @p");
		command(server, "effect give @p resistance 600 4 true");
		command(server, "execute as @p run oc tp " + plot.name());
		settle(context, connection);
		check(context.computeOnClient(mc -> isIn(mc.player.getX(), mc.player.getY(), mc.player.getZ(), inside)), "the player should be in " + plot.name());

		// A wall of stone two blocks east (A), and a second one square to it at its south end (B, facing north,
		// ending two blocks west of the player), in a box of air, in the cluster's middle (out where it arrives,
		// the cells may be beyond what it holds).
		BlockPos at = new BlockPos(plot.transform().originX(), plot.transform().originY(), plot.transform().originZ());
		int wallX = at.getX() + 2, wallZ = at.getZ() + 3, endX = at.getX() - 2;
		server.runOnServer(s -> {
			ServerLevel level = s.overworld();

			for (int dx = -6; dx <= 6; dx++) {
				for (int dy = -4; dy <= 4; dy++) {
					for (int dz = -6; dz <= 6; dz++) {
						BlockPos pos = at.offset(dx, dy, dz);
						boolean a = pos.getX() == wallX && Math.abs(dy) <= 2 && Math.abs(dz) <= 2;
						boolean b = pos.getZ() == wallZ && Math.abs(dy) <= 2 && pos.getX() >= endX && pos.getX() < wallX;
						level.setBlock(pos, a || b ? Blocks.STONE.defaultBlockState() : Blocks.AIR.defaultBlockState(), 3);
					}
				}
			}
		});
		// Curled up (a cube 0.6 across), a fifth of a block off the wall, looking away from it (west); sneaking, set drifting away.
		teleport(server, wallX - 0.3 - 0.2, at.getY() + 0.2, at.getZ() + 0.5, 90, 0);
		context.waitTicks(10);
		java.util.function.Function<net.minecraft.client.Minecraft, double[]> state = mc -> new double[] {wallX - mc.player.getBoundingBox().maxX,
				mc.player.getDeltaMovement().length()};
		context.getInput().holdKey(options -> options.keyShift);
		context.waitTicks(2);
		BlockPos facing = new BlockPos(wallX, at.getY(), at.getZ());
		String onServer = server.computeOnServer(s -> s.overworld().getBlockState(facing).toString());
		String sees = context.computeOnClient(mc -> "sneaking " + mc.player.isShiftKeyDown() + ", rock toward " + dev.outercraft.physics.Weightless.wallToward(mc.player, 0.6)
				+ ", " + (wallX - mc.player.getBoundingBox().maxX) + " off it; wall at " + facing + " " + mc.level.getBlockState(facing) + " (server " + onServer + "), box "
				+ mc.player.getBoundingBox() + ", at " + at);
		server.runOnServer(s -> {
			ServerPlayer player = s.getPlayerList().getPlayers().get(0);
			player.setDeltaMovement(-0.1, 0, 0);
			player.connection.send(new net.minecraft.network.protocol.game.ClientboundSetEntityMotionPacket(player));
		});
		context.waitTicks(20);
		double[] held = context.computeOnClient(state::apply);
		// Clambering away from it, still sneaking.
		context.getInput().holdKey(options -> options.keyUp);
		context.waitTicks(20);
		context.getInput().releaseKey(options -> options.keyUp);
		double[] clambered = context.computeOnClient(state::apply);

		// Still sneaking, along A (south) into the corner with B, then onto B: up it, as it were, away from A
		// (asked for on 2026-12-02: sneaking held the player to the face they were on).
		context.runOnClient(mc -> {
			mc.player.setYRot(0);
			mc.player.setXRot(0);
		});
		context.getInput().holdKey(options -> options.keyUp);
		context.waitTicks(30);
		context.runOnClient(mc -> {
			mc.player.setYRot(90);
			mc.player.setXRot(0);
		});
		context.waitTicks(12);
		// How far from A and from B.
		double[] onB = context.computeOnClient(mc -> new double[] {wallX - mc.player.getBoundingBox().maxX, wallZ - mc.player.getBoundingBox().maxZ});
		// On along B, past its end: round onto its end, and held there (not flung off) with forward still held.
		context.waitTicks(50);
		context.getInput().releaseKey(options -> options.keyUp);
		context.waitTicks(5);
		double[] round = context.computeOnClient(mc -> {
			net.minecraft.world.phys.AABB box = mc.player.getBoundingBox();
			net.minecraft.world.phys.Vec3 near = dev.outercraft.physics.Weightless.wallToward(mc.player, 0.1);
			return new double[] {box.maxX, box.maxZ, near == null ? 0 : 1, mc.player.getDeltaMovement().length()};
		});
		// On the top of A (up being the game's own up), sneaking east off its edge: round onto its east face, not held
		// back at the edge as sneaking does on the ground (asked for on 2026-12-02).
		teleport(server, wallX + 0.5, at.getY() + 3, at.getZ() + 0.5, -90, 0);
		context.waitTicks(10);
		context.runOnClient(mc -> {
			mc.player.setYRot(-90);
			mc.player.setXRot(0);
		});
		context.getInput().holdKey(options -> options.keyUp);
		context.waitTicks(40);
		context.getInput().releaseKey(options -> options.keyUp);
		context.waitTicks(5);
		double[] overTop = context.computeOnClient(mc -> {
			net.minecraft.world.phys.AABB box = mc.player.getBoundingBox();
			net.minecraft.world.phys.Vec3 near = dev.outercraft.physics.Weightless.wallToward(mc.player, 0.1);
			return new double[] {box.minX, box.minY, near == null ? 0 : 1};
		});
		context.getInput().releaseKey(options -> options.keyShift);
		OuterCraft.LOGGER.info("Sneaking east off the top of a wall: west side at {} (its east face at {}), bottom at {} (its top at {}), on rock {}", overTop[0], wallX + 1,
				overTop[1], at.getY() + 3, overTop[2] > 0);
		check(overTop[0] > wallX + 1 - 0.02 && overTop[1] < at.getY() + 3 - 0.05 && overTop[2] > 0,
				"sneaking off the edge of a block's top, the player should go round onto its side: " + java.util.Arrays.toString(overTop));
		OuterCraft.LOGGER.info("Sneaking along a wall into a corner and onto the other: {} blocks off the first, {} off the second; on past its end: east side at {} "
				+ "(its end at {}), south side at {} (its face at {}), on rock {}, moving {}", onB[0], onB[1], round[0], endX, round[1], wallZ, round[2] > 0, round[3]);
		check(onB[0] > 1 && onB[1] < 0.02, "sneaking, the player should crawl from one wall onto the other in a corner: " + onB[0] + " off the first, " + onB[1] + " off the second");
		check(round[2] > 0 && round[3] < 0.05 && round[0] < endX + 0.02 && round[1] > wallZ + 0.01,
				"sneaking on past the wall's end, the player should go round onto its end and hold on there: " + java.util.Arrays.toString(round));
		OuterCraft.LOGGER.info("Sneaking weightless by a wall ({}), looking away and set drifting away: {} blocks off it after a second, moving {}; "
				+ "after clambering away a second, {} off it", sees, held[0], held[1], clambered[0]);
		check(held[0] < 0.02 && held[1] < 0.02, "sneaking should press the player to the wall: " + held[0] + " blocks off it, moving " + held[1]);
		check(clambered[0] < 0.02, "sneaking, clambering away should not take the player off the wall: " + clambered[0] + " blocks off it");
		command(server, "effect clear @p");
		command(server, "gamemode creative @p");
	}

	/** The client player's whole view: which way it looks (its forward) and its up, in their map's axes. */
	private static float[][] clientView(net.minecraft.client.Minecraft mc) {
		org.joml.Quaternionf view = dev.outercraft.client.view.PlayerOrientation.tilt(new org.joml.Quaternionf())
				.mul(dev.outercraft.physics.Orientation.cameraRotation(mc.player.getYRot(), mc.player.getXRot(), new org.joml.Quaternionf()));
		org.joml.Vector3f forward = dev.outercraft.physics.Orientation.forwardOf(view, new org.joml.Vector3f()), up = dev.outercraft.physics.Orientation.upOf(view, new org.joml.Vector3f());
		return new float[][] {{forward.x, forward.y, forward.z}, {up.x, up.y, up.z}};
	}

	private static double dot(float[] a, float[] b) {
		return a[0] * b[0] + a[1] * b[1] + a[2] * b[2];
	}

	/**
	 * On a planet, holding jump in the air with a rocket pack lifts as hard as a tier III Thruster: on
	 * Cradle, in survival, a jump goes several blocks high and comes back down (it never climbs away),
	 * burning fuel; a long fall held up the whole way lands without harm; and once hovering, forward
	 * pushes the way the player faces and sneak pushes down.
	 */
	private static void checkPackLift(ClientGameTestContext context, TestServerContext server, TestServerConnection connection) {
		server.runOnServer(OuterCraftClientGameTest::letPlayerHover);
		command(server, "execute as @p run oc tp cradle top");
		settle(context, connection);
		command(server, "effect clear @p");
		// On a stone pad with nothing over it (the middle of the top face may be under a tree).
		double[] spot = context.computeOnClient(mc -> new double[] {mc.player.getX(), mc.player.getZ()});
		int padY = server.computeOnServer(s -> {
			ServerLevel level = s.overworld();
			int x = (int) Math.floor(spot[0]), z = (int) Math.floor(spot[1]), y = 0;

			for (int dx = -2; dx <= 2; dx++) {
				for (int dz = -2; dz <= 2; dz++) {
					y = Math.max(y, level.getHeight(net.minecraft.world.level.levelgen.Heightmap.Types.WORLD_SURFACE, x + dx, z + dz));
				}
			}

			for (int dx = -2; dx <= 2; dx++) {
				for (int dz = -2; dz <= 2; dz++) {
					level.setBlock(new BlockPos(x + dx, y, z + dz), Blocks.STONE.defaultBlockState(), 3);
				}
			}

			return y + 1;
		});
		teleport(server, Math.floor(spot[0]) + 0.5, padY, Math.floor(spot[1]) + 0.5, 0, 0);
		command(server, "item replace entity @p armor.chest with outercraft:rocket_pack[outercraft:fuel=1200]");
		command(server, "gamemode survival @p");
		context.waitTicks(40);
		double start = context.computeOnClient(mc -> mc.player.getY());
		int fuelBefore = packFuel(server);
		double peak = start;
		context.getInput().holdKey(options -> options.keyJump);

		for (int tick = 0; tick < 90; tick++) {
			context.waitTicks(1);
			peak = Math.max(peak, context.computeOnClient(mc -> mc.player.getY()));
		}

		context.getInput().releaseKey(options -> options.keyJump);
		context.waitTicks(60);
		double landed = context.computeOnClient(mc -> mc.player.getY());
		int burned = fuelBefore - packFuel(server);
		OuterCraft.LOGGER.info("Holding jump with a pack on Cradle: up {} blocks, back down to {} from {}; {} ticks of fuel burned", peak - start, landed, start, burned);
		check(peak - start > 6 && peak - start < 13, "holding jump should lift a jump several blocks high, not away: " + (peak - start));
		check(Math.abs(landed - start) < 1.5, "a lifted jump should come back down on Cradle: " + landed + " from " + start);
		check(burned > 30, "lifting should burn fuel: " + burned);

		// A 40-block fall, holding jump all the way down.
		float healthBefore = context.computeOnClient(mc -> mc.player.getHealth());
		double[] at = context.computeOnClient(mc -> new double[] {mc.player.getX(), mc.player.getY(), mc.player.getZ()});
		context.getInput().holdKey(options -> options.keyJump);
		teleport(server, at[0], at[1] + 40, at[2], 0, 0);
		double fastest = 0;

		for (int tick = 0; tick < 400 && (tick < 5 || !context.computeOnClient(mc -> mc.player.onGround())); tick++) {
			context.waitTicks(1);
			fastest = Math.max(fastest, -context.computeOnClient(mc -> mc.player.getDeltaMovement().y));
		}

		context.getInput().releaseKey(options -> options.keyJump);
		context.waitTicks(10);
		float healthAfter = context.computeOnClient(mc -> mc.player.getHealth());
		OuterCraft.LOGGER.info("A 40-block fall holding jump: down at most {} blocks a tick, health {} -> {}", fastest, healthBefore, healthAfter);
		check(fastest < 0.4, "the lift should hold a fall to a slow descent: " + fastest);
		check(healthAfter >= healthBefore, "a fall held up by the pack should land softly: " + healthBefore + " -> " + healthAfter);

		// Hovering, forward pushes along the ground the way the player faces (south here), well past walking speed in the air;
		// then, letting go of jump and holding sneak, the pack pushes down too.
		teleport(server, at[0], at[1] + 40, at[2], 0, 0);
		context.getInput().holdKey(options -> options.keyJump);
		context.waitTicks(5);
		double[] from = context.computeOnClient(mc -> new double[] {mc.player.getX(), mc.player.getZ()});
		context.getInput().holdKey(options -> options.keyUp);
		context.waitTicks(30);
		context.getInput().releaseKey(options -> options.keyUp);
		double[] to = context.computeOnClient(mc -> new double[] {mc.player.getX(), mc.player.getZ()});
		context.getInput().releaseKey(options -> options.keyJump);
		context.getInput().holdKey(options -> options.keyShift);
		context.waitTicks(2);
		double vBefore = context.computeOnClient(mc -> mc.player.getDeltaMovement().y);
		context.waitTicks(6);
		double vAfter = context.computeOnClient(mc -> mc.player.getDeltaMovement().y);
		context.getInput().releaseKey(options -> options.keyShift);
		command(server, "gamemode creative @p");
		double south = to[1] - from[1], sideways = Math.abs(to[0] - from[0]), pull = (vAfter - vBefore) / 6;
		OuterCraft.LOGGER.info("Hovering with forward held for 30 ticks: {} blocks south, {} sideways; sneaking, speed changes {} blocks a tick each tick", south, sideways, pull);
		check(south > 8 && sideways < 2, "forward should push the hovering player the way they face: " + south + " south, " + sideways + " sideways");
		check(pull < -0.11, "sneak should push a hovering player down on top of gravity: " + pull);
		context.waitFor(mc -> mc.player.onGround(), 400);
		command(server, "item replace entity @p armor.chest with air");
		command(server, "gamemode creative @p");
	}

	/** Ticks of fuel left in the rocket pack the player wears, on the server. */
	private static int packFuel(TestServerContext server) {
		return server.computeOnServer(s -> dev.outercraft.item.FuelTank.fuel(dev.outercraft.item.RocketPackItem.worn(s.getPlayerList().getPlayers().get(0))));
	}

	/** An item's position (x, y, z) and speed (vx, vy, vz) on the server, or nothing once it is gone. */
	private static double[] itemState(TestServerContext server, java.util.UUID id) {
		return server.computeOnServer(s -> s.overworld().getEntity(id) instanceof net.minecraft.world.entity.item.ItemEntity item && item.isAlive()
				? new double[] {item.getX(), item.getY(), item.getZ(), item.getDeltaMovement().x, item.getDeltaMovement().y, item.getDeltaMovement().z}
				: new double[0]);
	}

	/**
	 * In totality, Endermen have gathered round, jaws open, all staring at the eclipse. Looking at one
	 * turns every head to the player; hitting one wakes it up; when totality ends the rest teleport
	 * away, leaving Ender Pearls.
	 */
	private static void checkEclipseWatchers(ClientGameTestContext context, TestServerContext server, BodySpec cradle, CubeFace face, double totalTo) {
		OuterCraft.LOGGER.info("Watchers: {} ticks of totality left", totalTo - clientTime(context));
		int gathered = 0;

		for (int tick = 0; tick < 40 && gathered < 8; tick++) {
			gathered = server.computeOnServer(s -> watchers(s).size());
			context.waitTick();
		}

		Frame frame = cradle.frame(face);
		double[] staringAtTheStar = server.computeOnServer(s -> {
			Universe universe = Universe.layout();
			double t = dev.outercraft.universe.UniverseClock.time(s.overworld());
			org.joml.Vector3d star = new org.joml.Vector3d(), eyes = new org.joml.Vector3d();
			universe.relativeState(universe.star(), cradle, t, star, null);
			double worst = 1;

			for (net.minecraft.world.entity.monster.Enderman watcher : watchers(s)) {
				frame.plotToSpace(eyes.set(watcher.getX(), watcher.getEyeY(), watcher.getZ()), t, eyes);
				org.joml.Vector3d toStar = frame.directionFromSpace(new org.joml.Vector3d(star).sub(eyes), t, new org.joml.Vector3d()).normalize();
				net.minecraft.world.phys.Vec3 look = watcher.getLookAngle();
				worst = Math.min(worst, look.x * toStar.x + look.y * toStar.y + look.z * toStar.z);
				check(watcher.isNoAi(), "a Watcher should stand still");
			}

			return new double[] {watchers(s).size(), worst};
		});
		long creepy = context.computeOnClient(mc -> java.util.stream.StreamSupport.stream(mc.level.entitiesForRendering().spliterator(), false)
				.filter(e -> e instanceof net.minecraft.world.entity.monster.Enderman enderman && enderman.isCreepy() && e.distanceTo(mc.player) < 64).count());
		OuterCraft.LOGGER.info("Watchers: {} gathered, {} seen with open jaws, the one looking furthest off the star at {}", staringAtTheStar[0], creepy, staringAtTheStar[1]);
		check(staringAtTheStar[0] >= 8, "at least 8 Watchers should gather in totality: " + staringAtTheStar[0]);
		check(creepy >= staringAtTheStar[0], "every Watcher should have its jaw open: " + creepy);
		check(staringAtTheStar[1] > 0.95, "every Watcher should stare at the eclipse: " + staringAtTheStar[1]);

		// Look down at the ring (at a Watcher's feet, not its eyes), at one the player can see.
		double[] one = server.computeOnServer(s -> {
			ServerPlayer player = s.getPlayerList().getPlayers().get(0);
			net.minecraft.world.entity.monster.Enderman watcher = watchers(s).stream().filter(player::hasLineOfSight).findFirst().orElse(watchers(s).get(0));
			return new double[] {watcher.getX(), watcher.getY(), watcher.getZ(), watcher.getEyeY(), player.hasLineOfSight(watcher) ? 1 : 0};
		});
		check(one[4] > 0, "the player should be able to see at least one Watcher");
		context.runOnClient(mc -> aim(mc, new net.minecraft.world.phys.Vec3(one[0], one[1], one[2]).subtract(mc.player.getEyePosition()).normalize()));
		context.waitTicks(3);
		context.takeScreenshot("phase6c2-watchers");

		// Look one in the eyes: they all turn to look back.
		context.runOnClient(mc -> aim(mc, new net.minecraft.world.phys.Vec3(one[0], one[3], one[2]).subtract(mc.player.getEyePosition()).normalize()));
		double atPlayer = -1;

		for (int tick = 0; tick < 80 && atPlayer < 0.9; tick++) {
			context.waitTick();
			atPlayer = server.computeOnServer(s -> {
				ServerPlayer player = s.getPlayerList().getPlayers().get(0);
				double worst = 1;

				for (net.minecraft.world.entity.monster.Enderman watcher : watchers(s)) {
					net.minecraft.world.phys.Vec3 toPlayer = player.getEyePosition().subtract(watcher.getEyePosition()).normalize();
					worst = Math.min(worst, watcher.getLookAngle().dot(toPlayer));
				}

				return worst;
			});
		}

		OuterCraft.LOGGER.info("Watchers: after being looked at (noticed: {}), the one looking furthest off the player at {}", dev.outercraft.environment.EclipseWatchers.noticed(), atPlayer);
		check(atPlayer > 0.9, "looked at, every Watcher should turn to look at the player: " + atPlayer);
		context.runOnClient(mc -> aim(mc, new net.minecraft.world.phys.Vec3(one[0], one[1] + 1.5, one[2]).subtract(mc.player.getEyePosition()).normalize()));
		context.waitTicks(3);
		context.takeScreenshot("phase6c2-watchers-looking-back");

		// Hit one: it wakes up, an ordinary angry Enderman (one that will not go for a player in creative, as ever).
		String woken = server.computeOnServer(s -> {
			ServerPlayer player = s.getPlayerList().getPlayers().get(0);
			net.minecraft.world.entity.monster.Enderman watcher = watchers(s).get(0);
			watcher.hurtServer(s.overworld(), s.overworld().damageSources().playerAttack(player), 1);
			String state = (watcher.isNoAi() ? "still" : "awake") + (watcher.entityTags().contains(dev.outercraft.environment.EclipseWatchers.TAG) ? " watcher" : "")
					+ (watcher.getLastHurtByMob() == player ? " after the player" : "");
			watcher.discard();
			return state;
		});
		check(woken.equals("awake after the player"), "a Watcher that is hit should fight back: " + woken);

		// When totality ends they all go, leaving pearls.
		double[] ring = server.computeOnServer(s -> {
			ServerPlayer player = s.getPlayerList().getPlayers().get(0);
			return new double[] {player.getX(), player.getY(), player.getZ()};
		});
		command(server, "oc time skip " + (long) Math.ceil(totalTo + 40 - clientTime(context)));
		context.waitTicks(25);
		int[] after = server.computeOnServer(s -> {
			net.minecraft.world.phys.AABB around = new net.minecraft.world.phys.AABB(ring[0] - 48, ring[1] - 64, ring[2] - 48, ring[0] + 48, ring[1] + 32, ring[2] + 48);
			int pearls = s.overworld().getEntitiesOfClass(net.minecraft.world.entity.item.ItemEntity.class, around, item -> item.getItem().is(net.minecraft.world.item.Items.ENDER_PEARL))
					.size();
			return new int[] {watchers(s).size(), pearls, dev.outercraft.environment.EclipseWatchers.rings()};
		});
		OuterCraft.LOGGER.info("Watchers: after totality {} left, {} Ender Pearls on the ground, {} rings", after[0], after[1], after[2]);
		check(after[0] == 0 && after[2] == 0, "every Watcher should be gone when totality ends: " + after[0]);
		check(after[1] >= 1, "the Watchers should leave Ender Pearls behind");
	}

	private static java.util.List<net.minecraft.world.entity.monster.Enderman> watchers(MinecraftServer server) {
		java.util.List<net.minecraft.world.entity.monster.Enderman> found = new java.util.ArrayList<>();

		for (net.minecraft.world.entity.Entity entity : server.overworld().getAllEntities()) {
			if (entity instanceof net.minecraft.world.entity.monster.Enderman enderman && entity.isAlive()
					&& entity.entityTags().contains(dev.outercraft.environment.EclipseWatchers.TAG)) {
				found.add(enderman);
			}
		}

		return found;
	}

	/**
	 * Where the line from the star's middle through {@code by}'s middle crosses the level of a face
	 * that a point at {@code height} (the body's own axes) is at, at time t.
	 */
	private static org.joml.Vector3d shadowAxisAt(Universe universe, BodySpec by, BodySpec onto, double t, CubeFace face, org.joml.Vector3d height) {
		org.joml.Vector3d star = new org.joml.Vector3d(), body = new org.joml.Vector3d(), ground = new org.joml.Vector3d();
		universe.stateOf(universe.star(), t, star, null);
		universe.stateOf(by, t, body, null);
		universe.stateOf(onto, t, ground, null);
		org.joml.Vector3d direction = onto.spin().toBody(new org.joml.Vector3d(body).sub(star).normalize(), t, new org.joml.Vector3d());
		org.joml.Vector3d origin = onto.spin().toBody(new org.joml.Vector3d(body).sub(ground), t, new org.joml.Vector3d());
		org.joml.Vector3d n = new org.joml.Vector3d(face.normalX(), face.normalY(), face.normalZ());
		double along = (height.dot(n) - origin.dot(n)) / direction.dot(n);
		return origin.fma(along, direction);
	}

	/** The average color of a small patch of a screenshot, at a share of its width and height. */
	private static int[] colorAt(java.nio.file.Path screenshot, double fx, double fy) {
		try {
			java.awt.image.BufferedImage image = javax.imageio.ImageIO.read(screenshot.toFile());
			int cx = (int) (image.getWidth() * fx), cy = (int) (image.getHeight() * fy), r = 0, g = 0, b = 0, n = 0;

			for (int dx = -3; dx <= 3; dx++) {
				for (int dy = -3; dy <= 3; dy++) {
					int rgb = image.getRGB(cx + dx, cy + dy);
					r += (rgb >> 16) & 0xFF;
					g += (rgb >> 8) & 0xFF;
					b += rgb & 0xFF;
					n++;
				}
			}

			return new int[] {r / n, g / n, b / n};
		} catch (java.io.IOException e) {
			throw new java.io.UncheckedIOException(e);
		}
	}

	/**
	 * Moves the system forward to the first moment when, from the middle of some face of Cradle, Pebble
	 * is well up in a day (or night) sky with the star and Pebble the given angle apart as seen from
	 * Cradle (0 Pebble beside the star, 180 opposite it, fully lit), then stands there looking at it.
	 */
	private static void lookAtPebbleFromCradle(ClientGameTestContext context, TestServerContext server, TestServerConnection connection, boolean day,
			double minAngle, double maxAngle) {
		BodySpec cradle = Universe.layout().home(), pebble = Universe.layout().body(1);
		double now = clientTime(context);
		double[] found = null;

		// Up to a month and a bit: the angle comes round once a month, and Cradle turns every face toward Pebble each day.
		double month = dev.outercraft.universe.SolarTime.dayLength(Universe.layout(), pebble);

		for (double wait = 0; wait < 1.2 * month && found == null; wait += 100) {
			// Both in Cradle's own, turning axes, as its faces see them.
			org.joml.Vector3d sun = dev.outercraft.universe.SolarTime.sunInBody(Universe.layout(), cradle, now + wait, new org.joml.Vector3d());
			org.joml.Vector3d moon = new org.joml.Vector3d();
			Universe.layout().relativeState(pebble, cradle, now + wait, moon, null);
			cradle.spin().toBody(moon, now + wait, moon);
			double angle = Math.toDegrees(sun.angle(moon));

			if (angle < minAngle || angle > maxAngle) {
				continue;
			}

			for (CubeFace face : CubeFace.values()) {
				org.joml.Vector3d n = new org.joml.Vector3d(face.normalX(), face.normalY(), face.normalZ());
				double sunUp = sun.dot(n);
				double moonUp = new org.joml.Vector3d(moon).fma(-cradle.halfWidth(), n).normalize().dot(n);

				if ((day ? sunUp > 0.3 : sunUp < -0.3) && moonUp > 0.25) {
					found = new double[] {wait, face.ordinal(), angle};
					break;
				}
			}
		}

		check(found != null, "no moment found to see Pebble " + minAngle + "-" + maxAngle + " degrees from the star in a " + (day ? "day" : "night") + " sky");
		CubeFace face = CubeFace.values()[(int) found[1]];
		OuterCraft.LOGGER.info("Looking at Pebble from Cradle's {} face in a {} sky, {} degrees from the star, after skipping {} ticks", face.friendlyName(), day ? "day" : "night",
				Math.round(found[2]), found[0]);

		if (found[0] >= 1) {
			command(server, "oc time skip " + (long) found[0]);
		}

		command(server, "execute as @p run oc tp cradle " + face.friendlyName());
		// Above the treetops, so that the sky is clear.
		server.runOnServer(OuterCraftClientGameTest::letPlayerHover);
		command(server, "execute as @p at @s run tp @s ~ ~30 ~");
		settle(context, connection);
		context.runOnClient(mc -> aimAtPebble(mc, cradle, pebble));
		context.waitTicks(10);
	}

	/** Crossing into another body's region shows whose gravity the player is now in, above the hotbar. */
	private static void checkGravityNotice(ClientGameTestContext context, String expected) {
		String shown = context.computeOnClient(mc -> dev.outercraft.client.handoff.ClientHandoff.lastGravityNotice);
		OuterCraft.LOGGER.info("Gravity notice: {}", shown);
		check(expected.equals(shown), "the notice should say \"" + expected + "\", said \"" + shown + "\"");
		context.takeScreenshot("phase6c-" + expected.toLowerCase(java.util.Locale.ROOT).replaceAll("[^a-z]+", "-"));
	}

	/**
	 * A screenshot through a narrow view with the HUD hidden: far-off moons are about a degree across,
	 * small enough for the crosshair to cover them in an ordinary view.
	 */
	private static java.nio.file.Path closeUpScreenshot(ClientGameTestContext context, String name) {
		int fov = context.computeOnClient(mc -> mc.options.fov().get());
		context.runOnClient(mc -> {
			mc.options.fov().set(30);

			if (!mc.gui.hud.isHidden()) {
				mc.gui.hud.toggle();
			}
		});
		context.waitTicks(5);
		java.nio.file.Path shot = context.takeScreenshot(name);
		context.runOnClient(mc -> {
			mc.options.fov().set(fov);

			if (mc.gui.hud.isHidden()) {
				mc.gui.hud.toggle();
			}
		});
		context.waitTicks(2);
		return shot;
	}

	/** Points the client player's view at Pebble, wherever it is in the sky of the face they stand on. */
	private static void aimAtPebble(net.minecraft.client.Minecraft mc, BodySpec cradle, BodySpec pebble) {
		Frame frame = Universe.layout().frameAt(mc.player.getX(), mc.player.getY(), mc.player.getZ());
		double t = dev.outercraft.universe.UniverseClock.time(mc.level);
		org.joml.Vector3d m = new org.joml.Vector3d();
		Universe.layout().relativeState(pebble, cradle, t, m, null);
		org.joml.Vector3d target = frame.spaceToPlot(m, t, m);
		aim(mc, new net.minecraft.world.phys.Vec3(target.x - mc.player.getX(), target.y - mc.player.getEyeY(), target.z - mc.player.getZ()).normalize());
	}

	/**
	 * Phase 6a.1: the F3 screen says where you are on a face or in space; looking up a shaft from
	 * underground shows the sky, not the planet's own simplified model; and gravity is the game's own
	 * at the build limit, so a jump from the top of a tower comes straight back down.
	 */
	private static void checkQuickFixes(ClientGameTestContext context, TestServerContext server, TestServerConnection connection) {
		BodySpec cradle = Universe.layout().home();
		FaceTransform top = cradle.faceTransform(CubeFace.POS_Y);
		server.runOnServer(OuterCraftClientGameTest::letPlayerHover);
		command(server, "execute as @p run oc tp cradle top 20 -30");
		command(server, "execute as @p at @s run oc time until noon");
		settle(context, connection);

		String onFace = context.computeOnClient(mc -> String.join(" | ", dev.outercraft.client.debug.PositionReadout.lines()));
		OuterCraft.LOGGER.info("F3 on a face: {}", onFace);
		check(onFace.contains("Cradle, top face: X 20.5") && onFace.contains("Z -29.5") && onFace.contains("Local time"), "F3 should give face coordinates: " + onFace);
		context.runOnClient(mc -> mc.debugEntries.toggleDebugOverlay());
		context.waitTicks(5);
		context.takeScreenshot("phase6a1-f3-on-a-face");
		context.runOnClient(mc -> mc.debugEntries.toggleDebugOverlay());

		// A one-block shaft down from the surface, cleared of anything growing over it; look straight up it.
		int shaftX = 20;

		// On dry land, not in a lake.
		while (shaftX < 100 && PlanetTerrain.of(cradle).groundOffset(CubeFace.POS_Y, shaftX, -30) < 2) {
			shaftX += 3;
		}

		int x = top.originX() + shaftX, z = top.originZ() - 30;
		int groundTop = PlotLayout.SURFACE_Y + PlanetTerrain.of(cradle).groundOffset(CubeFace.POS_Y, shaftX, -30) - 1;
		command(server, "fill " + x + " " + (groundTop - 8) + " " + z + " " + x + " " + (groundTop + 30) + " " + z + " minecraft:air");
		teleport(server, x + 0.5, groundTop - 8, z + 0.5, 0, -90);
		// The shaft's opening is small and the chat sits over it; its text must not land on the pixels sampled.
		context.runOnClient(mc -> mc.gui.hud.getChat().clearMessages(false));
		context.waitTicks(10);
		connection.waitForChunksRender();
		context.waitTicks(10);
		java.nio.file.Path shaft = context.takeScreenshot("phase6a1-sky-up-a-shaft");
		int[] sky = skyColorAtTheCenter(shaft);
		OuterCraft.LOGGER.info("Looking up the shaft: color {} {} {}", sky[0], sky[1], sky[2]);
		// It is noon, the star straight overhead: with a shader pack its glare fills the middle of the screen, white.
		boolean glare = sky[0] > 240 && sky[1] > 240 && sky[2] > 240;
		check(glare || sky[2] > sky[0] && sky[2] > sky[1], "up the shaft the sky should be blue (or the star's glare), not the planet's colors: " + java.util.Arrays.toString(sky));

		// A pillar right at the build limit above the middle of the top face; a block higher up is refused.
		int pillarLy = (int) Math.floor(cradle.buildRadius()) - 2;
		int pillarY = top.originY() + pillarLy;
		command(server, "setblock " + top.originX() + " " + pillarY + " " + top.originZ() + " minecraft:stone");
		boolean refused = server.computeOnServer(s -> !s.overworld().setBlock(new BlockPos(top.originX(), pillarY + 4, top.originZ()), Blocks.STONE.defaultBlockState(), 3));
		check(refused, "a block above the build limit should be refused");
		command(server, "gamemode survival @p");
		teleport(server, top.originX() + 0.5, pillarY + 1, top.originZ() + 0.5, 0, 0);
		context.waitFor(mc -> mc.player.onGround(), 100);
		double startTime = clientTime(context);
		context.getInput().holdKeyFor(options -> options.keyJump, 2);
		context.waitFor(mc -> !mc.player.onGround(), 20);
		context.waitFor(mc -> mc.player.onGround(), 200);
		double airborne = clientTime(context) - startTime;
		double landedY = context.computeOnClient(mc -> mc.player.getY());
		OuterCraft.LOGGER.info("Jumped at the build limit (y {}): back on the pillar after {} ticks, at y {}", pillarY + 1, airborne, landedY);
		check(airborne < 60 && Math.abs(landedY - (pillarY + 1)) < 0.01, "a jump at the build limit should land back on the pillar within 3 s, took " + airborne + " ticks, landed at " + landedY);
		command(server, "gamemode creative @p");
		command(server, "setblock " + top.originX() + " " + pillarY + " " + top.originZ() + " minecraft:air");

		// In space, coordinates are relative to the star.
		// (Nothing to wait for out there: space has no chunks to draw.)
		server.runOnServer(OuterCraftClientGameTest::letPlayerHover);
		command(server, "execute as @p run oc tp cradle space");
		context.waitFor(mc -> isIn(mc.player.getX(), mc.player.getY(), mc.player.getZ(), cradle.spaceFrame()), 100);
		context.waitTicks(20);
		String inSpace = context.computeOnClient(mc -> String.join(" | ", dev.outercraft.client.debug.PositionReadout.lines()));
		OuterCraft.LOGGER.info("F3 in space: {}", inSpace);
		check(inSpace.contains("from Lantern (the star is 0, 0, 0)") && inSpace.contains("Near Cradle"), "F3 in space should give star-relative coordinates: " + inSpace);
		context.runOnClient(mc -> mc.debugEntries.toggleDebugOverlay());
		context.waitTicks(5);
		context.takeScreenshot("phase6a1-f3-in-space");
		context.runOnClient(mc -> mc.debugEntries.toggleDebugOverlay());
		server.runOnServer(OuterCraftClientGameTest::letPlayerHover);
		command(server, "execute as @p run oc tp cradle top");
		settle(context, connection);
	}

	/**
	 * Phase 6b: the thruster (a recipe per tier, refueled with gunpowder, firing the way you look while
	 * use is held; tier III leaps but cannot leave the ground, and climbs into space from the build limit); air that runs
	 * out in space and on moons as it does underwater; moons with their own
	 * weaker gravity and a black sky; the star's heat against Fire Resistance and Fire Protection.
	 */
	private static void checkSurvivingSpace(ClientGameTestContext context, TestServerContext server, TestServerConnection connection) {
		BodySpec cradle = Universe.layout().home(), pebble = Universe.layout().body(1);

		// Crafting: each tier is a rocket of that flight duration in its own casing, and comes with a full
		// tank; the wrong rocket for a casing makes nothing; gunpowder refuels.
		int[] crafted = server.computeOnServer(s -> {
			ServerLevel level = s.overworld();
			net.minecraft.world.item.ItemStack button = new net.minecraft.world.item.ItemStack(net.minecraft.world.item.Items.STONE_BUTTON);
			net.minecraft.world.item.ItemStack tier1 = craft(s, level, "CBC" + "CRC" + "CRC",
					java.util.Map.of('C', new net.minecraft.world.item.ItemStack(net.minecraft.world.item.Items.COPPER_INGOT), 'B', button, 'R', rocket(3)));
			net.minecraft.world.item.ItemStack tier2 = craft(s, level, "ITI" + "IRI" + "IRI",
					java.util.Map.of('I', new net.minecraft.world.item.ItemStack(net.minecraft.world.item.Items.IRON_INGOT), 'T', tier1, 'R', rocket(3)));
			net.minecraft.world.item.ItemStack tier3 = craft(s, level, "ITI" + "IZI" + "IZI",
					java.util.Map.of('I', new net.minecraft.world.item.ItemStack(net.minecraft.world.item.Items.IRON_BLOCK), 'T', tier2, 'Z',
							new net.minecraft.world.item.ItemStack(net.minecraft.world.item.Items.BLAZE_ROD)));
			net.minecraft.world.item.ItemStack tier4 = craft(s, level, "NTN" + "NXN" + "NXN",
					java.util.Map.of('N', new net.minecraft.world.item.ItemStack(net.minecraft.world.item.Items.NETHERITE_INGOT), 'T', tier3, 'X',
							new net.minecraft.world.item.ItemStack(net.minecraft.world.item.Items.TNT)));
			// A shorter rocket, or a thruster of the wrong tier on top, makes nothing.
			net.minecraft.world.item.ItemStack wrongRocket = craft(s, level, "CBC" + "CRC" + "CRC",
					java.util.Map.of('C', new net.minecraft.world.item.ItemStack(net.minecraft.world.item.Items.COPPER_INGOT), 'B', button, 'R', rocket(1)));
			net.minecraft.world.item.ItemStack wrongThruster = craft(s, level, "ITI" + "IZI" + "IZI",
					java.util.Map.of('I', new net.minecraft.world.item.ItemStack(net.minecraft.world.item.Items.IRON_BLOCK), 'T', tier1, 'Z',
							new net.minecraft.world.item.ItemStack(net.minecraft.world.item.Items.BLAZE_ROD)));
			net.minecraft.world.item.ItemStack used = tier3.copy();
			used.set(dev.outercraft.item.OuterCraftItems.FUEL, 10);
			var refuel = net.minecraft.world.item.crafting.CraftingInput.of(2, 2, java.util.List.of(used, new net.minecraft.world.item.ItemStack(net.minecraft.world.item.Items.GUNPOWDER),
					new net.minecraft.world.item.ItemStack(net.minecraft.world.item.Items.GUNPOWDER), new net.minecraft.world.item.ItemStack(net.minecraft.world.item.Items.GUNPOWDER)));
			net.minecraft.world.item.ItemStack refueled = s.getRecipeManager().getRecipeFor(net.minecraft.world.item.crafting.RecipeType.CRAFTING, refuel, level)
					.map(recipe -> recipe.value().assemble(refuel)).orElse(net.minecraft.world.item.ItemStack.EMPTY);
			java.util.function.ToIntFunction<net.minecraft.world.item.ItemStack> tier = stack -> stack.is(dev.outercraft.item.OuterCraftItems.THRUSTER)
					&& dev.outercraft.item.ThrusterItem.fuel(stack) == dev.outercraft.item.ThrusterItem.capacity(dev.outercraft.item.ThrusterItem.tier(stack)) ? dev.outercraft.item.ThrusterItem.tier(stack) : 0;
			// Eight gunpowder at once into an empty tier I; and into one nearly full, only up to full.
			net.minecraft.world.item.ItemStack empty = tier1.copy(), nearlyFull = tier1.copy();
			empty.set(dev.outercraft.item.OuterCraftItems.FUEL, 0);
			nearlyFull.set(dev.outercraft.item.OuterCraftItems.FUEL, dev.outercraft.item.ThrusterItem.capacity(1) - 50);
			java.util.function.Function<net.minecraft.world.item.ItemStack, net.minecraft.world.item.ItemStack> eight = thruster -> {
				java.util.List<net.minecraft.world.item.ItemStack> grid = new java.util.ArrayList<>();
				grid.add(thruster);

				for (int i = 0; i < 8; i++) {
					grid.add(new net.minecraft.world.item.ItemStack(net.minecraft.world.item.Items.GUNPOWDER));
				}

				var input = net.minecraft.world.item.crafting.CraftingInput.of(3, 3, grid);
				return s.getRecipeManager().getRecipeFor(net.minecraft.world.item.crafting.RecipeType.CRAFTING, input, level).map(recipe -> recipe.value().assemble(input))
						.orElse(net.minecraft.world.item.ItemStack.EMPTY);
			};
			return new int[] {tier.applyAsInt(tier1), tier.applyAsInt(tier2), tier.applyAsInt(tier3), tier.applyAsInt(tier4),
					wrongRocket.isEmpty() && wrongThruster.isEmpty() ? 1 : 0, dev.outercraft.item.ThrusterItem.fuel(refueled),
					dev.outercraft.item.ThrusterItem.fuel(eight.apply(empty)), dev.outercraft.item.ThrusterItem.fuel(eight.apply(nearlyFull))};
		});
		OuterCraft.LOGGER.info("Crafted full thrusters of tiers {}, {}, {}, {}; the wrong rocket or thruster made nothing: {}; 10 fuel plus 3 gunpowder gives {}; "
				+ "an empty tier I with 8 gunpowder {}, a nearly full one {}", crafted[0], crafted[1], crafted[2], crafted[3], crafted[4] == 1, crafted[5], crafted[6], crafted[7]);
		check(crafted[0] == 1 && crafted[1] == 2 && crafted[2] == 3 && crafted[3] == 4 && crafted[4] == 1
				&& crafted[5] == 10 + 3 * dev.outercraft.item.FuelTank.PER_GUNPOWDER, "thruster crafting is wrong: " + java.util.Arrays.toString(crafted));
		check(crafted[6] == 8 * dev.outercraft.item.FuelTank.PER_GUNPOWDER && crafted[6] == 800 && crafted[7] == dev.outercraft.item.ThrusterItem.capacity(1),
				"8 gunpowder should add 40 seconds, never past full: " + java.util.Arrays.toString(crafted));

		// In space, half a second of holding use adds ten ticks' worth of thrust and burns ten ticks of fuel.
		command(server, "gamemode survival @p");
		command(server, "effect give @p minecraft:water_breathing 600 0 true");
		command(server, "item replace entity @p weapon.mainhand with outercraft:thruster[outercraft:thrust=3,outercraft:fuel=600]");
		FaceTransform cradleSpace = cradle.spaceTransform();
		launch(server, cradleSpace.originX() + 0.5, cradleSpace.originY() + cradle.ceilingRadius() + 200, cradleSpace.originZ() + 0.5, 0, 0, 0);
		context.waitFor(mc -> isIn(mc.player.getX(), mc.player.getY(), mc.player.getZ(), cradle.spaceFrame()), 100);
		context.waitTicks(10);
		double before = context.computeOnClient(mc -> mc.player.getDeltaMovement().length());
		holdThruster(context, 10);
		double after = context.computeOnClient(mc -> mc.player.getDeltaMovement().length());
		int fuelLeft = server.computeOnServer(s -> dev.outercraft.item.ThrusterItem.fuel(s.getPlayerList().getPlayers().get(0).getMainHandItem()));
		double expected = 10 * dev.outercraft.item.ThrusterItem.thrust(3);
		OuterCraft.LOGGER.info("Half a second of tier-3 thrust in space: speed {} -> {} (about {} expected), fuel left {}", before, after, expected, fuelLeft);
		check(Math.abs(after - before - expected) < 0.35, "half a second of tier-3 thrust should add about " + expected + ", added " + (after - before));
		int burned = 600 - fuelLeft;
		check(burned >= 8 && burned <= 14, "half a second of thrust should burn about 10 ticks of fuel, burned " + burned);
		context.takeScreenshot("phase6b-thruster-in-space");

		// On the ground, tier III gives a big leap and a slow way down, but cannot lift you away:
		// it pushes a little less than the home planet's gravity pulls.
		FaceTransform top = cradle.faceTransform(CubeFace.POS_Y);
		command(server, "execute as @p run oc tp cradle top");
		settle(context, connection);
		command(server, "item replace entity @p weapon.mainhand with outercraft:thruster[outercraft:thrust=3,outercraft:fuel=600]");
		double[] here = context.computeOnClient(mc -> new double[] {mc.player.getX(), mc.player.getY(), mc.player.getZ()});
		// Open sky overhead (a tree there would stop the leap).
		int hx = (int) Math.floor(here[0]), hy = (int) Math.floor(here[1]), hz = (int) Math.floor(here[2]);
		command(server, "fill " + (hx - 2) + " " + hy + " " + (hz - 2) + " " + (hx + 2) + " " + (hy + 30) + " " + (hz + 2) + " minecraft:air");
		context.waitTicks(3);

		// Here chips off a block still hop and fall, as hard as the planet pulls.
		double fall = particleDrift(context, 10);
		OuterCraft.LOGGER.info("Block particles over Cradle rose {} blocks on average in 10 ticks", fall);
		check(fall < -0.4, "particles should fall on Cradle, but rose " + fall);
		launch(server, here[0], here[1], here[2], 0, 0, 0);
		context.waitFor(mc -> mc.player.onGround(), 100);
		double groundY = context.computeOnClient(mc -> mc.player.getY());
		command(server, "execute as @p at @s run tp @s ~ ~ ~ 0 -90");
		context.waitTicks(10);
		context.runOnClient(mc -> mc.player.setXRot(-90));
		context.getInput().holdKeyFor(options -> options.keyJump, 2);
		context.runOnClient(mc -> {
			mc.options.keyUse.setDown(true);
			mc.gameMode.useItem(mc.player, net.minecraft.world.InteractionHand.MAIN_HAND);
		});
		double highest = groundY;

		for (int waited = 0; waited < 300; waited += 5) {
			context.waitTicks(5);
			double[] state = context.computeOnClient(mc -> new double[] {mc.player.getY(), mc.player.onGround() ? 1 : 0});
			highest = Math.max(highest, state[0]);

			if (waited > 20 && state[1] == 1) {
				break;
			}
		}

		context.runOnClient(mc -> mc.options.keyUse.setDown(false));
		boolean backDown = context.computeOnClient(mc -> mc.player.onGround() && isIn(mc.player.getX(), mc.player.getY(), mc.player.getZ(), cradle.frame(CubeFace.POS_Y)));
		OuterCraft.LOGGER.info("Tier III from the ground: rose {} blocks, then came back down: {}", Math.round((highest - groundY) * 10) / 10.0, backDown);
		check(backDown && highest - groundY > 6 && highest - groundY < 20, "tier III on the ground should leap and come back down, rose " + (highest - groundY));

		// From the build limit, where gravity has started fading, it climbs out into space.
		int pillarY = top.originY() + (int) Math.floor(cradle.buildRadius()) - 2;
		command(server, "setblock " + top.originX() + " " + pillarY + " " + top.originZ() + " minecraft:stone");
		check(server.computeOnServer(s -> s.overworld().getBlockState(new BlockPos(top.originX(), pillarY, top.originZ())).is(Blocks.STONE)), "the pillar was not placed");
		command(server, "item replace entity @p weapon.mainhand with outercraft:thruster[outercraft:thrust=3,outercraft:fuel=600]");
		launch(server, top.originX() + 0.5, pillarY + 1, top.originZ() + 0.5, 0, 0, 0);
		context.waitFor(mc -> mc.player.onGround() && isIn(mc.player.getX(), mc.player.getY(), mc.player.getZ(), cradle.frame(CubeFace.POS_Y)), 100);
		// Face straight up (set by the server, which has the last word on where the player looks).
		command(server, "execute as @p at @s run tp @s ~ ~ ~ 0 -90");
		context.waitTicks(10);
		OuterCraft.LOGGER.info("Standing on the pillar at the build limit, y {}", pillarY + 1);
		double climbStart = clientTime(context);
		// Standing, the ground holds you with full gravity; jump, then fire straight up.
		context.runOnClient(mc -> mc.player.setXRot(-90));
		context.getInput().holdKeyFor(options -> options.keyJump, 2);
		context.runOnClient(mc -> {
			mc.options.keyUse.setDown(true);
			mc.gameMode.useItem(mc.player, net.minecraft.world.InteractionHand.MAIN_HAND);
		});
		boolean inSpace = false;

		for (int waited = 0; waited < 500 && !inSpace; waited += 20) {
			context.waitTicks(20);
			double[] state = context.computeOnClient(mc -> new double[] {mc.player.getY(), mc.player.getDeltaMovement().y, mc.player.isUsingItem() ? 1 : 0,
					isIn(mc.player.getX(), mc.player.getY(), mc.player.getZ(), cradle.spaceFrame()) ? 1 : 0});
			OuterCraft.LOGGER.info("  climbing: y {}, rising {} a tick, thruster firing {}", Math.round(state[0] * 10) / 10.0, Math.round(state[1] * 1000) / 1000.0, state[2] == 1);
			inSpace = state[3] == 1;
		}

		context.runOnClient(mc -> mc.options.keyUse.setDown(false));
		OuterCraft.LOGGER.info("A tier-3 thruster climbed from the build limit (y {}) into space in {} ticks", pillarY + 1, clientTime(context) - climbStart);
		check(inSpace, "a tier-3 thruster should climb from the build limit into space");
		// Out in space, that chunk is no longer loaded, so the command would do nothing; setting it directly loads it.
		server.runOnServer(s -> s.overworld().setBlock(new BlockPos(top.originX(), pillarY, top.originZ()), Blocks.AIR.defaultBlockState(), 3));

		// On the moon: no air (it runs out unless something stops it), weaker gravity, a black sky by day.
		command(server, "effect clear @p minecraft:water_breathing");
		command(server, "execute as @p run oc tp pebble top");
		command(server, "execute as @p at @s run oc time until noon");
		settle(context, connection);
		int airBefore = server.computeOnServer(s -> s.getPlayerList().getPlayers().get(0).getAirSupply());
		context.waitTicks(40);
		int airAfter = server.computeOnServer(s -> s.getPlayerList().getPlayers().get(0).getAirSupply());
		command(server, "effect give @p minecraft:water_breathing 60 0 true");
		context.waitTicks(40);
		int airHeld = server.computeOnServer(s -> s.getPlayerList().getPlayers().get(0).getAirSupply());
		double[] moon = context.computeOnClient(mc -> new double[] {mc.player.getGravity(), dev.outercraft.client.render.DistantBodies.spaceness(mc.level, mc.gameRenderer.mainCamera())});
		OuterCraft.LOGGER.info("On Pebble: air {} -> {} in 2 s, then {} with Water Breathing; gravity {}, sky like space {}", airBefore, airAfter, airHeld, moon[0], moon[1]);
		check(airBefore - airAfter >= 30, "air should run out on the moon, went " + airBefore + " -> " + airAfter);
		check(airHeld >= airAfter, "Water Breathing should stop the air running out");
		check(Math.abs(moon[0] - 0.08 * dev.outercraft.physics.BodyGravity.factor(pebble)) < 1e-6 && moon[0] <= 0.04 + 1e-9, "the moon's gravity should be half Cradle's or less: " + moon[0]);
		check(moon[1] == 1, "the moon's sky should be as black as space");
		context.runOnClient(mc -> {
			mc.player.setYRot(0);
			mc.player.setXRot(-20);
		});
		context.waitTicks(5);
		context.takeScreenshot("phase6b-black-sky-on-pebble-at-noon");

		// 6c.2.1: out of air on the moon, the suit leaks (that is the hurt sound) and no drowning bubbles come out.
		command(server, "effect clear @p minecraft:water_breathing");
		java.util.List<String> heard = java.util.Collections.synchronizedList(new java.util.ArrayList<>());
		net.minecraft.client.sounds.SoundEventListener listening = (sound, events, range) -> heard.add(sound.getIdentifier().toString());
		context.runOnClient(mc -> mc.getSoundManager().addListener(listening));
		context.waitTicks(5);
		int particlesBefore = context.computeOnClient(OuterCraftClientGameTest::particleCount);
		float healthBefore = server.computeOnServer(s -> s.getPlayerList().getPlayers().get(0).getHealth());
		server.runOnServer(s -> s.getPlayerList().getPlayers().get(0).setAirSupply(-15));
		context.waitTicks(15);
		int particlesAfter = context.computeOnClient(OuterCraftClientGameTest::particleCount);
		float healthAfter = server.computeOnServer(s -> s.getPlayerList().getPlayers().get(0).getHealth());
		context.runOnClient(mc -> mc.getSoundManager().removeListener(listening));
		command(server, "effect give @p minecraft:water_breathing 60 0 true");
		java.util.List<String> sounds;

		synchronized (heard) {
			sounds = java.util.List.copyOf(heard);
		}

		OuterCraft.LOGGER.info("Out of air on Pebble: health {} -> {}, particles {} -> {}, sounds {}", healthBefore, healthAfter, particlesBefore, particlesAfter, sounds);
		check(healthAfter < healthBefore, "running out of air on the moon should hurt");
		check(sounds.contains("outercraft:entity.player.suit_leak") && !sounds.contains("minecraft:entity.player.hurt_drown"),
				"out of air in a vacuum the hurt sound should be the suit leaking, not drowning: " + sounds);
		check(particlesAfter - particlesBefore < 4, "no drowning bubbles where there is no water: " + particlesBefore + " -> " + particlesAfter + " particles");

		// In a vacuum only what shakes you is heard: standing on the moon, a sound a block away and one
		// eight blocks off (felt through the ground) play, lower; one thirty blocks off does not.
		String[] onPebble = hearingAt(context);
		OuterCraft.LOGGER.info("Sounds on Pebble, 1, 8 and 30 blocks away, playing: {}; lowered and muffled: {}", onPebble[0], onPebble[1]);
		check(onPebble[0].equals("-") || onPebble[0].equals("true true false"), "on the moon a sound 1 and 8 blocks away should play and one 30 away not: " + onPebble[0]);
		check(onPebble[1].equals("true"), "sounds heard in a vacuum should be lowered and muffled");

		// Back home the air comes back, and gravity is normal.
		command(server, "effect clear @p minecraft:water_breathing");
		command(server, "execute as @p run oc tp cradle top");
		settle(context, connection);
		// (Refilling an empty air bar takes the game about 75 ticks.)
		for (int waited = 0; waited < 120 && server.computeOnServer(s -> s.getPlayerList().getPlayers().get(0).getAirSupply()) < 300; waited += 5) {
			context.waitTicks(5);
		}

		int airHome = server.computeOnServer(s -> s.getPlayerList().getPlayers().get(0).getAirSupply());
		double homeGravity = context.computeOnClient(mc -> mc.player.getGravity());
		OuterCraft.LOGGER.info("Back on Cradle: air {}, gravity {}", airHome, homeGravity);
		check(airHome == 300, "air should be full on a planet, is " + airHome);
		check(Math.abs(homeGravity - 0.08) < 1e-6, "Cradle's gravity should be the game's own: " + homeGravity);
		String[] onCradle = hearingAt(context);
		OuterCraft.LOGGER.info("Sounds on Cradle, 1, 8 and 30 blocks away, playing: {}; lowered and muffled: {}", onCradle[0], onCradle[1]);
		check(onCradle[0].equals("-") || onCradle[0].equals("true true true"), "in air every sound should play: " + onCradle[0]);
		check(onCradle[1].equals("false"), "in air sounds should be as they are");

		// The system list: a block per body, each with its gravity.
		checkSystemList(server);
		context.runOnClient(mc -> mc.gui.hud.getChat().clearMessages(false));
		context.runOnClient(mc -> mc.player.connection.sendCommand("oc system"));
		context.waitTicks(5);
		context.takeScreenshot("phase6c21-system-list");
		context.runOnClient(mc -> mc.gui.hud.getChat().clearMessages(false));

		// The star's heat: what you can bear rises with Fire Resistance and Fire Protection.
		double bare = server.computeOnServer(s -> dev.outercraft.environment.StarHeat.tolerance(s.getPlayerList().getPlayers().get(0)));
		command(server, "effect give @p minecraft:fire_resistance 60 0 true");
		for (String slot : new String[] {"head", "chest", "legs", "feet"}) {
			String item = switch (slot) {
				case "head" -> "diamond_helmet";
				case "chest" -> "diamond_chestplate";
				case "legs" -> "diamond_leggings";
				default -> "diamond_boots";
			};
			command(server, "item replace entity @p armor." + slot + " with minecraft:" + item + "[minecraft:enchantments={\"minecraft:fire_protection\":4}]");
		}
		double protectedFully = server.computeOnServer(s -> dev.outercraft.environment.StarHeat.tolerance(s.getPlayerList().getPlayers().get(0)));
		BodySpec lantern = Universe.layout().star();
		OuterCraft.LOGGER.info("Heat that can be borne: bare {}, with Fire Resistance and Fire Protection IV everywhere {}; the surface is heat {}", bare, protectedFully,
				dev.outercraft.environment.StarHeat.heat(lantern, lantern.halfWidth()));
		check(Math.abs(bare - 0.2) < 1e-9 && Math.abs(protectedFully - 1.3) < 1e-9, "heat tolerance is wrong: " + bare + ", " + protectedFully);
		command(server, "clear @p");
		command(server, "effect clear @p");
		command(server, "gamemode creative @p");
		server.runOnServer(OuterCraftClientGameTest::letPlayerHover);
	}

	/** A firework rocket of a flight duration, with no stars. */
	private static net.minecraft.world.item.ItemStack rocket(int flight) {
		net.minecraft.world.item.ItemStack stack = new net.minecraft.world.item.ItemStack(net.minecraft.world.item.Items.FIREWORK_ROCKET);
		stack.set(net.minecraft.core.component.DataComponents.FIREWORKS, new net.minecraft.world.item.component.Fireworks(flight, java.util.List.of()));
		return stack;
	}

	/**
	 * What a crafting table makes from a 3x3 pattern (nine characters, row by row), each character
	 * standing for the item {@code keys} gives it (a copy of it) and anything else for an empty slot.
	 * Empty if nothing matches.
	 */
	private static net.minecraft.world.item.ItemStack craft(MinecraftServer server, ServerLevel level, String pattern,
			java.util.Map<Character, net.minecraft.world.item.ItemStack> keys) {
		java.util.List<net.minecraft.world.item.ItemStack> grid = new java.util.ArrayList<>();

		for (char key : pattern.toCharArray()) {
			net.minecraft.world.item.ItemStack stack = keys.get(key);
			grid.add(stack == null ? net.minecraft.world.item.ItemStack.EMPTY : stack.copyWithCount(1));
		}

		var input = net.minecraft.world.item.crafting.CraftingInput.of(3, 3, grid);
		return server.getRecipeManager().getRecipeFor(net.minecraft.world.item.crafting.RecipeType.CRAFTING, input, level)
				.map(recipe -> recipe.value().assemble(input)).orElse(net.minecraft.world.item.ItemStack.EMPTY);
	}

	/** Holds the use button with the thruster in hand for a number of ticks, as a player would. */
	private static void holdThruster(ClientGameTestContext context, int ticks) {
		context.runOnClient(mc -> {
			mc.options.keyUse.setDown(true);
			mc.gameMode.useItem(mc.player, net.minecraft.world.InteractionHand.MAIN_HAND);
		});
		context.waitTicks(ticks);
		context.runOnClient(mc -> mc.options.keyUse.setDown(false));
		context.waitTicks(2);
	}

	/** The average color of a small patch just off the middle of a screenshot (clear of the crosshair). */

	private static int[] skyColorAtTheCenter(java.nio.file.Path screenshot) {
		try {
			java.awt.image.BufferedImage image = javax.imageio.ImageIO.read(screenshot.toFile());
			int cx = image.getWidth() / 2, cy = image.getHeight() / 2, r = 0, g = 0, b = 0, n = 0;

			for (int dx = 6; dx <= 10; dx++) {
				for (int dy = 6; dy <= 10; dy++) {
					int rgb = image.getRGB(cx + dx, cy + dy);
					r += (rgb >> 16) & 0xFF;
					g += (rgb >> 8) & 0xFF;
					b += rgb & 0xFF;
					n++;
				}
			}

			return new int[] {r / n, g / n, b / n};
		} catch (java.io.IOException e) {
			throw new java.io.UncheckedIOException(e);
		}
	}

	/**
	 * Phase 6a: planets have biomes laid out over the whole body, caves, ores and other stone, and the
	 * game's own trees, plants and animals; moons are bare rock. Checks the real generated blocks and
	 * biomes against the planet math, and takes pictures of several biomes, a cave, and each planet.
	 */
	private static void checkLivingPlanets(ClientGameTestContext context, TestServerContext server, TestServerConnection connection) {
		Universe universe = Universe.layout();
		BodySpec cradle = universe.home(), pebble = universe.body(1);
		FaceTransform top = cradle.faceTransform(CubeFace.POS_Y);
		server.runOnServer(OuterCraftClientGameTest::letPlayerHover);
		command(server, "execute as @p run oc tp cradle top");
		command(server, "execute as @p at @s run oc time until noon");
		settle(context, connection);

		// What the chunks around the middle of the top face are made of.
		String census = server.computeOnServer(s -> {
			ServerLevel level = s.overworld();
			java.util.Map<String, Integer> counts = new java.util.TreeMap<>();
			int x0 = top.originX() - 40, z0 = top.originZ() - 40;

			for (int x = x0; x < x0 + 80; x++) {
				for (int z = z0; z < z0 + 80; z++) {
					for (int y = top.originY(); y < PlotLayout.SURFACE_Y + 40; y++) {
						BlockState state = level.getBlockState(new BlockPos(x, y, z));
						String kind = state.is(net.minecraft.tags.BlockTags.LOGS) ? "logs"
								: state.is(net.minecraft.tags.BlockTags.LEAVES) ? "leaves"
								: state.is(Blocks.CAVE_AIR) ? "cave air"
								: state.is(Blocks.DEEPSLATE) ? "deepslate"
								: state.getBlock().getDescriptionId().endsWith("_ore") ? "ore"
								: state.is(Blocks.GRANITE) || state.is(Blocks.DIORITE) || state.is(Blocks.ANDESITE) || state.is(Blocks.TUFF) ? "other stone"
								: state.is(Blocks.SHORT_GRASS) || state.is(net.minecraft.tags.BlockTags.FLOWERS) ? "plants"
								: null;

						if (kind != null) {
							counts.merge(kind, 1, Integer::sum);
						}
					}
				}
			}

			return counts.toString();
		});
		OuterCraft.LOGGER.info("80 by 80 blocks round the middle of Cradle's top face: {}", census);

		for (String needed : new String[] {"cave air", "deepslate", "ore", "other stone"}) {
			check(census.contains(needed + "="), "no " + needed + " round the middle of Cradle's top face: " + census);
		}

		// Stored biomes match the planet math, on the surface and underground, on a planet and a moon.
		String biomes = server.computeOnServer(s -> {
			ServerLevel level = s.overworld();
			dev.outercraft.worldgen.PlanetBiomeSource source = (dev.outercraft.worldgen.PlanetBiomeSource) level.getChunkSource().getGenerator().getBiomeSource();
			int checked = 0, wrong = 0;
			StringBuilder seen = new StringBuilder();

			for (int dx = -32; dx <= 32; dx += 16) {
				for (int dz = -32; dz <= 32; dz += 16) {
					for (int y : new int[] {PlotLayout.SURFACE_Y, PlotLayout.SURFACE_Y - 40, PlotLayout.SURFACE_Y - 80}) {
						int qx = (top.originX() + dx) >> 2, qy = y >> 2, qz = (top.originZ() + dz) >> 2;
						String stored = level.getNoiseBiome(qx, qy, qz).getRegisteredName();
						dev.outercraft.worldgen.PlanetBiome expected = source.planetBiomeAt((qx << 2) + 2, (qy << 2) + 2, (qz << 2) + 2);
						checked++;

						if (expected == null || !expected.key().equals(stored)) {
							wrong++;
							seen.append(" expected ").append(expected).append(" found ").append(stored);
						} else if (seen.indexOf(stored) < 0) {
							seen.append(' ').append(stored);
						}
					}
				}
			}

			return checked + " checked, " + wrong + " wrong:" + seen;
		});
		OuterCraft.LOGGER.info("Biomes round the middle of Cradle's top face: {}", biomes);
		check(biomes.contains(" 0 wrong"), "stored biomes differ from the planet math: " + biomes);

		command(server, "execute as @p run oc tp pebble top");
		settle(context, connection);
		FaceTransform moonTop = pebble.faceTransform(CubeFace.POS_Y);
		String moon = server.computeOnServer(s -> {
			ServerLevel level = s.overworld();
			BlockPos ground = level.getHeightmapPos(net.minecraft.world.level.levelgen.Heightmap.Types.MOTION_BLOCKING, new BlockPos(moonTop.originX() + 5, 0, moonTop.originZ() + 5));
			return level.getBiome(ground).getRegisteredName() + " " + level.getBlockState(ground.below());
		});
		OuterCraft.LOGGER.info("Pebble's ground: {}", moon);
		check(moon.startsWith("outercraft:barren"), "Pebble should be barren: " + moon);
		context.runOnClient(mc -> mc.player.setXRot(20));
		context.waitTicks(5);
		context.takeScreenshot("phase6-pebble-bare-rock");

		// A few biomes of the home planet, and a cave.
		for (dev.outercraft.worldgen.PlanetBiome wanted : new dev.outercraft.worldgen.PlanetBiome[] {
				dev.outercraft.worldgen.PlanetBiome.FOREST, dev.outercraft.worldgen.PlanetBiome.TAIGA, dev.outercraft.worldgen.PlanetBiome.DESERT,
				dev.outercraft.worldgen.PlanetBiome.SWAMP, dev.outercraft.worldgen.PlanetBiome.SNOWY_PLAINS, dev.outercraft.worldgen.PlanetBiome.SAVANNA}) {
			visitBiome(context, server, connection, cradle, wanted);
		}

		double[] cave = server.computeOnServer(s -> {
			ServerLevel level = s.overworld();
			int x0 = top.originX() - 40, z0 = top.originZ() - 40;

			for (int y = PlotLayout.SURFACE_Y - 20; y > top.originY() + 20; y--) {
				for (int x = x0; x < x0 + 80; x += 2) {
					for (int z = z0; z < z0 + 80; z += 2) {
						BlockPos p = new BlockPos(x, y, z);

						if (level.getBlockState(p.below()).isCollisionShapeFullBlock(level, p.below()) && level.getBlockState(p).is(Blocks.CAVE_AIR) && level.getBlockState(p.above()).is(Blocks.CAVE_AIR)
								&& level.getBlockState(p.above(2)).is(Blocks.CAVE_AIR) && level.getBlockState(p.offset(3, 1, 0)).is(Blocks.CAVE_AIR)) {
							return new double[] {x + 0.5, y, z + 0.5};
						}
					}
				}
			}

			return null;
		});

		if (cave == null) {
			OuterCraft.LOGGER.info("No roomy cave found for a picture near the middle of Cradle's top face");
		} else {
			command(server, "execute as @p run oc tp cradle top");
			settle(context, connection);
			teleport(server, cave[0], cave[1], cave[2], -90, 10);
			settle(context, connection);
			// Caves are dark; night vision to see the shape of it.
			command(server, "effect give @p minecraft:night_vision 60 0 true");
			context.waitTicks(20);
			context.takeScreenshot("phase6-a-cave-under-cradle");
			command(server, "effect clear @p minecraft:night_vision");
		}

		// Every planet's top face: hot ones near the star, cold ones far out.
		for (BodySpec body : universe.bodies()) {
			if (body.kind() == BodySpec.Kind.PLANET && body != cradle) {
				command(server, "execute as @p run oc tp " + body.name().toLowerCase(java.util.Locale.ROOT) + " top");
				command(server, "execute as @p at @s run oc time until noon");
				settle(context, connection);
				context.runOnClient(mc -> mc.player.setXRot(15));
				context.waitTicks(10);
				context.takeScreenshot("phase6-" + body.name().toLowerCase(java.util.Locale.ROOT) + "-" + Math.round(body.orbit().semiMajorAxis()) + "-from-the-star");
			}
		}

		// The home planet from space, colored by its biomes.
		server.runOnServer(OuterCraftClientGameTest::letPlayerHover);
		lookAtBodyFrom(context, server, cradle.spaceFrame(), cradle.ceilingRadius() * 1.6, cradle.ceilingRadius() * 0.9, cradle.ceilingRadius() * 1.2);
		context.takeScreenshot("phase6-cradle-from-space");

		command(server, "execute as @p run oc tp cradle top");
		settle(context, connection);
	}

	/** Stands somewhere well inside a face of a body where the planet math puts a biome, and takes a picture. */
	private static void visitBiome(ClientGameTestContext context, TestServerContext server, TestServerConnection connection, BodySpec body,
			dev.outercraft.worldgen.PlanetBiome wanted) {
		dev.outercraft.worldgen.PlanetClimate climate = dev.outercraft.worldgen.PlanetClimate.of(Universe.layout(), body);
		PlanetTerrain terrain = PlanetTerrain.of(body);
		int r = body.halfWidth();

		for (CubeFace face : CubeFace.values()) {
			for (int x = -r + 32; x < r - 32; x += 4) {
				for (int z = -r + 32; z < r - 32; z += 4) {
					int ground = terrain.groundOffset(face, x, z);

					// The middle of a patch: the same biome sixteen blocks round about.
					if (ground < 1 || climate.surfaceBiome(face, x, z, ground) != wanted || climate.surfaceBiome(face, x + 16, z, ground) != wanted
							|| climate.surfaceBiome(face, x - 16, z, ground) != wanted || climate.surfaceBiome(face, x, z + 16, ground) != wanted || climate.surfaceBiome(face, x, z - 16, ground) != wanted) {
						continue;
					}

					FaceTransform t = body.faceTransform(face);
					OuterCraft.LOGGER.info("Visiting {} on {}'s {} face at {} {}", wanted, body.name(), face.friendlyName(), x, z);
					command(server, "execute as @p run oc tp " + body.name().toLowerCase(java.util.Locale.ROOT) + " " + face.friendlyName());
					command(server, "execute as @p at @s run oc time until noon");
					settle(context, connection);
					teleport(server, t.originX() + x + 0.5, PlotLayout.SURFACE_Y + ground + 6, t.originZ() + z + 0.5, 30, 20);
					settle(context, connection);
					context.takeScreenshot("phase6-" + wanted.name().toLowerCase(java.util.Locale.ROOT) + "-on-" + body.name().toLowerCase(java.util.Locale.ROOT));
					return;
				}
			}
		}

		OuterCraft.LOGGER.info("No good patch of {} on {} to visit", wanted, body.name());
	}

	/** The time of day and the game's sky darkening (0 daylight to 11 night) at a place, as the server sees them. */
	private static double[] localSky(TestServerContext server, double x, double y, double z) {
		return server.computeOnServer(s -> {
			ServerLevel level = s.overworld();
			net.minecraft.world.phys.Vec3 at = new net.minecraft.world.phys.Vec3(x, y, z);
			return new double[] {dev.outercraft.environment.LocalDay.at(x, y, z, dev.outercraft.universe.UniverseClock.time(level)),
					dev.outercraft.environment.LocalSky.darkenAt(level, at)};
		});
	}

	/** Puts a bed on a cleared stone floor two blocks east of the player; returns its foot. */
	private static BlockPos placeBed(TestServerContext server) {
		command(server, "execute as @p at @s run fill ~1 ~-1 ~-1 ~4 ~-1 ~1 minecraft:stone");
		command(server, "execute as @p at @s run fill ~1 ~ ~-1 ~4 ~2 ~1 minecraft:air");
		command(server, "execute as @p at @s run setblock ~2 ~ ~ minecraft:red_bed[facing=east,part=foot]");
		command(server, "execute as @p at @s run setblock ~3 ~ ~ minecraft:red_bed[facing=east,part=head]");
		return server.computeOnServer(s -> s.getPlayerList().getPlayers().get(0).blockPosition().offset(2, 0, 0));
	}

	/** Has the player get into the bed the way clicking it would; "asleep", or why not. */
	private static String trySleeping(TestServerContext server, BlockPos foot) {
		return server.computeOnServer(s -> {
			ServerPlayer player = s.getPlayerList().getPlayers().get(0);
			ServerLevel level = s.overworld();
			BlockState state = level.getBlockState(foot);

			if (!(state.getBlock() instanceof net.minecraft.world.level.block.AbstractBedBlock bed)) {
				return "no bed at " + foot + " but " + state;
			}

			return player.startSleepInBed(bed, state, bed.getBedRule(level, foot), foot).map(problem -> "refused: " + problem, unit -> "asleep");
		});
	}

	private static double clientTime(ClientGameTestContext context) {
		return context.computeOnClient(mc -> (double) dev.outercraft.universe.UniverseClock.time(mc.level));
	}

	/**
	 * 6c.2.1 milestone 2: no top speed in space, only fuel. Past the old limit a thruster still adds
	 * speed; a fast dive into Cradle comes in at its ceiling with the ground already sent, burns on the
	 * way down through the air, and lands; flying fast into an asteroid cluster finds its rock there and
	 * crashes into it. (Resistance V keeps the player alive through it all.)
	 */
	private static void checkNoTopSpeedInSpace(ClientGameTestContext context, TestServerContext server, TestServerConnection connection, Universe universe) {
		BodySpec cradle = universe.home();
		FaceTransform space = cradle.spaceTransform();
		double cap = dev.outercraft.physics.SpacePhysics.maxRocketSpeed();
		command(server, "gamemode survival @p");
		command(server, "effect give @p minecraft:resistance 600 4 true");
		command(server, "effect give @p minecraft:fire_resistance 600 0 true");
		command(server, "effect give @p minecraft:water_breathing 600 0 true");

		// Already twice as fast as a thruster could once take you, thrusting the same way still adds speed.
		command(server, "item replace entity @p weapon.mainhand with outercraft:thruster[outercraft:thrust=3,outercraft:fuel=600]");
		launch(server, space.originX() + 0.5, space.originY() + cradle.ceilingRadius() + 3000, space.originZ() + 0.5, 0, 0, 2 * cap);
		context.waitFor(mc -> isIn(mc.player.getX(), mc.player.getY(), mc.player.getZ(), cradle.spaceFrame()), 100);
		context.waitTicks(5);
		double before = context.computeOnClient(mc -> mc.player.getDeltaMovement().length());
		holdThruster(context, 10);
		double after = context.computeOnClient(mc -> mc.player.getDeltaMovement().length());
		OuterCraft.LOGGER.info("Thrusting in space at {} (the old limit was {}): speed went to {}", before, cap, after);
		check(before > 1.9 * cap && after > before + 0.5, "past the old top speed a thruster should still add speed in space: " + before + " -> " + after);
		checkServerAgrees(context, server, cradle.spaceFrame(), 2 * after + 4);

		// A dive straight down at Cradle at 30 blocks a tick, from 3,000 blocks above its ceiling (five seconds
		// out), without Fire Resistance, so the re-entry fire burns (Resistance V takes the harm away, not the burning).
		double dive = 30;
		command(server, "effect clear @p minecraft:fire_resistance");
		// Straight at the middle of Cradle's top face (land, where players first appear) as it will be when
		// the dive arrives: Cradle turns, so where that is in space depends on the time.
		FaceTransform homeTop = cradle.faceTransform(CubeFace.POS_Y);
		org.joml.Vector3d down = cradle.frame(CubeFace.POS_Y).plotToSpace(new org.joml.Vector3d(homeTop.originX() + 0.5, homeTop.originY() + cradle.halfWidth(), homeTop.originZ() + 0.5),
				clientTime(context) + (3000 + cradle.ceilingRadius() - cradle.halfWidth()) / dive, new org.joml.Vector3d()).normalize();
		org.joml.Vector3d from = new org.joml.Vector3d(down).mul(cradle.ceilingRadius() + 3000);
		launch(server, space.originX() + from.x, space.originY() + from.y, space.originZ() + from.z, -dive * down.x, -dive * down.y, -dive * down.z);
		context.waitFor(mc -> isIn(mc.player.getX(), mc.player.getY(), mc.player.getZ(), cradle.spaceFrame()), 100);
		context.waitFor(mc -> !isIn(mc.player.getX(), mc.player.getY(), mc.player.getZ(), cradle.spaceFrame()), 300);
		// Just through the ceiling: which chunks of the ground the client already has, round here and
		// in other faces' maps (diving near an edge, the ground may be the neighboring face's).
		java.util.Set<Long> loadedAtCrossing = context.computeOnClient(mc -> {
			java.util.Set<Long> loaded = new java.util.HashSet<>();
			int cx = mc.player.getBlockX() >> 4, cz = mc.player.getBlockZ() >> 4;

			for (long far : ((dev.outercraft.client.render.FarChunks) mc.level.getChunkSource()).outercraft$farChunkKeys()) {
				loaded.add(far);
			}

			for (int dx = -24; dx <= 24; dx++) {
				for (int dz = -24; dz <= 24; dz++) {
					if (mc.level.getChunkSource().getChunk(cx + dx, cz + dz, false) != null) {
						loaded.add(net.minecraft.world.level.ChunkPos.pack(cx + dx, cz + dz));
					}
				}
			}

			return loaded;
		});
		double crossedAt = context.computeOnClient(mc -> mc.player.getY() - PlotLayout.SURFACE_Y);
		// Through the first burns the player keeps moving as they were: slowed by the air, never flung
		// off (each burn used to send the server's stale copy of their velocity back to them).
		double fastestGain = 0, sharpestTurn = 0;
		// (Velocities are compared only within one face's map: crossing an edge onto the next face, the
		// same motion is told in that face's axes.)
		net.minecraft.world.phys.Vec3 last = context.computeOnClient(mc -> mc.player.getDeltaMovement());
		Frame lastFrame = context.computeOnClient(mc -> universe.frameAt(mc.player.getX(), mc.player.getY(), mc.player.getZ()));
		boolean hurt = false;
		StringBuilder trace = new StringBuilder();

		for (int tick = 0; tick < 24; tick++) {
			context.waitTick();
			net.minecraft.world.phys.Vec3 now = context.computeOnClient(mc -> mc.player.getDeltaMovement());
			Frame frame = context.computeOnClient(mc -> universe.frameAt(mc.player.getX(), mc.player.getY(), mc.player.getZ()));
			int hurtTime = context.computeOnClient(mc -> mc.player.hurtTime);
			// Only in free flight: landing or meeting a hillside stops the player as it should.
			boolean touching = context.computeOnClient(mc -> mc.player.onGround() || mc.player.horizontalCollision || mc.player.verticalCollision || mc.player.isInWater());
			hurt |= hurtTime > 0;
			trace.append(String.format(java.util.Locale.ROOT, " | %.1f %.1f %.1f%s%s%s", now.x, now.y, now.z, hurtTime == 10 ? " burned" : "", touching ? " touching" : "",
					java.util.Objects.equals(frame, lastFrame) ? "" : " (onto " + (frame == null ? "?" : frame.face() == null ? "space" : frame.face().friendlyName()) + ")"));

			if (last.length() > 1 && now.length() > 1 && java.util.Objects.equals(frame, lastFrame) && !touching) {
				fastestGain = Math.max(fastestGain, now.length() - last.length());
				sharpestTurn = Math.max(sharpestTurn, Math.toDegrees(Math.acos(Math.clamp(last.normalize().dot(now.normalize()), -1, 1))));
			}

			last = now;
			lastFrame = frame;
		}

		OuterCraft.LOGGER.info("Through the re-entry fire: burned {}, speed gained at most {} in a tick, turned at most {} degrees in one{}", hurt, fastestGain, sharpestTurn, trace);
		check(hurt, "the re-entry fire should burn the player (Fire Resistance was taken away)");
		check(fastestGain < 0.2 && sharpestTurn < 10, "burning should not fling the player: speed gained " + fastestGain + " in a tick, turned " + sharpestTurn + " degrees");
		boolean burning = server.computeOnServer(s -> s.getPlayerList().getPlayers().get(0).isOnFire());
		context.waitFor(mc -> mc.player.onGround() || mc.player.isInWater(), 200);
		context.waitTicks(20);
		long landingChunk = context.computeOnClient(mc -> net.minecraft.world.level.ChunkPos.pack(mc.player.getBlockX() >> 4, mc.player.getBlockZ() >> 4));
		String landed = context.computeOnClient(mc -> (mc.player.onGround() ? "grounded" : mc.player.isInWater() ? "swimming" : "airborne") + " on " + dev.outercraft.universe.Universe.layout().geometry().faceAt(mc.player.getBlockX()).friendlyName() + " at height "
				+ (int) (mc.player.getY() - PlotLayout.SURFACE_Y));
		boolean groundWasThere = loadedAtCrossing.contains(landingChunk);
		OuterCraft.LOGGER.info("Diving into Cradle at {}: through the ceiling at height {} with {} chunks of ground already there, the one landed on among them: {}; burning {}; then {}",
				dive, (int) crossedAt, loadedAtCrossing.size(), groundWasThere, burning, landed);
		check(groundWasThere, "the ground a fast dive lands on should already be there when it comes through the ceiling (" + loadedAtCrossing.size() + " chunks were)");
		check(burning, "coming down fast through Cradle's air should set the player burning");
		check((landed.startsWith("grounded") || landed.startsWith("swimming")) && context.computeOnClient(mc -> Math.abs(mc.player.getDeltaMovement().y)) < 0.5,
				"after the dive the player should have come to rest on the ground or in water: " + landed);
		Frame landedIn = context.computeOnClient(mc -> universe.frameAt(mc.player.getX(), mc.player.getY(), mc.player.getZ()));
		checkServerAgrees(context, server, landedIn, 3);
		command(server, "extinguish @p");

		// Into a cluster of the belt at 40 blocks a tick, straight at its biggest rock, from 2,500 blocks off.
		BodySpec star = universe.star();
		dev.outercraft.universe.OrbitingPlot cluster = universe.plots().get(0);
		dev.outercraft.worldgen.AsteroidField.Rock rock = dev.outercraft.worldgen.AsteroidField.of(cluster).rocks().stream()
				.max(java.util.Comparator.comparingDouble(dev.outercraft.worldgen.AsteroidField.Rock::radius)).orElseThrow();
		double t = clientTime(context) + 5;
		org.joml.Vector3d middle = cluster.offset(star, t, new org.joml.Vector3d()), drift = cluster.velocity(star, t, new org.joml.Vector3d());
		org.joml.Vector3d target = new org.joml.Vector3d(middle).add(rock.x(), rock.y(), rock.z());
		org.joml.Vector3d way = new org.joml.Vector3d(1, 0.2, 0.3).normalize();
		org.joml.Vector3d start = star.spaceTransform().bodyToPlot(new org.joml.Vector3d(target).fma(-2500, way), new org.joml.Vector3d());
		long crashesBefore = dev.outercraft.physics.SpacePhysics.lastCrashMillis;
		launch(server, start.x, start.y, start.z, drift.x + 40 * way.x, drift.y + 40 * way.y, drift.z + 40 * way.z);
		context.waitFor(mc -> isIn(mc.player.getX(), mc.player.getY(), mc.player.getZ(), star.spaceFrame()), 100);
		context.waitFor(mc -> universe.frameAt(mc.player.getX(), mc.player.getY(), mc.player.getZ()) != null && universe.frameAt(mc.player.getX(), mc.player.getY(), mc.player.getZ()).isPlot(), 200);
		String inCluster = context.computeOnClient(mc -> {
			int loaded = 0;

			for (int dx = -2; dx <= 2; dx++) {
				for (int dz = -2; dz <= 2; dz++) {
					net.minecraft.world.level.chunk.LevelChunk chunk = mc.level.getChunkSource().getChunk((mc.player.getBlockX() >> 4) + dx, (mc.player.getBlockZ() >> 4) + dz, false);
					loaded += chunk != null ? 1 : 0;
				}
			}

			return loaded + " of 25 chunks round the player there on coming in, " + dev.outercraft.client.handoff.ClientHandoff.lastGravityNotice;
		});

		context.waitFor(mc -> dev.outercraft.physics.SpacePhysics.lastCrashMillis != crashesBefore, 100);
		float crash = dev.outercraft.physics.SpacePhysics.lastCrashDamage;
		OuterCraft.LOGGER.info("Flying into {} at 40 blocks a tick: {}; crashed into its rock for {} damage", cluster.name(), inCluster, crash);
		check(!inCluster.startsWith("0 "), "a cluster's rock should be sent ahead of someone flying into it fast: " + inCluster);
		check(crash > 100, "flying into rock at 40 blocks a tick should be a deadly crash, was " + crash);

		command(server, "effect clear @p");
		command(server, "gamemode creative @p");
		command(server, "execute as @p run oc tp cradle top");
		settle(context, connection);
		server.runOnServer(OuterCraftClientGameTest::letPlayerHover);
	}

	/** How many particles the client has (the total of the debug screen's count). */
	private static int particleCount(net.minecraft.client.Minecraft mc) {
		String counts = mc.particleEngine.countParticles();
		return Integer.parseInt(counts.substring(counts.lastIndexOf(' ') + 1));
	}

	/**
	 * Plays a sound 1, 8 and 30 blocks to one side of the client player and tells which of them are
	 * playing two ticks later ("-" if the game has no sound device to play anything on), and whether
	 * the nearest is heard the vacuum's way (lower and muffled).
	 */
	private static String[] hearingAt(ClientGameTestContext context) {
		java.util.List<net.minecraft.client.resources.sounds.SimpleSoundInstance> played = context.computeOnClient(mc -> {
			java.util.List<net.minecraft.client.resources.sounds.SimpleSoundInstance> sounds = new java.util.ArrayList<>();
			// A click in the menus, which nothing changes, to tell whether sounds play at all.
			sounds.add(net.minecraft.client.resources.sounds.SimpleSoundInstance.forUI(net.minecraft.sounds.SoundEvents.UI_BUTTON_CLICK, 1));

			for (double away : new double[] {1, 8, 30}) {
				sounds.add(new net.minecraft.client.resources.sounds.SimpleSoundInstance(net.minecraft.sounds.SoundEvents.ANVIL_LAND, net.minecraft.sounds.SoundSource.NEUTRAL,
						0.3f, 1, net.minecraft.util.RandomSource.create(), mc.player.getX() + away, mc.player.getY() + 0.5, mc.player.getZ()));
			}

			sounds.forEach(mc.getSoundManager()::play);
			return sounds;
		});
		context.waitTicks(2);
		return context.computeOnClient(mc -> {
			String playing = played.stream().skip(1).map(sound -> String.valueOf(mc.getSoundManager().isActive(sound))).collect(java.util.stream.Collectors.joining(" "));
			return new String[] {mc.getSoundManager().isActive(played.get(0)) ? playing : "-", String.valueOf(dev.outercraft.client.sound.VacuumSound.applies(played.get(1)))};
		});
	}

	/** Runs {@code /oc system} where the player is and checks that every body is listed with its facts, planets' and moons' with their gravity. */
	private static void checkSystemList(TestServerContext server) {
		String result = server.computeOnServer(s -> {
			java.util.List<String> lines = new java.util.ArrayList<>();
			net.minecraft.commands.CommandSource capture = new net.minecraft.commands.CommandSource() {
				@Override
				public void sendSystemMessage(net.minecraft.network.chat.Component message) {
					lines.add(message.getString());
				}

				@Override
				public boolean acceptsSuccess() {
					return true;
				}

				@Override
				public boolean acceptsFailure() {
					return true;
				}

				@Override
				public boolean shouldInformAdmins() {
					return false;
				}
			};
			ServerPlayer player = s.getPlayerList().getPlayers().get(0);
			s.getCommands().performPrefixedCommand(s.createCommandSourceStack().withSource(capture).withLevel(s.overworld()).withPosition(player.position()), "oc system");
			Universe universe = dev.outercraft.universe.UniverseDimension.universe(s.overworld());
			StringBuilder missing = new StringBuilder();

			for (BodySpec body : universe.bodies()) {
				int at = lines.indexOf(lines.stream().filter(line -> line.strip().startsWith(body.name())).findFirst().orElse(""));
				String facts = at >= 0 && at + 2 < lines.size() ? lines.get(at + 1) + " / " + lines.get(at + 2) : "";

				dev.outercraft.universe.PlanetType type = universe.type(body);

				if (at < 0 || !facts.contains(" across") || (body.hasSurface() && !facts.contains(" g")) || !facts.contains("from you")
						|| type != null && !facts.contains(type.friendlyName() + ", " + type.air().shortName())) {
					missing.append(" ").append(body.name()).append(" [").append(facts).append("]");
				}
			}

			OuterCraft.LOGGER.info("/oc system:\n{}", String.join("\n", lines));
			return missing.toString();
		});
		check(result.isEmpty(), "/oc system should list every body with its type, air, size, gravity and distance; wrong:" + result);
	}

	/**
	 * Makes 2000 stone-chip particles this far above the client player and returns how far up the map
	 * they have moved on average 10 ticks later, among those still there.
	 */
	private static double particleDrift(ClientGameTestContext context, double above) {
		// Each particle with the middle of its box as it starts (the box sits on the point it is made at).
		java.util.Map<net.minecraft.client.particle.Particle, Double> made = context.computeOnClient(mc -> {
			java.util.Map<net.minecraft.client.particle.Particle, Double> starts = new java.util.IdentityHashMap<>();
			net.minecraft.core.particles.BlockParticleOption chips = new net.minecraft.core.particles.BlockParticleOption(net.minecraft.core.particles.ParticleTypes.BLOCK,
					net.minecraft.world.level.block.Blocks.STONE.defaultBlockState());
			double y = mc.player.getY() + above;

			for (int i = 0; i < 2000; i++) {
				net.minecraft.client.particle.Particle particle = mc.particleEngine.createParticle(chips, mc.player.getX(), y, mc.player.getZ(), 0, 0, 0);

				if (particle != null) {
					starts.put(particle, particle.getBoundingBox().getCenter().y);
				}
			}

			return starts;
		});
		context.waitTicks(10);
		return context.computeOnClient(mc -> made.entrySet().stream().filter(e -> e.getKey().isAlive())
				.mapToDouble(e -> e.getKey().getBoundingBox().getCenter().y - e.getValue()).average().orElse(Double.NaN));
	}

	private static void launch(TestServerContext server, double x, double y, double z, double vx, double vy, double vz) {
		server.runOnServer(s -> {
			ServerPlayer player = s.getPlayerList().getPlayers().get(0);
			player.getAbilities().flying = false;
			player.onUpdateAbilities();
			player.teleportTo(s.overworld(), x, y, z, java.util.Set.of(), 0, 0, true);
			player.setDeltaMovement(vx, vy, vz);
			player.connection.send(new net.minecraft.network.protocol.game.ClientboundSetEntityMotionPacket(player));
		});
	}

	/** The client player's position relative to the body (x, y, z), speed, and the game time. */
	private static double[] flightState(ClientGameTestContext context, FaceTransform map) {
		return context.computeOnClient(mc -> {
			org.joml.Vector3d p = map.plotToBody(new org.joml.Vector3d(mc.player.getX(), mc.player.getY(), mc.player.getZ()), new org.joml.Vector3d());
			return new double[] {p.x, p.y, p.z, mc.player.getDeltaMovement().length(), dev.outercraft.universe.UniverseClock.time(mc.level)};
		});
	}

	/**
	 * Where the client player is from the center of the body whose frame they are in, in space's fixed
	 * axes (x, y, z), and how fast they really move in those axes, the ground's own speed included on a
	 * face (vx, vy, vz).
	 */
	private static double[] spaceState(ClientGameTestContext context) {
		return context.computeOnClient(mc -> {
			Frame frame = Universe.layout().frameAt(mc.player.getX(), mc.player.getY(), mc.player.getZ());
			double t = dev.outercraft.universe.UniverseClock.time(mc.level);
			org.joml.Vector3d p = frame.plotToSpace(new org.joml.Vector3d(mc.player.getX(), mc.player.getY(), mc.player.getZ()), t, new org.joml.Vector3d());
			net.minecraft.world.phys.Vec3 m = mc.player.getDeltaMovement();
			org.joml.Vector3d v = frame.directionToSpace(new org.joml.Vector3d(m.x, m.y, m.z), t, new org.joml.Vector3d());

			if (frame.isFace()) {
				v.add(frame.body().spin().groundVelocity(p, new org.joml.Vector3d()));
			} else if (frame.isPlot()) {
				v.add(frame.plot().velocity(frame.body(), t, new org.joml.Vector3d()));
			}

			return new double[] {p.x, p.y, p.z, v.x, v.y, v.z};
		});
	}

	/** Where the client player is in the own, turning axes of the body whose frame they are in (x, y, z), and their speed in that frame. */
	private static double[] bodyState(ClientGameTestContext context) {
		return context.computeOnClient(mc -> {
			Frame frame = Universe.layout().frameAt(mc.player.getX(), mc.player.getY(), mc.player.getZ());
			double t = dev.outercraft.universe.UniverseClock.time(mc.level);
			org.joml.Vector3d p = frame.plotToSpace(new org.joml.Vector3d(mc.player.getX(), mc.player.getY(), mc.player.getZ()), t, new org.joml.Vector3d());
			frame.body().spin().toBody(p, t, p);
			return new double[] {p.x, p.y, p.z, mc.player.getDeltaMovement().length()};
		});
	}

	private static double len(double[] state) {
		return Math.sqrt(state[0] * state[0] + state[1] * state[1] + state[2] * state[2]);
	}

	private static boolean isIn(double x, double y, double z, Frame frame) {
		Frame here = Universe.layout().frameAt(x, y, z);
		return here != null && here.body().equals(frame.body()) && here.id() == frame.id();
	}

	/** The server must have the player in the same frame as the client and within a few blocks of the same spot. */
	private static void checkServerAgrees(ClientGameTestContext context, TestServerContext server, Frame frame, double tolerance) {
		double[] client = context.computeOnClient(mc -> new double[] {mc.player.getX(), mc.player.getY(), mc.player.getZ()});
		double[] onServer = server.computeOnServer(s -> {
			ServerPlayer p = s.getPlayerList().getPlayers().get(0);
			return new double[] {p.getX(), p.getY(), p.getZ()};
		});
		check(isIn(onServer[0], onServer[1], onServer[2], frame), "server has the player at " + onServer[0] + " " + onServer[1] + " " + onServer[2] + ", not in " + frame.body().name() + " " + frame.friendlyName());
		double apart = Math.sqrt(Math.pow(client[0] - onServer[0], 2) + Math.pow(client[1] - onServer[1], 2) + Math.pow(client[2] - onServer[2], 2));
		check(apart < tolerance, "client and server disagree about the player's position by " + apart + " blocks");
	}

	private static String describe(double x, double y, double z, boolean onGround) {
		return dev.outercraft.universe.Universe.layout().geometry().faceAt((int) Math.floor(x)).friendlyName() + (onGround ? " grounded" : " airborne") + " at " + x + " " + y + " " + z;
	}

	static void useUniverseWorldType(WorldCreationUiState state) {
		Holder<WorldPreset> preset = state.getSettings().worldgenLoadContext()
				.lookupOrThrow(Registries.WORLD_PRESET)
				.getOrThrow(ResourceKey.create(Registries.WORLD_PRESET, OuterCraft.id("universe")));
		state.setWorldType(new WorldCreationUiState.WorldTypeEntry(preset));
		state.setGameMode(WorldCreationUiState.SelectedGameMode.CREATIVE);
		// As in a world made in the game (the test's own default is without), for frozen worlds' monuments.
		state.setGenerateStructures(true);
		// The test's worlds (seed 1, and HOTHOUSE_SEED's) keep the system's original rules, which the checks were
		// written round (their gas giant, scorched world, icy moon, ocean world, hothouse) and which saved worlds
		// from before 6h.2 keep; worlds sized with WorldSizeScreen.useSize get the current rules.
		state.updateDimensions((registries, dimensions) -> dev.outercraft.universe.UniverseDimension.sized(registries, dimensions, dev.outercraft.universe.WorldScale.DEFAULT,
				dev.outercraft.universe.WorldScale.ORBITS_DEFAULT, dev.outercraft.universe.SystemGenerator.RULES_ORIGINAL));
	}

	static void teleport(TestServerContext server, double x, double y, double z, float yaw, float pitch) {
		// Fixed-point: the game reads no exponents, and stars' spaces are millions of blocks out (Phase 7c.3).
		command(server, String.format(java.util.Locale.ROOT, "execute as @p run tp @s %.4f %.4f %.4f %.2f %.2f", x, y, z, yaw, pitch));
	}

	/** Waits for a teleport to land and the new surroundings to be drawn. */
	static void settle(ClientGameTestContext context, TestServerConnection connection) {
		context.waitTicks(10);

		try {
			connection.waitForChunksRender();
		} catch (AssertionError e) {
			// Which chunks never came, for working out why.
			String state = context.computeOnClient(mc -> {
				int distance = mc.options.getEffectiveRenderDistance(), cx = mc.player.chunkPosition().x(), cz = mc.player.chunkPosition().z();
				StringBuilder missing = new StringBuilder();
				int count = 0;

				for (int dx = -distance; dx <= distance; dx++) {
					for (int dz = -distance; dz <= distance; dz++) {
						if (mc.level.getChunkSource().getChunk(cx + dx, cz + dz, net.minecraft.world.level.chunk.status.ChunkStatus.FULL, false) == null) {
							if (count++ < 12) {
								missing.append(' ').append(dx).append(',').append(dz);
							}
						}
					}
				}

				var storage = (net.fabricmc.fabric.mixin.client.gametest.ClientChunkCacheStorageAccessor) (Object) ((net.fabricmc.fabric.mixin.client.gametest.ClientChunkCacheAccessor) mc.level.getChunkSource()).getStorage();
				int lightQueued = ((net.fabricmc.fabric.mixin.client.gametest.ClientLevelAccessor) mc.level).getLightUpdateQueue().size();
				return "drawn to " + distance + " (render distance " + mc.options.renderDistance().get() + "), all sections built " + mc.levelRenderer.hasRenderedAllSections()
						+ ", light updates queued " + lightQueued + ", chunk cache centered on " + storage.getViewCenterX() + "," + storage.getViewCenterZ() + ", at chunk " + cx + "," + cz + " "
						+ describe(mc.player.getX(), mc.player.getY(), mc.player.getZ(), mc.player.onGround()) + "; " + count + " missing in the square:" + missing;
			});
			OuterCraft.LOGGER.error("Chunks not all drawn: {}", state);
			throw e;
		}

		context.waitTicks(10);
	}

	/**
	 * Stands the player at a place looking at a point as the view shows it: near an edge the view leans
	 * over it, so the look is set, then corrected by how far the camera's own forward is off the point.
	 */
	static void lookThroughTheLean(ClientGameTestContext context, TestServerContext server, org.joml.Vector3d stand, org.joml.Vector3d at) {
		org.joml.Vector3d way = at.sub(stand.x, stand.y + 1.62, stand.z, new org.joml.Vector3d());
		float yaw = lookYaw(way), pitch = lookPitch(way);

		for (int i = 0; i < 4; i++) {
			teleport(server, stand.x, stand.y, stand.z, yaw, pitch);
			context.waitTicks(10);
			float[] off = context.computeOnClient(mc -> {
				net.minecraft.world.phys.Vec3 camera = mc.gameRenderer.mainCamera().position();
				org.joml.Vector3fc forward = mc.gameRenderer.mainCamera().forwardVector();
				org.joml.Vector3d wanted = new org.joml.Vector3d(at.x - camera.x, at.y - camera.y, at.z - camera.z);
				org.joml.Vector3d seen = new org.joml.Vector3d(forward.x(), forward.y(), forward.z());
				return new float[] {net.minecraft.util.Mth.wrapDegrees(lookYaw(wanted) - lookYaw(seen)), lookPitch(wanted) - lookPitch(seen)};
			});

			OuterCraft.LOGGER.info("Looking through the lean at {}: off by {} {}", at, off[0], off[1]);

			if (Math.abs(off[0]) < 0.2f && Math.abs(off[1]) < 0.2f) {
				return;
			}

			yaw += off[0];
			pitch = Math.clamp(pitch + off[1], -90f, 90f);
		}

		teleport(server, stand.x, stand.y, stand.z, yaw, pitch);
		context.waitTicks(10);
	}

	/** The game's yaw for looking along a direction. */
	static float lookYaw(org.joml.Vector3d way) {
		return (float) Math.toDegrees(Math.atan2(-way.x, way.z));
	}

	/** The game's pitch for looking along a direction (down is positive). */
	static float lookPitch(org.joml.Vector3d way) {
		return (float) -Math.toDegrees(Math.atan2(way.y, Math.sqrt(way.x * way.x + way.z * way.z)));
	}

	/**
	 * Sticky frames (asked for on 2026-12-02): a tunnel ten blocks down on the top face, running toward its
	 * east edge and on past the boundary between the faces there (which leans out at 45 degrees, so is ten
	 * blocks short of the edge that far down). Walking along it, the player keeps the top face's gravity on
	 * its floor past the boundary: "down" does not turn underfoot, making the floor a wall.
	 */
	private static void checkStickyFrames(ClientGameTestContext context, TestServerContext server, TestServerConnection connection, BodySpec home) {
		int r = home.halfWidth(), depth = 10, z = -40;
		Frame topFrame = home.frame(CubeFace.POS_Y);
		// The tunnel: three wide and three high, from 16 blocks short of the edge to the edge, with a stone floor,
		// each cell set in the map of the face that owns it.
		server.runOnServer(s -> {
			ServerLevel level = s.overworld();
			Vector3i plot = new Vector3i();

			for (int bx = r - 17; bx <= r; bx++) {
				for (int by = r - depth - 2; by <= r - depth + 3; by++) {
					for (int bz = z - 2; bz <= z + 2; bz++) {
						boolean floor = by == r - depth - 1 || by == r - depth - 2, inside = by >= r - depth && by <= r - depth + 2 && Math.abs(bz - z) <= 1 && bx >= r - 16;
						home.faceTransform(CubeFace.ownerOfCell(bx, by, bz)).bodyCellToPlot(bx, by, bz, plot);
						BlockPos pos = new BlockPos(plot.x, plot.y, plot.z);
						level.setBlock(pos, inside ? Blocks.AIR.defaultBlockState() : Blocks.STONE.defaultBlockState(), 3);
					}
				}
			}
		});
		org.joml.Vector3d start = topFrame.transform().bodyToPlot(new org.joml.Vector3d(r - 15.5, r - depth, z + 0.5), new org.joml.Vector3d());
		org.joml.Vector3d toward = topFrame.transform().directionToPlot(new org.joml.Vector3d(1, 0, 0), new org.joml.Vector3d());
		command(server, "gamemode survival @p");
		teleport(server, start.x, start.y + 0.05, start.z, lookYaw(toward), 10);
		settle(context, connection);
		context.waitFor(mc -> mc.player.onGround(), 100);
		int stuckBefore = context.computeOnClient(mc -> dev.outercraft.client.handoff.ClientHandoff.stuck);
		context.getInput().holdKey(options -> options.keyUp);
		double past = Double.NEGATIVE_INFINITY;
		boolean stayed = true, grounded = true;
		int tick = 0;

		for (; tick < 160 && past < 6; tick++) {
			context.waitTick();
			double[] now = context.computeOnClient(mc -> new double[] {isIn(mc.player.getX(), mc.player.getY(), mc.player.getZ(), topFrame) ? 1 : 0,
					dev.outercraft.handoff.Handoff.pastBoundary(topFrame, CubeFace.POS_X, mc.player.getX(), mc.player.getY(), mc.player.getZ()), mc.player.onGround() ? 1 : 0});
			stayed &= now[0] > 0;

			if (!stayed) {
				break;
			}

			past = now[1];

			if (past > 0) {
				grounded &= now[2] > 0;
			}
		}

		context.getInput().releaseKey(options -> options.keyUp);
		context.waitTicks(5);
		int stuck = context.computeOnClient(mc -> dev.outercraft.client.handoff.ClientHandoff.stuck) - stuckBefore;
		OuterCraft.LOGGER.info("Walking a tunnel ten blocks down across the boundary: still on the top face {}, {} blocks past the boundary after {} ticks, on the floor all the way {}; "
				+ "kept the top face's gravity {} ticks", stayed, past, tick, grounded, stuck);
		check(stayed && past >= 6, "walking the tunnel across the boundary, the player should keep the top face's gravity: on it " + stayed + ", " + past + " past it");
		check(grounded, "walking the tunnel across the boundary, the player should stay on its floor");
		check(stuck > 0, "keeping the gravity should have been the sticky frames' doing");
		checkServerAgrees(context, server, topFrame, 2);
		command(server, "gamemode creative @p");
		command(server, "execute as @p run oc tp cradle top");
		settle(context, connection);
	}

	/**
	 * Flying low over an edge (asked for on 2026-12-02; on 2026-12-07 with the roll by where the player is):
	 * the view does not pitch or turn at all, and the player flies on straight where they look; looking along
	 * the edge, only the view's roll turns, by where they are, as they go over it.
	 */
	private static void checkFlyingOverAnEdge(ClientGameTestContext context, TestServerContext server, TestServerConnection connection, BodySpec home) {
		int r = home.halfWidth();
		Frame topFrame = home.frame(CubeFace.POS_Y), east = home.frame(CubeFace.POS_X);
		org.joml.Vector3d start = topFrame.transform().bodyToPlot(new org.joml.Vector3d(r - 12.5, r + 4, 30.5), new org.joml.Vector3d());
		org.joml.Vector3d way = topFrame.transform().directionToPlot(new org.joml.Vector3d(1, 0, 0), new org.joml.Vector3d());
		command(server, "gamemode creative @p");
		server.runOnServer(OuterCraftClientGameTest::letPlayerHover);
		teleport(server, start.x, start.y, start.z, lookYaw(way), 0);
		settle(context, connection);

		// The view's forward and up, and the way the player moves, physically (in the body's axes).
		java.util.function.Function<net.minecraft.client.Minecraft, double[]> view = mc -> {
			Frame frame = Universe.layout().frameAt(mc.player.getX(), mc.player.getY(), mc.player.getZ());
			org.joml.Quaternionf rotation = mc.gameRenderer.mainCamera().rotation();
			org.joml.Vector3f forward = rotation.transform(new org.joml.Vector3f(0, 0, -1)), up = rotation.transform(new org.joml.Vector3f(0, 1, 0));
			org.joml.Vector3d f = frame.transform().directionToBody(new org.joml.Vector3d(forward.x, forward.y, forward.z), new org.joml.Vector3d());
			org.joml.Vector3d u = frame.transform().directionToBody(new org.joml.Vector3d(up.x, up.y, up.z), new org.joml.Vector3d());
			net.minecraft.world.phys.Vec3 v = mc.player.getDeltaMovement();
			org.joml.Vector3d m = frame.transform().directionToBody(new org.joml.Vector3d(v.x, v.y, v.z), new org.joml.Vector3d());
			return new double[] {f.x, f.y, f.z, u.x, u.y, u.z, m.x, m.y, m.z, frame.id() == east.id() ? 1 : 0};
		};
		double[] first = context.computeOnClient(view::apply);
		double worstForward = 0, worstUp = 0, worstHeading = 0;
		int onEast = 0;
		context.getInput().holdKey(options -> options.keyUp);

		for (int tick = 0; tick < 120 && onEast < 20; tick++) {
			context.waitTick();
			double[] now = context.computeOnClient(view::apply);
			worstForward = Math.max(worstForward, angle(first, 0, now, 0));
			worstUp = Math.max(worstUp, angle(first, 3, now, 3));

			if (Math.sqrt(now[6] * now[6] + now[7] * now[7] + now[8] * now[8]) > 0.2) {
				worstHeading = Math.max(worstHeading, angle(first, 0, now, 6));
			}

			onEast = now[9] > 0 ? onEast + 1 : 0;
		}

		context.getInput().releaseKey(options -> options.keyUp);
		boolean held = context.computeOnClient(mc -> dev.outercraft.client.view.PlayerOrientation.heldOverEdge());
		OuterCraft.LOGGER.info("Flying over an edge: on the east face {} ticks; the view turned at most {} degrees (its up {}), moving at most {} off where it looks; held {}", onEast,
				worstForward, worstUp, worstHeading, held);
		check(onEast >= 20, "the player should fly on over the edge onto the east face");
		check(worstForward < 1.5 && worstUp < 1.5, "flying over an edge the view should not turn at all: " + worstForward + " and its up " + worstUp);
		check(worstHeading < 5, "flying over an edge the player should fly on straight where they look: " + worstHeading);
		check(held, "past the edge the view should still be held as it was");

		// Turning the view themselves, the player levels it.
		for (int tick = 0; tick < 60 && !context.computeOnClient(mc -> dev.outercraft.client.view.PlayerOrientation.isUpright()); tick++) {
			context.runOnClient(mc -> mc.player.setYRot(mc.player.getYRot() + 3));
			context.waitTick();
		}

		boolean levelled = context.computeOnClient(mc -> dev.outercraft.client.view.PlayerOrientation.isUpright());
		OuterCraft.LOGGER.info("Turning the held view: level again {}", levelled);
		check(levelled, "turning the view should level it again");

		// Flying sideways over the edge, looking along it: it stays looking where it looked, and its roll
		// follows where the player is over the 2 blocks round the edge (as fast as they go over it), level with
		// the east face once past.
		org.joml.Vector3d along = topFrame.transform().directionToPlot(new org.joml.Vector3d(0, 0, 1), new org.joml.Vector3d());
		org.joml.Vector3d facing = new org.joml.Vector3d(-way.z, 0, way.x);
		teleport(server, start.x, start.y, start.z, lookYaw(facing), 0);
		settle(context, connection);
		double[] sideways = context.computeOnClient(view::apply);
		double worstAim = 0, worstStep = 0, crossedAt = -1;
		double[] last = sideways;
		int upright = -1;
		context.getInput().holdKey(options -> options.keyLeft);

		for (int tick = 0; tick < 160 && upright < 0; tick++) {
			context.waitTick();
			double[] now = context.computeOnClient(view::apply);
			worstAim = Math.max(worstAim, angle(sideways, 0, now, 0));
			worstStep = Math.max(worstStep, angle(last, 3, now, 3));
			last = now;

			if (now[9] > 0 && crossedAt < 0) {
				crossedAt = tick;
			}

			if (crossedAt >= 0 && context.computeOnClient(mc -> dev.outercraft.client.view.PlayerOrientation.isUpright())) {
				upright = tick;
			}
		}

		context.getInput().releaseKey(options -> options.keyLeft);
		double[] end = context.computeOnClient(view::apply);
		// Its up, physically, against the east face's up (the body's +x).
		double offLevel = Math.toDegrees(Math.acos(Math.clamp(end[3], -1, 1)));
		OuterCraft.LOGGER.info("Flying sideways over an edge looking along it (facing {}): crossed at tick {}, upright at {}; the aim moved at most {} degrees, the up at most {} in a tick; "
				+ "{} degrees off level after", along, crossedAt, upright, worstAim, worstStep, offLevel);
		check(crossedAt >= 0, "strafing, the player should fly over the edge onto the east face");
		check(upright >= 0 && upright - crossedAt <= 20, "past the edge the view should be level with the east face within a second, took " + (upright - crossedAt) + " ticks");
		check(worstAim < 2, "rolling, the view should keep looking where it looked: moved " + worstAim + " degrees");
		// (A quarter turn over some 3 ticks: 31 to 42 degrees in its biggest, more when a tick runs late; at once would be 90.)
		check(worstStep < 75, "the view should roll over the edge by where the player is, not at once: " + worstStep + " degrees in a tick");
		check(offLevel < 2, "rolled level, the view's up should be the east face's: " + offLevel + " degrees off");
		server.runOnServer(OuterCraftClientGameTest::stopFlying);
		context.waitFor(mc -> mc.player.onGround(), 200);
		server.runOnServer(OuterCraftClientGameTest::letPlayerHover);
	}

	/** The angle in degrees between two directions kept as three numbers each, from the given places in two arrays. */
	private static double angle(double[] a, int at, double[] b, int bt) {
		double dot = a[at] * b[bt] + a[at + 1] * b[bt + 1] + a[at + 2] * b[bt + 2];
		double la = Math.sqrt(a[at] * a[at] + a[at + 1] * a[at + 1] + a[at + 2] * a[at + 2]), lb = Math.sqrt(b[bt] * b[bt] + b[bt + 1] * b[bt + 1] + b[bt + 2] * b[bt + 2]);
		return Math.toDegrees(Math.acos(Math.clamp(dot / (la * lb), -1, 1)));
	}

	private static boolean isInOnClient(ClientGameTestContext context, Frame frame) {
		return context.computeOnClient(mc -> isIn(mc.player.getX(), mc.player.getY(), mc.player.getZ(), frame));
	}

	private static void stopFlying(MinecraftServer server) {
		ServerPlayer player = server.getPlayerList().getPlayers().get(0);
		player.getAbilities().flying = false;
		player.onUpdateAbilities();
	}

	static void letPlayerHover(MinecraftServer server) {
		ServerPlayer player = server.getPlayerList().getPlayers().get(0);
		player.getAbilities().mayfly = true;
		player.getAbilities().flying = true;
		player.onUpdateAbilities();
	}

	/** Checks the real generated world against the design, on the server thread. */
	private static void checkUniverse(MinecraftServer server) {
		ServerLevel level = server.overworld();
		check(level.getChunkSource().getGenerator() instanceof UniverseChunkGenerator, "world is not using the universe generator");
		check(level.getMinY() == dev.outercraft.universe.Universe.layout().geometry().minY(), "dimension bottom is " + level.getMinY() + ", expected " + dev.outercraft.universe.Universe.layout().geometry().minY());
		check(level.getMinY() + level.getHeight() == dev.outercraft.universe.Universe.layout().geometry().maxY(), "dimension top is " + (level.getMinY() + level.getHeight()) + ", expected " + dev.outercraft.universe.Universe.layout().geometry().maxY());

		Universe universe = dev.outercraft.universe.UniverseDimension.universe(level);
		BodySpec home = universe.home();
		int r = home.halfWidth();

		// New players must start on the home planet's top face.
		BlockPos spawn = server.getRespawnData().pos();
		FaceTransform top = home.faceTransform(CubeFace.POS_Y);
		check(Math.abs(spawn.getX() - top.originX()) < r && Math.abs(spawn.getZ() - top.originZ()) < r, "world spawn " + spawn + " is not on the home planet's top face");
		check(level.getBlockState(spawn.below()).isCollisionShapeFullBlock(level, spawn.below()), "world spawn " + spawn + " is not on solid ground");
	}

	/**
	 * Checks the bodies' generated ground against the design, one body at a time. Looking at a far-away
	 * block makes the game generate that chunk and a wide ring of neighbors around it, so this waits
	 * between bodies to let the server unload them again; checking every body in one go once filled the
	 * memory.
	 */
	private static void checkBodies(ClientGameTestContext context, TestServerContext server, boolean all) {
		Universe universe = server.computeOnServer(s -> dev.outercraft.universe.UniverseDimension.universe(s.overworld()));

		for (BodySpec body : universe.bodies().stream().filter(BodySpec::hasSurface).limit(all ? Long.MAX_VALUE : 1).toList()) {
			server.runOnServer(s -> checkBody(s.overworld(), body));
			context.waitTicks(40);
		}
	}

	private static void checkBody(ServerLevel level, BodySpec body) {
		{
			PlanetTerrain terrain = PlanetTerrain.of(body);
			int half = body.halfWidth();

			for (CubeFace face : CubeFace.values()) {
				FaceTransform t = body.faceTransform(face);

				// The hollow core, seen from every face (6d: open, no longer bedrock).
				BlockState coreState = level.getBlockState(new BlockPos(t.originX(), t.originY() + 2, t.originZ()));
				check(coreState.isAir() || dev.outercraft.universe.EndPortalCore.holdsIt(body), body.name() + " " + face + " core should be hollow, is " + coreState);

				// Solid ground or lake bed at the middle of the face (unless a cave, or a gas giant's hole,
				// comes up right there), with nothing solid above it but what the game's own features
				// stand up (plants and snow, tree trunks, ice spikes and icebergs, the mossy boulders of old
				// taiga), a frozen sea's ice or a frozen world's shards.
				int ground = terrain.groundOffset(face, 0, 0);
				BlockPos groundTop = new BlockPos(t.originX(), PlotLayout.SURFACE_Y + ground - 1, t.originZ());
				BlockState surface = level.getBlockState(groundTop);
				boolean caveMouth = generatedAt(level, groundTop).isAir();
				check(surface.isCollisionShapeFullBlock(level, groundTop) || surface.is(Blocks.ICE) || caveMouth, body.name() + " " + face + " surface is " + surface);
				BlockState above = level.getBlockState(groundTop.above());
				boolean feature = above.is(net.minecraft.tags.BlockTags.LOGS) || above.is(net.minecraft.tags.BlockTags.ICE) || above.is(Blocks.SNOW_BLOCK) || above.is(Blocks.MOSSY_COBBLESTONE)
						|| above.is(Blocks.OBSIDIAN) || above.is(Blocks.CRYING_OBSIDIAN);
				// A biome mod's biome (see ModdedBiomes) brings its own features: shrubs of leaves, boulders.
				String biomeName = level.getBiome(groundTop.above()).getRegisteredName();
				feature |= !biomeName.startsWith("minecraft:") && !biomeName.startsWith(dev.outercraft.OuterCraft.MOD_ID + ":");
				check(!above.isCollisionShapeFullBlock(level, groundTop.above()) || feature, body.name() + " " + face + " has " + above + " above the ground, in "
						+ level.getBiome(groundTop.above()).getRegisteredName());
			}

			// Around a cube edge and a corner, every block of the planet must appear in exactly one
			// face's map (its owner's) and be air in the other five.
			int[][] corners = {{half - 1, half - 1, 5}, {half - 1, 7, -half}, {-half, half - 1, half - 1}};

			for (int[] c : corners) {
				for (int dx = -3; dx <= 1; dx++) {
					for (int dy = -3; dy <= 1; dy++) {
						for (int dz = -1; dz <= 1; dz++) {
							checkCellStoredOnce(level, body, terrain, c[0] + dx, c[1] + dy, c[2] + dz);
						}
					}
				}
			}
		}
	}

	private static void checkCellStoredOnce(ServerLevel level, BodySpec body, PlanetTerrain terrain, int bx, int by, int bz) {
		CubeFace owner = CubeFace.ownerOfCell(bx, by, bz);
		int half = body.halfWidth();
		boolean insideCube = Math.max(Math.abs(bx + 0.5), Math.max(Math.abs(by + 0.5), Math.abs(bz + 0.5))) < half;
		int solidCopies = 0;

		for (CubeFace face : CubeFace.values()) {
			FaceTransform t = body.faceTransform(face);
			Vector3i plot = t.bodyCellToPlot(bx, by, bz, new Vector3i());
			BlockState state = level.getBlockState(new BlockPos(plot.x, plot.y, plot.z));

			if (face != owner) {
				// A cell exactly on the boundary is kept in every face's map that ties for it (6d), as its owner's is.
				if (CubeFace.holds(face, bx + 0.5, by + 0.5, bz + 0.5)) {
					Vector3i own = body.faceTransform(owner).bodyCellToPlot(bx, by, bz, new Vector3i());
					// This check makes chunks within one call, so their shared cells are put in step here, as loading them does a tick later.
					dev.outercraft.universe.SharedCells.inStep(level, new net.minecraft.world.level.ChunkPos(own.x >> 4, own.z >> 4));
					state = level.getBlockState(new BlockPos(plot.x, plot.y, plot.z));
					BlockState owned = level.getBlockState(new BlockPos(own.x, own.y, own.z));
					check(state.isAir() == owned.isAir() && state.getBlock() == owned.getBlock(), body.name() + " cell " + bx + "," + by + "," + bz + " on a boundary is "
							+ owned + " in " + owner + "'s map but " + state + " in " + face + "'s");
					continue;
				}

				check(state.isAir(), body.name() + " cell " + bx + "," + by + "," + bz + " belongs to " + owner + " but " + face + "'s map has " + state);
			} else if (!state.isAir()) {
				solidCopies++;
			}
		}

		// Never in more than one map; and where the generator made ground or water, it is there.
		check(solidCopies <= 1, body.name() + " cell " + bx + "," + by + "," + bz + " found in " + solidCopies + " maps");

		if (insideCube && solidCopies == 0) {
			Vector3i plot = body.faceTransform(owner).bodyCellToPlot(bx, by, bz, new Vector3i());
			BlockState generated = generatedAt(level, new BlockPos(plot.x, plot.y, plot.z));
			check(generated.isAir() || generated.is(Blocks.LAVA), body.name() + " cell " + bx + "," + by + "," + bz + " inside the cube is missing (should be " + generated + ")");
		}
	}

	/** What the generator itself put at a place, before biome decoration. */
	private static BlockState generatedAt(ServerLevel level, BlockPos pos) {
		return level.getChunkSource().getGenerator().getBaseColumn(pos.getX(), pos.getZ(), level, level.getChunkSource().randomState()).getBlock(pos.getY());
	}

	private static void expect(ServerLevel level, int x, int y, int z, Block block, BodySpec body, CubeFace face, String what) {
		BlockState state = level.getBlockState(new BlockPos(x, y, z));
		check(state.is(block), body.name() + " " + face + " " + what + " at " + x + " " + y + " " + z + " is " + state);
	}

	/**
	 * Runs a command on the server, its numbers written out in full: Java writes doubles of 10 million and up with an
	 * exponent ("2.1170369E7"), which the game's commands do not read, and since Phase 7c.4 home is 21 million blocks out.
	 */
	static void command(TestServerContext server, String command) {
		server.runCommand(java.util.regex.Pattern.compile("-?\\d+(\\.\\d+)?[Ee][-+]?\\d+").matcher(command)
				.replaceAll(m -> new java.math.BigDecimal(m.group()).toPlainString()));
	}

	static void check(boolean condition, String message) {
		if (!condition) {
			throw new AssertionError(message);
		}
	}
}
