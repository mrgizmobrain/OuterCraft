package dev.outercraft.client.nether;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Optional;
import java.util.OptionalDouble;

import org.joml.Matrix4f;
import org.joml.Vector3d;
import org.joml.Vector3f;
import org.jspecify.annotations.Nullable;

import com.mojang.blaze3d.buffers.Std140Builder;
import com.mojang.blaze3d.pipeline.RenderTarget;
import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.blaze3d.vertex.BufferBuilder;
import com.mojang.blaze3d.vertex.ByteBufferBuilder;
import com.mojang.blaze3d.vertex.DefaultVertexFormat;
import com.mojang.blaze3d.vertex.MeshData;
import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.blaze3d.vertex.VertexConsumer;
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
import net.minecraft.client.renderer.texture.TextureAtlas;
import net.minecraft.client.renderer.texture.TextureAtlasSprite;
import net.minecraft.data.AtlasIds;
import net.minecraft.resources.Identifier;
import net.minecraft.util.ARGB;
import net.minecraft.world.phys.Vec3;

import dev.outercraft.OuterCraft;
import dev.outercraft.client.render.FarGroundRenderer;
import dev.outercraft.client.render.PackTargets;
import dev.outercraft.client.render.SpaceBackdrop;
import dev.outercraft.client.render.StarFlares;

/**
 * The Nether's gateways themselves ({@link GatewayRenderer}): each a sphere of the Nether portal's swirl, the middle of
 * its corona laid over it, and its flares, drawn over the finished picture as their coronas are ({@link GlowOverPicture},
 * just after), so that shader packs show them as the game does (asked for on 2026-12-17; drawn into the world, a pack
 * lit, fogged and brightened them its own way, or left the flares out). Hidden where the picture's depths have
 * something solid nearer, worked out for each pixel (with a pack, from its own depths). Their beams are still drawn in
 * the world, where every pack draws a beacon's beam.
 */
public final class GatewaysOverPicture {
	private static final Identifier PORTAL = Identifier.withDefaultNamespace("block/nether_portal");
	/** A plain white block, for the glow drawn over the sphere (its color is the vertices'). */
	private static final Identifier WHITE = Identifier.withDefaultNamespace("block/snow");
	private static final int RINGS = 12, SEGMENTS = 20, CORONA_SEGMENTS = 28;
	/** Segments along each of a gateway's flares, and their thickness (in its radii). */
	private static final int FLARE_SEGMENTS = 14;
	private static final float FLARE_WIDTH = 0.3f;
	/** Quads in each flare: two across, both ways round, along each segment. */
	private static final int FLARE_QUADS = FLARE_SEGMENTS * 4;

	private static final BindGroupLayout INFO = BindGroupLayout.builder().withUniform("GatewayInfo", UniformType.UNIFORM_BUFFER).build();
	private static final int SIZE = 2 * 64 + 16;

	/** The spheres and the glow over them: blended over the picture as the game's see-through things are. */
	private static final RenderPipeline SPHERES = RenderPipelines.register(RenderPipeline.builder()
			.withBindGroupLayout(INFO)
			.withBindGroupLayout(BindGroupLayouts.SAMPLER0_SAMPLER1)
			.withLocation(OuterCraft.id("pipeline/gateway_spheres_over_picture"))
			.withVertexShader(OuterCraft.id("core/gateway_over_picture"))
			.withFragmentShader(OuterCraft.id("core/gateway_over_picture"))
			.withColorTargetState(new ColorTargetState(BlendFunction.TRANSLUCENT))
			.withVertexBinding(0, DefaultVertexFormat.POSITION_TEX_COLOR)
			.withPrimitiveTopology(PrimitiveTopology.QUADS)
			.build());
	/** The flares: light added to the picture, as lightning's is. */
	private static final RenderPipeline FLARES = RenderPipelines.register(RenderPipeline.builder()
			.withBindGroupLayout(INFO)
			.withBindGroupLayout(BindGroupLayouts.SAMPLER0)
			.withLocation(OuterCraft.id("pipeline/gateway_flares_over_picture"))
			.withVertexShader(OuterCraft.id("core/gateway_over_picture"))
			.withFragmentShader(OuterCraft.id("core/gateway_flare_over_picture"))
			.withColorTargetState(new ColorTargetState(BlendFunction.LIGHTNING))
			.withVertexBinding(0, DefaultVertexFormat.POSITION_TEX_COLOR)
			.withPrimitiveTopology(PrimitiveTopology.QUADS)
			.build());

	/** A gateway seen this frame: where from the camera (blocks), its radius and color, whether upside down (from the roof), how it is seen, its flares. */
	private record Gate(Vector3d at, float radius, Vector3f tint, boolean turned, @Nullable Sight sight, StarFlares.@Nullable Loop[] loops) {
	}

	private static final List<Gate> GATES = new ArrayList<>();
	/** At most this many gateways a frame. */
	private static final int MOST = 256;
	/** Vertex buffers of the last few frames, let go of once the frames that drew them are surely done. */
	private static final GpuBuffer[][] USED = new GpuBuffer[3][];
	private static int frame;
	private static @Nullable MappableRingBuffer info;

	/** For tests: how many spheres, and flares, were drawn in the last frame. */
	public static volatile int spheresLastFrame, flaresLastFrame;

	private GatewaysOverPicture() {
	}

	/** A gateway seen this frame, from the camera (blocks); its flares null when the camera is inside it. */
	static void gateway(double x, double y, double z, float radius, Vector3f tint, boolean turned, @Nullable Sight sight, StarFlares.@Nullable Loop[] loops) {
		// Once each (the world can be drawn more than once a frame), and never piling up if no frame is finished.
		if (GATES.size() >= MOST || GATES.stream().anyMatch(gate -> gate.at().distanceSquared(x, y, z) < 1e-6)) {
			return;
		}

		GATES.add(new Gate(new Vector3d(x, y, z), radius, new Vector3f(tint), turned, sight, loops));
	}

	/** The world drawn (with a pack, its last pass too): this frame's gateways drawn over the picture. */
	public static void afterTheWorld(CameraRenderState camera) {
		List<Gate> gates = new ArrayList<>(GATES);
		GATES.clear();
		spheresLastFrame = 0;
		flaresLastFrame = 0;
		frame = (frame + 1) % USED.length;

		if (USED[frame] != null) {
			for (GpuBuffer old : USED[frame]) {
				if (old != null) {
					old.close();
				}
			}

			USED[frame] = null;
		}

		if (gates.isEmpty()) {
			return;
		}

		Minecraft minecraft = Minecraft.getInstance();
		RenderTarget main = minecraft.gameRenderer.mainRenderTarget();
		boolean pack = PackTargets.throughPack.getAsBoolean();
		GpuTextureView depth = pack ? SpaceBackdrop.packDepth.get() : main.getDepthTextureView();

		if (depth == null || main.getColorTextureView() == null) {
			return;
		}

		// Farthest first, so that a nearer sphere is laid over a farther one.
		gates.sort(Comparator.comparingDouble((Gate gate) -> gate.at().lengthSquared()).reversed());
		TextureAtlas atlas = minecraft.getAtlasManager().getAtlasOrThrow(AtlasIds.BLOCKS);
		TextureAtlasSprite portal = atlas.getSprite(PORTAL), white = atlas.getSprite(WHITE);
		int sphereQuads = 0, flareQuads = 0;

		for (Gate gate : gates) {
			sphereQuads += RINGS * SEGMENTS + (gate.sight() == null ? 0 : 4 * CORONA_SEGMENTS);
			flareQuads += gate.sight() == null || gate.loops() == null ? 0 : gate.loops().length * FLARE_QUADS;
		}

		GpuBuffer spheres = mesh("OuterCraft gateway spheres", sphereQuads, gates, (pose, buffer, gate) -> {
			sphere(pose, buffer, gate.radius(), portal);

			if (gate.sight() != null) {
				overSphere(pose, buffer, gate.radius(), gate.tint(), gate.sight(), white);
			}
		});
		GpuBuffer flares = flareQuads == 0 ? null : mesh("OuterCraft gateway flares", flareQuads, gates, (pose, buffer, gate) -> {
			if (gate.sight() != null && gate.loops() != null) {
				flareQuads(pose, buffer, gate.radius(), gate.tint(), gate.loops(), gate.sight());
			}
		});
		USED[frame] = new GpuBuffer[] {spheres, flares};

		if (spheres == null && flares == null) {
			return;
		}

		Matrix4f projView = new Matrix4f(camera.projectionMatrix).mul(camera.viewRotationMatrix);

		if (info == null) {
			info = new MappableRingBuffer(() -> "OuterCraft gateways over the picture", GpuBuffer.USAGE_UNIFORM | GpuBuffer.USAGE_MAP_WRITE, SIZE);
		}

		GpuBuffer uniforms = info.currentBuffer();

		try (GpuBufferSlice.MappedView view = uniforms.map(false, true)) {
			// The fog, so that they fade into it as the world does, and are gone past it (2026-12-19).
			Std140Builder.intoBuffer(view.data()).putMat4f(projView).putMat4f(new Matrix4f(projView).invert())
					.putVec4(FarGroundRenderer.fogStart, FarGroundRenderer.fogCull, 0, 0);
		}

		RenderSystem.AutoStorageIndexBuffer quadIndices = RenderSystem.getSequentialBuffer(PrimitiveTopology.QUADS);
		GpuBuffer indices = quadIndices.getBuffer(Math.max(sphereQuads, flareQuads) * 6);
		GpuTextureView blocks = minecraft.getTextureManager().getTexture(TextureAtlas.LOCATION_BLOCKS).getTextureView();

		try (RenderPass pass = RenderSystem.getDevice().createCommandEncoder()
				.createRenderPass(() -> "OuterCraft gateways over the picture", main.getColorTextureView(), Optional.empty(), null, OptionalDouble.empty())) {
			pass.setIndexBuffer(indices, quadIndices.type());

			if (spheres != null) {
				pass.setPipeline(RenderSystem.getCompiledPipeline(SPHERES));
				pass.setUniform("GatewayInfo", uniforms);
				pass.setUniform("Sampler0", depth, RenderSystem.getSamplerCache().getClampToEdge(FilterMode.NEAREST));
				pass.setUniform("Sampler1", blocks, RenderSystem.getSamplerCache().getClampToEdge(FilterMode.NEAREST, true));
				pass.setVertexBuffer(0, spheres.slice());
				pass.drawIndexed(sphereQuads * 6, 1, 0, 0, 0);
			}

			if (flares != null) {
				pass.setPipeline(RenderSystem.getCompiledPipeline(FLARES));
				pass.setUniform("GatewayInfo", uniforms);
				pass.setUniform("Sampler0", depth, RenderSystem.getSamplerCache().getClampToEdge(FilterMode.NEAREST));
				pass.setVertexBuffer(0, flares.slice());
				pass.drawIndexed(flareQuads * 6, 1, 0, 0, 0);
			}
		}

		info.rotate();
		spheresLastFrame = gates.size();
		flaresLastFrame = flares == null ? 0 : (int) gates.stream().filter(gate -> gate.sight() != null && gate.loops() != null).count();
	}

	private interface Draw {
		void draw(PoseStack.Pose pose, VertexConsumer buffer, Gate gate);
	}

	/** Each gateway's part, at its place and turned with it, in a buffer of its own (null if none). */
	private static @Nullable GpuBuffer mesh(String name, int quads, List<Gate> gates, Draw draw) {
		if (quads == 0) {
			return null;
		}

		try (ByteBufferBuilder bytes = ByteBufferBuilder.exactlySized(quads * 4 * DefaultVertexFormat.POSITION_TEX_COLOR.getVertexSize())) {
			BufferBuilder builder = new BufferBuilder(bytes, PrimitiveTopology.QUADS, DefaultVertexFormat.POSITION_TEX_COLOR);
			PoseStack poseStack = new PoseStack();

			for (Gate gate : gates) {
				poseStack.pushPose();
				poseStack.translate(gate.at().x, gate.at().y, gate.at().z);

				// Upside down from the roof (a half turn about x).
				if (gate.turned()) {
					poseStack.mulPose(new Matrix4f().scaling(1, -1, -1));
				}

				draw.draw(poseStack.last(), builder, gate);
				poseStack.popPose();
			}

			try (MeshData data = builder.build()) {
				return data == null ? null : RenderSystem.getDevice().createBuffer(() -> name, GpuBuffer.USAGE_VERTEX, data.vertexBuffer());
			}
		}
	}

	/** A sphere covered in the portal's swirl, each of its quads showing the whole of it. */
	private static void sphere(PoseStack.Pose pose, VertexConsumer buffer, float radius, TextureAtlasSprite sprite) {
		for (int ring = 0; ring < RINGS; ring++) {
			double a0 = Math.PI * ring / RINGS, a1 = Math.PI * (ring + 1) / RINGS;

			for (int segment = 0; segment < SEGMENTS; segment++) {
				double b0 = 2 * Math.PI * segment / SEGMENTS, b1 = 2 * Math.PI * (segment + 1) / SEGMENTS;
				// Counterclockwise seen from outside, so that its near side faces the camera (its far side culled).
				vertex(pose, buffer, radius, a0, b0, sprite.getU0(), sprite.getV0());
				vertex(pose, buffer, radius, a0, b1, sprite.getU1(), sprite.getV0());
				vertex(pose, buffer, radius, a1, b1, sprite.getU1(), sprite.getV1());
				vertex(pose, buffer, radius, a1, b0, sprite.getU0(), sprite.getV1());
			}
		}
	}

	private static void vertex(PoseStack.Pose pose, VertexConsumer buffer, float radius, double polar, double around, float u, float v) {
		float nx = (float) (Math.sin(polar) * Math.cos(around)), ny = (float) Math.cos(polar), nz = (float) (Math.sin(polar) * Math.sin(around));
		buffer.addVertex(pose, nx * radius, ny * radius, nz * radius).setUv(u, v).setColor(0xE0FFFFFF);
	}

	/**
	 * How the camera sees a gateway, in its own axes (turned over with it, from the roof): toward the camera, and two
	 * axes across the line of sight. Laid out from {@code nearer} along {@code side} and {@code up}, a point at a
	 * gateway's radius from the middle is on the sphere's outline as the camera sees it: the circle where its sight
	 * lines graze the sphere, nearer than its middle and a little smaller (so the glow and flares, flat across the
	 * view, meet the sphere's edge however near or off to one side it is).
	 */
	record Sight(Vector3f toward, Vector3f side, Vector3f up, Vector3f nearer, float distance, boolean turned) {
		/** How a gateway is seen from the camera, or null from inside it (or all but), with nothing to see round it. */
		static @Nullable Sight of(Vec3 camera, Vector3d center, float radius, boolean turned) {
			Vector3f toward = new Vector3f((float) (camera.x - center.x), (float) (camera.y - center.y), (float) (camera.z - center.z));
			float distance = toward.length();

			if (distance <= radius * 1.05f) {
				return null;
			}

			toward.div(distance);
			Vector3f cameraUp = new Vector3f(Minecraft.getInstance().gameRenderer.mainCamera().upVector());

			if (turned) {
				toward.set(toward.x, -toward.y, -toward.z);
				cameraUp.set(cameraUp.x, -cameraUp.y, -cameraUp.z);
			}

			Vector3f side = new Vector3f(cameraUp).cross(toward);

			if (side.lengthSquared() < 1e-6f) {
				side.set(1, 0, 0).cross(toward);
			}

			side.normalize();
			Vector3f up = new Vector3f(toward).cross(side);
			float shrink = (float) Math.sqrt(1 - (radius / distance) * (radius / distance));
			return new Sight(toward, side.mul(shrink), up.mul(shrink), new Vector3f(toward).mul(radius * radius / distance), distance, turned);
		}
	}

	/** The corona's middle, over the sphere: a disc of its star's light just in front of it, fitting its outline, brighter toward its edge. */
	private static void overSphere(PoseStack.Pose pose, VertexConsumer buffer, float radius, Vector3f tint, Sight sight, TextureAtlasSprite white) {
		// In front of the sphere, a little, and shrunk to fit its outline as seen from there.
		float before = radius * 1.03f;
		float fit = (float) ((sight.distance() - before) / Math.sqrt(sight.distance() * sight.distance() - radius * radius));
		Vector3f at = new Vector3f(sight.toward()).mul(before);
		Vector3f side = new Vector3f(sight.side()).normalize(fit), up = new Vector3f(sight.up()).normalize(fit);
		Vector3f light = new Vector3f(tint).lerp(new Vector3f(1, 1, 1), 0.5f);
		float[] ring = {0, 0.6f * radius, radius};
		float[] alpha = {0.42f, 0.58f, 0.85f};
		float u = (white.getU0() + white.getU1()) / 2, v = (white.getV0() + white.getV1()) / 2;

		for (int r = 0; r + 1 < ring.length; r++) {
			int in = ARGB.colorFromFloat(alpha[r], light.x, light.y, light.z), out = ARGB.colorFromFloat(alpha[r + 1], light.x, light.y, light.z);

			for (int i = 0; i < CORONA_SEGMENTS; i++) {
				double a0 = 2 * Math.PI * i / CORONA_SEGMENTS, a1 = 2 * Math.PI * (i + 1) / CORONA_SEGMENTS;
				// Both ways round, so that it faces the camera whichever way is culled.
				float x0 = ring[r] * (float) Math.cos(a0), y0 = ring[r] * (float) Math.sin(a0), x1 = ring[r] * (float) Math.cos(a1), y1 = ring[r] * (float) Math.sin(a1);
				float x2 = ring[r + 1] * (float) Math.cos(a1), y2 = ring[r + 1] * (float) Math.sin(a1), x3 = ring[r + 1] * (float) Math.cos(a0), y3 = ring[r + 1] * (float) Math.sin(a0);
				point(pose, buffer, side, up, at, x0, y0, in, u, v);
				point(pose, buffer, side, up, at, x1, y1, in, u, v);
				point(pose, buffer, side, up, at, x2, y2, out, u, v);
				point(pose, buffer, side, up, at, x3, y3, out, u, v);
				point(pose, buffer, side, up, at, x3, y3, out, u, v);
				point(pose, buffer, side, up, at, x2, y2, out, u, v);
				point(pose, buffer, side, up, at, x1, y1, in, u, v);
				point(pose, buffer, side, up, at, x0, y0, in, u, v);
			}
		}
	}

	/** A gateway's flares: loops of its star's fire rising off its edge across the view, and falling back. */
	private static void flareQuads(PoseStack.Pose pose, VertexConsumer buffer, float radius, Vector3f tint, StarFlares.Loop[] loops, Sight sight) {
		// Across the line of sight, on the sphere's outline as the camera sees it (see Sight): their feet just outside
		// it, they never cross over the sphere itself.
		Vector3f side = sight.side(), up = sight.up(), nearer = sight.nearer();

		// Hotter than the corona: a little toward white.
		Vector3f hot = new Vector3f(tint).lerp(new Vector3f(1, 0.95f, 0.8f), 0.15f);
		float foot = FLARE_WIDTH * radius / 2;

		int none = ARGB.colorFromFloat(0, hot.x, hot.y, hot.z);
		float[] x = new float[FLARE_SEGMENTS + 1], y = new float[FLARE_SEGMENTS + 1], nx = new float[FLARE_SEGMENTS + 1], ny = new float[FLARE_SEGMENTS + 1];
		int[] color = new int[FLARE_SEGMENTS + 1];

		for (StarFlares.Loop loop : loops) {
			// A faint one is drawn clear (the buffer has room for every loop).
			float strength = loop.strength() < 0.02f ? 0 : loop.strength();

			// Its middle line across the view, and how bright and thick it is at each point: brightest and thickest
			// at its feet, thinning and fading toward its top.
			for (int k = 0; k <= FLARE_SEGMENTS; k++) {
				double s = k / (double) FLARE_SEGMENTS;
				double angle = StarFlares.angleAlong(loop, s);
				double half = foot * (1 - 0.6 * Math.sin(Math.PI * s));
				double out = Math.max(StarFlares.outAlong(loop, s) * radius, radius + half);
				x[k] = (float) (Math.cos(angle) * out);
				y[k] = (float) (Math.sin(angle) * out);
				color[k] = ARGB.colorFromFloat((float) (0.7 * strength * (0.35 + 0.65 * Math.abs(2 * s - 1))), hot.x, hot.y, hot.z);
			}

			// Its width lies across its own way at each point (at its feet it runs straight out from the sphere).
			for (int k = 0; k <= FLARE_SEGMENTS; k++) {
				int before = Math.max(k - 1, 0), after = Math.min(k + 1, FLARE_SEGMENTS);
				float tx = x[after] - x[before], ty = y[after] - y[before];
				float length = (float) Math.sqrt(tx * tx + ty * ty);
				float half = (float) (foot * (1 - 0.6 * Math.sin(Math.PI * k / FLARE_SEGMENTS)));
				nx[k] = length < 1e-6f ? 0 : -ty / length * half;
				ny[k] = length < 1e-6f ? 0 : tx / length * half;
			}

			// Soft across: brightest along its middle, fading out to either side.
			for (int k = 0; k < FLARE_SEGMENTS; k++) {
				int j = k + 1;
				quad(pose, buffer, side, up, nearer, x[k] - nx[k], y[k] - ny[k], none, x[k], y[k], color[k], x[j], y[j], color[j], x[j] - nx[j], y[j] - ny[j], none);
				quad(pose, buffer, side, up, nearer, x[k], y[k], color[k], x[k] + nx[k], y[k] + ny[k], none, x[j] + nx[j], y[j] + ny[j], none, x[j], y[j], color[j]);
			}
		}
	}

	/** A quad across the view from four points on it (along its left and up), each with its color; both ways round. */
	private static void quad(PoseStack.Pose pose, VertexConsumer buffer, Vector3f side, Vector3f up, Vector3f at, float x0, float y0, int c0, float x1, float y1, int c1,
			float x2, float y2, int c2, float x3, float y3, int c3) {
		point(pose, buffer, side, up, at, x0, y0, c0, 0, 0);
		point(pose, buffer, side, up, at, x1, y1, c1, 0, 0);
		point(pose, buffer, side, up, at, x2, y2, c2, 0, 0);
		point(pose, buffer, side, up, at, x3, y3, c3, 0, 0);
		point(pose, buffer, side, up, at, x3, y3, c3, 0, 0);
		point(pose, buffer, side, up, at, x2, y2, c2, 0, 0);
		point(pose, buffer, side, up, at, x1, y1, c1, 0, 0);
		point(pose, buffer, side, up, at, x0, y0, c0, 0, 0);
	}

	private static void point(PoseStack.Pose pose, VertexConsumer buffer, Vector3f side, Vector3f up, Vector3f at, float x, float y, int color, float u, float v) {
		buffer.addVertex(pose, at.x + side.x * x + up.x * y, at.y + side.y * x + up.y * y, at.z + side.z * x + up.z * y).setUv(u, v).setColor(color);
	}
}
