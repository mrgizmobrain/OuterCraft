// Draws a cube planet's places as the ball it is shown as (Phase 10): the numbers for one face or body as they are handed over (see the
// client's RoundUniforms), and outercraft_round, which moves a vertex to where it is drawn. What it does with them is in round.glsl.

layout(std140) uniform OuterCraftRound {
    vec4 ocr_heights[51];   // the ground along the planet's edges: the height at step s of edge e is number e * 17 + s
    vec4 ocr_body;          // its half-width (0: nothing is bent), which face's blocks these are (ocr_face; 0: any place of the planet), ocr_sea, and how much of the ball there is for the daylight
    mat4 ocr_toBody;        // from where the draw has a vertex to its place in the planet
    mat4 ocr_drawn;         // from a place on the ball to where it is drawn, as the draw has it
    mat4 ocr_nearby;        // close to the player's feet: straight from the one to the other
    vec4 ocr_feet;          // the feet, as the draw has them, and how close to them that goes for
    vec4 ocr_amount;        // how much of the ball there is, 0 to 1; and which way the star is, in the planet's axes: 1 long, up to 2 as the planet is seen from farther up (0: there is none)
    vec4 ocr_upright[3];    // for who is down in the ground by an edge: which way the two nearest are, as far as their column is upright, and how far; then how deep they are (0: not), how high the edges are, and how much smaller the ball gets with each block down
};

// 0 to take the planet's edges as level.
float ocr_rough = 1.0;

float outercraft_edge(int edge, int step) {
    int at = edge * 17 + step;
    return ocr_heights[at / 4][at % 4] * ocr_rough;
}

#include <outercraft:round.glsl>

void ocr_start() {
    ocr_r = ocr_body.x;
    ocr_face = ocr_body.y;
    ocr_sea = ocr_body.z;
}

// (Blocks are given by where they are from the camera. What stands out over the next face among what is there is told to be a hair farther
// from it than it is, so that the two don't flicker where they meet: along the same line, for it not to be seen elsewhere.)
vec3 outercraft_round(vec3 pos) {
    if (ocr_body.x <= 0.0) {
        return pos;
    }

    ocr_start();
    vec3 place = (ocr_toBody * vec4(pos, 1.0)).xyz;
    ocr_find(place.x, place.y, place.z);

    // (Down in a cave all is on its grid, but lit as on the ball.)
    if (ocr_amount.x <= 0.0) {
        return pos;
    }

    vec3 at = (ocr_drawn * vec4(ocr_x, ocr_y, ocr_z, 1.0)).xyz;
    float away = distance(pos, ocr_feet.xyz);

    if (ocr_upright[2].x > 0.0) {
        ocr_layer = ocr_upright[2].x;
        ocr_layerWidth = ocr_upright[2].y;
        ocr_thinner = ocr_upright[2].z;
        at += ocr_upright[0].xyz * ocr_aside(ocr_upright[0].w, away) + ocr_upright[1].xyz * ocr_aside(ocr_upright[1].w, away);
    }

    if (away < ocr_feet.w) {
        at = mix((ocr_nearby * vec4(pos, 1.0)).xyz, at, ocr_smooth((away / ocr_feet.w - 0.33333333) * 1.5));
    }

    return mix(pos, at, ocr_amount.x) * (1.0 + 0.001 * min(ocr_over, 1.0));
}
