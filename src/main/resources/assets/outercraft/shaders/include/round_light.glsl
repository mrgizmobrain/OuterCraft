// The light on a planet drawn as a ball (Phase 10), by how high the star stands over each place (RoundLight.java). After round_draw.glsl.

// One of the lightmaps in an atlas of six, one above the other, at a block light and a sky light level.
vec4 ocr_map(sampler2D t, float part, vec2 level) {
    vec2 at = clamp(level, vec2(0.0), vec2(15.0)) + 0.5;
    return texture(t, vec2(at.x / 16.0, (part * 16.0 + at.y) / 96.0));
}

// Which way is up for that at the place outercraft_round has just moved: less of the ball's the less of that there is, and the more of the cube's face.
vec3 ocr_upThere() {
    vec3 way = vec3(ocr_wayX, ocr_wayY, ocr_wayZ);

    if (ocr_amount.x == 1.0) {
        return way;
    }

    vec3 squared = way * way;
    return normalize(mix(normalize(squared * squared * squared * way * abs(way)), way, ocr_amount.x));
}

// The light at the place outercraft_round has just moved: between two of the atlas's lightmaps, which are at even times of day from the
// first of the evening, by day, to night. From high up it comes to be lit as planets in the sky are, by how squarely the star shines on
// it, while its own lights shine on.
vec4 outercraft_lit(sampler2D t, vec2 level) {
    float far = length(ocr_amount.yzw);

    if (far < 0.5) {
        return ocr_map(t, 0.0, level);
    }

    float height = dot(ocr_upThere(), ocr_amount.yzw) / far;
    float ticks = 6000.0 + acos(clamp(height / 0.81649658, -1.0, 1.0)) * 3819.7186;
    float at = clamp((ticks - 11270.0) / 374.0, 0.0, 5.0), from = min(floor(at), 4.0);
    vec4 light = mix(ocr_map(t, from, level), ocr_map(t, from + 1.0, level), at - from);

    if (far > 1.0) {
        vec3 shone = ocr_map(t, 0.0, vec2(0.0, level.y)).rgb * (0.1 + 0.9 * max(height, 0.0));
        light.rgb = mix(light.rgb, max(shone, ocr_map(t, 5.0, vec2(level.x, 0.0)).rgb), min(far - 1.0, 1.0));
    }

    return light;
}
