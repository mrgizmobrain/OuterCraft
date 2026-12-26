package dev.outercraft.test;

import java.awt.image.BufferedImage;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import java.util.Set;

import javax.imageio.ImageIO;

import org.joml.Vector3d;
import org.joml.Vector3f;

import net.fabricmc.fabric.api.client.gametest.v1.context.ClientGameTestContext;
import net.fabricmc.fabric.api.client.gametest.v1.context.TestServerConnection;
import net.fabricmc.fabric.api.client.gametest.v1.context.TestServerContext;
import net.fabricmc.fabric.api.client.gametest.v1.context.TestSingleplayerContext;
import net.fabricmc.fabric.api.client.gametest.v1.world.TestWorldSave;
import net.minecraft.client.Minecraft;
import net.minecraft.commands.CommandSource;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.attribute.EnvironmentAttributes;
import net.minecraft.world.phys.Vec3;

import dev.outercraft.OuterCraft;
import dev.outercraft.client.ClientSystem;
import dev.outercraft.client.render.ClientSky;
import dev.outercraft.client.render.CloudShellRenderer;
import dev.outercraft.client.render.DistantBodies;
import dev.outercraft.client.render.FarGroundRenderer;
import dev.outercraft.client.render.PackTargets;
import dev.outercraft.client.render.seam.FaceLightmaps;
import dev.outercraft.galaxy.Galaxy;
import dev.outercraft.galaxy.GalaxyArrival;
import dev.outercraft.handoff.Handoff;
import dev.outercraft.math.CubeFace;
import dev.outercraft.math.FaceTransform;
import dev.outercraft.physics.BodyGravity;
import dev.outercraft.universe.BodySpec;
import dev.outercraft.universe.Eclipses;
import dev.outercraft.universe.Frame;
import dev.outercraft.universe.Interstellar;
import dev.outercraft.universe.OldWorlds;
import dev.outercraft.universe.PlanetDescription;
import dev.outercraft.universe.SolarTime;
import dev.outercraft.universe.SystemGenerator;
import dev.outercraft.universe.Universe;
import dev.outercraft.universe.UniverseClock;
import dev.outercraft.universe.UniverseDimension;

import static dev.outercraft.test.OuterCraftClientGameTest.*;

/**
 * Phase 9: twin planets, in a world made by the rules of now. What {@code /oc system} tells of home's pair; each in the
 * other's sky through a whole day, never setting; the two from space; flying from one to the other, down to the ground and
 * back; an eclipse of one of their seasons, with its Watchers; a pair at another star, arrived at under its twin; and that
 * the pair is as it was when the world is opened again. Screenshots of it all.
 */
final class TwinChecks {
	private TwinChecks() {
	}

	/** How many of the nearest reachable systems are searched for a pair to arrive at. */
	private static final int SEARCHED = 400;

	/** How wide chat is unless changed, in the game's own pixels: a longer line wraps. */
	private static final int CHAT_WIDTH = 320;

	/** A pair of twins, the bigger first. */
	private record Pair(BodySpec first, BodySpec second) {
		static Pair of(Universe system) {
			List<BodySpec> twins = system.bodies().stream().filter(BodySpec::isTwin).sorted(Comparator.comparing(BodySpec::isSecondTwin)).toList();
			check(twins.size() == 2, system.star().name() + " should have a pair of twin planets, has " + twins.stream().map(BodySpec::name).toList());
			return new Pair(twins.getFirst(), twins.getLast());
		}

		BodySpec other(BodySpec twin) {
			return twin.equals(first) ? second : first;
		}
	}

	/** How long a pair's day is, in ticks. */
	private static double day(Pair pair) {
		return SolarTime.dayLength(Universe.layout(), pair.first());
	}

	static void run(ClientGameTestContext context) {
		TestWorldSave save;
		List<BodySpec> made;

		// By the world type alone, as for a player who does not customize it.
		try (TestSingleplayerContext world = context.worldBuilder().adjustSettings(OuterCraftClientGameTest::pickUniverseWorldType).create()) {
			TestServerContext server = world.getServer();
			TestServerConnection connection = world.getConnection();
			command(server, "gamerule advance_time false");
			command(server, "gamerule spawn_mobs false");
			command(server, "execute as @p at @s run oc time until noon");
			connection.waitForChunksRender();
			server.runOnServer(OuterCraftClientGameTest::letPlayerHover);
			Universe universe = server.computeOnServer(s -> UniverseDimension.universe(s.overworld()));
			check(universe.rules() == SystemGenerator.RULES_CURRENT, "a world made without customizing it should be made by the rules of now, is by " + universe.rules());
			check(!server.computeOnServer(s -> OldWorlds.isOld(s.overworld())), "a new world should be laid out as worlds are now");
			made = universe.bodies();
			check(context.computeOnClient(mc -> Universe.layout().bodies()).equals(made), "the client should know the same bodies");
			Pair pair = Pair.of(universe);
			OuterCraft.LOGGER.info("Home's twins: {} ({} across) is {}, {} ({} across) is {}; {} blocks apart", pair.first().name(), 2 * pair.first().halfWidth(),
					PlanetDescription.phrase(universe.traits(pair.first())).getString(), pair.second().name(), 2 * pair.second().halfWidth(),
					PlanetDescription.phrase(universe.traits(pair.second())).getString(), Math.round(pair.second().orbit().semiMajorAxis()));

			// With a shader pack (-Pwith=iris), only how each is drawn before and beside the other: the rest looks for the game's own colors, or is the same.
			if (context.computeOnClient(mc -> PackTargets.throughPack.getAsBoolean())) {
				upAtNight(context, server, connection, pair.first());
				fromSpace(context, server, universe, pair);
				inFront(context, server, universe, pair);
				fromTheBalance(context, server, universe, pair);
				return;
			}

			told(context, server, universe, pair);
			sky(context, server, connection, pair, pair.first());
			sky(context, server, connection, pair, pair.second());
			beside(context, server, connection, pair);
			pulls(context, server, connection, pair);
			upAtNight(context, server, connection, pair.first());
			fromSpace(context, server, universe, pair);
			inFront(context, server, universe, pair);
			fromTheBalance(context, server, universe, pair);
			cross(context, server, universe, pair, pair.second());
			cross(context, server, universe, pair, pair.first());
			comeDown(context, server, connection, pair.second(), pair.first());
			eclipse(context, server, connection, universe, pair);
			another(context, server, connection, universe);

			command(server, "execute as @p at @s run oc go home");
			context.waitFor(mc -> ClientSystem.current().isHome(), 400);
			goTo(context, server, connection, pair.second(), CubeFace.POS_Y);
			AdvancementChecks.checkGiven(server, Set.of("twins"));
			save = world.getWorldSave();
		}

		try (TestSingleplayerContext world = save.open()) {
			world.getConnection().waitForChunksRender();
			List<BodySpec> again = world.getServer().computeOnServer(s -> UniverseDimension.universe(s.overworld()).bodies());
			check(again.equals(made), "the pair, and all home, should be as it was when the world is opened again");
			check(context.computeOnClient(mc -> Universe.layout().bodies()).equals(made), "and so on the client");
			BodySpec first = made.stream().filter(b -> b.isTwin() && !b.isSecondTwin()).findFirst().orElseThrow();
			double[] seen = inTheSky(context, first);
			OuterCraft.LOGGER.info("Opened again: {} stands {} degrees up", first.name(), Math.round(seen[0]));
			check(seen[0] > 15, first.name() + " should stand over the player still: " + seen[0]);
		}
	}

	// --- Helpers -----------------------------------------------------------------------------------

	/** What a command answers, run as the player where they are. */
	static List<String> said(TestServerContext server, String command) {
		return server.computeOnServer(s -> {
			List<String> lines = new ArrayList<>();
			CommandSource capture = new CommandSource() {
				@Override
				public void sendSystemMessage(Component message) {
					lines.add(message.getString());
				}

				@Override
				public boolean acceptsSuccess() {
					return true;
				}

				@Override
				public boolean acceptsFailure() {
					return true;
				}

				@Override
				public boolean shouldInformAdmins() {
					return false;
				}
			};
			ServerPlayer player = s.getPlayerList().getPlayers().get(0);
			s.getCommands().performPrefixedCommand(s.createCommandSourceStack().withSource(capture).withEntity(player).withLevel(s.overworld())
					.withPosition(player.position()), command);
			return lines;
		});
	}

	/** Puts the player on a face of a body, over its middle, hovering clear of its trees. */
	private static void goTo(ClientGameTestContext context, TestServerContext server, TestServerConnection connection, BodySpec body, CubeFace face) {
		command(server, "execute as @p run oc tp " + body.name().toLowerCase(Locale.ROOT) + " " + face.friendlyName());
		server.runOnServer(OuterCraftClientGameTest::letPlayerHover);
		command(server, "execute as @p at @s run tp @s ~ ~25 ~");
		settle(context, connection);
		check(isInOnClient(context, body.frame(face)), "the player should be over " + body.name() + "'s " + face.friendlyName());
	}

	/** Where a body is in the client player's sky: how many degrees up, then the way to it in the axes the player moves in. */
	private static double[] inTheSky(ClientGameTestContext context, BodySpec body) {
		return context.computeOnClient(mc -> inTheSky(mc, body));
	}

	private static double[] inTheSky(Minecraft mc, BodySpec body) {
		Frame frame = Universe.layout().frameAt(mc.player.getX(), mc.player.getY(), mc.player.getZ());
		double t = UniverseClock.time(mc.level);
		Vector3d to = new Vector3d();
		Universe.layout().own(body).relativeState(body, frame.body(), t, to, null);
		frame.spaceToPlot(to, t, to).sub(mc.player.getX(), mc.player.getEyeY(), mc.player.getZ()).normalize();
		return new double[] {Math.toDegrees(Math.asin(to.y)), to.x, to.y, to.z};
	}

	/** Turns the player to look at a body, with nothing written over the view. */
	private static void lookAt(ClientGameTestContext context, BodySpec body) {
		context.runOnClient(mc -> {
			double[] way = inTheSky(mc, body);
			aim(mc, new Vec3(way[1], way[2], way[3]));
			mc.gui.hud.getChat().clearMessages(false);
		});
		context.waitTicks(10);
	}

	private static int sum(int[] color) {
		return color[0] + color[1] + color[2];
	}

	// --- What is told -------------------------------------------------------------------------------

	/** {@code /oc system} lists the two together, each with a line about the pair, none too long for chat. */
	private static void told(ClientGameTestContext context, TestServerContext server, Universe universe, Pair pair) {
		List<String> lines = said(server, "oc system");
		OuterCraft.LOGGER.info("/oc system, with twins:\n{}", String.join("\n", lines));
		int[] at = new int[2];

		for (int i = 0; i < 2; i++) {
			BodySpec twin = i == 0 ? pair.first() : pair.second(), other = pair.other(twin);
			at[i] = lines.indexOf(lines.stream().filter(line -> (line.strip() + " ").startsWith(twin.name() + " ")).findFirst().orElse(""));
			check(at[i] >= 0 && at[i] + 3 < lines.size(), twin.name() + " should be listed");
			String about = lines.get(at[i] + 3);
			check(about.contains("twin of " + other.name()) && about.contains(" apart") && about.contains("always face to face"), twin.name() + "'s third line should be about the pair: " + about);
			check(lines.get(at[i] + 1).contains(String.format(Locale.ROOT, "day %.1f min", day(pair) / 1200)), twin.name() + "'s day should be " + day(pair) / 1200 + " minutes: " + lines.get(at[i] + 1));

			for (int k = 1; k <= 3; k++) {
				String line = lines.get(at[i] + k);
				int width = context.computeOnClient(mc -> mc.font.width(line));
				check(width <= CHAT_WIDTH, "too long for a line of chat (" + width + "): " + line);
			}
		}

		check(at[1] == at[0] + 4, "the two should be listed together, the bigger first: lines " + at[0] + " and " + at[1]);
		String out = lines.get(at[0] + 2).split("·")[1].strip(), other = lines.get(at[1] + 2).split("·")[1].strip();
		check(out.equals(other), "both should be as far out from the star as the pair is: " + out + " and " + other);

		// Among the stars, those with a pair are told from those without.
		Galaxy galaxy = Galaxy.of(universe);
		List<String> stars = said(server, "oc stars");
		int pairs = 0, planets = 0;

		for (String line : stars) {
			int number = line.contains(":") ? galaxy.byName(line.substring(0, line.indexOf(':'))) : -1;
			Universe system = number > 0 ? universe.systemFor(number) : null;

			if (system != null) {
				boolean twins = system.bodies().stream().anyMatch(BodySpec::isTwin);
				check(line.contains("two of them twins") == twins, "/oc stars should say whether there are twins (" + twins + "): " + line);
				pairs += twins ? 1 : 0;
				planets++;
			}
		}

		OuterCraft.LOGGER.info("/oc stars: {} systems, {} of them with twins", planets, pairs);
	}

	// --- In the sky ----------------------------------------------------------------------------------

	/** A twin's near side through a whole day: the other never sets, rises and sinks as its tilted path has it, and is lit in full at midnight. */
	private static void sky(ClientGameTestContext context, TestServerContext server, TestServerConnection connection, Pair pair, BodySpec from) {
		BodySpec other = pair.other(from);
		String from1 = "phase9-the-" + (from.equals(pair.first()) ? "smaller-from-the-bigger" : "bigger-from-the-smaller");
		goTo(context, server, connection, from, CubeFace.POS_Y);
		command(server, "execute as @p at @s run oc time until noon");
		context.waitTicks(20);
		double lowest = 90, highest = -90;
		List<String> heights = new ArrayList<>();

		for (int hour = 0; hour < 24; hour++) {
			double up = inTheSky(context, other)[0];
			lowest = Math.min(lowest, up);
			highest = Math.max(highest, up);
			heights.add(String.valueOf(Math.round(up)));

			if (hour % 6 == 0) {
				String when = List.of("noon", "sunset", "midnight", "sunrise").get(hour / 6);
				lookAt(context, other);
				context.takeScreenshot(from1 + "-at-" + when);

				if (hour == 12) {
					Path close = closeUpScreenshot(context, from1 + "-at-midnight-close-up");
					int[] on = skyColorAtTheCenter(close), beside = DayChecks.colorAt(close, 0.93, 0.5);
					OuterCraft.LOGGER.info("{} at {}'s midnight: {}, the sky beside it {}", other.name(), from.name(), Arrays.toString(on), Arrays.toString(beside));
					check(sum(on) > 120 && sum(on) > 2 * sum(beside), other.name() + " should shine in " + from.name() + "'s night: " + Arrays.toString(on) + ", the sky "
							+ Arrays.toString(beside));
				}
			}

			command(server, "oc time skip " + (Math.round(day(pair) / 24) - 3));
			context.waitTicks(3);
		}

		OuterCraft.LOGGER.info("{} from {}'s near side, each hour from noon: {} degrees up", other.name(), from.name(), String.join(" ", heights));
		check(lowest > 15 && highest < 82 && highest - lowest > 25, other.name() + " should stay up, swinging up and down: " + lowest + " to " + highest);
	}

	/** From a face beside the near one the other twin stands low, over the horizon. */
	private static void beside(ClientGameTestContext context, TestServerContext server, TestServerConnection connection, Pair pair) {
		double t = clientTime(context);
		Vector3d way = new Vector3d();
		Universe.layout().relativeState(pair.second(), pair.first(), t, way, null);
		pair.first().spin().toBody(way, t, way);
		CubeFace face = Arrays.stream(CubeFace.values()).filter(f -> f != CubeFace.POS_Y)
				.max(Comparator.comparingDouble(f -> way.dot(f.normalX(), f.normalY(), f.normalZ()))).orElseThrow();
		goTo(context, server, connection, pair.first(), face);
		command(server, "execute as @p at @s run oc time until sunset");
		context.waitTicks(20);
		double up = inTheSky(context, pair.second())[0];
		OuterCraft.LOGGER.info("{} from {}'s {}: {} degrees up", pair.second().name(), pair.first().name(), face.friendlyName(), Math.round(up));
		check(up > -10 && up < 42, pair.second().name() + " should stand low from beside: " + up);
		lookAt(context, pair.second());
		context.takeScreenshot("phase9-the-smaller-low-from-the-bigger");
	}

	/**
	 * On the ground of the smaller, right under the bigger and on the far side: the bigger's pull makes things lighter there and
	 * heavier here, for the player on both sides of the connection.
	 */
	private static void pulls(ClientGameTestContext context, TestServerContext server, TestServerConnection connection, Pair pair) {
		BodySpec on = pair.second();
		double own = BodyGravity.factor(on);
		double[] felt = new double[2];

		for (int i = 0; i < 2; i++) {
			goTo(context, server, connection, on, i == 0 ? CubeFace.POS_Y : CubeFace.NEG_Y);
			double client = context.computeOnClient(mc -> mc.player.getGravity()) / 0.08;
			felt[i] = server.computeOnServer(s -> s.getPlayerList().getPlayers().get(0).getGravity()) / 0.08;
			check(Math.abs(client - felt[i]) < 0.01, "the client and the server should agree on the pull: " + client + " and " + felt[i]);
		}

		OuterCraft.LOGGER.info("Gravity on {}, {} alone: {} under {}, {} on the far side", on.name(), own, String.format(Locale.ROOT, "%.3f", felt[0]), pair.first().name(),
				String.format(Locale.ROOT, "%.3f", felt[1]));
		check(felt[0] > 0.4 && felt[0] < own - 0.05, "it should be lighter under the twin: " + felt[0]);
		check(felt[1] > own + 0.05, "it should be heavier on the far side: " + felt[1]);
	}

	/** Screenshots of the two from space: side by side in full light, and one behind the other. */
	private static void fromSpace(ClientGameTestContext context, TestServerContext server, Universe universe, Pair pair) {
		// Side by side from the star's side, when the line between them is square to the way to the star.
		double now = clientTime(context), when = now + 100, least = 2;
		Vector3d first = new Vector3d(), second = new Vector3d();

		for (double t = now + 100; t < now + day(pair); t += 20) {
			universe.stateOf(pair.first(), t, first, null);
			universe.stateOf(pair.second(), t, second, null);
			double off = Math.abs(new Vector3d(second).sub(first).normalize().dot(new Vector3d(first).normalize()));

			if (off < least) {
				least = off;
				when = t;
			}
		}

		command(server, "oc time skip " + (long) (when - now));
		context.waitTicks(5);
		double t = clientTime(context);
		universe.stateOf(pair.first(), t, first, null);
		universe.stateOf(pair.second(), t, second, null);
		Vector3d middle = new Vector3d(first).lerp(second, 0.5), sunward = new Vector3d(middle).normalize().negate();
		Vector3d apart = new Vector3d(second).sub(first);
		view(context, server, universe, pair.first(), new Vector3d(middle).fma(0.85 * apart.length(), sunward), middle, "phase9-the-twins-from-space");

		// From beyond the second, a little to the lit side of it, the first behind it.
		Vector3d beyond = new Vector3d(second).fma(3 * pair.second().halfWidth(), new Vector3d(apart).normalize()).fma(1.3 * pair.second().halfWidth(), sunward);
		view(context, server, universe, pair.second(), beyond, new Vector3d(second).lerp(first, 0.2), "phase9-one-behind-the-other");
	}

	/**
	 * Each twin from the place between them where they pull equally hard, from either side of it (the camera at the one, then
	 * at the other, a day later, when all is as it was): the same picture. (Only the twin the camera was at had its air
	 * drawn, the other's gone at once in crossing, until 2026-12-22.)
	 */
	private static void fromTheBalance(ClientGameTestContext context, TestServerContext server, Universe universe, Pair pair) {
		double phase = clientTime(context) + 400;

		for (BodySpec toward : List.of(pair.first(), pair.second())) {
			String which = "phase9-the-" + (toward.equals(pair.first()) ? "bigger" : "smaller") + "-from-the-balance-in-";
			Path own = balance(context, server, universe, pair, toward, toward, phase, which + "its-space");
			Path others = balance(context, server, universe, pair, pair.other(toward), toward, phase, which + "the-others");
			double[] air = air(own), otherAir = air(others);
			OuterCraft.LOGGER.info("{} from the balance: its air in its own space {}, in {}'s {} (percent of the picture, and its red, green and blue); the pictures {} apart on average",
					toward.name(), rounded(air), pair.other(toward).name(), rounded(otherAir), String.format(Locale.ROOT, "%.1f", difference(own, others)));
			// (Its clouds hide less of it from off it: only their tops are drawn there, and see-through whatever a shader pack makes of the others.)
			check(air[0] > 5 && otherAir[0] > 0.7 * air[0] && otherAir[0] < 2 * air[0] && Math.abs(otherAir[1] - air[1]) < 15 && Math.abs(otherAir[2] - air[2]) < 15
					&& Math.abs(otherAir[3] - air[3]) < 15, toward.name() + "'s air should look the same from either side: " + rounded(air) + " and " + rounded(otherAir));
		}
	}

	/** A picture of a twin from the balance of the two's pulls, the camera in the space of {@code in}, at this time of the pair's day. */
	private static Path balance(ClientGameTestContext context, TestServerContext server, Universe universe, Pair pair, BodySpec in, BodySpec toward, double phase, String name) {
		FaceTransform map = in.spaceTransform();
		Vector3d place = balancePlace(universe, pair, in, clientTime(context));
		teleport(server, map.originX() + place.x, map.originY() + place.y, map.originZ() + place.z, 0, 0);
		context.waitFor(mc -> isIn(mc.player.getX(), mc.player.getY(), mc.player.getZ(), in.spaceFrame()), 200);
		server.runOnServer(OuterCraftClientGameTest::letPlayerHover);
		// The player's tilt settles for the new place, and the ground's patches are made.
		context.waitTicks(60);
		double now = clientTime(context), when = phase + Math.ceil((now + 10 - phase) / day(pair)) * day(pair);
		command(server, "oc time skip " + (long) (when - now));
		context.waitTicks(3);
		place = balancePlace(universe, pair, in, clientTime(context));
		teleport(server, map.originX() + place.x, map.originY() + place.y, map.originZ() + place.z, 0, 0);
		context.waitTicks(5);
		lookAt(context, toward);
		// (Not a close-up: from here a twin and its air fill most of the view.)
		context.runOnClient(mc -> mc.gui.hud.toggle());
		context.waitTicks(2);
		Path picture = context.takeScreenshot(name);
		context.runOnClient(mc -> mc.gui.hud.toggle());
		return picture;
	}

	/** Where the two pull equally hard on the line between them, from the middle of {@code in}, in space's axes. */
	private static Vector3d balancePlace(Universe universe, Pair pair, BodySpec in, double t) {
		Vector3d apart = new Vector3d();
		universe.relativeState(pair.second(), pair.first(), t, apart, null);
		Vector3d fromSecond = new Vector3d(apart).normalize().mul(-Universe.influenceRadius(pair.second()));
		return in.equals(pair.second()) ? fromSecond : fromSecond.add(apart);
	}

	/** What of the middle of a picture is lit air, told by its color (water is a deeper blue, clouds are gray): how many percent of it, and the average red, green and blue of its brightest third (clear of clouds and of its edge). */
	private static double[] air(Path picture) {
		BufferedImage image = read(picture);
		int half = image.getHeight() / 2, cx = image.getWidth() / 2;
		double[] air = new double[4];
		List<int[]> found = new ArrayList<>();

		for (int x = cx - half; x < cx + half; x++) {
			for (int y = 0; y < 2 * half; y++) {
				int rgb = image.getRGB(x, y), r = rgb >> 16 & 0xFF, g = rgb >> 8 & 0xFF, b = rgb & 0xFF;

				if (b >= 60 && r >= 0.35 * b && r <= 0.6 * b && g >= 0.55 * b && g <= 0.8 * b) {
					found.add(new int[] {r, g, b});
				}
			}
		}

		found.sort(Comparator.comparingInt((int[] color) -> color[2]).reversed());
		List<int[]> clear = found.subList(0, (found.size() + 2) / 3);

		for (int i = 0; i < 3; i++) {
			int channel = i;
			air[i + 1] = clear.stream().mapToInt(color -> color[channel]).average().orElse(0);
		}

		air[0] = 100.0 * found.size() / (4 * half * half);
		return air;
	}

	/** How different two pictures' middles are, on average (0 to 255). */
	private static double difference(Path one, Path other) {
		BufferedImage a = read(one), b = read(other);
		int half = a.getHeight() / 2, cx = a.getWidth() / 2;
		double sum = 0;

		for (int x = cx - half; x < cx + half; x++) {
			for (int y = 0; y < 2 * half; y++) {
				int p = a.getRGB(x, y), q = b.getRGB(x, y);
				sum += Math.abs((p >> 16 & 0xFF) - (q >> 16 & 0xFF)) + Math.abs((p >> 8 & 0xFF) - (q >> 8 & 0xFF)) + Math.abs((p & 0xFF) - (q & 0xFF));
			}
		}

		return sum / (3.0 * 4 * half * half);
	}

	/** The average color of the middle of a picture, 51 pixels a side. */
	private static double[] patch(BufferedImage image, int dx, int dy) {
		int cx = image.getWidth() / 2 + dx, cy = image.getHeight() / 2 + dy, reach = 25, n = (2 * reach + 1) * (2 * reach + 1);
		double[] average = new double[3];

		for (int x = cx - reach; x <= cx + reach; x++) {
			for (int y = cy - reach; y <= cy + reach; y++) {
				int rgb = image.getRGB(x, y);
				average[0] += (double) (rgb >> 16 & 0xFF) / n;
				average[1] += (double) (rgb >> 8 & 0xFF) / n;
				average[2] += (double) (rgb & 0xFF) / n;
			}
		}

		return average;
	}

	/** How far what is in the middle of one picture has moved by the next, a moment later (in pixels): where the two look most alike. */
	private static int[] moved(BufferedImage from, BufferedImage to) {
		int cx = from.getWidth() / 2, cy = from.getHeight() / 2, most = 30, reach = 60;
		long least = Long.MAX_VALUE;
		int[] best = {0, 0};

		for (int dx = -most; dx <= most; dx++) {
			for (int dy = -most; dy <= most; dy++) {
				long sum = 0;

				for (int x = cx - reach; x <= cx + reach; x += 3) {
					for (int y = cy - reach; y <= cy + reach; y += 3) {
						int a = from.getRGB(x, y), b = to.getRGB(x + dx, y + dy);
						sum += Math.abs((a >> 16 & 0xFF) - (b >> 16 & 0xFF)) + Math.abs((a >> 8 & 0xFF) - (b >> 8 & 0xFF)) + Math.abs((a & 0xFF) - (b & 0xFF));
					}
				}

				if (sum < least) {
					least = sum;
					best = new int[] {dx, dy};
				}
			}
		}

		return best;
	}

	private static BufferedImage read(Path picture) {
		try {
			return ImageIO.read(picture.toFile());
		} catch (IOException e) {
			throw new UncheckedIOException(e);
		}
	}

	private static String rounded(double[] values) {
		return Arrays.stream(values).mapToObj(v -> String.format(Locale.ROOT, "%.1f", v)).toList().toString();
	}

	/**
	 * In the bigger's space, from beyond the smaller: the smaller in front of the bigger, covering part of it. (The ground of
	 * the planet the camera is at was drawn over whatever stood in front of it until 2026-12-22.)
	 */
	private static void inFront(ClientGameTestContext context, TestServerContext server, Universe universe, Pair pair) {
		BodySpec first = pair.first(), second = pair.second();
		FaceTransform map = first.spaceTransform();
		// (On the far side from the smaller, out of its region.)
		Vector3d away = new Vector3d();
		universe.relativeState(second, first, clientTime(context), away, null);
		away.normalize().mul(-1.5 * first.ceilingRadius());
		teleport(server, map.originX() + away.x, map.originY() + away.y, map.originZ() + away.z, 0, 0);
		context.waitFor(mc -> isIn(mc.player.getX(), mc.player.getY(), mc.player.getZ(), first.spaceFrame()), 200);
		server.runOnServer(OuterCraftClientGameTest::letPlayerHover);
		context.waitTicks(40);
		double t = clientTime(context);
		Vector3d apart = new Vector3d(), star = new Vector3d();
		universe.relativeState(second, first, t, apart, null);
		universe.stateOf(first, t, star, null);
		Vector3d beyond = new Vector3d(apart).normalize(), aside = star.negate().fma(-star.dot(beyond), beyond).normalize();
		// Past the smaller's region, a little to the lit side of the line through both.
		Vector3d place = new Vector3d(apart).fma(1.15 * Universe.influenceRadius(second), beyond).fma(1.5 * second.halfWidth(), aside);
		teleport(server, map.originX() + place.x, map.originY() + place.y, map.originZ() + place.z, 0, 0);
		context.waitTicks(20);
		// Looking at the middle of where the smaller covers the bigger.
		double[] angles = context.computeOnClient(mc -> {
			double[] a = inTheSky(mc, second), b = inTheSky(mc, first);
			Vector3d toSecond = new Vector3d(a[1], a[2], a[3]), toFirst = new Vector3d(b[1], b[2], b[3]);
			Vector3d here = new Vector3d(mc.player.getX() - map.originX(), mc.player.getEyeY() - map.originY(), mc.player.getZ() - map.originZ()), to = new Vector3d();
			universe.relativeState(second, first, UniverseClock.time(mc.level), to, null);
			double sep = toSecond.angle(toFirst), bigger = Math.atan(first.halfWidth() / here.length()), smaller = Math.atan(second.halfWidth() / to.sub(here).length());
			double angle = (sep - bigger + smaller) / 2;
			Vector3d way = new Vector3d(toSecond).mul(Math.sin(sep - angle)).fma(Math.sin(angle), toFirst).normalize();
			aim(mc, new Vec3(way.x, way.y, way.z));
			mc.gui.hud.getChat().clearMessages(false);
			return new double[] {Math.toDegrees(sep), Math.toDegrees(bigger), Math.toDegrees(smaller)};
		});
		check(angles[1] + angles[2] > angles[0] + 1 && angles[1] < angles[0] - 1, "the smaller should cover part of the bigger: " + Arrays.toString(angles));
		context.waitTicks(2);
		Path both = closeUpScreenshot(context, "phase9-the-smaller-in-front-of-the-bigger");
		// Without the ground of the bigger, whatever is in front of it is as it was.
		context.runOnClient(mc -> FarGroundRenderer.hideGround = true);
		Path without = closeUpScreenshot(context, "phase9-the-smaller-without-the-bigger");
		context.runOnClient(mc -> FarGroundRenderer.hideGround = false);
		// (The average of a patch, followed from one to the other: the two are a moment apart, and move.)
		BufferedImage bothImage = read(both), withoutImage = read(without);
		int[] moved = moved(bothImage, withoutImage);
		double[] covered = patch(bothImage, 0, 0), alone = patch(withoutImage, moved[0], moved[1]);
		double off = Math.max(Math.abs(covered[0] - alone[0]), Math.max(Math.abs(covered[1] - alone[1]), Math.abs(covered[2] - alone[2])));
		OuterCraft.LOGGER.info("{} in front of {} (middles {} degrees apart, {} and {} across to each side): {} there, {} without {}'s ground, moved by {} pixels; {} apart on average", second.name(), first.name(),
				Math.round(angles[0] * 10) / 10.0, Math.round(angles[1] * 10) / 10.0, Math.round(angles[2] * 10) / 10.0, rounded(covered), rounded(alone), first.name(), Arrays.toString(moved),
				String.format(Locale.ROOT, "%.1f", difference(both, without)));
		check(difference(both, without) > 0.5, first.name() + "'s ground should be seen beside " + second.name());
		check(off < 15, first.name() + "'s ground should not be drawn over " + second.name() + " in front of it: " + rounded(covered) + ", without it " + rounded(alone));
	}

	/** A screenshot in the space of a body, from one place among the stars toward another (both from the system's star). */
	private static void view(ClientGameTestContext context, TestServerContext server, Universe universe, BodySpec in, Vector3d from, Vector3d toward, String name) {
		double t = clientTime(context);
		Vector3d center = new Vector3d();
		universe.stateOf(in, t, center, null);
		FaceTransform map = in.spaceTransform();
		Vector3d at = new Vector3d(from).sub(center), way = new Vector3d(toward).sub(from).normalize();
		teleport(server, map.originX() + at.x, map.originY() + at.y, map.originZ() + at.z, 0, 0);
		context.waitFor(mc -> isIn(mc.player.getX(), mc.player.getY(), mc.player.getZ(), in.spaceFrame()), 200);
		server.runOnServer(OuterCraftClientGameTest::letPlayerHover);
		// The player's tilt settles for the new place before aiming with it.
		context.waitTicks(40);
		context.runOnClient(mc -> {
			aim(mc, new Vec3(way.x, way.y, way.z));
			mc.gui.hud.getChat().clearMessages(false);
		});
		context.waitTicks(10);
		context.takeScreenshot(name);
	}

	// --- Flying -------------------------------------------------------------------------------------

	/**
	 * Straight up from a twin's near side a twelfth of a day after its sunset, looking down: the ground below, its loaded chunks and its
	 * clouds stay in their night all the way into space, where it is always noon for whoever is there. (The daylight round the
	 * camera turns to noon over the last 48 blocks below space, going through a sunrise some 18 blocks up them.)
	 */
	private static void upAtNight(ClientGameTestContext context, TestServerContext server, TestServerConnection connection, BodySpec from) {
		goTo(context, server, connection, from, CubeFace.POS_Y);
		command(server, "execute as @p at @s run oc time until sunset");
		command(server, "execute as @p at @s run oc time skip " + Math.round(SolarTime.dayLength(Universe.layout(), from) / 12));
		// (Without its clouds, which would be before the ground here and not there.)
		context.runOnClient(mc -> {
			CloudShellRenderer.hideNear = true;
			mc.gui.hud.toggle();
		});
		double start = from.blendStartRadius(), ceiling = from.ceilingRadius();
		double[] heights = {start - 12, start + 12, start + 15, start + 18, start + 21, start + 26, start + 38, ceiling - 4, ceiling + 10};
		double[] bright = new double[heights.length], sky = new double[heights.length], clouds = new double[heights.length];

		for (int i = 0; i < heights.length; i++) {
			boolean space = heights[i] > ceiling;
			Frame frame = space ? from.spaceFrame() : from.frame(CubeFace.POS_Y);
			Vector3d up = space ? from.spin().toSpace(new Vector3d(0, 1, 0), clientTime(context), new Vector3d()) : new Vector3d(0, 1, 0), down = new Vector3d(up).negate();
			FaceTransform map = frame.transform();
			teleport(server, map.originX() + heights[i] * up.x + 0.5, map.originY() + heights[i] * up.y, map.originZ() + heights[i] * up.z + 0.5, 0, 90);
			context.waitFor(mc -> isIn(mc.player.getX(), mc.player.getY(), mc.player.getZ(), frame), 200);
			server.runOnServer(OuterCraftClientGameTest::letPlayerHover);
			context.waitTicks(space ? 60 : 30);
			context.runOnClient(mc -> aim(mc, new Vec3(down.x, down.y, down.z)));
			context.waitTicks(3);
			bright[i] = brightness(context.takeScreenshot("phase9-up-at-night-" + (space ? "in-space" : Math.round(heights[i] - from.halfWidth()) + "-up")));
			// (With a long view the loaded chunks are still in sight up here, lit by their face's own lightmap; there is none in space, nor with a shader pack.)
			sky[i] = space || context.computeOnClient(mc -> PackTargets.throughPack.getAsBoolean()) ? 0 : context.computeOnClient(mc -> FaceLightmaps.skyFactors[CubeFace.POS_Y.ordinal()]);
			clouds[i] = context.computeOnClient(mc -> (CloudShellRenderer.frameColor & 0xFF) * DistantBodies.cloudLight().at(0, from.halfWidth(), 0));
		}

		context.runOnClient(mc -> {
			CloudShellRenderer.hideNear = false;
			mc.gui.hud.toggle();
		});
		OuterCraft.LOGGER.info("Up from {}'s near side by night, {} blocks up (its space from {}): the ground's brightness {} (of 255)", from.name(),
				Arrays.stream(heights).mapToLong(h -> Math.round(h - from.halfWidth())).boxed().toList(), Math.round(ceiling - from.halfWidth()), rounded(bright));
		OuterCraft.LOGGER.info("The sky's light on its loaded chunks there: {}; its clouds' brightness {} (of 255)", Arrays.stream(sky).mapToObj(s -> String.format(Locale.ROOT, "%.3f", s)).toList(), rounded(clouds));

		for (int i = 1; i < heights.length; i++) {
			long up = Math.round(heights[i] - from.halfWidth());
			check(bright[i] < 1.15 * bright[0] + 2, "the ground should stay in its night on the way up: it is " + bright[i] + " bright from " + up + " blocks up, " + bright[0] + " from lower down");
			check(clouds[i] < 1.2 * clouds[0] + 2, "the clouds should stay in their night on the way up: they are " + clouds[i] + " bright from " + up + " blocks up, " + clouds[0] + " from lower down");
			check(sky[i] < sky[0] + 0.01, "the loaded chunks should stay in their night on the way up: the sky's light on them is " + sky[i] + " from " + up + " blocks up, " + sky[0] + " from lower down");
		}
	}

	/** How bright the middle of a picture is on average, 0 to 255: a square half as high as it. */
	private static double brightness(Path picture) {
		BufferedImage image = read(picture);
		int reach = image.getHeight() / 4, cx = image.getWidth() / 2, cy = image.getHeight() / 2;
		double sum = 0;

		for (int x = cx - reach; x < cx + reach; x++) {
			for (int y = cy - reach; y < cy + reach; y++) {
				int rgb = image.getRGB(x, y);
				sum += (rgb >> 16 & 0xFF) + (rgb >> 8 & 0xFF) + (rgb & 0xFF);
			}
		}

		return sum / (3.0 * 4 * reach * reach);
	}

	/**
	 * From one twin's space into the other's, over the place where they pull equally hard: at the right distance, with the
	 * right notice, and going on just as before, with no jump.
	 */
	private static void cross(ClientGameTestContext context, TestServerContext server, Universe universe, Pair pair, BodySpec to) {
		BodySpec first = pair.first(), second = pair.second(), from = pair.other(to);
		boolean outward = to.equals(second);
		FaceTransform space = from.spaceTransform();
		double t = clientTime(context), reach = Universe.influenceRadius(second);
		Vector3d apart = new Vector3d(), moving = new Vector3d();
		universe.relativeState(second, first, t, apart, moving);
		Vector3d toward = new Vector3d(apart).normalize();

		if (outward) {
			// From just outside the second's region, keeping pace with it and drifting in.
			Vector3d start = new Vector3d(apart).fma(-(reach + 8), toward);
			launch(server, space.originX() + start.x, space.originY() + start.y, space.originZ() + start.z, moving.x + toward.x, moving.y + toward.y, moving.z + toward.z);
		} else {
			// From just inside it, heading back.
			Vector3d start = new Vector3d(toward).mul(-(reach - 8));
			launch(server, space.originX() + start.x, space.originY() + start.y, space.originZ() + start.z, -1.5 * toward.x, -1.5 * toward.y, -1.5 * toward.z);
		}

		context.waitFor(mc -> isIn(mc.player.getX(), mc.player.getY(), mc.player.getZ(), from.spaceFrame()), 100);
		context.waitTicks(5);
		double crossedAt = 0, longestStep = 0, shortestStep = Double.POSITIVE_INFINITY;
		Vector3d before = null;
		int after = 0;

		for (int tick = 0; tick < 400 && after < 20; tick++) {
			context.waitTick();
			double[] seen = context.computeOnClient(mc -> {
				Frame frame = Universe.layout().frameAt(mc.player.getX(), mc.player.getY(), mc.player.getZ());
				double at = UniverseClock.time(mc.level);
				Vector3d here = frame.plotToSpace(new Vector3d(mc.player.getX(), mc.player.getY(), mc.player.getZ()), at, new Vector3d()), body = new Vector3d();
				Universe.layout().relativeState(frame.body(), second, at, body, null);
				return new double[] {here.x + body.x, here.y + body.y, here.z + body.z, frame.body().equals(to) ? 1 : 0};
			});
			Vector3d place = new Vector3d(seen[0], seen[1], seen[2]);

			if (before != null) {
				longestStep = Math.max(longestStep, place.distance(before));
				shortestStep = Math.min(shortestStep, place.distance(before));
			}

			before = place;

			if (seen[3] > 0 && after++ == 0) {
				crossedAt = place.length();
			}
		}

		OuterCraft.LOGGER.info("From {} to {}: crossed {} blocks from {} (its region reaches {}), each tick's step {} to {} blocks", from.name(), to.name(),
				String.format(Locale.ROOT, "%.1f", crossedAt), second.name(), Math.round(reach), String.format(Locale.ROOT, "%.2f", shortestStep),
				String.format(Locale.ROOT, "%.2f", longestStep));
		check(after == 20, "the player should have come into " + to.name() + "'s space");
		check(Math.abs(crossedAt - reach * (1 + (outward ? -1 : 1) * Handoff.INFLUENCE_HYSTERESIS)) < 8, "crossed at the wrong distance: " + crossedAt);
		check(longestStep < 3, "no jump on the way from " + from.name() + " to " + to.name() + ": a step of " + longestStep);
		checkServerAgrees(context, server, to.spaceFrame(), 12);
		SpaceChecks.checkGravityNotice(context, outward ? "Entering " + to.name() + "'s gravity" : "Leaving " + from.name() + "'s gravity for " + to.name() + "'s");
	}

	/** Falls out of a twin's space into its sky and down to its near side, the other twin overhead. */
	private static void comeDown(ClientGameTestContext context, TestServerContext server, TestServerConnection connection, BodySpec onto, BodySpec overhead) {
		double t = clientTime(context), high = onto.ceilingRadius() + 30;
		Vector3d up = onto.spin().toSpace(new Vector3d(0, 1, 0), t, new Vector3d());
		FaceTransform space = onto.spaceTransform();
		launch(server, space.originX() + high * up.x, space.originY() + high * up.y, space.originZ() + high * up.z, -2 * up.x, -2 * up.y, -2 * up.z);
		context.waitFor(mc -> isIn(mc.player.getX(), mc.player.getY(), mc.player.getZ(), onto.frame(CubeFace.POS_Y)), 400);
		waitToLand(context, server, 900);
		settle(context, connection);
		checkServerAgrees(context, server, onto.frame(CubeFace.POS_Y), 4);
		double seen = inTheSky(context, overhead)[0];
		OuterCraft.LOGGER.info("Came down on {}: {} stands {} degrees up", onto.name(), overhead.name(), Math.round(seen));
		check(seen > 15, overhead.name() + " should stand over " + onto.name() + "'s near side: " + seen);
	}

	// --- Eclipses -----------------------------------------------------------------------------------

	/** The star as it is seen from high over a place, clear of its trees and floating rocks, without clouds before it; then back down there. */
	private static void eclipsePicture(ClientGameTestContext context, TestServerContext server, double[] at, String name) {
		teleport(server, at[0], at[1] + 90, at[2], 0, 0);
		server.runOnServer(OuterCraftClientGameTest::letPlayerHover);
		context.runOnClient(mc -> CloudShellRenderer.hideNear = true);
		context.waitTicks(15);
		lookAtTheStar(context);
		closeUpScreenshot(context, name);
		context.runOnClient(mc -> CloudShellRenderer.hideNear = false);
		teleport(server, at[0], at[1], at[2], 0, 0);
		context.waitTicks(5);
	}

	/**
	 * A year of eclipses from the smaller twin's near side: days of them in seasons, and months without. At the longest it goes
	 * as dark as night in the middle of the day, and the Watchers come.
	 */
	private static void eclipse(ClientGameTestContext context, TestServerContext server, TestServerConnection connection, Universe universe, Pair pair) {
		BodySpec here = pair.second(), twin = pair.first();
		double dayTicks = day(pair);
		int[] dry = server.computeOnServer(s -> GalaxyArrival.dryLanding(here));
		command(server, "execute as @p run oc tp " + here.name().toLowerCase(Locale.ROOT) + " top " + dry[0] + " " + dry[1]);
		settle(context, connection);
		waitToLand(context, server, 400);
		double year = pair.first().orbit().period(universe.orbitMu(pair.first()));
		List<Eclipses.Eclipse> found = server.computeOnServer(s -> {
			ServerPlayer player = s.getPlayerList().getPlayers().get(0);
			Vector3d place = here.faceTransform(CubeFace.POS_Y).plotToBody(new Vector3d(player.getX(), player.getEyeY(), player.getZ()), new Vector3d());
			List<Eclipses.Eclipse> all = new ArrayList<>();
			double from = UniverseClock.time(s.overworld()) + 1000, end = from + year;

			while (from < end) {
				Eclipses.Eclipse next = Eclipses.next(universe, here, CubeFace.POS_Y, place, from, end - from);

				if (next == null) {
					break;
				}

				if (next.kind() == Eclipses.Kind.SOLAR) {
					all.add(next);
				}

				from = next.end() + 100;
			}

			return all;
		});
		double gap = 0;

		for (int i = 1; i < found.size(); i++) {
			gap = Math.max(gap, found.get(i).peak() - found.get(i - 1).peak());
		}

		Eclipses.Eclipse longest = found.stream().filter(Eclipses.Eclipse::total).max(Comparator.comparingDouble(e -> e.totalTo() - e.totalFrom())).orElse(null);
		OuterCraft.LOGGER.info("A year of {} days on {}: the star hidden on days {}, in full on {} of them; {} days without at the longest", Math.round(year / dayTicks),
				here.name(), found.stream().map(e -> Math.round((e.peak() - found.getFirst().peak()) / dayTicks)).toList(), found.stream().filter(Eclipses.Eclipse::total).count(),
				Math.round(gap / dayTicks));
		check(longest != null && found.stream().allMatch(e -> e.by().equals(twin)), "the star should be hidden in full by " + twin.name() + " on some day of the year");
		check(gap > 0.25 * year, "most of the year should have none: " + gap / dayTicks + " days at the longest");
		OuterCraft.LOGGER.info("The longest: total for {} seconds", Math.round((longest.totalTo() - longest.totalFrom()) / 20));

		// A little before, plain day; then the twin takes a bite out of the star.
		command(server, "oc time skip " + (long) (longest.start() - 500 - clientTime(context)));
		context.waitTicks(10);
		OuterCraft.LOGGER.info("/oc eclipse: {}", said(server, "oc eclipse"));
		double[] at = server.computeOnServer(s -> {
			ServerPlayer player = s.getPlayerList().getPlayers().get(0);
			return new double[] {player.getX(), player.getY(), player.getZ()};
		});
		double[] day = DayChecks.localSky(server, at[0], at[1], at[2]);
		check(day[1] < 4, "it should be day before the eclipse, darkening " + day[1]);
		command(server, "oc time skip " + (long) (longest.start() + 0.6 * (longest.totalFrom() - longest.start()) - clientTime(context)));
		context.waitTicks(5);
		eclipsePicture(context, server, at, "phase9-the-twin-over-part-of-the-star");

		// In full.
		command(server, "oc time skip " + (long) Math.ceil(longest.totalFrom() + 40 - clientTime(context)));
		context.waitTicks(10);
		double[] dark = DayChecks.localSky(server, at[0], at[1], at[2]);
		double hidden = server.computeOnServer(s -> Eclipses.hiddenAt(universe, at[0], at[1] + 1.6, at[2], UniverseClock.time(s.overworld())));
		float light = context.computeOnClient(mc -> mc.level.environmentAttributes().getValue(EnvironmentAttributes.SKY_LIGHT_LEVEL,
				mc.gameRenderer.mainCamera().position()));
		OuterCraft.LOGGER.info("In full: {} of the star hidden, time of day {}, darkening {}, the client's sky light {}", hidden, Math.round(dark[0]), dark[1], light);
		check(hidden >= Eclipses.TOTAL, "the star should be wholly hidden: " + hidden);
		check(dark[0] < SolarTime.SUNSET && dark[1] >= 9 && light < 6, "it should be about as dark as night in the middle of the day: " + Arrays.toString(dark) + ", light " + light);
		eclipsePicture(context, server, at, "phase9-the-twin-over-the-star");
		int gathered = 0;

		for (int tick = 0; tick < 60 && gathered < 8; tick++) {
			gathered = server.computeOnServer(s -> DayChecks.watchers(s).size());
			context.waitTick();
		}

		context.runOnClient(mc -> mc.player.setXRot(5));
		context.waitTicks(5);
		context.takeScreenshot("phase9-watchers-under-the-twin");
		command(server, "oc time skip " + (long) Math.ceil(longest.totalTo() + 40 - clientTime(context)));
		context.waitTicks(30);
		int left = server.computeOnServer(s -> DayChecks.watchers(s).size());
		OuterCraft.LOGGER.info("Watchers: {} came, {} are left after it", gathered, left);
		check(gathered >= 8 && left == 0, "the Watchers should come to it and leave after: " + gathered + ", then " + left);
	}

	private static void lookAtTheStar(ClientGameTestContext context) {
		context.runOnClient(mc -> {
			Vector3f star = ClientSky.starDirection();
			aim(mc, new Vec3(star.x, star.y, star.z));
			mc.gui.hud.getChat().clearMessages(false);
		});
		context.waitTicks(5);
	}

	// --- Another star's ----------------------------------------------------------------------------

	/** The nearest star whose planet to arrive at is one of twins: {@code /oc go} comes down under the other, and says so. */
	private static void another(ClientGameTestContext context, TestServerContext server, TestServerConnection connection, Universe universe) {
		Galaxy galaxy = Galaxy.of(universe);
		int number = server.computeOnServer(s -> {
			Interstellar map = Interstellar.of(universe);
			Vector3d home = galaxy.home().position(new Vector3d());
			return galaxy.systems().subList(1, Math.min(galaxy.reachable(), galaxy.systems().size())).stream().filter(star -> map.reachable(star.index()))
					.sorted(Comparator.comparingDouble(star -> star.position(new Vector3d()).distance(home))).limit(SEARCHED)
					.filter(star -> {
						Universe system = universe.systemFor(star.index());
						return system.body(SystemGenerator.arrival(system)).isTwin();
					}).mapToInt(Galaxy.StarSystem::index).findFirst().orElse(-1);
		});
		check(number > 0, "one of the " + SEARCHED + " nearest systems should have twins to arrive at");
		Universe system = universe.systemFor(number);
		Pair pair = Pair.of(system);
		List<String> answer = said(server, "oc go " + galaxy.name(number));
		OuterCraft.LOGGER.info("To {}: {}", galaxy.name(number), answer);
		check(answer.stream().anyMatch(line -> line.contains("Its twin, " + pair.second().name() + ", never sets")), "the arrival should tell of the twin: " + answer);
		context.waitFor(mc -> ClientSystem.current().system() == number, 400);
		settle(context, connection);
		waitToLand(context, server, 400);
		check(isInOnClient(context, pair.first().frame(CubeFace.POS_Y)), "arrivals should come down on " + pair.first().name() + "'s near side");
		check(context.computeOnClient(mc -> ClientSystem.current().bodies()).equals(system.bodies()), "the client should know the same bodies there");
		command(server, "execute as @p at @s run oc time until midnight");
		context.waitTicks(20);
		double up = inTheSky(context, pair.second())[0];
		OuterCraft.LOGGER.info("{} ({}) from {} ({}): {} degrees up at midnight", pair.second().name(), PlanetDescription.phrase(system.traits(pair.second())).getString(),
				pair.first().name(), PlanetDescription.phrase(system.traits(pair.first())).getString(), Math.round(up));
		check(up > 15, pair.second().name() + " should stand over the place arrived at: " + up);
		lookAt(context, pair.second());
		context.takeScreenshot("phase9-twins-of-another-star");
	}
}
