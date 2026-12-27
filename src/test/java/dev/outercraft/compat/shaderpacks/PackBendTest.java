package dev.outercraft.compat.shaderpacks;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;

/** What makes packs' programs draw planets as balls (see {@link PackBend}). */
class PackBendTest {
	@Test
	void placesAreMovedBeforeThePackReadsThem() {
		String source = "#version 330 compatibility\n#extension GL_ARB_shader_texture_lod : enable\nvarying vec3 at;\nvoid main() {\n\tat = (gl_ModelViewMatrix * gl_Vertex).xyz;\n"
				+ "\tvec3 again = mat3(gl_ModelViewMatrix) * vec3(gl_Vertex) + gl_ModelViewMatrix[3].xyz;\n\tgl_Position = ftransform();\n}\n";
		String bent = PackBend.bent(source, false);
		// OuterCraft's own text comes after the version and extension lines, whole, and nothing in it is left for a preprocessor.
		assertTrue(bent.startsWith("#version 330 compatibility\n#extension GL_ARB_shader_texture_lod : enable\nlayout(std140) uniform OuterCraftRound {\n"), bent);
		assertTrue(bent.contains("vec3 outercraft_round(vec3 pos) {") && bent.contains("void ocr_find(float") && !bent.contains("#include") && !bent.contains("//"), bent);
		// What lights OuterCraft's own ground isn't among it: it reads a texture by a word that old packs name one of theirs by.
		assertFalse(bent.contains("texture("), bent);
		assertTrue(bent.contains("vec4 outercraft_vertex;\nvarying vec3 at;\nvoid outercraft_unbent() {\n\tat = (gl_ModelViewMatrix * outercraft_vertex).xyz;\n"
				+ "\tvec3 again = mat3(gl_ModelViewMatrix) * vec3(outercraft_vertex) + gl_ModelViewMatrix[3].xyz;\n\tgl_Position = (gl_ModelViewProjectionMatrix * outercraft_vertex);\n}\n"), bent);
		assertTrue(bent.endsWith("\nvoid main() {\n\toutercraft_vertex = vec4(outercraft_round(gl_Vertex.xyz), 1.0);\n\toutercraft_unbent();\n}\n"), bent);
		// No ways are asked for: none are worked out.
		assertFalse(bent.contains("outercraft_turned"), bent);
	}

	@Test
	void waysOnABlockTurnWithIt() {
		String source = "#version 120\nattribute vec4 at_tangent;\nattribute vec3 at_midBlock;\nvoid main() {\n\tnormal = normalize(gl_NormalMatrix * gl_Normal);\n"
				+ "\ttangent = normalize(gl_NormalMatrix * at_tangent.xyz);\n\tvec3 middle = gl_Vertex.xyz + at_midBlock / 64.0;\n\tvec3 there = gl_Vertex.xyz + at_midBlock.xyz * rcp(64.0);\n"
				+ "\tvec3 flat_normal = gl_Normal;\n\tvec3 seen = mat3(gl_ModelViewMatrix) * gl_Normal;\n\tgl_Position = ftransform();\n}\n";
		String bent = PackBend.bent(source, false);
		assertTrue(bent.contains("normal = normalize(outercraft_normals * gl_Normal);\n\ttangent = normalize(outercraft_normals * at_tangent.xyz);\n"), bent);
		assertTrue(bent.contains("vec3 middle = outercraft_vertex.xyz + (outercraft_turn * at_midBlock.xyz) / 64.0;\n\tvec3 there = outercraft_vertex.xyz + (outercraft_turn * at_midBlock.xyz) * rcp(64.0);\n"), bent);
		// Which side of the block it is, which some packs ask, stays that.
		assertTrue(bent.contains("vec3 flat_normal = gl_Normal;\n\tvec3 seen = mat3(gl_ModelViewMatrix) * (outercraft_turn * gl_Normal);\n"), bent);
		assertTrue(bent.contains("attribute vec3 at_midBlock;\n"), bent);
		assertTrue(bent.contains("mat3 outercraft_turned(vec3 pos, vec3 normal) {"), bent);
		assertTrue(bent.endsWith("\toutercraft_turn = outercraft_turned(gl_Vertex.xyz, gl_Normal);\n\toutercraft_normals = gl_NormalMatrix * outercraft_turn;\n\toutercraft_unbent();\n}\n"), bent);
	}

	@Test
	void cloudsLieOnTheBallAsALayer() {
		String clouds = PackSourcePatches.patch("gbuffers_clouds", "#version 120\nvarying vec4 color;\nvoid main() {\n\tcolor = gl_Color;\n\tgl_Position = ftransform();\n}\n");
		String bent = PackBend.bent(clouds, true);
		assertTrue(bent.contains("outercraft_vertex = vec4(outercraft_roundCloud(gl_Vertex.xyz, gl_TextureMatrix[0][1].z), 1.0);"), bent);
		// The star's light on them is taken where they are drawn.
		assertTrue(bent.contains("outercraft_starlight((outercraft_viewToBody * (gl_ModelViewMatrix * outercraft_vertex)).xyz)"), bent);
		assertEquals(1, bent.split("void main\\(\\)", -1).length - 1, bent);
		assertTrue(bent.indexOf("vec3 outercraft_roundCloud(") < bent.indexOf("void outercraft_unbent()"), bent);
	}

	@Test
	void whatIsNotUnderstoodIsSaid() {
		assertNull(PackBend.bent("#version 330 core\nin vec3 vaPosition;\nvoid main() {\n\tgl_Position = modelViewMatrix * vec4(vaPosition + chunkOffset, 1.0);\n}\n", false));
		assertNull(PackBend.bent("#version 120\nvoid start() { gl_Position = ftransform(); }\n", false));
		// Nothing is drawn by it.
		String nothing = "#version 120\nvoid main() {\n\tgl_Position = vec4(-1.0);\n}\n";
		assertEquals(nothing, PackBend.bent(nothing, false));
	}
}
