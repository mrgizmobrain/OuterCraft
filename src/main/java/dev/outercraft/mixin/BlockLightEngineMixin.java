package dev.outercraft.mixin;

import org.jspecify.annotations.Nullable;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

import net.minecraft.core.BlockPos;
import net.minecraft.core.SectionPos;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.chunk.LightChunkGetter;
import net.minecraft.world.level.lighting.BlockLightEngine;
import net.minecraft.world.level.lighting.LayerLightSectionStorage;
import net.minecraft.world.level.lighting.LightEngine;

import dev.outercraft.universe.EdgeLight;

/**
 * The light of torches and the like goes on over an edge between two faces of a planet (see {@link EdgeLight}): a cell of the boundary is the
 * same one in every map that keeps it, so it has the same light in all of them, as light spreads and as it goes out.
 */
@SuppressWarnings({"rawtypes", "unchecked"})
@Mixin(BlockLightEngine.class)
abstract class BlockLightEngineMixin extends LightEngine {
	@Unique
	private @Nullable EdgeLight outercraft$edges;

	private BlockLightEngineMixin(LightChunkGetter chunkSource, LayerLightSectionStorage storage) {
		super(chunkSource, storage);
	}

	@Shadow
	private int getEmission(long cell, BlockState state) {
		throw new AssertionError();
	}

	/** (Asked for as light first spreads: as the engine is made, so is its level.) */
	@Unique
	private long[] outercraft$copiesOf(long cell) {
		if (outercraft$edges == null) {
			outercraft$edges = EdgeLight.of(chunkSource.getLevel());
		}

		return outercraft$edges.copiesOf(cell);
	}

	@Inject(method = "propagateIncrease", at = @At("TAIL"))
	private void outercraft$spreadOverAnEdge(long cell, long entry, int light, CallbackInfo ci) {
		LightStorageInvoker lights = (LightStorageInvoker) storage;

		for (long copy : outercraft$copiesOf(cell)) {
			if (lights.outercraft$keepsLightOf(SectionPos.blockToSection(copy)) && light > lights.outercraft$light(copy)) {
				lights.outercraft$setLight(copy, light);

				if (light > 1) {
					// (An entry of that light for all six directions: the game writes both kinds alike.)
					enqueueIncrease(copy, QueueEntry.decreaseAllDirections(light));
				}
			}
		}
	}

	@Inject(method = "propagateDecrease", at = @At("TAIL"))
	private void outercraft$goOutOverAnEdge(long cell, long entry, CallbackInfo ci) {
		LightStorageInvoker lights = (LightStorageInvoker) storage;

		for (long copy : outercraft$copiesOf(cell)) {
			int light = lights.outercraft$keepsLightOf(SectionPos.blockToSection(copy)) ? lights.outercraft$light(copy) : 0;

			if (light > QueueEntry.getFromLevel(entry)) {
				// Lit from its own side: light comes back from there. (An entry of that light for no direction; the other maps are gone on to all the same.)
				enqueueIncrease(copy, light);
			} else if (light > 0) {
				BlockState state = getState(BlockPos.of(copy));
				int own = getEmission(copy, state);
				lights.outercraft$setLight(copy, 0);

				if (own < light) {
					enqueueDecrease(copy, QueueEntry.decreaseAllDirections(light));
				}

				if (own > 0) {
					enqueueIncrease(copy, QueueEntry.increaseLightFromEmission(own, isEmptyShape(state)));
				}
			}
		}
	}
}
