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
 */
public final class PackSourcePatches {
	/** A float uniform, 1 while the real star should be used (in the universe), else 0. */
	public static final String REAL_SUN = "outercraft_realSun";

	/** How many stages have had their sun rewritten since the game started (for tests). */
	public static final java.util.concurrent.atomic.AtomicInteger SUNS_PATCHED = new java.util.concurrent.atomic.AtomicInteger();

	/** The start of a sun worked out from the time of day: the view matrix turning a point on the game's arc. */
	private static final Pattern SUN_FROM_TIME = Pattern.compile("gbufferModelView\\s*\\*\\s*vec4\\s*\\(\\s*vec3\\s*\\(\\s*-\\s*sin\\s*\\(");
	private static final Pattern DECLARES_SUN = Pattern.compile("uniform\\s+vec3\\s+sunPosition\\s*;");
	private static final Pattern VERSION = Pattern.compile("^[ \\t]*#version[^\\n]*\\n(?:[ \\t]*#extension[^\\n]*\\n)*", Pattern.MULTILINE);

	private PackSourcePatches() {
	}

	/** One stage's preprocessed source, with each sun worked out from the time of day made to read the real one in the universe. */
	public static String patch(String source) {
		if (source == null || source.contains(REAL_SUN)) {
			return source;
		}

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
		String declarations = "uniform float " + REAL_SUN + ";\n" + (DECLARES_SUN.matcher(source).find() ? "" : "uniform vec3 sunPosition;\n");
		Matcher version = VERSION.matcher(out);
		int at = version.find() ? version.end() : 0;
		out.insert(at, declarations);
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
