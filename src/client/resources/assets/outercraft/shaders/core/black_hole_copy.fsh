#version 330
#extension GL_ARB_separate_shader_objects : require

// A copy of the finished picture, for the black hole's bending of light to read from (see BlackHoleLens.java).
uniform sampler2D Sampler0;

layout(location = 0) in vec2 texCoord0;

layout(location = 0) out vec4 fragColor;

void main() {
    fragColor = texture(Sampler0, texCoord0);
}
