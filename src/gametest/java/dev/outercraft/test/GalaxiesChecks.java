package dev.outercraft.test;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Locale;
import java.util.UUID;
import java.util.function.Function;
import java.util.function.Predicate;

import org.joml.Vector3d;

import com.mojang.authlib.GameProfile;

import net.fabricmc.fabric.api.client.gametest.v1.context.ClientGameTestContext;
import net.fabricmc.fabric.api.client.gametest.v1.context.TestServerConnection;
import net.fabricmc.fabric.api.client.gametest.v1.context.TestServerContext;
import net.fabricmc.fabric.api.client.gametest.v1.context.TestSingleplayerContext;
import net.fabricmc.fabric.api.client.gametest.v1.world.TestWorldSave;
import net.fabricmc.fabric.api.entity.FakePlayer;
import net.minecraft.client.Minecraft;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.network.protocol.game.ClientboundPlayerInfoRemovePacket;
import net.minecraft.network.protocol.game.ClientboundPlayerInfoUpdatePacket;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.Difficulty;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.boss.enderdragon.EndCrystal;
import net.minecraft.world.entity.boss.enderdragon.EnderDragon;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.EndPortalFrameBlock;
import net.minecraft.world.level.levelgen.Heightmap;
import net.minecraft.world.phys.AABB;

import dev.outercraft.OuterCraft;
import dev.outercraft.client.ClientSystem;
import dev.outercraft.client.render.DistantBodies;
import dev.outercraft.client.render.GalaxyGlows;
import dev.outercraft.environment.LocalAir;
import dev.outercraft.environment.Terraforming;
import dev.outercraft.galaxy.Galaxies;
import dev.outercraft.galaxy.GalaxyFights;
import dev.outercraft.galaxy.GalaxyGate;
import dev.outercraft.galaxy.GalaxyPlaces;
import dev.outercraft.galaxy.GalaxyWorlds;
import dev.outercraft.lod.FarGround;
import dev.outercraft.math.CubeFace;
import dev.outercraft.math.FaceTransform;
import dev.outercraft.nether.NetherLayers;
import dev.outercraft.nether.StarCrossings;
import dev.outercraft.universe.BodySpec;
import dev.outercraft.universe.EndPortalCore;
import dev.outercraft.universe.Frame;
import dev.outercraft.universe.SystemGenerator;
import dev.outercraft.universe.Universe;
import dev.outercraft.universe.UniverseDimension;

import static dev.outercraft.test.OuterCraftClientGameTest.check;
import static dev.outercraft.test.OuterCraftClientGameTest.click;
import static dev.outercraft.test.OuterCraftClientGameTest.command;
import static dev.outercraft.test.OuterCraftClientGameTest.settle;
import static dev.outercraft.test.OuterCraftClientGameTest.waitToLand;

/**
 * Phase 7f: other galaxies, made as they are reached, each its own universe and Nether, reached through home's End, where
 * each has its island and dragon among the outer islands (since 2026-12-17).
 */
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
		checkSameRules(server, 1);
		String name = frame.body().name();
		OuterCraft.LOGGER.info("In galaxy 1 ({}, {} pc): on {}, its star {}, {} bodies", there.shape().type(), Math.round(there.shape().radius()), name, there.star().name(),
				there.bodies().size());
		check(!name.equals("Cradle"), "galaxy 1's living world should have a name of its own, not " + name);
		check(context.computeOnClient(mc -> ClientSystem.current().bodies().equals(there.bodies())), "the client should draw galaxy 1's bodies");
		command(server, "execute as @p at @s run oc time until midnight");
		context.runOnClient(mc -> {
			mc.player.setXRot(-60);
			mc.gui.hud.getChat().clearMessages(false);
		});
		context.waitTicks(60);
		context.takeScreenshot("phase7f-galaxy-1-night-sky");

		// Its End is home's: onto its island there.
		command(server, "execute as @p run oc galaxy go 1 end");
		context.waitFor(mc -> mc.level != null && mc.level.dimension() == Level.END, 600);
		settle(context, connection);
		BlockPos island = islandOf(server, 1);
		double[] onIsland = server.computeOnServer(s -> {
			ServerPlayer player = s.getPlayerList().getPlayers().get(0);
			return new double[] {player.getX() - island.getX(), player.getY(), player.getZ() - island.getZ()};
		});
		OuterCraft.LOGGER.info("Galaxy 1's island in home's End at {}: put {} {} {} from its middle", island.toShortString(), onIsland[0], onIsland[1], onIsland[2]);
		check(Math.hypot(onIsland[0], onIsland[2]) < 20 && onIsland[1] > 40, "galaxy 1's End should be its island in home's End: " + Arrays.toString(onIsland));
		check(server.computeOnServer(s -> GalaxyFights.fight(s, 1) == null), "galaxy 1's dragon should sleep while home's lives");

		command(server, "execute as @p run oc galaxy go 1 nether");
		context.waitFor(mc -> mc.level != null && Galaxies.isNether(mc.level) && Galaxies.number(mc.level) == 1, 600);
		check(server.computeOnServer(s -> NetherLayers.is(s.getPlayerList().getPlayers().get(0).level())), "galaxy 1's Nether should be laid out in layers");
		check(server.computeOnServer(s -> Galaxies.universeOf(s.getPlayerList().getPlayers().get(0).level()) == galaxyOneOn(s)), "galaxy 1's Nether should be galaxy 1's universe's");
		context.waitTicks(40);

		// Its home star's gateway, as the Nether's service takes one through it (in that Nether's tick, so in its galaxy): out on galaxy 1's star.
		server.runOnServer(s -> Universe.within(galaxyOneOn(s), () -> {
			StarCrossings.toStar(s.getPlayerList().getPlayers().get(0), 0);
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
	 * Another galaxy's dimensions go by the world's game rules, difficulty and clock, as the game's own do. (Until 2026-12-26 they had
	 * the game's defaults: whoever died there lost their things, "keep inventory" or not.)
	 */
	private static void checkSameRules(TestServerContext server, int galaxy) {
		List<String> apart = server.computeOnServer(s -> {
			List<String> found = new ArrayList<>();
			Difficulty before = s.overworld().getDifficulty();
			s.setDifficulty(before == Difficulty.HARD ? Difficulty.EASY : Difficulty.HARD, true);

			for (Galaxies.Part part : List.of(Galaxies.Part.UNIVERSE, Galaxies.Part.NETHER)) {
				ServerLevel level = GalaxyWorlds.level(s, galaxy, part);

				if (level.getGameRules() != s.getGameRules() || level.getDifficulty() != s.overworld().getDifficulty() || level.clockManager() != s.clockManager()) {
					found.add(part + ": " + level.getDifficulty() + " and not " + s.overworld().getDifficulty() + ", rules the same " + (level.getGameRules() == s.getGameRules())
							+ ", clock the same " + (level.clockManager() == s.clockManager()));
				}
			}

			s.setDifficulty(before, true);
			return found;
		});
		check(apart.isEmpty(), "galaxy " + galaxy + " should have the world's rules, difficulty and clock: " + apart);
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

		// Its island, under its glow, among the outer islands; and galaxy 3's, never reached.
		BlockPos island = islandOf(server, 1), third = islandOf(server, 3);
		int[] tops = server.computeOnServer(s -> {
			ServerLevel end = s.getLevel(Level.END);
			// Their chunks made first (the height of one not loaded is the world's bottom).
			end.getChunk(island.getX() >> 4, island.getZ() >> 4);
			end.getChunk((island.getX() + 70) >> 4, island.getZ() >> 4);
			end.getChunk(third.getX() >> 4, third.getZ() >> 4);
			return new int[] {end.getHeight(Heightmap.Types.MOTION_BLOCKING, island.getX(), island.getZ()),
					end.getHeight(Heightmap.Types.MOTION_BLOCKING, island.getX() + 70, island.getZ()),
					end.getHeight(Heightmap.Types.MOTION_BLOCKING, third.getX(), third.getZ())};
		});
		OuterCraft.LOGGER.info("Islands' tops: galaxy 1's middle {}, 70 out {}; galaxy 3's {}", tops[0], tops[1], tops[2]);
		check(tops[0] > 40 && tops[1] > 30 && tops[2] > 40, "each galaxy's island should be there: " + Arrays.toString(tops));
		check(!server.computeOnServer(s -> GalaxyWorlds.allMade(s).contains(3)), "galaxy 3 should not have been made, its island there all the same");

		// Shut: near its island, its dragon sleeps.
		teleport(server, island.getX() + 60, 100, island.getZ(), 90, 20);
		context.waitTicks(60);
		check(server.computeOnServer(s -> GalaxyFights.fight(s, 1) == null), "galaxy 1's dragon should sleep while the ways are shut");

		// Open: its fight begins, its spikes and crystals put up, its dragon over its island.
		command(server, "execute as @p run oc galaxy open");
		int[] dragons = {0};

		for (int i = 0; i < 60 && dragons[0] == 0; i++) {
			context.waitTicks(10);
			dragons[0] = server.computeOnServer(s -> dragonsOf(s, island).size());
		}

		check(dragons[0] == 1, "galaxy 1's island should have its own dragon: " + dragons[0]);
		int crystals = server.computeOnServer(s -> s.getLevel(Level.END).getEntitiesOfClass(EndCrystal.class,
				new AABB(island).inflate(60, 300, 60)).size());
		check(crystals >= 8, "galaxy 1's island should have its spikes' crystals: " + crystals);
		// Its dragon stays round its own island (not off to the End's middle).
		context.waitTicks(300);
		double strayed = server.computeOnServer(s -> dragonsOf(s, island).stream().mapToDouble(d -> Math.hypot(d.getX() - island.getX(), d.getZ() - island.getZ())).max().orElse(-1));
		OuterCraft.LOGGER.info("Galaxy 1's dragon woke, {} crystals; 15 s later {} blocks from its island's middle", crystals, Math.round(strayed));
		check(strayed >= 0 && strayed < 200, "galaxy 1's dragon should keep round its island: " + strayed);
		context.runOnClient(mc -> mc.gui.hud.getChat().clearMessages(false));
		context.takeScreenshot("phase7f-galaxy-1-island");

		// And galaxy 1's glow open, from a little way off.
		teleport(server, glow.x + 900, glow.y + 100, glow.z + 300, 105, 8);
		server.runOnServer(OuterCraftClientGameTest::letPlayerHover);
		context.waitTicks(40);
		context.runOnClient(mc -> mc.gui.hud.getChat().clearMessages(false));
		context.takeScreenshot("phase7f-glow-open");
	}

	/**
	 * Galaxy 1's dragon killed: its exit portal on its island opens, and leads on into galaxy 1, onto its living world.
	 * That world's moon's core frame filled with eyes leads back to galaxy 1's island; an Eye of Ender thrown on the living
	 * world flies the way the moon is.
	 */
	private static void checkDragonAndPortals(ClientGameTestContext context, TestServerContext server, TestServerConnection connection) {
		BlockPos island = islandOf(server, 1);
		command(server, "execute as @p run oc galaxy go 1 end");
		context.waitFor(mc -> mc.level != null && mc.level.dimension() == Level.END, 600);
		settle(context, connection);
		check(server.computeOnServer(s -> dragonsOf(s, island).size()) == 1, "galaxy 1's island should have its dragon");
		server.runOnServer(s -> dragonsOf(s, island).forEach(dragon -> dragon.kill(s.getLevel(Level.END))));

		for (int i = 0; i < 60 && !server.computeOnServer(s -> GalaxyFights.killed(s, 1)); i++) {
			context.waitTicks(10);
		}

		check(server.computeOnServer(s -> GalaxyFights.killed(s, 1)), "galaxy 1's dragon should be dead");
		check(!server.computeOnServer(s -> s.getLevel(Level.END).getDragonFight().hasPreviouslyKilledDragon()), "home's dragon should be untouched by galaxy 1's");
		BlockPos portal = null;

		for (int i = 0; i < 20 && portal == null; i++) {
			context.waitTicks(10);
			portal = server.computeOnServer(s -> {
				ServerLevel end = s.getLevel(Level.END);

				for (BlockPos pos : BlockPos.betweenClosed(island.offset(-4, end.getMinY() + 1, -4), island.offset(4, 120, 4))) {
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

						if (state.is(Blocks.END_PORTAL_FRAME) && !state.getValue(EndPortalFrameBlock.HAS_EYE)) {
							click(player, level, Items.ENDER_EYE, at.apply(new int[] {x, z}), Direction.UP);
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
		context.waitFor(mc -> mc.level != null && mc.level.dimension() == Level.END, 600);
		double back = server.computeOnServer(s -> {
			ServerPlayer player = s.getPlayerList().getPlayers().get(0);
			return player.level().dimension() == Level.END ? Math.hypot(player.getX() - island.getX(), player.getZ() - island.getZ()) : -1;
		});
		check(back >= 0 && back < 20, "galaxy 1's moon's frame should lead back to galaxy 1's island: " + back);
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
			checkSameRules(world.getServer(), 2);
			OuterCraft.LOGGER.info("Reopened: the player is still in galaxy 2");
		}
	}

	/**
	 * Two players in two galaxies at once, on a dedicated server (where the client knows only what it is sent): a stand-in
	 * (a player the server holds, with no client of its own) on galaxy 2's living world while the client stays on Cradle.
	 * What happens in galaxy 2 meanwhile (a platform built, its moon terraformed halfway, something dropped) is galaxy 2's
	 * alone: the client is told nothing of it that changes home, and stays in home's universe. Then the client goes to
	 * galaxy 2: told its universe, the platform's far ground and the moon's air, it sees the stand-in. On galaxy 2's island
	 * in home's End; and back home, home's far ground is as it was. Screenshot of the stand-in by the platform.
	 */
	static void checkTwoAtOnce(ClientGameTestContext context, TestServerContext server, TestServerConnection connection, Universe home) {
		int cradle = home.home().number();
		BodySpec pebble = home.body(SystemGenerator.HOME_MOON);
		int[] homeChanges = context.computeOnClient(mc -> DistantBodies.groundChanges(cradle));
		long started = System.nanoTime();
		Universe two = server.computeOnServer(s -> UniverseDimension.universe(GalaxyWorlds.level(s, 2, Galaxies.Part.UNIVERSE)));
		BodySpec world = two.home(), moon = two.body(SystemGenerator.HOME_MOON);
		OuterCraft.LOGGER.info("Two galaxies at once: galaxy 2 made on the dedicated server in {} ms ({}, {} bodies, its living world {}, its moon {})",
				(System.nanoTime() - started) / 1_000_000, two.shape().type(), two.bodies().size(), world.name(), moon.name());
		check(world.number() == cradle && !world.name().equals(home.home().name()), "galaxy 2's living world should share Cradle's number, not its name: " + world.name());

		// The stand-in on galaxy 2's living world's top face, its chunk kept loaded as a real player's is.
		FaceTransform top = world.faceTransform(CubeFace.POS_Y);
		int x = top.originX() + 6, z = top.originZ() + 6;
		int[] visitor = server.computeOnServer(s -> {
			ServerLevel level = GalaxyWorlds.level(s, 2, Galaxies.Part.UNIVERSE);
			int ground = groundIn(level, x, z);
			GameProfile profile = new GameProfile(UUID.nameUUIDFromBytes("outercraft-stand-in-Visitor".getBytes()), "Visitor");
			FakePlayer player = FakePlayer.get(level, profile);
			player.setPos(x + 0.5, ground, z + 0.5);
			level.setChunkForced(x >> 4, z >> 4, true);
			s.getPlayerList().broadcastAll(ClientboundPlayerInfoUpdatePacket.createPlayerInitializing(List.of(player)));
			level.addNewPlayer(player);
			return new int[] {player.getId(), ground};
		});

		// Meanwhile in galaxy 2: a platform of gold, built; its moon terraformed halfway; a
		// stone dropped beside the stand-in.
		// As wide as home's far-builds platform: enough of a patch of tiles to show from afar.
		int wide = 64;
		int px = x + 8, pz = z + 8;
		int[] item = server.computeOnServer(s -> {
			ServerLevel level = GalaxyWorlds.level(s, 2, Galaxies.Part.UNIVERSE);

			for (int bx = px; bx < px + wide; bx++) {
				for (int bz = pz; bz < pz + wide; bz++) {
					int ground = groundIn(level, bx, bz);

					for (int y = ground; y < ground + 6; y++) {
						level.setBlock(new BlockPos(bx, y, bz), Blocks.GOLD_BLOCK.defaultBlockState(), 2);
					}
				}
			}

			FarGround.flush(s);
			Terraforming.set(s, 2, moon, 0.55);
			ItemEntity stone = new ItemEntity(level, x + 2.5, visitor[1] + 12, z + 0.5,
					new ItemStack(Items.STONE));
			stone.setUnlimitedLifetime();
			level.addFreshEntity(stone);
			return new int[] {stone.getId(), groundIn(level, x + 2, z)};
		});
		context.waitTicks(80);
		String there = server.computeOnServer(s -> {
			ServerLevel level = GalaxyWorlds.level(s, 2, Galaxies.Part.UNIVERSE);
			Entity stone = level.getEntity(item[0]);
			return FarGround.tilesOf(s, 2, world.number()).size() + " tiles changed in galaxy 2 (home's Cradle " + FarGround.tilesOf(cradle).size()
					+ "); its moon " + Math.round(100 * Terraforming.progress(2, moon)) + "% (home's " + Math.round(100 * Terraforming.progress(0, pebble))
					+ "%); the stone " + (stone == null ? "gone" : String.format(Locale.ROOT, "%.1f above the ground, fallen %.1f, %s, on %s", stone.getY() - item[1],
					visitor[1] + 12 - stone.getY(), stone.onGround() ? "landed" : "not landed", level.getBlockState(stone.blockPosition().below()).getBlock().getName().getString()));
		});
		OuterCraft.LOGGER.info("Two galaxies at once, the server: {}", there);
		check(server.computeOnServer(s -> !FarGround.tilesOf(s, 2, world.number()).isEmpty()), "galaxy 2's platform should change its far model's tiles: " + there);
		check(server.computeOnServer(s -> Terraforming.progress(2, moon) > 0.5 && Terraforming.progress(0, pebble) == 0),
				"galaxy 2's moon should be halfway terraformed, home's Pebble not at all: " + there);
		check(server.computeOnServer(s -> {
			Entity stone = GalaxyWorlds.level(s, 2, Galaxies.Part.UNIVERSE).getEntity(item[0]);
			// Fallen and landed (on the ground, or on whatever grows there).
			return stone != null && stone.onGround() && stone.getY() < visitor[1] + 8;
		}), "the stone dropped in galaxy 2 should have fallen to its ground while the client was in home's: " + there);

		// The client, in home all the while: still in home's universe, its far ground and air untouched by galaxy 2's.
		context.waitFor(mc -> Terraforming.progress(2, moon) > 0.5, 200);
		String here = context.computeOnClient(mc -> "galaxy " + Universe.layout().galaxy() + ", " + Universe.layout().home().name() + "; Cradle's far ground "
				+ (Arrays.equals(DistantBodies.groundChanges(cradle), homeChanges) ? "as it was" : "CHANGED") + "; Pebble "
				+ Math.round(100 * Terraforming.progress(pebble)) + "%, " + LocalAir.air(pebble));
		OuterCraft.LOGGER.info("Two galaxies at once, the client in home: {}", here);
		check(here.startsWith("galaxy 0, " + home.home().name() + "; Cradle's far ground as it was; Pebble 0%"), "the client in home should know nothing of galaxy 2's changes: " + here);
		check(context.computeOnClient(mc -> mc.level.getEntity(visitor[0]) == null), "the client in home should not be sent galaxy 2's stand-in");

		// To galaxy 2, by the stand-in.
		command(server, "execute as @p run oc galaxy go 2");
		context.waitFor(mc -> mc.level != null && Galaxies.number(mc.level) == 2 && Universe.layout().galaxy() == 2, 1200);
		settle(context, connection);
		server.runOnServer(s -> {
			ServerPlayer player = s.getPlayerList().getPlayers().get(0);
			player.getAbilities().flying = true;
			player.onUpdateAbilities();
		});
		teleport(server, x - 8.5, visitor[1] + 4, z + 0.5, -90, 15);
		settle(context, connection);
		waitOrSay(context, mc -> mc.level.getEntity(visitor[0]) != null, 300, "the client in galaxy 2 should be sent the stand-in there");
		waitOrSay(context, mc -> DistantBodies.groundChanges(world.number()).length > 0, 300,
				"the client in galaxy 2 should be told of its platform's far ground (server: " + server.computeOnServer(s -> FarGround.everything(
						s.getPlayerList().getPlayers().get(0)).size()) + " bodies to tell)");
		String inTwo = context.computeOnClient(mc -> "galaxy " + Universe.layout().galaxy() + ", " + Universe.layout().home().name() + "; the stand-in "
				+ (mc.level.getEntity(visitor[0]) != null ? "seen" : "not seen") + "; the platform's tiles " + DistantBodies.groundChanges(world.number()).length / 3
				+ "; its moon " + Math.round(100 * Terraforming.progress(Universe.layout().body(SystemGenerator.HOME_MOON))) + "%");
		OuterCraft.LOGGER.info("Two galaxies at once, the client in galaxy 2: {}", inTwo);
		check(context.computeOnClient(mc -> Universe.layout().bodies().equals(two.bodies())), "in galaxy 2 the client should be told its universe: " + inTwo);
		check(inTwo.contains("the stand-in seen"), "in galaxy 2 the client should see the stand-in there: " + inTwo);
		check(!inTwo.contains("tiles 0;"), "in galaxy 2 the client should be told of its platform: " + inTwo);
		check(inTwo.endsWith("its moon 55%"), "in galaxy 2 the client should read its own moon's air: " + inTwo);
		context.runOnClient(mc -> mc.gui.hud.getChat().clearMessages(false));
		context.waitTicks(10);
		context.takeScreenshot("phase7f-dedicated-server-galaxy-2-stand-in");

		// Galaxy 2's island in home's End.
		command(server, "execute as @p run oc galaxy go 2 end");
		context.waitFor(mc -> mc.level != null && mc.level.dimension() == Level.END, 600);
		settle(context, connection);
		BlockPos island = islandOf(server, 2);
		double fromIsland = server.computeOnServer(s -> {
			ServerPlayer player = s.getPlayerList().getPlayers().get(0);
			return Math.hypot(player.getX() - island.getX(), player.getZ() - island.getZ());
		});
		OuterCraft.LOGGER.info("Two galaxies at once: on galaxy 2's island in home's End, {} blocks from its middle", Math.round(fromIsland));
		check(fromIsland < 20, "galaxy 2's End should be its island in home's End on a dedicated server: " + fromIsland);

		// Home again: home's far ground as it was, galaxy 2's left there.
		command(server, "execute as @p run oc galaxy go 0");
		context.waitFor(mc -> mc.level != null && Galaxies.number(mc.level) == 0 && UniverseDimension.is(mc.level) && Universe.layout().galaxy() == 0, 1200);
		settle(context, connection);
		context.waitFor(mc -> Arrays.equals(DistantBodies.groundChanges(cradle), homeChanges), 300);
		check(context.computeOnClient(mc -> Universe.layout().bodies().equals(home.bodies()) && mc.level.getEntity(visitor[0]) == null
				&& Terraforming.progress(pebble) == 0), "home again, the client should be in home's universe, as it was");
		check(server.computeOnServer(s -> GalaxyWorlds.level(s, 2, Galaxies.Part.UNIVERSE).getEntity(visitor[0]) != null), "the stand-in should still be in galaxy 2");

		server.runOnServer(s -> {
			ServerLevel level = GalaxyWorlds.level(s, 2, Galaxies.Part.UNIVERSE);

			if (level.getEntity(visitor[0]) instanceof ServerPlayer player) {
				level.removePlayerImmediately(player, Entity.RemovalReason.DISCARDED);
				s.getPlayerList().broadcastAll(new ClientboundPlayerInfoRemovePacket(List.of(player.getUUID())));
			}

			level.setChunkForced(x >> 4, z >> 4, false);
			Terraforming.set(s, 2, moon, 0);
		});
	}

	/** Waits for something, failing with what was waited for. */
	private static void waitOrSay(ClientGameTestContext context, Predicate<Minecraft> what, int ticks, String failing) {
		try {
			context.waitFor(what, ticks);
		} catch (AssertionError e) {
			throw new AssertionError(failing, e);
		}
	}

	/** The first free cell over the ground of a column of a level, its chunk made if need be. */
	private static int groundIn(ServerLevel level, int x, int z) {
		return level.getChunkAt(new BlockPos(x, 0, z)).getHeight(Heightmap.Types.MOTION_BLOCKING, x, z) + 1;
	}

	/** To a place in the player's own dimension (the plain teleport goes to the command's, the overworld). */
	private static void teleport(TestServerContext server, double x, double y, double z, float yaw, float pitch) {
		command(server, String.format(Locale.ROOT, "execute as @p at @s run tp @s %.4f %.4f %.4f %.2f %.2f", x, y, z, yaw, pitch));
	}

	/** Galaxy {@code galaxy}'s island's middle in home's End. */
	private static BlockPos islandOf(TestServerContext server, int galaxy) {
		return server.computeOnServer(s -> GalaxyFights.origin(Galaxies.shapeSeed(s.overworld().getSeed()), galaxy));
	}

	/** The dragons of the island at {@code island} (its fight's). */
	private static List<? extends EnderDragon> dragonsOf(MinecraftServer s, BlockPos island) {
		return s.getLevel(Level.END).getDragons().stream().filter(d -> d.getFightOrigin().equals(island) && d.isAlive()).toList();
	}

	private static Universe galaxyOne(TestServerContext server) {
		return server.computeOnServer(GalaxiesChecks::galaxyOneOn);
	}

	private static Universe galaxyOneOn(MinecraftServer s) {
		return UniverseDimension.universe(GalaxyWorlds.level(s, 1, Galaxies.Part.UNIVERSE));
	}
}
