package dev.outercraft.client.render;

import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.function.BooleanSupplier;
import java.util.function.Consumer;
import java.util.function.Supplier;
import java.util.function.UnaryOperator;

import org.joml.Matrix3dc;
import org.joml.Vector3dc;
import org.jspecify.annotations.Nullable;

import com.mojang.blaze3d.pipeline.RenderTarget;
import com.mojang.blaze3d.vertex.BufferBuilder;
import com.mojang.renderpearl.api.GpuFormat;
import com.mojang.renderpearl.api.pipeline.ColorTargetState;
import com.mojang.renderpearl.api.pipeline.RenderPipeline;
import com.mojang.renderpearl.api.textures.GpuTextureView;
import com.mojang.renderpearl.api.vertex.VertexFormat;

/**
 * Where OuterCraft's own drawing (the distant bodies, the far ground, cloud shells) goes. Usually the
 * game's main target. A shader pack (Iris) draws the world into targets of its own instead, through
 * its own programs, and leaves out what it has none for; there OuterCraft draws, with its own
 * shaders, straight into the pack's main color target (see {@code compat/iris}).
 */
public final class PackTargets {
	/** For what is drawn with the sky (behind everything): the pack's color and a depth target of OuterCraft's own. */
	public static volatile UnaryOperator<RenderTarget> sky = UnaryOperator.identity();
	/** For what is drawn among the world (near cloud shells): the pack's color and its depth. */
	public static volatile UnaryOperator<RenderTarget> world = UnaryOperator.identity();
	/**
	 * Whether OuterCraft's drawing that a pack has programs for (cloud shells, the far ground) goes through
	 * them now, into the game's target as the game's own drawing does, for the pack to light and fog.
	 */
	public static volatile BooleanSupplier throughPack = () -> false;
	/** Whether planets can be drawn as balls now: a shader pack's own programs draw the ground, and OuterCraft can't make every pack's bend it. */
	public static volatile BooleanSupplier drawsBalls = () -> true;
	/**
	 * Runs the making of a vertex buffer laid out as blocks are, for a shader pack's drawing: the pack wants
	 * more of each vertex (its normal, the middle of its texture, ...), which it adds itself as the buffer is
	 * made (Iris does so only while the world is being drawn, and a pack is on).
	 */
	public static volatile Consumer<Runnable> extendedBlocks = Runnable::run;

	/**
	 * Says which block the next quads put into a buffer laid out for a pack ({@link #extendedBlocks}) are of
	 * (by {@link net.minecraft.world.level.block.Block#getId}; -1 for none), so the pack draws them as it draws
	 * that block (water as its water, leaves waving), as it does the game's own terrain.
	 */
	public static volatile BlockMarker blockMarker = (builder, block) -> {
	};
	/**
	 * What {@link #blockMarker} takes a block's number from now, or null: another object for each pack with numbers of its own. What was
	 * put into buffers with one pack's numbers is some other block to another pack.
	 */
	public static volatile Supplier<@Nullable Object> blockNumbers = () -> null;

	@FunctionalInterface
	public interface BlockMarker {
		void mark(BufferBuilder builder, int block);
	}

	/**
	 * Says which block the next quads a Sodium block or fluid renderer builds into a section are of, for a pack (as
	 * {@link #blockMarker}). Iris marks each block where Sodium's own builder renders it; the cells OuterCraft builds
	 * itself (on an edge, or a neighboring face's turned into place) are rendered from elsewhere, and took whatever
	 * block came before, so a pack drew some of them as grass or leaves, waving in the wind (2026-12-20).
	 */
	public static volatile SectionMarker sectionMarker = (renderer, state, fluid, x, y, z) -> {
	};

	@FunctionalInterface
	public interface SectionMarker {
		/** @param renderer Sodium's block renderer, or (with {@code fluid}) its fluid renderer */
		void mark(Object renderer, net.minecraft.world.level.block.state.BlockState state, boolean fluid, int x, int y, int z);
	}

	/**
	 * Told as the player goes from one map into another (over an edge, into space): the turn from the old map's axes to the
	 * new one's, and a place in the old map with the same place in the new. For packs that take the last picture into the
	 * next (see {@code compat/iris/PackAxes}).
	 */
	public static volatile MapChange mapChanged = (turned, here, there) -> {
	};

	@FunctionalInterface
	public interface MapChange {
		void changed(Matrix3dc turned, Vector3dc here, Vector3dc there);
	}

	private PackTargets() {
	}

	private static final Map<RenderPipeline, Map<GpuFormat, RenderPipeline>> COPIES = new HashMap<>();

	/**
	 * {@code pipeline} for drawing into {@code target}. A pipeline is made for one color format (the
	 * game's main target's), and a pack's targets have others: there, a copy made for its format.
	 */
	public static RenderPipeline pipeline(RenderPipeline pipeline, RenderTarget target) {
		GpuTextureView view = target.getColorTextureView();
		ColorTargetState state = pipeline.getColorTargetStates().isEmpty() ? null : pipeline.getColorTargetStates().getFirst();

		if (view == null || state == null || view.texture().getFormat() == state.format()) {
			return pipeline;
		}

		GpuFormat format = view.texture().getFormat();
		return COPIES.computeIfAbsent(pipeline, p -> new HashMap<>()).computeIfAbsent(format, f -> copy(pipeline, f));
	}

	private static RenderPipeline copy(RenderPipeline pipeline, GpuFormat format) {
		List<@Nullable ColorTargetState> states = pipeline.getColorTargetStates();
		ColorTargetState[] targets = new ColorTargetState[ColorTargetState.MAX_COLOR_TARGETS];

		for (int i = 0; i < states.size(); i++) {
			ColorTargetState state = states.get(i);
			targets[i] = state == null ? null : new ColorTargetState(state.blendFunction(), i == 0 ? format : state.format(), state.writeMask());
		}

		VertexFormat[] vertices = new VertexFormat[16];

		for (int i = 0; i < pipeline.getVertexFormatBindings().size(); i++) {
			vertices[i] = pipeline.getVertexFormatBinding(i);
		}

		RenderPipeline.Snippet snippet = new RenderPipeline.Snippet(pipeline.getShaders(), Optional.of(pipeline.getShaderDefines()), Optional.of(pipeline.getBindGroupLayouts()),
				targets, states.size(), Optional.ofNullable(pipeline.getDepthStencilState()), Optional.of(pipeline.getPolygonMode()), Optional.of(pipeline.isCull()), vertices,
				Optional.of(pipeline.getPrimitiveTopology()), pipeline.pushConstantSize());
		return RenderPipeline.builder(snippet).withLocation(pipeline.getLocation().withSuffix("/" + format.name().toLowerCase(Locale.ROOT))).build();
	}
}
