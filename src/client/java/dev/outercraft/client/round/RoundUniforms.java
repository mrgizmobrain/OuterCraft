package dev.outercraft.client.round;

import java.nio.ByteBuffer;
import java.util.Arrays;

import com.mojang.blaze3d.buffers.Std140Builder;
import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.renderpearl.api.buffers.GpuBuffer;
import com.mojang.renderpearl.api.buffers.GpuBufferSlice;
import com.mojang.renderpearl.api.commands.RenderPass;
import com.mojang.renderpearl.api.pipeline.BindGroupLayout;
import com.mojang.renderpearl.api.pipeline.UniformType;
import org.joml.Matrix4d;
import org.joml.Matrix4f;
import org.joml.Matrix4fc;
import org.joml.Vector3d;
import org.joml.Vector3dc;
import org.jspecify.annotations.Nullable;

import net.minecraft.client.renderer.DynamicGpuDataStorage;
import net.minecraft.client.renderer.DynamicGpuDataStorageMapped;

import dev.outercraft.client.render.PackTargets;
import dev.outercraft.math.CubeFace;
import dev.outercraft.round.EdgeHeights;
import dev.outercraft.round.RoundPicture;
import dev.outercraft.round.RoundShape;
import dev.outercraft.round.Upright;
import dev.outercraft.universe.BodySpec;
import dev.outercraft.worldgen.PlanetTerrain;

/**
 * What the vertex shaders of blocks, of the far ground and of whole planets go by to draw a planet as a ball (Phase 10): one block of
 * uniforms, the same in all of them ({@code shaders/include/round_draw.glsl}), with other numbers in it for each face and each body
 * drawn in a frame. All of their pipelines have it, and it is always there: with nothing in it, everything is drawn where it is.
 *
 * <p>Render thread only.
 */
public final class RoundUniforms {
	/** Its name in the shaders. */
	public static final String NAME = "OuterCraftRound";
	public static final BindGroupLayout LAYOUT = BindGroupLayout.builder().withUniform(NAME, UniformType.UNIFORM_BUFFER).build();

	private static final int HEIGHTS = EdgeHeights.EDGES * (EdgeHeights.STEPS + 1), SIZE = HEIGHTS * 4 + 16 + 3 * 64 + 5 * 16;
	private static final int USAGE = GpuBuffer.USAGE_UNIFORM;

	private static @Nullable DynamicGpuDataStorageMapped<Numbers> storage;
	private static @Nullable GpuBuffer nothing;
	private static boolean written;
	/** This frame's numbers for the blocks of each face, once worked out, then those for its water. */
	private static final @Nullable GpuBufferSlice[] faces = new GpuBufferSlice[CubeFace.ALL.length * 2];
	private static @Nullable GpuBufferSlice body, sky;
	/** Another face than the camera's, being drawn (null: none), and by what. */
	private static @Nullable CubeFace other;
	private static Matrix4fc otherDraw = new Matrix4f();
	/** Whether blocks one sees through are: a sea is drawn no farther than a planet's edge, or there would be two over each other there. */
	private static boolean water;

	private RoundUniforms() {
	}

	/** The numbers for one draw, in single precision as the graphics card has them. */
	private record Numbers(RoundShape shape, @Nullable CubeFace face, double sea, Matrix4f toBody, Matrix4f drawn, Matrix4f nearby, Vector3d feet, double near, double amount, double lit, Vector3dc light, @Nullable Upright upright, Vector3d next, Vector3d after) implements DynamicGpuDataStorage.DynamicGpuData {
		@Override
		public void write(ByteBuffer into) {
			EdgeHeights edges = shape.edges();

			for (int edge = 0; edge < EdgeHeights.EDGES; edge++) {
				for (int step = 0; step <= EdgeHeights.STEPS; step++) {
					into.putFloat(edges.height(edge, step));
				}
			}

			Std140Builder.intoBuffer(into).putVec4((float) shape.halfWidth(), face == null ? 0 : face.sign() * (face.axis() + 1), (float) sea, (float) lit)
					.putMat4f(toBody).putMat4f(drawn).putMat4f(nearby).putVec4((float) feet.x, (float) feet.y, (float) feet.z, (float) near)
					.putVec4((float) amount, (float) light.x(), (float) light.y(), (float) light.z())
					.putVec4((float) next.x, (float) next.y, (float) next.z, upright == null ? 0 : (float) upright.fromNext())
					.putVec4((float) after.x, (float) after.y, (float) after.z, upright == null ? 0 : (float) upright.fromAfter())
					.putVec4(upright == null ? 0 : (float) upright.deep(), upright == null ? 0 : (float) upright.width(), upright == null ? 0 : (float) upright.thinner(), 0);
		}
	}

	/** Called at the start of each frame, once it is known what it is drawn by. */
	static void startFrame() {
		body = null;
		sky = null;
		other = null;
		water = false;
		Arrays.fill(faces, null);

		if (storage != null && written) {
			storage.endFrame();
			written = false;
		}
	}

	/** Nothing is bent. */
	public static GpuBufferSlice none() {
		if (nothing == null) {
			nothing = RenderSystem.getDevice().createBuffer(() -> "OuterCraft nothing round", USAGE | GpuBuffer.USAGE_COPY_DST, ByteBuffer.allocateDirect(SIZE));
		}

		return nothing.slice();
	}

	/**
	 * What is handed over with every pass: the numbers for the blocks of the face drawn now. With a shader pack nothing is bent unless
	 * its drawing says so itself: the programs it draws the ground by draw other things too, which are already where they are drawn
	 * (blocks on the move).
	 */
	public static GpuBufferSlice bound() {
		return other != null ? ofFace(other, otherDraw) : PackTargets.throughPack.getAsBoolean() ? none() : ofOwnFace();
	}

	/**
	 * What the ground is moved by, and lit: down in a cave it is not moved, but lit still as on the ball ({@link RoundView#sky}). (A shader pack
	 * does that by itself, and is handed nothing then.)
	 */
	private static @Nullable RoundView ground() {
		RoundView now = RoundView.now();
		return now != null || PackTargets.throughPack.getAsBoolean() ? now : RoundView.sky();
	}

	private static GpuBufferSlice ofOwnFace() {
		RoundView view = ground();
		return view == null ? none() : ofFace(view.frame().face(), new Matrix4f());
	}

	/** From here on layers of blocks of the game's own drawing are drawn in this pass: whether of such as one sees through. Until the next ones, or {@link #blocksDone}. */
	public static void layers(RenderPass pass, boolean seenThrough) {
		if (water != seenThrough) {
			water = seenThrough;
			pass.setUniform(NAME, bound());
		}
	}

	/**
	 * From here on the blocks of another face than the camera's are drawn, in this pass (or, without one, in those opened from now on),
	 * until {@link #blocksDone}.
	 *
	 * @param draw turns places as its renderer has them, before the view's own turn, to those of the camera's map round the camera
	 */
	public static void otherFace(@Nullable RenderPass pass, CubeFace face, Matrix4fc draw) {
		other = face;
		otherDraw = draw;

		if (pass != null) {
			pass.setUniform(NAME, bound());
		}
	}

	/** From here on the blocks of the camera's own face are drawn in this pass, until {@link #blocksDone}, and of another one from {@link #otherFace} on: whether such as one sees through. */
	public static void ownFace(RenderPass pass, boolean seenThrough) {
		water = seenThrough;
		pass.setUniform(NAME, ofOwnFace());
	}

	/** And again whatever else there is. */
	public static void blocksDone(@Nullable RenderPass pass) {
		other = null;
		water = false;

		if (pass != null) {
			pass.setUniform(NAME, bound());
		}
	}

	private static GpuBufferSlice ofFace(@Nullable CubeFace face, Matrix4fc draw) {
		RoundView view = ground();

		if (view == null || face == null || view.frame().face() == null) {
			return none();
		}

		int at = face.ordinal() + (water ? CubeFace.ALL.length : 0);
		GpuBufferSlice slice = faces[at];

		if (slice == null) {
			slice = write(view, moved(), face, water ? sea(view.body()) : 0, view.mapToBody(new Matrix4d()).mul(new Matrix4d(draw)));
			faces[at] = slice;
		}

		return slice;
	}

	/** How high the planet's seas reach, from its middle (a hair higher, for what few digits there are); 0 if it has none. */
	private static double sea(BodySpec body) {
		return body.hasSurface() && PlanetTerrain.of(body).hasSeas() ? body.halfWidth() + PlanetTerrain.SEA_LEVEL_OFFSET + 0.01 : 0;
	}

	/** The numbers for what is drawn by its places in the body the camera is at ({@link RoundPicture}): in the body's own coordinates still. */
	public static GpuBufferSlice ofBody() {
		if (body == null) {
			RoundView view = ground();
			body = view == null ? none() : write(view, moved(), null, 0, new Matrix4d());
		}

		return body;
	}

	/** The same for what is over its ground, its clouds ({@link RoundView#sky}). */
	public static GpuBufferSlice ofSky() {
		if (sky == null) {
			RoundView view = RoundView.sky();
			sky = view == null ? none() : write(view, view.picture().amount(), null, 0, new Matrix4d());
		}

		return sky;
	}

	/** How much of the way to the ball the ground is moved. */
	private static double moved() {
		RoundView now = RoundView.now();
		return now == null ? 0 : now.picture().amount();
	}

	/** The numbers for a body seen from somewhere else, by its places in it: as its ball lies, about its middle. (Its light its shaders are told otherwise.) */
	public static GpuBufferSlice ofBody(RoundShape shape) {
		Matrix4f same = new Matrix4f();
		return write(new Numbers(shape, null, 0, same, same, same, new Vector3d(), 0, 1, 1, new Vector3d(), null, new Vector3d(), new Vector3d()));
	}

	/** For one face's blocks, or any places of the body; {@code toBody} takes places as the draw has them to the body's own coordinates: a turn and a move. */
	private static GpuBufferSlice write(RoundView view, double moved, @Nullable CubeFace face, double sea, Matrix4d toBody) {
		RoundPicture picture = view.picture();
		Matrix4d fromBody = toBody.invertAffine(new Matrix4d());
		Vector3dc feet = picture.feet(), drawnFeet = picture.drawnFeet();
		Upright upright = picture.upright();
		Matrix4d drawn = new Matrix4d(fromBody).translate(feet).mul(new Matrix4d(picture.laid())).translate(-drawnFeet.x(), -drawnFeet.y(), -drawnFeet.z());
		Matrix4d nearby = new Matrix4d(fromBody).translate(feet).mul(new Matrix4d(picture.nearby())).translate(-feet.x(), -feet.y(), -feet.z()).mul(toBody);
		return write(new Numbers(picture.shape(), face, sea, new Matrix4f(toBody), new Matrix4f(drawn), new Matrix4f(nearby), fromBody.transformPosition(new Vector3d(feet)), picture.near(), moved, lit(),
				new Vector3d(view.sun()).mul(1 + view.fromAfar()), upright, upright == null ? new Vector3d() : fromBody.transformDirection(new Vector3d(upright.next())),
				upright == null ? new Vector3d() : fromBody.transformDirection(new Vector3d(upright.after()))));
	}

	/** How much of the ball there is for the daylight. */
	private static double lit() {
		RoundView over = RoundView.sky();
		return over == null ? 0 : over.picture().amount();
	}

	private static GpuBufferSlice write(Numbers numbers) {
		if (storage == null) {
			storage = new DynamicGpuDataStorageMapped<>("OuterCraft round worlds", SIZE, USAGE, 32);
		}

		written = true;
		return storage.writeData(numbers);
	}
}
