#version 330
#extension GL_ARB_separate_shader_objects : require

#include <outercraft:atmosphere.glsl>

layout(location = 0) in vec2 texCoord0;

layout(location = 0) out vec4 fragColor;

// The sky in the universe, without a shader pack: in place of the game's own, the whole of it (see atmosphere.glsl).
void main() {
    // How wide a pixel is, worked out for every pixel alike (before anything differs between them).
    vec3 mapDir = mapDirection(texCoord0);
    float px = length(fwidth(mapDir)), below;
    fragColor = vec4(skyColor(mapDir, px, below).rgb, 1.0);
}
