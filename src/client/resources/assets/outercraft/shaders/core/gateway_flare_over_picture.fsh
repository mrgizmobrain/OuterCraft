#version 330
#extension GL_ARB_separate_shader_objects : require

// A gateway's flares (GatewaysOverPicture.java), light added over the finished picture: hidden where the picture's
// depths have something solid nearer.
layout(std140) uniform GatewayInfo {
    mat4 ProjView;
    mat4 ScreenToWorld;
    // x, y: where the fog begins and where it hides everything (blocks).
    vec4 Fog;
};

// The picture's depths.
uniform sampler2D Sampler0;

layout(location = 0) in vec3 place;
layout(location = 1) in vec2 texCoord0;
layout(location = 2) in vec4 vertexColor;
layout(location = 3) in vec4 onScreen;

layout(location = 0) out vec4 fragColor;

const float FAR = 1.0e30;

// How far off (blocks) what the picture shows at a point on the screen is; far for the sky.
float sceneDistance(vec2 screen) {
    // The game's depth runs from 1 near to 0 far off.
    float depth = texture(Sampler0, screen).r;

    if (depth <= 1.0e-7) {
        return FAR;
    }

    vec4 p = ScreenToWorld * vec4(screen * 2.0 - 1.0, depth, 1.0);
    return abs(p.w) < 1.0e-12 ? FAR : length(p.xyz / p.w);
}

void main() {
    if (sceneDistance(onScreen.xy / onScreen.w * 0.5 + 0.5) < length(place) * 0.998 - 0.05) {
        discard;
    }

    // Into the fog as the world goes.
    fragColor = vertexColor * (1.0 - smoothstep(Fog.x, Fog.y, length(place)));
}
