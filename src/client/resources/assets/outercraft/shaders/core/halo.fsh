#version 330
#extension GL_ARB_separate_shader_objects : require

#include <minecraft:dynamictransforms.glsl>

layout(location = 0) in vec2 texCoord0;

layout(location = 0) out vec4 fragColor;

// A soft glow: brightest in the middle (which the body itself covers), fading smoothly to nothing at
// the edge of the square. Added to what is behind it; ColorModulator is the glow's color and strength.
void main() {
    float d = length(texCoord0 * 2.0 - 1.0);
    float glow = clamp(1.0 - d, 0.0, 1.0);
    glow = glow * glow * glow;
    fragColor = vec4(ColorModulator.rgb * glow, 1.0);
}
