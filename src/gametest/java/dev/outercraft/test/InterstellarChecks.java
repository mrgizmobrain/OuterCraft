package dev.outercraft.test;

import java.awt.image.BufferedImage;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;

import javax.imageio.ImageIO;

import org.joml.Vector3d;
import org.joml.Vector3dc;
import org.joml.Vector3f;

import net.fabricmc.fabric.api.client.gametest.v1.context.ClientGameTestContext;
import net.fabricmc.fabric.api.client.gametest.v1.context.TestServerConnection;
import net.fabricmc.fabric.api.client.gametest.v1.context.TestServerContext;
import net.fabricmc.loader.api.FabricLoader;
import net.minecraft.client.Minecraft;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.EntityTypes;
import net.minecraft.world.entity.animal.pig.Pig;
import net.minecraft.world.level.entity.EntityTypeTest;
import net.minecraft.world.phys.Vec3;

import dev.outercraft.OuterCraft;
import dev.outercraft.client.ClientSystem;
import dev.outercraft.client.compat.iris.IrisSky;
import dev.outercraft.client.nether.BlackHoleLens;
import dev.outercraft.client.nether.BlackHoleRenderer;
import dev.outercraft.client.pack.ReverseThrustControl;
import dev.outercraft.client.render.ClientSky;
import dev.outercraft.client.render.DistantBodies;
import dev.outercraft.client.render.GalaxySky;
import dev.outercraft.client.render.InterstellarStars;
import dev.outercraft.environment.CloudShell;
import dev.outercraft.galaxy.Galaxy;
import dev.outercraft.galaxy.StarColor;
import dev.outercraft.item.ThrusterItem;
import dev.outercraft.universe.BodySpec;
import dev.outercraft.universe.Frame;
import dev.outercraft.universe.GalacticCenter;
import dev.outercraft.universe.Interstellar;
import dev.outercraft.universe.PlotLayout;
import dev.outercraft.universe.SystemGenerator;
import dev.outercraft.universe.Universe;
import dev.outercraft.universe.UniverseClock;

import static dev.outercraft.test.OuterCraftClientGameTest.*;

/** The galaxy, other systems, and travel between the stars. Sections of {@link OuterCraftClientGameTest}. */
final class InterstellarChecks {
	private InterstellarChecks() {
	}

	/**
	 * 7a: the galaxy in the sky. From Cradle's space, on the side facing the galaxy's core: the sky shows
	 * (nearly) every system in the catalog as a star (a cell of the sky holds a few; past that the fainter are
	 * left to the glow), and the Milky Way is bright toward the core and dark toward the galaxy's pole (unless
	 * the star is near one of them). Then the night sky from over Cradle's top face. Screenshots.
	 */
	static void checkGalaxySky(ClientGameTestContext context, TestServerContext server, TestServerConnection connection, Universe universe) {
		BodySpec cradle = universe.home();
		Galaxy galaxy = Galaxy.of(universe);
		check(galaxy != null, "the universe should have a galaxy");
		Frame frame = cradle.spaceFrame();
		Vector3d home = galaxy.home().position(new Vector3d());
		Vector3d core = galaxy.toSpace().transform(new Vector3d(home).negate().normalize(), new Vector3d());
		Vector3d pole = galaxy.north(new Vector3d());
		double t = clientTime(context);
		Vector3d from = frame.spaceToPlot(new Vector3d(core).mul(cradle.ceilingRadius() + 3000), t, new Vector3d());
		launch(server, from.x, from.y, from.z, 0, 0, 0);
		server.runOnServer(OuterCraftClientGameTest::letPlayerHover);
		context.waitFor(mc -> isIn(mc.player.getX(), mc.player.getY(), mc.player.getZ(), cradle.spaceFrame()), 100);
		context.waitFor(mc -> GalaxySky.starsPlaced > 0, 600);
		int placed = context.computeOnClient(mc -> GalaxySky.starsPlaced);
		int seen = context.computeOnClient(mc -> GalaxySky.systemsSeen);
		OuterCraft.LOGGER.info("The galaxy: {} systems, {} of the others shown as stars in the sky", seen, placed);
		check(seen == galaxy.systems().size(), "the client's galaxy should be the server's: " + seen + " systems, not " + galaxy.systems().size());
		// (Each cell of the sky keeps its 6 brightest; with 150,000 stars (Phase 7c.4), nearly all far off along the Milky
		// Way's band, the cells there are full, and the faintest, most of them, are left to its glow.)
		check(placed >= Math.min(0.75 * (seen - 1), 35_000), "the sky should show its cells' worth of other systems as stars: " + placed + " of " + (seen - 1));

		Vector3d sun = new Vector3d();
		universe.stateOf(cradle, clientTime(context), sun, null);
		sun.negate().normalize();
		double[] toCore = galaxyView(context, frame, core, "phase7a-galaxy-core-from-space");
		double[] toPole = galaxyView(context, frame, pole, "phase7a-galaxy-pole-from-space");
		double coreSun = Math.toDegrees(core.angle(sun)), poleSun = Math.toDegrees(pole.angle(sun));
		OuterCraft.LOGGER.info("  looking at the core: brightness {}; at the galaxy's pole: {} (the star {} and {} degrees from them)",
				Math.round(toCore[0] * 10) / 10.0, Math.round(toPole[0] * 10) / 10.0, Math.round(coreSun), Math.round(poleSun));

		if (coreSun > 40 && poleSun > 40) {
			check(toCore[0] > toPole[0] + 5 && toCore[0] > 2 * toPole[0], "the Milky Way's core should be bright and the galaxy's pole dark: " + toCore[0] + " against " + toPole[0]);
		}

		// Cradle's air from space: a thin shell, lit on the star's side and dark in Cradle's shadow (asked for on
		// 2026-12-08, when the whole of it glowed blue round the night side). Looking at Cradle from over its
		// night side and then over its day side, how bright it and its air are.
		double[] round = new double[2];

		for (int side = 0; side < 2; side++) {
			Vector3d out = new Vector3d(sun).mul(side == 0 ? -1 : 1);
			double at = clientTime(context);
			Vector3d place = frame.spaceToPlot(new Vector3d(out).mul(cradle.ceilingRadius() * 1.15), at, new Vector3d());
			launch(server, place.x, place.y, place.z, 0, 0, 0);
			server.runOnServer(OuterCraftClientGameTest::letPlayerHover);
			context.waitTicks(40);
			round[side] = middleBrightness(galaxyLook(context, frame, new Vector3d(out).negate(), side == 0 ? "phase7a-cradle-night-side-from-space" : "phase7a-cradle-day-side-from-space"))[0];
		}

		OuterCraft.LOGGER.info("  round Cradle from space: brightness {} over its night side, {} over its day side", Math.round(round[0] * 10) / 10.0, Math.round(round[1] * 10) / 10.0);
		// (A shader pack lights the night side's ground and clouds with its own moonlight, brighter than the game's.)
		boolean pack = FabricLoader.getInstance().isModLoaded("iris")
				&& context.computeOnClient(mc -> IrisSky.shaderPackInUse());
		check(round[0] < (pack ? 45 : 30) && round[1] > (pack ? 2 : 3) * round[0],
				"Cradle's air should be dark over its night side and lit over its day side: " + round[0] + " against " + round[1]);

		command(server, "execute as @p run oc tp cradle top");
		settle(context, connection);
		server.runOnServer(OuterCraftClientGameTest::letPlayerHover);
		command(server, "execute as @p at @s run tp @s ~ ~30 ~");
		command(server, "execute as @p at @s run oc time until midnight");
		context.waitTicks(20);
		context.runOnClient(mc -> {
			mc.player.setXRot(-70);
			mc.gui.hud.getChat().clearMessages(false);
		});
		context.waitTicks(10);
		context.takeScreenshot("phase7a-night-sky-over-cradle");

		// The sky from the ground at sunset, toward the star; and at noon going up, from a quarter of the clouds'
		// height to past the air's top (to space's black there), looking a little above the horizon.
		double cloudHeight = CloudShell.of(cradle).height();
		command(server, "execute as @p at @s run oc time until sunset");
		context.waitTicks(20);
		context.runOnClient(mc -> {
			Vector3f star = ClientSky.starDirection();

			if (star != null) {
				aim(mc, new Vec3(star.x, Math.max(star.y, 0.05), star.z));
			}

			mc.gui.hud.getChat().clearMessages(false);
		});
		context.waitTicks(10);
		context.takeScreenshot("phase7a-sunset-over-cradle");
		command(server, "execute as @p at @s run oc time until noon");

		for (double share : new double[] {0.25, 1, 1.5, 2.2}) {
			command(server, "execute as @p at @s run tp @s ~ " + Math.round(PlotLayout.SURFACE_Y + share * cloudHeight) + " ~");
			context.waitTicks(20);
			context.runOnClient(mc -> {
				mc.player.setXRot(-10);
				mc.gui.hud.getChat().clearMessages(false);
			});
			context.waitTicks(10);
			context.takeScreenshot("phase7a-noon-sky-at-" + Math.round(share * 100) + "-percent-of-the-clouds-height");
		}
	}

	/**
	 * Phase 7b: other stars' systems. Goes to a red dwarf's and to a hot star's ({@code /oc go}): the client is told
	 * the system and draws it (only it), its star in its color; ground is made on the planet arrived at, and it has
	 * gravity, day and night; past the system's edge nothing goes farther; a pig left there is still there after a
	 * trip home; and back home, everything is as it was.
	 */
	static void checkOtherSystems(ClientGameTestContext context, TestServerContext server, TestServerConnection connection, Universe universe) {
		Galaxy galaxy = Galaxy.of(universe);
		int room = galaxy.reachable();
		Vector3d home = galaxy.home().position(new Vector3d());
		Interstellar map = server.computeOnServer(s -> Interstellar.of(universe));
		List<Galaxy.StarSystem> near = galaxy.systems().subList(1, Math.min(room, galaxy.systems().size())).stream()
				.filter(s -> map.reachable(s.index())).sorted(Comparator.comparingDouble(s -> s.position(new Vector3d()).distance(home))).toList();
		Galaxy.StarSystem red = near.stream().filter(s -> s.kind() == Galaxy.Kind.RED_DWARF).findFirst().orElseThrow();
		Galaxy.StarSystem hot = near.stream().filter(s -> s.temperature() > 9000).findFirst().orElseThrow();
		command(server, "execute as @p run oc stars");

		for (Galaxy.StarSystem star : List.of(red, hot)) {
			String name = galaxy.name(star.index());
			String shot = "phase7b-" + (star == red ? "red-dwarf" : "hot-star") + "-" + name.toLowerCase(Locale.ROOT);
			command(server, "execute as @p run oc go " + name);
			Universe system = server.computeOnServer(s -> universe.systemFor(star.index()));
			BodySpec arrival = system.body(SystemGenerator.arrival(system));
			context.waitFor(mc -> ClientSystem.current().system() == star.index(), 200);
			settle(context, connection);
			waitToLand(context, server, 400);
			Frame frame = context.computeOnClient(mc -> Universe.layout().frameAt(mc.player.getX(), mc.player.getY(), mc.player.getZ()));
			check(frame != null && frame.isFace() && frame.body().equals(arrival), "the player should be on " + arrival.name() + " in " + name + "'s system, not " + frame);
			check(context.computeOnClient(mc -> ClientSystem.current().bodies().stream().allMatch(b -> b.system() == star.index())),
					"the client should draw only " + name + "'s bodies");
			Vector3f tint = StarColor.tint(system);
			check(star == red ? tint.x == 1 && tint.z < 0.7 : tint.z == 1 && tint.x < 0.9, name + "'s light should be " + (star == red ? "red" : "blue") + ": " + tint);
			OuterCraft.LOGGER.info("{} ({}, {} K, light {}): arrived on {} ({}, {} across), {} bodies, {} drawn", name, star.kind(), Math.round(star.temperature()), tint,
					arrival.name(), system.type(arrival), 2 * arrival.halfWidth(), system.bodies().size(), context.computeOnClient(mc -> DistantBodies.bodiesDrawn));

			// Gravity: dropped from a few blocks up, back on the ground.
			command(server, "execute as @p at @s run tp @s ~ ~6 ~");
			context.waitTicks(5);
			waitToLand(context, server, 200);

			// Day and night: the star up at noon and down at midnight, and drawn in its color from the ground at sunset.
			command(server, "execute as @p at @s run oc time until noon");
			context.waitTicks(20);
			Vector3f noon = context.computeOnClient(mc -> ClientSky.starDirection());
			command(server, "execute as @p at @s run oc time until midnight");
			context.waitTicks(20);
			Vector3f midnight = context.computeOnClient(mc -> ClientSky.starDirection());
			check(noon != null && midnight != null && noon.y > 0.3 && midnight.y < -0.3, "the star should be up at noon and down at midnight on " + arrival.name() + ": " + noon + ", " + midnight);
			context.runOnClient(mc -> {
				mc.player.setXRot(-70);
				mc.gui.hud.getChat().clearMessages(false);
			});
			context.waitTicks(10);
			context.takeScreenshot(shot + "-night-sky");
			command(server, "execute as @p at @s run oc time until sunset");
			context.waitTicks(20);
			context.runOnClient(mc -> {
				Vector3f sun = ClientSky.starDirection();

				if (sun != null) {
					aim(mc, new Vec3(sun.x, Math.max(sun.y, 0.05), sun.z));
				}

				mc.gui.hud.getChat().clearMessages(false);
			});
			context.waitTicks(10);
			context.takeScreenshot(shot + "-sunset");

			// From space, the star and the planet arrived at.
			BodySpec sun = system.star();
			double t = clientTime(context);
			Vector3d planet = new Vector3d();
			system.relativeState(arrival, sun, t, planet, null);
			Vector3d out = new Vector3d(planet).normalize();
			Vector3d place = sun.spaceFrame().spaceToPlot(new Vector3d(planet).fma(-arrival.ceilingRadius() * 4.0, out), t, new Vector3d());
			launch(server, place.x, place.y, place.z, 0, 0, 0);
			server.runOnServer(OuterCraftClientGameTest::letPlayerHover);
			context.waitTicks(40);
			galaxyLook(context, sun.spaceFrame(), new Vector3d(out).negate(), shot + "-star-from-space");
			galaxyLook(context, sun.spaceFrame(), out, shot + "-planet-from-space");
		}

		// The edge: anything but a player on their own (who goes on out, see the interstellar section) is held in.
		Universe system = server.computeOnServer(s -> universe.systemFor(hot.index()));
		checkEdgeHolds(context, server, system.star());

		// A pig left on the red dwarf's planet is still there after a trip home.
		command(server, "execute as @p run oc go " + galaxy.name(red.index()));
		settle(context, connection);
		waitToLand(context, server, 400);
		command(server, "execute as @p at @s run summon pig ~2 ~ ~ {Tags:[\"oc_systems_pig\"],PersistenceRequired:1b}");
		context.waitTicks(5);
		command(server, "execute as @p run oc go home");
		context.waitFor(mc -> ClientSystem.current().isHome(), 200);
		settle(context, connection);
		waitToLand(context, server, 400);
		BodySpec cradle = universe.home();
		Frame back = context.computeOnClient(mc -> Universe.layout().frameAt(mc.player.getX(), mc.player.getY(), mc.player.getZ()));
		check(back != null && back.isFace() && back.body().equals(cradle), "/oc go home should land on Cradle, not " + back);
		check(context.computeOnClient(mc -> ClientSystem.current().bodies().equals(universe.bodies())), "back home, the client should draw home's bodies");
		context.runOnClient(mc -> {
			mc.player.setXRot(-20);
			mc.gui.hud.getChat().clearMessages(false);
		});
		context.waitTicks(40);
		context.takeScreenshot("phase7b-back-home-on-cradle");
		command(server, "execute as @p run oc go " + galaxy.name(red.index()));
		settle(context, connection);
		waitToLand(context, server, 400);
		context.waitTicks(40);
		int pigs = server.computeOnServer(s -> s.overworld().getEntities(EntityTypeTest.forClass(Pig.class),
				p -> p.entityTags().contains("oc_systems_pig")).size());
		check(pigs == 1, "the pig left on " + galaxy.name(red.index()) + "'s planet should still be there: " + pigs);
		command(server, "kill @e[tag=oc_systems_pig]");
		command(server, "execute as @p run oc go home");
		context.waitFor(mc -> ClientSystem.current().isHome(), 200);
		settle(context, connection);
	}

	/**
	 * Phases 7c to 7c.3: between the stars, one full-size space with the systems in it, each star's space its sphere
	 * there. Just inside home's edge and just outside it, Lantern looks the same; out past the edge one goes on just as
	 * one was, the way one was going, at the same speed, and coasts on with nothing slowing one down; far below the world's
	 * blocks out there nothing is hurt for being under the world; the stars in the sky glide as one goes, never far from
	 * where they were worked out; a Thruster pushes ahead and, fired in reverse with attack, back, burning fuel both ways;
	 * the readout names the star in one's sights; a fast flight to a neighbor keeps the server and the frames up with no
	 * chunks made, and coming in keeps one's speed and the star's look; and anything but a player is still held at an edge.
	 */
	static void checkInterstellar(ClientGameTestContext context, TestServerContext server, TestServerConnection connection, Universe universe) {
		Interstellar map = server.computeOnServer(s -> Interstellar.of(universe));
		BodySpec lantern = universe.star();
		double edge = Universe.layout().geometry().spaceRadius();
		Vector3d outward = new Vector3d(0.6, 0.2, -0.77).normalize();
		Vec3 back = new Vec3(-outward.x, -outward.y, -outward.z);
		Vec3 ahead = new Vec3(outward.x, outward.y, outward.z);
		Vector3d place = map.place(0, new Vector3d());

		// Near Lantern, 4 of its half-widths from its middle, its ground coming out from behind its shine (2026-12-19).
		Vector3d near = lantern.spaceTransform().bodyToPlot(new Vector3d(outward).mul(4 * lantern.halfWidth()), new Vector3d());
		launch(server, near.x, near.y, near.z, 0, 0, 0);
		context.waitTicks(40);
		context.runOnClient(mc -> aim(mc, back));
		context.waitTicks(5);
		float nearShine = context.computeOnClient(mc -> DistantBodies.starShine);
		context.takeScreenshot("phase8-lantern-near-shine");

		// Just inside the edge, at rest, looking back at Lantern.
		Vector3d inside = lantern.spaceTransform().bodyToPlot(new Vector3d(outward).mul(edge - 12), new Vector3d());
		launch(server, inside.x, inside.y, inside.z, 0, 0, 0);
		context.waitTicks(3);
		context.runOnClient(mc -> {
			aim(mc, back);
			mc.gui.hud.getChat().clearMessages(false);
		});
		context.waitFor(mc -> GalaxySky.starsPlaced > 0, 600);
		context.waitTicks(20);
		context.runOnClient(mc -> aim(mc, back));
		context.waitTicks(3);
		double insideAngle = context.computeOnClient(mc -> DistantBodies.STAR_SIZES.getOrDefault(0, 0.0));
		float farShine = context.computeOnClient(mc -> DistantBodies.starShine);
		context.takeScreenshot("phase7c-lantern-just-inside");
		OuterCraft.LOGGER.info("Lantern's shine over its ground: {} from 4 half-widths off, {} from the system's edge", nearShine, farShine);
		check(nearShine > 0.05f && nearShine < 0.95f, "near a star its ground should be coming out from behind its shine: " + nearShine);
		check(farShine > 0.999f, "from afar a star's shine should hide its ground: " + farShine);

		// Drifting outward at 3 blocks a tick, still looking back: out, just past the edge, as fast and the same way.
		launch(server, inside.x, inside.y, inside.z, outward.x * 3, outward.y * 3, outward.z * 3);
		context.waitTick();
		context.runOnClient(mc -> aim(mc, back));
		context.waitFor(mc -> ClientSystem.interstellar(), 100);
		context.waitTicks(2);
		double outsideAngle = context.computeOnClient(mc -> DistantBodies.STAR_SIZES.getOrDefault(0, 0.0));
		int systems = context.computeOnClient(mc -> DistantBodies.systemsDrawn);
		context.takeScreenshot("phase7c-lantern-just-outside");
		Vector3d at = context.computeOnClient(mc -> new Vector3d(mc.player.getX(), mc.player.getY(), mc.player.getZ()));
		Vec3 velocity = context.computeOnClient(mc -> mc.player.getDeltaMovement());
		Vector3d away = new Vector3d(at).sub(place);
		String readout = context.computeOnClient(mc -> InterstellarStars.readout);
		OuterCraft.LOGGER.info("Out of home's system: {} blocks from Lantern's place ({} degrees off the way out), {} blocks a tick; Lantern {} radians across inside, {} outside; {} systems drawn; \"{}\"",
				Math.round(away.length() * 100) / 100.0, Math.round(Math.toDegrees(away.angle(outward)) * 100) / 100.0, velocity.length(), insideAngle, outsideAngle, systems, readout);
		check(away.length() > edge && away.length() < edge + 30 && away.angle(outward) < Math.toRadians(0.1),
				"leaving home's system should come out just past Lantern's edge, the way one left: " + away.length() + " blocks, " + Math.toDegrees(away.angle(outward)) + " degrees off");
		check(Math.abs(velocity.length() - 3) < 0.01 && velocity.normalize().dot(ahead) > 0.9999, "leaving should keep one's speed and heading: " + velocity);
		check(insideAngle > 0 && Math.abs(outsideAngle / insideAngle - 1) < 0.03, "Lantern should look the same just inside and just outside: " + insideAngle + " and " + outsideAngle);
		check(systems >= 1, "out there, Lantern's system should be drawn");
		check(readout.startsWith(map.galaxy().name(0) + ","), "the readout should name Lantern, in one's sights: " + readout);
		check(server.computeOnServer(s -> {
			ServerPlayer player = s.getPlayerList().getPlayers().get(0);
			return Interstellar.isIn(player.getX(), player.getY(), player.getZ()) && map.within(player.getX(), player.getY(), player.getZ()) < 0;
		}), "the server should have the player out between the stars too");

		// Coasting: nothing out there speeds one up or slows one down.
		context.waitTicks(40);
		double coasting = context.computeOnClient(mc -> mc.player.getDeltaMovement().length());
		check(Math.abs(coasting - 3) < 1e-3, "out there one should coast on at the same speed: " + coasting);

		// The stars glide as one goes: at 500 blocks a tick, none shifts far from where it was worked out, and they are worked out again as one goes.
		Vector3d coastFrom = context.computeOnClient(mc -> new Vector3d(mc.player.getX(), mc.player.getY(), mc.player.getZ()));
		launch(server, coastFrom.x, coastFrom.y, coastFrom.z, outward.x * 500, outward.y * 500, outward.z * 500);
		context.waitTicks(5);
		context.runOnClient(mc -> mc.gui.hud.getChat().clearMessages(false));
		context.runOnClient(mc -> {
			GalaxySky.mostShift = 0;
			GalaxySky.bakes = 0;
			aim(mc, ahead);
		});
		context.waitTicks(60);
		double mostShift = context.computeOnClient(mc -> GalaxySky.mostShift);
		int bakes = context.computeOnClient(mc -> GalaxySky.bakes);
		OuterCraft.LOGGER.info("  at 500 blocks a tick for 3 seconds: the stars worked out {} times, none shifted more than {} radians between", bakes, mostShift);
		check(bakes >= 3 && mostShift > 0 && mostShift < 0.006, "the stars should glide, worked out again before any is a cell off: " + bakes + " times, " + mostShift + " radians");

		// Far below the world's blocks between the stars (Phase 7c.3: the whole height is space there), nothing hurts; out past the
		// galaxy's black hole's pull (2,000,000 blocks since 7f.1), nothing pulls either.
		Vector3d stopAt = context.computeOnClient(mc -> new Vector3d(mc.player.getX(), mc.player.getY(), mc.player.getZ()));
		check(map.within(-1_600_000, -50_000, -1_600_000) < 0, "no star's sphere should be so near the world's blocks");
		launch(server, -1_600_000, -50_000, -1_600_000, 0, 0, 0);
		command(server, "gamemode survival @p");
		context.waitTicks(10);
		float healthBefore = server.computeOnServer(s -> s.getPlayerList().getPlayers().get(0).getHealth());
		context.waitTicks(60);
		float healthAfter = server.computeOnServer(s -> s.getPlayerList().getPlayers().get(0).getHealth());
		double belowAt = server.computeOnServer(s -> s.getPlayerList().getPlayers().get(0).getY());
		command(server, "gamemode creative @p");
		OuterCraft.LOGGER.info("  50,000 blocks below the world between the stars: health {} then {}, at y {}", healthBefore, healthAfter, belowAt);
		check(healthAfter >= healthBefore && Math.abs(belowAt + 50_000) < 2, "far below the world between the stars, nothing should hurt or pull: " + healthBefore + " then "
				+ healthAfter + " at y " + belowAt);

		// A Thruster pushes ahead, and with attack held, back; both burn fuel.
		launch(server, stopAt.x, stopAt.y, stopAt.z, 0, 0, 0);
		command(server, "gamemode survival @p");
		server.runOnServer(s -> s.getPlayerList().getPlayers().get(0).setItemInHand(InteractionHand.MAIN_HAND, ThrusterItem.full(4)));
		context.waitTicks(10);
		context.runOnClient(mc -> aim(mc, ahead));
		context.getInput().holdKey(options -> options.keyUse);
		context.waitTicks(40);
		context.getInput().releaseKey(options -> options.keyUse);
		context.waitTicks(2);
		double pushed = context.computeOnClient(mc -> mc.player.getDeltaMovement().dot(ahead));
		context.getInput().holdKey(options -> options.keyAttack);
		context.waitTicks(20);
		boolean reversed = context.computeOnClient(mc -> ReverseThrustControl.firing);
		context.getInput().releaseKey(options -> options.keyAttack);
		context.waitTicks(5);
		double slowed = context.computeOnClient(mc -> mc.player.getDeltaMovement().dot(ahead));
		int fuelLeft = server.computeOnServer(s -> ThrusterItem.fuel(s.getPlayerList().getPlayers().get(0).getMainHandItem()));
		int burned = ThrusterItem.capacity(4) - fuelLeft;
		command(server, "gamemode creative @p");
		OuterCraft.LOGGER.info("  a tier IV Thruster: {} blocks a tick after 2 seconds ahead, {} after 1 second in reverse; {} ticks of fuel burned", pushed, slowed, burned);
		double push = ThrusterItem.thrust(4);
		check(Math.abs(pushed - push * 40) < 4 * push, "two seconds of a tier IV Thruster should make " + push * 40 + " blocks a tick: " + pushed);
		check(reversed && Math.abs(pushed - slowed - push * 20) < 3 * push, "a second in reverse should take " + push * 20 + " blocks a tick off: " + pushed + " then " + slowed);
		check(burned >= 55 && burned <= 66, "both ways should burn fuel, a tick a tick: " + burned);

		// The galaxy's core from between the stars.
		Vector3d core = map.galaxy().toSpace().transform(map.galaxy().home().position(new Vector3d()).negate().normalize(), new Vector3d());
		context.runOnClient(mc -> aim(mc, new Vec3(core.x, core.y, core.z)));
		context.waitTicks(3);
		context.takeScreenshot("phase7c-galaxy-core-from-between-the-stars");

		// To the nearest neighbor, fast: some 25 seconds' flight at a steady speed, aimed at it.
		int neighbor = -1;
		double nearest = Double.POSITIVE_INFINITY;

		for (int i = 1; i < map.count(); i++) {
			double d = map.place(i, new Vector3d()).distance(place);

			if (map.reachable(i) && d < nearest) {
				nearest = d;
				neighbor = i;
			}
		}

		int n = neighbor;
		String name = map.galaxy().name(n);
		Vector3d there = map.place(n, new Vector3d());
		Vector3d start = context.computeOnClient(mc -> new Vector3d(mc.player.getX(), mc.player.getY(), mc.player.getZ()));
		Vector3d toThere = new Vector3d(there).sub(start);
		double speed = (toThere.length() - edge) / 500;
		toThere.normalize();
		launch(server, start.x, start.y, start.z, toThere.x * speed, toThere.y * speed, toThere.z * speed);
		context.waitTick();
		context.runOnClient(mc -> aim(mc, new Vec3(toThere.x, toThere.y, toThere.z)));
		int chunksBefore = server.computeOnServer(s -> s.overworld().getChunkSource().getLoadedChunksCount());
		long started = System.nanoTime();
		int ticks = 0;
		boolean approached = false;
		double lastOutAngle = 0, lastOutDistance = 0;

		while (ticks < 800 && !context.computeOnClient(mc -> !ClientSystem.interstellar() && ClientSystem.current().system() == n)) {
			double[] state = context.computeOnClient(mc -> new double[] {there.distance(mc.player.getX(), mc.player.getY(), mc.player.getZ()),
					DistantBodies.STAR_SIZES.getOrDefault(n, 0.0)});

			if (!approached && state[0] < 2 * edge) {
				approached = true;
				context.takeScreenshot("phase7c-" + name.toLowerCase(Locale.ROOT) + "-approaching");
			}

			lastOutDistance = state[0];
			lastOutAngle = state[1];
			context.waitTick();
			ticks++;
		}

		double millisPerTick = (System.nanoTime() - started) / 1e6 / Math.max(ticks, 1);
		double serverTick = server.computeOnServer(s -> s.getAverageTickTimeNanos() / 1e6);
		int chunksAfter = server.computeOnServer(s -> s.overworld().getChunkSource().getLoadedChunksCount());
		double inAngle = context.computeOnClient(mc -> DistantBodies.STAR_SIZES.getOrDefault(n, 0.0));
		double inSpeed = context.computeOnClient(mc -> mc.player.getDeltaMovement().length());
		Universe system = server.computeOnServer(s -> universe.systemFor(n));
		BodySpec star = system.star();
		double inAt = context.computeOnClient(mc -> star.spaceTransform().plotToBody(new Vector3d(mc.player.getX(), mc.player.getY(), mc.player.getZ()), new Vector3d())
				.length());
		// Stopped there, to look about.
		Vector3d arrived = context.computeOnClient(mc -> new Vector3d(mc.player.getX(), mc.player.getY(), mc.player.getZ()));
		launch(server, arrived.x, arrived.y, arrived.z, 0, 0, 0);
		boolean serverAgrees = false;

		for (int i = 0; i < 20 && !serverAgrees; i++) {
			context.waitTick();
			serverAgrees = server.computeOnServer(s -> {
				ServerPlayer player = s.getPlayerList().getPlayers().get(0);
				return map.within(player.getX(), player.getY(), player.getZ()) == n
						&& star.spaceTransform().plotToBody(new Vector3d(player.getX(), player.getY(), player.getZ()), new Vector3d()).length() < edge;
			});
		}

		check(serverAgrees, "the server should have the player in " + name + "'s system too");
		// The star's size goes as one over the distance: out at lastOutDistance, in at inAt.
		double expected = lastOutAngle * lastOutDistance / inAt;
		OuterCraft.LOGGER.info("Flew to {} ({} blocks off) at {} blocks a tick in {} ticks, {} ms a tick (the server {} ms), chunks loaded {} then {}; in {} blocks from {} (edge {}) at {} blocks a tick, drawn {} radians across, expected {}",
				name, Math.round(nearest), Math.round(speed), ticks, Math.round(millisPerTick), Math.round(serverTick * 10) / 10.0, chunksBefore, chunksAfter, Math.round(inAt),
				star.name(), Math.round(edge), Math.round(inSpeed * 100) / 100.0, inAngle, expected);
		check(ticks < 600, "flying to " + name + " should take some 25 seconds: " + ticks + " ticks");
		check(inAt < edge && inAt > edge - 2 * speed - 10, "coming in should be just inside " + name + "'s edge: " + inAt);
		check(Math.abs(inSpeed / speed - 1) < 0.01, "coming in should keep one's speed: " + inSpeed + " against " + speed);
		check(Math.abs(inAngle / expected - 1) < 0.05, name + "'s star should look the same coming in as just before: " + inAngle + " against " + expected);
		check(millisPerTick < 80, "the frames should keep up flying between the stars: " + millisPerTick + " ms a tick");
		check(serverTick < 50, "the server should keep up flying between the stars: " + serverTick + " ms a tick");
		check(chunksAfter <= chunksBefore + 64, "flying between the stars should not make chunks on the way: " + chunksBefore + " then " + chunksAfter);
		server.runOnServer(OuterCraftClientGameTest::letPlayerHover);
		context.runOnClient(mc -> {
			Vector3d toStar = star.spaceTransform().bodyToPlot(new Vector3d(), new Vector3d()).sub(mc.player.getX(), mc.player.getY(), mc.player.getZ());
			aim(mc, new Vec3(toStar.x, toStar.y, toStar.z).normalize());
			mc.gui.hud.getChat().clearMessages(false);
		});
		context.waitTicks(20);
		context.takeScreenshot("phase7c-into-" + name.toLowerCase(Locale.ROOT));

		// Anything but a player is still held at the edge.
		checkEdgeHolds(context, server, star);
		checkNeighborsSteady(context, server, connection, map);
		checkGalacticCenter(context, server, map);
		command(server, "execute as @p run oc go home");
		context.waitFor(mc -> ClientSystem.current().isHome() && !ClientSystem.interstellar(), 300);
		settle(context, connection);
	}

	/**
	 * The black hole at the galaxy's center between the stars (Phase 7e), at the world's middle (Phase 7c.4): drawn from
	 * out there, its light bent; near it time runs slower, so one moves that much slower; and past its horizon one dies.
	 */
	static void checkGalacticCenter(ClientGameTestContext context, TestServerContext server, Interstellar map) {
		Vector3dc hole = map.blackHole();
		Vector3d out = map.place(0, new Vector3d()).sub(hole).normalize();
		Vec3 toward = new Vec3(-out.x, -out.y, -out.z);
		List<String> seen = new ArrayList<>();

		for (double off : new double[] {2_000_000, 400_000, 40_000}) {
			double rho = off;
			launch(server, hole.x() + out.x * rho, hole.y() + out.y * rho - 0.9, hole.z() + out.z * rho, 0, 0, 0);
			context.waitFor(mc -> ClientSystem.interstellar() && Math.abs(BlackHoleRenderer.distance - off) < off * 0.01, 200);
			context.runOnClient(mc -> aim(mc, toward));
			context.waitTicks(30);
			context.runOnClient(mc -> aim(mc, toward));
			context.waitTicks(3);
			String line = context.computeOnClient(mc -> String.format(Locale.ROOT, "%.0f as seen: drawn %s, bent %s (Einstein radius %.4f), sky %.1f parsecs from the galaxy's center, \"%s\"", off,
					BlackHoleRenderer.drawnLastFrame, BlackHoleLens.bentLastFrame, BlackHoleLens.einsteinRadius,
					ClientSystem.inGalaxy(mc.gameRenderer.mainCamera().position(), new Vector3d()).length(), InterstellarStars.readout));
			seen.add(line);
			context.takeScreenshot("phase7e-galactic-center-" + (long) off);
		}

		// Time runs slower: 200,000 blocks off, moving 50 blocks a tick, one goes only time's share of that.
		double rho = 200_000, shrink = GalacticCenter.timeRate(rho);
		launch(server, hole.x() + out.x * rho, hole.y() + out.y * rho - 0.9, hole.z() + out.z * rho, toward.x * 50, toward.y * 50, toward.z * 50);
		context.waitTicks(5);
		Vector3d from = context.computeOnClient(mc -> new Vector3d(mc.player.getX(), mc.player.getY(), mc.player.getZ()));
		context.waitTicks(40);
		Vector3d to = context.computeOnClient(mc -> new Vector3d(mc.player.getX(), mc.player.getY(), mc.player.getZ()));
		double speed = context.computeOnClient(mc -> mc.player.getDeltaMovement().length());
		// Pulled in all the while (the pull too only time's share a tick), so a little faster each tick.
		double gain = GalacticCenter.pull(rho) * shrink;
		double went = to.distance(from), expected = shrink * (50 * 40 + gain * 40 * 40 / 2), expectedSpeed = 50 + gain * 45;

		// Within its horizon (asked for on 2026-12-17): the view goes on, bent; looking in, its singularity; looking out,
		// the universe behind. One falls on in, and dies at its singularity.
		double within = GalacticCenter.HORIZON * 0.7;
		launch(server, hole.x() + out.x * within, hole.y() + out.y * within - 0.9, hole.z() + out.z * within, 0, 0, 0);
		context.waitFor(mc -> ClientSystem.interstellar() && BlackHoleRenderer.distance < GalacticCenter.HORIZON, 200);
		context.runOnClient(mc -> aim(mc, toward));
		context.waitTicks(2);
		boolean bentWithin = context.computeOnClient(mc -> BlackHoleLens.bentLastFrame);
		double seenFrom = context.computeOnClient(mc -> BlackHoleRenderer.distance);
		context.takeScreenshot("phase7e2-within-looking-in");
		context.runOnClient(mc -> aim(mc, toward.reverse()));
		context.waitTicks(2);
		context.takeScreenshot("phase7e2-within-looking-out");
		int fell = -1;

		for (int t = 0; t < 400; t += 5) {
			context.waitTicks(5);

			if (server.computeOnServer(s -> s.getPlayerList().getPlayers().get(0).isDeadOrDying())) {
				fell = t;
				break;
			}
		}

		OuterCraft.LOGGER.info("Within the galaxy's black hole's horizon, {} blocks from its middle: bent {}; fell to its singularity in {} ticks", Math.round(seenFrom), bentWithin, fell);
		check(bentWithin, "within its horizon, its light should still be bent");
		check(fell > 0, "within its horizon, one should fall on in to its singularity and die there, not at once: " + fell);
		context.runOnClient(mc -> mc.player.respawn());
		context.waitTicks(40);

		// Near its singularity, its tesseract filling the view.
		double deep = GalacticCenter.HORIZON * 0.2;
		launch(server, hole.x() + out.x * deep, hole.y() + out.y * deep - 0.9, hole.z() + out.z * deep, 0, 0, 0);
		context.waitFor(mc -> ClientSystem.interstellar() && BlackHoleRenderer.distance < deep * 1.2, 200);
		context.runOnClient(mc -> {
			aim(mc, toward);
			mc.gui.hud.getChat().clearMessages(false);
		});
		context.waitTicks(2);
		context.takeScreenshot("phase7e2-near-the-singularity");
		context.waitTicks(40);

		if (server.computeOnServer(s -> s.getPlayerList().getPlayers().get(0).isDeadOrDying())) {
			context.runOnClient(mc -> mc.player.respawn());
			context.waitTicks(40);
		}

		// Let go just past its horizon, in survival: pulled in and killed.
		command(server, "gamemode survival @p");
		double near = GalacticCenter.HORIZON + 2500;
		launch(server, hole.x() + out.x * near, hole.y() + out.y * near - 0.9, hole.z() + out.z * near, 0, 0, 0);
		int dead = -1;

		for (int t = 0; t < 1200; t += 10) {
			context.waitTicks(10);

			if (server.computeOnServer(s -> s.getPlayerList().getPlayers().get(0).isDeadOrDying())) {
				dead = t;
				break;
			}
		}

		String killedBy = server.computeOnServer(s -> {
			ServerPlayer player = s.getPlayerList().getPlayers().get(0);
			return player.getLastDamageSource() == null ? "nothing" : player.getLastDamageSource().getMsgId();
		});
		OuterCraft.LOGGER.info("The galaxy's black hole at {}: {}; time running at {} 200,000 off, went {} blocks in 40 ticks at 50 a tick (expected {}), still {} a tick; let go {} off, dead after {} ticks by {}",
				hole, seen, shrink, went, expected, speed, GalacticCenter.HORIZON + 2500, dead, killedBy);
		check(seen.stream().allMatch(line -> line.contains("drawn true")), "the galaxy's black hole should be drawn from out there: " + seen);
		check(seen.get(2).contains("bent true"), "near it, its light should be bent: " + seen.get(2));
		check(seen.stream().allMatch(line -> line.contains("The black hole at the galaxy's center")), "the readout should name the black hole: " + seen);
		double skyNear = Double.parseDouble(seen.get(2).replaceAll(".*sky ([0-9.]+) parsecs.*", "$1"));
		check(skyNear < 60, "near it, the sky should be seen from near the galaxy's center: " + seen.get(2));
		check(Math.abs(went / expected - 1) < 0.05 && Math.abs(speed / expectedSpeed - 1) < 0.05, "near it one should move only time's share of one's speed: went " + went + ", expected " + expected
				+ ", speed " + speed + ", expected " + expectedSpeed);
		check(dead >= 0 && killedBy.equals("outercraft.black_hole"), "the galaxy's black hole should kill at its singularity: dead after " + dead + " ticks by " + killedBy);
		context.runOnClient(mc -> mc.player.respawn());
		context.waitTicks(40);
		command(server, "gamemode creative @p");
	}

	/**
	 * A neighboring system seen from inside another (Phase 7c.3) is where it really is in the sky: from a planet's face and
	 * from its space alike (asked for on 2026-12-10: going over a face's edge or up into space moved it across the sky).
	 */
	static void checkNeighborsSteady(ClientGameTestContext context, TestServerContext server, TestServerConnection connection,
			Interstellar map) {
		// Two systems near enough that each is drawn from the other.
		int from = -1, to = -1;
		double reach = 3.5 * map.edge();

		for (int i = 1; i < map.count() && from < 0; i++) {
			Vector3d p = map.place(i);
			int self = i;
			int[] found = {-1};
			map.near(p.x, p.y, p.z, reach, j -> {
				if (j != self && j != 0 && found[0] < 0 && map.place(j).distance(p) < reach) {
					found[0] = j;
				}
			});

			if (found[0] >= 0) {
				from = i;
				to = found[0];
			}
		}

		check(from > 0, "some two systems should be near enough to see each other");
		int a = from, b = to;
		String name = map.galaxy().name(a), other = map.galaxy().name(b);
		command(server, "execute as @p run oc go " + name);
		settle(context, connection);
		waitToLand(context, server, 400);
		context.waitFor(mc -> ClientSystem.current().system() == a && Universe.layout().known(b) != null, 200);
		context.waitTicks(20);
		double onFace = neighborOffBy(context, map, b, "phase7c3-" + other.toLowerCase(Locale.ROOT) + "-from-the-ground");
		Universe system = server.computeOnServer(s -> Universe.layout().systemFor(a));
		BodySpec planet = context.computeOnClient(mc -> ClientSystem.current().frameAt(mc.player.getX(), mc.player.getY(), mc.player.getZ()).body());
		Vector3d up = planet.spaceTransform().bodyToPlot(new Vector3d(0, planet.ceilingRadius() + 300, 0), new Vector3d());
		launch(server, up.x, up.y, up.z, 0, 0, 0);
		server.runOnServer(OuterCraftClientGameTest::letPlayerHover);
		context.waitFor(mc -> isIn(mc.player.getX(), mc.player.getY(), mc.player.getZ(), planet.spaceFrame()), 200);
		context.waitTicks(20);
		double inSpace = neighborOffBy(context, map, b, "phase7c3-" + other.toLowerCase(Locale.ROOT) + "-from-space");
		OuterCraft.LOGGER.info("  {} seen from {}'s {} ({} blocks apart): drawn {} radians off from the ground, {} from space", other, name, planet.name(),
				Math.round(map.place(a).distance(map.place(b))), onFace, inSpace);
		check(onFace < 0.01 && inSpace < 0.01, other + " should be drawn where it is, from the ground and from space: " + onFace + " and " + inSpace + " radians off");
		check(system != null, name + "'s system should exist");
	}

	/** How far (radians) from where it is a system's star was last drawn, seen from the camera; looking at it, with a screenshot. */
	static double neighborOffBy(ClientGameTestContext context, Interstellar map, int system, String screenshot) {
		Vector3d look = context.computeOnClient(mc -> expectedNeighbor(mc, map, system));
		context.runOnClient(mc -> {
			aim(mc, new Vec3(look.x, look.y, look.z));
			mc.gui.hud.getChat().clearMessages(false);
		});
		context.waitTicks(5);
		context.runOnClient(mc -> DistantBodies.REMOTE_STARS.clear());
		context.waitTicks(3);
		context.takeScreenshot(screenshot);
		return context.computeOnClient(mc -> {
			Vector3d drawn = DistantBodies.REMOTE_STARS.get(system);
			return drawn == null ? Double.POSITIVE_INFINITY : drawn.angle(expectedNeighbor(mc, map, system));
		});
	}

	/** Which way a system's star is from the camera, in the camera's map's axes. */
	static Vector3d expectedNeighbor(Minecraft mc, Interstellar map, int system) {
		Vec3 camera = mc.gameRenderer.mainCamera().position();
		Vector3d eye = ClientSystem.betweenStars(camera, new Vector3d());
		Frame frame = ClientSystem.current().frameAt(camera.x, camera.y, camera.z);
		double t = UniverseClock.time(mc.level) + mc.getDeltaTracker().getGameTimeDeltaPartialTick(true);
		Vector3d toward = map.place(system).sub(eye).normalize();
		return frame.directionFromSpace(toward, t, new Vector3d());
	}

	/** Something thrown outward past a system's edge, at 30 blocks a second, is held at it (Phase 7b; players go on out from 7c). */
	static void checkEdgeHolds(ClientGameTestContext context, TestServerContext server, BodySpec sun) {
		double edge = Universe.layout().geometry().spaceRadius();
		Vector3d near = sun.spaceTransform().bodyToPlot(new Vector3d(edge - 60, 0, 0), new Vector3d());
		Vector3d beyond = sun.spaceTransform().bodyToPlot(new Vector3d(edge + 20, 0, 0), new Vector3d());
		launch(server, near.x, near.y, near.z, 0, 0, 0);
		server.runOnServer(OuterCraftClientGameTest::letPlayerHover);
		context.waitTicks(20);
		command(server, String.format(Locale.ROOT, "summon item %.1f %.1f %.1f {Item:{id:\"minecraft:cobblestone\",count:1},Motion:[1.5d,0d,0d],PickupDelay:32767,Tags:[\"oc_edge_test\"]}",
				beyond.x, beyond.y, beyond.z));
		context.waitTicks(60);
		double outAfter = server.computeOnServer(s -> s.overworld().getEntities(EntityTypes.ITEM, e -> e.entityTags().contains("oc_edge_test")).stream()
				.mapToDouble(e -> sun.spaceTransform().plotToBody(new Vector3d(e.getX(), e.getY(), e.getZ()), new Vector3d()).length()).max().orElse(-1));
		command(server, "kill @e[tag=oc_edge_test]");
		OuterCraft.LOGGER.info("  the edge of {}'s system, {} blocks out: a block thrown outward at 30 blocks a second, after three seconds {} out", sun.name(), Math.round(edge),
				Math.round(outAfter));
		check(outAfter > 0 && outAfter < edge + 40, "a thrown block should be held at the system's edge: " + outAfter + " out, the edge at " + edge);
	}

	/** Looks along a direction in space's axes from a space frame, and how bright the middle of the screen is then (see {@link #middleBrightness}). */
	static double[] galaxyView(ClientGameTestContext context, Frame frame, Vector3d spaceDirection, String screenshot) {
		return middleBrightness(galaxyLook(context, frame, spaceDirection, screenshot));
	}

	/** Looks along a direction in space's axes from a space frame, and takes a screenshot. */
	static Path galaxyLook(ClientGameTestContext context, Frame frame, Vector3d spaceDirection, String screenshot) {
		Vector3d look = frame.directionFromSpace(spaceDirection, clientTime(context), new Vector3d());
		context.runOnClient(mc -> {
			aim(mc, new Vec3(look.x, look.y, look.z));
			mc.gui.hud.getChat().clearMessages(false);
		});
		context.waitTicks(10);
		context.runOnClient(mc -> aim(mc, new Vec3(look.x, look.y, look.z)));
		context.waitTicks(3);
		return context.takeScreenshot(screenshot);
	}

	/** How bright the middle half of a screenshot is on average (0 to 255). */
	static double[] middleBrightness(Path shot) {
		try {
			BufferedImage image = ImageIO.read(shot.toFile());
			int w = image.getWidth(), h = image.getHeight();
			double sum = 0;
			int n = 0;

			for (int y = h / 4; y < h * 3 / 4; y++) {
				for (int x = w / 4; x < w * 3 / 4; x++) {
					int p = image.getRGB(x, y);
					sum += ((p >> 16 & 0xFF) + (p >> 8 & 0xFF) + (p & 0xFF)) / 3.0;
					n++;
				}
			}

			return new double[] {sum / n};
		} catch (IOException e) {
			throw new UncheckedIOException(e);
		}
	}
}
