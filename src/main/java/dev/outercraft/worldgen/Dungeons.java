package dev.outercraft.worldgen;

import net.minecraft.core.registries.Registries;
import net.minecraft.resources.Identifier;
import net.minecraft.resources.ResourceKey;
import net.minecraft.world.level.storage.loot.LootTable;

import dev.outercraft.universe.BodySpec;
import dev.outercraft.universe.Universe;

/**
 * The game's dungeons on planets, made a steady source of gunpowder (leaving Cradle takes it): there
 * are {@link #TIMES} as many as the game makes, and about a third ({@link #CREEPER_SHARE}) have a creeper
 * spawner in place of a skeleton's, zombie's or spider's, two thirds on the home planet
 * ({@link #HOME_CREEPER_SHARE}), their chests holding extra gunpowder ({@link #CREEPER_CHEST}: the
 * game's dungeon loot and 4 to 12 gunpowder). Creeper spawners in the universe spawn
 * {@link #CREEPER_SPAWN_SPEEDUP} times as often as the game's spawners do.
 */
public final class Dungeons {
	/** Dungeons are tried this many times as often as the game tries them. */
	public static final int TIMES = 2;
	public static final double CREEPER_SHARE = 1 / 3.0, HOME_CREEPER_SHARE = 2 / 3.0;
	/** A creeper spawner's wait between spawns is the game's divided by this. */
	public static final int CREEPER_SPAWN_SPEEDUP = 2;
	public static final ResourceKey<LootTable> CREEPER_CHEST = ResourceKey.create(Registries.LOOT_TABLE, Identifier.fromNamespaceAndPath("outercraft", "chests/creeper_dungeon"));

	private Dungeons() {
	}

	/**
	 * Whether the dungeon made at this spot has a creeper spawner: decided by the spot and the world's
	 * seed alone, so its chests (filled before its spawner is set) and its spawner agree.
	 */
	public static boolean creeper(long seed, int x, int y, int z) {
		return PlanetUnderground.unit(PlanetUnderground.hash(seed ^ 0x6372656570657273L, x, y, z)) < creeperShare(x, z);
	}

	/** The share of dungeons with a creeper spawner on the body at a block (by its plot): more on the home planet. */
	static double creeperShare(int x, int z) {
		Universe universe = Universe.layout();
		BodySpec body = universe == null ? null : universe.bodyAt(x, z);
		return body != null && body == universe.home() ? HOME_CREEPER_SHARE : CREEPER_SHARE;
	}
}
