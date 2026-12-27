package dev.outercraft.test;

import java.util.Arrays;
import java.util.Comparator;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import java.util.function.Function;

import org.joml.Vector3d;
import org.joml.Vector3f;
import org.joml.Vector3fc;
import org.joml.Vector3i;

import net.fabricmc.fabric.api.client.gametest.v1.context.ClientGameTestContext;
import net.fabricmc.fabric.api.client.gametest.v1.context.TestServerConnection;
import net.fabricmc.fabric.api.client.gametest.v1.context.TestServerContext;
import net.minecraft.client.KeyMapping;
import net.minecraft.client.Minecraft;
import net.minecraft.client.Options;
import net.minecraft.core.BlockPos;
import net.minecraft.network.protocol.game.ClientboundSetEntityMotionPacket;
import net.minecraft.network.protocol.game.ServerboundPlayerCommandPacket;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.util.Mth;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.attribute.EnvironmentAttributes;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EntityTypes;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.Pose;
import net.minecraft.world.entity.animal.cow.Cow;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.DoorBlock;
import net.minecraft.world.level.block.entity.ChestBlockEntity;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.chunk.LevelChunk;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.EntityHitResult;
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.phys.Vec3;

import dev.outercraft.OuterCraft;
import dev.outercraft.client.handoff.ClientHandoff;
import dev.outercraft.client.render.DistantBodies;
import dev.outercraft.client.render.FarChunks;
import dev.outercraft.client.render.ForeignFaceRenderer;
import dev.outercraft.client.render.seam.FoldedBlockEntities;
import dev.outercraft.client.view.PlayerOrientation;
import dev.outercraft.environment.LocalAir;
import dev.outercraft.environment.SealedRooms;
import dev.outercraft.handoff.Handoff;
import dev.outercraft.math.CubeFace;
import dev.outercraft.math.FaceTransform;
import dev.outercraft.physics.GravityField;
import dev.outercraft.physics.SpacePhysics;
import dev.outercraft.physics.Weightless;
import dev.outercraft.universe.BodySpec;
import dev.outercraft.universe.Frame;
import dev.outercraft.universe.OrbitingPlot;
import dev.outercraft.universe.PlanetType;
import dev.outercraft.universe.PlotLayout;
import dev.outercraft.universe.Universe;
import dev.outercraft.universe.UniverseClock;
import dev.outercraft.worldgen.AsteroidField;
import dev.outercraft.worldgen.Stations;

import static dev.outercraft.test.OuterCraftClientGameTest.*;

/** Space and the solar system: orbit, flight, the asteroid belt, the thruster pack, stations, day and night, eclipses. Sections of {@link OuterCraftClientGameTest}. */
final class SpaceChecks {
	private SpaceChecks() {
	}

	/**
	 * Reaching across a cube edge (asked for on 2026-12-01): from the top face, at the edge, looking down over it,
	 * a cow standing on the east face just under it is drawn, picked by the crosshair, and hurt by a hit;
	 * a chest there is drawn and opens, and stays open.
	 */
	static void checkReachAcrossEdge(ClientGameTestContext context, TestServerContext server, TestServerConnection connection, Universe universe) {
		BodySpec home = universe.home();
		flattenHomeEdge(server, home);
		int r = home.halfWidth();
		FaceTransform top = home.faceTransform(CubeFace.POS_Y), east = home.faceTransform(CubeFace.POS_X);
		// The east face's ground is at body x = r; a step over the edge is body y = r - 1.5 there.
		Vector3d cowFeet = east.bodyToPlot(new Vector3d(r, r - 1.5, 30.5), new Vector3d());
		Vector3i chest = east.bodyCellToPlot(r, r - 1, 33, new Vector3i());
		command(server, "gamemode creative @p");
		server.runOnServer(s -> {
			ServerLevel level = s.overworld();
			level.setBlock(new BlockPos(chest.x, chest.y, chest.z), Blocks.CHEST.defaultBlockState(), Block.UPDATE_ALL);
		});
		command(server, "kill @e[type=minecraft:cow]");
		command(server, String.format(Locale.ROOT, "summon minecraft:cow %.2f %.2f %.2f {NoAI:1b,Tags:[\"across\"]}", cowFeet.x, cowFeet.y, cowFeet.z));
		Vector3d stand = top.bodyToPlot(new Vector3d(r - 0.6, r, 30.5), new Vector3d());
		// The cow's middle and the chest's, as seen from the top face: down the side, past the edge.
		Vector3d cowSeen = top.bodyToPlot(new Vector3d(r + 0.7, r - 1.5, 30.5), new Vector3d());
		Vector3d chestSeen = top.bodyToPlot(new Vector3d(r + 0.5, r - 0.5, 33.5), new Vector3d());
		Vector3d eye = new Vector3d(stand.x, stand.y + 1.62, stand.z);
		Vector3d toCow = cowSeen.sub(eye, new Vector3d());
		teleport(server, stand.x, stand.y, stand.z, lookYaw(toCow), lookPitch(toCow));
		server.runOnServer(OuterCraftClientGameTest::stopFlying);
		settle(context, connection);
		// A tilt left from flying in space eases back upright first; then the look is set again.
		context.waitFor(mc -> PlayerOrientation.isUpright() || PlayerOrientation.heldOverEdge(), 200);
		// So close to the edge the view is held, measured from the up between the faces there: the look is set so the view is on the cow.
		lookThroughTheLean(context, server, stand, cowSeen);
		context.runOnClient(mc -> mc.gui.hud.getChat().clearMessages(false));
		context.takeScreenshot("phase6h-reach-across-edge");
		String where = context.computeOnClient(mc -> String.format(Locale.ROOT, "%s at %.2f %.2f %.2f looking %.1f %.1f", Universe.layout().frameAt(mc.player.getX(), mc.player.getY(), mc.player.getZ()),
				mc.player.getX(), mc.player.getY(), mc.player.getZ(), mc.player.getYRot(), mc.player.getXRot()) + " camera forward " + mc.gameRenderer.mainCamera().forwardVector()
				+ " camera " + mc.gameRenderer.mainCamera().position() + " upright " + PlayerOrientation.isUpright() + " pose " + mc.player.getPose());
		OuterCraft.LOGGER.info("Reaching over the edge from {}", where);

		String picked = context.computeOnClient(mc -> mc.hitResult instanceof EntityHitResult hit ? hit.getEntity().getType().toShortString() : String.valueOf(mc.hitResult == null ? null : mc.hitResult.getType()));
		OuterCraft.LOGGER.info("Over the edge, aiming for the cow seen at {}: hit {}", cowSeen, context.computeOnClient(mc -> mc.hitResult == null ? "nothing" : mc.hitResult.getLocation()
				+ (mc.hitResult instanceof BlockHitResult b ? " " + b.getBlockPos() + " " + mc.level.getBlockState(b.getBlockPos()) : "") + " from eye " + mc.player.getEyePosition(1) + " view " + mc.player.getViewVector(1)
				+ " camera " + mc.gameRenderer.mainCamera().position() + " forward " + mc.gameRenderer.mainCamera().forwardVector()));
		int[] drawn = context.computeOnClient(mc -> new int[] {ForeignFaceRenderer.foreignEntitiesDrawn, FoldedBlockEntities.drawnLastFrame});
		OuterCraft.LOGGER.info("Looking over the edge at a cow on the east face: picked {}; drawn from other faces {} entities, {} block entities", picked, drawn[0], drawn[1]);
		check(picked.equals("cow"), "the crosshair should land on the cow over the edge: " + picked);
		check(drawn[0] > 0 && drawn[1] > 0, "the cow and the chest over the edge should be drawn: " + Arrays.toString(drawn));

		context.runOnClient(mc -> {
			if (mc.hitResult instanceof EntityHitResult hit) {
				mc.gameMode.attack(mc.player, hit.getEntity());
			}
		});
		context.waitTicks(5);
		float health = server.computeOnServer(s -> s.overworld().getEntitiesOfClass(Cow.class, new AABB(cowFeet.x - 3, cowFeet.y - 3,
				cowFeet.z - 3, cowFeet.x + 3, cowFeet.y + 3, cowFeet.z + 3)).stream().map(c -> c.getHealth()).findFirst().orElse(-1f));
		OuterCraft.LOGGER.info("The cow over the edge after a hit: health {}", health);
		check(health >= 0 && health < 10, "a hit across the edge should hurt the cow: health " + health);

		// The chest: picked, opened, and still open a second later.
		lookThroughTheLean(context, server, stand, chestSeen);
		String chestPicked = context.computeOnClient(mc -> mc.hitResult instanceof BlockHitResult hit && hit.getType() == HitResult.Type.BLOCK
				? mc.level.getBlockState(hit.getBlockPos()).getBlock().getName().getString() : String.valueOf(mc.hitResult == null ? null : mc.hitResult.getType()));
		check(chestPicked.equals("Chest"), "the crosshair should land on the chest over the edge: " + chestPicked);
		context.runOnClient(mc -> mc.gameMode.useItemOn(mc.player, InteractionHand.MAIN_HAND, (BlockHitResult) mc.hitResult));
		context.waitTicks(30);
		String screen = context.computeOnClient(mc -> mc.gui.screen() == null ? "none" : mc.gui.screen().getClass().getSimpleName());
		context.takeScreenshot("phase6h-chest-across-edge");
		OuterCraft.LOGGER.info("Opening the chest over the edge: screen {}", screen);
		check(screen.contains("Container") || screen.contains("Chest"), "the chest over the edge should open and stay open: " + screen);
		context.runOnClient(mc -> mc.player.closeContainer());
		command(server, "kill @e[type=minecraft:cow,tag=across]");
		server.runOnServer(s -> s.overworld().setBlock(new BlockPos(chest.x, chest.y, chest.z), Blocks.AIR.defaultBlockState(), Block.UPDATE_ALL));
		server.runOnServer(OuterCraftClientGameTest::letPlayerHover);
	}

	/**
	 * Satellites and space stations round the planets, and space far from any body (asked for on
	 * 2026-12-01): Cradle's station is built, with its supplies; inside it the air is breathable and the
	 * player floats; a window broken pulls them toward it; a satellite has its parts sealed in; and out
	 * between the planets the star pulls but gives no up.
	 */
	/**
	 * Into a station as a player goes, through its airlock: its hub has its air as the inner door opens, though nobody has been in
	 * it yet, and keeps it as that door is shut again. (Until 2026-12-26 it had only the airlock's, which is none, and shutting a
	 * door between two rooms could empty either.)
	 */
	private static void checkAirlock(ClientGameTestContext context, TestServerContext server, FaceTransform middle) {
		BlockPos inner = new BlockPos(middle.originX() + 6, middle.originY() - 2, middle.originZ()), outer = inner.east(3), chamber = inner.east(), hub = inner.west(3);
		boolean hadOwnAir = AdvancementChecks.isGiven(server, "worlds/own_air");
		command(server, "advancement revoke @p only outercraft:worlds/own_air");
		setDoor(server, outer, true);
		teleport(server, chamber.getX() + 0.5, chamber.getY() + 0.3, chamber.getZ() + 0.5, 90, 0);
		context.waitTicks(10);
		setDoor(server, outer, false);
		context.waitTicks(15);
		String shut = rooms(server, chamber, hub);
		setDoor(server, inner, true);
		String opened = rooms(server, chamber, hub);
		context.waitTicks(60);
		PlanetType.Air breathed = server.computeOnServer(s -> LocalAir.airAround(s.getPlayerList().getPlayers().get(0)));
		check(!AdvancementChecks.isGiven(server, "worlds/own_air"), "a station's air, there before any player, is not one's own");

		if (hadOwnAir) {
			command(server, "advancement grant @p only outercraft:worlds/own_air");
		}

		setDoor(server, inner, false);
		String shutAgain = rooms(server, chamber, hub);
		// Far away for a moment, and back the same way: nothing is known of the rooms any more.
		command(server, "execute as @p run oc tp cradle top");
		context.waitTicks(15);
		String away = rooms(server, chamber, hub);
		teleport(server, chamber.getX() + 0.5, chamber.getY() + 0.3, chamber.getZ() + 0.5, 90, 0);
		context.waitTicks(15);
		setDoor(server, inner, true);
		String back = rooms(server, chamber, hub);
		setDoor(server, inner, false);
		OuterCraft.LOGGER.info("Through a station's airlock: in it, {}; as its inner door opens, {}; three seconds on the air is {}; that door shut, {}; gone far away, {}; "
				+ "back again as the inner door opens, {}", shut, opened, breathed, shutAgain, away, back);
		check(shut.equals("chamber 4 blocks 0% full, hub not known"), "in the airlock there should be no air yet, nor anything known of the hub: " + shut);
		check(opened.matches("chamber \\d{3} blocks 9\\d% full, hub the same"), "the inner door opened, the hub's air should fill the airlock too, a little thinned: " + opened);
		check(breathed == PlanetType.Air.BREATHABLE, "its plants should soon have made that up: " + breathed);
		check(shutAgain.matches("chamber 4 blocks 0% full, hub \\d{3} blocks 100% full"), "the inner door shut again, the hub should keep its air: " + shutAgain);
		check(away.equals("chamber not known, hub not known") && back.matches("chamber \\d{3} blocks 9\\d% full, hub the same"),
				"whoever comes back within a minute should find the air they left: " + away + "; " + back);
	}

	private static void setDoor(TestServerContext server, BlockPos lower, boolean open) {
		server.runOnServer(s -> {
			BlockState door = s.overworld().getBlockState(lower);
			check(door.getBlock() instanceof DoorBlock, "there should be a door at " + lower + ", not " + door);
			((DoorBlock) door.getBlock()).setOpen(null, s.overworld(), door, lower, open);
		});
	}

	/** What is known of the rooms an airlock's chamber and the hub behind it are in. */
	private static String rooms(TestServerContext server, BlockPos chamber, BlockPos hub) {
		return server.computeOnServer(s -> {
			SealedRooms.Room here = SealedRooms.roomAt(s.overworld(), chamber), there = SealedRooms.roomAt(s.overworld(), hub);
			return "chamber " + room(here) + ", hub " + (here != null && here == there ? "the same" : room(there));
		});
	}

	private static String room(SealedRooms.Room room) {
		return room == null ? "not known" : room.volume() + " blocks " + (int) Math.floor(100 * room.made() + 1e-9) + "% full";
	}

	static void checkStations(ClientGameTestContext context, TestServerContext server, TestServerConnection connection, Universe universe) {
		OrbitingPlot station = universe.plotsAround(universe.home()).stream()
				.filter(p -> p.kind() == OrbitingPlot.Kind.STATION).findFirst().orElse(null);
		OrbitingPlot satellite = universe.plotsAround(universe.home()).stream()
				.filter(p -> p.kind() == OrbitingPlot.Kind.SATELLITE).findFirst().orElse(null);
		check(station != null && satellite != null, "Cradle should have a station and satellites: " + universe.plotsAround(universe.home()));
		FaceTransform middle = station.transform();
		OuterCraft.LOGGER.info("{}: {} blocks out from {}, {} satellites", station.name(), Math.round(station.orbit().semiMajorAxis()), universe.home().name(),
				universe.plotsAround(universe.home()).size() - 1);

		command(server, "gamemode survival @p");
		command(server, "execute as @p run oc tp " + station.name());
		settle(context, connection);
		context.waitTicks(20);
		context.runOnClient(mc -> mc.gui.hud.getChat().clearMessages(false));
		context.takeScreenshot("phase6h-station-from-its-edge");

		checkAirlock(context, server, middle);

		// Inside the hub, by the supplies.
		teleport(server, middle.originX() + 2.5, middle.originY() - 0.5, middle.originZ() + 0.5, 90, 10);
		settle(context, connection);
		context.waitTicks(40);
		context.runOnClient(mc -> mc.gui.hud.getChat().clearMessages(false));
		context.takeScreenshot("phase6h-station-inside");
		Object[] inside = server.computeOnServer(s -> {
			ServerLevel level = s.overworld();
			ServerPlayer player = s.getPlayerList().getPlayers().get(0);
			int supplies = 0;

			for (BlockPos pos : BlockPos.betweenClosed(middle.originX() - 7, middle.originY() - 4, middle.originZ() - 7, middle.originX() + 7, middle.originY() + 4, middle.originZ() + 7)) {
				if (level.getBlockEntity(pos) instanceof ChestBlockEntity chest
						&& Stations.STATION_SUPPLIES.equals(chest.getLootTable())) {
					supplies++;
				}
			}

			return new Object[] {supplies, SealedRooms.airAt(level, BlockPos.containing(player.getEyePosition())),
					Weightless.of(player), player.getAirSupply()};
		});
		OuterCraft.LOGGER.info("Inside {}: {} chests of supplies, air {}, weightless {}, air supply {}", station.name(), inside[0], inside[1], inside[2], inside[3]);
		check((int) inside[0] == 2, "the station should have its two chests of supplies: " + inside[0]);
		check(inside[1] == PlanetType.Air.BREATHABLE, "the station's hub should have breathable air: " + inside[1]);
		check((boolean) inside[2], "the station should be weightless");
		context.waitTicks(40);
		int airAfter = server.computeOnServer(s -> s.getPlayerList().getPlayers().get(0).getAirSupply());
		check(airAfter >= (int) inside[3], "the player should lose no air in the station: " + inside[3] + " then " + airAfter);

		// A window broken: the air rushes out through it, pulling the player along.
		BlockPos window = new BlockPos(middle.originX() - 6, middle.originY(), middle.originZ() + 2);
		double[] before = context.computeOnClient(mc -> new double[] {mc.player.getX(), mc.player.getY(), mc.player.getZ()});
		server.runOnServer(s -> s.overworld().setBlock(window, Blocks.AIR.defaultBlockState(), Block.UPDATE_ALL));
		context.waitTicks(20);
		double[] after = context.computeOnClient(mc -> new double[] {mc.player.getX(), mc.player.getY(), mc.player.getZ()});
		double from = Math.sqrt(Math.pow(before[0] - window.getX() - 0.5, 2) + Math.pow(before[1] - window.getY() - 0.5, 2) + Math.pow(before[2] - window.getZ() - 0.5, 2));
		double to = Math.sqrt(Math.pow(after[0] - window.getX() - 0.5, 2) + Math.pow(after[1] - window.getY() - 0.5, 2) + Math.pow(after[2] - window.getZ() - 0.5, 2));
		context.takeScreenshot("phase6h-station-window-broken");
		OuterCraft.LOGGER.info("A window of the station broken: the player went from {} to {} blocks from it in a second", from, to);
		check(to < from - 0.5, "the rushing air should pull the player toward the broken window: " + from + " then " + to);
		// And on through it, thrown out hard.
		context.waitTicks(20);
		double[] thrown = context.computeOnClient(mc -> new double[] {mc.player.getX(), mc.player.getDeltaMovement().length()});
		boolean outside = thrown[0] < window.getX();
		OuterCraft.LOGGER.info("A second later: thrown out through the window {}, moving {} blocks a tick", outside, thrown[1]);
		check(outside, "the rushing air should throw the player out through the broken window: " + Arrays.toString(thrown));

		// A satellite's parts, sealed in its middle.
		FaceTransform sat = satellite.transform();
		String parts = server.computeOnServer(s -> {
			ServerLevel level = s.overworld();
			level.getChunk(sat.originX() >> 4, sat.originZ() >> 4);
			return level.getBlockEntity(new BlockPos(sat.originX(), sat.originY(), sat.originZ())) instanceof ChestBlockEntity chest
					? String.valueOf(chest.getLootTable()) : String.valueOf(level.getBlockState(new BlockPos(sat.originX(), sat.originY(), sat.originZ())));
		});
		check(parts.contains("satellite"), "a satellite should have its parts sealed in its middle: " + parts);
		// Opened, as by a player who has broken in to them.
		server.runOnServer(s -> ((ChestBlockEntity) s.overworld().getBlockEntity(new BlockPos(sat.originX(), sat.originY(), sat.originZ())))
				.unpackLootTable(s.getPlayerList().getPlayers().get(0)));
		command(server, "execute as @p run oc tp " + satellite.name());
		settle(context, connection);
		context.waitTicks(20);
		context.runOnClient(mc -> mc.gui.hud.getChat().clearMessages(false));
		context.takeScreenshot("phase6h-satellite");

		// Between the planets: Lantern still pulls (too gently to see in two seconds), but gives no up.
		double t = server.computeOnServer(s -> UniverseClock.time(s.overworld()));
		Vector3d between = null;

		for (double share : new double[] {0.7, 0.6, 0.8, 0.5, 0.9}) {
			Vector3d at = new Vector3d();
			universe.home().orbit().stateAt(GravityField.mu(universe.star()), t, at, null);
			at.mul(share);
			universe.star().spaceTransform().bodyToPlot(at, at);
			Frame there = universe.frameAt(at.x, at.y, at.z);

			if (there != null && there.body().isStar() && there.isSpace()) {
				between = at;
				break;
			}
		}

		check(between != null, "there should be open space between Lantern and Cradle");
		// Creative (no running out of air out there), but not flying, so nothing holds the player up.
		command(server, "gamemode creative @p");
		server.runOnServer(OuterCraftClientGameTest::stopFlying);
		teleport(server, between.x, between.y, between.z, 0, 0);
		// Nothing to draw out there: only waits for the teleport to land.
		context.waitTicks(20);
		context.waitTicks(20);
		double[] start = context.computeOnClient(mc -> new double[] {mc.player.getX(), mc.player.getY(), mc.player.getZ()});
		context.waitTicks(40);
		double[] end = context.computeOnClient(mc -> new double[] {mc.player.getX(), mc.player.getY(), mc.player.getZ()});
		double drift = Math.sqrt(Math.pow(end[0] - start[0], 2) + Math.pow(end[1] - start[1], 2) + Math.pow(end[2] - start[2], 2));
		boolean weightless = server.computeOnServer(s -> Weightless.of(s.getPlayerList().getPlayers().get(0)));
		boolean viewFree = context.computeOnClient(mc -> PlayerOrientation.isFree());
		OuterCraft.LOGGER.info("Between Lantern and Cradle: weightless {}, view free {}, drifted {} blocks in two seconds from rest", weightless, viewFree, drift);
		check(!weightless && viewFree && drift < 0.05, "between the planets Lantern should pull, gently, and give no up: weightless " + weightless + ", view free " + viewFree + ", drifted " + drift);
		command(server, "gamemode creative @p");
		server.runOnServer(OuterCraftClientGameTest::letPlayerHover);
	}

	/**
	 * Phase 4a: orbit the moon, fire a rocket while in orbit, fall back in through the ceiling, and
	 * fly back out through it. Client and server must agree where the player is throughout.
	 */
	static void checkSpaceFlight(ClientGameTestContext context, TestServerContext server) {
		BodySpec moon = Universe.layout().byName("pebble").orElseThrow();
		Frame space = moon.spaceFrame();
		FaceTransform spaceMap = moon.spaceTransform();
		double radius = moon.ceilingRadius() + 32;
		double speed = GravityField.circularSpeed(moon, radius);

		// A circular orbit: the distance from the center and the speed must hold, and the player must
		// sweep round at the rate the math says.
		command(server, "execute as @p run oc orbit pebble");
		context.waitFor(mc -> isIn(mc.player.getX(), mc.player.getY(), mc.player.getZ(), space), 200);
		context.waitTicks(20);
		double[] start = flightState(context, spaceMap);
		context.waitTicks(300);
		double[] later = flightState(context, spaceMap);
		double ticks = later[4] - start[4];
		double swept = Math.atan2(later[2], later[0]) - Math.atan2(start[2], start[0]);
		OuterCraft.LOGGER.info("Orbit of {}: wanted radius {} speed {}; after {} ticks radius {} -> {}, speed {} -> {}, height off the orbit's plane {}, swept {} degrees (expected {})",
				moon.name(), radius, speed, ticks, len(start), len(later), start[3], later[3], later[1], Math.toDegrees(swept), Math.toDegrees(speed / radius * ticks));
		check(Math.abs(len(start) - radius) < radius * 0.01 && Math.abs(len(later) - radius) < radius * 0.01, "orbit radius drifted: " + len(start) + " then " + len(later) + ", wanted " + radius);
		check(Math.abs(later[3] - speed) < speed * 0.02, "orbit speed is " + later[3] + ", wanted " + speed);
		check(Math.abs(later[1]) < 1, "orbit left its plane by " + later[1]);
		check(Math.abs(swept / ticks - speed / radius) < 0.05 * speed / radius, "swept " + swept + " radians in " + ticks + " ticks, expected " + speed / radius * ticks);
		checkServerAgrees(context, server, space, 8);

		// Phase 4c: all the way round, the camera keeps the moon underfoot and keeps facing the way the
		// player is going (they started out facing that way).
		double upright = cameraUpAwayFromCenter(context, spaceMap);
		double ahead = context.computeOnClient(mc -> {
			Vec3 v = mc.player.getDeltaMovement().normalize();
			Vector3fc forward = mc.gameRenderer.mainCamera().forwardVector();
			return forward.x() * v.x + forward.y() * v.y + forward.z() * v.z;
		});
		OuterCraft.LOGGER.info("In orbit the camera's up is {} aligned with 'away from the moon' and its forward {} aligned with the direction of travel (1 is perfect)", upright, ahead);
		check(upright > 0.999, "in orbit the camera's up should point away from the moon, alignment " + upright);
		check(ahead > 0.99, "in orbit the camera should still face the direction of travel, alignment " + ahead);

		// Open the elytra and fire one rocket along the direction of travel: in space that is plain
		// thrust, so the player ends up faster by the rocket's burn time (20 to 31 ticks), not at the fixed
		// speed the game would normally force (which here would be a gain of over 1.1).
		command(server, "item replace entity @p armor.chest with minecraft:elytra");
		command(server, "item replace entity @p weapon.mainhand with minecraft:firework_rocket");
		context.waitTicks(10);
		context.runOnClient(mc -> {
			aim(mc, mc.player.getDeltaMovement().normalize());

			if (mc.player.tryToStartFallFlying()) {
				mc.player.connection.send(new ServerboundPlayerCommandPacket(mc.player, ServerboundPlayerCommandPacket.Action.START_FALL_FLYING));
			}
		});
		context.waitTicks(10);
		check(context.computeOnClient(mc -> mc.player.isFallFlying()), "elytra did not open in space");
		double before = flightState(context, spaceMap)[3];
		context.runOnClient(mc -> mc.gameMode.useItem(mc.player, InteractionHand.MAIN_HAND));
		context.waitTicks(50);
		double gained = flightState(context, spaceMap)[3] - before;
		OuterCraft.LOGGER.info("One rocket in space added {} blocks a tick ({} per tick of burn)", gained, SpacePhysics.ROCKET_THRUST);
		check(gained > SpacePhysics.ROCKET_THRUST * 17 && gained < SpacePhysics.ROCKET_THRUST * 34, "one rocket changed the speed by " + gained);
		checkServerAgrees(context, server, space, 8);
		command(server, "clear @p");

		// Falling in: start just outside the ceiling on the home planet's east side (in space's fixed
		// axes), moving inwards. The planet turns, so which face is below depends on the moment; passing
		// the ceiling must put the player in that face's map, at the same place, still falling.
		BodySpec home = Universe.layout().home();
		FaceTransform homeSpace = home.spaceTransform();
		launch(server, homeSpace.originX() + home.ceilingRadius() + 40, homeSpace.originY() + 20, homeSpace.originZ() - 30, -1, 0, 0);
		context.waitFor(mc -> {
			Frame f = Universe.layout().frameAt(mc.player.getX(), mc.player.getY(), mc.player.getZ());
			return f != null && f.body().index() == home.index() && f.isFace();
		}, 200);
		Frame landedIn = context.computeOnClient(mc -> Universe.layout().frameAt(mc.player.getX(), mc.player.getY(), mc.player.getZ()));
		double[] fell = spaceState(context);
		double sinking = (fell[0] * fell[3] + fell[1] * fell[4] + fell[2] * fell[5]) / Math.sqrt(fell[0] * fell[0] + fell[1] * fell[1] + fell[2] * fell[2]);
		// The view must not snap: "up" was away from the planet in space and still is, now in the
		// face's axes, the instant after crossing.
		double uprightBelow = cameraUpAwayFromCenter(context, landedIn.transform());
		check(uprightBelow > 0.995, "after falling in, the camera's up should still point away from the planet, alignment " + uprightBelow);
		OuterCraft.LOGGER.info("Fell in through the ceiling into the {} face: position in space's axes {} {} {}, speed toward the center {}",
				landedIn.friendlyName(), fell[0], fell[1], fell[2], -sinking);
		check(Math.abs(fell[1] - 20) < 3 && Math.abs(fell[2] + 30) < 3 && fell[0] > home.ceilingRadius() - 12, "arrived in the wrong place: " + fell[0] + " " + fell[1] + " " + fell[2]);
		check(sinking < -0.5, "should still be moving toward the ground, speed " + sinking);
		context.waitTicks(10);
		checkServerAgrees(context, server, landedIn, 8);

		// Flying out: from just under the ceiling above the top face, moving up fast. Out in space it is
		// still over the same spot of the turning planet, now moving with the ground as well.
		Frame top = home.frame(CubeFace.POS_Y);
		FaceTransform topMap = top.transform();
		launch(server, topMap.originX() + 40.5, topMap.originY() + home.ceilingRadius() - 12, topMap.originZ() + 0.5, 0, 1.5, 0);
		context.waitFor(mc -> isIn(mc.player.getX(), mc.player.getY(), mc.player.getZ(), home.spaceFrame()), 200);
		double[] out = bodyState(context);
		OuterCraft.LOGGER.info("Flew out through the ceiling: over the planet at {} {} {}, speed {}", out[0], out[1], out[2], out[3]);
		check(Math.abs(out[0] - 40.5) < 3 && out[1] > home.ceilingRadius() - 12 && Math.abs(out[2] - 0.5) < 3, "left in the wrong place: " + out[0] + " " + out[1] + " " + out[2]);
		check(out[3] > 1.0, "should have kept most of its speed, has " + out[3]);
		// Over the ground it is still going straight up the top face (its +y): the ground's own speed came
		// along into space, so nothing is left over sideways.
		double[] leaving = spaceState(context);
		double leftAt = clientTime(context);
		Vector3d at = new Vector3d(leaving[0], leaving[1], leaving[2]);
		Vector3d overGround = new Vector3d(leaving[3], leaving[4], leaving[5]).sub(home.spin().groundVelocity(at, new Vector3d()));
		home.spin().toBody(overGround, leftAt, overGround);
		double sideways = Math.hypot(overGround.x, overGround.z);
		OuterCraft.LOGGER.info("Leaving the turning planet: {} {} {} a tick over the ground (in its own axes); the ground there moves {} a tick", overGround.x, overGround.y,
				overGround.z, home.spin().groundVelocity(at, new Vector3d()).length());
		check(sideways < 0.03 && overGround.y > 1, "leaving straight up, nothing should drift sideways over the ground, drifts " + sideways);
		context.waitTicks(10);
		checkServerAgrees(context, server, home.spaceFrame(), 8);
		double uprightOutside = cameraUpAwayFromCenter(context, homeSpace);
		check(uprightOutside > 0.995, "after flying out, the camera's up should point away from the planet, alignment " + uprightOutside);

		// What an orbit looks like from the inside: facing along it, the planet below.
		command(server, "execute as @p run oc orbit cradle 40");
		context.waitFor(mc -> isIn(mc.player.getX(), mc.player.getY(), mc.player.getZ(), home.spaceFrame()) && mc.player.getDeltaMovement().length() > 0.5, 200);
		context.waitTicks(60);
		double uprightInOrbit = cameraUpAwayFromCenter(context, homeSpace);
		check(uprightInOrbit > 0.999, "in orbit of the home planet the camera's up should point away from it, alignment " + uprightInOrbit);
		// Tip the view well down so the screenshot shows the planet (from here it is over 60 degrees below
		// the horizon) as well as some of the way ahead.
		context.runOnClient(mc -> mc.player.setXRot(58));
		context.waitTicks(5);
		context.takeScreenshot("phase4-in-orbit-looking-ahead");

		// Back on the ground the tilt must be gone altogether.
		command(server, "execute as @p run oc tp cradle top");
		context.waitFor(mc -> isIn(mc.player.getX(), mc.player.getY(), mc.player.getZ(), top) && mc.player.onGround(), 200);
		context.waitTicks(40);
		check(context.computeOnClient(mc -> PlayerOrientation.isUpright()), "the player should be upright again after landing");

		// Creative flight in space follows the view, even under the planet, where the player's own up is
		// the map's down: forward goes where the camera faces, jump goes toward the camera's up.
		server.runOnServer(OuterCraftClientGameTest::letPlayerHover);
		teleport(server, homeSpace.originX() + 0.5, homeSpace.originY() - home.ceilingRadius() - 150, homeSpace.originZ() + 0.5, 0, 0);
		context.waitFor(mc -> isIn(mc.player.getX(), mc.player.getY(), mc.player.getZ(), home.spaceFrame()), 200);
		context.waitTicks(60);
		checkFlyingFollowsTheView(context, options -> options.keyUp, false, "forward");
		checkFlyingFollowsTheView(context, options -> options.keyJump, true, "up");
		checkFlyingFollowsTheView(context, options -> options.keyLeft, false, "left");
		command(server, "execute as @p run oc tp cradle top");
		context.waitFor(mc -> isIn(mc.player.getX(), mc.player.getY(), mc.player.getZ(), top), 200);
	}

	/**
	 * Holds a movement key for a second while flying and checks the player moved the way the camera
	 * says: along its forward (or up), or for left, along its left.
	 */
	static void checkFlyingFollowsTheView(ClientGameTestContext context, Function<Options, KeyMapping> key,
			boolean up, String what) {
		double[] before = context.computeOnClient(mc -> {
			Vector3fc forward = mc.gameRenderer.mainCamera().forwardVector(), cameraUp = mc.gameRenderer.mainCamera().upVector();
			Vector3f wanted = up ? new Vector3f(cameraUp) : "left".equals(what) ? new Vector3f(cameraUp).cross(forward) : new Vector3f(forward);
			return new double[] {mc.player.getX(), mc.player.getY(), mc.player.getZ(), wanted.x, wanted.y, wanted.z};
		});
		context.getInput().holdKeyFor(key, 20);
		double[] after = context.computeOnClient(mc -> new double[] {mc.player.getX(), mc.player.getY(), mc.player.getZ()});
		Vector3d moved = new Vector3d(after[0] - before[0], after[1] - before[1], after[2] - before[2]);
		double along = moved.dot(before[3], before[4], before[5]) / Math.max(moved.length(), 1e-9);
		OuterCraft.LOGGER.info("Flying {} under Cradle: moved {} blocks, {} of the way along the camera's {}", what, moved.length(), along, what);
		check(moved.length() > 1 && along > 0.95, "flying " + what + " in space should follow the camera, but only " + along + " of the movement did");
		context.waitTicks(20);
	}

	/** How well the camera's up lines up with the direction from the body's center to the player: 1 is exactly. */
	static double cameraUpAwayFromCenter(ClientGameTestContext context, FaceTransform map) {
		return context.computeOnClient(mc -> {
			Vector3d away = new Vector3d(mc.player.getX() - map.originX(), mc.player.getY() - map.originY(), mc.player.getZ() - map.originZ()).normalize();
			Vector3fc up = mc.gameRenderer.mainCamera().upVector();
			return up.x() * away.x + up.y() * away.y + up.z() * away.z;
		});
	}

	/**
	 * Phase 4b: hover in space (creative flight, so nothing moves) and look back at each body. With no
	 * chunks anywhere near, what is on screen is the simplified model drawn as part of the sky.
	 */
	static void checkBodiesAreVisibleFromSpace(ClientGameTestContext context, TestServerContext server, TestServerConnection connection) {
		BodySpec home = Universe.layout().home();
		BodySpec moon = Universe.layout().byName("pebble").orElseThrow();

		lookAtBodyFrom(context, server, home.spaceFrame(), 430, 330, 380);
		context.takeScreenshot("phase4-cradle-from-space");
		int bodies = Universe.layout().bodies().size();
		// (Far bodies' models are worked out in the background, some after the first frames.)
		for (int i = 0; i < 200 && context.computeOnClient(mc -> DistantBodies.bodiesDrawn) < bodies; i++) { // (neighbors near enough are drawn too, Phase 7c.4)
			context.waitTicks(1);
		}

		int drawn = context.computeOnClient(mc -> DistantBodies.bodiesDrawn);
		check(drawn >= bodies, "not every body was drawn from space: " + drawn + " of " + bodies);

		lookAtBodyFrom(context, server, home.spaceFrame(), 0, 60, -620);
		context.takeScreenshot("phase4-cradle-north-face-from-space");

		Vector3d by = new Vector3d(190, -110, 150).normalize(moon.ceilingRadius() + 60);
		lookAtBodyFrom(context, server, moon.spaceFrame(), by.x, by.y, by.z);
		context.takeScreenshot("phase4-pebble-from-space");

		// From high inside the atmosphere: real chunks below, the simplified planet beyond them, and
		// a sky already most of the way to black.
		lookAtBodyFrom(context, server, home.frame(CubeFace.POS_Y), 70, home.halfWidth() + 215, 110);
		settle(context, connection);
		context.waitTicks(60);
		context.takeScreenshot("phase4-high-above-the-top-face");

		// Lower down, real terrain fills the middle of the view and the simplified model carries on
		// beyond it; coastlines must run straight from one into the other.
		lookAtBodyFrom(context, server, home.frame(CubeFace.POS_Y), 60, home.halfWidth() + 90, 100);
		settle(context, connection);
		context.waitTicks(100);
		context.takeScreenshot("phase4-real-terrain-meets-the-simplified-planet");
	}

	/**
	 * Phase 5: crossing into the moon's region, out of the home planet's region into the star's, and
	 * back; the star burning what comes too close; and screenshots of the system.
	 */
	static void checkTheSolarSystem(ClientGameTestContext context, TestServerContext server, TestServerConnection connection) {
		Universe universe = Universe.layout();
		BodySpec cradle = universe.home(), pebble = universe.body(1), lantern = universe.star();
		FaceTransform cradleSpace = cradle.spaceTransform();
		OuterCraft.LOGGER.info("The system: {}", universe.bodies().stream().map(b -> b.name() + " (" + b.kind() + ")").toList());

		// Into Pebble's region: start just outside it on the side facing Cradle, keeping pace with
		// Pebble and drifting toward it.
		double t = clientTime(context);
		Vector3d moon = new Vector3d(), moonSpeed = new Vector3d();
		universe.relativeState(pebble, cradle, t, moon, moonSpeed);
		Vector3d inwards = new Vector3d(moon).normalize();
		Vector3d start = new Vector3d(moon).fma(-(Universe.influenceRadius(pebble) + 8), inwards);
		launch(server, cradleSpace.originX() + start.x, cradleSpace.originY() + start.y, cradleSpace.originZ() + start.z,
				moonSpeed.x + inwards.x, moonSpeed.y + inwards.y, moonSpeed.z + inwards.z);
		context.waitFor(mc -> isIn(mc.player.getX(), mc.player.getY(), mc.player.getZ(), pebble.spaceFrame()), 300);
		double[] atPebble = flightState(context, pebble.spaceTransform());
		OuterCraft.LOGGER.info("Entered Pebble's reach: {} blocks from it, moving at {} relative to it", len(atPebble), atPebble[3]);
		check(Math.abs(len(atPebble) - Universe.influenceRadius(pebble) * (1 - Handoff.INFLUENCE_HYSTERESIS)) < 8, "entered Pebble's reach at the wrong distance: " + len(atPebble));
		check(Math.abs(atPebble[3] - 1.0) < 0.15, "relative to Pebble the speed should be about 1 block a tick, is " + atPebble[3]);
		context.waitTicks(10);
		checkServerAgrees(context, server, pebble.spaceFrame(), 12);
		checkGravityNotice(context, "Entering Pebble's gravity");

		// Out of Cradle's region into the star's: start just inside the edge, on the far side from
		// Pebble, heading out.
		t = clientTime(context);
		universe.relativeState(pebble, cradle, t, moon, null);
		Vector3d away = new Vector3d(moon).normalize().negate();
		start.set(away).mul(Universe.influenceRadius(cradle) - 8);
		launch(server, cradleSpace.originX() + start.x, cradleSpace.originY() + start.y, cradleSpace.originZ() + start.z, away.x * 1.5, away.y * 1.5, away.z * 1.5);
		context.waitFor(mc -> isIn(mc.player.getX(), mc.player.getY(), mc.player.getZ(), lantern.spaceFrame()), 300);
		double escapedAt = clientTime(context);
		double[] inStarSpace = flightState(context, lantern.spaceTransform());
		Vector3d home = new Vector3d(), homeSpeed = new Vector3d();
		universe.stateOf(cradle, escapedAt, home, homeSpeed);
		double fromHome = home.distance(inStarSpace[0], inStarSpace[1], inStarSpace[2]);
		OuterCraft.LOGGER.info("Left Cradle's reach: {} blocks from Cradle, speed relative to the star {} (Cradle's own {})", fromHome, inStarSpace[3], homeSpeed.length());
		check(Math.abs(fromHome - Universe.influenceRadius(cradle) * (1 + Handoff.INFLUENCE_HYSTERESIS)) < 8, "left Cradle's reach at the wrong distance: " + fromHome);
		check(Math.abs(inStarSpace[3] - homeSpeed.length()) < 1.6, "speed relative to the star should be Cradle's give or take the 1.5 added, is " + inStarSpace[3]);
		context.waitTicks(10);
		checkServerAgrees(context, server, lantern.spaceFrame(), 16);
		checkGravityNotice(context, "Leaving Cradle's gravity for Lantern's");

		// And back in, from the star's space.
		t = clientTime(context);
		universe.stateOf(cradle, t, home, homeSpeed);
		FaceTransform starSpace = lantern.spaceTransform();
		start.set(home).fma(Universe.influenceRadius(cradle) + 8, away);
		launch(server, starSpace.originX() + start.x, starSpace.originY() + start.y, starSpace.originZ() + start.z,
				homeSpeed.x - away.x * 1.5, homeSpeed.y - away.y * 1.5, homeSpeed.z - away.z * 1.5);
		context.waitFor(mc -> isIn(mc.player.getX(), mc.player.getY(), mc.player.getZ(), cradle.spaceFrame()), 300);
		double[] backHome = flightState(context, cradleSpace);
		OuterCraft.LOGGER.info("Back in Cradle's reach: {} blocks from it, moving at {} relative to it", len(backHome), backHome[3]);
		check(Math.abs(len(backHome) - Universe.influenceRadius(cradle) * (1 - Handoff.INFLUENCE_HYSTERESIS)) < 8, "entered Cradle's reach at the wrong distance: " + len(backHome));
		check(Math.abs(backHome[3] - 1.5) < 0.2, "relative to Cradle the speed should be about 1.5, is " + backHome[3]);
		context.waitTicks(10);
		checkServerAgrees(context, server, cradle.spaceFrame(), 12);
		checkGravityNotice(context, "Entering Cradle's gravity");

		// The star burns what comes too close. (A creative player cannot be hurt, so a pig goes with them.)
		server.runOnServer(OuterCraftClientGameTest::letPlayerHover);
		teleport(server, starSpace.originX() + lantern.burnRadius() - 40, starSpace.originY(), starSpace.originZ() + 0.5, 90, 0);
		context.waitFor(mc -> isIn(mc.player.getX(), mc.player.getY(), mc.player.getZ(), lantern.spaceFrame()), 200);
		context.waitTicks(20);
		command(server, "execute as @p at @s run summon minecraft:pig ~ ~ ~2");
		context.waitTicks(40);
		String pigState = server.computeOnServer(s -> s.overworld().getEntities(EntityTypes.PIG, e -> true).stream()
				.map(e -> "pig alive=" + e.isAlive() + " fire=" + e.getRemainingFireTicks() + " health=" + ((LivingEntity) e).getHealth() + " at " + e.position()).toList().toString());
		OuterCraft.LOGGER.info("Pigs by the star: {}", pigState);
		int pigs = server.computeOnServer(s -> s.overworld().getEntities(EntityTypes.PIG, Entity::isAlive).size());
		check(pigs == 0, "a pig next to the star should have burned up, " + pigs + " left");

		// Screenshots. The star close up (from a safe distance), lighting the side of Cradle it faces.
		server.runOnServer(OuterCraftClientGameTest::letPlayerHover);
		lookAtBodyFrom(context, server, lantern.spaceFrame(), lantern.scorchRadius() * 1.6, lantern.scorchRadius() * 0.5, 300);
		context.takeScreenshot("phase5-lantern-from-close-by");

		// Cradle half lit, with the star behind it: from Cradle's space, out beyond its night side.
		t = clientTime(context);
		universe.stateOf(cradle, t, home, null);
		Vector3d night = new Vector3d(home).normalize().mul(1100).add(0, 250, 0);
		lookAtBodyFrom(context, server, cradle.spaceFrame(), night.x, night.y, night.z);
		context.takeScreenshot("phase5-cradle-and-lantern");

		// Pebble in Cradle's sky: stand on whichever face of Cradle Pebble is over (Cradle turns, so that
		// depends on the moment), and look up at it.
		t = clientTime(context);
		universe.relativeState(pebble, cradle, t, moon, null);
		cradle.spin().toBody(moon, t, moon);
		CubeFace under = CubeFace.owner(moon.x, moon.y, moon.z);
		command(server, "execute as @p run oc tp cradle " + under.friendlyName());
		settle(context, connection);
		context.waitTicks(40);
		context.runOnClient(mc -> aimAtPebble(mc, cradle, pebble));
		context.waitTicks(10);
		closeUpScreenshot(context, "phase5-pebble-in-cradles-sky");
		check(context.computeOnClient(mc -> DistantBodies.bodiesDrawn) >= universe.bodies().size(), "every body should be drawn in Cradle's sky (and neighbors near enough, Phase 7c.4)");
	}

	/**
	 * A cluster of the asteroid belt, reached by teleport: its rocks are where the generator says, and
	 * nothing pulls on anything there. A player at rest stays at rest and one moving keeps moving; mining
	 * is not slowed for being off the ground; a mined block's item floats off and slows without falling;
	 * sand stays where it is put; water boils away.
	 */
	static void checkAsteroidCluster(ClientGameTestContext context, TestServerContext server, TestServerConnection connection, Universe universe) {
		check(universe.belts().size() == 1 && universe.plots().size() >= 12, "the system should have a belt of clusters: " + universe.plots().size());
		OrbitingPlot plot = universe.plots().get(0);
		Frame frame = Frame.of(universe.star(), plot);
		FaceTransform middle = plot.transform();
		AsteroidField field = AsteroidField.of(plot);
		OuterCraft.LOGGER.info("Belt {}: {} clusters, {} rocks in {}, reach {}", universe.belts().get(0).name(), universe.plots().size(), field.rocks().size(), plot.name(),
				plot.reach());

		command(server, "gamemode survival @p");
		command(server, "execute as @p run oc tp " + plot.name());
		settle(context, connection);
		context.waitTicks(20);
		context.runOnClient(mc -> mc.gui.hud.getChat().clearMessages(false));
		context.takeScreenshot("phase6c2-asteroid-cluster-from-its-edge");
		String state = context.computeOnClient(mc -> (isIn(mc.player.getX(), mc.player.getY(), mc.player.getZ(), frame) ? "in the cluster" : "elsewhere") + " " + mc.player.getPose()
				+ " gravity " + mc.player.getGravity());
		OuterCraft.LOGGER.info("After teleporting to {}: {}", plot.name(), state);
		check(state.startsWith("in the cluster SWIMMING gravity 0.0"), "the player should float curled up with no gravity in a cluster: " + state);

		// At rest, they stay at rest.
		double[] before = context.computeOnClient(mc -> new double[] {mc.player.getX(), mc.player.getY(), mc.player.getZ()});
		context.waitTicks(20);
		double[] after = context.computeOnClient(mc -> new double[] {mc.player.getX(), mc.player.getY(), mc.player.getZ()});
		double moved = Math.sqrt(Math.pow(after[0] - before[0], 2) + Math.pow(after[1] - before[1], 2) + Math.pow(after[2] - before[2], 2));
		check(moved < 0.01, "a player at rest in a cluster should stay where they are, moved " + moved);

		// The generated rocks are where the field says: the middle of the biggest is solid.
		AsteroidField.Rock big = field.rocks().stream().max(Comparator.comparingDouble(AsteroidField.Rock::radius)).orElseThrow();
		int[] center = {(int) Math.floor(big.x()), (int) Math.floor(big.y()), (int) Math.floor(big.z())};
		AsteroidField.Material expected = field.at(center[0], center[1], center[2]);

		// Go to the near side of it, just off its surface, facing it.
		Vector3d outward = new Vector3d(-1, 0.2, 0.3).normalize();
		double surface = field.surface(big, outward.x, outward.y, outward.z);
		Vector3d stand = new Vector3d(outward).mul(surface + 2.5).add(big.x(), big.y(), big.z()).add(middle.originX(), middle.originY(), middle.originZ());
		Vector3d toRock = new Vector3d(outward).negate();
		teleport(server, stand.x, stand.y, stand.z, Handoff.yawOf(toRock), Handoff.pitchOf(toRock));
		settle(context, connection);
		context.waitTicks(10);
		context.takeScreenshot("phase6c2-asteroid-cluster");

		String atCenter = server.computeOnServer(s -> s.overworld().getBlockState(new BlockPos(middle.originX() + center[0], middle.originY() + center[1], middle.originZ() + center[2]))
				.getBlock().getName().getString());
		OuterCraft.LOGGER.info("The middle of {}'s biggest rock ({} across, {}): {} (expected {})", plot.name(), Math.round(2 * big.radius()), big.type(), atCenter, expected);
		check(expected == AsteroidField.Material.HOLLOW ? atCenter.equals("Air") : !atCenter.equals("Air"), "the rock should be generated: " + atCenter);
		boolean emptyOutside = server.computeOnServer(s -> s.overworld().getBlockState(new BlockPos(middle.originX() + plot.buildRadius() + 1, middle.originY(), middle.originZ())).isAir());
		check(emptyOutside, "nothing should be outside a cluster's build sphere");

		// Mining is not slowed for being off the ground; a mined block's item floats off without falling.
		BlockPos target = context.computeOnClient(mc -> mc.hitResult instanceof BlockHitResult hit && hit.getType() == HitResult.Type.BLOCK ? hit.getBlockPos() : null);
		check(target != null, "the player should be looking at the rock");
		float[] speeds = server.computeOnServer(s -> {
			ServerPlayer player = s.getPlayerList().getPlayers().get(0);
			BlockState rock = s.overworld().getBlockState(target);
			return new float[] {player.getDestroySpeed(rock), player.getInventory().getSelectedItem().getDestroySpeed(rock), player.onGround() ? 1 : 0};
		});
		check(speeds[2] == 0 && speeds[0] == speeds[1], "mining off the ground in a cluster should not be slowed: " + speeds[0] + " against " + speeds[1]);
		UUID item = server.computeOnServer(s -> {
			ServerLevel level = s.overworld();
			level.setBlock(target, Blocks.IRON_ORE.defaultBlockState(), 3);
			level.destroyBlock(target, true, s.getPlayerList().getPlayers().get(0));
			List<ItemEntity> drops = level.getEntitiesOfClass(ItemEntity.class,
					new AABB(target).inflate(2));
			return drops.isEmpty() ? null : drops.get(0).getUUID();
		});
		check(item != null, "mining should drop an item");
		// Its speed only fades with the item's own air drag (2% a tick, every way alike); nothing pulls it down.
		double[] start = itemState(server, item);
		long startTick = server.computeOnServer(s -> s.overworld().getGameTime());
		context.waitTicks(40);
		double[] end = itemState(server, item);
		long ticks = server.computeOnServer(s -> s.overworld().getGameTime()) - startTick;
		double dragOnly = start[4] * Math.pow(0.98, ticks);
		double drift = Math.sqrt(Math.pow(end[0] - start[0], 2) + Math.pow(end[1] - start[1], 2) + Math.pow(end[2] - start[2], 2));
		OuterCraft.LOGGER.info("A mined item in {} over {} ticks: vertical speed from {} to {} (drag alone would leave {}), drifted {} blocks", plot.name(), ticks, start[4], end[4],
				dragOnly, drift);
		check(Math.abs(end[4] - dragOnly) < 0.01, "a mined item should not fall: vertical speed " + end[4] + ", drag alone would leave " + dragOnly);
		check(drift > 1 && isIn(end[0], end[1], end[2], frame), "the item should drift off and stay in the cluster: " + drift);

		// Sand stays where it is put, with nothing under it.
		BlockPos sand = new BlockPos((int) Math.floor(stand.x), (int) Math.floor(stand.y) + 3, (int) Math.floor(stand.z));
		server.runOnServer(s -> {
			s.overworld().setBlock(sand.below(), Blocks.AIR.defaultBlockState(), 3);
			s.overworld().setBlock(sand, Blocks.SAND.defaultBlockState(), 3);
		});
		context.waitTicks(10);
		boolean stayed = server.computeOnServer(s -> s.overworld().getBlockState(sand).is(Blocks.SAND));
		boolean[] boils = server.computeOnServer(s -> new boolean[] {
				s.overworld().environmentAttributes().getValue(EnvironmentAttributes.WATER_EVAPORATES, Vec3.atCenterOf(sand)),
				s.overworld().environmentAttributes().getValue(EnvironmentAttributes.WATER_EVAPORATES,
						new Vec3(universe.home().faceTransform(CubeFace.POS_Y).originX(), PlotLayout.SURFACE_Y, universe.home().faceTransform(CubeFace.POS_Y).originZ()))});
		OuterCraft.LOGGER.info("In {}: sand stayed {}, water boils away {} (on Cradle {})", plot.name(), stayed, boils[0], boils[1]);
		check(stayed, "sand should not fall in a cluster");
		check(boils[0] && !boils[1], "water should boil away in a cluster and not on Cradle");

		command(server, "gamemode creative @p");
		checkFlyingToAndFromACluster(context, server, connection, universe, universe.plots().get(1));
		command(server, "execute as @p run oc tp cradle top");
		server.runOnServer(OuterCraftClientGameTest::letPlayerHover);
		settle(context, connection);
	}

	/**
	 * Out in the star's space beside a cluster, moving with it: its near side has been sent ahead. Drift
	 * in, and it takes over (weightless, at rest relative to it but for the push in, the server agreeing,
	 * drawn against black space). Then out again past its reach, back into the star's space at the
	 * cluster's speed plus the push out, where nothing turns "up" (no up between the planets).
	 */
	static void checkFlyingToAndFromACluster(ClientGameTestContext context, TestServerContext server, TestServerConnection connection, Universe universe,
			OrbitingPlot plot) {
		BodySpec star = universe.star();
		Frame inside = Frame.of(star, plot), space = star.spaceFrame();
		FaceTransform middle = plot.transform();
		server.runOnServer(s -> {
			ServerPlayer player = s.getPlayerList().getPlayers().get(0);
			player.getAbilities().flying = false;
			player.onUpdateAbilities();
		});
		command(server, "execute as @p run oc tp " + plot.name() + " space");
		context.waitFor(mc -> isIn(mc.player.getX(), mc.player.getY(), mc.player.getZ(), space), 100);
		context.waitTicks(10);

		// Moving with it, out in the star's space, a little outside its reach.
		double[] alongside = relativeToCluster(context, plot);
		OuterCraft.LOGGER.info("Beside {} in {}'s space: {} blocks from its middle (reach {}), moving {} a tick relative to it ({} a tick in all)", plot.name(), star.name(),
				len(alongside), plot.reach(), Math.sqrt(alongside[3] * alongside[3] + alongside[4] * alongside[4] + alongside[5] * alongside[5]),
				len(Arrays.copyOfRange(spaceState(context), 3, 6)));
		check(len(alongside) > plot.reach() && len(alongside) < plot.reach() + 40, "the player should be just outside the cluster's reach: " + len(alongside));
		check(Math.abs(alongside[3]) + Math.abs(alongside[4]) + Math.abs(alongside[5]) < 0.05, "the player should be moving with the cluster");

		// The near side of the cluster has been sent ahead, before going in.
		int sentX = Math.floorDiv(middle.originX() - plot.buildRadius() + 24, 16), sentZ = Math.floorDiv(middle.originZ(), 16);
		boolean sentAhead = false;

		for (int tick = 0; tick < 100 && !sentAhead; tick++) {
			context.waitTick();
			sentAhead = context.computeOnClient(mc -> mc.level.getChunkSource().hasChunk(sentX, sentZ));
		}

		check(sentAhead, "the cluster's near side should be sent before going in");

		// Drift in at a block a tick relative to it.
		push(server, space, plot, 1, 0, 0);
		ClientHandoff.lastGravityNotice = "";
		context.waitFor(mc -> isIn(mc.player.getX(), mc.player.getY(), mc.player.getZ(), inside), 200);
		String notice = ClientHandoff.lastGravityNotice;
		double[] arrived = context.computeOnClient(mc -> {
			Vector3d p = middle.plotToBody(new Vector3d(mc.player.getX(), mc.player.getY(), mc.player.getZ()), new Vector3d());
			Vec3 v = mc.player.getDeltaMovement();
			return new double[] {p.x, p.y, p.z, v.x, v.y, v.z, mc.player.getGravity(), mc.player.getPose() == Pose.SWIMMING ? 1 : 0};
		});
		OuterCraft.LOGGER.info("Drifted into {}: \"{}\", {} blocks from its middle, moving {} {} {} in it, gravity {}", plot.name(), notice, len(arrived), arrived[3], arrived[4],
				arrived[5], arrived[6]);
		check(notice.equals("Entering " + plot.name() + " · weightless"), "going in should say so: " + notice);
		check(len(arrived) < plot.reach() && len(arrived) > plot.reach() - 8, "the player should arrive just inside the reach: " + len(arrived));
		check(Math.abs(arrived[3] - 1) < 0.05 && Math.abs(arrived[4]) < 0.05 && Math.abs(arrived[5]) < 0.05, "only the push in should be left over: " + arrived[3] + " " + arrived[4] + " " + arrived[5]);
		check(arrived[6] == 0, "nothing should pull on the player in the cluster");
		context.waitTicks(10);
		checkServerAgrees(context, server, inside, 8);
		boolean curledUp = context.computeOnClient(mc -> mc.player.getPose() == Pose.SWIMMING);
		check(curledUp, "the player should float curled up in the cluster");

		// Seen inside: the cluster's rocks (those beyond its loaded chunks from their model) against black space.
		context.runOnClient(mc -> aim(mc, new Vec3(1, -0.1, 0.05).normalize()));
		connection.waitForChunksRender();
		context.waitTicks(5);
		context.takeScreenshot("phase6c2-drifting-into-a-cluster");
		int[] drawn = context.computeOnClient(mc -> new int[] {DistantBodies.clustersDrawn, DistantBodies.rocksLeftToBlocks,
				Math.round(DistantBodies.spaceness(mc.level, mc.gameRenderer.mainCamera()) * 100)});
		OuterCraft.LOGGER.info("Inside {}: {} clusters drawn, {} of its {} rocks left to their blocks, spaceness {}%", plot.name(), drawn[0], drawn[1],
				AsteroidField.of(plot).rocks().size(), drawn[2]);
		check(drawn[0] >= 1 && drawn[2] == 100, "inside a cluster it and the others in sight should be drawn against black space");

		// Out again the way it came, faster.
		server.runOnServer(s -> {
			ServerPlayer player = s.getPlayerList().getPlayers().get(0);
			player.setDeltaMovement(-2, 0, 0);
			player.connection.send(new ClientboundSetEntityMotionPacket(player));
		});
		ClientHandoff.lastGravityNotice = "";
		context.waitFor(mc -> isIn(mc.player.getX(), mc.player.getY(), mc.player.getZ(), space), 300);
		notice = ClientHandoff.lastGravityNotice;
		double[] left = relativeToCluster(context, plot);
		OuterCraft.LOGGER.info("Drifted out of {}: \"{}\", {} blocks from its middle, moving {} {} {} relative to it", plot.name(), notice, len(left), left[3], left[4], left[5]);
		check(notice.equals("Leaving " + plot.name()), "coming out should say so: " + notice);
		check(Math.abs(left[3] + 2) < 0.05 && Math.abs(left[4]) < 0.05 && Math.abs(left[5]) < 0.05, "the cluster's own speed should come along: " + left[3] + " " + left[4] + " " + left[5]);
		context.waitTicks(10);
		checkServerAgrees(context, server, space, 24);

		// Out in the star's space nothing gives an up either (asked for on 2026-12-01): the player's "up" (not
		// the camera's, which also leans with the pitch) stays as it was.
		Vector3f upBefore = context.computeOnClient(mc -> PlayerOrientation.up(new Vector3f()));
		context.waitTicks(40);
		Vector3f upAfter = context.computeOnClient(mc -> PlayerOrientation.up(new Vector3f()));
		check(upBefore.dot(upAfter) > 0.999, "out in the star's space, nothing should turn the player's up: " + upBefore + " then " + upAfter);

		// From out here, the cluster.
		context.runOnClient(mc -> {
			double t = UniverseClock.time(mc.level);
			Vector3d toMiddle = plot.offset(star, t, new Vector3d()).sub(star.spaceTransform().plotToBody(
					new Vector3d(mc.player.getX(), mc.player.getEyeY(), mc.player.getZ()), new Vector3d()));
			aim(mc, new Vec3(toMiddle.x, toMiddle.y, toMiddle.z).normalize());
		});
		context.waitTicks(10);
		context.takeScreenshot("phase6c2-cluster-from-space");
		check(context.computeOnClient(mc -> DistantBodies.clustersDrawn) >= 1, "the cluster should be drawn from space");
	}

	/** Sets the player moving relative to a cluster: its own speed plus this, in the star's space. */
	static void push(TestServerContext server, Frame space, OrbitingPlot plot, double vx, double vy, double vz) {
		server.runOnServer(s -> {
			double t = UniverseClock.time(s.overworld());
			Vector3d v = plot.velocity(space.body(), t, new Vector3d()).add(vx, vy, vz);
			ServerPlayer player = s.getPlayerList().getPlayers().get(0);
			player.setDeltaMovement(v.x, v.y, v.z);
			player.connection.send(new ClientboundSetEntityMotionPacket(player));
		});
	}

	/** Where the client player is from a cluster's middle and how fast they move relative to it, in space's axes, from either side of its reach. */
	static double[] relativeToCluster(ClientGameTestContext context, OrbitingPlot plot) {
		double[] state = spaceState(context);
		return context.computeOnClient(mc -> {
			double t = UniverseClock.time(mc.level);
			BodySpec star = Universe.layout().star();
			Vector3d p = plot.offset(star, t, new Vector3d()), v = plot.velocity(star, t, new Vector3d());
			return new double[] {state[0] - p.x, state[1] - p.y, state[2] - p.z, state[3] - v.x, state[4] - v.y, state[5] - v.z};
		});
	}

	/** An item's position (x, y, z) and speed (vx, vy, vz) on the server, or nothing once it is gone. */
	static double[] itemState(TestServerContext server, UUID id) {
		return server.computeOnServer(s -> s.overworld().getEntity(id) instanceof ItemEntity item && item.isAlive()
				? new double[] {item.getX(), item.getY(), item.getZ(), item.getDeltaMovement().x, item.getDeltaMovement().y, item.getDeltaMovement().z}
				: new double[0]);
	}

	/** Crossing into another body's region shows whose gravity the player is now in, above the hotbar. */
	static void checkGravityNotice(ClientGameTestContext context, String expected) {
		String shown = context.computeOnClient(mc -> ClientHandoff.lastGravityNotice);
		OuterCraft.LOGGER.info("Gravity notice: {}", shown);
		check(expected.equals(shown), "the notice should say \"" + expected + "\", said \"" + shown + "\"");
		context.takeScreenshot("phase6c-" + expected.toLowerCase(Locale.ROOT).replaceAll("[^a-z]+", "-"));
	}

	/** Points the client player's view at Pebble, wherever it is in the sky of the face they stand on. */
	static void aimAtPebble(Minecraft mc, BodySpec cradle, BodySpec pebble) {
		Frame frame = Universe.layout().frameAt(mc.player.getX(), mc.player.getY(), mc.player.getZ());
		double t = UniverseClock.time(mc.level);
		Vector3d m = new Vector3d();
		Universe.layout().relativeState(pebble, cradle, t, m, null);
		Vector3d target = frame.spaceToPlot(m, t, m);
		aim(mc, new Vec3(target.x - mc.player.getX(), target.y - mc.player.getEyeY(), target.z - mc.player.getZ()).normalize());
	}

	/**
	 * 6c.2.1 milestone 2: no top speed in space, only fuel. Past the old limit a thruster still adds
	 * speed; a fast dive into Cradle comes in at its ceiling with the ground already sent, burns on the
	 * way down through the air, and lands; flying fast into an asteroid cluster finds its rock there and
	 * crashes into it. (Resistance V keeps the player alive through it all.)
	 */
	static void checkNoTopSpeedInSpace(ClientGameTestContext context, TestServerContext server, TestServerConnection connection, Universe universe) {
		BodySpec cradle = universe.home();
		FaceTransform space = cradle.spaceTransform();
		double cap = SpacePhysics.maxRocketSpeed();
		command(server, "gamemode survival @p");
		command(server, "effect give @p minecraft:resistance 600 4 true");
		command(server, "effect give @p minecraft:fire_resistance 600 0 true");
		command(server, "effect give @p minecraft:water_breathing 600 0 true");

		// Already twice as fast as a thruster could once take you, thrusting the same way still adds speed.
		command(server, "item replace entity @p weapon.mainhand with outercraft:thruster[outercraft:thrust=3,outercraft:fuel=600]");
		launch(server, space.originX() + 0.5, space.originY() + cradle.ceilingRadius() + 3000, space.originZ() + 0.5, 0, 0, 2 * cap);
		context.waitFor(mc -> isIn(mc.player.getX(), mc.player.getY(), mc.player.getZ(), cradle.spaceFrame()), 100);
		context.waitTicks(5);
		double before = context.computeOnClient(mc -> mc.player.getDeltaMovement().length());
		holdThruster(context, 10);
		double after = context.computeOnClient(mc -> mc.player.getDeltaMovement().length());
		OuterCraft.LOGGER.info("Thrusting in space at {} (the old limit was {}): speed went to {}", before, cap, after);
		check(before > 1.9 * cap && after > before + 0.5, "past the old top speed a thruster should still add speed in space: " + before + " -> " + after);
		checkServerAgrees(context, server, cradle.spaceFrame(), 2 * after + 4);

		// A dive straight down at Cradle at 30 blocks a tick, from 3,000 blocks above its ceiling (five seconds
		// out), without Fire Resistance, so the re-entry fire burns (Resistance V takes the harm away, not the burning).
		double dive = 30;
		command(server, "effect clear @p minecraft:fire_resistance");
		// Straight at the middle of Cradle's top face (land, where players first appear) as it will be when
		// the dive arrives: Cradle turns, so where that is in space depends on the time.
		FaceTransform homeTop = cradle.faceTransform(CubeFace.POS_Y);
		Vector3d down = cradle.frame(CubeFace.POS_Y).plotToSpace(new Vector3d(homeTop.originX() + 0.5, homeTop.originY() + cradle.halfWidth(), homeTop.originZ() + 0.5),
				clientTime(context) + (3000 + cradle.ceilingRadius() - cradle.halfWidth()) / dive, new Vector3d()).normalize();
		Vector3d from = new Vector3d(down).mul(cradle.ceilingRadius() + 3000);
		launch(server, space.originX() + from.x, space.originY() + from.y, space.originZ() + from.z, -dive * down.x, -dive * down.y, -dive * down.z);
		context.waitFor(mc -> isIn(mc.player.getX(), mc.player.getY(), mc.player.getZ(), cradle.spaceFrame()), 100);
		context.waitFor(mc -> !isIn(mc.player.getX(), mc.player.getY(), mc.player.getZ(), cradle.spaceFrame()), 300);
		// Just through the ceiling: which chunks of the ground the client already has, round here and
		// in other faces' maps (diving near an edge, the ground may be the neighboring face's).
		Set<Long> loadedAtCrossing = context.computeOnClient(mc -> {
			Set<Long> loaded = new HashSet<>();
			int cx = mc.player.getBlockX() >> 4, cz = mc.player.getBlockZ() >> 4;

			for (long far : ((FarChunks) mc.level.getChunkSource()).outercraft$farChunkKeys()) {
				loaded.add(far);
			}

			for (int dx = -24; dx <= 24; dx++) {
				for (int dz = -24; dz <= 24; dz++) {
					if (mc.level.getChunkSource().getChunk(cx + dx, cz + dz, false) != null) {
						loaded.add(ChunkPos.pack(cx + dx, cz + dz));
					}
				}
			}

			return loaded;
		});
		double crossedAt = context.computeOnClient(mc -> mc.player.getY() - PlotLayout.SURFACE_Y);
		// Through the first burns the player keeps moving as they were: slowed by the air, never flung
		// off (each burn used to send the server's stale copy of their velocity back to them).
		double fastestGain = 0, sharpestTurn = 0;
		// (Velocities are compared only within one face's map: crossing an edge onto the next face, the
		// same motion is told in that face's axes.)
		Vec3 last = context.computeOnClient(mc -> mc.player.getDeltaMovement());
		Frame lastFrame = context.computeOnClient(mc -> universe.frameAt(mc.player.getX(), mc.player.getY(), mc.player.getZ()));
		boolean hurt = false;
		StringBuilder trace = new StringBuilder();

		for (int tick = 0; tick < 24; tick++) {
			context.waitTick();
			Vec3 now = context.computeOnClient(mc -> mc.player.getDeltaMovement());
			Frame frame = context.computeOnClient(mc -> universe.frameAt(mc.player.getX(), mc.player.getY(), mc.player.getZ()));
			int hurtTime = context.computeOnClient(mc -> mc.player.hurtTime);
			// Only in free flight: landing or meeting a hillside stops the player as it should.
			boolean touching = context.computeOnClient(mc -> mc.player.onGround() || mc.player.horizontalCollision || mc.player.verticalCollision || mc.player.isInWater());
			hurt |= hurtTime > 0;
			trace.append(String.format(Locale.ROOT, " | %.1f %.1f %.1f%s%s%s", now.x, now.y, now.z, hurtTime == 10 ? " burned" : "", touching ? " touching" : "",
					Objects.equals(frame, lastFrame) ? "" : " (onto " + (frame == null ? "?" : frame.face() == null ? "space" : frame.face().friendlyName()) + ")"));

			if (last.length() > 1 && now.length() > 1 && Objects.equals(frame, lastFrame) && !touching) {
				fastestGain = Math.max(fastestGain, now.length() - last.length());
				sharpestTurn = Math.max(sharpestTurn, Math.toDegrees(Math.acos(Math.clamp(last.normalize().dot(now.normalize()), -1, 1))));
			}

			last = now;
			lastFrame = frame;
		}

		OuterCraft.LOGGER.info("Through the re-entry fire: burned {}, speed gained at most {} in a tick, turned at most {} degrees in one{}", hurt, fastestGain, sharpestTurn, trace);
		check(hurt, "the re-entry fire should burn the player (Fire Resistance was taken away)");
		check(fastestGain < 0.2 && sharpestTurn < 10, "burning should not fling the player: speed gained " + fastestGain + " in a tick, turned " + sharpestTurn + " degrees");
		boolean burning = server.computeOnServer(s -> s.getPlayerList().getPlayers().get(0).isOnFire());
		context.waitFor(mc -> mc.player.onGround() || mc.player.isInWater(), 200);
		context.waitTicks(20);
		long landingChunk = context.computeOnClient(mc -> ChunkPos.pack(mc.player.getBlockX() >> 4, mc.player.getBlockZ() >> 4));
		String landed = context.computeOnClient(mc -> (mc.player.onGround() ? "grounded" : mc.player.isInWater() ? "swimming" : "airborne") + " on " + Universe.layout().geometry().faceAt(mc.player.getBlockX()).friendlyName() + " at height "
				+ (int) (mc.player.getY() - PlotLayout.SURFACE_Y));
		boolean groundWasThere = loadedAtCrossing.contains(landingChunk);
		OuterCraft.LOGGER.info("Diving into Cradle at {}: through the ceiling at height {} with {} chunks of ground already there, the one landed on among them: {}; burning {}; then {}",
				dive, (int) crossedAt, loadedAtCrossing.size(), groundWasThere, burning, landed);
		check(groundWasThere, "the ground a fast dive lands on should already be there when it comes through the ceiling (" + loadedAtCrossing.size() + " chunks were)");
		check(burning, "coming down fast through Cradle's air should set the player burning");
		check((landed.startsWith("grounded") || landed.startsWith("swimming")) && context.computeOnClient(mc -> Math.abs(mc.player.getDeltaMovement().y)) < 0.5,
				"after the dive the player should have come to rest on the ground or in water: " + landed);
		Frame landedIn = context.computeOnClient(mc -> universe.frameAt(mc.player.getX(), mc.player.getY(), mc.player.getZ()));
		checkServerAgrees(context, server, landedIn, 3);
		command(server, "extinguish @p");

		// Into a cluster of the belt at 40 blocks a tick, straight at its biggest rock, from 2,500 blocks off.
		BodySpec star = universe.star();
		OrbitingPlot cluster = universe.plots().get(0);
		AsteroidField.Rock rock = AsteroidField.of(cluster).rocks().stream()
				.max(Comparator.comparingDouble(AsteroidField.Rock::radius)).orElseThrow();
		double t = clientTime(context) + 5;
		Vector3d middle = cluster.offset(star, t, new Vector3d()), drift = cluster.velocity(star, t, new Vector3d());
		Vector3d target = new Vector3d(middle).add(rock.x(), rock.y(), rock.z());
		Vector3d way = new Vector3d(1, 0.2, 0.3).normalize();
		Vector3d start = star.spaceTransform().bodyToPlot(new Vector3d(target).fma(-2500, way), new Vector3d());
		long crashesBefore = SpacePhysics.lastCrashMillis;
		launch(server, start.x, start.y, start.z, drift.x + 40 * way.x, drift.y + 40 * way.y, drift.z + 40 * way.z);
		context.waitFor(mc -> isIn(mc.player.getX(), mc.player.getY(), mc.player.getZ(), star.spaceFrame()), 100);
		context.waitFor(mc -> universe.frameAt(mc.player.getX(), mc.player.getY(), mc.player.getZ()) != null && universe.frameAt(mc.player.getX(), mc.player.getY(), mc.player.getZ()).isPlot(), 200);
		String inCluster = context.computeOnClient(mc -> {
			int loaded = 0;

			for (int dx = -2; dx <= 2; dx++) {
				for (int dz = -2; dz <= 2; dz++) {
					LevelChunk chunk = mc.level.getChunkSource().getChunk((mc.player.getBlockX() >> 4) + dx, (mc.player.getBlockZ() >> 4) + dz, false);
					loaded += chunk != null ? 1 : 0;
				}
			}

			return loaded + " of 25 chunks round the player there on coming in, " + ClientHandoff.lastGravityNotice;
		});

		context.waitFor(mc -> SpacePhysics.lastCrashMillis != crashesBefore, 100);
		float crash = SpacePhysics.lastCrashDamage;
		OuterCraft.LOGGER.info("Flying into {} at 40 blocks a tick: {}; crashed into its rock for {} damage", cluster.name(), inCluster, crash);
		check(!inCluster.startsWith("0 "), "a cluster's rock should be sent ahead of someone flying into it fast: " + inCluster);
		check(crash > 100, "flying into rock at 40 blocks a tick should be a deadly crash, was " + crash);

		command(server, "effect clear @p");
		command(server, "gamemode creative @p");
		command(server, "execute as @p run oc tp cradle top");
		settle(context, connection);
		server.runOnServer(OuterCraftClientGameTest::letPlayerHover);
	}

	/** The client player's position relative to the body (x, y, z), speed, and the game time. */
	static double[] flightState(ClientGameTestContext context, FaceTransform map) {
		return context.computeOnClient(mc -> {
			Vector3d p = map.plotToBody(new Vector3d(mc.player.getX(), mc.player.getY(), mc.player.getZ()), new Vector3d());
			return new double[] {p.x, p.y, p.z, mc.player.getDeltaMovement().length(), UniverseClock.time(mc.level)};
		});
	}

	/**
	 * Where the client player is from the center of the body whose frame they are in, in space's fixed
	 * axes (x, y, z), and how fast they really move in those axes, the ground's own speed included on a
	 * face (vx, vy, vz).
	 */
	static double[] spaceState(ClientGameTestContext context) {
		return context.computeOnClient(mc -> {
			Frame frame = Universe.layout().frameAt(mc.player.getX(), mc.player.getY(), mc.player.getZ());
			double t = UniverseClock.time(mc.level);
			Vector3d p = frame.plotToSpace(new Vector3d(mc.player.getX(), mc.player.getY(), mc.player.getZ()), t, new Vector3d());
			Vec3 m = mc.player.getDeltaMovement();
			Vector3d v = frame.directionToSpace(new Vector3d(m.x, m.y, m.z), t, new Vector3d());

			if (frame.isFace()) {
				v.add(frame.body().spin().groundVelocity(p, new Vector3d()));
			} else if (frame.isPlot()) {
				v.add(frame.plot().velocity(frame.body(), t, new Vector3d()));
			}

			return new double[] {p.x, p.y, p.z, v.x, v.y, v.z};
		});
	}

	/** Where the client player is in the own, turning axes of the body whose frame they are in (x, y, z), and their speed in that frame. */
	static double[] bodyState(ClientGameTestContext context) {
		return context.computeOnClient(mc -> {
			Frame frame = Universe.layout().frameAt(mc.player.getX(), mc.player.getY(), mc.player.getZ());
			double t = UniverseClock.time(mc.level);
			Vector3d p = frame.plotToSpace(new Vector3d(mc.player.getX(), mc.player.getY(), mc.player.getZ()), t, new Vector3d());
			frame.body().spin().toBody(p, t, p);
			return new double[] {p.x, p.y, p.z, mc.player.getDeltaMovement().length()};
		});
	}

	static double len(double[] state) {
		return Math.sqrt(state[0] * state[0] + state[1] * state[1] + state[2] * state[2]);
	}

	/**
	 * Stands the player at a place looking at a point as the view shows it: near an edge the view leans
	 * over it, so the look is set, then corrected by how far the camera's own forward is off the point.
	 */
	static void lookThroughTheLean(ClientGameTestContext context, TestServerContext server, Vector3d stand, Vector3d at) {
		Vector3d way = at.sub(stand.x, stand.y + 1.62, stand.z, new Vector3d());
		float yaw = lookYaw(way), pitch = lookPitch(way);

		for (int i = 0; i < 4; i++) {
			teleport(server, stand.x, stand.y, stand.z, yaw, pitch);
			context.waitTicks(10);
			float[] off = context.computeOnClient(mc -> {
				Vec3 camera = mc.gameRenderer.mainCamera().position();
				Vector3fc forward = mc.gameRenderer.mainCamera().forwardVector();
				Vector3d wanted = new Vector3d(at.x - camera.x, at.y - camera.y, at.z - camera.z);
				Vector3d seen = new Vector3d(forward.x(), forward.y(), forward.z());
				return new float[] {Mth.wrapDegrees(lookYaw(wanted) - lookYaw(seen)), lookPitch(wanted) - lookPitch(seen)};
			});

			OuterCraft.LOGGER.info("Looking through the lean at {}: off by {} {}", at, off[0], off[1]);

			if (Math.abs(off[0]) < 0.2f && Math.abs(off[1]) < 0.2f) {
				return;
			}

			yaw += off[0];
			pitch = Math.clamp(pitch + off[1], -90f, 90f);
		}

		teleport(server, stand.x, stand.y, stand.z, yaw, pitch);
		context.waitTicks(10);
	}

	/** The game's pitch for looking along a direction (down is positive). */
	static float lookPitch(Vector3d way) {
		return (float) -Math.toDegrees(Math.atan2(way.y, Math.sqrt(way.x * way.x + way.z * way.z)));
	}
}
