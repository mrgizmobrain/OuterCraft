package dev.outercraft.text;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.TreeSet;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Stream;

import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import net.minecraft.locale.Language;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.contents.TranslatableContents;

import dev.outercraft.galaxy.Galaxy;
import dev.outercraft.galaxy.GalaxyShape;
import dev.outercraft.math.CubeFace;
import dev.outercraft.universe.PlanetDescription;
import dev.outercraft.universe.PlanetType;
import dev.outercraft.worldgen.EditableStructures;
import dev.outercraft.worldgen.TerrainRecipe;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * What players read is all in the language file: every text the code names is there, with a place for each thing it is
 * given; none is there that nothing names; and none is written into the code itself. (Read from the sources: a key that is
 * missing would show only when its message does.)
 */
class LanguageTest {
	private static final Pattern CALL = Pattern.compile("\\b(translatable|Words\\.command|literal)\\(");
	private static final Pattern STRING = Pattern.compile("\"((?:[^\"\\\\]|\\\\.)*)\"");
	private static final Pattern PLACE = Pattern.compile("%(?:(\\d+)\\$)?s");
	private static final String COMMANDS = "commands.outercraft.";

	private static Map<String, String> texts;
	private static final List<Call> CALLS = new ArrayList<>();

	/** A call that makes a text, with its arguments as they are written. */
	private record Call(String where, String method, List<String> arguments) {
		/** The strings written in its first argument. */
		List<String> strings() {
			return arguments.isEmpty() ? List.of() : STRING.matcher(arguments.getFirst()).results().map(found -> found.group(1)).toList();
		}

		/** Whether the key is put together from pieces, so that only its beginning is known. */
		boolean inPieces() {
			return STRING.matcher(arguments.getFirst()).replaceAll("").contains("+");
		}

		/** The keys it may name, or if it is {@link #inPieces}, what the one it names begins with. */
		List<String> keys() {
			List<String> strings = inPieces() && !strings().isEmpty() ? strings().subList(0, 1) : strings();
			return strings.stream().map(string -> (method.equals("translatable") ? "" : COMMANDS) + string).toList();
		}
	}

	@BeforeAll
	static void readTheSources() throws IOException {
		texts = English.load();
		Path project = Path.of(System.getProperty("outercraft.project"));

		for (String folder : List.of("src/main/java", "src/client/java")) {
			try (Stream<Path> files = Files.walk(project.resolve(folder))) {
				for (Path file : files.filter(f -> f.toString().endsWith(".java")).toList()) {
					String code = Files.readString(file);
					Matcher call = CALL.matcher(code);

					while (call.find()) {
						CALLS.add(new Call(file.getFileName() + ":" + (1 + code.substring(0, call.start()).chars().filter(c -> c == '\n').count()), call.group(1),
								arguments(code, call.end())));
					}
				}
			}
		}

		assertTrue(CALLS.stream().filter(call -> !call.method().equals("literal")).count() > 150, "the texts named in the code should be found: " + CALLS.size());
	}

	/** The arguments of a call, from just past its opening parenthesis. */
	private static List<String> arguments(String code, int from) {
		List<String> arguments = new ArrayList<>();
		int depth = 0, start = from;

		for (int i = from; i < code.length(); i++) {
			char c = code.charAt(i);

			if (c == '"' || c == '\'') {
				for (i++; code.charAt(i) != c; i++) {
					i += code.charAt(i) == '\\' ? 1 : 0;
				}
			} else if (c == '(' || c == '{' || c == '[') {
				depth++;
			} else if ((c == ')' || c == '}' || c == ']') && depth-- == 0) {
				if (i > start) {
					arguments.add(code.substring(start, i).strip());
				}

				return arguments;
			} else if (c == ',' && depth == 0) {
				arguments.add(code.substring(start, i).strip());
				start = i + 1;
			}
		}

		throw new IllegalStateException("A call without an end");
	}

	@Test
	void everyTextNamedIsThereWithAPlaceForEachThingItIsGiven() {
		List<String> wrong = new ArrayList<>();

		for (Call call : CALLS) {
			if (call.method().equals("literal") || call.arguments().isEmpty() || call.keys().isEmpty()) {
				continue;
			}

			if (call.inPieces()) {
				String start = call.keys().getFirst();

				if (texts.keySet().stream().noneMatch(key -> key.startsWith(start)) && !Language.getInstance().has(start + "1")) {
					wrong.add(call.where() + ": nothing begins with " + start);
				}

				continue;
			}

			int places = 0;

			for (String key : call.keys()) {
				if (!Language.getInstance().has(key)) {
					wrong.add(call.where() + ": " + key + " is missing");
				}

				places = Math.max(places, places(Language.getInstance().getOrDefault(key)));
			}

			if (places != call.arguments().size() - 1) {
				wrong.add(call.where() + ": " + call.keys() + " has places for " + places + " things, and is given " + (call.arguments().size() - 1));
			}
		}

		assertEquals(List.of(), wrong);
	}

	/** How many things a text has places for. */
	private static int places(String text) {
		int next = 0, most = 0;
		Matcher place = PLACE.matcher(text.replace("%%", ""));

		while (place.find()) {
			most = Math.max(most, place.group(1) != null ? Integer.parseInt(place.group(1)) : ++next);
		}

		return most;
	}

	@Test
	void noTextIsThereThatNothingNames() {
		TreeSet<String> unused = new TreeSet<>(texts.keySet().stream().filter(key -> key.startsWith("outercraft.") || key.startsWith(COMMANDS)).toList());

		for (Call call : CALLS) {
			if (call.method().equals("literal") || call.arguments().isEmpty()) {
				continue;
			}

			for (String key : call.keys()) {
				if (!call.inPieces()) {
					unused.remove(key);
				} else if (!key.equals(COMMANDS)) {
					unused.removeIf(text -> text.startsWith(key));
				}
			}
		}

		assertEquals(new TreeSet<>(), unused);
	}

	@Test
	void noTextIsWrittenIntoTheCode() {
		List<String> written = CALLS.stream().filter(call -> call.method().equals("literal"))
				.filter(call -> call.strings().stream().anyMatch(string -> string.replaceAll("\\\\.|%\\S+", "").matches("(?s).*\\p{L}{2}.*")))
				// (A command's own words, as in "/oc where", are no texts.)
				.filter(call -> !call.where().startsWith("OuterCraftCommands") && !call.where().startsWith("GalaxyCommands")
						|| call.arguments().getFirst().contains(" ")).map(call -> call.where() + ": " + call.arguments()).toList();
		assertEquals(List.of(), written);
	}

	@Test
	void everyKindOfThingHasAName() {
		List<Component> names = new ArrayList<>();
		names.addAll(Arrays.stream(CubeFace.ALL).map(Words::face).toList());
		names.addAll(Arrays.stream(PlanetType.values()).map(Words::world).toList());
		names.addAll(Arrays.stream(PlanetType.Air.values()).map(Words::air).toList());
		names.addAll(Arrays.stream(PlanetType.Air.values()).map(Words::aboutAir).toList());
		names.addAll(Arrays.stream(Galaxy.Kind.values()).map(Words::star).toList());
		names.addAll(Arrays.stream(GalaxyShape.Type.values()).map(Words::galaxy).toList());
		names.addAll(Arrays.stream(TerrainRecipe.Landform.values()).map(PlanetDescription::landform).toList());
		names.addAll(Arrays.stream(EditableStructures.Kind.values()).map(EditableStructures.Kind::displayName).toList());
		List<String> missing = names.stream().map(name -> ((TranslatableContents) name.getContents()).getKey()).filter(key -> !texts.containsKey(key)).toList();
		assertEquals(List.of(), missing);
	}

	@Test
	void timesDistancesAndListsReadAsTheyShould() {
		assertEquals("12.3 minutes", Words.time(12.3 * 1200).getString());
		assertEquals("2.5 hours", Words.time(150 * 1200).getString());
		assertEquals("never", Words.time(Double.POSITIVE_INFINITY).getString());
		assertEquals("12.3 min", Words.briefTime(12.3 * 1200).getString());
		assertEquals("45 seconds", Words.timeLeft(900).getString());
		assertEquals("0 seconds", Words.timeLeft(-5).getString());
		assertEquals("1,234,567", Words.blocks(1_234_567.4));
		Component a = Component.literal("a"), b = Component.literal("b"), c = Component.literal("c");
		assertEquals("a, b and c", Words.list(List.of(a, b, c)).getString());
		assertEquals("a and b", Words.list(List.of(a, b)).getString());
		assertEquals("a", Words.list(List.of(a)).getString());
		assertEquals("a, b, c", Words.commas(List.of(a, b, c)).getString());
		assertEquals("a b", Words.sentences(a, null, b).getString());
	}
}
