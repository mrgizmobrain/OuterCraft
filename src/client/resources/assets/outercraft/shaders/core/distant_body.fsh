#version 330
#extension GL_ARB_separate_shader_objects : require

#include <minecraft:dynamictransforms.glsl>

layout(location = 0) in vec4 vertexColor;

layout(location = 0) out vec4 fragColor;

// A far-away body seen through the air. What reaches the eye is the body's own light (its color times
// ColorModulator, how squarely that face is lit by the star) plus the daylight the air in front of it
// scatters, the same light that makes the sky blue. ModelOffset, unused for anything else here, carries
// that haze color: black at night and in space, so bodies look as they are; in daylight a dark side
// becomes sky-colored and a lit side pale.
void main() {
    // ColorModulator can exceed 1 when a moon is brightened against a night sky.
    vec3 body = min(vertexColor.rgb * ColorModulator.rgb, vec3(1.0));
    vec3 haze = clamp(ModelOffset, 0.0, 1.0);
    fragColor = vec4(body + haze * (1.0 - body), 1.0);
}
