package dev.outercraft.client.render;

import java.util.Optional;
import java.util.OptionalDouble;

import com.mojang.blaze3d.buffers.Std140Builder;
import com.mojang.blaze3d.pipeline.RenderTarget;
import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.blaze3d.vertex.BufferBuilder;
import com.mojang.blaze3d.vertex.ByteBufferBuilder;
import com.mojang.blaze3d.vertex.DefaultVertexFormat;
import com.mojang.blaze3d.vertex.MeshData;
import com.mojang.renderpearl.api.buffers.GpuBuffer;
import com.mojang.renderpearl.api.buffers.GpuBufferSlice;
import com.mojang.renderpearl.api.commands.RenderPass;
import com.mojang.renderpearl.api.pipeline.BindGroupLayout;
import com.mojang.renderpearl.api.pipeline.ColorTargetState;
import com.mojang.renderpearl.api.pipeline.PrimitiveTopology;
import com.mojang.renderpearl.api.pipeline.RenderPipeline;
import com.mojang.renderpearl.api.pipeline.UniformType;
import org.joml.Matrix3d;
import org.joml.Matrix4f;
import org.joml.Vector3d;
import org.joml.Vector3f;
import org.joml.Vector4f;
import org.jspecify.annotations.Nullable;

import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.renderer.MappableRingBuffer;
import net.minecraft.client.renderer.RenderPipelines;
import net.minecraft.client.renderer.state.level.CameraRenderState;
import net.minecraft.world.phys.Vec3;

import dev.outercraft.OuterCraft;
import dev.outercraft.environment.LocalAir;
import dev.outercraft.universe.BodySpec;
import dev.outercraft.universe.Frame;
import dev.outercraft.universe.SolarTime;
import dev.outercraft.universe.Universe;
import dev.outercraft.universe.UniverseClock;
import dev.outercraft.universe.UniverseDimension;

/**
 * The sky in the universe, by how much air each line of sight passes through (Phase 6m; see
 * {@code atmosphere.glsl}). The air of the body the camera is at hugs its cube, thinning with height
 * above it by a scale height, so going up the sky darkens toward space's black and the stars come out
 * gradually, carrying on into the body's space without a jump where its faces' maps end; and past an
 * edge the sky below the camera's horizon is as thick as the air there makes it, with no line at the
 * horizon (asked for on 2026-12-08). Without a shader pack it is the whole sky (in place of the game's
 * own); with one, it is laid over the pack's sky as the air thins and below the horizon (see
 * {@link SpaceBackdrop}).
 */
public final class AtmosphereSky {
	private AtmosphereSky() {
	}

	/** How fast the sky brightens with the air along a line of sight, in scale heights (the ground's sky straight up is all but full). */
	public static final double BRIGHTENING = 6;

	/** A body's air's scale height, as a share of how far its ceiling is above the middle of a face. */
	private static final double HEIGHT_SHARE = 0.4;

	static final BindGroupLayout INFO = BindGroupLayout.builder().withUniform("AtmosphereInfo", UniformType.UNIFORM_BUFFER).build();
	private static final int SIZE = 3 * 64 + 6 * 16;

	private static final RenderPipeline SKY = RenderPipelines.register(RenderPipeline.builder()
			.withBindGroupLayout(INFO)
			.withLocation(OuterCraft.id("pipeline/atmosphere"))
			.withVertexShader(OuterCraft.id("core/atmosphere"))
			.withFragmentShader(OuterCraft.id("core/atmosphere"))
			.withColorTargetState(ColorTargetState.DEFAULT)
			.withVertexBinding(0, DefaultVertexFormat.POSITION_TEX)
			.withPrimitiveTopology(PrimitiveTopology.QUADS)
			.withCull(false)
			.build());

	/** The camera as the game draws this frame with (set as it starts). */
	public static volatile @Nullable CameraRenderState camera;

	/** The sky's colors this frame before the air's thinning (which is worked out per line of sight): overhead, the horizon's, the sunrise glow, and the night's stars. */
	private static final Vector3f ZENITH = new Vector3f(), HORIZON = new Vector3f();
	private static final Vector4f GLOW = new Vector4f();
	private static float starBrightness;

	private static @Nullable MappableRingBuffer info;
	private static @Nullable GpuBuffer screen;

	/** For tests: whether the sky was drawn this way in the last frame. */
	public static volatile boolean drawnLastFrame;

	/** The sky's color overhead, the sunrise glow and how bright the night's stars are, as the game has them here, before the thinning of the air. */
	public static void sky(org.joml.@Nullable Vector3fc sky, org.joml.@Nullable Vector4fc glow, float stars) {
		if (sky == null) {
			ZENITH.zero();
		} else {
			ZENITH.set(sky);
		}

		if (glow == null) {
			GLOW.zero();
		} else {
			GLOW.set(glow);
		}

		starBrightness = stars;
	}

	/** The horizon's color (the fog's) before the thinning of the air. */
	public static void horizon(float r, float g, float b) {
		HORIZON.set(r, g, b);
	}

	/** A body's air's scale height in blocks; 0 for none. */
	public static double scaleHeight(BodySpec body) {
		return body.isStar() || !LocalAir.hasAir(body) ? 0 : HEIGHT_SHARE * (body.ceilingRadius() - body.halfWidth());
	}

	/** How high a point (in the body's axes, from its center) is above the body's cube: its distance to it, 0 inside. */
	public static double heightAbove(BodySpec body, Vector3d p) {
		int r = body.halfWidth();
		double x = Math.max(Math.abs(p.x) - r, 0), y = Math.max(Math.abs(p.y) - r, 0), z = Math.max(Math.abs(p.z) - r, 0);
		return Math.sqrt(x * x + y * y + z * z);
	}

	/**
	 * How far toward space's black the sky straight up is (0 to 1), at a point in the body's axes: the air
	 * above it thinning with height (as the sky shader has it, over a level face), and thin air's sky dark
	 * even at the ground ({@code thin}).
	 */
	public static double spaceness(BodySpec body, Vector3d p, double thin) {
		double h = scaleHeight(body);

		if (h <= 0) {
			return 1;
		}

		return 1 - (1 - thin) * (1 - Math.exp(-BRIGHTENING * Math.exp(-heightAbove(body, p) / h)));
	}

	/** The camera's place in its body's axes, from the body's center, and the body; null outside the universe. */
	static @Nullable Frame cameraFrame(Vec3 at) {
		Minecraft minecraft = Minecraft.getInstance();

		if (minecraft.level == null || !UniverseDimension.is(minecraft.level)) {
			return null;
		}

		return Universe.layout().frameAt(at.x, at.z);
	}

	/** Draws the whole sky into {@code target} (without a shader pack, at the end of the game's own sky, before the bodies). */
	static void drawSky(RenderTarget target) {
		drawnLastFrame = false;
		CameraRenderState state = camera;

		if (state == null || target.getColorTextureView() == null) {
			return;
		}

		GpuBuffer buffer = write(state, 0, false);

		if (buffer == null) {
			return;
		}

		RenderSystem.AutoStorageIndexBuffer quadIndices = RenderSystem.getSequentialBuffer(PrimitiveTopology.QUADS);

		try (RenderPass pass = RenderSystem.getDevice().createCommandEncoder()
				.createRenderPass(() -> "OuterCraft sky", target.getColorTextureView(), Optional.empty(), null, OptionalDouble.empty())) {
			pass.setPipeline(RenderSystem.getCompiledPipeline(SKY));
			pass.setVertexBuffer(0, screen().slice());
			pass.setIndexBuffer(quadIndices.getBuffer(6), quadIndices.type());
			pass.setUniform("AtmosphereInfo", buffer);
			pass.drawIndexed(6, 1, 0, 0, 0);
		}

		rotate();
		drawnLastFrame = true;
	}

	/**
	 * Fills this frame's settings for the sky shader, for the camera as the game draws with: null outside the
	 * universe. The caller draws with the buffer, then {@code info.rotate()}s it ({@link #rotate}).
	 *
	 * @param skyDepth the depth of the sky in a shader pack's depth (laid over its picture)
	 */
	static @Nullable GpuBuffer write(CameraRenderState state, float skyDepth, boolean overPack) {
		Minecraft minecraft = Minecraft.getInstance();
		ClientLevel level = minecraft.level;
		Frame frame = cameraFrame(state.pos);

		if (level == null || frame == null) {
			return null;
		}

		BodySpec body = frame.body();
		double t = UniverseClock.time(level) + minecraft.getDeltaTracker().getGameTimeDeltaPartialTick(true);
		Matrix3d fromSpace = frame.fromSpace(t, new Matrix3d());
		Matrix3d mapToSpace = new Matrix3d(fromSpace).transpose();
		Matrix3d spaceToBody = body.spin().toSpace(t, new Matrix3d()).transpose();
		Matrix3d mapToBody = new Matrix3d(spaceToBody).mul(mapToSpace);
		Vector3d eye = frame.plotToSpace(new Vector3d(state.pos.x, state.pos.y, state.pos.z), t, new Vector3d());
		spaceToBody.transform(eye);
		Matrix4f screenToMap = new Matrix4f(state.projectionMatrix).mul(state.viewRotationMatrix).invert();
		Vector3d sun = body.isStar() ? new Vector3d() : SolarTime.sunInBody(Universe.layout(), body, t, new Vector3d());
		double thin = body.isStar() || !LocalAir.hasAir(body) ? 1 : DistantBodies.thinSky(LocalAir.density(body));

		if (info == null) {
			info = new MappableRingBuffer(() -> "OuterCraft sky", GpuBuffer.USAGE_UNIFORM | GpuBuffer.USAGE_MAP_WRITE, SIZE);
		}

		GpuBuffer buffer = info.currentBuffer();

		try (GpuBufferSlice.MappedView view = buffer.map(false, true)) {
			Std140Builder.intoBuffer(view.data())
					.putMat4f(screenToMap)
					.putMat4f(new Matrix4f().set(ClientSky.toFloat(mapToBody)))
					.putMat4f(new Matrix4f().set(ClientSky.toFloat(mapToSpace)))
					.putVec4((float) eye.x, (float) eye.y, (float) eye.z, body.halfWidth())
					.putVec4((float) scaleHeight(body), (float) BRIGHTENING, (float) (1 - thin), starBrightness)
					.putVec4((float) sun.x, (float) sun.y, (float) sun.z, overPack ? 1 : 0)
					.putVec4(ZENITH.x, ZENITH.y, ZENITH.z, skyDepth)
					.putVec4(HORIZON.x, HORIZON.y, HORIZON.z, 0)
					.putVec4(GLOW);
		}

		return buffer;
	}

	/** Moves on to the next frame's settings, once drawn with. */
	static void rotate() {
		if (info != null) {
			info.rotate();
		}
	}

	/** The whole screen, with texture coordinates 0 to 1. */
	static GpuBuffer screen() {
		if (screen == null) {
			try (ByteBufferBuilder bytes = ByteBufferBuilder.exactlySized(4 * DefaultVertexFormat.POSITION_TEX.getVertexSize())) {
				BufferBuilder builder = new BufferBuilder(bytes, PrimitiveTopology.QUADS, DefaultVertexFormat.POSITION_TEX);
				builder.addVertex(-1, -1, 0).setUv(0, 0);
				builder.addVertex(1, -1, 0).setUv(1, 0);
				builder.addVertex(1, 1, 0).setUv(1, 1);
				builder.addVertex(-1, 1, 0).setUv(0, 1);

				try (MeshData data = builder.buildOrThrow()) {
					screen = RenderSystem.getDevice().createBuffer(() -> "OuterCraft whole screen", GpuBuffer.USAGE_VERTEX, data.vertexBuffer());
				}
			}
		}

		return screen;
	}
}
