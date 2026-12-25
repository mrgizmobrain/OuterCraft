package dev.outercraft.client.render;

import com.mojang.blaze3d.pipeline.RenderTarget;
import org.joml.Vector3d;
import org.joml.Vector3f;

import net.minecraft.client.DeltaTracker;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.network.chat.Component;
import net.minecraft.world.phys.Vec3;

import dev.outercraft.WorldMemory;
import dev.outercraft.galaxy.Galaxies;
import dev.outercraft.galaxy.GalaxyGatePayload;
import dev.outercraft.galaxy.GalaxyPlaces;
import dev.outercraft.galaxy.GalaxyShape;
import dev.outercraft.text.Words;

/**
 * Other galaxies in home's End, the space between them (Phase 7f): each a slowly turning glow in its place
 * ({@link GalaxyPlaces}), of its kind (a spiral's arms, an elliptical's smooth oval, an irregular's clumps) and color,
 * dim until the ways into them are open; and the one being looked at named at the top of the screen.
 */
public final class GalaxyGlows {
	/** How far off glows are drawn, blocks. */
	private static final double FARTHEST = 14_000;
	/** Smallest a glow is drawn, as a share of its distance (so the far ones are still seen). */
	private static final double SMALLEST = 0.012;
	/** How long a glow takes to turn once, ticks. */
	private static final double TURN = 6000;
	/** How near the middle of the view a glow has to be to be named, radians. */
	private static final double NAMED_WITHIN = 0.06;

	private static volatile GalaxyGatePayload told;

	static {
		WorldMemory.ofClient(() -> told = null);
	}

	private GalaxyGlows() {
	}

	/** What the server says of the galaxies round home's End. */
	public static void heard(GalaxyGatePayload payload) {
		told = payload;
	}

	/** What the server last said of the galaxies round home's End, or null. */
	public static GalaxyGatePayload told() {
		return told;
	}

	private static boolean here(ClientLevel level) {
		return told != null && level != null && Galaxies.isEnd(level) && Galaxies.number(level) == 0;
	}

	/** After the End's sky: the glows, behind everything else. */
	public static void render(RenderTarget target) {
		Minecraft minecraft = Minecraft.getInstance();
		ClientLevel level = minecraft.level;
		GalaxyGatePayload gate = told;

		if (!here(level) || target.getColorTextureView() == null || target.getDepthTexture() == null) {
			return;
		}

		Vec3 camera = minecraft.gameRenderer.mainCamera().position();
		double ticks = level.getGameTime() + minecraft.getDeltaTracker().getGameTimeDeltaPartialTick(false);
		int rings = (int) Math.ceil(FARTHEST / GalaxyPlaces.APART);
		int ci = (int) Math.round(camera.x / GalaxyPlaces.APART), cj = (int) Math.round(camera.z / GalaxyPlaces.APART);
		Vector3d place = new Vector3d(), center = new Vector3d();
		float strength = gate.open() ? 1 : 0.3f;

		for (int i = ci - rings; i <= ci + rings; i++) {
			for (int j = cj - rings; j <= cj + rings; j++) {
				int number = GalaxyPlaces.number(i, j);

				if (number <= 0) {
					continue;
				}

				GalaxyPlaces.place(gate.shapeSeed(), number, place);
				center.set(place).sub(camera.x, camera.y, camera.z);
				double distance = center.length();

				if (distance > FARTHEST || distance < 1) {
					continue;
				}

				draw(target, center, distance, GalaxyShape.of(gate.shapeSeed(), number), number, ticks, strength * (float) Math.min(1, 2 * (1 - distance / FARTHEST)));
			}
		}
	}

	private static void draw(RenderTarget target, Vector3d center, double distance, GalaxyShape shape, int number, double ticks, float strength) {
		double size = Math.max(GalaxyPlaces.ZONE * 1.3, SMALLEST * distance);
		Vector3f color = color(shape.type());
		// Its disk's plane, tilted by its number; turning slowly about its axis.
		long h = number * 0x9E3779B97F4A7C15L;
		double tilt = 0.3 + 1.0 * ((h >>> 11) & 0xFFFF) / 65536.0, heading = 2 * Math.PI * ((h >>> 29) & 0xFFFF) / 65536.0;
		Vector3d axis = new Vector3d(Math.sin(tilt) * Math.cos(heading), Math.cos(tilt), Math.sin(tilt) * Math.sin(heading));
		Vector3d u = new Vector3d(axis).cross(Math.abs(axis.y) < 0.9 ? new Vector3d(0, 1, 0) : new Vector3d(1, 0, 0)).normalize();
		Vector3d v = new Vector3d(axis).cross(u).normalize();
		double turned = 2 * Math.PI * ticks / TURN * (number % 2 == 0 ? 1 : -1);
		Vector3d at = new Vector3d();

		// Its middle.
		DistantBodies.beginGlows(target);
		DistantBodies.glow(target, center, size * 0.55, strength, 2.2f, new Vector3f(color).lerp(new Vector3f(1), 0.4f));

		switch (shape.type()) {
			case BARRED_SPIRAL, SPIRAL -> {
				int arms = shape.arms().length;

				for (int arm = 0; arm < arms; arm++) {
					for (int k = 1; k <= 6; k++) {
						double r = k / 6.0, angle = turned + 2 * Math.PI * arm / arms + 2.4 * r;
						at.set(center).fma(size * r * Math.cos(angle), u).fma(size * r * Math.sin(angle), v);
						DistantBodies.glow(target, at, size * (0.32 - 0.03 * k), strength * (float) (0.55 - 0.06 * k), 1.6f, color);
					}
				}
			}
			case ELLIPTICAL -> {
				for (int k = -2; k <= 2; k++) {
					at.set(center).fma(size * 0.35 * k * Math.cos(turned * 0.2), u).fma(size * 0.35 * k * Math.sin(turned * 0.2) * shape.flattening(), v);
					DistantBodies.glow(target, at, size * (0.7 - 0.1 * Math.abs(k)), strength * 0.45f, 1.4f, color);
				}
			}
			case IRREGULAR -> {
				double[] clumps = shape.clumps();

				for (int k = 0; k + 2 < clumps.length; k += 3) {
					double reach = shape.radius();
					at.set(center).fma(size * clumps[k] / reach * Math.cos(turned * 0.3) - size * clumps[k + 1] / reach * Math.sin(turned * 0.3), u)
							.fma(size * clumps[k] / reach * Math.sin(turned * 0.3) + size * clumps[k + 1] / reach * Math.cos(turned * 0.3), v);
					DistantBodies.glow(target, at, size * 0.35, strength * 0.5f, 1.5f, color);
				}
			}
		}

		DistantBodies.endGlows();
	}

	private static Vector3f color(GalaxyShape.Type type) {
		return switch (type) {
			case BARRED_SPIRAL, SPIRAL -> new Vector3f(0.85f, 0.88f, 1.0f);
			case ELLIPTICAL -> new Vector3f(1.0f, 0.78f, 0.5f);
			case IRREGULAR -> new Vector3f(0.55f, 0.72f, 1.0f);
		};
	}

	/** The glow being looked at, named at the top of the screen: which galaxy, its kind, how far. */
	public static void hud(GuiGraphicsExtractor graphics, DeltaTracker delta) {
		Minecraft minecraft = Minecraft.getInstance();
		GalaxyGatePayload gate = told;

		if (minecraft.player == null || !here(minecraft.level)) {
			return;
		}

		String line = named(gate, minecraft.player.getEyePosition(), minecraft.player.getLookAngle());

		if (!line.isEmpty()) {
			graphics.centeredText(minecraft.font, line, graphics.guiWidth() / 2, 6, gate.open() ? 0xFFDDEEFF : 0xFF8899AA);
		}
	}

	/** The line naming the glow nearest the middle of the view, or "" for none near it. */
	public static String named(GalaxyGatePayload gate, Vec3 eye, Vec3 look) {
		int rings = (int) Math.ceil(FARTHEST / GalaxyPlaces.APART);
		int ci = (int) Math.round(eye.x / GalaxyPlaces.APART), cj = (int) Math.round(eye.z / GalaxyPlaces.APART);
		Vector3d place = new Vector3d();
		int best = 0;
		double bestAngle = NAMED_WITHIN, bestDistance = 0;

		for (int i = ci - rings; i <= ci + rings; i++) {
			for (int j = cj - rings; j <= cj + rings; j++) {
				int number = GalaxyPlaces.number(i, j);

				if (number <= 0) {
					continue;
				}

				GalaxyPlaces.place(gate.shapeSeed(), number, place);
				Vector3d way = new Vector3d(place).sub(eye.x, eye.y, eye.z);
				double distance = way.length();

				if (distance > FARTHEST || distance < 1) {
					continue;
				}

				double angle = way.angle(new Vector3d(look.x, look.y, look.z));
				// A near one's whole glow counts.
				angle -= Math.atan(GalaxyPlaces.ZONE / distance);

				if (angle < bestAngle) {
					bestAngle = angle;
					best = number;
					bestDistance = distance;
				}
			}
		}

		if (best == 0) {
			return "";
		}

		GalaxyShape shape = GalaxyShape.of(gate.shapeSeed(), best);
		Component name = Component.translatable("outercraft.readout.galaxy", best, Words.galaxy(shape.type()), Words.blocks(bestDistance));
		return (gate.open() ? name : Component.translatable("outercraft.readout.galaxy.shut", name)).getString();
	}
}
