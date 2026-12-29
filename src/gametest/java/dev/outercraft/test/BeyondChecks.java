package dev.outercraft.test;

import java.lang.reflect.Field;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Queue;

import net.fabricmc.fabric.api.client.gametest.v1.context.ClientGameTestContext;
import net.fabricmc.fabric.api.client.gametest.v1.context.TestServerContext;
import net.minecraft.client.CameraType;
import net.minecraft.client.Minecraft;
import net.minecraft.client.particle.FlameParticle;
import net.minecraft.client.particle.Particle;
import net.minecraft.client.particle.ParticleEngine;
import net.minecraft.client.particle.ParticleGroup;
import net.minecraft.client.renderer.WeatherEffectRenderer;
import net.minecraft.client.renderer.state.level.WeatherRenderState;
import net.minecraft.world.phys.Vec3;

import dev.outercraft.OuterCraft;
import dev.outercraft.math.CubeFace;
import dev.outercraft.math.FaceTransform;
import dev.outercraft.universe.BodySpec;
import dev.outercraft.universe.PlotLayout;

import static dev.outercraft.test.OuterCraftClientGameTest.*;

/**
 * Phase 10: what the game does round a player by the map they are in alone goes on past an edge of a planet drawn as a ball. Rain stops at the roofs there, torches
 * have flames, and the camera behind the player keeps out of the ground and the walls.
 */
final class BeyondChecks {
	/** The roof is this high over the ground, and goes on this far past the edge. */
	private static final int ROOF = 4, FAR = 16;

	private BeyondChecks() {
	}

	/** With round worlds on, and the ground by the edge between the top and the east face flat. */
	static void checkPastAnEdge(ClientGameTestContext context, TestServerContext server, BodySpec home) {
		FaceTransform top = home.faceTransform(CubeFace.POS_Y), east = home.faceTransform(CubeFace.POS_X);
		// (The edge as it is drawn: here that is some blocks before the top's ground ends, and the east's begins as much before its own edge.)
		int r = home.halfWidth(), over = top.originX() + r, past = east.originX() - r, two = past + RoundChecks.columnPast(home, 2), y = PlotLayout.SURFACE_Y, z = top.originZ();

		// (Other sections leave things standing here.)
		for (int from : new int[] {over - FAR, past}) {
			command(server, String.format(Locale.ROOT, "fill %d %d %d %d %d %d air", from, y, z - FAR / 2, from + FAR - 1, y + ROOF - 1, z + FAR / 2));
		}

		roof(server, over - FAR, over - 1, z, "oak_planks");
		roof(server, past, past + FAR - 1, z, "oak_planks");
		command(server, String.format(Locale.ROOT, "setblock %d %d %d torch", two, y, z + 2));
		command(server, "weather rain");
		teleport(server, RoundChecks.onTheGround(home, -2.5), y, z + 0.5, -90, 10);
		context.waitTicks(80);
		int[] rain = context.computeOnClient(mc -> rainPast(mc, (int) Math.ceil(RoundChecks.onTheGround(home, -1e-3))));
		Vec3 torch = new Vec3(two + 0.5, y + 0.7, z + 2.5);
		int flames = 0;

		// (A flame lasts less than a second, and the next one comes when it happens to.)
		for (int i = 0; i < 40 && flames == 0; i++) {
			context.waitTicks(5);
			flames = context.computeOnClient(mc -> (int) particles(mc).stream().filter(p -> p instanceof FlameParticle && new Vec3(p.x, p.y, p.z).distanceTo(torch) < 1).count());
		}

		context.takeScreenshot("phase10-under-a-roof-over-an-edge");
		roof(server, over - FAR, over - 1, z, "air");
		roof(server, past, past + FAR - 1, z, "air");
		command(server, "weather clear");
		OuterCraft.LOGGER.info("Round worlds, under a roof over an edge in the rain: {} columns of it past the edge, down to {} over the ground; {} flames at a torch there", rain[0], rain[1] - y, flames);
		check(rain[0] > 50 && rain[1] > y + ROOF, "rain past an edge should end on the roof there: " + rain[0] + " columns, down to " + (rain[1] - y));
		check(flames > 0, "a torch past an edge should have a flame");
		command(server, String.format(Locale.ROOT, "setblock %d %d %d air", two, y, z + 2));

		// Behind the player, who has the edge at their back: the ground there, and a wall two blocks past the edge.
		context.runOnClient(mc -> mc.options.setCameraType(CameraType.THIRD_PERSON_BACK));
		teleport(server, RoundChecks.onTheGround(home, -1.5), y, z + 0.5, 90, -30);
		context.waitTicks(20);
		Vec3 low = behind(context);
		command(server, String.format(Locale.ROOT, "fill %d %d %d %d %d %d stone", two, y, z - 4, two, y + 3, z + 4));
		teleport(server, RoundChecks.onTheGround(home, -1.5), y, z + 0.5, 90, 0);
		context.waitTicks(20);
		Vec3 wall = behind(context);
		Vec3 eyes = context.computeOnClient(mc -> mc.player.getEyePosition());
		double off = RoundChecks.drawnFromEdge(home, two - past, 0, eyes.y - y) - RoundChecks.drawnFromEdge(home, eyes);
		context.takeScreenshot("phase10-from-behind-by-an-edge");
		context.runOnClient(mc -> mc.options.setCameraType(CameraType.FIRST_PERSON));
		command(server, String.format(Locale.ROOT, "fill %d %d %d %d %d %d air", two, y, z - 4, two, y + 3, z + 4));
		OuterCraft.LOGGER.info("Round worlds, from behind a player with an edge at their back: looking up from {} off, {} over the ground; with a wall there, drawn {} off, from {} off", low.x, low.y, off, wall.x);
		check(low.y > 0 && low.x > 2, "the camera behind a player should stay over the ground past an edge: " + low);
		// (The game has the camera right at a wall squarely behind it: as far off as a tenth of a block to either side of the line there. And columns
		// spread a little with the height, on a ball.)
		check(wall.x < Math.sqrt(off * off + 0.02) * 1.01 && wall.x > off - 0.3, "the camera behind a player should stay this side of a wall past an edge: " + wall.x + " of " + off);
	}

	private static void roof(TestServerContext server, int from, int to, int z, String block) {
		int y = PlotLayout.SURFACE_Y + ROOF;
		command(server, String.format(Locale.ROOT, "fill %d %d %d %d %d %d %s", from, y, z - FAR, to, y, z + FAR, block));
	}

	/** How much rain (or snow) the game would draw past an edge that is at this x, in columns, and how far down the lowest comes. */
	private static int[] rainPast(Minecraft mc, int edge) {
		WeatherRenderState state = new WeatherRenderState();

		try (WeatherEffectRenderer renderer = new WeatherEffectRenderer()) {
			renderer.extractRenderState(mc.level, 1, mc.gameRenderer.mainCamera().position(), state);
		}

		List<WeatherEffectRenderer.ColumnInstance> columns = new ArrayList<>(state.rainColumns);
		columns.addAll(state.snowColumns);
		columns.removeIf(column -> column.x() < edge);
		return new int[] {columns.size(), columns.stream().mapToInt(WeatherEffectRenderer.ColumnInstance::bottomY).min().orElse(Integer.MIN_VALUE)};
	}

	/** How far from the player's eyes the camera is, and how high over the ground. */
	private static Vec3 behind(ClientGameTestContext context) {
		return context.computeOnClient(mc -> {
			Vec3 camera = mc.gameRenderer.mainCamera().position();
			return new Vec3(camera.distanceTo(mc.player.getEyePosition()), camera.y - PlotLayout.SURFACE_Y, 0);
		});
	}

	/** All there are. */
	private static List<Particle> particles(Minecraft mc) {
		try {
			Field groups = ParticleEngine.class.getDeclaredField("particles"), all = ParticleGroup.class.getDeclaredField("particles");
			groups.setAccessible(true);
			all.setAccessible(true);
			List<Particle> out = new ArrayList<>();

			for (Object group : ((Map<?, ?>) groups.get(mc.particleEngine)).values()) {
				for (Object particle : (Queue<?>) all.get(group)) {
					out.add((Particle) particle);
				}
			}

			return out;
		} catch (ReflectiveOperationException e) {
			throw new AssertionError(e);
		}
	}
}
