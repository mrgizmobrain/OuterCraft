#version 330
#extension GL_ARB_separate_shader_objects : require

#include <minecraft:dynamictransforms.glsl>
#include <minecraft:projection.glsl>
#include <outercraft:round_draw.glsl>

layout(location = 0) in vec3 Position;
layout(location = 1) in vec4 Color;

layout(location = 0) out vec4 vertexColor;
layout(location = 1) out vec3 viewPosition;

// The six faces' outward ways, in the order of CubeFace.ALL.
const vec3 AXES[6] = vec3[](vec3(0.0, 1.0, 0.0), vec3(0.0, -1.0, 0.0), vec3(1.0, 0.0, 0.0), vec3(-1.0, 0.0, 0.0), vec3(0.0, 0.0, 1.0), vec3(0.0, 0.0, -1.0));

// Lit by the vertex (TextureMat[3][0] 1): by how squarely its face looks at the star, and toward an edge the face
// past it too, mixed as the daylight on the ground there is (FaceBlend.java), so that between a lit face and a dark
// one the light fades over the blocks by the edge. TextureMat[0].yzw is its face's outward way (none: the face the
// vertex stands farthest out along, so that all six are drawn at once; since 2026-12-19), TextureMat[1].xyz
// the way to the star and TextureMat[1].w how far from an edge the faces' light is mixed (in the body's axes,
// blocks), TextureMat[2].rgb the light on ground square to the star and TextureMat[2].a that on ground turned away.
// A planet drawn as a ball (round_draw.glsl) is lit by how squarely the star shines on the place itself.
vec3 litAt(vec3 p) {
    if (ocr_body.x > 0.0) {
        return TextureMat[2].rgb * max(0.0, dot(vec3(ocr_wayX, ocr_wayY, ocr_wayZ), TextureMat[1].xyz)) + TextureMat[2].a;
    }

    vec3 own = TextureMat[0].yzw;

    if (dot(own, own) < 0.5) {
        float farthest = -1.0e30;

        for (int i = 0; i < 6; i++) {
            float along = dot(p, AXES[i]);

            if (along > farthest) {
                farthest = along;
                own = AXES[i];
            }
        }
    }

    vec3 sun = TextureMat[1].xyz;
    float band = TextureMat[1].w, height = dot(p, own);
    float lit = max(0.0, dot(own, sun)), total = 1.0;

    if (band > 0.0) {
        for (int i = 0; i < 6; i++) {
            if (abs(dot(AXES[i], own)) > 0.5) {
                continue;
            }

            float x = 1.0 - max(height - dot(p, AXES[i]), 0.0) / band;

            if (x > 0.0) {
                float share = x * x * (3.0 - 2.0 * x);
                lit += share * max(0.0, dot(AXES[i], sun));
                total += share;
            }
        }
    }

    return TextureMat[2].rgb * (lit / total) + TextureMat[2].a;
}

void main() {
    vec4 view = ModelViewMat * vec4(outercraft_round(Position), 1.0);
    gl_Position = ProjMat * view;
    viewPosition = view.xyz;

    vertexColor = TextureMat[3][0] > 0.5 ? vec4(Color.rgb * litAt(Position), Color.a) : Color;
}
