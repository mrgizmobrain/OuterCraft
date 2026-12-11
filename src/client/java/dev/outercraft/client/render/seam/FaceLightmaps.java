package dev.outercraft.client.render.seam;

import org.joml.Vector3fc;
import org.jspecify.annotations.Nullable;

import com.mojang.renderpearl.api.textures.GpuTextureView;

import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.renderer.Lightmap;
import net.minecraft.client.renderer.state.LightmapRenderState;
import net.minecraft.world.attribute.EnvironmentAttributes;
import net.minecraft.world.phys.Vec3;

import dev.outercraft.environment.FaceBlend;
import dev.outercraft.math.CubeFace;
import dev.outercraft.universe.Frame;
import dev.outercraft.universe.Universe;
import dev.outercraft.universe.UniverseDimension;

/**
 * A lightmap for each neighboring face drawn folded, so its terrain is lit by its own daylight (see
 * {@link FaceBlend#folded}): the game's terrain shaders turn a block's light levels into a color through
 * the lightmap, which the game works out once for the camera. Each is the game's own lightmap, worked
 * out the same way whenever the game's is, with only the sky's share (its strength and color) taken at
 * that face's mix; the folded faces' draws are handed it in place of the game's (with either renderer,
 * and with shader packs that read the game's lightmap).
 */
public final class FaceLightmaps {
	private static final @Nullable Lightmap[] maps = new Lightmap[CubeFace.ALL.length];
	/** Which update of the game's lightmap each was last worked out with; only the latest is used. */
	private static final int[] madeAt = new int[CubeFace.ALL.length];
	private static int update = 1;
	/** The face being drawn folded now, whose lightmap its draw gets; null while the camera's own face is drawn. */
	private static @Nullable CubeFace drawing;
	private static final FaceBlend.Weights camera = new FaceBlend.Weights(), mix = new FaceBlend.Weights();

	/** For tests: the strength of the sky's light each face's lightmap was last worked out with (NaN if none). */
	public static final float[] skyFactors = new float[CubeFace.ALL.length];

	private FaceLightmaps() {
	}

	/** The game has just worked out its lightmap: the folded faces' are worked out alongside it. */
	public static void afterGameLightmap(LightmapRenderState state) {
		if (!state.needsUpdate || !FoldedFaces.FOLDED) {
			return;
		}

		update++;
		Minecraft minecraft = Minecraft.getInstance();
		ClientLevel level = minecraft.level;

		if (level == null || !UniverseDimension.is(level)) {
			return;
		}

		Vec3 at = minecraft.gameRenderer.mainCamera().position();
		Frame frame = dev.outercraft.client.ClientSystem.current().frameAt(at.x, at.y, at.z);

		if (frame == null || frame.face() == null || frame.plot() != null || !frame.body().hasSurface() || FaceBlend.at(at.x, at.y, at.z, camera) == null) {
			return;
		}

		float skyFactor = state.skyFactor;
		Vector3fc skyColor = state.skyLightColor;

		try {
			for (CubeFace face : CubeFace.ALL) {
				if (face == frame.face()) {
					continue;
				}

				FaceBlend.forcing(FaceBlend.folded(camera, face, frame.face(), mix));

				try {
					state.skyFactor = level.environmentAttributes().getValue(EnvironmentAttributes.SKY_LIGHT_FACTOR, at);
					state.skyLightColor = level.environmentAttributes().getValue(EnvironmentAttributes.SKY_LIGHT_COLOR, at);
				} finally {
					FaceBlend.stopForcing();
				}

				Lightmap map = maps[face.ordinal()];

				if (map == null) {
					map = maps[face.ordinal()] = new Lightmap();
				}

				map.render(state);
				madeAt[face.ordinal()] = update;
				skyFactors[face.ordinal()] = state.skyFactor;
			}
		} finally {
			state.skyFactor = skyFactor;
			state.skyLightColor = skyColor;
		}
	}

	/** Sets which face is being drawn folded (null when done). */
	public static void drawing(@Nullable CubeFace face) {
		drawing = face;
	}

	/** The lightmap for what is being drawn now: the folded face's own, or {@code usual}. */
	public static GpuTextureView forDraw(GpuTextureView usual) {
		CubeFace face = drawing;

		if (face == null) {
			return usual;
		}

		Lightmap map = maps[face.ordinal()];
		// Not worked out at the game's last update (the camera has just come off that face): the game's own, which is the same at the edge.
		return map != null && madeAt[face.ordinal()] == update ? map.getTextureView() : usual;
	}

	/** Lets the lightmaps go (the game is closing its renderer). */
	public static void close() {
		for (int i = 0; i < maps.length; i++) {
			if (maps[i] != null) {
				maps[i].close();
				maps[i] = null;
			}
		}
	}
}
