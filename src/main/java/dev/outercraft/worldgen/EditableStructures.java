package dev.outercraft.worldgen;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;

import org.jspecify.annotations.Nullable;

import net.minecraft.ChatFormatting;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Vec3i;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.MutableComponent;
import net.minecraft.resources.Identifier;
import net.minecraft.resources.ResourceKey;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.entity.StructureBlockEntity;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.StructureMode;
import net.minecraft.world.level.levelgen.structure.templatesystem.StructureTemplate;
import net.minecraft.world.level.levelgen.structure.templatesystem.StructureTemplateManager;
import net.minecraft.world.level.storage.loot.LootTable;

import dev.outercraft.OuterCraft;
import dev.outercraft.WorldMemory;
import dev.outercraft.mixin.StructureTemplateAccessor;
import dev.outercraft.text.Words;
import dev.outercraft.universe.BodySpec;
import dev.outercraft.universe.EndPortalCore;
import dev.outercraft.universe.OrbitingPlot;
import dev.outercraft.universe.SystemGenerator;
import dev.outercraft.universe.WorldScale;
import dev.outercraft.worldgen.alien.AlienBlueprints;
import dev.outercraft.worldgen.alien.AlienBlueprints.Blueprint;
import dev.outercraft.worldgen.alien.AlienKind;

/**
 * OuterCraft's own structures, editable with the game's structure blocks (asked for on 2026-12-21: "a world where I can
 * edit all the prebuilt structures"). Each is worked out in code ({@link AlienBlueprints}, {@link Stations}, the Orrery in
 * Pebble's core by {@link EndPortalCore}); but where a
 * structure template of its name has been saved ({@code outercraft:<name>}), that is built instead, in every world made
 * or explored from then on:
 * <ul>
 *   <li>{@code /oc structures} (operators) lays all of them out side by side in the air over the player, each with a
 *       structure block in save mode under it, its name and box filled in; where a structure has no block, its box is
 *       filled with structure void, so the ground it is built into stays as it is.</li>
 *   <li>Edited, a structure is saved with its structure block's SAVE button, to the world's
 *       {@code generated/outercraft/structures/<name>.nbt}, which that world uses from then on (for chunks not yet made).</li>
 *   <li>Copied into the mod's {@code data/outercraft/structure/}, it is every world's.</li>
 * </ul>
 * Air saved in a box is air carved into the ground; structure void leaves the ground. Chests are filled with the loot of
 * the coded structure's nearest chest. Blocks a structure's coded form makes vary by its seed (cracks, magma); an edited
 * one is the same everywhere.
 */
public final class EditableStructures {
	/** The structures that can be edited, by their templates' names. */
	public enum Kind {
		CRASHED_SHIP("crashed_ship"),
		MONOLITH("monolith"),
		ALIEN_OUTPOST("alien_outpost"),
		SPACE_STATION("space_station"),
		SATELLITE("satellite"),
		/**
		 * Pebble's Orrery round the End portal frame, in the body's own terms (its middle at the box's middle, +y toward the
		 * top face), as at the default world size; a bigger Pebble's core has open space round it. Only its cells inside the
		 * core's ball are built: laid out for editing, the cells just past the ball are glass, to show its shape, and are not
		 * read back.
		 */
		ORRERY("orrery");

		private final String name;

		Kind(String name) {
			this.name = name;
		}

		public Identifier id() {
			return OuterCraft.id(name);
		}

		public Component displayName() {
			return Component.translatable("outercraft.structure." + name);
		}

		/** The structure as coded, by a seed. */
		public Blueprint coded(long seed) {
			return switch (this) {
				case CRASHED_SHIP -> AlienBlueprints.build(AlienKind.CRASHED_SHIP, seed);
				case MONOLITH -> AlienBlueprints.build(AlienKind.MONOLITH, seed);
				case ALIEN_OUTPOST -> AlienBlueprints.build(AlienKind.OUTPOST, seed);
				case SPACE_STATION -> Stations.coded(OrbitingPlot.Kind.STATION, seed);
				case SATELLITE -> Stations.coded(OrbitingPlot.Kind.SATELLITE, seed);
				case ORRERY -> {
					BodySpec pebble = pebble(seed);
					int c = pebble.coreHalfWidth();
					Blueprint orrery = new Blueprint();

					for (int x = -c; x < c; x++) {
						for (int y = -c; y < c; y++) {
							for (int z = -c; z < c; z++) {
								BlockState state = PlanetTerrain.inCore(pebble, x, y, z) ? EndPortalCore.roomAt(pebble, x, y, z) : null;

								if (state != null) {
									orrery.set(x, y, z, state);
								}
							}
						}
					}

					yield orrery;
				}
			};
		}

		/** The box its blocks keep inside, in its own frame: {min x, y, z, max x, y, z}. */
		public int[] bounds() {
			return switch (this) {
				case CRASHED_SHIP -> AlienBlueprints.bounds(AlienKind.CRASHED_SHIP);
				case MONOLITH -> AlienBlueprints.bounds(AlienKind.MONOLITH);
				case ALIEN_OUTPOST -> AlienBlueprints.bounds(AlienKind.OUTPOST);
				// A station's or satellite's: what its blocks fill, whatever its seed (a satellite's panels are of three lengths).
				case SPACE_STATION, SATELLITE -> BOUNDS.computeIfAbsent(this, kind -> {
					int[] all = extent(kind.coded(0));

					for (long seed = 1; seed < 64; seed++) {
						int[] one = extent(kind.coded(seed));

						for (int i = 0; i < 3; i++) {
							all[i] = Math.min(all[i], one[i]);
							all[i + 3] = Math.max(all[i + 3], one[i + 3]);
						}
					}

					return all;
				}).clone();
				case ORRERY -> {
					int c = pebble(0).coreHalfWidth();
					yield new int[] {-c, -c, -c, c - 1, c - 1, c - 1};
				}
			};
		}

		public static Kind of(AlienKind kind) {
			return switch (kind) {
				case CRASHED_SHIP -> CRASHED_SHIP;
				case MONOLITH -> MONOLITH;
				case OUTPOST -> ALIEN_OUTPOST;
			};
		}
	}

	/** Pebble as at the default world size, with a seed (for the Orrery's shards and the eyes in its frame). */
	static BodySpec pebble(long seed) {
		return new BodySpec(SystemGenerator.HOME_MOON, "Pebble", WorldScale.halfWidth(SystemGenerator.HOME_MOON_HALF_WIDTH, WorldScale.DEFAULT), seed, 0);
	}

	/**
	 * What fills a cell of Pebble's core, in the body's own terms (or null for open space): the edited Orrery's block there,
	 * if it has been edited (air or nothing there is open), else as coded ({@link EndPortalCore#roomAt}).
	 */
	public static @Nullable BlockState orreryAt(BodySpec body, int bx, int by, int bz) {
		Blueprint edited = edited(Kind.ORRERY);

		if (edited == null) {
			return EndPortalCore.roomAt(body, bx, by, bz);
		}

		BlockState state = edited.blocks.get(new BlockPos(bx, by, bz));
		return state == null || state.isAir() ? null : state;
	}

	/** The stations' boxes, worked out once. */
	private static final Map<Kind, int[]> BOUNDS = new ConcurrentHashMap<>();
	/** The server's templates (the world's generated ones, then the mod's and data packs'), while one runs. */
	private static volatile @Nullable StructureTemplateManager templates;
	/**
	 * Each edited structure as last read, with the template's blocks it was read from (a save, even into the same template,
	 * puts in new ones, and is read again).
	 */
	private static final Map<Kind, Map.Entry<Object, Blueprint>> EDITED = WorldMemory.ofServer(new ConcurrentHashMap<>());

	static {
		WorldMemory.ofServer(() -> templates = null);
	}

	private EditableStructures() {
	}

	public static void starting(MinecraftServer server) {
		templates = server.getStructureTemplateManager();
		EDITED.clear();
	}

	/** A structure's blocks: its edited template's, if one has been saved, else as coded by its seed. */
	public static Blueprint blueprint(Kind kind, long seed) {
		Blueprint edited = edited(kind);
		return edited != null ? edited : kind.coded(seed);
	}

	/** A structure's edited blocks, or null if it has not been edited (or no server is running). */
	public static @Nullable Blueprint edited(Kind kind) {
		StructureTemplateManager manager = templates;

		if (manager == null) {
			return null;
		}

		Optional<StructureTemplate> found;

		try {
			found = manager.get(kind.id());
		} catch (RuntimeException e) {
			OuterCraft.LOGGER.warn("Could not read the edited {}", kind.id(), e);
			return null;
		}

		if (found.isEmpty() || ((StructureTemplateAccessor) found.get()).outercraft$palettes().isEmpty()) {
			return null;
		}

		StructureTemplate template = found.get();
		Object palette = ((StructureTemplateAccessor) template).outercraft$palettes().getFirst();
		Map.Entry<Object, Blueprint> known = EDITED.get(kind);

		if (known != null && known.getKey() == palette) {
			return known.getValue();
		}

		Blueprint blueprint = read(kind, template);
		EDITED.put(kind, Map.entry(palette, blueprint));
		OuterCraft.LOGGER.info("Building the edited {}: {} blocks", kind.id(), blueprint.blocks.size());
		return blueprint;
	}

	/** A template's blocks as a structure's, its box's corner at the structure's own {@link Kind#bounds}' least corner. */
	private static Blueprint read(Kind kind, StructureTemplate template) {
		int[] box = kind.bounds();
		Blueprint coded = kind.coded(0), blueprint = new Blueprint();
		List<StructureTemplate.StructureBlockInfo> blocks = ((StructureTemplateAccessor) template).outercraft$palettes().getFirst().blocks();

		for (StructureTemplate.StructureBlockInfo info : blocks) {
			BlockState state = info.state();

			if (state.is(Blocks.STRUCTURE_BLOCK) || state.is(Blocks.JIGSAW) || state.is(Blocks.STRUCTURE_VOID)) {
				continue;
			}

			int x = info.pos().getX() + box[0], y = info.pos().getY() + box[1], z = info.pos().getZ() + box[2];

			// The Orrery's glass past the core's ball, only there to show its shape.
			if (kind == Kind.ORRERY && !PlanetTerrain.inCore(pebble(0), x, y, z)) {
				continue;
			}

			blueprint.set(x, y, z, state);
			ResourceKey<LootTable> loot = state.getBlock() instanceof net.minecraft.world.level.block.ChestBlock || state.is(Blocks.BARREL) ? nearestLoot(coded, x, y, z) : null;

			if (loot != null) {
				blueprint.chests.add(Map.entry(new BlockPos(x, y, z), loot));
			}
		}

		return blueprint;
	}

	/** The loot of the coded structure's chest nearest a place. */
	private static @Nullable ResourceKey<LootTable> nearestLoot(Blueprint coded, int x, int y, int z) {
		ResourceKey<LootTable> best = null;
		double nearest = Double.POSITIVE_INFINITY;

		for (Map.Entry<BlockPos, ResourceKey<LootTable>> chest : coded.chests) {
			double d = chest.getKey().distSqr(new Vec3i(x, y, z));

			if (d < nearest) {
				nearest = d;
				best = chest.getValue();
			}
		}

		return best;
	}

	/** The box a blueprint's blocks fill: {min x, y, z, max x, y, z}. */
	static int[] extent(Blueprint blueprint) {
		int[] box = {Integer.MAX_VALUE, Integer.MAX_VALUE, Integer.MAX_VALUE, Integer.MIN_VALUE, Integer.MIN_VALUE, Integer.MIN_VALUE};

		for (BlockPos pos : blueprint.blocks.keySet()) {
			box[0] = Math.min(box[0], pos.getX());
			box[1] = Math.min(box[1], pos.getY());
			box[2] = Math.min(box[2], pos.getZ());
			box[3] = Math.max(box[3], pos.getX());
			box[4] = Math.max(box[4], pos.getY());
			box[5] = Math.max(box[5], pos.getZ());
		}

		return box;
	}

	/** Whether a cell has a neighbor (sides, edges or corners) inside a body's core. */
	private static boolean nextToCore(BodySpec body, BlockPos at) {
		for (int dx = -1; dx <= 1; dx++) {
			for (int dy = -1; dy <= 1; dy++) {
				for (int dz = -1; dz <= 1; dz++) {
					if (PlanetTerrain.inCore(body, at.getX() + dx, at.getY() + dy, at.getZ() + dz)) {
						return true;
					}
				}
			}
		}

		return false;
	}

	/** Between structures laid out for editing, in blocks. */
	public static final int GAP = 8;

	/**
	 * Lays every structure out for editing, side by side along +x from {@code start} (each box's least corner at its height),
	 * as it is now (edited, if it has been): its box filled with structure void, its blocks, and under the box's corner a
	 * structure block in save mode with its name and box. Returns a line for each, saying where its ground is.
	 */
	public static List<Component> layOut(ServerLevel level, BlockPos start) {
		List<Component> lines = new ArrayList<>();
		int x = start.getX();

		for (Kind kind : Kind.values()) {
			int[] box = kind.bounds();
			Vec3i size = new Vec3i(box[3] - box[0] + 1, box[4] - box[1] + 1, box[5] - box[2] + 1);
			BlockPos corner = new BlockPos(x, start.getY(), start.getZ());
			// Where the structure's own (0, 0, 0) is: on the ground, for those built on a world's ground.
			BlockPos origin = corner.offset(-box[0], -box[1], -box[2]);

			for (BlockPos at : BlockPos.betweenClosed(corner, corner.offset(size.getX() - 1, size.getY() - 1, size.getZ() - 1))) {
				level.setBlock(at, Blocks.STRUCTURE_VOID.defaultBlockState(), Block.UPDATE_CLIENTS);
			}

			Blueprint blueprint = blueprint(kind, 0);

			// The Orrery's: the core's ball shown by glass just past it.
			if (kind == Kind.ORRERY) {
				BodySpec pebble = pebble(0);

				for (BlockPos at : BlockPos.betweenClosed(box[0], box[1], box[2], box[3], box[4], box[5])) {
					if (!PlanetTerrain.inCore(pebble, at.getX(), at.getY(), at.getZ()) && nextToCore(pebble, at)) {
						level.setBlock(origin.offset(at), Blocks.GLASS.defaultBlockState(), Block.UPDATE_CLIENTS);
					}
				}
			}

			for (Map.Entry<BlockPos, BlockState> entry : blueprint.blocks.entrySet()) {
				level.setBlock(origin.offset(entry.getKey()), entry.getValue(), Block.UPDATE_CLIENTS);
			}

			// (Its chests are left empty while it is edited: they are filled where it is built.)
			BlockPos block = corner.below();
			level.setBlock(block, Blocks.STRUCTURE_BLOCK.defaultBlockState().setValue(net.minecraft.world.level.block.StructureBlock.MODE, StructureMode.SAVE), Block.UPDATE_ALL);

			if (level.getBlockEntity(block) instanceof StructureBlockEntity structure) {
				structure.setMode(StructureMode.SAVE);
				structure.setStructureName(kind.id());
				structure.setStructurePos(new BlockPos(0, 1, 0));
				structure.setStructureSize(size);
				structure.setIgnoreEntities(true);
				structure.setShowBoundingBox(true);
				structure.setChanged();
				level.sendBlockUpdated(block, level.getBlockState(block), level.getBlockState(block), Block.UPDATE_ALL);
			}

			boolean grounded = kind.ordinal() <= Kind.ALIEN_OUTPOST.ordinal();
			MutableComponent line = Words.command(grounded ? "structures.ground" : kind == Kind.ORRERY ? "structures.core" : "structures.space",
					kind.displayName(), corner.getX(), origin.getY());
			lines.add((edited(kind) != null ? Words.command("structures.edited", line) : line).withStyle(ChatFormatting.GRAY));
			x += size.getX() + GAP;
		}

		return lines;
	}
}
