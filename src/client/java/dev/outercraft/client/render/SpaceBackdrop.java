package dev.outercraft.client.render;

import java.util.Optional;
import java.util.OptionalDouble;
import java.util.function.Supplier;

import org.joml.Vector4f;
import org.jspecify.annotations.Nullable;

import com.mojang.blaze3d.pipeline.RenderTarget;
import com.mojang.blaze3d.pipeline.TextureTarget;
import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.blaze3d.vertex.DefaultVertexFormat;
import com.mojang.renderpearl.api.GpuFormat;
import com.mojang.renderpearl.api.buffers.GpuBuffer;
import com.mojang.renderpearl.api.commands.RenderPass;
import com.mojang.renderpearl.api.pipeline.BindGroupLayout;
import com.mojang.renderpearl.api.pipeline.BlendFunction;
import com.mojang.renderpearl.api.pipeline.ColorTargetState;
import com.mojang.renderpearl.api.pipeline.PrimitiveTopology;
import com.mojang.renderpearl.api.pipeline.RenderPipeline;
import com.mojang.renderpearl.api.pipeline.UniformType;
import com.mojang.renderpearl.api.textures.FilterMode;
import com.mojang.renderpearl.api.textures.GpuTextureView;

import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.BindGroupLayouts;
import net.minecraft.client.renderer.RenderPipelines;
import net.minecraft.client.renderer.state.level.CameraRenderState;
import net.minecraft.world.phys.Vec3;

import dev.outercraft.OuterCraft;
import dev.outercraft.client.ClientSystem;
import dev.outercraft.universe.Interstellar;
import dev.outercraft.universe.UniverseDimension;

/**
 * The sky with a shader pack on. A pack draws its own sky (its colors, its stars, its haze) and lays its
 * fog and glow over the picture after; out in space that turned the black of space a hazy gray over
 * everything far off, and on a body with no air it drew a bright blue sky by day (Phase 6l). Once the
 * pack has finished its picture, wherever it left only sky, OuterCraft's sky ({@link AtmosphereSky}) is
 * laid over it as far as the air along each line of sight is thin, and below the camera's horizon (past an
 * edge, where the pack's sky has a band and a line at the horizon of its own, unless OuterCraft has made it
 * go on there, see {@code PackSourcePatches}): going up, the pack's sky
 * gives way to space's black and stars gradually (Phase 6m, asked for on 2026-12-08); out in space, or on
 * a body without air, only space is left. What the pack drew of the world (the ground, a station, an
 * asteroid) stays as the pack drew it.
 *
 * <p>Once the air has thinned some way (and in space), the bodies OuterCraft draws with the sky go into a
 * picture of their own, against black, laid over with the sky, rather than into the pack's sky, which
 * would dim them with it. A body in front of the ground of the planet the camera is at (its twin, passing before it) is
 * laid over that too: there the pack's depth and the picture's own are the same (see {@code DistantBodies.coverGround}).
 *
 * <p>In an eclipse the pack's picture is dimmed too, and its sky gives way to OuterCraft's as in thin air (see {@link EclipseLight}).
 *
 * <p>The outlines of what the pack drew: its own sky is black up there (see {@code PackSourcePatches}), and packs smooth
 * edges by mixing the two, some sharpening them after, so clouds and hills against the blue air had thin dark outlines (black ones
 * with Sildur's, seen on 2026-12-24). There what of a pixel is the pack's black sky, told by how much darker it is than what lies
 * inward of it, is made up with OuterCraft's sky.
 */
public final class SpaceBackdrop {
	private SpaceBackdrop() {
	}

	/** The pack's depth, when a pack is on (set by the shader-pack support). */
	public static volatile Supplier<@Nullable GpuTextureView> packDepth = () -> null;

	private static final RenderPipeline BACKDROP = RenderPipelines.register(RenderPipeline.builder()
			.withBindGroupLayout(AtmosphereSky.INFO)
			.withBindGroupLayout(BindGroupLayouts.SAMPLER0_SAMPLER1_SAMPLER2)
			.withBindGroupLayout(BindGroupLayout.builder().withUniform("Picture", UniformType.COMBINED_IMAGE_SAMPLER).withUniform("Levels", UniformType.COMBINED_IMAGE_SAMPLER).build())
			.withLocation(OuterCraft.id("pipeline/space_backdrop"))
			.withVertexShader(OuterCraft.id("core/atmosphere"))
			.withFragmentShader(OuterCraft.id("core/space_backdrop"))
			.withColorTargetState(new ColorTargetState(BlendFunction.TRANSLUCENT_PREMULTIPLIED_ALPHA))
			.withVertexBinding(0, DefaultVertexFormat.POSITION_TEX)
			.withPrimitiveTopology(PrimitiveTopology.QUADS)
			.withCull(false)
			.build());

	/** The depth of the sky: nothing drawn there (the game's depth runs from 1 near to 0 far off). */
	private static final float SKY_DEPTH = 0f;

	private static @Nullable TextureTarget sky;
	/** The pack's picture before anything is laid over it, for its outlines. */
	private static @Nullable TextureTarget picture;
	/** Whether the bodies were drawn into {@link #sky} this frame (the backdrop is laid only then). */
	private static boolean drawnThisFrame;

	/** For tests: whether the backdrop was laid over the pack's picture in the last frame. */
	public static volatile boolean laidLastFrame;

	/** Above this much of the way to space's black, the bodies go into a picture of their own (see the class's description). */
	private static final float OWN_PICTURE_FROM = 0.05f;

	/** Whether OuterCraft's sky is laid over the pack's: in the universe, with a pack on. */
	public static boolean wanted() {
		Minecraft minecraft = Minecraft.getInstance();

		if (minecraft.level == null || !UniverseDimension.is(minecraft.level) || !PackTargets.throughPack.getAsBoolean()) {
			return false;
		}

		Vec3 camera = minecraft.gameRenderer.mainCamera().position();
		return ClientSystem.current().frameAt(camera.x, camera.y, camera.z) != null || Interstellar.isIn(camera.x, camera.y, camera.z);
	}

	/** Whether the bodies go into a picture of their own this frame: out of the air some way, in space, on a body without air, or in an eclipse. */
	public static boolean ownPicture() {
		Minecraft minecraft = Minecraft.getInstance();
		return wanted() && (EclipseLight.dark() > 0 || DistantBodies.spaceness(minecraft.level, minecraft.gameRenderer.mainCamera()) >= OWN_PICTURE_FROM);
	}

	/**
	 * What the bodies are drawn into this frame, in place of the pack's sky: a picture of their own
	 * the size of {@code main}, cleared to black and see-through, nothing in its depth.
	 */
	public static RenderTarget sky(RenderTarget main) {
		sky = sized(sky, "OuterCraft space behind a shader pack", main, GpuFormat.D32_FLOAT);

		// Alpha none: what is drawn in it marks where it is (see space_backdrop.fsh).
		RenderSystem.getDevice().createCommandEncoder().clearColorTexture(sky.getColorTexture(), new Vector4f(0, 0, 0, 0));
		RenderSystem.getDevice().createCommandEncoder().clearDepthTexture(sky.getDepthTexture(), SKY_DEPTH);
		drawnThisFrame = true;
		return sky;
	}

	/** That target if it is as large as {@code main}, else a new one that is. */
	private static TextureTarget sized(@Nullable TextureTarget target, String name, RenderTarget main, @Nullable GpuFormat depth) {
		if (target != null && target.width == main.width && target.height == main.height) {
			return target;
		}

		if (target != null) {
			target.destroyBuffers();
		}

		return new TextureTarget(name, main.width, main.height, GpuFormat.RGBA8_UNORM, depth);
	}

	/** The pack has finished its picture (in the game's main target): space laid over wherever it left only sky. */
	public static void afterTheWorld(CameraRenderState camera) {
		boolean drawn = drawnThisFrame;
		drawnThisFrame = false;
		laidLastFrame = false;

		if (!wanted()) {
			return;
		}

		GpuTextureView depth = packDepth.get();
		RenderTarget main = Minecraft.getInstance().gameRenderer.mainRenderTarget();

		if (depth == null || main.getColorTextureView() == null) {
			return;
		}

		// The bodies went into the pack's sky this frame: nothing of theirs to lay over it.
		if (!drawn) {
			sky(main);
			drawnThisFrame = false;
		}

		GpuBuffer settings = AtmosphereSky.write(camera, SKY_DEPTH, true);

		if (settings == null) {
			return;
		}

		// (Read only where the pack's sky has gone dark, and in an eclipse, as the light levels are: see space_backdrop.fsh.)
		RenderTarget before = sky;
		GpuTextureView levels = sky.getColorTextureView();

		if (EclipseLight.dark() > 0) {
			levels = EclipseLight.levels();
		} else {
			EclipseLight.done();
		}

		if (ownPicture()) {
			before = picture = sized(picture, "OuterCraft picture before space is laid over it", main, null);
			RenderSystem.getDevice().createCommandEncoder().copyTextureToTexture(main.getColorTexture(), picture.getColorTexture(), 0, 0, 0, 0, 0, main.width, main.height);
		}

		RenderSystem.AutoStorageIndexBuffer quadIndices = RenderSystem.getSequentialBuffer(PrimitiveTopology.QUADS);

		try (RenderPass pass = RenderSystem.getDevice().createCommandEncoder()
				.createRenderPass(() -> "OuterCraft sky over a shader pack's", main.getColorTextureView(), Optional.empty(), null, OptionalDouble.empty())) {
			pass.setPipeline(RenderSystem.getCompiledPipeline(BACKDROP));
			pass.setVertexBuffer(0, AtmosphereSky.screen().slice());
			pass.setIndexBuffer(quadIndices.getBuffer(6), quadIndices.type());
			pass.setUniform("Sampler0", sky.getColorTextureView(), RenderSystem.getSamplerCache().getClampToEdge(FilterMode.NEAREST));
			pass.setUniform("Sampler1", depth, RenderSystem.getSamplerCache().getClampToEdge(FilterMode.NEAREST));
			pass.setUniform("Sampler2", sky.getDepthTextureView(), RenderSystem.getSamplerCache().getClampToEdge(FilterMode.NEAREST));
			pass.setUniform("Picture", before.getColorTextureView(), RenderSystem.getSamplerCache().getClampToEdge(FilterMode.NEAREST));
			pass.setUniform("Levels", levels, RenderSystem.getSamplerCache().getClampToEdge(FilterMode.NEAREST));
			pass.setUniform("AtmosphereInfo", settings);
			GalaxySky.bind(pass);
			pass.drawIndexed(6, 1, 0, 0, 0);
		}

		AtmosphereSky.rotate();
		laidLastFrame = true;
	}
}
