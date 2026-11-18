package dev.outercraft.client.mixin;

import com.llamalad7.mixinextras.injector.ModifyExpressionValue;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;

import net.minecraft.client.resources.sounds.SoundInstance;
import net.minecraft.client.sounds.SoundEngine;
import net.minecraft.world.phys.Vec3;

import dev.outercraft.client.ClientSeams;
import dev.outercraft.universe.Seams;

/** A sound made on a neighbouring planet face is heard from where that spot physically is. */
@Mixin(SoundEngine.class)
abstract class SoundEngineMixin {
	@ModifyExpressionValue(
			method = "play(Lnet/minecraft/client/resources/sounds/SoundInstance;)Lnet/minecraft/client/sounds/SoundEngine$PlayResult;",
			at = @At(value = "NEW", target = "(DDD)Lnet/minecraft/world/phys/Vec3;"))
	private Vec3 outercraft$hearAcrossFaces(Vec3 position, SoundInstance instance) {
		if (instance.isRelative()) {
			return position;
		}

		Seams.Pair pair = ClientSeams.toPlayer(position.x, position.z);
		return pair == null ? position : pair.map(position);
	}
}
