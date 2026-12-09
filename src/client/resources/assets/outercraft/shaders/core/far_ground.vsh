#version 330
#extension GL_ARB_separate_shader_objects : require

#include <minecraft:dynamictransforms.glsl>
#include <minecraft:projection.glsl>
#include <minecraft:sample_lightmap.glsl>

layout(location = 0) in vec3 Position;
layout(location = 1) in vec4 Color;
layout(location = 2) in vec2 UV0;
layout(location = 3) in ivec2 UV2;

uniform sampler2D Sampler2;

layout(location = 0) out vec4 vertexColor;
layout(location = 1) out vec3 viewPosition;
layout(location = 2) out vec3 vertexLight;
layout(location = 3) out vec2 texCoord;

// Lit as the game lights its terrain: by the lightmap, at the light the vertex has (sky light full in the
// open, less under water; block light where the real ground there has lights).
void main() {
    vec4 view = ModelViewMat * vec4(Position, 1.0);
    gl_Position = ProjMat * view;
    viewPosition = view.xyz;

    vertexColor = Color;
    vertexLight = sample_lightmap(Sampler2, UV2).rgb;
    texCoord = UV0;
}
