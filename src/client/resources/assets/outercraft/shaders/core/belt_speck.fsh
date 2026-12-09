#version 330
#extension GL_ARB_separate_shader_objects : require

#include <minecraft:dynamictransforms.glsl>

layout(location = 0) in vec2 texCoord0;
layout(location = 1) in vec4 vertexColor;

layout(location = 0) out vec4 fragColor;

// A small soft dot, added to the sky behind it. ColorModulator is how bright the band is just now. It adds
// nothing to the alpha: with a shader pack, light added this way must not hide the sky behind (see space_backdrop.fsh).
void main() {
    float d = length(texCoord0 * 2.0 - 1.0);
    float speck = clamp(1.0 - d * d, 0.0, 1.0);
    fragColor = vec4(vertexColor.rgb * ColorModulator.rgb * speck, 0.0);
}
