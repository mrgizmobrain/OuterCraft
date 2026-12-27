// Where the places of a cube planet are drawn when it is shown as a ball (Phase 10): what dev.outercraft.round.RoundShape works out
// on the processor, step for step, for the graphics card. See there for what it all means.
//
// Written so that a unit test can read it as Java and hold the two against each other: whole numbers and floats only, no arrays, no
// vectors, what a function finds left in the values below. Whoever includes it gives it the heights along the planet's edges:
//     float outercraft_edge(int edge, int step)

// What it goes by: the planet's half-width, and the player's depth (how far from the middle they are, how far under the ground, 0 to 1,
// and how big a shell the ball is taken to be for that).
float ocr_r;
float ocr_level;
float ocr_under;
float ocr_shell;

// What it finds: where a place is drawn, from the ball's middle, which way out is there, and how much of it is where it really is.
float ocr_x;
float ocr_y;
float ocr_z;
float ocr_wayX;
float ocr_wayY;
float ocr_wayZ;
float ocr_high;

// Within itself.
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

float ocr_fromEdge(float s, float t) {
    float from = t >= 0.0 ? t * t / (4.0 + t * 3.3333333) : -t + min(-t * 2.0, 8.0);
    return s >= from ? s : max(0.0, s + t) * from / max(from + t, 1.0e-9);
}

void ocr_term(float k) {
    float next = (ocr_wr + k) * ocr_zr - ocr_wi * ocr_zi;
    ocr_wi = (ocr_wr + k) * ocr_zi + ocr_wi * ocr_zr;
    ocr_wr = next;
}

// Lays a face on the ball.
void ocr_lay(float p, float q) {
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
    float over = (height - ocr_shell) / ocr_shell;
    float tall = ocr_smooth((over - 0.1) * 1.6666667);
    return 1.2294585 * ocr_shell * exp(size * 0.81336625 * (over * (1.0 - tall) + log(max(1.0 + over, 1.0e-6)) * tall));
}

// Where a place of the planet (from its middle, in its own axes) is drawn.
void ocr_find(float x, float y, float z) {
    float ax = abs(x);
    float ay = abs(y);
    float az = abs(z);
    int up = ay >= ax && ay >= az ? 1 : ax >= az ? 0 : 2;
    float h = up == 0 ? x : up == 1 ? y : z;
    float p = up == 0 ? y : up == 1 ? z : x;
    float q = up == 0 ? z : up == 1 ? x : y;
    float height = max(abs(h), 1.0e-6);
    float across = abs(p);
    float beside = abs(q);
    float sign0 = h >= 0.0 ? 1.0 : -1.0;
    float sign1 = p >= 0.0 ? 1.0 : -1.0;
    float sign2 = q >= 0.0 ? 1.0 : -1.0;
    int afterUp = up == 2 ? 0 : up + 1;
    int beforeUp = up == 0 ? 2 : up - 1;
    int first = beforeUp * 4 + (h >= 0.0 ? 1 : 0) + (p >= 0.0 ? 2 : 0);
    int second = afterUp * 4 + (q >= 0.0 ? 1 : 0) + (h >= 0.0 ? 2 : 0);
    float cornerHeight = ocr_along(first, sign2);
    float a = across / height;
    float b = beside / height;
    float w = ocr_r;
    float fromP = 0.0;
    float fromQ = 0.0;

    for (int k = 0; k < 2; k++) {
        float fa = a * a;
        float fb = b * b;
        w = ocr_r + ocr_along(first, b * sign2) * fa + ocr_along(second, a * sign1) * fb - cornerHeight * fa * fb;
        w += (min(w, ocr_level) - w) * ocr_under;
        fromP = min(ocr_fromEdge(w - across, height - w) / w, 1.0);
        fromQ = min(ocr_fromEdge(w - beside, height - w) / w, 1.0);
        a = 1.0 - fromP;
        b = 1.0 - fromQ;
    }

    ocr_lay(fromP, fromQ);
    float far = ocr_out(height, ocr_size(fromP, fromQ));
    float alongUp = ocr_up * sign0;
    float alongNext = ocr_a * sign1;
    float alongAfter = ocr_b * sign2;
    ocr_wayX = up == 0 ? alongUp : up == 1 ? alongAfter : alongNext;
    ocr_wayY = up == 0 ? alongNext : up == 1 ? alongUp : alongAfter;
    ocr_wayZ = up == 0 ? alongAfter : up == 1 ? alongNext : alongUp;
    ocr_high = ocr_smooth((sqrt(x * x + y * y + z * z) / ocr_r - 2.0) * 0.90909091);
    ocr_x = ocr_wayX * far + (x - ocr_wayX * far) * ocr_high;
    ocr_y = ocr_wayY * far + (y - ocr_wayY * far) * ocr_high;
    ocr_z = ocr_wayZ * far + (z - ocr_wayZ * far) * ocr_high;
}
