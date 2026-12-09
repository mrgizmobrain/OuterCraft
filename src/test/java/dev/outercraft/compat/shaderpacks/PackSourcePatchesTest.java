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
	void otherSourceIsLeftAlone() {
		String end = "#version 330\nvoid main() { sunVec = normalize((gbufferModelView * vec4(vec3(0.0, rot * 2000.0), 1.0)).xyz); }\n";
		assertEquals(end, PackSourcePatches.patch(end));
		String noVersion = "void main() { x = -sin(a); }";
		assertEquals(noVersion, PackSourcePatches.patch(noVersion));
	}
}
