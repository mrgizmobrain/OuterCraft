#version 330
#extension GL_ARB_separate_shader_objects : require

#include <minecraft:dynamictransforms.glsl>
#include <minecraft:projection.glsl>
#include <outercraft:round_draw.glsl>
#include <outercraft:round_clouds.glsl>

layout(location = 0) in vec3 Position;
layout(location = 1) in vec4 Color;

layout(location = 0) out vec4 vertexColor;
layout(location = 1) out vec3 bodyPosition;
layout(location = 2) out float viewDistance;

// How bright the star makes the clouds here, against those at the camera, whose color ColorModulator is (see CloudLight, which has
// the same). In TextureMat, column 2: which way the star is (xyz) and how near an edge up starts to turn (w; 0 for all alike);
// column 3: how bright they are by night (x), and how much brighter by day as the game's clouds are (y) and facing the star (z).
// (On a planet drawn as a ball up is straight out of that.)
float starlight(vec3 place) {
    float reach = TextureMat[2].w;

    if (reach <= 0.0) {
        return 1.0;
    }

    vec3 along = abs(place);
    float most = max(max(along.x, along.y), along.z);
    vec3 up = normalize(smoothstep(vec3(most - reach), vec3(most), along) * sign(place));

    if (ocr_body.x > 0.0) {
        up = normalize(mix(up, vec3(ocr_wayX, ocr_wayY, ocr_wayZ), ocr_amount.x));
    }

    float height = dot(up, TextureMat[2].xyz);
    return min(TextureMat[3].x + TextureMat[3].y * clamp((height + 0.42) / 0.455, 0.0, 1.0) + TextureMat[3].z * max(height, 0.0), 3.0);
}

// A planet's cloud shell. Position is in the planet's own coordinates (its center at 0).
void main() {
    vec3 place = outercraft_roundCloud(Position, TextureMat[1][2]);
    vec4 view = ModelViewMat * vec4(place, 1.0);
    gl_Position = ProjMat * view;
    vertexColor = vec4(Color.rgb * starlight(Position), Color.a);
    // (From the middle of the ball, if it is one.)
    bodyPosition = ocr_body.x > 0.0 ? place - (ocr_drawn * vec4(0.0, 0.0, 0.0, 1.0)).xyz * ocr_amount.x : Position;
    viewDistance = length(view.xyz);
}
