package dev.outercraft.client.sound;

import org.lwjgl.openal.AL;
import org.lwjgl.openal.AL10;
import org.lwjgl.openal.SOFTSourceSpatialize;

import net.minecraft.client.resources.sounds.SoundInstance;

import dev.outercraft.OuterCraft;

/**
 * The game places only its mono sounds in the world. A stereo file is played by the sound device as it is, as loud from
 * a hundred blocks off as from right here. Some of OuterCraft's sounds are made of such files (a meteor's roar, an
 * engine's rush): the device is asked to place those too. The local player's own engines stay as they are, all round them.
 */
public final class StereoInPlace {
	private StereoInPlace() {
	}

	/** Whether this sound has to be placed whatever its file is like. */
	public static boolean applies(SoundInstance instance) {
		return instance.getIdentifier().getNamespace().equals(OuterCraft.MOD_ID) && !instance.isRelative() && instance.getAttenuation() != SoundInstance.Attenuation.NONE
				&& !(instance instanceof EngineSound engine && engine.isOwn());
	}

	/** Has an OpenAL source placed, stereo or not. Sound thread only; does nothing if the device cannot. */
	public static void place(int source) {
		if (AL.getCapabilities().AL_SOFT_source_spatialize) {
			AL10.alSourcei(source, SOFTSourceSpatialize.AL_SOURCE_SPATIALIZE_SOFT, AL10.AL_TRUE);
		}
	}
}
