package dev.outercraft.client.round;

import com.mojang.blaze3d.vertex.PoseStack;
import org.joml.Matrix3dc;
import org.joml.Matrix3f;
import org.joml.Matrix4f;
import org.joml.Quaterniond;
import org.joml.Quaternionf;
import org.joml.Vector3d;
import org.joml.Vector3dc;
import org.jspecify.annotations.Nullable;

import net.minecraft.client.renderer.state.level.CameraRenderState;
import net.minecraft.core.BlockPos;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.phys.Vec3;

import dev.outercraft.math.CubeFace;
import dev.outercraft.universe.Seams;

/**
 * Creatures, chests, particles and whatever else is drawn one by one, on a planet drawn as a ball (Phase 10): each is moved to where
 * its place is drawn and turned to stand there. (Blocks, drawn by the million, are bent on the graphics card: see
 * {@code round_draw.glsl}.)
 *
 * <p>Places are given from the camera, in its map's axes, and so is where they are drawn.
 */
public final class RoundThings {
	private RoundThings() {
	}

	/**
	 * What things in the camera's own map are drawn by; null while they are drawn where they are: with planets as cubes, and round
	 * something that goes round the planet, which stays as it is.
	 */
	public static @Nullable RoundView here() {
		RoundView view = RoundView.now();
		return view == null || view.frame().isPlot() ? null : view;
	}

	private static Vector3d toBody(RoundView view, Vector3dc place) {
		return view.mapToBody().transform(place, new Vector3d()).add(view.eye());
	}

	private static Vector3d toMap(RoundView view, Vector3d at) {
		return view.mapToBody().transformTranspose(at.sub(view.eye()));
	}

	/** Where something that is at a place is drawn. */
	public static Vector3d place(RoundView view, Vector3dc place) {
		Vector3d at = toBody(view, place);
		return toMap(view, view.picture().placeOfThing(at.x, at.y, at.z, at));
	}

	/** Where a place on a block of one of the planet's faces is drawn. */
	private static Vector3d placeOfBlock(RoundView view, CubeFace face, Vector3dc place) {
		Vector3d at = toBody(view, place);
		return toMap(view, view.picture().placeOfBlock(face, at.x, at.y, at.z, at));
	}

	/** The same for one in the maps of its face; null where it is drawn where it is. */
	public static @Nullable Vector3d drawnOfBlock(CubeFace face, double x, double y, double z) {
		RoundView view = here();
		Vector3d place = view == null ? null : view.fromCamera(face, x, y, z);
		return place == null ? null : placeOfBlock(view, face, place);
	}

	/** Where a place in the universe's maps is drawn, on whichever face of the planet it is; null if it is drawn where it is. */
	public static @Nullable Vector3d drawn(double x, double y, double z) {
		RoundView view = here();
		Vector3d place = view == null ? null : view.fromCamera(x, y, z);
		return place == null ? null : place(view, place);
	}

	/** How something that stands at a place is drawn: where from the camera, turned how, and how much bigger than it is. */
	private record Stand(Vector3d at, Quaterniond turned, double size) {
		static Stand at(RoundView view, Vector3dc place) {
			if (view.isViewer(place)) {
				// (Not at the picture's feet: down in the ground that is laid by the place their eyes are at.)
				return new Stand(new Vector3d(place), new Quaterniond(), 1);
			}

			Vector3d at = toBody(view, place);
			Quaterniond turned = new Quaterniond(), axes = new Quaterniond().setFromNormalized(view.mapToBody());
			double size = view.picture().thing(at.x, at.y, at.z, turned, at);
			return new Stand(toMap(view, at), turned.mul(axes).premul(axes.conjugate()), size);
		}
	}

	/**
	 * Draws something that stands at a place: from there on, turned as it stands there, and as much smaller or bigger than it is as the
	 * blocks round it. What turns itself to the camera (names, flames, thrown things) still does.
	 */
	public static void standing(RoundView view, PoseStack poseStack, CameraRenderState camera, Vector3dc place, Runnable thing) {
		Stand stand = Stand.at(view, place);
		Quaternionf turn = new Quaternionf(stand.turned);
		Quaternionf facing = new Quaternionf(camera.orientation);
		float size = (float) stand.size;

		poseStack.pushPose();
		poseStack.translate(stand.at.x, stand.at.y, stand.at.z);
		poseStack.rotate(turn);
		poseStack.scale(size, size, size);
		camera.orientation.premul(turn.conjugate());

		try {
			thing.run();
		} finally {
			camera.orientation.set(facing);
			poseStack.popPose();
		}
	}

	/** Draws something at a place from the camera. */
	@FunctionalInterface
	public interface Drawing {
		void at(double x, double y, double z);
	}

	/** Draws a creature or the like in the camera's own map: on a planet drawn as a ball standing where its place is drawn, else where it is. */
	public static void creature(CameraRenderState camera, PoseStack poseStack, double x, double y, double z, Drawing drawing) {
		RoundView view = here();

		if (view == null) {
			drawing.at(x, y, z);
			return;
		}

		standing(view, poseStack, camera, new Vector3d(x, y, z), () -> drawing.at(0, 0, 0));
	}

	/**
	 * Where what runs from one creature to another (a lead, a fishing line) ends for who draws it with the first, in that one's own map. Its end is by the
	 * other, at a hand: on a planet drawn as a ball it goes where that one is drawn standing, and else is only seen from the first one's map.
	 */
	public static Vec3 tied(Entity first, Entity other, Vec3 end, float partialTicks) {
		Vec3 here = first.getPosition(partialTicks), there = other.getPosition(partialTicks);
		RoundView view = here();
		Vector3d stands = view == null ? null : view.fromCamera(here.x, here.y, here.z), holds = view == null ? null : view.fromCamera(there.x, there.y, there.z);

		if (stands == null || holds == null) {
			return Seams.mapInto(end, here.x, here.y, here.z);
		}

		Stand from = Stand.at(view, stands), to = Stand.at(view, holds);
		Vector3d way = view.axesAt(there.x, there.y, there.z).transform(new Vector3d(end.x - there.x, end.y - there.y, end.z - there.z));
		to.turned.transform(way).mul(to.size).add(to.at).sub(from.at);
		from.turned.transformInverse(way).div(from.size);
		view.axesAt(here.x, here.y, here.z).transformTranspose(way);
		return here.add(way.x, way.y, way.z);
	}

	/** From here on a block of the universe's maps is drawn, its corner at 0, as it lies on the ball; false where there is none, or it is not on that. */
	public static boolean block(PoseStack poseStack, BlockPos pos) {
		RoundView view = here();
		Vector3d middle = view == null ? null : view.fromCamera(pos.getX() + 0.5, pos.getY() + 0.5, pos.getZ() + 0.5);
		CubeFace face = middle == null ? null : view.faceAt(pos);

		if (face == null) {
			return false;
		}

		block(view, face, poseStack, middle, view.axesAt(pos.getX() + 0.5, pos.getY() + 0.5, pos.getZ() + 0.5));
		return true;
	}

	/** The same for one whose corner is at a place from the camera. */
	public static boolean block(PoseStack poseStack, Vec3 camera, double x, double y, double z) {
		return block(poseStack, BlockPos.containing(camera.x + x + 0.5, camera.y + y + 0.5, camera.z + z + 0.5));
	}

	/**
	 * From here on a block of one of the planet's faces is drawn, its corner at 0, as it lies on the ball: squeezed and leaning as that is.
	 *
	 * @param middle the place of its middle, and {@code axes} its own map's axes in the camera's
	 */
	public static void block(RoundView view, CubeFace face, PoseStack poseStack, Vector3dc middle, Matrix3dc axes) {
		Vector3d side = new Vector3d();
		Matrix3f lies = new Matrix3f();

		for (int k = 0; k < 3; k++) {
			axes.getColumn(k, side).mul(0.5);
			Vector3d edge = placeOfBlock(view, face, new Vector3d(middle).add(side)).sub(placeOfBlock(view, face, new Vector3d(middle).sub(side)));
			lies.setColumn(k, (float) edge.x, (float) edge.y, (float) edge.z);
		}

		Vector3d at = placeOfBlock(view, face, middle);
		poseStack.translate(at.x, at.y, at.z);
		poseStack.mulPose(new Matrix4f(lies));
		poseStack.translate(-0.5F, -0.5F, -0.5F);
	}
}
