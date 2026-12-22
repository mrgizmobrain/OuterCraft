#version 330
#extension GL_ARB_separate_shader_objects : require

#include <minecraft:dynamictransforms.glsl>

layout(location = 0) in vec4 vertexColor;
layout(location = 1) in vec3 viewPosition;

layout(location = 0) out vec4 fragColor;

// A far-away body seen through the air. What reaches the eye is the body's own light (its color times
// ColorModulator, how squarely that face is lit by the star) plus the daylight the air in front of it
// scatters, the same light that makes the sky blue. ModelOffset, unused for anything else here, carries
// that haze color: black at night and in space, so bodies look as they are; in daylight a dark side
// becomes sky-colored and a lit side pale.
// TextureMat[0][0], also unused for anything else, is how near the eye nothing of it is drawn: for the
// ground underfoot, the loaded chunks round the camera, which are the real ground there.
// TextureMat[3][1], unlit, is how far from its middle (its model's origin) it is drawn, cut round past that: a star
// seen from afar (DistantBodies.ROUND), so that it is a round disk, not its blocky outline (0: all of it).
void main() {
    if (length(viewPosition) < TextureMat[0][0]) {
        discard;
    }

    float round = TextureMat[3][0] > 0.5 ? 0.0 : TextureMat[3][1];

    if (round > 0.0) {
        vec3 middle = ModelViewMat[3].xyz, way = normalize(viewPosition);

        if (length(middle - way * dot(middle, way)) > round) {
            discard;
        }
    }

    // ColorModulator can exceed 1 when a moon is brightened against a night sky.
    vec3 body = min(vertexColor.rgb * ColorModulator.rgb, vec3(1.0));
    vec3 haze = clamp(ModelOffset, 0.0, 1.0);
    fragColor = vec4(body + haze * (1.0 - body), 1.0);
}
