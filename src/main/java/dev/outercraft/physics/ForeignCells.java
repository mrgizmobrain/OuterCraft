package dev.outercraft.physics;

import org.joml.Vector3d;
import org.joml.Vector3i;
import org.jspecify.annotations.Nullable;

import net.minecraft.core.BlockPos;
import net.minecraft.util.Mth;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.InsideBlockEffectApplier;
import net.minecraft.world.level.BlockGetter;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.BaseFireBlock;
import net.minecraft.world.level.block.WebBlock;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.chunk.LevelChunk;
import net.minecraft.world.level.material.FluidState;
import net.minecraft.world.level.material.Fluids;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;

import dev.outercraft.math.CubeFace;
import dev.outercraft.math.FaceTransform;
import dev.outercraft.universe.BodySpec;
import dev.outercraft.universe.Universe;
import dev.outercraft.universe.UniverseDimension;

/**
 * What of a neighboring face's cells something is in that is past the boundary with it but still in its own face's map: water to swim in,
 * lava and fire to burn in, webs to be caught in. In its own map there is nothing there, so underground, where one keeps one's
 * gravity past the boundary, a lake of lava was as air. And what they walk on there, for how that sounds.
 */
public final class ForeignCells {
	private ForeignCells() {
	}

	/** Whether any cell a box touches may be another face's: cheap, asked for everything that moves. */
	public static boolean near(Level level, AABB box) {
		if (!UniverseDimension.is(level)) {
			return false;
		}

		Vec3 middle = box.getCenter();
		BodySpec body = Universe.layout().bodyAt(Mth.floor(middle.x), Mth.floor(middle.z));

		if (body == null) {
			return false;
		}

		FaceTransform map = body.faceTransform(body.geometry().faceAt(Mth.floor(middle.x)));
		double height = box.minY - map.originY();
		double along = Math.max(Math.max(Math.abs(box.minX - map.originX()), Math.abs(box.maxX - map.originX())), Math.max(Math.abs(box.minZ - map.originZ()), Math.abs(box.maxZ - map.originZ())));
		return along > height - 1 && level.getChunkSource().getChunkNow(Mth.floor(box.minX) >> 4, Mth.floor(box.minZ) >> 4) != null
				&& level.getChunkSource().getChunkNow(Mth.floor(box.maxX) >> 4, Mth.floor(box.maxZ) >> 4) != null;
	}

	/** Where a cell of a face's map is kept if that map cannot hold it: in its owner's. Null if it can, or is no face's. */
	public static @Nullable BlockPos kept(int x, int y, int z) {
		BodySpec body = Universe.layout().bodyAt(x, z);

		if (body == null) {
			return null;
		}

		FaceTransform map = body.faceTransform(body.geometry().faceAt(x));

		if (map.holdsPlotCell(x, y, z)) {
			return null;
		}

		Vector3i cell = map.plotCellToBody(x, y, z, new Vector3i());
		body.faceTransform(CubeFace.ownerOfCell(cell.x, cell.y, cell.z)).bodyCellToPlot(cell.x, cell.y, cell.z, cell);
		return new BlockPos(cell.x, cell.y, cell.z);
	}

	private static @Nullable BlockState state(Level level, BlockPos kept) {
		LevelChunk chunk = level.isOutsideBuildHeight(kept) ? null : level.getChunkSource().getChunkNow(kept.getX() >> 4, kept.getZ() >> 4);
		return chunk == null ? null : chunk.getBlockState(kept);
	}

	/** What is in a cell: what this map has there, or if that is nothing and it is kept in another's, what that has. */
	public static BlockState state(Level level, BlockPos pos, BlockState own) {
		BlockPos kept = own.isAir() && UniverseDimension.is(level) ? kept(pos.getX(), pos.getY(), pos.getZ()) : null;
		BlockState state = kept == null ? null : state(level, kept);
		return state == null ? own : state;
	}

	/** The fluid in a cell of this map that is kept in another's. */
	public static FluidState fluid(BlockGetter getter, BlockPos pos) {
		BlockPos kept = getter instanceof Level level && UniverseDimension.is(level) ? kept(pos.getX(), pos.getY(), pos.getZ()) : null;
		BlockState state = kept == null ? null : state((Level) getter, kept);
		return state == null ? Fluids.EMPTY.defaultFluidState() : state.getFluidState();
	}

	/** Which way the fluid in a cell kept in another map flows, by this one's axes. */
	public static Vec3 flow(BlockGetter getter, FluidState fluid, BlockPos pos, BlockPos kept) {
		Vec3 flow = fluid.getFlow(getter, kept);

		if (flow.lengthSqr() == 0) {
			return flow;
		}

		BodySpec body = Universe.layout().bodyAt(pos.getX(), pos.getZ());
		FaceTransform here = body.faceTransform(body.geometry().faceAt(pos.getX())), there = body.faceTransform(body.geometry().faceAt(kept.getX()));
		Vector3d turned = there.rotationTo(here).apply(new Vector3d(flow.x, flow.y, flow.z), new Vector3d());
		return new Vec3(turned.x, turned.y, turned.z);
	}

	/** What lava, water, fire and webs of another face's cells do to something in them. */
	public static void inside(Level level, Entity entity, InsideBlockEffectApplier effects) {
		AABB box = entity.getBoundingBox().deflate(1e-5);

		if (!near(level, box)) {
			return;
		}

		for (BlockPos pos : BlockPos.betweenClosed(BlockPos.containing(box.getMinPosition()), BlockPos.containing(box.getMaxPosition()))) {
			BlockPos kept = kept(pos.getX(), pos.getY(), pos.getZ());
			BlockState state = kept == null ? null : state(level, kept);

			if (state == null || state.isAir() || !entity.isAlive()) {
				continue;
			}

			if (state.getBlock() instanceof BaseFireBlock || state.getBlock() instanceof WebBlock) {
				state.entityInside(level, kept, entity, effects, true);
			}

			if (!state.getFluidState().isEmpty()) {
				state.getFluidState().entityInside(level, kept, entity, effects);
			}
		}
	}
}
