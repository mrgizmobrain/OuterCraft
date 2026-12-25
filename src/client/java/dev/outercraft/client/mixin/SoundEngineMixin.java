package dev.outercraft.client.mixin;

import java.util.function.Consumer;

import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;

import com.llamalad7.mixinextras.injector.ModifyExpressionValue;
import com.llamalad7.mixinextras.injector.ModifyReturnValue;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import com.mojang.blaze3d.audio.Channel;

import net.minecraft.client.resources.sounds.SoundInstance;
import net.minecraft.client.sounds.ChannelAccess;
import net.minecraft.client.sounds.SoundEngine;
import net.minecraft.world.phys.Vec3;

import dev.outercraft.client.ClientSeams;
import dev.outercraft.client.nether.NetherRumble;
import dev.outercraft.client.sound.SoundLevels;
import dev.outercraft.client.sound.StereoInPlace;
import dev.outercraft.client.sound.VacuumSound;
import dev.outercraft.environment.VacuumHearing;
import dev.outercraft.universe.Seams;

/**
 * <ul>
 *   <li>A sound made on a neighboring planet face is heard from where that spot physically is.</li>
 *   <li>Where there is no air, only what shakes your body is heard, lower, quieter and duller
 *       ({@link VacuumSound}); the rest is not played at all.</li>
 *   <li>OuterCraft's own sounds are heard from where they are made even if their file is stereo ({@link StereoInPlace}),
 *       and as loud as the player has set them ({@link SoundLevels}).</li>
 * </ul>
 */
@Mixin(SoundEngine.class)
abstract class SoundEngineMixin {
	@Unique
	private static final String PLAY = "play(Lnet/minecraft/client/resources/sounds/SoundInstance;)Lnet/minecraft/client/sounds/SoundEngine$PlayResult;";

	@ModifyExpressionValue(method = PLAY, at = @At(value = "NEW", target = "(DDD)Lnet/minecraft/world/phys/Vec3;"))
	private Vec3 outercraft$hearAcrossFaces(Vec3 position, SoundInstance instance) {
		if (instance.isRelative()) {
			return position;
		}

		Seams.Pair pair = ClientSeams.toPlayer(position.x, position.z);
		return pair == null ? position : pair.map(position);
	}

	/** A sound starting: as loud as a vacuum lets it be, and the player (not started at all if silent, unless it may start silently). */
	@ModifyExpressionValue(method = PLAY, at = @At(value = "INVOKE", target = "Lnet/minecraft/client/sounds/SoundEngine;calculateVolume(FLnet/minecraft/sounds/SoundSource;)F"))
	private float outercraft$startQuieterInAVacuum(float volume, SoundInstance instance) {
		return volume * VacuumSound.loudness(instance) * SoundLevels.of(instance);
	}

	/** A sound that keeps playing (a minecart, a beacon): the same, every tick. */
	@ModifyReturnValue(method = "calculateVolume(Lnet/minecraft/client/resources/sounds/SoundInstance;)F", at = @At("RETURN"))
	private float outercraft$quieterInAVacuum(float volume, SoundInstance instance) {
		return volume * VacuumSound.loudness(instance) * SoundLevels.of(instance);
	}

	/** Lower in a vacuum; after the game's own limits, which would not let it go this low. */
	@ModifyReturnValue(method = "calculatePitch", at = @At("RETURN"))
	private float outercraft$lowerInAVacuum(float pitch, SoundInstance instance) {
		// (The Nether's rumble too, far below where the game lets anything go.)
		return instance instanceof NetherRumble ? pitch * NetherRumble.PITCH
				: VacuumSound.applies(instance) ? pitch * VacuumHearing.PITCH : pitch;
	}

	/** While the new sound's source is set up, its high notes are cut in a vacuum, and left alone otherwise (sources are reused); and OuterCraft's own are placed. */
	@WrapOperation(method = PLAY, at = @At(value = "INVOKE", target = "Lnet/minecraft/client/sounds/ChannelAccess$ChannelHandle;execute(Ljava/util/function/Consumer;)V"))
	private void outercraft$setUpSource(ChannelAccess.ChannelHandle handle, Consumer<Channel> action, Operation<Void> original, SoundInstance instance) {
		boolean muffled = VacuumSound.applies(instance) || instance instanceof NetherRumble;
		boolean placed = StereoInPlace.applies(instance);
		original.call(handle, action.andThen(channel -> {
			int source = ((ChannelAccessor) channel).outercraft$source();
			VacuumSound.filter(source, muffled);

			if (placed) {
				StereoInPlace.place(source);
			}
		}));
	}
}
