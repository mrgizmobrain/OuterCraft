#version 330
#extension GL_ARB_separate_shader_objects : require

#include <minecraft:dynamictransforms.glsl>
#include <minecraft:fog.glsl>

#ifndef ALPHA_CUTOUT
#define ALPHA_CUTOUT 0.1
#endif

uniform sampler2D Sampler0;
uniform sampler2D Sampler1;

layout(location = 0) in vec4 vertexColor;
layout(location = 1) in vec3 viewPosition;
layout(location = 2) in vec3 vertexLight;
layout(location = 3) in vec2 texCoord;
layout(location = 4) in vec3 flatPosition;

layout(location = 0) out vec4 fragColor;

// The ground underfoot past the loaded chunks, its blocks' textures (Sampler0, the block atlas) in colors
// that make them look on average as the blocks do, and lit as the game lights its terrain (vertexLight,
// from the lightmap). ColorModulator dims a face of the planet turned further from the star than the camera's own
// (by the vertex, see far_ground.vsh).
//
// Leaves and the like are drawn by the same shader, cut out where their texture is see-through; so are plants (ALPHA_CUTOUT), at the
// very alpha the game cuts its own at (0.5). Leaves are cut lower: there is only a tree's outside here, where the game has all the leaves in it,
// and far off, where the texture's smaller copies blur its holes, one would see through the whole tree.
//
// It is left out in the sections the game draws, which are the real ground of the camera's own face (the
// neighboring faces' are drawn folded, and their patches left out there chunk by chunk as they are drawn,
// TextureMat[0][3] being -1 for them, which leaves nothing out here). TextureMat says which: its
// upper 3x3 turns a position from the camera (flatPosition: as it is on the cube) back into the camera's map, TextureMat[3].xyz is where the
// camera is in its section, which is the TextureMat[3][3]th from the world's bottom, and TextureMat[0][3] is
// how many sections above and below the camera's it draws. Sampler1 is a map of the sections round the
// camera's that it has built: a texel a chunk, the camera's in the middle, its 32 bits (blue's first, then
// green's, red's and alpha's) the 32 lowest sections of it; the next 32 in a map of their own after the first.
// With Sodium, which draws a section only if it is within its render distance of
// the camera (TextureMat[1][3], in blocks), that too: in a cylinder round it, the
// section taken a block larger each way, as Sodium has it. (In a sphere, until
// 2026-12-23: from high up, seas in the ring between the two had two layers of water.)
//
// A sea's floor (its vertices' alpha 0) is drawn even there: the game leaves out a floor too far below the
// camera, or a neighboring face's, and where it draws it, it hides this one. The water over it is drawn
// apart (ColorModulator's alpha 0), see-through by its vertices' alpha.
//
// On the ground (TextureMat[2][3] 1) the game's fog covers it as it covers the loaded chunks (its fog wall at their edge is
// taken away, see FogRendererMixin): under water, in a storm, in a hothouse's haze. (Until 2026-12-24 haze lay as thick over all of
// it as at the loaded chunks' edge: with a short view a line there, the ground past it clearer the farther off it was.)
//
// Which section a place is in goes by the block it is the surface of, a little behind it: a side standing right on the
// border of the loaded chunks was taken for theirs now and then, and the hill behind it was seen through (2026-12-23).
// (Behind it as it is drawn, which on a ball may be the side that faces the camera on the cube.)
bool loaded() {
    vec3 place = mat3(TextureMat) * flatPosition, across = cross(dFdx(place), dFdy(place));
    float size2 = dot(across, across), behind = sign(dot(cross(dFdx(viewPosition), dFdy(viewPosition)), viewPosition));
    place += size2 > 0.0 ? across * (0.05 * behind / sqrt(size2)) : vec3(0.0);
    vec3 section = floor((place + TextureMat[3].xyz) / 16.0);
    ivec2 size = textureSize(Sampler1, 0);
    ivec2 at = ivec2(section.xz) + ivec2(size.x / 2);
    int height = int(section.y) + int(TextureMat[3][3]);

    if (abs(section.y) > TextureMat[0][3] || at.x < 0 || at.y < 0 || at.x >= size.x || at.y >= size.x || height < 0 || height / 32 * size.x >= size.y) {
        return false;
    }

    if (TextureMat[1][3] > 0.0) {
        vec3 from = section * 16.0 - TextureMat[3].xyz - 1.0;
        vec3 nearest = clamp(vec3(0.0), from, from + 18.0);

        if (max(length(nearest.xz), abs(nearest.y)) >= TextureMat[1][3]) {
            return false;
        }
    }

    ivec4 bits = ivec4(texelFetch(Sampler1, at + ivec2(0, height / 32 * size.x), 0) * 255.0 + 0.5);
    int in32 = height - height / 32 * 32, channel = in32 / 8;
    int byteOf = channel == 0 ? bits.b : channel == 1 ? bits.g : channel == 2 ? bits.r : bits.a;
    return (byteOf >> (in32 - channel * 8) & 1) == 1;
}

void main() {
    // (Asked first, whatever it is: how a surface lies is known only outside of branches.)
    bool water = ColorModulator.a < 0.5, real = loaded();

    if (real && (water || vertexColor.a > 0.5)) {
        discard;
    }

    vec4 texel = texture(Sampler0, texCoord);

    // Leaves' holes (and any other texture's), cut out: what is under them shows through.
    if (!water && texel.a < ALPHA_CUTOUT) {
        discard;
    }
    // (Each face's light, mixed toward its edges, is in vertexColor: see far_ground.vsh.)
    fragColor = vec4(min(texel.rgb * vertexColor.rgb * vertexLight, vec3(1.0)), water ? min(texel.a * vertexColor.a, 1.0) : 1.0);

    if (TextureMat[2][3] > 0.5) {
        fragColor.rgb = mix(fragColor.rgb, FogColor.rgb, linear_fog_value(length(viewPosition), FogEnvironmentalStart, FogEnvironmentalEnd) * FogColor.a);
    }
}
