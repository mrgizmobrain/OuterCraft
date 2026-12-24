package dev.outercraft.test;

import java.lang.reflect.Field;
import java.util.Arrays;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;

import org.joml.Vector3d;

import net.fabricmc.fabric.api.client.gametest.v1.context.ClientGameTestContext;
import net.fabricmc.fabric.api.client.gametest.v1.context.TestServerConnection;
import net.fabricmc.fabric.api.client.gametest.v1.context.TestServerContext;
import net.minecraft.client.DeltaTracker;
import net.minecraft.client.InactivityFpsLimit;
import net.minecraft.client.Minecraft;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.item.FallingBlockEntity;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.level.Level;

import dev.outercraft.OuterCraft;
import dev.outercraft.client.compat.sodium.FoldedSodium;
import dev.outercraft.client.debug.FrameProbe;
import dev.outercraft.client.debug.SlowFrames;
import dev.outercraft.client.handoff.ClientHandoff;
import dev.outercraft.client.handoff.LightCatchUp;
import dev.outercraft.client.nether.BlackHoleRenderer;
import dev.outercraft.client.render.FarGroundRenderer;
import dev.outercraft.client.render.InterstellarStars;
import dev.outercraft.client.render.seam.FoldedFaces;
import dev.outercraft.client.render.seam.SeamMeshing;
import dev.outercraft.command.OuterCraftCommands;
import dev.outercraft.debug.Costs;
import dev.outercraft.galaxy.Galaxy;
import dev.outercraft.math.CubeFace;
import dev.outercraft.math.FaceTransform;
import dev.outercraft.universe.BodySpec;
import dev.outercraft.universe.Frame;
import dev.outercraft.universe.PlotLayout;
import dev.outercraft.universe.Universe;

import static dev.outercraft.test.OuterCraftClientGameTest.*;

/** Frame times, server ticks and traffic in places that stress different parts, and memory after travelling. Sections of {@link OuterCraftClientGameTest}. */
final class PerformanceChecks {
	private PerformanceChecks() {
	}

	/**
	 * Travelling round the whole system and coming home must not leave the chunks of everywhere visited
	 * loaded: after a while back on Cradle the server holds about what it held before setting out.
	 */
	static void checkMemoryAfterTravelling(ClientGameTestContext context, TestServerContext server, TestServerConnection connection, Universe universe) {
		server.runOnServer(OuterCraftClientGameTest::letPlayerHover);
		command(server, "execute as @p run oc tp cradle top");
		settle(context, connection);
		context.waitTicks(200);
		int before = server.computeOnServer(s -> s.overworld().getChunkSource().getLoadedChunksCount());
		OuterCraft.LOGGER.info("Before travelling: {}", memory(context, server));

		for (BodySpec body : universe.bodies()) {
			String where = body.name().toLowerCase(Locale.ROOT) + (body.hasSurface() ? " east" : " space");
			command(server, "execute as @p run oc tp " + where);

			if (body.hasSurface()) {
				settle(context, connection);
			}

			context.waitTicks(40);
			OuterCraft.LOGGER.info("  at {}: {}", where, memory(context, server));
		}

		command(server, "execute as @p run oc tp cradle top");
		settle(context, connection);
		context.waitTicks(600);
		int after = server.computeOnServer(s -> s.overworld().getChunkSource().getLoadedChunksCount());
		OuterCraft.LOGGER.info("Back on Cradle 30 s later: {}", memory(context, server));
		check(after < 2 * before + 500, "travelling should not leave chunks loaded: " + before + " before, " + after + " after");
	}

	/**
	 * Frame times in four places, with the frame-rate cap and vsync off and the render distance the
	 * playtest used, so the mod's own cost shows. Logged, not checked: machines differ.
	 */
	static void measurePerformance(ClientGameTestContext context, TestServerContext server, TestServerConnection connection) {
		int[] before = context.computeOnClient(mc -> new int[] {mc.options.framerateLimit().get(), mc.options.renderDistance().get()});
		boolean vsyncBefore = context.computeOnClient(mc -> mc.options.enableVsync().get());
		InactivityFpsLimit inactivityBefore = context.computeOnClient(mc -> mc.options.inactivityFpsLimit().get());
		context.runOnClient(mc -> {
			mc.options.framerateLimit().set(260);
			mc.options.enableVsync().set(false);
			mc.options.renderDistance().set(OuterCraftClientGameTest.VIEW);
			mc.options.broadcastOptions();
			// Otherwise the game drops to 30 frames a second when nobody has touched the keyboard for a while.
			mc.options.inactivityFpsLimit().set(InactivityFpsLimit.MINIMIZED);
		});
		BodySpec cradle = Universe.layout().home(), pebble = Universe.layout().body(1);
		FaceTransform cradleTop = cradle.faceTransform(CubeFace.POS_Y), pebbleTop = pebble.faceTransform(CubeFace.POS_Y);
		server.runOnServer(OuterCraftClientGameTest::letPlayerHover);

		teleport(server, cradleTop.originX() + 0.5, PlotLayout.SURFACE_Y + 4, cradleTop.originZ() + 0.5, 0, 10);
		measureFrames(context, server, connection, "middle of Cradle's top face");
		// The same with the far ground hidden: what it costs (with a shader pack, drawn into its picture and its shadows).
		context.runOnClient(mc -> FarGroundRenderer.hideGround = true);
		measureFrames(context, server, connection, "middle of Cradle's top face, its far ground hidden");
		context.runOnClient(mc -> FarGroundRenderer.hideGround = false);

		teleport(server, cradleTop.originX() + cradle.halfWidth() - 6.5, PlotLayout.SURFACE_Y + 4, cradleTop.originZ() + 0.5, -90, 25);
		measureFrames(context, server, connection, "near Cradle's east edge, looking over it");
		// What falls and lies about there (the performance pass, 2026-12-19: hundreds of items piled up near the edge).
		String pile = server.computeOnServer(s -> {
			ServerLevel level = s.overworld();
			Map<String, Integer> kinds = new TreeMap<>();
			StringBuilder some = new StringBuilder();
			int shown = 0;

			for (Entity entity : level.getAllEntities()) {
				String kind = entity instanceof ItemEntity item ? "item " + item.getItem().getItem()
						: entity instanceof FallingBlockEntity falling ? "falling " + falling.getBlockState() : null;

				if (kind == null) {
					continue;
				}

				kinds.merge(kind, 1, Integer::sum);

				if (shown < 12 && (entity instanceof FallingBlockEntity || shown < 6)) {
					shown++;
					Frame frame = Universe.layout().frameAt(entity.getX(), entity.getY(), entity.getZ());
					Vector3d local = frame == null ? null : new Vector3d(entity.getX() - frame.transform().originX(), entity.getY() - frame.transform().originY(), entity.getZ() - frame.transform().originZ());
					some.append(String.format(Locale.ROOT, "%n    %s at %.1f %.1f %.1f (%s, local %s), moving %s, %d ticks old", kind, entity.getX(), entity.getY(), entity.getZ(),
							frame == null ? "no frame" : frame.body().name() + " " + frame.face(), local == null ? "-" : String.format(Locale.ROOT, "%.1f %.1f %.1f", local.x, local.y, local.z),
							entity.getDeltaMovement(), entity.tickCount));
				}
			}

			return " " + kinds + some;
		});
		OuterCraft.LOGGER.info("  near Cradle's east edge: {}", pile);

		teleport(server, pebbleTop.originX() + 0.5, PlotLayout.SURFACE_Y + 4, pebbleTop.originZ() + 0.5, 0, 10);
		measureFrames(context, server, connection, "middle of Pebble's top face");

		// Walk off Pebble's top face onto its east face, measuring from just before the crossing (over a
		// stretch of the edge made flat, so no hill is in the way).
		flattenEdge(server, pebble, CubeFace.POS_Y, CubeFace.POS_X, -4, 4);
		server.runOnServer(s -> {
			ServerPlayer player = s.getPlayerList().getPlayers().get(0);
			player.getAbilities().flying = false;
			player.onUpdateAbilities();
		});
		teleport(server, pebbleTop.originX() + pebble.halfWidth() - 3.5, PlotLayout.SURFACE_Y, pebbleTop.originZ() + 0.5, -90, 0);
		context.waitTicks(40);
		context.waitTicks(100);
		FrameProbe.reset();
		context.runOnClient(mc -> {
			LightCatchUp.reset();
			SeamMeshing.viewNanos.set(0);
			FoldedFaces.gameBuildsNearby.reset();
			FoldedFaces.handedOver.reset();
			FoldedFaces.takenBack.reset();
			FoldedFaces.missedEmpty.reset();
			FoldedFaces.handedStale.reset();
			FoldedFaces.missedNoChunk.reset();
			FoldedFaces.missedNotHeld.reset();
			FoldedFaces.missedNotBuilt.reset();

			if (FoldedFaces.SODIUM) {
				FoldedSodium.swaps = 0;
				FoldedSodium.builds.reset();
				FoldedSodium.buildsNearby.reset();
			}
		});
		Costs.reset();
		SlowFrames.thresholdNanos = 20_000_000L;
		long[] gcBefore = garbageCollection();
		// With -Pprofile=<file>, a recording of the crossing too (<file>-edge.jfr): what is made and thrown away (2026-12-20).
		String profile = System.getProperty("outercraft.profile", "");

		if (!profile.isEmpty()) {
			diagnose("jfrStart", "name=edge", "settings=profile", "filename=" + profile.replace(".jfr", "") + "-edge.jfr");
		}

		SlowFrames.arm(true);
		context.getInput().holdKey(options -> options.keyUp);
		context.waitFor(mc -> Universe.layout().geometry().faceAt(mc.player.getBlockX()) == CubeFace.POS_X, 100);
		context.waitTicks(60);
		context.getInput().releaseKey(options -> options.keyUp);
		SlowFrames.arm(false);

		if (!profile.isEmpty()) {
			diagnose("jfrStop", "name=edge");
		}

		SlowFrames.thresholdNanos = 40_000_000L;
		OuterCraft.LOGGER.info("  slow frames written to debug/: {}; the client's own work at most {} ms in a frame (leaving out waiting for the server's tick, which the test framework keeps in step)",
				SlowFrames.saved.get(), SlowFrames.slowestOwn.get() / 1e6);
		OuterCraft.LOGGER.info("Performance, walking over an edge of Pebble (3 s from just before crossing): {}", (Object) context.computeOnClient(mc -> FrameProbe.stats().toString()));
		// The light that comes with the new face's chunks, worked through a few milliseconds a frame (2026-12-20: all at once, 40 ms).
		int[] light = context.computeOnClient(mc -> new int[] {LightCatchUp.mostWaiting, (int) (LightCatchUp.longestNanos / 1000)});
		long[] gcAfter = garbageCollection();
		OuterCraft.LOGGER.info("  light updates: at most {} waiting, at most {} ms a frame on them; garbage collection meanwhile: {} times, {} ms in all", light[0], light[1] / 1000.0,
				gcAfter[0] - gcBefore[0], gcAfter[1] - gcBefore[1]);
		OuterCraft.LOGGER.info("  the client's OuterCraft hooks over the crossing:{}", Costs.report("client"));
		// (Unless a collection may have stopped the game while one was being done: the slowest then is no measure of them.)
		check(light[1] < 6000 || light[1] / 1000 < gcAfter[1] - gcBefore[1], "the light updates crossing an edge should be worked through a few milliseconds a frame, took " + light[1] / 1000.0 + " ms in one");
		OuterCraft.LOGGER.info("  crossed at {} (epoch ms); the crossing itself took {} ms (placing the player {} ms, turning and fitting them {} ms)",
				context.computeOnClient(mc -> ClientHandoff.lastCrossingMillis), context.computeOnClient(mc -> ClientHandoff.lastCrossingNanos / 1e6),
				context.computeOnClient(mc -> ClientHandoff.lastCrossingPlaceNanos / 1e6), context.computeOnClient(mc -> ClientHandoff.lastCrossingFitNanos / 1e6));
		OuterCraft.LOGGER.info("  slowest frames: {}; re-sorting chunks took {} ms; neighboring-face snapshots {} ms in all",
				context.computeOnClient(mc -> FrameProbe.worst(5)),
				context.computeOnClient(mc -> ClientHandoff.lastChunkReorganizeNanos / 1e6),
				context.computeOnClient(mc -> SeamMeshing.viewNanos.get() / 1e6));
		// Folded faces (6i): crossing hands the terrain already built for the new face to the game's sections,
		// and keeps the old face's, so nothing near the player has to be built.
		long[] folding = context.computeOnClient(mc -> new long[] {FoldedFaces.handedOver.sum(),
				FoldedFaces.takenBack.sum(), FoldedFaces.gameBuildsNearby.sum()});
		OuterCraft.LOGGER.info("  folded faces: {} sections' terrain handed to the game at the crossing, {} kept from the face left; the game built {} sections within {} blocks",
				folding[0], folding[1], folding[2], FoldedFaces.NEARBY);
		String missed = context.computeOnClient(mc -> Arrays.toString(new long[] {FoldedFaces.missedEmpty.sum(), FoldedFaces.missedNoChunk.sum(), FoldedFaces.missedNotHeld.sum(), FoldedFaces.missedNotBuilt.sum()}));
		OuterCraft.LOGGER.info("  nearby sections with nothing to take (all air, no chunk, not held, not built yet): {}", missed);
		OuterCraft.LOGGER.info("  handed over though changed since built: {}", FoldedFaces.handedStale.sum());

		if (FoldedFaces.ACTIVE) {
			check(folding[0] > 50 && folding[1] > 50, "crossing should hand over the terrain built for the new face and keep the old face's: " + Arrays.toString(folding));
		}

		if (FoldedFaces.SODIUM) {
			long[] sodium = context.computeOnClient(mc -> new long[] {FoldedSodium.swaps, FoldedSodium.builds.sum(),
					FoldedSodium.buildsNearby.sum()});
			OuterCraft.LOGGER.info("  with Sodium: {} swaps of the face drawn as its own; it built {} sections of the camera's face, {} within {} blocks", sodium[0], sodium[1], sodium[2],
					FoldedFaces.NEARBY);
			check(sodium[0] >= 1, "crossing should swap which face's terrain Sodium draws as its own");
		}

		Runtime runtime = Runtime.getRuntime();
		OuterCraft.LOGGER.info("Memory: {} MB in use of {} MB allowed", (runtime.totalMemory() - runtime.freeMemory()) >> 20, runtime.maxMemory() >> 20);

		// More places (2026-12-19): in orbit, out between the stars, in the Nether by its black hole, and the End's main
		// island, which OuterCraft leaves as it is (no sky of bodies, no far ground, no folded faces): as near a plain
		// world as this one has, to set the rest against.
		server.runOnServer(OuterCraftClientGameTest::letPlayerHover);
		command(server, "execute as @p at @s run oc orbit cradle 40");
		context.waitTicks(20);
		context.runOnClient(mc -> mc.player.setXRot(58));
		measureFrames(context, server, connection, "in orbit over Cradle, looking down at it");
		Galaxy galaxy = server.computeOnServer(s -> Galaxy.of(Universe.layout()));
		command(server, "execute as @p at @s run oc go " + galaxy.name(1) + " outside");
		context.waitTicks(20);
		measureFrames(context, server, connection, "out between the stars, by a system");
		command(server, "gamemode creative @p");
		command(server, "execute as @p at @s run oc blackhole 400");
		context.waitTicks(20);
		measureFrames(context, server, connection, "in the Nether's band, 400 blocks from the black hole, looking at it");
		// Its pull draws one in meanwhile, flying or not: how near it was by the end, and how much of the view it filled.
		OuterCraft.LOGGER.info("  the black hole {} blocks off by the end", (Object) context.computeOnClient(mc -> Math.round(BlackHoleRenderer.distance)));
		// (A spectator, as it would have one in within the fifteen seconds otherwise.)
		command(server, "gamemode spectator @p");
		command(server, "execute as @p at @s run oc blackhole 120");
		context.waitTicks(20);
		measureFrames(context, server, connection, "in the Nether's band, 120 blocks from the black hole, its lens filling much of the view");
		OuterCraft.LOGGER.info("  the black hole {} blocks off by the end", (Object) context.computeOnClient(mc -> Math.round(BlackHoleRenderer.distance)));
		command(server, "gamemode creative @p");
		server.runOnServer(s -> {
			ServerPlayer player = s.getPlayerList().getPlayers().get(0);
			player.teleportTo(s.getLevel(Level.END), 0.5, 90, 70.5, Set.of(), 180, 15, true);
			player.getAbilities().flying = true;
			player.onUpdateAbilities();
		});
		measureFrames(context, server, connection, "the End's main island (no OuterCraft sky, far ground or folded faces)");
		server.runOnServer(s -> {
			ServerPlayer player = s.getPlayerList().getPlayers().get(0);
			player.teleportTo(s.overworld(), cradleTop.originX() + 0.5, PlotLayout.SURFACE_Y + 4, cradleTop.originZ() + 0.5, Set.of(), 0, 10, true);
		});
		context.waitFor(mc -> mc.level != null && mc.level.dimension() == Level.OVERWORLD, 600);
		context.waitTicks(40);
		server.runOnServer(OuterCraftClientGameTest::letPlayerHover);
		context.runOnClient(mc -> {
			mc.options.framerateLimit().set(before[0]);
			mc.options.renderDistance().set(before[1]);
			mc.options.broadcastOptions();
			mc.options.enableVsync().set(vsyncBefore);
			mc.options.inactivityFpsLimit().set(inactivityBefore);
		});
		context.waitTicks(40);
	}

	/**
	 * Sets the client's game clock back to just after the server's tick. After a stall the server drops the ticks it
	 * fell behind by ("Can't keep up!") while the client's clock keeps them, and in the tests' lockstep (each client
	 * tick waits for the server's) the client then has a tick due in every frame and waits most of 50 ms in each: held
	 * to 20 frames a second, which a game never is (found on 2026-12-19, in the Nether and between the stars).
	 */
	static void realignClientClock(Minecraft minecraft) {
		try {
			Field residual = DeltaTracker.Timer.class.getDeclaredField("deltaTickResidual");
			residual.setAccessible(true);
			residual.setFloat(minecraft.getDeltaTracker(), -0.9f);
		} catch (ReflectiveOperationException e) {
			OuterCraft.LOGGER.warn("Couldn't set the client's game clock back", e);
		}
	}

	/**
	 * Lets a teleport settle and the surroundings load and draw, then logs frame times over five seconds. A game tick
	 * here waits for the test's step with the server, so the frames with no tick in them tell what drawing takes.
	 */
	static void measureFrames(ClientGameTestContext context, TestServerContext server, TestServerConnection connection, String where) {
		// Time to load and draw the surroundings (waiting for every chunk to be drawn can take minutes at this distance).
		context.waitTicks(200);
		context.runOnClient(PerformanceChecks::realignClientClock);
		context.waitTicks(5);
		FrameProbe.reset();
		// OuterCraft's own hooks on both sides (see Costs; the performance pass, 2026-12-19).
		Costs.reset();
		// With -Pprofile=<file>, where each thread's time goes while measuring, a recording a place (<file>-<n>.jfr).
		String profile = System.getProperty("outercraft.profile", "");
		int place = ++measuredPlaces;
		long runsBefore = FarGroundRenderer.drawRuns;
		int readoutsBefore = InterstellarStars.readoutsWorkedOut;

		if (!profile.isEmpty()) {
			diagnose("jfrStart", "name=place" + place, "settings=profile", "filename=" + profile.replace(".jfr", "") + "-" + place + ".jfr");
		}

		context.waitTicks(100);

		if (!profile.isEmpty()) {
			diagnose("jfrStop", "name=place" + place);
		}

		OuterCraft.LOGGER.info("Performance, {}: {}", where, (Object) context.computeOnClient(mc -> FrameProbe.stats().toString()));
		// How much of the ground the game draws itself (with Sodium, by face: how many sections there are, and how many are in the picture).
		if (FoldedSodium.ACTIVE) {
			OuterCraft.LOGGER.info("  sections: {}", (Object) context.computeOnClient(mc -> {
				StringBuilder out = new StringBuilder();

				for (FoldedSodium.FaceTerrain terrain : FoldedSodium.all()) {
					if (terrain.manager.getTotalSections() > 0) {
						out.append(terrain.key.layer() != null ? terrain.key.layer() : terrain.key.face() == null ? "space" : terrain.key.body().name() + " " + terrain.key.face())
								.append(' ').append(terrain.manager.getTotalSections()).append(", ").append(terrain.manager.getVisibleChunkCount()).append(" drawn; ");
					}
				}

				return out.append(FoldedSodium.foldedShadowSectionsLastFrame).append(" of other faces in a shader pack's shadow map").toString();
			}));
		}

		long runs = FarGroundRenderer.drawRuns - runsBefore;
		// Out between the stars, standing still, the readout is worked out once a tick, not every frame (2026-12-19).
		int readouts = InterstellarStars.readoutsWorkedOut - readoutsBefore;
		check(readouts <= 2 * 100 + 20, "Performance, " + where + ": the stars readout worked out " + readouts + " times in 100 ticks");
		OuterCraft.LOGGER.info("  far ground: {} patches, {} of them out of view and {} past the horizon; in a shader pack's shadow pass {} drawn, {} out of its view; "
				+ "{} runs of quads drawn a second; {} MB of graphics memory in a buffer of {} MB (packed smaller {} times so far)",
				FarGroundRenderer.groundPiecesDrawn(), FarGroundRenderer.piecesBehind,
				FarGroundRenderer.piecesPastHorizon, FarGroundRenderer.shadowPiecesDrawn,
				FarGroundRenderer.shadowPiecesCulled, runs / 5, FarGroundRenderer.groundArenaUsed() >> 20,
				FarGroundRenderer.groundArenaSize() >> 20, FarGroundRenderer.groundArenaCompactions());
		long arenaUsed = FarGroundRenderer.groundArenaUsed(), arenaSize = FarGroundRenderer.groundArenaSize();
		check(arenaSize <= 2 * arenaUsed + (64L << 20), "Performance, " + where + ": the far ground's buffer is " + (arenaSize >> 20) + " MB for " + (arenaUsed >> 20) + " MB in it");
		// Packed vertices (the far ground without a shader pack, 2026-12-19) all within the reach of their 16-bit places.
		check(FarGroundRenderer.packedOutOfReach.get() == 0, "Performance, " + where + ": " + FarGroundRenderer.packedOutOfReach + " far ground vertices out of a packed place's reach");
		OuterCraft.LOGGER.info("  the client's OuterCraft hooks:{}", Costs.report("client"));
		OuterCraft.LOGGER.info("  {}", server.computeOnServer(OuterCraftCommands::perfReport));
	}

	/** How many times the garbage collectors have stopped the game, and how long in all (milliseconds; G1's concurrent work left out). */
	static long[] garbageCollection() {
		long count = 0, time = 0;

		for (java.lang.management.GarbageCollectorMXBean bean : java.lang.management.ManagementFactory.getGarbageCollectorMXBeans()) {
			if (bean.getName().contains("Concurrent")) {
				continue;
			}

			count += Math.max(0, bean.getCollectionCount());
			time += Math.max(0, bean.getCollectionTime());
		}

		return new long[] {count, time};
	}
}
