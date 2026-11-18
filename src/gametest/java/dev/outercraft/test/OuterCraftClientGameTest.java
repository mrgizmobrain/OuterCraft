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
	@Override
	public void runTest(ClientGameTestContext context) {
		check(FabricLoader.getInstance().isModLoaded("outercraft"), "OuterCraft is not loaded in the test client");

		try (TestSingleplayerContext world = context.worldBuilder().adjustSettings(OuterCraftClientGameTest::useUniverseWorldType).create()) {
			TestServerContext server = world.getServer();
			TestServerConnection connection = world.getConnection();

			// The world clock no longer sets the time of day in the universe (the star does), but sleeping
			// only skips the night with it running; it is switched on just for that check.
			server.runCommand("gamerule advance_time false");
			server.runCommand("execute as @p at @s run oc time until noon");
			connection.waitForChunksRender();
			context.takeScreenshot("phase1-spawn");

			server.runOnServer(OuterCraftClientGameTest::checkUniverse);
			server.runOnServer(OuterCraftClientGameTest::letPlayerHover);

			// Stand in the middle of each of the home planet's six faces, at its noon, so screenshots are
			// comparable from run to run.
			for (CubeFace face : CubeFace.values()) {
				server.runCommand("execute as @p run oc tp cradle " + face.friendlyName());
				server.runCommand("execute as @p at @s run oc time until noon");
				settle(context, connection);
				context.takeScreenshot("phase1-cradle-" + face.friendlyName());
			}

			Universe universe = server.computeOnServer(s -> Universe.forSeed(s.overworld().getSeed()));
			checkNeighbouringFaceChunksArrive(context, server, connection, universe.home());
			checkBuildingAcrossAnEdge(context, server, connection, universe.home());
			server.runCommand("execute as @p run oc tp cradle top");
			checkWalkingOverAnEdge(context, server, connection, universe.home());
			checkSpaceFlight(context, server);
			server.runOnServer(OuterCraftClientGameTest::letPlayerHover);
			checkBodiesAreVisibleFromSpace(context, server, connection);
			checkTheSolarSystem(context, server, connection);
			checkDayAndNight(context, server, connection);
			measurePerformance(context, server, connection);

			// Look straight down on a whole face of the small moon: it should be a square island.
			// (Kept low so the ground is inside the fog-free part of the default render distance.)
			BodySpec moon = universe.byName("pebble").orElseThrow();
			FaceTransform moonEast = moon.faceTransform(CubeFace.POS_X);
			teleport(server, moonEast.originX() + 25.5, PlotLayout.SURFACE_Y + 40, moonEast.originZ() + 0.5, 0, 90);
			settle(context, connection);
			context.takeScreenshot("phase1-pebble-east-from-above");

			// Look at the moon's top face from the side, below ground level: the blocks this face owns
			// should form an upside-down pyramid pointing at the planet's centre.
			FaceTransform moonTop = moon.faceTransform(CubeFace.POS_Y);
			teleport(server, moonTop.originX() + moon.halfWidth() + 60, PlotLayout.SURFACE_Y - 20, moonTop.originZ() + 0.5, 90, 0);
			settle(context, connection);
			context.takeScreenshot("phase1-pebble-top-from-the-side");
		}
	}

	/**
	 * Phase 2a: standing near a cube edge, the client must hold the neighbouring face's real chunks
	 * (which live thousands of blocks away), and must let go of them after walking away.
	 */
	private static void checkNeighbouringFaceChunksArrive(ClientGameTestContext context, TestServerContext server, TestServerConnection connection, BodySpec home) {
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
		teleport(server, top.originX() + r + 14, PlotLayout.SURFACE_Y + 22, top.originZ() + 0.5, 90, 62);
		settle(context, connection);
		context.waitTicks(120);
		context.takeScreenshot("phase2-looking-back-at-the-east-edge");
		// The east face's blocks must have been built into the top face's terrain (the cliff), and the row of
		// blocks right on the edge must show their tops on both sides.
		long[] seam = context.computeOnClient(mc -> new long[] {dev.outercraft.client.render.seam.SeamMeshing.foreignBlocksBuilt.sum(),
				dev.outercraft.client.render.seam.SeamMeshing.foreignQuadsBuilt.sum(), dev.outercraft.client.render.seam.SeamMeshing.edgeSidesReplaced.sum()});
		OuterCraft.LOGGER.info("Built into the terrain of other faces so far: {} blocks, {} quads; edge sides drawn as tops: {}", seam[0], seam[1], seam[2]);
		check(seam[1] > 1000 && seam[2] > 100, "neighbouring faces are not being built into the terrain");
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
		// still look like grass, not like the side of a grass block. (Towards the top face is local -x here.)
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
	 * Phase 4a: orbit the moon, fire a rocket while in orbit, fall back in through the ceiling, and
	 * fly back out through it. Client and server must agree where the player is throughout.
	 */
	private static void checkSpaceFlight(ClientGameTestContext context, TestServerContext server) {
		BodySpec moon = Universe.layout().byName("pebble").orElseThrow();
		Frame space = moon.spaceFrame();
		FaceTransform spaceMap = moon.spaceTransform();
		double radius = moon.ceilingRadius() + 32;
		double speed = GravityField.circularSpeed(moon, radius);

		// A circular orbit: the distance from the centre and the speed must hold, and the player must
		// sweep round at the rate the maths says.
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
		double upright = cameraUpAwayFromCentre(context, spaceMap);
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

		// Falling in: start just outside the ceiling on the home planet's east side, moving inwards.
		// Passing the ceiling must put the player in the east face's map, where "inwards" is "down".
		BodySpec home = Universe.layout().home();
		FaceTransform homeSpace = home.spaceTransform();
		Frame east = home.frame(CubeFace.POS_X);
		launch(server, homeSpace.originX() + home.ceilingRadius() + 40, homeSpace.originY() + 20, homeSpace.originZ() - 30, -1, 0, 0);
		context.waitFor(mc -> isIn(mc.player.getX(), mc.player.getZ(), east), 200);
		double[] inEast = flightState(context, east.transform());
		double sinking = context.computeOnClient(mc -> mc.player.getDeltaMovement().y);
		// The view must not snap: "up" was away from the planet in space and still is, now in the east
		// face's axes, the instant after crossing.
		double uprightInEast = cameraUpAwayFromCentre(context, east.transform());
		check(uprightInEast > 0.995, "after falling in, the camera's up should still point away from the planet, alignment " + uprightInEast);
		OuterCraft.LOGGER.info("Fell in through the ceiling: planet position {} {} {}, vertical speed in the east face's map {}", inEast[0], inEast[1], inEast[2], sinking);
		check(Math.abs(inEast[1] - 20) < 3 && Math.abs(inEast[2] + 30) < 3 && inEast[0] > home.ceilingRadius() - 12, "arrived in the wrong place: " + inEast[0] + " " + inEast[1] + " " + inEast[2]);
		check(sinking < -0.5, "should still be moving towards the ground, vertical speed " + sinking);
		context.waitTicks(10);
		checkServerAgrees(context, server, east, 8);

		// Flying out: from just under the ceiling above the top face, moving up fast.
		Frame top = home.frame(CubeFace.POS_Y);
		FaceTransform topMap = top.transform();
		launch(server, topMap.originX() + 40.5, topMap.originY() + home.ceilingRadius() - 12, topMap.originZ() + 0.5, 0, 1.5, 0);
		context.waitFor(mc -> isIn(mc.player.getX(), mc.player.getZ(), home.spaceFrame()), 200);
		double[] out = flightState(context, homeSpace);
		OuterCraft.LOGGER.info("Flew out through the ceiling: planet position {} {} {}, speed {}", out[0], out[1], out[2], out[3]);
		check(Math.abs(out[0] - 40.5) < 3 && out[1] > home.ceilingRadius() - 12 && Math.abs(out[2] - 0.5) < 3, "left in the wrong place: " + out[0] + " " + out[1] + " " + out[2]);
		check(out[3] > 1.0, "should have kept most of its speed, has " + out[3]);
		context.waitTicks(10);
		checkServerAgrees(context, server, home.spaceFrame(), 8);
		double uprightOutside = cameraUpAwayFromCentre(context, homeSpace);
		check(uprightOutside > 0.995, "after flying out, the camera's up should point away from the planet, alignment " + uprightOutside);

		// What an orbit looks like from the inside: facing along it, the planet below.
		server.runCommand("execute as @p run oc orbit cradle 40");
		context.waitFor(mc -> isIn(mc.player.getX(), mc.player.getZ(), home.spaceFrame()) && mc.player.getDeltaMovement().length() > 0.5, 200);
		context.waitTicks(60);
		double uprightInOrbit = cameraUpAwayFromCentre(context, homeSpace);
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
	}

	/** How well the camera's up lines up with the direction from the body's centre to the player: 1 is exactly. */
	private static double cameraUpAwayFromCentre(ClientGameTestContext context, FaceTransform map) {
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

	/** Puts the hovering player at a spot given relative to the body's centre (in the frame's own axes), facing the centre. */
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
		// Pebble and drifting towards it.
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
		check(pigs == 0, "a pig next to the star should have burnt up, " + pigs + " left");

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

		// Pebble in Cradle's sky: stand on whichever face of Cradle Pebble is over, and look up at it.
		t = clientTime(context);
		universe.relativeState(pebble, cradle, t, moon, null);
		CubeFace under = CubeFace.owner(moon.x, moon.y, moon.z);
		server.runCommand("execute as @p run oc tp cradle " + under.friendlyName());
		settle(context, connection);
		context.waitTicks(40);
		context.runOnClient(mc -> {
			Frame frame = Universe.layout().frameAt(mc.player.getX(), mc.player.getZ());
			org.joml.Vector3d m = new org.joml.Vector3d();
			Universe.layout().relativeState(pebble, cradle, dev.outercraft.universe.UniverseClock.time(mc.level), m, null);
			FaceTransform map = frame.transform();
			org.joml.Vector3d target = map.bodyToPlot(m, m);
			aim(mc, new net.minecraft.world.phys.Vec3(target.x - mc.player.getX(), target.y - mc.player.getEyeY(), target.z - mc.player.getZ()).normalize());
		});
		context.waitTicks(10);
		context.takeScreenshot("phase5-pebble-in-cradles-sky");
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
		OuterCraft.LOGGER.info("  slowest frames: {}; re-sorting chunks took {} ms; sections built at once: {} taking {} ms; neighbouring-face snapshots {} ms in all",
				context.computeOnClient(mc -> dev.outercraft.client.debug.FrameProbe.worst(5)),
				context.computeOnClient(mc -> dev.outercraft.client.handoff.ClientHandoff.lastChunkReorganiseNanos / 1e6),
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
		check(Math.abs(noon[0] - dev.outercraft.universe.SolarTime.NOON) < 30 && noon[1] == 0, "the top face should be in full daylight at noon: " + java.util.Arrays.toString(noon));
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
		check(skipped > 4000 && skipped < 7000, "a night's sleep from midnight should skip about a quarter of a year, skipped " + skipped);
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
			BlockPos onCradle = level.getHeightmapPos(net.minecraft.world.level.levelgen.Heightmap.Types.MOTION_BLOCKING, new BlockPos(top.originX(), 0, top.originZ()));
			BlockPos onPebble = level.getHeightmapPos(net.minecraft.world.level.levelgen.Heightmap.Types.MOTION_BLOCKING, new BlockPos(moonTop.originX(), 0, moonTop.originZ()));
			BlockPos inSpace = new BlockPos(space.originX(), space.originY() + (int) cradle.ceilingRadius() + 20, space.originZ());
			return new boolean[] {level.isRainingAt(onCradle), level.isRainingAt(onPebble), level.isRainingAt(inSpace)};
		});
		OuterCraft.LOGGER.info("Raining on Cradle {}, on Pebble {}, in space {}", rain[0], rain[1], rain[2]);
		check(rain[0] && !rain[1] && !rain[2], "rain should fall on Cradle only");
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
		context.takeScreenshot("phase5b-half-pebble-in-the-day-sky");
		lookAtPebbleFromCradle(context, server, connection, false, 150, 180);
		context.takeScreenshot("phase5b-full-pebble-at-night");

		// Leave the home face in daylight for whatever comes next.
		server.runCommand("execute as @p run oc tp cradle top");
		server.runCommand("execute as @p at @s run oc time until noon");
		settle(context, connection);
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

		for (double wait = 0; wait < 2 * 14400 && found == null; wait += 100) {
			org.joml.Vector3d sun = dev.outercraft.universe.SolarTime.sunDirection(Universe.layout(), cradle, now + wait, new org.joml.Vector3d());
			org.joml.Vector3d moon = new org.joml.Vector3d();
			Universe.layout().relativeState(pebble, cradle, now + wait, moon, null);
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
		settle(context, connection);
		context.runOnClient(mc -> {
			Frame frame = Universe.layout().frameAt(mc.player.getX(), mc.player.getZ());
			org.joml.Vector3d m = new org.joml.Vector3d();
			Universe.layout().relativeState(pebble, cradle, dev.outercraft.universe.UniverseClock.time(mc.level), m, null);
			org.joml.Vector3d target = frame.transform().bodyToPlot(m, m);
			aim(mc, new net.minecraft.world.phys.Vec3(target.x - mc.player.getX(), target.y - mc.player.getEyeY(), target.z - mc.player.getZ()).normalize());
		});
		context.waitTicks(10);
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
		check(level.getMinY() == PlotLayout.MIN_Y, "dimension bottom is " + level.getMinY());
		check(level.getMinY() + level.getHeight() == PlotLayout.MAX_Y, "dimension top is " + (level.getMinY() + level.getHeight()));

		Universe universe = Universe.forSeed(level.getSeed());
		BodySpec home = universe.home();
		int r = home.halfWidth();

		// New players must start on the home planet's top face.
		BlockPos spawn = server.getRespawnData().pos();
		FaceTransform top = home.faceTransform(CubeFace.POS_Y);
		check(Math.abs(spawn.getX() - top.originX()) < r && Math.abs(spawn.getZ() - top.originZ()) < r, "world spawn " + spawn + " is not on the home planet's top face");
		check(level.getBlockState(spawn.below()).isCollisionShapeFullBlock(level, spawn.below()), "world spawn " + spawn + " is not on solid ground");

		for (BodySpec body : universe.bodies().stream().filter(BodySpec::hasSurface).toList()) {
			PlanetTerrain terrain = PlanetTerrain.of(body);
			int half = body.halfWidth();

			for (CubeFace face : CubeFace.values()) {
				FaceTransform t = body.faceTransform(face);

				// The core, seen from every face.
				expect(level, t.originX(), t.originY() + 2, t.originZ(), Blocks.BEDROCK, body, face, "core");

				// Dry ground or lake bed at the middle of the face, with nothing solid above it.
				int ground = terrain.groundOffset(face, 0, 0);
				BlockState surface = level.getBlockState(new BlockPos(t.originX(), PlotLayout.SURFACE_Y + ground - 1, t.originZ()));
				check(surface.is(Blocks.GRASS_BLOCK) || surface.is(Blocks.SAND), body.name() + " " + face + " surface is " + surface);
				BlockState above = level.getBlockState(new BlockPos(t.originX(), PlotLayout.SURFACE_Y + ground, t.originZ()));
				check(above.isAir() || above.is(Blocks.WATER), body.name() + " " + face + " has " + above + " above the ground");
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

		// Edges are flat, so right at an edge the cube is solid inside and empty outside.
		check(solidCopies == (insideCube ? 1 : 0), body.name() + " cell " + bx + "," + by + "," + bz + " (inside cube: " + insideCube + ") found in " + solidCopies + " maps");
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
