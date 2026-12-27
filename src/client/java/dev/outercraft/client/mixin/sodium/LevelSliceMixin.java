package dev.outercraft.client.mixin.sodium;

import com.llamalad7.mixinextras.injector.ModifyReturnValue;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import com.llamalad7.mixinextras.sugar.Local;
import org.jspecify.annotations.Nullable;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

import net.caffeinemc.mods.sodium.client.world.LevelSlice;
import net.caffeinemc.mods.sodium.client.world.cloned.ChunkRenderContext;
import net.caffeinemc.mods.sodium.client.world.cloned.ClonedChunkSectionCache;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.core.BlockPos;
import net.minecraft.core.SectionPos;
import net.minecraft.world.level.ColorResolver;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.LightLayer;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.chunk.LevelChunkSection;

import dev.outercraft.client.compat.sodium.SeamContext;
import dev.outercraft.client.compat.sodium.SodiumCopy;
import dev.outercraft.client.render.seam.SeamCells;
import dev.outercraft.client.render.seam.SeamMeshing;
import dev.outercraft.client.render.seam.SeamView;

/**
 * Sodium's block snapshot for building one section (as the game's own, see
 * {@code RenderSectionRegionMixin}): near a cube edge it also copies the neighboring faces' blocks
 * that physically sit in and around the section, and answers every question about a cell (which
 * block, how much light) from the face that really owns it.
 */
@Mixin(LevelSlice.class)
abstract class LevelSliceMixin implements SeamContext {
	@Unique
	private static final BlockState AIR = Blocks.AIR.defaultBlockState();

	@Unique
	private @Nullable SeamView outercraft$view;

	@Shadow
	@Final
	private ClientLevel level;

	@Shadow
	public abstract BlockState getBlockState(int blockX, int blockY, int blockZ);

	@Shadow
	public abstract int getBrightness(LightLayer type, BlockPos pos);

	@Override
	public @Nullable SeamView outercraft$view() {
		return outercraft$view;
	}

	@Override
	public void outercraft$setView(@Nullable SeamView view) {
		outercraft$view = view;
	}

	/** A section that is empty in its own face's map is still built if a neighboring face's blocks show in it. */
	@WrapOperation(method = "prepare", at = @At(value = "INVOKE", target = "Lnet/minecraft/world/level/chunk/LevelChunkSection;hasOnlyAir()Z"))
	private static boolean outercraft$notEmptyIfNeighborsShowHere(LevelChunkSection section, Operation<Boolean> original, @Local(argsOnly = true) Level level,
			@Local(argsOnly = true) SectionPos pos) {
		return original.call(section) && !(level instanceof ClientLevel client && SeamMeshing.hasForeignBlocks(client, pos.asLong()));
	}

	@Inject(method = "prepare", at = @At("RETURN"))
	private static void outercraft$addNeighboringFaces(Level level, SectionPos pos, ClonedChunkSectionCache cache, CallbackInfoReturnable<@Nullable ChunkRenderContext> cir) {
		ChunkRenderContext context = cir.getReturnValue();

		if (context != null && level instanceof ClientLevel client) {
			long start = System.nanoTime();
			((SeamContext) context).outercraft$setView(SeamMeshing.viewFor(client, pos.asLong(), (x, y, z) -> SodiumCopy.of(cache.acquire(x, y, z))));
			SeamMeshing.viewNanos.addAndGet(System.nanoTime() - start);
		}
	}

	@Inject(method = "copyData", at = @At("TAIL"))
	private void outercraft$takeView(ChunkRenderContext context, CallbackInfo ci) {
		outercraft$view = ((SeamContext) context).outercraft$view();
	}

	/**
	 * (Sodium's own answer, air outside its copy, is replaced rather than skipped: a cancellable hook made an
	 * object at every one of these lookups, millions a second while sections are built; found on 2026-12-02.)
	 */
	@ModifyReturnValue(method = "getBlockState(III)Lnet/minecraft/world/level/block/state/BlockState;", at = @At("RETURN"))
	private BlockState outercraft$fromOwningFace(BlockState own, @Local(argsOnly = true, ordinal = 0) int x, @Local(argsOnly = true, ordinal = 1) int y,
			@Local(argsOnly = true, ordinal = 2) int z) {
		SeamView view = outercraft$view;

		if (view == null) {
			return own;
		}

		if (!SeamCells.resolve(view, x, y, z)) {
			return AIR;
		} else if (!SeamCells.ownedHere(view)) {
			return SeamCells.seenFromViewer(view, SeamCells.foreignState(view));
		}

		BlockPos at = SeamCells.ownerPos(view);

		// One of the viewer's own cells, given in a neighboring face's map: where the viewer stores it.
		return at.getX() != x || at.getY() != y || at.getZ() != z ? getBlockState(at.getX(), at.getY(), at.getZ()) : own;
	}

	/** Light, too, comes from the face that owns the cell (otherwise space under a face's ground would count as open sky). */
	@ModifyReturnValue(method = "getBrightness", at = @At("RETURN"))
	private int outercraft$lightFromOwningFace(int own, @Local(argsOnly = true) LightLayer layer, @Local(argsOnly = true) BlockPos pos) {
		SeamView view = outercraft$view;

		if (view != null && SeamCells.isOnBoundary(view, pos)) {
			int beside = getBrightness(layer, pos.below());

			if (beside > 0) {
				return beside;
			}
		}

		if (view == null || !SeamCells.resolve(view, pos.getX(), pos.getY(), pos.getZ())) {
			return own;
		}

		BlockPos at = SeamCells.ownerPos(view);

		if (!SeamCells.ownedHere(view)) {
			// As the game's own builder does: from the light engine, where the owning face stores the cell.
			return level.getBrightness(layer, at.immutable());
		}

		return at.equals(pos) ? own : getBrightness(layer, at.immutable());
	}

	/**
	 * Colors that depend on the biome (grass, leaves, water) are those where the cell really is: in the
	 * owning face's map. Sodium's copy of the biomes covers only the viewer's own map round the section,
	 * which past the face's edge is not the planet's ground; the game's own (cached) colors are used there.
	 */
	@Inject(method = "getBlockTint", at = @At("HEAD"), cancellable = true)
	private void outercraft$tintFromOwningFace(BlockPos pos, ColorResolver resolver, CallbackInfoReturnable<Integer> cir) {
		SeamView view = outercraft$view;

		if (view != null && SeamCells.resolve(view, pos.getX(), pos.getY(), pos.getZ())
				&& (!SeamCells.ownedHere(view) || !SeamCells.ownerPos(view).equals(pos))) {
			cir.setReturnValue(level.getBlockTint(SeamCells.ownerPos(view).immutable(), resolver));
		}
	}

	@Inject(method = "getRawBrightness", at = @At("HEAD"), cancellable = true)
	private void outercraft$rawLightFromOwningFace(BlockPos pos, int ambientDarkness, CallbackInfoReturnable<Integer> cir) {
		if (outercraft$view != null) {
			cir.setReturnValue(Math.max(getBrightness(LightLayer.BLOCK, pos), getBrightness(LightLayer.SKY, pos) - ambientDarkness));
		}
	}
}
