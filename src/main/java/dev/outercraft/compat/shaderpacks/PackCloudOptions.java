package dev.outercraft.compat.shaderpacks;

import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * Shader packs' own clouds, switched off as a pack loads for the universe (asked for on 2026-12-07). A pack draws its
 * clouds in its own code as one flat layer at a set height over the whole world, which can't bend
 * round a cube's edges, and would hang over airless moons and in space; OuterCraft's cloud shells
 * (which do) are drawn through the pack's cloud program instead, so the pack still lights them. Where
 * a pack can draw the game's own blocky clouds through that program, it is set to: there it shades ours.
 *
 * <p>Only there: other worlds keep a pack's clouds. And what Iris saves as the player's settings of a pack stays the player's ({@link #restore}): it
 * saves what a pack is loaded with, so that packs lost their clouds everywhere, and for good (seen on 2026-12-24).
 *
 * <p>By option name, for the packs checked (2026-12-07 and 2026-12-23): Complementary (Reimagined and Unbound), BSL,
 * Photon, Bliss, Solas, MakeUp and Sildur's. A pack ignores names it doesn't have.
 */
public final class PackCloudOptions {
	/** The options set, whatever the player chose. */
	public static final Map<String, String> OVERRIDES = Map.ofEntries(
			// Complementary: 50 is the game's clouds, through gbuffers_clouds.
			Map.entry("CLOUD_STYLE_DEFINE", "50"),
			// BSL: 3 is the game's clouds.
			Map.entry("CLOUDS", "3"),
			// Photon: its layers of cloud.
			Map.entry("CLOUDS_CUMULUS", "false"), Map.entry("CLOUDS_ALTOCUMULUS", "false"), Map.entry("CLOUDS_CIRRUS", "false"),
			Map.entry("CLOUDS_CUMULUS_CONGESTUS", "false"), Map.entry("CLOUDS_NOCTILUCENT", "false"), Map.entry("BLOCKY_CLOUDS", "false"),
			// Bliss and Solas: volumetric clouds (VC in Solas since 2.6, seen over OuterCraft's worlds on 2026-12-23); Solas also its
			// flat high layer. (Solas 2 has no program for the game's clouds: see PackSourcePatches.emptyClouds. Solas 3 has, once VANILLA_CLOUDS is on.)
			Map.entry("VOLUMETRIC_CLOUDS", "false"), Map.entry("VC", "false"), Map.entry("PLANAR_CLOUDS", "false"), Map.entry("VANILLA_CLOUDS", "true"),
			// MakeUp: 0 is the game's clouds. Sildur's: 1.
			Map.entry("V_CLOUDS", "0"), Map.entry("Clouds", "1"));

	/** Those set unless the player chose: clouds as solid as OuterCraft's are elsewhere (Solas draws the game's half as solid). */
	public static final Map<String, String> UNLESS_CHOSEN = Map.of("VANILLA_CLOUD_OPACITY", "1.0");

	private PackCloudOptions() {
	}

	/** The player's settings for a pack, with the clouds' set as above. */
	public static Map<String, String> applied(Map<String, String> chosen) {
		Map<String, String> out = new HashMap<>(UNLESS_CHOSEN);
		out.putAll(chosen);
		out.putAll(OVERRIDES);
		return out;
	}

	/** Puts the clouds' settings back to what the player chose in the settings of a pack loaded with {@link #applied}, or leaves them out where they chose nothing. */
	public static void restore(Map<Object, Object> settings, Map<String, String> chosen) {
		for (Map<String, String> ours : List.of(OVERRIDES, UNLESS_CHOSEN)) {
			for (String name : ours.keySet()) {
				String theirs = chosen.get(name);

				if (theirs == null) {
					settings.remove(name);
				} else {
					settings.put(name, theirs);
				}
			}
		}
	}
}
