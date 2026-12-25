package dev.outercraft.client.sound;

import java.util.HashMap;
import java.util.Map;
import java.util.UUID;

import net.minecraft.client.Minecraft;
import net.minecraft.client.resources.sounds.AbstractTickableSoundInstance;
import net.minecraft.client.resources.sounds.SimpleSoundInstance;
import net.minecraft.client.resources.sounds.SoundInstance;
import net.minecraft.sounds.SoundEvent;
import net.minecraft.sounds.SoundSource;
import net.minecraft.util.Mth;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.phys.Vec3;

import dev.outercraft.OuterCraftSounds;
import dev.outercraft.client.ClientSeams;
import dev.outercraft.item.ReverseThrust;
import dev.outercraft.item.ThrusterItem;
import dev.outercraft.pack.Engines;
import dev.outercraft.universe.Seams;

/**
 * The noise of a player's engines for as long as they fire (see {@link Engines}): of a Thruster and of a Thruster Pack, a rush
 * of gas and a rumble under it. Each is a loop that goes with the player, swelling as the engine lights, with a thump, and
 * dying away as it stops. Everyone near hears it, over a cube's edge too; in a vacuum only whoever fires it does, low and
 * dull (see {@link VacuumSound}).
 *
 * <p>The loops are the game's own rush of air past an elytra and rumble inside a minecart, played lower
 * ({@code assets/outercraft/sounds.json}). They were picked by measuring, and set about as loud as gliding fast is. (The rush
 * and the thump some four halftones lower since 2026-12-25, as asked for.)
 */
public final class EngineSound extends AbstractTickableSoundInstance {
	/** How much of its loudness it gains a tick as the engine lights, and loses as it stops. */
	private static final float SWELL = 0.34F, DIE_AWAY = 0.2F;
	private static final int THRUSTER = Engines.THRUSTER | Engines.REVERSE, PACK = Engines.PACK | Engines.HOVER;

	/** One loop of an engine's noise: which engines it is of, and whether they light with it. */
	private enum Part {
		THRUSTER_RUSH(THRUSTER, OuterCraftSounds.THRUSTER_RUSH, true),
		THRUSTER_RUMBLE(THRUSTER, OuterCraftSounds.THRUSTER_RUMBLE, false),
		PACK_RUSH(PACK, OuterCraftSounds.THRUSTER_PACK_RUSH, true),
		PACK_RUMBLE(PACK, OuterCraftSounds.THRUSTER_PACK_RUMBLE, false);

		private static final Part[] ALL = values();

		private final int engines;
		private final SoundEvent sound;
		private final boolean lights;

		Part(int engines, SoundEvent sound, boolean lights) {
			this.engines = engines;
			this.sound = sound;
			this.lights = lights;
		}
	}

	private record Key(UUID player, Part part) {
	}

	private static final Map<Key, EngineSound> GOING = new HashMap<>();

	private final Player player;
	private final Part part;
	/** Whether it started in a vacuum: its high notes are cut, or not, only as it starts. */
	private final boolean muffled;
	private float strength;
	private int age;

	private EngineSound(Player player, Part part) {
		super(part.sound, SoundSource.PLAYERS, SoundInstance.createUnseededRandom());
		this.player = player;
		this.part = part;
		this.looping = true;
		this.delay = 0;
		this.volume = 0;
		follow();
		this.muffled = VacuumSound.applies(this);
	}

	/** Every client tick, once all that is fired has been: starts the noise of engines that have lit (each stops by itself). */
	public static void tick(Minecraft minecraft) {
		Engines.clientTick(minecraft.player);

		// (Once it has had time to start: stopped by the game, as on reloading its sounds, it is started again.)
		GOING.values().removeIf(sound -> sound.isStopped() || sound.age > 40 && !minecraft.getSoundManager().isActive(sound));

		if (minecraft.level == null) {
			GOING.clear();
			return;
		}

		for (Player player : minecraft.level.players()) {
			int firing = Engines.firing(player);

			if (firing == 0) {
				continue;
			}

			for (Part part : Part.ALL) {
				if ((firing & part.engines) == 0) {
					continue;
				}

				EngineSound going = GOING.get(new Key(player.getUUID(), part));

				// (Gone into a vacuum or come out of one, or come back into the world: anew.)
				if (going != null && going.player == player && going.muffled == VacuumSound.applies(going)) {
					continue;
				}

				EngineSound sound = new EngineSound(player, part);
				GOING.put(new Key(player.getUUID(), part), sound);
				minecraft.getSoundManager().play(sound);

				if (going != null) {
					going.stop();
				} else if (part.lights) {
					minecraft.getSoundManager().play(new SimpleSoundInstance(OuterCraftSounds.ENGINE_LIGHTS, SoundSource.PLAYERS, part.engines == PACK ? 0.25F : 0.2F,
							part.engines == PACK ? 0.75F : 1.05F, SoundInstance.createUnseededRandom(), sound.x, sound.y, sound.z));
				}
			}
		}
	}

	/** How many loops are going, for tests. */
	public static int going() {
		return GOING.size();
	}

	/** Whether these are the local player's own engines, heard all round them. */
	boolean isOwn() {
		return player.isLocalPlayer();
	}

	@Override
	public void tick() {
		age++;
		int firing = player.isRemoved() ? 0 : Engines.firing(player) & part.engines;
		strength = firing != 0 ? Math.min(1, strength + SWELL) : strength - DIE_AWAY;

		if (strength <= 0) {
			stop();
			return;
		}

		if (firing != 0) {
			// A stronger Thruster is louder and lower; a pack is loudest with its wearer sprinting, softest only lifting them.
			boolean boost = (Engines.firing(player) & Engines.BOOST) != 0;
			float push = part.engines == PACK ? firing == Engines.HOVER ? 0.7F : boost ? 1 : 0.8F : 0.55F + 0.15F * tier();
			volume = push;
			pitch = part.engines == PACK ? boost ? 1.12F : 1 : (1.3F - 0.1F * tier()) * (firing == Engines.REVERSE ? 0.9F : 1);
		}

		follow();
	}

	@Override
	public float getVolume() {
		return super.getVolume() * Mth.clamp(strength, 0, 1);
	}

	@Override
	public boolean canStartSilent() {
		return true;
	}

	/** The tier of the Thruster the player is firing. */
	private int tier() {
		InteractionHand hand = player.isUsingItem() ? player.getUsedItemHand() : ReverseThrust.hand(player);
		return hand == null ? 1 : ThrusterItem.tier(player.getItemInHand(hand));
	}

	/** Set where the player is, as heard from here: on a neighboring face of the cube, over the edge. */
	private void follow() {
		Vec3 at = player.getBoundingBox().getCenter();
		Seams.Pair pair = ClientSeams.toPlayer(at.x, at.z);
		at = pair == null ? at : pair.map(at);
		x = at.x;
		y = at.y;
		z = at.z;
	}
}
