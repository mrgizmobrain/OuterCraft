package dev.outercraft.client.render.seam;

import it.unimi.dsi.fastutil.longs.Long2ObjectOpenHashMap;
import org.joml.Vector3i;

import net.minecraft.core.BlockPos;
import net.minecraft.core.SectionPos;
import net.minecraft.world.level.block.state.BlockState;

import dev.outercraft.math.CubeFace;
import dev.outercraft.math.FaceTransform;
import dev.outercraft.universe.BodySpec;
import dev.outercraft.universe.PlotLayout;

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

	/** Output of {@link #resolve}: which face owns the cell, and where that face stores it. */
	CubeFace owner;
	final BlockPos.MutableBlockPos ownerPos = new BlockPos.MutableBlockPos();

	SeamView(BodySpec body, CubeFace viewer, int sectionX, int sectionY, int sectionZ) {
		this.body = body;
		this.viewer = viewer;

		for (CubeFace face : CubeFace.values()) {
			maps[face.ordinal()] = body.faceTransform(face);
		}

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

	/**
	 * Works out which face owns the cell at a position given in any of this body's face maps, and
	 * where that face stores it; the answer goes into {@link #owner} and {@link #ownerPos}.
	 *
	 * @return false if the position is not in one of this body's face maps
	 */
	boolean resolve(int x, int y, int z) {
		if (PlotLayout.bodyIndexAt(x, z) != body.index()) {
			return false;
		}

		CubeFace face = PlotLayout.faceAt(x);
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

	/** The block another face stores at a position in its own map; air if that part was not copied. */
	BlockState foreignState(BlockPos pos) {
		Blocks copy = foreignAt(pos);
		return copy == null ? AIR : copy.getBlockState(pos);
	}

	/** The copy of another face's section holding a position in that face's own map, if it was copied. */
	Blocks foreignAt(BlockPos pos) {
		return foreign.get(SectionPos.asLong(pos.getX() >> 4, pos.getY() >> 4, pos.getZ() >> 4));
	}
}
