#version 330
#extension GL_ARB_separate_shader_objects : require

#include <minecraft:dynamictransforms.glsl>

layout(location = 0) in vec2 texCoord0;

layout(location = 0) out vec4 fragColor;

// A soft glow: brightest in the middle (which the body itself covers), fading smoothly to nothing at
// the edge of the square. Added to what is behind it; ColorModulator's color is the glow's color and
// strength, and its alpha how steeply it fades (the power of the falloff: higher draws it in). It adds
// nothing to the alpha: where something is drawn is told by that (see space_backdrop.fsh).
void main() {
    float d = length(texCoord0 * 2.0 - 1.0);
    float glow = pow(clamp(1.0 - d, 0.0, 1.0), ColorModulator.a);
    fragColor = vec4(ColorModulator.rgb * glow, 0.0);
}
