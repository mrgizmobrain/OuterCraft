package dev.outercraft.test;

import java.util.Arrays;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.TreeMap;
import java.util.function.IntPredicate;
import java.util.stream.StreamSupport;

import org.joml.Vector3d;
import org.joml.Vector3i;
import org.jspecify.annotations.Nullable;

import net.fabricmc.fabric.api.client.gametest.v1.context.ClientGameTestContext;
import net.fabricmc.fabric.api.client.gametest.v1.context.TestServerConnection;
import net.fabricmc.fabric.api.client.gametest.v1.context.TestServerContext;
import net.minecraft.commands.arguments.EntityAnchorArgument;
import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.Display;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.animal.squid.GlowSquid;
import net.minecraft.world.entity.animal.squid.Squid;
import net.minecraft.world.item.DyeColor;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.Vec3;

import dev.outercraft.OuterCraft;
import dev.outercraft.client.render.ShootingStars;
import dev.outercraft.environment.Geysers;
import dev.outercraft.environment.ImpactSites;
import dev.outercraft.environment.Impacts;
import dev.outercraft.math.CubeFace;
import dev.outercraft.math.FaceTransform;
import dev.outercraft.universe.BodySpec;
import dev.outercraft.universe.Frame;
import dev.outercraft.universe.PlanetType;
import dev.outercraft.universe.Universe;
import dev.outercraft.worldgen.CraterField;
import dev.outercraft.worldgen.GiantClouds;
import dev.outercraft.worldgen.IcyMoon;
import dev.outercraft.worldgen.PlanetTerrain;

import static dev.outercraft.test.OuterCraftClientGameTest.*;
import static dev.outercraft.test.PlanetChecks.*;

/**
 * Moons and gas giants: craters and impacts on Pebble, icy and volcanic moons, and what gas giants give. Sections of {@link OuterCraftClientGameTest}.
 */
final class MoonChecks {
	private MoonChecks() {
	}

	/**
	 * 6c.3 milestone 3: Pebble's biggest crater, as built. Its rim stands above its floor, the floor
	 * is impact melt (or ice), and under its middle lies a meteorite, an unsmelted core in a smelted
	 * rind. A trench cut through the meteorite shows it in section. Screenshots of the crater from its
	 * rim and of the meteorite.
	 */
	static void checkCraters(ClientGameTestContext context, TestServerContext server, TestServerConnection connection, BodySpec moon) {
		CraterField.Crater crater = PlanetTerrain.of(moon).craters().biggest();
		int r = moon.halfWidth();
		CubeFace face = CubeFace.owner(crater.x(), crater.y(), crater.z());
		Vector3d local = face.bodyToLocal().apply(new Vector3d(crater.x(), crater.y(), crater.z()), new Vector3d());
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
			Map<String, Integer> tops = new TreeMap<>();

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
					Vector3d point = terrain.surfacePoint(face, x, z, g, new Vector3d());
					CraterField.Spot spot = terrain.craters().spotAt(point.x, point.y, point.z);

					if (spot.crater() == null || spot.crater().order() != crater.order() || spot.zone() != CraterField.Zone.FLOOR) {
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
					String name = BuiltInRegistries.BLOCK.getKey(top.getBlock()).getPath();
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
		Vector3d m = crater.meteoriteCenter(r, new Vector3d());
		FaceTransform owner = moon.faceTransform(CubeFace.owner(m.x, m.y, m.z));
		Vector3d middle = owner.bodyToPlot(m, new Vector3d());
		String found = server.computeOnServer(s -> {
			ServerLevel level = s.overworld();
			Map<String, Integer> blocks = new TreeMap<>();
			int reach = (int) Math.ceil(crater.meteorite() * 1.2);

			for (int dx = -reach; dx <= reach; dx++) {
				for (int dy = -reach; dy <= reach; dy++) {
					for (int dz = -reach; dz <= reach; dz++) {
						BlockState state = level.getBlockState(BlockPos.containing(middle.x + dx, middle.y + dy, middle.z + dz));
						String name = BuiltInRegistries.BLOCK.getKey(state.getBlock()).getPath();

						if (name.startsWith("raw_") || name.equals("iron_block") || name.equals("copper_block") || name.equals("gold_block") || name.equals("coal_block")
								|| name.equals("magma_block") || name.equals("obsidian") || name.equals("blackstone") || name.startsWith("diamond_")
								|| name.equals("iron_ore") || name.equals("copper_ore") || name.equals("gold_ore") || name.equals("coal_ore")) {
							blocks.merge(name, 1, Integer::sum);
						}
					}
				}
			}

			return blocks.toString();
		});
		OuterCraft.LOGGER.info("The meteorite under the crater's middle: {}", found);
		check(found.contains("raw_") || found.contains("_ore=") || found.contains("coal_block"), "the meteorite should have an unsmelted core of ore: " + found);
		check(found.contains("magma_block") || found.contains("obsidian") || found.contains("blackstone"), "the meteorite should have a smelted rind: " + found);
		// (Its blocks, raw or smelted, say its kind; ore could be the ground's own.)
		check(java.util.stream.Stream.of("iron", "copper", "gold", "coal").filter(kind -> found.contains(kind + "_block")).count() == 1,
				"the meteorite should be of one kind of ore: " + found);

		// From the rim, across the crater.
		server.runOnServer(OuterCraftClientGameTest::letPlayerHover);
		Vector3d from = face.localToBody().apply(new Vector3d(local.x + 1.15 * crater.radius(), r + crater.rim() + 6, local.z + 0.3 * crater.radius()), new Vector3d());
		Vector3d at = face.localToBody().apply(new Vector3d(local.x - 0.3 * crater.radius(), r - crater.depth(), local.z), new Vector3d());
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
	static void checkImpacts(ClientGameTestContext context, TestServerContext server, TestServerConnection connection, Universe universe) {
		BodySpec pebble = universe.byName("pebble").orElseThrow(), cradle = universe.home();
		command(server, "gamemode creative @p");
		server.runOnServer(s -> Impacts.rateForTests = 0);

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
				BlockPos g = Impacts.ground(s.overworld(), bx + 10 * i, bz);
				heights[i] = g == null ? Integer.MIN_VALUE : g.getY();
			}

			return heights;
		});
		check(Arrays.stream(ground).allMatch(h -> h != Integer.MIN_VALUE), "there should be ground along the base test's line: " + Arrays.toString(ground));
		BlockPos base = new BlockPos(bx, ground[0] + 1, bz);
		IntPredicate allowedAt = i -> server.computeOnServer(s -> Impacts.siteAllowed(s.overworld(), new BlockPos(bx + 10 * i, ground[i], bz)));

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
		server.runOnServer(s -> s.overworld().getChunkAt(new BlockPos(bx + 20, 0, bz)).setInhabitedTime(ImpactSites.LIVED_IN));
		boolean livedIn = allowedAt.test(2);
		server.runOnServer(s -> s.overworld().getChunkAt(new BlockPos(bx + 20, 0, bz)).setInhabitedTime(0));
		boolean nextToPlayer = server.computeOnServer(s -> {
			ServerPlayer player = s.getPlayerList().getPlayers().get(0);
			BlockPos g = Impacts.ground(s.overworld(), player.getBlockX() + 10, player.getBlockZ());
			s.overworld().getGameRules().set(Impacts.SPARE_BASES, false, s);
			boolean allowed = g != null && Impacts.siteAllowed(s.overworld(), g);
			s.overworld().getGameRules().set(Impacts.SPARE_BASES, true, s);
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
		server.runOnServer(s -> Impacts.rateForTests = 1e6);
		context.waitTicks(40);
		int whileOff = server.computeOnServer(s -> Impacts.falling());
		command(server, "gamerule outercraft:asteroid_impacts true");
		int whileOn = 0;

		for (int i = 0; i < 40 && whileOn == 0; i++) {
			context.waitTick();
			whileOn = server.computeOnServer(s -> Impacts.falling());
		}

		server.runOnServer(s -> Impacts.rateForTests = 0);
		OuterCraft.LOGGER.info("With impacts made very common: {} falling while the game rule was off, {} once it was on", whileOff, whileOn);
		check(whileOff == 0, "no meteor should come down while the game rule is off");
		check(whileOn > 0, "meteors should come down once the game rule is on");
		waitForImpacts(context, server);
		server.runOnServer(s -> Impacts.rateForTests = 0);

		// Shooting stars: none over airless Pebble, some over Cradle at night.
		context.runOnClient(mc -> ShootingStars.launchForTests = 3);
		context.waitTicks(5);
		int onPebble = context.computeOnClient(mc -> ShootingStars.showing());
		context.runOnClient(mc -> ShootingStars.launchForTests = 0);
		command(server, "execute as @p run oc tp cradle top");
		settle(context, connection);
		server.runOnServer(OuterCraftClientGameTest::letPlayerHover);
		command(server, "execute as @p at @s run tp @s ~ ~30 ~");
		command(server, "execute as @p at @s run oc time until midnight");
		context.waitTicks(20);
		context.runOnClient(mc -> {
			mc.player.setXRot(-60);
			mc.gui.hud.getChat().clearMessages(false);
			ShootingStars.launchForTests = 6;
		});
		context.waitTicks(8);
		int onCradle = context.computeOnClient(mc -> ShootingStars.showing());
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
	static void watchImpact(ClientGameTestContext context, TestServerContext server, TestServerConnection connection, String body, int[] site, FaceTransform map,
			String fallingShot, @Nullable String craterShot, boolean checkMeteorite) {
		command(server, "execute as @p run oc tp " + body + " top " + (site[0] - map.originX() - 40) + " " + (site[2] - map.originZ()));
		settle(context, connection);
		server.runOnServer(OuterCraftClientGameTest::letPlayerHover);
		command(server, "execute as @p at @s run oc time until noon");
		Integer before = server.computeOnServer(s -> {
			BlockPos g = Impacts.ground(s.overworld(), site[0], site[2]);
			return g == null ? null : g.getY();
		});
		check(before != null, "there should be dry ground to call a meteor down on at " + site[0] + ", " + site[2]);
		teleport(server, site[0] - 39.5, before + 20, site[2] + 0.5, -90, 20);
		settle(context, connection);
		command(server, "execute as @p at @s run oc impact at " + site[0] + " " + site[2]);
		check(server.computeOnServer(s -> Impacts.falling()) == 1, "one meteor should be falling");

		// Mid-fall, look at it.
		context.waitTicks(45);
		boolean seen = context.computeOnClient(mc -> {
			Vec3 eye = mc.player.getEyePosition();
			Optional<Entity> rock = StreamSupport.stream(mc.level.entitiesForRendering().spliterator(), false)
					.filter(e -> e instanceof Display.BlockDisplay).min(Comparator.comparingDouble(e -> e.distanceToSqr(eye)));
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
			BlockPos strike = Impacts.lastStrike;

			if (strike == null) {
				return new String[] {"none", "", ""};
			}

			BlockPos g = Impacts.ground(level, site[0], site[2]);
			Map<String, Integer> blocks = new TreeMap<>();

			for (BlockPos at : BlockPos.betweenClosed(strike.offset(-3, -4, -3), strike.offset(3, 3, 3))) {
				String name = BuiltInRegistries.BLOCK.getKey(level.getBlockState(at).getBlock()).getPath();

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
			check(after[2].contains("raw_") || after[2].contains("coal_"), "a meteorite with a raw core should lie in the crater's middle: " + after[2]);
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
	 * 6c.4 milestone 5: what a gas giant gives. Its islands hold ore by their band (copper, gold and
	 * redstone in the belts, lapis and diamonds in the blue ice, gilded blackstone and ancient debris
	 * over the lava); the outer layer of its rocky core has veins of raw iron and gold and plenty of
	 * deep ore. Squid and glow squid come round a player down in its gas, swim there without falling or
	 * running out of air. Screenshots of a room cut in the core and of squid in the gas.
	 */
	static void checkGasGiantRewards(ClientGameTestContext context, TestServerContext server, TestServerConnection connection, Universe universe) {
		BodySpec body = universe.bodies().stream().filter(b -> b.kind() == BodySpec.Kind.PLANET && universe.type(b) == PlanetType.GAS_GIANT).findFirst()
				.orElse(null);
		check(body != null, "the test world should have a gas giant");
		GiantClouds clouds = GiantClouds.of(body);
		FaceTransform top = body.faceTransform(CubeFace.POS_Y);
		String name = body.name().toLowerCase(Locale.ROOT);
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
				+ Arrays.toString(islands));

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
		check(underside[0] > 0 && underside[1] == 0, body.name() + "'s deck should hang in lumps over clear air: " + Arrays.toString(underside));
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
					for (int ly = clouds.rockTop() - GiantClouds.RICH_LAYER; ly < clouds.rockTop(); ly++) {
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
		check(core[0] > 0 && core[1] > 0 && core[2] > 0 && core[3] > 0, body.name() + "'s core should be rich in metal: " + Arrays.toString(core));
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
		check(roots[1] > 0, body.name() + "'s deep islands should have roots through the lava sea to the core: " + Arrays.toString(roots));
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
			List<Squid> found = level.getEntitiesOfClass(Squid.class,
					player.getBoundingBox().inflate(64));
			int glow = 0, short_of_air = 0;
			double[] ys = new double[found.size()];

			for (int i = 0; i < found.size(); i++) {
				glow += found.get(i) instanceof GlowSquid ? 1 : 0;
				short_of_air += found.get(i).getAirSupply() < 280 ? 1 : 0;
				ys[i] = found.get(i).getY();
			}

			return new Object[] {found, glow, short_of_air, ys};
		});
		@SuppressWarnings("unchecked")
		List<Squid> found = (List<Squid>) squid[0];
		double[] before = (double[]) squid[3];
		// Looking at the nearest one.
		context.runOnClient(mc -> {
			Squid nearest = mc.level.getEntitiesOfClass(Squid.class,
					mc.player.getBoundingBox().inflate(64)).stream().min(Comparator.comparingDouble(e -> e.distanceToSqr(mc.player))).orElse(null);

			if (nearest != null) {
				mc.player.lookAt(EntityAnchorArgument.Anchor.EYES, nearest.position());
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
		boolean alive = server.computeOnServer(s -> found.stream().allMatch(Entity::isAlive));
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

		// On an island, as whoever has sunk through the deck and come down on one.
		BlockPos island = server.computeOnServer(s -> {
			ServerLevel level = s.overworld();
			return BlockPos.betweenClosedStream(ox - 48, oy + clouds.seaTop() + 2, oz - 48, ox + 48, oy + clouds.islandTop(), oz + 48)
					.filter(at -> level.getBlockState(at).isCollisionShapeFullBlock(level, at) && level.getBlockState(at.above()).isAir() && level.getBlockState(at.above(2)).isAir())
					.map(BlockPos::immutable).min(Comparator.comparingDouble(at -> at.distToCenterSqr(ox, at.getY(), oz))).orElseThrow();
		});
		teleport(server, island.getX() + 0.5, island.getY() + 1, island.getZ() + 0.5, 0, 10);
		settle(context, connection);
		waitToLand(context, server, 200);
		context.waitTicks(25);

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
	 * 6c.4 milestone 6: an icy moon. Its crust is snow and ice, stained brown along its cracks; a
	 * geyser's shaft goes down through it to the ocean under it; on the ocean's floor are vents (soul
	 * sand on a chimney, bubbles streaming up), prismarine and nodules of ore, and glow squid come to
	 * a swimmer. The geyser erupts and throws a player off the moon. Screenshots of the geyser, its
	 * eruption and the ocean.
	 */
	static void checkIcyMoon(ClientGameTestContext context, TestServerContext server, TestServerConnection connection, Universe universe) {
		BodySpec body = universe.bodies().stream().filter(b -> universe.type(b) == PlanetType.ICY_MOON).findFirst().orElse(null);
		check(body != null, "the test world should have an icy moon");
		String name = body.name().toLowerCase(Locale.ROOT);
		PlanetTerrain terrain = PlanetTerrain.of(body);
		IcyMoon icy = terrain.icy();
		check(icy != null && !icy.geysers().isEmpty(), body.name() + " should be an icy moon with geysers");
		// A geyser, on the top face if one is there.
		IcyMoon.Geyser geyser = icy.geysers().stream().min(Comparator.comparingInt(g -> g.face() == CubeFace.POS_Y ? 0 : 1)).orElseThrow();
		FaceTransform face = body.faceTransform(geyser.face());
		int r = body.halfWidth(), oy = face.originY(), glx = (int) Math.floor(geyser.lx()), glz = (int) Math.floor(geyser.lz());
		int gx = face.originX() + glx, gz = face.originZ() + glz, mouth = oy + r + terrain.groundOffset(geyser.face(), glx, glz);

		// The crust and ocean round the geyser, as built, and its shaft down to the water.
		int[] round = server.computeOnServer(s -> {
			ServerLevel level = s.overworld();
			int snow = 0, packed = 0, blue = 0, brown = 0, water = 0, shaft = 0;

			for (int x = gx - 24; x <= gx + 24; x++) {
				for (int z = gz - 24; z <= gz + 24; z++) {
					for (int y = mouth + 4; y > oy + r - IcyMoon.THICKEST - 20; y--) {
						BlockState state = level.getBlockState(new BlockPos(x, y, z));
						snow += state.is(Blocks.SNOW_BLOCK) ? 1 : 0;
						packed += state.is(Blocks.PACKED_ICE) ? 1 : 0;
						blue += state.is(Blocks.BLUE_ICE) ? 1 : 0;
						brown += state.is(Blocks.DYED_TERRACOTTA.pick(DyeColor.BROWN)) ? 1 : 0;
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
		check(round[0] > 0 && round[1] > 0 && round[2] > 0, body.name() + "'s crust should be snow, packed ice and blue ice: " + Arrays.toString(round));
		check(round[3] > 0, body.name() + "'s cracks should be stained brown: " + Arrays.toString(round));
		check(round[4] > 1000, "an ocean should lie under " + body.name() + "'s crust: " + round[4]);
		check(round[5] >= IcyMoon.THINNEST && round[6] == 1, "a geyser's shaft should go down through the crust to the water: " + Arrays.toString(round));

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
				Geysers.speed(body), highest - mouth, left);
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
						Vector3i b = f.localToBody().applyCell(lx, ly, lz, new Vector3i());

						if (icy.under(f, lx, ly, lz, b.x, b.y, b.z) == IcyMoon.Cell.CHIMNEY_TOP) {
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
		check((int) floor[0] > 0 && (int) floor[2] > 0 && (int) floor[3] > 0, body.name() + "'s ocean floor should have prismarine, ore and warm vents: " + Arrays.toString(floor));
		check(((String) floor[4]).contains("soul_sand") && ((String) floor[5]).contains("bubble_column") && ((String) floor[5]).contains("drag=false"),
				"a vent should be soul sand with bubbles rising over it: " + Arrays.toString(floor));
		command(server, "gamerule spawn_mobs true");
		command(server, "effect give @p night_vision 120 0 true");
		server.runOnServer(OuterCraftClientGameTest::letPlayerHover);
		teleport(server, vx + 6.5, vy + 2, vz + 0.5, 90, 10);
		settle(context, connection);
		context.waitTicks(300);
		int glow = server.computeOnServer(s -> s.overworld().getEntitiesOfClass(GlowSquid.class,
				s.getPlayerList().getPlayers().get(0).getBoundingBox().inflate(48)).size());

		// Mobs come at random: given longer when few have yet.
		for (int wait = 0; wait < 6 && glow < 2; wait++) {
			context.waitTicks(50);
			glow = server.computeOnServer(s -> s.overworld().getEntitiesOfClass(GlowSquid.class,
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
	static void checkVolcanicMoon(ClientGameTestContext context, TestServerContext server, TestServerConnection connection, Universe universe) {
		BodySpec body = universe.bodies().stream().filter(b -> universe.type(b) == PlanetType.VOLCANIC_MOON).findFirst().orElse(null);
		check(body != null, "the test world should have a volcanic moon");
		checkVolcano(context, server, connection, body, true);
	}

	/** Waits (up to ten seconds) until no meteor is falling. */
	static void waitForImpacts(ClientGameTestContext context, TestServerContext server) {
		for (int i = 0; i < 200 && server.computeOnServer(s -> Impacts.falling()) > 0; i++) {
			context.waitTick();
		}

		context.waitTicks(20);
	}
}
