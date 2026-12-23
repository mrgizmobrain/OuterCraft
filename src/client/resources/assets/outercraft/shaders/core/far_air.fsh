#version 330
#extension GL_ARB_separate_shader_objects : require

#include <minecraft:dynamictransforms.glsl>
#include <outercraft:atmosphere.glsl>

layout(location = 0) in vec4 onScreen;

layout(location = 0) out vec4 fragColor;

// The air round a planet other than the one the camera is at (see FarAir.java), just as that one's is in the sky (see
// atmosphere.glsl, here set up for the far-off planet): laid over what is behind it, before the planet itself.
// ColorModulator's color is how much of its light is seen, and its alpha how much of what is behind it hides: by day it
// is the camera's own sky that is seen there, which is in front. ModelOffset is the daylight in front of it, as over a
// far-off body (see distant_body.fsh).
void main() {
    float through, below;
    vec4 air = airColor(mapDirection(onScreen.xy / onScreen.w * 0.5 + 0.5), through, below);
    fragColor = vec4(air.rgb * ColorModulator.rgb * (1.0 - clamp(ModelOffset, 0.0, 1.0)), (1.0 - through) * ColorModulator.a);
}
