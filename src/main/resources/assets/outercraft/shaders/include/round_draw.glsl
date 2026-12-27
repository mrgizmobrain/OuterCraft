// Draws a cube planet's places as the ball it is shown as (Phase 10): the numbers for one face or body as they are handed over (see the
// client's RoundUniforms), and outercraft_round, which moves a vertex to where it is drawn. What it does with them is in round.glsl.

layout(std140) uniform OuterCraftRound {
    vec4 ocr_heights[51];   // the ground along the planet's edges: the height at step s of edge e is number e * 17 + s
    vec4 ocr_body;          // its half-width (0: nothing is bent), how deep the player is, how far under the ground, and the ball's size for that
    mat4 ocr_toBody;        // from where the draw has a vertex to its place in the planet
    mat4 ocr_drawn;         // from a place on the ball to where it is drawn, as the draw has it
    mat4 ocr_nearby;        // close to the player's feet: straight from the one to the other
    vec4 ocr_feet;          // the feet, as the draw has them, and how close to them that goes for
    vec4 ocr_amount;        // how much of the ball there is, 0 to 1; and which way the star is, in the planet's axes: 1 long, up to 2 as the planet is seen from farther up (0: there is none)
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
    ocr_level = ocr_body.y;
    ocr_under = ocr_body.z;
    ocr_shell = ocr_body.w;
}

vec3 outercraft_round(vec3 pos) {
    if (ocr_body.x <= 0.0) {
        return pos;
    }

    ocr_start();
    vec3 place = (ocr_toBody * vec4(pos, 1.0)).xyz;
    ocr_find(place.x, place.y, place.z);
    vec3 at = (ocr_drawn * vec4(ocr_x, ocr_y, ocr_z, 1.0)).xyz;
    float away = distance(pos, ocr_feet.xyz);

    if (away < ocr_feet.w) {
        at = mix((ocr_nearby * vec4(pos, 1.0)).xyz, at, ocr_smooth((away / ocr_feet.w - 0.33333333) * 1.5));
    }

    return mix(pos, at, ocr_amount.x);
}
