package dev.outercraft.test;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Locale;
import java.util.function.Function;

import com.mojang.blaze3d.platform.InputConstants;
import org.joml.Matrix3d;
import org.joml.Vector3d;
import org.joml.Vector3f;
import org.jspecify.annotations.Nullable;

import net.fabricmc.fabric.api.client.gametest.v1.context.ClientGameTestContext;
import net.fabricmc.fabric.api.client.gametest.v1.context.TestServerConnection;
import net.fabricmc.fabric.api.client.gametest.v1.context.TestServerContext;
import net.fabricmc.loader.api.FabricLoader;
import net.minecraft.client.Camera;
import net.minecraft.client.KeyMapping;
import net.minecraft.client.Minecraft;
import net.minecraft.client.Options;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.projectile.throwableitemprojectile.Snowball;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.piston.PistonBaseBlock;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.phys.Vec3;

import dev.outercraft.OuterCraft;
import dev.outercraft.client.compat.sodium.FoldedSodium;
import dev.outercraft.client.debug.FrameProbe;
import dev.outercraft.client.round.RoundSwitch;
import dev.outercraft.client.round.RoundView;
import dev.outercraft.client.settings.ClientSettings;
import dev.outercraft.client.settings.ClientSettings.RoundWorlds;
import dev.outercraft.math.CubeFace;
import dev.outercraft.math.FaceTransform;
import dev.outercraft.players.RoundPlayers;
import dev.outercraft.round.FlatFaces;
import dev.outercraft.round.RoundPictures;
import dev.outercraft.round.RoundShape;
import dev.outercraft.universe.BodySpec;
import dev.outercraft.universe.Frame;
import dev.outercraft.universe.PlanetType;
import dev.outercraft.universe.PlotLayout;
import dev.outercraft.universe.Universe;
import dev.outercraft.worldgen.GiantClouds;

import static dev.outercraft.test.OuterCraftClientGameTest.*;

/**
 * Phase 10: planets drawn as balls. Turning that on and off, going over an edge as if there were none, with what stands there in the way
 * as it is drawn, and up into space.
 */
final class RoundChecks {
	/** Where along the edge between Cradle's top and east faces it goes over it. */
	private static final double ALONG = 4.5;

	private RoundChecks() {
	}

	static void run(ClientGameTestContext context, TestServerContext server, TestServerConnection connection, Universe universe) {
		BodySpec home = universe.home();
		command(server, "gamemode creative @p");
		command(server, "kill @e[type=!player]");
		server.runOnServer(OuterCraftClientGameTest::letPlayerHover);
		flattenHomeEdge(server, home);
		checkSwitching(context, server, connection);

		// On for all of these.
		turnTo(context, RoundWorlds.SURFACE);
		checkGoingOver(context, server, connection, home);
		checkCrosshair(context, server, home);
		checkEachTheirOwn(context, server, home);
		OuterCraft.LOGGER.info("Round worlds, walls by an edge:{}", walls(context, server, -1, 0, 1));
		OuterCraft.LOGGER.info("Round worlds, steps by an edge:{}", steps(context, server, -2, 1));
		OuterCraft.LOGGER.info("Round worlds, riding over an edge:{}{}", ride(context, server, HORSE), ride(context, server, BOAT));
		BeyondChecks.checkPastAnEdge(context, server, home);
		TetherChecks.checkOverAnEdge(context, server, home, "ball");
		OuterCraft.LOGGER.info("Round worlds, up into space and down:{}", climb(context, server));
		turnTo(context, RoundWorlds.SPACE);
		OuterCraft.LOGGER.info("Round worlds in space only, up from the ground's cube to the ball and down:{}", turnRound(context, server));
		turnTo(context, RoundWorlds.SURFACE);
		takePictures(context, server, connection, universe);
		check(!context.computeOnClient(mc -> RoundView.isOn()), "planets should be cubes again");
	}

	/** One of the checks by name, for the look-around game. */
	static String look(ClientGameTestContext context, TestServerContext server, String name) {
		return switch (name) {
			case "walls" -> walls(context, server, -3, -2, -1, 0, 1, 2);
			case "frames" -> over(context, server, 0, false, 50).toString();
			case "flying" -> over(context, server, 12, true, 60).toString();
			case "steps" -> steps(context, server, -3, -2, -1, 0, 1);
			case "climb" -> climb(context, server);
			case "turn" -> turnRound(context, server);
			case "horse" -> ride(context, server, HORSE);
			case "boat" -> ride(context, server, BOAT);
			case "crosshair" -> {
				checkCrosshair(context, server, Universe.layout().home());
				yield "looked at";
			}
			case "beyond" -> {
				BeyondChecks.checkPastAnEdge(context, server, Universe.layout().home());
				yield "looked at";
			}
			case "leads" -> {
				TetherChecks.checkOverAnEdge(context, server, Universe.layout().home(), "lab");
				yield "looked at";
			}
			default -> "no such check";
		};
	}

	// ---- On and off ----

	/** Presses the key for it until it is so. */
	private static void turnTo(ClientGameTestContext context, RoundWorlds to) {
		for (int i = 0; i < RoundWorlds.values().length && context.computeOnClient(mc -> ClientSettings.ROUND_WORLDS.get()) != to; i++) {
			press(context);
		}
	}

	/** Presses the key for it, which a player has to choose first. */
	private static void press(ClientGameTestContext context) {
		context.runOnClient(mc -> {
			if (RoundSwitch.KEY.isUnbound()) {
				RoundSwitch.KEY.setKey(InputConstants.getKey("key.keyboard.keypad.5"));
				KeyMapping.resetMapping();
			}
		});
		context.getInput().pressKey(RoundSwitch.KEY);
		context.waitTicks(5);
	}

	/** (By itself, so that the class is only asked for where Sodium is.) */
	private static final class Built {
		static long now() {
			return FoldedSodium.builds.sum() + FoldedSodium.foldedBuilds.sum();
		}
	}

	private static long built() {
		return FabricLoader.getInstance().isModLoaded("sodium") ? Built.now() : 0;
	}

	/** The key goes from each of the choices to the next at once: none of the ground is built again for that, and the server is told each time. */
	private static void checkSwitching(ClientGameTestContext context, TestServerContext server, TestServerConnection connection) {
		command(server, "execute as @p run oc tp cradle top");
		command(server, "execute as @p at @s run oc time until noon");
		settle(context, connection);
		context.waitTicks(40);
		check(!context.computeOnClient(mc -> RoundView.isOn()), "planets should be cubes until a player wants them as balls");
		check(context.computeOnClient(mc -> RoundSwitch.KEY.isUnbound()), "the key for round worlds should be none until a player chooses one");
		long before = built();
		int quiet = 0;

		// (After another section the ground here is still coming in and being built for a while, now and then with a second's rest.)
		for (int i = 0; i < 60 && quiet < 5; i++) {
			long last = before;
			context.waitTicks(20);
			before = built();
			quiet = before - last <= 30 ? quiet + 1 : 0;
		}

		check(quiet == 5, "the ground should have been built long since");

		for (int i = 0; i < 2; i++) {
			for (RoundWorlds is : new RoundWorlds[] {RoundWorlds.SPACE, RoundWorlds.SURFACE, RoundWorlds.ALWAYS, RoundWorlds.OFF}) {
				// (On the ground a planet is only one with two of them.)
				boolean here = is == RoundWorlds.SURFACE || is == RoundWorlds.ALWAYS;
				press(context);
				check(context.computeOnClient(mc -> ClientSettings.ROUND_WORLDS.get()) == is, "the key should go on to round worlds " + is);
				check(context.computeOnClient(mc -> RoundView.isOn()) == (is != RoundWorlds.OFF), "planets in the sky should go by round worlds being " + is);
				check(context.computeOnClient(mc -> RoundView.now() != null) == here, "the ground should go by round worlds being " + is);
				check(server.computeOnServer(s -> RoundPlayers.has(player(s))) == here, "the server should be told that round worlds are " + is);
			}
		}

		long after = built();
		OuterCraft.LOGGER.info("Round worlds, twice through all of its choices: {} sections of ground built meanwhile", after - before);
		// (A few are always built, for what goes on in them meanwhile: some ten at most. All of the ground are thousands.)
		check(after - before < 100, "turning round worlds on and off should build none of the ground again: " + (after - before));
	}

	/** On a dedicated server: it is told, and takes a walk over an edge by one who sees none there. */
	static void checkOnAServer(ClientGameTestContext context, TestServerContext server, BodySpec body) {
		int r = body.halfWidth();
		FaceTransform top = body.faceTransform(CubeFace.POS_Y);
		turnTo(context, RoundWorlds.SURFACE);
		check(server.computeOnServer(s -> RoundPlayers.has(player(s))), "a dedicated server should be told of round worlds");
		server.runOnServer(OuterCraftClientGameTest::stopFlying);
		teleport(server, top.originX() + r - 3.5, PlotLayout.SURFACE_Y, top.originZ() + 0.5, -90, 0);
		context.waitTicks(40);
		context.getInput().holdKeyFor(options -> options.keyUp, 40);
		context.waitTicks(20);
		Vec3 here = context.computeOnClient(mc -> mc.player.position()), there = server.computeOnServer(s -> player(s).position());
		OuterCraft.LOGGER.info("On a dedicated server, with round worlds: walked over {}'s edge to {} past it; the server has them {} from there", body.name(), fromEdge(body, here), here.distanceTo(there));
		check(fromEdge(body, here) > 2 && here.distanceTo(there) < 0.5, "with round worlds a dedicated server should let a player walk over an edge: " + here + ", there " + there);
		turnTo(context, RoundWorlds.OFF);
		check(!server.computeOnServer(s -> RoundPlayers.has(player(s))), "a dedicated server should be told that round worlds are off again");
	}

	// ---- What stands by an edge ----

	/** Where the player is: along the flat ground from the edge, the top face's side of it less than nothing; and which face's map they are in. */
	private static double fromEdge(ClientGameTestContext context, BodySpec home) {
		return context.computeOnClient(mc -> fromEdge(home, mc.player.position()));
	}

	private static double fromEdge(BodySpec home, Vec3 at) {
		FaceTransform top = home.faceTransform(CubeFace.POS_Y), east = home.faceTransform(CubeFace.POS_X);
		int r = home.halfWidth();
		boolean onTop = home.geometry().faceAt((int) Math.floor(at.x)) == CubeFace.POS_Y;
		return onTop ? at.x - top.originX() - r : at.x - east.originX() + r;
	}

	/** The same as it is drawn, where the rows beside an edge may be narrower than they are. */
	static double drawnFromEdge(BodySpec home, Vec3 at) {
		CubeFace face = home.geometry().faceAt((int) Math.floor(at.x));
		FaceTransform map = home.faceTransform(face);
		Vector3d local = new Vector3d(at.x - map.originX(), at.y - map.originY(), at.z - map.originZ());
		FlatFaces faces = RoundPictures.flat(home, face, local);
		double inside = faces.width() - Math.abs(faces.toFlat(local.x, local.y));
		return face == CubeFace.POS_Y ? -inside : inside;
	}

	/**
	 * And of a wall one block thick on the ground, so high over that: of its side toward the top face (0), or of the other (1). (By an edge a wall leans
	 * a little as it is drawn.)
	 */
	static double drawnFromEdge(BodySpec home, int past, int side, double up) {
		FaceTransform map = home.faceTransform(past < 0 ? CubeFace.POS_Y : CubeFace.POS_X);
		return drawnFromEdge(home, new Vec3(column(home, past) + side, PlotLayout.SURFACE_Y + up, map.originZ() + ALONG));
	}

	/** The x, in its face's map, of the column of blocks that begins so far past the edge between the top and the east face (less than nothing: on the top). */
	private static int column(BodySpec home, int past) {
		int r = home.halfWidth();
		return past < 0 ? home.faceTransform(CubeFace.POS_Y).originX() + r + past : home.faceTransform(CubeFace.POS_X).originX() - r + past;
	}

	private static void wall(TestServerContext server, BodySpec home, int past, int high, String block) {
		FaceTransform map = home.faceTransform(past < 0 ? CubeFace.POS_Y : CubeFace.POS_X);
		int x = column(home, past), z = map.originZ(), y = PlotLayout.SURFACE_Y;
		command(server, String.format(Locale.ROOT, "fill %d %d %d %d %d %d %s", x, y, z, x, y + high - 1, z + 8, block));
	}

	/** Takes away, or fills, a column of the ground beside the edge two deep; and those of the other face's that are drawn in the same place, where the ground stands over the edge's height. */
	private static void pit(TestServerContext server, BodySpec home, int past, String block) {
		column(server, home, past, block);

		for (int other = past < 0 ? 0 : -16; other < (past < 0 ? 16 : 0); other++) {
			if (Math.min(drawnFromEdge(home, other, 1, 0), drawnFromEdge(home, past, 1, 0)) - Math.max(drawnFromEdge(home, other, 0, 0), drawnFromEdge(home, past, 0, 0)) > 0.01) {
				column(server, home, other, block);
			}
		}
	}

	private static void column(TestServerContext server, BodySpec home, int past, String block) {
		FaceTransform map = home.faceTransform(past < 0 ? CubeFace.POS_Y : CubeFace.POS_X);
		int x = column(home, past), z = map.originZ(), y = PlotLayout.SURFACE_Y;
		command(server, String.format(Locale.ROOT, "fill %d %d %d %d %d %d %s", x, y - 2, z, x, y - 1, z + 8, block));
	}

	/** Puts the player so far from the edge as it is drawn, on one side or the other, looking toward it. */
	private static void stand(ClientGameTestContext context, TestServerContext server, BodySpec home, double from) {
		stand(context, server, home, from, from < 0);
	}

	/** @param out whether they look the way that goes from the top over the edge, or the other way */
	private static void stand(ClientGameTestContext context, TestServerContext server, BodySpec home, double from, boolean out) {
		teleport(server, onTheGround(home, from), PlotLayout.SURFACE_Y, home.faceTransform(from < 0 ? CubeFace.POS_Y : CubeFace.POS_X).originZ() + ALONG, out ? -90 : 90, 10);
		context.waitTicks(15);
	}

	/** The x on the ground, in its face's map, of what is so far past the edge as it is drawn (less than nothing: on the top). */
	static double onTheGround(BodySpec home, double from) {
		CubeFace face = from < 0 ? CubeFace.POS_Y : CubeFace.POS_X;
		double r = home.halfWidth(), side = from < 0 ? 1 : -1;
		FlatFaces faces = RoundPictures.flat(home, face, new Vector3d(side * r, r, ALONG));
		return home.faceTransform(face).originX() + faces.fromFlat(side * (faces.width() - Math.abs(from)), r);
	}

	/** The first column of the east face that is all of it at least so far past the edge as it is drawn. */
	static int columnPast(BodySpec home, double from) {
		int past = 0;

		while (drawnFromEdge(home, past, 0, 0) < from - 0.05) {
			past++;
		}

		return past;
	}

	/** Where the player is, or what they ride, tick by tick, with the key to go on held. */
	private static List<Vec3> held(ClientGameTestContext context, int ticks) {
		List<Vec3> out = new ArrayList<>();
		context.getInput().holdKey(options -> options.keyUp);

		for (int i = 0; i < ticks; i++) {
			context.waitTicks(1);
			out.add(context.computeOnClient(mc -> mc.player.getRootVehicle().position()));
		}

		context.getInput().releaseKey(options -> options.keyUp);
		return out;
	}

	private static double highest(List<Vec3> path) {
		return path.stream().mapToDouble(Vec3::y).max().orElseThrow() - PlotLayout.SURFACE_Y;
	}

	/** Walls just past the edge and just before it stop who walks at them from either side, where they are drawn. */
	private static String walls(ClientGameTestContext context, TestServerContext server, int... columns) {
		BodySpec home = Universe.layout().home();
		StringBuilder told = new StringBuilder();
		server.runOnServer(OuterCraftClientGameTest::stopFlying);

		for (int past : columns) {
			wall(server, home, past, 3, "stone");
			context.waitTicks(10);

			for (int side = 0; side < 2; side++) {
				stand(context, server, home, drawnFromEdge(home, past, side, 0) + (side == 0 ? -3.5 : 3.5), side == 0);
				held(context, 25);
				// Between the wall's side and theirs, half as wide as they are from their middle, as both are drawn. (The block at their feet stops them where
				// it is there, and the one at their head where that begins.) And how far their eyes are from it.
				int to = side == 0 ? 1 : -1;
				double at = drawnFromEdge(home, context.computeOnClient(mc -> mc.player.position())), low = drawnFromEdge(home, past, side, 0), high = drawnFromEdge(home, past, side, 1);
				double wall = side == 0 ? Math.min(low, high) : Math.max(low, high), left = to * (wall - at) - 0.3, seen = to * (drawnFromEdge(home, past, side, context.computeOnClient(mc -> mc.player.getEyeHeight())) - at);
				told.append(String.format(Locale.ROOT, "%n%d past the edge, from the %s: the wall's side %.2f from the edge as it is drawn, stopped %.3f before it, their eyes %.2f from it", past, side == 0 ? "top" : "east", wall, left, seen));
				check(Math.abs(left) < 0.1 && seen > 0.1, "a wall by an edge should stop who walks at it where it is drawn:" + told);
			}

			wall(server, home, past, 3, "air");
			context.waitTicks(5);
		}

		return told.toString();
	}

	/** Up a slab by itself, up a block with a jump and sneaking up to a drop, all just past the edge and just before it, from both sides. */
	private static String steps(ClientGameTestContext context, TestServerContext server, int... columns) {
		BodySpec home = Universe.layout().home();
		StringBuilder told = new StringBuilder();
		server.runOnServer(OuterCraftClientGameTest::stopFlying);

		for (int past : columns) {
			for (boolean onto : new boolean[] {true, false}) {
				// All of it as it is drawn: the side of the column that is toward the player, and the other. (The ground here stands over the height the planet
				// is folded together at, so its last blocks on either side are drawn in the same places.)
				double near = drawnFromEdge(home, past, onto ? 0 : 1, 0), far = drawnFromEdge(home, past, onto ? 1 : 0, 0), from = near + (onto ? -3 : 3);
				told.append(String.format(Locale.ROOT, "%n%d past the edge, from the %s:", past, onto ? "top" : "east"));
				wall(server, home, past, 1, "smooth_stone_slab");
				stand(context, server, home, from, onto);
				List<Vec3> path = held(context, 25);
				double up = highest(path), end = drawnFromEdge(home, path.getLast());
				told.append(String.format(Locale.ROOT, " a slab: %.2f high, ends at %.2f;", up, end));
				check(Math.abs(up - 0.5) < 0.05 && (onto ? end > far : end < far), "a slab by an edge should be stepped up, and gone over:" + told);

				wall(server, home, past, 1, "stone");
				stand(context, server, home, from, onto);
				context.getInput().holdKey(options -> options.keyJump);
				// (Long enough for a second jump, if the first ends just before it.)
				path = held(context, 40);
				context.getInput().releaseKey(options -> options.keyJump);
				up = highest(path);
				end = drawnFromEdge(home, path.getLast());
				told.append(String.format(Locale.ROOT, " a block from %.2f to %.2f, jumping: %.2f high, ends at %.2f;", near, far, up, end));
				check(up > 1.1 && up < 2.4 && (onto ? end > far : end < far), "a block by an edge should be jumped onto, and gone over:" + told);

				wall(server, home, past, 1, "air");
				pit(server, home, past, "air");
				stand(context, server, home, from, onto);
				context.getInput().holdKey(options -> options.keyShift);
				path = held(context, 70);
				context.getInput().releaseKey(options -> options.keyShift);
				up = path.getLast().y - PlotLayout.SURFACE_Y;
				end = drawnFromEdge(home, path.getLast());
				told.append(String.format(Locale.ROOT, " a drop, sneaking: %.2f high, ends at %.2f", up, end));
				check(Math.abs(up) < 0.05 && Math.abs(end - near) < 0.75, "sneaking, a player should stop at a drop by an edge:" + told);
				pit(server, home, past, "dirt");
			}
		}

		return told.toString();
	}

	/** What is ridden, and how it is summoned. */
	private static final String[] HORSE = {"horse", "Tame:1b,equipment:{saddle:{id:\"minecraft:saddle\"}}"}, BOAT = {"oak_boat", ""};

	/** Rides something over the edge: how high over the ground, or under it, that goes, and how far. */
	private static String ride(ClientGameTestContext context, TestServerContext server, String[] what) {
		BodySpec home = Universe.layout().home();
		StringBuilder told = new StringBuilder();
		server.runOnServer(OuterCraftClientGameTest::stopFlying);

		for (double from : new double[] {-2.5, 2.5}) {
			stand(context, server, home, from);
			command(server, "execute as @p at @s run summon " + what[0] + " ~ ~ ~ {" + what[1] + (what[1].isEmpty() ? "" : ",") + "Rotation:[" + (from < 0 ? -90 : 90) + "f,0f],Tags:[\"ridden\"]}");
			command(server, "ride @p mount @e[tag=ridden,limit=1]");
			context.waitTicks(10);
			context.runOnClient(mc -> mc.player.setYRot(from < 0 ? -90 : 90));
			List<Vec3> path = held(context, 40);
			double lowest = path.stream().mapToDouble(Vec3::y).min().orElseThrow() - PlotLayout.SURFACE_Y, begin = fromEdge(home, path.getFirst()), end = fromEdge(home, path.getLast());
			told.append(String.format(Locale.ROOT, "%n%s from the %s: %.2f to %.2f high, from %.2f to %.2f past the edge", what[0], from < 0 ? "top" : "east", lowest, highest(path), begin, end));
			check(Math.abs(lowest) < 0.05 && highest(path) < 0.05 && (from < 0 ? end > 0.5 : end < -0.5), "what is ridden should go over an edge along the ground:" + told);
			command(server, "ride @p dismount");
			command(server, "kill @e[tag=ridden]");
			context.waitTicks(5);
		}

		return told.toString();
	}

	// ---- Frame by frame ----

	/**
	 * A frame: when, in the game's ticks, which everything goes by; the camera on the ball as it is drawn (or on the cube, or between the two), which way
	 * it looks there and which way its own up points, and the face whose map it is in (null: the space round it).
	 */
	private record Seen(double time, Vector3d at, Vector3d forward, Vector3d up, @Nullable CubeFace face) {
		/** How far it is turned from another, in degrees. */
		double turned(Seen before) {
			return Math.toDegrees(Math.max(forward.angle(before.forward), up.angle(before.up)));
		}
	}

	private static final List<Seen> SEEN = new ArrayList<>();

	private static void note() {
		RoundView view = RoundView.now();
		Minecraft mc = Minecraft.getInstance();
		Camera camera = mc.gameRenderer.mainCamera();
		Vec3 at = camera.position();
		Frame frame = Universe.layout().frameAt(at.x, at.y, at.z);

		if (view == null && !frame.isFace()) {
			return;
		}

		Vector3f forward = new Vector3f(0, 0, -1).rotate(camera.rotation()), up = new Vector3f(0, 1, 0).rotate(camera.rotation());
		double time = mc.player.tickCount + (double) mc.getDeltaTracker().getGameTimeDeltaPartialTick(true);

		if (view == null) {
			FaceTransform map = frame.transform();
			SEEN.add(new Seen(time, map.plotToBody(new Vector3d(at.x, at.y, at.z), new Vector3d()), map.directionToBody(new Vector3d(forward), new Vector3d()), map.directionToBody(new Vector3d(up), new Vector3d()), frame.face()));
			return;
		}

		Matrix3d toBall = view.mapToBall();
		SEEN.add(new Seen(time, new Vector3d(view.skyEye()), toBall.transform(new Vector3d(forward)), toBall.transform(new Vector3d(up)), view.frame().face()));
	}

	/** Every frame from some ticks after a key is held down on. */
	private static List<Seen> noted(ClientGameTestContext context, Function<Options, KeyMapping> key, int after, int ticks) {
		int limit = context.computeOnClient(mc -> mc.options.framerateLimit().get());
		boolean vsync = context.computeOnClient(mc -> mc.options.enableVsync().get());
		context.runOnClient(mc -> {
			mc.options.framerateLimit().set(260);
			mc.options.enableVsync().set(false);
			SEEN.clear();
		});
		context.getInput().holdKey(key);
		context.waitTicks(after);
		context.runOnClient(mc -> FrameProbe.onFrame = RoundChecks::note);
		context.waitTicks(ticks);
		context.runOnClient(mc -> {
			FrameProbe.onFrame = null;
			mc.options.framerateLimit().set(limit);
			mc.options.enableVsync().set(vsync);
		});
		context.getInput().releaseKey(key);
		return context.computeOnClient(mc -> List.copyOf(SEEN));
	}

	/** Goes over the edge from the top and notes every frame: how evenly the camera goes and turns as it is drawn. */
	private static Pace over(ClientGameTestContext context, TestServerContext server, double up, boolean flying, int ticks) {
		BodySpec home = Universe.layout().home();
		FaceTransform top = home.faceTransform(CubeFace.POS_Y);
		server.runOnServer(OuterCraftClientGameTest::letPlayerHover);
		// (Where one goes over it as it is drawn: here a sea was filled up, and it is folded at that one's bed, so that is some blocks before where the ground ends.)
		double r = home.halfWidth(), over = RoundPictures.shape(home).findPast(CubeFace.POS_Y, r, r, ALONG, new RoundShape.Spot()).width();
		teleport(server, top.originX() + over - (flying ? 14.5 : 4.5), PlotLayout.SURFACE_Y + up, top.originZ() + ALONG, -90, 12);
		context.waitTicks(20);

		if (!flying) {
			server.runOnServer(OuterCraftClientGameTest::stopFlying);
			context.waitTicks(10);
		}

		// (Not by the first few: the game has only just been let draw as fast as it can.)
		List<Seen> seen = noted(context, options -> options.keyUp, 15, ticks);
		return Pace.of(seen.subList(Math.min(5, seen.size() / 2), seen.size()));
	}

	/** Walking and flying over an edge, the camera goes on as evenly as if there were none, and stays level. */
	private static void checkGoingOver(ClientGameTestContext context, TestServerContext server, TestServerConnection connection, BodySpec home) {
		FaceTransform top = home.faceTransform(CubeFace.POS_Y);
		teleport(server, column(home, -1) - 3.5, PlotLayout.SURFACE_Y, top.originZ() + ALONG, -90, 12);
		settle(context, connection);
		Pace walked = over(context, server, 0, false, 50), flew = over(context, server, 12, true, 60);
		OuterCraft.LOGGER.info("Round worlds, walking over an edge: {}", walked);
		OuterCraft.LOGGER.info("Round worlds, flying over an edge: {}", flew);

		for (Pace pace : new Pace[] {walked, flew}) {
			check(pace.crossed > 0, "the player should go over the edge: " + pace);
			check(pace.off < 0.03 && pace.turned < 0.3, "going over an edge should be as smooth as anywhere: " + pace);
		}
	}

	/** Up into space and down again, over the middle of a side, near an edge and near a corner. */
	private static String climb(ClientGameTestContext context, TestServerContext server) {
		BodySpec home = Universe.layout().home();
		FaceTransform top = home.faceTransform(CubeFace.POS_Y);
		double r = home.halfWidth(), ceiling = home.ceilingRadius();
		StringBuilder told = new StringBuilder();
		server.runOnServer(OuterCraftClientGameTest::letPlayerHover);

		for (double[] over : new double[][] {{4.5, 4.5}, {0.8 * r, 4.5}, {0.8 * r, 0.8 * r}}) {
			double height = Math.sqrt(ceiling * ceiling - over[0] * over[0] - over[1] * over[1]) - r;
			teleport(server, top.originX() + over[0], PlotLayout.SURFACE_Y + height - 10, top.originZ() + over[1], -90, 50);
			context.waitTicks(20);
			Jolts up = Jolts.of(noted(context, options -> options.keyJump, 10, 40)), down = Jolts.of(noted(context, options -> options.keyShift, 10, 45));
			told.append(String.format(Locale.ROOT, "%n%.0f, %.0f from the middle of a side, up: ", over[0], over[1])).append(up).append(String.format(Locale.ROOT, "%n   down: ")).append(down);

			for (Jolts way : new Jolts[] {up, down}) {
				check(way.crossed > 0 && way.there < 0.05 && way.turnedThere < 0.1, "between the ground's map and space's the picture should go on without a jump:" + told);
				check(way.off < 0.2 && way.turned < 0.1, "on the way into space and back the picture should go on evenly:" + told);
			}
		}

		return told.toString();
	}

	/** For who has planets as balls from space only: up from where the one they are on is a cube, over the side of it, to where it is a ball, and down again. It turns round evenly. */
	private static String turnRound(ClientGameTestContext context, TestServerContext server) {
		BodySpec home = Universe.layout().home();
		FaceTransform top = home.faceTransform(CubeFace.POS_Y);
		StringBuilder told = new StringBuilder();
		double r = home.halfWidth(), over = 0.8 * r, up = r;
		server.runOnServer(OuterCraftClientGameTest::letPlayerHover);

		while (RoundPictures.fromHighUp(home, new Vector3d(over, up, 4.5)) == 0) {
			up++;
		}

		teleport(server, top.originX() + over, PlotLayout.SURFACE_Y + up - r - 8, top.originZ() + 4.5, -90, 50);
		context.waitTicks(20);
		check(context.computeOnClient(mc -> RoundView.now() == null && RoundView.isOn()), "with planets balls from space only, the one a player is on should be a cube");
		int ticks = (int) ((Math.sqrt(home.ceilingRadius() * home.ceilingRadius() - over * over) - up + 20) / 0.375);

		for (boolean rising : new boolean[] {true, false}) {
			Jolts way = Jolts.of(noted(context, options -> rising ? options.keyJump : options.keyShift, 0, ticks));
			told.append(rising ? "\n   up: " : "\n   down: ").append(way);
			check(way.crossed > 0 && way.there < 0.05 && way.turnedThere < 0.1, "between the ground's map and space's the picture should go on without a jump:" + told);
			check(way.off < 0.2 && way.turned < 0.1, "a planet should turn round evenly on the way into space and back:" + told);
			check(context.computeOnClient(mc -> rising ? RoundView.now() != null && RoundView.now().picture().amount() == 1 : RoundView.now() == null), "it should be a " + (rising ? "ball" : "cube") + " by then");
		}

		return told.toString();
	}

	/** The farthest a frame was from where the two before it were leading, in what is seen of the ball: in blocks, and in degrees; anywhere, and where it went from one map to another. */
	private record Jolts(int frames, double from, double to, int crossed, double there, double turnedThere, double off, int offAt, double offOver, double turned, int turnedAt) {
		static Jolts of(List<Seen> all) {
			// (More than one frame can be of the same moment, as time goes on by whole milliseconds. From two of them there is no telling where it goes.)
			List<Seen> seen = new ArrayList<>();
			all.stream().filter(one -> seen.isEmpty() || one.time - seen.getLast().time > 1e-3).forEach(seen::add);
			double off = 0, offOver = 0, turned = 0, there = 0, turnedThere = 0;
			int offAt = 0, turnedAt = 0, crossed = -1;

			for (int i = 2; i < seen.size(); i++) {
				Seen now = seen.get(i), before = seen.get(i - 1), first = seen.get(i - 2);
				double on = (now.time - before.time) / Math.max(1e-6, before.time - first.time);
				double jump = new Vector3d(before.at).sub(first.at).mul(on).add(before.at).distance(now.at), turn = now.turned(before);
				// (Right after going from one map to another it is measured from the turn of that, which has a limit of its own.)
				double uneven = crossed == i - 1 ? 0 : Math.abs(turn - before.turned(first) * on);

				// (After a hiccup of the game some ticks long it need not go on as before.)
				if (jump > off && now.time - before.time < 2) {
					off = jump;
					offAt = i;
					offOver = now.time - before.time;
				}

				if (uneven > turned && now.time - before.time < 2) {
					turned = uneven;
					turnedAt = i;
				}

				if (crossed < 0 && now.face != before.face) {
					crossed = i;
					there = jump;
					turnedThere = turn;
				}
			}

			return new Jolts(seen.size(), seen.getFirst().at.length(), seen.getLast().at.length(), crossed, there, turnedThere, off, offAt, offOver, turned, turnedAt);
		}

		@Override
		public String toString() {
			return String.format(Locale.ROOT, "%d frames, from %.1f to %.1f from the ball's middle; crossed at frame %d: %.4f blocks off, turned %.3f degrees; most anywhere: %.4f (frame %d, %.2f ticks long), %.3f (frame %d)",
					frames, from, to, crossed, there, turnedThere, off, offAt, offOver, turned, turnedAt);
		}
	}

	/** How far off an even pace over the whole way a frame was at most, in blocks, and how far the camera turned in one, in degrees. */
	private record Pace(int frames, double seconds, int crossed, double speed, double off, int offAt, double turned, int turnedAt) {
		/** So long before and after a frame, in ticks, makes the pace it should keep. */
		private static final double AROUND = 2;

		static Pace of(List<Seen> seen) {
			double off = 0, turned = 0, went = 0, seconds = (seen.getLast().time - seen.getFirst().time) / 20;
			int crossed = -1, offAt = 0, turnedAt = 0;

			for (int i = 1; i < seen.size(); i++) {
				went += seen.get(i).at.distance(seen.get(i - 1).at);
				crossed = crossed < 0 && seen.get(i).face != seen.get(i - 1).face ? i : crossed;
			}

			double speed = went / seconds, near = 0;
			int from = 1, to = 1;

			for (int i = 1; i < seen.size(); i++) {
				Seen now = seen.get(i), before = seen.get(i - 1);

				// (By the pace just before and after: the player may still be getting faster, which makes one long frame look uneven.)
				for (; to < seen.size() && seen.get(to).time <= now.time + AROUND; to++) {
					near += seen.get(to).at.distance(seen.get(to - 1).at);
				}

				for (; seen.get(from).time < before.time - AROUND; from++) {
					near -= seen.get(from).at.distance(seen.get(from - 1).at);
				}

				double pace = near / (seen.get(to - 1).time - seen.get(from - 1).time);
				double wrong = Math.abs(now.at.distance(before.at) - pace * (now.time - before.time)), turn = now.turned(before);

				if (wrong > off) {
					off = wrong;
					offAt = i;
				}

				if (turn > turned) {
					turned = turn;
					turnedAt = i;
				}
			}

			return new Pace(seen.size(), seconds, crossed, speed, off, offAt, turned, turnedAt);
		}

		@Override
		public String toString() {
			return String.format(Locale.ROOT, "%d frames in %.2f s, crossed at frame %d; %.2f blocks a second as drawn; farthest off an even pace in a frame %.4f blocks (frame %d); most turned in a frame %.3f degrees (frame %d)",
					frames, seconds, crossed, speed, off, offAt, turned, turnedAt);
		}
	}

	// ---- What is pointed at and thrown ----

	/** The crosshair is on what is drawn under it, on both sides of an edge; and past one, blocks can be broken and set. */
	private static void checkCrosshair(ClientGameTestContext context, TestServerContext server, BodySpec home) {
		server.runOnServer(OuterCraftClientGameTest::stopFlying);
		OuterCraft.LOGGER.info("Round worlds, blocks about an edge to aim at: {}", RoundAimChecks.scatter(server, 40));
		FaceTransform top = home.faceTransform(CubeFace.POS_Y), east = home.faceTransform(CubeFace.POS_X);

		int over = 0;

		for (double from : new double[] {-3.5, -0.6, 0.6}) {
			FaceTransform map = from < 0 ? top : east;
			teleport(server, column(home, (int) Math.floor(from)) + from - Math.floor(from), PlotLayout.SURFACE_Y + 5, map.originZ() + 40.5, -90, 30);
			context.waitTicks(30);
			Vec3 rests = context.computeOnClient(mc -> mc.player.onGround() ? mc.player.position() : Vec3.ZERO);
			context.waitTicks(5);
			Vec3 later = context.computeOnClient(mc -> mc.player.position());
			check(rests.distanceTo(later) < 1e-6, "someone falling by an edge, " + from + " from it, should come down and stand: " + rests + ", then " + later);
			RoundAimChecks.Aim aim = RoundAimChecks.of(context, 400);
			OuterCraft.LOGGER.info("Round worlds, the crosshair {} from an edge: {}", from, aim);
			over += aim.over();
			check(aim.hits() > 30, "there should be blocks to aim at: " + aim);
			check(aim.wrong() + aim.missed() + aim.extra() <= 4, "the crosshair should be on what is drawn under it: " + aim);
			check(aim.off() < 0.15, "what is pointed at should be hit where it is drawn: " + aim);
		}

		check(over > 10, "there should be blocks to aim at past the edge: " + over);

		command(server, String.format(Locale.ROOT, "fill %d %d %d %d %d %d air", column(home, -9), PlotLayout.SURFACE_Y, top.originZ() + 33, column(home, -1) + 6, PlotLayout.SURFACE_Y + 6, top.originZ() + 47));
		command(server, String.format(Locale.ROOT, "fill %d %d %d %d %d %d air", column(home, 0) - 6, PlotLayout.SURFACE_Y, top.originZ() + 33, column(home, 9), PlotLayout.SURFACE_Y + 6, top.originZ() + 47));

		// A piston set there from before the edge faces them, as anywhere. (Looking more than half down it would face up.)
		// (On the first column that is all of a block past the edge as it is drawn; without the top's ground that stands out over it, on which one would set it else.)
		int past = columnPast(home, 1);
		standingOut(server, home, "air");
		wall(server, home, past, 1, "stone");
		stand(context, server, home, -2.5);
		BlockPos stone = new BlockPos(column(home, past), PlotLayout.SURFACE_Y, (int) Math.floor(top.originZ() + ALONG));
		float at = lookDownAt(context, stone);
		context.getInput().pressKey(options -> options.keyAttack);
		context.waitTicks(5);
		boolean broken = server.computeOnServer(s -> s.overworld().getBlockState(stone).isAir());
		server.runOnServer(s -> player(s).setItemInHand(InteractionHand.MAIN_HAND, new ItemStack(Items.PISTON)));
		context.waitTicks(3);
		float under = lookDownAt(context, stone.below());
		context.getInput().pressKey(options -> options.keyUse);
		context.waitTicks(5);
		BlockState set = server.computeOnServer(s -> s.overworld().getBlockState(stone));
		OuterCraft.LOGGER.info("Round worlds, a block past an edge: on it looking {} degrees down, broken: {}; on the ground under it looking {} down, set there: {}", at, broken, under, set);
		check(at >= 0 && broken, "a block past an edge should be pointed at and broken from before it: looking " + at + " down, broken " + broken);
		check(set.is(Blocks.PISTON) && set.getValue(PistonBaseBlock.FACING) == Direction.WEST, "a piston set past an edge should face who sets it: " + set);
		server.runOnServer(s -> player(s).getInventory().clearContent());
		wall(server, home, past, 1, "air");
		standingOut(server, home, "dirt");
	}

	/** Takes away, or fills, what of the top's ground is drawn past the edge. */
	private static void standingOut(TestServerContext server, BodySpec home, String block) {
		for (int past = -1; drawnFromEdge(home, past, 1, 0) > 0.05; past--) {
			column(server, home, past, block);
		}
	}

	/** Has the player look down as far as it takes for the crosshair to come on a block; how far that is, or -1 if it doesn't. */
	private static float lookDownAt(ClientGameTestContext context, BlockPos block) {
		float found = context.computeOnClient(mc -> {
			for (float x = 0; x < 85; x += 0.5f) {
				mc.player.setXRot(x);

				if (mc.player.raycastHitResult(1, mc.player) instanceof BlockHitResult hit && hit.getType() == HitResult.Type.BLOCK && hit.getBlockPos().equals(block)) {
					return x;
				}
			}

			return -1f;
		});
		context.waitTicks(3);
		return found;
	}

	/** Each player has their own: what one throws who sees a ball goes over an edge as level as it was, what one throws who sees a cube goes on straight. */
	private static void checkEachTheirOwn(ClientGameTestContext context, TestServerContext server, BodySpec home) {
		FaceTransform top = home.faceTransform(CubeFace.POS_Y);
		double x = top.originX() + home.halfWidth() - 6.5, y = PlotLayout.SURFACE_Y, z = top.originZ() + 20.5;
		stand(context, server, home, -8);
		server.runOnServer(s -> standIn(s, "SeesCubes", x, y, z + 4));
		context.waitTicks(5);
		double[] went = server.computeOnServer(s -> {
			ServerPlayer round = player(s), cube = (ServerPlayer) s.overworld().getPlayers(p -> p != round).getFirst();
			check(RoundPlayers.has(round) && !RoundPlayers.has(cube), "each player should have round worlds or not by themselves");
			Snowball[] thrown = new Snowball[2];

			for (int i = 0; i < 2; i++) {
				thrown[i] = new Snowball(s.overworld(), i == 0 ? round : cube, new ItemStack(Items.SNOWBALL));
				thrown[i].setPos(x + 3, y + 2, z + 4 * i);
				thrown[i].setDeltaMovement(0.8, 0, 0);
				s.overworld().addFreshEntity(thrown[i]);
			}

			THROWN = thrown;
			return new double[] {thrown[0].getX(), thrown[1].getX()};
		});
		context.waitTicks(9);
		double[] now = server.computeOnServer(s -> {
			double[] out = new double[8];

			for (int i = 0; i < 2; i++) {
				Vec3 way = THROWN[i].getDeltaMovement();
				out[4 * i] = home.geometry().faceAt(THROWN[i].getBlockX()) == CubeFace.POS_X ? 1 : 0;
				out[4 * i + 1] = way.x;
				out[4 * i + 2] = way.y;
				out[4 * i + 3] = THROWN[i].isRemoved() ? 1 : 0;
				THROWN[i].discard();
			}

			THROWN = null;
			removeStandIn(s, "SeesCubes");
			return out;
		});
		OuterCraft.LOGGER.info("Round worlds, snowballs thrown over an edge from {}: by one who sees a ball, and by one who sees a cube (over it, along the ground, up, gone): {}", Arrays.toString(went),
				Arrays.toString(now));
		check(now[0] == 1 && now[1] > 0.5 && now[2] < 0 && now[2] > -0.5, "thrown by one who sees a ball, a snowball should go over an edge level: " + Arrays.toString(now));
		check(now[4] == 1 && now[6] > 0.5, "thrown by one who sees a cube, a snowball should go on straight past an edge: " + Arrays.toString(now));
	}

	private static Snowball @Nullable [] THROWN;

	// ---- Pictures ----

	/** The same places as a ball and as a cube, one after the other. Leaves it off. */
	private static void takePictures(ClientGameTestContext context, TestServerContext server, TestServerConnection connection, Universe universe) {
		BodySpec home = universe.home();
		server.runOnServer(OuterCraftClientGameTest::letPlayerHover);
		int r = home.halfWidth();
		boolean ball = true;
		command(server, "execute as @p run oc tp cradle top");
		command(server, "execute as @p at @s run oc time until noon");

		for (String place : new String[] {"middle", "edge", "corner", "sea", "high", "pebble", "giant", "space", "dusk"}) {
			switch (place) {
				case "middle" -> over(server, home, 0, 0, 5, 30, 8);
				case "edge" -> over(server, home, r - 14, 30, 5, -90, 14);
				case "corner" -> over(server, home, r - 12, r - 12, 8, -45, 18);
				case "sea" -> over(server, home, r - 24, deepestSeaAlongTheEdge(server, r), 5, -90, 14);
				case "high" -> over(server, home, r / 2.0, 0, 45, -90, 30);
				case "pebble" -> over(server, universe.byName("pebble").orElseThrow(), 20, 0, 4, -90, 10);
				case "giant" -> {
					BodySpec giant = universe.bodies().stream().filter(b -> b.kind() == BodySpec.Kind.PLANET && universe.type(b) == PlanetType.GAS_GIANT).findFirst().orElseThrow();
					FaceTransform map = giant.faceTransform(CubeFace.POS_Y);
					teleport(server, map.originX() + 20, map.originY() + GiantClouds.of(giant).deckTop() + 30, map.originZ(), -90, 15);
				}
				case "space" -> {
					// From where most of what is seen of it is day.
					double t = clientTime(context);
					Vector3d star = new Vector3d(), here = new Vector3d();
					universe.stateOf(universe.star(), t, star, null);
					universe.stateOf(home, t, here, null);
					star.sub(here).normalize();
					Vector3d from = star.cross(0, 1, 0, new Vector3d()).normalize().mul(0.7).add(star).normalize().mul(2.8 * r);
					lookAtBodyFrom(context, server, home.spaceFrame(), from.x, from.y, from.z);
				}
				default -> {
					over(server, home, 0, 0, 12, -100, 3);
					context.waitTicks(5);
					command(server, "execute as @p at @s run oc time until sunset");
				}
			}

			if (!place.equals("space")) {
				settle(context, connection);
			}

			context.runOnClient(mc -> mc.gui.hud.getChat().clearMessages(false));

			for (int i = 0; i < 2; i++) {
				context.waitTicks(3);
				context.takeScreenshot("phase10-" + place + (ball ? "-ball" : "-cube"));

				if (i == 0) {
					ball = !ball;
					turnTo(context, ball ? RoundWorlds.SURFACE : RoundWorlds.OFF);
				}
			}
		}

		turnTo(context, RoundWorlds.OFF);
	}

	/** Puts the player over a place on a body's top face, so high over the ground there. */
	private static void over(TestServerContext server, BodySpec body, double x, double z, double up, float yaw, float pitch) {
		FaceTransform top = body.faceTransform(CubeFace.POS_Y);
		int ground = server.computeOnServer(s -> groundAt(s, (int) Math.floor(top.originX() + x), (int) Math.floor(top.originZ() + z)));
		teleport(server, top.originX() + x, ground + up, top.originZ() + z, yaw, pitch);
	}
}
