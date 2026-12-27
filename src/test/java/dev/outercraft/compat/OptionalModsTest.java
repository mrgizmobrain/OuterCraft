package dev.outercraft.compat;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Stream;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Sodium, Iris and the others may not be there. What is written against one of them is in a package of its own ({@code client/compat} and
 * {@code client/mixin}, by mod), and the rest of the client goes there only after asking whether the mod is: without it none of those classes can
 * be loaded, and the game ends the moment one is wanted. (The tests in the game run with Sodium, and don't notice. On 2026-12-26 a chest past an edge
 * would have ended every game without it.)
 */
class OptionalModsTest {
	private static final Pattern FOR_A_MOD = Pattern.compile("import dev\\.outercraft\\.client\\.(?:compat|mixin)\\.[a-z]+\\.(\\w+);");
	private static final Pattern A_MODS_OWN = Pattern.compile("import (net\\.caffeinemc|net\\.irisshaders|com\\.seibel|me\\.cortex|xaero|journeymap)\\.[\\w.]+;");
	private static final Pattern ASKED = Pattern.compile("FoldedFaces\\.SODIUM|isModLoaded\\(\"\\w+\"\\)");
	/** So many lines before it is wanted, at most, it has been asked for. */
	private static final int LINES = 3;

	@Test
	void theRestOfTheClientAsksWhetherAModIsThere() throws IOException {
		List<String> wrong = new ArrayList<>();
		int uses = 0;

		try (Stream<Path> files = Files.walk(Path.of(System.getProperty("outercraft.project"), "src/client/java"))) {
			for (Path file : files.filter(f -> f.toString().endsWith(".java")).toList()) {
				if (file.toString().replace('\\', '/').matches(".*/client/(compat|mixin)/[a-z]+/.*")) {
					continue;
				}

				// (Comments may tell of any of them.)
				String code = Files.readString(file).replace("\r", "").replaceAll("(?s)/\\*.*?\\*/", "").replaceAll("(?m)(^|\\s)//.*$", "").replaceAll("\n\\s*\n", "\n");
				String[] lines = code.split("\n");

				if (A_MODS_OWN.matcher(code).find()) {
					wrong.add(file.getFileName() + " is written against another mod");
				}

				for (Matcher wanted = FOR_A_MOD.matcher(code); wanted.find();) {
					Pattern use = Pattern.compile("\\b" + wanted.group(1) + "\\b(?!;$)");

					for (int i = 0; i < lines.length; i++) {
						if (!lines[i].startsWith("import ") && use.matcher(lines[i]).find()) {
							uses++;

							if (!ASKED.matcher(String.join("\n", List.of(lines).subList(Math.max(0, i - LINES), i + 1))).find()) {
								wrong.add(file.getFileName() + ": " + lines[i].strip());
							}
						}
					}
				}
			}
		}

		assertEquals(List.of(), wrong, "wanted without asking whether the mod is there");
		assertTrue(uses >= 3, "nothing was looked at: " + uses);
	}
}
