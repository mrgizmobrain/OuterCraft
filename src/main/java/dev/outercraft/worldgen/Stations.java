package dev.outercraft.worldgen;

import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.registries.Registries;
import net.minecraft.resources.ResourceKey;
import net.minecraft.util.RandomSource;
import net.minecraft.world.item.DyeColor;
import net.minecraft.world.RandomizableContainer;
import net.minecraft.world.level.WorldGenLevel;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.DoorBlock;
import net.minecraft.world.level.block.EndRodBlock;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.DoubleBlockHalf;
import net.minecraft.world.level.storage.loot.LootTable;

import dev.outercraft.OuterCraft;
import dev.outercraft.WorldMemory;
import dev.outercraft.math.FaceTransform;
import dev.outercraft.universe.OrbitingPlot;
import dev.outercraft.worldgen.alien.AlienBlueprints.Blueprint;

/**
 * Satellites and space stations orbiting the planets (asked for on 2026-12-01), each an orbiting block
 * frame of its own ({@link OrbitingPlot}), weightless and with no up, as the asteroid clusters are.
 *
 * <ul>
 * <li>A space station: a sealed hub of white concrete with windows round it, its floor a greenhouse of
 * moss and azaleas whose plants keep its air breathable (see {@code SealedRooms}), lit from the ceiling,
 * with supplies in chests; entered through an airlock of two copper doors; two arms of solar panels and an
 * antenna.</li>
 * <li>A satellite: a small iron box with solar panels either side, an antenna and a lamp, and spare parts
 * sealed inside it, for whoever cuts in.</li>
 * </ul>
 *
 * <p>Laid out about the plot's middle in its own axes (which are space's), built in as the chunks it
 * reaches are decorated.
 */
public final class Stations {
	/** How far from its middle a station or satellite holds things: room round it to come and go. */
	public static final int STATION_REACH = 96, SATELLITE_REACH = 64;

	public static final ResourceKey<LootTable> STATION_SUPPLIES = ResourceKey.create(Registries.LOOT_TABLE, OuterCraft.id("chests/space_station"));
	public static final ResourceKey<LootTable> SATELLITE_PARTS = ResourceKey.create(Registries.LOOT_TABLE, OuterCraft.id("chests/satellite"));

	/** The station's hub: its inside reaches this far from the middle across, and {@link #HUB_HIGH} up and down. */
	static final int HUB = 5, HUB_HIGH = 2;
	/** Its solar arms reach this far out along z. */
	static final int ARM = 18;

	private static final Map<Long, Blueprint> BLUEPRINTS = WorldMemory.ofWorld(new ConcurrentHashMap<>());

	private Stations() {
	}

	/** A station's or satellite's blocks, about its middle: as edited, if it has been ({@link EditableStructures}), else as coded. */
	public static Blueprint blueprint(OrbitingPlot plot) {
		Blueprint edited = EditableStructures.edited(plot.kind() == OrbitingPlot.Kind.STATION ? EditableStructures.Kind.SPACE_STATION : EditableStructures.Kind.SATELLITE);
		return edited != null ? edited : coded(plot.kind(), plot.seed());
	}

	/** A station's or satellite's blocks as coded, by its seed. */
	static Blueprint coded(OrbitingPlot.Kind kind, long seed) {
		return BLUEPRINTS.computeIfAbsent(seed * 4 + kind.ordinal(), k -> kind == OrbitingPlot.Kind.STATION ? station(seed) : satellite(seed));
	}

	/** Whether a place in an orbiting plot's map is inside a space station's hub (as coded: an edited one's may be elsewhere). */
	public static boolean aboard(OrbitingPlot plot, double x, double y, double z) {
		FaceTransform middle = plot.transform();
		return plot.kind() == OrbitingPlot.Kind.STATION && Math.abs(Math.floor(x) - middle.originX()) <= HUB && Math.abs(Math.floor(y) - middle.originY()) <= HUB_HIGH
				&& Math.abs(Math.floor(z) - middle.originZ()) <= HUB;
	}

	/** Puts the blocks of a station or satellite that are in a chunk into it, with its chests' loot. */
	public static void place(WorldGenLevel level, OrbitingPlot plot, int x0, int z0, RandomSource random) {
		Blueprint blueprint = blueprint(plot);
		FaceTransform middle = plot.transform();
		BlockPos.MutableBlockPos at = new BlockPos.MutableBlockPos();

		for (Map.Entry<BlockPos, BlockState> entry : blueprint.blocks.entrySet()) {
			BlockPos rel = entry.getKey();
			at.set(middle.originX() + rel.getX(), middle.originY() + rel.getY(), middle.originZ() + rel.getZ());

			if (at.getX() >= x0 && at.getX() < x0 + 16 && at.getZ() >= z0 && at.getZ() < z0 + 16 && !entry.getValue().isAir()) {
				level.setBlock(at, entry.getValue(), Block.UPDATE_CLIENTS);
			}
		}

		for (Map.Entry<BlockPos, ResourceKey<LootTable>> chest : blueprint.chests) {
			BlockPos rel = chest.getKey();
			BlockPos pos = new BlockPos(middle.originX() + rel.getX(), middle.originY() + rel.getY(), middle.originZ() + rel.getZ());

			if (pos.getX() >= x0 && pos.getX() < x0 + 16 && pos.getZ() >= z0 && pos.getZ() < z0 + 16) {
				RandomizableContainer.setBlockEntityLootTable(level, random, pos, chest.getValue());
			}
		}
	}

	private static Blueprint station(long seed) {
		Blueprint b = new Blueprint();
		RandomSource random = RandomSource.create(seed);
		int wall = HUB + 1, top = HUB_HIGH + 1;

		// The hub: a shell of white concrete, edged in gray, windows in every side, a ceiling of lights, a floor of moss.
		for (int x = -wall; x <= wall; x++) {
			for (int z = -wall; z <= wall; z++) {
				for (int y = -top; y <= top; y++) {
					int extremes = (Math.abs(x) == wall ? 1 : 0) + (Math.abs(z) == wall ? 1 : 0) + (Math.abs(y) == top ? 1 : 0);

					if (extremes == 0) {
						continue;
					}

					Block block;

					if (extremes >= 2) {
						block = Blocks.CONCRETE.pick(DyeColor.LIGHT_GRAY);
					} else if (y == -top) {
						block = Blocks.MOSS_BLOCK;
					} else if (y == top) {
						block = Math.abs(x) % 4 == 1 && Math.abs(z) % 4 == 1 ? Blocks.SEA_LANTERN : Blocks.CONCRETE.pick(DyeColor.WHITE);
					} else {
						int across = Math.abs(x) == wall ? z : x;
						block = Math.abs(y) <= 1 && Math.abs(across) <= 3 ? Blocks.GLASS : Blocks.CONCRETE.pick(DyeColor.WHITE);
					}

					b.set(x, y, z, block);
				}
			}
		}

		// The greenhouse: azaleas, ferns and flowers on the moss round the sides, the middle and the way to the airlock clear.
		Block[] plants = {Blocks.FLOWERING_AZALEA, Blocks.AZALEA, Blocks.FERN, Blocks.SHORT_GRASS, Blocks.ALLIUM, Blocks.AZURE_BLUET, Blocks.CORNFLOWER};

		for (int x = -HUB; x <= HUB; x++) {
			for (int z = -HUB; z <= HUB; z++) {
				boolean rim = Math.abs(x) >= HUB - 1 || Math.abs(z) >= HUB - 1, airlockWay = x > 0 && Math.abs(z) <= 1, supplies = x <= -HUB + 1 && Math.abs(z) <= 2;

				if (rim && !airlockWay && !supplies && random.nextFloat() < 0.45f) {
					b.set(x, -HUB_HIGH, z, plants[random.nextInt(plants.length)]);
				}
			}
		}

		// Supplies against the far wall.
		b.chest(-HUB, -HUB_HIGH, -2, Direction.EAST, STATION_SUPPLIES);
		b.chest(-HUB, -HUB_HIGH, 2, Direction.EAST, STATION_SUPPLIES);
		b.set(-HUB, -HUB_HIGH, 0, Blocks.CRAFTING_TABLE);
		b.set(-HUB, -HUB_HIGH + 1, 0, Blocks.SMOKER);

		// The airlock on the +x side: a chamber a block wide and two high between two copper doors.
		for (int x = wall + 1; x <= wall + 3; x++) {
			for (int y = -top; y <= 0; y++) {
				for (int z = -1; z <= 1; z++) {
					boolean inside = x <= wall + 2 && z == 0 && y >= -top + 1 && y <= -1;

					if (inside) {
						b.air(x, y, z);
					} else {
						b.set(x, y, z, Blocks.CONCRETE.pick(DyeColor.LIGHT_GRAY));
					}
				}
			}
		}

		door(b, wall, -top + 1, 0);
		door(b, wall + 3, -top + 1, 0);
		b.set(wall + 4, 0, 0, Blocks.SEA_LANTERN);

		// Solar arms along z: a truss out from the hub, then a panel of blue glass framed in iron.
		for (int side : new int[] {-1, 1}) {
			for (int z = wall + 1; z <= wall + 3; z++) {
				b.set(0, 0, side * z, Blocks.IRON_BLOCK);
			}

			for (int z = wall + 4; z <= ARM; z++) {
				for (int x = -3; x <= 3; x++) {
					boolean frame = Math.abs(x) == 3 || z == wall + 4 || z == ARM || (z - wall) % 4 == 0;
					b.set(x, 0, side * z, frame ? Blocks.IRON_BLOCK : Blocks.STAINED_GLASS.pick(DyeColor.BLUE));
				}
			}
		}

		// An antenna on top, and a light under it.
		b.set(0, top + 1, 0, Blocks.IRON_BLOCK);
		b.set(0, top + 2, 0, Blocks.LIGHTNING_ROD.waxed().unaffected());
		b.set(0, top + 3, 0, Blocks.LIGHTNING_ROD.waxed().unaffected());
		b.set(0, top + 4, 0, Blocks.END_ROD.defaultBlockState().setValue(EndRodBlock.FACING, Direction.UP));
		b.set(0, -top - 1, 0, Blocks.REDSTONE_LAMP);
		return b;
	}

	/** A copper door across x (opened by hand), its lower half at y. */
	private static void door(Blueprint b, int x, int y, int z) {
		BlockState door = Blocks.COPPER_DOOR.waxed().unaffected().defaultBlockState().setValue(DoorBlock.FACING, Direction.EAST);
		b.set(x, y, z, door.setValue(DoorBlock.HALF, DoubleBlockHalf.LOWER));
		b.set(x, y + 1, z, door.setValue(DoorBlock.HALF, DoubleBlockHalf.UPPER));
	}

	private static Blueprint satellite(long seed) {
		Blueprint b = new Blueprint();
		RandomSource random = RandomSource.create(seed);
		// The body: iron round a chest of spare parts.
		for (int x = -1; x <= 1; x++) {
			for (int y = -1; y <= 1; y++) {
				for (int z = -1; z <= 1; z++) {
					b.set(x, y, z, Blocks.IRON_BLOCK);
				}
			}
		}

		b.chest(0, 0, 0, Direction.NORTH, SATELLITE_PARTS);
		b.set(0, 0, -2, random.nextBoolean() ? Blocks.OBSERVER : Blocks.DISPENSER);
		b.set(0, -2, 0, Blocks.REDSTONE_LAMP);

		// Its panels either side along x.
		int span = 5 + random.nextInt(3);

		for (int side : new int[] {-1, 1}) {
			b.set(side * 2, 0, 0, Blocks.IRON_BARS);

			for (int x = 3; x <= 2 + span; x++) {
				for (int z = -1; z <= 1; z++) {
					b.set(side * x, 0, z, x == 3 || x == 2 + span ? Blocks.IRON_BLOCK : Blocks.STAINED_GLASS.pick(DyeColor.BLUE));
				}
			}
		}

		// Its antenna.
		b.set(0, 2, 0, Blocks.LIGHTNING_ROD.waxed().unaffected());
		b.set(0, 3, 0, Blocks.END_ROD.defaultBlockState().setValue(EndRodBlock.FACING, Direction.UP));
		return b;
	}
}
