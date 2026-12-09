package dev.outercraft.compat.shaderpacks;

import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Rewrites of shader packs' source, made as Iris loads a pack (after its own preprocessing), for what a
 * pack works out in a way that can't hold in the universe. Pure text, so it can be tested alone.
 *
 * <p>The sun: packs of BSL's family (BSL, Complementary, Solas) work it out from the time of day alone,
 * on the game's fixed arc from east to west, as {@code (gbufferModelView * vec4(vec3(-sin(a), cos(a) * r) *
 * 2000.0, 1.0)).xyz}, and never read {@code sunPosition}. In the universe the star is elsewhere (on a
 * tilted path, low near the poles, along each face's own axes), which OuterCraft gives Iris's
 * {@code sunPosition} (see {@code CelestialUniformsMixin}); so there each such sun is made to read it,
 * through a uniform of OuterCraft's own that says when ({@link #REAL_SUN}). Elsewhere the pack's own
 * sun is kept as it was.
 *
 * <p>Up: the same packs take up from the view matrix ({@code gbufferModelView[1].xyz}, the world's y), and
 * whether it is day from how high the sun is against it. In a body's space the world's y is no one's up, so
 * their day and night came out anyhow (a planet's night side lit from behind it, its day side in moonlight,
 * seen on 2026-12-08); so each such up is made to read OuterCraft's ({@link #UP}): away from the body below
 * in its space, the world's y as before on a face.
 *
 * <p>The air's fog: packs fog what is far off by its distance and by how high it is against the world's sea
 * level, which in a body's space (where its ground lies anywhere) hid a planet under haze. Where a pack keeps
 * that fog in functions of its own (Complementary's), each is made to fog as much as there is air where the
 * camera is ({@link #SPACE}): as before on the ground, thinning going up, none in space.
 */
public final class PackSourcePatches {
	/** A float uniform, 1 while the real star should be used (in the universe), else 0. */
	public static final String REAL_SUN = "outercraft_realSun";
	/** A vec3 uniform: which way is up at the camera, in view space (see {@code CelestialUniformsMixin}). */
	public static final String UP = "outercraft_up";

	/** How many stages have had their sun rewritten since the game started (for tests). */
	public static final java.util.concurrent.atomic.AtomicInteger SUNS_PATCHED = new java.util.concurrent.atomic.AtomicInteger();
	/** A float uniform: how far toward space's black the sky is at the camera, 0 to 1 (the air's thinning, see {@code AtmosphereSky}). */
	public static final String SPACE = "outercraft_space";

	/** How many stages have had their up rewritten since the game started (for tests). */
	public static final java.util.concurrent.atomic.AtomicInteger UPS_PATCHED = new java.util.concurrent.atomic.AtomicInteger();
	/** How many stages have had their air's fog thinned since the game started (for tests). */
	public static final java.util.concurrent.atomic.AtomicInteger FOGS_PATCHED = new java.util.concurrent.atomic.AtomicInteger();

	/**
	 * The air's fog in packs known to have it in functions of its own: Complementary's atmospheric and border fog
	 * (which in a planet's space laid a brown haze over all of it, seen on 2026-12-08).
	 */
	private static final Pattern FOG_FUNCTION = Pattern.compile("\\bvoid\\s+(DoAtmosphericFog|DoBorderFog)\\s*\\(([^)]*)\\)\\s*\\{");

	/** The start of a sun worked out from the time of day: the view matrix turning a point on the game's arc. */
	private static final Pattern SUN_FROM_TIME = Pattern.compile("gbufferModelView\\s*\\*\\s*vec4\\s*\\(\\s*vec3\\s*\\(\\s*-\\s*sin\\s*\\(");
	private static final Pattern DECLARES_SUN = Pattern.compile("uniform\\s+vec3\\s+sunPosition\\s*;");
	/** Up worked out from the view matrix: its second column, the world's y in view space. */
	private static final Pattern UP_FROM_VIEW = Pattern.compile("gbufferModelView\\s*\\[\\s*1\\s*\\]\\s*\\.\\s*xyz\\b");
	private static final Pattern VERSION = Pattern.compile("^[ \\t]*#version[^\\n]*\\n(?:[ \\t]*#extension[^\\n]*\\n)*", Pattern.MULTILINE);

	private PackSourcePatches() {
	}

	/**
	 * One stage's preprocessed source, with each sun worked out from the time of day made to read the real one
	 * in the universe, each up taken from the view matrix made to read OuterCraft's, and the air's fog of the
	 * packs known to have one thinned with OuterCraft's air.
	 */
	public static String patch(String source) {
		if (source == null || source.contains(REAL_SUN)) {
			return source;
		}

		String suns = patchSuns(source);
		String ups = patchUps(suns);
		String fogs = patchFogs(ups);

		if (fogs == source) {
			return source;
		}

		String more = (suns == source || DECLARES_SUN.matcher(source).find() ? "" : "uniform vec3 sunPosition;\n") + (ups == suns ? "" : "uniform vec3 " + UP + ";\n")
				+ (fogs == ups ? "" : "uniform float " + SPACE + ";\n");
		return declare(fogs, more);
	}

	/** The source with each up taken from the view matrix made to read OuterCraft's (the same string if there is none). */
	private static String patchUps(String source) {
		Matcher up = UP_FROM_VIEW.matcher(source);

		if (!up.find()) {
			return source;
		}

		UPS_PATCHED.incrementAndGet();
		return up.replaceAll(Matcher.quoteReplacement("(" + REAL_SUN + " > 0.5 ? " + UP + " : gbufferModelView[1].xyz)"));
	}

	/**
	 * The source with each of the air's fog functions known from packs ({@link #FOG_FUNCTION}) made to do as much
	 * as there is air ({@link #SPACE}): each renamed, and in its place one that calls it and takes what it
	 * changed (its inout numbers and vectors) back toward what they were by how far toward space the sky is
	 * (the same string if there is none).
	 */
	private static String patchFogs(String source) {
		Matcher m = FOG_FUNCTION.matcher(source);
		StringBuilder out = new StringBuilder(source.length() + 512);
		int copied = 0, patched = 0;

		while (m.find()) {
			if (m.start() < copied) {
				continue;
			}

			int open = m.end() - 1, close = matchingBrace(source, open);

			if (close < 0) {
				continue;
			}

			String name = m.group(1), parameters = m.group(2);
			StringBuilder save = new StringBuilder(), restore = new StringBuilder(), arguments = new StringBuilder();
			boolean understood = true;

			for (String parameter : parameters.split(",")) {
				String[] words = parameter.trim().split("\\s+");

				if (words.length < 2 || !words[words.length - 1].matches("[A-Za-z_]\\w*")) {
					understood = false;
					break;
				}

				String variable = words[words.length - 1], type = words[words.length - 2];
				arguments.append(arguments.isEmpty() ? "" : ", ").append(variable);

				if (words[0].equals("inout") && type.matches("float|vec[234]")) {
					save.append("\t").append(type).append(" outercraft_was_").append(variable).append(" = ").append(variable).append(";\n");
					restore.append("\t").append(variable).append(" = mix(").append(variable).append(", outercraft_was_").append(variable).append(", ").append(SPACE).append(");\n");
				}
			}

			if (!understood || restore.isEmpty()) {
				continue;
			}

			out.append(source, copied, m.start());
			out.append("void ").append(name).append("_outercraft(").append(parameters).append(") ");
			out.append(source, open, close + 1);
			out.append("\nvoid ").append(name).append("(").append(parameters).append(") {\n").append(save);
			out.append("\t").append(name).append("_outercraft(").append(arguments).append(");\n").append(restore).append("}\n");
			copied = close + 1;
			patched++;
		}

		if (patched == 0) {
			return source;
		}

		FOGS_PATCHED.incrementAndGet();
		out.append(source, copied, source.length());
		return out.toString();
	}

	/** The brace closing the one at {@code open}, or -1. */
	private static int matchingBrace(String s, int open) {
		int depth = 0;

		for (int i = open; i < s.length(); i++) {
			char c = s.charAt(i);

			if (c == '{') {
				depth++;
			} else if (c == '}' && --depth == 0) {
				return i;
			}
		}

		return -1;
	}

	/** Adds the declarations of OuterCraft's own uniforms after the version and extension lines. */
	private static String declare(String source, String more) {
		StringBuilder out = new StringBuilder(source);
		Matcher version = VERSION.matcher(out);
		int at = version.find() ? version.end() : 0;
		out.insert(at, "uniform float " + REAL_SUN + ";\n" + more);
		return out.toString();
	}

	/** The source with each sun worked out from the time of day made to read the real one (the same string if there is none). */
	private static String patchSuns(String source) {
		StringBuilder out = new StringBuilder(source.length() + 256);
		Matcher m = SUN_FROM_TIME.matcher(source);
		int copied = 0, patched = 0;

		while (m.find()) {
			int open = before(source, m.start());

			// Only the whole "(gbufferModelView * vec4(...)).xyz": anything else is left alone.
			if (open < 0 || open < copied) {
				continue;
			}

			int close = matching(source, open);

			if (close < 0 || !source.startsWith(".xyz", close + 1)) {
				continue;
			}

			int end = close + 1 + ".xyz".length();
			out.append(source, copied, open);
			out.append("(").append(REAL_SUN).append(" > 0.5 ? sunPosition * 20.0 : ").append(source, open, end).append(")");
			copied = end;
			patched++;
		}

		if (patched == 0) {
			return source;
		}

		SUNS_PATCHED.incrementAndGet();
		out.append(source, copied, source.length());
		return out.toString();
	}

	/** The opening parenthesis just before {@code at} (spaces aside), or -1 if there is none. */
	private static int before(String s, int at) {
		for (int i = at - 1; i >= 0; i--) {
			char c = s.charAt(i);

			if (c == '(') {
				return i;
			}

			if (!Character.isWhitespace(c)) {
				return -1;
			}
		}

		return -1;
	}

	/** The parenthesis closing the one at {@code open}, or -1. */
	private static int matching(String s, int open) {
		int depth = 0;

		for (int i = open; i < s.length(); i++) {
			char c = s.charAt(i);

			if (c == '(') {
				depth++;
			} else if (c == ')' && --depth == 0) {
				return i;
			}
		}

		return -1;
	}
}
