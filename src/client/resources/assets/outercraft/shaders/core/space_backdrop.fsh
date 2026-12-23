#version 330
#extension GL_ARB_separate_shader_objects : require

#include <outercraft:atmosphere.glsl>

// The sky behind a shader pack's picture (see SpaceBackdrop.java), where the pack left only its sky: the
// pack's own sky as far as the air is thick (it draws an atmosphere of its own, as on the ground), and
// OuterCraft's (see atmosphere.glsl) for the rest: going up, the pack's sky gives way to space's black and
// stars as the air thins; out in space, or on a body without air, only OuterCraft's is left. Below the
// camera's horizon (past an edge, or from high up past the face's far edge, where the pack's sky has a band
// of its own), OuterCraft's too. Over all of it, the bodies OuterCraft drew into a picture of their own
// (Sampler0, against a clear of none: their alpha says where they are; glows add light but no alpha).
// A body of theirs in front of the ground (Sampler2 has how far off it is there, none elsewhere) is laid over whatever
// the pack drew, wherever nothing nearer has come before it since (the pack's depth is still that body's).
//
// Drawn over the pack's picture with premultiplied alpha: the pack's sky is kept by one minus its alpha.
uniform sampler2D Sampler0;
uniform sampler2D Sampler1;
uniform sampler2D Sampler2;

layout(location = 0) in vec2 texCoord0;

layout(location = 0) out vec4 fragColor;

void main() {
    // How wide a pixel is, worked out for every pixel alike (before any are discarded).
    vec3 mapDir = mapDirection(texCoord0);
    float px = length(fwidth(mapDir));
    float depth = texture(Sampler1, texCoord0).r, before = texture(Sampler2, texCoord0).r;
    vec4 drawn = texture(Sampler0, texCoord0);
    bool inFront = before > 0.0 && drawn.a > 0.99 && abs(depth - before) <= 1.0e-7 + 1.0e-3 * before;

    if (abs(depth - Axis.w) > 1.0e-7 && !inFront) {
        discard;
    }

    float covered = clamp(drawn.a, 0.0, 1.0), below;
    vec4 sky = skyColor(mapDir, px, below);
    // How much of the pack's sky gives way to OuterCraft's: as the air thins, and below the horizon.
    float ours = max(max(1.0 - sky.a, 1.0 - Air.z), max(below, Air.w));
    fragColor = vec4(drawn.rgb + sky.rgb * ours * (1.0 - covered), 1.0 - (1.0 - ours) * (1.0 - covered));
}
