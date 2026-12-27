#version 330
#extension GL_ARB_separate_shader_objects : require

#include <minecraft:dynamictransforms.glsl>
#include <minecraft:projection.glsl>
#include <minecraft:sample_lightmap.glsl>
#include <outercraft:round_draw.glsl>
#include <outercraft:round_light.glsl>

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
layout(location = 4) out vec3 flatPosition;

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

// On the ground, without a shader pack, Sampler2 is not the game's lightmap but the light atlas of the patch's face (which
// ColorModulator.r says), as the real ground is handed (see TerrainLightPatch.java, whose look-up this is): its own lightmap in
// rows 0 to 15, its four neighbors' in the next sixteens, by CubeFace.ALL's order. So the far ground of a face by night is as the
// real ground there is by night, seen from the lit face beside it, and the other way round. (Until 2026-12-23 it was the camera's
// lightmap darkened, as from space: black past the edge of the loaded chunks, and by day no brighter than the camera's night.)
vec3 atlasPart(int part, vec2 level) {
    vec2 at = clamp(level, vec2(0.0), vec2(15.0)) + 0.5;
    return texture(Sampler2, vec2(at.x / 16.0, (float(part * 16) + at.y) / 96.0)).rgb;
}

vec3 atlasLight(vec3 p, vec2 level) {
    int own = int(ColorModulator.r + 0.5), part = 0;
    float height = dot(p, AXES[own]), past = 0.0;
    vec3 light = vec3(0.0);

    for (int i = 0; i < 6; i++) {
        if (i / 2 == own / 2) {
            continue;
        }

        float d = height - dot(p, AXES[i]);
        past = min(past, d);
        part++;

        if (d < level.y) {
            light = max(light, atlasPart(part, vec2(level.x, level.y - max(d, 0.0))));
        }
    }

    return max(light, atlasPart(0, vec2(level.x, level.y + past)));
}

// Lit as the game lights its terrain: by the lightmap, at the light the vertex has (sky light full in the
// open, less under water; block light where the real ground there has lights). From space it is a face's daylight that is dimmed
// by night: a town's lights and seas of lava shine on (until 2026-12-24 they went dark with it).
void main() {
#ifdef PACKED
    vec3 position = vec3(Position.xyz) / 8.0;
    ivec2 light = ivec2(Position.w >> 4, Position.w & 15) * 16;
#else
    vec3 position = Position;
    ivec2 light = UV2;
#endif
    // (Where it is on the cube, for what goes by that; and where it is drawn, on a planet shown as a ball: see round_draw.glsl.)
    vec4 view = ModelViewMat * vec4(outercraft_round(position), 1.0);
    gl_Position = ProjMat * view;
    viewPosition = view.xyz;
    flatPosition = (ModelViewMat * vec4(position, 1.0)).xyz;

    texCoord = UV0;
    vertexColor = Color;

    if (textureSize(Sampler2, 0) == ivec2(16, 96)) {
        // (On a planet drawn as a ball, by how high the star stands there: see round_light.glsl.)
        vertexLight = ocr_body.x > 0.0 ? outercraft_lit(Sampler2, vec2(light) / 16.0).rgb : atlasLight(position, vec2(light) / 16.0);
    } else {
        vertexLight = sample_lightmap(Sampler2, ivec2(0, light.y)).rgb * lightAt(position);

        if (light.x > 0) {
            vertexLight = max(vertexLight, sample_lightmap(Sampler2, ivec2(light.x, 0)).rgb);
        }
    }
}
