package dev.outercraft.test;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.TreeMap;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.BiFunction;
import java.util.function.Predicate;
import java.util.stream.Stream;

import org.joml.Vector3d;
import org.joml.Vector3f;
import org.joml.Vector3fc;
import org.joml.Vector3i;

import net.fabricmc.fabric.api.client.gametest.v1.context.ClientGameTestContext;
import net.fabricmc.fabric.api.client.gametest.v1.context.TestServerConnection;
import net.fabricmc.fabric.api.client.gametest.v1.context.TestServerContext;
import net.fabricmc.fabric.api.client.gametest.v1.context.TestSingleplayerContext;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.HolderSet;
import net.minecraft.core.QuartPos;
import net.minecraft.core.registries.Registries;
import net.minecraft.network.protocol.game.ClientboundSetEntityMotionPacket;
import net.minecraft.resources.ResourceKey;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.tags.BlockTags;
import net.minecraft.tags.FluidTags;
import net.minecraft.tags.StructureTags;
import net.minecraft.world.attribute.EnvironmentAttributes;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.EntityTypes;
import net.minecraft.world.entity.Pose;
import net.minecraft.world.entity.animal.Animal;
import net.minecraft.world.entity.npc.villager.Villager;
import net.minecraft.world.item.BoneMealItem;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.LightLayer;
import net.minecraft.world.level.biome.Biome;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.CropBlock;
import net.minecraft.world.level.block.entity.AbstractFurnaceBlockEntity;
import net.minecraft.world.level.block.entity.ChestBlockEntity;
import net.minecraft.world.level.block.entity.SpawnerBlockEntity;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.BlockStateProperties;
import net.minecraft.world.level.chunk.status.ChunkStatus;
import net.minecraft.world.level.levelgen.Heightmap;
import net.minecraft.world.level.levelgen.structure.BoundingBox;
import net.minecraft.world.level.levelgen.structure.BuiltinStructures;
import net.minecraft.world.level.levelgen.structure.StructureStart;
import net.minecraft.world.level.material.FluidState;
import net.minecraft.world.level.storage.loot.BuiltInLootTables;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;

import dev.outercraft.OuterCraft;
import dev.outercraft.block.BurntOut;
import dev.outercraft.client.render.CloudShellRenderer;
import dev.outercraft.client.render.DistantBodies;
import dev.outercraft.client.render.Haze;
import dev.outercraft.environment.CloudShell;
import dev.outercraft.environment.Herds;
import dev.outercraft.environment.Impacts;
import dev.outercraft.environment.LocalAir;
import dev.outercraft.environment.SealedRooms;
import dev.outercraft.environment.Terraforming;
import dev.outercraft.math.CubeFace;
import dev.outercraft.math.FaceTransform;
import dev.outercraft.universe.BodySpec;
import dev.outercraft.universe.Eclipses;
import dev.outercraft.universe.PlanetType;
import dev.outercraft.universe.PlotLayout;
import dev.outercraft.universe.SolarTime;
import dev.outercraft.universe.SystemGenerator;
import dev.outercraft.universe.Universe;
import dev.outercraft.universe.UniverseClock;
import dev.outercraft.universe.UniverseDimension;
import dev.outercraft.worldgen.Dungeons;
import dev.outercraft.worldgen.FacedStructures;
import dev.outercraft.worldgen.IcyMoon;
import dev.outercraft.worldgen.PlanetClimate;
import dev.outercraft.worldgen.PlanetTerrain;
import dev.outercraft.worldgen.PlanetUnderground;
import dev.outercraft.worldgen.SulfurCaves;
import dev.outercraft.worldgen.alien.AlienBlueprints;
import dev.outercraft.worldgen.alien.AlienPiece;

import static dev.outercraft.test.OuterCraftClientGameTest.*;

/** What is built on planets: structures and dungeons, sealed rooms, alien structures, and terraforming. Sections of {@link OuterCraftClientGameTest}. */
final class StructureChecks {
	private StructureChecks() {
	}

	/**
	 * 6c.4 milestone 3: an ocean world. Its seas are deep (the game's deep oceans), their floors with
	 * nodules of ore; its pole (on its top face) is frozen sea; its land is scattered in islands.
	 * Screenshots of an archipelago from high up and of the frozen sea at the pole.
	 */
	static void checkOceanWorld(ClientGameTestContext context, TestServerContext server, TestServerConnection connection, Universe universe) {
		BodySpec body = universe.bodies().stream().filter(b -> universe.type(b) == PlanetType.OCEAN).findFirst().orElse(null);
		check(body != null, "the world of seed " + HOTHOUSE_SEED + " should have an ocean world");
		String name = body.name().toLowerCase(Locale.ROOT);
		PlanetTerrain terrain = PlanetTerrain.of(body);
		FaceTransform top = body.faceTransform(CubeFace.POS_Y);
		int r = body.halfWidth(), deep = -(int) Math.ceil(PlanetClimate.DEEP_SEA * body.terrainAmplitude()) - 3;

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
		int seaY = top.originY() + r + PlanetTerrain.SEA_LEVEL_OFFSET - 1;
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
						ore += state.is(BlockTags.IRON_ORES) || state.is(BlockTags.COPPER_ORES) || state.is(BlockTags.GOLD_ORES)
								|| state.is(Blocks.LAPIS_ORE) || state.is(Blocks.REDSTONE_ORE) || state.is(Blocks.DIAMOND_ORE) ? 1 : 0;
					}
				}
			}

			int g = terrain.groundOffset(CubeFace.POS_Y, sx - top.originX(), sz - top.originZ());
			// The biome made there, not the game's blurred look-up (which, by where in the world it is, may take a
			// neighbor's: the spot is at the deep sea's edge nearest the face's middle).
			return new Object[] {cells, ore, level.getNoiseBiome(QuartPos.fromBlock(sx), QuartPos.fromBlock(top.originY() + r + g + 1),
					QuartPos.fromBlock(sz)).getRegisteredName(), g};
		});
		OuterCraft.LOGGER.info("{}: deep sea at {} {} (floor {}): biome {}, {} ore nodules in {} cells of its floor", body.name(), spot[0], spot[1], floor[3], floor[2], floor[1], floor[0]);
		check(((String) floor[2]).startsWith("minecraft:deep_"), body.name() + "'s deep sea should be a deep ocean: " + floor[2]);
		check((int) floor[1] > 0.01 * (int) floor[0] && (int) floor[1] < 0.06 * (int) floor[0], body.name() + "'s deep sea floor should hold nodules of ore: " + Arrays.toString(floor));

		// Its caves are flooded: under the sea floor, down to 60 blocks below it, caves are water and none is air.
		int[] caves = server.computeOnServer(s -> {
			ServerLevel level = s.overworld();
			int air = 0, water = 0;

			for (int x = sx - 24; x <= sx + 24; x++) {
				for (int z = sz - 24; z <= sz + 24; z++) {
					int g = terrain.groundOffset(CubeFace.POS_Y, x - top.originX(), z - top.originZ());

					if (g >= PlanetTerrain.SEA_LEVEL_OFFSET) {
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
		check(caves[1] > 0 && caves[0] == 0, body.name() + "'s caves should all be flooded: " + Arrays.toString(caves));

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
					BlockState state = level.getBlockState(new BlockPos(x, level.getHeight(Heightmap.Types.WORLD_SURFACE, x, z) - 1, z));
					columns++;
					icy += state.is(Blocks.SNOW_BLOCK) || state.is(Blocks.SNOW) || state.is(BlockTags.ICE) ? 1 : 0;
				}
			}

			return new Object[] {level.getBiome(new BlockPos(px, seaY, pz)).getRegisteredName(), icy, columns};
		});
		OuterCraft.LOGGER.info("{}'s pole: biome {}, snow or ice on top of {} of {} columns", body.name(), cap[0], cap[1], cap[2]);
		check(((String) cap[0]).contains("frozen") || ((String) cap[0]).contains("snowy") || ((String) cap[0]).contains("ice"), body.name() + "'s pole should be frozen: " + cap[0]);
		check((int) cap[1] > (int) cap[2] / 2, body.name() + "'s pole should be iced over: " + Arrays.toString(cap));
		context.runOnClient(mc -> mc.gui.hud.getChat().clearMessages(false));
		context.waitTicks(10);
		context.takeScreenshot("phase6c4-ocean-pole-" + name);
	}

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
	static void checkHothouse(ClientGameTestContext context) {
		try (TestSingleplayerContext world = context.worldBuilder().adjustSettings(state -> {
			useUniverseWorldType(state);
			state.setSeed(String.valueOf(HOTHOUSE_SEED));
		}).create()) {
			TestServerContext server = world.getServer();
			TestServerConnection connection = world.getConnection();
			command(server, "gamerule advance_time false");
			command(server, "weather clear");
			server.runOnServer(s -> Impacts.rateForTests = 0);
			Universe universe = server.computeOnServer(s -> UniverseDimension.universe(s.overworld()));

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

			BodySpec body = universe.bodies().stream().filter(b -> universe.type(b) == PlanetType.HOTHOUSE).findFirst().orElse(null);
			check(body != null, "the world of seed " + HOTHOUSE_SEED + " should have a hothouse");
			String name = body.name().toLowerCase(Locale.ROOT);
			int r = body.halfWidth();
			PlanetTerrain terrain = PlanetTerrain.of(body);
			check(terrain.seasAreLava(), body.name() + "'s seas should be lava");

			// A deep spot of lava sea on the top face, as near its middle as there is one, and the shore east of it.
			FaceTransform top = body.faceTransform(CubeFace.POS_Y);
			int[] sea = null;

			for (int ring = 0; ring < r - 40 && sea == null; ring += 4) {
				for (int lx = -ring; lx <= ring && sea == null; lx += 4) {
					for (int lz = -ring; lz <= ring && sea == null; lz += 4) {
						if (Math.max(Math.abs(lx), Math.abs(lz)) == ring && terrain.groundOffset(CubeFace.POS_Y, lx, lz) < PlanetTerrain.SEA_LEVEL_OFFSET - 4) {
							sea = new int[] {lx, lz};
						}
					}
				}
			}

			check(sea != null, body.name() + "'s top face should have a lava sea");
			int shoreX = sea[0];

			while (shoreX < r - 8 && terrain.groundOffset(CubeFace.POS_Y, shoreX, sea[1]) < PlanetTerrain.SEA_LEVEL_OFFSET + 1) {
				shoreX++;
			}

			int seaX = top.originX() + sea[0], seaZ = top.originZ() + sea[1], landX = top.originX() + shoreX + 3, shoreAt = top.originX() + shoreX;
			int seaY = top.originY() + r + PlanetTerrain.SEA_LEVEL_OFFSET - 1;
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
						FluidState fluid = level.getFluidState(new BlockPos(x, seaY, z));
						lava += fluid.is(FluidTags.LAVA) && fluid.isSource() ? 1 : 0;
						water += fluid.is(FluidTags.WATER) ? 1 : 0;
						BlockState ground = level.getBlockState(new BlockPos(x, level.getHeight(Heightmap.Types.WORLD_SURFACE, x, z) - 1, z));
						sulfur += ground.is(Blocks.SULFUR) ? 1 : 0;
						magma += ground.is(Blocks.MAGMA_BLOCK) ? 1 : 0;
					}
				}

				String biome = level.getBiome(new BlockPos(landX, seaY + 4, seaZ)).getRegisteredName();
				return new Object[] {lava, water, sulfur, magma, biome};
			});
			OuterCraft.LOGGER.info("{}: a lava sea at {} {} (sea level y {}), shore at local x {}: {} lava sources, {} water, on top {} sulfur and {} magma; biome {}", body.name(),
					sea[0], sea[1], seaY, shoreX, shore[0], shore[1], shore[2], shore[3], shore[4]);
			check((int) shore[0] > 200 && (int) shore[1] == 0, body.name() + " should have a sea of lava, and no water: " + Arrays.toString(shore));
			check((int) shore[2] > 10, "sulfur should crust " + body.name() + "'s shores: " + Arrays.toString(shore));
			check("outercraft:red_waste".equals(shore[4]), body.name() + "'s ground should be red waste: " + shore[4]);

			// The haze: near the ground everything fades out within a couple of hundred blocks.
			float[] low = context.computeOnClient(mc -> Haze.distances(mc.level, mc.gameRenderer.mainCamera()));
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
			int[] mobAir = server.computeOnServer(s -> new int[] {airOf(s, EntityTypes.CREEPER), airOf(s, EntityTypes.PIG)});
			command(server, "kill @e[tag=outercraft_air_test]");
			server.runOnServer(s -> s.getPlayerList().getPlayers().get(0).setAirSupply(300));
			command(server, "gamemode creative @p");
			OuterCraft.LOGGER.info("In {}'s toxic air for 45 ticks: the player's air {}, a creeper's {}, a pig's {}", body.name(), playerAir, mobAir[0], mobAir[1]);
			check(playerAir <= 260, "the player cannot breathe " + body.name() + "'s air: " + playerAir);
			check(mobAir[0] == 300 && mobAir[1] < 300 && mobAir[1] > -1000, "a creeper breathes the fumes and a pig does not: " + Arrays.toString(mobAir));

			// Higher up, the haze thins.
			server.runOnServer(OuterCraftClientGameTest::letPlayerHover);
			int highY = seaY + 120;
			teleport(server, landX + 0.5, highY, seaZ + 0.5, 90, 35);
			settle(context, connection);
			context.waitTicks(20);
			float[] high = context.computeOnClient(mc -> Haze.distances(mc.level, mc.gameRenderer.mainCamera()));
			context.runOnClient(mc -> mc.gui.hud.getChat().clearMessages(false));
			context.waitTicks(5);
			context.takeScreenshot("phase6c4-hothouse-from-high-up-" + name);
			OuterCraft.LOGGER.info("{}'s haze: near the ground from {} to {} blocks, {} blocks up from {} to {}", body.name(), low == null ? "-" : low[0], low == null ? "-" : low[1],
					highY - seaY, high == null ? "-" : high[0], high == null ? "-" : high[1]);
			check(low != null && low[1] < 220, "near " + body.name() + "'s ground the haze should be thick: " + Arrays.toString(low));
			check(high != null && high[1] > 1.3 * low[1], "high up the haze should thin: " + Arrays.toString(high));

			// Just under the overcast near a corner of the top face, looking up at where three faces' clouds
			// meet: the layer turns each edge with no line along it (it used to be doubled there).
			CloudShell shell = CloudShell.of(body);
			// (Near a corner the layer may come lower, where the ceiling is nearer.)
			double half = shell.lowest();
			Vector3d under = top.bodyToPlot(new Vector3d(half - 40.5, half - 22.5, half - 40.5), new Vector3d());
			server.runOnServer(OuterCraftClientGameTest::letPlayerHover);
			teleport(server, under.x, under.y, under.z, 0, 0);
			settle(context, connection);
			context.waitTicks(40);
			context.runOnClient(mc -> {
				aim(mc, new Vec3(40.5, 22.5, 40.5).normalize());
				mc.gui.hud.getChat().clearMessages(false);
			});
			context.waitTicks(10);
			int quads = context.computeOnClient(mc -> CloudShellRenderer.nearQuadsDrawn);
			OuterCraft.LOGGER.info("Under {}'s overcast near a corner ({} blocks up): {} cloud quads drawn", body.name(), (int) shell.height(), quads);
			check(quads > 0, "the overcast should be drawn overhead");
			context.takeScreenshot("phase6c4-hothouse-cloud-corner-" + name);

			checkSulfurCave(context, server, connection, body, top);

			// Sulfur, charcoal and two bone meal (for saltpeter) make gunpowder.
			ItemStack gunpowder = server.computeOnServer(s -> craft(s, s.overworld(), "SCBB     ",
					Map.of('S', new ItemStack(Items.SULFUR), 'C',
							new ItemStack(Items.CHARCOAL), 'B', new ItemStack(Items.BONE_MEAL))));
			ItemStack withCoal = server.computeOnServer(s -> craft(s, s.overworld(), "SCBB     ",
					Map.of('S', new ItemStack(Items.SULFUR), 'C',
							new ItemStack(Items.COAL), 'B', new ItemStack(Items.BONE_MEAL))));
			OuterCraft.LOGGER.info("Sulfur, charcoal and two bone meal make {}; with coal instead, {}", gunpowder, withCoal);
			check(gunpowder.is(Items.GUNPOWDER) && gunpowder.getCount() == 3, "sulfur, charcoal and two bone meal should make 3 gunpowder: " + gunpowder);
			check(withCoal.isEmpty(), "gunpowder takes charcoal, not coal: " + withCoal);
		}
	}

	/** A creeper and a pig, standing still, for checking who breathes what. */
	static void summonForAir(TestServerContext server, double x, double y, double z) {
		command(server, "setblock " + (int) Math.floor(x) + " " + ((int) y - 1) + " " + (int) Math.floor(z) + " minecraft:stone");
		command(server, "setblock " + ((int) Math.floor(x) + 2) + " " + ((int) y - 1) + " " + (int) Math.floor(z) + " minecraft:stone");
		command(server, "summon minecraft:creeper " + x + " " + y + " " + z + " {Tags:[\"outercraft_air_test\"],NoAI:1b}");
		command(server, "summon minecraft:pig " + (x + 2) + " " + y + " " + z + " {Tags:[\"outercraft_air_test\"],NoAI:1b}");
	}

	/** The least air among the test's creatures of a kind, or -1000 if there are none. */
	static int airOf(MinecraftServer server, EntityType<?> type) {
		return server.overworld().getEntities(type, e -> e.entityTags().contains("outercraft_air_test")).stream().mapToInt(Entity::getAirSupply).min()
				.orElse(-1000);
	}

	/**
	 * Down in a hothouse's sulfur caves: a cave floor found from the planet's own math, in the sulfur
	 * caves, where the game's biome is its sulfur caves, the rock round about is banded with sulfur
	 * and cinnabar, and the game's own decoration has added sulfur spikes. Screenshot with night vision.
	 */
	static void checkSulfurCave(ClientGameTestContext context, TestServerContext server, TestServerConnection connection, BodySpec body, FaceTransform top) {
		PlanetTerrain terrain = PlanetTerrain.of(body);
		PlanetUnderground under = PlanetUnderground.of(body);
		SulfurCaves sulfur = SulfurCaves.of(body);
		int r = body.halfWidth();
		Vector3i b = new Vector3i();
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
					boolean underSea = ground < PlanetTerrain.SEA_LEVEL_OFFSET;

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
				Arrays.toString(at), top.originY() + r - at[1], cave[0], cave[1], cave[2], cave[3], cave[4]);
		check("minecraft:sulfur_caves".equals(cave[0]), "the biome should be the game's sulfur caves: " + cave[0]);
		check((int) cave[1] > 500 && (int) cave[2] > 500, "the rock should be banded with sulfur and cinnabar: " + Arrays.toString(cave));
		check((int) cave[3] > 0, "the game's sulfur spikes should grow there: " + Arrays.toString(cave));
		context.runOnClient(mc -> mc.gui.hud.getChat().clearMessages(false));
		context.waitTicks(5);
		context.takeScreenshot("phase6c4-hothouse-sulfur-cave-" + body.name().toLowerCase(Locale.ROOT));
		command(server, "effect clear @p");
	}

	/** Every valid structure start made in the chunks of one face's square (out to its ground's edge), by name, and how many of them do not fit that face. */
	static Object[] startsOnFace(ServerLevel level, Universe universe, BodySpec body, CubeFace face) {
		FaceTransform map = body.faceTransform(face);
		int reach = body.halfWidth() + body.terrainAmplitude() + 16;
		var structures = level.registryAccess().lookupOrThrow(Registries.STRUCTURE);
		Map<String, Integer> kinds = new TreeMap<>();
		int misfits = 0;

		for (int cx = (map.originX() - reach) >> 4; cx <= (map.originX() + reach) >> 4; cx++) {
			for (int cz = (map.originZ() - reach) >> 4; cz <= (map.originZ() + reach) >> 4; cz++) {
				var chunk = level.getChunk(cx, cz, ChunkStatus.STRUCTURE_STARTS, true);

				for (var entry : chunk.getAllStarts().entrySet()) {
					if (entry.getValue().isValid()) {
						kinds.merge(structures.getKey(entry.getKey()).getPath(), 1, Integer::sum);

						for (var piece : entry.getValue().getPieces()) {
							var box = piece.getBoundingBox();

							if (!FacedStructures.fits(universe, box)) {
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
	static void checkOtherWorldsStructures(TestServerContext server, Universe universe) {
		for (BodySpec body : universe.bodies()) {
			var type = universe.type(body);

			if (type == null || body.halfWidth() > 400) {
				continue;
			}

			Map<String, Integer> all = new TreeMap<>();
			int misfits = 0;

			for (CubeFace face : CubeFace.values()) {
				Object[] starts = server.computeOnServer(s -> startsOnFace(s.overworld(), universe, body, face));
				@SuppressWarnings("unchecked")
				Map<String, Integer> kinds = (Map<String, Integer>) starts[0];
				kinds.forEach((kind, n) -> all.merge(kind, n, Integer::sum));
				misfits += (int) starts[1];
			}

			OuterCraft.LOGGER.info("Structures started on {} ({}): {}; {} pieces not fitting their face", body.name(), type, all, misfits);
			check(misfits == 0, misfits + " structure pieces on " + body.name() + " do not fit their face");
			check(type != PlanetType.GAS_GIANT || all.isEmpty(), "a gas giant should have none of the game's structures: " + all);

			if (type == PlanetType.OCEAN) {
				int[] monuments = server.computeOnServer(s -> {
					ServerLevel level = s.overworld();
					var monument = level.registryAccess().lookupOrThrow(Registries.STRUCTURE).getValueOrThrow(BuiltinStructures.OCEAN_MONUMENT);
					int found = 0, wrong = 0;

					for (CubeFace face : CubeFace.values()) {
						FaceTransform map = body.faceTransform(face);
						int reach = body.halfWidth();

						for (int cx = (map.originX() - reach) >> 4; cx <= (map.originX() + reach) >> 4; cx++) {
							for (int cz = (map.originZ() - reach) >> 4; cz <= (map.originZ() + reach) >> 4; cz++) {
								var start = level.getChunk(cx, cz, ChunkStatus.STRUCTURE_STARTS, true).getStartForStructure(monument);

								if (start != null && start.isValid()) {
									var box = start.getBoundingBox();
									int floor = level.getChunkSource().getGenerator().getBaseHeight(box.getCenter().getX(), box.getCenter().getZ(),
											Heightmap.Types.OCEAN_FLOOR_WG, level, level.getChunkSource().randomState());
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
	static void checkAlienStructures(ClientGameTestContext context, TestServerContext server, TestServerConnection connection, Universe universe) {
		Map<String, Integer> all = new TreeMap<>();

		for (BodySpec body : universe.bodies()) {
			if (universe.type(body) == null || body.halfWidth() > 400) {
				continue;
			}

			for (CubeFace face : CubeFace.values()) {
				Object[] starts = server.computeOnServer(s -> startsOnFace(s.overworld(), universe, body, face));
				@SuppressWarnings("unchecked")
				Map<String, Integer> kinds = (Map<String, Integer>) starts[0];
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
						var nearest = level.getChunkSource().getGenerator().findNearestMapStructure(level, HolderSet.direct(holder),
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
					if (level.getBlockEntity(pos) instanceof ChestBlockEntity chest && chest.getLootTable() != null) {
						if (chest.getLootTable().equals(BuiltInLootTables.END_CITY_TREASURE)) {
							endCity++;
						} else if (chest.getLootTable().identifier().getPath().startsWith("chests/stronghold")) {
							stronghold++;
						} else if (chest.getLootTable().equals(AlienBlueprints.OUTPOST_SUPPLIES)) {
							supplies++;
						}
					}
				}

				var piece = (AlienPiece) startHere.getPieces().getFirst();
				BlockPos origin = piece.origin();
				boolean hidden = level.getBlockEntity(piece.place(new BlockPos(0, 19, 0))) instanceof ChestBlockEntity;
				return new Object[] {box, origin, endCity, supplies, FacedStructures.fits(universe, box), stronghold, hidden};
			});
			OuterCraft.LOGGER.info("A {} on {} ({}): box {}, origin {}, {} chests of the end city's loot, {} of supplies, fits its face {}", kind, body.name(), universe.type(body), seen[0],
					seen[1], seen[2], seen[3], seen[4]);
			check((boolean) seen[4], "the " + kind + " should fit its face");
			check(kind.equals("alien_outpost") ? (int) seen[3] >= 1 : (int) seen[2] >= 1, "the " + kind + " should hold its loot: " + Arrays.toString(seen));

			if (kind.equals("monolith")) {
				check((int) seen[5] == 2, "the monolith's chamber should hold a stronghold's loot: " + Arrays.toString(seen));
				check((boolean) seen[6] && (int) seen[2] == 1, "the monolith's pillar should have the end city's loot sealed in it: " + Arrays.toString(seen));
			}
			BlockPos origin = (BlockPos) seen[1];

			if (!kind.equals("alien_outpost")) {
				var box = (BoundingBox) seen[0];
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
						var piece = (AlienPiece) level.getChunk(start.getX() >> 4, start.getZ() >> 4).getStartForStructure(structure).getPieces().getFirst();
						int ladders = 0;

						for (int y = -11; y <= -2; y++) {
							if (level.getBlockState(piece.place(new BlockPos(4, y, 0))).is(Blocks.LADDER)) {
								ladders++;
							}
						}

						return new Object[] {level.getBlockState(piece.place(new BlockPos(4, -1, 0))), ladders, piece.place(new BlockPos(4, -3, 0))};
					});
					OuterCraft.LOGGER.info("The monolith's way down: {} over it, {} of its 10 ladders", shaft[0], shaft[1]);
					check(((BlockState) shaft[0]).is(Blocks.CHISELED_POLISHED_BLACKSTONE),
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
			check(server.computeOnServer(s -> LocalAir.air(body)) == PlanetType.Air.NONE, "an outpost should be on an airless body");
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
			OuterCraft.LOGGER.info("Inside the outpost: room {}, {} air used in 40 ticks", room == null ? "none" : Arrays.toString(room), inside);
			check(room != null && room[3] == PlanetType.Air.BREATHABLE, "an outpost's dome should be a sealed room with breathable air: "
					+ (room == null ? null : Arrays.toString(room)));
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
	static Object[] roomAroundPlayer(TestServerContext server) {
		return server.computeOnServer(s -> {
			ServerPlayer player = s.getPlayerList().getPlayers().get(0);
			var room = SealedRooms.roomAt(player.level(), BlockPos.containing(player.getEyePosition()));
			return room == null ? null : new Object[] {room.volume(), room.plants(), room.made(), room.air(), room.leaking()};
		});
	}

	/** How much air the player (in survival) uses in this many ticks, from a full bar. */
	static int airUsed(ClientGameTestContext context, TestServerContext server, int ticks) {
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
	static void checkSealedRooms(ClientGameTestContext context, TestServerContext server, TestServerConnection connection, Universe universe) {
		BodySpec pebble = universe.bodies().get(SystemGenerator.HOME_MOON);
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
					highest = Math.max(highest, level.getHeight(Heightmap.Types.MOTION_BLOCKING, x, z));
				}
			}

			int y = highest;

			for (int x = x0 - 1; x <= x0 + 5; x++) {
				for (int z = z0 - 1; z <= z0 + 5; z++) {
					for (int dy = -4; dy <= 4; dy++) {
						boolean wall = x == x0 - 1 || x == x0 + 5 || z == z0 - 1 || z == z0 + 5 || dy == 4;
						BlockState state = dy <= 0 ? Blocks.STONE.defaultBlockState()
								: wall ? Blocks.GLASS.defaultBlockState() : Blocks.AIR.defaultBlockState();
						level.setBlock(new BlockPos(x, y + dy, z), state, 3);
					}
				}
			}

			return y;
		});
		check(server.computeOnServer(s -> LocalAir.air(pebble)) == PlanetType.Air.NONE, pebble.name() + " should be airless");
		teleport(server, x0 + 2.5, floor + 1, z0 + 2.5, 0, 10);
		settle(context, connection);
		Object[] empty = roomAroundPlayer(server);
		OuterCraft.LOGGER.info("A glass room just built on {}: {}", pebble.name(), empty == null ? "none found" : Arrays.toString(empty));
		check(empty != null && (int) empty[0] == 75 && (int) empty[1] == 0 && empty[3] == null, "a room just built should be found, 75 blocks of air, no plants, no air yet: "
				+ (empty == null ? null : Arrays.toString(empty)));

		// Four plants: grass in the floor's corners.
		server.runOnServer(s -> {
			for (int[] c : new int[][] {{0, 0}, {4, 0}, {0, 4}, {4, 4}}) {
				s.overworld().setBlock(new BlockPos(x0 + c[0], floor, z0 + c[1]), Blocks.GRASS_BLOCK.defaultBlockState(), 3);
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
		OuterCraft.LOGGER.info("The room with four grass blocks, 400 ticks on: {}", thin == null ? "none" : Arrays.toString(thin));
		check(thin != null && (int) thin[1] == 4 && thin[3] == PlanetType.Air.THIN, "the room's air should be thin by now: " + Arrays.toString(thin));
		context.waitTicks(820);
		Object[] full = roomAroundPlayer(server);
		OuterCraft.LOGGER.info("The room, 1220 ticks on: {}", Arrays.toString(full));
		check(full != null && full[3] == PlanetType.Air.BREATHABLE, "the room's air should be breathable by now: " + Arrays.toString(full));
		check(context.computeOnClient(mc -> LocalAir.airAround(mc.player)) == PlanetType.Air.BREATHABLE,
				"the client should be told the room's air is breathable");

		// A torch in it stays lit; the player breathes.
		BlockPos torch = new BlockPos(x0 + 1, floor + 1, z0 + 3);
		server.runOnServer(s -> s.overworld().setBlock(torch, Blocks.TORCH.defaultBlockState(), 3));
		check(server.computeOnServer(s -> s.overworld().getBlockState(torch).is(Blocks.TORCH)), "a torch in the breathable room should stay lit");
		command(server, "gamemode survival @p");
		int breathing = airUsed(context, server, 40);
		context.runOnClient(mc -> mc.gui.hud.getChat().clearMessages(false));
		context.waitTicks(2);
		context.takeScreenshot("phase6e-sealed-room");

		// A pane broken: the air leaks out (75 blocks of it in under 2 seconds), then the torch goes out and breath runs down.
		BlockPos pane = new BlockPos(x0 + 5, floor + 2, z0 + 2);
		server.runOnServer(s -> s.overworld().setBlock(pane, Blocks.AIR.defaultBlockState(), 3));
		context.waitTicks(6);
		Object[] leaking = roomAroundPlayer(server);
		boolean litWhileLeaking = server.computeOnServer(s -> s.overworld().getBlockState(torch).is(Blocks.TORCH));
		context.runOnClient(mc -> mc.gui.hud.getChat().clearMessages(false));
		context.takeScreenshot("phase6e-sealed-room-leaking");
		// Tick by tick: how fast the player goes, and whether they crawl, on the way out.
		boolean crawled = false;
		double fastest = 0;
		StringBuilder speeds = new StringBuilder();

		for (int tick = 0; tick < 80; tick++) {
			context.waitTicks(1);
			Object[] now = context.computeOnClient(mc -> new Object[] {mc.player.getPose(), mc.player.getDeltaMovement().length(), mc.player.getX()});
			crawled |= now[0] == Pose.SWIMMING;
			fastest = Math.max(fastest, (double) now[1]);

			if (tick < 30) {
				speeds.append(String.format(Locale.ROOT, " %.2f%s", (double) now[1], now[0] == Pose.SWIMMING ? "c" : ""));
			}
		}

		// The player, standing off the line of the hole a block across at head height, thrown out through it crawling, not caught on its side.
		double[] blown = context.computeOnClient(mc -> new double[] {mc.player.getX(), mc.player.getY(), mc.player.getZ()});
		OuterCraft.LOGGER.info("The rush of air out of the room: the player from {}, {}, {} to {}, {}, {}, the hole at {}; crawled {}, at most {} blocks a tick; speeds (c: crawling){}",
				x0 + 2.5, floor + 1, z0 + 2.5, blown[0], blown[1], blown[2], pane, crawled, fastest, speeds);
		check(blown[0] > pane.getX() + 1, "the rush of air should throw the player out through the hole, not catch them on its side: " + Arrays.toString(blown));
		check(crawled, "the player should crawl through a hole a block across");
		Object[] broken = roomAroundPlayer(server);
		boolean torchOut = server.computeOnServer(s -> BurntOut.lit(s.overworld().getBlockState(torch)) != null);
		int choking = airUsed(context, server, 40);
		boolean vacuum = context.computeOnClient(mc -> LocalAir.isAirless(mc.player));
		OuterCraft.LOGGER.info("In the room: {} air used in 40 ticks; broken open: 6 ticks on {} (torch lit {}), 86 ticks on {}, torch burnt out {}, {} air used in 40 ticks, a vacuum on the client {}",
				breathing, leaking == null ? "gone" : Arrays.toString(leaking), litWhileLeaking, broken == null ? "gone" : Arrays.toString(broken), torchOut, choking,
				vacuum);
		check(breathing <= 0, "the player should not lose air in the breathable room: " + breathing);
		check(leaking != null && (boolean) leaking[4] && (double) leaking[2] > 0.5 && (double) leaking[2] < 1, "a room just broken open should be leaking its air: "
				+ Arrays.toString(leaking));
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
			player.setDeltaMovement(Vec3.ZERO);
			player.setHealth(player.getMaxHealth());
			player.setAirSupply(player.getMaxAirSupply());
			player.connection.send(new ClientboundSetEntityMotionPacket(player));
		});
		context.waitTicks(5);
		server.runOnServer(s -> s.overworld().setBlock(pane, Blocks.GLASS.defaultBlockState(), 3));
		context.waitTicks(15);
		Object[] closed = roomAroundPlayer(server);
		context.waitTicks(400);
		Object[] refilled = roomAroundPlayer(server);
		OuterCraft.LOGGER.info("Closed again: {}; 400 ticks on: {}", closed == null ? "none" : Arrays.toString(closed), refilled == null ? "none" : Arrays.toString(refilled));
		check(closed != null && (double) closed[2] < 0.05, "a room closed again should start empty: " + Arrays.toString(closed));
		check(refilled != null && refilled[3] == PlanetType.Air.THIN, "a room closed again should fill again: " + Arrays.toString(refilled));
		server.runOnServer(s -> s.getPlayerList().getPlayers().get(0).setAirSupply(300));
		command(server, "gamemode creative @p");
	}

	/**
	 * 6e milestone 2: creeper dungeons. Under the middle of Cradle's top face there are dungeons, some
	 * with creeper spawners, as {@code Dungeons.creeper} says, and those rooms' chests hold the creeper
	 * dungeon's loot (gunpowder); the others the game's. A screenshot inside a creeper dungeon.
	 */
	static void checkDungeons(ClientGameTestContext context, TestServerContext server, TestServerConnection connection, Universe universe) {
		BodySpec home = universe.bodies().get(SystemGenerator.HOME);
		FaceTransform top = home.faceTransform(CubeFace.POS_Y);
		// (Few of the game's tries land in rock round a cave: some 2 to 7 in 256 chunks, by the world's seed and where it lies. 8 chunks
		// across held 5 at home's old place before Phase 7c.4, and 2 to 3 at its new one.)
		int across = 16;
		// Each dungeon's spawner, whether a creeper's, whether Dungeons says so, and how many of its chests have the creeper loot or the game's.
		List<Object[]> rooms = server.computeOnServer(s -> {
			ServerLevel level = s.overworld();
			List<Object[]> found = new ArrayList<>();

			for (int cx = (top.originX() >> 4) - across / 2; cx < (top.originX() >> 4) + across / 2; cx++) {
				for (int cz = (top.originZ() >> 4) - across / 2; cz < (top.originZ() >> 4) + across / 2; cz++) {
					var chunk = level.getChunk(cx, cz);

					for (var entity : List.copyOf(chunk.getBlockEntities().values())) {
						if (entity instanceof SpawnerBlockEntity spawner) {
							BlockPos pos = spawner.getBlockPos();
							var shown = spawner.getSpawner().getOrCreateDisplayEntity(level, pos);
							boolean creeper = shown != null && shown.getType() == EntityTypes.CREEPER;

							// (A mineshaft's cave spiders' spawner is no dungeon's.)
							if (shown != null && shown.getType() == EntityTypes.CAVE_SPIDER) {
								continue;
							}

							int gunpowder = 0, plain = 0;

							for (BlockPos near : BlockPos.betweenClosed(pos.offset(-4, -1, -4), pos.offset(4, 1, 4))) {
								if (level.getBlockEntity(near) instanceof ChestBlockEntity chest && chest.getLootTable() != null) {
									if (chest.getLootTable().equals(Dungeons.CREEPER_CHEST)) {
										gunpowder++;
									} else if (chest.getLootTable().equals(BuiltInLootTables.SIMPLE_DUNGEON)) {
										plain++;
									}
								}
							}

							found.add(new Object[] {pos.immutable(), creeper, Dungeons.creeper(level.getSeed(), pos.getX(), pos.getY(), pos.getZ()), gunpowder, plain});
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
			check(room[1] == room[2], "a dungeon's spawner should be a creeper's exactly when Dungeons says so: " + Arrays.toString(room));
			check((boolean) room[1] ? (int) room[4] == 0 : (int) room[3] == 0, "a dungeon's chests should match its spawner: " + Arrays.toString(room));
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
	static void checkStructures(ClientGameTestContext context, TestServerContext server, TestServerConnection connection, Universe universe) {
		BodySpec home = universe.bodies().get(SystemGenerator.HOME);
		BodySpec pebble = universe.bodies().get(SystemGenerator.HOME_MOON);
		Map<String, Integer> all = new TreeMap<>();
		Map<String, Integer> onPebble = new TreeMap<>();
		int misfits = 0;

		for (CubeFace face : CubeFace.values()) {
			for (BodySpec body : List.of(home, pebble)) {
				Object[] starts = server.computeOnServer(s -> startsOnFace(s.overworld(), universe, body, face));
				@SuppressWarnings("unchecked")
				Map<String, Integer> kinds = (Map<String, Integer>) starts[0];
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
				var villages = level.registryAccess().lookupOrThrow(Registries.STRUCTURE).getOrThrow(StructureTags.VILLAGE);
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
			var start = chunk.getAllStarts().values().stream().filter(StructureStart::isValid).findFirst().orElse(null);

			if (start == null) {
				return new Object[] {false, 0, 0, 0, 0.0};
			}

			var box = start.getBoundingBox();
			int villagers = level.getEntitiesOfClass(Villager.class,
					AABB.of(box).inflate(16)).size();
			int ground = level.getHeight(Heightmap.Types.WORLD_SURFACE, box.getCenter().getX(), box.getCenter().getZ());
			StringBuilder heights = new StringBuilder();

			for (int dx = -1; dx <= 1; dx++) {
				for (int dz = -1; dz <= 1; dz++) {
					int hx = box.getCenter().getX() + dx * box.getXSpan() / 3, hz = box.getCenter().getZ() + dz * box.getZSpan() / 3;
					heights.append(' ').append(level.getHeight(Heightmap.Types.OCEAN_FLOOR, hx, hz));
				}
			}

			// Each piece on the ground beside it (a village on a hillside follows the slope, its box far taller than any piece).
			int onGround = 0;

			for (var piece : start.getPieces()) {
				var pb = piece.getBoundingBox();
				int beside = level.getHeight(Heightmap.Types.OCEAN_FLOOR, pb.minX() - 1, pb.getCenter().getZ());
				onGround += Math.abs(beside - pb.minY()) <= 6 ? 1 : 0;
			}

			OuterCraft.LOGGER.info("  the village's box {}; ground heights across it{}; {} of its {} pieces on the ground beside them", box, heights, onGround, start.getPieces().size());
			return new Object[] {FacedStructures.fits(universe, box), villagers, ground - box.minY(), box.getXSpan(), (double) onGround / start.getPieces().size()};
		});
		OuterCraft.LOGGER.info("A village on {} at {}: fits its face {}, {} villagers, ground {} over its box's bottom, {} across", home.name(), at, seen[0], seen[1], seen[2], seen[3]);
		check((boolean) seen[0], "the village should fit its face");
		check((int) seen[1] >= 1, "the village should have villagers: " + seen[1]);
		check((double) seen[4] >= 0.6, "the village should stand on the ground: " + seen[4] + " of its pieces on the ground beside them");
		context.runOnClient(mc -> mc.gui.hud.getChat().clearMessages(false));
		context.waitTicks(2);
		context.takeScreenshot("phase6e-village");
	}

	/**
	 * 6c.4 milestone 7: terraforming an airless icy moon. Plant blocks placed by hand count for nothing;
	 * trees grown from saplings with bone meal (and a little: grass spreading, a crop ripening, bone meal
	 * on grass) give it thin air at 30% (sound carries, the sky turns dark blue, clouds form, and a
	 * player's air runs down slowly), rain from halfway, and air like Cradle's at the end, when animals
	 * come to grass. Then a frozen world terraformed all the way: no cold, and water stays water under
	 * the open sky. Screenshots of the moon at each stage.
	 */
	static void checkTerraforming(ClientGameTestContext context, TestServerContext server, TestServerConnection connection, Universe universe) {
		BodySpec body = universe.bodies().stream().filter(b -> universe.type(b) == PlanetType.ICY_MOON)
				.min(Comparator.comparingInt(BodySpec::halfWidth)).orElse(null);
		check(body != null, "the test world should have an icy moon");
		String name = body.name().toLowerCase(Locale.ROOT);
		double need = Terraforming.treesNeeded(body);
		FaceTransform top = body.faceTransform(CubeFace.POS_Y);
		// A corner of the top face away from its geysers, where the trees are grown.
		IcyMoon icy = PlanetTerrain.of(body).icy();
		int[] corner = Stream.of(new int[] {-20, -20}, new int[] {-20, 20}, new int[] {20, -20}, new int[] {20, 20})
				.max(Comparator.comparingDouble(c -> icy.geysers().stream().filter(g -> g.face() == CubeFace.POS_Y)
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
		check(server.computeOnServer(s -> LocalAir.air(body)) == PlanetType.Air.NONE, body.name() + " should start airless");
		check(context.computeOnClient(mc -> LocalAir.isAirless(mc.player)), body.name() + " should start airless on the client");

		// A floor of dirt over the ground, 33 across, with open space over it; saplings on it every 5 blocks.
		int floor = server.computeOnServer(s -> {
			ServerLevel level = s.overworld();
			int highest = Integer.MIN_VALUE;

			for (int x = cx - 16; x <= cx + 16; x++) {
				for (int z = cz - 16; z <= cz + 16; z++) {
					highest = Math.max(highest, level.getHeight(Heightmap.Types.MOTION_BLOCKING, x, z));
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
		List<BlockPos> spots = new ArrayList<>();

		for (int i = -3; i <= 3; i++) {
			for (int j = -3; j <= 3; j++) {
				spots.add(new BlockPos(cx + 5 * i, floor + 1, cz + 5 * j));
			}
		}

		AtomicInteger next = new AtomicInteger();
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
			level.setBlock(base.offset(0, 0, 2), ((CropBlock) Blocks.WHEAT).getStateForAge(7), 3);
			return Terraforming.grown(body);
		});
		check(handPlaced == 0, body.name() + ": blocks placed by hand should count for nothing, counted " + handPlaced);

		// Nothing burns in a vacuum: torches and lanterns go out as they are set down (and give themselves back when broken), and
		// nothing relights them; redstone torches work.
		Map<String, Integer> airless = lightFires(context, server, new BlockPos(cx + 8, floor, cz + 8), "terraform-" + name + "-burnt-out");
		OuterCraft.LOGGER.info("{} airless: {}", body.name(), airless);
		check(airless.get("torch") == 0 && airless.get("lantern") == 0 && airless.get("wall torch") == 0 && airless.get("fire") == 0 && airless.get("campfire lit") == 0
				&& airless.get("furnace lit") == 0 && airless.get("raw iron left") == 8 && airless.get("relit torch") == 0 && airless.get("relit lantern") == 0,
				body.name() + ": nothing should burn in a vacuum: " + airless);
		check(airless.get("burnt-out torch") == 1 && airless.get("burnt-out lantern") == 1 && airless.get("burnt-out wall torch") == 1 && airless.get("light at the torch") < 8,
				body.name() + ": torches and lanterns should go out where they are set down in a vacuum: " + airless);
		check(airless.get("torch spot drops a torch") == 1 && airless.get("lantern spot drops a lantern") == 1, body.name() + ": a burnt-out torch or lantern should give itself back: " + airless);
		check(airless.get("redstone torch") == 1, body.name() + ": a redstone torch should still be placed in a vacuum");

		// Trees until its air turns thin.
		int thinTrees = (int) Math.ceil(Terraforming.THIN_AT * need);
		int grew = growTrees(server, spots, next, thinTrees);
		double[] thin = server.computeOnServer(s -> new double[] {Terraforming.grown(body), Terraforming.progress(body)});
		check(grew == thinTrees && thin[0] == grew, body.name() + ": " + thinTrees + " trees should have grown and counted, " + grew + " grew and " + thin[0] + " counted");
		check(server.computeOnServer(s -> LocalAir.air(body)) == PlanetType.Air.THIN,
				body.name() + " should have thin air at " + thin[1]);
		teleport(server, stand.getX() + 0.5, stand.getY() + 2, stand.getZ() + 0.5, 135, -10);
		settle(context, connection);
		context.waitTicks(30);
		double clientThin = context.computeOnClient(mc -> Terraforming.progress(body));
		boolean vacuum = context.computeOnClient(mc -> LocalAir.isAirless(mc.player));
		float thinSky = context.computeOnClient(mc -> DistantBodies.spaceness(mc.level, mc.gameRenderer.mainCamera()));
		boolean clouds = context.computeOnClient(mc -> CloudShell.of(body) != null);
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
		Map<String, Integer> burning = lightFires(context, server, new BlockPos(cx + 8, floor, cz + 11), "terraform-" + name + "-relit");
		OuterCraft.LOGGER.info("{} with thin air: {}", body.name(), burning);
		check(burning.get("torch") == 1 && burning.get("lantern") == 1 && burning.get("wall torch") == 1 && burning.get("redstone torch") == 1 && burning.get("fire") == 1
				&& burning.get("campfire lit") == 1 && burning.get("furnace lit") == 1 && burning.get("light at the torch") >= 13,
				body.name() + ": everything should burn in thin air: " + burning);
		check(burning.get("relit torch") == 1 && burning.get("relit lantern") == 1, body.name() + ": flint and steel should light burnt-out torches and lanterns where there is air: " + burning);

		// What else grows counts a little: grass spreading onto dirt, a crop ripening, bone meal on grass.
		double[] small = server.computeOnServer(s -> {
			ServerLevel level = s.overworld();
			double before = Terraforming.grown(body);
			level.setBlock(patch, Blocks.GRASS_BLOCK.defaultBlockState(), 3);

			for (int i = 0; i < 400; i++) {
				level.getBlockState(patch).randomTick(level, patch, level.getRandom());
			}

			int spread = -1;

			for (BlockPos at : BlockPos.betweenClosed(patch.offset(-1, -3, -1), patch.offset(1, 1, 1))) {
				spread += level.getBlockState(at).is(Blocks.GRASS_BLOCK) ? 1 : 0;
			}

			double afterGrass = Terraforming.grown(body);
			level.setBlock(crop, Blocks.FARMLAND.defaultBlockState(), 3);
			CropBlock wheat = (CropBlock) Blocks.WHEAT;
			level.setBlock(crop.above(), wheat.getStateForAge(6), 3);
			wheat.growCrops(level, crop.above(), wheat.getStateForAge(6));
			double afterCrop = Terraforming.grown(body);
			BoneMealItem.growCrop(new ItemStack(Items.BONE_MEAL), level, patch);
			double afterBloom = Terraforming.grown(body);
			return new double[] {spread, afterGrass - before, afterCrop - afterGrass, afterBloom - afterCrop, level.getMaxLocalRawBrightness(patch.above()),
					level.getBrightness(LightLayer.SKY, patch.above())};
		});
		OuterCraft.LOGGER.info("{}: grass spread onto {} blocks (light over it {}, sky light {}), counted {}; a crop ripening {}; bone meal on grass {}", body.name(), (int) small[0],
				(int) small[4], (int) small[5], small[1], small[2], small[3]);
		check(small[0] > 0 && Math.abs(small[1] - small[0] / Terraforming.BLOCKS_PER_TREE) < 1e-9,
				body.name() + ": grass spreading onto " + small[0] + " blocks should count " + small[0] / Terraforming.BLOCKS_PER_TREE + ", counted " + small[1]);
		check(Math.abs(small[2] - 0.01) < 1e-9 && Math.abs(small[3] - 0.01) < 1e-9, body.name() + ": a crop ripening and bone meal on grass should count 0.01 each: " + small[2] + ", " + small[3]);

		// Trees until halfway: rain.
		int wetTrees = (int) Math.ceil(Terraforming.WET_AT * need - server.computeOnServer(s -> Terraforming.grown(body)));
		growTrees(server, spots, next, wetTrees);
		command(server, "weather rain");
		context.waitTicks(80);
		Object[] rain = server.computeOnServer(s -> {
			ServerLevel level = s.overworld();
			BlockPos open = level.getHeightmapPos(Heightmap.Types.MOTION_BLOCKING, stand.offset(0, 0, -3));
			return new Object[] {Terraforming.progress(body), level.precipitationAt(open), open};
		});
		Object clientRain = context.computeOnClient(mc -> mc.level.getPrecipitationAt((BlockPos) rain[2]));
		float rainLevel = context.computeOnClient(mc -> mc.level.getRainLevel(1));
		context.takeScreenshot("terraform-" + name + "-rain");
		command(server, "weather clear");
		OuterCraft.LOGGER.info("{} {} of the way: rain {} on the server, {} on the client, rain level {}", body.name(), rain[0], rain[1], clientRain, rainLevel);
		check(rain[1] == Biome.Precipitation.RAIN && clientRain == Biome.Precipitation.RAIN && rainLevel > 0.3f,
				body.name() + " should have rain from halfway (" + rain[0] + "): " + rain[1] + ", " + clientRain + ", " + rainLevel);

		// Trees until its air is breathable.
		int lastTrees = (int) Math.ceil(need - server.computeOnServer(s -> Terraforming.grown(body)));
		growTrees(server, spots, next, lastTrees);
		check(server.computeOnServer(s -> Terraforming.progress(body)) >= 1
				&& server.computeOnServer(s -> LocalAir.air(body)) == PlanetType.Air.BREATHABLE,
				body.name() + "'s air should be breathable once " + need + " trees' worth has grown (" + next.get() + " saplings planted)");
		context.waitTicks(30);
		float clearSky = context.computeOnClient(mc -> DistantBodies.spaceness(mc.level, mc.gameRenderer.mainCamera()));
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

					BlockPos at = level.getHeightmapPos(Heightmap.Types.MOTION_BLOCKING_NO_LEAVES, new BlockPos(x, 0, z)).below();

					if (!level.getBlockState(at).isAir() && level.getFluidState(at).isEmpty()) {
						level.setBlock(at, Blocks.GRASS_BLOCK.defaultBlockState(), 2);
					}
				}
			}

			Herds.every = 20;
		});
		command(server, "gamerule spawn_mobs true");
		context.waitTicks(200);
		int animals = server.computeOnServer(s -> {
			ServerPlayer player = s.getPlayerList().getPlayers().get(0);
			return s.overworld().getEntitiesOfClass(Animal.class, player.getBoundingBox().inflate(64)).size();
		});
		context.takeScreenshot("terraform-" + name + "-animals");
		server.runOnServer(s -> Herds.every = 200);
		command(server, "gamerule spawn_mobs false");
		OuterCraft.LOGGER.info("{} terraformed: {} animals came round in 200 ticks", body.name(), animals);
		check(animals >= 2, body.name() + ": animals should come to grass once its air is breathable, " + animals + " came");
		server.runOnServer(s -> s.overworld().getEntitiesOfClass(Animal.class,
				s.getPlayerList().getPlayers().get(0).getBoundingBox().inflate(96)).forEach(Entity::discard));
		command(server, "oc terraform " + name + " 0");
		command(server, "gamerule random_tick_speed 3");

		// A frozen world terraformed all the way: no cold, and water stays water under the open sky.
		BodySpec frozen = universe.bodies().stream().filter(b -> universe.type(b) == PlanetType.FROZEN).findFirst().orElse(null);

		if (frozen == null) {
			OuterCraft.LOGGER.info("No frozen world in this test world to warm");
			return;
		}

		String frozenName = frozen.name().toLowerCase(Locale.ROOT);
		FaceTransform frozenTop = frozen.faceTransform(CubeFace.POS_Y);
		command(server, "oc terraform " + frozenName + " 100");
		command(server, "execute as @p run oc tp " + frozenName + " top");
		settle(context, connection);
		int ground = server.computeOnServer(s -> {
			ServerLevel level = s.overworld();
			int y = level.getHeight(Heightmap.Types.MOTION_BLOCKING, frozenTop.originX(), frozenTop.originZ());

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
	static void outOfShadow(ClientGameTestContext context, TestServerContext server, Universe universe, BodySpec body) {
		long step = Math.max(1, (long) (SolarTime.dayLength(universe, body) / 30));

		for (int i = 0; i < 10; i++) {
			double[] sky = server.computeOnServer(s -> {
				ServerPlayer player = s.getPlayerList().getPlayers().get(0);
				double dark = Eclipses.darkness(Eclipses.hiddenAt(universe, player.getX(), player.getY(), player.getZ(), UniverseClock.time(s.overworld())));
				return new double[] {dark, s.overworld().environmentAttributes().getValue(EnvironmentAttributes.SKY_LIGHT_LEVEL, player.position())};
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
	static Map<String, Integer> lightFires(ClientGameTestContext context, TestServerContext server, BlockPos start, String screenshot) {
		BlockPos pillar = start.east(6).above(), wallTorch = pillar.south(), burntTorch = start.east(7).above(), burntLantern = start.east(8).above();
		Map<String, Integer> what = new LinkedHashMap<>();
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
			level.setBlock(burntTorch, BurntOut.TORCH.defaultBlockState(), 3);
			level.setBlock(burntLantern, BurntOut.LANTERN.defaultBlockState(), 3);
			Item[] items = {Items.TORCH, Items.LANTERN, Items.REDSTONE_TORCH,
					Items.FLINT_AND_STEEL, Items.CAMPFIRE};

			for (int i = 0; i < items.length; i++) {
				click(player, level, items[i], start.east(i), Direction.UP);
			}

			click(player, level, Items.TORCH, pillar, Direction.SOUTH);
			click(player, level, Items.FLINT_AND_STEEL, burntTorch, Direction.UP);
			click(player, level, Items.FLINT_AND_STEEL, burntLantern, Direction.UP);
			BlockPos furnace = start.east(5).above();
			level.setBlock(furnace, Blocks.FURNACE.defaultBlockState(), 3);

			if (level.getBlockEntity(furnace) instanceof AbstractFurnaceBlockEntity oven) {
				oven.setItem(0, new ItemStack(Items.RAW_IRON, 8));
				oven.setItem(1, new ItemStack(Items.COAL, 4));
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
			BiFunction<BlockPos, Block, Integer> is = (at, block) -> level.getBlockState(at).is(block) ? 1 : 0;
			Predicate<BlockState> lit = state -> state.getValue(BlockStateProperties.LIT);
			BiFunction<BlockPos, Item, Integer> drops = (at, item) ->
					Block.getDrops(level.getBlockState(at), level, at, null).stream().anyMatch(stack -> stack.is(item)) ? 1 : 0;
			BlockState campfire = level.getBlockState(start.east(4).above()), furnace = level.getBlockState(start.east(5).above());
			what.put("torch", is.apply(start.above(), Blocks.TORCH));
			what.put("burnt-out torch", is.apply(start.above(), BurntOut.TORCH));
			what.put("lantern", is.apply(start.east(1).above(), Blocks.LANTERN));
			what.put("burnt-out lantern", is.apply(start.east(1).above(), BurntOut.LANTERN));
			what.put("wall torch", is.apply(wallTorch, Blocks.WALL_TORCH));
			what.put("burnt-out wall torch", is.apply(wallTorch, BurntOut.WALL_TORCH));
			what.put("redstone torch", is.apply(start.east(2).above(), Blocks.REDSTONE_TORCH));
			what.put("campfire lit", campfire.is(Blocks.CAMPFIRE) && lit.test(campfire) ? 1 : 0);
			what.put("furnace lit", furnace.is(Blocks.FURNACE) && lit.test(furnace) ? 1 : 0);
			what.put("raw iron left", level.getBlockEntity(start.east(5).above()) instanceof AbstractFurnaceBlockEntity f ? f.getItem(0).getCount() : -1);
			what.put("relit torch", is.apply(burntTorch, Blocks.TORCH));
			what.put("relit lantern", is.apply(burntLantern, Blocks.LANTERN));
			what.put("light at the torch", level.getBrightness(LightLayer.BLOCK, start.above()));
			what.put("torch spot drops a torch", drops.apply(start.above(), Items.TORCH));
			what.put("lantern spot drops a lantern", drops.apply(start.east(1).above(), Items.LANTERN));

			for (int i = 0; i < 9; i++) {
				level.setBlock(start.east(i).above(), Blocks.AIR.defaultBlockState(), 3);
				level.setBlock(start.east(i).above().south(), Blocks.AIR.defaultBlockState(), 3);
			}
		});
		return what;
	}

	/** Of the spots, saplings are planted in the first so many: x up to the grid's middle, clear of the stand and the patches. */
	private static final int SAPLING_SPOTS = 28;

	/**
	 * Grows trees from oak saplings with bone meal at the spots in turn until {@code count} have grown; once the first
	 * {@link #SAPLING_SPOTS} are used (since 2026-12-21 a world needs three times the trees, more than there is room for), the
	 * rest are counted as grown there, as a sapling growing counts ({@link Terraforming#grew}). How many grew or were counted.
	 */
	static int growTrees(TestServerContext server, List<BlockPos> spots, AtomicInteger next, int count) {
		return server.computeOnServer(s -> {
			ServerLevel level = s.overworld();
			int grown = 0;

			while (grown < count && next.get() < Math.min(SAPLING_SPOTS, spots.size())) {
				BlockPos at = spots.get(next.getAndIncrement());
				level.setBlock(at, Blocks.OAK_SAPLING.defaultBlockState(), 3);

				for (int i = 0; i < 60 && level.getBlockState(at).is(Blocks.OAK_SAPLING); i++) {
					BoneMealItem.growCrop(new ItemStack(Items.BONE_MEAL), level, at);
				}

				grown += level.getBlockState(at).is(Blocks.OAK_LOG) ? 1 : 0;
			}

			while (grown < count && next.get() >= Math.min(SAPLING_SPOTS, spots.size())) {
				Terraforming.grew(level, spots.getFirst(), Terraforming.Growth.TREE);
				grown++;
			}

			return grown;
		});
	}

	/**
	 * 6c.4 milestone 7: a hothouse terraformed. Its toxic haze thins as life grows (the fog reaching
	 * farther), its air turns thin at 30% and its orange sky Cradle's blue; at the end the haze is gone
	 * and the air breathable. Screenshots before, partway and after.
	 */
	static void checkHothouseClearing(ClientGameTestContext context, TestServerContext server, TestServerConnection connection, Universe universe) {
		BodySpec body = universe.bodies().stream().filter(b -> universe.type(b) == PlanetType.HOTHOUSE).findFirst().orElse(null);
		check(body != null, "the world of seed " + HOTHOUSE_SEED + " should have a hothouse");
		String name = body.name().toLowerCase(Locale.ROOT);
		command(server, "gamemode creative @p");
		server.runOnServer(OuterCraftClientGameTest::letPlayerHover);
		command(server, "execute as @p run oc tp " + name + " top");
		settle(context, connection);
		command(server, "execute as @p at @s run oc time until noon");
		context.waitTicks(20);
		float[][] haze = new float[3][];
		Vector3fc[] sky = new Vector3fc[3];
		PlanetType.Air[] air = new PlanetType.Air[3];
		String[] stages = {"haze", "clearing", "clear"};
		int[] percent = {0, 60, 100};

		for (int i = 0; i < 3; i++) {
			command(server, "oc terraform " + name + " " + percent[i]);
			context.waitTicks(40);
			haze[i] = context.computeOnClient(mc -> Haze.distances(mc.level, mc.gameRenderer.mainCamera()));
			sky[i] = context.computeOnClient(mc -> new Vector3f(mc.level.environmentAttributes().getValue(EnvironmentAttributes.SKY_COLOR,
					mc.gameRenderer.mainCamera().position())));
			air[i] = context.computeOnClient(mc -> LocalAir.air(body));
			context.takeScreenshot("terraform-" + name + "-" + stages[i]);
			OuterCraft.LOGGER.info("{} {}% terraformed: {} on the client, haze {}, sky {}", body.name(), percent[i], air[i], haze[i] == null ? "none" : Arrays.toString(haze[i]), sky[i]);
		}

		command(server, "oc terraform " + name + " 0");
		check(air[0] == PlanetType.Air.TOXIC && air[1] == PlanetType.Air.THIN
				&& air[2] == PlanetType.Air.BREATHABLE, body.name() + "'s air should go toxic, thin, breathable: " + Arrays.toString(air));
		check(haze[0] != null && haze[1] != null && haze[1][1] >= 2 * haze[0][1], body.name() + "'s haze should thin as it is terraformed");
		check(haze[2] == null || haze[2][1] > 10 * haze[0][1], body.name() + "'s haze should be gone once terraformed");
		check(sky[0].x() > sky[0].z() && sky[2].z() > sky[2].x(), body.name() + "'s sky should turn from orange to blue: " + sky[0] + " to " + sky[2]);
	}

	/** 6c.4 milestone 6: a hothouse's biggest volcano, as {@link #checkVolcanicMoon}'s, with smoke rising from it in the thick air. */
	static void checkHothouseVolcano(ClientGameTestContext context, TestServerContext server, TestServerConnection connection, Universe universe) {
		BodySpec body = universe.bodies().stream().filter(b -> universe.type(b) == PlanetType.HOTHOUSE).findFirst().orElse(null);
		check(body != null, "the world of seed " + HOTHOUSE_SEED + " should have a hothouse");
		checkVolcano(context, server, connection, body, false);
	}
}
