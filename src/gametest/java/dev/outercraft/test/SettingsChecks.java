package dev.outercraft.test;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.function.Supplier;

import com.mojang.blaze3d.platform.InputConstants;
import org.joml.Vector3d;

import net.fabricmc.fabric.api.client.gametest.v1.context.ClientGameTestContext;
import net.fabricmc.fabric.api.client.gametest.v1.context.TestServerConnection;
import net.fabricmc.fabric.api.client.gametest.v1.context.TestServerContext;
import net.fabricmc.loader.api.FabricLoader;
import net.minecraft.client.CloudStatus;
import net.minecraft.client.Minecraft;
import net.minecraft.client.OptionInstance;
import net.minecraft.client.gui.components.OptionsList;
import net.minecraft.client.gui.navigation.ScreenRectangle;
import net.minecraft.client.gui.screens.PauseScreen;
import net.minecraft.client.gui.screens.options.OptionsScreen;
import net.minecraft.client.resources.sounds.SimpleSoundInstance;
import net.minecraft.client.resources.sounds.SoundInstance;
import net.minecraft.client.sounds.SoundEngine;
import net.minecraft.client.sounds.SoundManager;
import net.minecraft.locale.Language;
import net.minecraft.network.chat.Component;
import net.minecraft.sounds.SoundEvent;
import net.minecraft.util.StringRepresentable;

import dev.outercraft.OuterCraft;
import dev.outercraft.OuterCraftSounds;
import dev.outercraft.client.render.CloudShellRenderer;
import dev.outercraft.client.render.FarGroundRenderer;
import dev.outercraft.client.render.StarGlare;
import dev.outercraft.client.settings.ClientSettings;
import dev.outercraft.client.settings.ClientSettings.Clouds;
import dev.outercraft.client.settings.ClientSettings.GroundDetail;
import dev.outercraft.client.settings.ClientSettings.RoundWorlds;
import dev.outercraft.client.settings.SettingsScreen;
import dev.outercraft.pack.FlightReadout;
import dev.outercraft.universe.BodySpec;
import dev.outercraft.universe.UniverseDimension;

import static dev.outercraft.test.OuterCraftClientGameTest.check;
import static dev.outercraft.test.OuterCraftClientGameTest.command;
import static dev.outercraft.test.OuterCraftClientGameTest.describe;
import static dev.outercraft.test.OuterCraftClientGameTest.settle;
import static dev.outercraft.test.OuterCraftClientGameTest.teleport;

/** OuterCraft's own settings (2026-12-24): reached the way a player reaches them, kept, and each doing what it says. */
final class SettingsChecks {
	private SettingsChecks() {
	}

	static void run(ClientGameTestContext context, TestServerContext server, TestServerConnection connection) {
		command(server, "gamemode creative @p");
		checkTheScreen(context);
		checkClouds(context, server, connection);
		checkFarGround(context, server, connection);
		checkAtTheStar(context, server);
	}

	/** Out of the pause menu, through Options, to OuterCraft's page; a choice made there is written down, and read again. */
	private static void checkTheScreen(ClientGameTestContext context) {
		List<String> wordless = context.computeOnClient(mc -> wordless());
		check(wordless.isEmpty(), "every setting and each of its choices should have its words: " + wordless);

		context.setScreen(() -> new PauseScreen(true));
		context.clickScreenButton("menu.options");
		context.waitForScreen(OptionsScreen.class);
		context.takeScreenshot("settings-button-in-options");
		context.clickScreenButton("outercraft.settings.button");
		context.waitForScreen(SettingsScreen.class);
		context.takeScreenshot("settings-screen");
		click(context, ClientSettings.CLOUDS);
		context.clickScreenButton("gui.done");
		context.waitForScreen(OptionsScreen.class);
		context.setScreen(() -> null);

		Path file = FabricLoader.getInstance().getConfigDir().resolve("outercraft.json");
		String kept;

		try {
			kept = Files.readString(file);
		} catch (IOException e) {
			throw new UncheckedIOException("the settings should be written as their screen is left", e);
		}

		OuterCraft.LOGGER.info("Settings kept: {}", kept.replaceAll("\\s+", " "));
		check(kept.contains("\"clouds\": \"fancy\""), "a click should turn Clouds from the game's own setting to Fancy, and that be kept: " + kept);
		context.runOnClient(mc -> {
			ClientSettings.CLOUDS.set(Clouds.OFF);
			ClientSettings.load();
		});
		check(context.computeOnClient(mc -> ClientSettings.CLOUDS.get()) == Clouds.FANCY, "the settings should be read as they were written");

		// Round Worlds was only on or off once: who had them on has them as they were.
		check(kept.contains("\"round_worlds\": \"off\""), "Round Worlds should be off until a player wants them: " + kept);

		try {
			Files.writeString(file, kept.replace("\"round_worlds\": \"off\"", "\"round_worlds\": true"));
			context.runOnClient(mc -> ClientSettings.load());
			check(context.computeOnClient(mc -> ClientSettings.ROUND_WORLDS.get()) == RoundWorlds.SURFACE, "Round Worlds turned on by an earlier version should stay so");
			Files.writeString(file, kept);
			context.runOnClient(mc -> ClientSettings.load());
		} catch (IOException e) {
			throw new UncheckedIOException(e);
		}
	}

	/** Clicks a setting's button on their page. (It is in the page's list, where the framework's own search for a button does not look.) */
	private static void click(ClientGameTestContext context, OptionInstance<?> setting) {
		double[] at = context.computeOnClient(mc -> {
			OptionsList list = mc.gui.screen().children().stream().filter(OptionsList.class::isInstance).map(OptionsList.class::cast).findFirst().orElseThrow();
			ScreenRectangle button = list.findOption(setting).getRectangle();
			double scale = mc.getWindow().getGuiScale();
			return new double[] {(button.left() + button.width() / 2.0) * scale, (button.top() + button.height() / 2.0) * scale};
		});
		context.getInput().setCursorPos(at[0], at[1]);
		context.waitTick();
		context.getInput().pressMouse(InputConstants.MOUSE_BUTTON_LEFT);
		context.waitTick();
	}

	/** What has no words in the language file, of the settings and their choices. */
	private static List<String> wordless() {
		List<String> keys = new ArrayList<>();
		ClientSettings.all().forEach((name, option) -> {
			String key = "outercraft.settings." + name;
			keys.add(key);

			if (option.values() instanceof OptionInstance.Enum<?> choices && choices.values().getFirst() instanceof StringRepresentable) {
				for (Object choice : choices.values()) {
					String chosen = key + "." + ((StringRepresentable) choice).getSerializedName();
					keys.add(chosen);
					keys.add(chosen + ".about");
				}
			} else {
				keys.add(key + ".about");
			}
		});
		keys.removeIf(Language.getInstance()::has);
		return keys;
	}

	/** Clouds: as the game's are set, or otherwise whatever those are. */
	private static void checkClouds(ClientGameTestContext context, TestServerContext server, TestServerConnection connection) {
		command(server, "weather clear");
		command(server, "execute as @p run oc tp cradle top 20 20");
		settle(context, connection);
		server.runOnServer(OuterCraftClientGameTest::letPlayerHover);
		command(server, "execute as @p at @s run tp @s ~ ~25 ~ 0 -50");
		settle(context, connection);
		List<String> wrong = new ArrayList<>();

		for (CloudStatus games : new CloudStatus[] {CloudStatus.OFF, CloudStatus.FANCY}) {
			for (Clouds ours : Clouds.values()) {
				context.runOnClient(mc -> {
					mc.options.cloudStatus().set(games);
					ClientSettings.CLOUDS.set(ours);
				});
				context.waitTicks(20);
				int all = context.computeOnClient(mc -> CloudShellRenderer.nearQuadsDrawn), puffs = context.computeOnClient(mc -> CloudShellRenderer.puffQuadsDrawn);
				CloudStatus should = switch (ours) {
					case AS_THE_GAMES -> games;
					case FANCY -> CloudStatus.FANCY;
					case FAST -> CloudStatus.FAST;
					case OFF -> CloudStatus.OFF;
				};
				boolean right = all > 0 == (should != CloudStatus.OFF) && puffs > 0 == (should == CloudStatus.FANCY);
				OuterCraft.LOGGER.info("Clouds {} with the game's {}: {} quads overhead, {} of them puffs", ours, games, all, puffs);

				if (!right) {
					wrong.add(ours + " with the game's " + games + " gave " + all + " quads, " + puffs + " of them puffs");
				}
			}
		}

		context.runOnClient(mc -> {
			mc.options.cloudStatus().set(CloudStatus.FANCY);
			ClientSettings.CLOUDS.set(Clouds.AS_THE_GAMES);
		});
		check(wrong.isEmpty(), "clouds should be drawn as they are set: " + wrong);
	}

	/** Far ground: from the same place, 60 blocks over Cradle's ground, more and finer patches the higher its detail is set. */
	private static void checkFarGround(ClientGameTestContext context, TestServerContext server, TestServerConnection connection) {
		command(server, "execute as @p run oc tp cradle top 20 20");
		settle(context, connection);
		server.runOnServer(OuterCraftClientGameTest::letPlayerHover);
		command(server, "execute as @p at @s run tp @s ~ ~60 ~ 0 25");
		settle(context, connection);
		int[] patches = new int[GroundDetail.values().length], shrubs = new int[GroundDetail.values().length];

		for (GroundDetail detail : GroundDetail.values()) {
			context.runOnClient(mc -> ClientSettings.FAR_GROUND.set(detail));
			context.waitTicks(10);
			context.waitFor(mc -> FarGroundRenderer.groundWaiting() == 0, 1200);
			context.waitTicks(5);
			patches[detail.ordinal()] = context.computeOnClient(mc -> FarGroundRenderer.groundPiecesDrawn());
			shrubs[detail.ordinal()] = context.computeOnClient(mc -> FarGroundRenderer.plantPlanes());
			context.takeScreenshot("settings-far-ground-" + detail.getSerializedName());
		}

		context.runOnClient(mc -> ClientSettings.FAR_GROUND.set(GroundDetail.NORMAL));
		OuterCraft.LOGGER.info("Far ground from over Cradle: {} patches at low detail, {} at normal, {} at high; {}, {} and {} planes of grass and shrubs", patches[0], patches[1], patches[2],
				shrubs[0], shrubs[1], shrubs[2]);
		check(patches[0] > 0 && patches[0] < patches[1] && patches[1] < patches[2],
				"far ground should be in more patches the finer it is set: " + patches[0] + ", " + patches[1] + ", " + patches[2]);
		check(shrubs[0] == 0 && shrubs[1] > 1000 && shrubs[2] > 1.5 * shrubs[1],
				"grass and shrubs should stand on the far ground, farther off the finer it is set, and none at low detail: " + shrubs[0] + ", " + shrubs[1] + ", " + shrubs[2]);
	}

	/** Out in the star's space: the flight readout, and how loud the hum and the engines are; and close over its ground, its glare. */
	private static void checkAtTheStar(ClientGameTestContext context, TestServerContext server) {
		command(server, "execute as @p run oc tp lantern space");
		context.waitTicks(20);
		boolean shown = context.computeOnClient(SettingsChecks::hasReadout);
		context.runOnClient(mc -> ClientSettings.FLIGHT_READOUT.set(false));
		boolean shownWhenOff = context.computeOnClient(SettingsChecks::hasReadout);
		context.runOnClient(mc -> ClientSettings.FLIGHT_READOUT.set(true));
		check(shown && !shownWhenOff, "the flight readout should be there unless it is turned off: " + shown + ", " + shownWhenOff);

		float[] engine = heardAt(context, ClientSettings.ENGINES, OuterCraftSounds.ENGINE_LIGHTS), hum = heardAt(context, ClientSettings.SPACE_HUM, OuterCraftSounds.SPACE);
		OuterCraft.LOGGER.info("Heard as it comes, at half and off: an engine {}, {}, {}; the hum of space {}, {}, {}", engine[0], engine[1], engine[2], hum[0], hum[1], hum[2]);
		check(engine[0] > 0 && Math.abs(engine[1] - engine[0] / 2) < 0.01f && engine[2] == 0, "engines should be as loud as they are set");
		check(hum[0] > 0 && Math.abs(hum[1] - hum[0] / 2) < 0.01f && hum[2] < 0.001f, "the hum of space should be as loud as it is set");

		BodySpec star = server.computeOnServer(s -> UniverseDimension.universe(s.overworld())).star();
		// (From its middle. The command leaves you farther out than its glare reaches.)
		Vector3d near = star.spaceTransform().bodyToPlot(new Vector3d(0, 1.8 * star.halfWidth(), 0), new Vector3d());
		server.runOnServer(OuterCraftClientGameTest::letPlayerHover);
		teleport(server, near.x, near.y, near.z, 0, 0);
		context.waitTicks(30);
		String where = context.computeOnClient(mc -> describe(mc.player.getX(), mc.player.getY(), mc.player.getZ(), mc.player.onGround()));
		Supplier<Float> glare = () -> {
			context.waitTicks(3);
			return context.computeOnClient(mc -> StarGlare.lastShown);
		};
		float whole = glare.get();
		context.runOnClient(mc -> ClientSettings.STAR_GLARE.set(0.5));
		float half = glare.get();
		context.runOnClient(mc -> ClientSettings.STAR_GLARE.set(0.0));
		float none = glare.get();
		context.runOnClient(mc -> ClientSettings.STAR_GLARE.set(1.0));
		OuterCraft.LOGGER.info("The star's glare over the view: {} as it comes, {} at half, {} when off, {}", whole, half, none, where);
		check(whole > 0.02f && Math.abs(half - whole / 2) < 0.02f && none == 0, "the star's glare should be as strong as it is set: " + whole + ", " + half + ", " + none + ", " + where);
	}

	private static boolean hasReadout(Minecraft minecraft) {
		return FlightReadout.line(minecraft.player, Component.literal("Test"), 10, 0.1) != null;
	}

	/** How loud the game would play a sound right here with its setting at all, at half and off. */
	private static float[] heardAt(ClientGameTestContext context, OptionInstance<Double> setting, SoundEvent sound) {
		return context.computeOnClient(mc -> {
			// (Not placed in the world, so that neither distance nor the vacuum has a say.)
			SoundInstance instance = SimpleSoundInstance.forUI(sound, 1, 1);
			float[] heard = new float[3];

			try {
				Field engine = SoundManager.class.getDeclaredField("soundEngine");
				engine.setAccessible(true);
				Method volume = SoundEngine.class.getDeclaredMethod("calculateVolume", SoundInstance.class);
				volume.setAccessible(true);
				instance.getOrResolve(mc.getSoundManager());

				for (int i = 0; i < heard.length; i++) {
					setting.set(1 - i / 2.0);
					heard[i] = (float) volume.invoke(engine.get(mc.getSoundManager()), instance);
				}
			} catch (ReflectiveOperationException e) {
				throw new IllegalStateException(e);
			}

			setting.set(1.0);
			return heard;
		});
	}
}
