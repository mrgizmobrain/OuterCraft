package dev.outercraft.text;

import java.util.List;
import java.util.Locale;

import org.jspecify.annotations.Nullable;

import net.minecraft.network.chat.CommonComponents;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.MutableComponent;

import dev.outercraft.galaxy.Galaxy;
import dev.outercraft.galaxy.GalaxyShape;
import dev.outercraft.math.CubeFace;
import dev.outercraft.universe.PlanetType;

/**
 * What players are told, in the pieces many messages share: times, distances, and what the sides of a world and the kinds
 * of worlds, stars and galaxies are called.
 *
 * <p>Everything a player reads comes from the language file ({@code assets/outercraft/lang/en_us.json}), so that it can be
 * translated; {@code LanguageTest} checks that nothing is missing from it. Only diagnostics stay in the code, in English,
 * as the game's own F3 screen does: OuterCraft's F3 lines, {@code /oc perf} and {@code /oc planet traits}.
 *
 * <p>Safe from any thread.
 */
public final class Words {
	private Words() {
	}

	/** A command's message, by its key past {@code commands.outercraft.}. */
	public static MutableComponent command(String key, Object... args) {
		return Component.translatable("commands.outercraft." + key, args);
	}

	// --- Numbers and times ---------------------------------------------------------------------------

	/** Numbers as they are shown, the same in every language; {@code format} is {@link String#format}'s. */
	public static String number(String format, Object... numbers) {
		return String.format(Locale.ROOT, format, numbers);
	}

	/** A distance in blocks, with thousands set apart. */
	public static String blocks(double distance) {
		return number("%,.0f", distance);
	}

	/** A number of game ticks as minutes, or hours once it is more than two. */
	public static Component time(double ticks) {
		double minutes = ticks / 20 / 60;

		if (!Double.isFinite(minutes)) {
			return Component.translatable("outercraft.time.never");
		}

		return minutes < 120 ? Component.translatable("outercraft.time.minutes", number("%.1f", minutes))
				: Component.translatable("outercraft.time.hours", number("%.1f", minutes / 60));
	}

	/** A number of game ticks briefly: minutes ("12.3 min"), or hours once more than two ("15.2 h"). */
	public static Component briefTime(double ticks) {
		double minutes = ticks / 20 / 60;

		if (!Double.isFinite(minutes)) {
			return Component.translatable("outercraft.time.never");
		}

		return minutes < 120 ? Component.translatable("outercraft.time.minutes.brief", number("%.1f", minutes))
				: Component.translatable("outercraft.time.hours.brief", number("%.1f", minutes / 60));
	}

	/** How long until something is, in ticks: seconds under two minutes, else as {@link #time}. */
	public static Component timeLeft(double ticks) {
		double seconds = Math.max(0, ticks) / 20;
		return seconds < 120 ? Component.translatable("outercraft.time.seconds", number("%.0f", seconds)) : time(ticks);
	}

	// --- What things are called ----------------------------------------------------------------------

	/** A side of a world: "top", "east". */
	public static Component face(CubeFace face) {
		return Component.translatable("outercraft.face." + face.friendlyName());
	}

	/** A kind of world: "ocean world". */
	public static Component world(PlanetType type) {
		return Component.translatable("outercraft.world.type." + key(type));
	}

	/** A word or two for a world's air, as in "desert world, thin air". */
	public static Component air(PlanetType.Air air) {
		return Component.translatable("outercraft.air." + key(air));
	}

	/** A sentence about a world's air. */
	public static Component aboutAir(PlanetType.Air air) {
		return Component.translatable("outercraft.air." + key(air) + ".about");
	}

	/** A kind of star, with its article in languages that have one: "a red dwarf". */
	public static Component star(Galaxy.Kind kind) {
		return Component.translatable("outercraft.star." + key(kind));
	}

	/** A kind of galaxy, with its article in languages that have one: "a spiral galaxy". */
	public static Component galaxy(GalaxyShape.Type type) {
		return Component.translatable("outercraft.galaxy.type." + key(type));
	}

	/** A galaxy by its number: "home galaxy", "galaxy 7". */
	public static Component galaxy(int number) {
		return number == 0 ? Component.translatable("outercraft.galaxy.home") : Component.translatable("outercraft.galaxy.numbered", number);
	}

	private static String key(Enum<?> value) {
		return value.name().toLowerCase(Locale.ROOT);
	}

	// --- Putting pieces together ---------------------------------------------------------------------

	/** "a, b, c". */
	public static Component commas(List<? extends Component> parts) {
		return parts.stream().map(part -> (Component) part).reduce((all, next) -> Component.translatable("outercraft.list.comma", all, next)).orElse(Component.empty());
	}

	/** "a, b and c". */
	public static Component list(List<? extends Component> parts) {
		return parts.size() < 2 ? commas(parts)
				: Component.translatable("outercraft.list.and", commas(parts.subList(0, parts.size() - 1)), parts.getLast());
	}

	/** Sentences one after another; those that are null are left out. */
	public static MutableComponent sentences(@Nullable Component... sentences) {
		MutableComponent all = Component.empty();

		for (Component sentence : sentences) {
			if (sentence == null) {
				continue;
			}

			if (!all.getSiblings().isEmpty()) {
				all.append(CommonComponents.SPACE);
			}

			all.append(sentence);
		}

		return all;
	}
}
