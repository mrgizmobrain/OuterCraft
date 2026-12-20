package dev.outercraft.worldgen.alien;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.registries.Registries;
import net.minecraft.resources.ResourceKey;
import net.minecraft.util.RandomSource;
import net.minecraft.world.level.block.AbstractFurnaceBlock;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.ButtonBlock;
import net.minecraft.world.level.block.ChestBlock;
import net.minecraft.world.level.block.DoorBlock;
import net.minecraft.world.level.block.EndRodBlock;
import net.minecraft.world.level.block.LadderBlock;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.AttachFace;
import net.minecraft.world.level.block.state.properties.DoubleBlockHalf;
import net.minecraft.world.level.storage.loot.BuiltInLootTables;
import net.minecraft.world.level.storage.loot.LootTable;

import dev.outercraft.OuterCraft;

/**
 * The alien structures' blocks, worked out from a kind and a seed alone, in the structure's own frame:
 * the ground is at y 0 (the first air over it), and the structure faces +z (its nose, its airlock).
 * Its piece turns them to face its way and puts them in place chunk by chunk ({@link AlienPiece}).
 * Every one is the game's own blocks.
 */
public final class AlienBlueprints {
	/** The supplies left in an outpost. */
	public static final ResourceKey<LootTable> OUTPOST_SUPPLIES = ResourceKey.create(Registries.LOOT_TABLE, OuterCraft.id("chests/alien_outpost"));

	/** A structure's blocks (later ones over earlier ones), and its chests and what fills them. */
	public static final class Blueprint {
		public final Map<BlockPos, BlockState> blocks = new LinkedHashMap<>();
		public final List<Map.Entry<BlockPos, ResourceKey<LootTable>>> chests = new ArrayList<>();

		public void set(int x, int y, int z, BlockState state) {
			blocks.put(new BlockPos(x, y, z), state);
		}

		public void set(int x, int y, int z, Block block) {
			set(x, y, z, block.defaultBlockState());
		}

		public void air(int x, int y, int z) {
			set(x, y, z, Blocks.AIR);
		}

		public void chest(int x, int y, int z, Direction facing, ResourceKey<LootTable> loot) {
			set(x, y, z, Blocks.CHEST.defaultBlockState().setValue(ChestBlock.FACING, facing));
			chests.add(Map.entry(new BlockPos(x, y, z), loot));
		}

		void door(int x, int y, int z, Direction facing) {
			BlockState door = Blocks.IRON_DOOR.defaultBlockState().setValue(DoorBlock.FACING, facing);
			set(x, y, z, door.setValue(DoorBlock.HALF, DoubleBlockHalf.LOWER));
			set(x, y + 1, z, door.setValue(DoorBlock.HALF, DoubleBlockHalf.UPPER));
		}

		void button(int x, int y, int z, Direction facing) {
			set(x, y, z, Blocks.POLISHED_BLACKSTONE_BUTTON.defaultBlockState().setValue(ButtonBlock.FACE, AttachFace.WALL).setValue(ButtonBlock.FACING, facing));
		}
	}

	/** The box (in the structure's own frame) each kind's blocks keep inside: {min x, y, z, max x, y, z}. */
	public static int[] bounds(AlienKind kind) {
		return switch (kind) {
			case CRASHED_SHIP -> new int[] {-SHIP_HALF_WIDTH - 1, -10, -TRENCH, SHIP_HALF_WIDTH + 1, 7, SHIP_LENGTH};
			case MONOLITH -> new int[] {-CHAMBER - 1, -CHAMBER_DEPTH - 2, -CHAMBER - 1, CHAMBER + 1, PILLAR_HEIGHT + 1, CHAMBER + 1};
			case OUTPOST -> new int[] {-DOME - 1, -FOUNDATION - 1, -DOME - 1, DOME + 1, DOME + 1, DOME + AIRLOCK + 2};
		};
	}

	public static Blueprint build(AlienKind kind, long seed) {
		Blueprint b = new Blueprint();
		RandomSource random = RandomSource.create(seed);

		switch (kind) {
			case CRASHED_SHIP -> ship(b, random);
			case MONOLITH -> monolith(b, random);
			case OUTPOST -> outpost(b, random);
		}

		return b;
	}

	// The ship: a hull of elliptic section along +z, nose (+z) dipping into the ground, the trench behind its tail.
	static final int SHIP_LENGTH = 26, SHIP_HALF_WIDTH = 4, TRENCH = 18;
	private static final double SHIP_HALF_HEIGHT = 3, NOSE_DIP = 0.25;

	private static double hull(int x, double y, double centerY) {
		return (x / (double) SHIP_HALF_WIDTH) * (x / (double) SHIP_HALF_WIDTH) + ((y - centerY) / SHIP_HALF_HEIGHT) * ((y - centerY) / SHIP_HALF_HEIGHT);
	}

	private static void ship(Blueprint b, RandomSource random) {
		// The trench it gouged, behind it: narrowing and shallowing away from the tail.
		for (int z = -TRENCH; z < 0; z++) {
			double t = (z + TRENCH) / (double) TRENCH;
			int half = (int) Math.round(1 + 2 * t), deep = (int) Math.round(1 + 2 * t);

			for (int x = -half; x <= half; x++) {
				for (int y = -deep; y <= 3; y++) {
					b.air(x, y, z);
				}

				b.set(x, -deep - 1, z, random.nextInt(3) == 0 ? Blocks.MAGMA_BLOCK : Blocks.BLACKSTONE);
			}
		}

		// The torn side (+x), from a third to half its length.
		int tearFrom = SHIP_LENGTH / 3, tearTo = SHIP_LENGTH / 2;

		for (int z = 0; z <= SHIP_LENGTH; z++) {
			double center = 2 - z * NOSE_DIP;

			for (int x = -SHIP_HALF_WIDTH - 1; x <= SHIP_HALF_WIDTH + 1; x++) {
				for (int y = (int) Math.floor(center - SHIP_HALF_HEIGHT) - 1; y <= (int) Math.ceil(center + SHIP_HALF_HEIGHT) + 1; y++) {
					double e = hull(x, y, center);

					if (e >= 1) {
						continue;
					}

					boolean end = z == 0 || z == SHIP_LENGTH;
					boolean shell = e >= 0.55 || end;

					if (!shell) {
						b.air(x, y, z);
						continue;
					}

					if (x > 0 && z >= tearFrom && z <= tearTo && y >= center - 1 && y <= center + 2 && !(z == tearFrom || z == tearTo) && random.nextInt(5) != 0) {
						b.air(x, y, z);
						continue;
					}

					BlockState hullBlock;

					if (z % 5 == 0) {
						hullBlock = Blocks.CUT_COPPER.waxed().weathered().defaultBlockState();
					} else if (Math.abs(x) == SHIP_HALF_WIDTH - 1 && Math.abs(y - (center + 1)) < 0.6 && z % 4 == 2) {
						hullBlock = Blocks.TINTED_GLASS.defaultBlockState();
					} else {
						hullBlock = random.nextInt(9) == 0 ? Blocks.CRACKED_POLISHED_BLACKSTONE_BRICKS.defaultBlockState() : Blocks.POLISHED_BLACKSTONE.defaultBlockState();
					}

					b.set(x, y, z, hullBlock);
				}
			}

			// A floor of purpur along the bottom of the inside, and lights hanging from the top.
			int floor = (int) Math.floor(center - SHIP_HALF_HEIGHT * 0.55) + 1;

			for (int x = -2; x <= 2; x++) {
				if (z > 0 && z < SHIP_LENGTH && hull(x, floor, center) < 0.55) {
					b.set(x, floor - 1, z, Blocks.PURPUR_BLOCK);
				}
			}

			if (z % 6 == 3 && z > 0 && z < SHIP_LENGTH) {
				int top = (int) Math.ceil(center + SHIP_HALF_HEIGHT * 0.55) - 1;
				b.set(0, top, z, Blocks.END_ROD.defaultBlockState().setValue(EndRodBlock.FACING, Direction.DOWN));
			}
		}

		// The vault at the tail: a wall of crying obsidian with a way through, and the loot.
		double center = 2 - VAULT_WALL * NOSE_DIP;

		for (int x = -SHIP_HALF_WIDTH; x <= SHIP_HALF_WIDTH; x++) {
			for (int y = (int) Math.floor(center - SHIP_HALF_HEIGHT); y <= (int) Math.ceil(center + SHIP_HALF_HEIGHT); y++) {
				if (hull(x, y, center) < 0.55) {
					b.set(x, y, VAULT_WALL, Blocks.CRYING_OBSIDIAN);
				}
			}
		}

		int floor = (int) Math.floor(center - SHIP_HALF_HEIGHT * 0.55) + 1;
		b.air(0, floor, VAULT_WALL);
		b.air(0, floor + 1, VAULT_WALL);
		double tail = 2 - 2 * NOSE_DIP;
		int tailFloor = (int) Math.floor(tail - SHIP_HALF_HEIGHT * 0.55) + 1;
		b.chest(-1, tailFloor, 2, Direction.EAST, BuiltInLootTables.END_CITY_TREASURE);
		b.chest(1, tailFloor, 2, Direction.WEST, BuiltInLootTables.END_CITY_TREASURE);
	}

	private static final int VAULT_WALL = 5;

	// The monolith: a pillar on the ground, a chamber under it, a hidden ladder down to the chamber.
	static final int PILLAR_HEIGHT = 21, CHAMBER = 4, CHAMBER_DEPTH = 11;
	/** The height of the pillar's top band of crying obsidian, where a chest is sealed in at its middle. */
	static final int HIDDEN_CHEST = PILLAR_HEIGHT - 2;
	/** Where the ladder down to the chamber is (x, at z 0): a couple of blocks from the pillar's footing, against the chamber's wall. */
	static final int LADDER = CHAMBER;

	private static void monolith(Blueprint b, RandomSource random) {
		// Its footing, and the pillar: obsidian banded with crying obsidian, capped with obsidian.
		for (int x = -2; x <= 2; x++) {
			for (int z = -2; z <= 2; z++) {
				for (int y = -4; y < 0; y++) {
					b.set(x, y, z, Blocks.POLISHED_BLACKSTONE);
				}

				if (Math.abs(x) == 2 || Math.abs(z) == 2) {
					b.set(x, 0, z, Blocks.POLISHED_BLACKSTONE_SLAB);
				}
			}
		}

		for (int y = 0; y < PILLAR_HEIGHT; y++) {
			for (int x = -1; x <= 1; x++) {
				for (int z = -1; z <= 1; z++) {
					b.set(x, y, z, y % 5 == 4 ? Blocks.CRYING_OBSIDIAN : Blocks.OBSIDIAN);
				}
			}
		}

		// Sealed in the middle of the top band, obsidian all round it: the end city's loot, for whoever digs in.
		b.chest(0, HIDDEN_CHEST, 0, Direction.NORTH, BuiltInLootTables.END_CITY_TREASURE);
		b.set(0, PILLAR_HEIGHT, 0, Blocks.END_ROD.defaultBlockState().setValue(EndRodBlock.FACING, Direction.UP));

		// The chamber: walls of deepslate bricks, a floor of tiles, soul lanterns, a stronghold's loot.
		int floor = -CHAMBER_DEPTH - 1;

		for (int x = -CHAMBER - 1; x <= CHAMBER + 1; x++) {
			for (int z = -CHAMBER - 1; z <= CHAMBER + 1; z++) {
				for (int y = floor; y <= floor + 5; y++) {
					boolean wall = Math.abs(x) == CHAMBER + 1 || Math.abs(z) == CHAMBER + 1 || y == floor || y == floor + 5;

					if (wall) {
						b.set(x, y, z, y == floor ? Blocks.DEEPSLATE_TILES : random.nextInt(7) == 0 ? Blocks.CRACKED_DEEPSLATE_BRICKS : Blocks.DEEPSLATE_BRICKS);
					} else {
						b.air(x, y, z);
					}
				}
			}
		}

		for (int[] c : new int[][] {{-CHAMBER, -CHAMBER}, {CHAMBER, -CHAMBER}, {-CHAMBER, CHAMBER}, {CHAMBER, CHAMBER}}) {
			b.set(c[0], floor + 1, c[1], Blocks.SOUL_LANTERN);
		}

		b.set(0, floor + 1, 0, Blocks.CRYING_OBSIDIAN);
		b.chest(0, floor + 1, -1, Direction.NORTH, BuiltInLootTables.STRONGHOLD_CORRIDOR);
		b.chest(0, floor + 1, 1, Direction.SOUTH, BuiltInLootTables.STRONGHOLD_CROSSING);

		// The ladder: a shaft straight down into the chamber's corner of its +x wall, a couple of blocks from the
		// pillar's footing, its top hidden flush with the ground under a block of marked stone.
		for (int y = floor + 1; y <= -2; y++) {
			b.set(LADDER, y, 0, Blocks.LADDER.defaultBlockState().setValue(LadderBlock.FACING, Direction.WEST));

			// Above the chamber, walls round the shaft.
			if (y > floor + 4) {
				b.set(LADDER + 1, y, 0, Blocks.DEEPSLATE_BRICKS);
				b.set(LADDER - 1, y, 0, Blocks.DEEPSLATE_BRICKS);
				b.set(LADDER, y, 1, Blocks.DEEPSLATE_BRICKS);
				b.set(LADDER, y, -1, Blocks.DEEPSLATE_BRICKS);
			}
		}

		b.set(LADDER, -1, 0, Blocks.CHISELED_POLISHED_BLACKSTONE);
	}

	// The outpost: a glass dome on a floor, half of it a greenhouse, an airlock out along +z.
	static final int DOME = 7, AIRLOCK = 3, FOUNDATION = 6;

	private static void outpost(Blueprint b, RandomSource random) {
		// A foundation down into the ground under the floor, and the floor: copper and smooth stone, a ring of sea lanterns.
		for (int x = -DOME; x <= DOME; x++) {
			for (int z = -DOME; z <= DOME; z++) {
				double r = Math.sqrt(x * x + z * z);

				if (r >= DOME) {
					continue;
				}

				for (int y = -FOUNDATION; y < -1; y++) {
					b.set(x, y, z, Blocks.POLISHED_DEEPSLATE);
				}

				boolean greenhouse = z < 0 && r < DOME - 1.5;
				b.set(x, -1, z, greenhouse ? Blocks.GRASS_BLOCK.defaultBlockState()
						: Math.abs(r - (DOME - 2.5)) < 0.5 ? Blocks.SEA_LANTERN.defaultBlockState() : (x + z) % 2 == 0 ? Blocks.CUT_COPPER.waxed().unaffected().defaultBlockState()
								: Blocks.SMOOTH_STONE.defaultBlockState());

				// The dome: glass with copper ribs, the air inside cleared.
				for (int y = 0; y <= DOME; y++) {
					double d = Math.sqrt(x * x + y * y + z * z);

					if (d >= DOME) {
						continue;
					}

					if (d >= DOME - 1) {
						boolean rib = x == 0 || z == 0 || Math.abs(x) == Math.abs(z);
						b.set(x, y, z, rib ? Blocks.COPPER_BLOCK.waxed().oxidized() : Blocks.GLASS);
					} else {
						b.air(x, y, z);
					}
				}

				if (greenhouse && (x * 3 + z * 7) % 4 == 0) {
					Block plant = switch (Math.floorMod(x * 5 + z, 6)) {
						case 0 -> Blocks.OAK_SAPLING;
						case 1 -> Blocks.BIRCH_SAPLING;
						case 2 -> Blocks.POPPY;
						case 3 -> Blocks.DANDELION;
						case 4 -> Blocks.AZURE_BLUET;
						default -> Blocks.FERN;
					};
					b.set(x, 0, z, plant);
				}
			}
		}

		b.set(0, DOME, 0, Blocks.LIGHTNING_ROD.waxed().unaffected());

		// The broken machines and the supplies, on the near half of the floor.
		b.set(-3, 0, 3, Blocks.BLAST_FURNACE.defaultBlockState().setValue(AbstractFurnaceBlock.FACING, Direction.NORTH));
		b.set(-4, 0, 2, Blocks.SMOKER.defaultBlockState().setValue(AbstractFurnaceBlock.FACING, Direction.EAST));
		b.set(-3, 1, 3, Blocks.REDSTONE_LAMP);
		b.set(3, 0, 3, Blocks.CRAFTING_TABLE);
		b.set(4, 0, 2, random.nextBoolean() ? Blocks.CHIPPED_ANVIL : Blocks.DAMAGED_ANVIL);
		b.set(-2, 0, 4, Blocks.OBSERVER);
		b.set(2, 0, 1, Blocks.CAULDRON);
		b.set(-1, 0, 1, Blocks.IRON_BARS);
		b.chest(4, 0, 0, Direction.WEST, OUTPOST_SUPPLIES);
		b.chest(-4, 0, 0, Direction.EAST, OUTPOST_SUPPLIES);

		// The airlock: a tunnel of polished deepslate through the dome's side, an iron door at each end, buttons for both.
		int inner = DOME - 1, outer = DOME + AIRLOCK;

		for (int z = inner; z <= outer; z++) {
			for (int x = -2; x <= 2; x++) {
				for (int y = -1; y <= 3; y++) {
					boolean inside = Math.abs(x) <= 1 && y >= 0 && y <= 2 && z > inner && z < outer;

					if (inside) {
						b.air(x, y, z);
					} else if (z == inner) {
						// The dome's own side round the inner door, filled out where the tunnel meets it.
						if (Math.abs(x) <= 1 && y >= 0 && y <= 2 || Math.sqrt(x * x + y * y + z * z) >= DOME - 1) {
							b.set(x, y, z, Blocks.POLISHED_DEEPSLATE);
						}
					} else {
						b.set(x, y, z, Blocks.POLISHED_DEEPSLATE);
					}
				}
			}
		}

		b.door(0, 0, inner, Direction.SOUTH);
		b.door(0, 0, outer, Direction.SOUTH);
		b.button(1, 1, inner - 1, Direction.NORTH);
		b.button(-1, 1, inner + 1, Direction.SOUTH);
		b.button(1, 1, outer - 1, Direction.NORTH);
		b.button(1, 1, outer + 1, Direction.SOUTH);
		b.set(0, -1, outer + 1, Blocks.POLISHED_DEEPSLATE);
	}

	private AlienBlueprints() {
	}
}
