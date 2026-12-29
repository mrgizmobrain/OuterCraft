package dev.outercraft.client.render.seam;

import java.nio.ByteBuffer;
import java.util.Arrays;

import org.joml.Vector3d;
import org.joml.Vector3fc;
import org.jspecify.annotations.Nullable;

import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.renderpearl.api.GpuFormat;
import com.mojang.renderpearl.api.commands.CommandEncoder;
import com.mojang.renderpearl.api.textures.GpuTexture;
import com.mojang.renderpearl.api.textures.GpuTextureView;

import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.renderer.Lightmap;
import net.minecraft.client.renderer.state.LightmapRenderState;
import net.minecraft.world.attribute.EnvironmentAttributes;
import net.minecraft.world.phys.Vec3;

import dev.outercraft.client.ClientSystem;
import dev.outercraft.client.render.DistantBodies;
import dev.outercraft.client.render.PackTargets;
import dev.outercraft.client.round.RoundView;
import dev.outercraft.environment.DayLayers;
import dev.outercraft.environment.FaceBlend;
import dev.outercraft.math.CubeFace;
import dev.outercraft.math.FaceTransform;
import dev.outercraft.round.RoundLight;
import dev.outercraft.universe.BodySpec;
import dev.outercraft.universe.Frame;
import dev.outercraft.universe.SolarTime;
import dev.outercraft.universe.UniverseClock;
import dev.outercraft.universe.UniverseDimension;

/**
 * Each face's terrain lit by its own daylight, and across its edges by its neighbors' (the game's terrain shaders
 * turn a block's light levels into a color through the lightmap, which the game works out once, for the camera).
 *
 * <p>Since 2026-12-20 ("the blocks themselves on the dark side of a face that is next to a face that is lit to have a
 * gradient of light levels almost exactly the way when a block gets further from a torch"): a lightmap for each face
 * alone (the game's own, worked out the same way whenever the game's is, with only the sky's share, its strength and
 * color, taken at that face's daylight), and for each face drawn (the camera's and its four neighbors') a light atlas,
 * its own lightmap with its neighbors' and where its edges are from the camera, which the terrain shaders are handed
 * in place of the game's lightmap (with either renderer; see {@link TerrainLightPatch} for what they do with it).
 *
 * <p>With a shader pack, whose own programs read the game's lightmap as it is, the folded faces are instead handed a
 * lightmap each of the mix of daylight FaceBlend gives them ({@link FaceBlend#folded}; as it all was until then).
 *
 * <p>A planet drawn as a ball (Phase 10) has one atlas for all its faces, of its lightmaps at times of day from day to night: every
 * place of it is lit by how high the star stands there ({@link RoundLight}).
 */
public final class FaceLightmaps {
	/** A light atlas's size: five lightmaps (its face's own, then its neighbors' in the order of {@link #NEIGHBORS}), then its edges' row. */
	public static final int ATLAS_HEIGHT = 96, EDGE_ROW = 80;
	/** Each face's four neighbors, in the order of its atlas. */
	public static final CubeFace[][] NEIGHBORS = new CubeFace[CubeFace.ALL.length][];

	static {
		for (CubeFace face : CubeFace.ALL) {
			NEIGHBORS[face.ordinal()] = Arrays.stream(CubeFace.ALL).filter(other -> other != face && other != face.opposite()).toArray(CubeFace[]::new);
		}
	}

	/** Each face's lightmap alone; or for a planet drawn as a ball, those of the hours of its evening, as many. */
	private static final @Nullable Lightmap[] pure = new Lightmap[CubeFace.ALL.length];
	private static final @Nullable GpuTexture[] atlases = new GpuTexture[CubeFace.ALL.length];
	private static final @Nullable GpuTextureView[] atlasViews = new GpuTextureView[CubeFace.ALL.length];
	/** The one for planets drawn as balls, and whether it is in use. */
	private static @Nullable GpuTexture hours;
	private static @Nullable GpuTextureView hoursView;
	private static boolean hoursFilled;
	/** Which atlases were filled last (the camera's face's and its neighbors'). */
	private static final boolean[] filled = new boolean[CubeFace.ALL.length];
	/** The face the camera was on when the atlases were last filled; null while they are not in use. */
	private static @Nullable CubeFace atlasFace;
	private static @Nullable BodySpec atlasBody;
	/** A row of edges, as handed to the shader: two texels a neighbor. */
	private static final ByteBuffer edgeRow = ByteBuffer.allocateDirect(8 * 4);

	/** With a shader pack: the folded faces' lightmaps, of their mixes. */
	private static final @Nullable Lightmap[] maps = new Lightmap[CubeFace.ALL.length];
	/** Which update of the game's lightmap each was last worked out with; only the latest is used. */
	private static final int[] madeAt = new int[CubeFace.ALL.length];
	private static int update = 1;
	/** The face being drawn folded now, whose lightmap its draw gets; null while the camera's own face is drawn. */
	private static @Nullable CubeFace drawing;
	private static final FaceBlend.Weights camera = new FaceBlend.Weights(), mix = new FaceBlend.Weights();

	/** For tests: the strength of the sky's light each face's lightmap was last worked out with (NaN if none). */
	public static final float[] skyFactors = new float[CubeFace.ALL.length];
	/**
	 * For tests: each face's edges, as last handed to the shader, by neighbor ({@link #NEIGHBORS}): the way the distance
	 * from it grows (in the face's map) and the distance at the camera, so a vertex {@code p} from the camera is {@code
	 * dot(way, p) + distance} blocks from it.
	 */
	public static final float[][] edges = new float[CubeFace.ALL.length][16];

	private FaceLightmaps() {
	}

	/** The game has just worked out its lightmap (or not, this frame): the faces' are worked out alongside it, and where their edges are from the camera now. */
	public static void afterGameLightmap(LightmapRenderState state) {
		if (!FoldedFaces.FOLDED) {
			return;
		}

		if (state.needsUpdate) {
			update++;
		}

		Minecraft minecraft = Minecraft.getInstance();
		ClientLevel level = minecraft.level;
		Vec3 at = minecraft.gameRenderer.mainCamera().position();
		Frame frame = level == null || !UniverseDimension.is(level) ? null : ClientSystem.current().frameAt(at.x, at.y, at.z);

		if (RoundView.now() != null && frame != null && !PackTargets.throughPack.getAsBoolean()) {
			if (state.needsUpdate || !hoursFilled) {
				fillHours(state, level, at);
			}

			atlasFace = null;
			return;
		}

		hoursFilled = false;

		if (frame == null || frame.face() == null || frame.plot() != null || !frame.body().hasSurface() || FaceBlend.at(at.x, at.y, at.z, camera) == null) {
			atlasFace = null;
			return;
		}

		if (PackTargets.throughPack.getAsBoolean()) {
			atlasFace = null;

			// (On a planet drawn as a ball the pack's own light goes by the place, whatever face that is on: see IrisSky.)
			if (state.needsUpdate && RoundView.now() == null) {
				foldedMixes(state, level, at, frame.face());
			}

			return;
		}

		if (state.needsUpdate || atlasFace != frame.face() || atlasBody != frame.body()) {
			fillAtlases(state, level, at, frame);
		}

		CommandEncoder encoder = RenderSystem.getDevice().createCommandEncoder();
		writeEdges(encoder, frame, at, frame.face());

		for (CubeFace face : NEIGHBORS[frame.face().ordinal()]) {
			writeEdges(encoder, frame, at, face);
		}
	}

	/** The lightmaps through the evening, from day to night, and the atlas of a planet drawn as a ball filled with them. */
	private static void fillHours(LightmapRenderState state, ClientLevel level, Vec3 at) {
		float skyFactor = state.skyFactor;
		Vector3fc skyColor = state.skyLightColor;
		boolean needed = state.needsUpdate;
		state.needsUpdate = true;

		try {
			for (int k = 0; k < RoundLight.HOURS; k++) {
				DayLayers.atTime(RoundLight.hour(k), () -> {
					state.skyFactor = level.environmentAttributes().getValue(EnvironmentAttributes.SKY_LIGHT_FACTOR, at);
					state.skyLightColor = level.environmentAttributes().getValue(EnvironmentAttributes.SKY_LIGHT_COLOR, at);
					return null;
				});
				render(k, state);
			}
		} finally {
			state.skyFactor = skyFactor;
			state.skyLightColor = skyColor;
			state.needsUpdate = needed;
		}

		if (hours == null) {
			hours = atlas("OuterCraft light through the evening");
			hoursView = RenderSystem.getDevice().createTextureView(hours);
		}

		CommandEncoder encoder = RenderSystem.getDevice().createCommandEncoder();

		for (int k = 0; k < RoundLight.HOURS; k++) {
			copy(encoder, k, hours, Lightmap.TEXTURE_SIZE * k);
		}

		hoursFilled = true;
	}

	/** Works out one of the lightmaps to be put in an atlas, for this light. */
	private static void render(int number, LightmapRenderState state) {
		if (pure[number] == null) {
			pure[number] = new Lightmap();
		}

		pure[number].render(state);
	}

	/** Each face's lightmap alone, and the camera's face's and its neighbors' atlases filled with them. */
	private static void fillAtlases(LightmapRenderState state, ClientLevel level, Vec3 at, Frame frame) {
		float skyFactor = state.skyFactor;
		Vector3fc skyColor = state.skyLightColor;
		boolean needed = state.needsUpdate;
		Vector3d sun = SolarTime.sunInBody(ClientSystem.current(), frame.body(), UniverseClock.time(level), new Vector3d());
		// (A lightmap is worked out only if the game's is this frame: so, too, when the camera has come onto another face.)
		state.needsUpdate = true;

		try {
			for (CubeFace face : CubeFace.ALL) {
				FaceBlend.forcing(FaceBlend.only(frame.body(), face, camera.place, mix));

				try {
					state.skyFactor = level.environmentAttributes().getValue(EnvironmentAttributes.SKY_LIGHT_FACTOR, at);
					state.skyLightColor = level.environmentAttributes().getValue(EnvironmentAttributes.SKY_LIGHT_COLOR, at);
				} finally {
					FaceBlend.stopForcing();
				}

				// High over it, its daylight turns to space's noon, but its ground keeps its own time of day, as the far ground
				// round the loaded chunks does: by night they lit up as by day in the middle of it, for the last of the way into
				// space, until 2026-12-22. (Squared, as the game's lightmap brightens what is dark: so the two look alike.)
				double share = DistantBodies.groundShare(frame.body(), face, camera.place, sun);
				state.skyFactor *= (float) (share * share);
				render(face.ordinal(), state);
				skyFactors[face.ordinal()] = state.skyFactor;
			}
		} finally {
			state.skyFactor = skyFactor;
			state.skyLightColor = skyColor;
			state.needsUpdate = needed;
		}

		CommandEncoder encoder = RenderSystem.getDevice().createCommandEncoder();
		Arrays.fill(filled, false);
		fill(encoder, frame.face());

		for (CubeFace face : NEIGHBORS[frame.face().ordinal()]) {
			fill(encoder, face);
		}

		atlasFace = frame.face();
		atlasBody = frame.body();
	}

	private static void fill(CommandEncoder encoder, CubeFace face) {
		int f = face.ordinal();

		if (atlases[f] == null) {
			atlases[f] = atlas("OuterCraft light atlas " + face);
			atlasViews[f] = RenderSystem.getDevice().createTextureView(atlases[f]);
		}

		copy(encoder, f, atlases[f], 0);

		for (int i = 0; i < 4; i++) {
			copy(encoder, NEIGHBORS[f][i].ordinal(), atlases[f], Lightmap.TEXTURE_SIZE * (i + 1));
		}

		filled[f] = true;
	}

	private static GpuTexture atlas(String name) {
		// (Copied from only by the in-game test, to see what is in it.)
		return RenderSystem.getDevice().createTexture(() -> name, GpuTexture.USAGE_COPY_DST | GpuTexture.USAGE_COPY_SRC | GpuTexture.USAGE_TEXTURE_BINDING,
				GpuFormat.RGBA8_UNORM, Lightmap.TEXTURE_SIZE, ATLAS_HEIGHT, 1, 1);
	}

	private static void copy(CommandEncoder encoder, int lightmap, GpuTexture into, int row) {
		encoder.copyTextureToTexture(pure[lightmap].getTextureView().texture(), into, 0, 0, row, 0, 0, Lightmap.TEXTURE_SIZE, Lightmap.TEXTURE_SIZE);
	}

	/**
	 * A face's edges from the camera now, into its atlas's last row: for each neighbor, how far a vertex is from the edge
	 * between them (FaceBlend's measure, the difference of how far out it is along each face's outward way, in the
	 * body's axes), as the shader has the vertex, relative to the camera in the face's map ({@link FoldedFaces#drawnCamera}).
	 */
	private static void writeEdges(CommandEncoder encoder, Frame frame, Vec3 at, CubeFace face) {
		int f = face.ordinal();

		if (!filled[f]) {
			return;
		}

		FaceTransform transform = frame.body().faceTransform(face);
		Vec3 from = face == frame.face() ? at : FoldedFaces.drawnCamera(frame, face, at);
		Vector3d cameraInBody = transform.plotToBody(new Vector3d(from.x, from.y, from.z), new Vector3d());
		edgeRow.clear();

		for (int i = 0; i < 4; i++) {
			CubeFace other = NEIGHBORS[f][i];
			Vector3d apart = new Vector3d(face.normalX() - other.normalX(), face.normalY() - other.normalY(), face.normalZ() - other.normalZ());
			Vector3d way = transform.directionToPlot(apart, new Vector3d());
			float distance = (float) apart.dot(cameraInBody);
			edges[f][4 * i] = (float) way.x;
			edges[f][4 * i + 1] = (float) way.y;
			edges[f][4 * i + 2] = (float) way.z;
			edges[f][4 * i + 3] = distance;
			edgeRow.put((byte) (Math.round(way.x) + 1)).put((byte) (Math.round(way.y) + 1)).put((byte) (Math.round(way.z) + 1)).put((byte) 255);
			int bits = Float.floatToRawIntBits(distance);
			edgeRow.put((byte) bits).put((byte) (bits >> 8)).put((byte) (bits >> 16)).put((byte) (bits >> 24));
		}

		edgeRow.flip();
		encoder.writeToTexture(atlases[f], edgeRow, 0, 0, 0, EDGE_ROW, 8, 1);
	}

	/** With a shader pack: the folded faces' lightmaps, each of the mix FaceBlend gives it. */
	private static void foldedMixes(LightmapRenderState state, ClientLevel level, Vec3 at, CubeFace cameraFace) {
		float skyFactor = state.skyFactor;
		Vector3fc skyColor = state.skyLightColor;

		try {
			for (CubeFace face : CubeFace.ALL) {
				if (face == cameraFace) {
					continue;
				}

				FaceBlend.forcing(FaceBlend.folded(camera, face, cameraFace, mix));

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

	/** The light texture for the terrain being drawn now: its face's atlas, or (with a shader pack) the folded face's own lightmap, or {@code usual}. */
	public static GpuTextureView forDraw(GpuTextureView usual) {
		RoundView round = RoundView.now();

		if (round != null) {
			return hoursFilled && round.frame().face() != null ? hoursView : usual;
		}

		CubeFace face = drawing;
		CubeFace cameraFace = atlasFace;

		if (cameraFace != null) {
			CubeFace drawn = face == null ? cameraFace : face;
			GpuTextureView atlas = atlasViews[drawn.ordinal()];
			return atlas != null && filled[drawn.ordinal()] ? atlas : usual;
		}

		if (face == null) {
			return usual;
		}

		Lightmap map = maps[face.ordinal()];
		// Not worked out at the game's last update (the camera has just come off that face): the game's own, which is the same at the edge.
		return map != null && madeAt[face.ordinal()] == update ? map.getTextureView() : usual;
	}

	/**
	 * A face's light atlas, for the far ground of the body the camera is on the ground of (so that it is lit as the real ground is,
	 * on both sides of an edge); null where there is none now: from space, with a shader pack, and for the face on the body's other side.
	 * On a planet drawn as a ball always the one of that, but with a shader pack.
	 */
	public static @Nullable GpuTextureView atlas(BodySpec body, CubeFace face) {
		RoundView round = RoundView.now();

		if (round != null) {
			return hoursFilled && body.equals(round.body()) ? hoursView : null;
		}

		return atlasFace != null && filled[face.ordinal()] && body.equals(atlasBody) ? atlasViews[face.ordinal()] : null;
	}

	/** Lets the lightmaps go (the game is closing its renderer). */
	public static void close() {
		atlasFace = null;
		hoursFilled = false;

		if (hoursView != null) {
			hoursView.close();
			hours.close();
			hoursView = null;
			hours = null;
		}

		for (int i = 0; i < CubeFace.ALL.length; i++) {
			if (maps[i] != null) {
				maps[i].close();
				maps[i] = null;
			}

			if (pure[i] != null) {
				pure[i].close();
				pure[i] = null;
			}

			if (atlasViews[i] != null) {
				atlasViews[i].close();
				atlases[i].close();
				atlasViews[i] = null;
				atlases[i] = null;
			}
		}
	}
}
