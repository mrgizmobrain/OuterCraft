package dev.outercraft.client.mixin;

import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import com.llamalad7.mixinextras.sugar.Local;
import it.unimi.dsi.fastutil.longs.LongOpenHashSet;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

import net.minecraft.client.renderer.SectionOcclusionGraph;
import net.minecraft.world.level.ChunkPos;

import dev.outercraft.client.render.seam.FoldedFaces;

/**
 * The game finds what can be seen by walking from the camera's section to those beside it, waiting at chunks that have not
 * come. Past a face's edge most never do, having nothing in them (see {@code BlockColumns}): those are walked through as the
 * empty ones they are. (With Sodium, see its mixins.)
 */
@Mixin(SectionOcclusionGraph.class)
abstract class SectionOcclusionGraphMixin {
	@Shadow
	@Final
	private LongOpenHashSet loadedChunks;

	@Shadow
	public abstract void invalidate();

	@WrapOperation(method = "runUpdates", at = @At(value = "INVOKE", target = "Lit/unimi/dsi/fastutil/longs/LongOpenHashSet;contains(J)Z", ordinal = 0))
	private boolean outercraft$throughNothing(LongOpenHashSet loaded, long chunk, Operation<Boolean> original) {
		return original.call(loaded, chunk) || FoldedFaces.mayNeverCome(ChunkPos.getX(chunk), ChunkPos.getZ(chunk));
	}

	@WrapOperation(method = "runUpdates", at = @At(value = "INVOKE", target = "Lit/unimi/dsi/fastutil/longs/LongOpenHashSet;contains(J)Z", ordinal = 1))
	private boolean outercraft$nothingThere(LongOpenHashSet empty, long section, Operation<Boolean> original, @Local(argsOnly = true, ordinal = 1) LongOpenHashSet loaded) {
		return original.call(empty, section) || !loaded.contains(ChunkPos.fromSectionNode(section));
	}

	/** One of those has come after all (something was built there): nothing waits for it, so what can be seen is found afresh. */
	@Inject(method = "updateLoadedChunks", at = @At("HEAD"))
	private void outercraft$cameAfterAll(LongOpenHashSet added, LongOpenHashSet removed, CallbackInfo ci) {
		added.forEach(chunk -> {
			if (!loadedChunks.contains(chunk) && FoldedFaces.mayNeverCome(ChunkPos.getX(chunk), ChunkPos.getZ(chunk))) {
				invalidate();
			}
		});
	}
}
