package dev.outercraft.client.nether;

import net.minecraft.client.Minecraft;
import net.minecraft.client.resources.sounds.AbstractTickableSoundInstance;
import net.minecraft.client.resources.sounds.SoundInstance;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.sounds.SoundSource;
import net.minecraft.util.RandomSource;

import dev.outercraft.nether.NetherLayers;

/**
 * The Nether's rumble (Phase 7d): a deep, low grinding heard everywhere in it, as of its floor and roof
 * sliding past each other. Loudest near either of them and quietest out in the middle of the band, it
 * swells and fades slowly. It is the basalt deltas' sound, played far below its own pitch with its high
 * notes cut (see {@code SoundEngineMixin}).
 */
public final class NetherRumble extends AbstractTickableSoundInstance {
	/** How far below the lowest pitch the game plays at it is played (the game's lowest being half). */
	public static final float PITCH = 0.55f;
	/** How loud it is in the middle of the band, and at the floor or the roof. */
	private static final float QUIETEST = 0.45f, LOUDEST = 1.0f;

	private static NetherRumble playing;

	private int age;

	private NetherRumble() {
		super(SoundEvents.AMBIENT_BASALT_DELTAS_LOOP.value(), SoundSource.AMBIENT, RandomSource.create());
		this.looping = true;
		this.delay = 0;
		this.relative = true;
		this.attenuation = SoundInstance.Attenuation.NONE;
		this.pitch = 0.5f;
		this.volume = 0.01f;
	}

	/** Every client tick: starts it on coming into the Nether (it stops itself on leaving). */
	public static void tick(Minecraft minecraft) {
		if (minecraft.player == null || !NetherLayers.is(minecraft.level)) {
			return;
		}

		// (Once it has had time to start: stopped by the game, as on reloading its sounds, it is started again.)
		if (playing == null || playing.isStopped() || playing.age > 40 && !minecraft.getSoundManager().isActive(playing)) {
			playing = new NetherRumble();
			minecraft.getSoundManager().play(playing);
		}
	}

	@Override
	public void tick() {
		Minecraft minecraft = Minecraft.getInstance();

		if (minecraft.player == null || !NetherLayers.is(minecraft.level)) {
			stop();
			return;
		}

		age++;
		// How near the sliding layers the player is: 1 at the floor's or the roof's ground, 0 in the middle of the band.
		double y = minecraft.player.getY();
		double near = switch (NetherLayers.layerAt(minecraft.player.getZ())) {
			case FLOOR, ROOF -> 1;
			case BAND -> {
				double half = (NetherLayers.ROOF_BOTTOM - NetherLayers.FLOOR_TOP) / 2.0;
				yield Math.abs(y - (NetherLayers.FLOOR_TOP + half)) / half;
			}
		};
		// Swelling and fading, slowly and unevenly.
		double swell = 0.8 + 0.12 * Math.sin(age / 97.0) + 0.08 * Math.sin(age / 41.0 + 1.3);
		// Coming in, it fades up over a few seconds.
		double fadeIn = Math.min(1, age / 60.0);
		this.volume = (float) (fadeIn * swell * (QUIETEST + (LOUDEST - QUIETEST) * near * near));
	}
}
