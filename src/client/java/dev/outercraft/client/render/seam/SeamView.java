package dev.outercraft.client.render.seam;

import org.joml.Vector3i;

import it.unimi.dsi.fastutil.longs.Long2ObjectOpenHashMap;

import net.minecraft.core.BlockPos;
import net.minecraft.core.SectionPos;
import net.minecraft.world.level.block.state.BlockState;

import dev.outercraft.math.CubeFace;
import dev.outercraft.math.FaceTransform;
import dev.outercraft.universe.BodySpec;
import dev.outercraft.universe.PlotLayout;
import dev.outercraft.universe.Universe;
import dev.outercraft.worldgen.PlanetTerrain;

/**
 * What a section near a cube edge needs, besides its own blocks, to be built as one piece of a whole
 * planet: copies of the neighboring faces' blocks that physically sit in and around it.
 *
 * <p>Attached to the game's own block snapshot for the section ({@code RenderSectionRegion}), which
 * then answers every question (block, fluid, light) for a cell from the face that really owns it.
 * Made on the render thread; used by one section-building worker thread at a time, so its scratch
 * fields need no locking.
 */
public final class SeamView {
	private static final BlockState AIR = net.minecraft.world.level.block.Blocks.AIR.defaultBlockState();

	final BodySpec body;
	final CubeFace viewer;
	private final FaceTransform[] maps = new FaceTransform[6];
	private final int minX, minY, minZ, maxX, maxY, maxZ;
	/** Where the viewer's map has the body's middle; and how the maps are laid out (asked for at each lookup, of a thread's own, it was a third of building a section at an edge). */
	private final int originX, originY, originZ;
	private final PlotLayout.Geometry geometry = Universe.layout().geometry();
	/** Copies of other faces' sections, keyed by section position in the owning face's own map. */
	private final Long2ObjectOpenHashMap<Blocks> foreign = new Long2ObjectOpenHashMap<>();

	/**
	 * A copy of one section's blocks, as the section builder in use makes them (the game's own
	 * {@code SectionCopy}, or Sodium's cloned sections).
	 */
	@FunctionalInterface
	public interface Blocks {
		BlockState getBlockState(BlockPos pos);
	}

	private final Vector3i cell = new Vector3i();

	/** Output of {@link #resolve}: which face's map the position was given in, which face owns the cell, and where that face stores it. */
	CubeFace askedIn;
	CubeFace owner;
	final BlockPos.MutableBlockPos ownerPos = new BlockPos.MutableBlockPos();

	SeamView(BodySpec body, CubeFace viewer, int sectionX, int sectionY, int sectionZ) {
		this.body = body;
		this.viewer = viewer;

		for (CubeFace face : CubeFace.ALL) {
			maps[face.ordinal()] = body.faceTransform(face);
		}

		originX = maps[viewer.ordinal()].originX();
		originY = maps[viewer.ordinal()].originY();
		originZ = maps[viewer.ordinal()].originZ();
		// The game's snapshot covers the section and one section all round it.
		minX = (sectionX - 1) << 4;
		minY = (sectionY - 1) << 4;
		minZ = (sectionZ - 1) << 4;
		maxX = ((sectionX + 2) << 4) - 1;
		maxY = ((sectionY + 2) << 4) - 1;
		maxZ = ((sectionZ + 2) << 4) - 1;
	}

	FaceTransform map(CubeFace face) {
		return maps[face.ordinal()];
	}

	void addForeign(long sectionNode, Blocks copy) {
		foreign.put(sectionNode, copy);
	}

	boolean hasForeign() {
		return !foreign.isEmpty();
	}

	/** Whether a position (in the viewer's map) is inside the game's own snapshot. */
	boolean inSnapshot(int x, int y, int z) {
		return x >= minX && x <= maxX && y >= minY && y <= maxY && z >= minZ && z <= maxZ;
	}

	/** Whether a cell, given in the viewer's map, lies on a boundary: as far out to a side as it is up, by cells' middles. */
	boolean isOnBoundary(BlockPos pos) {
		return inSnapshot(pos.getX(), pos.getY(), pos.getZ())
				&& 2 * (pos.getY() - originY) + 1 == Math.max(Math.abs(2 * (pos.getX() - originX) + 1), Math.abs(2 * (pos.getZ() - originZ) + 1));
	}

	/**
	 * Works out which face owns the cell at a position given in any of this body's face maps, and
	 * where that face stores it; the answer goes into {@link #owner} and {@link #ownerPos}.
	 *
	 * @return false if the position is not in one of this body's face maps
	 */
	boolean resolve(int x, int y, int z) {
		if (inSnapshot(x, y, z)) {
			// Most are here, of the viewer's own map, and clearly its own: higher up than they are far out (by cells' middles).
			int up = 2 * (y - originY) + 1;

			if (up > Math.abs(2 * (x - originX) + 1) && up > Math.abs(2 * (z - originZ) + 1)) {
				askedIn = owner = viewer;
				ownerPos.set(x, y, z);
				return true;
			}
		}

		if (geometry.bodyIndexAt(x, z) != body.number()) {
			return false;
		}

		CubeFace face = geometry.faceAt(x);
		askedIn = face;
		FaceTransform here = maps[face.ordinal()];
		face.localToBody().applyCell(x - here.originX(), y - here.originY(), z - here.originZ(), cell);
		CubeFace ownedBy = CubeFace.ownerOfCell(cell.x, cell.y, cell.z);
		owner = ownedBy;

		if (ownedBy == face) {
			ownerPos.set(x, y, z);
		} else {
			FaceTransform there = maps[ownedBy.ordinal()];
			ownedBy.bodyToLocal().applyCell(cell.x, cell.y, cell.z, cell);
			ownerPos.set(cell.x + there.originX(), cell.y + there.originY(), cell.z + there.originZ());
		}

		return true;
	}

	/**
	 * Stands for a section of another face whose chunk the client has not been sent (it is sent only so
	 * far round the player, which at a short render distance is less than the sections built near an
	 * edge reach): see {@link #guess}.
	 */
	static final Blocks UNSENT = pos -> AIR;

	/**
	 * The block another face stores at a position in its own map; air if that part was not copied, and
	 * if its chunk has not been sent, a {@link #guess}.
	 */
	BlockState foreignState(BlockPos pos) {
		Blocks copy = foreignAt(pos);
		return copy == null ? AIR : copy == UNSENT ? guess(pos) : copy.getBlockState(pos);
	}

	/** Whether the block another face stores at a position in its own map is really known (its chunk has been sent), so it may be built. */
	boolean known(BlockPos pos) {
		return foreignAt(pos) != UNSENT;
	}

	private static final BlockState WATER = net.minecraft.world.level.block.Blocks.WATER.defaultBlockState(),
			LAVA = net.minecraft.world.level.block.Blocks.LAVA.defaultBlockState();

	/**
	 * What a cell whose chunk has not been sent is taken to be by the cells round it: below its face's sea
	 * level, the sea's water (or lava), so the water next to it, where the two faces' seas meet, has no
	 * surface there (it would stand through the sea as a sheet of water); otherwise air. It is never built
	 * itself.
	 */
	private BlockState guess(BlockPos pos) {
		PlanetTerrain terrain = PlanetTerrain.of(body);

		if (!terrain.hasSeas() || pos.getY() - maps[Universe.layout().geometry().faceAt(pos.getX()).ordinal()].originY() >= body.halfWidth() + PlanetTerrain.SEA_LEVEL_OFFSET) {
			return AIR;
		}

		return terrain.seasAreLava() ? LAVA : WATER;
	}

	/** The copy of another face's section holding a position in that face's own map, if it was copied. */
	Blocks foreignAt(BlockPos pos) {
		return foreign.get(SectionPos.asLong(pos.getX() >> 4, pos.getY() >> 4, pos.getZ() >> 4));
	}
}
