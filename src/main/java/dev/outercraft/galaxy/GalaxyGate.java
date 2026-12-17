package dev.outercraft.galaxy;

import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.dimension.end.EnderDragonFight;

/**
 * Whether the ways into other galaxies are open (Phase 7f, chosen on 2026-12-16: one kill opens them for everyone):
 * from the time home's End's dragon is first killed. Each galaxy's End has its own dragon, which keeps that galaxy's
 * exit portal (the way on into the galaxy itself) shut until it is killed, as the game's own does.
 */
public final class GalaxyGate {
	private GalaxyGate() {
	}

	/** Whether the glows in the End lead into other galaxies yet. */
	public static boolean open(MinecraftServer server) {
		ServerLevel end = server.getLevel(Level.END);
		EnderDragonFight fight = end == null ? null : end.getDragonFight();
		return fight != null && fight.hasPreviouslyKilledDragon() || GalaxyWorlds.opened(server);
	}

	/** Opens them whatever home's dragon is doing (a command, for testing). */
	public static void forceOpen(MinecraftServer server) {
		GalaxyWorlds.open(server);
	}
}
