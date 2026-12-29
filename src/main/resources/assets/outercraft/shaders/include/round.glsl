// Where the places of a cube planet are drawn when it is shown as a ball (Phase 10): what dev.outercraft.round.RoundShape works out
// on the processor, step for step, for the graphics card. See there for what it all means.
//
// Written so that a unit test can read it as Java and hold the two against each other: whole numbers and floats only, no arrays, no
// vectors, what a function finds left in the values below. Whoever includes it gives it the heights along the planet's edges:
//     float outercraft_edge(int edge, int step)

// What it goes by: the planet's half-width, and which face the block belongs to that a place is one of: the number of its axis (1 to 3), less than
// nothing for the one on its negative side; 0 to go by the place itself. And how high up, from the middle, nothing is drawn out over an edge: the
// sea's level, for its water (0: everything is).
float ocr_r;
float ocr_face;
float ocr_sea;

// What it finds: where a place is drawn, from the ball's middle, which way out is there, and how much of it is where it really is.
float ocr_x;
float ocr_y;
float ocr_z;
float ocr_wayX;
float ocr_wayY;
float ocr_wayZ;
float ocr_high;

// And how far out over the next face it is, in blocks. Which face's place it was drawn as, told as ocr_face is; and which other one's it is as much,
// if any: on the plane between the two, or past it, under the height of the edge.
float ocr_over;
float ocr_as;
float ocr_other;

// How deep it is under the height of its face's edge.
float ocr_deep;

// For who is down there: how deep, how high the edges are there from the middle, and how much smaller the ball gets with each block down.
float ocr_layer;
float ocr_layerWidth;
float ocr_thinner;

// Within itself: whether a place past the edge is drawn past it, 1 or 0, and how far from the middle the edges are taken to be.
float ocr_past;
float ocr_width;
float ocr_zr;
float ocr_zi;
float ocr_wr;
float ocr_wi;
float ocr_a;
float ocr_up;
float ocr_b;

float ocr_smooth(float x) {
    float t = clamp(x, 0.0, 1.0);
    return t * t * (3.0 - 2.0 * t);
}

float ocr_along(int edge, float t) {
    float x = clamp((t + 1.0) * 0.5, 0.0, 1.0) * 16.0;
    int i = min(int(x), 15);
    float from = outercraft_edge(edge, i);
    return from + (outercraft_edge(edge, i + 1) - from) * (x - float(i));
}

// From how far from the middle on places go to where they really are, in half-widths.
float ocr_highFrom(float halfWidth) {
    return max(0.82 * (1.7320508 + (32.0 + clamp(halfWidth, 64.0, 128.0)) / halfWidth), 2.1);
}

float ocr_left(float t, float w) {
    if (t <= 0.28125 * w) {
        return min(t, 0.0);
    }

    float high = (ocr_highFrom(w) * 0.70710678 - 1.0) * w;
    return t * ocr_smooth((t - 0.58 * high) / (0.42 * high));
}

float ocr_pastEdge(float s, float t, float w) {
    float out0 = ocr_left(t, w);

    if (out0 == 0.0) {
        return s;
    }

    float side = s + out0 >= 0.0 ? s : -s - 2.0 * out0;
    float drawn = side;

    if (t > 0.0) {
        float from = t * t / (4.0 + t * 3.3333333);
        drawn = side >= from ? side : (side + out0) * from / max(from + out0, 1.0e-9);
    } else {
        float over = max(min(-4.0 * t, w + t), 1.0e-6);
        float left0 = clamp(1.0 - (side + t) / over, 0.0, 1.0);
        drawn = side + t * left0 * left0;
    }

    return s + out0 >= 0.0 ? drawn : -drawn;
}

float ocr_from(float across, float height, float w) {
    return clamp(ocr_pastEdge(w - across, height - w, w), -w * ocr_past, w) / w;
}

void ocr_term(float k) {
    float next = (ocr_wr + k) * ocr_zr - ocr_wi * ocr_zi;
    ocr_wi = (ocr_wr + k) * ocr_zi + ocr_wi * ocr_zr;
    ocr_wr = next;
}

// Lays a face on the ball.
void ocr_lay(float p0, float q0) {
    float p = abs(p0);
    float q = abs(q0);
    float near = min(p, q);
    float far = max(p, q);
    float corner = sqrt(p * p + q * q);
    float re = (near * near - far * far) * 0.25;
    float im = near * far * 0.5;
    ocr_zr = re * re - im * im;
    ocr_zi = 2.0 * re * im;

    if (corner < 1.0) {
        float spread = exp((corner * corner - 1.0) * 0.5) / max(corner, 1.0e-6);
        ocr_zr *= spread;
        ocr_zi *= spread;
    }

    ocr_wr = 0.0;
    ocr_wi = 0.0;
    ocr_term(-0.0032925175);
    ocr_term(-0.0048662544);
    ocr_term(-0.0079131579);
    ocr_term(-0.0089588361);
    ocr_term(-0.0557305800);
    ocr_term(-0.3818351051);
    ocr_term(1.4771306260);
    float size = pow(max(sqrt(ocr_wr * ocr_wr + ocr_wi * ocr_wi), 1.0e-30), 0.33333333);
    float turn = atan(ocr_wr, max(-ocr_wi, 1.0e-30)) * 0.33333333 + 0.52359878;
    float wr = size * cos(turn);
    float wi = size * sin(turn);
    float tr = wr - 0.73205081;
    float pr = 1.0 + 0.36602540 * wr;
    float pi = 0.36602540 * wi;
    float dr = -pr - pi;
    float di = pr - pi;
    float d = dr * dr + di * di;
    float x = (tr * dr + wi * di) / d;
    float y = (wi * dr - tr * di) / d;
    float h = 2.0 / (1.0 + x * x + y * y);
    x = abs(x * h);
    y = abs(y * h);
    ocr_a = p <= q ? x : y;
    ocr_up = h - 1.0;
    ocr_b = p <= q ? y : x;

    // Past an edge the ball goes on as on this side of it, mirrored.
    if (p0 < 0.0) {
        ocr_up = ocr_a;
        ocr_a = h - 1.0;
    } else if (q0 < 0.0) {
        ocr_up = ocr_b;
        ocr_b = h - 1.0;
    }
}

float ocr_off(float along) {
    return 1.0 - along * along * 0.33333333;
}

// How big blocks are drawn there, against the middle's.
float ocr_size(float p, float q) {
    float corner = p * p + q * q;
    float d0 = ocr_a - ocr_up;
    float d1 = ocr_up - ocr_b;
    float d2 = ocr_b - ocr_a;
    float nearest = (d0 * d0 + d1 * d1 + d2 * d2) * 0.33333333;
    float others = ocr_off(ocr_up + ocr_b - ocr_a) * ocr_off(ocr_a + ocr_up - ocr_b) * ocr_off(ocr_up - ocr_a - ocr_b) * 5.0625;
    return corner >= 1.0 ? sqrt(sqrt(sqrt(others * nearest)))
            : sqrt(sqrt(sqrt(others * (corner > 1.0e-8 ? nearest / corner : 0.252)))) * exp((corner - 1.0) * 0.125) * sqrt((3.0 + corner) * 0.25);
}

// How far from the ball's middle what is this far out along its face's axis is drawn, where blocks are drawn this big.
float ocr_out(float height, float size) {
    float over = (height - ocr_r) / ocr_r;
    float tall = ocr_smooth((over - 0.1) * 1.6666667);
    return 1.2294585 * ocr_r * exp(size * 0.81336625 * (over * (1.0 - tall) + log(max(1.0 + over, 1.0e-6)) * tall));
}

// Where a place is drawn as one of the face whose axis this is.
void ocr_on(int up, float sign0, float x, float y, float z) {
    float h = up == 0 ? x : up == 1 ? y : z;
    float p = up == 0 ? y : up == 1 ? z : x;
    float q = up == 0 ? z : up == 1 ? x : y;
    float height = max(h * sign0, 1.0e-6);
    float across = abs(p);
    float beside = abs(q);
    float sign1 = p >= 0.0 ? 1.0 : -1.0;
    float sign2 = q >= 0.0 ? 1.0 : -1.0;
    int afterUp = up == 2 ? 0 : up + 1;
    int beforeUp = up == 0 ? 2 : up - 1;
    int first = beforeUp * 4 + (sign0 > 0.0 ? 1 : 0) + (p >= 0.0 ? 2 : 0);
    int second = afterUp * 4 + (q >= 0.0 ? 1 : 0) + (sign0 > 0.0 ? 2 : 0);
    float one = ocr_along(first, clamp(1.0 - abs(1.0 - beside / ocr_r), 0.0, 1.0) * sign2);
    float other = ocr_along(second, clamp(1.0 - abs(1.0 - across / ocr_r), 0.0, 1.0) * sign1);

    for (int k = 0; k < 2; k++) {
        one = ocr_along(first, (1.0 - abs(ocr_from(beside, height, ocr_r + one))) * sign2);
        other = ocr_along(second, (1.0 - abs(ocr_from(across, height, ocr_r + other))) * sign1);
    }

    float a = 1.0 - abs(ocr_from(across, height, ocr_r + one));
    float b = 1.0 - abs(ocr_from(beside, height, ocr_r + other));
    float offA = 1.0 - a * a;
    float offB = 1.0 - b * b;
    float byOne = a * a * offB;
    float byOther = b * b * offA;
    float all0 = byOne + byOther + offA * offB;
    float w = ocr_r + (all0 > 0.0 ? (one * byOne + other * byOther) / all0 : across >= beside ? one : other);
    float fromP = ocr_from(across, height, w);
    float fromQ = ocr_from(beside, height, w);

    if (fromP < 0.0 && fromQ < 0.0) {
        float less = fromP - fromQ;
        fromP = min(less, 0.0);
        fromQ = min(-less, 0.0);
    }

    ocr_as = (float(up) + 1.0) * sign0;
    ocr_width = w;
    ocr_deep = max(w - height, 0.0);
    ocr_over = max(-min(fromP, fromQ), 0.0) * w;

    ocr_lay(fromP, fromQ);
    float far = ocr_out(height, ocr_size(fromP, fromQ));
    float alongUp = ocr_up * sign0;
    float alongNext = ocr_a * sign1;
    float alongAfter = ocr_b * sign2;
    ocr_wayX = up == 0 ? alongUp : up == 1 ? alongAfter : alongNext;
    ocr_wayY = up == 0 ? alongNext : up == 1 ? alongUp : alongAfter;
    ocr_wayZ = up == 0 ? alongAfter : up == 1 ? alongNext : alongUp;
    ocr_high = ocr_smooth(sqrt(x * x + y * y + z * z) / ocr_r - ocr_highFrom(ocr_r));
    ocr_x = ocr_wayX * far + (x - ocr_wayX * far) * ocr_high;
    ocr_y = ocr_wayY * far + (y - ocr_wayY * far) * ocr_high;
    ocr_z = ocr_wayZ * far + (z - ocr_wayZ * far) * ocr_high;
}

float ocr_leans(float from, float layer) {
    return ocr_pastEdge(max(from, layer), -layer, ocr_layerWidth);
}

// How far toward the edge they are so far from the place just found is moved, for their own column to be drawn upright: see
// dev.outercraft.round.Upright.
float ocr_aside(float from, float away) {
    float layer = clamp(ocr_deep, max(ocr_layer - 16.0, 0.0), ocr_layer + 16.0);
    return (ocr_leans(from, layer) - ocr_leans(from, ocr_layer)) * (1.0 - (layer - ocr_layer) * ocr_thinner) * (1.0 - ocr_smooth((away - 24.0) * 0.025));
}

// Where a place of the planet (from its middle, in its own axes) is drawn.
void ocr_find(float x, float y, float z) {
    float ax = abs(x);
    float ay = abs(y);
    float az = abs(z);
    int over = ay >= ax && ay >= az ? 1 : ax >= az ? 0 : 2;
    float sign0 = (over == 0 ? x : over == 1 ? y : z) >= 0.0 ? 1.0 : -1.0;
    ocr_other = 0.0;

    if (ocr_face == 0.0) {
        ocr_past = 0.0;
        ocr_on(over, sign0, x, y, z);
        return;
    }

    int up = int(abs(ocr_face) - 0.5);
    float sign1 = ocr_face > 0.0 ? 1.0 : -1.0;
    float height = (up == 0 ? x : up == 1 ? y : z) * sign1;
    ocr_past = height > ocr_sea ? 1.0 : 0.0;
    ocr_on(up, sign1, x, y, z);

    int other = up == 0 ? (ay >= az ? 1 : 2) : up == 1 ? (ax >= az ? 0 : 2) : (ax >= ay ? 0 : 1);
    float along = other == 0 ? x : other == 1 ? y : z;
    float sign2 = along >= 0.0 ? 1.0 : -1.0;

    if (height < ocr_width && along * sign2 > height - 0.001) {
        ocr_other = (float(other) + 1.0) * sign2;

        // (Under the edge's height what is past the plane between two faces is the next one's place, whosever block it is.)
        if (along * sign2 > height) {
            ocr_past = 0.0;
            ocr_on(other, sign2, x, y, z);
        }
    }
}
