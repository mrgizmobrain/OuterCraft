package dev.outercraft.text;

import java.io.IOException;
import java.io.InputStream;
import java.io.UncheckedIOException;
import java.util.HashMap;
import java.util.Map;

import net.minecraft.locale.Language;
import net.minecraft.network.chat.FormattedText;
import net.minecraft.util.FormattedCharSequence;

/** OuterCraft's texts for unit tests, which run outside the game, where only the game's own are read. */
public final class English {
	private static Map<String, String> texts;

	private English() {
	}

	/** Has {@code Component.getString()} give OuterCraft's texts from now on; returns them, by their keys. */
	public static synchronized Map<String, String> load() {
		if (texts != null) {
			return texts;
		}

		Map<String, String> read = new HashMap<>();

		try (InputStream file = English.class.getResourceAsStream("/assets/outercraft/lang/en_us.json")) {
			Language.loadFromJson(file, read::put);
		} catch (IOException e) {
			throw new UncheckedIOException(e);
		}

		Language game = Language.getInstance();
		texts = Map.copyOf(read);
		Language.inject(new Language() {
			@Override
			public String getOrDefault(String key, String otherwise) {
				String text = texts.get(key);
				return text != null ? text : game.getOrDefault(key, otherwise);
			}

			@Override
			public boolean has(String key) {
				return texts.containsKey(key) || game.has(key);
			}

			@Override
			public boolean isDefaultRightToLeft() {
				return false;
			}

			@Override
			public FormattedCharSequence getVisualOrder(FormattedText text) {
				return game.getVisualOrder(text);
			}
		});
		return texts;
	}
}
