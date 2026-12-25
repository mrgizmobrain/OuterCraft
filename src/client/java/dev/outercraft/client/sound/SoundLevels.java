package dev.outercraft.client.sound;

import net.minecraft.client.resources.sounds.SoundInstance;
import net.minecraft.resources.Identifier;

import dev.outercraft.OuterCraft;
import dev.outercraft.OuterCraftSounds;
import dev.outercraft.client.settings.ClientSettings;

/** How loud the player has set some of OuterCraft's own sounds ({@link ClientSettings}), besides the game's sliders for whole kinds of sound. */
public final class SoundLevels {
	/** As good as nothing: a loop that starts at nothing at all is never started, and could then not be turned up again. */
	private static final float SILENT = 1e-4F;

	private SoundLevels() {
	}

	/** How much of its own loudness a sound is to have. */
	public static float of(SoundInstance instance) {
		Identifier sound = instance.getIdentifier();

		if (!sound.getNamespace().equals(OuterCraft.MOD_ID)) {
			return 1;
		}

		if (instance instanceof EngineSound || sound.equals(OuterCraftSounds.ENGINE_LIGHTS.location())) {
			return ClientSettings.ENGINES.get().floatValue();
		}

		return sound.equals(OuterCraftSounds.SPACE.location()) ? Math.max(SILENT, ClientSettings.SPACE_HUM.get().floatValue()) : 1;
	}
}
