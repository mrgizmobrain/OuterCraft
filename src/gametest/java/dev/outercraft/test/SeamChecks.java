package dev.outercraft.test;

import java.text.NumberFormat;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.function.Function;

import org.joml.Quaternionf;
import org.joml.Vector3d;
import org.joml.Vector3f;
import org.joml.Vector3i;
import org.jspecify.annotations.Nullable;

import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.renderpearl.api.buffers.GpuBuffer;
import com.mojang.renderpearl.api.buffers.GpuBufferSlice;
import com.mojang.renderpearl.api.textures.GpuTexture;
import com.mojang.renderpearl.api.textures.GpuTextureView;

import net.fabricmc.fabric.api.client.gametest.v1.context.ClientGameTestContext;
import net.fabricmc.fabric.api.client.gametest.v1.context.TestServerConnection;
import net.fabricmc.fabric.api.client.gametest.v1.context.TestServerContext;
import net.fabricmc.loader.api.FabricLoader;
import net.minecraft.client.Minecraft;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.tags.BlockTags;
import net.minecraft.tags.FluidTags;
import net.minecraft.util.Mth;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.attribute.EnvironmentAttributes;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EntityTypes;
import net.minecraft.world.entity.Pose;
import net.minecraft.world.level.BlockGetter;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.LightLayer;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.DirectionalBlock;
import net.minecraft.world.level.block.LadderBlock;
import net.minecraft.world.level.block.RotatedPillarBlock;
import net.minecraft.world.level.block.VineBlock;
import net.minecraft.world.level.block.piston.PistonBaseBlock;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.chunk.status.ChunkStatus;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.phys.Vec3;

import dev.outercraft.OuterCraft;
import dev.outercraft.client.ClientSystem;
import dev.outercraft.client.compat.iris.IrisSky;
import dev.outercraft.client.compat.sodium.FoldedSodium;
import dev.outercraft.client.handoff.ClientHandoff;
import dev.outercraft.client.render.ForeignFaceRenderer;
import dev.outercraft.client.render.seam.FaceLightmaps;
import dev.outercraft.client.render.seam.FoldedBlockEntities;
import dev.outercraft.client.render.seam.FoldedFaces;
import dev.outercraft.client.render.seam.SeamMeshing;
import dev.outercraft.client.view.PlayerOrientation;
import dev.outercraft.compat.shaderpacks.PackSourcePatches;
import dev.outercraft.handoff.Handoff;
import dev.outercraft.math.CubeFace;
import dev.outercraft.math.FaceTransform;
import dev.outercraft.physics.BodyGravity;
import dev.outercraft.universe.BodySpec;
import dev.outercraft.universe.Frame;
import dev.outercraft.universe.PlotLayout;
import dev.outercraft.universe.Seams;
import dev.outercraft.universe.SharedCells;
import dev.outercraft.universe.Universe;
import dev.outercraft.worldgen.PlanetTerrain;

import static dev.outercraft.test.OuterCraftClientGameTest.*;

/** The faces of a cube planet and the seams between them: walking, building, digging, boating and flying over an edge, the terrain over edges, the sea at an edge. Sections of {@link OuterCraftClientGameTest}. */
final class SeamChecks {
	private SeamChecks() {
	}

	/**
	 * The seas where the top face meets its +x neighbor, over the deepest of them along the edge. From over the
	 * water 40 blocks short of the edge, looking across it to the edge, at the usual render distance and the
	 * lowest: at the lowest, the sections the game draws near the edge hold the neighbor's cells farther away
	 * than the sphere of its chunks once sent, which showed as strips one saw out of the world through (the
	 * server now sends what is in those sections and can be seen). Then the water's surface right at the edge,
	 * close up from either face: folded over the edge (see WaterFold), where the edge's own water once stood up
	 * from the other face's sea along it, a strip flowing sideways.
	 */
	static void checkSeaAtEdges(ClientGameTestContext context, TestServerContext server, TestServerConnection connection) {
		command(server, "gamemode creative @p");
		server.runOnServer(OuterCraftClientGameTest::letPlayerHover);
		command(server, "execute as @p run oc tp cradle top");
		settle(context, connection);
		command(server, "execute as @p at @s run oc time until noon");
		BodySpec home = Universe.layout().home();
		int half = home.halfWidth(), z = deepestSeaAlongTheEdge(server, half);
		FaceTransform top = home.faceTransform(CubeFace.POS_Y), east = home.faceTransform(CubeFace.POS_X);
		int distance = context.computeOnClient(mc -> mc.options.renderDistance().get());
		Vector3d toEdge = top.directionToPlot(new Vector3d(1, 0, 0), new Vector3d());
		float edgeYaw = (float) Math.toDegrees(Math.atan2(-toEdge.x, toEdge.z));

		for (int view : new int[] {12, 2}) {
			context.runOnClient(mc -> mc.options.renderDistance().set(view));
			Vector3d at = top.bodyToPlot(new Vector3d(half - 40 + 0.5, half + 3, z + 0.5), new Vector3d());
			teleport(server, at.x, at.y, at.z, edgeYaw, 30);
			context.waitTicks(200);
			context.runOnClient(mc -> {
				mc.player.setYRot(edgeYaw);
				mc.player.setXRot(30);
				mc.gui.hud.getChat().clearMessages(false);
			});
			context.waitTicks(10);
			context.takeScreenshot("seaedges-across-the-sea-to-the-edge-view-" + view);
		}

		context.runOnClient(mc -> mc.options.renderDistance().set(12));
		String[] sides = {"top-face", "neighbor"};

		for (int k = 0; k < 2; k++) {
			FaceTransform map = k == 0 ? top : east;
			// Two and a half blocks short of the edge, the eye two over the water; facing the edge, 25 degrees along it.
			Vector3d at = map.bodyToPlot(k == 0 ? new Vector3d(half - 2.5, half + 0.4, z + 0.5) : new Vector3d(half + 0.4, half - 2.5, z + 0.5),
					new Vector3d());
			Vector3d toward = map.directionToPlot(k == 0 ? new Vector3d(1, 0, 0) : new Vector3d(0, 1, 0), new Vector3d());
			float yaw = (float) Math.toDegrees(Math.atan2(-toward.x, toward.z)) + 25;
			teleport(server, at.x, at.y, at.z, yaw, 55);
			context.waitTicks(150);
			context.runOnClient(mc -> {
				mc.player.setYRot(yaw);
				mc.player.setXRot(55);
				mc.gui.hud.getChat().clearMessages(false);
			});
			context.waitTicks(10);
			context.takeScreenshot("seaedges-surface-at-the-edge-from-the-" + sides[k]);
		}

		long folded = context.computeOnClient(mc -> SeamMeshing.watersFolded.sum());
		OuterCraft.LOGGER.info("Sea at the edges: at z {}; {} water cells on the edge folded over it", z, folded);
		check(folded > 0, "the sea's water on the edge should be folded over it");

		if (FoldedFaces.ACTIVE) {
			long resorted = context.computeOnClient(mc -> FoldedFaces.resorted.sum());
			OuterCraft.LOGGER.info("  folded sections' water sorted again as the camera moved: {}", resorted);
			check(resorted > 0, "the folded faces' water should be sorted from the camera as seen from their own maps");
		}
		context.runOnClient(mc -> mc.options.renderDistance().set(distance));
	}

	/**
	 * Phase 6i.3: at sunset over the top face its east neighbor is in full day or deep night. Walking over
	 * the edge between them, the daylight changes a little at a time, never all at once; and the east
	 * face, drawn folded, is lit by its own daylight from the middle of the top face, and by the same as
	 * the camera right at the edge.
	 */
	static void checkDaylightOverAnEdge(ClientGameTestContext context, TestServerContext server, TestServerConnection connection, BodySpec home) {
		int r = home.halfWidth();
		FaceTransform top = home.faceTransform(CubeFace.POS_Y);
		FaceTransform east = home.faceTransform(CubeFace.POS_X);
		server.runOnServer(OuterCraftClientGameTest::letPlayerHover);
		teleport(server, top.originX() + 0.5, PlotLayout.SURFACE_Y + 2, top.originZ() + 0.5, -90, 10);
		command(server, "execute as @p at @s run oc time until sunset");
		settle(context, connection);
		context.waitTicks(20);

		// The sky's light along a walk over the edge, a block at a time (up to 60 blocks either side).
		double[] light = context.computeOnClient(mc -> {
			double[] out = new double[121];

			for (int i = 0; i <= 120; i++) {
				int d = i - 60;
				Vector3d body = d < 0 ? new Vector3d(r + d + 0.5, r + 1.5, 0.5) : new Vector3d(r + 1.5, r - d - 0.5, 0.5);
				Vector3d plot = (d < 0 ? top : east).bodyToPlot(body, new Vector3d());
				out[i] = mc.level.environmentAttributes().getValue(EnvironmentAttributes.SKY_LIGHT_FACTOR,
						new Vec3(plot.x, plot.y, plot.z));
			}

			return out;
		});
		double biggestStep = 0;

		for (int i = 1; i < light.length; i++) {
			biggestStep = Math.max(biggestStep, Math.abs(light[i] - light[i - 1]));
		}

		OuterCraft.LOGGER.info("Sky light walking over the top face's east edge at its sunset: {} 60 blocks before, {} at the edge, {} 60 blocks past; biggest step {}",
				light[0], light[60], light[120], biggestStep);
		check(Math.abs(light[0] - light[120]) > 0.2, "at the top face's sunset the east face should be lit differently: " + light[0] + " and " + light[120]);
		check(biggestStep < 0.05, "the daylight should change a little at a time over the edge, changed " + biggestStep + " in one block");

		// From the middle of the top face, the east face's lightmap is its own daylight.
		float[] fromMiddle = context.computeOnClient(mc -> {
			Vector3d eastMiddle = east.bodyToPlot(new Vector3d(r + 1.5, 0.5, 0.5), new Vector3d());
			Vec3 camera = mc.gameRenderer.mainCamera().position();
			return new float[] {FaceLightmaps.skyFactors[CubeFace.POS_X.ordinal()],
					mc.level.environmentAttributes().getValue(EnvironmentAttributes.SKY_LIGHT_FACTOR,
							new Vec3(eastMiddle.x, eastMiddle.y, eastMiddle.z)),
					mc.level.environmentAttributes().getValue(EnvironmentAttributes.SKY_LIGHT_FACTOR, camera)};
		});
		OuterCraft.LOGGER.info("From the middle of the top face: the east face lit with {} (its own {}), the camera's {}", fromMiddle[0], fromMiddle[1], fromMiddle[2]);
		check(Math.abs(fromMiddle[0] - fromMiddle[1]) < 0.03, "the east face should be lit by its own daylight: " + Arrays.toString(fromMiddle));

		// Near the edge, each face is still lit by its own daylight, and across the edge by the other's, spilling over it
		// as a torch's light does (2026-12-20; until then the east face's light turned into the camera's toward the edge):
		// the terrain shaders are handed each face's light atlas, with where its edges are from the camera.
		teleport(server, top.originX() + r - 4.5, PlotLayout.SURFACE_Y + 3, top.originZ() + 0.5, 90, 30);
		settle(context, connection);
		context.waitTicks(10);
		boolean pack = FabricLoader.getInstance().isModLoaded("iris") && context.computeOnClient(mc -> IrisSky.shaderPackInUse());

		if (pack) {
			packLightNearAnEdge(context);
		} else {
			lightAtlasesNearAnEdge(context, top, east, r);
		}

		context.takeScreenshot("phase6i-sunset-at-the-east-edge");

		// Out past the edge, looking back at it, for the eye: each face lit by its own daylight.
		teleport(server, top.originX() + r + 14, PlotLayout.SURFACE_Y + 22, top.originZ() + 0.5, 90, 62);
		settle(context, connection);
		context.waitTicks(20);
		context.takeScreenshot("phase6i-sunset-looking-at-the-east-edge");

		if (pack) {
			packNightPastAnEdge(context, server, connection, top, r);
		}

		command(server, "execute as @p run oc tp cradle top");
	}

	/** Near the east edge at the top face's sunset, without a shader pack: each face's terrain handed its own light atlas (see checkDaylightOverAnEdge). */
	private static void lightAtlasesNearAnEdge(ClientGameTestContext context, FaceTransform top, FaceTransform east, int r) {
		double[] nearEdge = context.computeOnClient(mc -> {
			Vec3 camera = mc.gameRenderer.mainCamera().position();
			Frame view = ClientSystem.current().frameAt(camera.x, camera.y, camera.z);
			// On the top face 5 blocks in from the edge (at the ground's height), and on the east face 5 blocks down from it.
			Vector3d onTop = top.bodyToPlot(new Vector3d(r - 5, r, 0.5), new Vector3d()).sub(camera.x, camera.y, camera.z);
			Vec3 eastCamera = FoldedFaces.drawnCamera(view, CubeFace.POS_X, camera);
			Vector3d onEast = east.bodyToPlot(new Vector3d(r, r - 5, 0.5), new Vector3d()).sub(eastCamera.x, eastCamera.y, eastCamera.z);
			GpuTextureView handed = FaceLightmaps.forDraw(mc.gameRenderer.lightmap());
			FaceLightmaps.drawing(CubeFace.POS_X);
			GpuTextureView handedEast = FaceLightmaps.forDraw(mc.gameRenderer.lightmap());
			FaceLightmaps.drawing(null);
			return new double[] {FaceLightmaps.skyFactors[CubeFace.POS_Y.ordinal()], FaceLightmaps.skyFactors[CubeFace.POS_X.ordinal()],
					edgeDistance(CubeFace.POS_Y, CubeFace.POS_X, onTop), edgeDistance(CubeFace.POS_X, CubeFace.POS_Y, onEast),
					handed.getHeight(0), handedEast.getHeight(0), handed == handedEast ? 1 : 0};
		});
		OuterCraft.LOGGER.info("Near the edge at the top face's sunset: the top face lit with {}, the east {}; a block 5 in from the edge on the top face is {} from it, one 5 down"
				+ " the east face {}; the light textures handed to their terrain {} and {} texels high", nearEdge[0], nearEdge[1], nearEdge[2], nearEdge[3], nearEdge[4], nearEdge[5]);
		check(Math.abs(nearEdge[0] - nearEdge[1]) > 0.05, "near the edge each face should be lit by its own daylight: " + Arrays.toString(nearEdge));
		check(Math.abs(nearEdge[2] - 5) < 0.01 && Math.abs(nearEdge[3] - 5) < 0.01, "the shader should be told how far from the edge between them blocks are: " + Arrays.toString(nearEdge));
		check(nearEdge[4] == FaceLightmaps.ATLAS_HEIGHT && nearEdge[5] == FaceLightmaps.ATLAS_HEIGHT && nearEdge[6] == 0,
				"each face's terrain should be handed its own light atlas: " + Arrays.toString(nearEdge));
		// What is in the top face's atlas: its own lightmap, and the east face's below it, lit by the east's daylight
		// (until 2026-12-20 the game's copy on OpenGL put nothing there but at the corner; see GlTextureCopyMixin).
		int[] texels = new int[2];
		boolean[] read = {false};
		context.runOnClient(mc -> {
			GpuTexture atlas = FaceLightmaps.forDraw(mc.gameRenderer.lightmap()).texture();
			GpuBuffer buffer = RenderSystem.getDevice().createBuffer(() -> "OuterCraft test: light atlas", GpuBuffer.USAGE_MAP_READ | GpuBuffer.USAGE_COPY_DST,
					(long) atlas.getWidth(0) * atlas.getHeight(0) * 4);
			int eastPart = Arrays.asList(FaceLightmaps.NEIGHBORS[CubeFace.POS_Y.ordinal()]).indexOf(CubeFace.POS_X) + 1;
			RenderSystem.getDevice().createCommandEncoder().copyTextureToBuffer(atlas, buffer, 0, () -> {
				try (GpuBufferSlice.MappedView view = buffer.map(true, false)) {
					// Sky light 15, no block light: the first texel of row 15 of each sixteen (red, green and blue summed).
					for (int part = 0; part < 2; part++) {
						int at = ((part == 0 ? 0 : eastPart) * 16 + 15) * 16 * 4;
						texels[part] = (view.data().get(at) & 255) + (view.data().get(at + 1) & 255) + (view.data().get(at + 2) & 255);
					}
				}

				buffer.close();
				read[0] = true;
			}, 0);
		});
		context.waitFor(mc -> read[0], 20);
		OuterCraft.LOGGER.info("  in the top face's light atlas, sky light 15: its own {}, the east face's {} (of 765)", texels[0], texels[1]);
		check(texels[1] > texels[0] + 30, "the top face's light atlas should hold the east face's daylight, brighter than its own: " + Arrays.toString(texels));
	}

	/**
	 * Near the east edge at the top face's sunset, with a shader pack (2026-12-20): the pack's light levels spilled over
	 * the edge (see PackSourcePatches.LIGHT_FUNCTIONS), told each face's daylight and the camera's, and its up leaning
	 * toward the east face's, so its day and night fade over the edge.
	 */
	private static void packLightNearAnEdge(ClientGameTestContext context) {
		float[] told = context.computeOnClient(mc -> {
			Vector3f plus = IrisSky.dayPlus(), up = IrisSky.up();
			return new float[] {plus.y, plus.x, IrisSky.dayHere(), up.x, up.y, PackSourcePatches.LIGHTS_PATCHED.get()};
		});
		OuterCraft.LOGGER.info("Near the edge at the top face's sunset, with a shader pack: told the top face's daylight {}, the east's {}, the camera's {}; up {} {}; {} stages' light"
				+ " spilled over edges", told[0], told[1], told[2], told[3], told[4], (int) told[5]);
		check(told[5] > 0, "a shader pack's light levels should be spilled over edges");
		check(Math.abs(told[0] - told[1]) > 0.05 && told[2] > 0, "a shader pack should be told each face's own daylight: " + Arrays.toString(told));
		check(told[3] > 0.05 && told[4] > 0.5, "near the east edge, up for a shader pack should lean toward the east face's: " + Arrays.toString(told));
	}

	/**
	 * With a shader pack, for the eye: the east face in its night at the top face's sunrise, from the top face by the
	 * edge and from past it looking back (the pack's light can only be made darker there, not brighter).
	 */
	private static void packNightPastAnEdge(ClientGameTestContext context, TestServerContext server, TestServerConnection connection, FaceTransform top, int r) {
		command(server, "execute as @p at @s run oc time until sunrise");
		teleport(server, top.originX() + r - 4.5, PlotLayout.SURFACE_Y + 3, top.originZ() + 0.5, -90, 30);
		settle(context, connection);
		context.waitTicks(20);
		context.runOnClient(mc -> mc.gui.hud.getChat().clearMessages(false));
		context.takeScreenshot("phase6i-pack-sunrise-over-the-east-edge");
		teleport(server, top.originX() + r + 14, PlotLayout.SURFACE_Y + 22, top.originZ() + 0.5, 90, 62);
		settle(context, connection);
		context.waitTicks(20);
		context.runOnClient(mc -> mc.gui.hud.getChat().clearMessages(false));
		context.takeScreenshot("phase6i-pack-sunrise-looking-back-at-the-east-edge");
	}

	/** How far a vertex (from the camera, in {@code face}'s map as its terrain is drawn) is from the edge {@code face} shares with {@code other}, as the shader is told. */
	static double edgeDistance(CubeFace face, CubeFace other, Vector3d vertex) {
		int i = Arrays.asList(FaceLightmaps.NEIGHBORS[face.ordinal()]).indexOf(other);
		float[] edge = FaceLightmaps.edges[face.ordinal()];
		return edge[4 * i] * vertex.x + edge[4 * i + 1] * vertex.y + edge[4 * i + 2] * vertex.z + edge[4 * i + 3];
	}

	/**
	 * Over an edge and back, the render distance turned down and up again meanwhile: the client holds all the ground the server sends it
	 * again, at once. (Until 2026-12-25 it had dropped what it saw before the edge as the render distance went down, and the server,
	 * which keeps that as sent for a while after an edge, sent none of it again: far ground stayed drawn there until the world was
	 * joined anew. Found by the user, by chance.)
	 */
	static void checkFartherAgainPastAnEdge(ClientGameTestContext context, TestServerContext server, BodySpec home) {
		int r = home.halfWidth(), distance = context.computeOnClient(mc -> mc.options.renderDistance().get());
		FaceTransform top = home.faceTransform(CubeFace.POS_Y), east = home.faceTransform(CubeFace.POS_X);
		command(server, "gamemode creative @p");
		server.runOnServer(OuterCraftClientGameTest::letPlayerHover);
		context.runOnClient(mc -> mc.options.renderDistance().set(8));
		teleport(server, top.originX() + r - 24, PlotLayout.SURFACE_Y + 40, top.originZ() + 0.5, -90, 30);
		int[] before = waitForAllSent(context, server, 1200);
		Vector3d over = east.bodyToPlot(new Vector3d(r + 40, r - 24, 0.5), new Vector3d());
		teleport(server, over.x, over.y, over.z, 0, 30);
		context.waitTicks(20);
		context.runOnClient(mc -> mc.options.renderDistance().set(2));
		context.waitTicks(40);
		context.runOnClient(mc -> mc.options.renderDistance().set(8));
		context.waitTicks(10);
		teleport(server, top.originX() + r - 24, PlotLayout.SURFACE_Y + 40, top.originZ() + 0.5, -90, 30);
		int[] now = waitForAllSent(context, server, 400);
		OuterCraft.LOGGER.info("Back over an edge with the render distance down and up again: {} chunks sent before ({} not held after {} ticks), {} now ({} not held after {} ticks)", before[0],
				before[1], before[2], now[0], now[1], now[2]);
		check(before[1] == 0 && before[0] > 150, "at a render distance of 8 the client should hold all it is sent: of " + before[0] + " chunks " + before[1] + " never came");
		check(now[1] == 0 && now[0] >= before[0], "back over an edge at the same render distance, the client should hold all it is sent: of " + now[0] + " chunks " + now[1] + " never came");
		context.runOnClient(mc -> mc.options.renderDistance().set(distance));
	}

	/**
	 * Waits, so many ticks at most, until the client holds all the server counts as sent to the player: {@link #sentAndNotHeld}, and how
	 * many ticks it took. (The test framework's own wait is for a whole circle, but what has nothing in it past an edge is never sent.)
	 */
	private static int[] waitForAllSent(ClientGameTestContext context, TestServerContext server, int most) {
		int ticks = 20;
		context.waitTicks(ticks);
		int[] now = sentAndNotHeld(context, server);

		for (; ticks < most && now[1] > 0; ticks += 5) {
			context.waitTicks(5);
			now = sentAndNotHeld(context, server);
		}

		return new int[] {now[0], now[1], ticks};
	}

	/** How many chunks the server counts as sent to the player, and how many of them the client does not hold. */
	private static int[] sentAndNotHeld(ClientGameTestContext context, TestServerContext server) {
		List<ChunkPos> sent = server.computeOnServer(s -> {
			List<ChunkPos> of = new ArrayList<>();
			s.getPlayerList().getPlayers().get(0).getChunkTrackingView().forEach(of::add);
			return of;
		});
		return new int[] {sent.size(), context.computeOnClient(mc -> (int) sent.stream().filter(at -> mc.level.getChunkSource().getChunk(at.x(), at.z(), ChunkStatus.FULL, false) == null).count())};
	}

	/**
	 * Phase 2a: standing near a cube edge, the client must hold the neighboring face's real chunks
	 * (which live thousands of blocks away), and must let go of them after walking away.
	 */
	static void checkNeighboringFaceChunksArrive(ClientGameTestContext context, TestServerContext server, TestServerConnection connection, BodySpec home) {
		int r = home.halfWidth();
		FaceTransform top = home.faceTransform(CubeFace.POS_Y);
		FaceTransform east = home.faceTransform(CubeFace.POS_X);
		// A surface block of the east face right beside the edge it shares with the top face.
		Vector3i cell = east.bodyCellToPlot(r - 1, r - 2, 0, new Vector3i());
		BlockPos eastEdgeBlock = new BlockPos(cell.x, cell.y, cell.z);
		int chunkX = cell.x >> 4, chunkZ = cell.z >> 4;

		check(context.computeOnClient(mc -> mc.level.getChunkSource().getChunk(chunkX, chunkZ, false) == null), "east face chunk present before going near the edge");

		teleport(server, top.originX() + r - 10, PlotLayout.SURFACE_Y + 2, top.originZ() + 0.5, -90, 20);
		context.waitFor(mc -> mc.level.getChunkSource().getChunk(chunkX, chunkZ, false) != null, 400);
		check(context.computeOnClient(mc -> mc.level.getBlockState(eastEdgeBlock).is(Blocks.GRASS_BLOCK)), "client does not see the east face's edge block as grass");
		settle(context, connection);
		context.waitTicks(100);
		context.takeScreenshot("phase2-at-the-east-edge-of-top");

		// Phase 2d: change a block and put two pigs on the east face; both must show up on the cliff.
		server.runOnServer(s -> s.overworld().setBlockAndUpdate(eastEdgeBlock, Blocks.GOLD_BLOCK.defaultBlockState()));

		// (In the strip of the edge that was flattened, so standing on the nominal surface.)
		for (int[] spot : new int[][] {{-r + 6, 3}, {-r + 10, -3}}) {
			int groundY = PlotLayout.SURFACE_Y;
			command(server, "summon minecraft:pig " + (east.originX() + spot[0] + 0.5) + " " + groundY + " " + (east.originZ() + spot[1] + 0.5) + " {NoAI:1b}");
		}

		// Phase 6i.3: a sign and a skull there too, which the game draws apart from the terrain.
		BlockPos signAt = new BlockPos(east.originX() - r + 7, PlotLayout.SURFACE_Y, east.originZ() + 1);
		BlockPos skullAt = new BlockPos(east.originX() - r + 9, PlotLayout.SURFACE_Y, east.originZ() - 2);
		server.runOnServer(s -> {
			s.overworld().setBlockAndUpdate(signAt, Blocks.OAK_SIGN.defaultBlockState());
			s.overworld().setBlockAndUpdate(skullAt, Blocks.SKELETON_SKULL.defaultBlockState());
		});

		// Hover high above the edge (still the top face's territory, which leans out at 45 degrees) and
		// look down: the east face should hang below the top face as a cliff, pigs and gold block included.
		// (Standing on the ground near the edge switched creative flight off.)
		server.runOnServer(OuterCraftClientGameTest::letPlayerHover);
		teleport(server, top.originX() + r + 14, PlotLayout.SURFACE_Y + 22, top.originZ() + 0.5, 90, 62);
		settle(context, connection);
		context.waitTicks(120);
		context.takeScreenshot("phase2-looking-back-at-the-east-edge");
		// The east face's terrain must be drawn folded into place (the cliff), with the game's renderer or with
		// Sodium's; and the row of blocks right on the edge must show their tops on both sides.
		long[] seam = context.computeOnClient(mc -> new long[] {SeamMeshing.foreignBlocksBuilt.sum(),
				SeamMeshing.foreignQuadsBuilt.sum(), SeamMeshing.edgeSidesReplaced.sum(),
				FoldedFaces.built.sum(), FoldedFaces.drawnLastFrame});
		OuterCraft.LOGGER.info("Built into the terrain of other faces so far: {} blocks, {} quads; edge sides drawn as tops: {}; folded faces: {} sections built, {} drawn in the last frame ({})",
				seam[0], seam[1], seam[2], seam[3], seam[4], context.computeOnClient(mc -> Arrays.toString(FoldedFaces.counts())));
		check(seam[2] > 100, "the blocks on the edge should show their tops on both sides: " + seam[2]);
		if (FoldedFaces.SODIUM) {
			int foldedSodium = context.computeOnClient(mc -> FoldedSodium.foldedSectionsLastFrame);
			OuterCraft.LOGGER.info("  with Sodium: {} sections of neighboring faces drawn folded in the last frame; {}", foldedSodium, context.computeOnClient(mc -> FoldedSodium.describe()));
			check(foldedSodium > 20, "neighboring faces are not being drawn: " + foldedSodium);
		} else {
			check(seam[3] > 50 && seam[4] > 20, "neighboring faces are not being drawn: " + Arrays.toString(seam));
		}
		int pigsDrawn = context.computeOnClient(mc -> ForeignFaceRenderer.foreignEntitiesDrawn);
		String clientPigs = context.computeOnClient(mc -> {
			StringBuilder sb = new StringBuilder();
			for (Entity e : mc.level.entitiesForRendering()) {
				sb.append(e.getType().getDescriptionId()).append("@").append((int) e.getX()).append(",").append((int) e.getY()).append(",").append((int) e.getZ()).append(" ");
			}
			return sb.toString();
		});
		OuterCraft.LOGGER.info("Client entities while hovering past the edge: {}", clientPigs);
		check(pigsDrawn >= 2, "expected the two pigs on the east face to be drawn, drew " + pigsDrawn);
		command(server, "kill @e[type=minecraft:pig]");
		int blockEntitiesDrawn = context.computeOnClient(mc -> FoldedBlockEntities.drawnLastFrame);
		OuterCraft.LOGGER.info("Block entities of neighboring faces drawn in the last frame: {}", blockEntitiesDrawn);
		check(blockEntitiesDrawn >= 2, "expected the sign and skull on the east face to be drawn, drew " + blockEntitiesDrawn);
		server.runOnServer(s -> {
			s.overworld().setBlockAndUpdate(signAt, Blocks.AIR.defaultBlockState());
			s.overworld().setBlockAndUpdate(skullAt, Blocks.AIR.defaultBlockState());
		});

		// A block change over there must reach the client too.
		server.runOnServer(s -> s.overworld().setBlockAndUpdate(eastEdgeBlock, Blocks.GOLD_BLOCK.defaultBlockState()));
		context.waitFor(mc -> mc.level.getBlockState(eastEdgeBlock).is(Blocks.GOLD_BLOCK), 200);

		command(server, "execute as @p run oc tp cradle top");
		context.waitFor(mc -> mc.level.getChunkSource().getChunk(chunkX, chunkZ, false) == null, 400);
	}

	/**
	 * What is built of a neighboring face while the player holds still must be drawn without their moving or turning:
	 * with Sodium most of it was missing until they did, a hole past every edge one had just come to (found on 2026-12-24).
	 */
	static void checkDrawnStandingStill(ClientGameTestContext context, TestServerContext server, TestServerConnection connection, BodySpec home) {
		FaceTransform top = home.faceTransform(CubeFace.POS_Y);
		server.runOnServer(OuterCraftClientGameTest::letPlayerHover);
		teleport(server, top.originX() + home.halfWidth() - 22, PlotLayout.SURFACE_Y + 30, top.originZ() + 0.5, -90, 45);
		settle(context, connection);
		context.waitTicks(80);
		int still = neighborsDrawn(context);
		context.runOnClient(mc -> mc.player.setYRot(mc.player.getYRot() + 1));
		context.waitTicks(3);
		context.runOnClient(mc -> mc.player.setYRot(mc.player.getYRot() - 1));
		context.waitTicks(5);
		int looked = neighborsDrawn(context);
		OuterCraft.LOGGER.info("Sections of neighboring faces drawn just inside an edge: {} standing still since coming there, {} after turning and back", still, looked);
		check(looked > 10, "no neighboring face in view from just inside the edge: " + looked);
		check(still >= looked * 0.9, "only " + still + " of " + looked + " sections of the next face are drawn until the player turns");
		command(server, "execute as @p run oc tp cradle top");
		settle(context, connection);
	}

	/** How many sections of neighboring faces the last frame drew, with Sodium or without. */
	private static int neighborsDrawn(ClientGameTestContext context) {
		return context.computeOnClient(mc -> FoldedFaces.SODIUM ? FoldedSodium.foldedSectionsLastFrame : (int) FoldedFaces.drawnLastFrame);
	}

	/**
	 * A row of grass standing on the top face's east edge, one block up from the ground: the edge row
	 * of the ground under it shows its top over the edge (the ground goes on level there on both faces),
	 * but the steps stand up out of the ground, so they keep their own sides, grass edged, from both
	 * faces. Seen from each face, for comparing with Sodium and without it.
	 */
	static void checkStepsOnAnEdge(ClientGameTestContext context, TestServerContext server, TestServerConnection connection, BodySpec home) {
		int r = home.halfWidth();
		FaceTransform top = home.faceTransform(CubeFace.POS_Y);
		FaceTransform east = home.faceTransform(CubeFace.POS_X);
		List<BlockPos> steps = new ArrayList<>();

		for (int z = 30; z < 34; z++) {
			Vector3i cell = top.bodyCellToPlot(r, r, z, new Vector3i());
			steps.add(new BlockPos(cell.x, cell.y, cell.z));
		}

		// And a row standing on the east face's ground right by the edge, which from the top face
		// sticks out level with its ground past the edge.
		for (int z = 35; z < 39; z++) {
			Vector3i cell = east.bodyCellToPlot(r, r - 1, z, new Vector3i());
			steps.add(new BlockPos(cell.x, cell.y, cell.z));
		}

		for (BlockPos step : steps) {
			check(server.computeOnServer(s -> s.overworld().setBlockAndUpdate(step, Blocks.GRASS_BLOCK.defaultBlockState())), "the step was not placed at " + step);
		}

		long before = context.computeOnClient(mc -> SeamMeshing.edgeSidesReplaced.sum());
		teleport(server, top.originX() + r - 4.5, PlotLayout.SURFACE_Y, top.originZ() + 31.5, -90, 25);
		settle(context, connection);
		context.waitFor(mc -> steps.stream().allMatch(p -> mc.level.getBlockState(p).is(Blocks.GRASS_BLOCK)), 200);
		context.waitTicks(40);
		context.takeScreenshot("phase3-steps-on-the-edge-from-the-top");
		teleport(server, top.originX() + r - 2.5, PlotLayout.SURFACE_Y, top.originZ() + 34.5, -90, 45);
		settle(context, connection);
		context.runOnClient(mc -> {
			mc.player.setYRot(-60);
			mc.player.setXRot(50);
		});
		context.waitTicks(40);
		context.takeScreenshot("phase3-steps-on-the-east-face-from-the-top");

		teleport(server, east.originX() - r + 4.5, PlotLayout.SURFACE_Y, east.originZ() + 31.5, 90, 25);
		settle(context, connection);
		context.waitTicks(40);
		context.takeScreenshot("phase3-steps-on-the-edge-from-the-east");
		long after = context.computeOnClient(mc -> SeamMeshing.edgeSidesReplaced.sum());
		OuterCraft.LOGGER.info("Steps on the edge: edge sides drawn as tops while looking, {}", after - before);

		// What is ground of both faces there: ice on a sea as well as solid blocks, where the ground (or water) goes on from it on both; not what stands up out of either's.
		Vector3i onTheEdge = top.bodyCellToPlot(r - 1, r - 1, 50, new Vector3i());
		BlockPos edge = new BlockPos(onTheEdge.x, onTheEdge.y, onTheEdge.z);
		BlockState ice = Blocks.ICE.defaultBlockState(), stone = Blocks.STONE.defaultBlockState(), water = Blocks.WATER.defaultBlockState(), air = Blocks.AIR.defaultBlockState();

		for (BlockState block : new BlockState[] {ice, stone, Blocks.GLASS.defaultBlockState()}) {
			for (BlockState beside : new BlockState[] {ice, stone, water, air}) {
				boolean ground = !block.is(Blocks.GLASS) && beside != air;
				check(context.computeOnClient(mc -> SeamMeshing.edgeTopTurn(edge, Direction.EAST, block, toward -> toward == Direction.DOWN ? stone : beside) != null) == ground,
						block + " on the edge beside " + beside + (ground ? " should show" : " should not show") + " its top on both faces");
			}
		}

		// Snowy stone steps on the east face rising away from the edge, snow on each, seen over the edge from
		// the top face: the steps' sides must show (found missing on 2026-12-02, the sky showing through: a
		// side beside a snow layer was compared with the snow's bottom, in the top face's directions).
		List<BlockPos> snowy = new ArrayList<>();

		for (int z = 40; z < 46; z++) {
			for (int d = 1; d <= 5; d++) {
				for (int h = 0; h <= d; h++) {
					Vector3i cell = east.bodyCellToPlot(r + h, r - 1 - d, z, new Vector3i());
					BlockPos pos = new BlockPos(cell.x, cell.y, cell.z);
					boolean snow = h == d;
					check(server.computeOnServer(s -> s.overworld().setBlock(pos, snow ? Blocks.SNOW.defaultBlockState() : Blocks.STONE.defaultBlockState(), 2)),
							"the snowy step was not placed at " + pos);
					snowy.add(pos);
				}
			}
		}

		// Hovering past the edge, still over the top face (which leans out at 45 degrees), looking back down at the cliff.
		server.runOnServer(OuterCraftClientGameTest::letPlayerHover);
		teleport(server, top.originX() + r + 6.5, PlotLayout.SURFACE_Y + 10, top.originZ() + 42.5, 90, 68);
		settle(context, connection);
		context.waitTicks(40);
		context.takeScreenshot("phase3-snowy-steps-on-the-east-face-from-the-top");
		server.runOnServer(OuterCraftClientGameTest::stopFlying);
		teleport(server, top.originX() + r - 4.5, PlotLayout.SURFACE_Y, top.originZ() + 42.5, -90, 25);
		settle(context, connection);

		for (BlockPos pos : snowy.reversed()) {
			server.runOnServer(s -> s.overworld().setBlock(pos, Blocks.AIR.defaultBlockState(), 2));
		}

		for (BlockPos step : steps) {
			server.runOnServer(s -> s.overworld().removeBlock(step, false));
		}

		context.waitTicks(10);
	}

	/**
	 * Phase 3: from the top face, point at a block that belongs to the east face, build against it
	 * (the new block lands in whichever map owns that spot), then break it. Also: blocks cannot be
	 * put in cells a map does not own, and water stops at the edge.
	 */
	static void checkBuildingAcrossAnEdge(ClientGameTestContext context, TestServerContext server, TestServerConnection connection, BodySpec home) {
		int r = home.halfWidth(), z = 20;
		FaceTransform top = home.faceTransform(CubeFace.POS_Y);
		FaceTransform east = home.faceTransform(CubeFace.POS_X);

		// One spot just outside the cube's top-east edge, diagonally out from the corner block. It is
		// east-face territory, so the block has to be stored in the east face's map...
		Vector3i cell = east.bodyCellToPlot(r + 1, r, z, new Vector3i());
		BlockPos inEastMap = new BlockPos(cell.x, cell.y, cell.z);
		top.bodyCellToPlot(r + 1, r, z, cell);
		BlockPos sameSpotInTopMap = new BlockPos(cell.x, cell.y, cell.z);
		// ...while the spot between it and the corner block is top-face territory.
		top.bodyCellToPlot(r, r, z, cell);
		BlockPos between = new BlockPos(cell.x, cell.y, cell.z);

		teleport(server, top.originX() + r - 1.5, PlotLayout.SURFACE_Y, top.originZ() + z + 0.5, -90, 20.5f);
		settle(context, connection);

		boolean wrongMapAccepted = server.computeOnServer(s -> s.overworld().setBlockAndUpdate(sameSpotInTopMap, Blocks.GOLD_BLOCK.defaultBlockState()));
		check(!wrongMapAccepted, "a block was accepted in a cell the top face's map does not own");
		check(server.computeOnServer(s -> s.overworld().getBlockState(sameSpotInTopMap).isAir()), "unowned cell is not air");
		check(server.computeOnServer(s -> s.overworld().setBlockAndUpdate(inEastMap, Blocks.GOLD_BLOCK.defaultBlockState())), "the owning map refused the block");

		// The crosshair must land on the gold block, reported in the east face's coordinates.
		context.waitTicks(40);
		String aim = context.computeOnClient(mc -> "player " + mc.player.position() + " yaw " + mc.player.getYRot() + " pitch " + mc.player.getXRot()
				+ " | target " + inEastMap + " is " + mc.level.getBlockState(inEastMap) + " | hit " + mc.hitResult.getType() + " " + mc.hitResult.getLocation()
				+ (mc.hitResult instanceof BlockHitResult b ? " " + b.getBlockPos() + " " + mc.level.getBlockState(b.getBlockPos()) : ""));
		OuterCraft.LOGGER.info("Aiming across the edge: {}", aim);
		context.waitFor(mc -> mc.hitResult instanceof BlockHitResult hit && hit.getType() != HitResult.Type.MISS && hit.getBlockPos().equals(inEastMap), 200);
		context.waitTicks(20);
		context.takeScreenshot("phase3-aiming-at-a-block-across-the-edge");

		// Right-click it with stone: the stone goes between the gold block and the corner, in the top map.
		command(server, "item replace entity @p weapon.mainhand with minecraft:stone");
		context.waitTicks(10);
		String used = context.computeOnClient(mc -> {
			BlockHitResult hit = (BlockHitResult) mc.hitResult;
			return hit.getDirection() + " -> " + mc.gameMode.useItemOn(mc.player, InteractionHand.MAIN_HAND, hit);
		});
		context.waitTicks(10);
		OuterCraft.LOGGER.info("Used stone on the block across the edge: {}", used);
		String placed = server.computeOnServer(s -> s.overworld().getBlockState(between).toString());
		check(placed.contains("stone"), "expected stone between the gold block and the corner, found " + placed + " (" + used + ")");
		check(context.computeOnClient(mc -> mc.level.getBlockState(between).is(Blocks.STONE)), "client does not show the placed stone");
		context.takeScreenshot("phase3-built-around-the-edge");

		// Break the gold block from here (creative mode: one hit).
		server.runOnServer(s -> s.overworld().removeBlock(between, false));
		context.waitTicks(20);
		String aimAgain = context.computeOnClient(mc -> "player " + mc.player.position() + " | between " + mc.level.getBlockState(between) + " | hit " + mc.hitResult.getType() + " "
				+ mc.hitResult.getLocation() + (mc.hitResult instanceof BlockHitResult b ? " " + b.getBlockPos() + " " + mc.level.getBlockState(b.getBlockPos()) : ""));
		OuterCraft.LOGGER.info("Aiming again after the stone is gone: {}", aimAgain);
		context.waitFor(mc -> mc.level.getBlockState(between).isAir() && mc.hitResult instanceof BlockHitResult hit && hit.getBlockPos().equals(inEastMap), 200);
		context.runOnClient(mc -> {
			BlockHitResult hit = (BlockHitResult) mc.hitResult;
			mc.gameMode.startDestroyBlock(hit.getBlockPos(), hit.getDirection());
		});
		context.waitTicks(10);
		check(server.computeOnServer(s -> s.overworld().getBlockState(inEastMap).isAir()), "the gold block across the edge was not broken");
		command(server, "item replace entity @p weapon.mainhand with minecraft:air");

		// Water poured at the edge fills the last cell the top face owns and goes no further that way, but spreads over the face's own ground (until
		// 2026-12-26 it took that cell for a drop, and all ran there). Taken away, it is gone everywhere.
		BlockPos source = new BlockPos(top.originX() + r - 1, PlotLayout.SURFACE_Y, top.originZ() + 34);
		server.runOnServer(s -> s.overworld().setBlockAndUpdate(source, Blocks.WATER.defaultBlockState()));
		context.waitTicks(60);
		String water = server.computeOnServer(s -> {
			ServerLevel level = s.overworld();
			return level.getFluidState(source.east()).isEmpty() + " " + level.getFluidState(source.east(2)).isEmpty() + " " + level.getFluidState(source.east().below()).isEmpty()
					+ " " + level.getFluidState(source.west(3)).isEmpty();
		});
		check(water.equals("false true true false"), "water at the edge (reached last owned cell / beyond / below / three blocks inland, as 'isEmpty'): " + water);
		// (Not removeBlock: that leaves the water a block holds, and here the block is water.)
		server.runOnServer(s -> s.overworld().setBlockAndUpdate(source, Blocks.AIR.defaultBlockState()));
		context.waitTicks(100);
		long left = server.computeOnServer(s -> BlockPos.betweenClosedStream(source.offset(-9, 0, -9), source.offset(1, 0, 9)).filter(p -> !s.overworld().getFluidState(p).isEmpty()).count());
		check(left == 0, "water by an edge should be gone once its source is: " + left + " cells of it left");
	}

	/**
	 * Pistons at an edge (2026-12-24). In the top face's map a block can be pushed as far as the cell on the seam, which is
	 * that face's; there a piston no longer moves it (it used to push it out of the world), and one in that cell itself stays
	 * put. In the east face's map, which only keeps a copy of that cell, nothing is pushed into it (it was lost), and a sticky
	 * piston pulls nothing out of it (there were two of it then).
	 */
	static void checkPistonsAtAnEdge(ClientGameTestContext context, TestServerContext server, TestServerConnection connection, BodySpec home) {
		int r = home.halfWidth(), z = 40;
		FaceTransform top = home.faceTransform(CubeFace.POS_Y), east = home.faceTransform(CubeFace.POS_X);
		// A row one block over the flattened ground out to the cell on the seam (the last), in the top face's map; and the one up to it in the east face's.
		BlockPos[] out = new BlockPos[5], up = new BlockPos[5];

		for (int i = 0; i < 5; i++) {
			Vector3i a = top.bodyCellToPlot(r - 3 + i, r + 1, z, new Vector3i()), b = east.bodyCellToPlot(r + 1, r - 3 + i, z, new Vector3i());
			out[i] = new BlockPos(a.x, a.y, a.z);
			up[i] = new BlockPos(b.x, b.y, b.z);
		}

		check(Seams.ownsCell(out[4].getX(), out[4].getY(), out[4].getZ()) && Seams.isCopy(up[4].getX(), up[4].getY(), up[4].getZ()),
				"the row should end on the seam, in a cell of the top face's: " + out[4] + ", " + up[4]);
		teleport(server, top.originX() + r - 6.5, PlotLayout.SURFACE_Y, top.originZ() + z + 0.5, -90, 10);
		settle(context, connection);

		// What each row holds after, first cell to last: (g)old, (P)iston, extended (E), its (h)ead, (r)edstone, or nothing.
		String pushedToTheSeam = pistonRow(context, server, out, "rPg..", null);
		// (And the same cell in the east face's map.)
		String ontoTheSeam = pistonRow(context, server, out, ".rPg.", null, up[4]);
		String overTheSeam = pistonRow(context, server, out, "..rPg", null);
		String fromTheSeam = pistonRow(context, server, out, "...rP", null);
		String ontoACopy = pistonRow(context, server, up, ".rPg.", null);
		// Its power gone, the sticky piston comes back in without the block on the seam.
		String outOfACopy = pistonRow(context, server, up, ".rS..", out[4]);
		String leftOver = server.computeOnServer(s -> letters(s.overworld(), out) + letters(s.overworld(), up));
		OuterCraft.LOGGER.info("Pistons at the edge: {} | onto the seam {} | over it {} | from it {} | onto the other face's copy {} | pulling from it {} | cleared {}",
				pushedToTheSeam, ontoTheSeam, overTheSeam, fromTheSeam, ontoACopy, outOfACopy, leftOver);
		check(pushedToTheSeam.equals("rEhg."), "a piston a little short of the edge should push as ever: " + pushedToTheSeam);
		check(ontoTheSeam.equals(".rEhgg"), "a piston should push a block onto the seam, in both faces' maps: " + ontoTheSeam);
		check(overTheSeam.equals("..rPg"), "a piston should not push a block out over the seam: " + overTheSeam);
		check(fromTheSeam.equals("...rP"), "a piston on the seam should not reach out over it: " + fromTheSeam);
		check(ontoACopy.equals(".rPg."), "a piston should not push a block into the other face's cell on the seam: " + ontoACopy);
		check(outOfACopy.equals("..P.g"), "a sticky piston should not pull a block out of the other face's cell on the seam: " + outOfACopy);
		check(leftOver.equals(".........."), "nothing should be left over: " + leftOver);
	}

	/**
	 * What a row of blocks with a piston in it ("r" redstone, "P" a piston and "S" a sticky one, both pointing on along the row, "g" gold)
	 * comes to, the cells {@code also} after it, then cleared away. With {@code after}, once the piston is out gold is set there and its power taken away.
	 */
	private static String pistonRow(ClientGameTestContext context, TestServerContext server, BlockPos[] row, String blocks, @Nullable BlockPos after, BlockPos... also) {
		BlockPos step = row[1].subtract(row[0]);
		Direction along = Direction.getApproximateNearest(step.getX(), step.getY(), step.getZ());
		server.runOnServer(s -> {
			// The redstone last, with everything in place.
			for (String which : List.of("gPS", "r")) {
				for (int i = 0; i < row.length; i++) {
					char c = blocks.charAt(i);

					if (which.indexOf(c) >= 0) {
						s.overworld().setBlockAndUpdate(row[i], switch (c) {
							case 'g' -> Blocks.GOLD_BLOCK.defaultBlockState();
							case 'r' -> Blocks.REDSTONE_BLOCK.defaultBlockState();
							default -> (c == 'S' ? Blocks.STICKY_PISTON : Blocks.PISTON).defaultBlockState().setValue(DirectionalBlock.FACING, along);
						});
					}
				}
			}
		});
		context.waitTicks(10);

		if (after != null) {
			server.runOnServer(s -> {
				s.overworld().setBlockAndUpdate(after, Blocks.GOLD_BLOCK.defaultBlockState());
				s.overworld().removeBlock(row[blocks.indexOf('r')], false);
			});
			context.waitTicks(10);
		}

		String there = server.computeOnServer(s -> letters(s.overworld(), row) + letters(s.overworld(), also));
		String seen = context.computeOnClient(mc -> letters(mc.level, row) + letters(mc.level, also));
		check(seen.equals(there), "the player should see what is there: " + seen + ", not " + there);
		server.runOnServer(s -> {
			for (BlockPos pos : row) {
				// (A copy is cleared through its owner's cell.)
				List<Seams.Copy> copies = Seams.copiesOf(pos.getX(), pos.getY(), pos.getZ());
				s.overworld().removeBlock(!copies.isEmpty() && copies.getFirst().owner() ? copies.getFirst().pos() : pos, false);
			}
		});
		context.waitTicks(5);
		return there;
	}

	/** Blocks as letters, for {@link #pistonRow}. */
	private static String letters(BlockGetter level, BlockPos... cells) {
		StringBuilder out = new StringBuilder();

		for (BlockPos pos : cells) {
			BlockState state = level.getBlockState(pos);
			out.append(state.isAir() ? '.' : state.is(Blocks.GOLD_BLOCK) ? 'g' : state.is(Blocks.REDSTONE_BLOCK) ? 'r' : state.is(Blocks.PISTON_HEAD) ? 'h'
					: state.is(Blocks.PISTON) || state.is(Blocks.STICKY_PISTON) ? state.getValue(PistonBaseBlock.EXTENDED) ? 'E' : 'P' : '?');
		}

		return out.toString();
	}

	/**
	 * Phase 2c: walk east off the top face. The player must end up standing on the east face, in the
	 * east face's map, on both the client and the server.
	 */
	static void checkWalkingOverAnEdge(ClientGameTestContext context, TestServerContext server, TestServerConnection connection, BodySpec home) {
		int r = home.halfWidth();
		FaceTransform top = home.faceTransform(CubeFace.POS_Y);
		FaceTransform east = home.faceTransform(CubeFace.POS_X);

		server.runOnServer(s -> {
			ServerPlayer player = s.getPlayerList().getPlayers().get(0);
			player.getAbilities().flying = false;
			player.onUpdateAbilities();
		});
		// A clear path over the edge: the world is different every run, and a tree there blocks the way.
		server.runOnServer(s -> {
			Vector3i plot = new Vector3i();

			for (int bx = r - 5; bx <= r + 5; bx++) {
				for (int by = r; by <= r + 6; by++) {
					for (int bz = -1; bz <= 1; bz++) {
						home.faceTransform(CubeFace.ownerOfCell(bx, by, bz)).bodyCellToPlot(bx, by, bz, plot);
						s.overworld().setBlock(new BlockPos(plot.x, plot.y, plot.z), Blocks.AIR.defaultBlockState(), 2);
					}
				}
			}
		});
		teleport(server, top.originX() + r - 3, PlotLayout.SURFACE_Y, top.originZ() + 0.5, -90, 0);
		settle(context, connection);
		context.waitTicks(80);
		context.takeScreenshot("phase2-about-to-walk-off-the-top");

		context.getInput().holdKey(options -> options.keyUp);
		context.waitFor(mc -> Universe.layout().geometry().faceAt(mc.player.getBlockX()) == CubeFace.POS_X, 100);
		// Four ticks after crossing: the ground around the player must already be there (no gap).
		context.waitTicks(4);
		context.takeScreenshot("phase2-mid-roll");
		context.getInput().releaseKey(options -> options.keyUp);
		context.waitTicks(80);

		String client = context.computeOnClient(mc -> describe(mc.player.getX(), mc.player.getY(), mc.player.getZ(), mc.player.onGround()));
		String onServer = server.computeOnServer(s -> {
			ServerPlayer p = s.getPlayerList().getPlayers().get(0);
			return describe(p.getX(), p.getY(), p.getZ(), true);
		});
		OuterCraft.LOGGER.info("After walking off the edge: client {} | server {}", client, onServer);
		check(client.startsWith("east grounded"), "client player after the edge: " + client);
		check(onServer.startsWith("east"), "server player after the edge: " + onServer);
		double clientY = context.computeOnClient(mc -> mc.player.getY());
		check(Math.abs(clientY - PlotLayout.SURFACE_Y) < 1.01, "player should stand on the east face's ground, y=" + clientY);
		double distanceFromEdge = context.computeOnClient(mc -> mc.player.getX()) - (east.originX() - r);
		check(Math.abs(distanceFromEdge) < 3, "player should be at the east face's edge, off by " + distanceFromEdge);

		// The row of blocks right on the edge belongs to the top face's map; from the east face it must
		// still look like grass, not like the side of a grass block. (Toward the top face is local -x here.)
		teleport(server, east.originX() - r + 4.5, PlotLayout.SURFACE_Y + 0.5, east.originZ() + 0.5, 90, 50);
		context.waitTicks(60);
		context.takeScreenshot("phase3-edge-row-seen-from-the-east-face");

		// Turn to look back at the face we came from: it should fall away as a cliff on the far side of the edge.
		command(server, "execute as @p at @s run tp @s ~ ~3 ~4 100 35");
		settle(context, connection);
		context.waitTicks(100);
		context.takeScreenshot("phase2-on-east-looking-back-at-top");

		// Mobs cross too: a pig dropped just past the top face's east edge must be moved to the east face.
		command(server, "summon minecraft:pig " + (top.originX() + r + 1.5) + " " + PlotLayout.SURFACE_Y + " " + (top.originZ() + 8.5));
		context.waitTicks(80);
		String pig = server.computeOnServer(s -> {
			for (Entity e : s.overworld().getAllEntities()) {
				if (e.getType() == EntityTypes.PIG) {
					return describe(e.getX(), e.getY(), e.getZ(), e.onGround());
				}
			}

			return "missing";
		});
		OuterCraft.LOGGER.info("Pig after being dropped past the edge: {}", pig);
		check(pig.startsWith("east"), "pig should be standing on the east face: " + pig);
	}

	/**
	 * Walking up to an edge at a slant, with the keys turned some other way as a crossing earlier left them (found on
	 * 2026-12-20: "I walked straight at the edge and when I got there I started walking sideways even though I was
	 * still pressing forward"): the view is held there and rolls with the ground under the feet, and the keys go on
	 * walking the way the player faces until they cross.
	 */
	static void checkWalkingKeysAtAnEdge(ClientGameTestContext context, TestServerContext server, TestServerConnection connection, BodySpec home) {
		int r = home.halfWidth();
		FaceTransform top = home.faceTransform(CubeFace.POS_Y);
		server.runOnServer(s -> {
			ServerPlayer player = s.getPlayerList().getPlayers().get(0);
			player.getAbilities().flying = false;
			player.onUpdateAbilities();
		});
		// Over the stretch of the edge made flat (flattenHomeEdge), 35 degrees from straight at it.
		teleport(server, top.originX() + r - 6.5, PlotLayout.SURFACE_Y, top.originZ() + 30.5, -55, 10);
		settle(context, connection);
		context.waitTicks(40);
		// As a crossing at a slant leaves it: the keys walking 70 degrees from the yaw while the view is held over that edge.
		context.runOnClient(mc -> PlayerOrientation.holdOverEdge(mc.player.getYRot() + 70, mc.player.getYRot()));
		context.getInput().holdKey(options -> options.keyUp);
		double[] last = context.computeOnClient(mc -> new double[] {mc.player.getX(), mc.player.getZ()});
		double worst = 0, worstTurn = 0;
		int held = 0, rolled = 0;
		boolean crossed = false;

		for (int tick = 0; tick < 80 && !crossed; tick++) {
			context.waitTick();
			double[] now = context.computeOnClient(mc -> new double[] {mc.player.getX(), mc.player.getZ(), mc.player.getYRot(), PlayerOrientation.heldOverEdge() ? 1 : 0,
					PlayerOrientation.isUpright() ? 1 : 0, Universe.layout().geometry().faceAt(mc.player.getBlockX()) == CubeFace.POS_Y ? 1 : 0,
					Mth.wrapDegrees(PlayerOrientation.walkingYaw(mc.player) - mc.player.getYRot())});
			crossed = now[5] < 0.5;
			double dx = now[0] - last[0], dz = now[1] - last[1];
			last = now;

			if (crossed || now[3] < 0.5) {
				continue;
			}

			held++;

			// Held and rolled, and walking: the way the keys walk, and the way the feet go, against the way the player faces (the
			// game's yaw: x = -sin, z = cos). The feet's, on the map, a little off it as the ground there leans.
			if (now[4] < 0.5 && Math.hypot(dx, dz) > 0.03) {
				rolled++;
				worstTurn = Math.max(worstTurn, Math.abs(now[6]));
				double yaw = Math.toRadians(now[2]);
				double off = Math.toDegrees(Math.atan2(dz, dx) - Math.atan2(Math.cos(yaw), -Math.sin(yaw)));
				worst = Math.max(worst, Math.abs(((off % 360) + 540) % 360 - 180));
			}
		}

		context.getInput().releaseKey(options -> options.keyUp);
		context.waitTicks(20);
		OuterCraft.LOGGER.info("Walking up to an edge at a slant: held {} ticks, rolled {} of them, the keys turned at most {} degrees from the way the player faces, the feet"
				+ " going at most {} from it on the map; crossed {}", held, rolled, Math.round(worstTurn * 10) / 10.0, Math.round(worst * 10) / 10.0, crossed);
		check(crossed && rolled > 0, "walking at a slant the view should be held and rolled by the edge, and the player cross: held " + held + ", rolled " + rolled + ", crossed " + crossed);
		check(worstTurn < 0.5 && worst < 25, "by an edge the movement keys should walk the way the player faces, not as an earlier crossing had them: turned " + worstTurn
				+ " degrees, the feet going " + worst + " off");
	}

	/**
	 * A boat steered over the top face's east edge, on a strip of blue ice that runs on over it and down
	 * the east face: the boat crosses with its rider, onto the east face's ground, on the client and the
	 * server alike, rather than running on into the empty space past the edge in the top face's map.
	 */
	static void checkBoatingOverAnEdge(ClientGameTestContext context, TestServerContext server, TestServerConnection connection, BodySpec home) {
		int r = home.halfWidth();
		FaceTransform top = home.faceTransform(CubeFace.POS_Y);

		server.runOnServer(s -> {
			Vector3i plot = new Vector3i();

			for (int bz = -2; bz <= 2; bz++) {
				// Along the top face to its edge, and on down the east face's ground from it: ice, with clear air over it.
				for (int i = 0; i < 12; i++) {
					int[] ice = i < 6 ? new int[] {r - 6 + i, r - 1, bz} : new int[] {r - 1, r - 1 - (i - 6), bz};
					home.faceTransform(CubeFace.ownerOfCell(ice[0], ice[1], ice[2])).bodyCellToPlot(ice[0], ice[1], ice[2], plot);
					s.overworld().setBlock(new BlockPos(plot.x, plot.y, plot.z), Blocks.BLUE_ICE.defaultBlockState(), 2);

					for (int up = 1; up <= 4; up++) {
						int[] air = i < 6 ? new int[] {ice[0], ice[1] + up, bz} : new int[] {ice[0] + up, ice[1], bz};
						home.faceTransform(CubeFace.ownerOfCell(air[0], air[1], air[2])).bodyCellToPlot(air[0], air[1], air[2], plot);
						s.overworld().setBlock(new BlockPos(plot.x, plot.y, plot.z), Blocks.AIR.defaultBlockState(), 2);
					}
				}
			}
		});
		teleport(server, top.originX() + r - 6.5, PlotLayout.SURFACE_Y, top.originZ() + 0.5, -90, 0);
		settle(context, connection);
		command(server, "summon minecraft:oak_boat " + (top.originX() + r - 5.5) + " " + PlotLayout.SURFACE_Y + " " + (top.originZ() + 0.5) + " {Rotation:[-90f,0f]}");
		context.waitTicks(10);
		command(server, "ride @p mount @e[type=minecraft:oak_boat,limit=1,sort=nearest]");
		context.waitFor(mc -> mc.player.getVehicle() != null, 60);
		context.waitTicks(20);

		context.getInput().holdKey(options -> options.keyUp);
		boolean crossed = true;

		try {
			context.waitFor(mc -> mc.player.getVehicle() != null && Universe.layout().geometry().faceAt(mc.player.getVehicle().getBlockX()) == CubeFace.POS_X, 200);
		} catch (Throwable e) {
			crossed = false;
		}

		context.getInput().releaseKey(options -> options.keyUp);
		context.waitTicks(40);
		context.takeScreenshot("phase2-boat-over-the-edge");

		String client = context.computeOnClient(mc -> mc.player.getVehicle() == null ? "on foot " + describe(mc.player.getX(), mc.player.getY(), mc.player.getZ(), mc.player.onGround())
				: describe(mc.player.getVehicle().getX(), mc.player.getVehicle().getY(), mc.player.getVehicle().getZ(), mc.player.getVehicle().onGround()));
		String onServer = server.computeOnServer(s -> {
			ServerPlayer p = s.getPlayerList().getPlayers().get(0);
			Entity boat = p.getVehicle();
			return boat == null ? "on foot " + describe(p.getX(), p.getY(), p.getZ(), p.onGround()) : describe(boat.getX(), boat.getY(), boat.getZ(), boat.onGround());
		});
		double boatY = context.computeOnClient(mc -> mc.player.getVehicle() == null ? Double.NaN : mc.player.getVehicle().getY());
		OuterCraft.LOGGER.info("After boating over the edge: client {} | server {}", client, onServer);
		command(server, "ride @p dismount");
		command(server, "kill @e[type=minecraft:oak_boat]");
		check(crossed, "the boat should have crossed onto the east face: " + client);
		check(client.startsWith("east"), "client boat after the edge: " + client);
		check(onServer.startsWith("east"), "server boat after the edge: " + onServer);
		check(Math.abs(boatY - PlotLayout.SURFACE_Y) < 1.5, "the boat should be on the east face's ground, y=" + boatY);
	}

	/**
	 * Digging straight down near the top face's east edge, one block at a time, as a player would. The
	 * shaft runs on into the east face's share of the planet, where it is a one-block tunnel lying on its
	 * side. Standing on the first block past the edge (a block of the east face), the player must stay
	 * put, upright on the top face, rather than flip back and forth; once that block is dug out they drop
	 * into the hole and, with sticky frames, keep the top face's gravity there, standing (they used to cross and crawl).
	 */
	static void checkDiggingDownIntoAnEdge(ClientGameTestContext context, TestServerContext server, TestServerConnection connection, BodySpec home) {
		int r = home.halfWidth(), bx = r - 6, top = r + home.terrainAmplitude() + 4;
		// The shaft has been dug down to where the edge's boundary (x = y) runs through it: the player
		// stands on the block at y = bx - 1, which belongs to the east face.
		server.runOnServer(s -> {
			ServerLevel level = s.overworld();
			Vector3i plot = new Vector3i();

			for (int by = bx - 4; by <= top; by++) {
				for (int dx = -1; dx <= 1; dx++) {
					for (int dz = -1; dz <= 1; dz++) {
						boolean shaft = dx == 0 && dz == 0 && by >= bx;
						int cx = bx + dx, cz = dz;
						home.faceTransform(CubeFace.ownerOfCell(cx, by, cz)).bodyCellToPlot(cx, by, cz, plot);
						level.setBlock(new BlockPos(plot.x, plot.y, plot.z), shaft ? Blocks.AIR.defaultBlockState() : Blocks.STONE.defaultBlockState(), 2);
					}
				}
			}
		});
		Frame topFrame = home.frame(CubeFace.POS_Y), east = home.frame(CubeFace.POS_X);
		check(CubeFace.ownerOfCell(bx, bx - 1, 0) == CubeFace.POS_X, "the block under the shaft should belong to the east face");
		// In creative, so one click digs a block out.
		command(server, "gamemode creative @p");
		Vector3d start = topFrame.transform().bodyToPlot(new Vector3d(bx + 0.5, bx + 3, 0.5), new Vector3d());
		launch(server, start.x, start.y, start.z, 0, 0, 0);
		command(server, "execute as @p at @s run tp @s ~ ~ ~ 0 90");
		// (Give the teleport a moment to arrive before waiting to land.)
		context.waitTicks(5);
		context.waitFor(mc -> mc.player.onGround() && isIn(mc.player.getX(), mc.player.getY(), mc.player.getZ(), topFrame), 100);
		long crossingsBefore = ClientHandoff.lastCrossingMillis;
		boolean stayed = true;

		for (int i = 0; i < 8; i++) {
			context.waitTicks(5);
			stayed &= context.computeOnClient(mc -> isIn(mc.player.getX(), mc.player.getY(), mc.player.getZ(), topFrame) && mc.player.onGround() && !mc.player.isInWall());
		}

		String standing = context.computeOnClient(mc -> mc.player.getPose() + " at " + bodyPosition(mc, topFrame));
		OuterCraft.LOGGER.info("Standing on the east face's block at the bottom of the shaft: {}, stayed on the top face: {}", standing, stayed);
		check(stayed && ClientHandoff.lastCrossingMillis == crossingsBefore,
				"standing on the first block past the edge, the player should stay upright on the top face: " + standing);

		// Dig out the block underfoot, as the player: it belongs to the east face.
		context.runOnClient(mc -> mc.player.setXRot(90));
		context.waitTicks(2);
		String target = context.computeOnClient(mc -> {
			if (mc.hitResult instanceof BlockHitResult hit && hit.getType() == HitResult.Type.BLOCK) {
				mc.gameMode.startDestroyBlock(hit.getBlockPos(), hit.getDirection());
				return Universe.layout().geometry().faceAt(hit.getBlockPos().getX()).friendlyName() + " " + mc.level.getBlockState(hit.getBlockPos());
			}

			return "nothing";
		});
		OuterCraft.LOGGER.info("Digging down: aimed at {}", target);
		Vector3i under = home.faceTransform(CubeFace.POS_X).bodyCellToPlot(bx, bx - 1, 0, new Vector3i());
		context.waitFor(mc -> mc.level.getBlockState(new BlockPos(under.x, under.y, under.z)).isAir(), 100);
		boolean dug = false;

		for (int i = 0; i < 40 && !dug; i++) {
			context.waitTick();
			dug = server.computeOnServer(s -> s.overworld().getBlockState(new BlockPos(under.x, under.y, under.z)).isAir());
		}

		check(dug, "the block underfoot should have been dug out");
		// Sticky frames (2026-12-02): they drop into the hole and keep the top face's gravity, standing in the
		// shaft (before, they crossed and lay in the east face's tunnel, on its side).
		context.waitTicks(10);
		long crossed = ClientHandoff.lastCrossingMillis;
		boolean inShaft = true;

		for (int i = 0; i < 8; i++) {
			context.waitTicks(5);
			inShaft &= context.computeOnClient(mc -> isIn(mc.player.getX(), mc.player.getY(), mc.player.getZ(), topFrame) && mc.player.getPose() == Pose.STANDING
					&& mc.player.onGround() && !mc.player.isInWall());
		}

		String client = context.computeOnClient(mc -> mc.player.getPose() + (mc.player.isInWall() ? " in the wall" : " free") + " at " + bodyPosition(mc, topFrame));
		OuterCraft.LOGGER.info("After digging into the east face's share: client {}; kept standing in the shaft on the top face: {}", client, inShaft);
		check(inShaft && ClientHandoff.lastCrossingMillis == crossed && crossed == crossingsBefore,
				"digging into the east face's share, the player should drop into the hole and keep the top face's gravity: " + client);
		checkServerAgrees(context, server, topFrame, 2);
		context.takeScreenshot("phase6b-standing-after-digging-down-into-an-edge");
	}

	/**
	 * Ladders and vines that start as low as they can on a face's wall, right at an edge, reached by
	 * walking off the neighboring face: the player must take hold and climb them, and climbing back
	 * down must set them on the face they came from. Both orders of the two faces are tried, since
	 * which face a cell exactly on the edge belongs to depends on the order.
	 */
	static void checkClimbingOverAnEdge(ClientGameTestContext context, TestServerContext server, TestServerConnection connection, BodySpec home) {
		command(server, "gamemode creative @p");
		server.runOnServer(s -> {
			ServerPlayer player = s.getPlayerList().getPlayers().get(0);
			player.getAbilities().flying = false;
			player.onUpdateAbilities();
		});
		climbOverAnEdge(context, server, connection, home, CubeFace.POS_Y, CubeFace.POS_X, Blocks.LADDER, 24, 15);
		climbOverAnEdge(context, server, connection, home, CubeFace.POS_Y, CubeFace.POS_X, Blocks.VINE, 34, 15);
		climbOverAnEdge(context, server, connection, home, CubeFace.POS_X, CubeFace.POS_Y, Blocks.LADDER, 44, 15);
		climbOverAnEdge(context, server, connection, home, CubeFace.POS_X, CubeFace.POS_Y, Blocks.VINE, 54, 15);
		// Looking up while walking, the quarter turn leaves the view facing away from the wall.
		climbOverAnEdge(context, server, connection, home, CubeFace.POS_Y, CubeFace.POS_X, Blocks.LADDER, 64, -20);
	}

	/**
	 * Builds a stone pillar on face {@code onto}, rising from its edge with face {@code from}, with
	 * {@code climbable} on its side toward {@code from} from as low as it can be; then walks the player
	 * off {@code from} toward it, holding forward only, and checks that they climb it and come back down.
	 */
	static void climbOverAnEdge(ClientGameTestContext context, TestServerContext server, TestServerConnection connection, BodySpec home, CubeFace from, CubeFace onto,
			Block climbable, int bz, float pitch) {
		int r = home.halfWidth();
		Frame fromFrame = home.frame(from), ontoFrame = home.frame(onto);
		String what = climbable.getName().getString() + " from the " + from.friendlyName() + " face onto the " + onto.friendlyName() + " face" + (pitch < 0 ? ", looking up" : "");
		// Cells are given by a height along from's axis (u), one along onto's axis (w), and z.
		server.runOnServer(s -> {
			ServerLevel level = s.overworld();
			Vector3i plot = new Vector3i();

			for (int u = r - 6; u <= r + 10; u++) {
				for (int w = r - 6; w <= r + 10; w++) {
					for (int z = bz - 3; z <= bz + 3; z++) {
						int[] b = bodyCell(from, onto, u, w, z);
						boolean outside = u >= r || w >= r;
						boolean ground = (u == r - 1 && w < r) || (w == r - 1 && u < r);
						boolean pillar = z == bz && u == r - 1 && w >= r && w <= r + 7;

						if (outside || ground) {
							CubeFace owner = CubeFace.ownerOfCell(b[0], b[1], b[2]);
							home.faceTransform(owner).bodyCellToPlot(b[0], b[1], b[2], plot);
							level.setBlock(new BlockPos(plot.x, plot.y, plot.z), ground || pillar ? Blocks.STONE.defaultBlockState() : Blocks.AIR.defaultBlockState(), 2);
						}
					}
				}
			}

			// On the pillar's side toward the other face, in every cell the pillar's face owns.
			FaceTransform map = home.faceTransform(onto);
			Vector3d away = map.directionToPlot(new Vector3d(from.normalX(), from.normalY(), from.normalZ()), new Vector3d());
			Direction outward = Direction.getApproximateNearest(away.x, away.y, away.z);
			BlockState state = climbable == Blocks.LADDER
					? Blocks.LADDER.defaultBlockState().setValue(LadderBlock.FACING, outward)
					: Blocks.VINE.defaultBlockState().setValue(VineBlock.PROPERTY_BY_DIRECTION.get(outward.getOpposite()), true);

			for (int w = r; w <= r + 7; w++) {
				int[] b = bodyCell(from, onto, r, w, bz);

				if (CubeFace.ownerOfCell(b[0], b[1], b[2]) == onto) {
					map.bodyCellToPlot(b[0], b[1], b[2], plot);
					level.setBlock(new BlockPos(plot.x, plot.y, plot.z), state, 2);
				}
			}
		});

		// Stand on the first face a few blocks from the edge, facing it, looking a little down as one does walking.
		int[] startCell = bodyCell(from, onto, r, r - 4, bz);
		Vector3d start = fromFrame.transform().bodyToPlot(new Vector3d(startCell[0] + 0.5, startCell[1] + 0.5, startCell[2] + 0.5), new Vector3d());
		Vector3d toward = fromFrame.transform().directionToPlot(new Vector3d(onto.normalX(), onto.normalY(), onto.normalZ()), new Vector3d());
		teleport(server, start.x, Math.floor(start.y), start.z, Handoff.yawOf(toward), pitch);
		settle(context, connection);
		context.waitFor(mc -> mc.player.onGround(), 60);
		context.takeScreenshot("phase6c2-climb-" + climbable.getName().getString().toLowerCase(Locale.ROOT) + "-from-" + from.friendlyName() + (pitch < 0 ? "-looking-up" : ""));

		context.getInput().holdKey(options -> options.keyUp);
		double highest = Double.NEGATIVE_INFINITY;
		int crossings = 0;
		boolean wasOnto = false;
		StringBuilder trace = new StringBuilder();

		for (int tick = 0; tick < 160 && highest < r + 4; tick++) {
			context.waitTick();
			boolean onOnto = context.computeOnClient(mc -> isIn(mc.player.getX(), mc.player.getY(), mc.player.getZ(), ontoFrame));

			if (onOnto != wasOnto) {
				crossings++;
				wasOnto = onOnto;
			}

			if (onOnto) {
				double height = context.computeOnClient(mc -> axisOf(ontoFrame.transform().plotToBody(new Vector3d(mc.player.getX(), mc.player.getY(), mc.player.getZ()),
						new Vector3d()), onto));
				highest = Math.max(highest, height);
			}

			if (tick % 10 == 0) {
				trace.append(context.<String, RuntimeException>computeOnClient(mc -> " | " + (isIn(mc.player.getX(), mc.player.getY(), mc.player.getZ(), ontoFrame) ? onto.friendlyName() : from.friendlyName())
						+ (mc.player.onClimbable() ? " climbing" : "") + " " + bodyPosition(mc, isIn(mc.player.getX(), mc.player.getY(), mc.player.getZ(), ontoFrame) ? ontoFrame : fromFrame)
						+ " " + mc.player.getPose() + (mc.player.horizontalCollision ? " against" : "") + (mc.player.onGround() ? " grounded" : "") + " v " + mc.player.getDeltaMovement()
						+ " yaw " + mc.player.getYRot()));
			}
		}

		context.getInput().releaseKey(options -> options.keyUp);
		OuterCraft.LOGGER.info("Climbing {}: highest {} above the ground on the far face, {} crossings{}", what, highest - r, crossings, trace);
		check(highest >= r + 4, "walking into " + what + " the player should climb at least 4 blocks: got to " + (highest - r) + trace);

		// Let go and slide down: off the bottom of the climbable, the player must end up standing on the first face.
		context.waitFor(mc -> mc.player.onGround() && isIn(mc.player.getX(), mc.player.getY(), mc.player.getZ(), fromFrame), 160);
		context.waitTicks(20);
		String after = context.computeOnClient(mc -> (isIn(mc.player.getX(), mc.player.getY(), mc.player.getZ(), fromFrame) ? from.friendlyName() : "elsewhere") + (mc.player.onGround() ? " grounded" : " airborne")
				+ " at " + bodyPosition(mc, fromFrame));
		OuterCraft.LOGGER.info("Climbing back down {}: {}", what, after);
		check(after.startsWith(from.friendlyName() + " grounded"), "sliding down " + what + " the player should land on the " + from.friendlyName() + " face: " + after);
		checkServerAgrees(context, server, fromFrame, 6);
	}

	static double axisOf(Vector3d bodyPosition, CubeFace face) {
		return bodyPosition.get(face.axis()) * face.sign();
	}

	/**
	 * 6d milestone 1: cells exactly on the boundary between two faces are kept in both faces' maps. Along
	 * the flattened stretch of Cradle's edge between its top and east faces, each such cell in the top
	 * face's map (their owner) and in the east face's is the same block (turned to each map's terms). A
	 * log set in the owner's map appears in the other's, turned; stone set in the other's (the copy) is put back as the
	 * owner's log, which is left as it was; air set in the owner's clears both.
	 */
	static void checkSharedCells(ClientGameTestContext context, TestServerContext server, BodySpec home) {
		context.waitTicks(20);

		// The chunks loaded round the player put in step (a few milliseconds' worth a tick).
		for (int waited = 0; waited < 600 && server.computeOnServer(s -> SharedCells.waiting()) > 0; waited += 10) {
			context.waitTicks(10);
		}

		int r = home.halfWidth();
		int[] counts = server.computeOnServer(s -> {
			ServerLevel level = s.overworld();
			int cells = 0, solid = 0, different = 0;
			Vector3i plot = new Vector3i();

			for (int z = 0; z <= 60; z += 3) {
				for (int u = r - 6; u <= r + 2; u++) {
					int[] b = bodyCell(CubeFace.POS_Y, CubeFace.POS_X, u, u, z);
					home.faceTransform(CubeFace.POS_Y).bodyCellToPlot(b[0], b[1], b[2], plot);
					BlockPos owner = new BlockPos(plot.x, plot.y, plot.z);
					List<Seams.Copy> copies = Seams.copiesOf(owner.getX(), owner.getY(), owner.getZ());

					if (copies.size() != 1 || copies.getFirst().owner()) {
						different += 1000;
						continue;
					}

					BlockState there = level.getBlockState(copies.getFirst().pos());
					BlockState expected = SharedCells.turned(level.getBlockState(owner), copies.getFirst().rotation());
					cells++;
					solid += expected.isAir() ? 0 : 1;
					different += there.equals(expected) ? 0 : 1;
				}
			}

			return new int[] {cells, solid, different};
		});
		OuterCraft.LOGGER.info("Cells on the edge between {}'s top and east faces: {} looked at, {} solid, {} not the same in both maps", home.name(), counts[0], counts[1], counts[2]);
		check(counts[0] > 100 && counts[1] > 40 && counts[2] == 0, "cells on the boundary should be kept, the same, in both faces' maps: " + Arrays.toString(counts));

		// Kept in step as they change, from either side.
		Object[] steps = server.computeOnServer(s -> {
			ServerLevel level = s.overworld();
			Vector3i plot = new Vector3i();
			int[] b = bodyCell(CubeFace.POS_Y, CubeFace.POS_X, r, r, 20);
			home.faceTransform(CubeFace.POS_Y).bodyCellToPlot(b[0], b[1], b[2], plot);
			BlockPos owner = new BlockPos(plot.x, plot.y, plot.z);
			var copy = Seams.copiesOf(owner.getX(), owner.getY(), owner.getZ()).getFirst();
			BlockState log = Blocks.OAK_LOG.defaultBlockState();
			level.setBlock(owner, log, Block.UPDATE_ALL);
			BlockState logThere = level.getBlockState(copy.pos());
			level.setBlock(copy.pos(), Blocks.STONE.defaultBlockState(), Block.UPDATE_ALL);
			BlockState stoneHere = level.getBlockState(owner);
			BlockState copyAfter = level.getBlockState(copy.pos());
			level.setBlock(owner, Blocks.AIR.defaultBlockState(), Block.UPDATE_ALL);
			BlockState airThere = level.getBlockState(copy.pos());
			return new Object[] {logThere, SharedCells.turned(log, copy.rotation()), stoneHere, airThere, copyAfter};
		});
		OuterCraft.LOGGER.info("A log set in the owner's map: {} in the other's (expected {}); stone set there: {} in the owner's, {} there after; cleared: {} there", steps[0], steps[1], steps[2], steps[4], steps[3]);
		check(steps[0].equals(steps[1]), "a log set on the boundary should appear in the other map, turned: " + steps[0] + " vs " + steps[1]);
		check(((BlockState) steps[0]).getValue(RotatedPillarBlock.AXIS) != Direction.Axis.Y,
				"the top face's upright log should lie along another axis in the east face's map: " + steps[0]);
		check(((BlockState) steps[2]).is(Blocks.OAK_LOG), "stone set in a copy should leave the owner's log: " + steps[2]);
		check(steps[4].equals(steps[1]), "a copy changed should be put back as its owner's: " + steps[4]);
		check(((BlockState) steps[3]).isAir(), "a block cleared in the owner's map should be cleared in the other's: " + steps[3]);

		// A torch set from the east face on the ground right at the edge stands on the copy of that ground: before, the east face's map had nothing there.
		BlockState torch = server.computeOnServer(s -> {
			ServerLevel level = s.overworld();
			Vector3i plot = new Vector3i();
			int[] b = bodyCell(CubeFace.POS_Y, CubeFace.POS_X, r - 1, r - 1, 26);
			home.faceTransform(CubeFace.POS_X).bodyCellToPlot(b[0], b[1], b[2], plot);
			BlockPos onIt = new BlockPos(plot.x, plot.y + 1, plot.z);
			level.setBlock(onIt, Blocks.TORCH.defaultBlockState(), Block.UPDATE_ALL);
			// Something changing beside it makes the game ask whether it can still stand there.
			level.setBlock(onIt.above(), Blocks.STONE.defaultBlockState(), Block.UPDATE_ALL);
			level.setBlock(onIt.above(), Blocks.AIR.defaultBlockState(), Block.UPDATE_ALL);
			BlockState there = level.getBlockState(onIt);
			level.setBlock(onIt, Blocks.AIR.defaultBlockState(), Block.UPDATE_ALL);
			return there;
		});
		OuterCraft.LOGGER.info("A torch set on the edge's ground from the east face: {}", torch);
		check(torch.is(Blocks.TORCH), "a torch set from the east face on the ground at the edge should stand: " + torch);
	}

	/** The light of a lamp by an edge goes on over it, from either side, and goes out there too as the lamp is taken away. */
	static void checkLightOverAnEdge(ClientGameTestContext context, TestServerContext server, BodySpec home) {
		int r = home.halfWidth();
		CubeFace[] sides = {CubeFace.POS_Y, CubeFace.POS_X};
		// (Someone by the edge has the ground on both sides of it.)
		BlockPos by = cellAt(home, CubeFace.POS_Y, r, r - 10, 30);
		teleport(server, by.getX() + 0.5, by.getY() + 3, by.getZ() + 0.5, -90, 30);
		context.waitFor(mc -> mc.level.getChunkSource().getChunkNow(cellAt(home, CubeFace.POS_X, r, r - 1, 30).getX() >> 4, cellAt(home, CubeFace.POS_X, r, r - 1, 30).getZ() >> 4) != null);
		context.waitTicks(20);

		for (int side = 0; side < 2; side++) {
			// Over the ground of the one, four blocks from the edge; and over that of the other, two from it, and right at it.
			BlockPos lamp = cellAt(home, sides[side], r, r - 5, 30), beyond = cellAt(home, sides[1 - side], r, r - 3, 30), rim = cellAt(home, sides[1 - side], r, r - 1, 30);
			int[] light = new int[6];

			for (int step = 0; step < 3; step++) {
				if (step > 0) {
					BlockState state = step == 1 ? Blocks.GLOWSTONE.defaultBlockState() : Blocks.AIR.defaultBlockState();
					server.runOnServer(s -> s.overworld().setBlock(lamp, state, Block.UPDATE_ALL));
					context.waitTicks(20);
				}

				light[step * 2] = server.computeOnServer(s -> s.overworld().getBrightness(LightLayer.BLOCK, beyond));
				light[step * 2 + 1] = context.computeOnClient(mc -> mc.level.getBrightness(LightLayer.BLOCK, rim));
			}

			OuterCraft.LOGGER.info("A lamp 4 blocks from an edge, over {}: light beyond it before, with the lamp and after: {}", sides[side], Arrays.toString(light));
			// (15 at the lamp, and one less with every block; the cell on the edge is one block, in both maps.)
			check(light[0] == 0 && light[1] == 0 && light[2] == 7 && light[3] == 9, "a lamp's light should go on over the edge: " + Arrays.toString(light));
			check(light[4] == 0 && light[5] == 0, "a lamp's light should go out over the edge as well: " + Arrays.toString(light));
		}
	}

	/** Where in a face's map the cell is that is so far up from the body's middle, and so far toward the edge between the top and the east face. */
	private static BlockPos cellAt(BodySpec body, CubeFace face, int up, int toEdge, int along) {
		int[] b = bodyCell(face, face == CubeFace.POS_Y ? CubeFace.POS_X : CubeFace.POS_Y, up, toEdge, along);
		Vector3i plot = body.faceTransform(face).bodyCellToPlot(b[0], b[1], b[2], new Vector3i());
		return new BlockPos(plot.x, plot.y, plot.z);
	}

	/** The ground offset of the column of {@code face} that holds the given body cell. */
	static int columnGround(PlanetTerrain terrain, CubeFace face, Vector3i cell) {
		Vector3i local = face.bodyToLocal().applyCell(cell.x, cell.y, cell.z, new Vector3i());
		return terrain.groundOffset(face, local.x, local.z);
	}

	/**
	 * Whether a walk straight over an edge spot, from {@code from} blocks short of the edge on the top
	 * face, over the hill's corner and down the side face, never has a step up of more than a block.
	 */
	static boolean walkable(PlanetTerrain terrain, EdgeSpot spot, int from) {
		int r = terrain.body().halfWidth(), last = Integer.MIN_VALUE;

		for (int out = r - from; out <= r + terrain.maxRise(); out++) {
			int g = columnGround(terrain, CubeFace.POS_Y, spot.cell(r, out, spot.t()));

			if (g != PlanetTerrain.NO_GROUND) {
				if (last != Integer.MIN_VALUE && g - last > 1) {
					return false;
				}

				last = g;
			}
		}

		last = Integer.MIN_VALUE;

		for (int up = r + terrain.maxRise(); up >= r - from; up--) {
			int g = columnGround(terrain, spot.side(), spot.cell(up, r, spot.t()));

			if (g != PlanetTerrain.NO_GROUND) {
				if (last != Integer.MIN_VALUE && g - last > 1) {
					return false;
				}

				last = g;
			}
		}

		return true;
	}

	/**
	 * The highest ground on that walk, as the faces' columns hold it. Near an edge a column's cells
	 * lean outward, so the corner a walker crosses can be lower than the ground's height in the edge's
	 * own direction where the ground climbs toward the edge.
	 */
	static int pathTop(PlanetTerrain terrain, EdgeSpot spot, int from) {
		int r = terrain.body().halfWidth(), top = Integer.MIN_VALUE;

		for (int out = r - from; out <= r + terrain.maxRise(); out++) {
			top = Math.max(top, columnGround(terrain, CubeFace.POS_Y, spot.cell(r, out, spot.t())));
		}

		for (int up = r + terrain.maxRise(); up >= r - from; up--) {
			top = Math.max(top, columnGround(terrain, spot.side(), spot.cell(up, r, spot.t())));
		}

		return top;
	}

	/**
	 * 6c.3: the ground is measured from the planet's center, so hills and lakes run on over cube edges
	 * as locally bigger and smaller cubes. Around a hill on an edge of Cradle's top face, every block
	 * is ground, water or air just as the ground's math says, in whichever face's map holds it; then
	 * the player walks over the hill's corner from the top face onto the side, with no gap underfoot
	 * and no flipping back and forth, and the server agrees. Screenshots of the hill and of a lake
	 * running over an edge.
	 */
	static void checkGroundOverEdges(ClientGameTestContext context, TestServerContext server, TestServerConnection connection, BodySpec home) {
		PlanetTerrain terrain = PlanetTerrain.of(home);
		int r = home.halfWidth();
		EdgeSpot hill = null, lake = null;

		// Along all four edges of the top face, away from the corners and from the stretch the edge checks flatten.
		for (CubeFace side : new CubeFace[] {CubeFace.POS_X, CubeFace.NEG_X, CubeFace.POS_Z, CubeFace.NEG_Z}) {
			for (int t = -r + 40; t <= r - 40; t++) {
				if (side == CubeFace.POS_X && t >= -30 && t <= 90) {
					continue;
				}

				EdgeSpot spot = EdgeSpot.of(terrain, side, t);

				// A hill, not a mountain: a few seconds' walk up.
				if (spot.height() >= 6 && spot.height() <= 16 && (hill == null || spot.height() > hill.height()) && walkable(terrain, spot, 6)) {
					hill = spot;
				}

				if (lake == null || spot.height() < lake.height()) {
					lake = spot;
				}
			}
		}

		check(hill != null, "no hill of 6 to 16 blocks on any edge of Cradle's top face that can be walked over");
		EdgeSpot spot = hill;
		CubeFace side = spot.side();
		Frame topFrame = home.frame(CubeFace.POS_Y), sideFrame = home.frame(side);
		OuterCraft.LOGGER.info("A hill {} blocks high on the edge between the top and {} faces, {} along it; the lowest place on those edges is {} blocks", spot.height(),
				side.friendlyName(), spot.t(), lake.height());

		// The blocks around the hill's corner, in whichever map holds each, are what the ground's math says.
		String wrong = server.computeOnServer(s -> {
			ServerLevel level = s.overworld();
			Vector3i plot = new Vector3i();
			int cells = 0, bad = 0;
			String first = "";

			for (int up = r - 6; up <= r + spot.height() + 3; up++) {
				for (int out = r - 6; out <= r + spot.height() + 3; out++) {
					for (int at = spot.t() - 2; at <= spot.t() + 2; at++) {
						Vector3i b = spot.cell(up, out, at);
						home.faceTransform(CubeFace.ownerOfCell(b.x, b.y, b.z)).bodyCellToPlot(b.x, b.y, b.z, plot);
						BlockState state = level.getBlockState(new BlockPos(plot.x, plot.y, plot.z));
						boolean ground = terrain.isGround(b.x, b.y, b.z), water = terrain.isWater(b.x, b.y, b.z);
						boolean earth = state.is(BlockTags.DIRT) || state.is(BlockTags.BASE_STONE_OVERWORLD)
								|| state.is(BlockTags.SAND) || state.is(Blocks.GRAVEL);
						// (Ground may hold a cave, or a spring the game put there.)
						boolean ok = ground ? !state.is(Blocks.AIR)
								: water ? state.getFluidState().is(FluidTags.WATER) || state.is(Blocks.ICE) : !earth;
						cells++;

						if (!ok) {
							bad++;

							if (first.isEmpty()) {
								first = " (first at " + b.x + " " + b.y + " " + b.z + ": " + state + ", should be " + (ground ? "ground" : water ? "water" : "empty") + ")";
							}
						}
					}
				}
			}

			OuterCraft.LOGGER.info("Around the hill at the edge: {} cells, {} not as the ground says{}", cells, bad, first);
			return bad == 0 ? "" : bad + " of " + cells + first;
		});
		check(wrong.isEmpty(), "blocks around the hill at the edge are not as the ground says: " + wrong);

		// A clear way over it: trees and anything else standing there taken away, cave mouths filled.
		server.runOnServer(s -> {
			ServerLevel level = s.overworld();
			Vector3i plot = new Vector3i();

			for (int up = r - 12; up <= r + terrain.maxRise() + 12; up++) {
				for (int out = r - 12; out <= r + terrain.maxRise() + 12; out++) {
					for (int at = spot.t() - 1; at <= spot.t() + 1; at++) {
						Vector3i b = spot.cell(up, out, at);
						home.faceTransform(CubeFace.ownerOfCell(b.x, b.y, b.z)).bodyCellToPlot(b.x, b.y, b.z, plot);
						BlockPos pos = new BlockPos(plot.x, plot.y, plot.z);
						BlockState state = level.getBlockState(pos);

						if (terrain.isGround(b.x, b.y, b.z)) {
							if (state.isAir() || !state.getFluidState().isEmpty()) {
								level.setBlock(pos, Blocks.STONE.defaultBlockState(), Block.UPDATE_CLIENTS | Block.UPDATE_KNOWN_SHAPE);
							}
						} else if (!terrain.isWater(b.x, b.y, b.z) && !state.isAir()) {
							level.setBlock(pos, Blocks.AIR.defaultBlockState(), Block.UPDATE_CLIENTS | Block.UPDATE_KNOWN_SHAPE);
						}
					}
				}
			}
		});

		// Stand on the top face six blocks short of the edge, facing it, in survival (holding jump in
		// creative would switch flying on).
		int startGround = columnGround(terrain, CubeFace.POS_Y, spot.cell(r, r - 6, spot.t()));
		Vector3d start = topFrame.transform().bodyToPlot(spot.point(r + startGround, r - 5.5, spot.t() + 0.5), new Vector3d());
		Vector3d toward = topFrame.transform().directionToPlot(new Vector3d(side.normalX(), side.normalY(), side.normalZ()), new Vector3d());
		command(server, "gamemode survival @p");
		teleport(server, start.x, start.y + 0.05, start.z, Handoff.yawOf(toward), 15);
		settle(context, connection);
		context.waitFor(mc -> mc.player.onGround(), 100);
		context.takeScreenshot("phase6c3-walking-over-a-hill-at-an-edge");

		context.getInput().holdKey(options -> options.keyUp);
		context.getInput().holdKey(options -> options.keyJump);
		int crossings = 0, onSide = 0;
		boolean wasOnSide = false;
		double highest = Double.NEGATIVE_INFINITY, worst = 0;
		// How the view leans over the edge: most before crossing, at the crossing, and the most it turned in a tick.
		double leanAtCrossing = -1, leanSteepest = 0;
		StringBuilder trace = new StringBuilder();

		for (int tick = 0; tick < 200 && onSide < 30; tick++) {
			context.waitTick();
			boolean nowOnSide = context.computeOnClient(mc -> isIn(mc.player.getX(), mc.player.getY(), mc.player.getZ(), sideFrame));

			if (nowOnSide != wasOnSide) {
				crossings++;
				wasOnSide = nowOnSide;
			}

			onSide = nowOnSide ? onSide + 1 : 0;
			Frame frame = nowOnSide ? sideFrame : topFrame;
			double[] state = context.computeOnClient(mc -> {
				Vector3d p = frame.transform().plotToBody(new Vector3d(mc.player.getX(), mc.player.getY(), mc.player.getZ()), new Vector3d());
				double height = CubeFace.height(p.x, p.y, p.z), k = r / height;
				// How far the feet are from the top of the ground in their direction from the center.
				double off = height - (r + terrain.heightAt(p.x * k, p.y * k, p.z * k));
				return new double[] {height, off, mc.player.onGround() ? 1 : 0};
			});
			highest = Math.max(highest, state[0]);

			if (state[2] > 0) {
				worst = Math.max(worst, Math.abs(state[1]));
			}

			// The camera's up, physically (with the player's own pitch): how far it is from the top face's up.
			double leanNow = context.computeOnClient(mc -> {
				Vector3f up = mc.gameRenderer.mainCamera().rotation().transform(new Vector3f(0, 1, 0));
				Vector3d body = frame.transform().directionToBody(new Vector3d(up.x, up.y, up.z), new Vector3d());
				return Math.toDegrees(Math.acos(Math.clamp(body.dot(CubeFace.POS_Y.normalX(), CubeFace.POS_Y.normalY(), CubeFace.POS_Y.normalZ()), -1, 1)));
			});

			if (leanAtCrossing < 0) {
				// The first look, kept: how far the view ever turns from it.
				leanAtCrossing = leanNow;
			}

			leanSteepest = Math.max(leanSteepest, Math.abs(leanNow - leanAtCrossing));

			if (tick % 10 == 0) {
				trace.append(String.format(Locale.ROOT, " | %s %.2f above, %+.2f from the ground%s", nowOnSide ? side.friendlyName() : "top", state[0] - r, state[1],
						state[2] > 0 ? " grounded" : ""));
			}
		}

		context.getInput().releaseKey(options -> options.keyJump);
		context.getInput().releaseKey(options -> options.keyUp);
		context.waitTicks(20);
		String after = context.computeOnClient(mc -> (isIn(mc.player.getX(), mc.player.getY(), mc.player.getZ(), sideFrame) ? side.friendlyName() : "top") + (mc.player.onGround() ? " grounded" : " airborne")
				+ " at " + bodyPosition(mc, isIn(mc.player.getX(), mc.player.getY(), mc.player.getZ(), sideFrame) ? sideFrame : topFrame));
		OuterCraft.LOGGER.info("Walking over the hill at the edge: highest {} above the nominal surface (the hill is {}), {} crossings, feet at most {} from the ground's top; now {}{}",
				highest - r, spot.height(), crossings, worst, after, trace);
		int top = pathTop(terrain, spot, 6);
		check(highest >= r + top - 1, "the walk should go over the top of the hill (" + top + " up), got to " + (highest - r) + trace);
		check(crossings == 1, "the player should cross onto the " + side.friendlyName() + " face once, crossed " + crossings + " times" + trace);
		check(after.startsWith(side.friendlyName() + " grounded"), "after walking over the hill the player should stand on the " + side.friendlyName() + " face: " + after);
		check(worst <= 1.6, "standing on the ground, the feet should be on its top, but were " + worst + " off" + trace);
		// Walking over the edge the view does not turn at all (it is held as it was: PlayerOrientation.held). Facing
		// straight over, looking a little down, nothing is rolled sideways: past it the player is simply upright, looking the same way.
		boolean heldAfter = context.computeOnClient(mc -> PlayerOrientation.heldOverEdge());
		boolean uprightAfter = context.computeOnClient(mc -> PlayerOrientation.isUpright());
		OuterCraft.LOGGER.info("The view walking over the edge: turned at most {} degrees from how it started; still held after {}, upright {}", leanSteepest, heldAfter,
				uprightAfter);
		check(leanSteepest < 3, "walking over the edge the view should not turn: " + leanSteepest + " degrees");
		check(uprightAfter, "past the edge, having looked straight over it, the player should be upright again");
		checkServerAgrees(context, server, sideFrame, 2);
		command(server, "gamemode creative @p");
		server.runOnServer(OuterCraftClientGameTest::letPlayerHover);

		// The hill in profile, seen along the edge from a little above it.
		int h = spot.height();
		viewFrom(server, home, spot.point(r + h + 8, r + h + 8, spot.t() + 60.5), spot.point(r + h / 2.0, r + h / 2.0, spot.t() + 0.5));
		settle(context, connection);
		context.waitTicks(60);
		context.runOnClient(mc -> mc.gui.hud.getChat().clearMessages(false));
		context.takeScreenshot("phase6c3-a-hill-over-an-edge");

		// The lowest place on those edges: a lake there runs on over the edge too, if it is below the
		// water. Seen from above and outside the edge, so the water's surface turns the corner.
		if (lake.height() <= PlanetTerrain.SEA_LEVEL_OFFSET - 2) {
			viewFrom(server, home, lake.point(r + 16, r + 16, lake.t() + 24.5), lake.point(r - 2, r - 2, lake.t() + 0.5));
			settle(context, connection);
			context.waitTicks(60);
			context.runOnClient(mc -> mc.gui.hud.getChat().clearMessages(false));
			context.takeScreenshot("phase6c3-a-lake-over-an-edge");
		} else {
			OuterCraft.LOGGER.info("No lake on the edges of Cradle's top face this time (the lowest place is {} blocks)", lake.height());
		}
	}

	/**
	 * 6c.3 milestone 2: Cradle has continents, seas and mountain ranges. Its highest peak, found from
	 * the ground's math, is built in the world as a peak biome, at the height the math says and under
	 * the build limit. Screenshots of the range from beside it and of a coast from out at sea.
	 */
	static void checkLandforms(ClientGameTestContext context, TestServerContext server, TestServerConnection connection, BodySpec home) {
		PlanetTerrain terrain = PlanetTerrain.of(home);
		int r = home.halfWidth(), hills = home.terrainAmplitude();
		int[] peak = {Integer.MIN_VALUE, 0, 0, 0}; // height, face, x, z
		int[] coast = null; // face, x, z, toward the sea x, z

		for (CubeFace face : CubeFace.values()) {
			for (int x = -r + 12; x < r - 12; x += 3) {
				for (int z = -r + 12; z < r - 12; z += 3) {
					int g = terrain.groundOffset(face, x, z);

					if (g > peak[0]) {
						peak = new int[] {g, face.ordinal(), x, z};
					}

					// A beach well inside the face, open sea one way and land the other.
					if (coast == null && g >= 0 && g <= 2 && Math.max(Math.abs(x), Math.abs(z)) < r - 60) {
						for (int[] d : new int[][] {{1, 0}, {-1, 0}, {0, 1}, {0, -1}}) {
							if (terrain.groundOffset(face, x + 30 * d[0], z + 30 * d[1]) <= -8 && terrain.groundOffset(face, x - 30 * d[0], z - 30 * d[1]) >= 2) {
								coast = new int[] {face.ordinal(), x, z, d[0], d[1]};
								break;
							}
						}
					}
				}
			}
		}

		// The very top, near the best of the coarse search.
		CubeFace peakFace = CubeFace.values()[peak[1]];

		for (int x = peak[2] - 3; x <= peak[2] + 3; x++) {
			for (int z = peak[3] - 3; z <= peak[3] + 3; z++) {
				int g = terrain.groundOffset(peakFace, x, z);

				if (g > peak[0]) {
					peak = new int[] {g, peak[1], x, z};
				}
			}
		}

		int height = peak[0], peakX = peak[2], peakZ = peak[3];
		OuterCraft.LOGGER.info("Cradle's highest peak: {} blocks on its {} face at {}, {} (hills {}, highest allowed {})", height, peakFace.friendlyName(), peakX, peakZ, hills,
				terrain.maxRise());
		check(height >= 2 * hills, "Cradle's mountains should rise at least twice its hills' height, the highest is " + height);

		command(server, "gamemode creative @p");
		command(server, "execute as @p run oc tp cradle " + peakFace.friendlyName() + " " + peakX + " " + peakZ);
		settle(context, connection);
		String[] there = server.computeOnServer(s -> {
			ServerLevel level = s.overworld();
			FaceTransform map = home.faceTransform(peakFace);
			BlockPos top = new BlockPos(map.originX() + peakX, map.originY() + r + height - 1, map.originZ() + peakZ);
			int limit = map.originY() + (int) Math.floor(home.buildRadius());
			return new String[] {level.getBiome(top.above()).getRegisteredName(), String.valueOf(level.getBlockState(top).isSolid()), String.valueOf(!level.getBlockState(top.above()).isSolid() && (level.getBlockState(top.above(2)).isAir() || level.getBlockState(top.above(2)).is(BlockTags.LEAVES))),
					level.getBlockState(top).toString(), String.valueOf(top.getY()), String.valueOf(limit), level.getBlockState(top.above()) + " " + level.getBlockState(top.above(2)) + " " + level.getBlockState(top.above(3))};
		});
		OuterCraft.LOGGER.info("On the peak: biome {}, top block {} at y {} (solid {}, open above {}; above it {}), build limit y {}", there[0], there[3], there[4], there[1], there[2], there[6], there[5]);
		check(Set.of("minecraft:frozen_peaks", "minecraft:jagged_peaks", "minecraft:stony_peaks", "minecraft:snowy_slopes").contains(there[0]),
				"the highest peak should be a peak biome, not " + there[0]);
		// (Open above, but for a tree's crown hanging over it: the game's own azaleas grow from lush caves below, anywhere on Cradle.)
		check(there[1].equals("true") && there[2].equals("true"), "the peak's top should be solid ground at the height the ground's math says, open above: " + there[3] + " under " + there[6]);
		check(Integer.parseInt(there[4]) < Integer.parseInt(there[5]), "the peak should be under the build limit");

		// The range, from a little lower down and some way off, in whichever direction the ground falls away most.
		server.runOnServer(OuterCraftClientGameTest::letPlayerHover);
		double[] best = {Double.MAX_VALUE, 1, 0};

		for (int i = 0; i < 8; i++) {
			double angle = i * Math.PI / 4, dx = Math.cos(angle), dz = Math.sin(angle);
			int x = (int) Math.round(peakX + 90 * dx), z = (int) Math.round(peakZ + 90 * dz);

			if (Math.max(Math.abs(x), Math.abs(z)) < r - 4 && terrain.groundOffset(peakFace, x, z) < best[0]) {
				best = new double[] {terrain.groundOffset(peakFace, x, z), dx, dz};
			}
		}

		Vector3d from = peakFace.localToBody().apply(new Vector3d(peakX + 90 * best[1], r + height - 6, peakZ + 90 * best[2]), new Vector3d());
		Vector3d at = peakFace.localToBody().apply(new Vector3d(peakX + 0.5, r + height - 18, peakZ + 0.5), new Vector3d());
		viewFrom(server, home, from, at);
		settle(context, connection);
		command(server, "execute as @p at @s run oc time until noon");
		context.waitTicks(80);
		context.runOnClient(mc -> mc.gui.hud.getChat().clearMessages(false));
		context.takeScreenshot("phase6c3-a-mountain-range");

		// A coast, from out at sea a little above the water.
		check(coast != null, "Cradle should have a coast with open sea on one side and land on the other");
		CubeFace coastFace = CubeFace.values()[coast[0]];
		int[] c = coast;
		from = coastFace.localToBody().apply(new Vector3d(c[1] + 40 * c[3] + 0.5, r + 10, c[2] + 40 * c[4] + 0.5), new Vector3d());
		at = coastFace.localToBody().apply(new Vector3d(c[1] - 10 * c[3] + 0.5, r + 2, c[2] - 10 * c[4] + 0.5), new Vector3d());
		OuterCraft.LOGGER.info("A coast on Cradle's {} face at {}, {}, the sea toward {}, {}", coastFace.friendlyName(), c[1], c[2], c[3], c[4]);
		viewFrom(server, home, from, at);
		settle(context, connection);
		command(server, "execute as @p at @s run oc time until noon");
		context.waitTicks(80);
		context.runOnClient(mc -> mc.gui.hud.getChat().clearMessages(false));
		context.takeScreenshot("phase6c3-a-coast");
		String seaBlock = server.computeOnServer(s -> {
			FaceTransform map = home.faceTransform(coastFace);
			return s.overworld().getBlockState(new BlockPos(map.originX() + c[1] + 30 * c[3], map.originY() + r + PlanetTerrain.SEA_LEVEL_OFFSET - 1, map.originZ() + c[2] + 30 * c[4])).toString();
		});
		check(seaBlock.contains("water") || seaBlock.contains("ice"), "out from the coast should be sea, found " + seaBlock);
	}

	/**
	 * On the heaviest planet in the system, a jump must still clear one block, so a one-block step can be
	 * walked up by jumping.
	 */
	static void checkJumpingOnAHeavyPlanet(ClientGameTestContext context, TestServerContext server, TestServerConnection connection, Universe universe) {
		BodySpec heavy = universe.bodies().stream().filter(b -> b.kind() == BodySpec.Kind.PLANET)
				.max(Comparator.comparingDouble(BodyGravity::factor)).orElseThrow();
		double factor = BodyGravity.factor(heavy);
		int r = heavy.halfWidth(), floor = r + heavy.terrainAmplitude() + 4;
		FaceTransform top = heavy.faceTransform(CubeFace.POS_Y);
		server.runOnServer(s -> {
			ServerLevel level = s.overworld();
			Vector3i plot = new Vector3i();

			for (int bx = -4; bx <= 4; bx++) {
				for (int bz = -3; bz <= 3; bz++) {
					for (int by = floor; by <= floor + 6; by++) {
						boolean stone = by == floor || (by == floor + 1 && bx == 2);
						top.bodyCellToPlot(bx, by, bz, plot);
						level.setBlock(new BlockPos(plot.x, plot.y, plot.z), stone ? Blocks.STONE.defaultBlockState() : Blocks.AIR.defaultBlockState(), 2);
					}
				}
			}
		});
		command(server, "gamemode survival @p");
		Vector3d start = top.bodyToPlot(new Vector3d(-2.5, floor + 1, 0.5), new Vector3d());
		Vector3d toward = top.directionToPlot(new Vector3d(1, 0, 0), new Vector3d());
		teleport(server, start.x, start.y, start.z, Handoff.yawOf(toward), 0);
		settle(context, connection);
		context.waitFor(mc -> mc.player.onGround(), 60);

		// One standing jump: how high do the feet get?
		double ground = context.computeOnClient(mc -> mc.player.getY());
		context.getInput().holdKey(options -> options.keyJump);
		context.waitTicks(2);
		context.getInput().releaseKey(options -> options.keyJump);
		double peak = ground;

		for (int tick = 0; tick < 30; tick++) {
			context.waitTick();
			peak = Math.max(peak, context.computeOnClient(mc -> mc.player.getY()));
		}

		// Then walk into the step while jumping.
		context.getInput().holdKey(options -> options.keyUp);
		context.getInput().holdKey(options -> options.keyJump);
		context.waitTicks(40);
		context.getInput().releaseKey(options -> options.keyJump);
		context.getInput().releaseKey(options -> options.keyUp);
		context.waitTicks(20);
		double onStep = context.computeOnClient(mc -> mc.player.getY()) - ground;
		OuterCraft.LOGGER.info("On {} (gravity {}x) a jump lifts the feet {} blocks; after jumping at a one-block step the feet are {} up", heavy.name(), factor, peak - ground, onStep);
		check(peak - ground >= 1.03, "a jump on " + heavy.name() + " at " + factor + "x gravity should clear a block: " + (peak - ground));
		check(Math.abs(onStep - 1) < 0.01, "jumping at a one-block step on " + heavy.name() + " should get the player on top of it: " + onStep);
		command(server, "gamemode creative @p");
	}

	/** Where the client player's feet are, in the body's coordinates, as seen from a frame's map. */
	static String bodyPosition(Minecraft mc, Frame frame) {
		return frame.transform().plotToBody(new Vector3d(mc.player.getX(), mc.player.getY(), mc.player.getZ()), new Vector3d())
				.toString(NumberFormat.getInstance(Locale.ROOT));
	}

	/**
	 * Sticky frames (asked for on 2026-12-02): a tunnel ten blocks down on the top face, running toward its
	 * east edge and on past the boundary between the faces there (which leans out at 45 degrees, so is ten
	 * blocks short of the edge that far down). Walking along it, the player keeps the top face's gravity on
	 * its floor past the boundary: "down" does not turn underfoot, making the floor a wall.
	 */
	static void checkStickyFrames(ClientGameTestContext context, TestServerContext server, TestServerConnection connection, BodySpec home) {
		int r = home.halfWidth(), depth = 10, z = -40;
		Frame topFrame = home.frame(CubeFace.POS_Y);
		// The tunnel: three wide and three high, from 16 blocks short of the edge to the edge, with a stone floor,
		// each cell set in the map of the face that owns it.
		server.runOnServer(s -> {
			ServerLevel level = s.overworld();
			Vector3i plot = new Vector3i();

			for (int bx = r - 17; bx <= r; bx++) {
				for (int by = r - depth - 2; by <= r - depth + 3; by++) {
					for (int bz = z - 2; bz <= z + 2; bz++) {
						boolean floor = by == r - depth - 1 || by == r - depth - 2, inside = by >= r - depth && by <= r - depth + 2 && Math.abs(bz - z) <= 1 && bx >= r - 16;
						home.faceTransform(CubeFace.ownerOfCell(bx, by, bz)).bodyCellToPlot(bx, by, bz, plot);
						BlockPos pos = new BlockPos(plot.x, plot.y, plot.z);
						level.setBlock(pos, inside ? Blocks.AIR.defaultBlockState() : Blocks.STONE.defaultBlockState(), 3);
					}
				}
			}
		});
		Vector3d start = topFrame.transform().bodyToPlot(new Vector3d(r - 15.5, r - depth, z + 0.5), new Vector3d());
		Vector3d toward = topFrame.transform().directionToPlot(new Vector3d(1, 0, 0), new Vector3d());
		command(server, "gamemode survival @p");
		teleport(server, start.x, start.y + 0.05, start.z, lookYaw(toward), 10);
		settle(context, connection);
		context.waitFor(mc -> mc.player.onGround(), 100);
		int stuckBefore = context.computeOnClient(mc -> ClientHandoff.stuck);
		context.getInput().holdKey(options -> options.keyUp);
		double past = Double.NEGATIVE_INFINITY;
		boolean stayed = true, grounded = true;
		int tick = 0;

		for (; tick < 160 && past < 6; tick++) {
			context.waitTick();
			double[] now = context.computeOnClient(mc -> new double[] {isIn(mc.player.getX(), mc.player.getY(), mc.player.getZ(), topFrame) ? 1 : 0,
					Handoff.pastBoundary(topFrame, CubeFace.POS_X, mc.player.getX(), mc.player.getY(), mc.player.getZ()), mc.player.onGround() ? 1 : 0});
			stayed &= now[0] > 0;

			if (!stayed) {
				break;
			}

			past = now[1];

			if (past > 0) {
				grounded &= now[2] > 0;
			}
		}

		context.getInput().releaseKey(options -> options.keyUp);
		context.waitTicks(5);
		int stuck = context.computeOnClient(mc -> ClientHandoff.stuck) - stuckBefore;
		OuterCraft.LOGGER.info("Walking a tunnel ten blocks down across the boundary: still on the top face {}, {} blocks past the boundary after {} ticks, on the floor all the way {}; "
				+ "kept the top face's gravity {} ticks", stayed, past, tick, grounded, stuck);
		check(stayed && past >= 6, "walking the tunnel across the boundary, the player should keep the top face's gravity: on it " + stayed + ", " + past + " past it");
		check(grounded, "walking the tunnel across the boundary, the player should stay on its floor");
		check(stuck > 0, "keeping the gravity should have been the sticky frames' doing");
		checkServerAgrees(context, server, topFrame, 2);
		command(server, "gamemode creative @p");
		command(server, "execute as @p run oc tp cradle top");
		settle(context, connection);
	}

	/**
	 * Flying low over an edge (asked for on 2026-12-02; on 2026-12-07 with the roll by where the player is):
	 * the view does not pitch or turn at all, and the player flies on straight where they look; looking along
	 * the edge, only the view's roll turns, by where they are, as they go over it.
	 */
	static void checkFlyingOverAnEdge(ClientGameTestContext context, TestServerContext server, TestServerConnection connection, BodySpec home) {
		int r = home.halfWidth();
		Frame topFrame = home.frame(CubeFace.POS_Y), east = home.frame(CubeFace.POS_X);
		Vector3d start = topFrame.transform().bodyToPlot(new Vector3d(r - 12.5, r + 4, 30.5), new Vector3d());
		Vector3d way = topFrame.transform().directionToPlot(new Vector3d(1, 0, 0), new Vector3d());
		command(server, "gamemode creative @p");
		server.runOnServer(OuterCraftClientGameTest::letPlayerHover);
		teleport(server, start.x, start.y, start.z, lookYaw(way), 0);
		settle(context, connection);

		// The view's forward and up, and the way the player moves, physically (in the body's axes).
		Function<Minecraft, double[]> view = mc -> {
			Frame frame = Universe.layout().frameAt(mc.player.getX(), mc.player.getY(), mc.player.getZ());
			Quaternionf rotation = mc.gameRenderer.mainCamera().rotation();
			Vector3f forward = rotation.transform(new Vector3f(0, 0, -1)), up = rotation.transform(new Vector3f(0, 1, 0));
			Vector3d f = frame.transform().directionToBody(new Vector3d(forward.x, forward.y, forward.z), new Vector3d());
			Vector3d u = frame.transform().directionToBody(new Vector3d(up.x, up.y, up.z), new Vector3d());
			Vec3 v = mc.player.getDeltaMovement();
			Vector3d m = frame.transform().directionToBody(new Vector3d(v.x, v.y, v.z), new Vector3d());
			return new double[] {f.x, f.y, f.z, u.x, u.y, u.z, m.x, m.y, m.z, frame.id() == east.id() ? 1 : 0};
		};
		double[] first = context.computeOnClient(view::apply);
		double worstForward = 0, worstUp = 0, worstHeading = 0;
		int onEast = 0;
		context.getInput().holdKey(options -> options.keyUp);

		for (int tick = 0; tick < 120 && onEast < 20; tick++) {
			context.waitTick();
			double[] now = context.computeOnClient(view::apply);
			worstForward = Math.max(worstForward, angle(first, 0, now, 0));
			worstUp = Math.max(worstUp, angle(first, 3, now, 3));

			if (Math.sqrt(now[6] * now[6] + now[7] * now[7] + now[8] * now[8]) > 0.2) {
				worstHeading = Math.max(worstHeading, angle(first, 0, now, 6));
			}

			onEast = now[9] > 0 ? onEast + 1 : 0;
		}

		context.getInput().releaseKey(options -> options.keyUp);
		boolean held = context.computeOnClient(mc -> PlayerOrientation.heldOverEdge());
		OuterCraft.LOGGER.info("Flying over an edge: on the east face {} ticks; the view turned at most {} degrees (its up {}), moving at most {} off where it looks; held {}", onEast,
				worstForward, worstUp, worstHeading, held);
		check(onEast >= 20, "the player should fly on over the edge onto the east face");
		check(worstForward < 1.5 && worstUp < 1.5, "flying over an edge the view should not turn at all: " + worstForward + " and its up " + worstUp);
		check(worstHeading < 5, "flying over an edge the player should fly on straight where they look: " + worstHeading);
		check(held, "past the edge the view should still be held as it was");

		// Turning the view themselves, the player levels it.
		for (int tick = 0; tick < 60 && !context.computeOnClient(mc -> PlayerOrientation.isUpright()); tick++) {
			context.runOnClient(mc -> mc.player.setYRot(mc.player.getYRot() + 3));
			context.waitTick();
		}

		boolean leveled = context.computeOnClient(mc -> PlayerOrientation.isUpright());
		OuterCraft.LOGGER.info("Turning the held view: level again {}", leveled);
		check(leveled, "turning the view should level it again");

		// Flying sideways over the edge, looking along it: it stays looking where it looked, and its roll
		// follows where the player is over the 2 blocks round the edge (as fast as they go over it), level with
		// the east face once past.
		Vector3d along = topFrame.transform().directionToPlot(new Vector3d(0, 0, 1), new Vector3d());
		Vector3d facing = new Vector3d(-way.z, 0, way.x);
		teleport(server, start.x, start.y, start.z, lookYaw(facing), 0);
		settle(context, connection);
		double[] sideways = context.computeOnClient(view::apply);
		double worstAim = 0, worstStep = 0, crossedAt = -1;
		double[] last = sideways;
		int upright = -1;
		context.getInput().holdKey(options -> options.keyLeft);

		for (int tick = 0; tick < 160 && upright < 0; tick++) {
			context.waitTick();
			double[] now = context.computeOnClient(view::apply);
			worstAim = Math.max(worstAim, angle(sideways, 0, now, 0));
			worstStep = Math.max(worstStep, angle(last, 3, now, 3));
			last = now;

			if (now[9] > 0 && crossedAt < 0) {
				crossedAt = tick;
			}

			if (crossedAt >= 0 && context.computeOnClient(mc -> PlayerOrientation.isUpright())) {
				upright = tick;
			}
		}

		context.getInput().releaseKey(options -> options.keyLeft);
		double[] end = context.computeOnClient(view::apply);
		// Its up, physically, against the east face's up (the body's +x).
		double offLevel = Math.toDegrees(Math.acos(Math.clamp(end[3], -1, 1)));
		OuterCraft.LOGGER.info("Flying sideways over an edge looking along it (facing {}): crossed at tick {}, upright at {}; the aim moved at most {} degrees, the up at most {} in a tick; "
				+ "{} degrees off level after", along, crossedAt, upright, worstAim, worstStep, offLevel);
		check(crossedAt >= 0, "strafing, the player should fly over the edge onto the east face");
		check(upright >= 0 && upright - crossedAt <= 20, "past the edge the view should be level with the east face within a second, took " + (upright - crossedAt) + " ticks");
		check(worstAim < 2, "rolling, the view should keep looking where it looked: moved " + worstAim + " degrees");
		// (A quarter turn over some 3 ticks: 31 to 42 degrees in its biggest, more when a tick runs late; at once would be 90.)
		check(worstStep < 75, "the view should roll over the edge by where the player is, not at once: " + worstStep + " degrees in a tick");
		check(offLevel < 2, "rolled level, the view's up should be the east face's: " + offLevel + " degrees off");
		server.runOnServer(OuterCraftClientGameTest::stopFlying);
		context.waitFor(mc -> mc.player.onGround(), 200);
		server.runOnServer(OuterCraftClientGameTest::letPlayerHover);
	}
}
