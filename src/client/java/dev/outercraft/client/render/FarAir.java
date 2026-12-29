package dev.outercraft.client.render;

import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.OptionalDouble;

import org.joml.Matrix3d;
import org.joml.Matrix4f;
import org.joml.Vector3d;
import org.joml.Vector3f;
import org.joml.Vector4f;
import org.jspecify.annotations.Nullable;

import com.mojang.blaze3d.pipeline.RenderTarget;
import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.blaze3d.vertex.BufferBuilder;
import com.mojang.blaze3d.vertex.ByteBufferBuilder;
import com.mojang.blaze3d.vertex.DefaultVertexFormat;
import com.mojang.blaze3d.vertex.MeshData;
import com.mojang.renderpearl.api.buffers.GpuBuffer;
import com.mojang.renderpearl.api.buffers.GpuBufferSlice;
import com.mojang.renderpearl.api.commands.RenderPass;
import com.mojang.renderpearl.api.pipeline.BlendFunction;
import com.mojang.renderpearl.api.pipeline.ColorTargetState;
import com.mojang.renderpearl.api.pipeline.PrimitiveTopology;
import com.mojang.renderpearl.api.pipeline.RenderPipeline;

import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.renderer.BindGroupLayouts;
import net.minecraft.client.renderer.MappableRingBuffer;
import net.minecraft.client.renderer.RenderPipelines;
import net.minecraft.client.renderer.state.level.CameraRenderState;

import dev.outercraft.OuterCraft;
import dev.outercraft.client.round.RoundView;
import dev.outercraft.environment.LocalAir;
import dev.outercraft.round.RoundPictures;
import dev.outercraft.round.RoundShape;
import dev.outercraft.universe.BodySpec;
import dev.outercraft.universe.Universe;

/**
 * The air of planets other than the one the camera is at (Phase 9, 2026-12-22): a shell of it round each, blue where it is
 * day there and dark where it is night, worked out by the same shader as the air of the camera's own planet is in the sky
 * ({@link AtmosphereSky}). Until then only that one's was drawn: going from one twin planet to the other, the air round the
 * one went out and that round the other came on, all at once, where the two pull equally hard; and so leaving any planet's
 * space. Only from near enough ({@link #strength}): from farther off a planet has the faint glow all bodies have instead.
 */
final class FarAir {
	private FarAir() {
	}

	/** Laid over what is behind it, before the planet itself is drawn over it. */
	private static final RenderPipeline PIPELINE = RenderPipelines.register(RenderPipeline.builder(RenderPipelines.GLOBALS_SNIPPET)
			.withBindGroupLayout(BindGroupLayouts.PROJECTION)
			.withBindGroupLayout(BindGroupLayouts.DYNAMIC_TRANSFORMS)
			.withBindGroupLayout(AtmosphereSky.INFO)
			.withLocation(OuterCraft.id("pipeline/far_air"))
			.withVertexShader(OuterCraft.id("core/far_air"))
			.withFragmentShader(OuterCraft.id("core/far_air"))
			.withColorTargetState(new ColorTargetState(BlendFunction.TRANSLUCENT_PREMULTIPLIED_ALPHA))
			.withVertexBinding(0, DefaultVertexFormat.POSITION)
			.withPrimitiveTopology(PrimitiveTopology.QUADS)
			.withCull(true)
			.build());

	/** How big a planet looks (its half-width over its distance) where its air is seen in full, and where not at all. */
	private static final double FULL = 0.018, NONE = 0.012;
	/**
	 * Or, however small it looks, in full from the edge of its space, where the camera's own planet's air is drawn from
	 * there on, so that nothing changes in crossing it; and not at all from this many times as far.
	 */
	private static final double FADED = 1.4;

	/** The shader's settings for each planet's air drawn in a frame, one after another. */
	private static final List<MappableRingBuffer> SETTINGS = new ArrayList<>();
	private static int used;
	private static @Nullable GpuBuffer cube;

	/** For tests: how many planets' air was drawn this way in the last frame, and leaves it out. */
	static volatile int drawnLastFrame;
	static volatile boolean hide;

	/** Makes sure the pipeline is registered before the game first compiles its shaders. */
	static void init() {
	}

	/** Called at the start of each frame's sky. */
	static void startFrame() {
		drawnLastFrame = used;
		used = 0;
	}

	/** How much of a body's air is seen from this far from its middle, 0 (none, or it has none) to 1. */
	static float strength(BodySpec body, double distance) {
		if (hide || body.isStar() || !LocalAir.hasAir(body)) {
			return 0;
		}

		double size = body.halfWidth() / Math.max(distance, 1e-9), out = distance / Math.max(Universe.influenceRadius(body), 1e-9);
		return (float) Math.max(smooth((size - NONE) / (FULL - NONE)), smooth((FADED - out) / (FADED - 1)));
	}

	private static double smooth(double x) {
		double t = Math.clamp(x, 0, 1);
		return t * t * (3 - 2 * t);
	}

	/**
	 * Draws a planet's air, before the planet.
	 *
	 * @param center the planet's middle from the camera, in the camera's map axes
	 * @param bodyToMap turns the planet's own axes into the camera's map's
	 * @param sun which way the star is, in the planet's own axes
	 * @param strength how much of it is seen ({@link #strength})
	 * @param lit how much of the star's light reaches the planet (less in an eclipse)
	 * @param dark how dark the camera's own sky is, 0 by day to 1 at night or in space: by day that sky is in front, and none of it is hidden
	 * @param haze the daylight the camera's own air lays over what is far off
	 */
	static void draw(RenderTarget target, ClientLevel level, BodySpec body, Vector3d center, Matrix3d bodyToMap, Vector3d sun, float strength, float lit, float dark, Vector3f haze) {
		CameraRenderState camera = AtmosphereSky.camera;
		boolean ball = RoundView.isBall(body);
		RoundShape shape = ball ? RoundPictures.shape(body) : null;
		double radius = ball ? RoundView.radius(shape, 0) : body.halfWidth(), half = ball ? RoundView.radius(shape, AtmosphereSky.airTop(body)) : radius + AtmosphereSky.airTop(body);
		double bound = half * Math.sqrt(3), distance = center.length();

		// (From within it, it would be the camera's own planet's.)
		if (camera == null || strength <= 0 || distance <= bound || target.getColorTextureView() == null) {
			return;
		}

		if (used == SETTINGS.size()) {
			SETTINGS.add(new MappableRingBuffer(() -> "OuterCraft far air", GpuBuffer.USAGE_UNIFORM | GpuBuffer.USAGE_MAP_WRITE, AtmosphereSky.SIZE));
		}

		MappableRingBuffer settings = SETTINGS.get(used++);
		GpuBuffer buffer = settings.currentBuffer();
		Matrix3d mapToBody = new Matrix3d(bodyToMap).transpose();
		AtmosphereSky.writeFar(buffer, camera, level, body, mapToBody.transform(new Vector3d(center).negate()), mapToBody, sun, radius, ball ? 1 : 0, half - radius);
		// Shrunk to be near the camera, as the bodies are (see DistantBodies.drawBody): where it is on the screen is unchanged.
		float shrink = (float) Math.min(1, DistantBodies.DRAW_DISTANCE / (distance + bound));
		Matrix4f modelView = RenderSystem.getModelViewMatrixCopy()
				.translate((float) center.x * shrink, (float) center.y * shrink, (float) center.z * shrink)
				.scale((float) half * shrink)
				.mul(new Matrix4f().set(ClientSky.toFloat(bodyToMap)));
		GpuBufferSlice transforms = RenderSystem.getDynamicUniforms().writeTransform(modelView, new Vector4f(strength * lit, strength * lit, strength * lit, strength * dark), haze, new Matrix4f());
		RenderSystem.AutoStorageIndexBuffer quadIndices = RenderSystem.getSequentialBuffer(PrimitiveTopology.QUADS);

		try (RenderPass pass = RenderSystem.getDevice().createCommandEncoder()
				.createRenderPass(() -> "OuterCraft far air", target.getColorTextureView(), Optional.empty(), target.getDepthTextureView(), OptionalDouble.empty())) {
			pass.setPipeline(RenderSystem.getCompiledPipeline(PackTargets.pipeline(PIPELINE, target)));
			RenderSystem.bindDefaultUniforms(pass);
			pass.setVertexBuffer(0, cube().slice());
			pass.setIndexBuffer(quadIndices.getBuffer(36), quadIndices.type());
			pass.setUniform("DynamicTransforms", transforms);
			pass.setUniform("AtmosphereInfo", buffer);
			GalaxySky.bind(pass);
			pass.drawIndexed(36, 1, 0, 0, 0);
		}

		settings.rotate();
	}

	/** A cube from -1 to 1 each way, its six faces wound alike: of a cube seen from outside, either its near faces or its far ones are drawn, once over all of it. */
	private static GpuBuffer cube() {
		if (cube == null) {
			try (ByteBufferBuilder bytes = ByteBufferBuilder.exactlySized(24 * DefaultVertexFormat.POSITION.getVertexSize())) {
				BufferBuilder builder = new BufferBuilder(bytes, PrimitiveTopology.QUADS, DefaultVertexFormat.POSITION);

				for (int axis = 0; axis < 3; axis++) {
					for (int side = -1; side <= 1; side += 2) {
						for (int corner = 0; corner < 4; corner++) {
							// Round the face the way that is counterclockwise from outside.
							float u = corner == 0 || corner == 3 ? -1 : 1, v = (corner < 2 ? -1 : 1) * side;
							float[] at = new float[3];
							at[axis] = side;
							at[(axis + 1) % 3] = u;
							at[(axis + 2) % 3] = v;
							builder.addVertex(at[0], at[1], at[2]);
						}
					}
				}

				try (MeshData data = builder.buildOrThrow()) {
					cube = RenderSystem.getDevice().createBuffer(() -> "OuterCraft far air", GpuBuffer.USAGE_VERTEX, data.vertexBuffer());
				}
			}
		}

		return cube;
	}
}
