package dev.outercraft.mixin;

import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

import net.minecraft.util.Mth;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.projectile.Projectile;
import net.minecraft.world.phys.Vec3;

import dev.outercraft.players.Tilts;

/**
 * A tilted player's arrows, snowballs, eggs, pearls, potions and tridents fly where they look (reported on 2026-12-21:
 * thrown things did not always go the way they looked in space): the game aims them by the player's yaw and pitch
 * alone, which are measured inside their tilt, so the aim is turned by it.
 */
@Mixin(Projectile.class)
abstract class ProjectileMixin {
	@Inject(method = "shootFromRotation", at = @At("HEAD"), cancellable = true)
	private void outercraft$aimTilted(Entity source, float xRot, float yRot, float yOffset, float pow, float uncertainty, CallbackInfo ci) {
		if (!Tilts.tilted(source)) {
			return;
		}

		// As the game aims, then turned.
		float rad = (float) (Math.PI / 180.0);
		Vec3 aim = Tilts.turn(source, new Vec3(-Mth.sin(yRot * rad) * Mth.cos(xRot * rad), -Mth.sin((xRot + yOffset) * rad), Mth.cos(yRot * rad) * Mth.cos(xRot * rad)));
		Projectile self = (Projectile) (Object) this;
		self.shoot(aim.x, aim.y, aim.z, pow, uncertainty);
		Vec3 moving = source.getKnownMovement();
		self.setDeltaMovement(self.getDeltaMovement().add(moving.x, source.onGround() ? 0 : moving.y, moving.z));
		ci.cancel();
	}
}
