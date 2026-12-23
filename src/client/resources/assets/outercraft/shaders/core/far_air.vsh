#version 330
#extension GL_ARB_separate_shader_objects : require

#include <minecraft:dynamictransforms.glsl>
#include <minecraft:projection.glsl>

layout(location = 0) in vec3 Position;

layout(location = 0) out vec4 onScreen;

// The cube a far-off planet's air is in, a little way above its ground: only what is behind it on the screen is worked
// out (see far_air.fsh), by the line of sight there.
void main() {
    gl_Position = ProjMat * ModelViewMat * vec4(Position, 1.0);
    onScreen = gl_Position;
}
