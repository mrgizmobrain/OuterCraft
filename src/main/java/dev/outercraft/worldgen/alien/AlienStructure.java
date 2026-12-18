package dev.outercraft.worldgen.alien;

import java.util.Optional;

import com.mojang.serialization.MapCodec;
import com.mojang.serialization.codecs.RecordCodecBuilder;

import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.levelgen.Heightmap;
import net.minecraft.world.level.levelgen.structure.Structure;
import net.minecraft.world.level.levelgen.structure.StructureType;

import dev.outercraft.universe.BodySpec;
import dev.outercraft.universe.PlanetTraits;
import dev.outercraft.universe.PlanetType;
import dev.outercraft.worldgen.PlanetUnderground;
import dev.outercraft.worldgen.UniverseChunkGenerator;

/**
 * An alien structure of one kind ({@link AlienKind}), only on planets and moons: a place its set
 * chooses is kept with its kind's chance on that world, on dry ground (not under a sea of water or
 * lava), facing a random way. Its height is the ground's: for a ship the lowest under its middle and
 * ends (it lies dug in), for the rest the ground at its middle.
 */
public class AlienStructure extends Structure {
	public static final MapCodec<AlienStructure> CODEC = RecordCodecBuilder.mapCodec(i -> i.group(settingsCodec(i), AlienKind.CODEC.fieldOf("kind").forGetter(s -> s.kind))
			.apply(i, AlienStructure::new));

	private final AlienKind kind;

	public AlienStructure(Structure.StructureSettings settings, AlienKind kind) {
		super(settings);
		this.kind = kind;
	}

	@Override
	public Optional<Structure.GenerationStub> findGenerationPoint(Structure.GenerationContext context) {
		if (!(context.chunkGenerator() instanceof UniverseChunkGenerator generator)) {
			return Optional.empty();
		}

		ChunkPos chunk = context.chunkPos();
		int x = chunk.getMiddleBlockX(), z = chunk.getMiddleBlockZ();
		BodySpec body = generator.universe().bodyAt(x, z);

		if (body == null || body.isStar()) {
			return Optional.empty();
		}

		PlanetTraits world = PlanetTraits.of(generator.universe(), body);
		long h = PlanetUnderground.hash(context.seed() ^ 0x616c69656eL, chunk.x(), kind.ordinal(), chunk.z());

		if (PlanetUnderground.unit(h) >= kind.chance(world)) {
			return Optional.empty();
		}

		int surface = height(context, x, z, Heightmap.Types.WORLD_SURFACE_WG), floor = height(context, x, z, Heightmap.Types.OCEAN_FLOOR_WG);

		if (surface != floor || surface <= context.heightAccessor().getMinY()) {
			return Optional.empty();
		}

		Direction facing = Direction.Plane.HORIZONTAL.getRandomDirection(context.random());
		int y = surface;

		if (kind == AlienKind.CRASHED_SHIP) {
			BlockPos tail = new BlockPos(0, 0, -AlienBlueprints.TRENCH / 2).rotate(AlienPiece.rotation(facing)), nose = new BlockPos(0, 0, AlienBlueprints.SHIP_LENGTH)
					.rotate(AlienPiece.rotation(facing));
			y = Math.min(y, Math.min(height(context, x + tail.getX(), z + tail.getZ(), Heightmap.Types.OCEAN_FLOOR_WG),
					height(context, x + nose.getX(), z + nose.getZ(), Heightmap.Types.OCEAN_FLOOR_WG)));
		}

		int at = y;
		long seed = h * 31 + chunk.x() * 7L + chunk.z();
		return Optional.of(new Structure.GenerationStub(new BlockPos(x, at, z), builder -> builder.addPiece(new AlienPiece(kind, x, at, z, facing, seed))));
	}

	private static int height(Structure.GenerationContext context, int x, int z, Heightmap.Types type) {
		return context.chunkGenerator().getBaseHeight(x, z, type, context.heightAccessor(), context.randomState());
	}

	@Override
	public StructureType<?> type() {
		return AlienStructures.TYPE;
	}
}
