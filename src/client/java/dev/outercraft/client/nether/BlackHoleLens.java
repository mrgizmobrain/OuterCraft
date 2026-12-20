package dev.outercraft.client.nether;

import java.util.Optional;
import java.util.OptionalDouble;

import org.joml.Matrix4f;
import org.joml.Vector3d;
import org.joml.Vector3f;
import org.joml.Vector4f;
import org.jspecify.annotations.Nullable;

import com.mojang.blaze3d.buffers.Std140Builder;
import com.mojang.blaze3d.pipeline.RenderTarget;
import com.mojang.blaze3d.pipeline.TextureTarget;
import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.blaze3d.vertex.DefaultVertexFormat;
import com.mojang.renderpearl.api.GpuFormat;
import com.mojang.renderpearl.api.buffers.GpuBuffer;
import com.mojang.renderpearl.api.buffers.GpuBufferSlice;
import com.mojang.renderpearl.api.commands.RenderPass;
import com.mojang.renderpearl.api.pipeline.BindGroupLayout;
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
import dev.outercraft.client.render.PackTargets;
import dev.outercraft.client.render.SpaceBackdrop;
import dev.outercraft.nether.BlackHole;
import dev.outercraft.physics.LightBending;

/**
 * The black hole's bending of light (Phase 7e, asked for on 2026-12-15: "light warping around the black hole, so the
 * blocks behind the black hole look warped"), laid over the finished picture: what is behind it is drawn where its
 * light reaches the camera after passing it, as a point mass bends light (see {@code black_hole_lens.fsh}). What is
 * straight behind it is spread into a ring round its shadow, the ring of light gone round it; round that, the islands,
 * the floor and the roof behind it are pushed out and curved round it, over a wide part of the view up close. Anything
 * nearer than it is left alone. Its disk's far side, drawn flat behind it, is bent up over and under the shadow too.
 *
 * <p>Exactly, since 2026-12-16 (asked for: "is the current black hole light bending mathematically accurate to the real
 * world and if not could it be done cheaply?", and all four fixes chosen): where light seen round it comes from is
 * looked up in a table worked out for how far off the camera is ({@link LightBending}), as a Schwarzschild black hole
 * bends it, so its shadow and ring of light are as big as they are and light near the shadow goes round it once and
 * more; what is not far behind it is bent less, by the share of the way from it that it lies (from the picture's
 * depths), so nothing jumps where the floor passes its distance; its shadow is drawn here, as big as it is; and its disk
 * is followed ray by ray, its far side bent up over and under the shadow and thin images of it within, its light
 * shifted and brightened by its gas's speed and dimmed by its pull ({@link #BEAMING}).
 */
public final class BlackHoleLens {
	/** Its mass in blocks (G = c = 1): its horizon is at twice it. Lengths for {@link LightBending} are in it. */
	private static final double MASS = BlackHole.HORIZON / 2;
	/**
	 * How far out round it the bending is drawn: as many Einstein radii as this (for what is far behind it, the weak
	 * bending's {@code sqrt(4 MASS / d)}; it fades out toward there), at most this many radians; and at least as far as
	 * its disk can be seen.
	 */
	private static final double OUT_TO = 12, MOST_OUT = 2.6;
	/** Past how far off (blocks) it fades out, and is gone. */
	static final double FADE_FROM = 2000, FADE_TO = 4000;
	/** Its table: how many entries, and how closely they crowd toward the shadow's edge (see LightBending.table). */
	private static final int ENTRIES = 512;
	private static final double SPACING = 16;
	/**
	 * How strongly its disk's gas's speed and its pull shift and brighten its light: 1 as they really do (the side
	 * coming toward one many times brighter and bluer at its inner edge), 0 not at all. (The film Interstellar left it out.)
	 */
	private static final double BEAMING = 1;

	private static final BindGroupLayout INFO = BindGroupLayout.builder().withUniform("LensInfo", UniformType.UNIFORM_BUFFER).build();
	private static final int SIZE = 2 * 64 + 8 * 16 + ENTRIES * 4;

	private static final RenderPipeline COPY = RenderPipelines.register(RenderPipeline.builder()
			.withBindGroupLayout(BindGroupLayouts.SAMPLER0)
			.withLocation(OuterCraft.id("pipeline/black_hole_copy"))
			.withVertexShader(OuterCraft.id("core/atmosphere"))
			.withFragmentShader(OuterCraft.id("core/black_hole_copy"))
			.withColorTargetState(ColorTargetState.DEFAULT)
			.withVertexBinding(0, DefaultVertexFormat.POSITION_TEX)
			.withPrimitiveTopology(PrimitiveTopology.QUADS)
			.withCull(false)
			.build());
	private static final RenderPipeline LENS = RenderPipelines.register(RenderPipeline.builder()
			.withBindGroupLayout(INFO)
			.withBindGroupLayout(BindGroupLayouts.SAMPLER0_SAMPLER1)
			.withLocation(OuterCraft.id("pipeline/black_hole_lens"))
			.withVertexShader(OuterCraft.id("core/atmosphere"))
			.withFragmentShader(OuterCraft.id("core/black_hole_lens"))
			.withColorTargetState(ColorTargetState.DEFAULT)
			.withVertexBinding(0, DefaultVertexFormat.POSITION_TEX)
			.withPrimitiveTopology(PrimitiveTopology.QUADS)
			.withCull(false)
			.build());

	/**
	 * Set by {@link BlackHoleRenderer} each frame it draws the black hole: the way to it from the camera (in its own
	 * measure, its horizon 6 blocks), how much smaller it is drawn, whether to bend, how far it really is in the world,
	 * its disk's axes in the camera's map, and whether the camera is in the Nether and in its roof (upside down).
	 */
	static final Vector3d offset = new Vector3d();
	static float drawnScale = 1;
	static boolean wanted, inNether, turned;
	static double worldDistance;
	static final Vector3f diskE1 = new Vector3f(), diskE2 = new Vector3f();

	/** The table last worked out, and for how far off and how far round. */
	private static float @Nullable [] table;
	private static double tableFor = Double.NaN, tableSpan = Double.NaN;

	private static @Nullable TextureTarget copy;
	private static @Nullable MappableRingBuffer info;

	/** For tests: whether its light was bent in the last frame, and where its ring of light was (radians from it). */
	public static volatile boolean bentLastFrame;
	public static volatile double einsteinRadius;

	private BlackHoleLens() {
	}

	/** The world drawn: its light bent over the picture, if it was drawn this frame. */
	public static void afterTheWorld(CameraRenderState camera) {
		boolean now = wanted;
		wanted = false;
		bentLastFrame = false;
		double d = offset.length();

		if (!now || strength(d) <= 0) {
			return;
		}

		RenderTarget main = Minecraft.getInstance().gameRenderer.mainRenderTarget();
		boolean pack = PackTargets.throughPack.getAsBoolean();
		GpuTextureView depth = pack ? SpaceBackdrop.packDepth.get() : main.getDepthTextureView();

		if (depth == null || main.getColorTextureView() == null) {
			return;
		}

		if (copy == null || copy.width != main.width || copy.height != main.height) {
			if (copy != null) {
				copy.destroyBuffers();
			}

			copy = new TextureTarget("OuterCraft picture behind the black hole", main.width, main.height, GpuFormat.RGBA8_UNORM, null);
		}

		Matrix4f viewProj = new Matrix4f(camera.projectionMatrix).mul(camera.viewRotationMatrix);
		Matrix4f screenToWorld = new Matrix4f(viewProj).invert();
		Vector4f middle = viewProj.transform(new Vector4f((float) offset.x * drawnScale, (float) offset.y * drawnScale, (float) offset.z * drawnScale, 1));

		double r = d / MASS;

		if (middle.w <= 0 && !allRound(d)) {
			// Behind the camera, and not near enough to bend what is in front: nothing.
			return;
		}

		double fade = strength(d);
		double shadow = LightBending.shadowAngle(r);
		double disk = diskSeenTo(r);
		// Near it (and within it) all round.
		double window = allRound(d) ? Math.PI : Math.min(Math.PI, Math.max(disk, Math.min(MOST_OUT, OUT_TO * Math.sqrt(4 / r))));
		double span = window - shadow;

		// Worked out again when the camera has come some way nearer or farther (a few milliseconds).
		if (table == null || Math.abs(r / tableFor - 1) > 0.003 || Math.abs(span / tableSpan - 1) > 0.003) {
			table = LightBending.table(r, span, SPACING, ENTRIES);
			tableFor = r;
			tableSpan = span;
		}

		Vector3d way = new Vector3d(offset).normalize();
		double pixel = 2 / (camera.projectionMatrix.m11() * main.height);
		double time = Minecraft.getInstance().level == null ? 0 : Minecraft.getInstance().level.getGameTime() % 1_000_000;
		// What stood in where light comes from somewhere not in the picture, until 2026-12-19 (the shader now takes what
		// is there in the picture, see seen in black_hole_lens.fsh): kept in its place in the uniforms, not read.
		float[] below = inNether ? new float[] {0.30f, 0.07f, 0.03f} : new float[] {0.01f, 0.01f, 0.015f};
		float[] level = inNether ? new float[] {0.20f, 0.05f, 0.035f} : new float[] {0.012f, 0.012f, 0.018f};
		float[] above = inNether ? new float[] {0.10f, 0.025f, 0.02f} : new float[] {0.01f, 0.01f, 0.015f};

		if (turned) {
			float[] swap = below;
			below = above;
			above = swap;
		}

		if (info == null) {
			info = new MappableRingBuffer(() -> "OuterCraft black hole lens", GpuBuffer.USAGE_UNIFORM | GpuBuffer.USAGE_MAP_WRITE, SIZE);
		}

		GpuBuffer buffer = info.currentBuffer();

		try (GpuBufferSlice.MappedView view = buffer.map(false, true)) {
			Std140Builder std = Std140Builder.intoBuffer(view.data())
					.putMat4f(viewProj)
					.putMat4f(screenToWorld)
					.putVec4((float) way.x, (float) way.y, (float) way.z, (float) worldDistance)
					.putVec4((float) shadow, (float) span, (float) window, (float) fade)
					.putVec4((float) r, (float) pixel, (float) time, (float) BEAMING)
					.putVec4(diskE1.x, diskE1.y, diskE1.z, (float) (BlackHole.DISK_INNER / MASS))
					.putVec4(diskE2.x, diskE2.y, diskE2.z, (float) (BlackHole.DISK_OUTER / MASS))
					.putVec4(below[0], below[1], below[2], (float) LightBending.falling(r))
					.putVec4(level[0], level[1], level[2], 0)
					.putVec4(above[0], above[1], above[2], (float) disk);

			for (int i = 0; i < ENTRIES; i += 4) {
				std.putVec4(table[i], table[i + 1], table[i + 2], table[i + 3]);
			}
		}

		RenderSystem.AutoStorageIndexBuffer quadIndices = RenderSystem.getSequentialBuffer(PrimitiveTopology.QUADS);
		GpuBuffer screen = AtmosphereSky.screen();

		try (RenderPass pass = RenderSystem.getDevice().createCommandEncoder()
				.createRenderPass(() -> "OuterCraft picture copied for the black hole", copy.getColorTextureView(), Optional.empty(), null, OptionalDouble.empty())) {
			pass.setPipeline(RenderSystem.getCompiledPipeline(COPY));
			pass.setVertexBuffer(0, screen.slice());
			pass.setIndexBuffer(quadIndices.getBuffer(6), quadIndices.type());
			pass.setUniform("Sampler0", main.getColorTextureView(), RenderSystem.getSamplerCache().getClampToEdge(FilterMode.NEAREST));
			pass.drawIndexed(6, 1, 0, 0, 0);
		}

		try (RenderPass pass = RenderSystem.getDevice().createCommandEncoder()
				.createRenderPass(() -> "OuterCraft black hole bending light", main.getColorTextureView(), Optional.empty(), null, OptionalDouble.empty())) {
			pass.setPipeline(RenderSystem.getCompiledPipeline(LENS));
			pass.setVertexBuffer(0, screen.slice());
			pass.setIndexBuffer(quadIndices.getBuffer(6), quadIndices.type());
			pass.setUniform("Sampler0", copy.getColorTextureView(), RenderSystem.getSamplerCache().getClampToEdge(FilterMode.LINEAR));
			pass.setUniform("Sampler1", depth, RenderSystem.getSamplerCache().getClampToEdge(FilterMode.NEAREST));
			pass.setUniform("LensInfo", buffer);
			pass.drawIndexed(6, 1, 0, 0, 0);
		}

		info.rotate();
		bentLastFrame = true;
		// With the table: worked out again only as the camera comes some way nearer or farther (forty paths followed
		// round it each time, half the client's time near it when done every frame: the performance pass, 2026-12-19).
		if (Math.abs(r / ringFor - 1) > 0.003) {
			einsteinRadius = ringAngle(r);
			ringFor = r;
		}
	}

	/** Where the ring angle was last worked out from (in its mass). */
	private static double ringFor = -1;

	/**
	 * How strongly it is bent and its disk followed, from {@code d} off (in its own measure): fully up to
	 * {@link #FADE_FROM}, fading out to {@link #FADE_TO}. (Past that, and within its shadow's reach, it is drawn flat.)
	 */
	static double strength(double d) {
		return d >= FADE_TO || d <= 1e-6 ? 0 : 1 - smooth((d - FADE_FROM) / (FADE_TO - FADE_FROM));
	}

	/** Whether, from {@code d} off (in its own measure), it is near enough that its bending reaches all round the view, behind too. */
	static boolean allRound(double d) {
		return d / MASS < 2 * LightBending.STILL_FROM;
	}

	/** How far round the black hole, seen from {@code r} off (in its mass), its disk can be seen: all round from near it. */
	private static double diskSeenTo(double r) {
		double outer = BlackHole.DISK_OUTER / MASS;

		if (r <= outer * 1.1) {
			return Math.PI;
		}

		double b = 1.05 * outer / Math.sqrt(1 - 2 / outer);
		return Math.asin(Math.min(1, b * Math.sqrt(1 - 2 / r) / r));
	}

	/** Where something straight behind it is seen from r off (in its mass): its ring of light (radians). */
	private static double ringAngle(double r) {
		double low = LightBending.shadowAngle(r) * 1.0001, high = Math.PI / 2;

		for (int i = 0; i < 40; i++) {
			double mid = (low + high) / 2;

			if (LightBending.sourceAngle(r, mid) < 0) {
				low = mid;
			} else {
				high = mid;
			}
		}

		return low;
	}

	private static double smooth(double t) {
		t = Math.max(0, Math.min(1, t));
		return t * t * (3 - 2 * t);
	}
}
