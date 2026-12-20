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

// The light at a place on the ground (in the body's axes, blocks): its face's, and toward an edge the face past it
// too, mixed as the daylight on the ground there is (FaceBlend.java), over |ColorModulator.a| - 1 blocks from it,
// so that between a lit face and a dark one the light fades over the blocks by the edge (asked for on 2026-12-19).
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

    float light = faceLight(own), total = 1.0;

    if (band > 0.0) {
        for (int i = 0; i < 6; i++) {
            if (abs(dot(AXES[i], AXES[own])) > 0.5) {
                continue;
            }

            float x = 1.0 - max(height - dot(p, AXES[i]), 0.0) / band;

            if (x > 0.0) {
                float share = x * x * (3.0 - 2.0 * x);
                light += share * faceLight(i);
                total += share;
            }
        }
    }

    return light / total;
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
