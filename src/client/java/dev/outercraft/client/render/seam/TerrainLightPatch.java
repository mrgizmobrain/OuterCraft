package dev.outercraft.client.render.seam;

import org.jspecify.annotations.Nullable;

import net.minecraft.resources.Identifier;

import dev.outercraft.OuterCraft;

/**
 * The game's and Sodium's terrain vertex shaders, changed as they are loaded so that a face's light spills over its
 * edges (asked for on 2026-12-20: the blocks on the dark side of an edge "to have a gradient of light levels almost
 * exactly the way when a block gets further from a torch ... the light source in this case is the light level of the
 * side that is lit that spills over to the dark side"). Where a block's light would be looked up in the lightmap, it
 * is looked up in its face's light atlas instead, when it is handed one (see {@link FaceLightmaps}): its own
 * daylight's, and each neighboring face's at as many sky light levels less as the vertex is blocks from the edge
 * between them, whichever is brighter. Handed a plain lightmap (any other dimension, or a shader pack's own
 * programs), the look-up is as it was.
 *
 * <p>And so that planets can be drawn as balls (Phase 10): once a vertex's place round the camera is known, it is moved to where
 * that place is drawn (see {@link dev.outercraft.client.round.RoundUniforms}). There it is lit by how high the star stands over it,
 * from an atlas of lightmaps through the evening, the same for the whole planet.
 */
public final class TerrainLightPatch {
	private TerrainLightPatch() {
	}

	/** The game's terrain vertex shader, and where its light is looked up. */
	private static final Identifier VANILLA = Identifier.withDefaultNamespace("shaders/core/terrain.vsh");
	private static final String VANILLA_LOOKUP = "sample_lightmap(Sampler2, UV2)";
	private static final String VANILLA_SPILL = "outercraft_light(Sampler2, clamp(vec2(UV2) / 256.0 + 0.5 / 16.0, vec2(0.5 / 16.0), vec2(15.5 / 16.0)), outercraft_place)";
	/** Where it has the vertex's place round the camera, and what that is called. */
	private static final String VANILLA_PLACE = "vec3 pos = Position + (ChunkPosition - CameraBlockPos) + CameraOffset;";
	/** Sodium's. */
	private static final Identifier SODIUM = Identifier.fromNamespaceAndPath("sodium", "shaders/blocks/block_layer_opaque.vsh");
	private static final String SODIUM_LOOKUP = "texture(u_LightTex, _vert_tex_light_coord)";
	private static final String SODIUM_SPILL = "outercraft_light(u_LightTex, _vert_tex_light_coord, outercraft_place)";
	private static final String SODIUM_PLACE = "vec3 position = (_vert_position + translation) - u_CameraOffset;";
	/** Their names as pipelines have them. */
	private static final Identifier VANILLA_NAME = Identifier.withDefaultNamespace("core/terrain"), SODIUM_NAME = Identifier.fromNamespaceAndPath("sodium", "blocks/block_layer_opaque");

	/**
	 * The look-up (GLSL), given the light texture, where in a plain lightmap the vertex's light levels are (texture
	 * coordinates, a level's texel's middle) and the vertex relative to the camera in its face's map. A face's atlas
	 * (16 by 96 texels, see FaceLightmaps.ATLAS_HEIGHT) holds its own lightmap in rows 0 to 15, its neighbors' in the
	 * next four sixteens, and in row 80 each neighbor's edge, two texels each: the way the distance from it grows
	 * (whole numbers -1 to 1, in its first three bytes; the fourth 255 if the neighbor is there), and the distance at
	 * the camera (a float's bits). How far a vertex is from an edge is FaceBlend's measure, along the ground from the
	 * edge plus the height over it; positive on this face's side. On the far side the face's own light falls off so.
	 */
	static final String FUNCTIONS = """

			// OuterCraft (TerrainLightPatch): a face's light, spilling over its edges, one sky light level a block.
			vec4 outercraft_map(sampler2D t, int part, vec2 level) {
			    vec2 at = clamp(level, vec2(0.0), vec2(15.0)) + 0.5;
			    return texture(t, vec2(at.x / 16.0, (float(part * 16) + at.y) / 96.0));
			}

			vec4 outercraft_light(sampler2D t, vec2 coord, vec3 pos) {
			    if (textureSize(t, 0) != ivec2(16, 96)) {
			        return texture(t, coord);
			    }

			    vec2 level = coord * 16.0 - 0.5;

			    // (On a planet drawn as a ball: see round_light.glsl.)
			    if (ocr_body.x > 0.0) {
			        return outercraft_lit(t, level);
			    }

			    float past = 0.0;
			    vec4 light = vec4(0.0);

			    for (int i = 0; i < 4; i++) {
			        uvec4 way = uvec4(round(texelFetch(t, ivec2(2 * i, 80), 0) * 255.0));

			        if (way.a < 128u) {
			            continue;
			        }

			        uvec4 bytes = uvec4(round(texelFetch(t, ivec2(2 * i + 1, 80), 0) * 255.0));
			        float d = dot(vec3(way.xyz) - 1.0, pos) + uintBitsToFloat(bytes.r | (bytes.g << 8u) | (bytes.b << 16u) | (bytes.a << 24u));
			        past = min(past, d);

			        if (d < level.y) {
			            light = max(light, outercraft_map(t, i + 1, vec2(level.x, level.y - max(d, 0.0))));
			        }
			    }

			    return max(light, outercraft_map(t, 0, vec2(level.x, level.y + past)));
			}

			""";

	/** Whether a pipeline's vertex shader is one of the two. */
	public static boolean isTerrain(@Nullable Identifier vertexShader) {
		return VANILLA_NAME.equals(vertexShader) || SODIUM_NAME.equals(vertexShader);
	}

	/** A shader's source as it is loaded: the terrain vertex shaders changed, everything else as it is. */
	public static String patch(Identifier location, String source) {
		if (location.equals(VANILLA)) {
			return patch(location, source, VANILLA_LOOKUP, VANILLA_SPILL, VANILLA_PLACE, "pos");
		}

		if (location.equals(SODIUM)) {
			return patch(location, source, SODIUM_LOOKUP, SODIUM_SPILL, SODIUM_PLACE, "position");
		}

		return source;
	}

	private static String patch(Identifier location, String source, String lookup, String spill, String place, String name) {
		int main = source.indexOf("void main()");

		if (main < 0 || !source.contains(lookup) || !source.contains(place)) {
			OuterCraft.LOGGER.warn("OuterCraft: {} is not as expected; light will not spill over planets' edges, and planets cannot be drawn as balls", location);
			return source;
		}

		return source.substring(0, main) + "#include <outercraft:round_draw.glsl>\n#include <outercraft:round_light.glsl>\n" + FUNCTIONS + source.substring(main).replace(lookup, spill)
				.replace(place, place + "\n    vec3 outercraft_place = " + name + ";\n    " + name + " = outercraft_round(outercraft_place);");
	}
}
