package dev.outercraft.client.compat.sodium;

import org.jspecify.annotations.Nullable;

import net.caffeinemc.mods.sodium.client.model.quad.properties.ModelQuadFacing;
import net.caffeinemc.mods.sodium.client.render.chunk.vertex.format.ChunkVertexEncoder;
import net.minecraft.core.Direction;

import dev.outercraft.client.render.seam.SeamCells;
import dev.outercraft.math.Rot90;

/**
 * A neighboring face's fluid is built by Sodium where that face stores it (so it flows and levels as
 * it does there), and its quads are then turned about that cell's center and moved to the cell it
 * really occupies in the section being built. Set around one fluid build on a worker thread.
 */
public final class FluidTurn {
	private static final ThreadLocal<@Nullable FluidTurn> CURRENT = new ThreadLocal<>();

	private final Rot90 turn;
	/** Where the underside of the fluid's surface goes: with the solid blocks (see SeamMeshing.DEEP). */
	public final net.caffeinemc.mods.sodium.client.render.chunk.compile.buffers.ChunkModelBuilder solid;
	/** Set while an underside is being written again into {@link #solid}. */
	public boolean redirecting;
	private final float fromX, fromY, fromZ, toX, toY, toZ;

	private FluidTurn(Rot90 turn, int fromX, int fromY, int fromZ, int toX, int toY, int toZ, net.caffeinemc.mods.sodium.client.render.chunk.compile.buffers.ChunkModelBuilder solid) {
		this.turn = turn;
		this.solid = solid;
		this.fromX = fromX + 0.5f;
		this.fromY = fromY + 0.5f;
		this.fromZ = fromZ + 0.5f;
		this.toX = toX + 0.5f;
		this.toY = toY + 0.5f;
		this.toZ = toZ + 0.5f;
	}

	/** Quads written until {@link #end} are turned from the cell at {@code from} (section-local) to the one at {@code to}. */
	public static void begin(Rot90 turn, int fromX, int fromY, int fromZ, int toX, int toY, int toZ, net.caffeinemc.mods.sodium.client.render.chunk.compile.buffers.ChunkModelBuilder solid) {
		CURRENT.set(new FluidTurn(turn, fromX, fromY, fromZ, toX, toY, toZ, solid));
	}

	public static void end() {
		CURRENT.remove();
	}

	public static @Nullable FluidTurn current() {
		return CURRENT.get();
	}

	public void apply(ChunkVertexEncoder.Vertex[] vertices, boolean underside) {
		for (ChunkVertexEncoder.Vertex v : vertices) {
			// The underside of its surface, seen from this face's sea at the edge: the deep's dark blue (see SeamMeshing.DEEP).
			if (underside) {
				v.color = net.minecraft.util.ARGB.multiply(v.color, dev.outercraft.client.render.seam.SeamMeshing.DEEP);
			}

			double x = v.x - fromX, y = v.y - fromY, z = v.z - fromZ;
			v.x = (float) turn.applyX(x, y, z) + toX;
			v.y = (float) turn.applyY(x, y, z) + toY;
			v.z = (float) turn.applyZ(x, y, z) + toZ;
		}
	}

	/** Which way a quad faces once turned (Sodium sorts quads by it to skip those facing away). */
	public ModelQuadFacing facing(ModelQuadFacing facing) {
		Direction side = switch (facing) {
			case POS_X -> Direction.EAST;
			case NEG_X -> Direction.WEST;
			case POS_Y -> Direction.UP;
			case NEG_Y -> Direction.DOWN;
			case POS_Z -> Direction.SOUTH;
			case NEG_Z -> Direction.NORTH;
			default -> null;
		};
		return side == null ? facing : ModelQuadFacing.fromDirection(SeamCells.turn(turn, side));
	}
}
