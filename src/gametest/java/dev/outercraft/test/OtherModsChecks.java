package dev.outercraft.test;

import java.awt.image.BufferedImage;
import java.io.IOException;
import java.io.Reader;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Properties;
import java.util.TreeMap;
import java.util.stream.Stream;

import javax.imageio.ImageIO;

import org.joml.Vector3d;
import org.joml.Vector3f;

import net.fabricmc.fabric.api.client.gametest.v1.context.ClientGameTestContext;
import net.fabricmc.fabric.api.client.gametest.v1.context.TestServerConnection;
import net.fabricmc.fabric.api.client.gametest.v1.context.TestServerContext;
import net.fabricmc.fabric.api.client.gametest.v1.context.TestSingleplayerContext;
import net.fabricmc.loader.api.FabricLoader;
import net.minecraft.core.QuartPos;
import net.minecraft.core.registries.Registries;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.biome.BiomeResolver;
import net.minecraft.world.level.biome.BiomeSource;
import net.minecraft.world.level.chunk.status.ChunkStatus;

import dev.outercraft.OuterCraft;
import dev.outercraft.client.compat.distanthorizons.DistantHorizonsOff;
import dev.outercraft.client.compat.iris.IrisSky;
import dev.outercraft.client.compat.iris.PackPrograms;
import dev.outercraft.client.compat.sodium.FoldedSodium;
import dev.outercraft.client.compat.voxy.VoxyState;
import dev.outercraft.client.render.DistantBodies;
import dev.outercraft.client.render.FarGroundRenderer;
import dev.outercraft.client.render.SpaceBackdrop;
import dev.outercraft.compat.shaderpacks.PackCloudOptions;
import dev.outercraft.compat.shaderpacks.PackSourcePatches;
import dev.outercraft.math.CubeFace;
import dev.outercraft.math.FaceTransform;
import dev.outercraft.universe.BodySpec;
import dev.outercraft.universe.PlotLayout;
import dev.outercraft.universe.Universe;
import dev.outercraft.worldgen.FacedStructures;

import static dev.outercraft.test.OuterCraftClientGameTest.check;
import static dev.outercraft.test.OuterCraftClientGameTest.letPlayerHover;
import static dev.outercraft.test.OuterCraftClientGameTest.lookAtBodyFrom;
import static dev.outercraft.test.OuterCraftClientGameTest.settle;
import static dev.outercraft.test.OuterCraftClientGameTest.teleport;

/**
 * Phase 6j: OuterCraft with other mods. The {@code mods} section checks each of them that is loaded
 * (run with {@code gradlew runClientGameTest -Pwith=iris -Ptests=mods}, for example); with none, it
 * has nothing to do.
 */
final class OtherModsChecks {
	private OtherModsChecks() {
	}

	static boolean loaded(String mod) {
		return FabricLoader.getInstance().isModLoaded(mod);
	}

	static void run(ClientGameTestContext context, TestServerContext server, TestServerConnection connection, Universe universe) {
		OuterCraft.LOGGER.info("Other mods loaded: iris {}, sodium {}, distanthorizons {}, voxy {}, xaerominimap {}, journeymap {}, terralith {}, biomesoplenty {}, dungeons {}",
				loaded("iris"), loaded("sodium"), loaded("distanthorizons"), loaded("voxy"), loaded("xaerominimap"), loaded("journeymap"), loaded("terralith"),
				loaded("biomesoplenty"), loaded("mr_dungeons_andtaverns"));

		if (loaded("iris")) {
			checkIris(context, server, connection, universe);
		}

		if (loaded("distanthorizons") || loaded("voxy")) {
			checkFarTerrainMods(context, server, connection, universe);
		}

		if (loaded("xaerominimap") || loaded("journeymap")) {
			checkMinimaps(context, server, connection, universe);
		}

		if (loaded("terralith") || loaded("biomesoplenty")) {
			checkBiomeMods(context, server, connection, universe);
		}

		if (loaded("mr_dungeons_andtaverns")) {
			checkStructureMods(server);
			checkStructureModsStart(context, server, universe);
		}
	}

	// ---- Minimaps ----

	/**
	 * Xaero's Minimap and JourneyMap map the level as it is laid out: each face of a planet is a square
	 * plot of it, flat, its own up the map's up; they draw the face the player is on as it is. Checked: they
	 * run on a planet's top face, on a side face, and in space, and the game goes on.
	 */
	private static void checkMinimaps(ClientGameTestContext context, TestServerContext server, TestServerConnection connection, Universe universe) {
		BodySpec home = universe.home();
		server.runOnServer(OuterCraftClientGameTest::letPlayerHover);
		context.runOnClient(mc -> { if (mc.gui.hud.isHidden()) mc.gui.hud.toggle(); });
		OuterCraftClientGameTest.command(server, "execute as @p at @s run oc time until noon");

		FaceTransform top = home.faceTransform(CubeFace.POS_Y);
		teleport(server, top.originX() + 0.5, PlotLayout.SURFACE_Y + 30, top.originZ() + 0.5, 0, 20);
		settle(context, connection);
		context.waitTicks(100);
		context.takeScreenshot("phase6j-minimap-on-the-top-face");

		FaceTransform east = home.faceTransform(CubeFace.POS_X);
		teleport(server, east.originX() + 0.5, PlotLayout.SURFACE_Y + 30, east.originZ() + 0.5, 90, 20);
		settle(context, connection);
		context.waitTicks(100);
		context.takeScreenshot("phase6j-minimap-on-the-east-face");

		lookAtBodyFrom(context, server, home.spaceFrame(), 430, 330, 380);
		context.waitTicks(60);
		context.takeScreenshot("phase6j-minimap-in-space");
		int drawn = context.computeOnClient(mc -> DistantBodies.ownBodiesDrawn);
		check(drawn == universe.bodies().size(), "Minimaps: " + drawn + " of " + universe.bodies().size() + " bodies drawn from space");
		OuterCraft.LOGGER.info("Minimaps: ran on the top face, the east face and in space");
	}

	// ---- Biome mods ----

	/**
	 * Terralith and Biomes O' Plenty: on a living world's land, biomes are looked up in the overworld's
	 * table (and TerraBlender's regions) by the planet's climate (see {@code ModdedBiomes}), so modded
	 * biomes grow there; the game must also know them as the planets' biomes, or it would not decorate them.
	 */
	private static void checkBiomeMods(ClientGameTestContext context, TestServerContext server, TestServerConnection connection, Universe universe) {
		BodySpec home = universe.home();
		int r = home.halfWidth();
		String mods = loaded("terralith") ? "terralith" : "biomesoplenty";

		int[] counts = server.computeOnServer(s -> {
			ServerLevel level = s.overworld();
			BiomeSource source = level.getChunkSource().getGenerator().getBiomeSource();
			BiomeResolver resolver = source.createUncachedResolver(level.getChunkSource().randomState());
			Map<String, Integer> byName = new TreeMap<>();
			int modded = 0, all = 0, possible = (int) source.possibleBiomes().stream().filter(h -> h.unwrapKey().map(k -> !k.identifier().getNamespace().equals("minecraft")
					&& !k.identifier().getNamespace().equals(OuterCraft.MOD_ID)).orElse(false)).count();

			for (CubeFace face : CubeFace.values()) {
				FaceTransform map = home.faceTransform(face);

				for (int i = 0; i < 12; i++) {
					for (int j = 0; j < 12; j++) {
						int x = map.originX() + (int) Math.round((i + 0.5) / 12 * 2 * r - r), z = map.originZ() + (int) Math.round((j + 0.5) / 12 * 2 * r - r);
						var biome = resolver.getNoiseBiome(QuartPos.fromBlock(x), QuartPos.fromBlock(PlotLayout.SURFACE_Y + 64),
								QuartPos.fromBlock(z));
						String name = biome.unwrapKey().map(k -> k.identifier().toString()).orElse("?");
						byName.merge(name, 1, Integer::sum);
						all++;

						if (!name.startsWith("minecraft:") && !name.startsWith(OuterCraft.MOD_ID + ":")) {
							modded++;
						}
					}
				}
			}

			OuterCraft.LOGGER.info("Biome mods: on {}'s faces, {} of {} places in modded biomes; {} modded biomes known as the planets'; {}", home.name(), modded, all, possible, byName);
			return new int[] {modded, possible};
		});

		check(counts[1] > 0, "Biome mods (" + mods + "): the planets' biome source does not know the modded biomes");
		check(counts[0] > 0, "Biome mods (" + mods + "): no modded biome on the home planet");

		// A look at the top face, decorated.
		FaceTransform top = home.faceTransform(CubeFace.POS_Y);
		server.runOnServer(OuterCraftClientGameTest::letPlayerHover);
		OuterCraftClientGameTest.command(server, "execute as @p at @s run oc time until noon");
		teleport(server, top.originX() + 0.5, PlotLayout.SURFACE_Y + 45, top.originZ() + 0.5, 30, 25);
		settle(context, connection);
		context.waitTicks(60);
		context.takeScreenshot("phase6j-biome-mods-" + mods + "-the-top-face");
		String here = server.computeOnServer(s -> s.overworld().getBiome(s.getPlayerList().getPlayers().getFirst().blockPosition().below(45)).unwrapKey()
				.map(k -> k.identifier().toString()).orElse("?"));
		OuterCraft.LOGGER.info("Biome mods: the biome under the player on the top face is {}", here);
	}

	// ---- Structure mods ----

	/**
	 * Dungeons and Taverns: its structure sets are handed to the planets as the game's are (spaced for
	 * small faces), and, as from a mod, each structure kept only where the whole of it fits one face.
	 */
	private static void checkStructureMods(TestServerContext server) {
		int[] counts = server.computeOnServer(s -> {
			var state = s.overworld().getChunkSource().getGeneratorState();
			int sets = 0, whole = 0;

			for (var set : state.possibleStructureSets()) {
				boolean modded = false;

				for (var entry : set.value().structures()) {
					if (entry.structure().unwrapKey().map(k -> k.identifier().getNamespace().equals("nova_structures")).orElse(false)) {
						modded = true;
						whole += FacedStructures.whole(entry.structure()) ? 1 : 0;
					}
				}

				sets += modded ? 1 : 0;
			}

			return new int[] {sets, whole};
		});
		OuterCraft.LOGGER.info("Structure mods: {} of Dungeons and Taverns' structure sets handed to the planets, {} structures kept whole", counts[0], counts[1]);
		check(counts[0] > 0, "Structure mods: none of Dungeons and Taverns' structure sets handed to the planets");
		check(counts[1] > 0, "Structure mods: Dungeons and Taverns' structures not kept whole");
	}

	/**
	 * Whether some of Dungeons and Taverns' structures start on the home planet's faces: generated far
	 * enough for their starts to be placed (that is where one that doesn't fit a face is left out), counted.
	 */
	private static void checkStructureModsStart(ClientGameTestContext context, TestServerContext server, Universe universe) {
		BodySpec home = universe.home();
		int chunks = home.halfWidth() / 16;
		Map<String, Integer> started = new TreeMap<>();

		for (CubeFace face : new CubeFace[] {CubeFace.POS_Y, CubeFace.POS_X, CubeFace.NEG_Z}) {
			FaceTransform map = home.faceTransform(face);
			Map<String, Integer> here = server.computeOnServer(s -> {
				Map<String, Integer> found = new TreeMap<>();
				ServerLevel level = s.overworld();
				int cx = map.originX() >> 4, cz = map.originZ() >> 4;

				for (int x = cx - chunks; x < cx + chunks; x++) {
					for (int z = cz - chunks; z < cz + chunks; z++) {
						var chunk = level.getChunk(x, z, ChunkStatus.STRUCTURE_STARTS);

						for (var start : chunk.getAllStarts().entrySet()) {
							String name = level.registryAccess().lookupOrThrow(Registries.STRUCTURE).getKey(start.getKey()) + "";

							if (start.getValue().isValid() && name.startsWith("nova_structures:")) {
								found.merge(name, 1, Integer::sum);
							}
						}
					}
				}

				return found;
			});
			here.forEach((name, n) -> started.merge(name, n, Integer::sum));
			context.waitTicks(40);
		}

		OuterCraft.LOGGER.info("Structure mods: Dungeons and Taverns' structures started on three of {}'s faces: {}", home.name(), started);
		check(!started.isEmpty(), "Structure mods: none of Dungeons and Taverns' structures starts on the home planet");
	}

	// ---- Distant Horizons and Voxy ----

	/**
	 * Distant Horizons and Voxy draw far terrain from each block's place in the level, which in the
	 * universe is its place on the flat map of the faces: they are kept out of it (OuterCraft draws the
	 * far ground itself), and given back elsewhere.
	 */
	private static void checkFarTerrainMods(ClientGameTestContext context, TestServerContext server, TestServerConnection connection, Universe universe) {
		BodySpec home = universe.home();
		int r = home.halfWidth();
		FaceTransform top = home.faceTransform(CubeFace.POS_Y);
		boolean dh = loaded("distanthorizons");
		boolean voxy = loaded("voxy");
		server.runOnServer(OuterCraftClientGameTest::letPlayerHover);

		// In the universe, high over the east edge, where flat far terrain would show beyond it.
		OuterCraftClientGameTest.command(server, "execute as @p at @s run oc time until noon");
		teleport(server, top.originX() + r - 150.5, PlotLayout.SURFACE_Y + 50, top.originZ() + 0.5, -90, 12);
		settle(context, connection);
		context.waitTicks(100);

		if (dh) {
			long before = context.computeOnClient(mc -> DistantHorizonsOff.framesStopped);
			context.waitTicks(20);
			long after = context.computeOnClient(mc -> DistantHorizonsOff.framesStopped);
			boolean off = context.computeOnClient(mc -> DistantHorizonsOff.off);
			boolean drawing = context.computeOnClient(mc -> DistantHorizonsOff.renderingEnabled());
			OuterCraft.LOGGER.info("Distant Horizons in the universe: switched off {}, rendering by its settings {}, {} frames kept from drawing in a second", off, drawing, after - before);
			check(off && !drawing, "Distant Horizons: still drawing in the universe");
		}

		if (voxy) {
			boolean running = context.computeOnClient(mc -> VoxyState.rendererRunning());
			OuterCraft.LOGGER.info("Voxy in the universe: renderer running {}", running);
			check(!running, "Voxy: its renderer runs in the universe");
		}

		int drawn = context.computeOnClient(mc -> DistantBodies.bodiesDrawn);
		check(drawn > 0, "Far terrain mods: OuterCraft's own far drawing stopped");
		context.takeScreenshot("phase6j-far-terrain-mods-the-east-edge");

		// The Nether is not the universe: there they are given back.
		OuterCraftClientGameTest.command(server, "execute in minecraft:the_nether run tp @p 0.5 100 0.5 0 0");
		settle(context, connection);
		context.waitTicks(60);

		if (dh) {
			boolean off = context.computeOnClient(mc -> DistantHorizonsOff.off);
			boolean drawing = context.computeOnClient(mc -> DistantHorizonsOff.renderingEnabled());
			OuterCraft.LOGGER.info("Distant Horizons in the Nether: switched off {}, rendering by its settings {}", off, drawing);
			check(!off && drawing, "Distant Horizons: not given back outside the universe");
		}

		if (voxy) {
			boolean running = context.computeOnClient(mc -> VoxyState.rendererRunning());
			OuterCraft.LOGGER.info("Voxy in the Nether: renderer running {}", running);
		}

		context.takeScreenshot("phase6j-far-terrain-mods-the-nether");

		// And back: off again.
		OuterCraftClientGameTest.command(server, "execute in minecraft:overworld run tp @p " + (top.originX() + 0.5) + " " + (PlotLayout.SURFACE_Y + 40) + " " + (top.originZ() + 0.5) + " 0 15");
		settle(context, connection);
		context.waitTicks(40);

		if (dh) {
			check(context.computeOnClient(mc -> DistantHorizonsOff.off), "Distant Horizons: not switched off again on coming back");
		}

		if (voxy) {
			check(!context.computeOnClient(mc -> VoxyState.rendererRunning()), "Voxy: its renderer runs again on coming back");
		}
	}

	// ---- Iris ----

	/** In one of the game's own worlds a pack keeps its own clouds; in the universe, joined after it, OuterCraft's are drawn (see {@link #checkIris}). */
	static void checkPackInPlainWorld(ClientGameTestContext context) {
		try (TestSingleplayerContext world = context.worldBuilder().adjustSettings(LookLab::pickPlainWorldType).create()) {
			OuterCraftClientGameTest.command(world.getServer(), "gamerule advance_time false");
			world.getConnection().waitForChunksRender();
			check(context.computeOnClient(mc -> IrisSky.shaderPackInUse()), "Iris: no shader pack in use");
			check(!context.computeOnClient(mc -> PackPrograms.forUniverse()), "Iris: in one of the game's own worlds the pack should be loaded as it is, with its own clouds");
			context.takeScreenshot("phase9-iris-one-of-the-games-own-worlds");
		}
	}

	/** What Iris has saved as the player's settings of its packs has none of those for the clouds that OuterCraft loads them with: they would lose their own clouds for good. */
	private static void checkSavedSettings(Path packs) {
		try (Stream<Path> files = Files.list(packs)) {
			for (Path file : files.filter(f -> f.toString().endsWith(".txt")).toList()) {
				Properties saved = new Properties();

				try (Reader in = Files.newBufferedReader(file)) {
					saved.load(in);
				}

				OuterCraft.LOGGER.info("Iris: {} says {}", file.getFileName(), saved);
				PackCloudOptions.OVERRIDES.keySet().forEach(name -> check(!saved.containsKey(name), "Iris: " + name + " is saved as the player's own setting in " + file.getFileName()));
			}
		} catch (IOException e) {
			throw new UncheckedIOException(e);
		}
	}

	/**
	 * A shader pack (Complementary Reimagined) draws the universe: the star where it really is for the
	 * camera's face, so the pack's sun, light and shadows match it; neighboring faces drawn folded; a
	 * black sky in space; the distant bodies drawn.
	 */
	private static void checkIris(ClientGameTestContext context, TestServerContext server, TestServerConnection connection, Universe universe) {
		check(context.computeOnClient(mc -> IrisSky.shaderPackInUse()), "Iris: no shader pack in use");
		// (Loaded for the title screen or the world before, it had its own clouds here on 2026-12-24.)
		check(context.computeOnClient(mc -> PackPrograms.forUniverse()), "Iris: the pack should be loaded for the universe, without its own clouds");
		int sunsPatched = PackSourcePatches.SUNS_PATCHED.get();
		OuterCraft.LOGGER.info("Iris: {} stages of the pack had their sun rewritten to the real one", sunsPatched);
		checkSavedSettings(FabricLoader.getInstance().getGameDir().resolve("shaderpacks"));
		BodySpec home = universe.home();
		int r = home.halfWidth();
		FaceTransform top = home.faceTransform(CubeFace.POS_Y);
		server.runOnServer(OuterCraftClientGameTest::letPlayerHover);
		context.runOnClient(mc -> { if (!mc.gui.hud.isHidden()) mc.gui.hud.toggle(); });

		// Noon on the top face, looking along it.
		teleport(server, top.originX() + 0.5, PlotLayout.SURFACE_Y + 40, top.originZ() + 0.5, 0, 15);
		OuterCraftClientGameTest.command(server, "execute as @p at @s run oc time until noon");
		settle(context, connection);
		context.waitTicks(60);
		context.takeScreenshot("phase6j-iris-noon-on-the-top-face");

		// High over it, looking out to the horizon: the far ground drawn through the pack's terrain programs, textured.
		teleport(server, top.originX() + 0.5, PlotLayout.SURFACE_Y + 160, top.originZ() + 0.5, 30, 12);
		context.waitFor(mc -> FarGroundRenderer.groundPiecesDrawn() > 0, 600);
		context.waitTicks(80);
		int farPieces = context.computeOnClient(mc -> FarGroundRenderer.groundPiecesDrawn());
		OuterCraft.LOGGER.info("Iris: {} patches of far ground drawn through the pack", farPieces);
		context.takeScreenshot("phase6k-iris-far-ground-at-noon");
		// It goes into the pack's shadow map too (Phase 6l), so far hills and trees cast shadows.
		int farShadows = context.computeOnClient(mc -> FarGroundRenderer.shadowPiecesDrawn);
		int farCulled = context.computeOnClient(mc -> FarGroundRenderer.shadowPiecesCulled);
		OuterCraft.LOGGER.info("Iris: {} patches of far ground drawn in the shadow pass, {} left out as past what it sees", farShadows, farCulled);
		check(farShadows > 0, "Iris: no far ground in the pack's shadow pass");
		// (2026-12-19) The shadow map reaches only so far: the rest of the planet's far ground is left out of it.
		check(farCulled > 0, "Iris: the far ground past the shadow map's reach should be left out of its pass");

		// Far above the loaded chunks, past the render distance, looking straight down: the ground beneath is
		// drawn (it went with a pack on 2026-12-07: the far ground was left out over the loaded chunks, which
		// the game no longer drew from so high).
		int highUp = context.computeOnClient(mc -> mc.options.getEffectiveRenderDistance()) * 16 + 80;
		teleport(server, top.originX() + 0.5, PlotLayout.SURFACE_Y + highUp, top.originZ() + 0.5, 0, 90);
		context.waitTicks(100);
		Path below = context.takeScreenshot("phase6l-iris-ground-from-high-up");
		double[] spread = brightnessSpread(below);
		OuterCraft.LOGGER.info("Iris: looking straight down from {} blocks up, the middle of the screen is {} bright on average, its pixels {} apart", highUp, spread[0], spread[1]);
		check(spread[1] > 4, "Iris: the ground beneath, from high up, should show (the middle of the screen is " + spread[0] + " bright, " + spread[1] + " apart)");

		// Sunset, looking at the star: the pack's sun must be drawn where OuterCraft's star is.
		OuterCraftClientGameTest.command(server, "execute as @p at @s run oc time until sunset");
		settle(context, connection);
		float[] look = context.computeOnClient(mc -> {
			Vector3f star = IrisSky.star();
			return star == null ? null : new float[] {(float) Math.toDegrees(Math.atan2(-star.x, star.z)), (float) -Math.toDegrees(Math.asin(star.y)), star.y};
		});
		check(look != null, "Iris: no star direction on the top face");
		OuterCraft.LOGGER.info("Iris: the star at sunset on the top face is at yaw {}, pitch {}", look[0], look[1]);
		teleport(server, top.originX() + 0.5, PlotLayout.SURFACE_Y + 40, top.originZ() + 0.5, look[0], look[1]);
		context.waitTicks(40);
		context.takeScreenshot("phase6j-iris-sunset-looking-at-the-star");

		// Turned away from the star: long shadows away from it.
		teleport(server, top.originX() + 0.5, PlotLayout.SURFACE_Y + 40, top.originZ() + 0.5, look[0] + 180, 25);
		context.waitTicks(40);
		context.takeScreenshot("phase6j-iris-sunset-shadows-away-from-the-star");

		// The east edge at noon, from the top face: the east face folded down.
		OuterCraftClientGameTest.command(server, "execute as @p at @s run oc time until noon");
		teleport(server, top.originX() + r - 30.5, PlotLayout.SURFACE_Y + 20, top.originZ() + 0.5, -90, 35);
		settle(context, connection);
		context.waitTicks(60);
		// The face beyond the edge in sight and in the shadow map (slow to arrive when the server is behind).
		try {
			context.waitFor(mc -> FoldedSodium.foldedSectionsLastFrame > 0
					&& FoldedSodium.foldedShadowSectionsLastFrame > 0, 300);
		} catch (AssertionError | RuntimeException timedOut) {
			// Checked below, with what was drawn.
		}
		int folded = context.computeOnClient(mc -> FoldedSodium.foldedSectionsLastFrame);
		int foldedShadows = context.computeOnClient(mc -> FoldedSodium.foldedShadowSectionsLastFrame);
		OuterCraft.LOGGER.info("Iris: {} folded sections drawn at the east edge, {} in the shadow pass; {}", folded, foldedShadows, context.computeOnClient(mc -> FoldedSodium.describe()));
		// The face beyond the edge casts shadows too (sunlight across an edge, 2026-12-07).
		check(foldedShadows > 0, "Iris: no neighboring-face sections in the shadow pass");

		context.takeScreenshot("phase6j-iris-the-east-edge-at-noon");

		// On airless Pebble at noon, looking up away from the star: space's black, not the pack's blue sky.
		BodySpec pebble = universe.byName("pebble").orElseThrow();
		FaceTransform moonTop = pebble.faceTransform(CubeFace.POS_Y);
		teleport(server, moonTop.originX() + 0.5, PlotLayout.SURFACE_Y + 30, moonTop.originZ() + 0.5, 0, 0);
		OuterCraftClientGameTest.command(server, "execute as @p at @s run oc time until noon");
		settle(context, connection);
		float[] away = context.computeOnClient(mc -> {
			Vector3f star = IrisSky.star();
			return star == null ? new float[] {0, -40} : new float[] {(float) Math.toDegrees(Math.atan2(star.x, -star.z)), -40};
		});
		teleport(server, moonTop.originX() + 0.5, PlotLayout.SURFACE_Y + 30, moonTop.originZ() + 0.5, away[0], away[1]);
		context.waitTicks(60);
		Path moonSky = context.takeScreenshot("phase6l-iris-pebble-sky-at-noon");
		double[] moonSpread = brightnessSpread(moonSky, 0.1);
		OuterCraft.LOGGER.info("Iris: Pebble's sky at noon, away from the star, is {} bright on average", moonSpread[0]);
		check(context.computeOnClient(mc -> SpaceBackdrop.laidLastFrame), "Iris: space was not laid over the pack's sky on airless Pebble");
		check(moonSpread[0] < 40, "Iris: Pebble's sky should be black by day, is " + moonSpread[0] + " bright");

		// Night.
		OuterCraftClientGameTest.command(server, "execute as @p at @s run oc time until midnight");
		teleport(server, top.originX() + 0.5, PlotLayout.SURFACE_Y + 40, top.originZ() + 0.5, 0, -20);
		settle(context, connection);
		context.waitTicks(40);
		context.takeScreenshot("phase6j-iris-midnight-on-the-top-face");

		// Space: a black sky, the planet drawn.
		lookAtBodyFrom(context, server, home.spaceFrame(), 430, 330, 380);
		context.waitTicks(40);
		int drawn = context.computeOnClient(mc -> DistantBodies.ownBodiesDrawn);
		check(drawn == universe.bodies().size(), "Iris: " + drawn + " of " + universe.bodies().size() + " bodies drawn from space");
		context.takeScreenshot("phase6j-iris-cradle-from-space");
		// Space as space: black, the stars and the bodies laid over the pack's sky.
		check(context.computeOnClient(mc -> SpaceBackdrop.laidLastFrame), "Iris: space was not laid over the pack's sky");
		float[] sky = context.computeOnClient(mc -> {
			Vector3d color = IrisSky.packSkyColor();
			return new float[] {(float) color.x, (float) color.y, (float) color.z};
		});
		// Not far out (just past the ceiling, off a corner), some of the air is still there (Phase 6m): the pack's sky is darkened as much as it has thinned.
		float thinned = context.computeOnClient(mc -> DistantBodies.spaceness(mc.level, mc.gameRenderer.mainCamera()));
		OuterCraft.LOGGER.info("Iris: the sky's color in space, as given to the pack: {} {} {}, the air {}% thinned to space's", sky[0], sky[1], sky[2], Math.round(thinned * 100));
		check(thinned > 0.2f, "Iris: past the ceiling, the air should have thinned some way to space's: " + thinned);
		check(sky[0] + sky[1] + sky[2] < 3 * (1 - thinned) + 0.05f, "Iris: the sky in space is not darkened for the pack as the air thins");
		check(folded > 0, "Iris: no neighboring-face sections drawn folded with a shader pack");
		// The ground from orbit, as the pack draws it (the far ground all round).
		OuterCraftClientGameTest.checkGroundFromOrbit(context, server, home, "phase6m-iris-ground-from-orbit");
		context.runOnClient(mc -> { if (mc.gui.hud.isHidden()) mc.gui.hud.toggle(); });
	}

	/** How bright the middle of a screenshot is on average (0 to 255) and how far its pixels are from that, on average. */
	private static double[] brightnessSpread(Path shot) {
		return brightnessSpread(shot, 0.5);
	}

	/** The same over a band across the screen this far down (0 its top, 1 its bottom), a fifth of its height. */
	private static double[] brightnessSpread(Path shot, double down) {
		try {
			BufferedImage image = ImageIO.read(shot.toFile());
			int w = image.getWidth(), h = image.getHeight();
			int y0 = (int) Math.clamp(h * down - h * 0.1, 0, h - 1), y1 = (int) Math.clamp(h * down + h * 0.1, 0, h - 1);
			int x0 = w / 4, x1 = w * 3 / 4;
			List<Double> values = new ArrayList<>();

			for (int y = y0; y <= y1; y++) {
				for (int x = x0; x <= x1; x++) {
					int p = image.getRGB(x, y);
					values.add(((p >> 16 & 0xFF) + (p >> 8 & 0xFF) + (p & 0xFF)) / 3.0);
				}
			}

			double mean = values.stream().mapToDouble(Double::doubleValue).average().orElse(0);
			double apart = values.stream().mapToDouble(v -> Math.abs(v - mean)).average().orElse(0);
			return new double[] {mean, apart};
		} catch (IOException e) {
			throw new UncheckedIOException(e);
		}
	}
}
