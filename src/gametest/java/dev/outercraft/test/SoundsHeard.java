package dev.outercraft.test;

import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

import net.fabricmc.fabric.api.client.gametest.v1.context.ClientGameTestContext;
import net.minecraft.client.resources.sounds.SoundInstance;
import net.minecraft.client.sounds.SoundEventListener;
import net.minecraft.client.sounds.WeighedSoundEvents;

/** Which sounds the game has started since this began to listen, by the names of their events: what a check cannot hear, it can at least ask for. */
final class SoundsHeard implements SoundEventListener, AutoCloseable {
	private final Map<String, SoundInstance> started = new ConcurrentHashMap<>();
	private final ClientGameTestContext context;

	SoundsHeard(ClientGameTestContext context) {
		this.context = context;
		context.runOnClient(mc -> mc.getSoundManager().addListener(this));
	}

	@Override
	public void onPlaySound(SoundInstance sound, WeighedSoundEvents events, float range) {
		started.put(sound.getIdentifier().toString(), sound);
	}

	/** Whether a sound has been started. */
	boolean heard(String event) {
		return started.containsKey(event);
	}

	/** How loud a sound started since is right now, before distance: 0 if it has not been, or is over. */
	float loudness(String event) {
		return context.computeOnClient(mc -> {
			SoundInstance sound = started.get(event);
			return sound == null || !mc.getSoundManager().isActive(sound) ? 0 : sound.getVolume();
		});
	}

	@Override
	public void close() {
		context.runOnClient(mc -> mc.getSoundManager().removeListener(this));
	}

	@Override
	public String toString() {
		return started.keySet().toString();
	}
}
