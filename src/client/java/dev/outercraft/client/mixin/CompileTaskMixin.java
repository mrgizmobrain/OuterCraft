package dev.outercraft.client.mixin;

import com.llamalad7.mixinextras.injector.ModifyExpressionValue;
import com.llamalad7.mixinextras.sugar.Local;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;

import net.minecraft.client.renderer.chunk.CompiledSectionMesh;

import dev.outercraft.client.render.seam.FoldedFaces;

/** Notes which section each mesh is built for (see {@link FoldedFaces#BUILT_FOR}). */
@Mixin(targets = "net.minecraft.client.renderer.chunk.SectionRenderDispatcher$RenderSection$CompileTask")
abstract class CompileTaskMixin {
	@ModifyExpressionValue(method = "doTask", at = @At(value = "NEW", target = "Lnet/minecraft/client/renderer/chunk/CompiledSectionMesh;"))
	private CompiledSectionMesh outercraft$noteWhereBuilt(CompiledSectionMesh mesh, @Local(ordinal = 0) long sectionNode) {
		if (FoldedFaces.ACTIVE) {
			FoldedFaces.BUILT_FOR.put(mesh, sectionNode);
		}

		return mesh;
	}
}
