package dev.outercraft.client.render;

import java.nio.ByteBuffer;
import java.util.HashMap;
import java.util.Map;

import org.joml.Vector3f;
import org.joml.Vector3fc;
import org.joml.Vector4fc;
import org.jspecify.annotations.Nullable;

import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.renderpearl.api.GpuFormat;
import com.mojang.renderpearl.api.commands.CommandEncoder;
import com.mojang.renderpearl.api.textures.GpuTexture;
import com.mojang.renderpearl.api.textures.GpuTextureView;

import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.renderer.state.LightmapRenderState;
import net.minecraft.core.SectionPos;
import net.minecraft.util.Mth;
import net.minecraft.world.attribute.EnvironmentAttribute;
import net.minecraft.world.attribute.EnvironmentAttributeSystem;
import net.minecraft.world.attribute.EnvironmentAttributes;
import net.minecraft.world.level.LightLayer;
import net.minecraft.world.level.chunk.DataLayer;
import net.minecraft.world.phys.Vec3;

import dev.outercraft.client.ClientSystem;
import dev.outercraft.environment.DayLayers;
import dev.outercraft.universe.Eclipses;
import dev.outercraft.universe.SolarTime;
import dev.outercraft.universe.UniverseClock;
import dev.outercraft.universe.UniverseDimension;

/**
 * An eclipse with a shader pack on. Packs light the world by the time of day, which an eclipse doesn't change: in the middle of a
 * total one it stayed bright day with most of them, the body before the star black in a blue sky (seen on 2026-12-24). So their
 * finished picture is dimmed ({@link SpaceBackdrop}): their sky gives way to OuterCraft's own, and everything else loses as much of
 * its light as was daylight, down to what the game's own light would be ({@link #left}). How much of it was daylight is told by the
 * light levels of the blocks round the camera, kept in a texture ({@link #levels}): what lamps light stays lit, and caves stay as they
 * are. (Those past an edge are taken to have no lamps.) Packs are told the game's colors as they would be without the eclipse
 * ({@link #taken}), or those that go by them would be dimmed twice; clouds, which the game's night darkens more than it does the
 * ground, are given the rest of that as a tint ({@link #onClouds}).
 */
public final class EclipseLight {
	/** The light levels are kept of a cube of this many blocks round the camera, each at its place modulo that ({@code space_backdrop.fsh} has it too). */
	static final int SIZE = 96;
	private static final int SECTIONS = SIZE / 16;
	/** The texture has a square for each height, this many of them side by side. */
	private static final int SQUARES_ACROSS = 12;
	/** Up to this much of the daylight gone, packs' pictures are left as they are. */
	private static final float FROM = 0.05f;
	/** How much stronger than at night the game's daylight must be for all of an eclipse to show. */
	private static final float DAY = 0.3f;

	private static float dark;
	private static final Vector3f left = new Vector3f(1);
	private static double workedOutAt = Double.NaN;
	private static Vec3 workedOutFor = Vec3.ZERO;

	private static final Map<EnvironmentAttribute<?>, Vector3f> taken = new HashMap<>();
	private static long takenAt = Long.MIN_VALUE;

	private static @Nullable GpuTexture levels;
	private static @Nullable GpuTextureView levelsView;
	private static final ByteBuffer square = ByteBuffer.allocateDirect(SIZE * SIZE);
	/** The level the texture holds light levels of (null when it has yet to be filled), when a part of it was last read again, and which is next. */
	private static @Nullable ClientLevel levelsOf;
	private static long readAt;
	private static int next;

	private EclipseLight() {
	}

	/** How much of the daylight at the camera an eclipse has taken with a shader pack on, 0 to 1 (as dark as night); 0 by night, which has none to take. */
	public static float dark() {
		workOut();
		return dark;
	}

	/** How much it leaves of what the open sky lights, by color: as much as of the game's own light. */
	static Vector3f left() {
		workOut();
		return left;
	}

	private static void workOut() {
		Minecraft minecraft = Minecraft.getInstance();
		ClientLevel level = minecraft.level;
		Vec3 at = minecraft.gameRenderer.mainCamera().position();
		double t = level == null ? Double.NaN : UniverseClock.time(level) + minecraft.getDeltaTracker().getGameTimeDeltaPartialTick(true);

		if (t == workedOutAt && at.equals(workedOutFor)) {
			return;
		}

		workedOutAt = t;
		workedOutFor = at;
		dark = 0;
		left.set(1);

		if (level == null || !UniverseDimension.is(level) || !PackTargets.throughPack.getAsBoolean()) {
			return;
		}

		float gone = (float) Eclipses.darkness(Eclipses.hiddenAt(ClientSystem.current(), at.x, at.y, at.z, t));

		if (gone <= FROM) {
			return;
		}

		EnvironmentAttributeSystem attributes = level.environmentAttributes();
		float day = DayLayers.withoutEclipse(() -> attributes.getValue(EnvironmentAttributes.SKY_LIGHT_FACTOR, at));
		float night = DayLayers.atTime(SolarTime.MIDNIGHT, () -> attributes.getValue(EnvironmentAttributes.SKY_LIGHT_FACTOR, at));
		dark = (gone - FROM) / (1 - FROM) * Math.clamp((day - night) / DAY, 0, 1);

		if (dark <= 0) {
			return;
		}

		Vector3fc dayColor = DayLayers.withoutEclipse(() -> attributes.getValue(EnvironmentAttributes.SKY_LIGHT_COLOR, at));
		Vector3fc nightColor = DayLayers.atTime(SolarTime.MIDNIGHT, () -> attributes.getValue(EnvironmentAttributes.SKY_LIGHT_COLOR, at));
		// (With night vision there is light enough without the star.)
		LightmapRenderState game = minecraft.gameRenderer.gameRenderState().lightmapRenderState;
		Vector3f faint = new Vector3f(attributes.getValue(EnvironmentAttributes.AMBIENT_LIGHT_COLOR, at));

		if (game.nightVisionEffectIntensity > 0) {
			faint.max(new Vector3f(game.nightVisionColor).mul(game.nightVisionEffectIntensity));
		}

		float brightness = minecraft.options.gamma().get().floatValue();
		Vector3f now = lit(Mth.lerp(dark, day, night), new Vector3f(dayColor).lerp(nightColor, dark), faint, brightness);
		left.set(now.div(lit(day, dayColor, faint, brightness))).min(new Vector3f(1));
	}

	/** The game's light under the open sky (its lightmap.fsh, with no lamp near). */
	private static Vector3f lit(float strength, Vector3fc color, Vector3fc faint, float brightness) {
		Vector3f lit = new Vector3f(color).mul(strength).add(faint).min(new Vector3f(1));
		float most = Math.max(Math.max(lit.x, lit.y), Math.max(lit.z, 1e-3f)), over = 1 - most;
		return lit.mul(Mth.lerp(brightness, 1, (1 - over * over * over * over) / most)).max(new Vector3f(1e-3f));
	}

	/** How much darker clouds are to be than the ground, by color: as dark in the end as the game's own by night. */
	static Vector3f onClouds() {
		if (dark() <= 0) {
			return new Vector3f(1);
		}

		ClientLevel level = Minecraft.getInstance().level;
		Vec3 at = Minecraft.getInstance().gameRenderer.mainCamera().position();
		Vector3f day = DayLayers.withoutEclipse(() -> color(level, EnvironmentAttributes.CLOUD_COLOR, at)).max(new Vector3f(1e-3f));
		Vector3f night = DayLayers.atTime(SolarTime.MIDNIGHT, () -> color(level, EnvironmentAttributes.CLOUD_COLOR, at));
		return new Vector3f(day).lerp(night, dark).div(day).div(left).min(new Vector3f(1));
	}

	/** What the eclipse has taken from one of the game's colors where the camera is: to be added to it for a pack. */
	public static Vector3f taken(EnvironmentAttribute<?> color) {
		if (dark() <= 0) {
			return new Vector3f();
		}

		ClientLevel level = Minecraft.getInstance().level;
		long tick = level.getGameTime();

		if (tick != takenAt) {
			takenAt = tick;
			taken.clear();
		}

		return new Vector3f(taken.computeIfAbsent(color, c -> {
			Vec3 at = Minecraft.getInstance().gameRenderer.mainCamera().position();
			return DayLayers.withoutEclipse(() -> color(level, c, at)).sub(color(level, c, at));
		}));
	}

	/** One of the game's colors at a place, as a fresh vector, whether it has an alpha (which is left out) or not. */
	private static Vector3f color(ClientLevel level, EnvironmentAttribute<?> color, Vec3 at) {
		return level.environmentAttributes().getValue(color, at) instanceof Vector4fc four ? new Vector3f(four.x(), four.y(), four.z())
				: new Vector3f((Vector3fc) level.environmentAttributes().getValue(color, at));
	}

	/**
	 * The light levels round the camera, for this frame of an eclipse: all read as one begins, and from then on a layer of sections
	 * each tick, in turn.
	 */
	static GpuTextureView levels() {
		ClientLevel level = Minecraft.getInstance().level;
		long tick = level.getGameTime();

		if (levels == null) {
			levels = RenderSystem.getDevice().createTexture(() -> "OuterCraft light levels in an eclipse", GpuTexture.USAGE_COPY_DST | GpuTexture.USAGE_TEXTURE_BINDING, GpuFormat.R8_UNORM,
					SIZE * SQUARES_ACROSS, SIZE * (SIZE / SQUARES_ACROSS), 1, 1);
			levelsView = RenderSystem.getDevice().createTextureView(levels);
		}

		if (levelsOf != level) {
			levelsOf = level;

			for (int i = 0; i < SECTIONS; i++) {
				read(level, i);
			}
		} else if (tick != readAt) {
			read(level, next);
			next = (next + 1) % SECTIONS;
		}

		readAt = tick;
		return levelsView;
	}

	/** No eclipse now: the next one's light levels are read afresh. */
	static void done() {
		levelsOf = null;
	}

	/** Reads one layer of sections into the texture: of those at that height modulo the cube's, the nearest to the camera. */
	private static void read(ClientLevel level, int layer) {
		Vec3 at = Minecraft.getInstance().gameRenderer.mainCamera().position();
		CommandEncoder encoder = RenderSystem.getDevice().createCommandEncoder();
		int height = nearest(layer, at.y);
		DataLayer[] lamps = new DataLayer[SECTIONS * SECTIONS], sky = new DataLayer[lamps.length];
		int[] skyAll = new int[lamps.length];

		for (int i = 0; i < lamps.length; i++) {
			SectionPos section = SectionPos.of(nearest(i % SECTIONS, at.x), height, nearest(i / SECTIONS, at.z));
			lamps[i] = level.getLightEngine().getLayerListener(LightLayer.BLOCK).getDataLayerData(section);
			sky[i] = level.getLightEngine().getLayerListener(LightLayer.SKY).getDataLayerData(section);
			skyAll[i] = sky[i] != null ? 0 : level.getBrightness(LightLayer.SKY, section.origin());
		}

		for (int y = 0; y < 16; y++) {
			for (int z = 0; z < SIZE; z++) {
				for (int x = 0; x < SIZE; x++) {
					int i = (z >> 4) * SECTIONS + (x >> 4);
					int lamp = lamps[i] == null ? 0 : lamps[i].get(x & 15, y, z & 15), open = sky[i] == null ? skyAll[i] : sky[i].get(x & 15, y, z & 15);
					square.put(z * SIZE + x, (byte) (open << 4 | lamp));
				}
			}

			int up = layer * 16 + y;
			encoder.writeToTexture(levels, square.clear(), 0, 0, up % SQUARES_ACROSS * SIZE, up / SQUARES_ACROSS * SIZE, SIZE, SIZE);
		}
	}

	/** Of the sections at {@code index} modulo the cube's size, along one way, the one nearest to the camera's place there. */
	static int nearest(int index, double at) {
		int first = Mth.floor((at - SIZE / 2.0) / 16 + 0.5);
		return first + Math.floorMod(index - first, SECTIONS);
	}
}
