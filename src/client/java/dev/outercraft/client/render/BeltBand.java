package dev.outercraft.client.render;

import java.util.HashMap;
import java.util.Map;
import java.util.Optional;
import java.util.OptionalDouble;
import java.util.Random;

import com.mojang.blaze3d.pipeline.RenderTarget;
import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.blaze3d.vertex.BufferBuilder;
import com.mojang.blaze3d.vertex.ByteBufferBuilder;
import com.mojang.blaze3d.vertex.DefaultVertexFormat;
import com.mojang.blaze3d.vertex.MeshData;
import com.mojang.renderpearl.api.buffers.GpuBuffer;
import com.mojang.renderpearl.api.commands.RenderPass;
import com.mojang.renderpearl.api.pipeline.BlendFunction;
import com.mojang.renderpearl.api.pipeline.ColorTargetState;
import com.mojang.renderpearl.api.pipeline.PrimitiveTopology;
import com.mojang.renderpearl.api.pipeline.RenderPipeline;
import org.joml.Matrix3d;
import org.joml.Matrix4f;
import org.joml.Vector3d;
import org.joml.Vector3f;
import org.joml.Vector4f;

import net.minecraft.client.renderer.BindGroupLayouts;
import net.minecraft.client.renderer.RenderPipelines;

import dev.outercraft.OuterCraft;
import dev.outercraft.physics.GravityField;
import dev.outercraft.universe.Belt;
import dev.outercraft.universe.BodySpec;
import dev.outercraft.universe.Ecliptic;
import dev.outercraft.universe.Orbit;
import dev.outercraft.universe.Universe;

/**
 * The asteroid belt seen as a whole: a faint band of specks in its plane, the countless small rocks
 * between its clusters. Each speck is always the same few pixels across however near or far it is, so
 * from the ground the band is a dusting of points across the night sky, and from inside it there are
 * no big blocks rushing past. The band turns with the clusters. Only the clusters themselves are real.
 */
final class BeltBand {
	/** Specks drawn into the sky, added to what is behind them (see {@code belt_speck.vsh}). */
	private static final RenderPipeline SPECKS = RenderPipelines.register(RenderPipeline.builder(RenderPipelines.GLOBALS_SNIPPET)
			.withBindGroupLayout(BindGroupLayouts.PROJECTION)
			.withBindGroupLayout(BindGroupLayouts.DYNAMIC_TRANSFORMS)
			.withLocation(OuterCraft.id("pipeline/belt_specks"))
			.withVertexShader(OuterCraft.id("core/belt_speck"))
			.withFragmentShader(OuterCraft.id("core/belt_speck"))
			.withColorTargetState(new ColorTargetState(BlendFunction.ADDITIVE))
			.withVertexBinding(0, DefaultVertexFormat.POSITION_TEX_COLOR)
			.withPrimitiveTopology(PrimitiveTopology.QUADS)
			.withCull(false)
			.build());

	/** How many specks make up a belt. */
	static final int SPECKS_PER_BELT = 2000;

	/** How big a speck looks: its radius on the screen, in pixels. */
	private static final double SPECK_PIXELS = 1.6;

	/** How bright the band is against a black sky. */
	private static final float BRIGHTNESS = 0.55f;

	/** Bodies and bands are shrunk toward the camera to fit this far away (see DistantBodies). */
	private static final double DRAW_DISTANCE = 100;

	private static final Map<Belt, GpuBuffer> MESHES = new HashMap<>();

	private BeltBand() {
	}

	/** Makes sure the pipeline is registered before the game first compiles its shaders. */
	static void init() {
	}

	/** Frees the graphics memory. Render thread only. */
	static void reset() {
		MESHES.values().forEach(GpuBuffer::close);
		MESHES.clear();
	}

	/**
	 * Draws every belt.
	 *
	 * @param starCenter where the belt's star is, from the camera, in the camera's map axes
	 * @param spaceToMap turns space's axes into the camera's map axes
	 * @param dark how dark the sky is (0 by day, 1 at night or in space); the band is only seen against a dark sky
	 * @param pixelsPerRadian how many pixels of the screen one radian of the view covers
	 */
	static void render(RenderTarget target, Universe universe, Vector3d starCenter, Matrix3d spaceToMap, double t, float dark, double pixelsPerRadian) {
		float strength = BRIGHTNESS * dark;

		if (strength < 0.01f) {
			return;
		}

		for (Belt belt : universe.belts()) {
			BodySpec star = universe.body(belt.parent());

			if (star == null) {
				continue;
			}

			GpuBuffer mesh = MESHES.computeIfAbsent(belt, BeltBand::build);
			float shrink = (float) Math.min(1, DRAW_DISTANCE / (starCenter.length() + belt.radius() + belt.halfWidth()));
			Matrix4f modelView = RenderSystem.getModelViewMatrixCopy()
					.translate((float) starCenter.x * shrink, (float) starCenter.y * shrink, (float) starCenter.z * shrink)
					.scale(shrink)
					.mul(new Matrix4f().set(ClientSky.toFloat(spaceToMap)))
					.rotate((float) turned(belt, star, t), (float) Ecliptic.NORMAL.x(), (float) Ecliptic.NORMAL.y(), (float) Ecliptic.NORMAL.z());
			// The speck shader reads its size, as a share of its distance, from the model offset.
			Vector3f size = new Vector3f((float) (SPECK_PIXELS / pixelsPerRadian), 0, 0);
			RenderSystem.AutoStorageIndexBuffer quadIndices = RenderSystem.getSequentialBuffer(PrimitiveTopology.QUADS);

			try (RenderPass pass = RenderSystem.getDevice().createCommandEncoder()
					.createRenderPass(() -> "OuterCraft belt specks", target.getColorTextureView(), Optional.empty(), target.getDepthTextureView(), OptionalDouble.empty())) {
				pass.setPipeline(RenderSystem.getCompiledPipeline(PackTargets.pipeline(SPECKS, target)));
				RenderSystem.bindDefaultUniforms(pass);
				pass.setVertexBuffer(0, mesh.slice());
				pass.setIndexBuffer(quadIndices.getBuffer(SPECKS_PER_BELT * 6), quadIndices.type());
				pass.setUniform("DynamicTransforms", RenderSystem.getDynamicUniforms().writeTransform(modelView, new Vector4f(strength, strength, strength, 1), size, new Matrix4f()));
				pass.drawIndexed(SPECKS_PER_BELT * 6, 1, 0, 0, 0);
			}
		}
	}

	/**
	 * How far round the belt has turned by time {@code t}, in radians about the system's plane's
	 * normal: as far as its middle lane, measured from where a speck on it starts to where it is now.
	 */
	static double turned(Belt belt, BodySpec star, double t) {
		Orbit middle = new Orbit(belt.parent(), belt.radius(), 0, 0, 0, 0, 0);
		double mu = GravityField.mu(star);
		Vector3d start = new Vector3d(), now = new Vector3d();
		middle.stateAt(mu, 0, start, null);
		middle.stateAt(mu, t % middle.period(mu), now, null);
		double angle = start.angle(now);
		return start.cross(now, new Vector3d()).dot(Ecliptic.NORMAL) >= 0 ? angle : -angle;
	}

	/**
	 * The specks, in space's axes from the star: spread across the belt's width, thickest in the middle,
	 * a little above and below its plane, each a quad whose four corners share its center and differ in
	 * texture coordinates (which the shader turns into a corner of a little square facing the camera).
	 */
	private static GpuBuffer build(Belt belt) {
		Random random = new Random(belt.seed());
		Vector3d up = new Vector3d(Ecliptic.NORMAL), at = new Vector3d();

		try (ByteBufferBuilder bytes = ByteBufferBuilder.exactlySized(SPECKS_PER_BELT * 4 * DefaultVertexFormat.POSITION_TEX_COLOR.getVertexSize())) {
			BufferBuilder builder = new BufferBuilder(bytes, PrimitiveTopology.QUADS, DefaultVertexFormat.POSITION_TEX_COLOR);

			for (int i = 0; i < SPECKS_PER_BELT; i++) {
				double across = (random.nextDouble() + random.nextDouble() - 1) * belt.halfWidth();
				Orbit place = new Orbit(belt.parent(), belt.radius() + across, 0, 0, 0, 0, random.nextDouble() * 2 * Math.PI);
				place.stateAt(1, 0, at, null);
				at.fma(random.nextGaussian() * belt.halfWidth() * 0.15, up);
				int shade = 90 + random.nextInt(90);
				// Grey to brownish grey, and now and then the pale blue of ice.
				int color = random.nextDouble() < 0.15 ? 0xFF000000 | (shade * 7 / 10) << 16 | (shade * 8 / 10) << 8 | shade
						: 0xFF000000 | shade << 16 | (shade * 9 / 10) << 8 | (shade * 8 / 10);

				for (int corner = 0; corner < 4; corner++) {
					builder.addVertex((float) at.x, (float) at.y, (float) at.z).setUv(corner == 1 || corner == 2 ? 1 : 0, corner >> 1).setColor(color);
				}
			}

			try (MeshData data = builder.buildOrThrow()) {
				return RenderSystem.getDevice().createBuffer(() -> "OuterCraft belt " + belt.name(), GpuBuffer.USAGE_VERTEX, data.vertexBuffer());
			}
		}
	}
}
