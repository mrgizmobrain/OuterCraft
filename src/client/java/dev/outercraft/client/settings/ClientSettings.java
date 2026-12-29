package dev.outercraft.client.settings;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParseException;
import com.google.gson.JsonPrimitive;
import com.mojang.serialization.JsonOps;
import org.jspecify.annotations.Nullable;

import net.fabricmc.loader.api.FabricLoader;
import net.minecraft.client.CloudStatus;
import net.minecraft.client.Minecraft;
import net.minecraft.client.OptionInstance;
import net.minecraft.client.gui.components.Tooltip;
import net.minecraft.network.chat.CommonComponents;
import net.minecraft.network.chat.Component;
import net.minecraft.util.StringRepresentable;

import dev.outercraft.OuterCraft;

/**
 * What players can set for themselves, in Options: how some of OuterCraft looks and sounds on their own computer. Kept in
 * {@code config/outercraft.json}; one missing there, or that makes no sense, is as it comes. What everyone in a world shares
 * is not here: its size is chosen as it is made, and whether asteroids strike is one of its game rules.
 *
 * <p>They are the game's own kind of option, which brings the buttons and sliders with it ({@link SettingsScreen}). A new one
 * needs its line here, one in the screen, and its texts: {@code outercraft.settings.<name>}, and what the pointer shows over it.
 */
public final class ClientSettings {
	/** Where planets, moons and stars are drawn as balls. */
	public enum RoundWorlds implements StringRepresentable {
		OFF("off"),
		/** Those in the sky, and the one the player is at while they are high over it. */
		SPACE("space"),
		/** That one all the way down to its ground too, but not from under that. */
		SURFACE("surface"),
		/** From there as well. */
		ALWAYS("always");

		private final String name;

		RoundWorlds(String name) {
			this.name = name;
		}

		@Override
		public String getSerializedName() {
			return name;
		}

		/** The next one, for who goes through them by a key. */
		public RoundWorlds next() {
			return values()[(ordinal() + 1) % values().length];
		}
	}

	/** How planets' clouds are drawn. */
	public enum Clouds implements StringRepresentable {
		AS_THE_GAMES("as_the_games"), FANCY("fancy"), FAST("fast"), OFF("off");

		private final String name;

		Clouds(String name) {
			this.name = name;
		}

		@Override
		public String getSerializedName() {
			return name;
		}
	}

	/** How fine the ground past the loaded chunks is drawn. */
	public enum GroundDetail implements StringRepresentable {
		LOW("low", 0.6, -1), NORMAL("normal", 1, 0), HIGH("high", 1.6, 1);

		private final String name;
		/** From how much farther off than usual it is drawn as finely. */
		public final double reach;
		/** The coarsest of its patches with plants on them; -1 for none. */
		public final int planted;

		GroundDetail(String name, double reach, int planted) {
			this.name = name;
			this.reach = reach;
			this.planted = planted;
		}

		@Override
		public String getSerializedName() {
			return name;
		}
	}

	private static final Gson GSON = new GsonBuilder().setPrettyPrinting().create();
	/** All of them, by their names in the file. */
	private static final Map<String, OptionInstance<?>> ALL = new LinkedHashMap<>();
	/** What the file says. */
	private static @Nullable JsonObject written;

	/** Where planets are drawn as balls (see {@link dev.outercraft.client.round.RoundSwitch}). */
	public static final OptionInstance<RoundWorlds> ROUND_WORLDS = choice("round_worlds", RoundWorlds.OFF, RoundWorlds.values());
	public static final OptionInstance<Clouds> CLOUDS = choice("clouds", Clouds.AS_THE_GAMES, Clouds.values());
	public static final OptionInstance<GroundDetail> FAR_GROUND = choice("far_ground", GroundDetail.NORMAL, GroundDetail.values());
	/** How strongly a star's light washes over the view close to it. */
	public static final OptionInstance<Double> STAR_GLARE = share("star_glare");
	/** The line above the hotbar while a pack or a Thruster fires. */
	public static final OptionInstance<Boolean> FLIGHT_READOUT = onOff("flight_readout", true);
	/** How loud Thrusters and Thruster Packs are. */
	public static final OptionInstance<Double> ENGINES = share("engines");
	/** How loud the hum out in space is. */
	public static final OptionInstance<Double> SPACE_HUM = share("space_hum");

	private ClientSettings() {
	}

	/** All of them, by their names. */
	public static Map<String, OptionInstance<?>> all() {
		return Collections.unmodifiableMap(ALL);
	}

	/** Whether planets' clouds are drawn now, and how: as set here, or in the game's Video Settings. */
	public static CloudStatus clouds() {
		return switch (CLOUDS.get()) {
			case AS_THE_GAMES -> Minecraft.getInstance().options.cloudStatus().get();
			case FANCY -> CloudStatus.FANCY;
			case FAST -> CloudStatus.FAST;
			case OFF -> CloudStatus.OFF;
		};
	}

	// --- Making them -------------------------------------------------------------------------------------

	private static OptionInstance<Boolean> onOff(String name, boolean usual) {
		return add(name, OptionInstance.createBoolean("outercraft.settings." + name, OptionInstance.cachedConstantTooltip(about(name)), usual));
	}

	/** One of several, each with its own text and its own words for the pointer. */
	private static <E extends Enum<E> & StringRepresentable> OptionInstance<E> choice(String name, E usual, E[] values) {
		return add(name, new OptionInstance<>("outercraft.settings." + name, value -> Tooltip.create(about(name + "." + value.getSerializedName())),
				(caption, value) -> Component.translatable("outercraft.settings." + name + "." + value.getSerializedName()),
				new OptionInstance.Enum<>(List.of(values), StringRepresentable.fromEnum(() -> values)), usual, OptionInstance.NO_ACTION));
	}

	/** How much of something, from off to all of it, which is how it comes. */
	private static OptionInstance<Double> share(String name) {
		return add(name, new OptionInstance<>("outercraft.settings." + name, OptionInstance.cachedConstantTooltip(about(name)),
				(caption, value) -> value == 0 ? CommonComponents.optionStatus(caption, false) : Component.translatable("options.percent_value", caption, (int) Math.round(value * 100)),
				OptionInstance.UnitDouble.INSTANCE, 1.0, OptionInstance.NO_ACTION));
	}

	private static Component about(String name) {
		return Component.translatable("outercraft.settings." + name + ".about");
	}

	private static <T> OptionInstance<T> add(String name, OptionInstance<T> option) {
		ALL.put(name, option);
		return option;
	}

	// --- Keeping them ------------------------------------------------------------------------------------

	private static Path file() {
		return FabricLoader.getInstance().getConfigDir().resolve(OuterCraft.MOD_ID + ".json");
	}

	/** Reads them, as the game starts. */
	public static void load() {
		if (!Files.exists(file())) {
			return;
		}

		try {
			JsonObject read = GSON.fromJson(Files.readString(file()), JsonObject.class);

			if (read != null) {
				written = read;
				ALL.forEach((name, option) -> set(option, name, read.get(name)));
			}
		} catch (IOException | JsonParseException e) {
			OuterCraft.LOGGER.warn("OuterCraft's settings in {} could not be read, so they are as they come", file(), e);
		}
	}

	private static <T> void set(OptionInstance<T> option, String name, @Nullable JsonElement value) {
		// (On or off until 2026-12-28, which was what is now one of its choices.)
		if (option == ROUND_WORLDS && value instanceof JsonPrimitive old && old.isBoolean()) {
			ROUND_WORLDS.set(old.getAsBoolean() ? RoundWorlds.SURFACE : RoundWorlds.OFF);
		} else if (value != null) {
			option.codec().parse(JsonOps.INSTANCE, value).resultOrPartial(problem -> OuterCraft.LOGGER.warn("OuterCraft's setting {} is as it comes: {}", name, problem))
					.ifPresent(option::set);
		}
	}

	/** Writes them down, if they are not what the file says. */
	public static void save() {
		JsonObject now = new JsonObject();
		ALL.forEach((name, option) -> now.add(name, json(option)));

		if (now.equals(written)) {
			return;
		}

		try {
			Files.createDirectories(file().getParent());
			Files.writeString(file(), GSON.toJson(now) + "\n");
			written = now;
		} catch (IOException e) {
			OuterCraft.LOGGER.warn("OuterCraft's settings could not be written to {}", file(), e);
		}
	}

	private static <T> JsonElement json(OptionInstance<T> option) {
		return option.codec().encodeStart(JsonOps.INSTANCE, option.get()).getOrThrow();
	}
}
