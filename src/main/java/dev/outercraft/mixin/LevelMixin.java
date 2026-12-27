package dev.outercraft.mixin;

import org.jspecify.annotations.Nullable;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.ModifyVariable;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import com.llamalad7.mixinextras.sugar.Local;

import net.minecraft.core.BlockPos;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.biome.Biome;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.Vec3;

import dev.outercraft.environment.Flames;
import dev.outercraft.environment.LocalSky;
import dev.outercraft.environment.LocalWeather;
import dev.outercraft.environment.SealedRooms;
import dev.outercraft.environment.SkyContext;
import dev.outercraft.interact.SeamInteraction;
import dev.outercraft.lod.FarGround;
import dev.outercraft.tracking.BlockColumns;
import dev.outercraft.universe.Seams;
import dev.outercraft.universe.SharedCells;
import dev.outercraft.universe.UniverseDimension;

/**
 * In the universe:
 * <ul>
 *   <li>refuses any block placed in a cell that the face's map does not own (without this, a block put
 *       just past a cube edge would exist in one map but be invisible and intangible from the face
 *       that really owns that spot);</li>
 *   <li>answers "how dark is the sky?" for a place rather than for the whole world, since each face
 *       has its own time of day (see {@link LocalSky});</li>
 *   <li>keeps rain and snow to the faces of planets, and off desert worlds, whose storms are dust (see
 *       {@link LocalWeather#precipitates}), and lets it rain on terraformed worlds whatever their
 *       ground's climate ({@link LocalWeather#rainsAnyway});</li>
 *   <li>keeps what a flame lights unlit in a vacuum ({@link Flames});</li>
 *   <li>notes changes to the ground for planets' far models ({@link dev.outercraft.lod.FarGround}).</li>
 * </ul>
 */
@Mixin(Level.class)
abstract class LevelMixin implements SkyContext {
	@Shadow
	private int skyDarken;

	@Unique
	private @Nullable Vec3 outercraft$skyContext;

	@Override
	public void outercraft$setSkyContext(@Nullable Vec3 pos) {
		outercraft$skyContext = pos;
	}

	@Inject(method = "setBlock(Lnet/minecraft/core/BlockPos;Lnet/minecraft/world/level/block/state/BlockState;II)Z", at = @At("HEAD"), cancellable = true)
	private void outercraft$keepUnownedCellsEmpty(BlockPos pos, BlockState state, int flags, int limit, CallbackInfoReturnable<Boolean> cir) {
		if (!state.isAir() && UniverseDimension.is((Level) (Object) this) && (!Seams.holdsCell(pos.getX(), pos.getY(), pos.getZ()) || SeamInteraction.goesElsewhere(pos))) {
			cir.setReturnValue(false);
		}
	}

	/** Before a block near the top of a column is set, its chunk's ground is kept as it was, for the far model (see {@link dev.outercraft.lod.FarGround}). */
	@Inject(method = "setBlock(Lnet/minecraft/core/BlockPos;Lnet/minecraft/world/level/block/state/BlockState;II)Z", at = @At("HEAD"))
	private void outercraft$farGround(BlockPos pos, BlockState state, int flags, int limit, CallbackInfoReturnable<Boolean> cir) {
		FarGround.changing((Level) (Object) this, pos);
	}

	/** The world-wide figure, kept for code that asks without a place: measured where the camera is, or on the home planet. */
	@Inject(method = "updateSkyBrightness", at = @At("HEAD"), cancellable = true)
	private void outercraft$skyBrightnessOfAPlace(CallbackInfo ci) {
		Level self = (Level) (Object) this;

		if (UniverseDimension.is(self)) {
			skyDarken = LocalSky.darkenAt(self, LocalSky.reference(self));
			ci.cancel();
		}
	}

	@Inject(method = "getSkyDarken", at = @At("HEAD"), cancellable = true)
	private void outercraft$skyDarkenHere(CallbackInfoReturnable<Integer> cir) {
		Vec3 here = outercraft$skyContext;

		if (here != null && UniverseDimension.is((Level) (Object) this)) {
			cir.setReturnValue(LocalSky.darkenAt((Level) (Object) this, here));
		}
	}

	@Inject(method = "isBrightOutside", at = @At("HEAD"), cancellable = true)
	private void outercraft$brightHere(CallbackInfoReturnable<Boolean> cir) {
		Vec3 here = outercraft$skyContext;

		if (here != null && UniverseDimension.is((Level) (Object) this)) {
			cir.setReturnValue(LocalSky.darkenAt((Level) (Object) this, here) < 4);
		}
	}

	/** Used for whether monsters may spawn on a block; the game passes the block, so use its own sky. */
	public int getMaxLocalRawBrightness(BlockPos pos) {
		Level self = (Level) (Object) this;
		int darken = UniverseDimension.is(self) ? LocalSky.darkenAt(self, Vec3.atCenterOf(pos)) : self.getSkyDarken();
		return self.getMaxLocalRawBrightness(pos, darken);
	}

	@Inject(method = "precipitationAt", at = @At("HEAD"), cancellable = true)
	private void outercraft$onlyPlanetsHaveWeather(BlockPos pos, CallbackInfoReturnable<Biome.Precipitation> cir) {
		if (UniverseDimension.is((Level) (Object) this) && !LocalWeather.precipitates(pos.getX() + 0.5, pos.getZ() + 0.5)) {
			cir.setReturnValue(Biome.Precipitation.NONE);
		}
	}

	/** What a flame lights (a campfire, candle or furnace) is set unlit in a vacuum, however it was lit (see {@link Flames}). */
	@ModifyVariable(method = "setBlock(Lnet/minecraft/core/BlockPos;Lnet/minecraft/world/level/block/state/BlockState;II)Z", at = @At("HEAD"), argsOnly = true)
	private BlockState outercraft$noFlameInAVacuum(BlockState state, @Local(argsOnly = true) BlockPos pos) {
		return Flames.asItCanBe((Level) (Object) this, pos, state);
	}

	/**
	 * A block set in a cell on a boundary is copied into the other faces' maps that keep it (see
	 * {@link dev.outercraft.universe.SharedCells}); it may close, change or break a sealed room (see
	 * {@link dev.outercraft.environment.SealedRooms}).
	 */
	@Inject(method = "setBlock(Lnet/minecraft/core/BlockPos;Lnet/minecraft/world/level/block/state/BlockState;II)Z", at = @At("RETURN"))
	private void outercraft$roomsChanged(BlockPos pos, BlockState state, int flags, int limit, CallbackInfoReturnable<Boolean> cir) {
		if (cir.getReturnValueZ()) {
			BlockColumns.changed((Level) (Object) this, pos, state);
			SharedCells.changed((Level) (Object) this, pos);
			SealedRooms.changed((Level) (Object) this, pos, state);
		}
	}

	/** A terraformed world's rain falls even where its ground's own climate has none. */
	@WrapOperation(method = "precipitationAt", at = @At(value = "INVOKE",
			target = "Lnet/minecraft/world/level/biome/Biome;getPrecipitationAt(Lnet/minecraft/core/BlockPos;I)Lnet/minecraft/world/level/biome/Biome$Precipitation;"))
	private Biome.Precipitation outercraft$terraformedRain(Biome biome, BlockPos pos, int seaLevel, Operation<Biome.Precipitation> original) {
		Biome.Precipitation own = original.call(biome, pos, seaLevel);
		return UniverseDimension.is((Level) (Object) this) ? LocalWeather.precipitation(biome, pos, seaLevel, own) : own;
	}

	/** On a client, no rain is seen or heard while the camera is on a moon or in space. */
	@Inject(method = "getRainLevel", at = @At("HEAD"), cancellable = true)
	private void outercraft$noRainAroundTheViewer(float partialTicks, CallbackInfoReturnable<Float> cir) {
		Level self = (Level) (Object) this;

		if (self.isClientSide() && UniverseDimension.is(self) && !LocalWeather.viewerHasWeather.getAsBoolean()) {
			cir.setReturnValue(0.0F);
		}
	}
}
