package dev.outercraft.compat.shaderpacks;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;

/** The sun rewrites for shader packs of BSL's family (see {@link PackSourcePatches}). */
class PackSourcePatchesTest {
	private static final String SUN_FROM_TIME = "(gbufferModelView * vec4(vec3(-sin(ang), cos(ang) * rot) * 2000.0, 1.0)).xyz";

	@Test
	void sunFromTimeReadsTheRealOneInTheUniverse() {
		String source = "#version 330 compatibility\n#extension GL_ARB_shader_texture_lod : enable\nuniform mat4 gbufferModelView;\nvoid main() {\n\tvec3 sunVec = normalize(" + SUN_FROM_TIME
				+ ");\n}\n";
		String patched = PackSourcePatches.patch(source);
		assertTrue(patched.contains("normalize((outercraft_realSun > 0.5 ? sunPosition * 20.0 : " + SUN_FROM_TIME + "))"), patched);
		// Declared once, after the version and extension lines.
		assertTrue(patched.startsWith("#version 330 compatibility\n#extension GL_ARB_shader_texture_lod : enable\nuniform float outercraft_realSun;\nuniform vec3 sunPosition;\n"), patched);
	}

	@Test
	void everySunInAStageAndNotTwice() {
		String source = "#version 120\nuniform vec3 sunPosition;\nvoid a() { sunVec = normalize(" + SUN_FROM_TIME + "); }\nvoid b() { v = normalize("
				+ SUN_FROM_TIME.replace(" ", "") + "); }\n";
		String patched = PackSourcePatches.patch(source);
		assertEquals(2, patched.split("outercraft_realSun > 0.5", -1).length - 1, patched);
		// sunPosition was already declared: not again.
		assertEquals(1, patched.split("uniform vec3 sunPosition;", -1).length - 1, patched);
		assertEquals(patched, PackSourcePatches.patch(patched), "patching twice should change nothing");
	}

	@Test
	void upFromTheViewReadsOuterCraftsInTheUniverse() {
		String source = "#version 330\nuniform mat4 gbufferModelView;\nvoid main() {\n\tupVec = normalize(gbufferModelView[1].xyz);\n\tvec3 u = gbufferModelView [1]. xyz;\n}\n";
		String patched = PackSourcePatches.patch(source);
		assertTrue(patched.contains("upVec = normalize((outercraft_realSun > 0.5 ? outercraft_up : gbufferModelView[1].xyz));"), patched);
		assertEquals(2, patched.split("outercraft_up :", -1).length - 1, patched);
		// Only what is used is declared: no sun here.
		assertTrue(patched.startsWith("#version 330\nuniform float outercraft_realSun;\nuniform vec3 outercraft_up;\nuniform mat4"), patched);
		assertEquals(patched, PackSourcePatches.patch(patched), "patching twice should change nothing");

		// With a sun as well: both, each declared once.
		String both = PackSourcePatches.patch("#version 330\nvoid main() { sunVec = normalize(" + SUN_FROM_TIME + "); upVec = normalize(gbufferModelView[1].xyz); }\n");
		assertTrue(both.startsWith("#version 330\nuniform float outercraft_realSun;\nuniform vec3 sunPosition;\nuniform vec3 outercraft_up;\n"), both);
		assertEquals(1, both.split("uniform float outercraft_realSun;", -1).length - 1, both);
	}

	@Test
	void airsFogThinsWithTheAir() {
		String source = "#version 330\nvoid DoBorderFog(inout vec4 color, inout float skyFade, float lPos, float VdotU) {\n\tif (lPos > 1.0) { color.rgb *= 0.5; }\n\tskyFade = 1.0;\n}\n"
				+ "void main() { vec4 c = vec4(1.0); float f = 0.0; DoBorderFog(c, f, 2.0, 0.0); }\n";
		String patched = PackSourcePatches.patch(source);
		// The pack's own, renamed, body and all.
		assertTrue(patched.contains("void DoBorderFog_outercraft(inout vec4 color, inout float skyFade, float lPos, float VdotU) {\n\tif (lPos > 1.0) { color.rgb *= 0.5; }\n\tskyFade = 1.0;\n}"),
				patched);
		// In its place: it, with what it changed taken back toward what it was by how far toward space the sky is.
		assertTrue(patched.contains("void DoBorderFog(inout vec4 color, inout float skyFade, float lPos, float VdotU) {\n\tvec4 outercraft_was_color = color;\n"
				+ "\tfloat outercraft_was_skyFade = skyFade;\n\tDoBorderFog_outercraft(color, skyFade, lPos, VdotU);\n\tcolor = mix(color, outercraft_was_color, outercraft_space);\n"
				+ "\tskyFade = mix(skyFade, outercraft_was_skyFade, outercraft_space);\n}"), patched);
		assertTrue(patched.contains("DoBorderFog(c, f, 2.0, 0.0);"), "calls are left as they were: " + patched);
		assertTrue(patched.startsWith("#version 330\nuniform float outercraft_realSun;\nuniform float outercraft_space;\nvoid"), patched);
		assertEquals(patched, PackSourcePatches.patch(patched), "patching twice should change nothing");
	}

	@Test
	void lightLevelsSpillOverEdges() {
		String source = "#version 120\nvarying vec2 lmCoord;\nvoid main() {\n\tlmCoord = (gl_TextureMatrix[1] * gl_MultiTexCoord1).xy;\n\tgl_Position = ftransform();\n}\n";
		String patched = PackSourcePatches.patch(source);
		assertTrue(patched.contains("lmCoord = (gl_TextureMatrix[1] * outercraft_spill(gl_MultiTexCoord1)).xy;"), patched);
		// Its functions and uniforms once, after the version line, before anything of the pack's.
		assertTrue(patched.startsWith("#version 120\nuniform float outercraft_realSun;\nuniform mat4 outercraft_viewToBody;\n"), patched);
		assertEquals(1, patched.split("vec4 outercraft_spill\\(vec4 uv\\)", -1).length - 1, patched);
		assertTrue(patched.indexOf("vec4 outercraft_spill(vec4 uv)") < patched.indexOf("varying vec2 lmCoord;"), patched);
		assertEquals(patched, PackSourcePatches.patch(patched), "patching twice should change nothing");

		// A stage looking its light up in the lightmap (which OuterCraft hands each face its own of) is left alone.
		String lightmapped = "#version 120\nuniform sampler2D lightmap;\nvoid main() { vec2 lm = gl_MultiTexCoord1.xy; c = texture2D(lightmap, lm / 256.0); }\n";
		assertEquals(lightmapped, PackSourcePatches.patch(lightmapped));
		// And none of a name merely like it.
		String other = "#version 120\nvoid main() { x = gl_MultiTexCoord10; }\n";
		assertEquals(other, PackSourcePatches.patch(other));
	}

	@Test
	void fogThatIsGivenBackThinsWithTheAir() {
		String source = "#version 400 compatibility\nmat2x3 raymarch_air_fog(vec3 from, vec3 to, bool sky) { return mat2x3(to, from); }\nfloat border_fog(vec3 at, vec3 way) {\n\treturn at.x;\n}\n"
				+ "void main() { mat2x3 f = raymarch_air_fog(a, b, true); float border_fog = border_fog(a, b); }\n";
		String patched = PackSourcePatches.patch(source);
		assertTrue(patched.contains("mat2x3 raymarch_air_fog_outercraft(vec3 from, vec3 to, bool sky) { return mat2x3(to, from); }"), patched);
		// No light added and all of it let through, where there is no air.
		assertTrue(patched.contains("mat2x3 raymarch_air_fog(vec3 from, vec3 to, bool sky) {\n\tmat2x3 outercraft_fog = raymarch_air_fog_outercraft(from, to, sky);\n"
				+ "\treturn outercraft_fog + (mat2x3(vec3(0.0), vec3(1.0)) - outercraft_fog) * outercraft_space;\n}"), patched);
		assertTrue(patched.contains("float border_fog(vec3 at, vec3 way) {\n\tfloat outercraft_fog = border_fog_outercraft(at, way);\n\treturn outercraft_fog + (1.0 - outercraft_fog) * outercraft_space;\n}"),
				patched);
		assertTrue(patched.contains("float border_fog = border_fog(a, b);"), "calls are left as they were: " + patched);
		assertEquals(patched, PackSourcePatches.patch(patched), "patching twice should change nothing");
	}

	@Test
	void theLensAndTheSkysSunGoOutWithTheAir() {
		// The flares put on the picture, given back as light, and given back on it.
		String patched = PackSourcePatches.patch("composite5", "void LensFlare(inout vec3 color, vec2 at, float m) {\n\tcolor += m;\n}\nvoid main() { LensFlare(c, p, 1.0); }\n");
		assertTrue(patched.contains("void LensFlare(inout vec3 color, vec2 at, float m) {\n\tvec3 outercraft_was_color = color;\n\tLensFlare_outercraft(color, at, m);\n"
				+ "\tcolor = mix(color, outercraft_was_color, outercraft_space);\n}"), patched);
		patched = PackSourcePatches.patch("composite5", "vec3 GetLensFlare(vec2 at, float m) {\n\treturn vec3(m);\n}\n");
		assertTrue(patched.contains("return outercraft_fog + (vec3(0.0) - outercraft_fog) * outercraft_space;"), patched);
		patched = PackSourcePatches.patch("composite1", "vec3 funLensFlare(vec3 color) {\n\treturn color * 2.0;\n}\n");
		assertTrue(patched.contains("vec3 outercraft_fog = funLensFlare_outercraft(color);\n\treturn outercraft_fog + (color - outercraft_fog) * outercraft_space;"), patched);

		// What the sky's own program draws, and only its stage that does.
		String sky = "#version 330 compatibility\nvoid main() {\n\tgl_FragData[0] = vec4(25.0);\n}\n";
		patched = PackSourcePatches.patch("gbuffers_skybasic", sky);
		assertTrue(patched.contains("void outercraft_sky() {\n\tgl_FragData[0] = vec4(25.0);\n}\n\nvoid main() {\n\toutercraft_sky();\n\tgl_FragData[0].rgb *= 1.0 - outercraft_space;\n}"), patched);
		assertTrue(patched.startsWith("#version 330 compatibility\nuniform float outercraft_realSun;\nuniform float outercraft_space;\n"), patched);
		assertEquals(patched, PackSourcePatches.patch("gbuffers_skybasic", patched), "patching twice should change nothing");
		assertEquals(sky, PackSourcePatches.patch("gbuffers_basic", sky));
		String places = "void main() { gl_Position = ftransform(); }\n";
		assertEquals(places, PackSourcePatches.patch("gbuffers_skybasic", places));

		// And the skies put where nothing is drawn: Solas's, Photon's and Sildur's.
		assertTrue(PackSourcePatches.patch("deferred2", "void main() {\n\tif (z1 == 1.0) color = skyColor;\n}\n").contains("if (z1 == 1.0) color = skyColor * (1.0 - outercraft_space);"));
		patched = PackSourcePatches.patch("deferred4", "vec3 draw_sky(vec3 way, vec3 air) { return air; }\nvoid main() {\n\tfragment_color = draw_sky(\n\t\tdirection_world,\n\t\tatmosphere\n\t);\n}\n");
		assertTrue(patched.contains("\t\tatmosphere\n\t) * (1.0 - outercraft_space);") && patched.contains("vec3 draw_sky(vec3 way, vec3 air) { return air; }"), patched);
		assertTrue(PackSourcePatches.patch("deferred", "void main() { albedo.rgb = skyC; }").contains("albedo.rgb = skyC * (1.0 - outercraft_space);"));
	}

	@Test
	void packsPaintNoMoonsOppositeTheSun() {
		String bliss = PackSourcePatches.patch("vec3 drawMoon(vec3 PlayerPos, vec3 WorldSunVec, vec3 Color, inout vec3 occludeStars){\n\treturn Color;\n}\n");
		assertTrue(bliss.contains("inout vec3 occludeStars){\n\tif (outercraft_realSun > 0.5) {\n\t\treturn vec3(0.0);\n\t}\n\n\treturn Color;"), bliss);
		String photon = PackSourcePatches.patch("vec4 draw_moon(vec3 ray_dir) {\n\treturn vec4(1.0);\n}\nvoid main() { vec4 moon = draw_moon(ray_dir); }\n");
		assertTrue(photon.contains("vec4 draw_moon(vec3 ray_dir) {\n\tif (outercraft_realSun > 0.5) {\n\t\treturn vec4(0.0);\n\t}\n") && photon.contains("vec4 moon = draw_moon(ray_dir);"), photon);
		String solas = PackSourcePatches.patch("void drawSunMoon(inout vec3 color, in float VoS, in float VoM, in float caveFactor, inout float occlusion) {\n\tcolor += VoM;\n}\n");
		assertTrue(solas.contains("inout float occlusion) {\n\tif (outercraft_realSun > 0.5) {\n\t\tVoM = 0.0;\n\t}\n\n\tcolor += VoM;"), solas);
		String complementary = PackSourcePatches.patch("void main() {\n\tfloat VdotSML = sunVisibility > 0.5 ? VdotS : -VdotS;\n\tfloat absVdotS = abs(VdotS);\n}\n");
		assertTrue(complementary.contains("float VdotSML = sunVisibility > 0.5 || outercraft_realSun > 0.5 ? VdotS : -VdotS;"), complementary);
		assertTrue(complementary.contains("float absVdotS = outercraft_realSun > 0.5 ? VdotS : abs(VdotS);"), complementary);
		assertEquals(complementary, PackSourcePatches.patch(complementary), "patching twice should change nothing");
	}

	/** Seen on 2026-12-24: with Photon a bright glow, as of a moon behind haze, opposite the star, where no moon was. */
	@Test
	void hazeGlowsRoundNoMoon() {
		for (String[] haze : new String[][] {{"float mie_phase_moon = atmosphere_mie_phase(", "nu_moon", ", use_klein_nishina_phase);"},
				{"vec3 mie_phase_moon = atmosphere_mie_phase_moon(", "nu_moon", ");"}, {"vec2 phaseMoon = sky_phase(", "dot(viewVector, moonVector)", ", 0.8);"}}) {
			String patched = PackSourcePatches.patch("#version 330\nvoid main() {\n\t" + String.join("", haze) + "\n}\n");
			assertTrue(patched.contains(haze[0] + "(outercraft_realSun > 0.5 ? 0.0 : " + haze[1] + ")" + haze[2]), patched);
			assertTrue(patched.contains("uniform float outercraft_realSun;"), patched);
			assertEquals(patched, PackSourcePatches.patch(patched), "patching twice should change nothing");
		}

		// Bliss's fog, by the light's sign: 1 is the sun's, -1 the moon's.
		String fog = PackSourcePatches.patch("#version 330\nvoid main() {\n\tfloat SdotV = dot(sunVec, normalize(viewPosition))*lightCol.a;\n}\n");
		assertTrue(fog.contains("float SdotV = dot(sunVec, normalize(viewPosition))*(outercraft_realSun > 0.5 ? max(lightCol.a, 0.0) : lightCol.a);"), fog);
		assertEquals(fog, PackSourcePatches.patch(fog), "patching twice should change nothing");

		// The sun's stays.
		String sun = "#version 330\nvoid main() {\n\tfloat mie_phase_sun  = atmosphere_mie_phase(nu_sun, use_klein_nishina_phase);\n}\n";
		assertEquals(sun, PackSourcePatches.patch(sun));
	}

	@Test
	void lightTakenFromTheSkyIsTheGrounds() {
		String source = "#version 330\nuniform vec3 skyColor;\nvec3 noonClearAmbientColor = pow(skyColor, vec3(0.75)) * 0.85;\nvec3 lightColRaw = mix(a, skyColor, 0.5);\n"
				+ "vec3 sky = skyColor;\nbool x = ambient == skyColor;\n";
		String patched = PackSourcePatches.patch("deferred1", source);
		assertTrue(patched.contains("vec3 noonClearAmbientColor = pow(outercraft_daySky, vec3(0.75)) * 0.85;"), patched);
		assertTrue(patched.contains("vec3 lightColRaw = mix(a, outercraft_daySky, 0.5);"), patched);
		// The sky itself, and what only compares, are left.
		assertTrue(patched.contains("uniform vec3 skyColor;") && patched.contains("vec3 sky = skyColor;") && patched.contains("bool x = ambient == skyColor;"), patched);
		assertTrue(patched.startsWith("#version 330\nuniform float outercraft_realSun;\nuniform vec3 outercraft_daySky;\n"), patched);

		// All of it, in the programs that draw what shows of a planet from above.
		String water = PackSourcePatches.patch("gbuffers_water", source);
		assertTrue(!water.contains("skyColor") && water.contains("uniform vec3 outercraft_daySky;\n") && water.contains("vec3 sky = outercraft_daySky;"), water);
		assertEquals(1, water.split("uniform vec3 outercraft_daySky;", -1).length - 1, water);

		// A stage that is given no sky color has nothing to change, whatever its variables are called.
		String local = "#version 330\nvec3 skyColor = vec3(1.0);\nvec3 ambient = skyColor;\n";
		assertEquals(local, PackSourcePatches.patch("gbuffers_water", local));
	}

	@Test
	void skyGoesOnBelowTheHorizon() {
		PackSourcePatches.packLoading();
		String complementary = "#version 330\nvec3 GetSky(float VdotU, float VdotS, float dither, bool doGlare, bool doGround) {\n\treturn vec3(VdotU);\n}\n";
		String patched = PackSourcePatches.patch(complementary);
		assertTrue(patched.contains("bool doGround) {\n\tif (outercraft_realSun > 0.5 && !doGround) {\n\t\tVdotU = max(VdotU, 0.0);\n\t}\n\n\treturn vec3(VdotU);"), patched);
		assertTrue(PackSourcePatches.skyGoesOn());

		PackSourcePatches.packLoading();
		assertTrue(!PackSourcePatches.skyGoesOn());
		String bsl = "#version 120\nvec3 GetSkyColor(vec3 viewPos, bool isReflection) {\n\tfloat VoU = clamp(dot(nViewPos,  upVec), -1.0, 1.0);\n\tfloat VoL = clamp(dot(nViewPos, sunVec), -1.0, 1.0);\n}\n";
		patched = PackSourcePatches.patch(bsl);
		assertTrue(patched.contains("float VoU = clamp(dot(nViewPos,  upVec), (outercraft_realSun > 0.5 && !isReflection ? 0.0 : -1.0), 1.0);"), patched);
		assertTrue(patched.contains("float VoL = clamp(dot(nViewPos, sunVec), -1.0, 1.0);"), patched);
		assertTrue(PackSourcePatches.skyGoesOn());
		// And going out with the air, but for what mirrors it.
		assertTrue(patched.contains("vec3 GetSkyColor_outercraft(vec3 viewPos, bool isReflection) {\n\tfloat VoU"), patched);
		assertTrue(patched.endsWith("}\nvec3 GetSkyColor(vec3 viewPos, bool isReflection) {\n\treturn GetSkyColor_outercraft(viewPos, isReflection) * (isReflection ? 1.0 : 1.0 - outercraft_space);\n}\n\n"), patched);
		assertEquals(1, patched.split("uniform float outercraft_space;", -1).length - 1, patched);

		// Bliss's, looked up in its map.
		PackSourcePatches.packLoading();
		String bliss = "#version 330 compatibility\nvoid main() {\n\tvec3 Sky = skyFromTex(feetPlayerPos_normalized, colortex4)/30.0 * 1.0;\n\tBackground += Sky;\n}\n";
		patched = PackSourcePatches.patch(bliss);
		assertTrue(patched.contains("vec3 Sky = skyFromTex(outercraft_overHorizon(feetPlayerPos_normalized), colortex4)/30.0 * 1.0 * (1.0 - outercraft_space);\n"
				+ "\tBackground = Background * (1.0 - outercraft_space) + Sky;"), patched);
		assertTrue(patched.contains("vec3 outercraft_overHorizon(vec3 d) {"), patched);
		assertTrue(patched.startsWith("#version 330 compatibility\nuniform float outercraft_realSun;\nuniform float outercraft_space;\nuniform vec3 outercraft_upInWorld;\n"), patched);
		assertTrue(PackSourcePatches.skyGoesOn());

		// Solas's and Photon's do so by themselves.
		for (String already : new String[] {"vec3 getAtmosphericScattering(vec3 viewPos, vec3 lightPos) { return vec3(0.0); }", "float horizon_mu = mix(-0.01, 0.03, x);"}) {
			PackSourcePatches.packLoading();
			assertEquals(already, PackSourcePatches.patch(already));
			assertTrue(PackSourcePatches.skyGoesOn(), already);
		}

		// Another pack's of the same name, which works otherwise.
		PackSourcePatches.packLoading();
		String other = "vec3 GetSkyColor(vec3 direction) { return vec3(0.0); }";
		assertEquals(other, PackSourcePatches.patch(other));
		assertTrue(!PackSourcePatches.skyGoesOn());
	}

	@Test
	void cloudsAreLitByTheStarWhereTheyAre() {
		PackSourcePatches.packLoading();
		String vertex = "#version 120\nvarying vec4 color;\nvoid main() {\n\tcolor = gl_Color;\n\tgl_Position = ftransform();\n}\n";
		String fragment = "#version 120\nvarying vec4 color;\nvoid main() {\n\tgl_FragData[0] = color;\n}\n";
		String v = PackSourcePatches.patch("gbuffers_clouds", vertex), f = PackSourcePatches.patch("gbuffers_clouds", fragment);
		assertTrue(v.contains("void outercraft_clouds() {\n\tcolor = gl_Color;") && v.contains("varying float outercraft_cloudDay;\n\nvoid main() {\n\toutercraft_clouds();\n\toutercraft_cloudDay = "), v);
		assertEquals(1, v.split("float outercraft_starlight\\(vec3 place", -1).length - 1, v);
		assertEquals(1, v.split("uniform mat4 outercraft_viewToBody;", -1).length - 1, v);
		assertTrue(f.endsWith("varying float outercraft_cloudDay;\n\nvoid main() {\n\toutercraft_clouds();\n\tgl_FragData[0].rgb *= outercraft_cloudDay * outercraft_cloudTint;\n}\n"), f);
		assertTrue(PackSourcePatches.lightsClouds());
		// Only in the clouds' program, and once.
		assertEquals(fragment, PackSourcePatches.patch("gbuffers_textured", fragment));
		assertEquals(f, PackSourcePatches.patch("gbuffers_clouds", f), "patching twice should change nothing");
		// In and out, where the pack is written that way.
		assertTrue(PackSourcePatches.patch("gbuffers_clouds", fragment.replace("varying", "in")).contains("\nin float outercraft_cloudDay;"));
		assertTrue(PackSourcePatches.patch("gbuffers_clouds", vertex.replace("varying", "out")).contains("\nout float outercraft_cloudDay;"));
	}

	@Test
	void emptyCloudProgramsAreReplaced() {
		String solasFragment = "#version 130\nfloat f(float x) { return x; }\n\n//Program//\nvoid main() {\n\t/* DRAWBUFFERS:0 */\n\tgl_FragData[0] = vec4(0.0);\n}\n";
		String solasVertex = "#version 130\nvoid main() {\n\tgl_Position = ftransform();\n}\n";
		String photonFragment = "#version 400 compatibility\n\nvoid main() {\n\tdiscard;\n}\n", photonVertex = "#version 400 compatibility\n\nvoid main() {\n\tgl_Position = vec4(-1.0);\n}\n";
		assertTrue(PackSourcePatches.emptyClouds(solasVertex, solasFragment, null));
		assertTrue(PackSourcePatches.emptyClouds(photonVertex, photonFragment, null));
		assertTrue(!PackSourcePatches.emptyClouds("void main() { color = gl_Color; gl_Position = ftransform(); }", "void main() { gl_FragData[0] = color; }", null));
		assertTrue(!PackSourcePatches.emptyClouds(null, photonFragment, null));
		// With none, the pack's program for particles draws them.
		assertTrue(!PackSourcePatches.emptyClouds(null, null, "void main() { color = gl_Color; gl_Position = ftransform(); }"));

		// Into the pack's picture, in the game's color; with Photon's light, into its layer for what is see-through.
		String own = PackSourcePatches.ownClouds(solasFragment, true, "#version 130\nvoid main() {}\n", null);
		assertTrue(own.startsWith("#version 130\n") && own.contains("DRAWBUFFERS:0") && own.contains("outercraft_tint.rgb"), own);
		String particles = "void main() { light_color = texelFetch(colortex4, ivec2(191, 0), 0).rgb; }";
		String lit = PackSourcePatches.ownClouds(photonVertex, false, particles, null);
		assertTrue(lit.startsWith("#version 400 compatibility\n") && lit.contains("texelFetch(colortex4, ivec2(191, 1), 0)"), lit);
		String drawn = PackSourcePatches.ownClouds(photonFragment, true, particles, null);
		assertTrue(drawn.contains("RENDERTARGETS: 13"));
		// (Its picture is kept in the light's true strengths.)
		assertTrue(PackSourcePatches.patch("gbuffers_clouds", drawn).contains("gl_FragData[0].rgb *= pow(min(outercraft_cloudDay, 1.6) * outercraft_cloudTint, vec3(2.0));"));
		// Drawn smaller and scaled up, it isn't known where they would go.
		assertEquals(photonVertex, PackSourcePatches.ownClouds(photonVertex, false, particles + "position_clip.xy = position_clip.xy * taau_render_scale + x;", null));
		// And those, lit by the star as any.
		assertTrue(PackSourcePatches.patch("gbuffers_clouds", own).contains("gl_FragData[0].rgb *= outercraft_cloudDay * outercraft_cloudTint;"));
	}

	/** Solas's own particles, drawn white and in full daylight. */
	@Test
	void solasDrawsCloudsAsItsParticles() {
		String empty = "#version 130\nvoid main() {\n\tgl_Position = ftransform();\n}\n";
		String vertex = "#version 130\nout vec2 texCoord;\nout vec2 lmCoord;\nout vec3 normal;\nout vec3 eastVec, northVec, sunVec, upVec;\nout vec4 color;\nvoid main() {\n\tlmCoord = (gl_TextureMatrix[1] * gl_MultiTexCoord1).xy;\n\tcolor = gl_Color;\n\tif (color.a < 0.1) color.a = 1.0;\n\tgl_Position = ftransform();\n}";
		String fragment = "#version 130\nin vec4 color;\nvoid gbuffersLighting(inout vec4 albedo, in vec3 screenPos) {}\nvoid main() {\n\tvec4 albedoTexture = texture2D(texture, texCoord);\n\tvec4 albedo = albedoTexture * color;\n\talbedo.a *= albedo.a;\n\tgl_FragData[0] = albedo;\n}";
		String v = PackSourcePatches.patch("gbuffers_clouds", PackSourcePatches.ownClouds(empty, false, vertex, fragment)), f = PackSourcePatches.patch("gbuffers_clouds", PackSourcePatches.ownClouds(empty, true, vertex, fragment));
		assertTrue(v.contains("void outercraft_particle() {\n\tlmCoord = ") && v.contains("void outercraft_clouds() {\n    outercraft_particle();\n") && v.contains("lmCoord = vec2(0.0, 1.0);\n}"), v);
		assertTrue(v.contains("out float outercraft_cloudDay;\n\nvoid main() {\n\toutercraft_clouds();\n\toutercraft_cloudDay = ") && !v.contains("outercraft_spill"), v);
		assertTrue(f.contains("vec4 albedoTexture = vec4(1.0);") && !f.contains("albedo.a *=") && f.contains("gl_FragData[0].rgb *= outercraft_cloudDay * outercraft_cloudTint;"), f);
	}

	/** Bliss has no program for clouds at all: its own particles, likewise, in the light's true strengths. */
	@Test
	void blissDrawsCloudsAsItsParticles() {
		String vertex = "#version 330 compatibility\nvarying vec4 lmtexcoord;\nvarying vec4 color;\nflat varying vec3 WsunVec;\nvoid main() {\n\tlmtexcoord.zw = gl_MultiTexCoord1.xy / 240.0;\n\tgl_Position = ftransform();\n\tcolor = gl_Color;\n"
				+ "\tlightCol.rgb = texelFetch2D(colortex4,ivec2(6,37),0).rgb;\n\tWsunVec = lightCol.a * normalize(mat3(gbufferModelViewInverse) * sunPosition);\n}\n";
		String fragment = "#version 330 compatibility\nvarying vec4 color;\nvoid main() {\n\tvec4 TEXTURE = texture2D(texture, lmtexcoord.xy)*color;\n\tvec3 Albedo = toLinear(TEXTURE.rgb);\n\tgl_FragData[0] = vec4(Albedo, TEXTURE.a);\n"
				+ "\tif(TEXTURE.a < 0.7 && TEXTURE.a > 0.2) gl_FragData[0] *= clamp(1.0 - length(feetPlayerPos) / 100.0 ,0.0,1.0);\n\tgl_FragData[0].rgb *= 0.1;\n}\n";
		assertTrue(PackSourcePatches.emptyClouds(null, null, vertex));
		String v = PackSourcePatches.patch("gbuffers_clouds", PackSourcePatches.ownClouds(null, false, vertex, fragment)), f = PackSourcePatches.patch("gbuffers_clouds", PackSourcePatches.ownClouds(null, true, vertex, fragment));
		assertTrue(v.contains("void outercraft_particle() {\n\tlmtexcoord.zw = ") && v.contains("void outercraft_clouds() {\n    outercraft_particle();\n") && v.contains("lmtexcoord.zw = vec2(0.0, 1.0);\n}"), v);
		assertTrue(v.contains("varying float outercraft_cloudDay;") && !v.contains("outercraft_spill"), v);
		assertTrue(f.contains("vec4 TEXTURE = color;\n\tvec3 Albedo = toLinear(TEXTURE.rgb);\n\tgl_FragData[0] = vec4(Albedo, TEXTURE.a);\n\t\n\tgl_FragData[0].rgb *= 0.1;"), f);
		assertTrue(f.contains("gl_FragData[0].rgb *= pow(min(outercraft_cloudDay, 1.6) * outercraft_cloudTint, vec3(2.0));"), f);
		// (In its Nether and End, which have no such light, none.)
		assertTrue(!PackSourcePatches.emptyClouds(null, null, vertex.replace("WsunVec = ", "x = ")));
	}

	/** Shafts of light in the air: none without air. */
	@Test
	void lightShaftsThinWithTheAir() {
		String solas = PackSourcePatches.patch("composite3", "void computeVL(inout vec3 vl, in vec3 translucent, in float dither) {\n\tvl += translucent;\n}\n");
		assertTrue(solas.contains("vl = mix(vl, outercraft_was_vl, outercraft_space);") && solas.contains("computeVL_outercraft(vl, translucent, dither);"), solas);
		String bsl = PackSourcePatches.patch("composite", "vec3 GetLightShafts(float pixeldepth0, vec3 color) {\n\treturn color;\n}\n");
		assertTrue(bsl.contains("return outercraft_fog + (vec3(0.0) - outercraft_fog) * outercraft_space;"), bsl);
		String complementary = PackSourcePatches.patch("composite1", "vec4 GetVolumetricLight(inout float vlFactor,\n    float dither) {\n\treturn vec4(1.0);\n}\n");
		assertTrue(complementary.contains("vec4 outercraft_fog = GetVolumetricLight_outercraft(vlFactor, dither);"), complementary);
		// What such a function changes besides is taken back as well.
		assertTrue(complementary.contains("\tfloat outercraft_was_vlFactor = vlFactor;\n\tvec4 outercraft_fog = ")
				&& complementary.contains("\tvlFactor = mix(vlFactor, outercraft_was_vlFactor, outercraft_space);\n\treturn outercraft_fog + (vec4(0.0)"), complementary);
		// Bliss's fog says how much it lets through: all of it. So does its fog at the edge of the world, worked out in place.
		String bliss = PackSourcePatches.patch("composite3", "vec4 GetVolumetricFog(\n\tvec3 viewPosition,\n\tinout float atmosphereAlpha\n){\n\treturn vec4(1.0);\n}\n");
		assertTrue(bliss.contains("return outercraft_fog + (vec4(0.0, 0.0, 0.0, 1.0) - outercraft_fog) * outercraft_space;") && bliss.contains("atmosphereAlpha = mix(atmosphereAlpha, outercraft_was_atmosphereAlpha, outercraft_space);"), bliss);
		String edge = PackSourcePatches.patch("composite2", "void main() {\n\tfloat fog = 1.0;\n\tfog *= exp(-10.0 * pow(clamp(feetPlayerPos_normalized.y,0.0,1.0)*4.0,2.0));\n}\n");
		assertTrue(edge.contains("\tfog *= exp(-10.0 * pow(clamp(feetPlayerPos_normalized.y,0.0,1.0)*4.0,2.0)) * (1.0 - outercraft_space);\n") && edge.startsWith("uniform float outercraft_realSun;\nuniform float outercraft_space;\n"), edge);
	}

	@Test
	void leavesDontGlowOnTheNightSide() {
		String photon = "sss *= mix(1.0, ao * (clamp01(NoL) * 0.9 + 0.1), clamp01(shadow_distance_fade));";
		assertTrue(PackSourcePatches.patch("deferred4", photon + " vec3 x = gbufferModelView[1].xyz;").contains("(clamp01(NoL) * 0.9 + 0.1 * (outercraft_realSun > 0.5 ? light_levels.y * light_levels.y : 1.0)), clamp01(shadow_distance_fade));"));
		assertEquals("uniform float outercraft_realSun;\nDirect_SSS *= lightLeakFix * (outercraft_realSun > 0.5 ? smoothstep(0.5, 0.8, lightmap.y) : 1.0);", PackSourcePatches.patch("composite2", "Direct_SSS *= lightLeakFix;"));
	}

	/** What a pack declares in a list isn't declared again (which failed all of Solas 3.9). */
	@Test
	void solasSunFarOffIsByTheLevelAsItWas() {
		String fragment = """
				#version 330 compatibility
				vec3 getFakeShadow(float skyLight) {
					return vec3(pow(skyLight * skyLight, 32.0));
				}
				void gbuffersLighting(in vec4 color, inout vec4 albedo, in vec3 screenPos, in vec3 viewPos, in vec2 lightmap) {
				    vec3 fakeShadow = getFakeShadow(lightmap.y) * NoL;
				}
				void main() {
					gbuffersLighting(color, albedo, screenPos, viewPos, lightmap);
				}
				""";
		String patched = PackSourcePatches.patch("gbuffers_terrain", fragment);
		assertTrue(patched.contains("vec3 fakeShadow = (getFakeShadow(outercraft_undimmed(viewPos, lightmap.y).x) * outercraft_undimmed(viewPos, lightmap.y).y) * NoL;"), patched);
		assertTrue(patched.contains("vec2 outercraft_undimmed(vec3 viewPos, float level)") && patched.contains("float outercraft_brightest("), patched);
		// (Nothing of a vertex's in there.)
		assertFalse(patched.contains("gl_Vertex") || patched.contains("outercraft_spill"), patched);
		assertTrue(patched.contains("vec3 getFakeShadow(float skyLight) {"), patched);
	}

	@Test
	void uniformsInAListAreSeen() {
		String sun = PackSourcePatches.patch("composite14", "#version 330\nuniform vec3 cameraPosition, sunPosition;\nvoid main() { sunVec = normalize(" + SUN_FROM_TIME + "); }\n");
		assertTrue(sun.contains("outercraft_realSun > 0.5 ? sunPosition * 20.0") && !sun.contains("uniform vec3 sunPosition;"), sun);
		String sky = PackSourcePatches.patch("deferred1", "#version 330\nuniform vec3 cameraPosition, skyColor;\nvec3 ambientCol = skyColor * 2.0;\n");
		assertTrue(sky.contains("vec3 ambientCol = outercraft_daySky * 2.0;") && sky.contains("uniform vec3 outercraft_daySky;\n") && sky.contains("uniform vec3 cameraPosition, skyColor;"), sky);
	}

	/** Solas 3: the game's clouds by its own program, which fades them away and lights them by the height of a flat world's one layer. */
	@Test
	void solas3sCloudsDontFadeAway() {
		String fragment = "#version 330\nin vec4 color;\nvoid main() {\n\tvec4 albedo = texture2D(gtexture, texCoord);\n\tfloat cloudHeightFactor = clamp(worldPos.y + cameraPosition.y - cloudHeight - 0.5, 0.0, 4.0) * 0.25;\n"
				+ "\talbedo.a *= color.a * vanillaFog;\n\tgl_FragData[0] = albedo;\n}\n";
		String clouds = PackSourcePatches.patch("gbuffers_clouds", fragment);
		assertTrue(clouds.contains("float cloudHeightFactor = outercraft_realSun > 0.5 ? dot(normal, upVec) * 0.5 + 0.5 : clamp(worldPos.y + cameraPosition.y - cloudHeight - 0.5, 0.0, 4.0) * 0.25;"), clouds);
		assertTrue(clouds.contains("albedo.a *= color.a * (outercraft_realSun > 0.5 ? 1.0 : vanillaFog);") && clouds.contains("gl_FragData[0].rgb *= outercraft_cloudDay * outercraft_cloudTint;"), clouds);
	}

	/** Solas 3: its sky goes out with the air (else its glow lays it over a planet), and goes on below the horizon by itself; its shafts of light change the picture itself. */
	@Test
	void solas3sSkyGoesOutWithTheAir() {
		PackSourcePatches.packLoading();
		String sky = PackSourcePatches.patch("deferred1", "#version 330\nvec3 getAtmosphere(vec3 viewPos, vec3 worldPos, out float atmosphereHardMixFactor) {\n\treturn vec3(1.0);\n}\nvoid main() {\n\tif (z0 == 1.0) color = skyColor;\n}\n");
		assertTrue(sky.contains("if (z0 == 1.0) color = skyColor * (1.0 - outercraft_space);") && sky.contains("uniform float outercraft_space;"), sky);
		assertTrue(PackSourcePatches.skyGoesOn());
		String shafts = PackSourcePatches.patch("composite1", "void computeVolumetricLight(inout vec3 vl, in vec3 translucent, in float dither) {\n\tvl += translucent;\n}\n");
		assertTrue(shafts.contains("computeVolumetricLight_outercraft(vl, translucent, dither);\n\tvl = mix(vl, outercraft_was_vl, outercraft_space);"), shafts);
	}

	/** Photon as it is since 1.4: the light's colors looked up in the fragment stage, its light through leaves, and its air behind water. */
	@Test
	void photonOfToday() {
		String empty = "#version 400 compatibility\n\nvoid main() { discard; }\n", drawn = "void main() { light_color = texelFetch(colortex4, ivec2(191, 0), 0).rgb; }";
		String clouds = PackSourcePatches.ownClouds(empty, true, "#version 400 compatibility\nvoid main() {}\n", drawn);
		assertTrue(clouds.contains("/* RENDERTARGETS: 13 */") && clouds.contains("outercraft_sunlight"), clouds);
		String leaves = PackSourcePatches.patch("deferred4", "x = gbufferModelView[1].xyz; sss *= mix(\n        1.0,\n        (ao + pi * ambient_sss) * (clamp01(NoL) * 0.8 + 0.2),\n        clamp01(shadow_distance_fade)\n    );");
		assertTrue(leaves.contains("(ao + pi * ambient_sss) * (clamp01(NoL) * 0.8 + 0.2 * (outercraft_realSun > 0.5 ? light_levels.y * light_levels.y : 1.0)),"), leaves);
		String air = PackSourcePatches.patch("composite1", "mat2x3 air_fog_analytic(\n    vec3 ray_origin_world,\n    bool sky\n) {\n\treturn mat2x3(1.0);\n}\n");
		assertTrue(air.contains("mat2x3 outercraft_fog = air_fog_analytic_outercraft(ray_origin_world, sky);") && air.contains("(mat2x3(vec3(0.0), vec3(1.0)) - outercraft_fog) * outercraft_space;"), air);
	}

	/** A player's choice of a pack's settings stays, but for its own clouds'. */
	@Test
	void makeUpsSkyHazeAndClouds() {
		PackSourcePatches.packLoading();
		String sky = "#version 120\nvoid main() {\n\tfloat n_u = clamp(dot(nfragpos, upVector) + dither, 0.0, 1.0);\n}\n";
		assertEquals(sky, PackSourcePatches.patch("prepare", sky));
		assertTrue(PackSourcePatches.skyGoesOn());

		// Its haze and its shafts of light go out with the air.
		String ground = PackSourcePatches.patch("gbuffers_terrain", "#version 120\nvoid main() {\n\tblockColor.rgb = mix(blockColor.rgb, fog_texture, frogAdjust);\n}\n");
		assertTrue(ground.contains("mix(blockColor.rgb, fog_texture, frogAdjust * (1.0 - outercraft_space));") && ground.contains("uniform float outercraft_space;"), ground);
		String shafts = PackSourcePatches.patch("composite",
				"#version 120\nvoid main() {\n\tblockColor.rgb =\n\t\tmix(blockColor.rgb, volumetricLightColor * volumetricLight, volumetricIntensity * (volumetricLight * 0.5 + 0.5) * (1.0 - rainStrength));\n}\n");
		assertTrue(shafts.contains("volumetricIntensity * (volumetricLight * 0.5 + 0.5) * (1.0 - rainStrength) * (1.0 - outercraft_space));"), shafts);

		// Its picture is kept in the light's true strengths, so the clouds' daylight is too.
		String clouds = PackSourcePatches.patch("gbuffers_clouds", "#version 120\nvarying vec4 tintColor;\nvoid main() {\n\tblockColor.rgb = mix(blockColor.rgb, texture2DLod(gaux4, gl_FragCoord.xy * vec2(pixelSizeX, pixelSizeY), 0.0).rgb, 0.5);\n\tgl_FragData[0] = blockColor;\n}\n");
		assertTrue(clouds.contains("gl_FragData[0].rgb *= pow(min(outercraft_cloudDay, 1.6) * outercraft_cloudTint, vec3(2.0));"), clouds);
	}

	@Test
	void sildursSkyMoonAndShafts() {
		PackSourcePatches.packLoading();
		String sky = PackSourcePatches.patch("deferred", "#version 120\nvec3 funMoon(vec3 fposition, vec3 color, float vis) {\n\treturn color + 1.0;\n}\nvec3 funSkyColor(vec3 fposition) {\n\tfloat expDY2 = 0.00001 * (1.0 / max(expDY, 1e-7));\n\treturn vec3(0.0);\n}\n");
		assertTrue(sky.contains("float expDY2 = outercraft_realSun > 0.5 ? 0.0 : 0.00001 * (1.0 / max(expDY, 1e-7));"), sky);
		assertTrue(PackSourcePatches.skyGoesOn());
		assertTrue(sky.contains("vec3 funMoon(vec3 fposition, vec3 color, float vis) {\n\tif (outercraft_realSun > 0.5) {\n\t\treturn color;\n\t}\n\n\treturn color + 1.0;"), sky);
		assertTrue(sky.contains("uniform float outercraft_realSun;"), sky);

		// The light its shafts add, and how much of it there is: none without air.
		String shafts = PackSourcePatches.patch("composite1", "#version 120\nvec3 funVL(vec3 fragpos){\n\treturn vec3(exp(-length(fragpos)/(0.2*far-near)));\n}\n");
		assertTrue(shafts.contains("exp(-length(fragpos)/(0.2 * (outercraft_realSun > 0.5 ? min(far, 256.0) : far) - near))"), shafts);
		assertTrue(shafts.contains("vec3 outercraft_fog = funVL_outercraft(fragpos);\n\treturn outercraft_fog + (vec3(0.0) - outercraft_fog) * outercraft_space;"), shafts);
		// The blue haze it needs over what is far off, as in the game's own overworld.
		String haze = PackSourcePatches.patch("deferred", "#version 120\nvoid main() {\n\tx = max((dist - fogStart) / max(fogEnd - fogStart, 0.0001), fogDistance);\n}\n");
		assertTrue(haze.contains("(dist - fogStart) / max((outercraft_realSun > 0.5 && fogEnd > 50000.0 ? 1024.0 / max(1.0 - outercraft_space, 0.001) : fogEnd - fogStart), 0.0001)"), haze);
		// None from that moon.
		String moons = PackSourcePatches.patch("composite1", "#version 120\nvoid main() {\n\tvec2 align = max(vec2(dot(normalFrag, sunVec), dot(normalFrag, -sunVec)), 0.0);\n}\n");
		assertTrue(moons.contains("max(vec2(dot(normalFrag, sunVec), (outercraft_realSun > 0.5 ? 0.0 : dot(normalFrag, -sunVec))), 0.0);"), moons);
		// Its water mirrors less of the sky where there is less daylight.
		String water = PackSourcePatches.patch("gbuffers_water", "#version 120\nvoid main() {\n\tvec3 fragpos = vec3(1.0);\n\tskyrefl = mix(caveColor, skyrefl, skyLight);\n}\n");
		assertTrue(water.contains("skyrefl = mix(caveColor, skyrefl, skyLight) * outercraft_share(fragpos);") && water.contains("float outercraft_share(vec3 viewPos) {") && water.contains("uniform mat4 outercraft_viewToBody;"), water);
		String howMuch = PackSourcePatches.patch("composite", "#version 120\nfloat funVL(float noise, vec3 fragpos) {\n\treturn 1.0;\n}\n");
		assertTrue(howMuch.contains("return outercraft_fog + (0.0 - outercraft_fog) * outercraft_space;"), howMuch);
	}

	/** Photon, Bliss and Solas take heights by the world's y, which turns by a quarter at an edge. */
	@Test
	void heightsAreTakenAgainstUpAtTheCamera() {
		String photon = PackSourcePatches.patch("deferred", "#version 400 compatibility\nuniform vec3 sun_dir;\nvec3 sky(vec3 ray_dir) {\n\tfloat mu = ray_dir.y;\n\treturn vec3(mu * sun_dir.y);\n}\n"
				+ "void main() {\n\tfloat dist = layer_dist * max(abs(direction_world.y), eps);\n\tvec3 horizon_dir = normalize(\n\t\tvec3(direction_world.xz, min(direction_world.y, -0.1)).xzy\n\t);\n\tray_dir.y = 1.0;\n}\n");
		assertTrue(photon.contains("float mu = dot(ray_dir, outercraft_upInWorld);") && photon.contains("vec3(mu * dot(sun_dir, outercraft_upInWorld))"), photon);
		assertTrue(photon.contains("layer_dist * max(abs(direction_world.y), eps)") && photon.contains("ray_dir.y = 1.0;"), photon);
		assertTrue(photon.contains("(direction_world + outercraft_upInWorld * min(-0.1 - dot(direction_world, outercraft_upInWorld), 0.0))"), photon);
		assertEquals(1, photon.split("uniform vec3 outercraft_upInWorld;", -1).length - 1, photon);
		// Another pack's directions of those names.
		String other = "#version 330\nvoid main() { float a = ray_dir.y; }\n";
		assertEquals(other, PackSourcePatches.patch("deferred", other));

		String fog = PackSourcePatches.patch("deferred", "#version 400 compatibility\nuniform vec3 light_dir;\nvoid main() {\n\tvec2 density = air_fog_density(world_pos) * step_length;\n}\n");
		assertTrue(fog.contains("air_fog_density(world_start_pos + outercraft_toSky(world_pos - world_start_pos)) * step_length;") && fog.contains("vec3 outercraft_toSky(vec3 d) {"), fog);

		String solas = PackSourcePatches.patch("deferred1", "#version 330\nvec3 getAtmosphere(vec3 viewPos, vec3 worldPos, out float f) {\n\tif (f > 0.0) {\n\t\tf = nWorldPos.y;\n\t}\n\treturn vec3(nWorldPos.y);\n}\nvoid main() { x = nWorldPos.y; }\n");
		assertTrue(solas.contains("f = dot(nWorldPos, outercraft_upInWorld);") && solas.contains("vec3(dot(nWorldPos, outercraft_upInWorld))") && solas.contains("x = nWorldPos.y;"), solas);

		String bliss = PackSourcePatches.patch("deferred", "#version 330\nvec3 calculateAtmosphere(vec3 background, vec3 viewVector, vec3 upVector) {\n\tfloat g = viewVector.y;\n\treturn vec3(g) * sky(sunVector*0.5+0.1);\n}\nvoid main() {\n"
				+ "\tvec3 pos = vec3(0.0,1.0,0.0);\n\tpos.xy += normalize(sample3x3[i]) * vec2(0.3183,0.9000);\n\tvec3 g = skyFromTex(vec3(0, -1 ,0), colortex4).rgb;\n\tsky = calculateAtmosphere((a*4000./2.0), viewVector, vec3(0.0,1.0,0.0));\n}\n");
		assertTrue(bliss.contains("float g = dot(viewVector, outercraft_upInWorld);") && bliss.contains("calculateAtmosphere((a*4000./2.0), viewVector, outercraft_upInWorld);"), bliss);
		assertTrue(bliss.contains("sky(sunVector * 0.5 + outercraft_fromSky(vec3(0.1)))"), bliss);
		assertTrue(bliss.contains("vec3 pos = vec3(0.0,1.0,0.0);") && bliss.contains("vec2(0.3183,0.9000); pos = outercraft_fromSky(pos);") && bliss.contains("skyFromTex(-outercraft_upInWorld, colortex4)"), bliss);
		String water = PackSourcePatches.patch("gbuffers_water", "#version 330\nvoid main() {\n\tvec3 viewPos = vec3(1.0);\n\tfloat fog = smoothstep(1.0, 0.0, min(max(1.0 - length(feetPlayerPos) / far,0.0)*3.0,1.0)   );\n"
				+ "\tif(isEyeInWater == 0 && !isReflectiveEntity) BackgroundReflection = skyCloudsFromTex(mat3(gbufferModelViewInverse) * reflectedVector, colortex4).rgb / 30.0 * Metals;\n}\n");
		assertTrue(water.contains("reflectedVector, colortex4).rgb / 30.0 * Metals * outercraft_share(viewPos);") && water.contains("float outercraft_share(vec3 viewPos) {"), water);
		assertTrue(water.contains("*3.0,1.0)   ) * (1.0 - outercraft_space);"), water);
		String depths = PackSourcePatches.patch("composite", "#version 330\nvec4 waterVolumetrics_test( vec3 rayStart, vec3 rayEnd, vec3 ambient, vec3 lightSource, float VdotL){\n\treturn vec4(lightSource, 1.0);\n}\nvoid main() {\n"
				+ "\tvec3 viewPos0 = vec3(1.0);\n\tif(iswater) underwaterVlFog = waterVolumetrics_test(viewPos0, viewPos1, indirectLightColor_dynamic, directLightColor* (1.0-caveDetection), dot(normalize(viewPos1), normalize(sunVec)) );\n}\n");
		assertTrue(depths.contains("indirectLightColor_dynamic, smoothstep(0.24, 0.6, outercraft_share(viewPos0)) * directLightColor* (1.0-caveDetection)") && depths.contains("float outercraft_share(vec3 viewPos) {"), depths);
		assertTrue(bliss.indexOf("uniform vec3 outercraft_upInWorld;") < bliss.indexOf("vec3 outercraft_fromSky(vec3 d) {"), bliss);
		String eyes = PackSourcePatches.patch("deferred", "#version 330\nvoid main() {\n\tfloat avgExp = 0.0;\n\tvec3 sp = vec3(1.0);\n\tavgExp += log(luma(sp));\n}\n");
		assertTrue(eyes.contains("avgExp += log(max(luma(sp), 0.1 * outercraft_space * smoothstep(0.5, 1.0, outercraft_dayHere)));"), eyes);
		assertTrue(eyes.contains("uniform float outercraft_space;") && eyes.contains("uniform float outercraft_dayHere;"), eyes);
	}

	@Test
	void photonsHours() {
		String settings = "variable.float.view_up_dir_z = upPosition.z * view_up_dir_norm\nvariable.float.sun_dir_x = a\nvariable.float.sun_dir_y = b\nuniform.vec3.sun_dir = vec3(sun_dir_x, sun_dir_y, sun_dir_z)\n"
				+ "variable.float.light_dir_y = if(sunAngle < 0.5, sun_dir_y, moon_dir_y)\nuniform.float.time_sunrise  = if(sun_dir_x > 0.0, 1.0, 0.0) * me_weight\nuniform.float.time_noon     = if(sun_dir_y > 0.0, 1.0, 0.0) * (1.0 - me_weight)\n"
				+ "uniform.float.time_sunset   = if(sun_dir_x < 0.0, 1.0, 0.0) * me_weight\nvariable.float.day_factor_u = clamp(abs(sun_dir.y) / 0.3, 0.0, 1.0)\n";
		String patched = PackSourcePatches.patchProperties(settings);
		assertTrue(patched.contains("variable.float.sun_dir_y = b\nvariable.float.outercraft_sunHeight = view_sun_dir_x * view_up_dir_x + "), patched);
		assertTrue(patched.contains("uniform.vec3.sun_dir = vec3(sun_dir_x, sun_dir_y, sun_dir_z)\nvariable.float.light_dir_y = if(sunAngle < 0.5, sun_dir_y, moon_dir_y)\n"), patched);
		assertTrue(patched.contains("uniform.float.time_noon     = if(outercraft_sunHeight > 0.0, 1.0, 0.0) * (1.0 - me_weight)"), patched);
		assertTrue(patched.contains("time_sunrise  = if(sunAngle < 0.25, 1.0, if(sunAngle > 0.75, 1.0, 0.0)) * me_weight") && patched.contains("time_sunset   = if(sunAngle < 0.25, 0.0, if(sunAngle > 0.75, 0.0, 1.0)) * me_weight"), patched);
		assertTrue(patched.contains("clamp(abs(outercraft_sunHeight) / 0.3, 0.0, 1.0)"), patched);
		String others = "variable.float.sun_dir_y = b\nuniform.float.x = sun_dir_y\n";
		assertEquals(others, PackSourcePatches.patchProperties(others));
	}

	@Test
	void cloudOptions() {
		var options = PackCloudOptions.applied(java.util.Map.of("VC", "true", "BLOOM", "false"));
		assertEquals("false", options.get("VC"));
		assertEquals("false", options.get("BLOOM"));
		assertEquals("1.0", options.get("VANILLA_CLOUD_OPACITY"));
		// What Iris then saves as the player's settings is what they chose.
		java.util.Map<Object, Object> saved = new java.util.HashMap<>(options);
		PackCloudOptions.restore(saved, java.util.Map.of("VC", "true", "BLOOM", "false"));
		assertEquals(java.util.Map.of("VC", "true", "BLOOM", "false"), saved);
		assertEquals("0.4", PackCloudOptions.applied(java.util.Map.of("VANILLA_CLOUD_OPACITY", "0.4")).get("VANILLA_CLOUD_OPACITY"));
	}

	@Test
	void blockNumbersAreReadInFloats() {
		String bsl = "#version 120\nattribute vec4 mc_Entity;\nvoid main() {\n\tint blockID = int(mod(max(mc_Entity.x - 10000, 0), 10000));\n}\n";
		assertEquals(bsl.replace("max(mc_Entity.x - 10000, 0), 10000)", "max(mc_Entity.x - 10000.0, 0.0), 10000.0)"), PackSourcePatches.patch("shadow", bsl));
	}

	@Test
	void otherSourceIsLeftAlone() {
		String end = "#version 330\nvoid main() { sunVec = normalize((gbufferModelView * vec4(vec3(0.0, rot * 2000.0), 1.0)).xyz); }\n";
		assertEquals(end, PackSourcePatches.patch(end));
		String noVersion = "void main() { x = -sin(a); }";
		assertEquals(noVersion, PackSourcePatches.patch(noVersion));
	}
}
