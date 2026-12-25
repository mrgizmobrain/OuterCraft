package dev.outercraft.test;

import java.awt.Color;
import java.awt.Graphics2D;
import java.awt.RenderingHints;
import java.awt.image.BufferedImage;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.locks.LockSupport;
import java.util.stream.Collectors;

import javax.imageio.ImageIO;

import org.joml.Vector3d;
import org.joml.Vector3f;
import org.jspecify.annotations.Nullable;

import it.unimi.dsi.fastutil.longs.LongSet;

import net.fabricmc.fabric.api.client.gametest.v1.context.ClientGameTestContext;
import net.fabricmc.fabric.api.client.gametest.v1.context.TestServerContext;
import net.fabricmc.fabric.api.client.gametest.v1.context.TestSingleplayerContext;
import net.fabricmc.fabric.api.client.gametest.v1.screenshot.TestScreenshotOptions;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerTickEvents;
import net.fabricmc.loader.api.FabricLoader;
import net.minecraft.client.Camera;
import net.minecraft.client.Minecraft;
import net.minecraft.client.Screenshot;
import net.minecraft.util.Util;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.attribute.EnvironmentAttributes;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.chunk.status.ChunkStatus;
import net.minecraft.world.phys.Vec3;

import dev.outercraft.OuterCraft;
import dev.outercraft.client.debug.FrameProbe;
import dev.outercraft.client.compat.sodium.FoldedSodium;
import dev.outercraft.client.handoff.ClientHandoff;
import dev.outercraft.client.render.CloudShellRenderer;
import dev.outercraft.client.render.FarGroundRenderer;
import dev.outercraft.client.render.seam.FaceLightmaps;
import dev.outercraft.environment.CloudShell;
import dev.outercraft.math.CubeFace;
import dev.outercraft.math.FaceTransform;
import dev.outercraft.tracking.CompositeTrackingView;
import dev.outercraft.universe.BodySpec;
import dev.outercraft.universe.Frame;
import dev.outercraft.universe.PlotLayout;
import dev.outercraft.universe.SolarTime;
import dev.outercraft.universe.Universe;
import dev.outercraft.worldgen.PlanetTerrain;

import static dev.outercraft.test.OuterCraftClientGameTest.aim;
import static dev.outercraft.test.OuterCraftClientGameTest.clientTime;
import static dev.outercraft.test.OuterCraftClientGameTest.command;
import static dev.outercraft.test.OuterCraftClientGameTest.flattenEdge;
import static dev.outercraft.test.OuterCraftClientGameTest.lookAtBodyFrom;
import static dev.outercraft.test.OuterCraftClientGameTest.renderDistance;
import static dev.outercraft.test.OuterCraftClientGameTest.teleport;
import static dev.outercraft.test.OuterCraftClientGameTest.viewFrom;

/**
 * Not checks but tools for judging by eye, run only when asked for by name (made 2026-12-23): the same views on one sheet
 * whichever shader pack is loaded ({@code lookpacks}), how the view and the light move from frame to frame going over an
 * edge ({@code lookedges}), and the far ground beside the real ground it stands for ({@code lookfar}).
 */
final class LookChecks {
	private LookChecks() {
	}

	// ---- Sheets of pictures ----

	/** Pictures put together on sheets, each with its name, to be looked at side by side. */
	static final class Sheet {
		private final String name;
		private final int across, down, width;
		private final List<BufferedImage> pictures = new ArrayList<>();
		private final List<String> names = new ArrayList<>();
		private @Nullable Path folder;

		Sheet(String name, int across, int down, int width) {
			this.name = name;
			this.across = across;
			this.down = down;
			this.width = width;
		}

		void add(Path picture, String called) {
			folder = picture.getParent();
			add(read(picture), called);
		}

		void add(BufferedImage picture, String called) {
			pictures.add(picture);
			names.add(called);
		}

		void write() {
			int each = across * down;

			for (int first = 0; first < pictures.size(); first += each) {
				int count = Math.min(each, pictures.size() - first), height = width * pictures.get(first).getHeight() / pictures.get(first).getWidth();
				BufferedImage sheet = new BufferedImage(across * width, (count + across - 1) / across * (height + 18), BufferedImage.TYPE_INT_RGB);
				Graphics2D g = sheet.createGraphics();
				g.setRenderingHint(RenderingHints.KEY_INTERPOLATION, RenderingHints.VALUE_INTERPOLATION_BICUBIC);

				for (int i = 0; i < count; i++) {
					int x = i % across * width, y = i / across * (height + 18);
					g.drawImage(pictures.get(first + i), x, y + 18, width, height, null);
					g.setColor(Color.WHITE);
					g.drawString(names.get(first + i), x + 6, y + 14);
				}

				g.dispose();
				Path file = folder.resolve("sheet-" + name + (pictures.size() > each ? "-" + (first / each + 1) : "") + ".png");

				try {
					ImageIO.write(sheet, "png", file.toFile());
				} catch (IOException e) {
					throw new UncheckedIOException(e);
				}
			}
		}
	}

	static BufferedImage read(Path picture) {
		try {
			return ImageIO.read(picture.toFile());
		} catch (IOException e) {
			throw new UncheckedIOException(e);
		}
	}

	/** The average color of a part of a picture (as fractions of it: left, top, right, bottom), 0 to 255 each. */
	static double[] average(BufferedImage image, double x0, double y0, double x1, double y1) {
		int w = image.getWidth(), h = image.getHeight(), n = 0;
		double[] sum = new double[3];

		for (int y = (int) (y0 * h); y < (int) (y1 * h); y++) {
			for (int x = (int) (x0 * w); x < (int) (x1 * w); x++) {
				int p = image.getRGB(x, y);
				sum[0] += p >> 16 & 0xFF;
				sum[1] += p >> 8 & 0xFF;
				sum[2] += p & 0xFF;
				n++;
			}
		}

		return new double[] {sum[0] / n, sum[1] / n, sum[2] / n};
	}

	private static String told(double[] color) {
		return String.format(Locale.ROOT, "%.0f %.0f %.0f", color[0], color[1], color[2]);
	}

	private static void hideHud(ClientGameTestContext context, boolean hidden) {
		context.runOnClient(mc -> {
			if (mc.gui.hud.isHidden() != hidden) {
				mc.gui.hud.toggle();
			}

			mc.gui.hud.getChat().clearMessages(false);
		});
	}

	private static void time(TestServerContext server, String when) {
		command(server, "execute as @p at @s run oc time until " + when);
	}

	/** Waits until a place just gone to is drawn, as far as it soon will be: its chunks sent (at most 30 seconds) and built, and its far ground made (at most 15 seconds). */
	private static void ready(ClientGameTestContext context, TestServerContext server) {
		context.waitTicks(20);

		for (int waited = 0; waited < 600; waited += 10) {
			int[] held = chunksHeld(context, server);

			if (held[1] >= held[0]) {
				break;
			}

			context.waitTicks(10);
		}

		try {
			context.waitFor(mc -> mc.levelRenderer.hasRenderedAllSections() && FarGroundRenderer.groundWaiting() == 0, 300);
		} catch (AssertionError e) {
			OuterCraft.LOGGER.info("Look: not all drawn after 15 s: sections {}, far ground patches waited for {}", context.<Boolean, RuntimeException>computeOnClient(mc -> mc.levelRenderer.hasRenderedAllSections()),
					context.<Integer, RuntimeException>computeOnClient(mc -> FarGroundRenderer.groundWaiting()));
		}

		context.waitTicks(10);
	}

	/** Stands over a column of a face (face-local), this far above the nominal surface, looking this way. */
	private static void over(TestServerContext server, BodySpec body, CubeFace face, double lx, double up, double lz, float yaw, float pitch) {
		FaceTransform map = body.faceTransform(face);
		teleport(server, map.originX() + lx, PlotLayout.SURFACE_Y + up, map.originZ() + lz, yaw, pitch);
		// (After it: flying is given up at once by whoever stands on the ground.)
		server.runOnServer(OuterCraftClientGameTest::letPlayerHover);
	}

	// ---- Shader packs ----

	static void packs(ClientGameTestContext context) {
		List<String> packs = new ArrayList<>();

		// Each of the packs put in the run's folder in turn (see build.gradle's -Ppack), or if there is none, as the game is.
		try (var files = Files.list(Path.of("shaderpacks"))) {
			files.map(file -> file.getFileName().toString()).filter(name -> name.endsWith(".zip")).sorted().forEach(packs::add);
		} catch (IOException e) {
			OuterCraft.LOGGER.info("Look: no shader packs");
		}

		try (TestSingleplayerContext world = context.worldBuilder().adjustSettings(OuterCraftClientGameTest::pickUniverseWorldType).create()) {
			TestServerContext server = world.getServer();
			command(server, "gamerule advance_time false");
			command(server, "gamerule spawn_mobs false");
			command(server, "execute as @p at @s run oc time until noon");
			ready(context, server);
			server.runOnServer(OuterCraftClientGameTest::letPlayerHover);
			hideHud(context, true);

			for (String pack : packs) {
				OuterCraft.LOGGER.info("Look: with {}: {}", pack, context.<String, RuntimeException>computeOnClient(mc -> LookLab.changePack(mc, pack)));
				packViews(context, server, "packs-" + pack.replaceAll("[^A-Za-z0-9].*", ""));
			}

			if (packs.isEmpty()) {
				packViews(context, server, "packs-none");
			}

			hideHud(context, false);
		}
	}

	/** The same views with whatever pack is in use, on a sheet of their own. */
	private static void packViews(ClientGameTestContext context, TestServerContext server, String called) {
		Universe universe = Universe.layout();
		BodySpec home = universe.home();
		int r = home.halfWidth();
		Sheet sheet = new Sheet(called, 4, 8, 480);

		// On the ground and over it, by day, at dusk and at night: the same view each time.
		for (String when : List.of("noon", "sunset", "midnight")) {
			over(server, home, CubeFace.POS_Y, 0.5, 40, 0.5, 30, 12);
			time(server, when);
			ready(context, server);
			shoot(context, sheet, "over the ground, " + when, 30);
			over(server, home, CubeFace.POS_Y, 0.5, 150, 0.5, 30, 22);
			shoot(context, sheet, "150 up, " + when, 50);
		}

		// Out over an edge, half the light on each side of it: the top face at its sunset, so that the face the star is
		// over is in day and the one opposite in night.
		over(server, home, CubeFace.POS_Y, 0.5, 40, 0.5, 30, 12);
		time(server, "sunset");
		context.waitTicks(10);
		Vector3d sun = SolarTime.sunInBody(universe, home, clientTime(context), new Vector3d());
		CubeFace lit = Math.abs(sun.x) > Math.abs(sun.z) ? (sun.x > 0 ? CubeFace.POS_X : CubeFace.NEG_X) : (sun.z > 0 ? CubeFace.POS_Z : CubeFace.NEG_Z);

		for (CubeFace side : List.of(lit, lit.opposite())) {
			Vector3d out = new Vector3d(side.normalX(), side.normalY(), side.normalZ()), along = new Vector3d(side.axis() == 0 ? 0 : 1, 0, side.axis() == 0 ? 1 : 0);

			for (boolean fromTop : new boolean[] {true, false}) {
				Vector3d from = new Vector3d(0, r + (fromTop ? 44 : 34), 0).fma(r + (fromTop ? 34 : 44), out).fma(-50, along);
				Vector3d at = new Vector3d(0, r, 0).fma(r, out).fma(20, along);
				viewFrom(server, home, from, at);
				ready(context, server);
				shoot(context, sheet, "the edge to the " + (side == lit ? "day" : "night") + " face, from " + (fromTop ? "the top's" : "that face's") + " side", 50);
			}
		}

		// From its space: over its day side, its night side, and beside it.
		Vector3d way = SolarTime.sunDirection(universe, home, clientTime(context), new Vector3d()), beside = new Vector3d(way).cross(new Vector3d(0, 1, 0)).normalize();
		double far = 1.25 * home.ceilingRadius();

		for (String side : List.of("day", "night", "side")) {
			Vector3d from = (side.equals("side") ? new Vector3d(beside) : new Vector3d(way)).mul(side.equals("night") ? -far : far);
			lookAtBodyFrom(context, server, home.spaceFrame(), from.x, from.y, from.z);
			shoot(context, sheet, "from its space, over its " + side, 40);
		}

		// Straight up from the ground into space, by day and by night: how the ground's light changes on the way.
		for (String when : List.of("noon", "midnight")) {
			over(server, home, CubeFace.POS_Y, 0.5, 40, 0.5, 0, 90);
			time(server, when);
			ready(context, server);
			StringBuilder line = new StringBuilder();
			double[] ups = {40, 90, 140, 190, home.ceilingRadius() - r - 60, home.ceilingRadius() - r - 30, home.ceilingRadius() - r - 6, home.ceilingRadius() - r + 12};

			for (double up : ups) {
				boolean space = r + up > home.ceilingRadius();
				Vector3d top = space ? home.spin().toSpace(new Vector3d(0, 1, 0), clientTime(context), new Vector3d()) : new Vector3d(0, 1, 0);
				FaceTransform map = (space ? home.spaceFrame() : home.frame(CubeFace.POS_Y)).transform();
				teleport(server, map.originX() + (r + up) * top.x + 0.5, map.originY() + (r + up) * top.y, map.originZ() + (r + up) * top.z + 0.5, 0, 90);
				context.waitTicks(space ? 40 : 25);
				context.runOnClient(mc -> aim(mc, new Vec3(-top.x, -top.y, -top.z)));
				Path shot = context.takeScreenshot("look-up-" + when + "-" + Math.round(up));
				line.append(String.format(Locale.ROOT, "  %.0f up: %s;", up, told(average(read(shot), 0.35, 0.3, 0.65, 0.7))));

				if (up == ups[2] || space) {
					sheet.add(shot, "straight down, " + when + ", " + Math.round(up) + " up" + (space ? " (its space)" : ""));
				}
			}

			OuterCraft.LOGGER.info("Look: straight down from over Cradle, {}, the ground's average color:{}", when, line);
		}

		// On its moon, with no air.
		BodySpec pebble = universe.body(1);

		for (String when : List.of("noon", "midnight")) {
			over(server, pebble, CubeFace.POS_Y, 0.5, 24, 0.5, 30, 14);
			time(server, when);
			ready(context, server);
			shoot(context, sheet, "over Pebble, " + when, 40);
		}

		// Clouds from above and from below.
		CloudShell clouds = CloudShell.of(home);
		OuterCraft.LOGGER.info("Look: Cradle's clouds {}", clouds);
		over(server, home, CubeFace.POS_Y, 0.5, 40, 0.5, 30, -35);
		time(server, "noon");
		ready(context, server);
		shoot(context, sheet, "looking up at noon", 30);
		over(server, home, CubeFace.POS_Y, 0.5, 40, 0.5, 30, -35);
		time(server, "midnight");
		shoot(context, sheet, "looking up at midnight", 40);
		sheet.write();
	}

	private static void shoot(ClientGameTestContext context, Sheet sheet, String name, int ticks) {
		context.waitTicks(ticks);
		context.runOnClient(mc -> mc.gui.hud.getChat().clearMessages(false));
		Path shot = context.takeScreenshot("look-" + name.toLowerCase(Locale.ROOT).replaceAll("[^a-z0-9]+", "-"));
		BufferedImage image = read(shot);
		OuterCraft.LOGGER.info("Look: {}: upper half {}, lower half {}", name, told(average(image, 0, 0, 1, 0.5)), told(average(image, 0, 0.5, 1, 1)));
		sheet.add(shot, name);
	}

	// ---- Going over an edge ----

	/** Where the camera is and how it looks in a frame, in the body's own axes (so a crossing changes nothing by itself), and the light. */
	private record Seen(long nanos, Vector3d at, Vector3d forward, Vector3d up, CubeFace face, float light, float[] lights) {
	}

	private static final List<Seen> SEEN = new ArrayList<>();

	private static void noteFrame() {
		Minecraft mc = Minecraft.getInstance();
		Camera camera = mc.gameRenderer.mainCamera();
		Vec3 p = camera.position();
		Frame frame = Universe.layout().frameAt(p.x, p.y, p.z);

		if (mc.level == null || frame == null || frame.face() == null) {
			return;
		}

		FaceTransform map = frame.transform();
		Vector3f forward = new Vector3f(0, 0, -1).rotate(camera.rotation()), up = new Vector3f(0, 1, 0).rotate(camera.rotation());
		SEEN.add(new Seen(System.nanoTime(), map.plotToBody(new Vector3d(p.x, p.y, p.z), new Vector3d()), map.directionToBody(new Vector3d(forward), new Vector3d()),
				map.directionToBody(new Vector3d(up), new Vector3d()), frame.face(), mc.level.environmentAttributes().getValue(EnvironmentAttributes.SKY_LIGHT_FACTOR, p),
				FaceLightmaps.skyFactors.clone()));

		if (crossingPictures == null || SEEN.size() < 2) {
			return;
		}

		int now = SEEN.size() - 1;
		crossedAt = crossedAt < 0 && SEEN.get(now).face() != SEEN.get(now - 1).face() ? now : crossedAt;
		int since = crossedAt < 0 ? -1 : now - crossedAt;

		if (since == 0 || since == 1 || since == 3 || since == 60) {
			Path file = Path.of("look", crossingPictures + "-" + since + ".png");
			// (Between this frame and the next, when it is finished; written by another thread, as that takes longer than many frames.)
			mc.schedule(() -> Screenshot.takeScreenshot(mc.gameRenderer.mainRenderTarget(), image -> Util.ioPool().execute(() -> {
				try (image) {
					image.writeToFile(file);
				} catch (IOException e) {
					OuterCraft.LOGGER.error("Look: could not save {}", file, e);
				}
			})));
		}
	}

	/** Set, a crossing's first frames on the other side are saved as pictures by this name (for a pack that blends frames together). */
	static volatile @Nullable String crossingPictures;
	/** The time of day a crossing is made at, and whether walking backward (which keeps the ground in view on both sides of the edge). */
	static volatile String crossingAt = "noon";
	static volatile boolean crossingBackward;
	private static int crossedAt = -1;

	static void edges(ClientGameTestContext context) {
		try (TestSingleplayerContext world = context.worldBuilder().adjustSettings(OuterCraftClientGameTest::pickUniverseWorldType).create()) {
			TestServerContext server = world.getServer();
			command(server, "gamerule advance_time false");
			command(server, "gamerule spawn_mobs false");
			command(server, "execute as @p at @s run oc time until noon");
			ready(context, server);
			context.runOnClient(mc -> {
				mc.options.framerateLimit().set(260);
				mc.options.enableVsync().set(false);
				CloudShellRenderer.hideNear = true;
			});
			renderDistance(context, OuterCraftClientGameTest.VIEW);
			hideHud(context, true);
			BodySpec home = Universe.layout().home();
			flattenEdge(server, home, CubeFace.POS_Y, CubeFace.POS_X, -24, 24);
			FaceTransform top = home.faceTransform(CubeFace.POS_Y);
			int r = home.halfWidth();

			// Straight over, looking a little down; along the edge at a slant; and flying fast, low and high.
			crossing(context, server, "walking straight over", top, r - 4.5, 0, 0.5, -90, 12, false, 50);
			crossing(context, server, "walking over again", top, r - 4.5, 0, 4.5, -90, 12, false, 50);
			crossing(context, server, "walking over at a slant", top, r - 3.5, 0, 8.5, -35, 12, false, 60);
			crossing(context, server, "flying low over it", top, r - 14.5, 4, -6.5, -90, 25, true, 40);
			crossing(context, server, "flying high over it", top, r - 14.5, 70, -6.5, -90, 35, true, 60);

			// Tick by tick, walking over at the top face's sunset (its east face in day or in night): is anything missing, or does its light jump?
			server.runOnServer(OuterCraftClientGameTest::letPlayerHover);
			teleport(server, top.originX() + r - 3.5, PlotLayout.SURFACE_Y, top.originZ() + 0.5, -90, 30);
			time(server, "sunset");
			ready(context, server);
			server.runOnServer(OuterCraftClientGameTest::stopFlying);
			context.waitTicks(20);
			Sheet sheet = new Sheet("edge", 5, 5, 420);
			context.getInput().holdKey(options -> options.keyUp);
			StringBuilder light = new StringBuilder();

			for (int i = 0; i < 25; i++) {
				context.waitTick();
				Path shot = context.takeScreenshot(TestScreenshotOptions.of("look-edge-tick-" + i).disableCounterPrefix());
				sheet.add(shot, "tick " + i);
				light.append(' ').append(told(average(read(shot), 0, 0, 1, 1))).append(i % 5 == 4 ? " |" : ",");
			}

			context.getInput().releaseKey(options -> options.keyUp);
			sheet.write();
			OuterCraft.LOGGER.info("Look: average color of each tick's picture over the edge at sunset:{}", light);
			context.runOnClient(mc -> CloudShellRenderer.hideNear = false);
			hideHud(context, false);
		}
	}

	/** How long each of the server's ticks took since {@link #timeServer}, nanoseconds, waiting for chunks and running tasks between ticks left out. */
	private static final List<Long> SERVER_TICKS = Collections.synchronizedList(new ArrayList<>());
	private static long serverTickBegan;
	private static boolean timesServer;

	/** Begins timing the server's ticks afresh. */
	static void timeServer() {
		if (!timesServer) {
			timesServer = true;
			ServerTickEvents.START_SERVER_TICK.register(s -> serverTickBegan = System.nanoTime());
			ServerTickEvents.END_SERVER_TICK.register(s -> SERVER_TICKS.add(System.nanoTime() - serverTickBegan));
		}

		SERVER_TICKS.clear();
	}

	/** The server's ticks since {@link #timeServer}, told. */
	static String serverTimes() {
		long[] ticks;

		synchronized (SERVER_TICKS) {
			ticks = SERVER_TICKS.stream().mapToLong(Long::longValue).sorted().toArray();
		}

		return ticks.length == 0 ? "no server ticks" : String.format(Locale.ROOT, "server: %d ticks, %.1f ms on average, %.1f ms the worst, %d over 50 ms", ticks.length,
				Arrays.stream(ticks).average().orElse(0) / 1e6, ticks[ticks.length - 1] / 1e6, Arrays.stream(ticks).filter(t -> t > 50_000_000L).count());
	}

	/** Sections Sodium has been set to build so far: of the camera's face, and of the others. (Only asked with Sodium.) */
	private static final class Built {
		static long[] now() {
			return new long[] {FoldedSodium.builds.sum(), FoldedSodium.foldedBuilds.sum()};
		}
	}

	private static long[] built() {
		return FabricLoader.getInstance().isModLoaded("sodium") ? Built.now() : new long[2];
	}

	/** Chunks the server means to send the player, and how many of them the client holds. */
	static int[] chunksHeld(ClientGameTestContext context, TestServerContext server) {
		LongSet tracked = server.computeOnServer(s -> CompositeTrackingView.chunksOf(s.getPlayerList().getPlayers().get(0).getChunkTrackingView()));
		return context.computeOnClient(mc -> new int[] {tracked.size(), (int) tracked.longStream()
				.filter(key -> mc.level.getChunkSource().getChunk(ChunkPos.getX(key), ChunkPos.getZ(key), ChunkStatus.FULL, false) != null).count()});
	}

	/** Watches the render thread: what it is doing in frames that have taken longer than so many ms. */
	static final class SlowFrames extends Thread {
		private final int least;
		private final Thread watched;
		private final Map<String, Integer> seen = new LinkedHashMap<>();
		volatile boolean done;

		SlowFrames(Thread watched, int least) {
			super("Slow frames");
			this.watched = watched;
			this.least = least;
			setDaemon(true);
		}

		@Override
		public void run() {
			while (!done) {
				if (System.nanoTime() - FrameProbe.lastFrame() > least * 1_000_000L) {
					StringBuilder stack = new StringBuilder();
					int shown = 0;

					for (StackTraceElement at : watched.getStackTrace()) {
						if (shown++ < 26) {
							stack.append(shown == 1 ? "" : " < ").append(at.getClassName().replaceFirst("^.*\\.", "")).append('.').append(at.getMethodName()).append(':').append(at.getLineNumber());
						}
					}

					synchronized (seen) {
						seen.merge(stack.toString(), 1, Integer::sum);
					}
				}

				LockSupport.parkNanos(4_000_000L);
			}
		}

		/** The stacks seen, most often first, and how many times (about 4 ms each). */
		String told() {
			synchronized (seen) {
				return seen.entrySet().stream().sorted((a, b) -> b.getValue() - a.getValue()).limit(12).map(e -> "\n  " + e.getValue() + " x " + e.getKey()).collect(Collectors.joining());
			}
		}
	}

	/** One way over the edge between Cradle's top and east faces, every frame noted; told: the biggest jumps in where the camera is, how it is turned and the light. */
	static String crossing(ClientGameTestContext context, TestServerContext server, String name, FaceTransform top, double lx, double up,
			double lz, float yaw, float pitch, boolean flying, int ticks) {
		server.runOnServer(OuterCraftClientGameTest::letPlayerHover);
		teleport(server, top.originX() + lx, PlotLayout.SURFACE_Y + up, top.originZ() + lz, yaw, pitch);
		time(server, crossingAt);
		ready(context, server);
		context.waitTicks(40);

		if (!flying) {
			server.runOnServer(OuterCraftClientGameTest::stopFlying);
			context.waitTicks(15);
		}

		context.runOnClient(mc -> {
			PerformanceChecks.realignClientClock(mc);
			SEEN.clear();
			crossedAt = -1;
			FrameProbe.reset();
			FrameProbe.onFrame = LookChecks::noteFrame;
		});
		server.runOnServer(s -> timeServer());
		long[] builtBefore = built();
		Thread render = context.computeOnClient(mc -> Thread.currentThread());
		SlowFrames slow = new SlowFrames(render, 25);
		slow.start();
		context.getInput().holdKey(options -> crossingBackward ? options.keyDown : options.keyUp);

		if (flying) {
			context.getInput().holdKey(options -> options.keySprint);
		}

		context.waitTicks(ticks);
		slow.done = true;
		context.getInput().releaseKey(options -> crossingBackward ? options.keyDown : options.keyUp);

		if (flying) {
			context.getInput().releaseKey(options -> options.keySprint);
		}

		List<Seen> seen = context.computeOnClient(mc -> {
			FrameProbe.onFrame = null;
			return List.copyOf(SEEN);
		});
		String frames = FrameProbe.stats() + "; slowest " + FrameProbe.worst(4), ticked = serverTimes();
		int[] held = chunksHeld(context, server);
		int crossed = -1, waited = 0;

		// Until everything there is to be seen has come.
		for (int[] now = held; now[1] < now[0] && waited < 1200; waited += 20) {
			context.waitTicks(20);
			now = chunksHeld(context, server);
		}

		long[] builtSince = built();

		for (int i = 1; i < seen.size() && crossed < 0; i++) {
			crossed = seen.get(i).face() != seen.get(i - 1).face() ? i : -1;
		}

		double mostMoved = 0, mostTurned = 0, mostLight = 0, mostSpeedChange = 0, lastSpeed = -1;
		int movedAt = 0, turnedAt = 0, speedAt = 0;
		StringBuilder csv = new StringBuilder("ms,x,y,z,fx,fy,fz,ux,uy,uz,face,light,frame_ms\n");

		for (int i = 0; i < seen.size(); i++) {
			Seen now = seen.get(i);
			Seen before = seen.get(Math.max(0, i - 1));
			double ms = (now.nanos() - before.nanos()) / 1e6, since = crossed < 0 ? now.nanos() / 1e6 : (now.nanos() - seen.get(crossed).nanos()) / 1e6;
			csv.append(String.format(Locale.ROOT, "%.2f,%.4f,%.4f,%.4f,%.5f,%.5f,%.5f,%.5f,%.5f,%.5f,%s,%.4f,%.2f\n", since, now.at().x, now.at().y, now.at().z, now.forward().x, now.forward().y,
					now.forward().z, now.up().x, now.up().y, now.up().z, now.face(), now.light(), ms));

			if (i == 0 || ms <= 0) {
				continue;
			}

			double moved = now.at().distance(before.at()), turned = Math.toDegrees(Math.max(now.forward().angle(before.forward()), now.up().angle(before.up())));
			double speed = moved / ms * 1000;

			if (moved > mostMoved) {
				mostMoved = moved;
				movedAt = i;
			}

			if (turned > mostTurned) {
				mostTurned = turned;
				turnedAt = i;
			}

			if (lastSpeed >= 0 && Math.abs(speed - lastSpeed) > mostSpeedChange && ms > 0.2) {
				mostSpeedChange = Math.abs(speed - lastSpeed);
				speedAt = i;
			}

			lastSpeed = speed;
			mostLight = Math.max(mostLight, Math.abs(now.light() - before.light()));
		}

		Path file = Path.of("look");

		try {
			Files.createDirectories(file);
			Files.writeString(file.resolve(name.replace(' ', '-') + ".csv"), csv);
		} catch (IOException e) {
			throw new UncheckedIOException(e);
		}

		long start = crossed < 0 ? 0 : seen.get(crossed).nanos();
		String told = String.format(Locale.ROOT, "%s: %d frames, crossed at frame %d (the crossing took %.2f ms: placing %.2f, fitting %.2f, chunks %.2f); most moved in a frame %.3f blocks (%.0f ms from crossing), "
				+ "most turned %.2f degrees (%.0f ms), speed changed by up to %.1f blocks a second (%.0f ms), the light by up to %.4f; %s; %s; %d of %d chunks held then, all of them %d ticks later; sections built %d, and %d of the other faces", name, seen.size(), crossed,
				ClientHandoff.lastCrossingNanos / 1e6, ClientHandoff.lastCrossingPlaceNanos / 1e6, ClientHandoff.lastCrossingFitNanos / 1e6, ClientHandoff.lastChunkReorganizeNanos / 1e6,
				mostMoved, (seen.get(movedAt).nanos() - start) / 1e6, mostTurned, (seen.get(turnedAt).nanos() - start) / 1e6, mostSpeedChange, (seen.get(speedAt).nanos() - start) / 1e6, mostLight,
				frames, ticked, held[1], held[0], waited, builtSince[0] - builtBefore[0], builtSince[1] - builtBefore[1]);
		told += slow.told();
		OuterCraft.LOGGER.info("Look: {}", told);
		return told;
	}

	// ---- Far ground beside the real ground ----

	/** How long to wait at most for the far ground to be made (ticks). */
	private static final int FAR_READY = 1200;

	static void far(ClientGameTestContext context) {
		try (TestSingleplayerContext world = context.worldBuilder().adjustSettings(OuterCraftClientGameTest::pickUniverseWorldType).create()) {
			TestServerContext server = world.getServer();
			command(server, "gamerule advance_time false");
			command(server, "gamerule spawn_mobs false");
			command(server, "execute as @p at @s run oc time until noon");
			ready(context, server);
			server.runOnServer(OuterCraftClientGameTest::letPlayerHover);
			hideHud(context, true);
			context.runOnClient(mc -> CloudShellRenderer.hideNear = true);
			BodySpec home = Universe.layout().home();
			int before = context.computeOnClient(mc -> mc.options.renderDistance().get()), r = home.halfWidth();
			Sheet sheet = new Sheet("far", 3, 4, 640);

			// Faces nobody has been on, each seen three ways: as the seed has it, really there, and as the server told of it.
			for (CubeFace face : List.of(CubeFace.NEG_X, CubeFace.POS_Z)) {
				PlanetTerrain terrain = PlanetTerrain.of(home);
				int lx = -r / 2, lz = -r / 2, ground = 0;

				for (int dx = -8; dx <= 8; dx += 4) {
					for (int dz = -8; dz <= 8; dz += 4) {
						ground = Math.max(ground, terrain.groundOffset(face, lx + dx, lz + dz));
					}
				}

				double up = ground + 34;
				// Looking across the face, over more of it.
				float yaw = -45, pitch = 14;
				renderDistance(context, 4);
				context.waitTicks(20);
				long start = System.nanoTime();
				over(server, home, face, lx + 0.5, up, lz + 0.5, yaw, pitch);
				int shown = waitForFar(context);
				double took = (System.nanoTime() - start) / 1e6;
				time(server, "noon");
				context.waitTicks(10);
				Path seed = context.takeScreenshot("look-far-" + face.friendlyName() + "-seed");
				String patches = context.computeOnClient(mc -> FarGroundRenderer.groundPiecesDrawn() + " patches, finest level " + FarGroundRenderer.finestGroundLevel());
				renderDistance(context, 20);
				context.waitTicks(40);
				ready(context, server);
				context.waitTicks(100);
				time(server, "noon");
				context.waitTicks(10);
				Path real = context.takeScreenshot("look-far-" + face.friendlyName() + "-real");
				renderDistance(context, 4);
				context.waitTicks(200);
				waitForFar(context);
				time(server, "noon");
				context.waitTicks(10);
				Path told = context.takeScreenshot("look-far-" + face.friendlyName() + "-told");
				BufferedImage a = read(seed), b = read(real), c = read(told);
				double[] seedOff = new double[1], toldOff = new double[1];
				sheet.add(seed, face.friendlyName() + ": by the seed (far ground past 4 chunks)");
				sheet.add(real, face.friendlyName() + ": really there");
				sheet.add(told, face.friendlyName() + ": as the server told of it");
				BufferedImage seedDiff = difference(a, b, seedOff), toldDiff = difference(c, b, toldOff);
				sheet.add(seedDiff, "seed against real, times 3");
				sheet.add(real, "real again");
				sheet.add(toldDiff, "told against real, times 3");
				OuterCraft.LOGGER.info(String.format(Locale.ROOT, "Look: Cradle's %s face: far ground made in %.0f ms (%d ticks; %s); off from the real ground by %.2f a pixel by the seed, %.2f as told of", face.friendlyName(),
						took, shown, patches, seedOff[0], toldOff[0]));
			}

			sheet.write();

			// Flying fast across a face: how far behind the far ground is left.
			renderDistance(context, 12);
			over(server, home, CubeFace.NEG_Z, -r + 20.5, 60, 0.5, -90, 20);
			ready(context, server);
			waitForFar(context);
			server.runOnServer(s -> {
				ServerPlayer player = s.getPlayerList().getPlayers().get(0);
				player.getAbilities().setFlyingSpeed(0.15f);
				player.onUpdateAbilities();
			});
			context.runOnClient(mc -> FrameProbe.reset());
			context.getInput().holdKey(options -> options.keyUp);
			StringBuilder waiting = new StringBuilder();
			Vec3 from = context.computeOnClient(mc -> mc.player.position());

			for (int i = 0; i < 80; i++) {
				context.waitTick();

				if (i % 4 == 3) {
					waiting.append(' ').append(context.<Integer, RuntimeException>computeOnClient(mc -> FarGroundRenderer.groundWaiting()));
				}
			}

			context.getInput().releaseKey(options -> options.keyUp);
			Vec3 to = context.computeOnClient(mc -> mc.player.position());
			OuterCraft.LOGGER.info("Look: flying {} blocks in 4 s: patches waited for every fifth of a second:{}; {}", Math.round(to.distanceTo(from)), waiting,
					context.computeOnClient(mc -> FrameProbe.stats().toString()));
			server.runOnServer(s -> {
				ServerPlayer player = s.getPlayerList().getPlayers().get(0);
				player.getAbilities().setFlyingSpeed(0.05f);
				player.onUpdateAbilities();
			});
			context.takeScreenshot("look-far-after-flying");
			context.runOnClient(mc -> CloudShellRenderer.hideNear = false);
			renderDistance(context, before);
			hideHud(context, false);
		}
	}

	/** Waits for the far ground to be drawn with nothing left to make; the ticks it took. */
	private static int waitForFar(ClientGameTestContext context) {
		context.waitTicks(5);
		return 5 + context.waitFor(mc -> FarGroundRenderer.groundPiecesDrawn() > 0 && FarGroundRenderer.groundWaiting() == 0, FAR_READY);
	}

	/** How two pictures differ, pixel by pixel, three times over; and how much on average, 0 to 255. */
	private static BufferedImage difference(BufferedImage a, BufferedImage b, double[] average) {
		int w = Math.min(a.getWidth(), b.getWidth()), h = Math.min(a.getHeight(), b.getHeight());
		BufferedImage out = new BufferedImage(w, h, BufferedImage.TYPE_INT_RGB);
		double sum = 0;

		for (int y = 0; y < h; y++) {
			for (int x = 0; x < w; x++) {
				int p = a.getRGB(x, y), q = b.getRGB(x, y), rgb = 0;

				for (int shift = 0; shift <= 16; shift += 8) {
					int off = Math.abs((p >> shift & 0xFF) - (q >> shift & 0xFF));
					sum += off;
					rgb |= Math.min(255, 3 * off) << shift;
				}

				out.setRGB(x, y, rgb);
			}
		}

		average[0] = sum / (3.0 * w * h);
		return out;
	}
}
