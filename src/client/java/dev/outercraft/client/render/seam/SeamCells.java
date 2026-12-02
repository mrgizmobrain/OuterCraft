package dev.outercraft.client.render.seam;

import java.util.ArrayList;
import java.util.List;

import org.jspecify.annotations.Nullable;

import net.minecraft.client.renderer.block.dispatch.BlockStateModel;
import net.minecraft.client.renderer.block.dispatch.BlockStateModelPart;
import net.minecraft.client.resources.model.geometry.BakedQuad;
import net.minecraft.client.resources.model.sprite.Material;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.util.RandomSource;
import net.minecraft.world.level.BlockGetter;
import net.minecraft.world.level.block.RenderShape;
import net.minecraft.world.level.block.state.BlockState;

import dev.outercraft.math.Rot90;

/**
 * The seam lookups and model turning for section builders other than the game's own (Sodium's),
 * which build every cell where it is shown and ask their own block snapshot about its neighbors.
 * There a neighboring face's block is built at the cell it occupies in the viewer's map, from its
 * model turned into place, and culled, shaded and lit against the snapshot, which answers from the
 * face that owns each cell.
 */
public final class SeamCells {
	private SeamCells() {
	}

	/** Works out which face owns a cell given in any of the view's body's face maps; false if it is in none of them. */
	public static boolean resolve(SeamView view, int x, int y, int z) {
		return view.resolve(x, y, z);
	}

	/** After {@link #resolve}: whether the viewer's face owns the cell. */
	public static boolean ownedHere(SeamView view) {
		return view.owner == view.viewer;
	}

	/** After {@link #resolve}: where the owning face stores the cell. Overwritten by the next lookup. */
	public static BlockPos ownerPos(SeamView view) {
		return view.ownerPos;
	}

	/** After {@link #resolve}, for a cell another face owns: its block. */
	public static BlockState foreignState(SeamView view) {
		return view.foreignState(view.ownerPos);
	}

	/** After {@link #resolve}, for a cell another face owns: whether its block is really known (its chunk has been sent), so it may be built. */
	public static boolean known(SeamView view) {
		return view.known(view.ownerPos);
	}

	/** Whether the cell at a position of the viewer's map belongs to another face (after which see {@link #foreignState}). */
	public static boolean foreign(SeamView view, int x, int y, int z) {
		return view.resolve(x, y, z) && view.owner != view.viewer;
	}

	/** After {@link #resolve}, for a cell another face owns: the turn from that face's map into the viewer's. */
	public static Rot90 foreignTurn(SeamView view) {
		return SeamMeshing.turn(view.owner, view.viewer);
	}

	/** Which way a side points once turned. */
	public static Direction turn(Rot90 turn, Direction side) {
		return SeamMeshing.turnDirection(turn, side);
	}

	/**
	 * After {@link #foreign}: the owning face's model of its block, turned from that face's map into the
	 * viewer's; if the block lies exactly on the edge, its side facing the viewer's sky is drawn as its top.
	 */
	public static BlockStateModel foreignModel(SeamView view, BlockState state, BlockStateModel model, BlockGetter slice, BlockPos at) {
		SeamMeshing.foreignBlocksBuilt.increment();
		Rot90 turn = foreignTurn(view);
		Turning turning = new Turning(turn);
		BlockPos source = view.ownerPos.immutable(), here = at.immutable();
		// What is beside it, in its own face's directions, looked up where it is drawn.
		SeamMeshing.Beside beside = toward -> slice.getBlockState(here.relative(turn(turn, toward))).isSolidRender();
		return new PartsModel(model, part -> turning.apply(new EdgePart(part, source, state, beside)));
	}

	/**
	 * For a block of the viewer's own lying exactly on an edge, its model with the sides that face the
	 * neighboring face's sky drawn as its top (see {@link SeamMeshing#edgeTopTurn}); null for any other block.
	 */
	public static @Nullable BlockStateModel edgeModel(BlockPos pos, BlockState state, BlockStateModel model, BlockGetter slice) {
		if (!state.isSolidRender() || state.hasBlockEntity() || state.getRenderShape() != RenderShape.MODEL || !SeamMeshing.isOnEdge(pos)) {
			return null;
		}

		BlockPos at = pos.immutable();
		SeamMeshing.Beside beside = toward -> slice.getBlockState(at.relative(toward)).isSolidRender();
		return new PartsModel(model, part -> new EdgePart(part, at, state, beside));
	}

	/** A model whose parts are each wrapped. */
	private record PartsModel(BlockStateModel model, java.util.function.UnaryOperator<BlockStateModelPart> wrap) implements BlockStateModel {
		@Override
		public void collectParts(RandomSource random, List<BlockStateModelPart> output) {
			int from = output.size();
			model.collectParts(random, output);

			for (int i = from; i < output.size(); i++) {
				output.set(i, wrap.apply(output.get(i)));
			}
		}

		@Override
		public Material.Baked particleMaterial() {
			return model.particleMaterial();
		}

		@Override
		public int materialFlags() {
			return model.materialFlags();
		}
	}

	/** Wraps parts so they are turned by one turn, knowing which of the part's sides each side of the turned part comes from. */
	private record Turning(Rot90 turn, Direction[] from) implements java.util.function.UnaryOperator<BlockStateModelPart> {
		Turning(Rot90 turn) {
			this(turn, new Direction[6]);

			for (Direction side : Direction.values()) {
				from[SeamMeshing.turnDirection(turn, side).ordinal()] = side;
			}
		}

		@Override
		public BlockStateModelPart apply(BlockStateModelPart part) {
			return new TurnedPart(part, this);
		}
	}

	/** A part of another face's block, already turned into place, with its edge sides already seen to in its own face's terms. */
	public interface Turned {
	}

	private record TurnedPart(BlockStateModelPart part, Turning turning) implements BlockStateModelPart, Turned {
		@Override
		public List<BakedQuad> getQuads(@Nullable Direction direction) {
			List<BakedQuad> quads = part.getQuads(direction == null ? null : turning.from[direction.ordinal()]);

			if (quads.isEmpty()) {
				return quads;
			}

			List<BakedQuad> out = new ArrayList<>(quads.size());

			for (BakedQuad quad : quads) {
				out.add(SeamMeshing.turnedKeepingShade(quad, turning.turn));
			}

			SeamMeshing.foreignQuadsBuilt.add(out.size());
			return out;
		}

		@Override
		public boolean useAmbientOcclusion() {
			return part.useAmbientOcclusion();
		}

		@Override
		public Material.Baked particleMaterial() {
			return part.particleMaterial();
		}

		@Override
		public int materialFlags() {
			return part.materialFlags();
		}
	}

	private record EdgePart(BlockStateModelPart part, BlockPos pos, BlockState state, SeamMeshing.Beside beside) implements BlockStateModelPart {
		@Override
		public List<BakedQuad> getQuads(@Nullable Direction direction) {
			Rot90 turn = direction == null ? null : SeamMeshing.edgeTopTurn(pos, direction, state, beside);
			return turn == null ? part.getQuads(direction) : SeamMeshing.edgeTops(part.getQuads(Direction.UP), turn);
		}

		@Override
		public boolean useAmbientOcclusion() {
			return part.useAmbientOcclusion();
		}

		@Override
		public Material.Baked particleMaterial() {
			return part.particleMaterial();
		}

		@Override
		public int materialFlags() {
			return part.materialFlags();
		}
	}
}
