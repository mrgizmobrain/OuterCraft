package dev.outercraft.client.mixin;

import org.jspecify.annotations.Nullable;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.renderer.chunk.RenderSectionRegion;
import net.minecraft.client.renderer.chunk.SectionCopy;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.ColorResolver;
import net.minecraft.world.level.LightLayer;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.lighting.LevelLightEngine;
import net.minecraft.world.level.material.FluidState;

import dev.outercraft.client.render.seam.SeamCells;
import dev.outercraft.client.render.seam.SeamLookup;
import dev.outercraft.client.render.seam.SeamRegion;
import dev.outercraft.client.render.seam.SeamView;

/**
 * The game's block snapshot for building one section. Near a cube edge it is given a
 * {@link SeamView}, and then answers every question about a cell (which block, which fluid, how much
 * light) from the face that really owns that cell, and also about cells in the neighboring faces'
 * own maps. Everywhere else it behaves exactly as before.
 */
@Mixin(RenderSectionRegion.class)
abstract class RenderSectionRegionMixin implements SeamRegion {
	@Shadow
	@Final
	private LevelLightEngine lightEngine;

	@Shadow
	@Final
	private ClientLevel level;

	@Unique
	private @Nullable SeamView outercraft$view;

	@Shadow
	private SectionCopy getSection(int sectionX, int sectionY, int sectionZ) {
		throw new AssertionError();
	}

	@Override
	public @Nullable SeamView outercraft$view() {
		return outercraft$view;
	}

	@Override
	public void outercraft$setView(@Nullable SeamView view) {
		outercraft$view = view;
	}

	@Override
	public BlockState outercraft$ownState(BlockPos pos) {
		return getSection(pos.getX() >> 4, pos.getY() >> 4, pos.getZ() >> 4).getBlockState(pos);
	}

	@Inject(method = "getBlockState", at = @At("HEAD"), cancellable = true)
	private void outercraft$fromOwningFace(BlockPos pos, CallbackInfoReturnable<BlockState> cir) {
		SeamView view = outercraft$view;

		if (view != null) {
			cir.setReturnValue(SeamLookup.state(view, this, pos));
		}
	}

	@Inject(method = "getFluidState", at = @At("HEAD"), cancellable = true)
	private void outercraft$fluidFromOwningFace(BlockPos pos, CallbackInfoReturnable<FluidState> cir) {
		SeamView view = outercraft$view;

		if (view != null) {
			cir.setReturnValue(SeamLookup.state(view, this, pos).getFluidState());
		}
	}

	@Inject(method = "getBlockEntity", at = @At("HEAD"), cancellable = true)
	private void outercraft$noForeignBlockEntities(BlockPos pos, CallbackInfoReturnable<@Nullable BlockEntity> cir) {
		SeamView view = outercraft$view;

		if (view != null && !SeamLookup.isOwnCell(view, pos)) {
			cir.setReturnValue(null);
		}
	}

	/** Grass, leaves and water are tinted by the biome where the cell's own face stores it. */
	@Inject(method = "getBlockTint", at = @At("HEAD"), cancellable = true)
	private void outercraft$tintFromOwningFace(BlockPos pos, ColorResolver resolver, CallbackInfoReturnable<Integer> cir) {
		SeamView view = outercraft$view;

		if (view != null) {
			BlockPos at = SeamLookup.storedAt(view, pos);

			if (!at.equals(pos)) {
				cir.setReturnValue(level.getBlockTint(at.immutable(), resolver));
			}
		}
	}

	/** Light, too, comes from the face that owns the cell (otherwise space under a face's ground would count as open sky). */
	public int getBrightness(LightLayer layer, BlockPos pos) {
		SeamView view = outercraft$view;

		if (view != null && SeamCells.isOnBoundary(view, pos)) {
			int beside = getBrightness(layer, pos.below());

			if (beside > 0) {
				return beside;
			}
		}

		BlockPos at = view == null ? pos : SeamLookup.storedAt(view, pos);
		return lightEngine.getLayerListener(layer).getLightValue(at);
	}

}
