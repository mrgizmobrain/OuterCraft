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
	private static final String[] SECTIONS = {"faces", "edges", "space", "system", "day", "eclipses", "fixes", "survival", "planets", "performance", "moon", "sizes", "memory", "bigworld"};

	/** Sections too slow for every run: only when asked for by name. */
	private static final java.util.Set<String> ONLY_WHEN_ASKED = java.util.Set.of("bigworld");

	private static final java.util.Set<String> CHOSEN = java.util.Arrays.stream(System.getProperty("outercraft.tests", "").split(","))
			.map(String::trim).filter(s -> !s.isEmpty()).collect(java.util.stream.Collectors.toSet());

	private static boolean wanted(String section) {
		return CHOSEN.isEmpty() ? !ONLY_WHEN_ASKED.contains(section) : CHOSEN.contains(section);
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
			server.runCommand("gamerule advance_time false");
			server.runCommand("execute as @p at @s run oc time until noon");
			connection.waitForChunksRender();
			server.runOnServer(OuterCraftClientGameTest::checkUniverse);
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
					server.runCommand("execute as @p run oc tp cradle " + face.friendlyName());
					server.runCommand("execute as @p at @s run oc time until noon");
					settle(context, connection);
					context.takeScreenshot("phase1-cradle-" + face.friendlyName());
				}
			}

			if (wanted("edges")) {
				checkNeighboringFaceChunksArrive(context, server, connection, universe.home());
				checkBuildingAcrossAnEdge(context, server, connection, universe.home());
				server.runCommand("execute as @p run oc tp cradle top");
				checkWalkingOverAnEdge(context, server, connection, universe.home());
				checkDiggingDownIntoAnEdge(context, server, connection, universe.home());
			}

			if (wanted("space")) {
				checkSpaceFlight(context, server);
				server.runOnServer(OuterCraftClientGameTest::letPlayerHover);
				checkBodiesAreVisibleFromSpace(context, server, connection);
			}

			if (wanted("system")) {
				checkTheSolarSystem(context, server, connection);
			}

			if (wanted("day")) {
				checkDayAndNight(context, server, connection);
			}

			if (wanted("eclipses")) {
				checkEclipses(context, server, connection);
			}

			if (wanted("fixes")) {
				checkQuickFixes(context, server, connection);
			}

			if (wanted("survival")) {
				checkSurvivingSpace(context, server, connection);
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
			}
		}

		if (wanted("sizes")) {
			checkWorldSizes(context);
		}

		if (wanted("bigworld")) {
			checkBiggestWorld(context);
		}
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

			// Generating this much takes a while; watch it rather than wait for it to finish.
			for (int second = 10; second <= 90; second += 10) {
				context.waitTicks(200);
				OuterCraft.LOGGER.info("  {} s on Cradle: {}", second, memory(context, server));
			}

			server.runCommand("execute as @p run oc tp cradle east");

			for (int second = 10; second <= 40; second += 10) {
				context.waitTicks(200);
				OuterCraft.LOGGER.info("  {} s on Cradle's east face: {}", second, memory(context, server));
			}

			// Then round every body, as a player trying the world out would (this is how it first ran out).
			Universe universe = server.computeOnServer(s -> dev.outercraft.universe.UniverseDimension.universe(s.overworld()));

			for (BodySpec body : universe.bodies()) {
				if (body.hasSurface()) {
					server.runCommand("execute as @p run oc tp " + body.name().toLowerCase(java.util.Locale.ROOT) + " top");
					context.waitTicks(400);
					OuterCraft.LOGGER.info("  20 s on {}: {}", body.name(), memory(context, server));
				}
			}
		}

		Runtime rt = Runtime.getRuntime();
		OuterCraft.LOGGER.info("Left the 10x world: {} MB in use", (rt.totalMemory() - rt.freeMemory()) >> 20);
		context.runOnClient(mc -> {
			mc.options.renderDistance().set(distances[0]);
			mc.options.simulationDistance().set(distances[1]);
		});
	}

	/** Chunks the server and the client hold, and the memory in use once garbage is collected. */
	private static String memory(ClientGameTestContext context, TestServerContext server) {
		int client = context.computeOnClient(mc -> mc.level.getChunkSource().getLoadedChunksCount());
		return server.computeOnServer(s -> {
			System.gc();
			Runtime rt = Runtime.getRuntime();
			return s.overworld().getChunkSource().getLoadedChunksCount() + " server chunks, " + client + " client chunks, "
					+ ((rt.totalMemory() - rt.freeMemory()) >> 20) + " MB in use";
		});
	}

	/**
	 * Travelling round the whole system and coming home must not leave the chunks of everywhere visited
	 * loaded: after a while back on Cradle the server holds about what it held before setting out.
	 */
	private static void checkMemoryAfterTravelling(ClientGameTestContext context, TestServerContext server, TestServerConnection connection, Universe universe) {
		server.runOnServer(OuterCraftClientGameTest::letPlayerHover);
		server.runCommand("execute as @p run oc tp cradle top");
		settle(context, connection);
		context.waitTicks(200);
		int before = server.computeOnServer(s -> s.overworld().getChunkSource().getLoadedChunksCount());
		OuterCraft.LOGGER.info("Before travelling: {}", memory(context, server));

		for (int round = 0; round < 2; round++) {
			for (BodySpec body : universe.bodies()) {
				String where = body.hasSurface() ? body.name().toLowerCase(java.util.Locale.ROOT) + (round == 0 ? " top" : " east") : body.name().toLowerCase(java.util.Locale.ROOT) + " space";
				server.runCommand("execute as @p run oc tp " + where);
				if (body.hasSurface()) {
					settle(context, connection);
				}

				context.waitTicks(40);
				OuterCraft.LOGGER.info("  at {}: {}", where, memory(context, server));
			}
		}

		server.runCommand("execute as @p run oc tp cradle top");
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
		for (double scale : new double[] {0.25, 4}) {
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

					server.runCommand("execute as @p run oc tp " + body.name().toLowerCase(java.util.Locale.ROOT) + " top");
					settle(context, connection);
					Frame top = body.frame(CubeFace.POS_Y);
					String where = context.computeOnClient(mc -> describe(mc.player.getX(), mc.player.getY(), mc.player.getZ(), mc.player.onGround()));
					OuterCraft.LOGGER.info("  On {} ({} blocks across): {}", body.name(), 2 * body.halfWidth(), where);
					check(context.computeOnClient(mc -> isIn(mc.player.getX(), mc.player.getZ(), top)), "should be on " + body.name() + "'s top face: " + where);
				}

				server.runCommand("execute as @p run oc tp cradle top");
				server.runCommand("execute as @p at @s run oc time until noon");
				settle(context, connection);
				server.runCommand("execute as @p at @s run tp @s ~ ~40 ~ 30 20");
				settle(context, connection);
				context.takeScreenshot("phase6c-cradle-at-" + scale + "x");
			}
		}
	}

	/**
	 * Phase 2a: standing near a cube edge, the client must hold the neighboring face's real chunks
	 * (which live thousands of blocks away), and must let go of them after walking away.
	 */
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
		PlanetTerrain terrain = PlanetTerrain.of(home);

		for (int[] spot : new int[][] {{-r + 6, 3}, {-r + 10, -3}}) {
			int groundY = PlotLayout.SURFACE_Y + terrain.groundOffset(CubeFace.POS_X, spot[0], spot[1]);
			server.runCommand("summon minecraft:pig " + (east.originX() + spot[0] + 0.5) + " " + groundY + " " + (east.originZ() + spot[1] + 0.5) + " {NoAI:1b}");
		}

		// Hover high above the edge (still the top face's territory, which leans out at 45 degrees) and
		// look down: the east face should hang below the top face as a cliff, pigs and gold block included.
		// (Standing on the ground near the edge switched creative flight off.)
		server.runOnServer(OuterCraftClientGameTest::letPlayerHover);
		teleport(server, top.originX() + r + 14, PlotLayout.SURFACE_Y + 22, top.originZ() + 0.5, 90, 62);
		settle(context, connection);
		context.waitTicks(120);
		context.takeScreenshot("phase2-looking-back-at-the-east-edge");
		// The east face's blocks must have been built into the top face's terrain (the cliff), and the row of
		// blocks right on the edge must show their tops on both sides.
		long[] seam = context.computeOnClient(mc -> new long[] {dev.outercraft.client.render.seam.SeamMeshing.foreignBlocksBuilt.sum(),
				dev.outercraft.client.render.seam.SeamMeshing.foreignQuadsBuilt.sum(), dev.outercraft.client.render.seam.SeamMeshing.edgeSidesReplaced.sum()});
		OuterCraft.LOGGER.info("Built into the terrain of other faces so far: {} blocks, {} quads; edge sides drawn as tops: {}", seam[0], seam[1], seam[2]);
		check(seam[1] > 1000 && seam[2] > 100, "neighboring faces are not being built into the terrain");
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
		server.runCommand("kill @e[type=minecraft:pig]");

		// A block change over there must reach the client too.
		server.runOnServer(s -> s.overworld().setBlockAndUpdate(eastEdgeBlock, Blocks.GOLD_BLOCK.defaultBlockState()));
		context.waitFor(mc -> mc.level.getBlockState(eastEdgeBlock).is(Blocks.GOLD_BLOCK), 200);

		server.runCommand("execute as @p run oc tp cradle top");
		context.waitFor(mc -> mc.level.getChunkSource().getChunk(chunkX, chunkZ, false) == null, 400);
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
		server.runCommand("item replace entity @p weapon.mainhand with minecraft:stone");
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
		server.runCommand("item replace entity @p weapon.mainhand with minecraft:air");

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
		context.waitFor(mc -> PlotLayout.faceAt(mc.player.getBlockX()) == CubeFace.POS_X, 100);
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
		server.runCommand("execute as @p at @s run tp @s ~ ~3 ~4 100 35");
		settle(context, connection);
		context.waitTicks(100);
		context.takeScreenshot("phase2-on-east-looking-back-at-top");

		// Mobs cross too: a pig dropped just past the top face's east edge must be moved to the east face.
		server.runCommand("summon minecraft:pig " + (top.originX() + r + 1.5) + " " + PlotLayout.SURFACE_Y + " " + (top.originZ() + 8.5));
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
	 * Digging straight down near the top face's east edge, one block at a time, as a player would. The
	 * shaft runs on into the east face's share of the planet, where it is a one-block tunnel lying on its
	 * side. Standing on the first block past the edge (a block of the east face), the player must stay
	 * put, upright on the top face, rather than flip back and forth; once that block is dug out there is
	 * room to lie in the tunnel, and they must cross and end up crawling, and stay crawling.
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
		server.runCommand("gamemode creative @p");
		org.joml.Vector3d start = topFrame.transform().bodyToPlot(new org.joml.Vector3d(bx + 0.5, bx + 3, 0.5), new org.joml.Vector3d());
		launch(server, start.x, start.y, start.z, 0, 0, 0);
		server.runCommand("execute as @p at @s run tp @s ~ ~ ~ 0 90");
		// (Give the teleport a moment to arrive before waiting to land.)
		context.waitTicks(5);
		context.waitFor(mc -> mc.player.onGround() && isIn(mc.player.getX(), mc.player.getZ(), topFrame), 100);
		long crossingsBefore = dev.outercraft.client.handoff.ClientHandoff.lastCrossingMillis;
		boolean stayed = true;

		for (int i = 0; i < 8; i++) {
			context.waitTicks(5);
			stayed &= context.computeOnClient(mc -> isIn(mc.player.getX(), mc.player.getZ(), topFrame) && mc.player.onGround() && !mc.player.isInWall());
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
				return PlotLayout.faceAt(hit.getBlockPos().getX()).friendlyName() + " " + mc.level.getBlockState(hit.getBlockPos());
			}

			return "nothing";
		});
		OuterCraft.LOGGER.info("Digging down: aimed at {}", target);
		Vector3i under = home.faceTransform(CubeFace.POS_X).bodyCellToPlot(bx, bx - 1, 0, new Vector3i());
		context.waitFor(mc -> isIn(mc.player.getX(), mc.player.getZ(), east), 100);
		check(server.computeOnServer(s -> s.overworld().getBlockState(new BlockPos(under.x, under.y, under.z)).isAir()), "the block underfoot should have been dug out");
		context.waitTicks(10);
		long crossed = dev.outercraft.client.handoff.ClientHandoff.lastCrossingMillis;
		boolean lying = true;

		for (int i = 0; i < 8; i++) {
			context.waitTicks(5);
			lying &= context.computeOnClient(mc -> isIn(mc.player.getX(), mc.player.getZ(), east) && mc.player.getPose() == net.minecraft.world.entity.Pose.SWIMMING
					&& !mc.player.isInWall());
		}

		String client = context.computeOnClient(mc -> mc.player.getPose() + (mc.player.isInWall() ? " in the wall" : " free") + " at " + bodyPosition(mc, east));
		String onServer = server.computeOnServer(s -> {
			ServerPlayer p = s.getPlayerList().getPlayers().get(0);
			return p.getPose() + (p.isInWall() ? " in the wall" : " free");
		});
		OuterCraft.LOGGER.info("After digging into the east face's share: client {} | server {} | stayed crawling: {}", client, onServer, lying);
		check(lying && dev.outercraft.client.handoff.ClientHandoff.lastCrossingMillis == crossed, "the player should cross once and stay crawling in the tunnel: " + client);
		check(onServer.startsWith("SWIMMING free"), "the server should have the player crawling too: " + onServer);
		context.takeScreenshot("phase6b-crawling-after-digging-down-into-an-edge");

		// Crawling back the way they came, over the boundary: they stand up in the upright shaft, drop
		// straight back down into the tunnel and lie there again.
		org.joml.Vector3d towardTop = east.transform().directionToPlot(new org.joml.Vector3d(0, 1, 0), new org.joml.Vector3d());
		server.runCommand("execute as @p at @s run tp @s ~ ~ ~ " + dev.outercraft.handoff.Handoff.yawOf(towardTop) + " 0");
		context.waitTicks(5);
		context.getInput().holdKey(options -> options.keyUp);
		boolean stoodUp = false, lyingAgain = false;
		String inShaft = "never";

		for (int tick = 0; tick < 80 && !lyingAgain; tick++) {
			context.waitTick();
			String state = context.computeOnClient(mc -> (isIn(mc.player.getX(), mc.player.getZ(), topFrame) ? "top " : isIn(mc.player.getX(), mc.player.getZ(), east) ? "east " : "? ")
					+ mc.player.getPose() + (mc.player.isInWall() ? " in the wall" : ""));

			if (state.equals("top STANDING")) {
				stoodUp = true;
				inShaft = context.computeOnClient(mc -> bodyPosition(mc, topFrame));
			}

			lyingAgain = stoodUp && state.equals("east SWIMMING");
		}

		context.getInput().releaseKey(options -> options.keyUp);
		context.waitTicks(10);
		long settled = dev.outercraft.client.handoff.ClientHandoff.lastCrossingMillis;
		context.waitTicks(30);
		String after = context.computeOnClient(mc -> (isIn(mc.player.getX(), mc.player.getZ(), east) ? "east " : "elsewhere ") + mc.player.getPose()
				+ (mc.player.isInWall() ? " in the wall" : " free") + " at " + bodyPosition(mc, east));
		OuterCraft.LOGGER.info("Crawling back over the boundary: stood up in the shaft {} (at {}), then lay in the tunnel again {}: {}", stoodUp, inShaft, lyingAgain, after);
		check(stoodUp, "crawling back over the boundary should stand the player up in the shaft");
		check(lyingAgain && after.startsWith("east SWIMMING free") && dev.outercraft.client.handoff.ClientHandoff.lastCrossingMillis == settled,
				"after standing up in the shaft the player should drop back into the tunnel and stay there: " + after);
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
		server.runCommand("execute as @p run oc orbit pebble");
		context.waitFor(mc -> isIn(mc.player.getX(), mc.player.getZ(), space), 200);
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
		server.runCommand("item replace entity @p armor.chest with minecraft:elytra");
		server.runCommand("item replace entity @p weapon.mainhand with minecraft:firework_rocket");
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
		server.runCommand("clear @p");

		// Falling in: start just outside the ceiling on the home planet's east side (in space's fixed
		// axes), moving inwards. The planet turns, so which face is below depends on the moment; passing
		// the ceiling must put the player in that face's map, at the same place, still falling.
		BodySpec home = Universe.layout().home();
		FaceTransform homeSpace = home.spaceTransform();
		launch(server, homeSpace.originX() + home.ceilingRadius() + 40, homeSpace.originY() + 20, homeSpace.originZ() - 30, -1, 0, 0);
		context.waitFor(mc -> {
			Frame f = Universe.layout().frameAt(mc.player.getX(), mc.player.getZ());
			return f != null && f.body().index() == home.index() && !f.isSpace();
		}, 200);
		Frame landedIn = context.computeOnClient(mc -> Universe.layout().frameAt(mc.player.getX(), mc.player.getZ()));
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
		context.waitFor(mc -> isIn(mc.player.getX(), mc.player.getZ(), home.spaceFrame()), 200);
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
		server.runCommand("execute as @p run oc orbit cradle 40");
		context.waitFor(mc -> isIn(mc.player.getX(), mc.player.getZ(), home.spaceFrame()) && mc.player.getDeltaMovement().length() > 0.5, 200);
		context.waitTicks(60);
		double uprightInOrbit = cameraUpAwayFromCenter(context, homeSpace);
		check(uprightInOrbit > 0.999, "in orbit of the home planet the camera's up should point away from it, alignment " + uprightInOrbit);
		// Tip the view well down so the screenshot shows the planet (from here it is over 60 degrees below
		// the horizon) as well as some of the way ahead.
		context.runOnClient(mc -> mc.player.setXRot(58));
		context.waitTicks(5);
		context.takeScreenshot("phase4-in-orbit-looking-ahead");

		// Back on the ground the tilt must be gone altogether.
		server.runCommand("execute as @p run oc tp cradle top");
		context.waitFor(mc -> isIn(mc.player.getX(), mc.player.getZ(), top) && mc.player.onGround(), 200);
		context.waitTicks(40);
		check(context.computeOnClient(mc -> dev.outercraft.client.view.PlayerOrientation.isUpright()), "the player should be upright again after landing");

		// Creative flight in space follows the view, even under the planet, where the player's own up is
		// the map's down: forward goes where the camera faces, jump goes toward the camera's up.
		server.runOnServer(OuterCraftClientGameTest::letPlayerHover);
		teleport(server, homeSpace.originX() + 0.5, homeSpace.originY() - home.ceilingRadius() - 150, homeSpace.originZ() + 0.5, 0, 0);
		context.waitFor(mc -> isIn(mc.player.getX(), mc.player.getZ(), home.spaceFrame()), 200);
		context.waitTicks(60);
		checkFlyingFollowsTheView(context, options -> options.keyUp, false, "forward");
		checkFlyingFollowsTheView(context, options -> options.keyJump, true, "up");
		checkFlyingFollowsTheView(context, options -> options.keyLeft, false, "left");
		server.runCommand("execute as @p run oc tp cradle top");
		context.waitFor(mc -> isIn(mc.player.getX(), mc.player.getZ(), top), 200);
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
	private static void aim(net.minecraft.client.Minecraft mc, net.minecraft.world.phys.Vec3 direction) {
		net.minecraft.world.phys.Vec3 local = dev.outercraft.client.view.PlayerOrientation.toLocal(direction);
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
		check(context.computeOnClient(mc -> dev.outercraft.client.render.DistantBodies.bodiesDrawn) == Universe.layout().bodies().size(), "not every body was drawn from space");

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
	private static void lookAtBodyFrom(ClientGameTestContext context, TestServerContext server, Frame frame, double x, double y, double z) {
		FaceTransform map = frame.transform();
		teleport(server, map.originX() + x, map.originY() + y, map.originZ() + z, 0, 0);
		context.waitFor(mc -> isIn(mc.player.getX(), mc.player.getZ(), frame), 200);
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
		context.waitFor(mc -> isIn(mc.player.getX(), mc.player.getZ(), pebble.spaceFrame()), 300);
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
		context.waitFor(mc -> isIn(mc.player.getX(), mc.player.getZ(), lantern.spaceFrame()), 300);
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
		context.waitFor(mc -> isIn(mc.player.getX(), mc.player.getZ(), cradle.spaceFrame()), 300);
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
		context.waitFor(mc -> isIn(mc.player.getX(), mc.player.getZ(), lantern.spaceFrame()), 200);
		context.waitTicks(20);
		server.runCommand("execute as @p at @s run summon minecraft:pig ~ ~ ~2");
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
		server.runCommand("execute as @p run oc tp cradle " + under.friendlyName());
		settle(context, connection);
		context.waitTicks(40);
		context.runOnClient(mc -> aimAtPebble(mc, cradle, pebble));
		context.waitTicks(10);
		closeUpScreenshot(context, "phase5-pebble-in-cradles-sky");
		check(context.computeOnClient(mc -> dev.outercraft.client.render.DistantBodies.bodiesDrawn) == universe.bodies().size(), "every body should be drawn in Cradle's sky");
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
		measureFrames(context, connection, "middle of Cradle's top face");

		teleport(server, cradleTop.originX() + cradle.halfWidth() - 6.5, PlotLayout.SURFACE_Y + 4, cradleTop.originZ() + 0.5, -90, 25);
		measureFrames(context, connection, "near Cradle's east edge, looking over it");

		teleport(server, pebbleTop.originX() + 0.5, PlotLayout.SURFACE_Y + 4, pebbleTop.originZ() + 0.5, 0, 10);
		measureFrames(context, connection, "middle of Pebble's top face");

		// Walk off Pebble's top face onto its east face, measuring from just before the crossing.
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
			dev.outercraft.client.render.seam.SeamMeshing.viewNanos.set(0);
		});
		context.getInput().holdKey(options -> options.keyUp);
		context.waitFor(mc -> PlotLayout.faceAt(mc.player.getBlockX()) == CubeFace.POS_X, 100);
		context.waitTicks(60);
		context.getInput().releaseKey(options -> options.keyUp);
		OuterCraft.LOGGER.info("Performance, walking over an edge of Pebble (3 s from just before crossing): {}", (Object) context.computeOnClient(mc -> dev.outercraft.client.debug.FrameProbe.stats().toString()));
		OuterCraft.LOGGER.info("  crossed at {} (epoch ms)", (Object) context.computeOnClient(mc -> dev.outercraft.client.handoff.ClientHandoff.lastCrossingMillis));
		OuterCraft.LOGGER.info("  slowest frames: {}; re-sorting chunks took {} ms; sections built at once: {} taking {} ms; neighboring-face snapshots {} ms in all",
				context.computeOnClient(mc -> dev.outercraft.client.debug.FrameProbe.worst(5)),
				context.computeOnClient(mc -> dev.outercraft.client.handoff.ClientHandoff.lastChunkReorganizeNanos / 1e6),
				context.computeOnClient(mc -> dev.outercraft.client.render.seam.SeamMeshing.builtAtOnce.get()),
				context.computeOnClient(mc -> dev.outercraft.client.render.seam.SeamMeshing.buildAtOnceNanos.get() / 1e6),
				context.computeOnClient(mc -> dev.outercraft.client.render.seam.SeamMeshing.viewNanos.get() / 1e6));

		Runtime runtime = Runtime.getRuntime();
		OuterCraft.LOGGER.info("Memory: {} MB in use of {} MB allowed", (runtime.totalMemory() - runtime.freeMemory()) >> 20, runtime.maxMemory() >> 20);
		server.runOnServer(OuterCraftClientGameTest::letPlayerHover);
		context.runOnClient(mc -> {
			mc.options.framerateLimit().set(before[0]);
			mc.options.renderDistance().set(before[1]);
			mc.options.enableVsync().set(vsyncBefore);
			mc.options.inactivityFpsLimit().set(inactivityBefore);
		});
		context.waitTicks(40);
	}

	/** Lets a teleport settle and the surroundings load and draw, then logs frame times over five seconds. */
	private static void measureFrames(ClientGameTestContext context, TestServerConnection connection, String where) {
		// Time to load and draw the surroundings (waiting for every chunk to be drawn can take minutes at this distance).
		context.waitTicks(200);
		dev.outercraft.client.debug.FrameProbe.reset();
		context.waitTicks(100);
		OuterCraft.LOGGER.info("Performance, {}: {}", where, (Object) context.computeOnClient(mc -> dev.outercraft.client.debug.FrameProbe.stats().toString()));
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
		server.runCommand("execute as @p run oc tp cradle top");
		server.runCommand("execute as @p at @s run oc time until noon");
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
		server.runCommand("execute as @p at @s run oc time until sunset");
		context.waitTicks(10);
		context.runOnClient(mc -> {
			org.joml.Vector3f star = dev.outercraft.client.render.ClientSky.starDirection();
			aim(mc, new net.minecraft.world.phys.Vec3(star.x, 0.15, star.z).normalize());
		});
		context.waitTicks(5);
		context.takeScreenshot("phase5b-cradle-top-at-sunset-looking-at-the-star");

		// Midnight on the top face, which is noon on the bottom face, on the far side of the planet.
		server.runCommand("execute as @p at @s run oc time until midnight");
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
		server.runCommand("gamerule advance_time true");
		String atMidnight = trySleeping(server, bed);
		OuterCraft.LOGGER.info("Going to bed at midnight: {}", atMidnight);
		check(atMidnight.equals("asleep"), "the player should be able to sleep at midnight: " + atMidnight);
		context.waitFor(mc -> mc.player.isSleeping(), 40);
		context.waitFor(mc -> !mc.player.isSleeping(), 400);
		server.runCommand("gamerule advance_time false");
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
		server.runCommand("execute as @p at @s run fill ~1 ~ ~-1 ~4 ~2 ~1 minecraft:air");

		// Rain falls on planets only: not on the moon, not in space.
		server.runCommand("weather rain");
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
		server.runCommand("execute as @p run oc tp pebble top");
		settle(context, connection);
		float rainOnPebble = context.computeOnClient(mc -> mc.level.getRainLevel(1));
		OuterCraft.LOGGER.info("Rain seen on Cradle {}, on Pebble {}", rainOnCradle, rainOnPebble);
		check(rainOnCradle > 0.5 && rainOnPebble == 0, "rain should be seen on Cradle and not on Pebble");
		server.runCommand("weather clear");

		// Pebble seen through Cradle's air: half lit in a daylight sky (its dark half should fade into the
		// sky, not show black), and full at night.
		lookAtPebbleFromCradle(context, server, connection, true, 70, 110);
		closeUpScreenshot(context, "phase5b-half-pebble-in-the-day-sky");
		lookAtPebbleFromCradle(context, server, connection, false, 150, 180);
		closeUpScreenshot(context, "phase5b-full-pebble-at-night");

		// Leave the home face in daylight for whatever comes next.
		server.runCommand("execute as @p run oc tp cradle top");
		server.runCommand("execute as @p at @s run oc time until noon");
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
		server.runCommand("oc time skip " + (long) (central - 3000 - now));
		server.runCommand("execute as @p run oc tp cradle " + face.friendlyName() + " " + ((int) Math.floor(plot.x) - map.originX()) + " " + ((int) Math.floor(plot.z) - map.originZ()));
		server.runOnServer(OuterCraftClientGameTest::letPlayerHover);
		server.runCommand("execute as @p at @s run tp @s ~ ~20 ~");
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
		server.runCommand("oc time skip " + (long) Math.ceil(before[4] + 0.7 * (before[2] - before[4]) - clientTime(context)));
		context.waitTicks(5);
		context.runOnClient(mc -> {
			org.joml.Vector3f star = dev.outercraft.client.render.ClientSky.starDirection();
			aim(mc, new net.minecraft.world.phys.Vec3(star.x, star.y, star.z));
		});
		closeUpScreenshot(context, "phase6c-partial-solar-eclipse-close-up");

		server.runCommand("execute as @p at @s run oc eclipse until peak");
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
		server.runCommand("oc time skip " + (long) Math.ceil(lunar[0] - clientTime(context)));
		server.runCommand("execute as @p run oc tp cradle " + night.friendlyName());
		server.runOnServer(OuterCraftClientGameTest::letPlayerHover);
		server.runCommand("execute as @p at @s run tp @s ~ ~30 ~");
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
		server.runCommand("execute as @p run oc tp cradle top");
		server.runCommand("execute as @p at @s run oc time until noon");
		settle(context, connection);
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
			server.runCommand("oc time skip " + (long) found[0]);
		}

		server.runCommand("execute as @p run oc tp cradle " + face.friendlyName());
		// Above the treetops, so that the sky is clear.
		server.runOnServer(OuterCraftClientGameTest::letPlayerHover);
		server.runCommand("execute as @p at @s run tp @s ~ ~30 ~");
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
		Frame frame = Universe.layout().frameAt(mc.player.getX(), mc.player.getZ());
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
		server.runCommand("execute as @p run oc tp cradle top 20 -30");
		server.runCommand("execute as @p at @s run oc time until noon");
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
		server.runCommand("fill " + x + " " + (groundTop - 8) + " " + z + " " + x + " " + (groundTop + 30) + " " + z + " minecraft:air");
		teleport(server, x + 0.5, groundTop - 8, z + 0.5, 0, -90);
		// The shaft's opening is small and the chat sits over it; its text must not land on the pixels sampled.
		context.runOnClient(mc -> mc.gui.hud.getChat().clearMessages(false));
		context.waitTicks(10);
		connection.waitForChunksRender();
		context.waitTicks(10);
		java.nio.file.Path shaft = context.takeScreenshot("phase6a1-sky-up-a-shaft");
		int[] sky = skyColorAtTheCenter(shaft);
		OuterCraft.LOGGER.info("Looking up the shaft: color {} {} {}", sky[0], sky[1], sky[2]);
		check(sky[2] > sky[0] && sky[2] > sky[1], "up the shaft the sky should be blue, not the planet's colors: " + java.util.Arrays.toString(sky));

		// A pillar right at the build limit above the middle of the top face; a block higher up is refused.
		int pillarLy = (int) Math.floor(cradle.buildRadius()) - 2;
		int pillarY = top.originY() + pillarLy;
		server.runCommand("setblock " + top.originX() + " " + pillarY + " " + top.originZ() + " minecraft:stone");
		boolean refused = server.computeOnServer(s -> !s.overworld().setBlock(new BlockPos(top.originX(), pillarY + 4, top.originZ()), Blocks.STONE.defaultBlockState(), 3));
		check(refused, "a block above the build limit should be refused");
		server.runCommand("gamemode survival @p");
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
		server.runCommand("gamemode creative @p");
		server.runCommand("setblock " + top.originX() + " " + pillarY + " " + top.originZ() + " minecraft:air");

		// In space, coordinates are relative to the star.
		// (Nothing to wait for out there: space has no chunks to draw.)
		server.runOnServer(OuterCraftClientGameTest::letPlayerHover);
		server.runCommand("execute as @p run oc tp cradle space");
		context.waitFor(mc -> isIn(mc.player.getX(), mc.player.getZ(), cradle.spaceFrame()), 100);
		context.waitTicks(20);
		String inSpace = context.computeOnClient(mc -> String.join(" | ", dev.outercraft.client.debug.PositionReadout.lines()));
		OuterCraft.LOGGER.info("F3 in space: {}", inSpace);
		check(inSpace.contains("from Lantern (the star is 0, 0, 0)") && inSpace.contains("Near Cradle"), "F3 in space should give star-relative coordinates: " + inSpace);
		context.runOnClient(mc -> mc.debugEntries.toggleDebugOverlay());
		context.waitTicks(5);
		context.takeScreenshot("phase6a1-f3-in-space");
		context.runOnClient(mc -> mc.debugEntries.toggleDebugOverlay());
		server.runOnServer(OuterCraftClientGameTest::letPlayerHover);
		server.runCommand("execute as @p run oc tp cradle top");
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
			net.minecraft.world.item.ItemStack tier1 = craft(s, level, "C C", "CRC", "CBC", 'C', net.minecraft.world.item.Items.COPPER_INGOT, 1);
			net.minecraft.world.item.ItemStack tier2 = craft(s, level, "I I", "IRI", "IBI", 'I', net.minecraft.world.item.Items.IRON_INGOT, 2);
			net.minecraft.world.item.ItemStack tier3 = craft(s, level, "GZG", "GRG", "GBG", 'G', net.minecraft.world.item.Items.GOLD_INGOT, 3);
			net.minecraft.world.item.ItemStack wrongRocket = craft(s, level, "GZG", "GRG", "GBG", 'G', net.minecraft.world.item.Items.GOLD_INGOT, 1);
			net.minecraft.world.item.ItemStack used = tier3.copy();
			used.set(dev.outercraft.item.OuterCraftItems.FUEL, 10);
			var refuel = net.minecraft.world.item.crafting.CraftingInput.of(2, 2, java.util.List.of(used, new net.minecraft.world.item.ItemStack(net.minecraft.world.item.Items.GUNPOWDER),
					new net.minecraft.world.item.ItemStack(net.minecraft.world.item.Items.GUNPOWDER), new net.minecraft.world.item.ItemStack(net.minecraft.world.item.Items.GUNPOWDER)));
			net.minecraft.world.item.ItemStack refueled = s.getRecipeManager().getRecipeFor(net.minecraft.world.item.crafting.RecipeType.CRAFTING, refuel, level)
					.map(recipe -> recipe.value().assemble(refuel)).orElse(net.minecraft.world.item.ItemStack.EMPTY);
			java.util.function.ToIntFunction<net.minecraft.world.item.ItemStack> tier = stack -> stack.is(dev.outercraft.item.OuterCraftItems.THRUSTER)
					&& dev.outercraft.item.ThrusterItem.fuel(stack) == dev.outercraft.item.ThrusterItem.CAPACITY ? dev.outercraft.item.ThrusterItem.tier(stack) : 0;
			return new int[] {tier.applyAsInt(tier1), tier.applyAsInt(tier2), tier.applyAsInt(tier3), wrongRocket.isEmpty() ? 1 : 0, dev.outercraft.item.ThrusterItem.fuel(refueled)};
		});
		OuterCraft.LOGGER.info("Crafted full thrusters of tiers {}, {}, {}; the wrong rocket made nothing: {}; 10 fuel plus 3 gunpowder gives {}", crafted[0], crafted[1], crafted[2],
				crafted[3] == 1, crafted[4]);
		check(crafted[0] == 1 && crafted[1] == 2 && crafted[2] == 3 && crafted[3] == 1 && crafted[4] == 10 + 3 * dev.outercraft.item.ThrusterItem.FUEL_PER_GUNPOWDER,
				"thruster crafting is wrong: " + java.util.Arrays.toString(crafted));

		// In space, half a second of holding use adds ten ticks' worth of thrust and burns ten ticks of fuel.
		server.runCommand("gamemode survival @p");
		server.runCommand("effect give @p minecraft:water_breathing 600 0 true");
		server.runCommand("item replace entity @p weapon.mainhand with outercraft:thruster[outercraft:thrust=3,outercraft:fuel=600]");
		FaceTransform cradleSpace = cradle.spaceTransform();
		launch(server, cradleSpace.originX() + 0.5, cradleSpace.originY() + cradle.ceilingRadius() + 200, cradleSpace.originZ() + 0.5, 0, 0, 0);
		context.waitFor(mc -> isIn(mc.player.getX(), mc.player.getZ(), cradle.spaceFrame()), 100);
		context.waitTicks(10);
		double before = context.computeOnClient(mc -> mc.player.getDeltaMovement().length());
		holdThruster(context, 10);
		double after = context.computeOnClient(mc -> mc.player.getDeltaMovement().length());
		int fuelLeft = server.computeOnServer(s -> dev.outercraft.item.ThrusterItem.fuel(s.getPlayerList().getPlayers().get(0).getMainHandItem()));
		double expected = 10 * dev.outercraft.item.ThrusterItem.thrust(3);
		OuterCraft.LOGGER.info("Half a second of tier-3 thrust in space: speed {} -> {} (about {} expected), fuel left {}", before, after, expected, fuelLeft);
		check(Math.abs(after - before - expected) < 0.35, "half a second of tier-3 thrust should add about " + expected + ", added " + (after - before));
		int burned = dev.outercraft.item.ThrusterItem.CAPACITY - fuelLeft;
		check(burned >= 8 && burned <= 14, "half a second of thrust should burn about 10 ticks of fuel, burned " + burned);
		context.takeScreenshot("phase6b-thruster-in-space");

		// On the ground, tier III gives a big leap and a slow way down, but cannot lift you away:
		// it pushes a little less than the home planet's gravity pulls.
		FaceTransform top = cradle.faceTransform(CubeFace.POS_Y);
		server.runCommand("execute as @p run oc tp cradle top");
		settle(context, connection);
		server.runCommand("item replace entity @p weapon.mainhand with outercraft:thruster[outercraft:thrust=3,outercraft:fuel=600]");
		double[] here = context.computeOnClient(mc -> new double[] {mc.player.getX(), mc.player.getY(), mc.player.getZ()});
		// Open sky overhead (a tree there would stop the leap).
		int hx = (int) Math.floor(here[0]), hy = (int) Math.floor(here[1]), hz = (int) Math.floor(here[2]);
		server.runCommand("fill " + (hx - 2) + " " + hy + " " + (hz - 2) + " " + (hx + 2) + " " + (hy + 30) + " " + (hz + 2) + " minecraft:air");
		launch(server, here[0], here[1], here[2], 0, 0, 0);
		context.waitFor(mc -> mc.player.onGround(), 100);
		double groundY = context.computeOnClient(mc -> mc.player.getY());
		server.runCommand("execute as @p at @s run tp @s ~ ~ ~ 0 -90");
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
		boolean backDown = context.computeOnClient(mc -> mc.player.onGround() && isIn(mc.player.getX(), mc.player.getZ(), cradle.frame(CubeFace.POS_Y)));
		OuterCraft.LOGGER.info("Tier III from the ground: rose {} blocks, then came back down: {}", Math.round((highest - groundY) * 10) / 10.0, backDown);
		check(backDown && highest - groundY > 6 && highest - groundY < 20, "tier III on the ground should leap and come back down, rose " + (highest - groundY));

		// From the build limit, where gravity has started fading, it climbs out into space.
		int pillarY = top.originY() + (int) Math.floor(cradle.buildRadius()) - 2;
		server.runCommand("setblock " + top.originX() + " " + pillarY + " " + top.originZ() + " minecraft:stone");
		check(server.computeOnServer(s -> s.overworld().getBlockState(new BlockPos(top.originX(), pillarY, top.originZ())).is(Blocks.STONE)), "the pillar was not placed");
		server.runCommand("item replace entity @p weapon.mainhand with outercraft:thruster[outercraft:thrust=3,outercraft:fuel=600]");
		launch(server, top.originX() + 0.5, pillarY + 1, top.originZ() + 0.5, 0, 0, 0);
		context.waitFor(mc -> mc.player.onGround() && isIn(mc.player.getX(), mc.player.getZ(), cradle.frame(CubeFace.POS_Y)), 100);
		// Face straight up (set by the server, which has the last word on where the player looks).
		server.runCommand("execute as @p at @s run tp @s ~ ~ ~ 0 -90");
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
					isIn(mc.player.getX(), mc.player.getZ(), cradle.spaceFrame()) ? 1 : 0});
			OuterCraft.LOGGER.info("  climbing: y {}, rising {} a tick, thruster firing {}", Math.round(state[0] * 10) / 10.0, Math.round(state[1] * 1000) / 1000.0, state[2] == 1);
			inSpace = state[3] == 1;
		}

		context.runOnClient(mc -> mc.options.keyUse.setDown(false));
		OuterCraft.LOGGER.info("A tier-3 thruster climbed from the build limit (y {}) into space in {} ticks", pillarY + 1, clientTime(context) - climbStart);
		check(inSpace, "a tier-3 thruster should climb from the build limit into space");
		server.runCommand("setblock " + top.originX() + " " + pillarY + " " + top.originZ() + " minecraft:air");

		// On the moon: no air (it runs out unless something stops it), weaker gravity, a black sky by day.
		server.runCommand("effect clear @p minecraft:water_breathing");
		server.runCommand("execute as @p run oc tp pebble top");
		server.runCommand("execute as @p at @s run oc time until noon");
		settle(context, connection);
		int airBefore = server.computeOnServer(s -> s.getPlayerList().getPlayers().get(0).getAirSupply());
		context.waitTicks(40);
		int airAfter = server.computeOnServer(s -> s.getPlayerList().getPlayers().get(0).getAirSupply());
		server.runCommand("effect give @p minecraft:water_breathing 60 0 true");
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

		// Back home the air comes back, and gravity is normal.
		server.runCommand("effect clear @p minecraft:water_breathing");
		server.runCommand("execute as @p run oc tp cradle top");
		settle(context, connection);
		context.waitTicks(40);
		int airHome = server.computeOnServer(s -> s.getPlayerList().getPlayers().get(0).getAirSupply());
		double homeGravity = context.computeOnClient(mc -> mc.player.getGravity());
		OuterCraft.LOGGER.info("Back on Cradle: air {}, gravity {}", airHome, homeGravity);
		check(airHome == 300, "air should be full on a planet, is " + airHome);
		check(Math.abs(homeGravity - 0.08) < 1e-6, "Cradle's gravity should be the game's own: " + homeGravity);

		// The star's heat: what you can bear rises with Fire Resistance and Fire Protection.
		double bare = server.computeOnServer(s -> dev.outercraft.environment.StarHeat.tolerance(s.getPlayerList().getPlayers().get(0)));
		server.runCommand("effect give @p minecraft:fire_resistance 60 0 true");
		for (String slot : new String[] {"head", "chest", "legs", "feet"}) {
			String item = switch (slot) {
				case "head" -> "diamond_helmet";
				case "chest" -> "diamond_chestplate";
				case "legs" -> "diamond_leggings";
				default -> "diamond_boots";
			};
			server.runCommand("item replace entity @p armor." + slot + " with minecraft:" + item + "[minecraft:enchantments={\"minecraft:fire_protection\":4}]");
		}
		double protectedFully = server.computeOnServer(s -> dev.outercraft.environment.StarHeat.tolerance(s.getPlayerList().getPlayers().get(0)));
		BodySpec lantern = Universe.layout().star();
		OuterCraft.LOGGER.info("Heat that can be borne: bare {}, with Fire Resistance and Fire Protection IV everywhere {}; the surface is heat {}", bare, protectedFully,
				dev.outercraft.environment.StarHeat.heat(lantern, lantern.halfWidth()));
		check(Math.abs(bare - 0.2) < 1e-9 && Math.abs(protectedFully - 1.3) < 1e-9, "heat tolerance is wrong: " + bare + ", " + protectedFully);
		server.runCommand("clear @p");
		server.runCommand("effect clear @p");
		server.runCommand("gamemode creative @p");
		server.runOnServer(OuterCraftClientGameTest::letPlayerHover);
	}

	/**
	 * What a crafting table makes from a thruster pattern: three rows using {@code casingKey} for the
	 * casing item, R for a firework rocket of the given flight duration, B for a stone button and Z for
	 * a blaze rod. Empty if nothing matches.
	 */
	private static net.minecraft.world.item.ItemStack craft(MinecraftServer server, ServerLevel level, String row1, String row2, String row3, char casingKey,
			net.minecraft.world.item.Item casing, int flight) {
		java.util.List<net.minecraft.world.item.ItemStack> grid = new java.util.ArrayList<>();

		for (char key : (row1 + row2 + row3).toCharArray()) {
			net.minecraft.world.item.ItemStack stack;

			if (key == casingKey) {
				stack = new net.minecraft.world.item.ItemStack(casing);
			} else if (key == 'R') {
				stack = new net.minecraft.world.item.ItemStack(net.minecraft.world.item.Items.FIREWORK_ROCKET);
				stack.set(net.minecraft.core.component.DataComponents.FIREWORKS, new net.minecraft.world.item.component.Fireworks(flight, java.util.List.of()));
			} else if (key == 'B') {
				stack = new net.minecraft.world.item.ItemStack(net.minecraft.world.item.Items.STONE_BUTTON);
			} else if (key == 'Z') {
				stack = new net.minecraft.world.item.ItemStack(net.minecraft.world.item.Items.BLAZE_ROD);
			} else {
				stack = net.minecraft.world.item.ItemStack.EMPTY;
			}

			grid.add(stack);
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
		server.runCommand("execute as @p run oc tp cradle top");
		server.runCommand("execute as @p at @s run oc time until noon");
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

		server.runCommand("execute as @p run oc tp pebble top");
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
			server.runCommand("execute as @p run oc tp cradle top");
			settle(context, connection);
			teleport(server, cave[0], cave[1], cave[2], -90, 10);
			settle(context, connection);
			// Caves are dark; night vision to see the shape of it.
			server.runCommand("effect give @p minecraft:night_vision 60 0 true");
			context.waitTicks(20);
			context.takeScreenshot("phase6-a-cave-under-cradle");
			server.runCommand("effect clear @p minecraft:night_vision");
		}

		// Every planet's top face: hot ones near the star, cold ones far out.
		for (BodySpec body : universe.bodies()) {
			if (body.kind() == BodySpec.Kind.PLANET && body != cradle) {
				server.runCommand("execute as @p run oc tp " + body.name().toLowerCase(java.util.Locale.ROOT) + " top");
				server.runCommand("execute as @p at @s run oc time until noon");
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

		server.runCommand("execute as @p run oc tp cradle top");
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
					server.runCommand("execute as @p run oc tp " + body.name().toLowerCase(java.util.Locale.ROOT) + " " + face.friendlyName());
					server.runCommand("execute as @p at @s run oc time until noon");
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
		server.runCommand("execute as @p at @s run fill ~1 ~-1 ~-1 ~4 ~-1 ~1 minecraft:stone");
		server.runCommand("execute as @p at @s run fill ~1 ~ ~-1 ~4 ~2 ~1 minecraft:air");
		server.runCommand("execute as @p at @s run setblock ~2 ~ ~ minecraft:red_bed[facing=east,part=foot]");
		server.runCommand("execute as @p at @s run setblock ~3 ~ ~ minecraft:red_bed[facing=east,part=head]");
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

	/** Teleports the (non-flying) player and sets them moving, in one server step. */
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
			Frame frame = Universe.layout().frameAt(mc.player.getX(), mc.player.getZ());
			double t = dev.outercraft.universe.UniverseClock.time(mc.level);
			org.joml.Vector3d p = frame.plotToSpace(new org.joml.Vector3d(mc.player.getX(), mc.player.getY(), mc.player.getZ()), t, new org.joml.Vector3d());
			net.minecraft.world.phys.Vec3 m = mc.player.getDeltaMovement();
			org.joml.Vector3d v = frame.directionToSpace(new org.joml.Vector3d(m.x, m.y, m.z), t, new org.joml.Vector3d());

			if (!frame.isSpace()) {
				v.add(frame.body().spin().groundVelocity(p, new org.joml.Vector3d()));
			}

			return new double[] {p.x, p.y, p.z, v.x, v.y, v.z};
		});
	}

	/** Where the client player is in the own, turning axes of the body whose frame they are in (x, y, z), and their speed in that frame. */
	private static double[] bodyState(ClientGameTestContext context) {
		return context.computeOnClient(mc -> {
			Frame frame = Universe.layout().frameAt(mc.player.getX(), mc.player.getZ());
			double t = dev.outercraft.universe.UniverseClock.time(mc.level);
			org.joml.Vector3d p = frame.plotToSpace(new org.joml.Vector3d(mc.player.getX(), mc.player.getY(), mc.player.getZ()), t, new org.joml.Vector3d());
			frame.body().spin().toBody(p, t, p);
			return new double[] {p.x, p.y, p.z, mc.player.getDeltaMovement().length()};
		});
	}

	private static double len(double[] state) {
		return Math.sqrt(state[0] * state[0] + state[1] * state[1] + state[2] * state[2]);
	}

	private static boolean isIn(double x, double z, Frame frame) {
		Frame here = Universe.layout().frameAt(x, z);
		return here != null && here.body().index() == frame.body().index() && here.id() == frame.id();
	}

	/** The server must have the player in the same frame as the client and within a few blocks of the same spot. */
	private static void checkServerAgrees(ClientGameTestContext context, TestServerContext server, Frame frame, double tolerance) {
		double[] client = context.computeOnClient(mc -> new double[] {mc.player.getX(), mc.player.getY(), mc.player.getZ()});
		double[] onServer = server.computeOnServer(s -> {
			ServerPlayer p = s.getPlayerList().getPlayers().get(0);
			return new double[] {p.getX(), p.getY(), p.getZ()};
		});
		check(isIn(onServer[0], onServer[2], frame), "server has the player at " + onServer[0] + " " + onServer[1] + " " + onServer[2] + ", not in " + frame.body().name() + " " + frame.friendlyName());
		double apart = Math.sqrt(Math.pow(client[0] - onServer[0], 2) + Math.pow(client[1] - onServer[1], 2) + Math.pow(client[2] - onServer[2], 2));
		check(apart < tolerance, "client and server disagree about the player's position by " + apart + " blocks");
	}

	private static String describe(double x, double y, double z, boolean onGround) {
		return PlotLayout.faceAt((int) Math.floor(x)).friendlyName() + (onGround ? " grounded" : " airborne") + " at " + x + " " + y + " " + z;
	}

	private static void useUniverseWorldType(WorldCreationUiState state) {
		Holder<WorldPreset> preset = state.getSettings().worldgenLoadContext()
				.lookupOrThrow(Registries.WORLD_PRESET)
				.getOrThrow(ResourceKey.create(Registries.WORLD_PRESET, OuterCraft.id("universe")));
		state.setWorldType(new WorldCreationUiState.WorldTypeEntry(preset));
		state.setGameMode(WorldCreationUiState.SelectedGameMode.CREATIVE);
	}

	private static void teleport(TestServerContext server, double x, double y, double z, float yaw, float pitch) {
		server.runCommand("execute as @p run tp @s " + x + " " + y + " " + z + " " + yaw + " " + pitch);
	}

	/** Waits for a teleport to land and the new surroundings to be drawn. */
	private static void settle(ClientGameTestContext context, TestServerConnection connection) {
		context.waitTicks(10);
		connection.waitForChunksRender();
		context.waitTicks(10);
	}

	private static void letPlayerHover(MinecraftServer server) {
		ServerPlayer player = server.getPlayerList().getPlayers().get(0);
		player.getAbilities().mayfly = true;
		player.getAbilities().flying = true;
		player.onUpdateAbilities();
	}

	/** Checks the real generated world against the design, on the server thread. */
	private static void checkUniverse(MinecraftServer server) {
		ServerLevel level = server.overworld();
		check(level.getChunkSource().getGenerator() instanceof UniverseChunkGenerator, "world is not using the universe generator");
		check(level.getMinY() == PlotLayout.minY(), "dimension bottom is " + level.getMinY() + ", expected " + PlotLayout.minY());
		check(level.getMinY() + level.getHeight() == PlotLayout.maxY(), "dimension top is " + (level.getMinY() + level.getHeight()) + ", expected " + PlotLayout.maxY());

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

				// The core, seen from every face.
				expect(level, t.originX(), t.originY() + 2, t.originZ(), Blocks.BEDROCK, body, face, "core");

				// Solid ground or lake bed at the middle of the face (unless a cave comes up right there),
				// with nothing solid above it but what the game's own features stand up (plants and snow,
				// tree trunks, ice spikes and icebergs).
				int ground = terrain.groundOffset(face, 0, 0);
				BlockPos groundTop = new BlockPos(t.originX(), PlotLayout.SURFACE_Y + ground - 1, t.originZ());
				BlockState surface = level.getBlockState(groundTop);
				boolean caveMouth = generatedAt(level, groundTop).is(Blocks.CAVE_AIR);
				check(surface.isCollisionShapeFullBlock(level, groundTop) || surface.is(Blocks.ICE) || caveMouth, body.name() + " " + face + " surface is " + surface);
				BlockState above = level.getBlockState(groundTop.above());
				boolean feature = above.is(net.minecraft.tags.BlockTags.LOGS) || above.is(net.minecraft.tags.BlockTags.ICE) || above.is(Blocks.SNOW_BLOCK);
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
				check(state.isAir(), body.name() + " cell " + bx + "," + by + "," + bz + " belongs to " + owner + " but " + face + "'s map has " + state);
			} else if (!state.isAir()) {
				solidCopies++;
			}
		}

		// Edges are flat, so right at an edge the cube is solid inside (except where a cave runs) and
		// empty outside (except for plants and snow on top). Never in more than one map.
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

	private static void check(boolean condition, String message) {
		if (!condition) {
			throw new AssertionError(message);
		}
	}
}
