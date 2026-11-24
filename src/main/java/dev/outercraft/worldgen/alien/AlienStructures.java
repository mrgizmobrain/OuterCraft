package dev.outercraft.worldgen.alien;

import net.minecraft.core.Registry;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.world.level.levelgen.structure.StructureType;
import net.minecraft.world.level.levelgen.structure.pieces.StructurePieceType;

import dev.outercraft.OuterCraft;

/**
 * Alien structures (6e): crashed ships, monoliths and abandoned outposts ({@link AlienKind}). One
 * structure type and one piece type; the structures themselves, their sets and the biomes they may
 * stand in are data ({@code data/outercraft/worldgen/structure}, {@code structure_set}, and the biome
 * tag {@code has_structure/alien}), so the game places them, {@code /locate} finds them, and it knows
 * when someone is in one.
 */
public final class AlienStructures {
	public static final StructureType<AlienStructure> TYPE = Registry.register(BuiltInRegistries.STRUCTURE_TYPE, OuterCraft.id("alien"), () -> AlienStructure.CODEC);
	public static final StructurePieceType PIECE = Registry.register(BuiltInRegistries.STRUCTURE_PIECE, OuterCraft.id("alien"),
			(StructurePieceType.ContextlessType) AlienPiece::new);

	private AlienStructures() {
	}

	/** Loads the class, registering the types. */
	public static void init() {
	}
}
