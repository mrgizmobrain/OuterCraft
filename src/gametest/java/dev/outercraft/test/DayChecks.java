package dev.outercraft.test;

import java.awt.image.BufferedImage;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Locale;
import java.util.function.Function;
import java.util.stream.StreamSupport;

import javax.imageio.ImageIO;

import org.joml.Matrix4f;
import org.joml.Vector3d;
import org.joml.Vector3f;

import net.fabricmc.fabric.api.client.gametest.v1.context.ClientGameTestContext;
import net.fabricmc.fabric.api.client.gametest.v1.context.TestServerConnection;
import net.fabricmc.fabric.api.client.gametest.v1.context.TestServerContext;
import net.minecraft.core.BlockPos;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.attribute.EnvironmentAttributes;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.entity.monster.Enderman;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.biome.Biome;
import net.minecraft.world.level.block.AbstractBedBlock;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.levelgen.Heightmap;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;

import dev.outercraft.OuterCraft;
import dev.outercraft.api.Crossing;
import dev.outercraft.api.OuterCraftApi;
import dev.outercraft.api.Place;
import dev.outercraft.client.render.ClientSky;
import dev.outercraft.environment.EclipseWatchers;
import dev.outercraft.environment.LocalDay;
import dev.outercraft.environment.LocalSky;
import dev.outercraft.math.CubeFace;
import dev.outercraft.math.FaceTransform;
import dev.outercraft.universe.BodySpec;
import dev.outercraft.universe.Eclipses;
import dev.outercraft.universe.Frame;
import dev.outercraft.universe.PlotLayout;
import dev.outercraft.universe.SolarTime;
import dev.outercraft.universe.Universe;
import dev.outercraft.universe.UniverseClock;

import static dev.outercraft.test.OuterCraftClientGameTest.*;
import static dev.outercraft.test.SpaceChecks.*;

/**
 * Day and night on a cube planet: the star's path, sleeping, eclipses and what watches for them, and the API's answers. Sections of {@link OuterCraftClientGameTest}.
 */
final class DayChecks {
	private DayChecks() {
	}

	/**
	 * Phase 6j: the public API answers the same on the server and the client, in a real world: which
	 * level is the universe, what a place is, where a place past an edge lands, the local time, and the
	 * star low in the sky at sunset.
	 */
	static void checkApi(ClientGameTestContext context, TestServerContext server, TestServerConnection connection) {
		BodySpec home = Universe.layout().home();
		int r = home.halfWidth();
		FaceTransform top = home.faceTransform(CubeFace.POS_Y);
		Vec3 middle = new Vec3(top.originX() + 0.5, PlotLayout.SURFACE_Y + 2, top.originZ() + 0.5);
		Vector3d past = top.bodyToPlot(new Vector3d(r + 6.5, r - 4.5, 10.5), new Vector3d());
		Vec3 pastEdge = new Vec3(past.x, past.y, past.z);
		Vec3 inSpace = new Vec3(Universe.layout().geometry().spaceOrigin(0, home.index())[0], Universe.layout().geometry().spaceOriginY() + 400, Universe.layout().geometry().spaceOrigin(0, home.index())[2]);
		teleport(server, middle.x, middle.y, middle.z, -90, 10);
		command(server, "execute as @p at @s run oc time until sunset");
		settle(context, connection);
		context.waitTicks(10);

		Function<Level, String> ask = level -> {
			Place place = OuterCraftApi.placeAt(level, middle).orElseThrow();
			Crossing crossing = OuterCraftApi.across(level, pastEdge).orElseThrow();
			Vec3 star = OuterCraftApi.starDirection(level, middle).orElseThrow();
			return place.body() + " " + place.kind() + " " + place.face() + " | " + crossing.crossed() + " " + crossing.face() + " " + crossing.blockPos() + " | "
					+ OuterCraftApi.inSpace(level, middle) + " " + OuterCraftApi.inSpace(level, inSpace) + " | "
					+ String.format(Locale.ROOT, "%.2f", star.y) + " | " + Math.round(OuterCraftApi.localTime(level, middle) / 100);
		};
		String onServer = server.computeOnServer(s -> ask.apply(s.overworld()));
		boolean netherIsNot = server.computeOnServer(s -> !OuterCraftApi.isUniverse(s.getLevel(Level.NETHER))
				&& OuterCraftApi.placeAt(s.getLevel(Level.NETHER), middle).isEmpty());
		String onClient = context.computeOnClient(mc -> ask.apply(mc.level));
		OuterCraft.LOGGER.info("API on the server: {}; on the client: {}", onServer, onClient);

		String[] parts = onServer.split(" \\| ");
		check(parts[0].equals(home.name() + " SURFACE up"), "API: the top face's middle is " + parts[0]);
		Vector3d landing = home.faceTransform(CubeFace.POS_X).bodyToPlot(new Vector3d(r + 6.5, r - 4.5, 10.5), new Vector3d());
		check(parts[1].equals("true east " + BlockPos.containing(landing.x, landing.y, landing.z)), "API: past the top face's east edge lands at " + parts[1]);
		check(parts[2].equals("false true"), "API: in space on the ground and in space: " + parts[2]);
		// Low in the sky (not exactly on the horizon: the body's axis is tilted, as the Earth's is).
		check(Math.abs(Double.parseDouble(parts[3])) < 0.45, "API: the star at sunset is " + parts[3] + " up in the sky");
		long hundreds = Long.parseLong(parts[4]);
		check(hundreds >= 115 && hundreds <= 125, "API: local time at sunset is about " + hundreds * 100);
		check(netherIsNot, "API: the Nether is taken for the universe");

		// The client's clock may be a tick or two behind the server's.
		String[] client = onClient.split(" \\| ");
		check(String.join(" | ", Arrays.copyOf(client, 3)).equals(String.join(" | ", Arrays.copyOf(parts, 3)))
				&& Math.abs(Double.parseDouble(client[3]) - Double.parseDouble(parts[3])) < 0.02 && Math.abs(Long.parseLong(client[4]) - hundreds) <= 1,
				"API: the client says " + onClient + " but the server " + onServer);
	}

	/**
	 * Phase 5b: each face has its own time of day, set by where the star really is. Checks that the
	 * light follows the local time (a face at midnight while the opposite one has noon), that you can
	 * only sleep at night and that sleeping fast-forwards the system to sunrise, and that only planets
	 * have weather.
	 */
	static void checkDayAndNight(ClientGameTestContext context, TestServerContext server, TestServerConnection connection) {
		BodySpec cradle = Universe.layout().home(), pebble = Universe.layout().body(1);
		FaceTransform top = cradle.faceTransform(CubeFace.POS_Y), bottom = cradle.faceTransform(CubeFace.NEG_Y);
		server.runOnServer(OuterCraftClientGameTest::letPlayerHover);

		// Noon on the top face: full daylight there.
		command(server, "execute as @p run oc tp cradle top");
		command(server, "execute as @p at @s run oc time until noon");
		settle(context, connection);
		double[] noon = localSky(server, top.originX() + 0.5, PlotLayout.SURFACE_Y + 2, top.originZ() + 0.5);
		OuterCraft.LOGGER.info("Cradle's top face at noon: time of day {}, sky darkening {}", noon[0], noon[1]);
		// (Waiting for the chunks to draw takes a few seconds, more in bigger worlds.)
		check(Math.abs(noon[0] - SolarTime.NOON) < 200 && noon[1] == 0, "the top face should be in full daylight at noon: " + Arrays.toString(noon));
		context.runOnClient(mc -> {
			mc.player.setYRot(0);
			mc.player.setXRot(-10);
		});
		context.waitTicks(5);
		context.takeScreenshot("phase5b-cradle-top-at-noon");

		// You cannot sleep in daylight.
		BlockPos bed = placeBed(server);
		String atNoon = trySleeping(server, bed);
		OuterCraft.LOGGER.info("Going to bed at noon: {}", atNoon);
		check(!atNoon.equals("asleep"), "nobody should be able to sleep at noon");

		// Sunset: the glow on the horizon sits under the star.
		command(server, "execute as @p at @s run oc time until sunset");
		context.waitTicks(10);
		context.runOnClient(mc -> {
			Vector3f star = ClientSky.starDirection();
			aim(mc, new Vec3(star.x, 0.15, star.z).normalize());
		});
		context.waitTicks(5);
		context.takeScreenshot("phase5b-cradle-top-at-sunset-looking-at-the-star");

		// Midnight on the top face, which is noon on the bottom face, on the far side of the planet.
		command(server, "execute as @p at @s run oc time until midnight");
		context.waitTicks(10);
		double[] midnight = localSky(server, top.originX() + 0.5, PlotLayout.SURFACE_Y + 2, top.originZ() + 0.5);
		double[] underneath = localSky(server, bottom.originX() + 0.5, PlotLayout.SURFACE_Y + 2, bottom.originZ() + 0.5);
		OuterCraft.LOGGER.info("At midnight on the top face (time {}, darkening {}), the bottom face has time {}, darkening {}",
				midnight[0], midnight[1], underneath[0], underneath[1]);
		check(midnight[1] >= 10, "the top face should be dark at midnight, darkening " + midnight[1]);
		check(Math.abs(underneath[0] - SolarTime.NOON) < 300 && underneath[1] == 0, "the bottom face should have noon when the top has midnight: " + underneath[0]);
		float clientLight = context.computeOnClient(mc -> mc.level.environmentAttributes().getValue(EnvironmentAttributes.SKY_LIGHT_LEVEL, mc.gameRenderer.mainCamera().position()));
		check(clientLight < 5, "the client should see night on the top face, sky light " + clientLight);
		context.runOnClient(mc -> {
			mc.player.setYRot(0);
			mc.player.setXRot(-35);
		});
		context.waitTicks(5);
		context.takeScreenshot("phase5b-cradle-top-at-midnight");

		// Cradle turns, so the stars wheel overhead: in 10 seconds by a little more than 1/120 of a turn.
		Matrix4f starsBefore = context.computeOnClient(mc -> ClientSky.starRotation());
		context.waitTicks(200);
		Matrix4f starsAfter = context.computeOnClient(mc -> ClientSky.starRotation());
		context.takeScreenshot("phase6c-cradle-top-stars-ten-seconds-later");
		Vector3f star = starsBefore.transformDirection(new Vector3f(1, 0, 0)), later = starsAfter.transformDirection(new Vector3f(1, 0, 0));
		double turned = Math.toDegrees(star.angle(later));
		OuterCraft.LOGGER.info("In 200 ticks the stars turned {} degrees about Cradle's axis", turned);
		// (Up to a tick or two of extra waiting, and a star off the axis moves less than the full angle.)
		check(turned > 1.5 && turned < 4, "the stars should turn a few degrees in 10 seconds, turned " + turned);

		// Now you can sleep, and sleeping fast-forwards everything to sunrise on this face.
		long skippedBefore = server.computeOnServer(s -> UniverseClock.skipped());
		command(server, "gamerule advance_time true");
		String atMidnight = trySleeping(server, bed);
		OuterCraft.LOGGER.info("Going to bed at midnight: {}", atMidnight);
		check(atMidnight.equals("asleep"), "the player should be able to sleep at midnight: " + atMidnight);
		context.waitFor(mc -> mc.player.isSleeping(), 40);
		context.waitFor(mc -> !mc.player.isSleeping(), 400);
		command(server, "gamerule advance_time false");
		long skipped = server.computeOnServer(s -> UniverseClock.skipped()) - skippedBefore;
		double[] morning = localSky(server, top.originX() + 0.5, PlotLayout.SURFACE_Y + 2, top.originZ() + 0.5);
		long clientSkipped = context.computeOnClient(mc -> UniverseClock.skipped());
		OuterCraft.LOGGER.info("Slept: the system moved {} ticks forward; on the top face it is now {}, darkening {}", skipped, morning[0], morning[1]);
		double quarter = SolarTime.dayLength(Universe.layout(), cradle) / 4;
		check(skipped > 0.66 * quarter && skipped < 1.17 * quarter, "a night's sleep from midnight should skip about a quarter of a day (" + quarter + "), skipped " + skipped);
		check(morning[0] < 300 && morning[1] < 4, "after sleeping it should be just after sunrise and bright: " + Arrays.toString(morning));
		check(clientSkipped == skippedBefore + skipped, "the client should have been told how far the system moved");
		context.waitTicks(20);
		context.takeScreenshot("phase5b-cradle-top-after-sleeping");
		command(server, "execute as @p at @s run fill ~1 ~ ~-1 ~4 ~2 ~1 minecraft:air");

		// Rain falls on planets only: not on the moon, not in space.
		command(server, "weather rain");
		context.waitTicks(80);
		FaceTransform moonTop = pebble.faceTransform(CubeFace.POS_Y);
		FaceTransform space = cradle.spaceTransform();
		boolean[] rain = server.computeOnServer(s -> {
			ServerLevel level = s.overworld();
			// Somewhere on Cradle's top face whose biome has rain or snow at all (deserts and savannas have none).
			BlockPos onCradle = null;

			for (int dx = 0; dx < 64 && onCradle == null; dx += 8) {
				for (int dz = 0; dz < 64 && onCradle == null; dz += 8) {
					BlockPos p = level.getHeightmapPos(Heightmap.Types.MOTION_BLOCKING, new BlockPos(top.originX() + dx, 0, top.originZ() + dz));

					if (level.getBiome(p).value().hasPrecipitation()) {
						onCradle = p;
					}
				}
			}

			BlockPos onPebble = level.getHeightmapPos(Heightmap.Types.MOTION_BLOCKING, new BlockPos(moonTop.originX(), 0, moonTop.originZ()));
			BlockPos inSpace = new BlockPos(space.originX(), space.originY() + (int) cradle.ceilingRadius() + 20, space.originZ());
			Biome.Precipitation none = Biome.Precipitation.NONE;
			return new boolean[] {onCradle != null && level.precipitationAt(onCradle) != none, level.precipitationAt(onPebble) != none, level.precipitationAt(inSpace) != none};
		});
		OuterCraft.LOGGER.info("Rain or snow falling on Cradle {}, on Pebble {}, in space {}", rain[0], rain[1], rain[2]);
		check(rain[0] && !rain[1] && !rain[2], "rain or snow should fall on Cradle only");
		float rainOnCradle = context.computeOnClient(mc -> mc.level.getRainLevel(1));
		context.takeScreenshot("phase5b-rain-on-cradle");
		command(server, "execute as @p run oc tp pebble top");
		settle(context, connection);
		float rainOnPebble = context.computeOnClient(mc -> mc.level.getRainLevel(1));
		OuterCraft.LOGGER.info("Rain seen on Cradle {}, on Pebble {}", rainOnCradle, rainOnPebble);
		check(rainOnCradle > 0.5 && rainOnPebble == 0, "rain should be seen on Cradle and not on Pebble");
		command(server, "weather clear");

		// Pebble seen through Cradle's air: half lit in a daylight sky (its dark half should fade into the
		// sky, not show black), and full at night.
		lookAtPebbleFromCradle(context, server, connection, true, 70, 110);
		closeUpScreenshot(context, "phase5b-half-pebble-in-the-day-sky");
		lookAtPebbleFromCradle(context, server, connection, false, 150, 180);
		closeUpScreenshot(context, "phase5b-full-pebble-at-night");

		// Leave the home face in daylight for whatever comes next.
		command(server, "execute as @p run oc tp cradle top");
		command(server, "execute as @p at @s run oc time until noon");
		settle(context, connection);
	}

	/** How bright the ground straight down is in a picture of it, 0 to 255. */
	private static double groundBrightness(ClientGameTestContext context, String name) {
		context.runOnClient(mc -> {
			aim(mc, new Vec3(0, -1, 0));
			mc.gui.hud.getChat().clearMessages(false);
		});
		context.waitTicks(5);
		double[] color = LookChecks.average(LookChecks.read(context.takeScreenshot(name)), 0.2, 0.2, 0.8, 0.8);
		return (color[0] + color[1] + color[2]) / 3;
	}

	/**
	 * Phase 6c.1 milestone 3: eclipses. Stands right under the middle of Pebble's shadow on Cradle, with
	 * the star well up, and lets {@code /oc eclipse until peak} move the system to the middle of the total
	 * eclipse: it must be as dark as night there, on the server (monsters stop burning) and in what the
	 * client draws. Then Pebble passing right through Cradle's shadow, seen from Cradle's night side.
	 */
	static void checkEclipses(ClientGameTestContext context, TestServerContext server, TestServerConnection connection) {
		Universe universe = Universe.layout();
		BodySpec cradle = universe.home(), pebble = universe.body(1);
		double now = clientTime(context);

		// The next time the middle of Pebble's shadow crosses a face of Cradle with the star high over it,
		// taking the moment in that crossing when the star is highest.
		double best = -1, when = 0;

		for (double t = now + 600; t < now + 4e6 && (best < 0 || t < when + 3000); t += 25) {
			Vector3d spot = Eclipses.shadowCenter(universe, pebble, cradle, t);

			if (spot == null) {
				continue;
			}

			CubeFace face = CubeFace.owner(spot.x, spot.y, spot.z);
			Vector3d sun = SolarTime.sunInBody(universe, cradle, t, new Vector3d());
			double high = sun.dot(face.normalX(), face.normalY(), face.normalZ());
			Vector3d local = new Vector3d(face.bodyToLocal().applyX(spot.x, spot.y, spot.z), 0, face.bodyToLocal().applyZ(spot.x, spot.y, spot.z));
			boolean inside = Math.abs(local.x) < cradle.halfWidth() - 32 && Math.abs(local.z) < cradle.halfWidth() - 32;

			if (inside && high > 0.5 && high > best) {
				best = high;
				when = t;
			}
		}

		check(best > 0, "Pebble's shadow should fall on Cradle under a high star within a few months");
		double central = when;
		Vector3d spot = Eclipses.shadowCenter(universe, pebble, cradle, central);
		CubeFace face = CubeFace.owner(spot.x, spot.y, spot.z);
		FaceTransform map = cradle.faceTransform(face);
		Vector3d plot = map.bodyToPlot(spot, new Vector3d());
		OuterCraft.LOGGER.info("The middle of Pebble's shadow crosses Cradle's {} face at {}, {} in {} ticks, the star {} degrees up", face.friendlyName(),
				(int) Math.floor(plot.x) - map.originX(), (int) Math.floor(plot.z) - map.originZ(), central - now, Math.round(Math.toDegrees(Math.asin(best))));

		// Some time before it, go there and hover above the treetops.
		command(server, "oc time skip " + (long) (central - 3000 - now));
		command(server, "execute as @p run oc tp cradle " + face.friendlyName() + " " + ((int) Math.floor(plot.x) - map.originX()) + " " + ((int) Math.floor(plot.z) - map.originZ()));
		server.runOnServer(OuterCraftClientGameTest::letPlayerHover);
		command(server, "execute as @p at @s run tp @s ~ ~20 ~");
		settle(context, connection);

		// Then move to exactly where the shadow's middle will cross that height.
		double[] standing = server.computeOnServer(s -> {
			ServerPlayer player = s.getPlayerList().getPlayers().get(0);
			return new double[] {player.getX(), player.getY(), player.getZ()};
		});
		Vector3d height = map.plotToBody(new Vector3d(standing[0], standing[1], standing[2]), new Vector3d());
		Vector3d onAxis = shadowAxisAt(universe, pebble, cradle, central, face, height);
		map.bodyToPlot(onAxis, plot);
		teleport(server, plot.x, plot.y, plot.z, 0, 0);
		context.waitTicks(10);

		// Since the ground became one solid (6c.3), the shadow's middle crosses open sea, where no Watcher can
		// stand: give them a floor of stone at sea level, on this face's own square.
		int seaTop = server.computeOnServer(s -> s.overworld().getSeaLevel()) - 1, reach = 30, half = cradle.halfWidth() - 2;
		int footX = (int) Math.floor(plot.x), footZ = (int) Math.floor(plot.z);
		command(server, "fill " + Math.max(footX - reach, map.originX() - half) + " " + seaTop + " " + Math.max(footZ - reach, map.originZ() - half) + " "
				+ Math.min(footX + reach, map.originX() + half) + " " + seaTop + " " + Math.min(footZ + reach, map.originZ() + half) + " minecraft:stone");
		double[] before = server.computeOnServer(s -> {
			ServerPlayer player = s.getPlayerList().getPlayers().get(0);
			Eclipses.Eclipse coming = Eclipses.next(universe, cradle, face, map.plotToBody(new Vector3d(player.getX(), player.getY(), player.getZ()), new Vector3d()),
					UniverseClock.time(s.overworld()), 20000);
			return coming == null ? new double[0] : new double[] {coming.peak(), coming.greatest(), coming.totalFrom(), coming.totalTo(), coming.start(), coming.end()};
		});
		check(before.length > 0, "an eclipse should be coming");
		OuterCraft.LOGGER.info("Eclipse coming at {} (shadow's middle at {}): greatest {}, total from {} to {}, seen from {} to {}", before[0], central, before[1], before[2], before[3],
				before[4], before[5]);
		check(before[1] >= Eclipses.TOTAL && Math.abs(before[0] - central) < 60, "right under the shadow's middle it should be total, at the middle of the crossing");

		// Before it starts it is plain day.
		double[] day = localSky(server, plot.x, plot.y, plot.z);
		check(day[1] < 4, "it should be day before the eclipse, darkening " + day[1]);

		// How bright the ground is just before it starts, with the star as high as it will be in the middle of it.
		command(server, "oc time skip " + (long) Math.floor(before[4] - 80 - clientTime(context)));
		context.waitTicks(20);
		double lit = groundBrightness(context, "phase9-ground-before-an-eclipse");

		// Partway in, Pebble has taken a bite out of the star.
		command(server, "oc time skip " + (long) Math.ceil(before[4] + 0.7 * (before[2] - before[4]) - clientTime(context)));
		context.waitTicks(5);
		context.runOnClient(mc -> {
			Vector3f star = ClientSky.starDirection();
			aim(mc, new Vec3(star.x, star.y, star.z));
		});
		closeUpScreenshot(context, "phase6c-partial-solar-eclipse-close-up");

		command(server, "execute as @p at @s run oc eclipse until peak");
		context.waitTicks(10);
		double hiddenThere = server.computeOnServer(s -> {
			ServerPlayer player = s.getPlayerList().getPlayers().get(0);
			return Eclipses.hiddenAt(universe, player.getX(), player.getY(), player.getZ(), UniverseClock.time(s.overworld()));
		});
		double[] dark = localSky(server, plot.x, plot.y, plot.z);
		boolean burning = server.computeOnServer(s -> s.overworld().environmentAttributes().getValue(EnvironmentAttributes.MONSTERS_BURN,
				new Vec3(plot.x, plot.y, plot.z)));
		float clientLight = context.computeOnClient(mc -> mc.level.environmentAttributes().getValue(EnvironmentAttributes.SKY_LIGHT_LEVEL,
				mc.gameRenderer.mainCamera().position()));
		OuterCraft.LOGGER.info("At the peak: {} of the star hidden, time of day {}, darkening {}, monsters burn {}, client sky light {}", hiddenThere, dark[0], dark[1], burning,
				clientLight);
		check(hiddenThere >= 0.99, "the star should be hidden at the peak: " + hiddenThere);
		check(dark[0] < SolarTime.SUNSET && dark[1] >= 9, "a total eclipse should be about as dark as night in the middle of the day: " + Arrays.toString(dark));
		check(!burning, "monsters should not burn in a total eclipse");
		check(clientLight < 6, "the client should see it dark: sky light " + clientLight);
		// (With a shader pack too, which knows nothing of an eclipse: see EclipseLight, 2026-12-24.)
		double left = groundBrightness(context, "phase9-ground-in-a-total-eclipse");
		OuterCraft.LOGGER.info("The ground straight down is {} bright before the eclipse, {} in the middle of it", lit, left);
		check(left < 0.6 * lit, "the ground should be dark in a total eclipse: " + left + ", before it " + lit);

		context.runOnClient(mc -> {
			Vector3f star = ClientSky.starDirection();
			aim(mc, new Vec3(star.x, star.y, star.z));
			mc.gui.hud.getChat().clearMessages(false);
		});
		context.waitTicks(5);
		Path wide = context.takeScreenshot("phase6c-total-solar-eclipse");
		int[] skyNearTheStar = colorAt(wide, 0.5, 0.15);
		closeUpScreenshot(context, "phase6c-total-solar-eclipse-close-up");
		OuterCraft.LOGGER.info("Sky near the eclipsed star: {}", Arrays.toString(skyNearTheStar));
		check(skyNearTheStar[0] + skyNearTheStar[1] + skyNearTheStar[2] < 150, "the sky should be dark in a total eclipse: " + Arrays.toString(skyNearTheStar));
		checkEclipseWatchers(context, server, cradle, face, before[3]);

		// Pebble right through Cradle's shadow: a total lunar eclipse, seen from a face of Cradle in the
		// night with Pebble well up.
		double start = clientTime(context) + 600;
		double[] lunar = null;

		for (double t = start; t < start + 4e6 && lunar == null; t += 100) {
			if (Eclipses.shadowOn(universe, pebble, t).hidden() < Eclipses.TOTAL) {
				continue;
			}

			Vector3d moon = new Vector3d();
			universe.relativeState(pebble, cradle, t, moon, null);
			cradle.spin().toBody(moon, t, moon);

			for (CubeFace f : CubeFace.values()) {
				Vector3d n = new Vector3d(f.normalX(), f.normalY(), f.normalZ());

				if (new Vector3d(moon).fma(-cradle.halfWidth(), n).normalize().dot(n) > 0.5) {
					lunar = new double[] {t, f.ordinal()};
					break;
				}
			}
		}

		check(lunar != null, "Pebble should pass right through Cradle's shadow, well up in some face's sky, within a few months");
		CubeFace night = CubeFace.values()[(int) lunar[1]];
		command(server, "oc time skip " + (long) Math.ceil(lunar[0] - clientTime(context)));
		command(server, "execute as @p run oc tp cradle " + night.friendlyName());
		server.runOnServer(OuterCraftClientGameTest::letPlayerHover);
		command(server, "execute as @p at @s run tp @s ~ ~30 ~");
		settle(context, connection);
		context.runOnClient(mc -> aimAtPebble(mc, cradle, pebble));
		context.waitTicks(5);
		context.takeScreenshot("phase6c-total-lunar-eclipse");
		int[] moonColor = skyColorAtTheCenter(closeUpScreenshot(context, "phase6c-total-lunar-eclipse-close-up"));
		double shaded = Eclipses.shadowOn(universe, pebble, clientTime(context)).hidden();
		OuterCraft.LOGGER.info("Pebble in Cradle's shadow from the {} face: {} shaded, looking {}", night.friendlyName(), shaded, Arrays.toString(moonColor));
		check(shaded > 0.9, "Pebble should still be in Cradle's shadow: " + shaded);
		check(moonColor[0] > 1.3 * moonColor[2] && moonColor[0] > 25, "Pebble should look dark red in Cradle's shadow: " + Arrays.toString(moonColor));

		// Leave the home face in daylight for whatever comes next.
		command(server, "execute as @p run oc tp cradle top");
		command(server, "execute as @p at @s run oc time until noon");
		settle(context, connection);
	}

	/**
	 * In totality, Endermen have gathered round, jaws open, all staring at the eclipse. Looking at one
	 * turns every head to the player; hitting one wakes it up; when totality ends the rest teleport
	 * away, leaving Ender Pearls.
	 */
	static void checkEclipseWatchers(ClientGameTestContext context, TestServerContext server, BodySpec cradle, CubeFace face, double totalTo) {
		OuterCraft.LOGGER.info("Watchers: {} ticks of totality left", totalTo - clientTime(context));
		int gathered = 0;

		for (int tick = 0; tick < 40 && gathered < 8; tick++) {
			gathered = server.computeOnServer(s -> watchers(s).size());
			context.waitTick();
		}

		Frame frame = cradle.frame(face);
		double[] staringAtTheStar = server.computeOnServer(s -> {
			Universe universe = Universe.layout();
			double t = UniverseClock.time(s.overworld());
			Vector3d star = new Vector3d(), eyes = new Vector3d();
			universe.relativeState(universe.star(), cradle, t, star, null);
			double worst = 1;

			for (Enderman watcher : watchers(s)) {
				frame.plotToSpace(eyes.set(watcher.getX(), watcher.getEyeY(), watcher.getZ()), t, eyes);
				Vector3d toStar = frame.directionFromSpace(new Vector3d(star).sub(eyes), t, new Vector3d()).normalize();
				Vec3 look = watcher.getLookAngle();
				worst = Math.min(worst, look.x * toStar.x + look.y * toStar.y + look.z * toStar.z);
				check(watcher.isNoAi(), "a Watcher should stand still");
			}

			return new double[] {watchers(s).size(), worst};
		});
		long creepy = context.computeOnClient(mc -> StreamSupport.stream(mc.level.entitiesForRendering().spliterator(), false)
				.filter(e -> e instanceof Enderman enderman && enderman.isCreepy() && e.distanceTo(mc.player) < 64).count());
		OuterCraft.LOGGER.info("Watchers: {} gathered, {} seen with open jaws, the one looking furthest off the star at {}", staringAtTheStar[0], creepy, staringAtTheStar[1]);
		check(staringAtTheStar[0] >= 8, "at least 8 Watchers should gather in totality: " + staringAtTheStar[0]);
		check(creepy >= staringAtTheStar[0], "every Watcher should have its jaw open: " + creepy);
		check(staringAtTheStar[1] > 0.95, "every Watcher should stare at the eclipse: " + staringAtTheStar[1]);

		// Look down at the ring (at a Watcher's feet, not its eyes), at one the player can see.
		double[] one = server.computeOnServer(s -> {
			ServerPlayer player = s.getPlayerList().getPlayers().get(0);
			Enderman watcher = watchers(s).stream().filter(player::hasLineOfSight).findFirst().orElse(watchers(s).get(0));
			return new double[] {watcher.getX(), watcher.getY(), watcher.getZ(), watcher.getEyeY(), player.hasLineOfSight(watcher) ? 1 : 0};
		});
		check(one[4] > 0, "the player should be able to see at least one Watcher");
		context.runOnClient(mc -> aim(mc, new Vec3(one[0], one[1], one[2]).subtract(mc.player.getEyePosition()).normalize()));
		context.waitTicks(3);
		context.takeScreenshot("phase6c2-watchers");

		// Look one in the eyes: they all turn to look back.
		context.runOnClient(mc -> aim(mc, new Vec3(one[0], one[3], one[2]).subtract(mc.player.getEyePosition()).normalize()));
		double atPlayer = -1;

		for (int tick = 0; tick < 80 && atPlayer < 0.9; tick++) {
			context.waitTick();
			atPlayer = server.computeOnServer(s -> {
				ServerPlayer player = s.getPlayerList().getPlayers().get(0);
				double worst = 1;

				for (Enderman watcher : watchers(s)) {
					Vec3 toPlayer = player.getEyePosition().subtract(watcher.getEyePosition()).normalize();
					worst = Math.min(worst, watcher.getLookAngle().dot(toPlayer));
				}

				return worst;
			});
		}

		OuterCraft.LOGGER.info("Watchers: after being looked at (noticed: {}), the one looking furthest off the player at {}", EclipseWatchers.noticed(), atPlayer);
		check(atPlayer > 0.9, "looked at, every Watcher should turn to look at the player: " + atPlayer);
		context.runOnClient(mc -> aim(mc, new Vec3(one[0], one[1] + 1.5, one[2]).subtract(mc.player.getEyePosition()).normalize()));
		context.waitTicks(3);
		context.takeScreenshot("phase6c2-watchers-looking-back");

		// Hit one: it wakes up, an ordinary angry Enderman (one that will not go for a player in creative, as ever).
		String woken = server.computeOnServer(s -> {
			ServerPlayer player = s.getPlayerList().getPlayers().get(0);
			Enderman watcher = watchers(s).get(0);
			watcher.hurtServer(s.overworld(), s.overworld().damageSources().playerAttack(player), 1);
			String state = (watcher.isNoAi() ? "still" : "awake") + (watcher.entityTags().contains(EclipseWatchers.TAG) ? " watcher" : "")
					+ (watcher.getLastHurtByMob() == player ? " after the player" : "");
			watcher.discard();
			return state;
		});
		check(woken.equals("awake after the player"), "a Watcher that is hit should fight back: " + woken);

		// When totality ends they all go, leaving pearls.
		double[] ring = server.computeOnServer(s -> {
			ServerPlayer player = s.getPlayerList().getPlayers().get(0);
			return new double[] {player.getX(), player.getY(), player.getZ()};
		});
		command(server, "oc time skip " + (long) Math.ceil(totalTo + 40 - clientTime(context)));
		context.waitTicks(25);
		int[] after = server.computeOnServer(s -> {
			AABB around = new AABB(ring[0] - 48, ring[1] - 64, ring[2] - 48, ring[0] + 48, ring[1] + 32, ring[2] + 48);
			int pearls = s.overworld().getEntitiesOfClass(ItemEntity.class, around, item -> item.getItem().is(Items.ENDER_PEARL))
					.size();
			return new int[] {watchers(s).size(), pearls, EclipseWatchers.rings()};
		});
		OuterCraft.LOGGER.info("Watchers: after totality {} left, {} Ender Pearls on the ground, {} rings", after[0], after[1], after[2]);
		check(after[0] == 0 && after[2] == 0, "every Watcher should be gone when totality ends: " + after[0]);
		check(after[1] >= 1, "the Watchers should leave Ender Pearls behind");
	}

	static List<Enderman> watchers(MinecraftServer server) {
		List<Enderman> found = new ArrayList<>();

		for (Entity entity : server.overworld().getAllEntities()) {
			if (entity instanceof Enderman enderman && entity.isAlive()
					&& entity.entityTags().contains(EclipseWatchers.TAG)) {
				found.add(enderman);
			}
		}

		return found;
	}

	/**
	 * Where the line from the star's middle through {@code by}'s middle crosses the level of a face
	 * that a point at {@code height} (the body's own axes) is at, at time t.
	 */
	static Vector3d shadowAxisAt(Universe universe, BodySpec by, BodySpec onto, double t, CubeFace face, Vector3d height) {
		Vector3d star = new Vector3d(), body = new Vector3d(), ground = new Vector3d();
		universe.stateOf(universe.star(), t, star, null);
		universe.stateOf(by, t, body, null);
		universe.stateOf(onto, t, ground, null);
		Vector3d direction = onto.spin().toBody(new Vector3d(body).sub(star).normalize(), t, new Vector3d());
		Vector3d origin = onto.spin().toBody(new Vector3d(body).sub(ground), t, new Vector3d());
		Vector3d n = new Vector3d(face.normalX(), face.normalY(), face.normalZ());
		double along = (height.dot(n) - origin.dot(n)) / direction.dot(n);
		return origin.fma(along, direction);
	}

	/** The average color of a small patch of a screenshot, at a share of its width and height. */
	static int[] colorAt(Path screenshot, double fx, double fy) {
		try {
			BufferedImage image = ImageIO.read(screenshot.toFile());
			int cx = (int) (image.getWidth() * fx), cy = (int) (image.getHeight() * fy), r = 0, g = 0, b = 0, n = 0;

			for (int dx = -3; dx <= 3; dx++) {
				for (int dy = -3; dy <= 3; dy++) {
					int rgb = image.getRGB(cx + dx, cy + dy);
					r += (rgb >> 16) & 0xFF;
					g += (rgb >> 8) & 0xFF;
					b += rgb & 0xFF;
					n++;
				}
			}

			return new int[] {r / n, g / n, b / n};
		} catch (IOException e) {
			throw new UncheckedIOException(e);
		}
	}

	/**
	 * Moves the system forward to the first moment when, from the middle of some face of Cradle, Pebble
	 * is well up in a day (or night) sky with the star and Pebble the given angle apart as seen from
	 * Cradle (0 Pebble beside the star, 180 opposite it, fully lit), then stands there looking at it.
	 */
	static void lookAtPebbleFromCradle(ClientGameTestContext context, TestServerContext server, TestServerConnection connection, boolean day,
			double minAngle, double maxAngle) {
		BodySpec cradle = Universe.layout().home(), pebble = Universe.layout().body(1);
		double now = clientTime(context);
		double[] found = null;

		// Up to a month and a bit: the angle comes round once a month, and Cradle turns every face toward Pebble each day.
		double month = SolarTime.dayLength(Universe.layout(), pebble);

		for (double wait = 0; wait < 1.2 * month && found == null; wait += 100) {
			// Both in Cradle's own, turning axes, as its faces see them.
			Vector3d sun = SolarTime.sunInBody(Universe.layout(), cradle, now + wait, new Vector3d());
			Vector3d moon = new Vector3d();
			Universe.layout().relativeState(pebble, cradle, now + wait, moon, null);
			cradle.spin().toBody(moon, now + wait, moon);
			double angle = Math.toDegrees(sun.angle(moon));

			if (angle < minAngle || angle > maxAngle) {
				continue;
			}

			for (CubeFace face : CubeFace.values()) {
				Vector3d n = new Vector3d(face.normalX(), face.normalY(), face.normalZ());
				double sunUp = sun.dot(n);
				double moonUp = new Vector3d(moon).fma(-cradle.halfWidth(), n).normalize().dot(n);

				if ((day ? sunUp > 0.3 : sunUp < -0.3) && moonUp > 0.25) {
					found = new double[] {wait, face.ordinal(), angle};
					break;
				}
			}
		}

		check(found != null, "no moment found to see Pebble " + minAngle + "-" + maxAngle + " degrees from the star in a " + (day ? "day" : "night") + " sky");
		CubeFace face = CubeFace.values()[(int) found[1]];
		OuterCraft.LOGGER.info("Looking at Pebble from Cradle's {} face in a {} sky, {} degrees from the star, after skipping {} ticks", face.friendlyName(), day ? "day" : "night",
				Math.round(found[2]), found[0]);

		if (found[0] >= 1) {
			command(server, "oc time skip " + (long) found[0]);
		}

		command(server, "execute as @p run oc tp cradle " + face.friendlyName());
		// Above the treetops, so that the sky is clear.
		server.runOnServer(OuterCraftClientGameTest::letPlayerHover);
		command(server, "execute as @p at @s run tp @s ~ ~30 ~");
		settle(context, connection);
		context.runOnClient(mc -> aimAtPebble(mc, cradle, pebble));
		context.waitTicks(10);
	}

	/** The time of day and the game's sky darkening (0 daylight to 11 night) at a place, as the server sees them. */
	static double[] localSky(TestServerContext server, double x, double y, double z) {
		return server.computeOnServer(s -> {
			ServerLevel level = s.overworld();
			Vec3 at = new Vec3(x, y, z);
			return new double[] {LocalDay.at(x, y, z, UniverseClock.time(level)),
					LocalSky.darkenAt(level, at)};
		});
	}

	/** Puts a bed on a cleared stone floor two blocks east of the player; returns its foot. */
	static BlockPos placeBed(TestServerContext server) {
		command(server, "execute as @p at @s run fill ~1 ~-1 ~-1 ~4 ~-1 ~1 minecraft:stone");
		command(server, "execute as @p at @s run fill ~1 ~ ~-1 ~4 ~2 ~1 minecraft:air");
		command(server, "execute as @p at @s run setblock ~2 ~ ~ minecraft:red_bed[facing=east,part=foot]");
		command(server, "execute as @p at @s run setblock ~3 ~ ~ minecraft:red_bed[facing=east,part=head]");
		return server.computeOnServer(s -> s.getPlayerList().getPlayers().get(0).blockPosition().offset(2, 0, 0));
	}

	/** Has the player get into the bed the way clicking it would; "asleep", or why not. */
	static String trySleeping(TestServerContext server, BlockPos foot) {
		return server.computeOnServer(s -> {
			ServerPlayer player = s.getPlayerList().getPlayers().get(0);
			ServerLevel level = s.overworld();
			BlockState state = level.getBlockState(foot);

			if (!(state.getBlock() instanceof AbstractBedBlock bed)) {
				return "no bed at " + foot + " but " + state;
			}

			return player.startSleepInBed(bed, state, bed.getBedRule(level, foot), foot).map(problem -> "refused: " + problem, unit -> "asleep");
		});
	}
}
