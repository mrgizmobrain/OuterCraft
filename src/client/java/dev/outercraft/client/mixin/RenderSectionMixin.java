package dev.outercraft.client.mixin;

import com.llamalad7.mixinextras.sugar.Local;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.ModifyVariable;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

import net.minecraft.client.renderer.chunk.CompiledSectionMesh;
import net.minecraft.client.renderer.chunk.SectionMesh;
import net.minecraft.client.renderer.chunk.SectionRenderDispatcher;
import net.minecraft.core.SectionPos;
import net.minecraft.world.phys.Vec3;

import dev.outercraft.client.render.seam.FoldedFaces;

/**
 * The game's sections move when the camera does. After crossing an edge they all move to the new
 * face's map: each hands the terrain it had to the folded faces (to be drawn folded) and takes the
 * terrain already built there for its new place (see {@link FoldedFaces}).
 */
@Mixin(SectionRenderDispatcher.RenderSection.class)
abstract class RenderSectionMixin {
	@Shadow
	private volatile long sectionNode;

	@Shadow
	private void releaseSectionMesh(SectionMesh oldMesh) {
		throw new AssertionError();
	}

	@Inject(method = "setSectionNode", at = @At("HEAD"))
	private void outercraft$keepTerrainOfFaceLeft(long newNode, CallbackInfo ci) {
		FoldedFaces.onGameSectionMoving((SectionRenderDispatcher.RenderSection) (Object) this, newNode);
	}

	@Inject(method = "setSectionNode", at = @At("TAIL"))
	private void outercraft$takeTerrainBuiltAlready(long newNode, CallbackInfo ci) {
		FoldedFaces.onGameSectionMoved((SectionRenderDispatcher.RenderSection) (Object) this);
	}

	/**
	 * The game puts a built mesh in its section once it is uploaded, even if the section has moved
	 * since it was built: terrain of the face just left would show in the new face's map until the
	 * section is built again. Such a mesh is let go instead.
	 */
	@Inject(method = "checkSectionMesh", at = @At("HEAD"), cancellable = true)
	private void outercraft$dropMeshOfOldPlace(CompiledSectionMesh mesh, CallbackInfo ci) {
		if (!FoldedFaces.ACTIVE) {
			return;
		}

		Long builtFor = FoldedFaces.BUILT_FOR.get(mesh);

		if (builtFor != null && builtFor != sectionNode) {
			releaseSectionMesh(mesh);
			ci.cancel();
		}
	}

	/** Water and glass of a folded face are sorted from the camera as seen from that face's map. */
	@ModifyVariable(method = "createVertexSorting", at = @At("HEAD"), argsOnly = true)
	private Vec3 outercraft$sortFromItsOwnMap(Vec3 cameraPos, @Local(argsOnly = true) SectionPos sectionPos) {
		return FoldedFaces.cameraFor(sectionPos.asLong(), cameraPos);
	}
}
