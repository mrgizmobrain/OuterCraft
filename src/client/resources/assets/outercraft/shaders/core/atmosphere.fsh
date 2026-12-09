#version 330
#extension GL_ARB_separate_shader_objects : require

#include <outercraft:atmosphere.glsl>

layout(location = 0) in vec2 texCoord0;

layout(location = 0) out vec4 fragColor;

// The sky in the universe, without a shader pack: in place of the game's own, the whole of it (see atmosphere.glsl).
void main() {
    float below;
    fragColor = vec4(skyColor(mapDirection(texCoord0), below).rgb, 1.0);
}
