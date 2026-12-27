package dev.outercraft.client.compat.iris;

import org.jspecify.annotations.Nullable;

import com.mojang.blaze3d.pipeline.RenderTarget;
import com.mojang.blaze3d.pipeline.TextureTarget;
import com.mojang.renderpearl.api.GpuFormat;
import com.mojang.renderpearl.api.textures.GpuTextureView;

import it.unimi.dsi.fastutil.ints.Int2LongOpenHashMap;
import it.unimi.dsi.fastutil.objects.Object2IntMap;

import net.irisshaders.iris.Iris;
import net.irisshaders.iris.api.v0.IrisApi;
import net.irisshaders.iris.api.v0.IrisShadowProgram;
import net.irisshaders.iris.pipeline.IrisPipelines;
import net.irisshaders.iris.pipeline.IrisRenderingPipeline;
import net.irisshaders.iris.pipeline.WorldRenderingPipeline;
import net.irisshaders.iris.pipeline.programs.ShaderKey;
import net.irisshaders.iris.shaderpack.materialmap.WorldRenderingSettings;
import net.irisshaders.iris.targets.RenderTargets;
import net.irisshaders.iris.vertices.BlockSensitiveBufferBuilder;
import net.irisshaders.iris.vertices.ImmediateState;
import net.irisshaders.iris.vertices.sodium.terrain.VertexEncoderInterface;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.state.BlockState;

import dev.outercraft.client.debug.ClientCosts;
import dev.outercraft.client.mixin.iris.IrisRenderingPipelineAccessor;
import dev.outercraft.client.nether.BlackHoleRenderer;
import dev.outercraft.client.render.CloudShellRenderer;
import dev.outercraft.client.render.FarGroundRenderer;
import dev.outercraft.client.render.PackTargets;
import dev.outercraft.client.render.SpaceBackdrop;
import dev.outercraft.debug.Costs;

/**
 * OuterCraft's own drawing with a shader pack on (see {@link PackTargets}). Iris draws only what the
 * pack has programs for, so the distant bodies, the far ground and the cloud shells are drawn with
 * OuterCraft's own shaders into the pack's main color target instead (its {@code colortex0}, where
 * the pack has drawn its sky): those with the sky against a depth target of their own, so the pack
 * still takes them for sky (as the game's own sun and moon are); near cloud shells against the pack's
 * depth, among the world.
 */
public final class IrisTargets {
	/** The time spent drawing the far ground into the pack's shadow map (see Costs). */
	private static final Costs.Meter SHADOW = ClientCosts.meter("frame far ground shadows");

	private IrisTargets() {
	}

	public static void install() {
		PackTargets.sky = IrisTargets::sky;
		PackTargets.mapChanged = PackAxes::mapChanged;
		PackTargets.world = IrisTargets::world;
		PackTargets.throughPack = () -> IrisApi.getInstance().isShaderPackInUse();
		PackTargets.drawsBalls = PackPrograms::drawsBalls;
		// Cloud shells overhead are drawn by the pack's cloud program, which lights and fogs them as the pack's own.
		// As Sodium's clouds are (from a mesh, positions, colors and normals): the API's CLOUDS is the game's own
		// clouds' program, which makes its cells from the game's cloud buffers and fails without them.
		IrisPipelines.assignPipeline(CloudShellRenderer.nearPipeline(),
				ShaderKey.CLOUDS_SODIUM);
		// The black hole's light, as the lightning it is drawn like (without that, Iris skips it), and its shadow by the pack's plain colored program (which lays the pack's
		// haze over it as over anything solid: a pack's thick Nether haze pales it some way off).
		IrisPipelines.assignPipeline(BlackHoleRenderer.glowPipeline(),
				ShaderKey.LIGHTNING);
		IrisPipelines.assignPipeline(BlackHoleRenderer.shadowPipeline(),
				ShaderKey.BASIC_COLOR);
		// The far ground is drawn by the pack's terrain programs (its water by the pack's water program), which
		// light, shadow and fog it as the pack's own terrain, and keep its depths for the pack's later passes.
		IrisPipelines.assignPipeline(FarGroundRenderer.groundPipeline(),
				ShaderKey.TERRAIN_SOLID);
		IrisPipelines.assignPipeline(FarGroundRenderer.cutOutPipeline(),
				ShaderKey.TERRAIN_CUTOUT);
		IrisPipelines.assignPipeline(FarGroundRenderer.plantsPipeline(),
				ShaderKey.TERRAIN_CUTOUT);
		IrisPipelines.assignPipeline(FarGroundRenderer.waterPipeline(),
				ShaderKey.TERRAIN_TRANSLUCENT);
		// And into the pack's shadow map, by its shadow program for terrain, as its own terrain is (Phase 6l).
		IrisApi.getInstance().assignPipelineShadow(FarGroundRenderer.groundPipeline(),
				IrisShadowProgram.SHADOW_TERRAIN_CUTOUT);
		IrisApi.getInstance().assignPipelineShadow(FarGroundRenderer.cutOutPipeline(),
				IrisShadowProgram.SHADOW_TERRAIN_CUTOUT);
		IrisApi.getInstance().assignPipelineShadow(FarGroundRenderer.waterPipeline(),
				IrisShadowProgram.SHADOW_TRANSLUCENT);
		IrisApi.getInstance().registerShadowRenderCallback(
				(modelView, projection, x, y, z, partialTick) -> {
					long start = SHADOW.start();
					FarGroundRenderer.drawShadow(modelView, projection, x, y, z, IrisShadows::casts, round -> IrisShadows.castingOnABall(round, false));
					SHADOW.stop(start);
				});
		PackTargets.extendedBlocks = upload -> {
			boolean was = ImmediateState.isRenderingLevel;
			ImmediateState.isRenderingLevel = true;

			try {
				upload.run();
			} finally {
				ImmediateState.isRenderingLevel = was;
			}
		};
		SpaceBackdrop.packDepth = () -> {
			RenderTargets targets = packTargets();
			return targets == null ? null : targets.getDepthTextureView(0);
		};
		PackTargets.blockMarker = (builder, block) -> {
			if (!(builder instanceof BlockSensitiveBufferBuilder sensitive)) {
				return;
			}

			sensitive.endBlock();

			if (block >= 0) {
				long mark = markOf(block);
				sensitive.beginBlock((int) mark, (byte) (mark >> 32 & 1), (byte) (mark >> 33), 0, 0, 0);
			}
		};
		// (Iris puts another map there only when a pack's numbers aren't the same as the last one's.)
		PackTargets.blockNumbers = WorldRenderingSettings.INSTANCE::getBlockStateIds;
		PackTargets.sectionMarker = (renderer, state, fluid, x, y, z) -> {
			Object2IntMap<BlockState> ids = WorldRenderingSettings.INSTANCE.getBlockStateIds();

			// As Iris's own marking of Sodium's builder (its MixinChunkMeshBuildTask): a fluid by its block's number, 1 for a fluid.
			if (ids != null && renderer instanceof VertexEncoderInterface encoder) {
				BlockState marked = fluid ? state.getFluidState().createLegacyBlock() : state;
				encoder.beginBlock(ids.getOrDefault(marked, -1), (byte) (fluid ? 1 : 0), (byte) state.getLightEmission(), x, y, z);
			}
		};
	}

	/**
	 * What {@link #markOf} said of each block so far, and whose numbers those are: the far ground is of a few dozen kinds of
	 * block, and asking the pack's map of all of them for each side took more than half of a patch's laying out (2026-12-24).
	 */
	private static final Int2LongOpenHashMap MARKS = new Int2LongOpenHashMap();
	private static @Nullable Object2IntMap<BlockState> marksOf;

	/** As Iris marks the game's own terrain (with Sodium): the pack's number for the block (bits 0 to 31), 1 for a fluid's (bit 32), and the light it gives off (above). */
	private static long markOf(int block) {
		Object2IntMap<BlockState> ids = WorldRenderingSettings.INSTANCE.getBlockStateIds();

		if (ids != marksOf) {
			MARKS.clear();
			marksOf = ids;
		}

		long known = MARKS.getOrDefault(block, -1L);

		if (known >= 0) {
			return known;
		}

		BlockState state = Block.stateById(block);
		long mark = (ids == null ? -1 : ids.getOrDefault(state, -1)) & 0xFFFFFFFFL | (state.getFluidState().isEmpty() ? 0L : 1L) << 32 | (long) state.getLightEmission() << 33;
		MARKS.put(block, mark);
		return mark;
	}

	private static @Nullable RenderTargets packTargets() {
		WorldRenderingPipeline pipeline = Iris.getPipelineManager().getPipelineNullable();
		return pipeline instanceof IrisRenderingPipeline iris ? ((IrisRenderingPipelineAccessor) iris).outercraft$renderTargets() : null;
	}

	/** A target drawing into the pack's main color, with a given depth. */
	private static final class Into extends TextureTarget {
		@Nullable GpuTextureView color, depth;

		Into(String label, int width, int height, boolean ownDepth) {
			super(label, width, height, null, ownDepth ? GpuFormat.D32_FLOAT : null);
		}

		@Override
		public @Nullable GpuTextureView getColorTextureView() {
			return color;
		}

		@Override
		public @Nullable GpuTextureView getDepthTextureView() {
			return depth != null ? depth : super.getDepthTextureView();
		}

		@Override
		public com.mojang.renderpearl.api.textures.@Nullable GpuTexture getDepthTexture() {
			return depth != null ? depth.texture() : super.getDepthTexture();
		}
	}

	private static @Nullable Into skyTarget, worldTarget;

	private static RenderTarget sky(RenderTarget main) {
		// Out in space, the bodies go into a picture of their own, laid over the pack's sky once it is done.
		if (SpaceBackdrop.ownPicture()) {
			return SpaceBackdrop.sky(main);
		}

		RenderTargets targets = packTargets();

		if (targets == null) {
			return main;
		}

		if (skyTarget == null || skyTarget.width != main.width || skyTarget.height != main.height) {
			if (skyTarget != null) {
				skyTarget.destroyBuffers();
			}

			skyTarget = new Into("OuterCraft sky with a shader pack", main.width, main.height, true);
		}

		skyTarget.color = targets.get(0).getTextureView(false, false);
		return skyTarget;
	}

	private static RenderTarget world(RenderTarget main) {
		RenderTargets targets = packTargets();

		if (targets == null) {
			return main;
		}

		if (worldTarget == null) {
			worldTarget = new Into("OuterCraft world with a shader pack", main.width, main.height, false);
		}

		worldTarget.color = targets.get(0).getTextureView(false, false);
		worldTarget.depth = targets.getDepthTextureView(0);
		return worldTarget;
	}
}
