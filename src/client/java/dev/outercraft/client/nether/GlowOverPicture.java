package dev.outercraft.client.nether;

import java.util.Optional;
import java.util.OptionalDouble;

import org.joml.Matrix4f;
import org.joml.Vector3d;
import org.joml.Vector3f;
import org.jspecify.annotations.Nullable;

import com.mojang.blaze3d.buffers.Std140Builder;
import com.mojang.blaze3d.pipeline.RenderTarget;
import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.blaze3d.vertex.DefaultVertexFormat;
import com.mojang.renderpearl.api.buffers.GpuBuffer;
import com.mojang.renderpearl.api.buffers.GpuBufferSlice;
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
import net.minecraft.client.renderer.MappableRingBuffer;
import net.minecraft.client.renderer.RenderPipelines;
import net.minecraft.client.renderer.state.level.CameraRenderState;

import dev.outercraft.OuterCraft;
import dev.outercraft.client.render.AtmosphereSky;
import dev.outercraft.client.render.FarGroundRenderer;
import dev.outercraft.client.render.PackTargets;
import dev.outercraft.client.render.SpaceBackdrop;
import dev.outercraft.nether.BlackHole;

/**
 * The black hole's jets and glow, and the Nether's gateways' coronas, worked out for each pixel over the finished
 * picture (asked for on 2026-12-17: the black hole's bent light, worked out over the finished picture, shows with every
 * shader pack tried, but its jets and corona, drawn into the world as lightning is, did not). Drawn as the black hole's
 * bending is ({@link BlackHoleLens}, just before it, so that it bends them too): after the world and any pack's last
 * pass, light added to the picture, hidden only where the picture's depths have something solid nearer.
 *
 * <ul>
 * <li>its jets: out of its poles, a white-blue core in a wider, fainter sheath, widening and fading along their length,
 * knots of brighter light running out along them;</li>
 * <li>its glow: orange, wide and faint round it, brightest by its shadow;</li>
 * <li>each gateway's corona (up to {@link #GATES} of the nearest): its star's color, brightest at the sphere's edge,
 * fading out to five times its radius.</li>
 * </ul>
 */
public final class GlowOverPicture {
	/** How many gateways' coronas are drawn at most (the nearest). */
	public static final int GATES = 16;

	private static final BindGroupLayout INFO = BindGroupLayout.builder().withUniform("GlowInfo", UniformType.UNIFORM_BUFFER).build();
	private static final int SIZE = 64 + 4 * 16 + 2 * GATES * 16;

	private static final RenderPipeline GLOW = RenderPipelines.register(RenderPipeline.builder()
			.withBindGroupLayout(INFO)
			.withBindGroupLayout(BindGroupLayouts.SAMPLER0)
			.withLocation(OuterCraft.id("pipeline/glow_over_picture"))
			.withVertexShader(OuterCraft.id("core/atmosphere"))
			.withFragmentShader(OuterCraft.id("core/glow_over_picture"))
			.withColorTargetState(new ColorTargetState(BlendFunction.LIGHTNING))
			.withVertexBinding(0, DefaultVertexFormat.POSITION_TEX)
			.withPrimitiveTopology(PrimitiveTopology.QUADS)
			.withCull(false)
			.build());

	/**
	 * Set by {@link BlackHoleRenderer} each frame it is near enough: the way to it from the camera, in its own measure
	 * (its horizon 6), how many world blocks to each of those, and its spin axis (the jets') in the camera's map.
	 */
	static boolean hole;
	static final Vector3d holeAt = new Vector3d();
	static double holeToWorld = 1;
	static final Vector3f jetAxis = new Vector3f();
	/** Whether it has jets: only where it is fed, the Nether's (2026-12-19); not the one between the stars. */
	static boolean jets;

	/** Set by {@link GatewayRenderer} each frame: the nearest gateways' places from the camera (blocks), radii and colors. */
	private static final float[] gates = new float[GATES * 8];
	private static int gateCount;

	private static @Nullable MappableRingBuffer info;

	/** For tests: whether the jets or a corona were drawn in the last frame, and how many coronas. */
	public static volatile boolean drawnLastFrame;
	public static volatile int coronasLastFrame;

	private GlowOverPicture() {
	}

	/** A gateway seen this frame: kept if among the nearest {@link #GATES}. */
	static void gateway(double x, double y, double z, float radius, Vector3f tint) {
		double distance = Math.sqrt(x * x + y * y + z * z);
		int at = gateCount;

		if (gateCount == GATES) {
			// Over the farthest kept, if nearer.
			at = -1;
			double farthest = distance;

			for (int i = 0; i < GATES; i++) {
				double d = Math.sqrt(gates[8 * i] * gates[8 * i] + gates[8 * i + 1] * gates[8 * i + 1] + gates[8 * i + 2] * gates[8 * i + 2]);

				if (d > farthest) {
					farthest = d;
					at = i;
				}
			}

			if (at < 0) {
				return;
			}
		} else {
			gateCount++;
		}

		gates[8 * at] = (float) x;
		gates[8 * at + 1] = (float) y;
		gates[8 * at + 2] = (float) z;
		gates[8 * at + 3] = radius;
		gates[8 * at + 4] = tint.x;
		gates[8 * at + 5] = tint.y;
		gates[8 * at + 6] = tint.z;
		gates[8 * at + 7] = 0;
	}

	/** The world drawn (with a pack, its last pass too): the glows added over the picture, if any this frame. */
	public static void afterTheWorld(CameraRenderState camera) {
		boolean withHole = hole;
		int count = gateCount;
		hole = false;
		gateCount = 0;
		drawnLastFrame = false;
		coronasLastFrame = 0;

		if (!withHole && count == 0) {
			return;
		}

		RenderTarget main = Minecraft.getInstance().gameRenderer.mainRenderTarget();
		boolean pack = PackTargets.throughPack.getAsBoolean();
		GpuTextureView depth = pack ? SpaceBackdrop.packDepth.get() : main.getDepthTextureView();

		if (depth == null || main.getColorTextureView() == null) {
			return;
		}

		Matrix4f screenToWorld = new Matrix4f(camera.projectionMatrix).mul(camera.viewRotationMatrix).invert();
		double time = Minecraft.getInstance().level == null ? 0 : (Minecraft.getInstance().level.getGameTime() % 1_000_000)
				+ Minecraft.getInstance().getDeltaTracker().getGameTimeDeltaPartialTick(false);

		if (info == null) {
			info = new MappableRingBuffer(() -> "OuterCraft glow over the picture", GpuBuffer.USAGE_UNIFORM | GpuBuffer.USAGE_MAP_WRITE, SIZE);
		}

		GpuBuffer buffer = info.currentBuffer();

		try (GpuBufferSlice.MappedView view = buffer.map(false, true)) {
			Std140Builder std = Std140Builder.intoBuffer(view.data())
					.putMat4f(screenToWorld)
					.putVec4((float) holeAt.x, (float) holeAt.y, (float) holeAt.z, (float) holeToWorld)
					.putVec4(jetAxis.x, jetAxis.y, jetAxis.z, withHole ? 1 : 0)
					.putVec4((float) BlackHole.SHADOW, (float) BlackHole.DISK_OUTER, jets ? (float) BlackHole.JET_RADIUS : 0, 240)
					.putVec4((float) time, count, FarGroundRenderer.fogStart, FarGroundRenderer.fogCull);

			for (int i = 0; i < 2 * GATES; i++) {
				std.putVec4(gates[4 * i], gates[4 * i + 1], gates[4 * i + 2], gates[4 * i + 3]);
			}
		}

		RenderSystem.AutoStorageIndexBuffer quadIndices = RenderSystem.getSequentialBuffer(PrimitiveTopology.QUADS);
		GpuBuffer screen = AtmosphereSky.screen();

		try (RenderPass pass = RenderSystem.getDevice().createCommandEncoder()
				.createRenderPass(() -> "OuterCraft glow over the picture", main.getColorTextureView(), Optional.empty(), null, OptionalDouble.empty())) {
			pass.setPipeline(RenderSystem.getCompiledPipeline(GLOW));
			pass.setVertexBuffer(0, screen.slice());
			pass.setIndexBuffer(quadIndices.getBuffer(6), quadIndices.type());
			pass.setUniform("Sampler0", depth, RenderSystem.getSamplerCache().getClampToEdge(FilterMode.NEAREST));
			pass.setUniform("GlowInfo", buffer);
			pass.drawIndexed(6, 1, 0, 0, 0);
		}

		info.rotate();
		drawnLastFrame = true;
		coronasLastFrame = count;
	}
}
