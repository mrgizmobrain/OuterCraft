package dev.outercraft.worldgen.alien;

import java.util.Map;

import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.resources.ResourceKey;
import net.minecraft.util.RandomSource;
import net.minecraft.world.RandomizableContainer;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.StructureManager;
import net.minecraft.world.level.WorldGenLevel;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Rotation;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.chunk.ChunkGenerator;
import net.minecraft.world.level.levelgen.structure.BoundingBox;
import net.minecraft.world.level.levelgen.structure.StructurePiece;
import net.minecraft.world.level.levelgen.structure.pieces.StructurePieceSerializationContext;
import net.minecraft.world.level.storage.loot.LootTable;

/**
 * An alien structure, whole, as one piece: its kind, where its own frame's origin is (on the ground), the
 * way it faces and its seed, from which its blocks are worked out again ({@link AlienBlueprints}) each
 * time a chunk it reaches is built, and the part in that chunk put in place.
 */
public class AlienPiece extends StructurePiece {
	private final AlienKind kind;
	private final int x, y, z;
	private final Direction facing;
	private final long seed;

	public AlienPiece(AlienKind kind, int x, int y, int z, Direction facing, long seed) {
		super(AlienStructures.PIECE, 0, box(kind, x, y, z, facing));
		this.kind = kind;
		this.x = x;
		this.y = y;
		this.z = z;
		this.facing = facing;
		this.seed = seed;
	}

	public AlienPiece(CompoundTag tag) {
		super(AlienStructures.PIECE, tag);
		this.kind = AlienKind.valueOf(tag.getStringOr("Kind", AlienKind.MONOLITH.name()));
		this.x = tag.getIntOr("OX", 0);
		this.y = tag.getIntOr("OY", 0);
		this.z = tag.getIntOr("OZ", 0);
		this.facing = Direction.from2DDataValue(tag.getIntOr("Facing", 0));
		this.seed = tag.getLongOr("Seed", 0L);
	}

	@Override
	protected void addAdditionalSaveData(StructurePieceSerializationContext context, CompoundTag tag) {
		tag.putString("Kind", kind.name());
		tag.putInt("OX", x);
		tag.putInt("OY", y);
		tag.putInt("OZ", z);
		tag.putInt("Facing", facing.get2DDataValue());
		tag.putLong("Seed", seed);
	}

	public AlienKind kind() {
		return kind;
	}

	/** Where its own frame's origin is: the ground at its middle. */
	public BlockPos origin() {
		return new BlockPos(x, y, z);
	}

	/** The turn from the blueprint's frame (facing south, +z) to this piece's. */
	static Rotation rotation(Direction facing) {
		return switch (facing) {
			case WEST -> Rotation.CLOCKWISE_90;
			case NORTH -> Rotation.CLOCKWISE_180;
			case EAST -> Rotation.COUNTERCLOCKWISE_90;
			default -> Rotation.NONE;
		};
	}

	static BoundingBox box(AlienKind kind, int x, int y, int z, Direction facing) {
		int[] b = AlienBlueprints.bounds(kind);
		Rotation rotation = rotation(facing);
		BlockPos one = new BlockPos(b[0], b[1], b[2]).rotate(rotation), two = new BlockPos(b[3], b[4], b[5]).rotate(rotation);
		return BoundingBox.fromCorners(one.offset(x, y, z), two.offset(x, y, z));
	}

	/** Where a cell of the blueprint is in the world. */
	public BlockPos place(BlockPos local) {
		return local.rotate(rotation(facing)).offset(x, y, z);
	}

	@Override
	public void postProcess(WorldGenLevel level, StructureManager structureManager, ChunkGenerator generator, RandomSource random, BoundingBox chunkBox,
			ChunkPos chunkPos, BlockPos referencePos) {
		AlienBlueprints.Blueprint blueprint = dev.outercraft.worldgen.EditableStructures.blueprint(dev.outercraft.worldgen.EditableStructures.Kind.of(kind), seed);
		Rotation rotation = rotation(facing);

		for (Map.Entry<BlockPos, BlockState> entry : blueprint.blocks.entrySet()) {
			BlockPos at = place(entry.getKey());

			if (chunkBox.isInside(at)) {
				level.setBlock(at, entry.getValue().rotate(rotation), Block.UPDATE_CLIENTS);
			}
		}

		for (Map.Entry<BlockPos, ResourceKey<LootTable>> chest : blueprint.chests) {
			BlockPos at = place(chest.getKey());

			if (chunkBox.isInside(at)) {
				RandomizableContainer.setBlockEntityLootTable(level, random, at, chest.getValue());
			}
		}
	}
}
