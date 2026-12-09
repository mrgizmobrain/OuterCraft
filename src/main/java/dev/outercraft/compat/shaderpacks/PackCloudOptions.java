package dev.outercraft.compat.shaderpacks;

import java.util.HashMap;
import java.util.Map;

/**
 * Shader packs' own clouds, switched off as a pack loads (asked for on 2026-12-07). A pack draws its
 * clouds in its own code as one flat layer at a set height over the whole world, which can't bend
 * round a cube's edges, and would hang over airless moons and in space; OuterCraft's cloud shells
 * (which do) are drawn through the pack's cloud program instead, so the pack still lights them. Where
 * a pack can draw the game's own blocky clouds through that program, it is set to: there it shades ours.
 *
 * <p>By option name, for the packs checked (2026-12-07): Complementary (Reimagined and Unbound), BSL,
 * Photon, Bliss and Solas. A pack ignores names it doesn't have.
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
			// Bliss and Solas: volumetric clouds; Solas also its flat high layer, and draws the game's clouds when asked.
			Map.entry("VOLUMETRIC_CLOUDS", "false"), Map.entry("PLANAR_CLOUDS", "false"), Map.entry("VANILLA_CLOUDS", "true"));

	private PackCloudOptions() {
	}

	/** The player's settings for a pack, with the clouds' set as above. */
	public static Map<String, String> applied(Map<String, String> chosen) {
		Map<String, String> out = new HashMap<>(chosen);
		out.putAll(OVERRIDES);
		return out;
	}
}
