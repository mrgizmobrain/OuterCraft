package dev.outercraft.compat.shaderpacks;

import java.util.Set;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import org.jspecify.annotations.Nullable;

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
 * seen on 2026-12-08); so each such up is made to read OuterCraft's ({@link #UP}): up in the world as the pack is given
 * it, which in space is turned so that the star stands high (see {@link PackTurn}), and between two faces' near an edge.
 * Others (Photon, Bliss, Solas) take how high the sun, or a piece of sky, stands by its y in the world's axes, which turn by a quarter
 * as the camera crosses an edge: Photon went from day to night there, and the others' skies changed color (seen on 2026-12-23). So
 * those heights are taken against OuterCraft's up as well ({@link #UP_IN_WORLD}), and so are the hours Photon works out in its settings file.
 *
 * <p>The air's fog: packs fog what is far off by its distance and by how high it is against the world's sea
 * level, which in a body's space (where its ground lies anywhere) hid a planet under haze. Where a pack keeps
 * that fog in functions of its own (Complementary's, BSL's, Solas's, Photon's, Bliss's, Sildur's), each is made to fog as much as there is
 * air where the camera is ({@link #SPACE}; MakeUp's, where it is mixed in): as before on the ground, thinning going up, none in space. So are the shafts
 * of light they draw in the air (which laid a brown shine over a planet's night side, seen on 2026-12-23), and the skies
 * of packs, with the sun they paint on them: OuterCraft's is laid over them in space, but only where nothing is drawn, so that they showed through
 * thin clouds (blue, with a huge sun, over a planet's night side), and only after the pack's glow round what is bright had spread their
 * light over the planet beside the star (seen on 2026-12-24). And so do the flares of a pack's lens, which were cut off at the planet's outline.
 *
 * <p>The moon: packs that paint their own put it opposite the sun, over every planet alike; the universe's moons are where they are, and
 * drawn by OuterCraft. So the packs' are left out ({@link #GIVES_MOON} and the others by it; seen on 2026-12-24), and the glow of the air round them.
 *
 * <p>The sky's color: OuterCraft gives a pack a sky fading to black on the way to space, and packs take more than their
 * sky from it: Complementary's light from all round by day, and its clouds', went out with it, leaving everything in the
 * sun's own warm light (khaki ground and brown or black clouds from above, seen on 2026-12-23). So the light's colors are
 * made to read the sky's as it is from the ground ({@link #DAY_SKY}), and so are the whole of a pack's cloud and water
 * programs (a sea seen from space mirrors its own sky).
 *
 * <p>Below the horizon: past an edge there is sky where a flat world has ground, and packs' skies go dark there. The sky
 * functions known are made to go on below the horizon as they are at it, down to where the air ends; OuterCraft's own sky
 * is laid there otherwise (see the client's SpaceBackdrop), blue against whatever the pack made of a sunset.
 *
 * <p>Light over an edge: a face's daylight spills over its edges onto the next face, one sky light level a block (as
 * OuterCraft's own lightmaps do without a pack, see the client's TerrainLightPatch). A pack works out its light from
 * each vertex's light levels and one time of day for the whole view, so every vertex's sky light level is made the
 * one that, at the camera's daylight, is as bright as its own face's daylight and its neighbors' spilling over would
 * be ({@link #LIGHT_FUNCTIONS}). Only darker: a pack can't be told a block is brighter than full sky light.
 *
 * <p>The clouds: packs light all of them alike, by the camera's time of day; so each is made as much brighter or darker than
 * those at the camera as the star makes it ({@link #CLOUD_FUNCTIONS}). Packs with clouds of their own only (Solas, Photon, Bliss)
 * draw none of the game's, whose place OuterCraft's take: those get a cloud program ({@link #ownClouds}).
 */
public final class PackSourcePatches {
	/** A float uniform, 1 while the real star should be used (in the universe), else 0. */
	public static final String REAL_SUN = "outercraft_realSun";
	/** A vec3 uniform: which way is up at the camera, in view space (see {@code CelestialUniformsMixin}). */
	public static final String UP = "outercraft_up";

	/** A vec3 uniform: {@link #UP} in the axes of the pack's world instead: its y there, but near an edge. */
	public static final String UP_IN_WORLD = "outercraft_upInWorld";

	/** How many stages have had their sun rewritten since the game started (for tests). */
	public static final AtomicInteger SUNS_PATCHED = new AtomicInteger();
	/** A float uniform: how far toward space's black the sky is at the camera, 0 to 1 (the air's thinning, see {@code AtmosphereSky}, or an eclipse, see {@code EclipseLight}). */
	public static final String SPACE = "outercraft_space";

	/** How many stages have had their up rewritten since the game started (for tests). */
	public static final AtomicInteger UPS_PATCHED = new AtomicInteger();
	/** How many stages have had their air's fog thinned since the game started (for tests). */
	public static final AtomicInteger FOGS_PATCHED = new AtomicInteger();
	/** How many stages have had their light levels spilled over edges since the game started (for tests). */
	public static final AtomicInteger LIGHTS_PATCHED = new AtomicInteger();

	/** A mat4 uniform: from view space (the pack's) to the axes of the body under the camera, from its middle (see the client's IrisSky). */
	public static final String VIEW_TO_BODY = "outercraft_viewToBody";
	/** vec3 uniforms: the strength of each face's daylight (the game's sky light factor), by its outward way along x, y and z, and against it. */
	public static final String DAY_PLUS = "outercraft_dayPlus", DAY_MINUS = "outercraft_dayMinus";
	/** A float uniform: the strength of the daylight at the camera, which the pack lights everything with; 0 to leave light levels as they are. */
	public static final String DAY_HERE = "outercraft_dayHere";
	/** A float uniform: how far from the body's middle its faces' daylight goes. */
	public static final String DAY_REACH = "outercraft_dayReach";
	/**
	 * A vec4 uniform, for planets drawn as balls (see {@link PackBend}): which way the star is in the planet's axes, 1 long, or shorter while it is only
	 * partly a ball, and 1 to 2 the farther up it is seen from; 0 for cubes. The light then goes by how high the star stands over each place instead of
	 * by its face.
	 */
	public static final String BALL_SUN = "outercraft_ballSun";
	/** A vec3 uniform: the sky's color where the camera is as it is from the ground, however black the sky is up there. */
	public static final String DAY_SKY = "outercraft_daySky";

	/** Uniforms for the clouds: a vec4, which way the star is in the body's axes, and how near an edge up starts to turn; and a vec3, how bright they are by night, and how much more by day and facing the star (see the environment's CloudLight). */
	public static final String CLOUD_SUN = "outercraft_cloudSun", CLOUD_LIGHT = "outercraft_cloudLight";
	/** And a vec3, the color their light is multiplied by: white, but for a gas giant's (packs draw every cloud white, whatever color it is given). */
	public static final String CLOUD_TINT = "outercraft_cloudTint";

	/** A pack's program for the game's sky. */
	private static final String SKY = "gbuffers_skybasic";
	/** A pack's program for the game's clouds, which draws OuterCraft's. */
	public static final String CLOUDS = "gbuffers_clouds";

	/** What was found in the pack loaded last, for how OuterCraft draws beside it (see {@link #lightsFaces}, {@link #lightsClouds} and {@link #skyGoesOn}). */
	private static volatile boolean lightsFaces, lightsClouds, skyGoesOn;

	/** A vertex's light levels in packs (the game's raw ones, 16 a level): what the light patch reads instead. */
	private static final Pattern LIGHT_COORD = Pattern.compile("\\bgl_MultiTexCoord1\\b");
	/** A stage that looks its light up in the game's lightmap, which OuterCraft already hands each face its own of: left alone. */
	private static final Pattern SAMPLES_LIGHTMAP = Pattern.compile("\\btexture(?:2D)?\\s*\\(\\s*lightmap\\b");

	/**
	 * The light patch (GLSL, for any version a pack is written for): a vertex's raw light levels with its sky light made
	 * as bright as its face's daylight, or a neighbor's at as many levels less as it is blocks past the edge between
	 * them, whichever is brighter, against the camera's daylight. Which face a vertex is on, and how far past each of its
	 * edges, is worked out in the body's axes, from its middle: its face is the one it is farthest out along, and how far
	 * it is from a neighbor is how much farther out it is along its own face's way than along the neighbor's (FaceBlend's
	 * measure: along the ground from the edge, plus its height). Brightness from a level is the game's lightmap's curve.
	 *
	 * <p>On a planet drawn as a ball ({@link #BALL_SUN}) it is as bright as the game's sky light is at the time of day the star's height there
	 * makes it ({@code round_light.glsl} does the same without a pack), and from high up as a planet seen from space.
	 */
	static final String LIGHT_FUNCTIONS = """
			uniform mat4 outercraft_viewToBody;
			uniform vec3 outercraft_dayPlus;
			uniform vec3 outercraft_dayMinus;
			uniform float outercraft_dayHere;
			uniform float outercraft_dayReach;
			uniform vec4 outercraft_ballSun;

			float outercraft_ballDay(vec3 q) {
			    float ball = max(length(outercraft_ballSun.xyz), 1.0e-4);
			    vec3 up = normalize(q);

			    if (ball < 0.999) {
			        vec3 squared = up * up;
			        up = normalize(mix(normalize(squared * squared * squared * up * abs(up)), up, ball));
			    }

			    float height = dot(up, outercraft_ballSun.xyz) / ball;
			    float ticks = 6000.0 + acos(clamp(height / 0.81649658, -1.0, 1.0)) * 3819.7186;
			    return mix(1.0 - 0.76 * clamp((ticks - 11270.0) / 1870.0, 0.0, 1.0), 0.01 + 0.99 * smoothstep(-0.1, 0.4, height), outercraft_ballSun.w - 1.0);
			}

			float outercraft_dayOf(vec3 n) {
			    return dot(max(n, vec3(0.0)), outercraft_dayPlus) + dot(max(-n, vec3(0.0)), outercraft_dayMinus);
			}

			float outercraft_bright(float level) {
			    float l = clamp(level / 15.0, 0.0, 1.0);
			    return l / (4.0 - 3.0 * l);
			}

			float outercraft_from(vec3 q, float outward, vec3 m, float sky) {
			    float d = outward - dot(q, m);
			    return d < sky ? outercraft_dayOf(m) * outercraft_bright(sky - max(d, 0.0)) : 0.0;
			}

			float outercraft_brightest(vec3 q, float sky) {
			    if (outercraft_ballSun.w > 0.5) {
			        return outercraft_ballDay(q) * outercraft_bright(sky);
			    }

			    vec3 a = abs(q);
			    vec3 n;
			    vec3 u;
			    vec3 v;

			    if (a.x >= a.y && a.x >= a.z) {
			        n = vec3(sign(q.x), 0.0, 0.0);
			        u = vec3(0.0, 1.0, 0.0);
			        v = vec3(0.0, 0.0, 1.0);
			    } else if (a.y >= a.z) {
			        n = vec3(0.0, sign(q.y), 0.0);
			        u = vec3(1.0, 0.0, 0.0);
			        v = vec3(0.0, 0.0, 1.0);
			    } else {
			        n = vec3(0.0, 0.0, sign(q.z));
			        u = vec3(1.0, 0.0, 0.0);
			        v = vec3(0.0, 1.0, 0.0);
			    }

			    float outward = dot(q, n);
			    float want = outercraft_dayOf(n) * outercraft_bright(sky);
			    want = max(want, outercraft_from(q, outward, u, sky));
			    want = max(want, outercraft_from(q, outward, -u, sky));
			    want = max(want, outercraft_from(q, outward, v, sky));
			    return max(want, outercraft_from(q, outward, -v, sky));
			}

			""";

	/** What a vertex's light levels are read through (see {@link #LIGHT_FUNCTIONS}). */
	static final String SPILL = """
			vec4 outercraft_spill(vec4 uv) {
			    if (outercraft_dayHere <= 0.0) {
			        return uv;
			    }

			    vec3 q = (outercraft_viewToBody * (gl_ModelViewMatrix * gl_Vertex)).xyz;

			    if (dot(q, q) > outercraft_dayReach * outercraft_dayReach) {
			        return uv;
			    }

			    float y = clamp(outercraft_brightest(q, clamp(uv.y / 16.0, 0.0, 15.0)) / outercraft_dayHere, 0.0, 1.0);
			    uv.y = 240.0 * 4.0 * y / (1.0 + 3.0 * y);
			    return uv;
			}

			""";

	/**
	 * In a fragment stage, for packs that tell what stands in the sun past their shadow map by how near its sky light is to full, by so steep
	 * a curve that a level less is shade (Solas): the level (0 to 1) as it was before {@link #SPILL} made it that of its face's
	 * daylight, and how much of the sun there is over that face. (Until 2026-12-23 a planet's whole day side was in shade seen from space.)
	 */
	static final String UNDIMMED = """
			vec2 outercraft_undimmed(vec3 viewPos, float level) {
			    if (outercraft_dayHere <= 0.0) {
			        return vec2(level, 1.0);
			    }

			    vec3 q = (outercraft_viewToBody * vec4(viewPos, 1.0)).xyz;

			    if (dot(q, q) > outercraft_dayReach * outercraft_dayReach) {
			        return vec2(level, 1.0);
			    }

			    float share = clamp(outercraft_brightest(q, 15.0) / outercraft_dayHere, 0.0, 1.0);
			    float y = share > 0.999 ? outercraft_bright(level * 15.0) : min(1.02 * outercraft_bright(level * 15.0) / max(share, 0.001), 1.0);
			    return vec2(4.0 * y / (1.0 + 3.0 * y), smoothstep(0.24, 0.6, share));
			}

			""";

	/** In a fragment stage: how much of the daylight at the camera there is at a place. */
	static final String SHARE = """
			float outercraft_share(vec3 viewPos) {
			    if (outercraft_dayHere <= 0.0) {
			        return 1.0;
			    }

			    vec3 q = (outercraft_viewToBody * vec4(viewPos, 1.0)).xyz;
			    return dot(q, q) > outercraft_dayReach * outercraft_dayReach ? 1.0 : clamp(outercraft_brightest(q, 15.0) / outercraft_dayHere, 0.0, 1.0);
			}

			""";
	/** Sildur's and Bliss's water mirrors the one sky the pack has, the camera's, however dark it is where the water is. */
	private static final Pattern MIRRORED_SKY = Pattern.compile("(\\bskyrefl\\s*=\\s*mix\\s*\\(\\s*caveColor\\s*,\\s*skyrefl\\s*,\\s*skyLight\\s*\\)"
			+ "|\\bBackgroundReflection\\s*=\\s*skyCloudsFromTex\\s*\\([^;]*)\\s*;"), PLACE_IN_VIEW = Pattern.compile("\\bvec3\\s+(fragpos|viewPos)\\s*=");
	/** Bliss lights the water between its top and its floor by the sun at the camera, wherever the water is: a planet's seas shone pale green on its night side seen from space. */
	private static final Pattern WATERS_LIGHT = Pattern.compile("(\\bwaterVolumetrics_test\\s*\\(\\s*viewPos0\\b[^;]*?,\\s*)(directLightColor\\b)");
	/**
	 * Bliss suits its picture's brightness to the average of its pixels' logarithms, which black space pulls far down: a half lit planet's day side
	 * was burned out to white from orbit. In space by day none counts as darker than a tenth of a sunlit ground's brightness, or so.
	 */
	private static final Pattern BLISS_EYES = Pattern.compile("(\\bavgExp\\s*\\+=\\s*log\\s*\\(\\s*)(luma\\s*\\(\\s*sp\\s*\\))(\\s*\\)\\s*;)");

	/**
	 * A direction given against straight up, turned so that it is so against up at the camera; the other way about; and one that goes no lower than
	 * just over the horizon there (a map of the sky has sky and ground mixed on it).
	 */
	static final String FROM_SKY = """
			vec3 outercraft_fromSky(vec3 d) {
			    vec3 both = outercraft_upInWorld + vec3(0.0, 1.0, 0.0);
			    return d - both * dot(both, d) / max(1.0 + outercraft_upInWorld.y, 0.01) + 2.0 * d.y * outercraft_upInWorld;
			}

			vec3 outercraft_toSky(vec3 d) {
			    vec3 both = outercraft_upInWorld + vec3(0.0, 1.0, 0.0);
			    return d - both * dot(both, d) / max(1.0 + outercraft_upInWorld.y, 0.01) + 2.0 * dot(outercraft_upInWorld, d) * vec3(0.0, 1.0, 0.0);
			}

			vec3 outercraft_overHorizon(vec3 d) {
			    float height = dot(d, outercraft_upInWorld);
			    return outercraft_realSun > 0.5 && height < 0.03 ? normalize(d + outercraft_upInWorld * (0.03 - height)) : d;
			}

			""";
	private static final Pattern USES_SKY = Pattern.compile("\\boutercraft_(?:fromSky|toSky|overHorizon)\\(");
	/** Photon's fog, by how high over the sea each place along a line of sight is. */
	private static final Pattern PHOTONS_FOG = Pattern.compile("(\\bvec2\\s+density\\s*=\\s*air_fog_density\\s*\\(\\s*)world_pos(\\s*\\))");
	/** Photon's directions in the world's axes, by the names it gives them, where it takes how high they are (but for how deep water is); and what tells its stages. */
	private static final Pattern PHOTONS_HEIGHT = Pattern.compile("(?<!max\\(abs\\()\\b(sun_dir|moon_dir|light_dir|ray_dir|direction_world|ray_direction_world|world_dir)\\.y\\b(?!\\s*[-+*/]?=[^=])"),
			PHOTONS_SUN = Pattern.compile("\\buniform\\s+vec3\\s+(?:sun_dir|light_dir)\\s*;");
	/** The direction Photon looks up what the ground fades into by: the one it looks along, but under the horizon. */
	private static final Pattern PHOTONS_HORIZON = Pattern.compile("\\bvec3\\s*\\(\\s*direction_world\\.xz\\s*,\\s*min\\s*\\(\\s*direction_world\\.y\\s*,\\s*-0\\.1\\s*\\)\\s*\\)\\.xzy");
	/** The sky functions of Solas (an older one and a newer) and Bliss, and the directions in the world's axes whose heights they take. */
	private static final Pattern SKY_IN_WORLD = Pattern.compile("\\bvec3\\s+(?:getAtmosphere|getAtmosphericScattering|calculateAtmosphere)\\s*\\([^)]*\\)\\s*\\{"),
			// Bliss's sun, moved up a little to color its sky.
			SUN_MOVED = Pattern.compile("\\bsunVector\\s*\\*\\s*0\\.5\\s*\\+\\s*0\\.1\\b"),
			SKYS_HEIGHT = Pattern.compile("\\b(nWorldPos|worldPos|lightPos|viewVector|sunVector)\\.y\\b(?!\\s*[-+*/]?=[^=])");
	/** Straight up (or down) where Bliss paints its sky map or looks something up in it, and the directions it averages it over. */
	private static final Pattern BLISS_UP = Pattern.compile("(\\bcalculateAtmosphere\\s*\\([^;]*?|\\bskyCloudsFromTexLOD2\\s*\\(\\s*)\\bvec3\\s*\\(\\s*0\\.0\\s*,\\s*1\\.0\\s*,\\s*0\\.0\\s*\\)"),
			BLISS_DOWN = Pattern.compile("(\\bskyFromTex\\s*\\(\\s*)vec3\\s*\\(\\s*0(?:\\.0)?\\s*,\\s*-1(?:\\.0)?\\s*,\\s*0(?:\\.0)?\\s*\\)"),
			// Its map's directions, which aren't of full length off its horizon: that only told once up wasn't one of the axes.
			BLISS_WAY = Pattern.compile("\\bvec3\\s+viewVector\\s*=\\s*cartToSphere\\s*\\(\\s*p\\s*\\)\\s*;"),
			BLISS_AROUND = Pattern.compile("\\bpos\\.xy\\s*\\+=\\s*normalize\\s*\\(\\s*sample3x3\\s*\\[\\s*i\\s*\\]\\s*\\)\\s*\\*\\s*vec2\\s*\\([^)]*\\)\\s*;");
	/** In Photon's settings file: where it works out how high the sun stands, what it works out from that, and which half of the day it is by which way the sun is along x. */
	private static final Pattern PHOTONS_SUN_HEIGHT = Pattern.compile("(?m)^variable\\.float\\.sun_dir_y\\s*=.*$"), PHOTONS_VIEWS = Pattern.compile("(?m)^variable\\.float\\.view_up_dir_z\\s*="),
			PHOTONS_HOURS = Pattern.compile("(?m)^(?:uniform|variable)\\.float\\.(?!sun_dir_|light_dir_)\\w+\\s*=.*\\bsun_dir(?:_x|_y|\\.y)\\b.*$"),
			BY_SUN_HEIGHT = Pattern.compile("\\bsun_dir(?:_y|\\.y)\\b"), MORNING = Pattern.compile("\\bif\\(sun_dir_x > 0\\.0, 1\\.0, 0\\.0\\)"), AFTERNOON = Pattern.compile("\\bif\\(sun_dir_x < 0\\.0, 1\\.0, 0\\.0\\)");

	/** The star's light on a cloud (GLSL, for any version a pack is written for), against that on those at the camera: the same as in CloudLight and {@code cloud_shell.vsh}. */
	static final String CLOUD_FUNCTIONS = """
			uniform mat4 outercraft_viewToBody;
			uniform vec4 outercraft_cloudSun;
			uniform vec3 outercraft_cloudLight;
			uniform vec4 outercraft_ballSun;

			float outercraft_starlight(vec3 place) {
			    if (outercraft_cloudSun.w <= 0.0) {
			        return 1.0;
			    }

			    vec3 along = abs(place);
			    float most = max(max(along.x, along.y), along.z);
			    vec3 up = normalize(smoothstep(vec3(most - outercraft_cloudSun.w), vec3(most), along) * sign(place));

			    if (outercraft_ballSun.w > 0.5) {
			        up = normalize(mix(up, normalize(place), length(outercraft_ballSun.xyz)));
			    }

			    float height = dot(up, outercraft_cloudSun.xyz);
			    return min(outercraft_cloudLight.x + outercraft_cloudLight.y * clamp((height + 0.42) / 0.455, 0.0, 1.0) + outercraft_cloudLight.z * max(height, 0.0), 3.0);
			}

			""";

	/**
	 * The air's fog in packs known to have it in functions of its own: Complementary's atmospheric and border fog
	 * (which in a planet's space laid a brown haze over all of it, seen on 2026-12-08), BSL's and Solas's (haze over
	 * airless moons), and Solas's shafts of light. And the flares of a lens, of all these, and the glow BSL paints round the sun.
	 */
	private static final Pattern FOG_FUNCTION = Pattern.compile("\\bvoid\\s+(DoAtmosphericFog|DoBorderFog|NormalFog|getNormalFog|computeVL|computeVolumetricLight|LensFlare|DoLensFlare|SunGlare)\\s*\\(([^)]*)\\)\\s*\\{");
	/**
	 * Those that give back what the fog does instead: Photon's air (the light it adds, and how much it lets through; worked out in
	 * steps, or all at once behind water) and its fog at the edge of the drawn world (how much it lets through), BSL's, Complementary's and Sildur's
	 * shafts of light (the light they add), and Bliss's fog and air (the light they add, and how much they let through). And the flares of BSL 10's
	 * lens (the light they add) and of Sildur's (what they are given, with them on it).
	 */
	private static final Pattern FOG_RESULT = Pattern.compile("\\b(mat2x3|float|vec3|vec4)\\s+(raymarch_air_fog|air_fog_analytic|border_fog|GetLightShafts|GetVolumetricLight|GetVolumetricFog|funVL|funGodrays|GetLensFlare|funLensFlare)\\s*\\(([^)]*)\\)\\s*\\{");
	/**
	 * How far on Sildur's shafts of light build up, by how far the world is drawn: OuterCraft tells packs how far its far ground goes (some 700 blocks),
	 * where they were three times as strong as in the game's own worlds, and turned woods rust red (seen on 2026-12-23).
	 */
	private static final Pattern SHAFTS_BY_FAR = Pattern.compile("\\(\\s*0\\.2\\s*\\*\\s*far\\s*-\\s*near\\s*\\)");
	/**
	 * Sildur's haze over what is far off, by how far the game's own goes: there is none in the universe, where whole planets are seen, but the pack's
	 * colors need it (its reddish shafts of light aren't seen for it in the game's own worlds). So on the ground it is given the overworld's.
	 */
	private static final Pattern HAZE_BY_DISTANCE = Pattern.compile("(\\(\\s*dist\\s*-\\s*fogStart\\s*\\)\\s*/\\s*max\\s*\\(\\s*)(fogEnd\\s*-\\s*fogStart)(\\s*,)");
	/** MakeUp's haze and its shafts of light, where they are mixed in, and the fog Bliss hides the edge of the drawn world in: how much of them. */
	private static final Pattern FOG_MIXED_IN = Pattern.compile("(\\bmix\\s*\\(\\s*blockColor\\.rgb\\s*,\\s*fog_texture\\s*,\\s*frogAdjust"
			+ "|\\bfloat\\s+fog\\s*=\\s*smoothstep\\s*\\(\\s*1\\.0\\s*,\\s*0\\.0\\s*,\\s*min\\s*\\(\\s*max\\s*\\(\\s*1\\.0\\s*-\\s*length\\s*\\(\\s*feetPlayerPos\\s*\\)\\s*/\\s*far\\s*,\\s*0\\.0\\s*\\)\\s*\\*\\s*3\\.0\\s*,\\s*1\\.0\\s*\\)\\s*\\)"
			+ "|\\bvolumetricIntensity\\s*\\*\\s*\\(\\s*volumetricLight\\s*\\*\\s*0\\.5\\s*\\+\\s*0\\.5\\s*\\)\\s*\\*\\s*\\(\\s*1\\.0\\s*-\\s*rainStrength\\s*\\))(\\s*\\)?\\s*;)");
	/** Bliss's fog at the edge of the drawn world, worked out where it is used: how much there is, less looking up. */
	private static final Pattern BORDER_FOG = Pattern.compile("(\\bfog\\s*\\*=\\s*exp\\s*\\(\\s*-\\s*10\\.0\\s*\\*\\s*pow\\s*\\(\\s*clamp\\s*\\([^;]*\\.y\\b[^;]*);");
	/** Bliss's sky where nothing is drawn, looked up in its map of the sky. */
	private static final Pattern SKY_FROM_MAP = Pattern.compile("(\\bvec3\\s+Sky\\s*=\\s*skyFromTex\\s*\\(\\s*)(\\w+)(\\s*,\\s*colortex4\\s*\\)[^;]*);");
	/** Bliss's sunlight through leaves and the like, made as much as there is sky light where the camera is, or there. */
	private static final Pattern THROUGH_LEAVES = Pattern.compile("(\\bDirect_SSS\\s*\\*=\\s*lightLeakFix)\\s*;");
	/** Photon's light through leaves and snow far off, a tenth (since 1.4, a fifth) of which shines from behind whatever the light level there. */
	private static final Pattern SHINES_THROUGH = Pattern.compile("(\\bsss\\s*\\*=\\s*mix\\s*\\(\\s*1\\.0\\s*,\\s*(?:ao|\\([^()]*\\))\\s*\\*\\s*\\(\\s*clamp01\\s*\\(\\s*NoL\\s*\\)\\s*\\*\\s*0\\.[89]\\s*\\+\\s*0\\.[12])(\\s*\\)\\s*,)");

	/** Solas's sunlight past its shadow map, by the sky light there; and that its lighting is told where what it lights is. */
	private static final Pattern SUN_BY_LEVEL = Pattern.compile("\\bgetFakeShadow\\s*\\(\\s*lightmap\\.y\\s*\\)"),
			LIGHTS_BY_PLACE = Pattern.compile("\\bvoid\\s+gbuffersLighting\\s*\\([^)]*\\bvec3\\s+viewPos\\b");

	/** The sky's color as the game gives it to packs, and its declaration. */
	private static final Pattern SKY_COLOR = Pattern.compile("\\bskyColor\\b");
	private static final Pattern DECLARES_SKY_COLOR = Pattern.compile("\\buniform\\s+vec3\\s+(?:\\w+\\s*,\\s*)*skyColor\\s*[,;]");
	/** A light's color being worked out, told by its name: the light from all round (ambient), or the sun's. */
	private static final Pattern LIGHT_COLOR = Pattern.compile("\\b\\w*(?:[aA]mbient|[lL]ightCol)\\w*\\s*=(?!=)[^;{}]*;");

	/** The sky functions known from packs: Complementary's, told how far above the horizon it looks, and BSL's, which works that out. */
	private static final Pattern SKY_BY_HEIGHT = Pattern.compile("\\bvec3\\s+GetSky\\s*\\(([^)]*)\\)\\s*\\{"),
			SKY_BY_VIEW = Pattern.compile("\\bvec3\\s+GetSkyColor\\s*\\(([^)]*)\\)\\s*\\{"),
			HEIGHT_IN_VIEW = Pattern.compile("(\\bfloat\\s+VoU\\s*=\\s*clamp\\s*\\(\\s*dot\\s*\\([^;]*?\\)\\s*,\\s*)-\\s*1\\.0(\\s*,\\s*1\\.0\\s*\\)\\s*;)");
	/** The sky packs put where nothing is drawn, the sun they paint on it and all: Solas's, Photon's and Sildur's; and what Bliss puts behind its own. */
	private static final Pattern SKY_WHERE_NOTHING_IS = Pattern.compile("(\\bif\\s*\\(\\s*(?:\\w+\\s*==\\s*1\\.0\\s*&&\\s*)?z[01]\\s*==\\s*1\\.0\\s*\\)\\s*color\\s*=\\s*skyColor"
			+ "|\\b(?:scene_color|fragment_color)\\s*=\\s*draw_sky\\s*\\([^()]*\\)|\\balbedo\\.rgb\\s*=\\s*skyC)\\s*;"),
			BEHIND_SKY = Pattern.compile("\\bBackground\\s*\\+=\\s*Sky\\s*;");
	/**
	 * Skies that go on below the horizon by themselves: Solas's (told by its function, by an older name or a newer), Photon's (by the lowest it looks, there
	 * unless its "sky ground" is on), MakeUp's (likewise) and Sildur's.
	 */
	private static final Pattern SKY_GOES_ON_ALREADY = Pattern.compile("\\bvec3\\s+getAtmosphericScattering\\s*\\(\\s*vec3\\s+viewPos\\s*,\\s*vec3\\s+lightPos\\s*\\)\\s*\\{"
			+ "|\\bvec3\\s+getAtmosphere\\s*\\(\\s*vec3\\s+viewPos\\s*,\\s*vec3\\s+worldPos\\s*,\\s*out\\s+float\\s+\\w+\\s*\\)\\s*\\{|\\bfloat\\s+horizon_mu\\s*="
			+ "|\\bfloat\\s+n_u\\s*=\\s*clamp\\s*\\(\\s*dot\\s*\\(\\s*nfragpos\\s*,\\s*upVector\\s*\\)[^;,]*,\\s*0\\.0\\b|\\bvec3\\s+funSkyColor\\s*\\(\\s*vec3\\s+fposition\\s*\\)\\s*\\{");
	/** The sky's glow round that moon. */
	private static final Pattern MOONS_GLOW = Pattern.compile("(\\bfloat\\s+expDY2\\s*=\\s*)([^;]+);");
	/** The shafts of light from that moon. */
	private static final Pattern MOONS_SHAFTS = Pattern.compile("\\bdot\\s*\\(\\s*normalFrag\\s*,\\s*-\\s*sunVec\\s*\\)");
	/**
	 * The moon packs paint opposite the sun: Sildur's, onto the sky's color it is given (by its name); Bliss's and Photon's, given back; Solas's, by how
	 * near the moon it is told it looks; and Complementary's, by how near the line through sun and moon, with the glow round whichever is up.
	 */
	private static final Pattern PAINTS_MOON = Pattern.compile("\\bvec3\\s+funMoon\\s*\\(\\s*vec3\\s+\\w+\\s*,\\s*vec3\\s+(\\w+)\\s*,\\s*float\\s+\\w+\\s*\\)\\s*\\{"),
			GIVES_MOON = Pattern.compile("\\b(vec3|vec4)\\s+(?:drawMoon|draw_moon)\\s*\\([^()]*\\)\\s*\\{"),
			NEAR_MOON = Pattern.compile("\\bvoid\\s+(?:getSunMoon|drawSunMoon)\\s*\\([^()]*\\bfloat\\s+VoM\\b[^()]*\\)\\s*\\{"),
			NEAR_SUN_OR_MOON = Pattern.compile("(\\bfloat\\s+absVdotS\\s*=\\s*)(abs\\s*\\(\\s*VdotS\\s*\\)\\s*;)"),
			GLOWS_ROUND_ONE = Pattern.compile("(\\bfloat\\s+VdotSML\\s*=\\s*sunVisibility\\s*>\\s*0\\.5)(\\s*\\?\\s*VdotS\\s*:\\s*-\\s*VdotS\\s*;)");
	/** How strongly haze lights up toward the moon, by how near it one looks: Photon's (both versions') and Bliss's; and Bliss's fog toward the sun, or (by the sign it has as a color's fourth part) the moon. */
	private static final Pattern HAZE_ROUND_MOON = Pattern.compile("(\\b(?:(?:float|vec3)\\s+mie_phase_moon|vec2\\s+phaseMoon)\\s*=\\s*\\w+\\s*\\(\\s*)"
			+ "(nu_moon\\b|dot\\s*\\(\\s*viewVector\\s*,\\s*moonVector\\s*\\))"),
			FOG_ROUND_EITHER = Pattern.compile("(\\bfloat\\s+SdotV\\s*=\\s*dot\\s*\\(\\s*sunVec\\s*,\\s*normalize\\s*\\(\\s*viewPosition\\s*\\)\\s*\\)\\s*\\*\\s*)(lightCol\\.a)\\s*;");

	/** A main function that does nothing but one thing (in {@link #emptyClouds}). */
	private static final Pattern ONLY_NOTHING = Pattern.compile("\\bvoid\\s+main\\s*\\(\\s*(?:void)?\\s*\\)\\s*\\{\\s*(?:gl_FragData\\s*\\[\\s*0\\s*\\]\\s*=\\s*vec4\\s*\\(\\s*0\\.0\\s*\\)\\s*;|discard\\s*;)\\s*\\}\\s*$"),
			ONLY_PLACE = Pattern.compile("\\bvoid\\s+main\\s*\\(\\s*(?:void)?\\s*\\)\\s*\\{\\s*gl_Position\\s*=\\s*(?:ftransform\\s*\\(\\s*\\)|vec4\\s*\\([^;]*\\))\\s*;\\s*\\}\\s*$");
	private static final Pattern COMMENTS = Pattern.compile("//[^\\n]*|/\\*.*?\\*/", Pattern.DOTALL);
	/** Solas, by its program for particles: how it lights them, and what it draws them by. */
	private static final Pattern LIGHTS_PARTICLES = Pattern.compile("\\bvoid\\s+gbuffersLighting\\s*\\(\\s*inout\\s+vec4\\s+albedo\\b"), PARTICLE = Pattern.compile("\\btexture2D\\s*\\(\\s*texture\\s*,\\s*texCoord\\s*\\)"),
			THINNER = Pattern.compile("\\balbedo\\.a\\s*\\*=\\s*albedo\\.a\\s*;"), PASSES_LIGHT = Pattern.compile("\\b(?:out|varying)\\s+vec2\\s+lmCoord\\b"), PASSES_COLOR = Pattern.compile("\\b(?:out|varying)\\s+vec4\\s+color\\b"),
			PASSES_WAYS = Pattern.compile("(?s)(?=.*\\b(?:out|varying)\\s+vec3\\s+normal\\b)(?=.*\\b(?:out|varying)\\s+vec3\\s[^;]*\\bsunVec\\b[^;]*\\bupVec\\b).*");
	/** Solas 3's program for the game's clouds: how they fade away far off, and which parts of one are lighter (by the world's height, a flat world's one layer of them). */
	private static final Pattern CLOUDS_FADE = Pattern.compile("\\balbedo\\.a\\s*\\*=\\s*color\\.a\\s*\\*\\s*vanillaFog\\s*;"),
			CLOUDS_BY_HEIGHT = Pattern.compile("(\\bfloat\\s+cloudHeightFactor\\s*=\\s*)(clamp\\s*\\(\\s*worldPos\\.y\\s*\\+\\s*cameraPosition\\.y\\s*-\\s*cloudHeight\\b[^;]*);");
	/** Bliss, by its program for particles: the light's colors kept in its map of the sky, what it draws them by, and how they fade far off. */
	private static final Pattern LIGHT_BY_SKY_MAP = Pattern.compile("(?s)\\btexelFetch2D\\s*\\(\\s*colortex4\\s*,\\s*ivec2\\s*\\(\\s*6\\s*,\\s*37\\s*\\).*\\bWsunVec\\s*=\\s*lightCol\\.a\\b"),
			DRAWN_BY = Pattern.compile("(\\bvec4\\s+TEXTURE\\s*=\\s*)texture2D\\s*\\(\\s*texture\\s*,\\s*lmtexcoord\\.xy\\s*\\)\\s*\\*\\s*(color\\s*;)"),
			FADES_FAR_OFF = Pattern.compile("\\bif\\s*\\(\\s*TEXTURE\\.a\\s*<[^;{}]*?\\)\\s*gl_FragData\\s*\\[\\s*0\\s*\\]\\s*\\*=\\s*clamp\\s*\\([^;]*;");
	/** Photon, by its program for particles: the light's colors kept at the end of its map of the sky; and with its smaller picture scaled up, whose place OuterCraft doesn't know. */
	private static final Pattern LIGHT_IN_SKY_MAP = Pattern.compile("\\btexelFetch\\s*\\(\\s*colortex4\\s*,\\s*ivec2\\s*\\(\\s*191\\s*,\\s*0\\s*\\)"),
			SCALED_UP = Pattern.compile("\\bposition_clip\\.xy\\s*\\*\\s*taau_render_scale\\b");

	/** A stage's main function, what tells a vertex stage, and a fragment stage's color written as packs of old do. */
	static final Pattern MAIN = Pattern.compile("\\bvoid\\s+main\\s*\\(\\s*(?:void)?\\s*\\)");
	private static final Pattern PLACES = Pattern.compile("\\bgl_Position\\b"),
			COLORS = Pattern.compile("\\bgl_FragData\\s*\\[\\s*0\\s*\\]\\s*(?:\\.\\s*\\w+\\s*)?="), VARYING = Pattern.compile("\\bvarying\\s");

	/** The programs of a pack that are given the ground's sky throughout (by name, as in its files): what shows of a planet from above. */
	private static final Set<String> OF_THE_GROUND = Set.of(CLOUDS, "gbuffers_water");

	/** The start of a sun worked out from the time of day: the view matrix turning a point on the game's arc. */
	private static final Pattern SUN_FROM_TIME = Pattern.compile("gbufferModelView\\s*\\*\\s*vec4\\s*\\(\\s*vec3\\s*\\(\\s*-\\s*sin\\s*\\(");
	private static final Pattern DECLARES_SUN = Pattern.compile("\\buniform\\s+vec3\\s+(?:\\w+\\s*,\\s*)*sunPosition\\s*[,;]");
	/** Up worked out from the view matrix: its second column, the world's y in view space. */
	private static final Pattern UP_FROM_VIEW = Pattern.compile("gbufferModelView\\s*\\[\\s*1\\s*\\]\\s*\\.\\s*xyz\\b");
	private static final Pattern VERSION = Pattern.compile("^[ \\t]*#version[^\\n]*\\n(?:[ \\t]*#extension[^\\n]*\\n)*", Pattern.MULTILINE);
	/** A block's number as BSL 8 reads it, with whole numbers among its floats. */
	private static final Pattern BLOCK_NUMBER = Pattern.compile("\\bmod\\s*\\(\\s*max\\s*\\(\\s*mc_Entity\\s*\\.\\s*x\\s*-\\s*(\\d+)\\s*,\\s*0\\s*\\)\\s*,\\s*(\\d+)\\s*\\)");

	private PackSourcePatches() {
	}

	/** A pack is about to be loaded: nothing is known of it yet. */
	public static void packLoading() {
		lightsFaces = false;
		lightsClouds = false;
		skyGoesOn = false;
	}

	/** Whether the pack loaded last lights each face of a body by its own daylight (see {@link #LIGHT_FUNCTIONS}), so that what is drawn through it must not be darkened for it as well. */
	public static boolean lightsFaces() {
		return lightsFaces;
	}

	/** Whether the pack loaded last darkens the clouds over each face by its own daylight, likewise. */
	public static boolean lightsClouds() {
		return lightsClouds;
	}

	/** Whether the sky of the pack loaded last goes on below the horizon, so that nothing need be laid over it there. */
	public static boolean skyGoesOn() {
		return skyGoesOn;
	}

	/** {@link #patch(String, String)} for a stage of a program that is not known. */
	public static String patch(String source) {
		return patch("", source);
	}

	/**
	 * One stage's preprocessed source, with each sun worked out from the time of day made to read the real one
	 * in the universe, each up taken from the view matrix made to read OuterCraft's, the air's fog of the
	 * packs known to have one thinned with OuterCraft's air, and the rest of what this class's description tells of.
	 *
	 * @param program the program the stage is of, as a pack's files are named ({@code gbuffers_water})
	 */
	public static String patch(String program, String source) {
		if (source == null || source.contains(REAL_SUN)) {
			return source;
		}

		source = patchShineThrough(patchBlockNumbers(source));
		String suns = patchSuns(source);
		String ups = patchUps(suns);
		String fogs = patchFogs(ups);
		// (A cloud's light is its own: patchClouds.)
		String lights = program.equals(CLOUDS) ? fogs : patchLights(fogs);
		String skies = patchHorizon(patchSky(program, patchMoons(lights)));
		String days = patchDaySky(program, skies);
		String heights = BLISS_EYES.matcher(patchHeights(days)).replaceAll("$1max($2, 0.1 * " + SPACE + " * smoothstep(0.5, 1.0, " + DAY_HERE + "))$3");
		String clouds = program.equals(CLOUDS) ? patchClouds(heights) : heights;

		if (clouds == source) {
			return source.contains(REAL_SUN) ? declare(source, "") : source;
		}

		String more = (suns == source || DECLARES_SUN.matcher(source).find() ? "" : "uniform vec3 sunPosition;\n") + (ups == suns ? "" : "uniform vec3 " + UP + ";\n")
				+ (clouds.contains(SPACE) ? "uniform float " + SPACE + ";\n" : "") + (days == skies || OF_THE_GROUND.contains(program) ? "" : "uniform vec3 " + DAY_SKY + ";\n")
				+ (lights == fogs ? clouds.contains(DAY_HERE) ? "uniform float " + DAY_HERE + ";\n" : "" : LIGHT_FUNCTIONS + (lights.contains("outercraft_spill(") ? SPILL : "") + (lights.contains("outercraft_undimmed(") ? UNDIMMED : "") + (lights.contains("outercraft_share(") ? SHARE : ""))
				+ (clouds.contains(UP_IN_WORLD) || USES_SKY.matcher(clouds).find() ? "uniform vec3 " + UP_IN_WORLD + ";\n" : "") + (USES_SKY.matcher(clouds).find() ? FROM_SKY : "") + (clouds == heights || !PLACES.matcher(source).find() ? "" : CLOUD_FUNCTIONS);
		return declare(clouds, more);
	}

	/** The source with the heights of directions in the world's axes, as the skies known from packs take them, taken against OuterCraft's up (the same string if there are none). */
	private static String patchHeights(String source) {
		String patched = source;

		if (PHOTONS_SUN.matcher(source).find()) {
			patched = PHOTONS_HORIZON.matcher(patched).replaceAll("(direction_world + " + UP_IN_WORLD + " * min(-0.1 - dot(direction_world, " + UP_IN_WORLD + "), 0.0))");
			patched = PHOTONS_HEIGHT.matcher(patched).replaceAll("dot($1, " + UP_IN_WORLD + ")");
			patched = PHOTONS_FOG.matcher(patched).replaceAll("$1world_start_pos + outercraft_toSky(world_pos - world_start_pos)$2");
		}

		Matcher sky = SKY_IN_WORLD.matcher(patched);
		int close = sky.find() ? matchingBrace(patched, sky.end() - 1) : -1;

		if (close > 0) {
			String heights = SKYS_HEIGHT.matcher(patched.substring(sky.end(), close)).replaceAll("dot($1, " + UP_IN_WORLD + ")");
			patched = patched.substring(0, sky.end()) + SUN_MOVED.matcher(heights).replaceAll("sunVector * 0.5 + outercraft_fromSky(vec3(0.1))") + patched.substring(close);
		}

		patched = BLISS_UP.matcher(patched).replaceAll("$1" + UP_IN_WORLD);
		patched = BLISS_DOWN.matcher(patched).replaceAll("$1-" + UP_IN_WORLD);
		patched = BLISS_AROUND.matcher(patched).replaceAll("$0 pos = outercraft_fromSky(pos);");
		patched = BLISS_WAY.matcher(patched).replaceAll("$0 viewVector.xz *= mix(1.0, sqrt(max(1.0 - viewVector.y * viewVector.y, 0.0)) / max(length(viewVector.xz), 0.0001), clamp((1.0 - " + UP_IN_WORLD + ".y) * 20.0, 0.0, 1.0));");
		return patched.equals(source) ? source : patched;
	}

	/**
	 * A pack's settings file as Iris reads it ({@code shaders.properties}), with the hours Photon works out there (how much of sunrise, noon, sunset and
	 * midnight it is) told by how high the sun stands against up at the camera ({@code upPosition}, see {@code CelestialUniformsMixin}) and by the time
	 * of day, instead of by the world's axes. The same string for other packs.
	 */
	public static String patchProperties(String properties) {
		Matcher height = PHOTONS_SUN_HEIGHT.matcher(properties);

		if (!PHOTONS_VIEWS.matcher(properties).find() || !height.find()) {
			return properties;
		}

		String more = height.group() + "\nvariable.float.outercraft_sunHeight = view_sun_dir_x * view_up_dir_x + view_sun_dir_y * view_up_dir_y + view_sun_dir_z * view_up_dir_z";
		return PHOTONS_HOURS.matcher(properties.substring(0, height.start()) + more + properties.substring(height.end())).replaceAll(hours -> {
			String told = MORNING.matcher(hours.group()).replaceAll("if(sunAngle < 0.25, 1.0, if(sunAngle > 0.75, 1.0, 0.0))");
			told = AFTERNOON.matcher(told).replaceAll("if(sunAngle < 0.25, 0.0, if(sunAngle > 0.75, 0.0, 1.0))");
			return Matcher.quoteReplacement(BY_SUN_HEIGHT.matcher(told).replaceAll("outercraft_sunHeight"));
		});
	}

	/**
	 * BSL 8's way of reading a block's number, with its whole numbers written as the floats they are used as: some graphics
	 * drivers (AMD's, seen on 2026-12-23) can't choose between two meanings of it in the programs Iris makes of BSL's shadow
	 * program for clouds and lightning, and one program that fails turns the whole pack off. The same string if it isn't in there.
	 */
	private static String patchBlockNumbers(String source) {
		Matcher number = BLOCK_NUMBER.matcher(source);
		return number.find() ? number.replaceAll("mod(max(mc_Entity.x - $1.0, 0.0), $2.0)") : source;
	}

	/**
	 * Photon's light through leaves and snow with what of it shines from behind no brighter than the sky light there: far off
	 * it took that for the sun's own, so that woods and snow glowed on a planet's night side seen from space. (Its sky light
	 * is what OuterCraft lowers there, see {@link #LIGHT_FUNCTIONS}.) Likewise Bliss's sun through them. The same string if neither is in there.
	 */
	private static String patchShineThrough(String source) {
		Matcher through = SHINES_THROUGH.matcher(source);

		if (through.find()) {
			return through.replaceAll("$1 * (" + REAL_SUN + " > 0.5 ? light_levels.y * light_levels.y : 1.0)$2");
		}

		Matcher leaves = THROUGH_LEAVES.matcher(source);
		return leaves.find() ? leaves.replaceAll("$1 * (" + REAL_SUN + " > 0.5 ? smoothstep(0.5, 0.8, lightmap.y) : 1.0);") : source;
	}

	/**
	 * A stage of a pack's cloud program with what it draws made as bright as the star makes the cloud ({@link #CLOUD_FUNCTIONS}):
	 * packs light all clouds alike, whatever color they are given. By the vertex, after the stage's own work; the same
	 * string if it isn't understood.
	 */
	private static String patchClouds(String source) {
		boolean places = PLACES.matcher(source).find();
		source = CLOUDS_FADE.matcher(source).replaceAll("albedo.a *= color.a * (" + REAL_SUN + " > 0.5 ? 1.0 : vanillaFog);");
		source = CLOUDS_BY_HEIGHT.matcher(source).replaceAll("$1" + REAL_SUN + " > 0.5 ? dot(normal, upVec) * 0.5 + 0.5 : $2;");
		Matcher main = MAIN.matcher(source);

		if (!main.find() || !places && !COLORS.matcher(source).find()) {
			return source;
		}

		String passed = VARYING.matcher(source).find() ? "varying" : places ? "out" : "in";
		StringBuilder out = new StringBuilder(source.length() + 512).append(source, 0, main.start()).append("void outercraft_clouds()").append(source, main.end(), source.length());
		out.append("\n").append(places ? "" : "uniform vec3 " + CLOUD_TINT + ";\n").append(passed).append(" float outercraft_cloudDay;\n\nvoid main() {\n\toutercraft_clouds();\n\t");

		if (places) {
			out.append("outercraft_cloudDay = outercraft_starlight((outercraft_viewToBody * (gl_ModelViewMatrix * gl_Vertex)).xyz);");
		} else {
			lightsClouds = true;
			// (As bright as it looks, which most packs' pictures are kept as; in the light's true strengths, about its square. Those packs
			// make their nights lighter as eyes used to the dark would, where clouds far off in the sun came out as glaring white.)
			out.append("gl_FragData[0].rgb *= ").append(TRUE_STRENGTHS.matcher(source).find() ? "pow(min(outercraft_cloudDay, 1.6) * outercraft_cloudTint, vec3(2.0))" : "outercraft_cloudDay * outercraft_cloudTint").append(";");
		}

		return out.append("\n}\n").toString();
	}

	/**
	 * The source with the sky's color it takes its light's colors from made the one from the ground ({@link #DAY_SKY}); in
	 * the programs drawing what shows of a planet from above ({@link #OF_THE_GROUND}), all of it (the same string if there is none).
	 */
	private static String patchDaySky(String program, String source) {
		if (!DECLARES_SKY_COLOR.matcher(source).find()) {
			return source;
		}

		// (Its declaration too: so whatever else goes by the name in there still does.)
		if (OF_THE_GROUND.contains(program)) {
			return SKY_COLOR.matcher(source).replaceAll(DAY_SKY);
		}

		String patched = LIGHT_COLOR.matcher(source).replaceAll(light -> Matcher.quoteReplacement(SKY_COLOR.matcher(light.group()).replaceAll(DAY_SKY)));
		return patched.equals(source) ? source : patched;
	}

	/** The source without the moons packs paint opposite the sun (the same string if there are none). */
	private static String patchMoons(String source) {
		String patched = source, real = "\n\tif (" + REAL_SUN + " > 0.5) {\n\t\t";
		Matcher paints = PAINTS_MOON.matcher(patched);

		if (paints.find()) {
			patched = MOONS_GLOW.matcher(paints.replaceAll("$0" + real + "return $1;\n\t}\n")).replaceAll("$1" + REAL_SUN + " > 0.5 ? 0.0 : $2;");
		}

		patched = GIVES_MOON.matcher(patched).replaceAll("$0" + real + "return $1(0.0);\n\t}\n");
		patched = NEAR_MOON.matcher(patched).replaceAll("$0" + real + "VoM = 0.0;\n\t}\n");
		patched = NEAR_SUN_OR_MOON.matcher(patched).replaceAll("$1" + REAL_SUN + " > 0.5 ? VdotS : $2");
		patched = GLOWS_ROUND_ONE.matcher(patched).replaceAll("$1 || " + REAL_SUN + " > 0.5$2");
		// (As it is a quarter turn away from the moon, everywhere.)
		patched = HAZE_ROUND_MOON.matcher(patched).replaceAll("$1(" + REAL_SUN + " > 0.5 ? 0.0 : $2)");
		patched = FOG_ROUND_EITHER.matcher(patched).replaceAll("$1(" + REAL_SUN + " > 0.5 ? max($2, 0.0) : $2);");
		return patched.equals(source) ? source : patched;
	}

	/**
	 * The source with the sky a pack draws, and the sun it paints there, going out with the air ({@link #SPACE}; the same string if it draws none): where
	 * it puts it on what is left of the picture ({@link #SKY_WHERE_NOTHING_IS}), or all of what its program for the game's sky draws, unless
	 * its sky does so by its function (BSL's, see {@link #patchHorizon}).
	 */
	private static String patchSky(String program, String source) {
		Matcher nothing = SKY_WHERE_NOTHING_IS.matcher(source), behind = BEHIND_SKY.matcher(source);

		if (nothing.find()) {
			return nothing.replaceAll("$1 * (1.0 - " + SPACE + ");");
		}

		if (behind.find()) {
			return behind.replaceAll("Background = Background * (1.0 - " + SPACE + ") + Sky;");
		}

		Matcher main = MAIN.matcher(source);

		if (!program.equals(SKY) || PLACES.matcher(source).find() || SKY_BY_VIEW.matcher(source).find() || !COLORS.matcher(source).find() || !main.find()) {
			return source;
		}

		return source.substring(0, main.start()) + "void outercraft_sky()" + source.substring(main.end())
				+ "\nvoid main() {\n\toutercraft_sky();\n\tgl_FragData[0].rgb *= 1.0 - " + SPACE + ";\n}\n";
	}

	/**
	 * The source with the sky functions known from packs going on below the horizon as they are at it, but for what
	 * mirrors them, and those that make up a sky however little air there is going out with it (the same string if there is none).
	 */
	private static String patchHorizon(String source) {
		if (SKY_GOES_ON_ALREADY.matcher(source).find()) {
			skyGoesOn = true;
			return source;
		}

		Matcher byHeight = SKY_BY_HEIGHT.matcher(source);

		if (byHeight.find() && byHeight.group(1).matches("(?s).*\\bfloat\\s+VdotU\\b.*\\bbool\\s+doGround\\b.*")) {
			skyGoesOn = true;
			return source.substring(0, byHeight.end()) + "\n\tif (" + REAL_SUN + " > 0.5 && !doGround) {\n\t\tVdotU = max(VdotU, 0.0);\n\t}\n" + source.substring(byHeight.end());
		}

		Matcher byView = SKY_BY_VIEW.matcher(source);

		if (byView.find() && byView.group(1).matches("(?s).*\\bbool\\s+isReflection\\b.*")) {
			int close = matchingBrace(source, byView.end() - 1);
			Matcher height = HEIGHT_IN_VIEW.matcher(source).region(byView.end(), close < 0 ? byView.end() : close);

			String parameters = byView.group(1), arguments = arguments(parameters);

			if (height.find() && arguments != null) {
				skyGoesOn = true;
				return source.substring(0, byView.start()) + "vec3 GetSkyColor_outercraft(" + parameters + ") " + source.substring(byView.end() - 1, height.start())
						+ height.group(1) + "(" + REAL_SUN + " > 0.5 && !isReflection ? 0.0 : -1.0)" + height.group(2) + source.substring(height.end(), close + 1)
						+ "\nvec3 GetSkyColor(" + parameters + ") {\n\treturn GetSkyColor_outercraft(" + arguments + ") * (isReflection ? 1.0 : 1.0 - " + SPACE + ");\n}\n"
						+ source.substring(close + 1);
			}
		}

		Matcher map = SKY_FROM_MAP.matcher(source);

		if (map.find()) {
			skyGoesOn = true;
			String way = map.group(2);
			return source.substring(0, map.start()) + map.group(1) + "outercraft_overHorizon(" + way + ")" + map.group(3) + " * (1.0 - " + SPACE + ");" + source.substring(map.end());
		}

		return source;
	}

	/**
	 * Whether a pack's cloud program, by its two stages, draws nothing (Solas's and Photon's, which have clouds of their own only): OuterCraft's
	 * clouds then need one ({@link #ownClouds}). So they do for Bliss, which has none at all; other packs without one leave clouds to their program for
	 * particles, which draws them well enough.
	 *
	 * @param vertex the cloud program's stages; null for none
	 * @param particles the vertex stage of the pack's program for particles and the like; null for none
	 */
	public static boolean emptyClouds(@Nullable String vertex, @Nullable String fragment, @Nullable String particles) {
		if (vertex == null && fragment == null) {
			return particles != null && LIGHT_BY_SKY_MAP.matcher(particles).find();
		}

		return vertex != null && fragment != null && ONLY_PLACE.matcher(COMMENTS.matcher(vertex).replaceAll("").trim()).find()
				&& ONLY_NOTHING.matcher(COMMENTS.matcher(fragment).replaceAll("").trim()).find();
	}

	/** What tells the clouds' program of a pack that keeps its picture in the light's true strengths: Photon's and Bliss's of {@link #ownClouds}, and MakeUp's (by the sky it fades them into). */
	private static final Pattern TRUE_STRENGTHS = Pattern.compile("\\bin\\s+vec3\\s+outercraft_skylight\\s*;|\\btoLinear\\s*\\(\\s*TEXTURE\\.rgb\\s*\\)"
			+ "|\\btexture2DLod\\s*\\(\\s*gaux4\\s*,\\s*gl_FragCoord\\.xy\\s*\\*\\s*vec2\\s*\\(\\s*pixelSizeX\\b");

	/**
	 * A stage of a cloud program to put in place of an empty one ({@link #emptyClouds}): for Solas and Bliss, their program for particles,
	 * drawing white ones in full daylight (so that they have its sunsets and nights); for Photon, which keeps its picture in the light's true strengths, one lit by its
	 * own colors for the sun's light and the sky's; for others, OuterCraft's clouds in the game's color for them (dark by
	 * night), their sides toward the sun a little brighter.
	 *
	 * @param source the pack's own stage, whose version is kept; null if it has none
	 * @param particles the vertex stage of the pack's program for particles and the like; null for none
	 * @param particlesDrawn that program's fragment stage; null for none
	 */
	public static @Nullable String ownClouds(@Nullable String source, boolean fragment, @Nullable String particles, @Nullable String particlesDrawn) {
		if (particles != null && SCALED_UP.matcher(particles).find()) {
			return source;
		}

		if (particles != null && particlesDrawn != null && LIGHTS_PARTICLES.matcher(particlesDrawn).find() && PARTICLE.matcher(particlesDrawn).find()
				&& PASSES_LIGHT.matcher(particles).find() && PASSES_COLOR.matcher(particles).find() && PASSES_WAYS.matcher(particles).matches() && MAIN.matcher(particles).find()) {
			return fragment ? THINNER.matcher(PARTICLE.matcher(particlesDrawn).replaceAll("vec4(1.0)")).replaceAll("")
					: MAIN.matcher(particles).replaceFirst("void outercraft_particle()") + """


					void main() {
					    outercraft_particle();
					    // Lit as a whole from above and the sun's (by night the moon's) side, their undersides a little darker: as thin as they are, light goes through them.
					    color = vec4(vec3(0.88 + 0.12 * dot(normal, upVec)), gl_Color.a);
					    normal = normalize(upVec * 1.1 + sunVec * (dot(sunVec, upVec) < 0.0 ? -1.0 : 1.0));
					    lmCoord = vec2(0.0, 1.0);
					}
					""";
		}

		if (particles != null && particlesDrawn != null && LIGHT_BY_SKY_MAP.matcher(particles).find() && DRAWN_BY.matcher(particlesDrawn).find() && MAIN.matcher(particles).find()) {
			return fragment ? FADES_FAR_OFF.matcher(DRAWN_BY.matcher(particlesDrawn).replaceAll("$1$2")).replaceAll("")
					: MAIN.matcher(particles).replaceFirst("void outercraft_particle()") + """


					void main() {
					    outercraft_particle();
					    // In full light from the sky, their sides toward the sun (by night the moon) a little brighter.
					    float sun = max(dot(mat3(gbufferModelViewInverse) * normalize(gl_NormalMatrix * gl_Normal), WsunVec), 0.0);
					    color = vec4(vec3(0.8 + 0.2 * sun), gl_Color.a);
					    lmtexcoord.zw = vec2(0.0, 1.0);
					}
					""";
		}

		if (source == null) {
			return null;
		}

		Matcher version = VERSION.matcher(source);
		String head = version.find() ? version.group() : "#version 330 compatibility\n";

		if (particles != null && LIGHT_IN_SKY_MAP.matcher(particles).find() || particlesDrawn != null && LIGHT_IN_SKY_MAP.matcher(particlesDrawn).find()) {
			return head + (fragment ? """
					uniform vec3 shadowLightPosition;

					in vec4 outercraft_tint;
					in vec3 outercraft_normal;
					flat in vec3 outercraft_sunlight;
					flat in vec3 outercraft_skylight;

					/* RENDERTARGETS: 13 */
					void main() {
					    float sun = max(dot(normalize(outercraft_normal), normalize(shadowLightPosition)), 0.0);
					    gl_FragData[0] = vec4((outercraft_sunlight * (0.35 + 0.45 * sun) + outercraft_skylight) * 0.3, outercraft_tint.a);
					}
					""" : """
					uniform sampler2D colortex4;

					out vec4 outercraft_tint;
					out vec3 outercraft_normal;
					flat out vec3 outercraft_sunlight;
					flat out vec3 outercraft_skylight;

					void main() {
					    outercraft_tint = gl_Color;
					    outercraft_normal = normalize(gl_NormalMatrix * gl_Normal);
					    outercraft_sunlight = texelFetch(colortex4, ivec2(191, 0), 0).rgb;
					    outercraft_skylight = texelFetch(colortex4, ivec2(191, 1), 0).rgb;
					    gl_Position = ftransform();
					}
					""");
		}

		return head + (fragment ? """
				uniform vec3 sunPosition;

				in vec4 outercraft_tint;
				in vec3 outercraft_normal;

				/* DRAWBUFFERS:0 */
				void main() {
				    float sun = max(dot(normalize(outercraft_normal), normalize(sunPosition)), 0.0);
				    gl_FragData[0] = vec4(outercraft_tint.rgb * (0.88 + 0.2 * sun), outercraft_tint.a);
				}
				""" : """
				out vec4 outercraft_tint;
				out vec3 outercraft_normal;

				void main() {
				    outercraft_tint = gl_Color;
				    outercraft_normal = normalize(gl_NormalMatrix * gl_Normal);
				    gl_Position = ftransform();
				}
				""");
	}

	/** The source with each vertex's light levels read through the light patch ({@link #LIGHT_FUNCTIONS}), and what a pack takes from them past its shadow map put right ({@link #UNDIMMED}; the same string if there are none). */
	private static String patchLights(String source) {
		Matcher sun = SUN_BY_LEVEL.matcher(source);

		if (sun.find() && LIGHTS_BY_PLACE.matcher(source).find()) {
			return sun.replaceAll("(getFakeShadow(outercraft_undimmed(viewPos, lightmap.y).x) * outercraft_undimmed(viewPos, lightmap.y).y)");
		}

		Matcher mirrored = MIRRORED_SKY.matcher(source), place = PLACE_IN_VIEW.matcher(source);

		if (mirrored.find() && place.find()) {
			return mirrored.replaceAll("$1 * outercraft_share(" + place.group(1) + ");");
		}

		Matcher water = WATERS_LIGHT.matcher(source);

		if (water.find()) {
			return water.replaceAll("$1smoothstep(0.24, 0.6, outercraft_share(viewPos0)) * $2");
		}

		Matcher light = LIGHT_COORD.matcher(source);

		if (!light.find() || SAMPLES_LIGHTMAP.matcher(source).find()) {
			return source;
		}

		LIGHTS_PATCHED.incrementAndGet();
		lightsFaces = true;
		return light.replaceAll("outercraft_spill(gl_MultiTexCoord1)");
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
	 * The source with each of the air's fog functions known from packs ({@link #FOG_FUNCTION}, {@link #FOG_RESULT}) made
	 * to do as much as there is air ({@link #SPACE}; the same string if there is none).
	 */
	private static String patchFogs(String given) {
		Matcher shafts = SHAFTS_BY_FAR.matcher(given);
		String source = shafts.find() ? shafts.replaceAll("(0.2 * (" + REAL_SUN + " > 0.5 ? min(far, 256.0) : far) - near)") : given;
		Matcher moons = MOONS_SHAFTS.matcher(source);
		source = moons.find() ? moons.replaceAll("(" + REAL_SUN + " > 0.5 ? 0.0 : $0)") : source;
		Matcher haze = HAZE_BY_DISTANCE.matcher(source);
		source = haze.find() ? haze.replaceAll("$1(" + REAL_SUN + " > 0.5 && fogEnd > 50000.0 ? 1024.0 / max(1.0 - " + SPACE + ", 0.001) : $2)$3") : source;
		Matcher border = BORDER_FOG.matcher(source), mixed = FOG_MIXED_IN.matcher(source);
		String patched = patchFogResults(patchFogChanges(border.find() ? border.replaceAll("$1 * (1.0 - " + SPACE + ");")
				: mixed.find() ? mixed.replaceAll("$1 * (1.0 - " + SPACE + ")$2") : source));

		if (patched != given) {
			FOGS_PATCHED.incrementAndGet();
		}

		return patched;
	}

	/** {@link #patchFogs} for those that give back what the fog does: what they give back taken toward what no fog would. */
	private static String patchFogResults(String source) {
		Matcher m = FOG_RESULT.matcher(source);
		StringBuilder out = new StringBuilder(source.length() + 512);
		int copied = 0;

		while (m.find()) {
			int open = m.end() - 1, close = m.start() < copied ? -1 : matchingBrace(source, open);
			String arguments = close < 0 ? null : arguments(m.group(3));

			if (arguments == null) {
				continue;
			}

			String type = m.group(1), name = m.group(2), none = type.equals("float") ? name.startsWith("fun") ? "0.0" : "1.0" : type.equals("mat2x3") ? "mat2x3(vec3(0.0), vec3(1.0))"
					: name.equals("GetVolumetricFog") ? "vec4(0.0, 0.0, 0.0, 1.0)" : name.equals("funLensFlare") ? arguments : type + "(0.0)";
			String[] changed = changed(m.group(3));
			out.append(source, copied, m.start());
			out.append(type).append(" ").append(name).append("_outercraft(").append(m.group(3)).append(") ").append(source, open, close + 1);
			out.append("\n").append(type).append(" ").append(name).append("(").append(m.group(3)).append(") {\n").append(changed[0]).append("\t").append(type).append(" outercraft_fog = ").append(name)
					.append("_outercraft(").append(arguments).append(");\n").append(changed[1]).append("\treturn outercraft_fog + (").append(none).append(" - outercraft_fog) * ").append(SPACE).append(";\n}\n");
			copied = close + 1;
		}

		return copied == 0 ? source : out.append(source, copied, source.length()).toString();
	}

	/** The names of a function's parameters, for calling it with them; null if they aren't understood. */
	private static String arguments(String parameters) {
		StringBuilder names = new StringBuilder();

		for (String parameter : parameters.split(",")) {
			String[] words = parameter.trim().split("\\s+");

			if (words.length < 2 || !words[words.length - 1].matches("[A-Za-z_]\\w*")) {
				return null;
			}

			names.append(names.isEmpty() ? "" : ", ").append(words[words.length - 1]);
		}

		return names.toString();
	}

	/**
	 * {@link #patchFogs} for those that change what they are given: each renamed, and in its place one that calls it and
	 * takes what it changed (its inout numbers and vectors) back toward what they were by how far toward space the sky is.
	 */
	private static String patchFogChanges(String source) {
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

			String name = m.group(1), parameters = m.group(2), arguments = arguments(parameters);

			if (arguments == null) {
				continue;
			}

			String[] changed = changed(parameters);

			if (changed[1].isEmpty()) {
				continue;
			}

			out.append(source, copied, m.start());
			out.append("void ").append(name).append("_outercraft(").append(parameters).append(") ");
			out.append(source, open, close + 1);
			out.append("\nvoid ").append(name).append("(").append(parameters).append(") {\n").append(changed[0]);
			out.append("\t").append(name).append("_outercraft(").append(arguments).append(");\n").append(changed[1]).append("}\n");
			copied = close + 1;
			patched++;
		}

		if (patched == 0) {
			return source;
		}

		out.append(source, copied, source.length());
		return out.toString();
	}

	/** Statements that keep what a function with these parameters changes of what it is given (its inout numbers and vectors), and that take them back toward that by how far toward space the sky is. */
	private static String[] changed(String parameters) {
		StringBuilder save = new StringBuilder(), restore = new StringBuilder();

		for (String parameter : parameters.split(",")) {
			String[] words = parameter.trim().split("\\s+");

			if (words.length > 2 && words[0].equals("inout") && words[words.length - 2].matches("float|vec[234]")) {
				String variable = words[words.length - 1], type = words[words.length - 2];
				save.append("\t").append(type).append(" outercraft_was_").append(variable).append(" = ").append(variable).append(";\n");
				restore.append("\t").append(variable).append(" = mix(").append(variable).append(", outercraft_was_").append(variable).append(", ").append(SPACE).append(");\n");
			}
		}

		return new String[]{save.toString(), restore.toString()};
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
		return afterVersion(source, "uniform float " + REAL_SUN + ";\n" + more);
	}

	/** A stage with text put in after its version and extension lines. */
	static String afterVersion(String source, String more) {
		Matcher version = VERSION.matcher(source);
		int at = version.find() ? version.end() : 0;
		return source.substring(0, at) + more + source.substring(at);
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
