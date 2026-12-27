package dev.outercraft.client.render.seam;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.WeakHashMap;
import java.util.concurrent.atomic.LongAdder;
import java.util.function.Consumer;

import com.mojang.renderpearl.api.commands.RenderPass;
import org.joml.Matrix4f;
import org.joml.Matrix4fc;
import org.joml.Vector3d;
import org.jspecify.annotations.Nullable;

import it.unimi.dsi.fastutil.longs.Long2ObjectOpenHashMap;
import it.unimi.dsi.fastutil.longs.LongIterator;
import it.unimi.dsi.fastutil.longs.LongLinkedOpenHashSet;
import it.unimi.dsi.fastutil.longs.LongOpenHashSet;
import it.unimi.dsi.fastutil.objects.ObjectArrayList;

import net.fabricmc.loader.api.FabricLoader;
import net.minecraft.client.Minecraft;
import net.minecraft.client.SectionUpdateTracker;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.renderer.LevelRenderer;
import net.minecraft.client.renderer.chunk.ChunkSectionsToRender;
import net.minecraft.client.renderer.chunk.CompiledSectionMesh;
import net.minecraft.client.renderer.chunk.RenderRegionCache;
import net.minecraft.client.renderer.chunk.SectionRenderDispatcher;
import net.minecraft.client.renderer.chunk.TranslucencyPointOfView;
import net.minecraft.client.renderer.culling.Frustum;
import net.minecraft.core.BlockPos;
import net.minecraft.core.SectionPos;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.chunk.LevelChunk;
import net.minecraft.world.level.chunk.LevelChunkSection;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;

import dev.outercraft.client.ClientSystem;
import dev.outercraft.client.mixin.LevelExtractorAccess;
import dev.outercraft.client.mixin.RenderSectionAccess;
import dev.outercraft.client.round.RoundSight;
import dev.outercraft.client.round.RoundUniforms;
import dev.outercraft.client.round.SeesRound;
import dev.outercraft.math.CubeFace;
import dev.outercraft.math.FaceTransform;
import dev.outercraft.math.Rot90;
import dev.outercraft.nether.NetherLayers;
import dev.outercraft.tracking.BlockColumns;
import dev.outercraft.universe.BodySpec;
import dev.outercraft.universe.Frame;
import dev.outercraft.universe.Universe;
import dev.outercraft.universe.UniverseDimension;

/**
 * Draws the planet faces next to the one the camera is on, folded into place (Phase 6i, after the
 * Cubism mod's way of drawing its cube's edges).
 *
 * <p>Each face's terrain is built once, in its own map, with only its own blocks (blocks across an
 * edge are read, turned, so the sides they hide stay hidden and shading and light stay right; see
 * {@code SectionCompilerMixin}). The game's own renderer draws the face the camera is on, as it would
 * any flat world. The sections of the other faces' chunks that the server sends (kept in the client's
 * side map of far chunks) are built here, with the game's own section builder, and drawn every frame
 * with the game's own terrain drawing, turned and moved so each face lies folded over its edge.
 *
 * <p>Crossing an edge then only changes which face is drawn straight: the game's sections move to the
 * new face's map, and each takes the terrain already built here for its new place, while the meshes it
 * had (the face just left) are kept here, to be drawn folded. Nothing has to be built.
 *
 * <p>Not with Sodium, which draws terrain its own way (its folded faces are milestone 2).
 */
public final class FoldedFaces {
	/** Whether this is in use: with the game's own renderer only. */
	public static final boolean ACTIVE = !FabricLoader.getInstance().isModLoaded("sodium");
	/**
	 * Neighboring faces are drawn folded, from their own maps, with either renderer: here with the game's
	 * own, and with Sodium by a terrain manager per face (see {@code FoldedSodium}). A section builds only
	 * its own face's cells.
	 */
	public static final boolean FOLDED = true;
	/** Folded faces drawn by Sodium (see {@code FoldedSodium}); here so that asking loads none of Sodium's classes. */
	public static final boolean SODIUM = FOLDED && !ACTIVE;

	/** Sections built in a frame at most, nearest first. */
	private static final int BUILDS_PER_FRAME = 16;

	/** Chunks of planet faces the client holds that may be drawn here (all but the camera's own face's square). */
	private static final LongOpenHashSet chunks = new LongOpenHashSet();
	/** Chunks whose sections are still to be made. */
	private static final LongOpenHashSet pendingChunks = new LongOpenHashSet();
	/** The sections, by section position in their own face's map. */
	private static final Long2ObjectOpenHashMap<FoldSection> sections = new Long2ObjectOpenHashMap<>();
	/** Sections to build (again). */
	private static final LongLinkedOpenHashSet dirty = new LongLinkedOpenHashSet();

	private static @Nullable SectionRenderDispatcher dispatcher;
	/** The frame the camera is in this frame: a face of a body, or null (anywhere else). */
	private static @Nullable Frame cameraFrame;
	/** In the Nether (Phase 7d), the layer the camera is in; its other two layers are drawn here, slid and turned into place. */
	private static NetherLayers.@Nullable Layer netherLayer;
	/** This frame's camera as seen from each Nether layer's map. */
	private static volatile Vec3 @Nullable [] netherCameras;
	/** The roof's half turn about x. */
	private static final Rot90 HALF_TURN = Rot90.of(0, 1, 1, -1, 2, -1);

	/** This frame's draws of folded faces, one per face with sections showing. */
	public static final List<ChunkSectionsToRender> frameDraws = new ArrayList<>();
	/** The face of each of {@link #frameDraws} (none in the Nether), and how it is turned into place. */
	private static final List<@Nullable CubeFace> frameDrawFaces = new ArrayList<>();
	private static final List<Matrix4fc> frameDrawFolds = new ArrayList<>();
	/** The folded sections shown this frame (for their block entities, gathered before the next frame is drawn). */
	private static final List<FoldSection> shown = new ArrayList<>();

	/**
	 * The section position each mesh was built for. A mesh is uploaded after it is built, and the game
	 * then puts it in the section that built it, wherever that section is by then; one built for a
	 * section of the face just left must not show up in the new face's map. Weak keys: a mesh leaves when
	 * it is let go. Builder threads write, the render thread reads.
	 */
	public static final Map<CompiledSectionMesh, Long> BUILT_FOR = Collections.synchronizedMap(new WeakHashMap<>());

	// For tests: sections of other faces built here; meshes handed to the game's sections at a crossing,
	// and taken from them; sections drawn folded in the last frame.
	public static final LongAdder built = new LongAdder(), handedOver = new LongAdder(), takenBack = new LongAdder();
	public static volatile int drawnLastFrame;
	private static volatile @Nullable Views views;
	private static @Nullable BlockPos lastSortBlock;
	/** Folded sections sorted again in a frame because the camera moved a block in line with them (as the game does for its own). */
	private static final int RESORTS_PER_FRAME = 15;
	/** For tests: sections near the camera that had no terrain to take at a crossing: all air, no chunk, not held here, held but not built yet. */
	/**
	 * For tests: handed-over sections that had changed since they were built here. (The game still builds
	 * some sections near the camera after a crossing: all-air ones, and ones next to chunks that arrive
	 * afterwards, whose light being turned on marks their neighbors to build again, as in vanilla.)
	 */
	public static final LongAdder handedStale = new LongAdder();
	/** For tests: folded sections whose water and glass were sorted again as the camera moved. */
	public static final LongAdder resorted = new LongAdder();
	public static final LongAdder missedEmpty = new LongAdder(), missedNoChunk = new LongAdder(), missedNotHeld = new LongAdder(), missedNotBuilt = new LongAdder();
	/** For tests: sections of the camera's own face the game has built, and of those, how many lay within {@link #NEARBY} blocks of the camera. */
	public static final LongAdder gameBuilds = new LongAdder(), gameBuildsNearby = new LongAdder();
	/** How near the camera (from a section's middle, in blocks) counts as nearby for {@link #gameBuildsNearby}. */
	public static final double NEARBY = 28;

	private FoldedFaces() {
	}

	// ---- Chunks coming and going ----

	/** A chunk of another face (or one just left behind by a crossing) is now held in the client's side map. */
	public static void onChunkLoaded(ChunkPos pos) {
		if (!ACTIVE) {
			return;
		}

		chunks.add(pos.pack());
		pendingChunks.add(pos.pack());
		// Its neighbors' sides next to it were built with nothing there.
		markChunkDirty(pos.x() - 1, pos.z());
		markChunkDirty(pos.x() + 1, pos.z());
		markChunkDirty(pos.x(), pos.z() - 1);
		markChunkDirty(pos.x(), pos.z() + 1);
	}

	/** Whether a chunk held here has no sections made yet (with the game's own renderer; Sodium makes its own as it draws). */
	public static boolean waitsToBeBuilt(long chunk) {
		return ACTIVE && pendingChunks.contains(chunk);
	}

	/** Whether a chunk the client does not have may never come, having nothing in it (see {@link BlockColumns}): past a face's edge, or round an orbiting plot. (Called off the main thread too.) */
	public static boolean mayNeverCome(int chunkX, int chunkZ) {
		ClientLevel level = Minecraft.getInstance().level;

		if (level == null || !UniverseDimension.is(level)) {
			return false;
		}

		Universe universe = ClientSystem.current();
		int x = chunkX * 16 + 8, z = chunkZ * 16 + 8;
		return !BlockColumns.always(universe, chunkX, chunkZ, Integer.MAX_VALUE) && (universe.bodyAt(x, z) != null || universe.plotAt(x, z) != null);
	}

	/** A chunk is gone from the client. */
	public static void onChunkUnloaded(ChunkPos pos) {
		if (!ACTIVE) {
			return;
		}

		chunks.remove(pos.pack());
		pendingChunks.remove(pos.pack());
		dropSections(pos.x(), pos.z());
	}

	/** A chunk has moved into the game's own square round the camera (its face is now the camera's): the game draws it now. */
	public static void onChunkToGame(ChunkPos pos) {
		if (!ACTIVE) {
			return;
		}

		chunks.remove(pos.pack());
		pendingChunks.remove(pos.pack());
		// Its sections stay until the game's own sections take their meshes (see onGameSectionMoved),
		// and are let go when its chunk is.
	}

	private static void dropSections(int chunkX, int chunkZ) {
		ClientLevel level = Minecraft.getInstance().level;

		if (level == null) {
			return;
		}

		for (int y = level.getMinSectionY(); y <= level.getMaxSectionY(); y++) {
			long node = SectionPos.asLong(chunkX, y, chunkZ);
			FoldSection section = sections.remove(node);
			dirty.remove(node);

			if (section != null) {
				section.reset();
			}
		}
	}

	/** A section needs building again (a block or its light changed). */
	public static void markDirty(int sectionX, int sectionY, int sectionZ, boolean urgent) {
		if (!ACTIVE) {
			return;
		}

		long node = SectionPos.asLong(sectionX, sectionY, sectionZ);

		if (sections.containsKey(node)) {
			// Light updates keep many sections waiting as chunks arrive; a changed block goes first.
			if (urgent) {
				dirty.addAndMoveToFirst(node);
			} else {
				dirty.add(node);
			}
		} else if (chunks.contains(ChunkPos.pack(sectionX, sectionZ))) {
			// A first block in a section that was empty.
			pendingChunks.add(ChunkPos.pack(sectionX, sectionZ));
		}
	}

	private static void markChunkDirty(int chunkX, int chunkZ) {
		if (!chunks.contains(ChunkPos.pack(chunkX, chunkZ))) {
			return;
		}

		ClientLevel level = Minecraft.getInstance().level;

		if (level == null) {
			return;
		}

		for (int y = level.getMinSectionY(); y <= level.getMaxSectionY(); y++) {
			long node = SectionPos.asLong(chunkX, y, chunkZ);

			if (sections.containsKey(node)) {
				dirty.add(node);
			}
		}
	}

	// ---- Crossing an edge: the game's sections move ----

	/**
	 * One of the game's sections is about to move to {@code newNode}. If it holds terrain of a face that
	 * is no longer the camera's (the camera has just crossed an edge), that terrain is kept here, to be
	 * drawn folded, instead of being thrown away.
	 */
	public static void onGameSectionMoving(SectionRenderDispatcher.RenderSection section, long newNode) {
		Frame camera = cameraFrame;

		if (!ACTIVE || camera == null && netherLayer == null || section instanceof FoldSection || !(section.getSectionMesh() instanceof CompiledSectionMesh)) {
			return;
		}

		long oldNode = section.getSectionNode();

		if (camera == null) {
			// In the Nether: kept if it is of a layer the camera has just left.
			if (layerOf(oldNode) == netherLayer) {
				return;
			}
		} else {
			Frame frame = frameOf(oldNode);

			if (frame == null || frame.face() == null || frame.body() != camera.body() || frame.face() == camera.face()) {
				return;
			}
		}

		FoldSection kept = sections.get(oldNode);

		if (kept == null) {
			kept = new FoldSection(dispatcher(), oldNode);
			sections.put(oldNode, kept);
		} else if (kept.getSectionMesh() instanceof CompiledSectionMesh) {
			// Already has its own terrain here.
			return;
		}

		moveMesh(section, kept);
		dirty.remove(oldNode);
		takenBack.increment();
	}

	/**
	 * One of the game's sections has moved: if its new place's terrain was built here (a face the camera
	 * was not on until now), it takes it, so there is nothing to build. The game is told not to build it
	 * again unless it has changed since.
	 */
	public static void onGameSectionMoved(SectionRenderDispatcher.RenderSection section) {
		if (!ACTIVE || section instanceof FoldSection || sections.isEmpty()) {
			return;
		}

		long node = section.getSectionNode();
		FoldSection kept = sections.get(node);

		if (kept == null || !(kept.getSectionMesh() instanceof CompiledSectionMesh) || section.getSectionMesh() != CompiledSectionMesh.UNCOMPILED) {
			Frame camera = cameraFrame;

			// For tests: why a section near the camera had nothing to take.
			if (camera != null && Vec3.atCenterOf(SectionPos.of(node).center()).distanceToSqr(Minecraft.getInstance().gameRenderer.mainCamera().position()) < NEARBY * NEARBY) {
				ClientLevel level = Minecraft.getInstance().level;
				LevelChunk chunk = level == null ? null : level.getChunkSource().getChunk(SectionPos.x(node), SectionPos.z(node), false);
				int index = chunk == null ? -1 : chunk.getSectionIndexFromSectionY(SectionPos.y(node));
				boolean empty = chunk == null || index < 0 || index >= chunk.getSections().length || chunk.getSection(index).hasOnlyAir();
				(kept == null ? empty ? missedEmpty : chunk == null ? missedNoChunk : missedNotHeld : missedNotBuilt).increment();
			}

			return;
		}

		moveMesh(kept, section);
		sections.remove(node);
		boolean stale = dirty.remove(node);
		kept.reset();
		handedOver.increment();

		if (stale) {
			handedStale.increment();
		}

		if (!stale) {
			SectionUpdateTracker tracker = ((LevelExtractorAccess) Minecraft.getInstance().levelExtractor).outercraft$sectionUpdateTracker();
			SectionUpdateTracker.SectionDirtyState state = tracker == null ? null : tracker.getDirtyState(node);

			if (state != null) {
				state.setNotDirty();
			}
		}
	}

	/** Moves a built mesh, with its place in the graphics card's buffers (which go by mesh), to another section; it shows at once, without fading in. */
	private static void moveMesh(SectionRenderDispatcher.RenderSection from, SectionRenderDispatcher.RenderSection to) {
		RenderSectionAccess access = (RenderSectionAccess) to;
		access.outercraft$setSectionMesh(from.sectionMesh.getAndSet(CompiledSectionMesh.UNCOMPILED));
		access.outercraft$setUploadedTime(1L);
	}

	/** The game is building one of its own sections (see {@link #gameBuilds}). */
	public static void onGameBuild(long node, Vec3 camera) {
		gameBuilds.increment();

		if (Vec3.atCenterOf(SectionPos.of(node).center()).distanceToSqr(camera) < NEARBY * NEARBY) {
			gameBuildsNearby.increment();
		}
	}

	// ---- Each frame ----

	/** Called as the game starts drawing a frame, before it moves its sections to the camera. */
	public static void beginFrame(Vec3 camera) {
		if (!ACTIVE) {
			return;
		}

		ClientLevel level = Minecraft.getInstance().level;

		if (NetherLayers.is(level)) {
			NetherLayers.Layer layer = NetherLayers.layerAt(camera.z);

			if (netherLayer != null && layer != netherLayer) {
				// Crossed into another layer: the chunks of the one left behind are now drawn here.
				pendingChunks.addAll(chunks);
			}

			netherLayer = layer;
			cameraFrame = null;
			views = null;
			return;
		}

		netherLayer = null;
		netherCameras = null;
		Frame frame = level == null || !UniverseDimension.is(level) ? null : ClientSystem.current().frameAt(camera.x, camera.y, camera.z);
		Frame before = cameraFrame;
		cameraFrame = frame != null && frame.face() != null && frame.plot() == null ? frame : null;

		if (before != null && cameraFrame != null && (before.body() != cameraFrame.body() || before.face() != cameraFrame.face())) {
			// Crossed an edge: chunks of the face left behind are now drawn here.
			pendingChunks.addAll(chunks);
		}
	}

	/**
	 * Builds sections waiting to be built, then makes this frame's draws of the folded faces: one per
	 * face, with the game's own {@code prepare} (which turns the game's list of visible sections into a
	 * draw), given a model-view matrix that folds that face into place. Sections outside {@code frustum}
	 * (in the camera's map) are left out.
	 */
	public static void prepareFrame(LevelRenderer renderer, Matrix4fc modelView, Vec3 camera, Frustum frustum, Preparer prepare) {
		frameDraws.clear();
		frameDrawFaces.clear();
		frameDrawFolds.clear();
		drawnLastFrame = 0;
		shown.clear();
		ClientLevel level = Minecraft.getInstance().level;
		SectionRenderDispatcher current = renderer.sectionRenderDispatcher();

		if (!ACTIVE || level == null || current == null) {
			return;
		}

		if (current != dispatcher) {
			reset();
			dispatcher = current;
		}

		if (netherLayer != null) {
			prepareNether(renderer, modelView, camera, frustum, prepare, level, netherLayer);
			return;
		}

		Frame view = cameraFrame;

		if (view == null) {
			return;
		}

		BlockPos cameraBlock = BlockPos.containing(camera);
		FaceTransform into = view.transform();
		Fold[] folds = new Fold[CubeFace.ALL.length];
		Vec3[] cameras = new Vec3[CubeFace.ALL.length];

		for (CubeFace face : CubeFace.ALL) {
			if (face != view.face()) {
				folds[face.ordinal()] = Fold.of(view.body().faceTransform(face), into, cameraBlock, camera);
				cameras[face.ordinal()] = folds[face.ordinal()].cameraExact;
			}
		}

		views = new Views(view.body(), view.face(), cameras);
		makePendingSections(level, view);
		buildDirtySections(level, view, camera);

		if (sections.isEmpty()) {
			return;
		}

		ObjectArrayList<SectionRenderDispatcher.RenderSection> visible = renderer.visibleSections();
		List<SectionRenderDispatcher.RenderSection> gameVisible = new ArrayList<>(visible);
		int drawn = 0;
		// Water and glass of the folded faces are sorted from the camera as seen from their own maps (with
		// the game's improved transparency, which needs no sorting, nothing is).
		boolean sort = !Minecraft.getInstance().gameRenderer.useImprovedTransparency();
		boolean blockChanged = !cameraBlock.equals(lastSortBlock);
		lastSortBlock = cameraBlock;
		int resortsLeft = RESORTS_PER_FRAME;
		TranslucencyPointOfView pointOfView = new TranslucencyPointOfView();
		RoundSight sight = ((SeesRound) frustum).outercraft$sight();

		try {
			for (CubeFace face : CubeFace.ALL) {
				if (face == view.face() || sight != null && face == view.face().opposite()) {
					continue;
				}

				Fold fold = folds[face.ordinal()];
				visible.clear();

				for (FoldSection section : sections.values()) {
					if (section.face != face || section.body != view.body() || !(section.getSectionMesh() instanceof CompiledSectionMesh)) {
						continue;
					}

					if (sight != null ? sight.seesSection(face, section.storageOrigin.getX() >> 4, section.storageOrigin.getY() >> 4, section.storageOrigin.getZ() >> 4)
							: frustum.isVisible(fold.shown(section.storageOrigin))) {
						section.drawnAt = section.storageOrigin.subtract(fold.cameraThere).offset(cameraBlock);
						visible.add(section);
						shown.add(section);

						if (sort && section.hasTranslucentGeometry() && !section.transparencyResortingScheduled()) {
							pointOfView.set(fold.cameraExact, section.getSectionNode());

							// As the game does: when the side it is seen from changes, or (a few a frame) when the camera moves a block in line with it.
							if (section.getSectionMesh().isDifferentPointOfView(pointOfView) || blockChanged && pointOfView.isAxisAligned() && resortsLeft-- > 0) {
								section.resortTransparency();
								resorted.increment();
							}
						}
					}
				}

				if (!visible.isEmpty()) {
					drawn += visible.size();
					frameDraws.add(prepare.prepare(new Matrix4f(modelView).mul(fold.matrix)));
					frameDrawFaces.add(face);
					frameDrawFolds.add(fold.matrix);
				}
			}
		} finally {
			visible.clear();
			visible.addAll(gameVisible);
		}

		drawnLastFrame = drawn;
	}

	/** Draws each of {@link #frameDraws} in this pass (or, without one, in those opened for it), with its own face's light and shape. */
	public static void drawEach(@Nullable RenderPass pass, Consumer<ChunkSectionsToRender> draw) {
		try {
			for (int i = 0; i < frameDraws.size(); i++) {
				FaceLightmaps.drawing(frameDrawFaces.get(i));
				RoundUniforms.otherFace(pass, frameDrawFaces.get(i), frameDrawFolds.get(i));
				draw.accept(frameDraws.get(i));
			}
		} finally {
			FaceLightmaps.drawing(null);
			RoundUniforms.blocksDone(pass);
		}
	}

	/**
	 * The Nether's other two layers (Phase 7d), each drawn with the game's own terrain drawing, as a folded
	 * face is: moved by the layers' slide at this moment of the frame (by fractions of a block, put right in
	 * the draw's matrix) and, between the roof and the others, turned over.
	 */
	private static void prepareNether(LevelRenderer renderer, Matrix4fc modelView, Vec3 camera, Frustum frustum, Preparer prepare, ClientLevel level,
			NetherLayers.Layer own) {
		double ticks = level.getGameTime() + Minecraft.getInstance().getDeltaTracker().getGameTimeDeltaPartialTick(false);
		BlockPos cameraBlock = BlockPos.containing(camera);
		NetherLayers.Layer[] layers = NetherLayers.Layer.values();
		Vec3[] cameras = new Vec3[layers.length];
		NetherFold[] folds = new NetherFold[layers.length];

		for (NetherLayers.Layer layer : layers) {
			if (layer != own) {
				folds[layer.ordinal()] = NetherFold.of(layer, own, cameraBlock, camera, ticks);
				cameras[layer.ordinal()] = folds[layer.ordinal()].cameraExact;
			}
		}

		netherCameras = cameras;
		makePendingSections(level, null);
		buildDirtySections(level, null, camera);

		if (sections.isEmpty()) {
			return;
		}

		ObjectArrayList<SectionRenderDispatcher.RenderSection> visible = renderer.visibleSections();
		List<SectionRenderDispatcher.RenderSection> gameVisible = new ArrayList<>(visible);
		int drawn = 0;
		boolean sort = !Minecraft.getInstance().gameRenderer.useImprovedTransparency();
		boolean blockChanged = !cameraBlock.equals(lastSortBlock);
		lastSortBlock = cameraBlock;
		int resortsLeft = RESORTS_PER_FRAME;
		TranslucencyPointOfView pointOfView = new TranslucencyPointOfView();

		try {
			for (NetherLayers.Layer layer : layers) {
				NetherFold fold = folds[layer.ordinal()];

				if (fold == null) {
					continue;
				}

				visible.clear();

				for (FoldSection section : sections.values()) {
					if (section.layer != layer || !(section.getSectionMesh() instanceof CompiledSectionMesh)) {
						continue;
					}

					if (frustum.isVisible(fold.shown(section.storageOrigin))) {
						section.drawnAt = section.storageOrigin.subtract(fold.cameraThere).offset(cameraBlock);
						visible.add(section);
						shown.add(section);

						if (sort && section.hasTranslucentGeometry() && !section.transparencyResortingScheduled()) {
							pointOfView.set(fold.cameraExact, section.getSectionNode());

							if (section.getSectionMesh().isDifferentPointOfView(pointOfView) || blockChanged && pointOfView.isAxisAligned() && resortsLeft-- > 0) {
								section.resortTransparency();
								resorted.increment();
							}
						}
					}
				}

				if (!visible.isEmpty()) {
					drawn += visible.size();
					frameDraws.add(prepare.prepare(new Matrix4f(modelView).mul(fold.matrix)));
					frameDrawFaces.add(null);
					frameDrawFolds.add(fold.matrix);
				}
			}
		} finally {
			visible.clear();
			visible.addAll(gameVisible);
		}

		drawnLastFrame = drawn;
	}

	/** The Nether layer a section of the map is in, or null outside the Nether. */
	private static NetherLayers.@Nullable Layer layerOf(long node) {
		ClientLevel level = Minecraft.getInstance().level;
		return NetherLayers.is(level) ? NetherLayers.layerAt((SectionPos.z(node) << 4) + 8) : null;
	}

	/**
	 * How one Nether layer is laid into the camera's: {@code p' = R p + t}, {@code R} the half turn or none
	 * and {@code t} with the slide's fraction. As with a face's {@link Fold}, the shader has a vertex at
	 * {@code v = p - cameraThere - f}; it belongs at {@code R p + t - camera = R v + R f + (R cameraThere + t - camera)}.
	 */
	private record NetherFold(Rot90 turn, Vector3d move, BlockPos cameraThere, Vec3 cameraExact, Matrix4f matrix) {
		static NetherFold of(NetherLayers.Layer from, NetherLayers.Layer into, BlockPos cameraBlock, Vec3 camera, double ticks) {
			Rot90 turn = NetherLayers.turned(from, into) ? HALF_TURN : Rot90.IDENTITY;
			Vector3d t = NetherLayers.between(from, into, 0, 0, 0, ticks, new Vector3d());
			Vector3d exact = NetherLayers.between(into, from, camera.x, camera.y, camera.z, ticks, new Vector3d());
			BlockPos cameraThere = BlockPos.containing(exact.x, exact.y, exact.z);
			Vector3d f = new Vector3d(camera.x - cameraBlock.getX(), camera.y - cameraBlock.getY(), camera.z - cameraBlock.getZ());
			Vector3d e = turn.apply(new Vector3d(cameraThere.getX(), cameraThere.getY(), cameraThere.getZ()), new Vector3d()).add(t).sub(camera.x, camera.y, camera.z);
			Vector3d shift = turn.apply(f, new Vector3d()).add(e);
			float[] m = turn.toColumnMajor3x3();
			Matrix4f rotation = new Matrix4f(m[0], m[1], m[2], 0, m[3], m[4], m[5], 0, m[6], m[7], m[8], 0, 0, 0, 0, 1);
			Matrix4f matrix = new Matrix4f().translation((float) shift.x, (float) shift.y, (float) shift.z).mul(rotation);
			return new NetherFold(turn, t, cameraThere, new Vec3(exact.x, exact.y, exact.z), matrix);
		}

		/** Where a section of the other layer shows in the camera's map. */
		AABB shown(BlockPos origin) {
			Vector3d a = turn.apply(new Vector3d(origin.getX(), origin.getY(), origin.getZ()), new Vector3d()).add(move);
			Vector3d b = turn.apply(new Vector3d(origin.getX() + 16, origin.getY() + 16, origin.getZ() + 16), new Vector3d()).add(move);
			return new AABB(a.x, a.y, a.z, b.x, b.y, b.z);
		}
	}

	/** Makes the sections of chunks that have arrived (only those with blocks), to be built. */
	private static void makePendingSections(ClientLevel level, @Nullable Frame view) {
		if (pendingChunks.isEmpty()) {
			return;
		}

		LongIterator iterator = pendingChunks.iterator();

		while (iterator.hasNext()) {
			long key = iterator.nextLong();
			int chunkX = ChunkPos.getX(key), chunkZ = ChunkPos.getZ(key);
			Frame frame = view == null ? null : ClientSystem.current().groundFrameAt(chunkX << 4, chunkZ << 4);

			// The camera's own face (or Nether layer) is the game's to draw; kept for when the camera leaves it.
			if (view == null ? NetherLayers.layerAt((chunkZ << 4) + 8) == netherLayer
					: frame == null || frame.face() == null || frame.body() == view.body() && frame.face() == view.face()) {
				iterator.remove();
				continue;
			}

			iterator.remove();
			LevelChunk chunk = level.getChunkSource().getChunk(chunkX, chunkZ, false);

			if (chunk == null) {
				continue;
			}

			LevelChunkSection[] chunkSections = chunk.getSections();

			for (int index = 0; index < chunkSections.length; index++) {
				if (chunkSections[index].hasOnlyAir()) {
					continue;
				}

				long node = SectionPos.asLong(chunkX, chunk.getSectionYFromSectionIndex(index), chunkZ);
				FoldSection section = sections.get(node);

				if (section == null) {
					sections.put(node, new FoldSection(dispatcher(), node));
					dirty.add(node);
				} else if (!(section.getSectionMesh() instanceof CompiledSectionMesh)) {
					dirty.add(node);
				}
			}
		}
	}

	/** Builds up to {@link #BUILDS_PER_FRAME} waiting sections, of the camera's body only. */
	private static void buildDirtySections(ClientLevel level, @Nullable Frame view, Vec3 camera) {
		if (dirty.isEmpty()) {
			return;
		}

		RenderRegionCache cache = new RenderRegionCache();
		int started = 0;
		LongIterator iterator = dirty.iterator();

		while (started < BUILDS_PER_FRAME && iterator.hasNext()) {
			long node = iterator.nextLong();
			FoldSection section = sections.get(node);

			if (section == null) {
				iterator.remove();
				continue;
			}

			if (view != null && section.body != view.body()) {
				// Another body's; left until the camera is there.
				continue;
			}

			iterator.remove();
			section.compileAsync(cache.createRegion(level, node));
			built.increment();
			started++;
		}
	}

	/**
	 * Gathers the block entities of the folded sections shown in the last frame (the game gathers its
	 * own before it works out what it shows), each seen from the camera as seen from its face's map.
	 */
	public static void extractBlockEntities(Vec3 camera, float partialTicks) {
		Frame view = ACTIVE ? FoldedBlockEntities.viewOf(camera) : null;

		if (view == null || shown.isEmpty()) {
			return;
		}

		Vec3[] there = new Vec3[CubeFace.ALL.length];

		for (FoldSection section : shown) {
			if (section.body != view.body() || section.face == null || section.face == view.face()) {
				continue;
			}

			List<BlockEntity> blockEntities = section.getSectionMesh().getRenderableBlockEntities();

			if (blockEntities.isEmpty()) {
				continue;
			}

			Vec3 seenFrom = there[section.face.ordinal()];

			if (seenFrom == null) {
				seenFrom = there[section.face.ordinal()] = folding(view, section.face, camera).there();
			}

			for (BlockEntity blockEntity : blockEntities) {
				FoldedBlockEntities.extract(section.face, blockEntity, seenFrom, camera, partialTicks);
			}
		}
	}

	/** Lets go of everything (the game's renderer was made anew). */
	public static void reset() {
		for (FoldSection section : sections.values()) {
			section.reset();
		}

		sections.clear();
		dirty.clear();
		pendingChunks.clear();
		pendingChunks.addAll(chunks);
		frameDraws.clear();
		frameDrawFaces.clear();
		shown.clear();
		dispatcher = null;
	}

	/** Forgets every chunk (the game's renderer is given another level, or none). */
	public static void clear() {
		reset();
		chunks.clear();
		pendingChunks.clear();
		cameraFrame = null;
		views = null;
		netherLayer = null;
		netherCameras = null;
	}

	/** For tests: the sections held here, and how many have terrain built. */
	public static int[] counts() {
		int withMesh = 0;

		for (FoldSection section : sections.values()) {
			withMesh += section.getSectionMesh() instanceof CompiledSectionMesh ? 1 : 0;
		}

		return new int[] {sections.size(), withMesh, dirty.size(), chunks.size()};
	}

	private static SectionRenderDispatcher dispatcher() {
		SectionRenderDispatcher current = dispatcher;
		return current != null ? current : Minecraft.getInstance().levelRenderer.sectionRenderDispatcher();
	}

	/**
	 * The camera as seen from a section's own map, for sorting its water and glass: the camera itself for
	 * the camera's face, brought into the other face's map for a folded one. (Called as sections are built
	 * and sorted, off the main thread.)
	 */
	public static Vec3 cameraFor(long node, Vec3 camera) {
		Vec3[] nether = netherCameras;

		if (ACTIVE && nether != null) {
			NetherLayers.Layer layer = layerOf(node);
			Vec3 there = layer == null ? null : nether[layer.ordinal()];
			return there != null ? there : camera;
		}

		Views current = views;

		if (!ACTIVE || current == null) {
			return camera;
		}

		Frame frame = frameOf(node);

		if (frame == null || frame.face() == null || frame.body() != current.body() || frame.face() == current.face()) {
			return camera;
		}

		Vec3 there = current.cameras()[frame.face().ordinal()];
		return there != null ? there : camera;
	}

	/** This frame's camera as seen from each face's map (null for its own face). */
	private record Views(BodySpec body, CubeFace face, Vec3[] cameras) {
	}

	/**
	 * How a face of the camera's body is turned into the camera's map: {@code rotation} takes a vector
	 * relative to the camera in that face's axes to the camera's axes, and {@code there} is the camera as
	 * seen from that face's map. (For a renderer that places terrain relative to an exact camera, as
	 * Sodium does, that is all a fold needs.)
	 */
	public record Folding(Matrix4f rotation, Vec3 there) {
	}

	public static Folding folding(Frame view, CubeFace face, Vec3 camera) {
		Fold fold = Fold.of(view.body().faceTransform(face), view.transform(), BlockPos.containing(camera), camera);
		float[] m = fold.turn().toColumnMajor3x3();
		return new Folding(new Matrix4f(m[0], m[1], m[2], 0, m[3], m[4], m[5], 0, m[6], m[7], m[8], 0, 0, 0, 0, 1), fold.cameraExact());
	}

	/**
	 * The camera in a face's map as that face's terrain is drawn round it: its vertices are placed relative to this (as
	 * the shader has them, before they are turned into the camera's axes). Sodium places them round the camera exactly;
	 * the game's shader round its block brought into that face's map, less its fraction in its own map's axes (see Fold).
	 */
	public static Vec3 drawnCamera(Frame view, CubeFace face, Vec3 camera) {
		BlockPos block = BlockPos.containing(camera);
		Fold fold = Fold.of(view.body().faceTransform(face), view.transform(), block, camera);
		return SODIUM ? fold.cameraExact()
				: new Vec3(fold.cameraThere().getX() + camera.x - block.getX(), fold.cameraThere().getY() + camera.y - block.getY(), fold.cameraThere().getZ() + camera.z - block.getZ());
	}

	private static @Nullable Frame frameOf(long node) {
		return ClientSystem.current().groundFrameAt(SectionPos.x(node) << 4, SectionPos.z(node) << 4);
	}

	@FunctionalInterface
	public interface Preparer {
		ChunkSectionsToRender prepare(Matrix4fc modelView);
	}

	/** A section of another face. The game's terrain drawing takes its render origin as its place, relative to the camera. */
	private static final class FoldSection extends SectionRenderDispatcher.RenderSection {
		final BlockPos storageOrigin;
		final @Nullable BodySpec body;
		final @Nullable CubeFace face;
		/** Its Nether layer, in the Nether. */
		final NetherLayers.@Nullable Layer layer;
		/** Where it is drawn this frame: its place relative to the camera, in its own face's map, plus the camera's block. */
		volatile @Nullable BlockPos drawnAt;

		FoldSection(SectionRenderDispatcher dispatcher, long node) {
			dispatcher.super(0, node);
			this.storageOrigin = SectionPos.of(node).origin();
			this.layer = layerOf(node);
			Frame frame = layer != null ? null : frameOf(node);
			this.body = frame == null ? null : frame.body();
			this.face = frame == null ? null : frame.face();
		}

		@Override
		public BlockPos getRenderOrigin() {
			BlockPos at = drawnAt;
			return at != null ? at : super.getRenderOrigin();
		}
	}

	/**
	 * How one face is folded into the camera's: {@code p' = R p + t} from its map to the camera's
	 * ({@code t} whole blocks, as plots and the planet's center lie on block corners).
	 *
	 * <p>The game's terrain shader places a vertex at {@code position + (chunkPosition - cameraBlock) +
	 * (cameraBlock - camera)}. A section of the other face is given {@code chunkPosition = origin -
	 * cameraThere + cameraBlock}, where {@code cameraThere} is the camera's block brought into that face's
	 * map (whole numbers, so exact however far out the plots are); the shader then has the vertex
	 * relative to the camera in that face's axes, less the camera's fraction {@code f} taken in the
	 * camera's axes. {@code matrix} turns it into the camera's axes and puts the fraction right: {@code
	 * R (q + f - R⁻¹ f) = R q + (R f - f)}.
	 */
	private record Fold(Rot90 turn, Vector3d move, BlockPos cameraThere, Vec3 cameraExact, Matrix4f matrix) {
		static Fold of(FaceTransform from, FaceTransform into, BlockPos cameraBlock, Vec3 camera) {
			Rot90 turn = from.rotationTo(into);
			Rot90 back = turn.inverse();
			Vector3d t = from.plotToPlot(into, new Vector3d(), new Vector3d());
			Vector3d move = new Vector3d(Math.round(t.x), Math.round(t.y), Math.round(t.z));
			Vector3d there = back.apply(new Vector3d(cameraBlock.getX() - move.x, cameraBlock.getY() - move.y, cameraBlock.getZ() - move.z), new Vector3d());
			BlockPos cameraThere = new BlockPos((int) Math.round(there.x), (int) Math.round(there.y), (int) Math.round(there.z));
			Vector3d f = new Vector3d(camera.x - cameraBlock.getX(), camera.y - cameraBlock.getY(), camera.z - cameraBlock.getZ());
			Vector3d rf = turn.apply(f, new Vector3d());
			float[] m = turn.toColumnMajor3x3();
			Matrix4f rotation = new Matrix4f(m[0], m[1], m[2], 0, m[3], m[4], m[5], 0, m[6], m[7], m[8], 0, 0, 0, 0, 1);
			Matrix4f matrix = new Matrix4f().translation((float) (rf.x - f.x), (float) (rf.y - f.y), (float) (rf.z - f.z)).mul(rotation);
			Vector3d exact = back.apply(new Vector3d(camera.x - move.x, camera.y - move.y, camera.z - move.z), new Vector3d());
			return new Fold(turn, move, cameraThere, new Vec3(exact.x, exact.y, exact.z), matrix);
		}

		/** Where a section of the other face shows in the camera's map. */
		AABB shown(BlockPos origin) {
			Vector3d a = turn.apply(new Vector3d(origin.getX(), origin.getY(), origin.getZ()), new Vector3d()).add(move);
			Vector3d b = turn.apply(new Vector3d(origin.getX() + 16, origin.getY() + 16, origin.getZ() + 16), new Vector3d()).add(move);
			return new AABB(a.x, a.y, a.z, b.x, b.y, b.z);
		}
	}
}
