#version 330
#extension GL_ARB_separate_shader_objects : require

#include <minecraft:dynamictransforms.glsl>
#include <minecraft:projection.glsl>

layout(location = 0) in vec3 Position;
layout(location = 1) in vec4 Color;

layout(location = 0) out vec4 vertexColor;
layout(location = 1) out vec3 bodyPosition;
layout(location = 2) out float viewDistance;

// A planet's cloud shell. Position is in the planet's own coordinates (its center at 0).
void main() {
    vec4 view = ModelViewMat * vec4(Position, 1.0);
    gl_Position = ProjMat * view;
    vertexColor = Color;
    bodyPosition = Position;
    viewDistance = length(view.xyz);
}
