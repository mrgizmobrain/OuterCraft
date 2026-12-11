package dev.outercraft.client.render.seam;

import java.util.ArrayList;
import java.util.List;

import org.jspecify.annotations.Nullable;

import com.mojang.blaze3d.vertex.PoseStack;

import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.SubmitNodeCollector;
import net.minecraft.client.renderer.blockentity.BlockEntityRenderDispatcher;
import net.minecraft.client.renderer.blockentity.state.BlockEntityRenderState;
import net.minecraft.client.renderer.state.level.LevelRenderState;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.phys.Vec3;

import dev.outercraft.math.CubeFace;
import dev.outercraft.universe.Frame;
import dev.outercraft.universe.Universe;

/**
 * Chests, signs, banners and the like on the faces drawn folded. The game draws them apart from the
 * terrain, each relative to the camera, from the sections it shows; the folded faces' sections are
 * shown here, so their block entities are taken from them the same way (with the camera as seen from
 * their own map, for how far off they still show) and drawn turned into place, as their terrain is.
 */
public final class FoldedBlockEntities {
	private record Folded(CubeFace face, BlockEntityRenderState state) {
	}

	private static final List<Folded> states = new ArrayList<>();
	/** For tests: block entities drawn on folded faces in the last frame. */
	public static volatile int drawnLastFrame;

	private FoldedBlockEntities() {
	}

	/** The game starts gathering what to draw this frame. */
	public static void begin() {
		states.clear();
	}

	/** The face of the camera's body that {@code camera} is on, or null. */
	public static @Nullable Frame viewOf(Vec3 camera) {
		Frame frame = dev.outercraft.client.ClientSystem.current().frameAt(camera.x, camera.y, camera.z);
		return frame != null && frame.face() != null && frame.plot() == null ? frame : null;
	}

	/** Takes a block entity of a folded face, seen from {@code there} (the camera as seen from that face's map). */
	public static void extract(CubeFace face, BlockEntity blockEntity, Vec3 there, Vec3 camera, float partialTicks) {
		BlockEntityRenderDispatcher dispatcher = Minecraft.getInstance().levelRenderer.blockEntityRenderDispatcher();
		dispatcher.prepare(there);

		try {
			BlockEntityRenderState state = dispatcher.tryExtractRenderState(blockEntity, partialTicks, null, false);

			if (state != null) {
				states.add(new Folded(face, state));
			}
		} finally {
			dispatcher.prepare(camera);
		}
	}

	/** Draws them, each turned into place with its face's terrain, after the game's own. */
	public static void submit(PoseStack poseStack, LevelRenderState levelState, SubmitNodeCollector collector, BlockEntityRenderDispatcher dispatcher) {
		drawnLastFrame = states.size();

		if (states.isEmpty()) {
			return;
		}

		Vec3 camera = levelState.cameraRenderState.pos;
		Frame view = viewOf(camera);

		if (view == null) {
			states.clear();
			return;
		}

		FoldedFaces.Folding[] foldings = new FoldedFaces.Folding[CubeFace.ALL.length];

		for (Folded folded : states) {
			if (folded.face() == view.face()) {
				continue;
			}

			FoldedFaces.Folding folding = foldings[folded.face().ordinal()];

			if (folding == null) {
				folding = foldings[folded.face().ordinal()] = FoldedFaces.folding(view, folded.face(), camera);
			}

			BlockPos pos = folded.state().blockPos;
			Vec3 there = folding.there();
			poseStack.pushPose();
			poseStack.mulPose(folding.rotation());
			poseStack.translate(pos.getX() - there.x, pos.getY() - there.y, pos.getZ() - there.z);
			dispatcher.submit(folded.state(), poseStack, collector, levelState.cameraRenderState);
			poseStack.popPose();
		}

		states.clear();
	}
}
