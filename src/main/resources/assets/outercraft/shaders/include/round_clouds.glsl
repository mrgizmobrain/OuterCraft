// The clouds of a planet drawn as a ball (Phase 10). After round_draw.glsl.

// Where a place of the layer is drawn: the layer is a ball too, laid on the planet's as the ground is, all of it as far out (it is a cube
// that comes lower toward its corners, lowers telling how much: see CloudShell.bottomToward).
vec3 outercraft_roundCloud(vec3 place, float lowers) {
    if (ocr_body.x <= 0.0) {
        return place;
    }

    float height = max(max(abs(place.x), abs(place.y)), abs(place.z));
    vec3 under = place * (ocr_body.x / height);
    ocr_start();
    ocr_rough = 0.0;
    ocr_level = ocr_body.x;
    ocr_find(under.x, under.y, under.z);
    float far = ocr_out(height / min(1.0, lowers * height / length(place)), 1.0);
    return mix(place, (ocr_drawn * vec4(vec3(ocr_wayX, ocr_wayY, ocr_wayZ) * far, 1.0)).xyz, ocr_amount.x);
}
