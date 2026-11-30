package dev.outercraft.client.render.seam;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

import com.mojang.blaze3d.vertex.VertexConsumer;
import org.joml.Vector3f;
import org.joml.Vector3i;
import org.jspecify.annotations.Nullable;

import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.renderer.block.BlockQuadOutput;
import net.minecraft.client.renderer.block.BlockStateModelSet;
import net.minecraft.client.renderer.block.FluidRenderer;
import net.minecraft.client.renderer.block.ModelBlockRenderer;
import net.minecraft.client.renderer.chunk.RenderSectionRegion;
import net.minecraft.client.renderer.chunk.VisGraph;
import net.minecraft.client.resources.model.geometry.BakedQuad;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.SectionPos;
import net.minecraft.world.level.block.RenderShape;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.chunk.LevelChunk;
import net.minecraft.world.level.material.FluidState;

import dev.outercraft.math.CubeFace;
import dev.outercraft.math.FaceTransform;
import dev.outercraft.math.Rot90;
import dev.outercraft.universe.BodySpec;
import dev.outercraft.universe.PlotLayout;
import dev.outercraft.universe.Universe;
import dev.outercraft.universe.UniverseDimension;

/**
 * Builds neighboring planet faces into the game's own terrain.
 *
 * <p>Each face is stored as its own map, but near an edge a face's map has, beside its own blocks,
 * empty space where the neighboring face's blocks physically are. When the game builds the mesh of
 * such a section, the neighboring face's blocks are built into it too, turned into place. From then
 * on they are ordinary terrain to the game: uploaded to the graphics card once, culled with
 * everything else, and lit, shaded and hidden behind other blocks the normal way. Seam faces that can
 * never be seen (where one face's blocks press against another's underground) are left out, because
 * the game now sees the solid neighbor that is really there.
 *
 * <p>The same place also makes blocks lying exactly on an edge look right from both faces: such a
 * block's side that faces the neighboring face's sky is part of that face's ground, so it is drawn
 * with the block's top instead of its side.
 */
public final class SeamMeshing {
	/** For this long after crossing an edge, the sections right around the player are built at once rather than in the background. */
	private static final long BUILD_AT_ONCE_NANOS = 1_500_000_000L;

	private static volatile long lastCrossingNanos = Long.MIN_VALUE / 2;

	// For tests and debugging: time spent copying neighboring faces' blocks for section builds; sections
	// built at once after a crossing and the time that took; neighboring-face blocks and quads built so far.
	public static final java.util.concurrent.atomic.AtomicLong viewNanos = new java.util.concurrent.atomic.AtomicLong();
	public static final java.util.concurrent.atomic.AtomicLong buildAtOnceNanos = new java.util.concurrent.atomic.AtomicLong(), builtAtOnce = new java.util.concurrent.atomic.AtomicLong();
	public static final java.util.concurrent.atomic.LongAdder foreignBlocksBuilt = new java.util.concurrent.atomic.LongAdder(), foreignQuadsBuilt = new java.util.concurrent.atomic.LongAdder();

	/** Quarter-turns from one face's map to another's, by face ordinals: [from][to]. */
	private static final Rot90[][] TURNS = new Rot90[6][6];

	static {
		for (CubeFace from : CubeFace.values()) {
			for (CubeFace to : CubeFace.values()) {
				TURNS[from.ordinal()][to.ordinal()] = from.localToBody().then(to.bodyToLocal());
			}
		}
	}

	private SeamMeshing() {
	}

	/** The quarter-turn from one face's map to another's. */
	static Rot90 turn(CubeFace from, CubeFace to) {
		return TURNS[from.ordinal()][to.ordinal()];
	}

	/** The player has just changed face. */
	public static void onCrossing() {
		lastCrossingNanos = System.nanoTime();
	}

	public static boolean justCrossed() {
		return System.nanoTime() - lastCrossingNanos < BUILD_AT_ONCE_NANOS;
	}

	/** Copies one section of the level for a section build, with the section builder's own (cached) copier. */
	@FunctionalInterface
	public interface SectionCopier {
		SeamView.Blocks copy(int sectionX, int sectionY, int sectionZ);
	}

	/**
	 * What the section at {@code node} needs from neighboring faces, or null if it needs nothing (it
	 * is not near an edge, or neither it nor anything that could show in it has any blocks).
	 * Render thread only.
	 */
	public static @Nullable SeamView viewFor(ClientLevel level, long node, SectionCopier copier) {
		if (!UniverseDimension.is(level)) {
			return null;
		}

		int sx = SectionPos.x(node), sy = SectionPos.y(node), sz = SectionPos.z(node);
		BodySpec body = Universe.layout().bodyAt(sx << 4, sz << 4);

		if (body == null) {
			return null;
		}

		CubeFace viewer = PlotLayout.faceAt(sx << 4);
		FaceTransform here = body.faceTransform(viewer);

		// The body-space range of the game's snapshot: the section and one section all round it.
		Vector3i a = here.plotCellToBody((sx - 1) << 4, (sy - 1) << 4, (sz - 1) << 4, new Vector3i());
		Vector3i b = here.plotCellToBody(((sx + 2) << 4) - 1, ((sy + 2) << 4) - 1, ((sz + 2) << 4) - 1, new Vector3i());
		int[] lo = {Math.min(a.x, b.x), Math.min(a.y, b.y), Math.min(a.z, b.z)};
		int[] hi = {Math.max(a.x, b.x), Math.max(a.y, b.y), Math.max(a.z, b.z)};

		if (ownsAll(viewer, lo, hi)) {
			return null;
		}

		SeamView view = new SeamView(body, viewer, sx, sy, sz);
		boolean content = !isEmpty(level, sx, sy, sz);
		Vector3i cell = new Vector3i();

		for (CubeFace face : CubeFace.values()) {
			if (face == viewer || !mayOwnAny(face, lo, hi)) {
				continue;
			}

			FaceTransform there = body.faceTransform(face);

			for (int dx = -1; dx <= 1; dx++) {
				for (int dy = -1; dy <= 1; dy++) {
					for (int dz = -1; dz <= 1; dz++) {
						// Sections map onto whole sections (plot origins are multiples of 16), so the center cell says which.
						here.plotCellToBody(((sx + dx) << 4) + 8, ((sy + dy) << 4) + 8, ((sz + dz) << 4) + 8, cell);
						there.bodyCellToPlot(cell.x, cell.y, cell.z, cell);
						int fx = cell.x >> 4, fy = cell.y >> 4, fz = cell.z >> 4;

						if (fy < level.getMinSectionY() || fy > level.getMaxSectionY()) {
							continue;
						}

						view.addForeign(SectionPos.asLong(fx, fy, fz), copier.copy(fx, fy, fz));

						if (dx == 0 && dy == 0 && dz == 0 && !isEmpty(level, fx, fy, fz)) {
							content = true;
						}
					}
				}
			}
		}

		return content && view.hasForeign() ? view : null;
	}

	/** Whether every cell of the body-space box [lo, hi] belongs to {@code face} (strictly; ties do not count). */
	private static boolean ownsAll(CubeFace face, int[] lo, int[] hi) {
		int axis = face.axis();
		double along = face.sign() > 0 ? lo[axis] + 0.5 : -(hi[axis] + 0.5);

		for (int other = 0; other < 3; other++) {
			if (other != axis && along <= Math.max(Math.abs(lo[other] + 0.5), Math.abs(hi[other] + 0.5))) {
				return false;
			}
		}

		return true;
	}

	/** Whether {@code face} could own any cell of the body-space box [lo, hi]. */
	private static boolean mayOwnAny(CubeFace face, int[] lo, int[] hi) {
		int axis = face.axis();
		double along = face.sign() > 0 ? hi[axis] + 0.5 : -(lo[axis] + 0.5);

		if (along <= 0) {
			return false;
		}

		for (int other = 0; other < 3; other++) {
			if (other == axis) {
				continue;
			}

			double nearest = lo[other] <= -1 && hi[other] >= 0 ? 0.5 : Math.min(Math.abs(lo[other] + 0.5), Math.abs(hi[other] + 0.5));

			if (along < nearest) {
				return false;
			}
		}

		return true;
	}

	/**
	 * Whether a section of a face's map, empty in that map itself, has blocks of a neighboring face
	 * in it (which get built into it). The game skips sections it believes empty entirely, so these
	 * must not be reported as empty.
	 */
	public static boolean hasForeignBlocks(ClientLevel level, long node) {
		if (!UniverseDimension.is(level)) {
			return false;
		}

		int sx = SectionPos.x(node), sy = SectionPos.y(node), sz = SectionPos.z(node);
		BodySpec body = Universe.layout().bodyAt(sx << 4, sz << 4);

		if (body == null) {
			return false;
		}

		CubeFace viewer = PlotLayout.faceAt(sx << 4);
		FaceTransform here = body.faceTransform(viewer);
		Vector3i a = here.plotCellToBody(sx << 4, sy << 4, sz << 4, new Vector3i());
		Vector3i b = here.plotCellToBody((sx << 4) + 15, (sy << 4) + 15, (sz << 4) + 15, new Vector3i());
		int[] lo = {Math.min(a.x, b.x), Math.min(a.y, b.y), Math.min(a.z, b.z)};
		int[] hi = {Math.max(a.x, b.x), Math.max(a.y, b.y), Math.max(a.z, b.z)};

		if (ownsAll(viewer, lo, hi)) {
			return false;
		}

		Vector3i cell = here.plotCellToBody((sx << 4) + 8, (sy << 4) + 8, (sz << 4) + 8, new Vector3i());
		Vector3i mapped = new Vector3i();

		for (CubeFace face : CubeFace.values()) {
			if (face != viewer && mayOwnAny(face, lo, hi)) {
				body.faceTransform(face).bodyCellToPlot(cell.x, cell.y, cell.z, mapped);

				if (!isEmpty(level, mapped.x >> 4, mapped.y >> 4, mapped.z >> 4)) {
					return true;
				}
			}
		}

		return false;
	}

	private static boolean isEmpty(ClientLevel level, int sx, int sy, int sz) {
		LevelChunk chunk = level.getChunkSource().getChunk(sx, sz, false);

		if (chunk == null) {
			return true;
		}

		int index = chunk.getSectionIndexFromSectionY(sy);
		return index < 0 || index >= chunk.getSections().length || chunk.getSection(index).hasOnlyAir();
	}

	/**
	 * Called by the section builder for every cell of a section that has a {@link SeamView}. If the
	 * cell belongs to another face, that face's block is built here, turned into place, and true is
	 * returned (the game must then treat the cell as empty). Otherwise false, and the game builds the
	 * cell as usual.
	 */
	public static boolean buildForeignCell(SeamView view, RenderSectionRegion region, BlockPos pos, VisGraph visGraph, ModelBlockRenderer blockRenderer,
			FluidRenderer fluidRenderer, BlockQuadOutput quadOutput, BlockQuadOutput opaqueQuadOutput, FluidRenderer.Output fluidOutput, boolean cutoutLeaves,
			BlockStateModelSet models) {
		if (!view.resolve(pos.getX(), pos.getY(), pos.getZ()) || view.owner == view.viewer) {
			return false;
		}

		CubeFace owner = view.owner;
		BlockPos source = view.ownerPos.immutable();
		BlockState state = region.getBlockState(source);

		if (state.isAir()) {
			return true;
		}

		if (state.isSolidRender()) {
			visGraph.setOpaque(pos);
		}

		foreignBlocksBuilt.increment();
		Rot90 turn = TURNS[owner.ordinal()][view.viewer.ordinal()];
		int cx = pos.getX() & 15, cy = pos.getY() & 15, cz = pos.getZ() & 15;
		FluidState fluid = state.getFluidState();

		if (!fluid.isEmpty()) {
			int sx = source.getX() & 15, sy = source.getY() & 15, sz = source.getZ() & 15;
			fluidRenderer.tesselate(region, source, layer -> new TurnedVertices(fluidOutput.getBuilder(layer), turn, sx, sy, sz, cx, cy, cz), state, fluid);
		}

		if (state.getRenderShape() == RenderShape.MODEL) {
			BlockQuadOutput target = ModelBlockRenderer.forceOpaque(cutoutLeaves, state) ? opaqueQuadOutput : quadOutput;
			blockRenderer.tesselateBlock(new TurnedQuads(target, turn, cx, cy, cz), 0, 0, 0, region, source, state, models.get(state), state.getSeed(source));
		}

		return true;
	}

	/**
	 * Called for a cell that is the section's own. Blocks lying exactly on an edge are built here
	 * (with the game's own block renderer, which shows their edge side as a top, see
	 * {@link #edgeTopTurn}) and true is returned; the caller must then treat the cell as empty. This is
	 * needed because Fabric's renderer, which builds ordinary terrain, does not go through that code.
	 */
	public static boolean buildEdgeCell(BlockPos pos, BlockState state, RenderSectionRegion region, VisGraph visGraph, ModelBlockRenderer blockRenderer,
			BlockQuadOutput quadOutput, BlockQuadOutput opaqueQuadOutput, boolean cutoutLeaves, BlockStateModelSet models) {
		if (!state.isSolidRender() || state.hasBlockEntity() || state.getRenderShape() != RenderShape.MODEL || !isOnEdge(pos)) {
			return false;
		}

		visGraph.setOpaque(pos);
		BlockQuadOutput target = ModelBlockRenderer.forceOpaque(cutoutLeaves, state) ? opaqueQuadOutput : quadOutput;
		blockRenderer.tesselateBlock(target, pos.getX() & 15, pos.getY() & 15, pos.getZ() & 15, region, pos, state, models.get(state), state.getSeed(pos));
		return true;
	}

	/** Whether a cell of a face's map lies exactly on an edge with a neighboring face. */
	static boolean isOnEdge(BlockPos pos) {
		int x = pos.getX(), z = pos.getZ();
		int index = PlotLayout.bodyIndexAt(x, z);
		BodySpec body = index < 0 ? null : Universe.layout().body(index);

		if (body == null || !body.hasSurface()) {
			return false;
		}

		CubeFace here = PlotLayout.faceAt(x);
		Vector3i cell = here.localToBody().applyCell(x - PlotLayout.originX(index, here), pos.getY() - PlotLayout.originY(body.halfWidth()),
				z - PlotLayout.originZ(index), SCRATCH.get());
		int height = here.sign() * (2 * cell.get(here.axis()) + 1);

		for (int axis = 0; axis < 3; axis++) {
			if (axis != here.axis() && Math.abs(2 * cell.get(axis) + 1) == height) {
				return true;
			}
		}

		return false;
	}

	/**
	 * The sections, in the other faces' maps, that show the given section: when it changes, they
	 * must be rebuilt too. Empty when it is not in a planet face's map.
	 */
	public static long[] viewsOf(int sx, int sy, int sz) {
		BodySpec body = Universe.layout().bodyAt(sx << 4, sz << 4);

		if (body == null) {
			return new long[0];
		}

		CubeFace face = PlotLayout.faceAt(sx << 4);
		Vector3i cell = body.faceTransform(face).plotCellToBody((sx << 4) + 8, (sy << 4) + 8, (sz << 4) + 8, new Vector3i());
		long[] out = new long[5];
		int n = 0;
		Vector3i mapped = new Vector3i();

		for (CubeFace other : CubeFace.values()) {
			if (other != face) {
				body.faceTransform(other).bodyCellToPlot(cell.x, cell.y, cell.z, mapped);
				out[n++] = SectionPos.asLong(mapped.x >> 4, mapped.y >> 4, mapped.z >> 4);
			}
		}

		return out;
	}

	// ---- Blocks lying exactly on an edge ----

	private static final ThreadLocal<Vector3i> SCRATCH = ThreadLocal.withInitial(Vector3i::new);

	/**
	 * If the block at {@code pos} lies exactly on a cube edge and {@code direction} points into the
	 * neighboring face's sky, the turn that brings that face's "up" onto {@code direction}: the side
	 * should then be drawn as the block's top, turned that way. Null otherwise.
	 */
	public static @Nullable Rot90 edgeTopTurn(BlockPos pos, Direction direction, BlockState state) {
		int x = pos.getX(), z = pos.getZ();
		int index = PlotLayout.bodyIndexAt(x, z);

		if (index < 0 || !state.isSolidRender()) {
			return null;
		}

		BodySpec body = Universe.layout().body(index);

		if (body == null || !body.hasSurface()) {
			return null;
		}

		CubeFace here = PlotLayout.faceAt(x);
		Vector3i cell = here.localToBody().applyCell(x - PlotLayout.originX(index, here), pos.getY() - PlotLayout.originY(body.halfWidth()),
				z - PlotLayout.originZ(index), SCRATCH.get());

		// Which way the side points, in the body's axes, and so which face's sky it looks into.
		Rot90 toBody = here.localToBody();
		int bx = (int) toBody.applyX(direction.getStepX(), direction.getStepY(), direction.getStepZ());
		int by = (int) toBody.applyY(direction.getStepX(), direction.getStepY(), direction.getStepZ());
		int bz = (int) toBody.applyZ(direction.getStepX(), direction.getStepY(), direction.getStepZ());
		int axis = bx != 0 ? 0 : by != 0 ? 1 : 2;
		int sign = bx + by + bz;

		if (axis == here.axis()) {
			return null;
		}

		// On the edge: exactly as far out along that face's axis as along this face's own (cell centers).
		if (here.sign() * (2 * cell.get(here.axis()) + 1) != sign * (2 * cell.get(axis) + 1)) {
			return null;
		}

		CubeFace other = faceOf(axis, sign);
		return TURNS[other.ordinal()][here.ordinal()];
	}

	private static CubeFace faceOf(int axis, int sign) {
		for (CubeFace face : CubeFace.values()) {
			if (face.axis() == axis && face.sign() == sign) {
				return face;
			}
		}

		throw new IllegalArgumentException("No face for axis " + axis + " sign " + sign);
	}

	/** The block's top quads, turned onto the edge side and shaded as a top. */
	public static final java.util.concurrent.atomic.LongAdder edgeSidesReplaced = new java.util.concurrent.atomic.LongAdder();

	public static List<BakedQuad> edgeTops(List<BakedQuad> tops, Rot90 turn) {
		edgeSidesReplaced.increment();
		List<BakedQuad> out = new ArrayList<>(tops.size());

		for (BakedQuad quad : tops) {
			out.add(turned(quad, turn, true));
		}

		return out;
	}

	// ---- Turning quads and vertices ----

	private record QuadKey(BakedQuad quad, Rot90 turn, boolean shadeAsTop) {
		@Override
		public boolean equals(Object o) {
			return o instanceof QuadKey k && k.quad == quad && k.turn.equals(turn) && k.shadeAsTop == shadeAsTop;
		}

		@Override
		public int hashCode() {
			return System.identityHashCode(quad) * 31 * 31 + turn.hashCode() * 31 + (shadeAsTop ? 1 : 0);
		}
	}

	private static final Map<QuadKey, BakedQuad> TURNED = new ConcurrentHashMap<>(), TURNED_KEEPING_SHADE = new ConcurrentHashMap<>();
	private static volatile @Nullable Object modelsInUse;

	/** Forgets turned copies of quads from models that are no longer in use (after a resource reload). */
	public static void useModels(Object models) {
		if (models != modelsInUse) {
			TURNED.clear();
			TURNED_KEEPING_SHADE.clear();
			modelsInUse = models;
		}
	}

	/** A copy of a quad turned about its block's center; cached, as the same few quads are turned over and over. */
	static BakedQuad turned(BakedQuad quad, Rot90 turn, boolean shadeAsTop) {
		return TURNED.computeIfAbsent(new QuadKey(quad, turn, shadeAsTop), key -> {
			Vector3f[] corners = new Vector3f[4];

			for (int i = 0; i < 4; i++) {
				corners[i] = turnPoint(turn, quad.position(i).x() - 0.5f, quad.position(i).y() - 0.5f, quad.position(i).z() - 0.5f).add(0.5f, 0.5f, 0.5f);
			}

			Direction facing = turnDirection(turn, quad.direction());
			BakedQuad.MaterialInfo info = quad.materialInfo();

			if (shadeAsTop) {
				info = new BakedQuad.MaterialInfo(info.sprite(), info.layer(), info.itemRenderType(), info.itemGlintRenderType(), info.itemGlintSpecialRenderType(),
						info.tintIndex(), Direction.UP, info.lightEmission());
			}

			return new BakedQuad(corners[0], corners[1], corners[2], corners[3], quad.packedUV0(), quad.packedUV1(), quad.packedUV2(), quad.packedUV3(), facing, info);
		});
	}

	/**
	 * A turned copy of a quad still shaded as the side it was before turning (for builders that shade
	 * quads after they are turned: a neighboring face's ground is shaded as ground, not as a cliff).
	 */
	static BakedQuad turnedKeepingShade(BakedQuad quad, Rot90 turn) {
		return TURNED_KEEPING_SHADE.computeIfAbsent(new QuadKey(quad, turn, false), key -> {
			BakedQuad turned = turned(quad, turn, false);
			BakedQuad.MaterialInfo info = turned.materialInfo();
			Direction shade = info.shadeDirectionOverride() != null ? info.shadeDirectionOverride() : quad.direction();
			BakedQuad.MaterialInfo kept = new BakedQuad.MaterialInfo(info.sprite(), info.layer(), info.itemRenderType(), info.itemGlintRenderType(),
					info.itemGlintSpecialRenderType(), info.tintIndex(), shade, info.lightEmission());
			return new BakedQuad(turned.position(0), turned.position(1), turned.position(2), turned.position(3), turned.packedUV0(), turned.packedUV1(),
					turned.packedUV2(), turned.packedUV3(), turned.direction(), kept);
		});
	}

	static Vector3f turnPoint(Rot90 turn, float x, float y, float z) {
		return new Vector3f((float) turn.applyX(x, y, z), (float) turn.applyY(x, y, z), (float) turn.applyZ(x, y, z));
	}

	static Direction turnDirection(Rot90 turn, Direction direction) {
		Vector3f v = turnPoint(turn, direction.getStepX(), direction.getStepY(), direction.getStepZ());
		return Direction.getApproximateNearest(v.x, v.y, v.z);
	}

	/** Puts another face's block quads into this section: turned, and moved to the cell they really occupy here. */
	private record TurnedQuads(BlockQuadOutput target, Rot90 turn, int cx, int cy, int cz) implements BlockQuadOutput {
		@Override
		public void put(float x, float y, float z, BakedQuad quad, com.mojang.blaze3d.vertex.QuadInstance instance) {
			// x, y, z is the block's own small random offset (flowers and the like); it turns with the block.
			Vector3f offset = turnPoint(turn, x, y, z);
			foreignQuadsBuilt.increment();
			target.put(cx + offset.x, cy + offset.y, cz + offset.z, turned(quad, turn, false), instance);
		}
	}

	/**
	 * Vertices written by the fluid renderer, which places them relative to the corner of the
	 * section it thinks it is building: turned about the source cell's center and moved to the cell
	 * they really occupy in this section.
	 */
	private static final class TurnedVertices implements VertexConsumer {
		private final VertexConsumer target;
		private final Rot90 turn;
		private final float fromX, fromY, fromZ, toX, toY, toZ;

		TurnedVertices(VertexConsumer target, Rot90 turn, int sx, int sy, int sz, int cx, int cy, int cz) {
			this.target = target;
			this.turn = turn;
			this.fromX = sx + 0.5f;
			this.fromY = sy + 0.5f;
			this.fromZ = sz + 0.5f;
			this.toX = cx + 0.5f;
			this.toY = cy + 0.5f;
			this.toZ = cz + 0.5f;
		}

		private Vector3f place(float x, float y, float z) {
			return turnPoint(turn, x - fromX, y - fromY, z - fromZ).add(toX, toY, toZ);
		}

		@Override
		public VertexConsumer addVertex(float x, float y, float z) {
			Vector3f p = place(x, y, z);
			target.addVertex(p.x, p.y, p.z);
			return this;
		}

		@Override
		public void addVertex(float x, float y, float z, int color, float u, float v, int overlayCoords, int lightCoords, float nx, float ny, float nz) {
			Vector3f p = place(x, y, z);
			Vector3f n = turnPoint(turn, nx, ny, nz);
			target.addVertex(p.x, p.y, p.z, color, u, v, overlayCoords, lightCoords, n.x, n.y, n.z);
		}

		@Override
		public VertexConsumer setColor(int r, int g, int b, int a) {
			target.setColor(r, g, b, a);
			return this;
		}

		@Override
		public VertexConsumer setColor(int color) {
			target.setColor(color);
			return this;
		}

		@Override
		public VertexConsumer setUv(float u, float v) {
			target.setUv(u, v);
			return this;
		}

		@Override
		public VertexConsumer setUv1(int u, int v) {
			target.setUv1(u, v);
			return this;
		}

		@Override
		public VertexConsumer setUv2(int u, int v) {
			target.setUv2(u, v);
			return this;
		}

		@Override
		public VertexConsumer setUv3(float u, float v) {
			target.setUv3(u, v);
			return this;
		}

		@Override
		public VertexConsumer setNormal(float x, float y, float z) {
			Vector3f n = turnPoint(turn, x, y, z);
			target.setNormal(n.x, n.y, n.z);
			return this;
		}

		@Override
		public VertexConsumer setLineWidth(float width) {
			target.setLineWidth(width);
			return this;
		}
	}
}
