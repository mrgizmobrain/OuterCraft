package dev.outercraft.client.render.seam;

import java.util.ArrayList;
import java.util.List;
import java.util.function.UnaryOperator;

import org.jspecify.annotations.Nullable;

import net.minecraft.client.renderer.block.dispatch.BlockStateModel;
import net.minecraft.client.renderer.block.dispatch.BlockStateModelPart;
import net.minecraft.client.resources.model.geometry.BakedQuad;
import net.minecraft.client.resources.model.sprite.Material;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.util.RandomSource;
import net.minecraft.world.level.BlockGetter;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.HalfTransparentBlock;
import net.minecraft.world.level.block.RenderShape;
import net.minecraft.world.level.block.state.BlockState;

import dev.outercraft.math.CubeFace;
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

	/**
	 * Whether a cell of the viewer's map lies on a boundary. Its light is then taken to be that of the cell below it, which is the one beside it on the
	 * other face (where that has any): so the ground of both faces comes to the same light at the edge between them. By the light of the cell itself, which is
	 * between the two, each came to its own, and there was a line along the edge wherever a lamp was near (found on 2026-12-26).
	 */
	public static boolean isOnBoundary(SeamView view, BlockPos pos) {
		return view.isOnBoundary(pos);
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
		CubeFace owner = view.owner;
		BlockPos source = view.ownerPos.immutable(), here = at.immutable();
		// What is beside it, in its own face's directions, looked up where it is drawn.
		SeamMeshing.Beside beside = toward -> slice.getBlockState(here.relative(turn(turn, toward)));
		// Which of its sides are hidden, worked out in its own face's directions (see TurnedPart).
		Shows shows = side -> {
			BlockPos next = here.relative(turn(turn, side));

			// Its own face's block there is turned just as it is: compared as that face has them.
			if (view.resolve(next.getX(), next.getY(), next.getZ()) && view.owner == owner) {
				return Block.shouldRenderFace(state, view.foreignState(view.ownerPos), side);
			}

			// Another face's (turned another way): only a whole solid block hides it, whichever way it faces, or ice another block of ice.
			BlockState other = slice.getBlockState(next);
			return !other.isSolidRender() && !(state.getBlock() instanceof HalfTransparentBlock && other.is(state.getBlock()));
		};
		Turning turning = new Turning(turn, shows);
		return new PartsModel(model, part -> turning.apply(new EdgePart(part, source, state, beside)));
	}

	/** Whether a side of another face's block shows, by the side as its own face has it. */
	@FunctionalInterface
	private interface Shows {
		boolean side(Direction side);
	}

	private static final BlockState AIR = Blocks.AIR.defaultBlockState();

	/**
	 * After {@link #resolve}, for a cell another face owns: its block as the section's snapshot answers for
	 * it. Looked up from the viewer's map, a block shaped differently on different sides (a slab, stairs, a
	 * snow layer) is answered as air: it is turned, so its sides cannot be compared with the viewer's
	 * blocks' (which would hide the side of a block beside it against the wrong side of it), and the blocks
	 * beside it keep their sides. Those holding water are kept, as water's surface goes by them; looked up
	 * in its own face's map (as water is, where it is built), it is as it is.
	 */
	public static BlockState seenFromViewer(SeamView view, BlockState state) {
		return view.askedIn == view.viewer && state.canOcclude() && !state.isSolidRender() && state.getFluidState().isEmpty() ? AIR : state;
	}

	/**
	 * For a block of the viewer's own lying exactly on an edge, its model with the sides that face the
	 * neighboring face's sky drawn as its top (see {@link SeamMeshing#edgeTopTurn}); null for any other block.
	 */
	public static @Nullable BlockStateModel edgeModel(BlockPos pos, BlockState state, BlockStateModel model, BlockGetter slice) {
		if (!SeamMeshing.isGround(state) || state.hasBlockEntity() || state.getRenderShape() != RenderShape.MODEL || !SeamMeshing.isOnEdge(pos)) {
			return null;
		}

		BlockPos at = pos.immutable();
		SeamMeshing.Beside beside = toward -> slice.getBlockState(at.relative(toward));
		return new PartsModel(model, part -> new EdgePart(part, at, state, beside));
	}

	/** A model whose parts are each wrapped. */
	private record PartsModel(BlockStateModel model, UnaryOperator<BlockStateModelPart> wrap) implements BlockStateModel {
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

	/**
	 * Wraps parts so they are turned by one turn; which of the part's sides show is worked out once per
	 * block, in its own face's directions.
	 */
	private static final class Turning implements UnaryOperator<BlockStateModelPart> {
		final Rot90 turn;
		private final Shows shows;
		/** Per side (its own face's), bit 0 if worked out yet, bit 1 if it shows. */
		private final byte[] known = new byte[6];

		Turning(Rot90 turn, Shows shows) {
			this.turn = turn;
			this.shows = shows;
		}

		boolean shows(Direction side) {
			int at = side.ordinal();

			if (known[at] == 0) {
				known[at] = (byte) (shows.side(side) ? 3 : 1);
			}

			return known[at] == 3;
		}

		@Override
		public BlockStateModelPart apply(BlockStateModelPart part) {
			return new TurnedPart(part, this);
		}
	}

	/** A part of another face's block, already turned into place, with its edge sides already seen to in its own face's terms. */
	public interface Turned {
	}

	/**
	 * A part turned into place. The section builder would hide its sides by comparing it with its
	 * neighbors in the viewer's directions, which are not its own (a stone's side beside a snow layer
	 * was compared with the snow's bottom, and hidden, found on 2026-12-02); so every side it keeps is
	 * handed over as never hidden, after being compared in its own face's directions here.
	 */
	private record TurnedPart(BlockStateModelPart part, Turning turning) implements BlockStateModelPart, Turned {
		@Override
		public List<BakedQuad> getQuads(@Nullable Direction direction) {
			if (direction != null) {
				return List.of();
			}

			List<BakedQuad> out = new ArrayList<>();
			add(part.getQuads(null), out);

			for (Direction side : Direction.values()) {
				List<BakedQuad> quads = part.getQuads(side);

				if (!quads.isEmpty() && turning.shows(side)) {
					add(quads, out);
				}
			}

			SeamMeshing.foreignQuadsBuilt.add(out.size());
			return out;
		}

		private void add(List<BakedQuad> quads, List<BakedQuad> out) {
			for (BakedQuad quad : quads) {
				out.add(SeamMeshing.turnedKeepingShade(quad, turning.turn));
			}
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
