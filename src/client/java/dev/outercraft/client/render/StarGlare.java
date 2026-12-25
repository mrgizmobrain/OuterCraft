package dev.outercraft.client.render;

import org.joml.Vector3d;
import org.joml.Vector3f;

import net.minecraft.client.DeltaTracker;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.util.ARGB;
import net.minecraft.world.phys.Vec3;

import dev.outercraft.client.ClientSystem;
import dev.outercraft.client.settings.ClientSettings;
import dev.outercraft.galaxy.StarColor;
import dev.outercraft.math.CubeFace;
import dev.outercraft.universe.BodySpec;
import dev.outercraft.universe.Frame;
import dev.outercraft.universe.UniverseDimension;

/**
 * A star's glare, close to it (Phase 7d): its light washes over everything in view, more the nearer the
 * camera is to its ground, until on it (and in its lava) little else can be made out. Laid over the view
 * before the screen's other overlays.
 */
public final class StarGlare {
	/** How much of the view the glare covers at the star's ground. */
	private static final float MOST = 0.8f;
	/** From how far above the star's ground the glare starts, in its half-widths. */
	private static final double FROM = 1.5;
	/** The glare's color, before the star's own tint: a white-hot yellow. */
	private static final Vector3f COLOR = new Vector3f(1.0f, 0.86f, 0.62f);

	/** For tests: how much of the view the glare covered in the last frame; and whether to leave it undrawn, to see under it. */
	public static volatile float lastShown;
	public static volatile boolean hiddenForTests;

	private StarGlare() {
	}

	/** How much of the view the glare covers now (0 to {@link #MOST}), and in what color. */
	public static float amount(Minecraft minecraft, Vector3f color) {
		if (minecraft.level == null || !UniverseDimension.is(minecraft.level) || !DistantBodies.knowsUniverse()) {
			return 0;
		}

		Vec3 camera = minecraft.gameRenderer.mainCamera().position();
		Frame frame = ClientSystem.current().frameAt(camera.x, camera.y, camera.z);

		if (frame == null || frame.isPlot() || !frame.body().isStar()) {
			return 0;
		}

		BodySpec star = frame.body();
		Vector3d p = frame.transform().plotToBody(new Vector3d(camera.x, camera.y, camera.z), new Vector3d());
		// Above its ground: on a face, square to it; in its space (whose axes the star turns in), from its middle, less as far as its cube reaches round.
		double above = frame.isFace() ? CubeFace.height(p.x, p.y, p.z) - star.halfWidth() : p.length() - 1.2 * star.halfWidth();
		double t = Math.clamp(1 - above / (FROM * star.halfWidth()), 0, 1);
		Vector3f tint = StarColor.tint(star);
		color.set(COLOR).mul(tint).min(new Vector3f(1));
		return (float) (MOST * t * t * (3 - 2 * t));
	}

	public static void hud(GuiGraphicsExtractor graphics, DeltaTracker delta) {
		Minecraft minecraft = Minecraft.getInstance();
		Vector3f color = new Vector3f();
		float shown = amount(minecraft, color) * ClientSettings.STAR_GLARE.get().floatValue();
		lastShown = shown;

		if (shown > 0.005f && !hiddenForTests) {
			graphics.fill(0, 0, graphics.guiWidth(), graphics.guiHeight(), ARGB.colorFromFloat(shown, color.x, color.y, color.z));
		}
	}
}
