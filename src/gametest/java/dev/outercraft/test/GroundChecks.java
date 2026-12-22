package dev.outercraft.test;

import static dev.outercraft.test.OuterCraftClientGameTest.check;
import static dev.outercraft.test.OuterCraftClientGameTest.command;
import static dev.outercraft.test.OuterCraftClientGameTest.settle;
import static dev.outercraft.test.OuterCraftClientGameTest.teleport;
import static dev.outercraft.test.OuterCraftClientGameTest.waitToLand;

import java.util.ArrayList;
import java.util.List;

import net.fabricmc.fabric.api.client.gametest.v1.context.ClientGameTestContext;
import net.fabricmc.fabric.api.client.gametest.v1.context.TestServerConnection;
import net.fabricmc.fabric.api.client.gametest.v1.context.TestServerContext;
import net.fabricmc.fabric.api.client.gametest.v1.context.TestSingleplayerContext;
import org.jspecify.annotations.Nullable;
import org.joml.Vector3i;

import net.minecraft.client.gui.screens.worldselection.WorldCreationUiState;
import net.minecraft.server.level.ServerPlayer;

import dev.outercraft.OuterCraft;
import dev.outercraft.math.CubeFace;
import dev.outercraft.math.FaceTransform;
import dev.outercraft.universe.BodySpec;
import dev.outercraft.universe.SystemGenerator;
import dev.outercraft.universe.Universe;
import dev.outercraft.universe.UniverseDimension;
import dev.outercraft.universe.WorldScale;
import dev.outercraft.worldgen.PlanetBiome;
import dev.outercraft.worldgen.PlanetClimate;
import dev.outercraft.worldgen.PlanetTerrain;
import dev.outercraft.worldgen.PlanetUnderground;
import dev.outercraft.worldgen.UniverseChunkGenerator;

/**
 * Phase 8b: a world made by the rules of Phase 8, whose Cradle's ground is the game's own recipe in 3D. Server and
 * client both shape it so (the client told the rules with the universe); the spawn is on land; screenshots of its
 * spawn, an overhang, its highest peak, a river, a beach and a cave, an edge and a corner; standing at the edge and the
 * corner (on land where there is some); and how long its chunks take to make, against the chunks made before it.
 */
final class GroundChecks {
	private GroundChecks() {
	}

	/** A world of the universe type made by the rules new worlds are made by, Phase 8's and since (the test's other worlds keep the original rules). */
	static void useTraitsRules(WorldCreationUiState state) {
		OuterCraftClientGameTest.useUniverseWorldType(state);
		state.updateDimensions((registries, dimensions) -> UniverseDimension.sized(registries, dimensions, WorldScale.DEFAULT, WorldScale.ORBITS_DEFAULT,
				SystemGenerator.RULES_CURRENT));
	}

	/** A place on Cradle worth a look: a column of a face, where to stand, and what to look at (face-local cells). */
	private record Place(String name, CubeFace face, double[] eye, double[] target) {
	}

	static void run(ClientGameTestContext context) {
		long nanosBefore = UniverseChunkGenerator.TERRAIN_NANOS.sum(), chunksBefore = UniverseChunkGenerator.TERRAIN_CHUNKS.sum();

		try (TestSingleplayerContext world = context.worldBuilder().adjustSettings(GroundChecks::useTraitsRules).create()) {
			TestServerContext server = world.getServer();
			TestServerConnection connection = world.getConnection();
			command(server, "gamerule advance_time false");
			command(server, "execute as @p at @s run oc time until noon");
			connection.waitForChunksRender();
			long nanosStart = UniverseChunkGenerator.TERRAIN_NANOS.sum(), chunksStart = UniverseChunkGenerator.TERRAIN_CHUNKS.sum();

			Universe universe = server.computeOnServer(s -> UniverseDimension.universe(s.overworld()));
			BodySpec cradle = universe.home();
			check(universe.rules() == SystemGenerator.RULES_CURRENT, "the world should be made by the rules of now, is by " + universe.rules());
			boolean server3d = server.computeOnServer(s -> Universe.within(universe, () -> PlanetTerrain.of(cradle).density() != null));
			boolean client3d = context.computeOnClient(mc -> Universe.layout().rules() == SystemGenerator.RULES_CURRENT && PlanetTerrain.of(Universe.layout().home()).density() != null);
			check(server3d && client3d, "Cradle's ground should be in 3D on the server (" + server3d + ") and the client (" + client3d + ")");

			// The spawn: on land, above the sea.
			int spawnGround = server.computeOnServer(s -> Universe.within(universe, () -> PlanetTerrain.of(cradle).groundOffset(CubeFace.POS_Y, 0, 0)));
			check(spawnGround > PlanetTerrain.SEA_LEVEL_OFFSET, "Cradle's spawn should be on land, is at " + spawnGround);
			command(server, "execute as @p run oc tp cradle top");
			settle(context, connection);
			context.waitTicks(40);
			context.takeScreenshot("phase8b-spawn");
			command(server, "execute as @p at @s run tp @s ~ ~ ~ 180 10");
			settle(context, connection);
			context.takeScreenshot("phase8b-spawn-behind");

			List<Place> places = server.computeOnServer(s -> Universe.within(universe, () -> places(universe, cradle)));
			OuterCraft.LOGGER.info("Cradle in 3D: places to look at: {}", places.stream().map(Place::name).toList());
			check(places.stream().anyMatch(p -> p.name().equals("river")), "Cradle should have a river somewhere, as the game's own land does");
			check(places.stream().anyMatch(p -> p.name().equals("beach")), "Cradle should have a beach somewhere, as the game's own land does");

			for (Place place : places) {
				boolean dark = place.name().equals("cave");

				if (dark) {
					command(server, "effect give @p minecraft:night_vision 60 0 true");
				}

				look(context, server, connection, cradle, place);
				context.takeScreenshot("phase8b-" + place.name());

				if (dark) {
					command(server, "effect clear @p minecraft:night_vision");
				}
			}

			// Standing at an edge and a corner of the top face, on the ground as it falls there: on land, where there is some near.
			int[] edge = server.computeOnServer(s -> Universe.within(universe, () -> highest(PlanetTerrain.of(cradle), cradle.halfWidth(), false)));
			int[] corner = server.computeOnServer(s -> Universe.within(universe, () -> highest(PlanetTerrain.of(cradle), cradle.halfWidth(), true)));
			stand(context, server, connection, universe, cradle, edge[0], edge[1], "edge");
			stand(context, server, connection, universe, cradle, corner[0], corner[1], "corner");
			roundCore(context, server, connection, universe, cradle);

			long nanos = UniverseChunkGenerator.TERRAIN_NANOS.sum() - nanosStart, chunks = Math.max(1, UniverseChunkGenerator.TERRAIN_CHUNKS.sum() - chunksStart);
			long firstNanos = nanosStart - nanosBefore, firstChunks = Math.max(1, chunksStart - chunksBefore);
			long oldNanos = nanosBefore, oldChunks = Math.max(1, chunksBefore);
			OuterCraft.LOGGER.info("Cradle in 3D: {} chunks made at {} ms each (the first {} round the spawn at {} ms); before this world, {} chunks at {} ms each",
					chunks, String.format("%.2f", nanos / 1e6 / chunks), firstChunks, String.format("%.2f", firstNanos / 1e6 / firstChunks), chunksBefore,
					String.format("%.2f", oldNanos / 1e6 / oldChunks));
		}
	}

	/** Where to look on Cradle: an overhang, its highest peak on the top face, and a river and a beach (nearest the top face's middle). */
	private static List<Place> places(Universe universe, BodySpec cradle) {
		PlanetTerrain terrain = PlanetTerrain.of(cradle);
		PlanetClimate climate = PlanetClimate.of(universe, cradle);
		int r = cradle.halfWidth(), inside = r - 24;
		List<Place> places = new ArrayList<>();
		int bestGap = 0, bestX = 0, bestZ = 0, bestUnder = 0, peak = Integer.MIN_VALUE, peakX = 0, peakZ = 0;
		CubeFace bestFace = CubeFace.POS_Y;

		for (CubeFace face : CubeFace.values()) {
			for (int lx = -inside; lx < inside; lx += 2) {
				for (int lz = -inside; lz < inside; lz += 2) {
					int ground = terrain.groundOffset(face, lx, lz);
					int[] runs = terrain.column(face, lx, lz);

					if (face == CubeFace.POS_Y && ground > peak) {
						peak = ground;
						peakX = lx;
						peakZ = lz;
					}

					// Air under the top of the ground, over more ground, above the sea, with a side open to look in from: an overhang.
					for (int i = 2; i < runs.length; i += 2) {
						int under = runs[i], gap = runs[i - 1] - under - 1;

						if (under >= r + PlanetTerrain.SEA_LEVEL_OFFSET && gap > bestGap && runs[0] - runs[1] >= 1 && runs[0] == r + ground - 1
								&& openSide(terrain, face, lx, lz, under) != null) {
							bestGap = gap;
							bestFace = face;
							bestX = lx;
							bestZ = lz;
							bestUnder = under;
						}
					}
				}
			}
		}

		if (bestGap > 0) {
			// From its open side, at the height of the ground under it.
			int[] side = openSide(terrain, bestFace, bestX, bestZ, bestUnder);
			places.add(new Place("overhang", bestFace, new double[] {bestX + 0.5 + side[0], bestUnder + 2.6, bestZ + 0.5 + side[1]},
					new double[] {bestX + 0.5, bestUnder + 2, bestZ + 0.5}));
		}

		// From toward the face's middle, well off and a little up.
		double away = Math.hypot(peakX, peakZ), ux = away < 1 ? 1 : -peakX / away, uz = away < 1 ? 0 : -peakZ / away;
		double ex = peakX + 0.5 + 48 * ux, ez = peakZ + 0.5 + 48 * uz;
		places.add(new Place("peak", CubeFace.POS_Y, new double[] {ex, clear(terrain, CubeFace.POS_Y, ex, ez, r + peak + 4), ez}, new double[] {peakX + 0.5, r + peak - 8, peakZ + 0.5}));

		for (PlanetBiome wanted : new PlanetBiome[] {PlanetBiome.RIVER, PlanetBiome.BEACH}) {
			Place found = nearest(terrain, climate, r, wanted);

			if (found != null) {
				places.add(found);
			}
		}

		Place cave = cave(terrain, PlanetUnderground.of(cradle), r);

		if (cave != null) {
			places.add(cave);
		}

		return places;
	}

	/** How high (face-local) an eye over a column must be to be clear of its ground, and of the columns round it: at least {@code y}. */
	private static double clear(PlanetTerrain terrain, CubeFace face, double x, double z, double y) {
		int r = terrain.body().halfWidth();
		double most = y;

		for (int dx = -2; dx <= 2; dx++) {
			for (int dz = -2; dz <= 2; dz++) {
				int ground = terrain.groundOffset(face, (int) Math.floor(x) + dx, (int) Math.floor(z) + dz);

				if (ground != PlanetTerrain.NO_GROUND) {
					most = Math.max(most, r + Math.max(ground, PlanetTerrain.SEA_LEVEL_OFFSET) + 2.5);
				}
			}
		}

		return most;
	}

	/** Which way (a step of about 9 blocks) an overhang's gap over this ground is open to: a side whose ground is lower than the gap, and dry; null if none. */
	private static int @Nullable [] openSide(PlanetTerrain terrain, CubeFace face, int lx, int lz, int under) {
		int r = terrain.body().halfWidth();

		for (int k = 0; k < 8; k++) {
			int dx = (int) Math.round(9 * Math.cos(k * Math.PI / 4)), dz = (int) Math.round(9 * Math.sin(k * Math.PI / 4));
			boolean open = true;

			for (int step = 3; step <= 9 && open; step += 3) {
				int ground = terrain.groundOffset(face, lx + dx * step / 9, lz + dz * step / 9);
				open = ground != PlanetTerrain.NO_GROUND && ground >= PlanetTerrain.SEA_LEVEL_OFFSET && r + ground - 1 <= under + 1;
			}

			if (open) {
				return new int[] {dx, dz};
			}
		}

		return null;
	}

	/** An open cave on the top face, 12 to 40 blocks under the ground, nearest the face's middle, with room to look round in. */
	private static @Nullable Place cave(PlanetTerrain terrain, PlanetUnderground underground, int r) {
		CubeFace face = CubeFace.POS_Y;
		Vector3i cell = new Vector3i();

		for (int ring = 0; ring < r - 24; ring += 3) {
			for (int k = -ring; k <= ring; k += 3) {
				for (int[] spot : new int[][] {{k, -ring}, {k, ring}, {-ring, k}, {ring, k}}) {
					int ground = terrain.groundOffset(face, spot[0], spot[1]);

					if (ground == PlanetTerrain.NO_GROUND || ground < PlanetTerrain.SEA_LEVEL_OFFSET) {
						continue;
					}

					int top = r + ground - 1;

					for (int depth = 12; depth <= 40; depth += 2) {
						if (open(terrain, underground, face, spot[0], top - depth, spot[1], top, cell)) {
							double y = top - depth + 0.6;
							return new Place("cave", face, new double[] {spot[0] + 0.5, y + 1.62, spot[1] + 0.5}, new double[] {spot[0] + 8.5, y + 0.5, spot[1] + 0.5});
						}
					}
				}
			}
		}

		return null;
	}

	/** Whether a 3 by 3 by 3 room of cells (face-local, its floor's middle given) is all cave, over the ground of its column. */
	private static boolean open(PlanetTerrain terrain, PlanetUnderground underground, CubeFace face, int lx, int ly, int lz, int top, Vector3i cell) {
		for (int dx = -1; dx <= 1; dx++) {
			for (int dz = -1; dz <= 1; dz++) {
				for (int dy = 0; dy <= 2; dy++) {
					face.localToBody().applyCell(lx + dx, ly + dy, lz + dz, cell);

					if (!terrain.isGround(cell.x, cell.y, cell.z) || !underground.isCave(cell.x, cell.y, cell.z, top - (ly + dy), ly + dy, false)) {
						return false;
					}
				}
			}
		}

		return true;
	}

	/** The column of the top face at its edge (x = r - 1) or near its corner where the ground is highest: on land where there is some. */
	private static int[] highest(PlanetTerrain terrain, int r, boolean corner) {
		int bestX = r - 1, bestZ = corner ? r - 1 : 0, best = Integer.MIN_VALUE;

		for (int a = corner ? r - 16 : -r / 2; a < (corner ? r : r / 2); a++) {
			int lz = a, lx = corner ? r - 1 - (a - (r - 16)) % 4 : r - 1;
			int ground = terrain.groundOffset(CubeFace.POS_Y, lx, lz);

			if (ground != PlanetTerrain.NO_GROUND && ground > best) {
				best = ground;
				bestX = lx;
				bestZ = lz;
			}
		}

		return new int[] {bestX, bestZ};
	}

	/** The column of a biome nearest the top face's middle (on any face, rings out from the middle of each in turn), looked down on. */
	private static @Nullable Place nearest(PlanetTerrain terrain, PlanetClimate climate, int r, PlanetBiome wanted) {
		for (CubeFace face : new CubeFace[] {CubeFace.POS_Y, CubeFace.POS_X, CubeFace.NEG_X, CubeFace.POS_Z, CubeFace.NEG_Z, CubeFace.NEG_Y}) {
			for (int ring = 0; ring < r - 16; ring += 4) {
				for (int k = -ring; k <= ring; k += 4) {
					int[][] spots = {{k, -ring}, {k, ring}, {-ring, k}, {ring, k}};

					for (int[] spot : spots) {
						int ground = terrain.groundOffset(face, spot[0], spot[1]);

						if (ground != PlanetTerrain.NO_GROUND && climate.surfaceBiome(face, spot[0], spot[1], ground) == wanted) {
							int top = r + Math.max(ground, PlanetTerrain.SEA_LEVEL_OFFSET);
							return new Place(wanted.name().toLowerCase(), face, new double[] {spot[0] - 9.5, clear(terrain, face, spot[0] - 9.5, spot[1] + 0.5, top + 9), spot[1] + 0.5},
									new double[] {spot[0] + 0.5, top, spot[1] + 0.5});
						}
					}
				}
			}
		}

		return null;
	}

	/** Puts the player, hovering, at a place's eye, looking at its target. */
	/**
	 * Since 2026-12-21 the hollow core is a ball, and has no up or down, as asteroids have none: inside it the view is free and the
	 * player weightless; its cells are open inside the ball, and past it, in the cube's corners, mostly rock (caves may run in).
	 */
	private static void roundCore(ClientGameTestContext context, TestServerContext server, TestServerConnection connection, Universe universe, BodySpec cradle) {
		FaceTransform top = cradle.faceTransform(CubeFace.POS_Y);
		int c = cradle.coreHalfWidth();
		teleport(server, top.originX() + 0.5, top.originY() + 2, top.originZ() + 0.5, 0, 0);
		settle(context, connection);
		context.waitTicks(10);
		java.util.Map<String, Integer> strays = new java.util.TreeMap<>();
		int[] cells = server.computeOnServer(s -> {
			int open = 0, inside = 0, solid = 0, outside = 0;

			for (int ly = c / 2; ly < c; ly++) {
				for (int lx = -ly; lx < ly; lx++) {
					for (int lz = -ly; lz < ly; lz++) {
						double d = Math.sqrt((lx + 0.5) * (lx + 0.5) + (ly + 0.5) * (ly + 0.5) + (lz + 0.5) * (lz + 0.5));
						net.minecraft.world.level.block.state.BlockState state = s.overworld().getBlockState(new net.minecraft.core.BlockPos(top.originX() + lx, top.originY() + ly,
								top.originZ() + lz));
						boolean air = state.isAir();

						if (d < c - 1) {
							inside++;
							open += air ? 1 : 0;

							if (!air) {
								strays.merge(net.minecraft.core.registries.BuiltInRegistries.BLOCK.getKey(state.getBlock()).getPath(), 1, Integer::sum);
							}
						} else if (d > c + 1) {
							outside++;
							solid += air ? 0 : 1;
						}
					}
				}
			}

			return new int[] {open, inside, solid, outside};
		});
		boolean free = context.computeOnClient(mc -> dev.outercraft.client.view.PlayerOrientation.isFree());
		boolean weightless = server.computeOnServer(s -> dev.outercraft.physics.Weightless.of(s.getPlayerList().getPlayers().getFirst()));
		OuterCraft.LOGGER.info("Cradle's round core ({} across): {} of {} cells inside the ball open (else {}), {} of {} past it solid; the view free {}, weightless {}",
				2 * c, cells[0], cells[1], strays, cells[2], cells[3], free, weightless);
		context.takeScreenshot("phase8-inside-a-round-core");
		// (A few blocks may have drifted in from caves opening onto it, where nothing pulls.)
		check(cells[1] > 0 && cells[0] >= 0.995 * cells[1], "inside the ball the core should be open: " + cells[0] + " of " + cells[1] + ", else " + strays);
		check(cells[3] > 0 && cells[2] >= 0.7 * cells[3], "past the ball, in the cube's corners, mostly rock: " + cells[2] + " of " + cells[3]);
		check(free && weightless, "in the core the view should be free (" + free + ") and the player weightless (" + weightless + ")");

		// A tilted player's throw goes where they look (reported on 2026-12-21): told a tilt a quarter turn about x, a snowball
		// thrown flies along the tilted look, not the yaw and pitch's. (Told upright again after.)
		double[] thrown = server.computeOnServer(s -> {
			ServerPlayer player = s.getPlayerList().getPlayers().getFirst();
			org.joml.Quaternionf quarter = new org.joml.Quaternionf().rotationX((float) (Math.PI / 2));
			dev.outercraft.players.Tilts.set(player, quarter.x, quarter.y, quarter.z, quarter.w);
			player.setDeltaMovement(net.minecraft.world.phys.Vec3.ZERO);
			net.minecraft.world.phys.Vec3 plain = net.minecraft.world.phys.Vec3.directionFromRotation(player.getXRot(), player.getYRot());
			org.joml.Vector3f want = quarter.transform(new org.joml.Vector3f((float) plain.x, (float) plain.y, (float) plain.z));
			var ball = new net.minecraft.world.entity.projectile.throwableitemprojectile.Snowball(s.overworld(), player, new net.minecraft.world.item.ItemStack(net.minecraft.world.item.Items.SNOWBALL));
			ball.shootFromRotation(player, player.getXRot(), player.getYRot(), 0, 1.5f, 0);
			net.minecraft.world.phys.Vec3 flies = ball.getDeltaMovement().normalize(), look = player.getLookAngle();
			dev.outercraft.players.Tilts.set(player, 0, 0, 0, 1);
			return new double[] {flies.x * want.x + flies.y * want.y + flies.z * want.z, look.x * want.x + look.y * want.y + look.z * want.z};
		});
		OuterCraft.LOGGER.info("A tilted player's snowball flies {} along their tilted look; the server's look {}", thrown[0], thrown[1]);
		check(thrown[0] > 0.999 && thrown[1] > 0.999, "a tilted player's throw should go where they look: " + java.util.Arrays.toString(thrown));
	}

	private static void look(ClientGameTestContext context, TestServerContext server, TestServerConnection connection, BodySpec cradle, Place place) {
		FaceTransform plot = cradle.faceTransform(place.face());
		double dx = place.target()[0] - place.eye()[0], dy = place.target()[1] - place.eye()[1], dz = place.target()[2] - place.eye()[2];
		float yaw = (float) Math.toDegrees(Math.atan2(-dx, dz)), pitch = (float) -Math.toDegrees(Math.atan2(dy, Math.hypot(dx, dz)));
		server.runOnServer(OuterCraftClientGameTest::letPlayerHover);
		// The eye is 1.62 over the feet.
		teleport(server, plot.originX() + place.eye()[0], plot.originY() + place.eye()[1] - 1.62, plot.originZ() + place.eye()[2], yaw, pitch);
		settle(context, connection);
		context.waitTicks(30);
	}

	/** Drops the player onto the ground at a column of the top face (near an edge or corner): it lands on the ground, not in it, on the same face for server and client. */
	private static void stand(ClientGameTestContext context, TestServerContext server, TestServerConnection connection, Universe universe, BodySpec cradle, int lx, int lz, String name) {
		int r = cradle.halfWidth();
		FaceTransform top = cradle.faceTransform(CubeFace.POS_Y);
		int ground = server.computeOnServer(s -> Universe.within(universe, () -> PlanetTerrain.of(cradle).groundOffset(CubeFace.POS_Y, lx, lz)));
		int stand = Math.max(ground, PlanetTerrain.SEA_LEVEL_OFFSET);
		server.runOnServer(OuterCraftClientGameTest::letPlayerHover);
		teleport(server, top.originX() + lx + 0.5, top.originY() + r + stand + 3, top.originZ() + lz + 0.5, -90 + (lz == 0 ? 0 : 45), 15);
		settle(context, connection);
		waitToLand(context, server, 100);
		context.waitTicks(20);
		boolean grounded = context.computeOnClient(mc -> mc.player.onGround() || mc.player.isInWater());
		boolean inWall = context.computeOnClient(mc -> mc.player.isInWall());
		CubeFace clientFace = context.computeOnClient(mc -> Universe.layout().geometry().faceAt(mc.player.getBlockX()));
		CubeFace serverFace = server.computeOnServer(s -> {
			ServerPlayer player = s.getPlayerList().getPlayers().get(0);
			return universe.geometry().faceAt(player.getBlockX());
		});
		OuterCraft.LOGGER.info("Cradle in 3D: standing at the {} (top face {}, {}; ground {}): {} on the {} face (server: {}){}", name, lx, lz, ground,
				grounded ? "on the ground" : "not on the ground", clientFace, serverFace, inWall ? ", in a wall" : "");
		check(grounded, "the player should stand on the ground at Cradle's " + name);
		check(!inWall, "the player should not be in the ground at Cradle's " + name);
		check(clientFace == serverFace, "server and client should agree which face the player is on at Cradle's " + name + ": " + clientFace + " and " + serverFace);
		// The seam: from a little back on the top face, hovering, looking out over the edge (or the corner).
		double back = 14, ex = lx + 0.5 - back, ez = lz == 0 || Math.abs(lz) < r - 16 ? lz + 0.5 : lz + 0.5 - back;
		double ey = server.computeOnServer(s -> Universe.within(universe, () -> clear(PlanetTerrain.of(cradle), CubeFace.POS_Y, ex, ez, r + stand + 7)));
		double tx = lx + 6.5, tz = ez == lz + 0.5 ? lz + 0.5 : lz + 6.5, ty = r + stand - 6;
		double dx = tx - ex, dy = ty - ey, dz = tz - ez;
		server.runOnServer(OuterCraftClientGameTest::letPlayerHover);
		teleport(server, top.originX() + ex, top.originY() + ey - 1.62, top.originZ() + ez, (float) Math.toDegrees(Math.atan2(-dx, dz)),
				(float) -Math.toDegrees(Math.atan2(dy, Math.hypot(dx, dz))));
		settle(context, connection);
		context.waitTicks(30);
		context.takeScreenshot("phase8b-" + name);
	}
}
