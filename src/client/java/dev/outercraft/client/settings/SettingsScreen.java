package dev.outercraft.client.settings;

import net.minecraft.client.Options;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.gui.screens.options.OptionsSubScreen;
import net.minecraft.network.chat.Component;

/** OuterCraft's own page of the game's Options: a button or slider for each of {@link ClientSettings}. */
public final class SettingsScreen extends OptionsSubScreen {
	public SettingsScreen(Screen lastScreen, Options options) {
		super(lastScreen, options, Component.translatable("outercraft.settings.title"));
	}

	@Override
	protected void addOptions() {
		list.addHeader(Component.translatable("outercraft.settings.sight"));
		list.addSmall(ClientSettings.ROUND_WORLDS, ClientSettings.CLOUDS, ClientSettings.FAR_GROUND, ClientSettings.STAR_GLARE, ClientSettings.FLIGHT_READOUT);
		list.addHeader(Component.translatable("outercraft.settings.sound"));
		list.addSmall(ClientSettings.ENGINES, ClientSettings.SPACE_HUM);
	}

	@Override
	public void removed() {
		super.removed();
		ClientSettings.save();
	}
}
