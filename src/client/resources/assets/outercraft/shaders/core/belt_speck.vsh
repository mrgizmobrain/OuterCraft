#version 330
#extension GL_ARB_separate_shader_objects : require

#include <minecraft:dynamictransforms.glsl>
#include <minecraft:projection.glsl>

layout(location = 0) in vec3 Position;
layout(location = 1) in vec2 UV0;
layout(location = 2) in vec4 Color;

layout(location = 0) out vec2 texCoord0;
layout(location = 1) out vec4 vertexColor;

// A speck of the asteroid belt. All four corners of its quad share its center; the texture coordinates
// say which corner this is. The corner is pushed out from the center across the view, by a share of the
// distance (ModelOffset.x, unused for anything else here), so every speck looks the same size on the
// screen however near or far it is.
void main() {
    vec4 center = ModelViewMat * vec4(Position, 1.0);
    center.xy += (UV0 * 2.0 - 1.0) * ModelOffset.x * -center.z;
    gl_Position = ProjMat * center;

    texCoord0 = UV0;
    vertexColor = Color;
}
