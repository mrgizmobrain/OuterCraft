package dev.outercraft.test;

import static dev.outercraft.test.OuterCraftClientGameTest.check;
import static dev.outercraft.test.OuterCraftClientGameTest.click;
import static dev.outercraft.test.OuterCraftClientGameTest.command;
import static dev.outercraft.test.OuterCraftClientGameTest.settle;
import static dev.outercraft.test.OuterCraftClientGameTest.waitToLand;

import java.util.function.Function;

import net.fabricmc.fabric.api.client.gametest.v1.context.ClientGameTestContext;
import net.fabricmc.fabric.api.client.gametest.v1.context.TestServerConnection;
import net.fabricmc.fabric.api.client.gametest.v1.context.TestServerContext;
import net.fabricmc.fabric.api.client.gametest.v1.context.TestSingleplayerContext;
import net.fabricmc.fabric.api.client.gametest.v1.world.TestWorldSave;
import org.joml.Vector3d;

import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Blocks;

import dev.outercraft.OuterCraft;
import dev.outercraft.client.render.GalaxyGlows;
import dev.outercraft.galaxy.EndCrossings;
import dev.outercraft.galaxy.Galaxies;
import dev.outercraft.galaxy.GalaxyGate;
import dev.outercraft.galaxy.GalaxyPlaces;
import dev.outercraft.galaxy.GalaxyWorlds;
import dev.outercraft.math.CubeFace;
import dev.outercraft.math.FaceTransform;
import dev.outercraft.universe.BodySpec;
import dev.outercraft.universe.EndPortalCore;
import dev.outercraft.universe.Frame;
import dev.outercraft.universe.SystemGenerator;
import dev.outercraft.universe.Universe;
import dev.outercraft.universe.UniverseDimension;

/** Phase 7f: other galaxies, made as they are reached, each its own universe, End and Nether, reached through the End. */
final class GalaxiesChecks {
	private GalaxiesChecks() {
	}

	static void run(ClientGameTestContext context, TestServerContext server, TestServerConnection connection, Universe home) {
		command(server, "execute as @p run oc galaxy");
		checkGoing(context, server, connection, home);
		checkBetweenGalaxies(context, server, connection);
		checkDragonAndPortals(context, server, connection);
		command(server, "execute as @p run oc galaxy go 0");
		context.waitFor(mc -> mc.level != null && Galaxies.number(mc.level) == 0 && Universe.layout().galaxy() == 0, 600);
		settle(context, connection);
	}

	/** By command: into galaxy 1's universe, onto its living world; its End, with a dragon; its Nether; and home. */
	private static void checkGoing(ClientGameTestContext context, TestServerContext server, TestServerConnection connection, Universe home) {
		long started = System.nanoTime();
		command(server, "execute as @p run oc galaxy go 1");
		context.waitFor(mc -> mc.level != null && Galaxies.number(mc.level) == 1 && Universe.layout().galaxy() == 1, 600);
		OuterCraft.LOGGER.info("Galaxy 1 made and reached in {} ms", (System.nanoTime() - started) / 1_000_000);
		settle(context, connection);
		waitToLand(context, server, 600);
		Universe there = galaxyOne(server);
		check(there.galaxy() == 1 && !there.bodies().equals(home.bodies()), "galaxy 1 should have a universe of its own");
		Frame frame = context.computeOnClient(mc -> Universe.layout().frameAt(mc.player.getX(), mc.player.getY(), mc.player.getZ()));
		check(frame != null && frame.isFace() && frame.body().index() == SystemGenerator.HOME, "the player should be on galaxy 1's living world, not " + frame);
		check(server.computeOnServer(s -> GalaxyWorlds.allMade(s).contains(1)), "galaxy 1 should be listed as made");
		String name = frame.body().name();
		OuterCraft.LOGGER.info("In galaxy 1 ({}, {} pc): on {}, its star {}, {} bodies", there.shape().type(), Math.round(there.shape().radius()), name, there.star().name(),
				there.bodies().size());
		check(!name.equals("Cradle"), "galaxy 1's living world should have a name of its own, not " + name);
		check(context.computeOnClient(mc -> dev.outercraft.client.ClientSystem.current().bodies().equals(there.bodies())), "the client should draw galaxy 1's bodies");
		command(server, "execute as @p at @s run oc time until midnight");
		context.runOnClient(mc -> {
			mc.player.setXRot(-60);
			mc.gui.hud.getChat().clearMessages(false);
		});
		context.waitTicks(60);
		context.takeScreenshot("phase7f-galaxy-1-night-sky");

		command(server, "execute as @p run oc galaxy go 1 end");
		context.waitFor(mc -> mc.level != null && Galaxies.isEnd(mc.level) && Galaxies.number(mc.level) == 1, 600);
		settle(context, connection);
		check(server.computeOnServer(s -> GalaxyWorlds.level(s, 1, Galaxies.Part.END).getDragonFight() != null), "galaxy 1's End should have a dragon fight of its own");

		command(server, "execute as @p run oc galaxy go 1 nether");
		context.waitFor(mc -> mc.level != null && Galaxies.isNether(mc.level) && Galaxies.number(mc.level) == 1, 600);
		check(server.computeOnServer(s -> dev.outercraft.nether.NetherLayers.is(s.getPlayerList().getPlayers().get(0).level())), "galaxy 1's Nether should be laid out in layers");
		check(server.computeOnServer(s -> Galaxies.universeOf(s.getPlayerList().getPlayers().get(0).level()) == galaxyOneOn(s)), "galaxy 1's Nether should be galaxy 1's universe's");
		context.waitTicks(40);

		// Its home star's gateway, as the Nether's service takes one through it (in that Nether's tick, so in its galaxy): out on galaxy 1's star.
		server.runOnServer(s -> Universe.within(galaxyOneOn(s), () -> {
			dev.outercraft.nether.StarCrossings.toStar(s.getPlayerList().getPlayers().get(0), 0);
			return null;
		}));
		context.waitFor(mc -> mc.level != null && Galaxies.number(mc.level) == 1 && UniverseDimension.is(mc.level), 600);
		Frame onStar = server.computeOnServer(s -> {
			ServerPlayer player = s.getPlayerList().getPlayers().get(0);
			return galaxyOneOn(s).frameAt(player.getX(), player.getY(), player.getZ());
		});
		check(onStar != null && onStar.body().isStar() && onStar.body().name().equals(there.star().name()), "galaxy 1's Nether's home gateway should lead to its own star, "
				+ there.star().name() + ", not " + onStar);

		command(server, "execute as @p run oc galaxy go 0");
		context.waitFor(mc -> mc.level != null && Galaxies.number(mc.level) == 0 && Universe.layout().galaxy() == 0, 600);
		settle(context, connection);
		waitToLand(context, server, 600);
		check(context.computeOnClient(mc -> Universe.layout().bodies().equals(home.bodies())), "home again, the client should be in home's universe");
		check(server.computeOnServer(s -> s.getPlayerList().getPlayers().get(0).level() == s.overworld()), "home again, the player should be in the overworld");
	}

	/**
	 * Home's End, the space between galaxies: galaxy 1's glow, named when looked at; shut while home's dragon lives, then
	 * (opened by command) flown into, out into galaxy 1's End on the side one came in by; and flown out of, back by its glow.
	 */
	private static void checkBetweenGalaxies(ClientGameTestContext context, TestServerContext server, TestServerConnection connection) {
		command(server, "execute as @p run oc galaxy go 0 end");
		context.waitFor(mc -> mc.level != null && mc.level.dimension() == Level.END && GalaxyGlows.told() != null, 600);
		settle(context, connection);
		long seed = server.computeOnServer(s -> Galaxies.shapeSeed(s.overworld().getSeed()));
		Vector3d glow = GalaxyPlaces.place(seed, 1, new Vector3d());
		check(!server.computeOnServer(GalaxyGate::open), "the ways into other galaxies should be shut while home's dragon lives");

		// From 1,200 blocks east of galaxy 1's glow, looking at it.
		teleport(server, glow.x + 1200, glow.y, glow.z, 90, 0);
		server.runOnServer(OuterCraftClientGameTest::letPlayerHover);
		context.waitTicks(40);
		String named = context.computeOnClient(mc -> GalaxyGlows.named(GalaxyGlows.told(), mc.player.getEyePosition(), mc.player.getLookAngle()));
		OuterCraft.LOGGER.info("Looking at galaxy 1's glow from 1200 blocks: \"{}\"", named);
		check(named.startsWith("Galaxy 1:"), "looking at galaxy 1's glow should name it: " + named);
		context.runOnClient(mc -> mc.gui.hud.getChat().clearMessages(false));
		context.takeScreenshot("phase7f-glow-shut");

		// Shut: into its zone, nothing happens.
		teleport(server, glow.x + 40, glow.y, glow.z, 90, 0);
		context.waitTicks(30);
		check(server.computeOnServer(s -> s.getPlayerList().getPlayers().get(0).level().dimension() == Level.END), "a shut glow should lead nowhere");

		// Open: from just outside it, flown into it from the east.
		command(server, "execute as @p run oc galaxy open");
		teleport(server, glow.x + GalaxyPlaces.ZONE + 30, glow.y, glow.z, 90, 0);
		context.waitTicks(30);
		teleport(server, glow.x + GalaxyPlaces.ZONE - 10, glow.y + 5, glow.z, 90, 0);
		context.waitFor(mc -> mc.level != null && Galaxies.isEnd(mc.level) && Galaxies.number(mc.level) == 1, 200);
		double[] in = server.computeOnServer(s -> {
			ServerPlayer player = s.getPlayerList().getPlayers().get(0);
			return new double[] {player.getX(), player.getY(), player.getZ()};
		});
		OuterCraft.LOGGER.info("Flown into galaxy 1's glow: out in its End at {} {} {}", in[0], in[1], in[2]);
		check(Math.abs(Math.hypot(in[0], in[2]) - EndCrossings.ARRIVE) < 20 && in[0] > 0, "flown in from the east, one should come out east of galaxy 1's island, "
				+ EndCrossings.ARRIVE + " out: " + in[0] + " " + in[2]);
		check(Math.abs(in[1] - (GalaxyPlaces.HEIGHT + 5)) < 5, "at the height one flew in at: " + in[1]);
		settle(context, connection);
		server.runOnServer(OuterCraftClientGameTest::letPlayerHover);
		context.runOnClient(mc -> mc.gui.hud.getChat().clearMessages(false));
		context.waitTicks(40);
		context.takeScreenshot("phase7f-into-galaxy-1-end");

		// Out past its edge, to the south: back by its glow, on its south side.
		teleport(server, 0, 100, GalaxyPlaces.LEAVE + 10, 0, 0);
		context.waitFor(mc -> mc.level != null && mc.level.dimension() == Level.END, 200);
		double[] out = server.computeOnServer(s -> {
			ServerPlayer player = s.getPlayerList().getPlayers().get(0);
			return new double[] {player.getX(), player.getY(), player.getZ()};
		});
		OuterCraft.LOGGER.info("Flown out of galaxy 1's End: back between the galaxies at {} {} {} (its glow at {} {} {})", out[0], out[1], out[2], glow.x, glow.y, glow.z);
		check(Math.abs(out[0] - glow.x) < 20 && Math.abs(out[2] - (glow.z + GalaxyPlaces.ZONE + 60)) < 20, "flown out south, one should be just south of galaxy 1's glow: "
				+ out[0] + " " + out[2]);

		// A galaxy never reached before, flown into: made then, crossed into a moment later.
		Vector3d third = GalaxyPlaces.place(seed, 3, new Vector3d());
		check(!server.computeOnServer(s -> GalaxyWorlds.allMade(s).contains(3)), "galaxy 3 should not have been made yet");
		teleport(server, third.x, third.y, third.z - GalaxyPlaces.ZONE + 10, 0, 0);
		long flown = System.nanoTime();
		context.waitFor(mc -> mc.level != null && Galaxies.isEnd(mc.level) && Galaxies.number(mc.level) == 3, 600);
		OuterCraft.LOGGER.info("Galaxy 3, never reached, made and flown into in {} ms", (System.nanoTime() - flown) / 1_000_000);
		command(server, "execute as @p run oc galaxy go 0 end");
		context.waitFor(mc -> mc.level != null && mc.level.dimension() == Level.END, 600);

		// And galaxy 1's glow open, from a little way off.
		teleport(server, glow.x + 900, glow.y + 100, glow.z + 300, 105, 8);
		server.runOnServer(OuterCraftClientGameTest::letPlayerHover);
		context.waitTicks(40);
		context.runOnClient(mc -> mc.gui.hud.getChat().clearMessages(false));
		context.takeScreenshot("phase7f-glow-open");
	}

	/**
	 * Galaxy 1's dragon killed: its exit portal opens, and leads on into galaxy 1, onto its living world. That world's moon's
	 * core frame filled with eyes leads back to galaxy 1's End; an Eye of Ender thrown on the living world flies the way the
	 * moon is.
	 */
	private static void checkDragonAndPortals(ClientGameTestContext context, TestServerContext server, TestServerConnection connection) {
		command(server, "execute as @p run oc galaxy go 1 end");
		context.waitFor(mc -> mc.level != null && Galaxies.isEnd(mc.level) && Galaxies.number(mc.level) == 1, 600);
		settle(context, connection);

		for (int i = 0; i < 60 && server.computeOnServer(s -> GalaxyWorlds.level(s, 1, Galaxies.Part.END).getDragons().isEmpty()); i++) {
			context.waitTicks(10);
		}

		check(!server.computeOnServer(s -> GalaxyWorlds.level(s, 1, Galaxies.Part.END).getDragons().isEmpty()), "galaxy 1's End should have its dragon");
		command(server, "execute in outercraft:galaxy_1/end run kill @e[type=minecraft:ender_dragon]");

		for (int i = 0; i < 60 && !server.computeOnServer(s -> GalaxyWorlds.level(s, 1, Galaxies.Part.END).getDragonFight().hasPreviouslyKilledDragon()); i++) {
			context.waitTicks(10);
		}

		check(server.computeOnServer(s -> GalaxyWorlds.level(s, 1, Galaxies.Part.END).getDragonFight().hasPreviouslyKilledDragon()), "galaxy 1's dragon should be dead");
		BlockPos portal = null;

		for (int i = 0; i < 20 && portal == null; i++) {
			context.waitTicks(10);
			portal = server.computeOnServer(s -> {
				ServerLevel end = GalaxyWorlds.level(s, 1, Galaxies.Part.END);

				for (BlockPos pos : BlockPos.betweenClosed(new BlockPos(-4, end.getMinY() + 1, -4), new BlockPos(4, 120, 4))) {
					if (end.getBlockState(pos).is(Blocks.END_PORTAL)) {
						return pos.immutable();
					}
				}

				return null;
			});
		}

		check(portal != null, "galaxy 1's exit portal should open once its dragon is dead");
		OuterCraft.LOGGER.info("Galaxy 1's exit portal open at {}", portal);
		teleport(server, portal.getX() + 0.5, portal.getY() + 0.1, portal.getZ() + 0.5, 0, 0);
		context.waitFor(mc -> mc.level != null && Galaxies.number(mc.level) == 1 && UniverseDimension.is(mc.level), 600);
		settle(context, connection);
		waitToLand(context, server, 600);
		Universe there = galaxyOne(server);
		Frame frame = context.computeOnClient(mc -> Universe.layout().frameAt(mc.player.getX(), mc.player.getY(), mc.player.getZ()));
		check(frame != null && frame.isFace() && frame.body().index() == SystemGenerator.HOME, "the exit portal should lead onto galaxy 1's living world, not " + frame);
		command(server, "execute as @p at @s run oc time until noon");
		context.runOnClient(mc -> {
			mc.player.setXRot(-20);
			mc.gui.hud.getChat().clearMessages(false);
		});
		context.waitTicks(60);
		context.takeScreenshot("phase7f-through-the-exit-portal");

		// An Eye of Ender, thrown there, flies the way the moon is.
		double[] eye = server.computeOnServer(s -> {
			ServerLevel level = GalaxyWorlds.level(s, 1, Galaxies.Part.UNIVERSE);
			ServerPlayer player = s.getPlayerList().getPlayers().get(0);
			BlockPos aim = EndPortalCore.eyeTarget(level, player.getX(), player.getY() + 1, player.getZ());
			return aim == null ? null : new double[] {aim.getX() - player.getX(), aim.getY() - player.getY(), aim.getZ() - player.getZ()};
		});
		check(eye != null, "an Eye of Ender in galaxy 1 should have somewhere to fly");

		// The moon's frame, filled with eyes: back to galaxy 1's End.
		BodySpec moon = there.body(SystemGenerator.HOME_MOON);
		check(EndPortalCore.holdsIt(moon), "galaxy 1's living world's moon should hold a frame in its core");
		FaceTransform top = moon.faceTransform(CubeFace.POS_Y);
		int ring = EndPortalCore.height(moon);
		Function<int[], BlockPos> at = c -> new BlockPos(top.originX() + c[0], top.originY() + ring, top.originZ() + c[1]);
		teleport(server, top.originX() + 0.5, top.originY() + ring + 2, top.originZ() + 0.5, 0, 90);
		settle(context, connection);
		int open = server.computeOnServer(s -> {
			ServerLevel level = GalaxyWorlds.level(s, 1, Galaxies.Part.UNIVERSE);
			ServerPlayer player = s.getPlayerList().getPlayers().get(0);
			int frames = 0;

			for (int x = -2; x <= 2; x++) {
				for (int z = -2; z <= 2; z++) {
					if (Math.abs(x) == 2 && Math.abs(z) <= 1 || Math.abs(z) == 2 && Math.abs(x) <= 1) {
						var state = level.getBlockState(at.apply(new int[] {x, z}));
						frames += state.is(Blocks.END_PORTAL_FRAME) ? 1 : 0;

						if (state.is(Blocks.END_PORTAL_FRAME) && !state.getValue(net.minecraft.world.level.block.EndPortalFrameBlock.HAS_EYE)) {
							click(player, level, net.minecraft.world.item.Items.ENDER_EYE, at.apply(new int[] {x, z}), net.minecraft.core.Direction.UP);
						}
					}
				}
			}

			int portals = 0;

			for (int x = -1; x <= 1; x++) {
				for (int z = -1; z <= 1; z++) {
					portals += level.getBlockState(at.apply(new int[] {x, z})).is(Blocks.END_PORTAL) ? 1 : 0;
				}
			}

			return frames == 12 ? portals : -frames;
		});
		OuterCraft.LOGGER.info("Galaxy 1's moon {}: its frame filled, {} of 9 portal blocks open", moon.name(), open);
		check(open == 9, "filling galaxy 1's moon's frame should open its portal: " + open);
		BlockPos middle = at.apply(new int[] {0, 0});
		teleport(server, middle.getX() + 0.5, middle.getY() + 0.1, middle.getZ() + 0.5, 0, 0);
		context.waitFor(mc -> mc.level != null && Galaxies.isEnd(mc.level) && Galaxies.number(mc.level) == 1, 600);
		check(server.computeOnServer(s -> s.getPlayerList().getPlayers().get(0).level().dimension() == Galaxies.key(1, Galaxies.Part.END)),
				"galaxy 1's moon's frame should lead to galaxy 1's End");
	}

	/** Galaxy 2 reached, the world saved and quit, and opened again: the player is still in galaxy 2, and it is still there. */
	static void checkReopened(ClientGameTestContext context) {
		TestWorldSave save;

		try (TestSingleplayerContext world = context.worldBuilder().adjustSettings(OuterCraftClientGameTest::useUniverseWorldType).create()) {
			command(world.getServer(), "execute as @p run oc galaxy go 2");
			context.waitFor(mc -> mc.level != null && Galaxies.number(mc.level) == 2 && Universe.layout().galaxy() == 2, 1200);
			world.getConnection().waitForChunksRender();
			save = world.getWorldSave();
		}

		try (TestSingleplayerContext world = save.open()) {
			context.waitFor(mc -> mc.level != null && Galaxies.number(mc.level) == 2 && Universe.layout().galaxy() == 2, 1200);
			check(world.getServer().computeOnServer(s -> GalaxyWorlds.allMade(s).contains(2) && s.getPlayerList().getPlayers().get(0).level().dimension()
					== Galaxies.key(2, Galaxies.Part.UNIVERSE)), "galaxy 2 should be opened again with the world, the player still in it");
			OuterCraft.LOGGER.info("Reopened: the player is still in galaxy 2");
		}
	}

	/** To a place in the player's own dimension (the plain teleport goes to the command's, the overworld). */
	private static void teleport(TestServerContext server, double x, double y, double z, float yaw, float pitch) {
		command(server, String.format(java.util.Locale.ROOT, "execute as @p at @s run tp @s %.4f %.4f %.4f %.2f %.2f", x, y, z, yaw, pitch));
	}

	private static Universe galaxyOne(TestServerContext server) {
		return server.computeOnServer(GalaxiesChecks::galaxyOneOn);
	}

	private static Universe galaxyOneOn(net.minecraft.server.MinecraftServer s) {
		return UniverseDimension.universe(GalaxyWorlds.level(s, 1, Galaxies.Part.UNIVERSE));
	}
}
