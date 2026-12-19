package dev.outercraft.client.compat.iris;

import org.jspecify.annotations.Nullable;

import com.mojang.blaze3d.pipeline.RenderTarget;
import com.mojang.blaze3d.pipeline.TextureTarget;
import com.mojang.renderpearl.api.GpuFormat;
import com.mojang.renderpearl.api.textures.GpuTextureView;

import net.irisshaders.iris.Iris;
import net.irisshaders.iris.pipeline.IrisRenderingPipeline;
import net.irisshaders.iris.pipeline.WorldRenderingPipeline;
import net.irisshaders.iris.targets.RenderTargets;

import dev.outercraft.client.mixin.iris.IrisRenderingPipelineAccessor;
import dev.outercraft.client.render.PackTargets;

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
	private static final dev.outercraft.debug.Costs.Meter SHADOW = dev.outercraft.client.debug.ClientCosts.meter("frame far ground shadows");

	private IrisTargets() {
	}

	public static void install() {
		PackTargets.sky = IrisTargets::sky;
		PackTargets.world = IrisTargets::world;
		PackTargets.throughPack = () -> net.irisshaders.iris.api.v0.IrisApi.getInstance().isShaderPackInUse();
		// Cloud shells overhead are drawn by the pack's cloud program, which lights and fogs them as the pack's own.
		// As Sodium's clouds are (from a mesh, positions, colors and normals): the API's CLOUDS is the game's own
		// clouds' program, which makes its cells from the game's cloud buffers and fails without them.
		net.irisshaders.iris.pipeline.IrisPipelines.assignPipeline(dev.outercraft.client.render.CloudShellRenderer.nearPipeline(),
				net.irisshaders.iris.pipeline.programs.ShaderKey.CLOUDS_SODIUM);
		// The black hole's light, as the lightning it is drawn like (without that, Iris skips it), and its shadow by the pack's plain colored program (which lays the pack's
		// haze over it as over anything solid: a pack's thick Nether haze pales it some way off).
		net.irisshaders.iris.pipeline.IrisPipelines.assignPipeline(dev.outercraft.client.nether.BlackHoleRenderer.glowPipeline(),
				net.irisshaders.iris.pipeline.programs.ShaderKey.LIGHTNING);
		net.irisshaders.iris.pipeline.IrisPipelines.assignPipeline(dev.outercraft.client.nether.BlackHoleRenderer.shadowPipeline(),
				net.irisshaders.iris.pipeline.programs.ShaderKey.BASIC_COLOR);
		// The far ground is drawn by the pack's terrain programs (its water by the pack's water program), which
		// light, shadow and fog it as the pack's own terrain, and keep its depths for the pack's later passes.
		net.irisshaders.iris.pipeline.IrisPipelines.assignPipeline(dev.outercraft.client.render.DistantBodies.groundPipeline(),
				net.irisshaders.iris.pipeline.programs.ShaderKey.TERRAIN_SOLID);
		net.irisshaders.iris.pipeline.IrisPipelines.assignPipeline(dev.outercraft.client.render.DistantBodies.cutOutPipeline(),
				net.irisshaders.iris.pipeline.programs.ShaderKey.TERRAIN_CUTOUT);
		net.irisshaders.iris.pipeline.IrisPipelines.assignPipeline(dev.outercraft.client.render.DistantBodies.waterPipeline(),
				net.irisshaders.iris.pipeline.programs.ShaderKey.TERRAIN_TRANSLUCENT);
		// And into the pack's shadow map, by its shadow program for terrain, as its own terrain is (Phase 6l).
		net.irisshaders.iris.api.v0.IrisApi.getInstance().assignPipelineShadow(dev.outercraft.client.render.DistantBodies.groundPipeline(),
				net.irisshaders.iris.api.v0.IrisShadowProgram.SHADOW_TERRAIN_CUTOUT);
		net.irisshaders.iris.api.v0.IrisApi.getInstance().assignPipelineShadow(dev.outercraft.client.render.DistantBodies.cutOutPipeline(),
				net.irisshaders.iris.api.v0.IrisShadowProgram.SHADOW_TERRAIN_CUTOUT);
		net.irisshaders.iris.api.v0.IrisApi.getInstance().registerShadowRenderCallback(
				(modelView, projection, x, y, z, partialTick) -> {
					long start = SHADOW.start();
					dev.outercraft.client.render.DistantBodies.drawShadow(modelView, projection, x, y, z);
					SHADOW.stop(start);
				});
		PackTargets.extendedBlocks = upload -> {
			boolean was = net.irisshaders.iris.vertices.ImmediateState.isRenderingLevel;
			net.irisshaders.iris.vertices.ImmediateState.isRenderingLevel = true;

			try {
				upload.run();
			} finally {
				net.irisshaders.iris.vertices.ImmediateState.isRenderingLevel = was;
			}
		};
		dev.outercraft.client.render.SpaceBackdrop.packDepth = () -> {
			RenderTargets targets = packTargets();
			return targets == null ? null : targets.getDepthTextureView(0);
		};
		PackTargets.blockMarker = (builder, block) -> {
			if (!(builder instanceof net.irisshaders.iris.vertices.BlockSensitiveBufferBuilder sensitive)) {
				return;
			}

			sensitive.endBlock();

			if (block < 0) {
				return;
			}

			// As Iris marks the game's own terrain (with Sodium): the pack's number for the block, 1 for a fluid's, and the light it gives off.
			net.minecraft.world.level.block.state.BlockState state = net.minecraft.world.level.block.Block.stateById(block);
			it.unimi.dsi.fastutil.objects.Object2IntMap<net.minecraft.world.level.block.state.BlockState> ids =
					net.irisshaders.iris.shaderpack.materialmap.WorldRenderingSettings.INSTANCE.getBlockStateIds();
			int id = ids == null ? -1 : ids.getOrDefault(state, -1);
			sensitive.beginBlock(id, (byte) (state.getFluidState().isEmpty() ? 0 : 1), (byte) state.getLightEmission(), 0, 0, 0);
		};
		PackTargets.plainBlocks = upload -> {
			net.irisshaders.iris.vertices.ImmediateState.skipExtension.set(true);

			try {
				upload.run();
			} finally {
				net.irisshaders.iris.vertices.ImmediateState.skipExtension.set(false);
			}
		};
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
		if (dev.outercraft.client.render.SpaceBackdrop.ownPicture()) {
			return dev.outercraft.client.render.SpaceBackdrop.sky(main);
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
