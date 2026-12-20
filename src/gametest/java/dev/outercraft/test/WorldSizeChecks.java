package dev.outercraft.test;

import java.util.Arrays;
import java.util.Comparator;
import java.util.Locale;

import net.fabricmc.fabric.api.client.gametest.v1.context.ClientGameTestContext;
import net.fabricmc.fabric.api.client.gametest.v1.context.TestServerConnection;
import net.fabricmc.fabric.api.client.gametest.v1.context.TestServerContext;
import net.fabricmc.fabric.api.client.gametest.v1.context.TestSingleplayerContext;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;

import dev.outercraft.OuterCraft;
import dev.outercraft.client.gui.WorldSizeScreen;
import dev.outercraft.environment.CloudShell;
import dev.outercraft.math.CubeFace;
import dev.outercraft.math.FaceTransform;
import dev.outercraft.universe.BodySpec;
import dev.outercraft.universe.Frame;
import dev.outercraft.universe.PlanetType;
import dev.outercraft.universe.Universe;
import dev.outercraft.universe.UniverseDimension;
import dev.outercraft.universe.WorldScale;
import dev.outercraft.worldgen.PlanetTerrain;
import dev.outercraft.worldgen.PlanetUnderground;

import static dev.outercraft.test.OuterCraftClientGameTest.*;

/** Worlds of other sizes, deep caverns, and the biggest world. Sections of {@link OuterCraftClientGameTest}. */
final class WorldSizeChecks {
	private WorldSizeChecks() {
	}

	/**
	 * The biggest world (10x), seen with a long render distance (16) as a player might have it: it must
	 * fit in the game's memory, and leaving it (which saves every loaded chunk) must not run out.
	 */
	static void checkBiggestWorld(ClientGameTestContext context) {
		int[] distances = context.computeOnClient(mc -> new int[] {mc.options.renderDistance().get(), mc.options.simulationDistance().get()});
		context.runOnClient(mc -> {
			mc.options.renderDistance().set(16);
			mc.options.simulationDistance().set(12);
		});

		try (TestSingleplayerContext world = context.worldBuilder().adjustSettings(state -> {
			useUniverseWorldType(state);
			WorldSizeScreen.useSize(state, WorldScale.MAX);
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
			CloudShell clouds = CloudShell.of(server.computeOnServer(s -> UniverseDimension.universe(s.overworld())).home());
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
			Universe universe = server.computeOnServer(s -> UniverseDimension.universe(s.overworld()));

			for (BodySpec body : universe.bodies()) {
				if (body.hasSurface()) {
					command(server, "execute as @p run oc tp " + body.name().toLowerCase(Locale.ROOT) + " top");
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

	/** Logs the 40 kinds of object taking the most memory, after collecting garbage. */
	static void heapHistogram(String when) {
		String[] lines = diagnose("gcClassHistogram").split("\\R");
		OuterCraft.LOGGER.info("What fills memory {}:\n{}", when, String.join("\n", Arrays.copyOf(lines, Math.min(lines.length, 43))));
	}

	/**
	 * Phase 6c.1: worlds of other sizes, made the way the world-size slider makes them. Everything is
	 * the right size, the world is tall enough, and every body can be stood on.
	 */
	static void checkWorldSizes(ClientGameTestContext context) {
		// Only the 4x world when just the deep caverns are wanted (it has them; 6d).
		for (double scale : wanted("sizes") ? new double[] {0.25, 4} : new double[] {4}) {
			boolean[] customizable = {false};

			try (TestSingleplayerContext world = context.worldBuilder().adjustSettings(state -> {
				useUniverseWorldType(state);
				customizable[0] = state.getPresetEditor() == WorldSizeScreen.EDITOR;
				WorldSizeScreen.useSize(state, scale);
			}).create()) {
				TestServerContext server = world.getServer();
				TestServerConnection connection = world.getConnection();
				check(customizable[0], "the OuterCraft world type should have a Customize button for its size");
				server.runOnServer(OuterCraftClientGameTest::checkUniverse);
				checkBodies(context, server, false);
				Universe universe = server.computeOnServer(s -> UniverseDimension.universe(s.overworld()));
				int height = server.computeOnServer(s -> s.overworld().getHeight());
				OuterCraft.LOGGER.info("A {}x world: Cradle {} blocks across, world {} blocks tall, {} bodies", scale, 2 * universe.home().halfWidth(), height,
						universe.bodies().size());
				check(universe.scale() == scale, "the world should be " + scale + "x, is " + universe.scale());
				check(universe.home().halfWidth() == WorldScale.halfWidth(128, scale), "Cradle is the wrong size: " + universe.home().halfWidth());
				check(context.computeOnClient(mc -> Universe.layout().scale()) == scale, "the client should know the world's size");
				server.runOnServer(OuterCraftClientGameTest::letPlayerHover);

				for (BodySpec body : universe.bodies()) {
					if (!body.hasSurface()) {
						continue;
					}

					command(server, "execute as @p run oc tp " + body.name().toLowerCase(Locale.ROOT) + " top");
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
	 * 6d milestone 4: deep caverns. On the test world's biggest planet, the only one with deep layers at
	 * 1.5x, a cell the caverns' noise opens more than 200 blocks down is open in the world, and so is the
	 * space round it; a screenshot inside.
	 */
	static void checkDeepCaverns(ClientGameTestContext context, TestServerContext server, TestServerConnection connection, Universe universe) {
		BodySpec big = universe.bodies().stream().filter(b -> universe.type(b) != null && universe.type(b) != PlanetType.GAS_GIANT
				&& b.kind() == BodySpec.Kind.PLANET).max(Comparator.comparingInt(BodySpec::halfWidth)).orElseThrow();
		PlanetUnderground under = PlanetUnderground.of(big);
		PlanetTerrain terrain = PlanetTerrain.of(big);
		FaceTransform top = big.faceTransform(CubeFace.POS_Y);
		int r = big.halfWidth();
		int[] found = null;

		// The first open cell down the columns near the top face's middle.
		for (int lx = -40; lx <= 40 && found == null; lx += 4) {
			for (int lz = -40; lz <= 40 && found == null; lz += 4) {
				int ground = terrain.groundOffset(CubeFace.POS_Y, lx, lz);

				// Below where they fade in, so at their full size.
				for (int depth = PlanetUnderground.PLAIN_BELOW + 60; r + ground - 1 - depth > 2 * big.coreHalfWidth() && found == null; depth++) {
					int ly = r + ground - 1 - depth;

					if (under.isCavern(lx, ly, lz, depth) && under.isCavern(lx, ly + 1, lz, depth - 1)) {
						found = new int[] {lx, ly, lz, depth};
					}
				}
			}
		}

		OuterCraft.LOGGER.info("Deep caverns on {} (half-width {}): first open cell found {}", big.name(), r, found == null ? "none" : Arrays.toString(found));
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
}
