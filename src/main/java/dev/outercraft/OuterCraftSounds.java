package dev.outercraft;

import net.minecraft.core.Registry;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.Identifier;
import net.minecraft.sounds.SoundEvent;

/**
 * The mod's own sounds. Their files are the game's own, picked and pitched in
 * {@code assets/outercraft/sounds.json}.
 */
public final class OuterCraftSounds {
	/** A space suit losing air: what you hear, inside it, when you are out of air where there is none. */
	public static final SoundEvent SUIT_LEAK = register("entity.player.suit_leak");
	/** A meteor tearing down through the air. */
	public static final SoundEvent METEOR_ROAR = register("event.meteor.roar");
	/** A meteor striking the ground: a deep boom and rumble (heard through the ground where there is no air). */
	public static final SoundEvent METEOR_IMPACT = register("event.meteor.impact");

	/** A Thruster firing: the rush of its gas, and a rumble under it; both are loops (see {@code EngineSound}). */
	public static final SoundEvent THRUSTER_RUSH = register("item.thruster.rush"), THRUSTER_RUMBLE = register("item.thruster.rumble");
	/** A Thruster Pack firing, the same way. */
	public static final SoundEvent THRUSTER_PACK_RUSH = register("item.thruster_pack.rush"), THRUSTER_PACK_RUMBLE = register("item.thruster_pack.rumble");
	/** The thump of either lighting. */
	public static final SoundEvent ENGINE_LIGHTS = register("item.engine.lights");
	/** Out in space, where nothing else is heard: a faint, low hum. */
	public static final SoundEvent SPACE = register("ambient.space.loop");

	private OuterCraftSounds() {
	}

	private static SoundEvent register(String name) {
		Identifier id = OuterCraft.id(name);
		return Registry.register(BuiltInRegistries.SOUND_EVENT, id, SoundEvent.createVariableRangeEvent(id));
	}

	/** Loads the class, which registers the sounds. */
	public static void init() {
	}
}
