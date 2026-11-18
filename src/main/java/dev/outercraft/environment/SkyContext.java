package dev.outercraft.environment;

import org.jspecify.annotations.Nullable;

import net.minecraft.world.level.Level;
import net.minecraft.world.phys.Vec3;

/**
 * Added to every level: the place the game is currently dealing with (the entity being ticked, the
 * bed being slept in, ...), so that "is it bright outside?" can be answered for that place.
 */
public interface SkyContext {
	void outercraft$setSkyContext(@Nullable Vec3 pos);

	static void set(Level level, @Nullable Vec3 pos) {
		((SkyContext) level).outercraft$setSkyContext(pos);
	}
}
