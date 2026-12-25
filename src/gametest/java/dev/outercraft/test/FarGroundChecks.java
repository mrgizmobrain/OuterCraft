package dev.outercraft.test;

import java.awt.image.BufferedImage;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.Map;
import java.util.TreeMap;

import javax.imageio.ImageIO;

import org.joml.Vector3d;
import org.joml.Vector3fc;

import net.fabricmc.fabric.api.client.gametest.v1.context.ClientGameTestContext;
import net.fabricmc.fabric.api.client.gametest.v1.context.TestServerConnection;
import net.fabricmc.fabric.api.client.gametest.v1.context.TestServerContext;
import net.minecraft.client.Camera;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.tags.BlockTags;
import net.minecraft.world.item.DyeColor;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.HorizontalDirectionalBlock;
import net.minecraft.world.level.block.VegetationBlock;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.chunk.LevelChunk;
import net.minecraft.world.level.chunk.status.ChunkStatus;
import net.minecraft.world.level.levelgen.Heightmap;
import net.minecraft.world.level.material.FogType;
import net.minecraft.world.level.material.MapColor;
import net.minecraft.world.phys.Vec3;

import dev.outercraft.OuterCraft;
import dev.outercraft.client.render.DistantBodies;
import dev.outercraft.client.render.FarGroundRenderer;
import dev.outercraft.client.render.KnownGround;
import dev.outercraft.lod.BodyLod;
import dev.outercraft.lod.FarGround;
import dev.outercraft.lod.RealGround;
import dev.outercraft.math.CubeFace;
import dev.outercraft.math.FaceTransform;
import dev.outercraft.universe.BodySpec;
import dev.outercraft.universe.Frame;
import dev.outercraft.universe.Universe;
import dev.outercraft.universe.UniverseDimension;
import dev.outercraft.worldgen.PlanetBiome;
import dev.outercraft.worldgen.PlanetTerrain;

import static dev.outercraft.test.OuterCraftClientGameTest.*;

/** The far ground: its detail, far builds, and where it meets the loaded chunks. Sections of {@link OuterCraftClientGameTest}. */
final class FarGroundChecks {
	private FarGroundChecks() {
	}

	/**
	 * 6g: past the loaded chunks, the ground is drawn in patches finer the nearer they are, as Distant
	 * Horizons and Voxy draw theirs: single blocks just past the loaded chunks. Standing over Cradle's
	 * top face at noon, looking out over it, then from high over it. Screenshots.
	 */
	static void checkFarGroundDetail(ClientGameTestContext context, TestServerContext server, TestServerConnection connection) {
		command(server, "gamemode creative @p");
		server.runOnServer(OuterCraftClientGameTest::letPlayerHover);
		command(server, "execute as @p run oc tp cradle top");
		settle(context, connection);
		command(server, "execute as @p at @s run oc time until noon");
		command(server, "execute as @p at @s run tp @s ~ ~20 ~ 45 15");
		// Long enough for a server running behind after the clock is moved on (it catches the solar system up).
		context.waitFor(mc -> FarGroundRenderer.groundPiecesDrawn() > 0, 1200);
		context.waitTicks(60);
		int pieces = context.computeOnClient(mc -> FarGroundRenderer.groundPiecesDrawn());
		int finest = context.computeOnClient(mc -> FarGroundRenderer.finestGroundLevel());
		OuterCraft.LOGGER.info("Far ground over Cradle's top face: {} patches drawn, the finest of {}-block columns", pieces, 1 << finest);
		check(finest == 0, "the far ground just past the loaded chunks should be single blocks");

		// The server sums up the chunks it has (each column's ground as the world's own heightmap has it,
		// trees and plants aside), makes more round the player in the background, and sends them.
		int[] matching = server.computeOnServer(s -> {
			ServerLevel level = s.overworld();
			ServerPlayer player = s.getPlayerList().getPlayers().getFirst();
			LevelChunk chunk = level.getChunkAt(player.blockPosition());
			int[] summary = RealGround.summary(chunk.getPos().pack());
			Frame frame = UniverseDimension.universe(level).frameAt(player.getX(), player.getY(), player.getZ());
			int surface = frame.transform().originY() + frame.body().halfWidth(), same = 0, tinted = 0, sides = 0, grown = 0, told = 0;
			Map<String, Integer> others = new TreeMap<>();

			for (int column = 0; summary != null && column < 256; column++) {
				int at = column * RealGround.PER_COLUMN, top = summary[at] + surface - 1;
				BlockPos.MutableBlockPos highest = new BlockPos.MutableBlockPos(chunk.getPos().getMinBlockX() + (column & 15),
						chunk.getHeight(Heightmap.Types.MOTION_BLOCKING_NO_LEAVES, column & 15, column >> 4), chunk.getPos().getMinBlockZ() + (column >> 4));

				// (A tree's trunk, or a giant mushroom's cap, is not the ground, nor what is over the ground under it.)
				while (isTreeOrAir(level.getBlockState(highest))) {
					highest.move(Direction.DOWN);
				}

				// What hovers over the ground is told apart from it.
				boolean known = top == highest.getY() || (summary[at + 4] & RealGround.HOVERING) != 0 && summary[at + 3] + surface - 1 >= highest.getY();
				same += known ? 1 : 0;

				if (!known) {
					others.merge(level.getBlockState(highest).getBlock().getDescriptionId() + " over " + Block.stateById(summary[at + 1]).getBlock().getDescriptionId() + " by " + (highest.getY() - top), 1, Integer::sum);
				}

				String biome = level.getBiome(new BlockPos(chunk.getPos().getMinBlockX() + (column & 15), top, chunk.getPos().getMinBlockZ() + (column >> 4))).getRegisteredName();
				int tint = RealGround.biomeOf(summary[at + 7]);
				tinted += tint > 0 && PlanetBiome.values()[tint - 1].key().equals(biome) ? 1 : 0;
				// What shows in a slope's side: the block under the top (its floor's, for a sea).
				BlockState state = Block.stateById(summary[at + 1]), under = level.getBlockState(new BlockPos(chunk.getPos().getMinBlockX() + (column & 15), top - 1, chunk.getPos().getMinBlockZ() + (column >> 4)));
				// Grass, flowers and the like stand on it (since 2026-12-25), but not in water or where a tree's crown is over it.
				BlockState over = level.getBlockState(new BlockPos(chunk.getPos().getMinBlockX() + (column & 15), top + 1, chunk.getPos().getMinBlockZ() + (column >> 4)));

				if (over.getBlock() instanceof VegetationBlock && over.getFluidState().isEmpty()) {
					grown++;
					told += Block.stateById(RealGround.standing(summary[at + 9])).is(over.getBlock()) ? 1 : 0;
				}

				sides += !state.getFluidState().isEmpty() || summary[at + 6] == Block.getId(under.isAir() ? state : under) ? 1 : 0;
			}

			OuterCraft.LOGGER.info("Real far ground: where the ground in the player's chunk is not the world's: {}", others);
			OuterCraft.LOGGER.info("Real far ground: grass, flowers and the like in {} columns of the player's chunk, told in {}", grown, told);
			return new int[] {summary == null ? 0 : 1, same, tinted, sides, grown, told};
		});
		check(matching[0] == 1, "the chunk the player is in should be summed up");
		OuterCraft.LOGGER.info("Real far ground: the biome at the top of {} of 256 columns of the player's chunk as the world has it", matching[2]);
		check(matching[2] >= 200, "the summary's biomes should be the world's own: " + matching[2]);
		check(matching[1] >= 240, "the summary's ground should be the world's own in nearly all columns: " + matching[1]);
		check(matching[3] >= 250, "the summary should have what is under the ground's top: in " + matching[3] + " of 256 columns");
		check(matching[5] >= 0.9 * matching[4], "the summary should have what grows on the ground: in " + matching[5] + " of " + matching[4] + " columns");
		context.waitFor(mc -> KnownGround.heard() >= 200, 1200);
		context.waitTicks(600);
		int[] counts = server.computeOnServer(s -> new int[] {RealGround.summed, RealGround.made});
		int heard = context.computeOnClient(mc -> KnownGround.heard());
		OuterCraft.LOGGER.info("Real far ground: {} of 256 columns of the player's chunk as the heightmap has them; {} chunks summed up, {} made for it, {} heard of by the client",
				matching[1], counts[0], counts[1], heard);
		String odd = server.computeOnServer(s -> {
			ServerLevel level = s.overworld();
			ServerPlayer player = s.getPlayerList().getPlayers().getFirst();
			Frame frame = UniverseDimension.universe(level).frameAt(player.getX(), player.getY(), player.getZ());
			PlanetTerrain terrain = PlanetTerrain.of(frame.body());
			StringBuilder out = new StringBuilder();
			int count = 0, total = 0, empty = 0;
			Map<String, Integer> seaTops = new TreeMap<>();

			for (int dx = -32; dx <= 32; dx++) {
				for (int dz = -32; dz <= 32; dz++) {
					int cx = player.chunkPosition().x() + dx, cz = player.chunkPosition().z() + dz;
					int[] summary = RealGround.summary(ChunkPos.pack(cx, cz));

					for (int column = 0; summary != null && column < 256; column++) {
						int lx = cx * 16 + (column & 15) - frame.transform().originX(), lz = cz * 16 + (column >> 4) - frame.transform().originZ();
						int seed = terrain.groundOffset(frame.face(), lx, lz);
						int real = summary[column * RealGround.PER_COLUMN];
						total++;

						if (seed != PlanetTerrain.NO_GROUND && seed < PlanetTerrain.SEA_LEVEL_OFFSET && Math.abs(lx) < frame.body().halfWidth() && Math.abs(lz) < frame.body().halfWidth()) {
							seaTops.merge(summary[column * RealGround.PER_COLUMN + 1] == 0 ? "nothing" : Block.stateById(summary[column * RealGround.PER_COLUMN + 1]).getBlock().toString() + " at " + summary[column * RealGround.PER_COLUMN], 1, Integer::sum);
						}

						if (summary[column * RealGround.PER_COLUMN + 1] == 0 && Math.abs(lx) < frame.body().halfWidth() && Math.abs(lz) < frame.body().halfWidth() && empty++ < 6) {
							out.append(String.format("%n  nothing found at %d, %d (seed %d); top block at %d", lx, lz, seed, level.getChunk(cx, cz).getHeight(Heightmap.Types.WORLD_SURFACE, column & 15, column >> 4) - frame.transform().originY() - frame.body().halfWidth()));
						}

						if (seed != PlanetTerrain.NO_GROUND && Math.abs(Math.max(seed, PlanetTerrain.SEA_LEVEL_OFFSET) - real) > 6 && summary[column * RealGround.PER_COLUMN + 1] != 0) {
							if (count++ < 12) {
								out.append(String.format("%n  %d, %d: seed %d, real %d, %s", lx, lz, seed, real, Block.stateById(summary[column * RealGround.PER_COLUMN + 1])));
							}
						}
					}
				}
			}

			return count + " of " + total + " columns far from the seed's ground, " + empty + " with nothing found; over the sea: " + seaTops + out;
		});
		OuterCraft.LOGGER.info("Real far ground: {}", odd);
		check(!odd.contains("seagrass") && !odd.contains("kelp") && !odd.contains("lily_pad"), "plants in and on the water should be left out of the summaries: " + odd);
		String[] tally = odd.split(" ");
		// Trees' trunks and caves open at the top are all that should differ.
		check(Integer.parseInt(tally[0]) * 100 < Integer.parseInt(tally[2]), "the summaries' ground should be the seed's nearly everywhere: " + odd);
		check(counts[1] > 0, "chunks never made round the player should be made for the far ground");
		check(heard >= 200, "the client should hear what the chunks round it look like");
		// Over the face's edges too, and kept on disk.
		long otherFaces = context.computeOnClient(mc -> KnownGround.heardChunks().stream().filter(chunk -> {
			Frame at = Universe.layout().groundFrameAt(ChunkPos.getX(chunk) * 16 + 8, ChunkPos.getZ(chunk) * 16 + 8);
			return at != null && at.isFace() && at.face() != CubeFace.POS_Y;
		}).count());
		Path kept = context.computeOnClient(mc -> KnownGround.saveNow());
		long files = 0;

		try (var listing = Files.list(kept)) {
			files = listing.filter(file -> file.toString().endsWith(".bin")).count();
		} catch (IOException e) {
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
		context.waitFor(mc -> FarGroundRenderer.groundPiecesDrawn() > 0, 1200);
		context.waitTicks(40);
		context.takeScreenshot("phase6g-far-ground-from-high");

		// Off to ground not loaded yet: the far ground is drawn round the camera until the chunks there are, not left out as if they were.
		int fullyDrawn = context.computeOnClient(mc -> FarGroundRenderer.chunksDrawnAround());
		// Across the same face (faces lie side by side along x), as far as it goes: z mirrored about its middle.
		double[] jump = server.computeOnServer(s -> {
			ServerPlayer player = s.getPlayerList().getPlayers().get(0);
			Frame frame = UniverseDimension.universe(s.overworld()).frameAt(player.getX(), player.getY(), player.getZ());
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
								&& mc.level.getChunkSource().getChunk(cx + dx, cz + dz, ChunkStatus.FULL, false) == null;
					}
				}

				return new int[] {missing ? 1 : 0, FarGroundRenderer.chunksDrawnAround()};
			});

			if (now[0] == 1) {
				missingTicks++;
				knownTicks += now[1] < fullyDrawn ? 1 : 0;
			}

			if (tick == 2) {
				context.takeScreenshot("phase6h-far-ground-while-chunks-arrive");
			}
		}

		context.waitFor(mc -> FarGroundRenderer.chunksDrawnAround() >= fullyDrawn, 1200);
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
				mc.player.getX(), mc.player.getY(), mc.player.getZ(), mc.gameRenderer.mainCamera().getFluidInCamera(), FarGroundRenderer.groundPiecesDrawn()));
		OuterCraft.LOGGER.info("Under the sea toward the edge: {}", under);
		check(context.computeOnClient(mc -> mc.gameRenderer.mainCamera().getFluidInCamera() == FogType.WATER),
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

	/** Whether a block is a tree's or a giant mushroom's, or air. */
	private static boolean isTreeOrAir(BlockState state) {
		return state.isAir() || state.is(BlockTags.LEAVES) || state.is(BlockTags.LOGS) || state.is(Blocks.MUSHROOM_STEM) || state.is(Blocks.RED_MUSHROOM_BLOCK)
				|| state.is(Blocks.BROWN_MUSHROOM_BLOCK);
	}

	/**
	 * Where along the top face's +x edge (by z) to look at its sea: {@code wanted}, unless the edges section has
	 * flattened it; then the deepest sea 30 short of the edge outside that stretch.
	 */
	static int seaAlongTheEdge(TestServerContext server, int half, int wanted) {
		return inFlattenedStretch(wanted) ? deepestSeaAlongTheEdge(server, half) : wanted;
	}

	/**
	 * 6f milestone 1: what is built shows on the far model. On Cradle's west face, a big platform of red
	 * concrete 6 blocks over the ground, and a small house well away from it. Once measured, the
	 * platform shows on the far model (red, its ground 6 higher) and the house does not; the client
	 * hears of it and makes Cradle's mesh again; it is all still there as saved. Screenshot from high
	 * above it.
	 */
	static void checkFarBuilds(ClientGameTestContext context, TestServerContext server, TestServerConnection connection, Universe universe) {
		BodySpec cradle = universe.home();
		CubeFace west = CubeFace.NEG_X;
		FaceTransform face = cradle.faceTransform(west);
		int r = cradle.halfWidth(), tile = BodyLod.tileSize(r, BodyLod.DETAILED), n = 2 * r / tile;
		// The platform's corner and the house's, in blocks from the face's middle.
		int wide = 64, px = 30, pz = 30, hx = -90, hz = -90;
		int x0 = face.originX() + px, z0 = face.originZ() + pz;
		double midX = x0 + wide / 2 + 0.5, midZ = z0 + wide / 2 + 0.5;
		command(server, "gamemode creative @p");
		server.runOnServer(OuterCraftClientGameTest::letPlayerHover);
		teleport(server, midX, face.originY() + r + 60, midZ, 0, 90);
		settle(context, connection);
		int before = context.computeOnClient(mc -> DistantBodies.groundRemade);

		server.runOnServer(s -> {
			ServerLevel level = s.overworld();
			BlockState red = Blocks.CONCRETE.red().defaultBlockState(), air = Blocks.AIR.defaultBlockState();

			for (int x = x0; x < x0 + wide; x++) {
				for (int z = z0; z < z0 + wide; z++) {
					int ground = level.getHeight(Heightmap.Types.MOTION_BLOCKING_NO_LEAVES, x, z);

					for (int y = ground; y < ground + 40; y++) {
						level.setBlock(new BlockPos(x, y, z), y < ground + 6 ? red : air, 2);
					}
				}
			}

			int hx0 = face.originX() + hx, hz0 = face.originZ() + hz;

			for (int x = hx0; x < hx0 + 5; x++) {
				for (int z = hz0; z < hz0 + 5; z++) {
					int ground = level.getHeight(Heightmap.Types.MOTION_BLOCKING_NO_LEAVES, x, z);

					for (int y = ground; y < ground + 4; y++) {
						boolean wall = x == hx0 || x == hx0 + 4 || z == hz0 || z == hz0 + 4 || y == ground + 3;
						level.setBlock(new BlockPos(x, y, z), wall ? Blocks.OAK_PLANKS.defaultBlockState() : air, 2);
					}
				}
			}

			FarGround.flush(s);
		});

		// The far model's tiles under the platform's middle and the house's.
		int mi = (int) ((midX - face.originX() + r) / tile), mj = (int) ((midZ - face.originZ() + r) / tile);
		int middle = (west.ordinal() * n + mi) * n + mj;
		int hi = (hx + 2 + r) / tile, hj = (hz + 2 + r) / tile;
		int[] shown = server.computeOnServer(s -> FarGround.payload(cradle.index()).changes());
		int[] atMiddle = null;
		boolean houseShown = false;

		for (int k = 0; k < shown.length; k += 3) {
			int i = shown[k] % (n * n) / n, j = shown[k] % n;

			if (shown[k] == middle) {
				atMiddle = new int[] {shown[k + 1], shown[k + 2]};
			}

			houseShown |= shown[k] / (n * n) == west.ordinal() && Math.abs(i - hi) <= 2 && Math.abs(j - hj) <= 2;
		}

		int redColor = MapColor.COLOR_RED.col;
		OuterCraft.LOGGER.info("Far builds on {}: {} tiles shown; under the platform's middle {}; the house shown {}", cradle.name(), shown.length / 3,
				atMiddle == null ? "nothing" : String.format("color %08x, ground moved %d", atMiddle[0], atMiddle[1]), houseShown);
		check(atMiddle != null, "the platform's middle should show on the far model");
		check(atMiddle[0] >>> 24 == 255 && (atMiddle[0] & 0xFFFFFF) == redColor, "the platform's middle should be all red concrete: " + Integer.toHexString(atMiddle[0]));
		check(atMiddle[1] == 6, "the platform's ground should be 6 higher: " + atMiddle[1]);
		check(!houseShown, "a small house should be under the far model's detail");

		// The client hears of it and makes Cradle's mesh again.
		context.waitFor(mc -> Arrays.stream(DistantBodies.groundChanges(cradle.index())).anyMatch(v -> v == middle), 200);
		context.waitFor(mc -> DistantBodies.groundRemade > before, 200);

		// As saved with the world: what is shown is worked out again from it, the same.
		server.runOnServer(FarGround::load);
		int[] again = server.computeOnServer(s -> FarGround.payload(cradle.index()).changes());
		check(Arrays.equals(shown, again), "what changed should be worked out the same from what was saved");

		// From high above, at noon there: the far model's red square.
		command(server, "execute as @p at @s run oc time until noon");
		context.waitTicks(5);
		Vector3d up = cradle.frame(west).plotToSpace(new Vector3d(midX, face.originY() + r, midZ), clientTime(context), new Vector3d()).normalize();
		Vector3d from = new Vector3d(up).mul(cradle.ceilingRadius() + 250);
		FaceTransform space = cradle.spaceTransform();
		launch(server, space.originX() + from.x, space.originY() + from.y, space.originZ() + from.z, 0, 0, 0);
		server.runOnServer(OuterCraftClientGameTest::letPlayerHover);
		context.waitFor(mc -> isIn(mc.player.getX(), mc.player.getY(), mc.player.getZ(), cradle.spaceFrame()), 100);
		context.waitTicks(60);
		context.runOnClient(mc -> {
			aim(mc, new Vec3(-up.x, -up.y, -up.z));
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
	static void checkLodBorder(ClientGameTestContext context, TestServerContext server, TestServerConnection connection) {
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
			BlockState glazed = Blocks.GLAZED_TERRACOTTA.pick(DyeColor.MAGENTA).defaultBlockState().setValue(HorizontalDirectionalBlock.FACING, Direction.NORTH);
			BlockState grass = Blocks.GRASS_BLOCK.defaultBlockState(), dirt = Blocks.DIRT.defaultBlockState(), air = Blocks.AIR.defaultBlockState();

			for (int x = px - 8; x < px + length; x++) {
				for (int z = pz - 2; z < pz + 18; z++) {
					int ground = level.getHeight(Heightmap.Types.MOTION_BLOCKING_NO_LEAVES, x, z);

					for (int y = Math.min(ground, floor) - 1; y < floor + 30; y++) {
						BlockState state = y < floor ? dirt : y > floor ? air : z < pz + 8 ? glazed : grass;
						level.setBlock(new BlockPos(x, y, z), state, 2);
					}
				}
			}

			FarGround.flush(s);
		});

		int distance = context.computeOnClient(mc -> mc.options.renderDistance().get());
		double fovEffect = context.computeOnClient(mc -> mc.options.fovEffectScale().get());
		context.runOnClient(mc -> mc.options.fovEffectScale().set(0.0));
		// Real blocks (render distance 12), and the far ground (2).
		Path[] shots = new Path[2];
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
				Camera camera = mc.gameRenderer.mainCamera();
				Vec3 at = camera.position();
				Vector3fc f = camera.forwardVector(), u = camera.upVector(), l = camera.leftVector();
				return new double[] {at.x, at.y, at.z, f.x(), f.y(), f.z(), u.x(), u.y(), u.z(), l.x(), l.y(), l.z()};
			});
			shots[k] = closeUpScreenshot(context, "phase6l-lod-border-" + names[k]);
			String drawing = context.computeOnClient(mc -> "render distance " + mc.options.renderDistance().get() + ", drawn to " + mc.options.getEffectiveRenderDistance()
					+ ", far ground drawn " + FarGroundRenderer.groundPiecesDrawn()
					+ ", fog cull " + FarGroundRenderer.fogCull);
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
	 * At render distance 2 near a face's edge, where its columns' undersides are out of the game's reach but their tops are not: a shader
	 * pack is given none of the far ground where the real blocks stand, and all of it past them. (Until 2026-12-25 it had all of such
	 * a chunk: an outpost's stairs and fences were buried in the full blocks they are from afar.)
	 */
	static void checkLeftOutNearAnEdge(ClientGameTestContext context, TestServerContext server, TestServerConnection connection) {
		BodySpec cradle = Universe.layout().home();
		FaceTransform top = cradle.faceTransform(CubeFace.POS_Y);
		PlanetTerrain terrain = PlanetTerrain.of(cradle);
		int half = cradle.halfWidth(), lx = half - 37, lz = -100;

		// (On dry land, all round.)
		while (lz < 100 && Math.min(terrain.groundOffset(CubeFace.POS_Y, lx, lz), Math.min(terrain.groundOffset(CubeFace.POS_Y, lx - 12, lz), terrain.groundOffset(CubeFace.POS_Y, lx, lz + 12))) < 1) {
			lz += 5;
		}

		int x = top.originX() + lx, z = top.originZ() + lz, chunkX = x >> 4, chunkZ = z >> 4;
		int distance = context.computeOnClient(mc -> mc.options.renderDistance().get());
		command(server, "gamemode creative @p");
		server.runOnServer(OuterCraftClientGameTest::letPlayerHover);
		context.runOnClient(mc -> {
			mc.options.renderDistance().set(2);
			mc.options.broadcastOptions();
		});
		teleport(server, x + 0.5, top.originY() + half + terrain.groundOffset(CubeFace.POS_Y, lx, lz) + 14, z + 0.5, 90, 30);
		settle(context, connection);
		context.waitTicks(100);
		// Here, and far in from the edge, past the loaded chunks: how high the pack's far ground reaches, and the lowest of the real ground's tops.
		float[] heights = context.computeOnClient(mc -> {
			int lowest = Integer.MAX_VALUE;

			for (int k = 0; k < 256; k++) {
				lowest = Math.min(lowest, mc.level.getHeight(Heightmap.Types.WORLD_SURFACE, chunkX * 16 + k % 16, chunkZ * 16 + k / 16));
			}

			return new float[] {FarGroundRenderer.highestWithPack(CubeFace.POS_Y, chunkX, chunkZ), lowest, FarGroundRenderer.highestWithPack(CubeFace.POS_Y, chunkX - 6, chunkZ),
					(float) mc.player.getY()};
		});
		int past = top.originY() + half + terrain.groundOffset(CubeFace.POS_Y, lx - 96, lz);
		OuterCraft.LOGGER.info("Near an edge at render distance 2, from {} up: a shader pack's far ground reaches up to {} where the real ground is no lower than {}, and to {} past the loaded chunks, where it is at {}",
				heights[3], heights[0], heights[1], heights[2], past);
		context.runOnClient(mc -> {
			mc.options.renderDistance().set(distance);
			mc.options.broadcastOptions();
		});
		check(heights[0] > -Float.MAX_VALUE, "deep down, out of the game's reach, there should be far ground (or this checks nothing)");
		check(heights[0] < heights[1] - 8, "where the real ground is drawn a shader pack should not be given the far ground too: up to " + heights[0] + ", and the real at " + heights[1]);
		check(heights[2] > past - 8, "past the loaded chunks a shader pack should have the far ground: up to " + heights[2] + " of " + past);
	}

	/**
	 * How alike two screenshots are over a flat rectangle of blocks (x0 to x1, z0 to z1, its top at y), found on
	 * the screen from the camera ({@code view}: where it is, its forward, up and left) and its vertical field of
	 * view in degrees: the average difference of their pixels (0 to 255, over red, green and blue), and of
	 * their average colors.
	 */
	static double[] compareShots(Path a, Path b, double[] view, double fov, double x0, double x1, double z0, double z1, double y) {
		try {
			BufferedImage one = ImageIO.read(a.toFile()), two = ImageIO.read(b.toFile());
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
		} catch (IOException e) {
			throw new UncheckedIOException(e);
		}
	}
}
