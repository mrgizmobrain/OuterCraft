#version 330
#extension GL_ARB_separate_shader_objects : require

#include <minecraft:dynamictransforms.glsl>
#include <minecraft:projection.glsl>

layout(location = 0) in vec3 Position;
layout(location = 1) in vec2 UV0;

layout(location = 0) out vec2 texCoord0;

void main() {
    gl_Position = ProjMat * ModelViewMat * vec4(Position, 1.0);

#ifdef OVER_SKY
    // As far off as the sky is (0: the game's depth runs backwards), so that anything drawn there hides it.
    gl_Position.z = 0.0;
#endif

    texCoord0 = UV0;
}
