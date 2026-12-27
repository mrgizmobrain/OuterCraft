package dev.outercraft.physics;

import java.util.List;

import org.joml.Vector3d;
import org.jspecify.annotations.Nullable;

import net.minecraft.core.BlockPos;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.chunk.LevelChunk;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.shapes.Shapes;
import net.minecraft.world.phys.shapes.VoxelShape;

import dev.outercraft.math.CubeFace;
import dev.outercraft.math.FaceTransform;
import dev.outercraft.universe.BodySpec;
import dev.outercraft.universe.Universe;

/**
 * Lets entities bump into the blocks of neighboring planet faces.
 *
 * <p>Near a cube edge, some of the solid ground physically next to an entity is stored in another
 * face's map. This looks those blocks up, turns their collision boxes into the entity's own plot
 * coordinates and hands them to vanilla's collision code. Faces differ by quarter turns, so the
 * boxes stay axis-aligned and vanilla needs no other changes.
 */
public final class CrossFrameCollision {
	/** What may be in the way of something within a box instead, for who goes about otherwise; null for all else. */
	public interface Flat {
		@Nullable List<VoxelShape> blocks(@Nullable Entity entity, AABB box);
	}

	/** Set by the client: the player who has planets drawn as balls (Phase 10). */
	public static volatile Flat flat = (entity, box) -> null;

	private CrossFrameCollision() {
	}

	/** Appends the collision boxes of other faces' blocks that overlap {@code box}. Never loads chunks. */
	public static void collect(Level level, Universe universe, AABB box, List<VoxelShape> out) {
		int blockX = (int) Math.floor((box.minX + box.maxX) / 2), blockZ = (int) Math.floor((box.minZ + box.maxZ) / 2);
		BodySpec body = universe.bodyAt(blockX, blockZ);

		if (body == null) {
			return;
		}

		CubeFace hereFace = body.geometry().faceAt(blockX);
		FaceTransform here = body.faceTransform(hereFace);
		Vector3d center = here.plotToBody(new Vector3d((box.minX + box.maxX) / 2, (box.minY + box.maxY) / 2, (box.minZ + box.maxZ) / 2), new Vector3d());

		// Deep inside this face's own pyramid nothing foreign can be near: the common case, kept cheap.
		double reach = Math.max(box.getXsize(), Math.max(box.getYsize(), box.getZsize())) + 1.5;
		double alongHere = Math.abs(center.get(hereFace.axis()));
		double alongOthers = Math.max(Math.abs(center.get((hereFace.axis() + 1) % 3)), Math.abs(center.get((hereFace.axis() + 2) % 3)));

		if (alongHere - alongOthers > reach) {
			return;
		}

		Vector3d a = new Vector3d(), b = new Vector3d();
		BlockPos.MutableBlockPos pos = new BlockPos.MutableBlockPos();

		for (CubeFace face : CubeFace.ALL) {
			if (face == hereFace || face == hereFace.opposite()) {
				continue;
			}

			FaceTransform there = body.faceTransform(face);
			here.plotToPlot(there, a.set(box.minX, box.minY, box.minZ), a);
			here.plotToPlot(there, b.set(box.maxX, box.maxY, box.maxZ), b);
			int minX = (int) Math.floor(Math.min(a.x, b.x) - 1e-7), maxX = (int) Math.floor(Math.max(a.x, b.x) + 1e-7);
			int minY = Math.max((int) Math.floor(Math.min(a.y, b.y) - 1e-7), level.getMinY());
			int maxY = Math.min((int) Math.floor(Math.max(a.y, b.y) + 1e-7), level.getMaxY());
			int minZ = (int) Math.floor(Math.min(a.z, b.z) - 1e-7), maxZ = (int) Math.floor(Math.max(a.z, b.z) + 1e-7);
			LevelChunk chunk = null;

			for (int x = minX; x <= maxX; x++) {
				for (int z = minZ; z <= maxZ; z++) {
					for (int y = minY; y <= maxY; y++) {
						if (!there.ownsPlotCell(x, y, z)) {
							continue;
						}

						if (chunk == null || chunk.getPos().x() != x >> 4 || chunk.getPos().z() != z >> 4) {
							chunk = level.getChunkSource().getChunkNow(x >> 4, z >> 4);

							if (chunk == null) {
								break;
							}
						}

						BlockState state = chunk.getBlockState(pos.set(x, y, z));

						if (state.isAir()) {
							continue;
						}

						VoxelShape shape = state.getCollisionShape(level, pos);

						for (AABB part : shape.toAabbs()) {
							there.plotToPlot(here, a.set(part.minX + x, part.minY + y, part.minZ + z), a);
							there.plotToPlot(here, b.set(part.maxX + x, part.maxY + y, part.maxZ + z), b);
							out.add(Shapes.create(Math.min(a.x, b.x), Math.min(a.y, b.y), Math.min(a.z, b.z), Math.max(a.x, b.x), Math.max(a.y, b.y), Math.max(a.z, b.z)));
						}
					}
				}
			}
		}
	}
}
