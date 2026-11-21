package dev.outercraft.client.sound;

import com.mojang.logging.LogUtils;
import org.lwjgl.openal.AL;
import org.lwjgl.openal.AL10;
import org.lwjgl.openal.ALCapabilities;
import org.lwjgl.openal.EXTEfx;
import org.slf4j.Logger;

import net.minecraft.client.Minecraft;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.client.resources.sounds.SoundInstance;
import net.minecraft.sounds.SoundSource;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.phys.Vec3;

import dev.outercraft.OuterCraftSounds;
import dev.outercraft.client.ClientSeams;
import dev.outercraft.environment.LocalAir;
import dev.outercraft.environment.VacuumHearing;
import dev.outercraft.universe.Seams;

/**
 * How the local player hears a sound when there is no air around them ({@link VacuumHearing}): which
 * sounds reach them at all, and those lower, quieter and, where the sound device allows, with their
 * high notes cut. Music, the menus and the hiss inside your own suit are never changed.
 */
public final class VacuumSound {
	private static final Logger LOGGER = LogUtils.getLogger();

	/** What is left of a sound's high notes when heard through a suit and bones. */
	private static final float HIGH_NOTES = 0.12f;

	/** The sound device's low-pass filter: -1 not made yet, 0 when the device has none. Sound thread only. */
	private static int filter = -1;

	private VacuumSound() {
	}

	/** Whether this sound is heard the vacuum's way: the player is somewhere airless, and air would have carried it. */
	public static boolean applies(SoundInstance instance) {
		LocalPlayer player = Minecraft.getInstance().player;
		return player != null && !unchanged(instance) && LocalAir.isAirless(player);
	}

	/** Sounds a vacuum does not change: music, the menus and other sounds not placed in the world, and your own suit. */
	private static boolean unchanged(SoundInstance instance) {
		return instance.isRelative() || instance.getAttenuation() == SoundInstance.Attenuation.NONE
				|| instance.getIdentifier().equals(OuterCraftSounds.SUIT_LEAK.location());
	}

	/** How loud the sound is heard, as a share of its own loudness: 1 unless {@link #applies}. */
	public static float loudness(SoundInstance instance) {
		if (!applies(instance)) {
			return 1;
		}

		SoundSource source = instance.getSource();

		// Wind, rain and the moods of caves are all the air's.
		if (source == SoundSource.AMBIENT || source == SoundSource.WEATHER) {
			return 0;
		}

		Minecraft mc = Minecraft.getInstance();
		LocalPlayer player = mc.player;
		Vec3 at = new Vec3(instance.getX(), instance.getY(), instance.getZ());
		Seams.Pair pair = ClientSeams.toPlayer(at.x, at.z);
		at = pair == null ? at : pair.map(at);
		boolean inHand = source == SoundSource.BLOCKS && mc.hitResult instanceof BlockHitResult hit && hit.getType() == HitResult.Type.BLOCK
				&& Vec3.atCenterOf(hit.getBlockPos()).distanceTo(at) <= 1.5;
		String path = instance.getIdentifier().getPath();
		boolean blast = path.contains("explode") || path.contains("impact");
		return (float) VacuumHearing.loudness(at.distanceTo(player.getBoundingBox().getCenter()), inHand, player.onGround(), blast);
	}

	/**
	 * Sets an OpenAL source to play with its high notes cut, or not. Sources are reused, so this is
	 * called for every sound, either way. Sound thread only; does nothing if the device cannot filter.
	 */
	public static void filter(int source, boolean muffled) {
		if (filter == 0) {
			return;
		}

		try {
			if (filter < 0 || !EXTEfx.alIsFilter(filter)) {
				if (!muffled && filter < 0) {
					return;
				}

				filter = makeFilter();

				if (filter == 0) {
					return;
				}
			}

			AL10.alSourcei(source, EXTEfx.AL_DIRECT_FILTER, muffled ? filter : EXTEfx.AL_FILTER_NULL);
		} catch (RuntimeException | LinkageError e) {
			LOGGER.warn("The sound device cannot cut high notes, so sounds in a vacuum are only lower and quieter", e);
			filter = 0;
		}
	}

	private static int makeFilter() {
		ALCapabilities capabilities = AL.getCapabilities();

		if (!capabilities.ALC_EXT_EFX || capabilities.alGenFilters == 0L) {
			LOGGER.info("The sound device has no effects extension; sounds in a vacuum are only lower and quieter");
			return 0;
		}

		int made = EXTEfx.alGenFilters();
		EXTEfx.alFilteri(made, EXTEfx.AL_FILTER_TYPE, EXTEfx.AL_FILTER_LOWPASS);
		EXTEfx.alFilterf(made, EXTEfx.AL_LOWPASS_GAIN, 1.0f);
		EXTEfx.alFilterf(made, EXTEfx.AL_LOWPASS_GAINHF, HIGH_NOTES);
		return made;
	}
}
