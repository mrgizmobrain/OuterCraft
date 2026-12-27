#version 330
#extension GL_ARB_separate_shader_objects : require

#include <minecraft:dynamictransforms.glsl>

layout(location = 0) in vec4 vertexColor;
layout(location = 1) in vec3 bodyPosition;
layout(location = 2) in float viewDistance;

layout(location = 0) out vec4 fragColor;

// A planet's cloud shell: each cell's shade with the star's light on it (vertexColor), times the light at the
// camera (ColorModulator). TextureMat, unused for anything else here, carries the rest:
//   column 0: the camera, in the planet's own coordinates (xyz), and the half-width of the cube that
//             stands for the planet itself (w): clouds whose line of sight passes through it are
//             behind the planet and left out (0 for none; below 0, for one drawn as a ball, the ball's
//             radius, and the camera is from its middle);
//   column 1: how far off the clouds start to fade (x) and are gone (y) (y 0 for no fading); z for the vertex shader;
//   columns 2 and 3: the star's light (see cloud_shell.vsh).
// ModelOffset is the daylight the air between the camera and a far-off planet scatters, laid over its
// clouds as over the planet itself (see distant_body.fsh): black at night, in space and overhead.
void main() {
    vec4 color = vertexColor * ColorModulator;
    vec3 haze = clamp(ModelOffset, 0.0, 1.0);
    color.rgb = min(color.rgb, vec3(1.0)) + haze * (1.0 - min(color.rgb, vec3(1.0)));

    if (TextureMat[1].y > 0.0) {
        color.a *= 1.0 - smoothstep(TextureMat[1].x, TextureMat[1].y, viewDistance);
    }

    float planet = TextureMat[0].w;

    if (planet > 0.0) {
        vec3 camera = TextureMat[0].xyz;
        vec3 way = bodyPosition - camera;
        vec3 inverse = 1.0 / way;
        vec3 near = (vec3(-planet) - camera) * inverse, far = (vec3(planet) - camera) * inverse;
        vec3 low = min(near, far), high = max(near, far);
        float enter = max(max(low.x, low.y), low.z), leave = min(min(high.x, high.y), high.z);

        if (enter < leave && leave > 0.0 && enter < 1.0) {
            discard;
        }
    } else if (planet < 0.0) {
        vec3 camera = TextureMat[0].xyz, way = bodyPosition - camera;
        float nearest = clamp(-dot(camera, way) / dot(way, way), 0.0, 1.0);
        vec3 at = camera + way * nearest;

        if (dot(at, at) < planet * planet) {
            discard;
        }
    }

    if (color.a < 0.004) {
        discard;
    }

    fragColor = color;
}
