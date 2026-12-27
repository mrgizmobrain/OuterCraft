package dev.outercraft;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.TreeSet;
import java.util.UUID;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Collectors;
import java.util.stream.Stream;

import net.minecraft.SharedConstants;
import net.minecraft.server.Bootstrap;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Nothing of a world is left over for the next one: {@link WorldMemory} has it forgotten, and every static collection in the
 * sources is either one it has forgotten or one of those listed here as staying, with the reason why.
 */
class WorldMemoryTest {
	/** Those that stay, by why nobody need forget them. */
	private static final Map<String, List<String>> STAY = Map.of(
			"made once, the same in any world", List.of("BurntOut.STANDING", "BurntOut.WALL", "BurntOut.LANTERNS", "FarTrees.PLANTINGS", "GroundColors.OF",
					"PlanetBiome.BY_KEY", "PlanetBiome.BY_REAL_KEY", "WorldLook.SWAPS", "EditableStructures.BOUNDS", "ClientSettings.ALL", "PackTargets.COPIES", "CloudShellRenderer.NONE"),
			"measurements, begun anew by command", List.of("Costs.METERS", "Costs.TRAFFIC", "Costs.PAYLOAD_NAMES"),
			"gone with what they are kept by (weak)", List.of("BlackHole.OWED", "BlackHole.FLYING", "ForeignViews.GROUND", "FoldedFaces.BUILT_FOR"),
			"gathered anew every frame, or every tick", List.of("GatewaysOverPicture.GATES", "DistantBodies.COVERS", "DistantBodies.GLOWS_WAITING", "EclipseLight.taken",
					"FoldedBlockEntities.states", "FoldedBlockEntities.shadowStates", "FarGroundRenderer.folded", "FarGroundRenderer.BY_FACE", "FarGroundRenderer.shadowPieces", "ShootingStars.STREAKS", "EngineSound.GOING"),
			"let go with the game's renderer, which is told of each level", List.of("FoldedSodium.terrains", "FoldedSodium.folded", "DrawnSections.COLUMNS", "DrawnSections.AREAS",
					"FoldedFaces.chunks", "FoldedFaces.pendingChunks", "FoldedFaces.sections", "FoldedFaces.dirty", "FoldedFaces.frameDraws", "FoldedFaces.frameDrawFaces", "FoldedFaces.frameDrawFolds",
					"FoldedFaces.shown"),
			"of the resource packs or the shader pack in use, not of a world", List.of("SeamMeshing.TURNED", "SeamMeshing.TURNED_KEEPING_SHADE", "IrisTargets.MARKS", "IrisTargets.marksOf",
					"PackPrograms.chosen", "PackPrograms.CUBES"),
			"what forgets", List.of("WorldMemory.SERVER", "WorldMemory.CLIENT", "WorldMemory.WORLD", "WorldMemory.PLAYERS"),
			"buffers used again and again", List.of("FarAir.SETTINGS"));

	private static final Pattern FIELD = Pattern.compile("(?m)^\\t+(?=[^\\n(=]*\\bstatic\\b)((?:(?:public|private|protected|static|final|volatile|transient) )+)([^;=({]*?)\\b(\\w+)\\s*(=|;)");
	private static final Pattern COLLECTION = Pattern.compile("\\b\\w*(Map|Set|List|Queue|Deque|Collection)$");
	private static final Pattern CONSTANT = Pattern.compile("^(List|Set|Map|EnumSet)\\.(of|ofEntries|copyOf|range|allOf)\\(|\\.toList\\(\\)$|toUnmodifiable\\w+\\([^)]*\\)\\)$|^Collections\\.unmodifiable");
	private static final Pattern FORGETS = Pattern.compile("WorldMemory\\.of(?:Server|Players|Client|World)\\(");
	private static final Pattern CALL = Pattern.compile("\\b(?:([A-Z]\\w*)(?:\\.|::))?(\\w+)(?=\\(|\\b)");

	/** The sources, by class. */
	private static final Map<String, String> CODE = new TreeMap<>();

	@BeforeAll
	static void readTheSources() throws IOException {
		// (For the log, which one that fails to forget is noted in.)
		SharedConstants.tryDetectVersion();
		Bootstrap.bootStrap();
		Path project = Path.of(System.getProperty("outercraft.project"));

		for (String folder : List.of("src/main/java", "src/client/java")) {
			try (Stream<Path> files = Files.walk(project.resolve(folder))) {
				for (Path file : files.filter(f -> f.toString().endsWith(".java")).toList()) {
					CODE.put(file.getFileName().toString().replace(".java", ""),
							Files.readString(file).replace("\r", "").replaceAll("(?s)/\\*.*?\\*/", "").replaceAll("(?m)(^|\\s)//.*$", ""));
				}
			}
		}
	}

	@Test
	void whatIsKeptOfAWorldIsForgotten() {
		Set<String> kept = new TreeSet<>(), forgotten = forgotten();
		CODE.forEach((type, code) -> kept.addAll(collections(type, code)));
		assertTrue(kept.size() > 80, "the static collections should be found: " + kept);

		Set<String> stay = STAY.values().stream().flatMap(List::stream).collect(Collectors.toCollection(TreeSet::new));
		Set<String> nobodys = new TreeSet<>(kept);
		nobodys.removeAll(forgotten);
		nobodys.removeAll(stay);
		assertEquals(Set.of(), nobodys, "static collections that nobody forgets as a world closes: say who does (WorldMemory), or list why they stay");

		Set<String> gone = new TreeSet<>(stay);
		gone.removeAll(kept);
		assertEquals(Set.of(), gone, "listed as staying, but not there (any more)");
		stay.retainAll(forgotten);
		assertEquals(Set.of(), stay, "listed as staying, but forgotten");
	}

	/** A class's static collections that can change. */
	private static List<String> collections(String type, String code) {
		List<String> found = new ArrayList<>();
		Matcher field = FIELD.matcher(code);

		while (field.find()) {
			String declared = field.group(2).replaceAll("@[\\w.]+", "").replaceAll("<.*>", "").replaceAll("\\[\\]", "").strip();

			if (!COLLECTION.matcher(declared).find()) {
				continue;
			}

			// (Several in one declaration: each with what it starts as.)
			String rest = code.substring(field.start(3), end(code, field.start(3), ';'));

			for (String one : split(rest)) {
				String[] sides = one.split("=", 2);
				String start = sides.length > 1 ? sides[1].strip() : "";

				if (!field.group(1).contains("final") || !CONSTANT.matcher(start).find()) {
					found.add(type + "." + sides[0].strip());
				}
			}
		}

		return found;
	}

	/** The fields {@link WorldMemory} is told of where they are, and those named in what it is told to do, and in what that calls. */
	private static Set<String> forgotten() {
		Set<String> found = new HashSet<>();
		Deque<String[]> todo = new ArrayDeque<>();
		Set<String> done = new HashSet<>();

		CODE.forEach((type, code) -> {
			Matcher told = FORGETS.matcher(code);

			while (told.find()) {
				if (type.equals("WorldMemory")) {
					continue;
				}

				// Where a field starts as what it gives back: that field.
				String before = code.substring(code.lastIndexOf('\n', told.start()) + 1, told.start());
				Matcher name = Pattern.compile("(\\w+) = $").matcher(before);

				if (name.find()) {
					found.add(type + "." + name.group(1));
				} else {
					todo.add(new String[] {type, code.substring(told.end(), end(code, told.end(), ')'))});
				}
			}
		});

		while (!todo.isEmpty()) {
			String[] next = todo.poll();

			if (!done.add(next[0] + ":" + next[1])) {
				continue;
			}

			Matcher word = CALL.matcher(next[1]);

			while (word.find()) {
				// (What comes before the dot is a class, or else a field of this one: as of MESHES.clear().)
				boolean another = word.group(1) != null && CODE.containsKey(word.group(1));
				String type = another ? word.group(1) : next[0], name = word.group(1) != null && !another ? word.group(1) : word.group(2), code = CODE.get(type);
				found.add(type + "." + name);

				if (code != null) {
					Matcher method = Pattern.compile("\\bstatic [\\w<>.@ ]*\\b" + name + "\\([^)]*\\) \\{").matcher(code);

					if (method.find()) {
						todo.add(new String[] {type, code.substring(method.end(), end(code, method.end(), '}'))});
					}
				}
			}
		}

		return found;
	}

	/** Where a stretch of code ends: at the first of this character that is not in brackets of its own. */
	private static int end(String code, int from, char with) {
		int depth = 0;

		for (int i = from; i < code.length(); i++) {
			char c = code.charAt(i);

			if (c == '"' || c == '\'') {
				for (i++; code.charAt(i) != c; i++) {
					i += code.charAt(i) == '\\' ? 1 : 0;
				}
			} else if (depth == 0 && c == with) {
				return i;
			} else if (c == '(' || c == '{' || c == '[') {
				depth++;
			} else if (c == ')' || c == '}' || c == ']') {
				depth--;
			}
		}

		return code.length();
	}

	/** The parts of a declaration of several fields. */
	private static List<String> split(String declaration) {
		List<String> parts = new ArrayList<>();
		int depth = 0, start = 0;

		for (int i = 0; i < declaration.length(); i++) {
			char c = declaration.charAt(i);
			depth += c == '(' || c == '{' || c == '<' ? 1 : c == ')' || c == '}' || c == '>' && declaration.charAt(Math.max(0, i - 1)) != '-' ? -1 : 0;

			if (c == ',' && depth == 0) {
				parts.add(declaration.substring(start, i));
				start = i + 1;
			}
		}

		parts.add(declaration.substring(start));
		return parts;
	}

	@Test
	void eachIsForgottenInItsTime() {
		UUID one = new UUID(1, 2), other = new UUID(3, 4);
		Map<UUID, Integer> ofPlayers = WorldMemory.ofPlayers(new HashMap<>());
		Set<UUID> players = WorldMemory.ofPlayers(new HashSet<>());
		List<String> ofServer = WorldMemory.ofServer(new ArrayList<>());
		Set<String> ofClient = WorldMemory.ofClient(new HashSet<>());
		Map<String, String> ofWorld = WorldMemory.ofWorld(new HashMap<>());
		// (One that fails keeps none after it from being forgotten.)
		WorldMemory.ofServer(() -> {
			throw new IllegalStateException("on purpose, for a test");
		});
		List<String> after = WorldMemory.ofServer(new ArrayList<>());
		Runnable fill = () -> {
			ofPlayers.put(one, 1);
			ofPlayers.put(other, 2);
			players.addAll(List.of(one, other));
			ofServer.add("a");
			ofClient.add("b");
			ofWorld.put("c", "d");
			after.add("e");
		};

		fill.run();
		WorldMemory.playerLeft(one);
		assertEquals(Map.of(other, 2), ofPlayers, "only the one who left");
		assertEquals(Set.of(other), players, "only the one who left");
		assertFalse(ofServer.isEmpty() || ofClient.isEmpty() || ofWorld.isEmpty(), "a player leaving, the world goes on");

		// Leaving a world of one's own, its server still closing.
		WorldMemory.clientLeft(true);
		assertTrue(ofClient.isEmpty(), "the client left");
		assertFalse(ofServer.isEmpty() || ofWorld.isEmpty() || ofPlayers.isEmpty(), "its server is still closing");
		WorldMemory.serverStopped();
		assertTrue(ofServer.isEmpty() && ofWorld.isEmpty() && ofPlayers.isEmpty() && players.isEmpty() && after.isEmpty(), "the server has stopped");

		// Leaving another's.
		fill.run();
		WorldMemory.clientLeft(false);
		assertTrue(ofClient.isEmpty() && ofWorld.isEmpty(), "the client left another's world");
	}
}
