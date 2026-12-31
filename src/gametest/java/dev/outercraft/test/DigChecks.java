package dev.outercraft.test;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

import org.joml.Matrix3d;
import org.joml.Quaterniond;
import org.joml.Vector3d;
import org.joml.Vector3i;
import org.jspecify.annotations.Nullable;

import net.fabricmc.fabric.api.client.gametest.v1.context.ClientGameTestContext;
import net.fabricmc.fabric.api.client.gametest.v1.context.TestServerConnection;
import net.fabricmc.fabric.api.client.gametest.v1.context.TestServerContext;
import net.minecraft.client.Minecraft;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.Pose;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.ClipContext;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.LadderBlock;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.phys.Vec3;

import dev.outercraft.OuterCraft;
import dev.outercraft.client.round.RoundDeep;
import dev.outercraft.client.round.RoundView;
import dev.outercraft.client.settings.ClientSettings;
import dev.outercraft.client.settings.ClientSettings.RoundWorlds;
import dev.outercraft.interact.RoundAim;
import dev.outercraft.math.CubeFace;
import dev.outercraft.round.EdgeHeights;
import dev.outercraft.round.RoundPicture;
import dev.outercraft.round.RoundPictures;
import dev.outercraft.universe.BodySpec;
import dev.outercraft.universe.Frame;
import dev.outercraft.universe.Universe;
import dev.outercraft.worldgen.PlanetTerrain;

import static dev.outercraft.test.OuterCraftClientGameTest.*;

/**
 * Digging and caving where the boundary between two faces runs through the rock (asked for on 2026-12-27: "Make sure edge
 * transitions while caving and digging are smooth and not annoying for the player").
 */
final class DigChecks {
	private DigChecks() {
	}

	static void run(ClientGameTestContext context, TestServerContext server, TestServerConnection connection, Universe universe) {
		BodySpec home = universe.home();
		flattenHomeEdge(server, home);
		command(server, "kill @e[type=!player]");

		for (boolean ball : new boolean[] {false, true}) {
			context.runOnClient(mc -> ClientSettings.ROUND_WORLDS.set(ball ? RoundWorlds.SURFACE : RoundWorlds.OFF));

			if (ball) {
				for (int i = 0; i < 4; i++) {
					hole(context, server, connection, home, 0.35 + 0.1 * i, 4 + i);
				}
			} else {
				cave(context, server, connection, home, 30, -100);
				fall(context, server, connection, home, 30, -50);
				ride(context, server, connection, home, 30, -10);
			}

			// Under the ground it is all the same, however the planet is drawn. (Where the ground is about where its seed has it: how a ball is drawn from
			// under it goes by that.)
			int z = hill(home);
			tunnel(context, server, connection, home, 30, ball ? z : -70, ball);
			room(context, server, connection, home, 30, ball ? z : -130);
			intoARoom(context, server, connection, home, 30, ball ? z : 60);
			shaft(context, server, connection, home, 6, 24, z, ball);
		}

		// And for who has it a ball under the ground as well.
		context.runOnClient(mc -> ClientSettings.ROUND_WORLDS.set(RoundWorlds.ALWAYS));
		onward(context, server, connection, home, 20, hill(home));
		down(context, server, connection, home, 12, 11, hill(home));

		context.runOnClient(mc -> ClientSettings.ROUND_WORLDS.set(RoundWorlds.OFF));
		command(server, "gamemode creative @p");
		command(server, "execute as @p run oc tp cradle top");
		settle(context, connection);
	}

	/** What happened to the player on the way. */
	static final class Trip {
		/** Going over to another face down in a ball's ground turns up at once, but the sky, which is laid by that, only so many degrees in a tick. */
		private static final double SKY_TURNS = 30;
		final Frame from;
		final List<String> turns = new ArrayList<>();
		int crossings, inWall, ticks, airborne;
		float lost;
		CubeFace last;
		Vector3d at = new Vector3d();
		Pose pose = Pose.STANDING;
		/** How the sky was turned, down in the ground of a ball (null: not there), and how many degrees it has turned within a tick at most. */
		private @Nullable Quaterniond sky;
		double skyTurned;

		Trip(Frame from) {
			this.from = from;
			this.last = from.face();
			at.set(0, Double.POSITIVE_INFINITY, 0);
		}

		void tick(ClientGameTestContext context, TestServerContext server) {
			context.waitTick();
			// (Healed at once, to go on and see all of it.)
			server.runOnServer(s -> {
				float now = player(s).getHealth();

				if (now < 20) {
					lost += 20 - now;
					player(s).setHealth(20);
				}
			});
			ticks++;
			context.runOnClient(mc -> note(mc));
		}

		private void note(Minecraft mc) {
			Frame frame = Universe.layout().frameAt(mc.player.getX(), mc.player.getY(), mc.player.getZ());
			frame.transform().plotToBody(new Vector3d(mc.player.getX(), mc.player.getY(), mc.player.getZ()), at);

			if (frame.face() != last) {
				crossings++;
				turns.add(String.format(Locale.ROOT, "tick %d to %s at %.1f %.1f %.1f %s", ticks, frame.friendlyName(), at.x, at.y, at.z, mc.player.getPose()));
				last = frame.face();
			}

			if (mc.player.getPose() != pose) {
				pose = mc.player.getPose();
				turns.add("tick " + ticks + " " + pose);
			}

			RoundView over = RoundDeep.is() ? RoundView.sky() : null;
			Quaterniond turned = over == null ? null : new Quaterniond().setFromNormalized(new Matrix3d(over.mapToBody()).mul(over.mapToBall().transpose()));

			if (sky != null && turned != null) {
				skyTurned = Math.max(skyTurned, Math.toDegrees(2 * Math.acos(Math.min(1, Math.abs(sky.dot(turned))))));
			}

			sky = turned;
			inWall += mc.player.isInWall() ? 1 : 0;
			airborne += mc.player.onGround() ? 0 : 1;
		}

		/** That it went smoothly: up turned so often, no crawling or crouching on the way, no harm done, and what was dug out was picked up but for so much still lying about. */
		void check(String what, int expected, int dug, int has, int missing) {
			OuterCraft.LOGGER.info("Digging, {}: {}; dug {}, has {}", what, this, dug, has);

			if (crossings != expected || turns.size() != crossings || inWall > 0 || lost > 0 || has < dug - missing || skyTurned > SKY_TURNS) {
				throw new AssertionError("digging, " + what + ", should go smoothly, up turning " + expected + " times: " + this + "; dug " + dug + ", has " + has);
			}
		}

		@Override
		public String toString() {
			return String.format(Locale.ROOT, "%d ticks, %d crossings, in a wall %d, off the ground %d, health lost %.1f, the sky turned by %.1f degrees in a tick, ends on %s at %.1f %.1f %.1f %s; %s", ticks, crossings, inWall, airborne, lost, skyTurned,
					last, at.x, at.y, at.z, pose, turns.size() > 16 ? turns.subList(0, 16) + " and " + (turns.size() - 16) + " more" : turns);
		}
	}

	static void set(ServerLevel level, BodySpec body, int x, int y, int z, BlockState state) {
		Vector3i plot = body.faceTransform(CubeFace.ownerOfCell(x, y, z)).bodyCellToPlot(x, y, z, new Vector3i());
		level.setBlock(new BlockPos(plot.x, plot.y, plot.z), state, 3);
	}

	private static void box(TestServerContext server, BodySpec body, int x0, int y0, int z0, int x1, int y1, int z1, BlockState state) {
		server.runOnServer(s -> {
			for (int x = x0; x <= x1; x++) {
				for (int y = y0; y <= y1; y++) {
					for (int z = z0; z <= z1; z++) {
						set(s.overworld(), body, x, y, z, state);
					}
				}
			}
		});
	}

	/** Digs out a cell as the player, who gets what drops. */
	private static boolean dig(ServerPlayer player, BodySpec body, int x, int y, int z) {
		Vector3i plot = body.faceTransform(CubeFace.ownerOfCell(x, y, z)).bodyCellToPlot(x, y, z, new Vector3i());
		BlockPos pos = new BlockPos(plot.x, plot.y, plot.z);
		return !player.level().getBlockState(pos).isAir() && player.gameMode.destroyBlock(pos);
	}

	private static void start(ClientGameTestContext context, TestServerContext server, TestServerConnection connection, Frame frame, double x, double y, double z, double pitch) {
		Vector3d at = frame.transform().bodyToPlot(new Vector3d(x, y, z), new Vector3d());
		Vector3d toward = frame.transform().directionToPlot(new Vector3d(1, 0, 0), new Vector3d());
		command(server, "clear @p");
		command(server, "gamemode survival @p");
		command(server, "effect clear @p");
		command(server, "effect give @p saturation 1 20 true");
		server.runOnServer(OuterCraftClientGameTest::stopFlying);
		teleport(server, at.x, at.y + 0.05, at.z, lookYaw(toward), (float) pitch);
		settle(context, connection);
		command(server, "give @p diamond_pickaxe");
		command(server, "effect give @p instant_health 1 10 true");
		context.waitTicks(5);
	}

	private static int stone(TestServerContext server) {
		return server.computeOnServer(s -> player(s).getInventory().countItem(Items.COBBLESTONE));
	}

	/** Digs a tunnel two high from under the top face straight out to the east face's ground, walking on in it. */
	static void tunnel(ClientGameTestContext context, TestServerContext server, TestServerConnection connection, BodySpec home, int depth, int z, boolean ball) {
		int r = home.halfWidth(), y = r - depth, x0 = r - depth - 8;
		Frame top = home.frame(CubeFace.POS_Y);
		box(server, home, x0 - 2, y - 3, z - 3, r - 1, y + 4, z + 3, Blocks.STONE.defaultBlockState());
		box(server, home, r, y - 6, z - 4, r + 8, y + 6, z + 4, Blocks.AIR.defaultBlockState());
		box(server, home, x0, y, z, x0 + 2, y + 1, z, Blocks.AIR.defaultBlockState());
		start(context, server, connection, top, x0 + 0.5, y, z + 0.5, 10);
		Trip trip = new Trip(top);
		int[] dug = {0};
		context.getInput().holdKey(options -> options.keyUp);

		for (int i = 0; i < 12 * depth && trip.crossings < 9 && (trip.crossings != 1 || trip.airborne > 0 && !grounded(context)); i++) {
			trip.tick(context, server);
			int ahead = (int) Math.floor(trip.at.x) + 2;

			// (As fast as they walk; not from farther off than one reaches.)
			if (ahead < r && Math.abs(trip.at.y - y) < 2.5) {
				server.runOnServer(s -> dug[0] += (dig(player(s), home, ahead, y, z) ? 1 : 0) + (dig(player(s), home, ahead, y + 1, z) ? 1 : 0));
			}
		}

		context.getInput().releaseKey(options -> options.keyUp);

		for (int i = 0; i < 10; i++) {
			trip.tick(context, server);
		}

		context.takeScreenshot("digging-tunnel-" + depth);
		trip.check("a tunnel out to the next face" + (ball ? " of a ball" : ""), 1, dug[0], stone(server), 3);
	}

	private static boolean grounded(ClientGameTestContext context) {
		return context.computeOnClient(mc -> mc.player.onGround());
	}

	/** On a ball under the ground too: digs a level tunnel, two high, pointing at each block in the way, which goes on under the next face as if there were no edge. */
	static void onward(ClientGameTestContext context, TestServerContext server, TestServerConnection connection, BodySpec home, int depth, int z) {
		int r = home.halfWidth(), y = r - depth, x0 = r - depth - 12;
		box(server, home, x0 - 2, y - 14, z - 4, r - 1, y + 4, z + 4, Blocks.STONE.defaultBlockState());
		box(server, home, x0, y, z, x0 + 2, y + 1, z, Blocks.AIR.defaultBlockState());
		start(context, server, connection, home.frame(CubeFace.POS_Y), x0 + 0.5, y, z + 0.5, 10);
		outOfABlock(context, server, home, x0, y, z);
		Trip trip = new Trip(home.frame(CubeFace.POS_Y));
		// All that is in the way: out to the plane between the faces, and from there on down under the next one's ground.
		List<Vector3i> way = new ArrayList<>();

		for (int x = x0; x <= y; x++) {
			way.add(new Vector3i(x, y + 1, z));
			way.add(new Vector3i(x, y, z));
		}

		for (int down = y + 1; down > y - 14; down--) {
			way.add(new Vector3i(y + 1, down, z));
			way.add(new Vector3i(y, down, z));
		}

		int dug = 0, beside = 0;
		context.getInput().holdKey(options -> options.keyUp);

		for (int i = 0; i < 400 && (trip.crossings == 0 || trip.at.y > y - 10); i++) {
			trip.tick(context, server);

			if (i % 3 == 2) {
				Vector3i next = server.computeOnServer(s -> way.stream().filter(cell -> !s.overworld().getBlockState(plot(home, cell)).isAir()).findFirst().orElseThrow());
				BlockPos wanted = plot(home, next);
				BlockHitResult seen = context.computeOnClient(mc -> pointAt(mc, home, next));

				if (seen != null && !seen.getBlockPos().equals(wanted)) {
					OuterCraft.LOGGER.info("Pointing at {} in the way from {} one sees {} instead", next, trip.at, seen.getBlockPos());
					beside++;
				} else if (seen != null) {
					dug += server.computeOnServer(s -> player(s).gameMode.destroyBlock(wanted)) ? 1 : 0;
				}
			}
		}

		context.getInput().releaseKey(options -> options.keyUp);
		context.takeScreenshot("digging-onward");
		trip.check("a tunnel on under the next face of a ball", 1, dug, stone(server), 8);

		if (trip.airborne > 3 || Math.abs(trip.at.x - y) > 0.01 || trip.at.y > y - 9 || beside > 3) {
			throw new AssertionError("a level tunnel should go on level under the next face, " + beside + " times pointing at a block beside: " + trip);
		}
	}

	private static BlockPos plot(BodySpec body, Vector3i cell) {
		Vector3i plot = body.faceTransform(CubeFace.ownerOfCell(cell.x, cell.y, cell.z)).bodyCellToPlot(cell.x, cell.y, cell.z, new Vector3i());
		return new BlockPos(plot.x, plot.y, plot.z);
	}

	/** What a player sees who points at the middle of a block as it is drawn; null if that is out of reach. */
	private static @Nullable BlockHitResult pointAt(Minecraft mc, BodySpec body, Vector3i cell) {
		LocalPlayer player = mc.player;
		Frame frame = Universe.layout().frameAt(player.getX(), player.getY(), player.getZ());
		Vector3d feet = frame.transform().plotToBody(new Vector3d(player.getX(), player.getY(), player.getZ()), new Vector3d());
		RoundPicture picture = RoundPictures.of(frame, feet, player.getEyeHeight(), 1);
		Vector3d drawn = picture.placeOfBlock(CubeFace.ownerOfCell(cell.x, cell.y, cell.z), cell.x + 0.5, cell.y + 0.5, cell.z + 0.5, new Vector3d());
		Vector3d way = drawn.sub(frame.transform().plotToBody(new Vector3d(player.getX(), player.getEyeY(), player.getZ()), new Vector3d()));

		if (way.length() > player.blockInteractionRange()) {
			return null;
		}

		frame.transform().directionToPlot(way, way);
		RoundAim aim = RoundAim.of(player, player.position(), player.getEyePosition(), new Vec3(way.x, way.y, way.z));
		return aim.block(player.blockInteractionRange(), ClipContext.Block.OUTLINE, ClipContext.Fluid.NONE);
	}

	/** A block set where the player's feet are pushes them out to the side that is free. */
	private static void outOfABlock(ClientGameTestContext context, TestServerContext server, BodySpec home, int x, int y, int z) {
		box(server, home, x, y, z, x, y, z, Blocks.STONE.defaultBlockState());
		context.waitTicks(30);
		double at = context.computeOnClient(mc -> home.frame(CubeFace.POS_Y).transform().plotToBody(new Vector3d(mc.player.getX(), mc.player.getY(), mc.player.getZ()), new Vector3d()).x);
		box(server, home, x, y, z, x, y, z, Blocks.AIR.defaultBlockState());
		OuterCraft.LOGGER.info("Digging: a block set where one stands by an edge pushes one out of it, by {}", at - x - 0.5);

		if (at < x + 1.2) {
			throw new AssertionError("one should come out of a block by an edge: " + (at - x));
		}
	}

	/** Likewise: digs down from the top face some blocks from its edge, by what is seen straight down, falling into each hole: as far as to the plane between the faces. */
	static void down(ClientGameTestContext context, TestServerContext server, TestServerConnection connection, BodySpec home, int fromEdge, int deep, int z) {
		int r = home.halfWidth() + PlanetTerrain.of(home).groundOffset(CubeFace.POS_Y, home.halfWidth() - fromEdge, z), x = r - fromEdge;
		box(server, home, x - 3, r - deep - 4, z - 3, r - 1, r - 1, z + 3, Blocks.STONE.defaultBlockState());
		box(server, home, x - 3, r, z - 3, r - 1, r + 4, z + 3, Blocks.AIR.defaultBlockState());
		start(context, server, connection, home.frame(CubeFace.POS_Y), x + 0.5, r, z + 0.5, 90);
		Trip trip = new Trip(home.frame(CubeFace.POS_Y));
		int dug = 0;

		for (int i = 0; i < 12 * deep + 30 && trip.at.y > r - deep; i++) {
			trip.tick(context, server);
			dug += i % 6 == 0 && digSeen(context, server, 0) ? 1 : 0;

			if (i % 60 == 30) {
				context.takeScreenshot("digging-down-" + i);
			}
		}

		trip.check("down by an edge of a ball", 0, dug, stone(server), 6);

		if (trip.at.y > r - deep + 0.01 || Math.abs(trip.at.x - x - 0.5) > 0.3) {
			throw new AssertionError("one should dig straight down by an edge as deep as to the plane between the faces: " + trip);
		}
	}

	/** Digs out what the player points at, unless that is lower than so many blocks from the body's middle, as its face has it. */
	private static boolean digSeen(ClientGameTestContext context, TestServerContext server, int lowest) {
		BlockPos seen = context.computeOnClient(mc -> mc.hitResult instanceof BlockHitResult hit && hit.getType() == HitResult.Type.BLOCK ? hit.getBlockPos() : null);
		return seen != null && seen.getY() - Universe.layout().frameAt(seen.getX(), seen.getY(), seen.getZ()).transform().originY() >= lowest && server.computeOnServer(s -> player(s).gameMode.destroyBlock(seen));
	}

	/**
	 * A long low cave across the boundary: down a ledge, through a pool as deep as a block and up out of it, walked on the floor all the
	 * way. Then what the next face's lava does to who steps into it.
	 */
	static void cave(ClientGameTestContext context, TestServerContext server, TestServerConnection connection, BodySpec home, int depth, int z) {
		int r = home.halfWidth(), y = r - depth, edge = y;
		box(server, home, edge - 8, y - 8, z - 4, edge + 24, y + 6, z + 4, Blocks.STONE.defaultBlockState());
		box(server, home, edge - 5, y, z - 1, edge + 6, y + 2, z + 1, Blocks.AIR.defaultBlockState());
		box(server, home, edge + 4, y - 3, z - 1, edge + 20, y - 1, z + 1, Blocks.AIR.defaultBlockState());
		box(server, home, edge + 9, y - 4, z - 1, edge + 11, y - 4, z + 1, Blocks.WATER.defaultBlockState());
		start(context, server, connection, home.frame(CubeFace.POS_Y), edge - 3.5, y, z + 0.5, 10);
		Trip trip = new Trip(home.frame(CubeFace.POS_Y));
		int wet = 0;
		context.getInput().holdKey(options -> options.keyUp);

		for (int i = 0; i < 260 && trip.at.x < edge + 16; i++) {
			if (trip.at.x > edge + 10) {
				context.getInput().holdKey(options -> options.keyJump);
			}

			trip.tick(context, server);
			wet += context.computeOnClient(mc -> mc.player.isInWater()) ? 1 : 0;
		}

		context.getInput().releaseKey(options -> options.keyJump);
		context.getInput().releaseKey(options -> options.keyUp);
		trip.check("a cave across the boundary", 0, 0, 0, 0);
		OuterCraft.LOGGER.info("In the pool past the boundary for {} ticks", wet);

		if (wet == 0) {
			throw new AssertionError("a pool past the boundary should be water to swim in");
		}

		// (Down from the last jump.)
		context.waitTicks(20);
		trip.tick(context, server);
		Vector3d at = new Vector3d(trip.at.x, trip.at.y + 1e-3, trip.at.z);
		box(server, home, (int) Math.floor(at.x), (int) Math.floor(at.y), z, (int) Math.floor(at.x), (int) Math.floor(at.y), z, Blocks.LAVA.defaultBlockState());
		float before = trip.lost;

		for (int i = 0; i < 15; i++) {
			trip.tick(context, server);
		}

		boolean burns = server.computeOnServer(s -> player(s).isOnFire());
		command(server, "effect give @p fire_resistance 5 1 true");
		OuterCraft.LOGGER.info("The next face's lava took {} health, and {}", trip.lost - before, burns ? "burns" : "does not burn");

		if (trip.lost == before || !burns) {
			throw new AssertionError("the next face's lava should burn who steps into it");
		}

		box(server, home, edge - 5, y - 4, z - 1, edge + 20, y + 2, z + 1, Blocks.STONE.defaultBlockState());
		server.runOnServer(s -> player(s).clearFire());
	}

	/** Where along the east edge of the top face the ground beside it is just over the sea. */
	private static int hill(BodySpec home) {
		for (int z = -120; z <= 120; z++) {
			int ground = PlanetTerrain.of(home).groundOffset(CubeFace.POS_Y, home.halfWidth() - 6, z);

			if (ground >= 0 && ground <= 6) {
				return z;
			}
		}

		throw new AssertionError("no such ground along the edge");
	}

	/** A long hall across the boundary, ridden along and back. */
	static void ride(ClientGameTestContext context, TestServerContext server, TestServerConnection connection, BodySpec home, int depth, int z) {
		int y = home.halfWidth() - depth;
		box(server, home, y - 10, y - 2, z - 4, y + 16, y + 7, z + 4, Blocks.STONE.defaultBlockState());
		box(server, home, y - 8, y, z - 2, y + 14, y + 4, z + 2, Blocks.AIR.defaultBlockState());
		start(context, server, connection, home.frame(CubeFace.POS_Y), y - 5.5, y, z + 0.5, 10);
		command(server, "execute as @p at @s run summon horse ~ ~ ~ {Tags:[\"dug\"],Tame:1b,equipment:{saddle:{id:\"minecraft:saddle\"}}}");
		context.waitTicks(3);
		command(server, "ride @p mount @e[tag=dug,limit=1]");
		context.waitTicks(5);
		// (Getting on turned them the way the horse stood.)
		float along = lookYaw(home.faceTransform(CubeFace.POS_Y).directionToPlot(new Vector3d(1, 0, 0), new Vector3d()));
		context.runOnClient(mc -> mc.player.setYRot(along));
		Trip trip = new Trip(home.frame(CubeFace.POS_Y));
		double farthest = 0;
		context.getInput().holdKey(options -> options.keyUp);

		for (int i = 0; i < 120; i++) {
			if (i == 60) {
				context.runOnClient(mc -> mc.player.setYRot(mc.player.getYRot() + 180));
			}

			trip.tick(context, server);
			farthest = Math.max(farthest, trip.at.x - y);
		}

		context.getInput().releaseKey(options -> options.keyUp);
		boolean rides = context.computeOnClient(mc -> mc.player.isPassenger());
		command(server, "ride @p dismount");
		command(server, "kill @e[tag=dug]");
		context.waitTicks(3);
		trip.check("riding " + farthest + " past the boundary and back", 0, 0, 0, 0);

		if (!rides || farthest < 8 || trip.at.x > y) {
			throw new AssertionError("a horse should carry its rider along a tunnel past the boundary and back: " + farthest + " past it, then at " + trip.at + ", riding " + rides);
		}
	}

	/** A room far past the boundary, wide and high enough to stand in either way up: it is the next face's at once, and doesn't turn over again however one walks about in it. */
	static void room(ClientGameTestContext context, TestServerContext server, TestServerConnection connection, BodySpec home, int depth, int z) {
		int y = home.halfWidth() - depth, x0 = y + 12;
		box(server, home, x0 - 2, y - 2, z - 6, x0 + 8, y + 7, z + 6, Blocks.STONE.defaultBlockState());
		box(server, home, x0, y, z - 3, x0 + 6, y + 4, z + 3, Blocks.AIR.defaultBlockState());
		start(context, server, connection, home.frame(CubeFace.POS_Y), x0 + 0.5, y, z + 0.5, 10);
		Trip trip = new Trip(home.frame(CubeFace.POS_Y));
		context.getInput().holdKey(options -> options.keyUp);

		for (int i = 0; i < 80; i++) {
			if (i % 20 == 19) {
				context.runOnClient(mc -> mc.player.setYRot(mc.player.getYRot() + 90));
			}

			if (i == 40) {
				context.getInput().holdKey(options -> options.keyJump);
			}

			trip.tick(context, server);
		}

		context.getInput().releaseKey(options -> options.keyJump);
		context.getInput().releaseKey(options -> options.keyUp);
		trip.check("a room past the boundary", 1, 0, 0, 0);
	}

	/**
	 * Out of a tunnel into a room past the boundary: there the wall one came by is the floor. Then down that tunnel again, which is a shaft from there:
	 * caught at the boundary; and into the room again, which is left as it is now, or one would never get on in it.
	 */
	static void intoARoom(ClientGameTestContext context, TestServerContext server, TestServerConnection connection, BodySpec home, int depth, int z) {
		int y = home.halfWidth() - depth, x0 = y + 10;
		Frame top = home.frame(CubeFace.POS_Y), east = home.frame(CubeFace.POS_X);
		box(server, home, y - 10, y - 6, z - 6, x0 + 9, y + 8, z + 6, Blocks.STONE.defaultBlockState());
		box(server, home, y - 7, y, z, x0 - 1, y + 1, z, Blocks.AIR.defaultBlockState());
		box(server, home, x0, y - 3, z - 3, x0 + 6, y + 4, z + 3, Blocks.AIR.defaultBlockState());
		start(context, server, connection, top, y - 4.5, y, z + 0.5, 10);
		Trip trip = new Trip(top);
		walk(context, server, trip, 70, x0 + 0.8);
		trip.check("into a room past the boundary", 1, 0, 0, 0);

		if (Math.abs(trip.at.x - x0) > 0.01) {
			throw new AssertionError("the wall one came by should be the floor of a room past the boundary: " + trip);
		}

		// Up to the tunnel's mouth in that floor, and down it.
		Vector3d at = east.transform().bodyToPlot(new Vector3d(x0, y - 1.5, z + 0.5), new Vector3d()), toward = east.transform().directionToPlot(new Vector3d(0, 1, 0), new Vector3d());
		teleport(server, at.x, at.y + 0.05, at.z, lookYaw(toward), 10);
		context.waitTicks(5);
		Trip back = new Trip(east);
		context.getInput().holdKey(options -> options.keyUp);

		for (int i = 0; i < 60 && back.crossings == 0; i++) {
			back.tick(context, server);

			if (back.at.x < x0 - 0.5) {
				context.getInput().releaseKey(options -> options.keyUp);
			}
		}

		context.getInput().releaseKey(options -> options.keyUp);

		for (int i = 0; i < 20; i++) {
			back.tick(context, server);
		}

		back.check("back down the tunnel", 1, 0, 0, 0);
		at = top.transform().bodyToPlot(new Vector3d(y - 2.5, y, z + 0.5), new Vector3d());
		toward = top.transform().directionToPlot(new Vector3d(1, 0, 0), new Vector3d());
		teleport(server, at.x, at.y + 0.05, at.z, lookYaw(toward), 10);
		context.waitTicks(5);
		Trip again = new Trip(top);
		walk(context, server, again, 70, x0 + 4);
		again.check("into the room again", 0, 0, 0, 0);

		if (Math.abs(again.at.y - (y - 3)) > 0.01) {
			throw new AssertionError("a room come back to should be left as it is: " + again);
		}
	}

	/** Walks on for so many ticks, or until so far along x, and stands a while. */
	private static void walk(ClientGameTestContext context, TestServerContext server, Trip trip, int ticks, double to) {
		context.getInput().holdKey(options -> options.keyUp);

		for (int i = 0; i < ticks && trip.at.x < to && trip.crossings == 0; i++) {
			trip.tick(context, server);
		}

		context.getInput().releaseKey(options -> options.keyUp);

		for (int i = 0; i < 20; i++) {
			trip.tick(context, server);
		}
	}

	/** A wide shaft too deep to fall down unharmed: past the boundary the next face's gravity catches who does, on its wall. */
	static void fall(ClientGameTestContext context, TestServerContext server, TestServerConnection connection, BodySpec home, int deep, int z) {
		int r = home.halfWidth(), x = r - 8;
		box(server, home, x - 3, r - deep - 3, z - 3, r - 1, r - 1, z + 4, Blocks.STONE.defaultBlockState());
		box(server, home, x, r - deep, z, x + 1, r - 1, z + 1, Blocks.AIR.defaultBlockState());
		box(server, home, x - 3, r, z - 3, r - 1, r + 4, z + 4, Blocks.AIR.defaultBlockState());
		start(context, server, connection, home.frame(CubeFace.POS_Y), x - 0.5, r, z + 1, 10);
		Trip trip = new Trip(home.frame(CubeFace.POS_Y));
		context.getInput().holdKey(options -> options.keyUp);

		for (int i = 0; i < 80 && (trip.crossings == 0 || !grounded(context)); i++) {
			trip.tick(context, server);

			if (trip.at.x > x + 0.8) {
				context.getInput().releaseKey(options -> options.keyUp);
			}
		}

		context.getInput().releaseKey(options -> options.keyUp);

		for (int i = 0; i < 30; i++) {
			trip.tick(context, server);
		}

		OuterCraft.LOGGER.info("Digging, a fall past the boundary: {}", trip);

		if (trip.crossings != 1 || trip.lost > 0 || trip.pose != Pose.STANDING || !grounded(context)) {
			throw new AssertionError("the next face's gravity should catch who falls far past the boundary: " + trip);
		}
	}

	/** How high the ground is taken to be at the top face's east edge, for the ball. */
	private static double rim(BodySpec home, int z) {
		return RoundPictures.spot(home, CubeFace.POS_Y, new Vector3d(home.halfWidth() - 0.5, home.halfWidth(), z + 0.5)).width();
	}

	/** On a ball: digs down at the very edge, where the walls of a hole come together on the way down. One stands between them, still. */
	static void hole(ClientGameTestContext context, TestServerContext server, TestServerConnection connection, BodySpec home, double from, int every) {
		int z = -120;
		// (Measured in the background, once.)
		context.waitFor(mc -> RoundPictures.edges(home) != EdgeHeights.LEVEL, 400);

		// (Ground as high as the picture takes it to be there, and out of the sea, which would carry one about.)
		while (rim(home, z) < home.halfWidth() || Math.abs(rim(home, z) - Math.rint(rim(home, z))) > 0.1) {
			z++;
		}

		int r = (int) Math.rint(rim(home, z));
		box(server, home, r - 6, r - 6, z - 3, r + 20, r + 20, z + 3, Blocks.AIR.defaultBlockState());
		box(server, home, r - 6, r - 6, z - 3, r - 1, r - 1, z + 3, Blocks.STONE.defaultBlockState());
		start(context, server, connection, home.frame(CubeFace.POS_Y), r - from, r, z + 0.5, 90);
		Trip trip = new Trip(home.frame(CubeFace.POS_Y));
		int dug = 0;

		for (int i = 0; i < 40; i++) {
			trip.tick(context, server);
			dug += i % every == 0 && i < 26 && digSeen(context, server, 0) ? 1 : 0;
		}

		Vector3d stood = new Vector3d(trip.at);

		for (int i = 0; i < 20; i++) {
			trip.tick(context, server);
		}

		context.takeScreenshot("digging-hole");
		trip.check("a hole at the edge of a ball, " + dug + " dug", trip.crossings, 0, 0, 0);

		if (dug == 0 || stood.y > r - 0.2 || stood.distance(trip.at) > 0.01 || !grounded(context)) {
			throw new AssertionError("in a hole at the edge one should stand still, not at " + stood + " and then " + trip.at);
		}
	}

	/**
	 * Digs straight down from the top face, some blocks from its edge, falling into each hole: past the boundary, where there is nowhere to go
	 * on foot, it is a tunnel to crawl along. Then down ladders hung in it, which stay ladders, and up them out into the open.
	 */
	static void shaft(ClientGameTestContext context, TestServerContext server, TestServerConnection connection, BodySpec home, int fromEdge, int deep, int z, boolean ball) {
		int r = home.halfWidth() + PlanetTerrain.of(home).groundOffset(CubeFace.POS_Y, home.halfWidth() - fromEdge, z), x = r - fromEdge;
		Frame top = home.frame(CubeFace.POS_Y);
		box(server, home, x - 3, r - deep - 4, z - 3, r - 1, r - 1, z + 3, Blocks.STONE.defaultBlockState());
		box(server, home, x - 3, r, z - 3, r - 1, r + 4, z + 3, Blocks.AIR.defaultBlockState());
		start(context, server, connection, top, x + 0.5, r, z + 0.5, 90);
		Trip trip = new Trip(top);
		int[] dug = {0};

		for (int i = 0; i < 12 * deep + 30 && trip.at.y > r - deep && trip.crossings == 0; i++) {
			trip.tick(context, server);

			if (i % 6 == 0) {
				int from = (int) Math.floor(trip.at.y + 1e-3);
				server.runOnServer(s -> {
					for (int y = from; y > from - 3; y--) {
						if (dig(player(s), home, x, y, z)) {
							dug[0]++;
							break;
						}
					}
				});
			}
		}

		for (int i = 0; i < 20; i++) {
			trip.tick(context, server);
		}

		context.takeScreenshot("digging-shaft");
		OuterCraft.LOGGER.info("Digging, a shaft past the boundary{}: {}", ball ? " of a ball" : "", trip);

		// (Where a block's item goes is by chance: some come to lie out of reach.)
		if (trip.crossings != 1 || trip.turns.size() != 2 || trip.pose != Pose.SWIMMING || trip.inWall > 0 || trip.lost > 0 || stone(server) < dug[0] - 3 || trip.skyTurned > Trip.SKY_TURNS) {
			throw new AssertionError("a shaft should be one to crawl along past the boundary: " + trip + "; dug " + dug[0] + ", has " + stone(server));
		}

		if (ball && context.computeOnClient(mc -> !RoundDeep.is() || RoundView.now() != null)) {
			throw new AssertionError("down in a shaft all should be drawn as it is");
		}

		if (ball && context.computeOnClient(mc -> RoundView.sky() == null || RoundView.sky().picture().amount() < 1)) {
			throw new AssertionError("over a shaft the sky and the hour should stay the ball's");
		}

		// Down ladders hung in all of it, and up again.
		server.runOnServer(s -> {
			for (int y = r - deep; y < r; y++) {
				CubeFace owner = CubeFace.ownerOfCell(x, y, z);
				Vector3d away = home.faceTransform(owner).directionToPlot(new Vector3d(0, 0, 1), new Vector3d());
				set(s.overworld(), home, x, y, z, Blocks.LADDER.defaultBlockState().setValue(LadderBlock.FACING, Direction.getApproximateNearest(away.x, away.y, away.z)));
			}
		});
		start(context, server, connection, top, x + 0.5, r - 2, z + 0.5, 10);
		Trip climb = new Trip(top);

		for (int i = 0; i < 12 * deep && climb.at.y > r - deep + 0.01; i++) {
			climb.tick(context, server);
		}

		double lowest = climb.at.y;
		context.getInput().holdKey(options -> options.keyJump);

		for (int i = 0; i < 15 * deep && climb.at.y < r + 0.2; i++) {
			climb.tick(context, server);
		}

		context.getInput().releaseKey(options -> options.keyJump);
		climb.check("down and up ladders" + (ball ? " on a ball" : ""), 0, 0, 0, 0);

		if (lowest > r - deep + 0.1 || climb.at.y < r) {
			throw new AssertionError("ladders hung in a shaft past the boundary should be climbed all the way, not from " + lowest + " to " + climb.at.y);
		}

		// (Out in the open a ball is one again.)
		Vector3d outside = top.transform().bodyToPlot(new Vector3d(x - 1.5, r + 0.1, z + 0.5), new Vector3d());
		teleport(server, outside.x, outside.y, outside.z, 0, 10);
		context.waitTicks(50);

		if (ball && context.computeOnClient(mc -> RoundDeep.is() || RoundView.now() == null || RoundView.now().picture().amount() < 1)) {
			throw new AssertionError("up on the ground the planet should be a ball again");
		}
	}
}
