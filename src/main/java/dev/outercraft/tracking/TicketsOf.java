package dev.outercraft.tracking;

import org.jspecify.annotations.Nullable;

import net.minecraft.server.level.ServerLevel;

/** The game's keeper of tickets on chunks, which does not itself know which level's it is. */
public interface TicketsOf {
	void outercraft$setLevel(ServerLevel level);

	@Nullable ServerLevel outercraft$level();
}
