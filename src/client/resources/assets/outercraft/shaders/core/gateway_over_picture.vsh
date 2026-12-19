#version 330
#extension GL_ARB_separate_shader_objects : require

// The Nether's gateways' spheres and flares (GatewaysOverPicture.java), drawn over the finished picture: places from
// the camera, in the camera's map.
layout(std140) uniform GatewayInfo {
    // From the camera's map to the screen; and back.
    mat4 ProjView;
    mat4 ScreenToWorld;
    vec4 Fog;
};

layout(location = 0) in vec3 Position;
layout(location = 1) in vec2 UV0;
layout(location = 2) in vec4 Color;

layout(location = 0) out vec3 place;
layout(location = 1) out vec2 texCoord0;
layout(location = 2) out vec4 vertexColor;
layout(location = 3) out vec4 onScreen;

void main() {
    gl_Position = ProjView * vec4(Position, 1.0);
    place = Position;
    texCoord0 = UV0;
    vertexColor = Color;
    onScreen = gl_Position;
}
