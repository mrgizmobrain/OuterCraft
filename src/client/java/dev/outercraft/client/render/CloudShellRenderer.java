package dev.outercraft.client.render;

import java.util.Arrays;
import java.util.BitSet;
import java.util.HashMap;
import java.util.Map;
import java.util.Optional;
import java.util.OptionalDouble;
import java.util.concurrent.CompletableFuture;
import java.util.function.Predicate;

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
import com.mojang.renderpearl.api.GpuFormat;
import com.mojang.renderpearl.api.buffers.GpuBuffer;
import com.mojang.renderpearl.api.buffers.GpuBufferSlice;
import com.mojang.renderpearl.api.commands.RenderPass;
import com.mojang.renderpearl.api.pipeline.BlendFunction;
import com.mojang.renderpearl.api.pipeline.ColorTargetState;
import com.mojang.renderpearl.api.pipeline.CompareOp;
import com.mojang.renderpearl.api.pipeline.DepthStencilState;
import com.mojang.renderpearl.api.pipeline.PrimitiveTopology;
import com.mojang.renderpearl.api.pipeline.RenderPipeline;

import net.fabricmc.fabric.api.client.rendering.v1.level.LevelRenderContext;
import net.minecraft.client.CloudStatus;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.renderer.BindGroupLayouts;
import net.minecraft.client.renderer.RenderPipelines;
import net.minecraft.util.ARGB;
import net.minecraft.util.Mth;
import net.minecraft.world.attribute.EnvironmentAttributes;
import net.minecraft.world.phys.Vec3;

import dev.outercraft.OuterCraft;
import dev.outercraft.client.ClientSystem;
import dev.outercraft.client.round.RoundHorizon;
import dev.outercraft.client.round.RoundUniforms;
import dev.outercraft.client.round.RoundView;
import dev.outercraft.client.settings.ClientSettings;
import dev.outercraft.compat.shaderpacks.PackSourcePatches;
import dev.outercraft.environment.CloudLight;
import dev.outercraft.environment.CloudPuffs;
import dev.outercraft.environment.CloudRims;
import dev.outercraft.environment.CloudShell;
import dev.outercraft.math.CubeFace;
import dev.outercraft.math.FaceTransform;
import dev.outercraft.math.Rot90;
import dev.outercraft.round.EdgeHeights;
import dev.outercraft.round.RoundPictures;
import dev.outercraft.round.RoundShape;
import dev.outercraft.universe.BodySpec;
import dev.outercraft.universe.Frame;
import dev.outercraft.universe.UniverseClock;
import dev.outercraft.universe.UniverseDimension;

/**
 * Draws planets' cloud shells (see {@link CloudShell}) in place of the game's own flat layer, which is
 * left out in the universe. Standing on a planet (in one of its faces' maps), its shell is drawn at
 * its true size at the end of the main pass, so the ground and anything on it hide clouds behind them
 * and mountains rise through them; from there it is boxes of cloud overhead, bending down over the
 * edges at the horizon. From anywhere else, each planet's shell is drawn over its far-off model in the
 * sky: only the cells' tops, a see-through layer. Either way the star lights them from day to night
 * along the layer (see {@link CloudLight}), and the shader leaves out clouds whose line of sight
 * passes through the planet.
 *
 * <p>Overhead, only the cells that can be seen past the planet are drawn (most of the shell is
 * behind it), worked out again as the camera moves. Which cells hold cloud is worked out off the
 * render thread every couple of seconds, and the meshes rebuilt from it; as the pattern drifts, cells
 * grow out of nothing and shrink away again, so that a cloud's rim is of smaller ones. (They faded in
 * and out until 2026-12-23: see-through squares, black against the sky high up with some shader packs.)
 * With the game's clouds set to Fancy, those round the camera are puffs instead of plain cells (see {@link CloudPuffsMesh}).
 *
 * <p>Round a planet drawn as a ball (Phase 10) the shell is a ball too, laid on that as the ground is, by the vertex shader: the
 * meshes are the same.
 */
public final class CloudShellRenderer {
	/** Clouds overhead: translucent, behind the ground, hiding each other. */
	private static final RenderPipeline NEAR = RenderPipelines.register(RenderPipeline.builder(RenderPipelines.GLOBALS_SNIPPET)
			.withBindGroupLayout(BindGroupLayouts.PROJECTION)
			.withBindGroupLayout(BindGroupLayouts.DYNAMIC_TRANSFORMS)
			.withBindGroupLayout(RoundUniforms.LAYOUT)
			.withLocation(OuterCraft.id("pipeline/cloud_shell"))
			.withVertexShader(OuterCraft.id("core/cloud_shell"))
			.withFragmentShader(OuterCraft.id("core/cloud_shell"))
			.withColorTargetState(new ColorTargetState(BlendFunction.TRANSLUCENT))
			.withVertexBinding(0, DefaultVertexFormat.POSITION_COLOR_NORMAL)
			.withPrimitiveTopology(PrimitiveTopology.QUADS)
			.withDepthStencilState(DepthStencilState.DEFAULT)
			.withCull(true)
			.build());

	/**
	 * Plain cells once more, before {@link #NEAR}: only how far off they are. So only what is nearest shows, and clouds are
	 * no more solid where one is behind another. (Those up close are drawn in order instead: see {@link CloudPuffsMesh}.)
	 */
	private static final RenderPipeline NEAR_DEPTH = RenderPipelines.register(RenderPipeline.builder(RenderPipelines.GLOBALS_SNIPPET)
			.withBindGroupLayout(BindGroupLayouts.PROJECTION)
			.withBindGroupLayout(BindGroupLayouts.DYNAMIC_TRANSFORMS)
			.withBindGroupLayout(RoundUniforms.LAYOUT)
			.withLocation(OuterCraft.id("pipeline/cloud_shell_depth"))
			.withVertexShader(OuterCraft.id("core/cloud_shell"))
			.withFragmentShader(OuterCraft.id("core/cloud_shell"))
			.withColorTargetState(new ColorTargetState(Optional.empty(), GpuFormat.RGBA8_UNORM, ColorTargetState.WRITE_NONE))
			.withVertexBinding(0, DefaultVertexFormat.POSITION_COLOR_NORMAL)
			.withPrimitiveTopology(PrimitiveTopology.QUADS)
			.withDepthStencilState(DepthStencilState.DEFAULT)
			.withCull(true)
			.build());

	/** The pipeline clouds overhead are drawn with: a shader pack draws them with its cloud program instead (see {@code compat/iris}). */
	public static RenderPipeline nearPipeline() {
		return NEAR;
	}

	/** Clouds over a far-off planet in the sky: over its model, with no depths of their own. */
	private static final RenderPipeline FAR = RenderPipelines.register(RenderPipeline.builder(RenderPipelines.GLOBALS_SNIPPET)
			.withBindGroupLayout(BindGroupLayouts.PROJECTION)
			.withBindGroupLayout(BindGroupLayouts.DYNAMIC_TRANSFORMS)
			.withBindGroupLayout(RoundUniforms.LAYOUT)
			.withLocation(OuterCraft.id("pipeline/far_cloud_shell"))
			.withVertexShader(OuterCraft.id("core/cloud_shell"))
			.withFragmentShader(OuterCraft.id("core/cloud_shell"))
			.withColorTargetState(new ColorTargetState(BlendFunction.TRANSLUCENT))
			.withVertexBinding(0, DefaultVertexFormat.POSITION_COLOR)
			.withPrimitiveTopology(PrimitiveTopology.QUADS)
			.withDepthStencilState(new DepthStencilState(CompareOp.ALWAYS_PASS, false))
			.withCull(true)
			.build());

	/** How often, in ticks, which cells hold cloud is worked out again, for the planet the camera is at and for those seen from afar. */
	static final int REFRESH = 40, REFRESH_AFAR = 100;
	/** How bright a cell's top, sides and bottom are, as the game shades its clouds, and how see-through they are. */
	static final float TOP = 1, SIDE = 0.85f, BOTTOM = 0.72f, OPACITY = 0.85f;
	/** Cells holding less cloud than this are left out, and ones holding more than this are whole (see {@link CloudRims}). */
	private static final float THINNEST = CloudRims.THINNEST;
	static final float WHOLE = CloudRims.WHOLE;
	/** Clouds overhead fade with distance from here to there, as the game's fade into the haze. */
	private static final float FADE_FROM = 256, FADE_TO = 768;
	/** Seen from afar, the cloud tops let this much of the ground show through at most. */
	private static final float FAR_OPACITY = 0.75f;
	/** Lines of sight passing this far inside the nominal surface pass through the planet. */
	private static final float UNDERGROUND = 2;

	/** For clouds seen from near: each cell's whole box (top, bottom, sides) as a run of quads, cell after cell, face by face, with where each cell's run starts and how long it is. */
	private record Boxes(BuiltQuads quads, int[][] first, int[][] count) {
	}

	/** For clouds seen from afar: only the tops, face by face. */
	private record Tops(BuiltQuads quads, int[] first, int[] count) {
	}

	/** A shell worked out (off the render thread, since 2026-12-24), but not yet in graphics memory: it has to be uploaded or closed. */
	private record Built(float[][] covers, @Nullable Boxes boxes, Tops tops) implements AutoCloseable {
		/** Render thread only. */
		Mesh upload() {
			return new Mesh(boxes, boxes == null ? null : boxes.quads.upload("OuterCraft clouds"), tops, tops.quads.upload("OuterCraft far clouds"));
		}

		@Override
		public void close() {
			if (boxes != null) {
				boxes.quads.close();
			}

			tops.quads.close();
		}
	}

	/** A shell in graphics memory (a buffer is null if there is nothing in it): the boxes only of the planet the camera is at. */
	private record Mesh(@Nullable Boxes boxes, @Nullable GpuBuffer boxQuads, Tops tops, @Nullable GpuBuffer topQuads) {
		void close() {
			if (boxQuads != null) {
				boxQuads.close();
			}

			if (topQuads != null) {
				topQuads.close();
			}
		}
	}

	/** One planet's clouds: the meshes being drawn, the next ones being worked out, and the runs of cells to draw from where the camera last was. */
	private static final class Shell {
		final CloudShell clouds;
		/** What its clouds' light is multiplied by: on a gas giant toward the color of its deck of cloud, a lighter shade of it. */
		final Vector3f tint;
		@Nullable Mesh mesh;
		@Nullable CompletableFuture<Built> next;
		long askedAt = Long.MIN_VALUE;
		int[] runs = new int[0];
		@Nullable Vector3d runsFrom;
		@Nullable Mesh runsFor;
		@Nullable CloudPuffsMesh runsBeside;
		/** How much cloud each cell of the mesh being drawn holds. */
		float @Nullable [][] covers;
		/** The clouds up close, the next ones being worked out, where from and when they were last asked for, and room for that. */
		@Nullable CloudPuffsMesh puffs;
		@Nullable CompletableFuture<CloudPuffsMesh.Built> nextPuffs;
		final Vector3d puffsFrom = new Vector3d(Double.NaN);
		long puffsAskedAt = Long.MIN_VALUE;
		CloudPuffs.Columns columns = new CloudPuffs.Columns();
		/**
		 * The points of each cell that tell whether it can be seen (the middle and corners of its top), five
		 * x, y, z a cell, cell after cell, face by face: the same for every mesh, so worked out once, and only
		 * once the shell is seen from under it (a big world's were tens of megabytes, made again every
		 * couple of seconds for every planet with clouds in sight).
		 */
		float @Nullable [][] lookouts;
		/** Likewise where each cell is on a planet drawn as a ball: its middle there and how far out it goes, x, y, z and that; being worked out until done. */
		@Nullable CompletableFuture<float[][]> onBall;
		/** Whether the runs are of cells seen past a ball. */
		boolean runsOnBall;

		Shell(CloudShell clouds, int color) {
			this.clouds = clouds;
			this.tint = new Vector3f(1).lerp(new Vector3f(ARGB.red(color) / 255f, ARGB.green(color) / 255f, ARGB.blue(color) / 255f), DECK_COLOR);
		}

		/** Lets go of all of it. */
		void forget() {
			if (mesh != null) {
				mesh.close();
				mesh = null;
			}

			if (next != null) {
				next.thenAccept(Built::close);
				next = null;
			}

			forgetPuffs();
		}

		/** Lets go of the clouds up close. */
		void forgetPuffs() {
			if (puffs != null) {
				puffs.close();
				puffs = null;
			}

			if (nextPuffs != null) {
				nextPuffs.thenAccept(CloudPuffsMesh.Built::close);
				nextPuffs = null;
				// (It may still be at work in this.)
				columns = new CloudPuffs.Columns();
			}

			puffsAskedAt = Long.MIN_VALUE;
		}

		/** Asks for the clouds up close again when they are due (as the camera moves, and the clouds drift), and takes them up when ready. */
		void refreshPuffs(ClientLevel level, Vector3d eye, boolean soft) {
			if (nextPuffs != null && nextPuffs.isDone()) {
				CloudPuffsMesh ready = nextPuffs.join().upload();
				nextPuffs = null;

				if (puffs != null) {
					puffs.close();
				}

				puffs = ready;
			}

			long now = level.getGameTime(), since = now - puffsAskedAt;

			if (nextPuffs == null && covers != null && (puffsAskedAt == Long.MIN_VALUE || since < 0 || since >= PUFFS_REFRESH || since >= 2 && !(puffsFrom.distanceSquared(eye) < PUFFS_STEP * PUFFS_STEP))) {
				double t = UniverseClock.time(level);
				float rain = level.getRainLevel(1);
				float[][] around = covers;
				Vector3d from = new Vector3d(eye);
				CloudPuffs.Columns room = columns;
				puffsAskedAt = now;
				puffsFrom.set(eye);
				nextPuffs = CompletableFuture.supplyAsync(() -> CloudPuffsMesh.build(clouds, around, t, rain, from, room, soft));
			}
		}
	}

	/** The clouds up close are worked out again this often, in ticks, or once the camera has moved this far, in blocks. */
	private static final int PUFFS_REFRESH = 10, PUFFS_STEP = 4;
	/** The planet whose clouds are drawn up close. */
	private static @Nullable Shell upClose;

	private static final Map<BodySpec, Shell> SHELLS = new HashMap<>();

	/** How far a gas giant's drawn clouds lean to its deck's color. */
	private static final float DECK_COLOR = 0.6f;
	private static volatile Vector3f nearTint = new Vector3f(1);

	/** What the light of the clouds overhead (or of the body below) is multiplied by, as last drawn. */
	public static Vector3f nearTint() {
		return nearTint;
	}

	/** The color the game would give its own clouds this frame (by day, night, eclipse and weather where the camera is), kept when they are left out. */
	public static volatile int frameColor = 0xCCFFFFFF;

	/** For tests: how many cloud quads were drawn overhead in the last frame, and how many shells over far-off planets. */
	public static volatile int nearQuadsDrawn, puffQuadsDrawn, farShellsDrawn;

	/** For tests: leaves the clouds overhead out. */
	public static volatile boolean hideNear;

	/**
	 * Whether the player wants none: these stand in for the game's own, so unless {@link ClientSettings#CLOUDS} says otherwise
	 * they go with them (2026-12-24). The player's setting itself, not what a shader pack makes of it: many packs turn the
	 * game's flat layer off to draw clouds of their own, which go over these.
	 */
	private static boolean off() {
		return ClientSettings.clouds() == CloudStatus.OFF;
	}

	private CloudShellRenderer() {
	}

	/** Makes sure the pipelines are registered before the game first compiles its shaders. */
	public static void init() {
	}

	/** Frees the graphics memory. Render thread only. */
	public static void reset() {
		SHELLS.values().forEach(Shell::forget);
		SHELLS.clear();
		upClose = null;
		nearTint = new Vector3f(1);
	}

	/** Lets go of the clouds of planets no longer drawn. Render thread only. */
	static void keepOnly(Predicate<BodySpec> drawn) {
		SHELLS.entrySet().removeIf(entry -> {
			if (drawn.test(entry.getKey())) {
				return false;
			}

			entry.getValue().forget();
			return true;
		});
	}

	/**
	 * At the end of the main pass, unless drawn already this frame (see {@link #renderNearBeforeOnTop}): the
	 * clouds of the planet whose face the camera is on, at their true
	 * size, the cells that can be seen past the planet.
	 */
	public static void renderNear(LevelRenderContext context) {
		if (!nearDrawnThisFrame) {
			renderNear(context.levelState().cameraRenderState.pos);
		}
	}

	/**
	 * Before the game draws what goes on top of everything (outlines some mods ask for, through it), which
	 * clears the depth of what is in front: drawn after that, the clouds were seen through the world and its
	 * blocks (found 2026-12-01). In a frame without any, they are drawn at the end of the main pass.
	 */
	public static void renderNearBeforeOnTop(Vec3 camera) {
		if (!nearDrawnThisFrame) {
			renderNear(camera);
		}
	}

	/**
	 * Above a planet, in its space, just after its ground: its clouds now, so that what stands in front of the planet (see
	 * {@code DistantBodies.overGround}), its air included, is drawn over them. Later, with the world, they showed through
	 * the air of the twin in front of them.
	 */
	static void renderFromSpaceNow(Vec3 camera) {
		renderNear(camera);
	}

	/** Whether the near clouds were drawn already this frame. */
	private static boolean nearDrawnThisFrame;

	/** Above a planet, in its space: the planet, where its center is from the camera, and its turn into the map (set as the sky is drawn). */
	private static @Nullable BodySpec spaceBody;
	private static @Nullable Vector3d spaceCenter;
	private static org.joml.@Nullable Matrix3d spaceBodyToMap;

	/**
	 * Above a planet, in its space, its clouds are drawn as from its ground (at their true size, boxes and
	 * all) rather than as tops over its model, so that going up into space they carry on as they were
	 * (Phase 6m): the camera's planet, where its center is from the camera, and its turn into the map.
	 */
	static void fromSpace(BodySpec body, Vector3d center, org.joml.Matrix3d bodyToMap) {
		spaceBody = body;
		spaceCenter = new Vector3d(center);
		spaceBodyToMap = new org.joml.Matrix3d(bodyToMap);
	}

	private static void renderNear(Vec3 camera) {
		// With a shader pack, the far ground's water goes in first, after the world's solid ground (see DistantBodies).
		FarGroundRenderer.drawWaterAfterTheWorld();
		nearDrawnThisFrame = true;
		nearQuadsDrawn = puffQuadsDrawn = 0;

		if (off() && !SHELLS.isEmpty()) {
			reset();
		}

		if (hideNear || off()) {
			return;
		}

		Minecraft minecraft = Minecraft.getInstance();
		ClientLevel level = minecraft.level;

		if (level == null || !UniverseDimension.is(level)) {
			return;
		}

		Frame frame = ClientSystem.current().frameAt(camera.x, camera.y, camera.z);
		BodySpec above = spaceBody;
		Vector3d center = spaceCenter;
		org.joml.Matrix3d bodyToMap = spaceBodyToMap;
		spaceBody = null;

		if (frame == null || !frame.isFace() && (!frame.isSpace() || above != frame.body() || center == null || bodyToMap == null)) {
			return;
		}

		Shell shell = shellFor(frame.body(), level, true);
		Mesh mesh = shell == null ? null : shell.mesh;
		// With a shader pack, through its cloud program (see compat/iris), into the game's target as the game's clouds are.
		boolean throughPack = PackTargets.throughPack.getAsBoolean();
		RenderTarget target = throughPack ? minecraft.gameRenderer.mainRenderTarget() : PackTargets.world.apply(minecraft.gameRenderer.mainRenderTarget());

		if (mesh == null || mesh.boxes == null || target.getColorTextureView() == null || target.getDepthTextureView() == null) {
			return;
		}

		Vector3d eye;
		Matrix4f modelView;

		if (frame.isFace()) {
			FaceTransform map = frame.transform();
			eye = map.plotToBody(new Vector3d(camera.x, camera.y, camera.z), new Vector3d());
			// (Not from where all else in the sky is seen from: its places are moved as the ground's are.)
			modelView = RenderSystem.getModelViewMatrixCopy()
					.translate((float) (map.originX() - camera.x), (float) (map.originY() - camera.y), (float) (map.originZ() - camera.z))
					.mul(matrix(frame.face().bodyToLocal()));
		} else {
			eye = new org.joml.Matrix3d(bodyToMap).transpose().transform(new Vector3d(center).negate());
			modelView = RenderSystem.getModelViewMatrixCopy().translate((float) center.x, (float) center.y, (float) center.z)
					.mul(new Matrix4f().set(ClientSky.toFloat(bodyToMap)));
		}

		double planet = frame.body().halfWidth() - UNDERGROUND;
		RoundView round = RoundView.now();
		// Which cells are round the camera, on a planet drawn as a ball.
		Vector3d among = round == null ? eye : RoundShape.onCube(RoundPictures.shape(frame.body()).find(eye.x, eye.y, eye.z, new RoundShape.Spot()), CubeFace.height(eye.x, eye.y, eye.z), new Vector3d());

		if (upClose != null && upClose != shell) {
			upClose.forgetPuffs();
		}

		upClose = shell;

		if (ClientSettings.clouds() == CloudStatus.FANCY) {
			shell.refreshPuffs(level, among, !throughPack);
		} else {
			shell.forgetPuffs();
		}

		// The cells that can be seen, worked out again once the camera has moved a little.
		if (round != null && shell.onBall == null) {
			shell.onBall = CompletableFuture.supplyAsync(() -> onBall(shell.clouds));
		}

		boolean onBall = round != null && shell.onBall.isDone();

		if (shell.runsFor != mesh || shell.runsBeside != shell.puffs || shell.runsFrom == null || shell.runsFrom.distanceSquared(eye) > 1 || shell.runsOnBall != onBall) {
			if (shell.lookouts == null && round == null) {
				shell.lookouts = lookouts(shell.clouds);
			}

			shell.runs = visibleRuns(mesh.boxes, round != null ? cellsOver(round, onBall ? shell.onBall.join() : null) : cellsOver(shell.lookouts, eye, planet), shell.puffs);
			shell.runsOnBall = onBall;
			shell.runsFrom = eye;
			shell.runsFor = mesh;
			shell.runsBeside = shell.puffs;
		}

		CloudPuffsMesh puffs = shell.puffs;

		if (shell.runs.length == 0 && puffs == null) {
			return;
		}

		int color = frameColor;
		nearTint = new Vector3f(shell.tint).mul(EclipseLight.onClouds());
		// (A pack's own program is told of the tint, and takes no color from here.)
		Vector3f tint = throughPack && PackSourcePatches.lightsClouds() ? new Vector3f(1) : nearTint;
		// (A pack's picture is dimmed in an eclipse once it is done.)
		Vector3f given = new Vector3f(ARGB.red(color), ARGB.green(color), ARGB.blue(color)).div(255).add(EclipseLight.taken(EnvironmentAttributes.CLOUD_COLOR)).mul(tint);
		Vector4f light = new Vector4f(given, ARGB.alpha(color) / 255f);
		// In a hothouse's haze they fade out with everything else, so its overcast's far reaches (where the
		// shell bends over the cube's edges, drawn as lines across the sky) are hidden too.
		float[] haze = Haze.distances(level, minecraft.gameRenderer.mainCamera());
		// Going up, they fade farther off, as the far ground below is seen farther (all the way round the planet, from space).
		float height = (float) (round != null ? round.height() : AtmosphereSky.heightAbove(frame.body(), eye)), from = FADE_FROM + 2 * height, to = FADE_TO + 4 * height;
		// With a pack, its cloud program works out the star's light on them itself, or if it isn't understood, they get it face by face.
		boolean byFace = throughPack && !PackSourcePatches.lightsClouds();
		CloudLight starlight = DistantBodies.cloudLight();
		double ball = round == null ? 0 : round.picture().amount();
		Vector3d seenFrom = round == null ? eye : new Vector3d(eye).sub(round.picture().middle(new Vector3d()).mul(ball));
		// (While it is only partly a ball, by the one that is in all of it.)
		Matrix4f extra = extra(shell.clouds, seenFrom, round == null ? planet : -Mth.lerp(ball, planet, RoundView.radius(round.picture().shape(), -UNDERGROUND) / round.picture().size()),
				haze == null ? from : Math.min(from, haze[0]), haze == null ? to : Math.min(to, haze[1]), throughPack ? null : starlight);
		int longest = puffs == null ? 0 : puffs.longest(), drawn = 0;

		for (int r = 1; r < shell.runs.length; r += 3) {
			longest = Math.max(longest, shell.runs[r]);
		}

		try (RenderPass pass = RenderSystem.getDevice().createCommandEncoder()
				.createRenderPass(() -> "OuterCraft clouds", target.getColorTextureView(), Optional.empty(), target.getDepthTextureView(), OptionalDouble.empty())) {
			RenderSystem.AutoStorageIndexBuffer quadIndices = RenderSystem.getSequentialBuffer(PrimitiveTopology.QUADS);
			GpuBuffer indices = quadIndices.getBuffer(longest * 6);
			GpuBufferSlice[] uniforms = new GpuBufferSlice[CubeFace.ALL.length];

			for (int f = 0; f < uniforms.length; f++) {
				CubeFace face = CubeFace.ALL[f];
				float lit = byFace ? (float) Math.min(1, starlight.at(face.normalX(), face.normalY(), face.normalZ())) : 1;
				uniforms[f] = f > 0 && !byFace ? uniforms[0]
						: RenderSystem.getDynamicUniforms().writeTransform(modelView, new Vector4f(light.x * lit, light.y * lit, light.z * lit, light.w), new Vector3f(), extra);
			}

			if (puffs != null) {
				pass.setPipeline(RenderSystem.getCompiledPipeline(throughPack ? NEAR : PackTargets.pipeline(NEAR, target)));
				RenderSystem.bindDefaultUniforms(pass);
				pass.setUniform(RoundUniforms.NAME, RoundUniforms.ofBody());
				pass.setVertexBuffer(0, puffs.buffer().slice());
				pass.setIndexBuffer(indices, quadIndices.type());

				GpuBufferSlice bound = null;

				for (int f : puffs.order()) {
					if (puffs.count(f) > 0) {
						bound = gather(pass, uniforms[f], bound, puffs.first(f), puffs.count(f));
						drawn += puffs.count(f);
					}
				}

				QuadRuns.flush(pass);
				puffQuadsDrawn = drawn;
			}

			for (RenderPipeline pipeline : shell.runs.length == 0 ? new RenderPipeline[0] : throughPack ? new RenderPipeline[] {NEAR} : new RenderPipeline[] {NEAR_DEPTH, NEAR}) {
				pass.setPipeline(RenderSystem.getCompiledPipeline(throughPack ? pipeline : PackTargets.pipeline(pipeline, target)));
				RenderSystem.bindDefaultUniforms(pass);
				pass.setUniform(RoundUniforms.NAME, RoundUniforms.ofBody());
				pass.setVertexBuffer(0, mesh.boxQuads.slice());
				pass.setIndexBuffer(indices, quadIndices.type());

				GpuBufferSlice bound = null;

				for (int r = 0; r < shell.runs.length; r += 3) {
					bound = gather(pass, uniforms[shell.runs[r + 2]], bound, shell.runs[r], shell.runs[r + 1]);
					drawn += pipeline == NEAR ? shell.runs[r + 1] : 0;
				}

				QuadRuns.flush(pass);
			}
		}

		nearQuadsDrawn = drawn;
	}

	/** Gathers so many of the bound buffer's quads from one on, to be drawn with those before them if they take the same uniforms; returns what they take. */
	private static GpuBufferSlice gather(RenderPass pass, GpuBufferSlice uniforms, @Nullable GpuBufferSlice given, int first, int quads) {
		if (uniforms != given) {
			QuadRuns.flush(pass);
			pass.setUniform("DynamicTransforms", uniforms);
		}

		QuadRuns.add(quads * 6, first * 4);
		return uniforms;
	}

	/** Which cells can be seen past the planet, by their face and their number on it. */
	private interface Seen {
		boolean seen(int face, int cell);
	}

	/** Those with some point of their top not behind the planet's cube, from {@code eye} (in the body's coordinates). */
	private static Seen cellsOver(float[][] lookouts, Vector3d eye, double planet) {
		return (f, k) -> {
			boolean seen = false;

			for (int p = 0; p < 5 && !seen; p++) {
				int at = (k * 5 + p) * 3;
				seen = !throughCube(eye, lookouts[f][at], lookouts[f][at + 1], lookouts[f][at + 2], planet);
			}

			return seen;
		};
	}

	/** Those not past the horizon of a planet drawn as a ball; all of them, until it is known where they are there. */
	private static Seen cellsOver(RoundView round, float @Nullable [][] onBall) {
		RoundHorizon skyline = round.skyline();
		return (f, k) -> onBall == null || !skyline.hides(onBall[f][k * 4], onBall[f][k * 4 + 1], onBall[f][k * 4 + 2], onBall[f][k * 4 + 3]);
	}

	/** Where each cell is on a planet drawn as a ball ({@link Shell#onBall}), as the vertex shader lays it. On any thread. */
	private static float[][] onBall(CloudShell clouds) {
		int n = clouds.cells(), r = clouds.body().halfWidth();
		RoundShape shape = new RoundShape(r, EdgeHeights.LEVEL);
		RoundShape.Spot spot = new RoundShape.Spot();
		double far = shape.out(clouds.bottom(), 1), step = 2.0 * r / n, out = clouds.cellSize() * far / clouds.bottom() + 2 * CloudShell.THICK;
		CubeFace[] faces = CubeFace.ALL;
		float[][] cells = new float[faces.length][n * n * 4];

		for (int f = 0; f < faces.length; f++) {
			Rot90 toBody = faces[f].localToBody();

			for (int k = 0; k < n * n; k++) {
				double x = -r + (k / n + 0.5) * step, z = -r + (k % n + 0.5) * step;
				shape.find(faces[f], toBody.applyX(x, r, z), toBody.applyY(x, r, z), toBody.applyZ(x, r, z), spot);
				cells[f][k * 4] = (float) (spot.way.x * far);
				cells[f][k * 4 + 1] = (float) (spot.way.y * far);
				cells[f][k * 4 + 2] = (float) (spot.way.z * far);
				cells[f][k * 4 + 3] = (float) out;
			}
		}

		return cells;
	}

	/**
	 * The runs of quads (first, count, face, first, count, face, ...) of the cells that can be seen, and that are not
	 * among those drawn up close. A run is of one face's cells.
	 */
	private static int[] visibleRuns(Boxes boxes, Seen cells, @Nullable CloudPuffsMesh puffs) {
		int[] runs = new int[64];
		int n = 0, open = -1, end = 0;

		for (int f = 0; f < boxes.first.length; f++) {
			int[] first = boxes.first[f], count = boxes.count[f];
			BitSet upClose = puffs == null ? NONE : puffs.cells(f);

			if (open >= 0) {
				runs = add(runs, n, open, end - open, f - 1);
				n += 3;
				open = -1;
			}

			for (int k = 0; k < first.length; k++) {
				if (count[k] == 0) {
					continue;
				}

				boolean seen = !upClose.get(k) && cells.seen(f, k);

				if (seen && open >= 0 && first[k] == end) {
					// Carries on the run.
					end += count[k];
				} else if (seen) {
					if (open >= 0) {
						runs = add(runs, n, open, end - open, f);
						n += 3;
					}

					open = first[k];
					end = first[k] + count[k];
				} else if (open >= 0) {
					runs = add(runs, n, open, end - open, f);
					n += 3;
					open = -1;
				}
			}
		}

		if (open >= 0) {
			runs = add(runs, n, open, end - open, boxes.first.length - 1);
			n += 3;
		}

		return Arrays.copyOf(runs, n);
	}

	private static final BitSet NONE = new BitSet(0);

	private static int[] add(int[] runs, int n, int first, int count, int face) {
		int[] out = n + 3 > runs.length ? Arrays.copyOf(runs, runs.length * 2) : runs;
		out[n] = first;
		out[n + 1] = count;
		out[n + 2] = face;
		return out;
	}

	/** Whether the straight line from the eye to a point passes through a cube of this half-width round the center. */
	static boolean throughCube(Vector3d eye, double px, double py, double pz, double half) {
		double enter = 0, leave = 1;
		double[] from = {eye.x, eye.y, eye.z}, way = {px - eye.x, py - eye.y, pz - eye.z};

		for (int a = 0; a < 3; a++) {
			if (Math.abs(way[a]) < 1e-9) {
				if (Math.abs(from[a]) > half) {
					return false;
				}

				continue;
			}

			double t0 = (-half - from[a]) / way[a], t1 = (half - from[a]) / way[a];
			enter = Math.max(enter, Math.min(t0, t1));
			leave = Math.min(leave, Math.max(t0, t1));

			if (enter > leave) {
				return false;
			}
		}

		return true;
	}

	/**
	 * Over a far-off planet's model in the sky: the tops of its clouds, lit as the model is (see
	 * {@code DistantBodies.drawBody}), but smoothly over its edges. Drawn just after the model.
	 *
	 * @param modelView turns the body's own coordinates into the view, shrunk as the model is
	 * @param eye the camera, in the body's own coordinates
	 * @param sun which way the star is, in the body's axes; null to leave them fully lit
	 * @param day how much brighter a face squarely lit by the star looks than its night side
	 * @param nightSide how bright faces turned away from the star look
	 * @param haze the daylight the air in front scatters over them, as over the planet (black for none)
	 */
	static void renderFar(RenderTarget target, BodySpec body, Matrix4f modelView, Vector3d eye, @Nullable Vector3d sun, Vector3f sunlight, float day, float nightSide,
			float exposure, Vector3f haze) {
		if (off()) {
			return;
		}

		ClientLevel level = Minecraft.getInstance().level;
		Shell shell = level == null ? null : shellFor(body, level, false);
		Mesh mesh = shell == null ? null : shell.mesh;

		if (mesh == null || mesh.topQuads == null) {
			return;
		}

		int[] first = mesh.tops.first, count = mesh.tops.count;

		Vector4f light = new Vector4f((sun == null ? new Vector3f(1) : new Vector3f(sunlight).mul(exposure)).mul(shell.tint), FAR_OPACITY);
		boolean ball = RoundView.isBall(body);
		RoundShape shape = ball ? RoundPictures.shape(body) : null;
		Matrix4f extra = extra(shell.clouds, eye, ball ? -RoundView.radius(shape, -UNDERGROUND) : body.halfWidth() - UNDERGROUND, 0, 0, sun == null ? CloudLight.EVEN : CloudLight.fromSpace(sun, body.halfWidth(), nightSide, day));

		try (RenderPass pass = RenderSystem.getDevice().createCommandEncoder()
				.createRenderPass(() -> "OuterCraft far clouds", target.getColorTextureView(), Optional.empty(), target.getDepthTextureView(), OptionalDouble.empty())) {
			pass.setPipeline(RenderSystem.getCompiledPipeline(PackTargets.pipeline(FAR, target)));
			RenderSystem.bindDefaultUniforms(pass);
			pass.setUniform(RoundUniforms.NAME, ball ? RoundUniforms.ofBody(shape) : RoundUniforms.none());
			pass.setVertexBuffer(0, mesh.topQuads.slice());
			RenderSystem.AutoStorageIndexBuffer quadIndices = RenderSystem.getSequentialBuffer(PrimitiveTopology.QUADS);
			pass.setIndexBuffer(quadIndices.getBuffer(Arrays.stream(count).max().orElse(0) * 6), quadIndices.type());
			CubeFace[] faces = CubeFace.ALL;
			pass.setUniform("DynamicTransforms", RenderSystem.getDynamicUniforms().writeTransform(modelView, light, haze, extra));

			for (int f = 0; f < faces.length; f++) {
				// A face of the shell turned away from the camera is behind the planet.
				double facing = faces[f].normalX() * eye.x + faces[f].normalY() * eye.y + faces[f].normalZ() * eye.z;

				if (count[f] == 0 || !ball && facing < shell.clouds.lowest()) {
					continue;
				}

				pass.drawIndexed(count[f] * 6, 1, 0, first[f] * 4, 0);
			}
		}

		farShellsDrawn++;
	}

	/** Called at the start of each frame's sky. */
	static void startFrame() {
		farShellsDrawn = 0;
		nearDrawnThisFrame = false;
		tookUpThisFrame = false;
	}

	/** The shaders' extra values (see {@code cloud_shell.vsh} and {@code .fsh}): the camera and the planet's stand-in cube, the fade, and the star's light (null for none). */
	private static Matrix4f extra(CloudShell clouds, Vector3d eye, double planet, float fadeFrom, float fadeTo, @Nullable CloudLight light) {
		Matrix4f extra = new Matrix4f().m00((float) eye.x).m01((float) eye.y).m02((float) eye.z).m03((float) planet).m10(fadeFrom).m11(fadeTo).m12((float) clouds.lowersFrom()).m13(0);

		if (light != null) {
			extra.setColumn(2, new Vector4f((float) light.sun().x(), (float) light.sun().y(), (float) light.sun().z(), (float) light.reach()));
			extra.setColumn(3, new Vector4f((float) light.steady(), (float) light.dawn(), (float) light.facing(), 0));
		}

		return extra;
	}

	/** A face's turn as a matrix. */
	static Matrix4f matrix(Rot90 rotation) {
		Vector3d x = rotation.apply(new Vector3d(1, 0, 0), new Vector3d()), y = rotation.apply(new Vector3d(0, 1, 0), new Vector3d()),
				z = rotation.apply(new Vector3d(0, 0, 1), new Vector3d());
		// Column by column: where each of the body's axes goes.
		return new Matrix4f((float) x.x, (float) x.y, (float) x.z, 0, (float) y.x, (float) y.y, (float) y.z, 0, (float) z.x, (float) z.y, (float) z.z, 0, 0, 0, 0, 1);
	}

	/** Whether a planet's clouds can be drawn as they are seen from near (or are not wanted at all): if not, they are being made. */
	static boolean readyFromNear(BodySpec body) {
		ClientLevel level = Minecraft.getInstance().level;

		if (off() || level == null) {
			return true;
		}

		Shell shell = shellFor(body, level, true);
		return shell == null || shell.mesh == null || shell.mesh.boxes != null;
	}

	/** Whether one was taken up already this frame. */
	private static boolean tookUpThisFrame;

	/**
	 * A planet's clouds, asking for the next meshes when they are due and taking them up when ready; null for a planet without.
	 *
	 * @param near whether they are seen from near, every cell a box
	 */
	private static @Nullable Shell shellFor(BodySpec body, ClientLevel level, boolean near) {
		CloudShell clouds = CloudShell.of(body);

		if (clouds == null) {
			return null;
		}

		Shell shell = SHELLS.computeIfAbsent(body, b -> new Shell(clouds, ClientSystem.current().look(b).cloud(0xFFFFFF)));
		long now = level.getGameTime();

		// One planet's a frame. (All of a system's were due at once, every other second, and made here: a frame of 50 to 90 ms, found 2026-12-24.)
		if (shell.next != null && shell.next.isDone() && !tookUpThisFrame) {
			tookUpThisFrame = true;
			Built built = shell.next.join();
			shell.next = null;

			if (shell.mesh != null) {
				shell.mesh.close();
			}

			shell.mesh = built.upload();
			shell.covers = built.covers;
		}

		boolean missing = shell.mesh == null || near && shell.mesh.boxes == null;

		if (shell.next == null && (missing || now - shell.askedAt >= (near ? REFRESH : REFRESH_AFAR) || now < shell.askedAt)) {
			double t = UniverseClock.time(level);
			float rain = level.getRainLevel(1);
			shell.askedAt = now;
			shell.next = CompletableFuture.supplyAsync(() -> build(clouds, covers(clouds, t, rain), rain, near));
		}

		return shell;
	}

	/** How much cloud each cell of each face holds. */
	static float[][] covers(CloudShell clouds, double t, float rain) {
		int n = clouds.cells();
		CubeFace[] faces = CubeFace.ALL;
		float[][] covers = new float[faces.length][n * n];

		for (int f = 0; f < faces.length; f++) {
			for (int i = 0; i < n; i++) {
				for (int j = 0; j < n; j++) {
					covers[f][i * n + j] = clouds.cover(faces[f], i, j, t, rain);
				}
			}
		}

		return covers;
	}

	/**
	 * Works out the meshes of a shell: a box of cloud for every cell holding any, smaller the less it holds (see
	 * {@link CloudRims}). A box's sides are only where the next cell's box doesn't cover them. Along a face's edge only the cells'
	 * tops reach on past it by their thickness, meeting the next face's tops, so the layer turns the
	 * corner with no gap; their bottoms stop at the edge, meeting the next face's bottoms. Nowhere does
	 * one face's cloud lie in front of another's, which drew every edge as a line across the sky.
	 * On any thread.
	 *
	 * @param near whether it is seen from near; from afar only the boxes' tops are
	 */
	private static Built build(CloudShell clouds, float[][] covers, float rain, boolean near) {
		float gray = gray(rain);
		return new Built(covers, near ? boxes(clouds, covers, gray) : null, tops(clouds, covers, gray));
	}

	private static Boxes boxes(CloudShell clouds, float[][] covers, float gray) {
		int n = clouds.cells(), total = 0;
		double half = clouds.bottom(), size = clouds.cellSize(), thick = CloudShell.THICK;
		CubeFace[] faces = CubeFace.ALL;
		float[] around = new float[4];
		float[][][] rims = new float[faces.length][n * n][];

		for (int f = 0; f < faces.length; f++) {
			for (int k = 0; k < n * n; k++) {
				float cover = covers[f][k];

				if (cover > THINNEST) {
					around(covers, faces, f, k / n, k % n, n, around);
					rims[f][k] = new float[5];
					CloudRims.box(cover >= WHOLE ? 1 : cover, around, rims[f][k]);
					total += 2;

					for (float next : around) {
						total += next < WHOLE ? 1 : 0;
					}
				}
			}
		}

		int[][] first = new int[faces.length][n * n], count = new int[faces.length][n * n];
		ByteBufferBuilder bytes = ByteBufferBuilder.exactlySized(Math.max(1, total * 4) * DefaultVertexFormat.POSITION_COLOR_NORMAL.getVertexSize());
		BufferBuilder builder = new BufferBuilder(bytes, PrimitiveTopology.QUADS, DefaultVertexFormat.POSITION_COLOR_NORMAL);
		int quads = 0, top = color(TOP * gray), bottom = color(BOTTOM * gray), side = color(SIDE * gray);

		for (int f = 0; f < faces.length; f++) {
			Rot90 toBody = faces[f].localToBody();

			for (int i = 0; i < n; i++) {
				for (int j = 0; j < n; j++) {
					int k = i * n + j;
					float[] rim = rims[f][k];
					first[f][k] = quads;

					if (rim == null) {
						continue;
					}

					// Only the top reaches past the face's edge, to meet the next face's top there; the
					// bottom and sides stay over the face's own square, where they meet the next face's
					// bottom along the edge. Anywhere else the two faces' cells would lie one in front of
					// the other, a double layer drawn as a line along every edge.
					around(covers, faces, f, i, j, n, around);
					double[] b = box(i, j, n, half, size, thick, thick, rim), own = box(i, j, n, half, size, thick, 0, rim);
					double dx = own[3] - own[0], dz = own[5] - own[2];
					quad(builder, true, clouds, toBody, b[0], b[4], b[2], 0, 0, b[5] - b[2], b[3] - b[0], 0, 0, top);
					quad(builder, true, clouds, toBody, own[0], own[1], own[2], dx, 0, 0, 0, 0, dz, bottom);
					quads += 2;

					for (int s = 0; s < 4; s++) {
						// From where the next cell's box ends. (All of a side was drawn once: those inside a cloud showed through it from below, as light lines.)
						double from = around[s] < WHOLE ? half + thick * covered(rims[f], i, j, n, s) : own[4], dy = own[4] - from;

						if (dy <= 0) {
							continue;
						}

						switch (s) {
							case 0 -> quad(builder, true, clouds, toBody, own[3], from, own[2], 0, dy, 0, 0, 0, dz, side);
							case 1 -> quad(builder, true, clouds, toBody, own[0], from, own[2], 0, 0, dz, 0, dy, 0, side);
							case 2 -> quad(builder, true, clouds, toBody, own[0], from, own[5], dx, 0, 0, 0, dy, 0, side);
							default -> quad(builder, true, clouds, toBody, own[0], from, own[2], 0, dy, 0, dx, 0, 0, side);
						}

						quads++;
					}

					count[f][k] = quads - first[f][k];
				}
			}
		}

		return new Boxes(BuiltQuads.of(bytes, builder), first, count);
	}

	/** How far up, as a part of the layer's thickness, a side of a cell's box is covered by the next one's: where both come up to the line between them. */
	private static float covered(float[][] rims, int i, int j, int n, int side) {
		int a = i + (side == 0 ? 1 : side == 1 ? -1 : 0), b = j + (side == 2 ? 1 : side == 3 ? -1 : 0);
		float[] next = a >= 0 && a < n && b >= 0 && b < n ? rims[a * n + b] : null;
		return next != null && rims[i * n + j][side] < 0.001f && next[side ^ 1] < 0.001f ? next[4] : 0;
	}

	private static Tops tops(CloudShell clouds, float[][] covers, float gray) {
		int n = clouds.cells(), total = 0;
		double half = clouds.bottom(), size = clouds.cellSize(), thick = CloudShell.THICK;
		CubeFace[] faces = CubeFace.ALL;
		float[] around = new float[4], rims = new float[5];
		int[] first = new int[faces.length], count = new int[faces.length];

		for (int f = 0; f < faces.length; f++) {
			first[f] = total;

			for (float cover : covers[f]) {
				count[f] += cover > THINNEST ? 1 : 0;
			}

			total += count[f];
		}

		ByteBufferBuilder bytes = ByteBufferBuilder.exactlySized(Math.max(1, total * 4) * DefaultVertexFormat.POSITION_COLOR.getVertexSize());
		BufferBuilder builder = new BufferBuilder(bytes, PrimitiveTopology.QUADS, DefaultVertexFormat.POSITION_COLOR);
		int top = color(TOP * gray);

		for (int f = 0; f < faces.length; f++) {
			Rot90 toBody = faces[f].localToBody();

			for (int i = 0; i < n; i++) {
				for (int j = 0; j < n; j++) {
					float cover = covers[f][i * n + j];

					if (cover > THINNEST) {
						around(covers, faces, f, i, j, n, around);
						CloudRims.box(cover >= WHOLE ? 1 : cover, around, rims);
						double[] b = box(i, j, n, half, size, thick, thick, rims);
						quad(builder, false, clouds, toBody, b[0], b[4], b[2], 0, 0, b[5] - b[2], b[3] - b[0], 0, 0, top);
					}
				}
			}
		}

		return new Tops(BuiltQuads.of(bytes, builder), first, count);
	}

	/** Rain darkens them. */
	static float gray(float rain) {
		return 1 - 0.35f * Math.clamp(rain, 0, 1);
	}

	/**
	 * How much cloud the cells next to one hold: toward +x, -x, +z and -z on its face, or over the edge, on the next face.
	 * (A whole cell's top reaches past the edge, so whatever lies there it has no side there: it is told of a whole one.)
	 */
	private static void around(float[][] covers, CubeFace[] faces, int f, int i, int j, int n, float[] out) {
		boolean whole = covers[f][i * n + j] >= WHOLE;

		for (int side = 0; side < 4; side++) {
			int a = i + (side == 0 ? 1 : side == 1 ? -1 : 0), b = j + (side == 2 ? 1 : side == 3 ? -1 : 0);
			out[side] = a >= 0 && a < n && b >= 0 && b < n ? covers[f][a * n + b] : 1;

			if (!whole && (a < 0 || a >= n || b < 0 || b >= n)) {
				// Half a cell over the edge and down: in the middle of the next face's outermost cell there.
				double x = 2.0 * (Math.clamp(a, 0, n - 1) + 0.5) / n - 1, z = 2.0 * (Math.clamp(b, 0, n - 1) + 0.5) / n - 1;
				x = side == 0 ? 1 : side == 1 ? -1 : x;
				z = side == 2 ? 1 : side == 3 ? -1 : z;
				Rot90 toBody = faces[f].localToBody();
				double y = 1 - 1.0 / n, bx = toBody.applyX(x, y, z), by = toBody.applyY(x, y, z), bz = toBody.applyZ(x, y, z);
				CubeFace next = CubeFace.owner(bx, by, bz);
				Rot90 toNext = next.bodyToLocal();
				int c = Math.clamp((int) ((toNext.applyX(bx, by, bz) + 1) / 2 * n), 0, n - 1), d = Math.clamp((int) ((toNext.applyZ(bx, by, bz) + 1) / 2 * n), 0, n - 1);
				out[side] = covers[next.ordinal()][c * n + d];
			}
		}
	}

	/** Each cell's points that tell whether it can be seen: the middle and corners of its top, in the body's axes (see {@link Shell#lookouts}). */
	private static float[][] lookouts(CloudShell clouds) {
		int n = clouds.cells();
		double half = clouds.bottom(), size = clouds.cellSize(), thick = CloudShell.THICK;
		CubeFace[] faces = CubeFace.ALL;
		float[][] lookouts = new float[faces.length][n * n * 5 * 3];

		for (int f = 0; f < faces.length; f++) {
			Rot90 toBody = faces[f].localToBody();

			for (int k = 0; k < n * n; k++) {
				double[] b = box(k / n, k % n, n, half, size, thick, thick, WHOLE_BOX);
				double[][] points = {{(b[0] + b[3]) / 2, b[4], (b[2] + b[5]) / 2}, {b[0], b[4], b[2]}, {b[3], b[4], b[2]}, {b[0], b[4], b[5]}, {b[3], b[4], b[5]}};

				for (int p = 0; p < 5; p++) {
					int at = (k * 5 + p) * 3;
					double x = toBody.applyX(points[p][0], points[p][1], points[p][2]), y = toBody.applyY(points[p][0], points[p][1], points[p][2]),
							z = toBody.applyZ(points[p][0], points[p][1], points[p][2]), domed = domed(clouds, x, y, z);
					lookouts[f][at] = (float) (x * domed);
					lookouts[f][at + 1] = (float) (y * domed);
					lookouts[f][at + 2] = (float) (z * domed);
				}
			}
		}

		return lookouts;
	}

	/**
	 * A cell's box in its face's own axes, on the flat layer: x0, y0, z0, x1, y1, z1 (y out from the
	 * planet); cells on the face's edge that fill their place there reach past it by {@code reach}, or as
	 * much of it as they are thick. (Its corners are then moved onto the layer as it is, see {@link #domed}.)
	 *
	 * @param rims how far in from its sides it is, and how thick (see {@link CloudRims#box})
	 */
	private static double[] box(int i, int j, int n, double half, double size, double thick, double reach, float[] rims) {
		double x0 = -half + i * size, x1 = x0 + size, z0 = -half + j * size, z1 = z0 + size, past = reach * rims[4];
		x1 += i == n - 1 && rims[0] < 0.001f ? past : -rims[0] * size;
		x0 -= i == 0 && rims[1] < 0.001f ? past : -rims[1] * size;
		z1 += j == n - 1 && rims[2] < 0.001f ? past : -rims[2] * size;
		z0 -= j == 0 && rims[3] < 0.001f ? past : -rims[3] * size;
		return new double[] {x0, half, z0, x1, half + thick * rims[4], z1};
	}

	/** {@link CloudRims#box} for a cell full of cloud. */
	private static final float[] WHOLE_BOX = {0, 0, 0, 0, 1};

	/** One quad from a corner along two edges, in a face's own axes turned into the body's: its front is the side u x v points to. */
	private static void quad(BufferBuilder builder, boolean normals, CloudShell clouds, Rot90 toBody, double ox, double oy, double oz, double ux, double uy, double uz, double vx, double vy, double vz, int color) {
		// Facing u x v, in the body's axes (for a shader pack's lighting: clouds overhead only, see NEAR).
		float[] normal = null;

		if (normals) {
			double nx = uy * vz - uz * vy, ny = uz * vx - ux * vz, nz = ux * vy - uy * vx;
			double bx = toBody.applyX(nx, ny, nz), by = toBody.applyY(nx, ny, nz), bz = toBody.applyZ(nx, ny, nz), length = Math.sqrt(bx * bx + by * by + bz * bz);
			normal = length == 0 ? new float[] {0, 1, 0} : new float[] {(float) (bx / length), (float) (by / length), (float) (bz / length)};
		}

		vertex(builder, clouds, toBody, ox, oy, oz, color, normal);
		vertex(builder, clouds, toBody, ox + ux, oy + uy, oz + uz, color, normal);
		vertex(builder, clouds, toBody, ox + ux + vx, oy + uy + vy, oz + uz + vz, color, normal);
		vertex(builder, clouds, toBody, ox + vx, oy + vy, oz + vz, color, normal);
	}

	private static void vertex(BufferBuilder builder, CloudShell clouds, Rot90 toBody, double x, double y, double z, int color, float @Nullable [] normal) {
		double bx = toBody.applyX(x, y, z), by = toBody.applyY(x, y, z), bz = toBody.applyZ(x, y, z), k = domed(clouds, bx, by, bz);
		var vertex = builder.addVertex((float) (bx * k), (float) (by * k), (float) (bz * k)).setColor(color);

		if (normal != null) {
			vertex.setNormal(normal[0], normal[1], normal[2]);
		}
	}

	/**
	 * How much a point of the flat layer (a cube, in the body's axes) is moved out from (or in toward) the
	 * center, to lie on the layer as it really is, lower toward the cube's corners (see
	 * {@link CloudShell#bottomToward}). It depends only on the direction, so every face moves a point
	 * they share alike, and the faces still meet.
	 */
	static double domed(CloudShell clouds, double x, double y, double z) {
		return clouds.bottomToward(x, y, z) / clouds.bottom();
	}

	/** A shade of white, a little see-through. */
	private static int color(float shade) {
		int value = Math.round(255 * Math.clamp(shade, 0, 1));
		return ARGB.color(Math.round(255 * OPACITY), value, value, value);
	}
}
