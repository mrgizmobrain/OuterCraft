#version 330
#extension GL_ARB_separate_shader_objects : require

#include <minecraft:dynamictransforms.glsl>
#include <minecraft:fog.glsl>

uniform sampler2D Sampler0;
uniform sampler2D Sampler1;

layout(location = 0) in vec4 vertexColor;
layout(location = 1) in vec3 viewPosition;
layout(location = 2) in vec3 vertexLight;
layout(location = 3) in vec2 texCoord;

layout(location = 0) out vec4 fragColor;

// The ground underfoot past the loaded chunks, its blocks' textures (Sampler0, the block atlas) in colors
// that make them look on average as the blocks do, and lit as the game lights its terrain (vertexLight,
// from the lightmap). ColorModulator dims a face of the planet turned further from the star than the camera's own
// (by the vertex, see far_ground.vsh); ModelOffset carries the haze laid over it, as for distant bodies.
//
// Leaves and the like are drawn by the same shader, cut out where their texture is see-through.
//
// It is left out in the sections the game draws, which are the real ground of the camera's own face (the
// neighboring faces' are drawn folded, and their patches left out there chunk by chunk as they are drawn,
// TextureMat[0][3] being -1 for them, which leaves nothing out here). TextureMat says which: its
// upper 3x3 turns a position from the camera back into the camera's map, TextureMat[3].xyz is where the
// camera is in its section, Sampler1 is a map of the chunks round the camera's that the game draws, with
// the camera's at TextureMat[3][3] both ways, and TextureMat[0][3] is how many sections above and below
// the camera's it draws. With Sodium, which draws a section only if it is within its render distance of
// the camera (TextureMat[1][3], in blocks), as near as it comes, give or take a block, that too.
//
// A sea's floor (its vertices' alpha 0) is drawn even there: the game leaves out a floor too far below the
// camera, or a neighboring face's, and where it draws it, it hides this one. The water over it is drawn
// apart (ColorModulator's alpha 0), see-through by its vertices' alpha.
//
// With the camera in water (TextureMat[2][3] 1), the game's fog for it covers it as it covers the
// loaded chunks (the game's fog wall at their edge is taken away, see FogRendererMixin).
bool loaded() {
    vec3 section = floor((mat3(TextureMat) * viewPosition + TextureMat[3].xyz) / 16.0);
    ivec2 at = ivec2(section.xz) + ivec2(int(TextureMat[3][3]));
    ivec2 size = textureSize(Sampler1, 0);

    if (abs(section.y) > TextureMat[0][3] || at.x < 0 || at.y < 0 || at.x >= size.x || at.y >= size.y) {
        return false;
    }

    if (TextureMat[1][3] > 0.0) {
        vec3 from = section * 16.0 - TextureMat[3].xyz - 1.0;

        if (length(clamp(vec3(0.0), from, from + 18.0)) >= TextureMat[1][3]) {
            return false;
        }
    }

    return texelFetch(Sampler1, at, 0).r > 0.5;
}

void main() {
    bool water = ColorModulator.a < 0.5;

    if ((water || vertexColor.a > 0.5) && loaded()) {
        discard;
    }

    vec4 texel = texture(Sampler0, texCoord);

    // Leaves' holes (and any other texture's), cut out as the game cuts them: what is under them shows through.
    if (!water && texel.a < 0.1) {
        discard;
    }
    // (Each face's light, mixed toward its edges, is in vertexColor: see far_ground.vsh.)
    vec3 ground = min(texel.rgb * vertexColor.rgb * vertexLight, vec3(1.0));
    vec3 haze = clamp(ModelOffset, 0.0, 1.0);
    fragColor = vec4(ground + haze * (1.0 - ground), water ? min(texel.a * vertexColor.a, 1.0) : 1.0);

    if (TextureMat[2][3] > 0.5) {
        fragColor.rgb = mix(fragColor.rgb, FogColor.rgb, linear_fog_value(length(viewPosition), FogEnvironmentalStart, FogEnvironmentalEnd) * FogColor.a);
    }
}
