package dev.outercraft.test;

import java.awt.image.BufferedImage;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.lang.management.ManagementFactory;
import java.lang.reflect.Field;
import java.math.BigDecimal;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashSet;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Properties;
import java.util.Set;
import java.util.UUID;
import java.util.regex.Pattern;
import java.util.stream.Collectors;

import javax.imageio.ImageIO;
import javax.management.ObjectName;

import org.joml.Quaternionf;
import org.joml.Vector3d;
import org.joml.Vector3i;

import com.mojang.authlib.GameProfile;

import net.fabricmc.fabric.api.client.gametest.v1.FabricClientGameTest;
import net.fabricmc.fabric.api.client.gametest.v1.context.ClientGameTestContext;
import net.fabricmc.fabric.api.client.gametest.v1.context.TestDedicatedServerConnection;
import net.fabricmc.fabric.api.client.gametest.v1.context.TestDedicatedServerContext;
import net.fabricmc.fabric.api.client.gametest.v1.context.TestServerConnection;
import net.fabricmc.fabric.api.client.gametest.v1.context.TestServerContext;
import net.fabricmc.fabric.api.client.gametest.v1.context.TestSingleplayerContext;
import net.fabricmc.fabric.api.entity.FakePlayer;
import net.fabricmc.fabric.api.networking.v1.PlayerLookup;
import net.fabricmc.fabric.mixin.client.gametest.ClientChunkCacheAccessor;
import net.fabricmc.fabric.mixin.client.gametest.ClientChunkCacheStorageAccessor;
import net.fabricmc.fabric.mixin.client.gametest.ClientLevelAccessor;
import net.fabricmc.loader.api.FabricLoader;
import net.minecraft.client.CloudStatus;
import net.minecraft.client.InactivityFpsLimit;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.screens.worldselection.WorldCreationUiState;
import net.minecraft.client.particle.Particle;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.Holder;
import net.minecraft.core.SectionPos;
import net.minecraft.core.component.DataComponents;
import net.minecraft.core.particles.BlockParticleOption;
import net.minecraft.core.particles.ParticleTypes;
import net.minecraft.core.registries.Registries;
import net.minecraft.network.chat.Component;
import net.minecraft.network.protocol.game.ClientboundPlayerInfoRemovePacket;
import net.minecraft.network.protocol.game.ClientboundPlayerInfoUpdatePacket;
import net.minecraft.network.protocol.game.ClientboundSetEntityMotionPacket;
import net.minecraft.resources.ResourceKey;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.tags.BlockTags;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.item.FallingBlockEntity;
import net.minecraft.world.item.DyeColor;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.component.Fireworks;
import net.minecraft.world.item.crafting.CraftingInput;
import net.minecraft.world.item.crafting.RecipeType;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.chunk.LevelChunk;
import net.minecraft.world.level.chunk.LevelChunkSection;
import net.minecraft.world.level.chunk.status.ChunkStatus;
import net.minecraft.world.level.levelgen.Heightmap;
import net.minecraft.world.level.levelgen.presets.WorldPreset;
import net.minecraft.world.level.storage.ServerLevelData;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.Vec3;

import dev.outercraft.OuterCraft;
import dev.outercraft.client.compat.sodium.FoldedSodium;
import dev.outercraft.client.render.AtmosphereSky;
import dev.outercraft.client.render.CloudShellRenderer;
import dev.outercraft.client.render.DistantBodies;
import dev.outercraft.client.render.FarChunks;
import dev.outercraft.client.render.FarGroundRenderer;
import dev.outercraft.client.render.ForeignFaceRenderer;
import dev.outercraft.client.render.seam.FoldedFaces;
import dev.outercraft.client.view.PlayerOrientation;
import dev.outercraft.client.view.PlayerTilts;
import dev.outercraft.debug.Costs;
import dev.outercraft.environment.CloudShell;
import dev.outercraft.environment.Eruptions;
import dev.outercraft.environment.Impacts;
import dev.outercraft.environment.NightSkip;
import dev.outercraft.handoff.Handoff;
import dev.outercraft.math.CubeFace;
import dev.outercraft.math.FaceTransform;
import dev.outercraft.players.Tilts;
import dev.outercraft.universe.BodySpec;
import dev.outercraft.universe.EndPortalCore;
import dev.outercraft.universe.Frame;
import dev.outercraft.universe.PlotLayout;
import dev.outercraft.universe.Seams;
import dev.outercraft.universe.SharedCells;
import dev.outercraft.universe.SystemGenerator;
import dev.outercraft.universe.Universe;
import dev.outercraft.universe.UniverseClock;
import dev.outercraft.universe.UniverseDimension;
import dev.outercraft.universe.WorldScale;
import dev.outercraft.worldgen.PlanetTerrain;
import dev.outercraft.worldgen.TerrainBuilder;
import dev.outercraft.worldgen.UniverseChunkGenerator;
import dev.outercraft.worldgen.VolcanoField;

/**
 * Tests that drive a real Minecraft client. Run with {@code gradlew runClientGameTest}; screenshots
 * are written to {@code build/run/clientGameTest/screenshots}.
 *
 * <p>These are how each phase's "you can see it working" claim gets checked without a human at the
 * keyboard: script the situation, check the real generated blocks, take screenshots, look at them.
 */
public class OuterCraftClientGameTest implements FabricClientGameTest {
	/**
	 * The test's sections, each of which can be run on its own:
	 * {@code gradlew runClientGameTest -Ptests=survival,fixes}. With no {@code -Ptests}, all of them.
	 * Starting the game and making the world (about a minute) happens either way.
	 */
	static final String[] SECTIONS = {"advancements", "faces", "edges", "digging", "round", "climb", "terrain", "space", "speed", "system", "belt", "pack", "day", "eclipses", "fixes", "survival", "planets", "performance", "moon", "impacts", "clouds", "settings", "types", "frozen", "giants", "moons", "terraform", "structures", "rooms", "aliens", "core", "far", "seaedges", "stations", "reach", "server", "caverns", "hot", "oceans", "sizes", "memory", "bigworld", "mods", "orbit", "lod", "galaxy", "systems", "interstellar", "nether", "galaxies", "ground", "worlds", "twins", "harsh", "lookpacks", "lookedges", "lookfar", "looklab"};

	/** Sections too slow for every run, or only for judging by eye ({@link LookChecks}): only when asked for by name. */
	static final Set<String> ONLY_WHEN_ASKED = Set.of("bigworld", "lookpacks", "lookedges", "lookfar", "looklab");

	/** Sections that make worlds of their own: with only these chosen, the first world is not made. */
	static final Set<String> OWN_WORLDS = Set.of("sizes", "bigworld", "ground", "worlds", "twins", "harsh", "lookpacks", "lookedges", "lookfar", "looklab");

	static final Set<String> CHOSEN = Arrays.stream(System.getProperty("outercraft.tests", "").split(","))
			.map(String::trim).filter(s -> !s.isEmpty()).collect(Collectors.toSet());

	/** Sections started so far, so how long each takes can be told from the log. */
	static final Set<String> STARTED = new HashSet<>();

	static boolean wanted(String section) {
		boolean wanted = CHOSEN.isEmpty() ? !ONLY_WHEN_ASKED.contains(section) : CHOSEN.contains(section);

		if (wanted && STARTED.add(section)) {
			OuterCraft.LOGGER.info("Test section {} starting", section);
		}

		return wanted;
	}

	@Override
	public void runTest(ClientGameTestContext context) {
		check(FabricLoader.getInstance().isModLoaded("outercraft"), "OuterCraft is not loaded in the test client");
		check(Arrays.asList(SECTIONS).containsAll(CHOSEN), "unknown test section in " + CHOSEN + "; known: " + String.join(", ", SECTIONS));
		OuterCraft.LOGGER.info("Running test sections: {}", CHOSEN.isEmpty() ? "all" : CHOSEN);

		AdvancementChecks.withoutPopUps();
		context.runOnClient(mc -> {
			// Ten minutes without a key pressed, the game draws only ten frames a second; here it ticks once a frame, and the server
			// waits for it, so everything ran at half speed until a test next pressed one (found 2026-12-24: a quarter of the whole run did).
			mc.options.inactivityFpsLimit().set(InactivityFpsLimit.MINIMIZED);
			// The framework turns the game's clouds off, and OuterCraft's go with them.
			mc.options.cloudStatus().set(CloudStatus.FANCY);
		});

		// (Before the universe, so that the pack is loaded anew for both.)
		if (OtherModsChecks.loaded("iris") && wanted("mods")) {
			OtherModsChecks.checkPackInPlainWorld(context);
		}

		if (CHOSEN.isEmpty() || !OWN_WORLDS.containsAll(CHOSEN)) {
			inTheFirstWorld(context);
		}

		if (wanted("advancements")) {
			AdvancementChecks.checkPlainWorld(context);
		}

		// A second world, with a hothouse and an ocean world.
		if (wanted("hot") || wanted("oceans") || wanted("moons") || wanted("terraform") || wanted("structures")) {
			StructureChecks.checkHothouse(context);
		}

		if (wanted("sizes") || wanted("caverns")) {
			WorldSizeChecks.checkWorldSizes(context);
		}

		if (wanted("bigworld")) {
			WorldSizeChecks.checkBiggestWorld(context);
		}

		// Phase 8b: a world by the rules of Phase 8, its Cradle's ground in 3D.
		if (wanted("ground")) {
			GroundChecks.run(context);
		}

		// Phase 8e to 8g: worlds made by the generator, visited.
		if (wanted("worlds")) {
			WorldsChecks.run(context);
		}

		// Phase 9: twin planets.
		if (wanted("twins")) {
			TwinChecks.run(context);
		}

		// A world whose players begin on a harsh planet (2026-12-25).
		if (wanted("harsh")) {
			HarshStartChecks.run(context);
		}

		if (wanted("galaxies")) {
			GalaxiesChecks.checkReopened(context);
		}

		// Pictures and figures for judging by eye (2026-12-23).
		if (wanted("lookpacks")) {
			LookChecks.packs(context);
		}

		if (wanted("lookedges")) {
			LookChecks.edges(context);
		}

		if (wanted("lookfar")) {
			LookChecks.far(context);
		}

		if (wanted("looklab")) {
			LookLab.run(context);
		}

		if (wanted("server")) {
			checkOnDedicatedServer(context);
		}
	}

	/** The sections that share one world, by the original rules. */
	private static void inTheFirstWorld(ClientGameTestContext context) {
		try (TestSingleplayerContext world = context.worldBuilder().adjustSettings(OuterCraftClientGameTest::useUniverseWorldType).create()) {
			TestServerContext server = world.getServer();
			TestServerConnection connection = world.getConnection();

			// The world clock no longer sets the time of day in the universe (the star does), but sleeping
			// only skips the night with it running; it is switched on just for that check.
			command(server, "gamerule advance_time false");
			command(server, "execute as @p at @s run oc time until noon");
			connection.waitForChunksRender();
			server.runOnServer(OuterCraftClientGameTest::checkUniverse);
			// No natural meteors landing in the middle of other checks; the impacts section brings them on itself.
			server.runOnServer(s -> Impacts.rateForTests = 0);
			checkBodies(context, server, true);
			server.runOnServer(OuterCraftClientGameTest::letPlayerHover);
			Universe universe = server.computeOnServer(s -> UniverseDimension.universe(s.overworld()));
			OuterCraft.LOGGER.info("World size {}x: Cradle {} blocks across", universe.scale(), 2 * universe.home().halfWidth());
			check(universe.scale() == WorldScale.DEFAULT, "a new world should be " + WorldScale.DEFAULT + "x unless customized, is " + universe.scale());

			if (wanted("advancements")) {
				AdvancementChecks.run(context, server, connection);
			}

			if (wanted("faces")) {
				context.takeScreenshot("phase1-spawn");

				// Stand in the middle of each of the home planet's six faces, at its noon, so screenshots are
				// comparable from run to run.
				for (CubeFace face : CubeFace.values()) {
					command(server, "execute as @p run oc tp cradle " + face.friendlyName());
					command(server, "execute as @p at @s run oc time until noon");
					settle(context, connection);
					context.takeScreenshot("phase1-cradle-" + face.friendlyName());
				}
			}

			if (wanted("edges")) {
				flattenHomeEdge(server, universe.home());
				SeamChecks.checkSharedCells(context, server, universe.home());
				SeamChecks.checkNeighboringFaceChunksArrive(context, server, connection, universe.home());
				SeamChecks.checkDrawnStandingStill(context, server, connection, universe.home());
				SeamChecks.checkFartherAgainPastAnEdge(context, server, universe.home());
				SeamChecks.checkBuildingAcrossAnEdge(context, server, connection, universe.home());
				SeamChecks.checkPistonsAtAnEdge(context, server, connection, universe.home());
				SeamChecks.checkStepsOnAnEdge(context, server, connection, universe.home());
				command(server, "execute as @p run oc tp cradle top");
				SeamChecks.checkWalkingOverAnEdge(context, server, connection, universe.home());
				SeamChecks.checkWalkingKeysAtAnEdge(context, server, connection, universe.home());
				SeamChecks.checkBoatingOverAnEdge(context, server, connection, universe.home());
				SeamChecks.checkDiggingDownIntoAnEdge(context, server, connection, universe.home());
				SeamChecks.checkFlyingOverAnEdge(context, server, connection, universe.home());
				SeamChecks.checkStickyFrames(context, server, connection, universe.home());
				SeamChecks.checkDaylightOverAnEdge(context, server, connection, universe.home());
				SeamChecks.checkLightOverAnEdge(context, server, universe.home());
				TetherChecks.checkOverAnEdge(context, server, universe.home(), "cube");
			}

			if (wanted("digging")) {
				DigChecks.run(context, server, connection, universe);
			}

			// Phase 10: planets drawn as balls.
			if (wanted("round")) {
				RoundChecks.run(context, server, connection, universe);
			}

			if (wanted("climb")) {
				flattenHomeEdge(server, universe.home());
				SeamChecks.checkClimbingOverAnEdge(context, server, connection, universe.home());
				SeamChecks.checkJumpingOnAHeavyPlanet(context, server, connection, universe);
			}

			if (wanted("terrain")) {
				SeamChecks.checkGroundOverEdges(context, server, connection, universe.home());
				SeamChecks.checkLandforms(context, server, connection, universe.home());
			}

			if (wanted("orbit")) {
				checkGroundFromOrbit(context, server, universe.home(), "phase6m-ground-from-orbit");
				command(server, "execute as @p run oc tp cradle top");
				settle(context, connection);
			}

			if (wanted("space")) {
				SpaceChecks.checkSpaceFlight(context, server);
				server.runOnServer(OuterCraftClientGameTest::letPlayerHover);
				SpaceChecks.checkBodiesAreVisibleFromSpace(context, server, connection);
			}

			if (wanted("speed")) {
				SpaceChecks.checkNoTopSpeedInSpace(context, server, connection, universe);
			}

			if (wanted("system")) {
				SpaceChecks.checkTheSolarSystem(context, server, connection);
			}

			if (wanted("belt")) {
				SpaceChecks.checkAsteroidCluster(context, server, connection, universe);
			}

			if (wanted("pack")) {
				PackChecks.checkThrusterPack(context, server, connection, universe);
				PackChecks.checkClingingToRock(context, server, connection, universe);
				PackChecks.checkPackLift(context, server, connection);
			}

			if (wanted("day")) {
				DayChecks.checkDayAndNight(context, server, connection);
				DayChecks.checkApi(context, server, connection);
			}

			if (wanted("eclipses")) {
				DayChecks.checkEclipses(context, server, connection);
			}

			if (wanted("fixes")) {
				SurvivalChecks.checkQuickFixes(context, server, connection);
			}

			if (wanted("survival")) {
				SurvivalChecks.checkSurvivingSpace(context, server, connection);
				SurvivalChecks.checkRecipeBookPicksTheLevel(server);
				SurvivalChecks.checkRecipeBookRefuels(server);
			}

			if (wanted("planets")) {
				PlanetChecks.checkLivingPlanets(context, server, connection);
			}

			if (wanted("performance")) {
				PerformanceChecks.measurePerformance(context, server, connection);
			}

			if (wanted("memory")) {
				PerformanceChecks.checkMemoryAfterTraveling(context, server, connection, universe);
			}

			if (wanted("moon")) {
				// Look straight down on a whole face of the small moon: it should be a square island.
				// (Kept low so the ground is inside the fog-free part of the default render distance.)
				BodySpec moon = universe.byName("pebble").orElseThrow();
				FaceTransform moonEast = moon.faceTransform(CubeFace.POS_X);
				teleport(server, moonEast.originX() + 25.5, PlotLayout.SURFACE_Y + 40, moonEast.originZ() + 0.5, 0, 90);
				settle(context, connection);
				context.takeScreenshot("phase1-pebble-east-from-above");

				// Look at the moon's top face from the side, below ground level: the blocks this face owns
				// should form an upside-down pyramid pointing at the planet's center.
				FaceTransform moonTop = moon.faceTransform(CubeFace.POS_Y);
				teleport(server, moonTop.originX() + moon.halfWidth() + 60, PlotLayout.SURFACE_Y - 20, moonTop.originZ() + 0.5, 90, 0);
				settle(context, connection);
				context.takeScreenshot("phase1-pebble-top-from-the-side");

				MoonChecks.checkCraters(context, server, connection, moon);
			}

			if (wanted("impacts")) {
				MoonChecks.checkImpacts(context, server, connection, universe);
			}

			if (wanted("clouds")) {
				PlanetChecks.checkClouds(context, server, connection, universe);
			}

			if (wanted("settings")) {
				SettingsChecks.run(context, server, connection);
			}

			if (wanted("types")) {
				PlanetChecks.checkPlanetTypes(context, server, connection, universe);
			}

			if (wanted("frozen")) {
				PlanetChecks.checkFrozenDepths(context, server, connection, universe);
				PlanetChecks.checkBlizzardAndCold(context, server, connection, universe);
			}

			if (wanted("giants")) {
				MoonChecks.checkGasGiantRewards(context, server, connection, universe);
			}

			if (wanted("moons")) {
				MoonChecks.checkIcyMoon(context, server, connection, universe);
				MoonChecks.checkVolcanicMoon(context, server, connection, universe);
			}

			if (wanted("terraform")) {
				StructureChecks.checkTerraforming(context, server, connection, universe);
			}

			if (wanted("structures")) {
				StructureChecks.checkStructures(context, server, connection, universe);
				StructureChecks.checkDungeons(context, server, connection, universe);
			}

			if (wanted("rooms")) {
				StructureChecks.checkSealedRooms(context, server, connection, universe);
			}

			if (wanted("aliens")) {
				StructureChecks.checkAlienStructures(context, server, connection, universe);
			}

			if (wanted("core")) {
				PlanetChecks.checkHollowCore(context, server, connection, universe);
				PlanetChecks.checkEditableStructures(server, universe);
			}

			if (wanted("far")) {
				FarGroundChecks.checkFarGroundDetail(context, server, connection);
				FarGroundChecks.checkFarBuilds(context, server, connection, universe);
			}

			if (wanted("lod")) {
				FarGroundChecks.checkLodBorder(context, server, connection);
				FarGroundChecks.checkLeftOutNearAnEdge(context, server, connection);
			}

			if (wanted("seaedges")) {
				SeamChecks.checkSeaAtEdges(context, server, connection);
			}

			if (wanted("stations")) {
				SpaceChecks.checkStations(context, server, connection, universe);
			}

			if (wanted("reach")) {
				SpaceChecks.checkReachAcrossEdge(context, server, connection, universe);
			}

			if (wanted("mods")) {
				OtherModsChecks.run(context, server, connection, universe);
			}

			if (wanted("galaxy")) {
				InterstellarChecks.checkGalaxySky(context, server, connection, universe);
			}

			if (wanted("systems")) {
				InterstellarChecks.checkOtherSystems(context, server, connection, universe);
			}

			if (wanted("interstellar")) {
				InterstellarChecks.checkInterstellar(context, server, connection, universe);
			}

			if (wanted("nether")) {
				NetherChecks.checkNetherStructures(server);
				NetherChecks.checkNetherLayers(context, server);
			}

			if (wanted("galaxies")) {
				GalaxiesChecks.run(context, server, connection, universe);
			}

			AdvancementChecks.checkGiven(server, STARTED);
		}
	}

	/** Of the top face's corners {@code out} blocks out along both of its axes, the one nearest a pole (local x, z). */
	static int[] poleCorner(BodySpec body, int out) {
		int[] best = null;
		double highest = -1;

		for (int sx = -1; sx <= 1; sx += 2) {
			for (int sz = -1; sz <= 1; sz += 2) {
				Vector3d p = CubeFace.POS_Y.localToBody().apply(new Vector3d(sx * out + 0.5, body.halfWidth(), sz * out + 0.5), new Vector3d());
				double latitude = PlanetTerrain.latitude(p.x, p.y, p.z);

				if (latitude > highest) {
					highest = latitude;
					best = new int[] {sx * out, sz * out};
				}
			}
		}

		return best;
	}

	/** A world (at the default size) with a hothouse and an ocean world in it; the test's own world has neither. */
	static final long HOTHOUSE_SEED = 6;

	/**
	 * Whether a place along the home planet's top face's +x edge (by its z) is in the stretch the edges section
	 * flattens into a plain (see {@link #flattenHomeEdge}), with a margin, if it has.
	 */
	static boolean inFlattenedStretch(int z) {
		return homeEdgeFlattened && z >= -8 - 16 && z <= 70 + 16;
	}

	/** The deepest sea 30 short of the top face's +x edge, by its z (outside the stretch the edges section flattens, if it has). */
	static int deepestSeaAlongTheEdge(TestServerContext server, int half) {
		return server.computeOnServer(s -> {
			PlanetTerrain terrain = PlanetTerrain.of(Universe.layout().home());
			int best = 0, lowest = Integer.MAX_VALUE;

			for (int z = -half + 48; z <= half - 48; z++) {
				int ground = inFlattenedStretch(z) ? PlanetTerrain.NO_GROUND : terrain.groundOffset(CubeFace.POS_Y, half - 30, z);

				if (ground != PlanetTerrain.NO_GROUND && ground < lowest) {
					lowest = ground;
					best = z;
				}
			}

			return best;
		});
	}

	/**
	 * 6f milestone 3: playing on a dedicated server. The test starts one (in this process, so it shares
	 * the game's code with the client, unlike {@code gradlew runServerCheck}'s) and the client joins it
	 * over a real connection, so everything the client knows comes from the server's packets. It is told
	 * the universe; stands on Cradle; walks over an edge of Pebble; goes to space and back; and the
	 * far-builds and sealed-rooms checks run as on singleplayer (what they check on the client, it only
	 * knows from the server's packets).
	 */
	static void checkOnDedicatedServer(ClientGameTestContext context) {
		Properties properties = new Properties();
		properties.setProperty("view-distance", "10");
		properties.setProperty("spawn-protection", "0");

		try (TestDedicatedServerContext server = context.worldBuilder()
				.adjustSettings(OuterCraftClientGameTest::useUniverseWorldType).createServer(properties)) {
			command(server, "gamerule advance_time false");
			server.runOnServer(s -> Impacts.rateForTests = 0);
			Universe universe = server.computeOnServer(s -> UniverseDimension.universe(s.overworld()));

			try (TestDedicatedServerConnection connection = server.connect()) {
				connection.waitForChunksRender();
				boolean dedicated = server.computeOnServer(MinecraftServer::isDedicatedServer);
				boolean told = context.computeOnClient(mc -> DistantBodies.knowsUniverse());
				String home = context.computeOnClient(mc -> Universe.layout().home().name());
				OuterCraft.LOGGER.info("On a dedicated server ({}): the client was told the universe {}, home {}", dedicated, told, home);
				check(dedicated, "the server should be a dedicated one");
				check(told && home.equals(universe.home().name()), "the client should be told the server's universe");
				server.runOnServer(OuterCraftClientGameTest::letPlayerHover);

				// On Cradle's top face, on the ground.
				command(server, "gamemode creative @p");
				command(server, "execute as @p run oc tp cradle top");
				command(server, "execute as @p at @s run oc time until noon");
				settle(context, connection);
				Frame top = universe.home().frame(CubeFace.POS_Y);
				check(context.computeOnClient(mc -> isIn(mc.player.getX(), mc.player.getY(), mc.player.getZ(), top)), "the client should be on Cradle's top face");
				command(server, "execute as @p at @s run tp @s ~ ~30 ~ 30 25");
				settle(context, connection);
				context.runOnClient(mc -> mc.gui.hud.getChat().clearMessages(false));
				context.takeScreenshot("phase6f-dedicated-server-cradle");
				// The traffic each way, by packet (the performance pass, 2026-12-19; see Costs): standing still, then on the move.
				Costs.reset();
				context.waitTicks(200);
				OuterCraft.LOGGER.info("On a dedicated server, standing on Cradle for 10 s, the client's traffic:{}", Costs.traffic("client"));
				Costs.reset();

				// Over an edge of Pebble on foot: handed from one face's map to the next.
				BodySpec pebble = universe.body(1);
				FaceTransform pebbleTop = pebble.faceTransform(CubeFace.POS_Y);
				flattenEdge(server, pebble, CubeFace.POS_Y, CubeFace.POS_X, -4, 4);
				server.runOnServer(s -> {
					ServerPlayer player = s.getPlayerList().getPlayers().get(0);
					player.getAbilities().flying = false;
					player.onUpdateAbilities();
				});
				teleport(server, pebbleTop.originX() + pebble.halfWidth() - 3.5, PlotLayout.SURFACE_Y, pebbleTop.originZ() + 0.5, -90, 0);
				context.waitTicks(60);
				context.getInput().holdKey(options -> options.keyUp);
				context.waitFor(mc -> Universe.layout().geometry().faceAt(mc.player.getBlockX()) == CubeFace.POS_X, 200);
				context.waitTicks(20);
				context.getInput().releaseKey(options -> options.keyUp);
				CubeFace serverFace = server.computeOnServer(s -> Universe.layout().geometry().faceAt(s.getPlayerList().getPlayers().get(0).getBlockX()));
				OuterCraft.LOGGER.info("On a dedicated server: walked over Pebble's edge onto its {} face (the server says {})", CubeFace.POS_X.friendlyName(), serverFace);
				check(serverFace == CubeFace.POS_X, "the server should have the player on Pebble's east face too");
				RoundChecks.checkOnAServer(context, server, pebble);

				// To space and back.
				server.runOnServer(OuterCraftClientGameTest::letPlayerHover);
				command(server, "execute as @p run oc tp cradle space");
				context.waitFor(mc -> isIn(mc.player.getX(), mc.player.getY(), mc.player.getZ(), universe.home().spaceFrame()), 200);
				context.waitTicks(40);
				FaceTransform cradleSpace = universe.home().spaceTransform();
				context.runOnClient(mc -> {
					aim(mc, new Vec3(cradleSpace.originX() - mc.player.getX(), cradleSpace.originY() - mc.player.getY(), cradleSpace.originZ() - mc.player.getZ()));
					mc.gui.hud.getChat().clearMessages(false);
				});
				context.waitTicks(10);
				context.takeScreenshot("phase6f-dedicated-server-space");
				OuterCraft.LOGGER.info("On a dedicated server, over Pebble's edge on foot and out to Cradle's space, the client's traffic:{}", Costs.traffic("client"));
				command(server, "execute as @p run oc tp cradle top");
				context.waitFor(mc -> isIn(mc.player.getX(), mc.player.getY(), mc.player.getZ(), top), 200);
				settle(context, connection);

				// (Terraforming is not checked here: in this process the client shares the server's record of it.)
				FarGroundChecks.checkFarBuilds(context, server, connection, universe);
				StructureChecks.checkSealedRooms(context, server, connection, universe);
				checkPlayersApart(context, server, connection, universe);
				// Other galaxies on a dedicated server, with players in two of them at once (Phase 7f).
				GalaxiesChecks.checkTwoAtOnce(context, server, connection, universe);
				AdvancementChecks.checkGiven(server, Set.of("edges", "space", "rooms"));
			}
		}
	}

	/**
	 * 6f milestone 3: players apart, each seen rightly by the others. The test can drive only one client,
	 * so the others are stand-ins: players the server holds (with no client of their own), told to this
	 * client as any other player is. One stands on Cradle's east face just past the edge; one floats in
	 * the space above Cradle, turned on its side (its tilt told as a client tells its own); one stands on
	 * Cradle's top face. From the top face the client draws the first, across the edge, and the one in
	 * space overhead; from space, the one on the ground below; and it is told the floating one's tilt.
	 * Screenshot of the floating one, turned, from close by in space.
	 */
	static void checkPlayersApart(ClientGameTestContext context, TestServerContext server, TestServerConnection connection, Universe universe) {
		BodySpec cradle = universe.home();
		int r = cradle.halfWidth();
		FaceTransform top = cradle.faceTransform(CubeFace.POS_Y), east = cradle.faceTransform(CubeFace.POS_X);
		server.runOnServer(OuterCraftClientGameTest::letPlayerHover);
		command(server, "execute as @p run oc tp cradle top");
		command(server, "execute as @p at @s run oc time until noon");
		settle(context, connection);
		// The client hovering over the top face, a little in from its east edge.
		double hereX = top.originX() + r - 20.5, hereZ = top.originZ() + 0.5;
		int ground = server.computeOnServer(s -> groundAt(s, (int) Math.floor(hereX), (int) Math.floor(hereZ)));
		teleport(server, hereX, ground + 6, hereZ, -90, 0);
		settle(context, connection);

		// On the east face, just past the edge (in its own map: 8 blocks down from the edge, on its ground).
		Vector3i onEast = east.bodyCellToPlot(r + 4, r - 8, 0, new Vector3i());
		int eastGround = server.computeOnServer(s -> groundAt(s, onEast.x, onEast.z));
		int edgeWalker = server.computeOnServer(s -> standIn(s, "EdgeWalker", onEast.x + 0.5, eastGround, onEast.z + 0.5).getId());
		// In the space above Cradle, over the client, 60 blocks past the ceiling.
		Vector3d up = cradle.frame(CubeFace.POS_Y).plotToSpace(new Vector3d(hereX, top.originY() + r, hereZ), clientTime(context), new Vector3d()).normalize();
		Vector3d aloft = new Vector3d(up).mul(cradle.ceilingRadius() + 60);
		FaceTransform space = cradle.spaceTransform();
		int floater = server.computeOnServer(s -> {
			ServerPlayer player = standIn(s, "Floater", space.originX() + aloft.x, space.originY() + aloft.y, space.originZ() + aloft.z);
			// On its side: a quarter turn about its frame's x axis.
			Tilts.set(player, (float) Math.sin(Math.PI / 4), 0, 0, (float) Math.cos(Math.PI / 4));
			return player.getId();
		});
		context.waitTicks(60);
		String tracking = server.computeOnServer(s -> {
			ServerPlayer viewer = s.getPlayerList().getPlayers().get(0);
			Entity f = s.overworld().getEntity(floater);
			return f == null ? "the floater is not in the world" : "the floater at " + f.blockPosition() + " in " + Universe.layout().frameAt(f.getX(), f.getY(), f.getZ()) + ", tracked by "
					+ PlayerLookup.tracking(f).size() + " (the viewer " + PlayerLookup.tracking(f).contains(viewer)
					+ "), mapped distance " + (int) Seams.mapInto(s.overworld(), viewer.position(), f.getX(), f.getY(), f.getZ()).distanceTo(f.position());
		});
		OuterCraft.LOGGER.info("Players apart: {}", tracking);
		int[] seen = context.computeOnClient(mc -> new int[] {mc.level.getEntity(edgeWalker) != null ? 1 : 0, mc.level.getEntity(floater) != null ? 1 : 0,
				ForeignFaceRenderer.foreignPlayersDrawn});
		Quaternionf tilt = context.computeOnClient(mc -> PlayerTilts.other(floater));
		OuterCraft.LOGGER.info("Players apart, from Cradle's top face: the one on the east face sent {}, the one in space sent {}; {} drawn from other frames; the floater's tilt {}",
				seen[0] == 1, seen[1] == 1, seen[2], tilt);
		check(seen[0] == 1, "a player just over the edge should be sent to the client");
		check(seen[1] == 1, "a player in space overhead should be sent to the client");
		check(seen[2] >= 2, "both should be drawn, from their own frames: " + seen[2]);
		check(tilt != null && Math.abs(tilt.x - Math.sin(Math.PI / 4)) < 1e-4, "the client should be told the floater's tilt: " + tilt);
		context.runOnClient(mc -> mc.player.setXRot(10));
		context.waitTicks(5);
		context.takeScreenshot("phase6f-player-over-the-edge");

		// One on the top face below; the client goes up beside the floater in space.
		int lander = server.computeOnServer(s -> standIn(s, "Lander", hereX + 4, ground, hereZ).getId());
		Vector3d beside = new Vector3d(up).mul(cradle.ceilingRadius() + 60).add(4, 0, 0);
		launch(server, space.originX() + beside.x, space.originY() + beside.y, space.originZ() + beside.z, 0, 0, 0);
		server.runOnServer(OuterCraftClientGameTest::letPlayerHover);
		context.waitFor(mc -> isIn(mc.player.getX(), mc.player.getY(), mc.player.getZ(), cradle.spaceFrame()), 100);
		context.waitTicks(60);
		int[] fromSpace = context.computeOnClient(mc -> new int[] {mc.level.getEntity(lander) != null ? 1 : 0, ForeignFaceRenderer.foreignPlayersDrawn});
		OuterCraft.LOGGER.info("Players apart, from the space above Cradle: the one on the ground below sent {}; {} drawn from other frames", fromSpace[0] == 1, fromSpace[1]);
		check(fromSpace[0] == 1, "a player on the ground below should be sent to a client in space");
		check(fromSpace[1] >= 1, "the one on the ground should be drawn, from its face's map: " + fromSpace[1]);
		context.runOnClient(mc -> {
			Vector3d to = new Vector3d(-4, 0, 0);
			aim(mc, new Vec3(to.x, to.y, to.z));
			mc.gui.hud.getChat().clearMessages(false);
		});
		context.waitTicks(10);
		context.takeScreenshot("phase6f-player-floating-on-its-side");

		// Sleeping with others about: the client goes to bed in the dark on Cradle's bottom face while the
		// stand-in on its top face is in daylight (and the one in space can sleep nowhere); they do not
		// count as awake, so the night is skipped all the same. (The one on the east face goes first: it may
		// be in the dark there, and someone in the dark awake rightly keeps the night from being skipped.)
		server.runOnServer(s -> removeStandIn(s, "EdgeWalker"));
		command(server, "difficulty peaceful");
		command(server, "execute as @p run oc tp cradle bottom");
		settle(context, connection);
		server.runOnServer(s -> {
			ServerPlayer player = s.getPlayerList().getPlayers().get(0);
			player.getAbilities().flying = false;
			player.onUpdateAbilities();
		});
		context.waitTicks(20);
		BlockPos bed = DayChecks.placeBed(server);
		long skippedBefore = server.computeOnServer(s -> UniverseClock.skipped());
		command(server, "gamerule advance_time true");
		String slept = DayChecks.trySleeping(server, bed);
		check(slept.equals("asleep"), "the client should be able to sleep in the dark on Cradle's bottom face: " + slept);
		context.waitFor(mc -> mc.player.isSleeping(), 40);
		OuterCraft.LOGGER.info("Players apart: in bed; who could sleep: {}", (Object) server.computeOnServer(s -> s.overworld().players().stream()
				.map(p -> p.getName().getString() + (p.isSleeping() ? " asleep" : NightSkip.couldSleep(s.overworld(), p) ? " awake in the dark" : " not counted"))
				.toList().toString()));
		context.waitFor(mc -> !mc.player.isSleeping(), 400);
		command(server, "gamerule advance_time false");
		long skipped = server.computeOnServer(s -> UniverseClock.skipped()) - skippedBefore;
		OuterCraft.LOGGER.info("Players apart: slept on Cradle's bottom face with a player in daylight on its top and one in space; the system moved {} ticks forward", skipped);
		check(skipped > 0, "the night should be skipped though others are in daylight or in space");
		server.runOnServer(OuterCraftClientGameTest::letPlayerHover);

		server.runOnServer(s -> {
			for (String name : new String[] {"Floater", "Lander"}) {
				removeStandIn(s, name);
			}
		});
		command(server, "execute as @p run oc tp cradle top");
		settle(context, connection);
	}

	/** The first free cell over the ground of a column, its chunk made if need be (the level's own answer is the bottom of the world for a chunk not loaded). */
	static int groundAt(MinecraftServer s, int x, int z) {
		return s.overworld().getChunkAt(new BlockPos(x, 0, z)).getHeight(Heightmap.Types.MOTION_BLOCKING, x, z) + 1;
	}

	/** A player held by the server with no client of its own, told to every client as any player is, at a place. */
	static ServerPlayer standIn(MinecraftServer s, String name, double x, double y, double z) {
		ServerLevel level = s.overworld();
		GameProfile profile = new GameProfile(UUID.nameUUIDFromBytes(("outercraft-stand-in-" + name).getBytes()), name);
		FakePlayer player = FakePlayer.get(level, profile);
		player.setPos(x, y, z);
		// Its chunk loaded, as a real player's is round them (the game only sends things in loaded chunks).
		level.setChunkForced(SectionPos.blockToSectionCoord(x), SectionPos.blockToSectionCoord(z), true);
		s.getPlayerList().broadcastAll(ClientboundPlayerInfoUpdatePacket.createPlayerInitializing(List.of(player)));
		level.addNewPlayer(player);
		return player;
	}

	static void removeStandIn(MinecraftServer s, String name) {
		ServerLevel level = s.overworld();
		UUID id = UUID.nameUUIDFromBytes(("outercraft-stand-in-" + name).getBytes());

		if (level.getPlayerByUUID(id) instanceof ServerPlayer player) {
			level.removePlayerImmediately(player, Entity.RemovalReason.DISCARDED);
			level.setChunkForced(player.chunkPosition().x(), player.chunkPosition().z(), false);
		}

		s.getPlayerList().broadcastAll(new ClientboundPlayerInfoRemovePacket(List.of(id)));
	}

	/** A player using an item on a block's face, as a click does (the block first, then the item). */
	static void click(ServerPlayer player, ServerLevel level, Item item, BlockPos on, Direction face) {
		ItemStack stack = new ItemStack(item);
		player.setItemInHand(InteractionHand.MAIN_HAND, stack);
		Vec3 hit = Vec3.atCenterOf(on).add(face.getStepX() * 0.5, face.getStepY() * 0.5, face.getStepZ() * 0.5);
		player.gameMode.useItemOn(player, level, stack, InteractionHand.MAIN_HAND, new BlockHitResult(hit, face, on, false));
		player.setItemInHand(InteractionHand.MAIN_HAND, ItemStack.EMPTY);
	}

	/**
	 * Moves the game's clock on (never back) to {@code lead} ticks before something that happens every
	 * {@code period} ticks at {@code phase} next starts (a geyser's or volcano's eruption), and tells the
	 * client at once.
	 */
	static void startSoon(TestServerContext server, int period, int phase, int lead) {
		server.runOnServer(s -> {
			ServerLevel level = s.overworld();
			long time = level.getGameTime(), until = (period - Math.floorMod(time + phase, period)) % period;

			if (until < lead) {
				until += period;
			}

			((ServerLevelData) level.getLevelData()).setGameTime(time + until - lead);
			s.forceGameTimeSynchronization();
		});
		// The sun moves on with the clock; back to noon where the player is, for the screenshots.
		command(server, "execute as @p at @s run oc time until noon");
	}

	/** A body's biggest volcano, as built, and erupting (see {@link #checkVolcanicMoon}). */
	static void checkVolcano(ClientGameTestContext context, TestServerContext server, TestServerConnection connection, BodySpec body, boolean moon) {
		String name = body.name().toLowerCase(Locale.ROOT);
		PlanetTerrain terrain = PlanetTerrain.of(body);
		VolcanoField.Volcano v = terrain.volcanoes().volcanoes().get(0);
		FaceTransform face = body.faceTransform(v.face());
		// The crater's middle: up there a column leans out from the cone's foot (see Eruptions#mouth).
		double[] mouth = Eruptions.mouth(terrain, v);
		int r = body.halfWidth(), cx = face.originX() + (int) Math.floor(mouth[0]), cz = face.originZ() + (int) Math.floor(mouth[2]);
		int summit = face.originY() + r + (int) mouth[1], reach = (int) Math.ceil(v.radius());
		// Every column round the mouth, out to most of the crater, is no lower than it: the mouth is at the bottom of the crater, not on its side.
		int craterReach = Math.max(1, (int) (0.6 * v.crater()));
		int lowestRound = Integer.MAX_VALUE;

		for (int dx = -craterReach; dx <= craterReach; dx += Math.max(1, craterReach / 3)) {
			for (int dz = -craterReach; dz <= craterReach; dz += Math.max(1, craterReach / 3)) {
				int g = terrain.groundOffset(v.face(), (int) Math.floor(mouth[0]) + dx, (int) Math.floor(mouth[2]) + dz);
				int lava = terrain.lavaTop(v.face(), (int) Math.floor(mouth[0]) + dx, (int) Math.floor(mouth[2]) + dz, g);
				lowestRound = Math.min(lowestRound, lava == PlanetTerrain.NO_GROUND ? g : Math.max(g, lava));
			}
		}

		OuterCraft.LOGGER.info("{}'s biggest volcano: its foot's middle column {} {}, its mouth's {} {} at {} (lowest round it {})", body.name(), v.lx(), v.lz(), mouth[0], mouth[2],
				mouth[1], lowestRound);
		check(mouth[1] <= lowestRound + 1, body.name() + "'s volcano's mouth should be at the bottom of its crater: " + mouth[1] + " against " + lowestRound);
		double[] chamber = v.chamberCenter(r);
		Vector3d chamberAt = face.bodyToPlot(new Vector3d(chamber[0], chamber[1], chamber[2]), new Vector3d());

		int[] built = server.computeOnServer(s -> {
			ServerLevel level = s.overworld();
			int lava = 0, dark = 0, gold = 0, obsidian = 0, plains = 0, shades = 0, debris = 0, chamberLava = 0;

			for (int x = cx - 3 * reach; x <= cx + 3 * reach; x++) {
				for (int z = cz - 3 * reach; z <= cz + 3 * reach; z++) {
					// Only the face's own square; its chunks made first (the level's own height lookup takes unloaded ones as empty).
					if (Math.abs(x - face.originX()) >= r - 1 || Math.abs(z - face.originZ()) >= r - 1) {
						continue;
					}

					double out = Math.sqrt((x - cx) * (x - cx) + (z - cz) * (z - cz)) / v.radius();
					int top = level.getChunk(x >> 4, z >> 4).getHeight(Heightmap.Types.WORLD_SURFACE, x & 15, z & 15);

					if (out < 1) {
						for (int y = top; y > top - 4; y--) {
							BlockState state = level.getBlockState(new BlockPos(x, y, z));
							lava += state.is(Blocks.LAVA) ? 1 : 0;
							dark += state.is(Blocks.BASALT) || state.is(Blocks.BLACKSTONE) || state.is(Blocks.MAGMA_BLOCK) ? 1 : 0;
							gold += state.is(Blocks.GOLD_ORE) ? 1 : 0;
							obsidian += state.is(Blocks.OBSIDIAN) ? 1 : 0;
						}
					} else if (out > 1.6) {
						BlockState state = level.getBlockState(new BlockPos(x, top, z));
						plains++;
						shades += state.is(Blocks.SULFUR) || state.is(Blocks.DYED_TERRACOTTA.pick(DyeColor.YELLOW)) || state.is(Blocks.DYED_TERRACOTTA.pick(DyeColor.ORANGE)) || state.is(Blocks.DYED_TERRACOTTA.pick(DyeColor.WHITE))
								|| state.is(Blocks.DYED_TERRACOTTA.pick(DyeColor.RED)) || state.is(Blocks.RED_SAND) || state.is(Blocks.CALCITE) ? 1 : 0;
					}
				}
			}

			int c = (int) Math.ceil(v.chamber());

			for (BlockPos pos : BlockPos.betweenClosed(BlockPos.containing(chamberAt.x - c, chamberAt.y - c, chamberAt.z - c), BlockPos.containing(chamberAt.x + c, chamberAt.y + c,
					chamberAt.z + c))) {
				BlockState state = level.getBlockState(pos);
				debris += state.is(Blocks.ANCIENT_DEBRIS) ? 1 : 0;
				chamberLava += state.is(Blocks.LAVA) ? 1 : 0;
			}

			return new int[] {lava, dark, gold, obsidian, plains, shades, debris, chamberLava};
		});
		OuterCraft.LOGGER.info("{}'s biggest volcano ({} across, {} high, on its {} face, summit y {}): {} lava, {} dark rock, {} gold ore, {} obsidian at its top; {} of {} plains round it sulfur's shades; its chamber {} ancient debris, {} lava",
				body.name(), (int) (2 * v.radius()), (int) v.height(), v.face().friendlyName(), summit, built[0], built[1], built[2], built[3], built[5], built[4], built[6], built[7]);
		check(built[0] >= 4, body.name() + "'s biggest volcano should hold a lake of lava: " + Arrays.toString(built));
		check(built[1] > 0 && built[2] > 0 && built[3] > 0, body.name() + "'s biggest volcano should have dark flows, gold and obsidian: " + Arrays.toString(built));
		check(built[6] > 0 && built[7] > 0, body.name() + "'s biggest volcano should have a chamber of lava with ancient debris in its walls: " + Arrays.toString(built));

		if (moon) {
			check(built[5] > 0.5 * built[4], body.name() + "'s plains should be mostly sulfur's shades: " + Arrays.toString(built));
		}

		server.runOnServer(OuterCraftClientGameTest::letPlayerHover);
		command(server, "gamemode creative @p");
		command(server, "execute as @p at @s run oc time until noon");
		// From afar (from toward the middle of its face, so on the same face), then over its lake.
		double back = Math.min(moon ? 2.4 * v.radius() : 1.6 * v.radius(), Math.max(Math.abs(v.lx()), Math.abs(v.lz())) + r - 8), length = Math.max(1, Math.hypot(v.lx(), v.lz()));
		double ux = v.lx() / length, uz = v.lz() / length, viewX = cx + 0.5 - ux * back, viewZ = cz + 0.5 - uz * back;
		float yaw = (float) Math.toDegrees(Math.atan2(-ux, uz));
		teleport(server, viewX, summit + 6, viewZ, yaw, 12);
		settle(context, connection);
		context.runOnClient(mc -> mc.gui.hud.getChat().clearMessages(false));
		context.waitTicks(20);
		context.takeScreenshot("phase6c4m6-volcano-" + name);
		teleport(server, cx + 0.5 - ux * (v.crater() + 4), summit + 9, cz + 0.5 - uz * (v.crater() + 4), yaw, 55);
		settle(context, connection);
		context.waitTicks(10);
		context.takeScreenshot("phase6c4m6-volcano-lake-" + name);

		// Erupting, from afar.
		startSoon(server, v.period(), v.phase(), 20);
		teleport(server, viewX, summit + 6, viewZ, yaw, 8);
		context.waitTicks(100);
		boolean seen = context.computeOnClient(mc -> v.erupting(mc.level.getGameTime()));
		int bombs = server.computeOnServer(s -> s.overworld().getEntitiesOfClass(FallingBlockEntity.class,
				new AABB(cx - 4 * reach, summit - 40, cz - 4 * reach, cx + 4 * reach, summit + 120, cz + 4 * reach)).size());
		context.runOnClient(mc -> mc.gui.hud.getChat().clearMessages(false));
		context.takeScreenshot("phase6c4m6-volcano-erupting-" + name);
		OuterCraft.LOGGER.info("{}'s biggest volcano erupting: {} lava bombs in the air; the client sees it erupting {}", body.name(), bombs, seen);
		check(seen, "the client should see the volcano erupting at the moment the server does");
		check(bombs > 0, body.name() + "'s volcano should throw lava bombs as it erupts");
		context.waitTicks(Math.max(20, v.duration() - 100 + 120));
		command(server, "kill @e[type=minecraft:falling_block]");
	}

	/** Runs one of the JVM's diagnostic commands (as jcmd does), for profiling; returns what it says. */
	static String diagnose(String command, String... arguments) {
		try {
			Object said = ManagementFactory.getPlatformMBeanServer().invoke(new ObjectName("com.sun.management:type=DiagnosticCommand"),
					command, new Object[] {arguments}, new String[] {String[].class.getName()});
			return String.valueOf(said);
		} catch (Exception e) {
			OuterCraft.LOGGER.warn("Diagnostic command {} failed", command, e);
			return "";
		}
	}

	/** Chunks the server and the client hold, and the memory in use once garbage is collected. */
	static String memory(ClientGameTestContext context, TestServerContext server) {
		int client = context.computeOnClient(mc -> mc.level.getChunkSource().getLoadedChunksCount());
		return server.computeOnServer(s -> {
			System.gc();
			Runtime rt = Runtime.getRuntime();
			long nanos = TerrainBuilder.NANOS.sum(), chunks = Math.max(1, TerrainBuilder.CHUNKS.sum());
			return s.overworld().getChunkSource().getLoadedChunksCount() + " server chunks, " + client + " client chunks, "
					+ ((rt.totalMemory() - rt.freeMemory()) >> 20) + " MB in use; " + sections(s) + "; terrain " + TerrainBuilder.CHUNKS.sum()
					+ " chunks at " + String.format("%.2f", nanos / 1e6 / chunks) + " ms each";
		});
	}

	/**
	 * The sub-chunks of the server's chunks round the player, by how they are stored: only air, one block
	 * throughout (stored as one value), or block by block (with the megabytes their blocks take).
	 */
	static String sections(MinecraftServer s) {
		ServerPlayer player = s.getPlayerList().getPlayers().get(0);
		int view = s.getPlayerList().getViewDistance() + 2, cx = player.chunkPosition().x(), cz = player.chunkPosition().z();
		long air = 0, single = 0, packed = 0, bytes = 0;

		for (int x = cx - view; x <= cx + view; x++) {
			for (int z = cz - view; z <= cz + view; z++) {
				LevelChunk chunk = s.overworld().getChunkSource().getChunkNow(x, z);

				if (chunk == null) {
					continue;
				}

				for (LevelChunkSection section : chunk.getSections()) {
					int bits = section.getStates().bitsPerEntry();

					if (section.hasOnlyAir()) {
						air++;
					} else if (bits == 0) {
						single++;
					} else {
						packed++;
						bytes += 4096L * bits / 8;
					}
				}
			}
		}

		return String.format("sub-chunks: %d air, %d one block, %d block by block (%.0f MB)", air, single, packed, bytes / 1048576.0);
	}

	/** Lets the player fall (not flying) and waits until they stand on the ground, saying where they are if they do not. */
	static void waitToLand(ClientGameTestContext context, TestServerContext server, int ticks) {
		server.runOnServer(s -> {
			ServerPlayer player = s.getPlayerList().getPlayers().get(0);
			player.getAbilities().flying = false;
			player.onUpdateAbilities();
		});

		try {
			// (Or on a sea, on a world with no dry land.)
			context.waitFor(mc -> mc.player.onGround() || mc.player.isInWater(), ticks);
		} catch (AssertionError e) {
			String onServer = server.computeOnServer(s -> {
				ServerPlayer player = s.getPlayerList().getPlayers().get(0);
				BlockPos at = player.blockPosition();
				boolean loaded = s.overworld().getChunkSource().getChunkNow(at.getX() >> 4, at.getZ() >> 4) != null;
				return describe(player.getX(), player.getY(), player.getZ(), player.onGround()) + ", chunk " + (loaded ? "loaded, ground at y "
						+ s.overworld().getHeight(Heightmap.Types.MOTION_BLOCKING, at.getX(), at.getZ()) : "not loaded");
			});
			String onClient = context.computeOnClient(mc -> describe(mc.player.getX(), mc.player.getY(), mc.player.getZ(), mc.player.onGround())
					+ ", chunk " + (mc.level.getChunkSource().hasChunk(mc.player.getBlockX() >> 4, mc.player.getBlockZ() >> 4) ? "loaded" : "not loaded"));
			throw new AssertionError("the player should have landed: on the client " + onClient + "; on the server " + onServer, e);
		}
	}

	/**
	 * From Cradle's space, just above its ceiling over the top face: the server sends the real ground
	 * below (for what is on it), and its ground is drawn as the far ground all round, as from the ground
	 * (Phase 6m: no circle of real blocks below), with its clouds over it as from the ground.
	 */
	static void checkGroundFromOrbit(ClientGameTestContext context, TestServerContext server, BodySpec cradle, String screenshot) {
		FaceTransform top = cradle.faceTransform(CubeFace.POS_Y), space = cradle.spaceTransform();
		command(server, "execute as @p at @s run oc time until noon");
		context.waitTicks(5);
		Vector3d up = cradle.frame(CubeFace.POS_Y).plotToSpace(new Vector3d(top.originX() + 0.5, top.originY() + cradle.halfWidth(), top.originZ() + 0.5),
				clientTime(context), new Vector3d()).normalize();
		// (Space's axes into the space plot's map, which may be turned from them.)
		Vector3d from = space.bodyToPlot(new Vector3d(up).mul(cradle.ceilingRadius() + 40), new Vector3d());
		Vector3d down = space.directionToPlot(new Vector3d(up).negate(), new Vector3d());
		launch(server, from.x, from.y, from.z, 0, 0, 0);
		server.runOnServer(OuterCraftClientGameTest::letPlayerHover);
		context.waitFor(mc -> isIn(mc.player.getX(), mc.player.getY(), mc.player.getZ(), cradle.spaceFrame()), 100);
		context.waitTicks(20);
		context.runOnClient(mc -> {
			aim(mc, new Vec3(down.x, down.y, down.z));
			mc.gui.hud.getChat().clearMessages(false);
		});
		context.waitTicks(100);
		context.runOnClient(mc -> aim(mc, new Vec3(down.x, down.y, down.z)));
		context.waitTicks(5);
		OuterCraft.LOGGER.info("From orbit over Cradle: the camera at {}, looking {}", context.computeOnClient(mc -> mc.gameRenderer.mainCamera().position()),
				context.computeOnClient(mc -> mc.player.getLookAngle()));
		int kept = context.computeOnClient(mc -> ((FarChunks) mc.level.getChunkSource()).outercraft$farChunkKeys().length);
		OuterCraft.LOGGER.info("From orbit over Cradle: {} chunks of its ground kept", kept);
		check(kept > 50, "the ground below is not sent from orbit: " + kept + " chunks");

		try {
			context.waitFor(mc -> FarGroundRenderer.groundPiecesDrawn() > 0, 600);
		} catch (AssertionError | RuntimeException timedOut) {
			// Checked below.
		}

		int pieces = context.computeOnClient(mc -> FarGroundRenderer.groundPiecesDrawn());
		int clouds = context.computeOnClient(mc -> CloudShellRenderer.nearQuadsDrawn);
		int real = !FoldedFaces.SODIUM ? 0 : context.computeOnClient(mc -> FoldedSodium.foldedSectionsLastFrame);
		OuterCraft.LOGGER.info("  {} patches of its far ground drawn from orbit, {} cloud quads as from the ground, {} sections of real blocks", pieces, clouds, real);
		check(pieces > 0, "Cradle's ground is not drawn as far ground from orbit");
		check(clouds > 0, "Cradle's clouds are not drawn as from the ground, from orbit");
		check(real == 0, "real blocks of Cradle's ground are drawn from orbit: " + real + " sections");
		// The air thins gradually on going up, to space's black a little above the clouds (Phase 6m; asked for
		// on 2026-12-08: the air "contained to the clouds", blending away to black on the way up to space).
		float sky = context.computeOnClient(mc -> DistantBodies.spaceness(mc.level, mc.gameRenderer.mainCamera()));
		double cloudHeight = CloudShell.of(cradle).height();
		double[] thinning = new double[4];

		for (int i = 0; i < thinning.length; i++) {
			// At the ground, halfway to the clouds, at the clouds and halfway on to the air's top, over the top face's middle.
			double height = cloudHeight * i / 2;
			thinning[i] = AtmosphereSky.spaceness(cradle, new Vector3d(0, cradle.halfWidth() + height, 0), 0);
		}

		OuterCraft.LOGGER.info("  the sky above the ceiling is {}% of the way to space's; at the ground, half the clouds' height, the clouds and on halfway to the air's top, {}",
				Math.round(sky * 100), Arrays.toString(Arrays.stream(thinning).map(s -> Math.round(s * 100)).toArray()));
		check(sky > 0.99f, "the sky above the ceiling should be space's black: " + sky);
		check(thinning[0] < 0.01 && thinning[1] < thinning[2] && thinning[2] < thinning[3] && thinning[1] > 0.02 && thinning[3] < 0.99,
				"the sky should darken gradually from the ground to a little above the clouds: " + Arrays.toString(thinning));

		context.takeScreenshot(screenshot);
	}

	/** What the line over the hotbar says, or said last. */
	static String overlayMessage(ClientGameTestContext context) {
		return context.computeOnClient(mc -> {
			try {
				Field message = mc.gui.hud.getClass().getDeclaredField("overlayMessageString");
				message.setAccessible(true);
				return message.get(mc.gui.hud) instanceof Component text ? text.getString() : "";
			} catch (ReflectiveOperationException e) {
				throw new AssertionError(e);
			}
		});
	}

	/** A body cell given by its height along one face's axis, along another's, and z. */
	static int[] bodyCell(CubeFace first, CubeFace second, int alongFirst, int alongSecond, int z) {
		int[] cell = {0, 0, 0};
		cell[first.axis()] = alongFirst;
		cell[second.axis()] = alongSecond;
		cell[3 - first.axis() - second.axis()] = z;
		return cell;
	}

	/** Whether the strip of Cradle's top-east edge that the edge checks use has been made flat. */
	static boolean homeEdgeFlattened;

	static void flattenHomeEdge(TestServerContext server, BodySpec home) {
		if (!homeEdgeFlattened) {
			flattenEdge(server, home, CubeFace.POS_Y, CubeFace.POS_X, -8, 70);
			homeEdgeFlattened = true;
		}
	}

	/**
	 * Since 6c.3 hills and valleys run on over edges. The checks that need a plain cube edge (walking,
	 * building, digging and climbing over it) first put a stretch of one back: across the edge between
	 * two faces that point along their axes, from {@code zFrom} to {@code zTo} along it, the ground is
	 * made flat at the nominal surface, grass over dirt over stone, and everything above it cleared.
	 */
	static void flattenEdge(TestServerContext server, BodySpec body, CubeFace first, CubeFace second, int zFrom, int zTo) {
		server.runOnServer(s -> {
			ServerLevel level = s.overworld();
			PlanetTerrain terrain = PlanetTerrain.of(body);
			int r = body.halfWidth(), width = 16, below = terrain.maxDepth() + 2, above = terrain.maxRise() + 12;
			Vector3i plot = new Vector3i();
			BlockPos.MutableBlockPos pos = new BlockPos.MutableBlockPos();

			// Cells by their height along the first face's axis (u) and along the second's (w).
			for (int u = r - Math.max(width, below); u <= r + above; u++) {
				for (int w = r - Math.max(width, below); w <= r + above; w++) {
					// Either face's columns within the stretch, from under the deepest valley up.
					if (!(w >= r - width && u >= r - below || u >= r - width && w >= r - below)) {
						continue;
					}

					int height = Math.max(u, w);
					BlockState state = height >= r ? Blocks.AIR.defaultBlockState() : height == r - 1 ? Blocks.GRASS_BLOCK.defaultBlockState()
							: height >= r - 4 ? Blocks.DIRT.defaultBlockState() : Blocks.STONE.defaultBlockState();

					for (int z = zFrom; z <= zTo; z++) {
						int[] b = bodyCell(first, second, u, w, z);
						body.faceTransform(CubeFace.ownerOfCell(b[0], b[1], b[2])).bodyCellToPlot(b[0], b[1], b[2], plot);
						level.setBlock(pos.set(plot.x, plot.y, plot.z), state, Block.UPDATE_CLIENTS | Block.UPDATE_KNOWN_SHAPE);
					}
				}
			}
		});
	}

	/**
	 * A place on one of the edges of a body's top face: the neighboring face, where along the edge
	 * ({@code t}, along the third axis), and how high the ground stands there.
	 */
	record EdgeSpot(CubeFace side, int t, int height) {
		/** Along the edge: the axis that is neither the top face's nor the side's. */
		private Vector3d along() {
			return side.axis() == 0 ? new Vector3d(0, 0, 1) : new Vector3d(1, 0, 0);
		}

		/** The body point {@code up} along the top face's axis, {@code out} along the side's, {@code at} along the edge. */
		Vector3d point(double up, double out, double at) {
			return new Vector3d(0, up, 0).fma(out, new Vector3d(side.normalX(), side.normalY(), side.normalZ())).fma(at, along());
		}

		/** The body cell whose minimum corner is at those whole-block distances. */
		Vector3i cell(int up, int out, int at) {
			Vector3d p = point(up + 0.5, out + 0.5, at + 0.5);
			return new Vector3i((int) Math.floor(p.x), (int) Math.floor(p.y), (int) Math.floor(p.z));
		}

		static EdgeSpot of(PlanetTerrain terrain, CubeFace side, int t) {
			int r = terrain.body().halfWidth();
			EdgeSpot unmeasured = new EdgeSpot(side, t, 0);
			Vector3d onEdge = unmeasured.point(r, r, t + 0.5);
			return new EdgeSpot(side, t, terrain.heightAt(onEdge.x, onEdge.y, onEdge.z));
		}
	}

	/** Hovers at a body point of a body, in whichever face's map holds it, looking at another. */
	static void viewFrom(TestServerContext server, BodySpec body, Vector3d from, Vector3d at) {
		FaceTransform map = body.faceTransform(CubeFace.owner(from.x, from.y, from.z));
		Vector3d plot = map.bodyToPlot(from, new Vector3d());
		Vector3d look = map.directionToPlot(new Vector3d(at).sub(from).normalize(), new Vector3d());
		teleport(server, plot.x, plot.y, plot.z, Handoff.yawOf(look), (float) Math.toDegrees(-Math.asin(look.y)));
	}

	/** Points the client player's view along a direction given in their map's axes, allowing for their tilt. */
	static void aim(Minecraft mc, Vec3 direction) {
		// Turning freely (weightless), the yaw and pitch are where the player really looks.
		Vec3 local = PlayerOrientation.isFree() ? direction : PlayerOrientation.toLocal(direction);
		float yaw = (float) Math.toDegrees(Math.atan2(-local.x, local.z));
		float pitch = (float) -Math.toDegrees(Math.asin(Math.clamp(local.y, -1, 1)));
		mc.player.setYRot(yaw);
		mc.player.setXRot(pitch);
		mc.player.yRotO = yaw;
		mc.player.xRotO = pitch;
	}

	/** Puts the hovering player at a spot given relative to the body's center (in the frame's own axes), facing the center. */
	static void lookAtBodyFrom(ClientGameTestContext context, TestServerContext server, Frame frame, double x, double y, double z) {
		FaceTransform map = frame.transform();
		teleport(server, map.originX() + x, map.originY() + y, map.originZ() + z, 0, 0);
		context.waitFor(mc -> isIn(mc.player.getX(), mc.player.getY(), mc.player.getZ(), frame), 200);
		context.waitFor(mc -> DistantBodies.bodiesDrawn >= 1, 400);
		// Give the player's tilt time to settle for the new place before aiming with it.
		context.waitTicks(30);
		context.runOnClient(mc -> aim(mc, new Vec3(map.originX() - mc.player.getX(), map.originY() - mc.player.getY(), map.originZ() - mc.player.getZ()).normalize()));
		context.waitTicks(10);
		// (Too near, or too far, and they are handed on to another map, looking anywhere.)
		check(isInOnClient(context, frame), "the player should still be where they look at " + frame.body().name() + " from: " + x + ", " + y + ", " + z);
	}

	/** How many places measureFrames has measured, to number their recordings. */
	static int measuredPlaces;

	static double dot(float[] a, float[] b) {
		return a[0] * b[0] + a[1] * b[1] + a[2] * b[2];
	}

	/**
	 * A screenshot through a narrow view with the HUD hidden: far-off moons are about a degree across,
	 * small enough for the crosshair to cover them in an ordinary view.
	 */
	static Path closeUpScreenshot(ClientGameTestContext context, String name) {
		int fov = context.computeOnClient(mc -> mc.options.fov().get());
		context.runOnClient(mc -> {
			mc.options.fov().set(30);

			if (!mc.gui.hud.isHidden()) {
				mc.gui.hud.toggle();
			}
		});
		context.waitTicks(5);
		Path shot = context.takeScreenshot(name);
		context.runOnClient(mc -> {
			mc.options.fov().set(fov);

			if (mc.gui.hud.isHidden()) {
				mc.gui.hud.toggle();
			}
		});
		context.waitTicks(2);
		return shot;
	}

	/** A firework rocket of a flight duration, with no stars. */
	static ItemStack rocket(int flight) {
		ItemStack stack = new ItemStack(Items.FIREWORK_ROCKET);
		stack.set(DataComponents.FIREWORKS, new Fireworks(flight, List.of()));
		return stack;
	}

	/**
	 * What a crafting table makes from a 3x3 pattern (nine characters, row by row), each character
	 * standing for the item {@code keys} gives it (a copy of it) and anything else for an empty slot.
	 * Empty if nothing matches.
	 */
	static ItemStack craft(MinecraftServer server, ServerLevel level, String pattern,
			Map<Character, ItemStack> keys) {
		List<ItemStack> grid = new ArrayList<>();

		for (char key : pattern.toCharArray()) {
			ItemStack stack = keys.get(key);
			grid.add(stack == null ? ItemStack.EMPTY : stack.copyWithCount(1));
		}

		var input = CraftingInput.of(3, 3, grid);
		return server.getRecipeManager().getRecipeFor(RecipeType.CRAFTING, input, level)
				.map(recipe -> recipe.value().assemble(input)).orElse(ItemStack.EMPTY);
	}

	/** Holds the use button with the thruster in hand for a number of ticks, as a player would. */
	static void holdThruster(ClientGameTestContext context, int ticks) {
		context.runOnClient(mc -> {
			mc.options.keyUse.setDown(true);
			mc.gameMode.useItem(mc.player, InteractionHand.MAIN_HAND);
		});
		context.waitTicks(ticks);
		context.runOnClient(mc -> mc.options.keyUse.setDown(false));
		context.waitTicks(2);
	}

	/** The average color of a small patch just off the middle of a screenshot (clear of the crosshair). */

	static int[] skyColorAtTheCenter(Path screenshot) {
		try {
			BufferedImage image = ImageIO.read(screenshot.toFile());
			int cx = image.getWidth() / 2, cy = image.getHeight() / 2, r = 0, g = 0, b = 0, n = 0;

			for (int dx = 6; dx <= 10; dx++) {
				for (int dy = 6; dy <= 10; dy++) {
					int rgb = image.getRGB(cx + dx, cy + dy);
					r += (rgb >> 16) & 0xFF;
					g += (rgb >> 8) & 0xFF;
					b += rgb & 0xFF;
					n++;
				}
			}

			return new int[] {r / n, g / n, b / n};
		} catch (IOException e) {
			throw new UncheckedIOException(e);
		}
	}

	static double clientTime(ClientGameTestContext context) {
		return context.computeOnClient(mc -> (double) UniverseClock.time(mc.level));
	}

	/** How many particles the client has (the total of the debug screen's count). */
	static int particleCount(Minecraft mc) {
		String counts = mc.particleEngine.countParticles();
		return Integer.parseInt(counts.substring(counts.lastIndexOf(' ') + 1));
	}

	/**
	 * Makes 2000 stone-chip particles this far above the client player and returns how far up the map
	 * they have moved on average 10 ticks later, among those still there.
	 */
	static double particleDrift(ClientGameTestContext context, double above) {
		// Each particle with the middle of its box as it starts (the box sits on the point it is made at).
		Map<Particle, Double> made = context.computeOnClient(mc -> {
			Map<Particle, Double> starts = new IdentityHashMap<>();
			BlockParticleOption chips = new BlockParticleOption(ParticleTypes.BLOCK,
					Blocks.STONE.defaultBlockState());
			double y = mc.player.getY() + above;

			for (int i = 0; i < 2000; i++) {
				Particle particle = mc.particleEngine.createParticle(chips, mc.player.getX(), y, mc.player.getZ(), 0, 0, 0);

				if (particle != null) {
					starts.put(particle, particle.getBoundingBox().getCenter().y);
				}
			}

			return starts;
		});
		context.waitTicks(10);
		return context.computeOnClient(mc -> made.entrySet().stream().filter(e -> e.getKey().isAlive())
				.mapToDouble(e -> e.getKey().getBoundingBox().getCenter().y - e.getValue()).average().orElse(Double.NaN));
	}

	static void launch(TestServerContext server, double x, double y, double z, double vx, double vy, double vz) {
		server.runOnServer(s -> {
			ServerPlayer player = s.getPlayerList().getPlayers().get(0);
			player.getAbilities().flying = false;
			player.onUpdateAbilities();
			player.teleportTo(s.overworld(), x, y, z, Set.of(), 0, 0, true);
			player.setDeltaMovement(vx, vy, vz);
			player.connection.send(new ClientboundSetEntityMotionPacket(player));
		});
	}

	static boolean isIn(double x, double y, double z, Frame frame) {
		Frame here = Universe.layout().frameAt(x, y, z);
		return here != null && here.body().equals(frame.body()) && here.id() == frame.id();
	}

	/** The server must have the player in the same frame as the client and within a few blocks of the same spot. */
	static void checkServerAgrees(ClientGameTestContext context, TestServerContext server, Frame frame, double tolerance) {
		double[] client = context.computeOnClient(mc -> new double[] {mc.player.getX(), mc.player.getY(), mc.player.getZ()});
		double[] onServer = server.computeOnServer(s -> {
			ServerPlayer p = s.getPlayerList().getPlayers().get(0);
			return new double[] {p.getX(), p.getY(), p.getZ()};
		});
		check(isIn(onServer[0], onServer[1], onServer[2], frame), "server has the player at " + onServer[0] + " " + onServer[1] + " " + onServer[2] + ", not in " + frame.body().name() + " " + frame.friendlyName());
		double apart = Math.sqrt(Math.pow(client[0] - onServer[0], 2) + Math.pow(client[1] - onServer[1], 2) + Math.pow(client[2] - onServer[2], 2));
		check(apart < tolerance, "client and server disagree about the player's position by " + apart + " blocks");
	}

	static String describe(double x, double y, double z, boolean onGround) {
		return Universe.layout().geometry().faceAt((int) Math.floor(x)).friendlyName() + (onGround ? " grounded" : " airborne") + " at " + x + " " + y + " " + z;
	}

	/** The OuterCraft world type as a player picks it who does not customize it, in creative: all as its preset has it. */
	static void pickUniverseWorldType(WorldCreationUiState state) {
		Holder<WorldPreset> preset = state.getSettings().worldgenLoadContext()
				.lookupOrThrow(Registries.WORLD_PRESET)
				.getOrThrow(ResourceKey.create(Registries.WORLD_PRESET, OuterCraft.id("universe")));
		state.setWorldType(new WorldCreationUiState.WorldTypeEntry(preset));
		state.setGameMode(WorldCreationUiState.SelectedGameMode.CREATIVE);
		// As in a world made in the game (the test's own default is without), for frozen worlds' monuments.
		state.setGenerateStructures(true);
	}

	/** {@link #pickUniverseWorldType}, made by the original rules. */
	static void useUniverseWorldType(WorldCreationUiState state) {
		pickUniverseWorldType(state);
		// The test's worlds (seed 1, and HOTHOUSE_SEED's) keep the system's original rules, which the checks were
		// written round (their gas giant, scorched world, icy moon, ocean world, hothouse) and which saved worlds
		// from before 6h.2 keep; worlds sized with WorldSizeScreen.useSize get the current rules.
		state.updateDimensions((registries, dimensions) -> UniverseDimension.sized(registries, dimensions, WorldScale.DEFAULT,
				WorldScale.ORBITS_DEFAULT, SystemGenerator.RULES_ORIGINAL));
	}

	static void teleport(TestServerContext server, double x, double y, double z, float yaw, float pitch) {
		// Fixed-point: the game reads no exponents, and stars' spaces are millions of blocks out (Phase 7c.3).
		command(server, String.format(Locale.ROOT, "execute as @p run tp @s %.4f %.4f %.4f %.2f %.2f", x, y, z, yaw, pitch));
	}

	/** The render distance to measure with (-Pview, see build.gradle). */
	static final int VIEW = Integer.getInteger("outercraft.view", 12);

	/**
	 * Sets the render distance as the video settings do: the server is told too. (Setting the option alone leaves it sending
	 * real chunks only as far as it was told last, the tests' five; found on 2026-12-23.)
	 */
	static void renderDistance(ClientGameTestContext context, int chunks) {
		context.runOnClient(mc -> {
			mc.options.renderDistance().set(chunks);
			mc.options.broadcastOptions();
		});
	}

	/** Waits for a teleport to land and the new surroundings to be drawn. */
	static void settle(ClientGameTestContext context, TestServerConnection connection) {
		context.waitTicks(10);

		try {
			connection.waitForChunksRender();
		} catch (AssertionError e) {
			// Which chunks never came, for working out why.
			String state = context.computeOnClient(mc -> {
				int distance = mc.options.getEffectiveRenderDistance(), cx = mc.player.chunkPosition().x(), cz = mc.player.chunkPosition().z();
				StringBuilder missing = new StringBuilder();
				int count = 0;

				for (int dx = -distance; dx <= distance; dx++) {
					for (int dz = -distance; dz <= distance; dz++) {
						if (mc.level.getChunkSource().getChunk(cx + dx, cz + dz, ChunkStatus.FULL, false) == null) {
							if (count++ < 12) {
								missing.append(' ').append(dx).append(',').append(dz);
							}
						}
					}
				}

				var storage = (ClientChunkCacheStorageAccessor) (Object) ((ClientChunkCacheAccessor) mc.level.getChunkSource()).getStorage();
				int lightQueued = ((ClientLevelAccessor) mc.level).getLightUpdateQueue().size();
				return "drawn to " + distance + " (render distance " + mc.options.renderDistance().get() + "), all sections built " + mc.levelRenderer.hasRenderedAllSections()
						+ ", light updates queued " + lightQueued + ", chunk cache centered on " + storage.getViewCenterX() + "," + storage.getViewCenterZ() + ", at chunk " + cx + "," + cz + " "
						+ describe(mc.player.getX(), mc.player.getY(), mc.player.getZ(), mc.player.onGround()) + "; " + count + " missing in the square:" + missing;
			});
			OuterCraft.LOGGER.error("Chunks not all drawn: {}", state);
			throw e;
		}

		context.waitTicks(10);
	}

	/** The game's yaw for looking along a direction. */
	static float lookYaw(Vector3d way) {
		return (float) Math.toDegrees(Math.atan2(-way.x, way.z));
	}

	/** The angle in degrees between two directions kept as three numbers each, from the given places in two arrays. */
	static double angle(double[] a, int at, double[] b, int bt) {
		double dot = a[at] * b[bt] + a[at + 1] * b[bt + 1] + a[at + 2] * b[bt + 2];
		double la = Math.sqrt(a[at] * a[at] + a[at + 1] * a[at + 1] + a[at + 2] * a[at + 2]), lb = Math.sqrt(b[bt] * b[bt] + b[bt + 1] * b[bt + 1] + b[bt + 2] * b[bt + 2]);
		return Math.toDegrees(Math.acos(Math.clamp(dot / (la * lb), -1, 1)));
	}

	static boolean isInOnClient(ClientGameTestContext context, Frame frame) {
		return context.computeOnClient(mc -> isIn(mc.player.getX(), mc.player.getY(), mc.player.getZ(), frame));
	}

	/** The one whose client the test drives. */
	static ServerPlayer player(MinecraftServer server) {
		return server.getPlayerList().getPlayers().getFirst();
	}

	static void stopFlying(MinecraftServer server) {
		ServerPlayer player = player(server);
		player.getAbilities().flying = false;
		player.onUpdateAbilities();
	}

	static void letPlayerHover(MinecraftServer server) {
		ServerPlayer player = player(server);
		player.getAbilities().mayfly = true;
		player.getAbilities().flying = true;
		player.onUpdateAbilities();
	}

	/** Checks the real generated world against the design, on the server thread. */
	static void checkUniverse(MinecraftServer server) {
		ServerLevel level = server.overworld();
		check(level.getChunkSource().getGenerator() instanceof UniverseChunkGenerator, "world is not using the universe generator");
		check(level.getMinY() == Universe.layout().geometry().minY(), "dimension bottom is " + level.getMinY() + ", expected " + Universe.layout().geometry().minY());
		check(level.getMinY() + level.getHeight() == Universe.layout().geometry().maxY(), "dimension top is " + (level.getMinY() + level.getHeight()) + ", expected " + Universe.layout().geometry().maxY());

		Universe universe = UniverseDimension.universe(level);
		BodySpec home = universe.home();
		int r = home.halfWidth();

		// New players must start on the home planet's top face.
		BlockPos spawn = server.getRespawnData().pos();
		FaceTransform top = home.faceTransform(CubeFace.POS_Y);
		check(Math.abs(spawn.getX() - top.originX()) < r && Math.abs(spawn.getZ() - top.originZ()) < r, "world spawn " + spawn + " is not on the home planet's top face");
		check(level.getBlockState(spawn.below()).isCollisionShapeFullBlock(level, spawn.below()), "world spawn " + spawn + " is not on solid ground");
	}

	/**
	 * Checks the bodies' generated ground against the design, one body at a time. Looking at a far-away
	 * block makes the game generate that chunk and a wide ring of neighbors around it, so this waits
	 * between bodies to let the server unload them again; checking every body in one go once filled the
	 * memory.
	 */
	static void checkBodies(ClientGameTestContext context, TestServerContext server, boolean all) {
		Universe universe = server.computeOnServer(s -> UniverseDimension.universe(s.overworld()));

		for (BodySpec body : universe.bodies().stream().filter(BodySpec::hasSurface).limit(all ? Long.MAX_VALUE : 1).toList()) {
			server.runOnServer(s -> checkBody(s.overworld(), body));
			context.waitTicks(40);
		}
	}

	static void checkBody(ServerLevel level, BodySpec body) {
		{
			PlanetTerrain terrain = PlanetTerrain.of(body);
			int half = body.halfWidth();

			for (CubeFace face : CubeFace.values()) {
				FaceTransform t = body.faceTransform(face);

				// The hollow core, seen from every face (6d: open, no longer bedrock).
				BlockState coreState = level.getBlockState(new BlockPos(t.originX(), t.originY() + 2, t.originZ()));
				check(coreState.isAir() || EndPortalCore.holdsIt(body), body.name() + " " + face + " core should be hollow, is " + coreState);

				// Solid ground or lake bed at the middle of the face (unless a cave, or a gas giant's hole,
				// comes up right there), with nothing solid above it but what the game's own features
				// stand up (plants and snow, tree trunks, ice spikes and icebergs, the mossy boulders of old
				// taiga), a frozen sea's ice or a frozen world's shards.
				int ground = terrain.groundOffset(face, 0, 0);
				BlockPos groundTop = new BlockPos(t.originX(), PlotLayout.SURFACE_Y + ground - 1, t.originZ());
				BlockState surface = level.getBlockState(groundTop);
				boolean caveMouth = generatedAt(level, groundTop).isAir();
				check(surface.isCollisionShapeFullBlock(level, groundTop) || surface.is(Blocks.ICE) || caveMouth, body.name() + " " + face + " surface is " + surface);
				BlockState above = level.getBlockState(groundTop.above());
				boolean feature = above.is(BlockTags.LOGS) || above.is(BlockTags.ICE) || above.is(Blocks.SNOW_BLOCK) || above.is(Blocks.MOSSY_COBBLESTONE)
						|| above.is(Blocks.OBSIDIAN) || above.is(Blocks.CRYING_OBSIDIAN);
				// A biome mod's biome (see ModdedBiomes) brings its own features: shrubs of leaves, boulders.
				String biomeName = level.getBiome(groundTop.above()).getRegisteredName();
				feature |= !biomeName.startsWith("minecraft:") && !biomeName.startsWith(OuterCraft.MOD_ID + ":");
				check(!above.isCollisionShapeFullBlock(level, groundTop.above()) || feature, body.name() + " " + face + " has " + above + " above the ground, in "
						+ level.getBiome(groundTop.above()).getRegisteredName());
			}

			// Around a cube edge and a corner, every block of the planet must appear in exactly one
			// face's map (its owner's) and be air in the other five.
			int[][] corners = {{half - 1, half - 1, 5}, {half - 1, 7, -half}, {-half, half - 1, half - 1}};

			for (int[] c : corners) {
				for (int dx = -3; dx <= 1; dx++) {
					for (int dy = -3; dy <= 1; dy++) {
						for (int dz = -1; dz <= 1; dz++) {
							checkCellStoredOnce(level, body, terrain, c[0] + dx, c[1] + dy, c[2] + dz);
						}
					}
				}
			}
		}
	}

	static void checkCellStoredOnce(ServerLevel level, BodySpec body, PlanetTerrain terrain, int bx, int by, int bz) {
		CubeFace owner = CubeFace.ownerOfCell(bx, by, bz);
		int half = body.halfWidth();
		boolean insideCube = Math.max(Math.abs(bx + 0.5), Math.max(Math.abs(by + 0.5), Math.abs(bz + 0.5))) < half;
		int solidCopies = 0;

		for (CubeFace face : CubeFace.values()) {
			FaceTransform t = body.faceTransform(face);
			Vector3i plot = t.bodyCellToPlot(bx, by, bz, new Vector3i());
			BlockState state = level.getBlockState(new BlockPos(plot.x, plot.y, plot.z));

			if (face != owner) {
				// A cell exactly on the boundary is kept in every face's map that ties for it (6d), as its owner's is.
				if (CubeFace.holds(face, bx + 0.5, by + 0.5, bz + 0.5)) {
					Vector3i own = body.faceTransform(owner).bodyCellToPlot(bx, by, bz, new Vector3i());
					// This check makes chunks within one call, so their shared cells are put in step here, as loading them does a tick later.
					SharedCells.inStep(level, new ChunkPos(own.x >> 4, own.z >> 4));
					state = level.getBlockState(new BlockPos(plot.x, plot.y, plot.z));
					BlockState owned = level.getBlockState(new BlockPos(own.x, own.y, own.z));
					check(state.isAir() == owned.isAir() && state.getBlock() == owned.getBlock(), body.name() + " cell " + bx + "," + by + "," + bz + " on a boundary is "
							+ owned + " in " + owner + "'s map but " + state + " in " + face + "'s");
					continue;
				}

				check(state.isAir(), body.name() + " cell " + bx + "," + by + "," + bz + " belongs to " + owner + " but " + face + "'s map has " + state);
			} else if (!state.isAir()) {
				solidCopies++;
			}
		}

		// Never in more than one map; and where the generator made ground or water, it is there.
		check(solidCopies <= 1, body.name() + " cell " + bx + "," + by + "," + bz + " found in " + solidCopies + " maps");

		if (insideCube && solidCopies == 0) {
			Vector3i plot = body.faceTransform(owner).bodyCellToPlot(bx, by, bz, new Vector3i());
			BlockState generated = generatedAt(level, new BlockPos(plot.x, plot.y, plot.z));
			check(generated.isAir() || generated.is(Blocks.LAVA), body.name() + " cell " + bx + "," + by + "," + bz + " inside the cube is missing (should be " + generated + ")");
		}
	}

	/** What the generator itself put at a place, before biome decoration. */
	static BlockState generatedAt(ServerLevel level, BlockPos pos) {
		return level.getChunkSource().getGenerator().getBaseColumn(pos.getX(), pos.getZ(), level, level.getChunkSource().randomState()).getBlock(pos.getY());
	}

	/**
	 * Runs a command on the server, its numbers written out in full: Java writes doubles of 10 million and up with an
	 * exponent ("2.1170369E7"), which the game's commands do not read, and since Phase 7c.4 home is 21 million blocks out.
	 */
	static void command(TestServerContext server, String command) {
		server.runCommand(Pattern.compile("-?\\d+(\\.\\d+)?[Ee][-+]?\\d+").matcher(command)
				.replaceAll(m -> new BigDecimal(m.group()).toPlainString()));
	}

	static void check(boolean condition, String message) {
		if (!condition) {
			throw new AssertionError(message);
		}
	}
}
