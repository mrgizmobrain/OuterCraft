#version 330
#extension GL_ARB_separate_shader_objects : require

#include <minecraft:dynamictransforms.glsl>
#include <minecraft:projection.glsl>
#include <minecraft:sample_lightmap.glsl>

#ifdef PACKED
// Packed (FarGroundRenderer.PACKED, without a shader pack): the place in the body to the nearest eighth of a block, and the light
// (block light times 16 plus sky light); the color; the place in the atlas.
layout(location = 0) in ivec4 Position;
layout(location = 1) in vec4 Color;
layout(location = 2) in vec2 UV0;
#else
layout(location = 0) in vec3 Position;
layout(location = 1) in vec4 Color;
layout(location = 2) in vec2 UV0;
layout(location = 3) in ivec2 UV2;
#endif

uniform sampler2D Sampler2;

layout(location = 0) out vec4 vertexColor;
layout(location = 1) out vec3 viewPosition;
layout(location = 2) out vec3 vertexLight;
layout(location = 3) out vec2 texCoord;

// The six faces' outward ways, in the order of CubeFace.ALL.
const vec3 AXES[6] = vec3[](vec3(0.0, 1.0, 0.0), vec3(0.0, -1.0, 0.0), vec3(1.0, 0.0, 0.0), vec3(-1.0, 0.0, 0.0), vec3(0.0, 0.0, 1.0), vec3(0.0, 0.0, -1.0));

// A face's light (by CubeFace.ALL's order): ColorModulator.rgb hold them two to a number, the first in thousandths,
// the second as what is over (see DistantBodies.faceLights).
float faceLight(int i) {
    float both = i < 2 ? ColorModulator.r : i < 4 ? ColorModulator.g : ColorModulator.b;
    return (i - i / 2 * 2) == 0 ? floor(both) / 1000.0 : fract(both);
}

// How bright a light level is (the game's curve, Lightmap.getBrightness, with no ambient light): 1 at 15.
float levelBrightness(float level) {
    float v = clamp(level, 0.0, 15.0) / 15.0;
    return v / (4.0 - 3.0 * v);
}

// The light at a place on the ground (in the body's axes, blocks): its face's, and toward an edge the face past it
// spilling over (where |ColorModulator.a| - 1 is over 0), as the real ground's light does (TerrainLightPatch.java):
// a lit face's light falls off over the blocks past its edge as a torch's does, one level a block, so that between a
// lit face and a dark one the dark one is lit by the edge (asked for on 2026-12-20; mixed as FaceBlend's daylight is,
// over that many blocks, from 2026-12-19).
float lightAt(vec3 p) {
    float band = abs(ColorModulator.a) - 1.0, height = -1.0e30;
    int own = 0;

    for (int i = 0; i < 6; i++) {
        float h = dot(p, AXES[i]);

        if (h > height) {
            height = h;
            own = i;
        }
    }

    float light = faceLight(own);

    if (band > 0.0) {
        for (int i = 0; i < 6; i++) {
            if (abs(dot(AXES[i], AXES[own])) > 0.5) {
                continue;
            }

            float d = max(height - dot(p, AXES[i]), 0.0);

            if (d < 15.0) {
                light = max(light, faceLight(i) * levelBrightness(15.0 - d));
            }
        }
    }

    return light;
}

// Lit as the game lights its terrain: by the lightmap, at the light the vertex has (sky light full in the
// open, less under water; block light where the real ground there has lights).
void main() {
#ifdef PACKED
    vec3 position = vec3(Position.xyz) / 8.0;
    ivec2 light = ivec2(Position.w >> 4, Position.w & 15) * 16;
#else
    vec3 position = Position;
    ivec2 light = UV2;
#endif
    vec4 view = ModelViewMat * vec4(position, 1.0);
    gl_Position = ProjMat * view;
    viewPosition = view.xyz;

    vertexColor = vec4(Color.rgb * lightAt(position), Color.a);
    vertexLight = sample_lightmap(Sampler2, light).rgb;
    texCoord = UV0;
}
