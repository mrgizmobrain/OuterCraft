package dev.outercraft.client.mixin.sodium;

import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import org.jspecify.annotations.Nullable;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

import net.caffeinemc.mods.sodium.client.render.chunk.occlusion.CullType;
import net.caffeinemc.mods.sodium.client.render.chunk.occlusion.RayOcclusionSectionTree;
import net.caffeinemc.mods.sodium.client.render.chunk.tree.Forest;
import net.caffeinemc.mods.sodium.client.render.chunk.tree.Tree;
import net.caffeinemc.mods.sodium.client.render.viewport.Viewport;
import net.minecraft.world.level.Level;

import dev.outercraft.client.compat.sodium.FoldedSodium;

/**
 * Sodium leaves out a section when the line from it to the camera passes through sections it has not found a way into. Past
 * a face's edge there are none for most of it (chunks with nothing in them are never sent), which it took for solid ground:
 * what is built out past an edge would have gone missing along the edge. Nothing there hides anything.
 */
@Mixin(RayOcclusionSectionTree.class)
abstract class RayOcclusionSectionTreeMixin {
	/** The ground of the face the camera is over, in sections: its first x and z, and past its last; null anywhere else. */
	@Unique
	private int @Nullable [] outercraft$ground;

	@Inject(method = "<init>", at = @At("TAIL"))
	private void outercraft$whoseGround(Viewport viewport, float distance, int frame, CullType type, Level level, CallbackInfo ci) {
		outercraft$ground = FoldedSodium.groundOf(level, viewport.getChunkCoord().getX(), viewport.getChunkCoord().getZ());
	}

	@WrapOperation(method = "blockHasObstruction", at = @At(value = "INVOKE", target = "Lnet/caffeinemc/mods/sodium/client/render/chunk/tree/Forest;getPresence(III)I"))
	private int outercraft$clearPastTheEdge(Forest<?> found, int x, int y, int z, Operation<Integer> original) {
		int presence = original.call(found, x, y, z);
		int[] ground = outercraft$ground;
		return presence == Tree.NOT_PRESENT && ground != null && (x < ground[0] || z < ground[1] || x >= ground[2] || z >= ground[3]) ? Tree.PRESENT : presence;
	}
}
