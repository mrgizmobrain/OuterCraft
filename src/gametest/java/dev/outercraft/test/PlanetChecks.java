package dev.outercraft.test;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.EnumMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.TreeMap;
import java.util.function.Function;
import java.util.function.Predicate;
import java.util.stream.Stream;

import org.joml.Vector3d;
import org.joml.Vector3i;

import net.fabricmc.fabric.api.client.gametest.v1.context.ClientGameTestContext;
import net.fabricmc.fabric.api.client.gametest.v1.context.TestServerConnection;
import net.fabricmc.fabric.api.client.gametest.v1.context.TestServerContext;
import net.minecraft.client.CloudStatus;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.resources.Identifier;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.tags.BlockTags;
import net.minecraft.tags.FluidTags;
import net.minecraft.util.ARGB;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EntityTypes;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.entity.monster.ElderGuardian;
import net.minecraft.world.entity.projectile.EyeOfEnder;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.biome.Biomes;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.EndPortalFrameBlock;
import net.minecraft.world.level.block.RotatedPillarBlock;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.entity.ChestBlockEntity;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.chunk.LevelChunk;
import net.minecraft.world.level.levelgen.Heightmap;
import net.minecraft.world.level.material.FluidState;
import net.minecraft.world.level.storage.loot.BuiltInLootTables;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;

import dev.outercraft.OuterCraft;
import dev.outercraft.client.render.CloudShellRenderer;
import dev.outercraft.client.render.DistantBodies;
import dev.outercraft.client.render.FarGroundRenderer;
import dev.outercraft.client.render.Haze;
import dev.outercraft.environment.CloudShell;
import dev.outercraft.environment.LocalAir;
import dev.outercraft.math.CubeFace;
import dev.outercraft.math.FaceTransform;
import dev.outercraft.physics.BodyGravity;
import dev.outercraft.universe.BodySpec;
import dev.outercraft.universe.EndPortalCore;
import dev.outercraft.universe.PlanetType;
import dev.outercraft.universe.PlotLayout;
import dev.outercraft.universe.SystemGenerator;
import dev.outercraft.universe.Universe;
import dev.outercraft.universe.UniverseDimension;
import dev.outercraft.worldgen.BuriedMonuments;
import dev.outercraft.worldgen.CavernDecoration;
import dev.outercraft.worldgen.EditableStructures;
import dev.outercraft.worldgen.FrozenCaverns;
import dev.outercraft.worldgen.GiantClouds;
import dev.outercraft.worldgen.PlanetBiome;
import dev.outercraft.worldgen.PlanetBiomeSource;
import dev.outercraft.worldgen.PlanetClimate;
import dev.outercraft.worldgen.PlanetTerrain;

import static dev.outercraft.test.OuterCraftClientGameTest.*;

/** What planets and moons are like: living planets, craters and impacts, clouds, planet types, frozen and hot worlds, gas giants, moons, the hollow core. Sections of {@link OuterCraftClientGameTest}. */
final class PlanetChecks {
	private PlanetChecks() {
	}

	/**
	 * 6c.4 milestone 1: planet types and their rules. Server and client agree on every body's type. On
	 * one planet of each type this universe has: in survival, the air bar holds in breathable air, goes
	 * down a third as fast in thin air as in none, and at full speed in toxic air or gas; a pig keeps its
	 * air in thin air; sound carries in any air; thin air's sky is dark; lifeless worlds are bare rock
	 * with no water. Screenshots of each type's ground at noon.
	 */
	static void checkPlanetTypes(ClientGameTestContext context, TestServerContext server, TestServerConnection connection, Universe universe) {
		String serverTypes = server.computeOnServer(s -> {
			Universe u = UniverseDimension.universe(s.overworld());
			return u.bodies().stream().map(b -> b.name() + "=" + u.type(b)).toList().toString();
		});
		String clientTypes = context.computeOnClient(mc -> Universe.layout().bodies().stream().map(b -> b.name() + "=" + Universe.layout().type(b)).toList().toString());
		OuterCraft.LOGGER.info("Types: {}", serverTypes);
		check(serverTypes.equals(clientTypes), "the client should see the same types as the server: " + clientTypes);

		Map<PlanetType, BodySpec> oneOfEach = new EnumMap<>(PlanetType.class);

		for (BodySpec body : universe.bodies()) {
			PlanetType type = universe.type(body);

			if (type != null && !type.isMoon()) {
				oneOfEach.putIfAbsent(type, body);
			}
		}

		command(server, "weather clear");
		command(server, "effect clear @p");

		for (var entry : oneOfEach.entrySet()) {
			PlanetType type = entry.getKey();
			BodySpec body = entry.getValue();
			PlanetType.Air air = type.air();
			String name = type.name().toLowerCase(Locale.ROOT);
			command(server, "gamemode creative @p");
			server.runOnServer(OuterCraftClientGameTest::letPlayerHover);
			command(server, "execute as @p run oc tp " + body.name().toLowerCase(Locale.ROOT) + " top");
			command(server, "execute as @p at @s run oc time until noon");
			settle(context, connection);
			context.waitTicks(40);

			// Breathing, in survival (creative players never run out), on a stone pad laid on the ground
			// or the sea in the middle of the top face, so no one stands in water.
			FaceTransform top = body.faceTransform(CubeFace.POS_Y);
			int pad = server.computeOnServer(s -> {
				ServerLevel level = s.overworld();
				int y = level.getHeightmapPos(Heightmap.Types.MOTION_BLOCKING, new BlockPos(top.originX(), 0, top.originZ())).getY();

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
			int pigAir = server.computeOnServer(s -> s.overworld().getEntities(EntityTypes.PIG, e -> e.entityTags().contains("outercraft_type_test")).stream()
					.mapToInt(Entity::getAirSupply).min().orElse(-1000));
			command(server, "kill @e[tag=outercraft_type_test]");
			server.runOnServer(s -> s.getPlayerList().getPlayers().get(0).setAirSupply(300));
			command(server, "gamemode creative @p");
			int used = before - after;

			// Hearing, the sky, the ground.
			boolean vacuum = context.computeOnClient(mc -> LocalAir.isAirless(mc.player));
			float sky = context.computeOnClient(mc -> DistantBodies.spaceness(mc.level, mc.gameRenderer.mainCamera()));
			// The ground's biome; water in the ground near the top, and how much of it is under the open sky.
			Object[] ground = server.computeOnServer(s -> {
				ServerLevel level = s.overworld();
				BlockPos at = level.getHeightmapPos(Heightmap.Types.MOTION_BLOCKING, new BlockPos(top.originX() + 5, 0, top.originZ() + 5));
				int water = 0, open = 0, inSulfurCaves = 0;
				String firstWet = "none";

				for (int x = top.originX() - 40; x < top.originX() + 40; x += 2) {
					for (int z = top.originZ() - 40; z < top.originZ() + 40; z += 2) {
						int surface = level.getHeight(Heightmap.Types.WORLD_SURFACE, x, z);

						for (int y = PlotLayout.SURFACE_Y - 12; y < PlotLayout.SURFACE_Y; y++) {
							BlockPos cell = new BlockPos(x, y, z);

							if (!level.getFluidState(cell).is(FluidTags.WATER)) {
								continue;
							}

							// A hothouse's sulfur caves have the game's own springs and pools in them; on a small one they come near the
							// top. Their water counts as theirs within a biome cell (4 blocks) of them, where it runs out of a spring.
							var sulfur = Identifier.parse(PlanetBiome.SULFUR_CAVES.key());

							if (Stream.of(cell, cell.below(4), cell.above(4), cell.north(4), cell.south(4), cell.east(4), cell.west(4)).anyMatch(c -> level.getBiome(c).is(sulfur))) {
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

			if (air == PlanetType.Air.THIN) {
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
			check(air == PlanetType.Air.THIN ? sky > 0.3 && sky < 0.6 : air.any() ? sky < 0.05 : sky == 1,
					body.name() + ": its sky should be " + (air == PlanetType.Air.THIN ? "dark blue" : air.any() ? "the day's" : "space's") + ", is " + sky);

			// Each lifeless type on its own lifeless ground: frozen worlds' seas iced over, the rest dry.
			PlanetBiome waste = PlanetClimate.wasteOf(type);

			if (waste != null) {
				check(biome.equals(waste.key()), body.name() + " should be " + waste.key() + ": " + biome);
				check(type.hasWater() ? openWater == 0 : water == 0, body.name() + " should have no water " + (type.hasWater() ? "under the open sky: " + openWater : "at all: " + water));
			} else {
				check(Arrays.stream(PlanetBiome.values()).noneMatch(b -> b.lifeless() && b.key().equals(biome)), body.name() + " should not be lifeless: " + biome);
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
			context.takeScreenshot("phase6c4-" + name + "-" + body.name().toLowerCase(Locale.ROOT));

			if (type == PlanetType.FROZEN) {
				checkFrozenWorld(context, server, connection, body, top, pad);
			}

			if (type == PlanetType.SCORCHED) {
				checkScorchedWorld(context, server, connection, body, top);
			}

			if (type == PlanetType.DESERT) {
				checkDesertWorld(context, server, connection, body, top);
			}

			if (type == PlanetType.GAS_GIANT) {
				checkGasGiant(context, server, connection, body, top, pad);
			}
		}

		OuterCraft.LOGGER.info("Types checked on the ground: {}", oneOfEach.keySet());
		check(oneOfEach.containsKey(PlanetType.TEMPERATE), "Cradle should be temperate");
		server.runOnServer(OuterCraftClientGameTest::letPlayerHover);
		command(server, "execute as @p run oc tp cradle top");
		settle(context, connection);
	}

	/**
	 * 6c.4 milestone 3: a desert world. A cold one is mostly rusty cold desert; fields of dunes stand on
	 * its plains; at its pole (the corner of the cube it spins about) is a cap of ice; and in a
	 * thunderstorm a dust storm closes in. Screenshots of dunes from above, the polar cap and the storm.
	 */
	static void checkDesertWorld(ClientGameTestContext context, TestServerContext server, TestServerConnection connection, BodySpec body, FaceTransform top) {
		PlanetTerrain terrain = PlanetTerrain.of(body);
		double base = PlanetClimate.of(Universe.layout(), body).baseTemperature();
		String name = body.name().toLowerCase(Locale.ROOT);
		int r = body.halfWidth();

		// The ground round the middle of the top face: rusty on a cold desert.
		int[] ground = server.computeOnServer(s -> {
			ServerLevel level = s.overworld();
			int columns = 0, rust = 0, sand = 0, azaleas = 0;

			for (int x = top.originX() - 40; x <= top.originX() + 40; x += 2) {
				for (int z = top.originZ() - 40; z <= top.originZ() + 40; z += 2) {
					BlockPos at = new BlockPos(x, level.getHeight(Heightmap.Types.WORLD_SURFACE, x, z) - 1, z);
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
		check(ground[3] == 0, body.name() + " should have no azalea trees (grown up from lush caves): " + Arrays.toString(ground));

		if (base < 0) {
			check(ground[1] > ground[0] / 3, body.name() + " is a cold desert and should be mostly rusty ground: " + Arrays.toString(ground));
		}

		// The highest dune within reach of the top face's middle, seen from above.
		int[] dune = null;
		double highest = 0;

		for (int lx = -(int) (0.7 * r); lx <= 0.7 * r; lx += 4) {
			for (int lz = -(int) (0.7 * r); lz <= 0.7 * r; lz += 4) {
				Vector3d p = CubeFace.POS_Y.localToBody().apply(new Vector3d(lx + 0.5, r, lz + 0.5), new Vector3d());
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
		int poleY = top.originY() + r + Math.max(poleGround, PlanetTerrain.SEA_LEVEL_OFFSET);
		// Looking back toward the face's middle.
		teleport(server, top.originX() + pole[0] + 0.5, poleY + 4, top.originZ() + pole[1] + 0.5, (float) Math.toDegrees(Math.atan2(pole[0], -pole[1])), 15);
		settle(context, connection);
		Object[] cap = server.computeOnServer(s -> {
			ServerLevel level = s.overworld();
			int columns = 0, icy = 0;

			for (int x = top.originX() + pole[0] - 10; x <= top.originX() + pole[0] + 10; x++) {
				for (int z = top.originZ() + pole[1] - 10; z <= top.originZ() + pole[1] + 10; z++) {
					BlockState state = level.getBlockState(new BlockPos(x, level.getHeight(Heightmap.Types.WORLD_SURFACE, x, z) - 1, z));
					columns++;
					icy += state.is(Blocks.SNOW_BLOCK) || state.is(Blocks.SNOW) || state.is(BlockTags.ICE) || state.is(Blocks.POWDER_SNOW) ? 1 : 0;
				}
			}

			return new Object[] {level.getBiome(new BlockPos(top.originX() + pole[0], poleY, top.originZ() + pole[1])).getRegisteredName(), icy, columns};
		});
		OuterCraft.LOGGER.info("{}'s pole: biome {}, snow or ice on top of {} of {} columns", body.name(), cap[0], cap[1], cap[2]);
		check("minecraft:ice_spikes".equals(cap[0]) || "minecraft:frozen_ocean".equals(cap[0]), body.name() + "'s pole should be a cap of ice: " + cap[0]);
		check((int) cap[1] > (int) cap[2] / 2, body.name() + "'s pole should be snow and ice: " + Arrays.toString(cap));
		// Its cap would snow, but nothing falls on a desert world.
		String[] falls = context.computeOnClient(mc -> {
			BlockPos at = mc.player.blockPosition();
			return new String[] {mc.level.getPrecipitationAt(at).name(), mc.level.getBiome(at).value().getPrecipitationAt(at, mc.level.getSeaLevel()).name()};
		});
		OuterCraft.LOGGER.info("{}'s pole: {} falls there (its biome alone would give {})", body.name(), falls[0], falls[1]);
		check("NONE".equals(falls[0]) && !"NONE".equals(falls[1]), body.name() + "'s pole should have no rain or snow, though its biome would: " + Arrays.toString(falls));
		context.runOnClient(mc -> mc.gui.hud.getChat().clearMessages(false));
		context.waitTicks(10);
		context.takeScreenshot("phase6c4-desert-pole-" + name);

		// A dust storm, in a thunderstorm, back over the middle of the top face.
		command(server, "execute as @p run oc tp " + name + " top");
		settle(context, connection);
		float[] calm = context.computeOnClient(mc -> Haze.distances(mc.level, mc.gameRenderer.mainCamera()));
		int calmParticles = context.computeOnClient(OuterCraftClientGameTest::particleCount);
		command(server, "weather thunder");
		context.waitTicks(160);
		float[] storm = context.computeOnClient(mc -> Haze.distances(mc.level, mc.gameRenderer.mainCamera()));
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
		OuterCraft.LOGGER.info("{}: dust calm {}, in a thunderstorm from {} to {} blocks; particles {} calm, {} in the storm; raining {}", body.name(), Arrays.toString(calm),
				storm == null ? "-" : storm[0], storm == null ? "-" : storm[1], calmParticles, stormParticles, raining);
		check(calm == null, body.name() + " should have no dust in fair weather: " + Arrays.toString(calm));
		check(storm != null && storm[1] < 80, body.name() + " should have a thick dust storm in a thunderstorm: " + Arrays.toString(storm));
		check(stormParticles - calmParticles > 500, body.name() + "'s dust storm should blow sand past: particles " + calmParticles + " calm, " + stormParticles + " in the storm");
		check(!raining, body.name() + " should have no rain in a thunderstorm, only dust");
	}

	/**
	 * 6c.4 milestone 2: a scorched world. Its ground is dark baked rock, cratered, with no ice, water or
	 * snow; down through the middle of its top face to the core it is rich in metal (and the ancient
	 * debris deep down is counted). Screenshot looking down over its craters.
	 */
	static void checkScorchedWorld(ClientGameTestContext context, TestServerContext server, TestServerConnection connection, BodySpec body, FaceTransform top) {
		int[] found = server.computeOnServer(s -> {
			ServerLevel level = s.overworld();
			int lowest = Integer.MAX_VALUE, highest = Integer.MIN_VALUE, columns = 0, baked = 0, cold = 0, metal = 0, coal = 0, debris = 0, magma = 0;

			for (int x = top.originX() - 40; x <= top.originX() + 40; x++) {
				for (int z = top.originZ() - 40; z <= top.originZ() + 40; z++) {
					int surface = level.getHeight(Heightmap.Types.WORLD_SURFACE, x, z) - 1;
					BlockState ground = level.getBlockState(new BlockPos(x, surface, z));
					lowest = Math.min(lowest, surface);
					highest = Math.max(highest, surface);
					columns++;
					baked += ground.is(Blocks.STONE) || ground.is(Blocks.TUFF) || ground.is(Blocks.ANDESITE) || ground.is(Blocks.BASALT) || ground.is(Blocks.SMOOTH_BASALT)
							|| ground.is(Blocks.BLACKSTONE) || ground.is(Blocks.GRAVEL) || ground.is(Blocks.CALCITE) || ground.is(Blocks.MAGMA_BLOCK) ? 1 : 0;
					magma += ground.is(Blocks.MAGMA_BLOCK) ? 1 : 0;

					for (int y = top.originY() + body.coreHalfWidth(); y <= surface; y++) {
						BlockState state = level.getBlockState(new BlockPos(x, y, z));
						cold += state.is(BlockTags.ICE) || state.is(Blocks.SNOW_BLOCK) || state.getFluidState().is(FluidTags.WATER) ? 1 : 0;
						metal += state.is(BlockTags.IRON_ORES) || state.is(BlockTags.GOLD_ORES) || state.is(BlockTags.COPPER_ORES) ? 1 : 0;
						coal += state.is(Blocks.COAL_ORE) || state.is(Blocks.DEEPSLATE_COAL_ORE) ? 1 : 0;
						debris += state.is(Blocks.ANCIENT_DEBRIS) ? 1 : 0;
					}
				}
			}

			return new int[] {columns, baked, cold, highest - lowest, metal, coal, debris, magma};
		});
		OuterCraft.LOGGER.info("{}: baked rock on top of {} of {} columns ({} glowing), ground {} blocks from lowest to highest; {} cold blocks; ore: metal {}, coal {}, ancient debris {}",
				body.name(), found[1], found[0], found[7], found[3], found[2], found[4], found[5], found[6]);
		check(found[1] > 0.9 * found[0], body.name() + " should be bare baked rock: " + Arrays.toString(found));
		check(found[2] == 0, body.name() + " should have no ice, snow or water: " + Arrays.toString(found));
		check(found[4] > found[5], body.name() + " should be richer in metal than in coal: " + Arrays.toString(found));

		// From above, looking down over its craters.
		server.runOnServer(OuterCraftClientGameTest::letPlayerHover);
		teleport(server, top.originX() - 20.5, PlotLayout.SURFACE_Y + 45, top.originZ() - 20.5, -45, 50);
		settle(context, connection);
		context.runOnClient(mc -> mc.gui.hud.getChat().clearMessages(false));
		context.waitTicks(20);
		context.takeScreenshot("phase6c4-scorched-craters-" + body.name().toLowerCase(Locale.ROOT));
	}

	/**
	 * A frozen world: shards of obsidian and ice stand on its ground; water and lava set down under the
	 * open sky freeze (to ice and obsidian), but under a roof stay liquid; and deep below are warm
	 * caverns of grass and moss, lush caves, lit, with trees. Screenshots of the shards and of a cavern.
	 */
	static void checkFrozenWorld(ClientGameTestContext context, TestServerContext server, TestServerConnection connection, BodySpec body, FaceTransform top, int pad) {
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
		check(shards[0] > 0 && shards[1] > 0, body.name() + " should have shards of obsidian and ice: " + Arrays.toString(shards));
		check(frozen[0].equals(Blocks.ICE.getName().getString()) && frozen[1].equals(Blocks.OBSIDIAN.getName().getString()),
				"water and lava under the open sky should freeze to ice and obsidian: " + Arrays.toString(frozen));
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
		context.takeScreenshot("phase6c4-frozen-shards-" + body.name().toLowerCase(Locale.ROOT));

		// Down into a cavern: the greenest grass or moss floor with room over it near the middle of the face. (Room
		// that vines and plants hang or stand in counts. Not just the first floor found: the game's own lush cave
		// decoration lands elsewhere whenever the game's biomes change, and the first can be a bare pocket by the
		// buried sea.)
		FrozenCaverns caverns = FrozenCaverns.of(body);
		int highest = top.originY() + caverns.highestCell(), lowest = top.originY() + caverns.lowestCell();
		BlockPos floor = server.computeOnServer(s -> {
			ServerLevel level = s.overworld();
			Predicate<BlockPos> open = at -> level.getBlockState(at).getCollisionShape(level, at).isEmpty();
			Predicate<BlockState> green = state -> state.is(Blocks.GRASS_BLOCK) || state.is(Blocks.MOSS_BLOCK);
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
						logs += state.is(BlockTags.LOGS) ? 1 : 0;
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
		check((int) cavern[1] > 40 && (int) cavern[2] > 10 && (int) cavern[3] > 0 && (int) cavern[4] > 0, "a frozen world's caverns should be green, wooded and lit: " + Arrays.toString(cavern));
		context.runOnClient(mc -> mc.gui.hud.getChat().clearMessages(false));
		context.waitTicks(2);
		context.takeScreenshot("phase6c4-frozen-cavern-" + body.name().toLowerCase(Locale.ROOT));
		command(server, "effect clear @p");
	}

	/** The test world's first frozen world. */
	static BodySpec firstFrozen(Universe universe) {
		BodySpec body = universe.bodies().stream().filter(b -> b.kind() == BodySpec.Kind.PLANET && universe.type(b) == PlanetType.FROZEN).findFirst()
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
	static void checkFrozenDepths(ClientGameTestContext context, TestServerContext server, TestServerConnection connection, Universe universe) {
		BodySpec body = firstFrozen(universe);
		FrozenCaverns caverns = FrozenCaverns.of(body);
		CubeFace face = caverns.basinFace();
		FaceTransform plot = body.faceTransform(face);
		BuriedMonuments.Site site = BuriedMonuments.site(body, face, 0, 0);
		check(site != null, body.name() + " should have a monument in its buried sea's basin");
		int waterY = plot.originY() + caverns.topWaterCell();
		int mx = plot.originX() + site.x(), mz = plot.originZ() + site.z(), base = plot.originY() + site.baseCell();
		String name = body.name().toLowerCase(Locale.ROOT);

		server.runOnServer(OuterCraftClientGameTest::letPlayerHover);
		command(server, "gamemode creative @p");
		command(server, "effect give @p night_vision 120 0 true");
		// Over the sea, looking back across at the monument.
		teleport(server, mx + 44.5, waterY + 5, mz + 0.5, 90, 12);
		settle(context, connection);
		context.waitTicks(40);
		// Its warm depths have air like Cradle's (2026-12-21), however thin its surface's.
		PlanetType.Air deep = server.computeOnServer(s -> dev.outercraft.environment.LocalAir.airAround(s.getPlayerList().getPlayers().getFirst()));
		PlanetType.Air deepSeen = context.computeOnClient(mc -> dev.outercraft.environment.LocalAir.airAround(mc.player));
		PlanetType.Air surface = server.computeOnServer(s -> dev.outercraft.environment.LocalAir.airAt(mx + 0.5, plot.originY() + body.halfWidth() + 40, mz + 0.5));
		OuterCraft.LOGGER.info("{}'s air: {} in its warm depths ({} on the client), {} over its surface", body.name(), deep, deepSeen, surface);
		check(deep == PlanetType.Air.BREATHABLE && deepSeen == PlanetType.Air.BREATHABLE, body.name() + "'s warm depths should have air like Cradle's: " + deep + ", " + deepSeen);
		check(surface == PlanetType.Air.THIN, body.name() + "'s surface should have thin air: " + surface);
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
						FluidState fluid = level.getFluidState(new BlockPos(x, y, z));
						waterOver += fluid.is(FluidTags.WATER) && fluid.isSource() ? 1 : 0;
					}
				}
			}

			int elders = level.getEntitiesOfClass(ElderGuardian.class,
					new AABB(mx - 40, base - 10, mz - 40, mx + 40, waterY + 10, mz + 40)).size();
			return new Object[] {level.getBiome(new BlockPos(mx + 44, waterY - 4, mz)).getRegisteredName(), prismarine, gold, waterOver, elders};
		});
		OuterCraft.LOGGER.info("{}'s buried sea on its {} face (water to {}): biome {}; a monument at {} {} from {} up: {} prismarine, {} gold, {} still water over the sea's line, {} elder guardians",
				body.name(), face, waterY, monument[0], mx, mz, base, monument[1], monument[2], monument[3], monument[4]);
		check("minecraft:warm_ocean".equals(monument[0]), body.name() + "'s buried sea should be warm ocean: " + monument[0]);
		check((int) monument[1] > 2000 && (int) monument[2] >= 4, body.name() + "'s buried sea should hold an ocean monument: " + Arrays.toString(monument));
		check((int) monument[3] <= 4, "a buried monument should put no still water above its sea's line (a spring or two aside): " + monument[3]);
		check((int) monument[4] >= 1, "a buried monument should have its elder guardians: " + monument[4]);
		// Down here the far end of the sea fades into a dark haze, not daylight.
		float[] dark = context.computeOnClient(mc -> {
			float[] haze = Haze.distances(mc.level, mc.gameRenderer.mainCamera());
			return new float[] {Haze.depths(mc.level, mc.gameRenderer.mainCamera()), haze == null ? -1 : haze[1]};
		});
		OuterCraft.LOGGER.info("Over {}'s buried sea: depths {}, hazed out from {} blocks", body.name(), dark[0], dark[1]);
		check(dark[0] == 1 && dark[1] > 0 && dark[1] <= Haze.DEPTHS_END + 1, "deep in a frozen world the far end of its sea should fade into a dark haze: "
				+ Arrays.toString(dark));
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
					LevelChunk chunk = level.getChunk(cx, cz);
					// Treasure is a roll in each chunk: where it came up over a floor of sand, gravel or clay, in warm ocean (the
					// biome at the floor; deep down it can be the caverns') three or more blocks deep, a chest is due.
					int[] spot = CavernDecoration.treasureSpot(body, cx, cz);

					if (spot != null) {
						int floorY = waterY;

						while (floorY > base - 40 && (level.getBlockState(new BlockPos(spot[0], floorY, spot[1])).is(Blocks.WATER) || level.getBlockState(new BlockPos(spot[0], floorY, spot[1])).is(Blocks.CHEST))) {
							floorY--;
						}

						BlockState bed = level.getBlockState(new BlockPos(spot[0], floorY, spot[1]));

						if (floorY < waterY && waterY - floorY >= 3 && (bed.is(Blocks.SAND) || bed.is(Blocks.GRAVEL) || bed.is(Blocks.CLAY))
								&& level.getBiome(new BlockPos(spot[0], floorY + 1, spot[1])).is(Biomes.WARM_OCEAN)) {
							due++;
						}
					}

					for (BlockEntity entity : List.copyOf(chunk.getBlockEntities().values())) {
						if (entity instanceof ChestBlockEntity chest && entity.getBlockPos().getY() <= waterY
								&& BuiltInLootTables.BURIED_TREASURE.equals(chest.getLootTable())) {
							chests++;
							chest.unpackLootTable(player);

							for (int i = 0; i < chest.getContainerSize(); i++) {
								hearts += chest.getItem(i).is(Items.HEART_OF_THE_SEA) ? 1 : 0;
							}
						}
					}
				}
			}

			for (int x = mx - 96; x <= mx + 96; x++) {
				for (int z = mz - 96; z <= mz + 96; z++) {
					for (int y = base - 12; y < waterY; y++) {
						BlockState state = level.getBlockState(new BlockPos(x, y, z));
						coral += state.is(BlockTags.CORAL_BLOCKS) ? 1 : 0;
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
		check(floor[0] > 20 && floor[1] > 20 && floor[2] > 20, body.name() + "'s buried sea should have a reef: " + Arrays.toString(floor));
		// Whether any is near depends on the rolls: where one came up over deep sea there should be a chest; every chest has its Heart of the Sea.
		check((floor[6] == 0 || floor[4] > 0) && floor[5] == floor[4], body.name() + "'s buried sea should have sunken treasure where it rolled, each with a Heart of the Sea: " + Arrays.toString(floor));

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
	static void checkBlizzardAndCold(ClientGameTestContext context, TestServerContext server, TestServerConnection connection, Universe universe) {
		BodySpec body = firstFrozen(universe);
		FaceTransform plot = body.faceTransform(FrozenCaverns.of(body).basinFace());
		int x = plot.originX(), z = plot.originZ() - 60;
		String name = body.name().toLowerCase(Locale.ROOT);
		int y = server.computeOnServer(s -> {
			s.overworld().getChunk(x >> 4, z >> 4);
			return s.overworld().getHeight(Heightmap.Types.MOTION_BLOCKING, x, z);
		});

		command(server, "weather clear");
		command(server, "gamemode survival @p");
		server.runOnServer(s -> dress(s.getPlayerList().getPlayers().get(0), true));
		teleport(server, x + 0.5, y, z + 0.5, 0, 5);
		settle(context, connection);
		context.waitTicks(20);
		float[] calm = context.computeOnClient(mc -> Haze.distances(mc.level, mc.gameRenderer.mainCamera()));
		int calmParticles = context.computeOnClient(OuterCraftClientGameTest::particleCount);
		command(server, "weather thunder");
		context.waitTicks(160);
		float[] storm = context.computeOnClient(mc -> Haze.distances(mc.level, mc.gameRenderer.mainCamera()));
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
				Arrays.toString(calm), storm == null ? "-" : storm[0], storm == null ? "-" : storm[1], calmParticles, stormParticles, drift, frozenInLeather);
		check(calm == null, body.name() + " should have clear air in fair weather: " + Arrays.toString(calm));
		check(storm != null && storm[1] < 80, body.name() + " should have a blizzard in a thunderstorm: " + Arrays.toString(storm));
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

	/** Puts a full set of leather armor on a player, or takes off whatever they wear. */
	static void dress(ServerPlayer player, boolean leather) {
		player.setItemSlot(EquipmentSlot.HEAD, leather ? new ItemStack(Items.LEATHER_HELMET) : ItemStack.EMPTY);
		player.setItemSlot(EquipmentSlot.CHEST, leather ? new ItemStack(Items.LEATHER_CHESTPLATE) : ItemStack.EMPTY);
		player.setItemSlot(EquipmentSlot.LEGS, leather ? new ItemStack(Items.LEATHER_LEGGINGS) : ItemStack.EMPTY);
		player.setItemSlot(EquipmentSlot.FEET, leather ? new ItemStack(Items.LEATHER_BOOTS) : ItemStack.EMPTY);
	}

	/**
	 * A gas giant: a deck of powder snow in clumps with clear sky between; under it an open sky with
	 * islands as rare as caves, in their bands; a lava sea over a rocky core. Deep inside, the other
	 * faces' chunks are sent and drawn, though their ground is far away. Screenshots of the deck from
	 * above, of the sky under it, and of another face from deep inside.
	 */
	static void checkGasGiant(ClientGameTestContext context, TestServerContext server, TestServerConnection connection, BodySpec body, FaceTransform top, int pad) {
		GiantClouds clouds = GiantClouds.of(body);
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
						belts += state.is(BlockTags.TERRACOTTA) ? 1 : 0;
					}
				}
			}

			BlockPos middle = new BlockPos(top.originX(), 0, top.originZ());
			boolean lava = level.getFluidState(middle.atY(originY + clouds.seaTop() - 1)).is(FluidTags.LAVA);
			boolean core = !level.getBlockState(middle.atY(originY + clouds.rockTop() - 3)).isAir();
			return new Object[] {clouded / (double) columns, snow, islands / (double) (islands + sky), belts, lava, core};
		});
		double deck = (double) found[0], islandShare = (double) found[2];
		OuterCraft.LOGGER.info("{}: powder snow over {} of it ({} snow blocks in the deck); islands {} of the sky under it ({} of the belts' colors); lava sea {}, rocky core {}",
				body.name(), deck, found[1], islandShare, found[3], found[4], found[5]);
		check(deck > 0.4 && deck < 0.9 && (int) found[1] == 0, body.name() + "'s deck should be clumps of powder snow with clear sky between: " + Arrays.toString(found));
		check(islandShare > 0.03 && islandShare < 0.2 && (int) found[3] > 0, body.name() + "'s sky should hold rare islands, some in its belts' colors: " + Arrays.toString(found));
		check((boolean) found[4] && (boolean) found[5], body.name() + " should have a lava sea over a rocky core: " + Arrays.toString(found));

		// From over the deck, off to one side of the test's pad, looking across its clumps.
		server.runOnServer(OuterCraftClientGameTest::letPlayerHover);
		teleport(server, top.originX() - 30.5, originY + clouds.deckTop() + 10, top.originZ() - 30.5, -45, 25);
		settle(context, connection);
		context.runOnClient(mc -> mc.gui.hud.getChat().clearMessages(false));
		context.waitTicks(20);
		context.takeScreenshot("phase6c4-gas-giant-deck-" + body.name().toLowerCase(Locale.ROOT));

		// Over the deck, looking out level at its far reaches: billows past the loaded chunks, not a level plain.
		teleport(server, top.originX() - 30.5, originY + clouds.deckTop() + 30, top.originZ() - 30.5, -45, 3);
		// Long enough for a server running behind after the clock is moved on (it catches the solar system up).
		context.waitFor(mc -> FarGroundRenderer.groundPiecesDrawn() > 0, 1200);
		context.waitTicks(40);
		context.takeScreenshot("phase6k-gas-giant-far-deck-" + body.name().toLowerCase(Locale.ROOT));

		// Inside the deck, between its base and its top, looking level: no lines of the far model across the view.
		teleport(server, top.originX() - 30.5, originY + (clouds.deckBase() + clouds.deckTop()) / 2, top.originZ() - 30.5, -45, 0);
		context.waitTicks(40);
		context.takeScreenshot("phase6k-gas-giant-in-the-deck-" + body.name().toLowerCase(Locale.ROOT));

		// In the open sky under the deck, with night vision, looking down across the islands to the lava.
		command(server, "effect give @p night_vision 120 0 true");
		teleport(server, top.originX() + 0.5, originY + (clouds.seaTop() + clouds.deckBase()) / 2, top.originZ() + 0.5, 30, 35);
		settle(context, connection);
		context.runOnClient(mc -> mc.gui.hud.getChat().clearMessages(false));
		context.waitTicks(20);
		context.takeScreenshot("phase6c4-gas-giant-sky-" + body.name().toLowerCase(Locale.ROOT));

		// Deep inside, just over the lava in the middle of the face: every neighboring face's chunks near the
		// player are sent, though their own ground is a long way off (it used to be only near it).
		int deepY = originY + clouds.seaTop() + 10;
		teleport(server, top.originX() + 0.5, deepY, top.originZ() + 0.5, -90, 20);
		settle(context, connection);
		Vector3d player = top.plotToBody(new Vector3d(top.originX() + 0.5, deepY, top.originZ() + 0.5), new Vector3d());
		CubeFace[] sides = {CubeFace.POS_X, CubeFace.NEG_X, CubeFace.POS_Z, CubeFace.NEG_Z};
		boolean[] sent = new boolean[sides.length];
		long[] chunks = new long[sides.length];

		for (int i = 0; i < sides.length; i++) {
			// The nearest cells of that face, about 55 blocks off: halfway up, a little farther out along its axis than that.
			CubeFace side = sides[i];
			double half = player.y / 2;
			Vector3d near = new Vector3d(player.x, half, player.z);
			near.setComponent(side.axis(), side.sign() * (half + 2));
			Vector3d there = body.faceTransform(side).bodyToPlot(near, new Vector3d());
			chunks[i] = ChunkPos.pack(Math.floorDiv((int) Math.floor(there.x), 16), Math.floorDiv((int) Math.floor(there.z), 16));
		}

		for (int tick = 0; tick < 200 && !(sent[0] && sent[1] && sent[2] && sent[3]); tick += 10) {
			context.waitTicks(10);

			for (int i = 0; i < sides.length; i++) {
				long key = chunks[i];
				sent[i] = context.computeOnClient(mc -> mc.level.getChunkSource().getChunk(ChunkPos.getX(key), ChunkPos.getZ(key), false) != null);
			}
		}

		int view = server.computeOnServer(s -> s.getPlayerList().getViewDistance());
		OuterCraft.LOGGER.info("Deep in {}, {} blocks from its center (view {} chunks): the neighboring faces' chunks near the player sent {}", body.name(), clouds.seaTop() + 10, view,
				Arrays.toString(sent));
		check(sent[0] && sent[1] && sent[2] && sent[3], "deep inside a giant, the neighboring faces near the player should be sent: " + Arrays.toString(sent));
		context.runOnClient(mc -> mc.gui.hud.getChat().clearMessages(false));
		context.waitTicks(40);
		context.takeScreenshot("phase6c4-gas-giant-deep-" + body.name().toLowerCase(Locale.ROOT));
		command(server, "effect clear @p");
	}

	/**
	 * 6c.3 milestone 5: clouds as a shell round each planet with air. On Cradle the game's own flat
	 * layer is gone and the shell is drawn overhead, thicker in rain; airless Pebble has none; from
	 * space Cradle's shell is drawn over it. Screenshots of the clouds overhead, bending over an edge at
	 * the horizon, and seen from space.
	 */
	static void checkClouds(ClientGameTestContext context, TestServerContext server, TestServerConnection connection, Universe universe) {
		BodySpec cradle = universe.home();
		CloudShell shell = CloudShell.of(cradle);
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
		int dryQuads = context.computeOnClient(mc -> CloudShellRenderer.nearQuadsDrawn);
		int flatColor = context.computeOnClient(mc -> ARGB.alpha(CloudShellRenderer.frameColor));
		context.takeScreenshot("phase6c3-clouds-overhead");

		// Up close they are puffs, unless the game's clouds are set to Fast: then all are plain cells.
		int puffs = context.computeOnClient(mc -> CloudShellRenderer.puffQuadsDrawn);
		context.runOnClient(mc -> mc.options.cloudStatus().set(CloudStatus.FAST));
		context.waitTicks(20);
		int fast = context.computeOnClient(mc -> CloudShellRenderer.nearQuadsDrawn), fastPuffs = context.computeOnClient(mc -> CloudShellRenderer.puffQuadsDrawn);
		context.takeScreenshot("clouds-overhead-fast");
		context.runOnClient(mc -> mc.options.cloudStatus().set(CloudStatus.FANCY));
		context.waitTicks(20);
		OuterCraft.LOGGER.info("Clouds set to Fancy: {} quads overhead, {} of them puffs; to Fast: {}, {}", dryQuads, puffs, fast, fastPuffs);
		check(puffs > 1000 && fast > 1000 && fastPuffs == 0, "clouds overhead should be puffs, and plain when set to Fast: " + puffs + " and " + fastPuffs + " of " + fast);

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
		int wetQuads = context.computeOnClient(mc -> CloudShellRenderer.nearQuadsDrawn);
		command(server, "weather clear");

		// None over airless Pebble.
		command(server, "execute as @p run oc tp pebble top");
		settle(context, connection);
		context.waitTicks(10);
		int onPebble = context.computeOnClient(mc -> CloudShellRenderer.nearQuadsDrawn);

		// Over it, in its space, Cradle is one of the far-off planets, somewhere round about.
		BodySpec pebble = universe.body(1);
		FaceTransform overPebble = pebble.spaceTransform();
		launch(server, overPebble.originX() + 0.5, overPebble.originY() + pebble.ceilingRadius() + 100, overPebble.originZ() + 0.5, 0, 0, 0);
		server.runOnServer(OuterCraftClientGameTest::letPlayerHover);
		context.waitFor(mc -> isIn(mc.player.getX(), mc.player.getY(), mc.player.getZ(), pebble.spaceFrame()), 100);
		context.waitTicks(60);
		int farShells = 0;

		for (Direction way : Direction.values()) {
			context.runOnClient(mc -> aim(mc, Vec3.atLowerCornerOf(way.getUnitVec3i())));
			context.waitTicks(5);
			farShells = Math.max(farShells, context.computeOnClient(mc -> CloudShellRenderer.farShellsDrawn));
		}

		// From space, over Cradle's top face, high above its ceiling.
		FaceTransform space = cradle.spaceTransform();
		Vector3d up = cradle.frame(CubeFace.POS_Y).plotToSpace(new Vector3d(top.originX() + 0.5, top.originY() + cradle.halfWidth(), top.originZ() + 0.5),
				clientTime(context), new Vector3d()).normalize();
		Vector3d from = new Vector3d(up).mul(cradle.ceilingRadius() + 500);
		command(server, "execute as @p at @s run oc time until noon");
		launch(server, space.originX() + from.x, space.originY() + from.y, space.originZ() + from.z, 0, 0, 0);
		server.runOnServer(OuterCraftClientGameTest::letPlayerHover);
		context.waitFor(mc -> isIn(mc.player.getX(), mc.player.getY(), mc.player.getZ(), cradle.spaceFrame()), 100);
		context.waitTicks(60);
		context.runOnClient(mc -> {
			aim(mc, new Vec3(-up.x, -up.y, -up.z));
			mc.gui.hud.getChat().clearMessages(false);
		});
		context.waitTicks(10);
		int fromSpace = context.computeOnClient(mc -> CloudShellRenderer.nearQuadsDrawn);
		context.takeScreenshot("phase6c3-clouds-from-space");

		// With the game's clouds off in its settings, none of these either: overhead (as over Cradle here, in its space) or far off.
		context.runOnClient(mc -> mc.options.cloudStatus().set(CloudStatus.OFF));
		context.waitTicks(10);
		int whenOff = context.computeOnClient(mc -> CloudShellRenderer.nearQuadsDrawn + CloudShellRenderer.farShellsDrawn);
		context.runOnClient(mc -> mc.options.cloudStatus().set(CloudStatus.FANCY));
		context.waitTicks(10);
		int whenOnAgain = context.computeOnClient(mc -> CloudShellRenderer.nearQuadsDrawn);

		OuterCraft.LOGGER.info("Clouds: {} quads overhead on Cradle in clear weather, {} in rain; the game's own cloud color kept (alpha {}); {} over Pebble; {} quads from Cradle's space, {} planets' from Pebble's",
				dryQuads, wetQuads, flatColor, onPebble, fromSpace, farShells);
		check(dryQuads > 1000, "Cradle's cloud shell should be drawn overhead");
		check(flatColor > 100, "the clouds should be drawn in a color that shows (the game's cloud color, alpha " + flatColor + ")");
		check(wetQuads > dryQuads * 1.2, "rain should thicken the clouds: " + dryQuads + " -> " + wetQuads);
		check(onPebble == 0, "airless Pebble should have no clouds");
		check(fromSpace > 1000, "from space, Cradle's clouds should be drawn over it: " + fromSpace);
		check(farShells >= 1, "from Pebble's space, Cradle's clouds should be drawn over it, far off");
		check(whenOff == 0 && whenOnAgain > 0, "with the game's clouds off, OuterCraft's should be too: " + whenOff + " drawn, and " + whenOnAgain + " with them on again");

		command(server, "execute as @p run oc tp cradle top");
		settle(context, connection);
	}

	/**
	 * 6d milestone 3: the way to the End. In Pebble's core floats an End portal frame, twelve blocks facing
	 * in, a few with eyes in. An Eye of Ender thrown on Cradle heads the way Pebble's core really is. The
	 * other frame blocks filled with eyes from inside the chamber, the portal opens. Screenshots.
	 */
	static void checkWayToTheEnd(ClientGameTestContext context, TestServerContext server, TestServerConnection connection, Universe universe, BodySpec pebble) {
		FaceTransform top = pebble.faceTransform(CubeFace.POS_Y);
		int ring = EndPortalCore.height(pebble);
		Function<int[], BlockPos> at = c -> new BlockPos(top.originX() + c[0], top.originY() + ring, top.originZ() + c[1]);
		List<int[]> frameCells = new ArrayList<>();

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
		check(((BlockState) orrery[1]).is(Blocks.PURPUR_PILLAR) && ((BlockState) orrery[1]).getValue(RotatedPillarBlock.AXIS) == Direction.Axis.Y,
				"the east spoke should be purpur pillar standing up in the east face's map: " + orrery[1]);
		// From near the chamber's wall (a ball since 2026-12-21), looking at the middle.
		double corner = (core - 2) / Math.sqrt(3);
		teleport(server, top.originX() + corner, top.originY() + corner, top.originZ() + corner, 135, 35);
		settle(context, connection);
		server.runOnServer(s -> s.getPlayerList().getPlayers().get(0).setDeltaMovement(Vec3.ZERO));
		context.runOnClient(mc -> mc.gui.hud.getChat().clearMessages(false));
		context.waitTicks(2);
		context.takeScreenshot("phase6d-orrery");

		int[] frame = server.computeOnServer(s -> {
			int frames = 0, eyes = 0;

			for (int[] c : frameCells) {
				BlockState state = s.overworld().getBlockState(at.apply(c));

				if (state.is(Blocks.END_PORTAL_FRAME)) {
					frames++;
					eyes += state.getValue(EndPortalFrameBlock.HAS_EYE) ? 1 : 0;
				}
			}

			return new int[] {frames, eyes};
		});
		OuterCraft.LOGGER.info("The End portal frame in {}'s core: {} frame blocks, {} with eyes", pebble.name(), frame[0], frame[1]);
		check(frame[0] == 12 && frame[1] == EndPortalCore.EYES_IN, "Pebble's core should hold a frame of 12 with a few eyes in: "
				+ Arrays.toString(frame));
		teleport(server, top.originX() + 0.5, top.originY() + ring + 1.5, top.originZ() + 0.5, 0, 90);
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
			BlockPos aim = EndPortalCore.eyeTarget(level, player.getBlockX() + 0.5, player.getBlockY() + 1.0, player.getBlockZ() + 0.5);
			ItemStack stack = new ItemStack(Items.ENDER_EYE);
			player.setItemInHand(InteractionHand.MAIN_HAND, stack);
			player.gameMode.useItem(player, level, stack, InteractionHand.MAIN_HAND);
			player.setItemInHand(InteractionHand.MAIN_HAND, ItemStack.EMPTY);
			return new double[] {aim.getX() + 0.5 - player.getX(), aim.getY() - player.getY(), aim.getZ() + 0.5 - player.getZ(), player.getX(), player.getY(), player.getZ()};
		});
		context.waitTicks(15);
		double[] flown = server.computeOnServer(s -> {
			var eyes = s.overworld().getEntitiesOfClass(EyeOfEnder.class, new AABB(eye[3] - 20, eye[4] - 20, eye[5] - 20,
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
				if (!level.getBlockState(at.apply(c)).getValue(EndPortalFrameBlock.HAS_EYE)) {
					click(player, level, Items.ENDER_EYE, at.apply(c), Direction.UP);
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
	/**
	 * The structures laid out for editing (asked for on 2026-12-21, the Orrery among them since that day): over Pebble's top
	 * face, each with its structure block in save mode; the Orrery's heart there, the glass round its ball. Its heart changed
	 * and saved (to memory, not the world's files), the Orrery built from then on has the change, and nothing of the glass;
	 * forgotten again, it is as coded. The layout is cleared after.
	 */
	static void checkEditableStructures(TestServerContext server, Universe universe) {
		BodySpec pebble = universe.bodies().get(SystemGenerator.HOME_MOON);
		FaceTransform top = pebble.faceTransform(CubeFace.POS_Y);
		Object[] found = server.computeOnServer(s -> {
			ServerLevel level = s.overworld();
			BlockPos start = new BlockPos(top.originX(), top.originY() + pebble.halfWidth() + 60, top.originZ());
			List<net.minecraft.network.chat.Component> lines = EditableStructures.layOut(level, start);
			int x = start.getX();
			BlockPos orrery = null;
			List<BlockPos[]> boxes = new ArrayList<>();

			for (EditableStructures.Kind kind : EditableStructures.Kind.values()) {
				int[] box = kind.bounds();
				BlockPos corner = new BlockPos(x, start.getY(), start.getZ());
				boxes.add(new BlockPos[] {corner.below(), corner.offset(box[3] - box[0], box[4] - box[1], box[5] - box[2])});

				if (kind == EditableStructures.Kind.ORRERY) {
					orrery = corner.offset(-box[0], -box[1], -box[2]);
				}

				x += box[3] - box[0] + 1 + EditableStructures.GAP;
			}

			int c = EditableStructures.Kind.ORRERY.bounds()[3] + 1;
			BlockPos block = orrery.offset(-c, -c - 1, -c);
			String name = level.getBlockEntity(block) instanceof net.minecraft.world.level.block.entity.StructureBlockEntity structure ? structure.getStructureName()
					+ " " + structure.getStructureSize() : "none";
			BlockState heart = level.getBlockState(orrery);
			int glass = 0;

			for (BlockPos at : BlockPos.betweenClosed(orrery.offset(-c, -c, -c), orrery.offset(c - 1, c - 1, c - 1))) {
				glass += level.getBlockState(at).is(Blocks.GLASS) ? 1 : 0;
			}

			level.setBlock(orrery, Blocks.DIAMOND_BLOCK.defaultBlockState(), Block.UPDATE_CLIENTS);
			boolean saved = level.getBlockEntity(block) instanceof net.minecraft.world.level.block.entity.StructureBlockEntity structure && structure.saveStructure(false);
			BlockState edited = EditableStructures.orreryAt(pebble, 0, 0, 0), spoke = EditableStructures.orreryAt(pebble, c - 2, 0, 0);
			int glassRead = (int) EditableStructures.edited(EditableStructures.Kind.ORRERY).blocks.values().stream().filter(b -> b.is(Blocks.GLASS)).count();
			s.getStructureTemplateManager().remove(EditableStructures.Kind.ORRERY.id());
			BlockState forgotten = EditableStructures.orreryAt(pebble, 0, 0, 0);

			for (BlockPos[] box : boxes) {
				for (BlockPos at : BlockPos.betweenClosed(box[0], box[1])) {
					level.setBlock(at, Blocks.AIR.defaultBlockState(), Block.UPDATE_CLIENTS);
				}
			}

			return new Object[] {lines.size(), name, heart, glass, saved, edited, spoke, glassRead, forgotten};
		});
		OuterCraft.LOGGER.info("The structures laid out for editing: {} of them; the Orrery's structure block {}, its heart {}, {} glass round its ball; saved {} with a diamond"
				+ " heart: built {} at the heart, {} on a spoke, {} glass read; forgotten, {}", found);
		check((int) found[0] == EditableStructures.Kind.values().length && ((String) found[1]).startsWith("outercraft:orrery"),
				"every structure should be laid out, the Orrery's structure block named for it: " + Arrays.toString(found));
		check(((BlockState) found[2]).is(Blocks.CRYING_OBSIDIAN) && (int) found[3] > 0, "the Orrery laid out, glass round its ball: " + Arrays.toString(found));
		check((boolean) found[4] && ((BlockState) found[5]).is(Blocks.DIAMOND_BLOCK) && ((BlockState) found[6]).is(Blocks.PURPUR_PILLAR) && (int) found[7] == 0,
				"the saved Orrery should be built as edited, without its glass: " + Arrays.toString(found));
		check(((BlockState) found[8]).is(Blocks.CRYING_OBSIDIAN), "forgotten, the Orrery should be as coded: " + Arrays.toString(found));
	}

	static void checkHollowCore(ClientGameTestContext context, TestServerContext server, TestServerConnection connection, Universe universe) {
		BodySpec pebble = universe.bodies().get(SystemGenerator.HOME_MOON);
		int core = pebble.coreHalfWidth(), shaft = core + 14;
		FaceTransform top = pebble.faceTransform(CubeFace.POS_Y);

		// The chamber, and the rock round it, as generated.
		Object[] made = server.computeOnServer(s -> {
			ServerLevel level = s.overworld();
			BlockState middle = level.getBlockState(new BlockPos(top.originX(), top.originY() + core - 1, top.originZ()));
			BlockState wall = level.getBlockState(new BlockPos(top.originX(), top.originY() + core + 1, top.originZ()));
			return new Object[] {middle, wall, BodyGravity.factorAt(level, top.originX() + 0.5, top.originY() + 1, top.originZ() + 0.5),
					BodyGravity.factorAt(level, top.originX() + 0.5, top.originY() + 3 * core, top.originZ() + 0.5)};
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
		List<String> path = new ArrayList<>();
		boolean through = false, goingUp = false;

		for (int t = 0; t < 300 && !(through && goingUp); t++) {
			context.waitTicks(1);
			Object[] at = server.computeOnServer(s -> {
				ServerPlayer player = s.getPlayerList().getPlayers().get(0);
				var frame = universe.frameAt(player.getX(), player.getY(), player.getZ());
				return new Object[] {frame == null || !frame.isFace() ? null : frame.face(), frame == null ? 0.0 : player.getY() - frame.transform().originY(), player.getDeltaMovement().y};
			});

			if (path.isEmpty() || !path.getLast().startsWith(String.valueOf(at[0]))) {
				path.add(at[0] + String.format(Locale.ROOT, " at %.1f moving %.2f", (double) at[1], (double) at[2]));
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
		server.runOnServer(s -> s.getPlayerList().getPlayers().get(0).setDeltaMovement(Vec3.ZERO));
		context.runOnClient(mc -> mc.gui.hud.getChat().clearMessages(false));
		context.waitTicks(2);
		context.takeScreenshot("phase6d-hollow-core-inside");
		checkWayToTheEnd(context, server, connection, universe, pebble);
		command(server, "effect clear @p minecraft:night_vision");
	}

	/**
	 * Phase 6a: planets have biomes laid out over the whole body, caves, ores and other stone, and the
	 * game's own trees, plants and animals; moons are bare rock. Checks the real generated blocks and
	 * biomes against the planet math, and takes pictures of several biomes, a cave, and each planet.
	 */
	static void checkLivingPlanets(ClientGameTestContext context, TestServerContext server, TestServerConnection connection) {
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
			Map<String, Integer> counts = new TreeMap<>();
			int x0 = top.originX() - 40, z0 = top.originZ() - 40;

			for (int x = x0; x < x0 + 80; x++) {
				for (int z = z0; z < z0 + 80; z++) {
					for (int y = top.originY(); y < PlotLayout.SURFACE_Y + 40; y++) {
						BlockState state = level.getBlockState(new BlockPos(x, y, z));
						String kind = state.is(BlockTags.LOGS) ? "logs"
								: state.is(BlockTags.LEAVES) ? "leaves"
								: state.is(Blocks.CAVE_AIR) ? "cave air"
								: state.is(Blocks.DEEPSLATE) ? "deepslate"
								: state.getBlock().getDescriptionId().endsWith("_ore") ? "ore"
								: state.is(Blocks.GRANITE) || state.is(Blocks.DIORITE) || state.is(Blocks.ANDESITE) || state.is(Blocks.TUFF) ? "other stone"
								: state.is(Blocks.SHORT_GRASS) || state.is(BlockTags.FLOWERS) ? "plants"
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
			PlanetBiomeSource source = (PlanetBiomeSource) level.getChunkSource().getGenerator().getBiomeSource();
			int checked = 0, wrong = 0;
			StringBuilder seen = new StringBuilder();

			for (int dx = -32; dx <= 32; dx += 16) {
				for (int dz = -32; dz <= 32; dz += 16) {
					for (int y : new int[] {PlotLayout.SURFACE_Y, PlotLayout.SURFACE_Y - 40, PlotLayout.SURFACE_Y - 80}) {
						int qx = (top.originX() + dx) >> 2, qy = y >> 2, qz = (top.originZ() + dz) >> 2;
						String stored = level.getNoiseBiome(qx, qy, qz).getRegisteredName();
						PlanetBiome expected = source.planetBiomeAt((qx << 2) + 2, (qy << 2) + 2, (qz << 2) + 2);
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
			BlockPos ground = level.getHeightmapPos(Heightmap.Types.MOTION_BLOCKING, new BlockPos(moonTop.originX() + 5, 0, moonTop.originZ() + 5));
			return level.getBiome(ground).getRegisteredName() + " " + level.getBlockState(ground.below());
		});
		OuterCraft.LOGGER.info("Pebble's ground: {}", moon);
		check(moon.startsWith("outercraft:barren"), "Pebble should be barren: " + moon);
		context.runOnClient(mc -> mc.player.setXRot(20));
		context.waitTicks(5);
		context.takeScreenshot("phase6-pebble-bare-rock");

		// A few biomes of the home planet, and a cave.
		for (PlanetBiome wanted : new PlanetBiome[] {
				PlanetBiome.FOREST, PlanetBiome.TAIGA, PlanetBiome.DESERT,
				PlanetBiome.SWAMP, PlanetBiome.SNOWY_PLAINS, PlanetBiome.SAVANNA}) {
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
				command(server, "execute as @p run oc tp " + body.name().toLowerCase(Locale.ROOT) + " top");
				command(server, "execute as @p at @s run oc time until noon");
				settle(context, connection);
				context.runOnClient(mc -> mc.player.setXRot(15));
				context.waitTicks(10);
				context.takeScreenshot("phase6-" + body.name().toLowerCase(Locale.ROOT) + "-" + Math.round(body.orbit().semiMajorAxis()) + "-from-the-star");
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
	static void visitBiome(ClientGameTestContext context, TestServerContext server, TestServerConnection connection, BodySpec body,
			PlanetBiome wanted) {
		PlanetClimate climate = PlanetClimate.of(Universe.layout(), body);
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
					command(server, "execute as @p run oc tp " + body.name().toLowerCase(Locale.ROOT) + " " + face.friendlyName());
					command(server, "execute as @p at @s run oc time until noon");
					settle(context, connection);
					teleport(server, t.originX() + x + 0.5, PlotLayout.SURFACE_Y + ground + 6, t.originZ() + z + 0.5, 30, 20);
					settle(context, connection);
					context.takeScreenshot("phase6-" + wanted.name().toLowerCase(Locale.ROOT) + "-on-" + body.name().toLowerCase(Locale.ROOT));
					return;
				}
			}
		}

		OuterCraft.LOGGER.info("No good patch of {} on {} to visit", wanted, body.name());
	}
}
