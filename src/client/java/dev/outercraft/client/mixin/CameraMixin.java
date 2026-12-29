package dev.outercraft.client.mixin;

import org.joml.Quaternionf;
import org.joml.Vector3f;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import com.llamalad7.mixinextras.sugar.Local;

import net.minecraft.client.Camera;
import net.minecraft.client.DeltaTracker;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.renderer.culling.Frustum;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.util.Mth;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.level.BlockGetter;
import net.minecraft.world.level.ClipContext;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.material.FluidState;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.Vec3;

import dev.outercraft.client.render.FarGroundRenderer;
import dev.outercraft.client.round.RoundView;
import dev.outercraft.client.round.RoundWalk;
import dev.outercraft.client.round.SeesRound;
import dev.outercraft.client.view.CameraRoll;
import dev.outercraft.client.view.PlayerOrientation;
import dev.outercraft.physics.ForeignCells;

/**
 * Applies the player's tilt ({@link PlayerOrientation}) and the edge-crossing {@link CameraRoll} on
 * top of the camera's normal yaw/pitch orientation, and puts the eyes above the feet along the
 * player's own "up" rather than the map's.
 */
@Mixin(Camera.class)
abstract class CameraMixin {
	@Shadow
	@Final
	private Quaternionf rotation;

	@Shadow
	@Final
	private Vector3f forwards;

	@Shadow
	@Final
	private Vector3f up;

	@Shadow
	@Final
	private Vector3f left;

	@Shadow
	private Entity entity;

	@Shadow
	private float eyeHeight;

	@Shadow
	private float eyeHeightOld;

	/** Under water, or in lava, of the next face's past the boundary underground (see {@link ForeignCells}). On a ball the camera is past no boundary by the map it is in. */
	@WrapOperation(method = "getFluidInCamera", at = @At(value = "INVOKE", target = "Lnet/minecraft/world/level/Level;getFluidState(Lnet/minecraft/core/BlockPos;)Lnet/minecraft/world/level/material/FluidState;"))
	private FluidState outercraft$theNextFacesFluid(Level level, BlockPos pos, Operation<FluidState> original) {
		FluidState own = original.call(level, pos);
		return own.isEmpty() && RoundView.now() == null ? ForeignCells.fluid(level, pos) : own;
	}

	@WrapOperation(method = "getFluidInCamera", at = @At(value = "INVOKE", target = "Lnet/minecraft/world/level/material/FluidState;getHeightForCamera(Lnet/minecraft/world/level/BlockGetter;Lnet/minecraft/core/BlockPos;)F"))
	private float outercraft$fromItsSide(FluidState fluid, BlockGetter level, BlockPos pos, Operation<Float> original) {
		return !fluid.isEmpty() && level.getFluidState(pos).isEmpty() ? 1 : original.call(fluid, level, pos);
	}

	@Shadow
	private float depthFar;

	@Shadow
	private Level level;

	@Shadow
	private Vec3 position;

	@Shadow
	private Frustum cullFrustum;

	@Shadow
	public abstract float getCameraEntityPartialTicks(DeltaTracker deltaTracker);

	/**
	 * Standing on a planet, the ground past the loaded chunks is drawn at its true distances, with
	 * their depths, so that clouds and everything else are hidden behind it where they should be: the
	 * far plane is moved out to take it in (the depth buffer is a float one, and runs backwards, so this
	 * costs nothing in how finely near things' depths are told apart).
	 */
	@Inject(method = "update", at = @At(value = "FIELD", target = "Lnet/minecraft/client/Camera;depthFar:F", opcode = org.objectweb.asm.Opcodes.PUTFIELD, shift = At.Shift.AFTER))
	private void outercraft$takeInTheFarGround(CallbackInfo ci) {
		depthFar = Math.max(depthFar, FarGroundRenderer.groundFar());
	}

	/** Where the frame is seen from is known now: how a planet drawn as a ball lies there. */
	@Inject(method = "update", at = @At("TAIL"))
	private void outercraft$roundWorlds(DeltaTracker deltaTracker, CallbackInfo ci) {
		if (level instanceof ClientLevel client && entity != null) {
			float partialTicks = getCameraEntityPartialTicks(deltaTracker);
			RoundView.update(client, position, entity, partialTicks, Mth.lerp(partialTicks, eyeHeightOld, eyeHeight));
			((SeesRound) cullFrustum).outercraft$drawnBy(RoundView.now());
		}
	}

	@Unique
	private final Quaternionf outercraft$extra = new Quaternionf();

	@Unique
	private final Quaternionf outercraft$roll = new Quaternionf();

	@Unique
	private final Vector3f outercraft$eyes = new Vector3f();

	@Inject(method = "setRotation", at = @At("TAIL"))
	private void outercraft$tiltAndRoll(float yRot, float xRot, CallbackInfo ci) {
		boolean changed = PlayerOrientation.view(outercraft$extra);

		if (CameraRoll.current(outercraft$roll)) {
			outercraft$extra.premul(outercraft$roll);
			changed = true;
		}

		if (changed) {
			rotation.premul(outercraft$extra);
			// Same base directions vanilla uses, re-derived from the adjusted rotation.
			forwards.set(0, 0, -1).rotate(rotation);
			up.set(0, 1, 0).rotate(rotation);
			left.set(-1, 0, 0).rotate(rotation);
		}
	}

	/** Behind a player by an edge of a planet drawn as a ball, the camera keeps out of what is seen there. */
	@WrapOperation(method = "getMaxZoom", at = @At(value = "INVOKE", target = "Lnet/minecraft/world/level/Level;clip(Lnet/minecraft/world/level/ClipContext;)Lnet/minecraft/world/phys/BlockHitResult;"))
	private BlockHitResult outercraft$outOfWhatIsSeen(Level level, ClipContext line, Operation<BlockHitResult> original) {
		double far = RoundWalk.hangs(entity, line.getFrom(), line.getTo(), getCameraEntityPartialTicks(Minecraft.getInstance().getDeltaTracker()));

		if (far < 0) {
			return original.call(level, line);
		}

		Vec3 at = line.getFrom().lerp(line.getTo(), far);
		return far < 1 ? new BlockHitResult(at, Direction.UP, BlockPos.containing(at), false) : BlockHitResult.miss(at, Direction.UP, BlockPos.containing(at));
	}

	@WrapOperation(method = "alignWithEntity", at = @At(value = "INVOKE", target = "Lnet/minecraft/client/Camera;setPosition(DDD)V"))
	private void outercraft$eyesAlongOwnUp(Camera self, double x, double y, double z, Operation<Void> original, @Local(argsOnly = true) float partialTicks) {
		// (Going over an edge of a planet drawn as a ball, one is not where the map has it halfway.)
		Vec3 between = RoundWalk.between(entity, partialTicks).subtract(entity.getPosition(partialTicks));
		x += between.x;
		y += between.y;
		z += between.z;

		if (PlayerOrientation.pivotsAtMiddle() && entity == Minecraft.getInstance().player) {
			// Turning freely, the eyes turn with the view about the middle of the body (see PlayerOrientation.eyePosition).
			float eye = Mth.lerp(partialTicks, eyeHeightOld, eyeHeight);
			double half = entity.getBbHeight() / 2, out = eye - half;
			original.call(self, x + up.x * out, y - eye + half + up.y * out, z + up.z * out);
		} else if (PlayerOrientation.eyeDirection(outercraft$eyes, partialTicks)) {
			// Vanilla has already added the eye height straight up the map; move it to where the eyes really are.
			float eye = Mth.lerp(partialTicks, eyeHeightOld, eyeHeight);
			original.call(self, x + outercraft$eyes.x * eye, y - eye + outercraft$eyes.y * eye, z + outercraft$eyes.z * eye);
		} else {
			original.call(self, x, y, z);
		}
	}
}
