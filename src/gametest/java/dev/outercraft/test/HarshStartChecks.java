package dev.outercraft.test;

import java.util.List;
import java.util.Set;
import java.util.concurrent.CopyOnWriteArrayList;

import com.mojang.blaze3d.platform.InputConstants;

import net.fabricmc.fabric.api.client.gametest.v1.context.ClientGameTestContext;
import net.fabricmc.fabric.api.client.gametest.v1.context.TestServerConnection;
import net.fabricmc.fabric.api.client.gametest.v1.context.TestServerContext;
import net.fabricmc.fabric.api.client.gametest.v1.context.TestSingleplayerContext;
import net.fabricmc.fabric.api.client.gametest.v1.world.TestWorldSave;
import net.fabricmc.fabric.api.client.message.v1.ClientReceiveMessageEvents;
import net.minecraft.client.gui.components.CycleButton;
import net.minecraft.client.gui.navigation.ScreenRectangle;
import net.minecraft.client.gui.screens.TitleScreen;
import net.minecraft.client.gui.screens.worldselection.CreateWorldScreen;
import net.minecraft.client.gui.screens.worldselection.WorldCreationUiState;
import net.minecraft.core.BlockPos;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.tags.BlockTags;
import net.minecraft.world.level.levelgen.Heightmap;

import dev.outercraft.OuterCraft;
import dev.outercraft.client.ClientSystem;
import dev.outercraft.client.gui.WorldSizeScreen;
import dev.outercraft.environment.LocalAir;
import dev.outercraft.environment.LocalDay;
import dev.outercraft.universe.Frame;
import dev.outercraft.universe.HarshStart;
import dev.outercraft.universe.PlanetDescription;
import dev.outercraft.universe.PlanetType;
import dev.outercraft.universe.SolarTime;
import dev.outercraft.universe.Universe;
import dev.outercraft.universe.UniverseClock;
import dev.outercraft.universe.UniverseDimension;
import dev.outercraft.universe.WorldScale;
import dev.outercraft.worldgen.UniverseChunkGenerator;

import static dev.outercraft.test.OuterCraftClientGameTest.check;
import static dev.outercraft.test.OuterCraftClientGameTest.command;
import static dev.outercraft.test.OuterCraftClientGameTest.pickUniverseWorldType;

/**
 * A harsh start ({@link HarshStart}, 2026-12-25): chosen on the world type's Customize screen; a world made with it begins on
 * another star's desert planet, in the morning, among trees, its thin air running a player's down; who dies comes back there;
 * and so it is when the world is opened again, a newcomer told only once.
 */
final class HarshStartChecks {
	private static final List<String> HEARD = new CopyOnWriteArrayList<>();
	/** What a newcomer to any world of ours is told. */
	private static final String WHERE_NEXT = "Press L to see what there is to do and where to go next.";

	private HarshStartChecks() {
	}

	static void run(ClientGameTestContext context) {
		ClientReceiveMessageEvents.GAME.register((message, overlay) -> HEARD.add(message.getString()));
		theScreen(context);
		HEARD.clear();
		TestWorldSave save;
		String told;

		try (TestSingleplayerContext world = context.worldBuilder().adjustSettings(HarshStartChecks::useHarshStart).create()) {
			TestServerContext server = world.getServer();
			HarshStart.Place place = server.computeOnServer(HarshStartChecks::place);
			told = "You start on " + place.body().name();
			OuterCraft.LOGGER.info("A harsh start: {}, {}; on its {} face at {}, {}", place.body().name(), PlanetDescription.phrase(place.system().traits(place.body())).getString(),
					place.face().friendlyName(), place.x(), place.z());
			begins(context, server, world.getConnection(), place);
			check(HEARD.stream().filter(line -> line.startsWith(told)).count() == 1, "a newcomer should be told where they are: " + HEARD);
			check(HEARD.stream().anyMatch(line -> line.contains("Lantern")), "and where Cradle is: " + HEARD);
			check(HEARD.stream().filter(WHERE_NEXT::equals).count() == 1, "and where to see what to do: " + HEARD);
			HEARD.forEach(line -> check(!line.contains("outercraft."), "in words: " + line));
			dies(context, server, place);
			check(HEARD.stream().filter(line -> line.startsWith(told)).count() == 1, "one who comes back to life is not a newcomer: " + HEARD);
			save = world.getWorldSave();
		}

		HEARD.clear();

		try (TestSingleplayerContext world = save.open()) {
			TestServerContext server = world.getServer();
			world.getConnection().waitForChunksRender();
			HarshStart.Place place = server.computeOnServer(HarshStartChecks::place);
			check(told.equals("You start on " + place.body().name()), "the world should keep its harsh start when it is opened again: " + place.body().name());
			stands(context, server, place, "opened again");
			check(HEARD.stream().noneMatch(line -> line.startsWith(told) || line.equals(WHERE_NEXT)), "one who has been here is not a newcomer: " + HEARD);
		}
	}

	/** The OuterCraft world type with a harsh start, in survival. */
	static void useHarshStart(WorldCreationUiState state) {
		pickUniverseWorldType(state);
		WorldSizeScreen.useSize(state, WorldScale.DEFAULT, WorldScale.ORBITS_DEFAULT, true);
		state.setGameMode(WorldCreationUiState.SelectedGameMode.SURVIVAL);
	}

	/** The button on the Customize screen: turned to the harsh start, that is what the world gets, and what the screen shows when opened again. */
	private static void theScreen(ClientGameTestContext context) {
		context.runOnClient(mc -> CreateWorldScreen.openFresh(mc, () -> mc.gui.setScreen(new TitleScreen())));
		context.waitForScreen(CreateWorldScreen.class);
		context.runOnClient(mc -> pickUniverseWorldType(((CreateWorldScreen) mc.gui.screen()).getUiState()));
		check(!harshChosen(context), "a world should begin on Cradle unless asked otherwise");
		customize(context);
		context.takeScreenshot("harsh-start-customize-before");
		double[] at = context.computeOnClient(mc -> {
			ScreenRectangle button = mc.gui.screen().children().stream().filter(CycleButton.class::isInstance).map(CycleButton.class::cast).findFirst().orElseThrow().getRectangle();
			double scale = mc.getWindow().getGuiScale();
			return new double[] {(button.left() + button.width() / 2.0) * scale, (button.top() + button.height() / 2.0) * scale};
		});
		context.getInput().setCursorPos(at[0], at[1]);
		context.waitTick();
		context.getInput().pressMouse(InputConstants.MOUSE_BUTTON_LEFT);
		context.waitTicks(2);
		context.takeScreenshot("harsh-start-customize");
		context.clickScreenButton("gui.done");
		context.waitForScreen(CreateWorldScreen.class);
		check(harshChosen(context), "the button should give the world a harsh start");
		customize(context);
		boolean shown = context.computeOnClient(mc -> mc.gui.screen().children().stream().filter(CycleButton.class::isInstance).map(CycleButton.class::cast)
				.findFirst().orElseThrow().getValue().equals(true));
		check(shown, "the screen should show what was chosen when it is opened again");
		context.clickScreenButton("gui.cancel");
		context.waitForScreen(CreateWorldScreen.class);
		context.runOnClient(mc -> mc.gui.screen().onClose());
		context.waitForScreen(TitleScreen.class);
	}

	private static void customize(ClientGameTestContext context) {
		context.runOnClient(mc -> {
			CreateWorldScreen create = (CreateWorldScreen) mc.gui.screen();
			mc.gui.setScreen(create.getUiState().getPresetEditor().createEditScreen(create, create.getUiState().getSettings()));
		});
		context.waitForScreen(WorldSizeScreen.class);
		context.waitTicks(2);
	}

	private static boolean harshChosen(ClientGameTestContext context) {
		return context.computeOnClient(mc -> ((CreateWorldScreen) mc.gui.screen()).getUiState().getSettings().selectedDimensions().overworld() instanceof UniverseChunkGenerator generator
				&& generator.harshStart());
	}

	/** Where the world begins, by its seed. */
	private static HarshStart.Place place(MinecraftServer server) {
		check(server.overworld().getChunkSource().getGenerator() instanceof UniverseChunkGenerator generator && generator.harshStart(), "the world should have a harsh start");
		return HarshStart.of(UniverseDimension.universe(server.overworld()));
	}

	/** The first minutes: there, by day, with trees about, its air running down. */
	private static void begins(ClientGameTestContext context, TestServerContext server, TestServerConnection connection, HarshStart.Place place) {
		stands(context, server, place, "at first");
		double[] now = server.computeOnServer(s -> {
			ServerLevel level = s.overworld();
			ServerPlayer player = s.getPlayerList().getPlayers().get(0);
			return new double[] {LocalDay.at(player.getX(), player.getY(), player.getZ(), UniverseClock.time(level)), LocalAir.airAround(player) == PlanetType.Air.THIN ? 1 : 0};
		});
		OuterCraft.LOGGER.info("  it is {} there; the air is thin: {}", SolarTime.clock(now[0]), now[1] == 1);
		check(now[0] > 0 && now[0] < 7000, "it should be morning: " + SolarTime.clock(now[0]));
		check(now[1] == 1, "its air should be thin");
		connection.waitForChunksRender();
		context.waitTicks(60);
		context.takeScreenshot("harsh-start");
		int leaves = server.computeOnServer(s -> {
			ServerLevel level = s.overworld();
			BlockPos at = s.getPlayerList().getPlayers().get(0).blockPosition();
			int count = 0;

			for (int dx = -48; dx <= 48; dx++) {
				for (int dz = -48; dz <= 48; dz++) {
					int x = at.getX() + dx, z = at.getZ() + dz;
					count += level.getBlockState(new BlockPos(x, level.getHeight(Heightmap.Types.MOTION_BLOCKING, x, z) - 1, z)).is(BlockTags.LEAVES) ? 1 : 0;
				}
			}

			return count;
		});
		OuterCraft.LOGGER.info("  within 48 blocks {} columns are under leaves", leaves);
		check(leaves >= 25, "there should be trees near by: " + leaves + " columns under leaves");
		int before = context.computeOnClient(mc -> mc.player.getAirSupply());
		context.waitTicks(200);
		int after = context.computeOnClient(mc -> mc.player.getAirSupply());
		OuterCraft.LOGGER.info("  a player's air ran from {} to {} in 10 seconds at rest", before, after);
		check(before - after >= 15 && before - after <= 60, "thin air should run a player's air down slowly: " + before + " to " + after);
	}

	/** On that planet and that face, and the client knows its system. */
	private static void stands(ClientGameTestContext context, TestServerContext server, HarshStart.Place place, String when) {
		context.waitFor(mc -> ClientSystem.current().system() == place.system().system(), 200);
		String where = server.computeOnServer(s -> {
			ServerPlayer player = s.getPlayerList().getPlayers().get(0);
			Frame frame = Universe.layout().frameAt(player.getX(), player.getY(), player.getZ());
			return frame == null ? "nowhere" : frame.body().name() + " " + frame.face();
		});
		OuterCraft.LOGGER.info("  {}: on {}", when, where);
		check(where.equals(place.body().name() + " " + place.face()), "the player should be on " + place.body().name() + "'s " + place.face() + " face " + when + ", is on " + where);
	}

	/** Killed out in the world, one comes back to life on the same planet. */
	private static void dies(ClientGameTestContext context, TestServerContext server, HarshStart.Place place) {
		command(server, "execute as @p at @s run oc go home");
		context.waitFor(mc -> ClientSystem.current().isHome(), 400);
		// (Long enough on Cradle's ground for it to be noticed.)
		context.waitTicks(45);
		AdvancementChecks.checkGiven(server, Set.of("harsh"));
		command(server, "kill @p");
		context.waitFor(mc -> mc.player.isDeadOrDying(), 100);
		context.runOnClient(mc -> mc.player.respawn());
		context.waitFor(mc -> !mc.player.isDeadOrDying(), 400);
		context.waitTicks(20);
		stands(context, server, place, "back to life");
	}
}
