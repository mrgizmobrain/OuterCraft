package dev.outercraft.compat.shaderpacks;

import static org.junit.jupiter.api.Assertions.assertEquals;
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
	void otherSourceIsLeftAlone() {
		String end = "#version 330\nvoid main() { sunVec = normalize((gbufferModelView * vec4(vec3(0.0, rot * 2000.0), 1.0)).xyz); }\n";
		assertEquals(end, PackSourcePatches.patch(end));
		String noVersion = "void main() { x = -sin(a); }";
		assertEquals(noVersion, PackSourcePatches.patch(noVersion));
	}
}
