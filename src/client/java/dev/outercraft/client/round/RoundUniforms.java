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

	private static final int HEIGHTS = EdgeHeights.EDGES * (EdgeHeights.STEPS + 1), SIZE = HEIGHTS * 4 + 16 + 3 * 64 + 2 * 16;
	private static final int USAGE = GpuBuffer.USAGE_UNIFORM;

	private static @Nullable DynamicGpuDataStorageMapped<Numbers> storage;
	private static @Nullable GpuBuffer nothing;
	private static boolean written;
	/** This frame's numbers for the blocks of each face, once worked out, and those of the face being drawn (null: the camera's own). */
	private static final @Nullable GpuBufferSlice[] faces = new GpuBufferSlice[CubeFace.ALL.length];
	private static @Nullable GpuBufferSlice drawing, body;

	private RoundUniforms() {
	}

	/** The numbers for one draw, in single precision as the graphics card has them. */
	private record Numbers(RoundShape shape, Matrix4f toBody, Matrix4f drawn, Matrix4f nearby, Vector3d feet, double near, double amount, Vector3dc light) implements DynamicGpuDataStorage.DynamicGpuData {
		@Override
		public void write(ByteBuffer into) {
			EdgeHeights edges = shape.edges();

			for (int edge = 0; edge < EdgeHeights.EDGES; edge++) {
				for (int step = 0; step <= EdgeHeights.STEPS; step++) {
					into.putFloat(edges.height(edge, step));
				}
			}

			Std140Builder.intoBuffer(into).putVec4((float) shape.halfWidth(), (float) shape.level(), (float) shape.under(), (float) shape.shell())
					.putMat4f(toBody).putMat4f(drawn).putMat4f(nearby).putVec4((float) feet.x, (float) feet.y, (float) feet.z, (float) near)
					.putVec4((float) amount, (float) light.x(), (float) light.y(), (float) light.z());
		}
	}

	/** Called at the start of each frame, once it is known what it is drawn by. */
	static void startFrame() {
		drawing = body = null;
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
		return drawing != null ? drawing : PackTargets.throughPack.getAsBoolean() ? none() : ofOwnFace();
	}

	private static GpuBufferSlice ofOwnFace() {
		RoundView view = RoundView.now();
		return view == null || view.frame().face() == null ? none() : ofFace(view, view.frame().face(), new Matrix4f());
	}

	/**
	 * From here on the blocks of another face than the camera's are drawn, in this pass (or, without one, in those opened from now on),
	 * until {@link #blocksDone}.
	 *
	 * @param draw turns places as its renderer has them, before the view's own turn, to those of the camera's map round the camera
	 */
	public static void otherFace(@Nullable RenderPass pass, @Nullable CubeFace face, Matrix4fc draw) {
		RoundView view = RoundView.now();
		drawing = view == null || face == null || view.frame().face() == null ? none() : ofFace(view, face, draw);

		if (pass != null) {
			pass.setUniform(NAME, drawing);
		}
	}

	/** From here on the blocks of the camera's own face are drawn in this pass, until {@link #blocksDone}. */
	public static void ownFace(RenderPass pass) {
		pass.setUniform(NAME, ofOwnFace());
	}

	/** And again whatever else there is. */
	public static void blocksDone(@Nullable RenderPass pass) {
		drawing = null;

		if (pass != null) {
			pass.setUniform(NAME, bound());
		}
	}

	private static GpuBufferSlice ofFace(RoundView view, CubeFace face, Matrix4fc draw) {
		GpuBufferSlice slice = faces[face.ordinal()];

		if (slice == null) {
			slice = write(view, view.mapToBody(new Matrix4d()).mul(new Matrix4d(draw)));
			faces[face.ordinal()] = slice;
		}

		return slice;
	}

	/** The numbers for what is drawn by its places in the body the camera is at ({@link RoundPicture}): in the body's own coordinates still. */
	public static GpuBufferSlice ofBody() {
		RoundView view = RoundView.now();

		if (body == null) {
			body = view == null ? none() : write(view, new Matrix4d());
		}

		return body;
	}

	/** The numbers for a body seen from somewhere else, by its places in it: as its ball lies, about its middle. (Its light its shaders are told otherwise.) */
	public static GpuBufferSlice ofBody(RoundShape shape) {
		Matrix4f same = new Matrix4f();
		return write(new Numbers(shape, same, same, same, new Vector3d(), 0, 1, new Vector3d()));
	}

	/** {@code toBody} takes places as the draw has them to the body's own coordinates: a turn and a move. */
	private static GpuBufferSlice write(RoundView view, Matrix4d toBody) {
		RoundPicture picture = view.picture();
		Matrix4d fromBody = toBody.invertAffine(new Matrix4d());
		Vector3dc feet = picture.feet(), drawnFeet = picture.drawnFeet();
		Matrix4d drawn = new Matrix4d(fromBody).translate(feet).mul(new Matrix4d(picture.laid())).translate(-drawnFeet.x(), -drawnFeet.y(), -drawnFeet.z());
		Matrix4d nearby = new Matrix4d(fromBody).translate(feet).mul(new Matrix4d(picture.nearby())).translate(-feet.x(), -feet.y(), -feet.z()).mul(toBody);
		return write(new Numbers(picture.shape(), new Matrix4f(toBody), new Matrix4f(drawn), new Matrix4f(nearby), fromBody.transformPosition(new Vector3d(feet)), picture.near(), picture.amount(),
				new Vector3d(view.sun()).mul(1 + view.fromAfar())));
	}

	private static GpuBufferSlice write(Numbers numbers) {
		if (storage == null) {
			storage = new DynamicGpuDataStorageMapped<>("OuterCraft round worlds", SIZE, USAGE, 32);
		}

		written = true;
		return storage.writeData(numbers);
	}
}
