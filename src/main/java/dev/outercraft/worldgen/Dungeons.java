package dev.outercraft.worldgen;

import net.minecraft.core.registries.Registries;
import net.minecraft.resources.ResourceKey;
import net.minecraft.world.level.storage.loot.LootTable;

import dev.outercraft.OuterCraft;

/**
 * The game's dungeons on planets, made a steady source of gunpowder (leaving Cradle takes it): there
 * are {@link #TIMES} as many as the game makes, and about a third ({@link #CREEPER_SHARE}) have a creeper
 * spawner in place of a skeleton's, zombie's or spider's, their chests holding extra gunpowder
 * ({@link #CREEPER_CHEST}: the game's dungeon loot and 4 to 12 gunpowder).
 */
public final class Dungeons {
	/** Dungeons are tried this many times as often as the game tries them. */
	public static final int TIMES = 2;
	public static final double CREEPER_SHARE = 1 / 3.0;
	public static final ResourceKey<LootTable> CREEPER_CHEST = ResourceKey.create(Registries.LOOT_TABLE, OuterCraft.id("chests/creeper_dungeon"));

	private Dungeons() {
	}

	/**
	 * Whether the dungeon made at this spot has a creeper spawner: decided by the spot and the world's
	 * seed alone, so its chests (filled before its spawner is set) and its spawner agree.
	 */
	public static boolean creeper(long seed, int x, int y, int z) {
		return PlanetUnderground.unit(PlanetUnderground.hash(seed ^ 0x6372656570657273L, x, y, z)) < CREEPER_SHARE;
	}
}
