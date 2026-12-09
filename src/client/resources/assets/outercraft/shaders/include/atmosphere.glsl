// The sky of the body the camera is at, by how much air each line of sight passes through (Phase 6m,
// asked for on 2026-12-08: "sky color should be based on how much atmosphere your looking though so there
// wouldn't be a sharp line like that over an edge", and going up, the air thinning gradually).
//
// The air hugs the body's cube: its thickness at a point falls off with the point's height above the cube
// (the distance to it, rounded over edges and corners), by a scale height. Along a line of sight the air is
// added up, in scale heights (1 straight up from the ground): its brightness, from black where there is
// next to none (space) to the full sky color; and a lower, thicker layer, the haze, which turns the sky
// toward the horizon's color where a line of sight runs long and low through it (along the ground, or past
// an edge down the neighboring face). A line of sight into the body ends at the ground, and is the horizon's
// color (whatever is drawn there hides it).
//
// All set up by AtmosphereSky.java, in the body's axes.
layout(std140) uniform AtmosphereInfo {
    // A point on the screen (x, y from -1 to 1) back to a direction in the camera's map axes.
    mat4 ScreenToMap;
    // The camera's map axes to the body's, and to space's (where the stars are fixed).
    mat4 MapToBody;
    mat4 MapToSpace;
    // The camera, from the body's center, in its axes; w: the body's half-width.
    vec4 Eye;
    // x: the air's scale height in blocks; y: how fast the sky brightens with the air (in scale heights);
    // z: how clear of space the sky is at most (thin air's is darker); w: how bright the stars are (the night's).
    vec4 Air;
    // The star's direction in the body's axes; w: 1 when laid over a shader pack's picture.
    vec4 Sun;
    // The sky's color overhead; w: the depth of the sky in the pack's depth.
    vec4 Zenith;
    // The horizon's (the fog's) color.
    vec4 Horizon;
    // The sunrise and sunset glow's color and strength.
    vec4 Glow;
};

// The haze's scale height, as a share of the air's.
const float HAZE_HEIGHT = 0.25;
// Line-of-sight steps; spaced closer near the camera, where the air changes fastest.
const int STEPS = 40;
// A line of sight this far below the cube's surface is in the ground.
const float GROUND = 2.0;

// The air (x) and haze (y) along a line of sight, in their scale heights; z 1 if it ends in the ground.
vec3 airAlong(vec3 eye, vec3 dir) {
    float r = Eye.w, h = Air.x;

    if (h <= 0.0) {
        return vec3(0.0);
    }

    float top = r + 10.0 * h;
    vec3 safe = mix(dir, sign(dir + 1.0e-12) * 1.0e-6, lessThan(abs(dir), vec3(1.0e-6)));
    vec3 t1 = (vec3(-top) - eye) / safe, t2 = (vec3(top) - eye) / safe;
    vec3 near = min(t1, t2), far = max(t1, t2);
    float enter = max(max(max(near.x, near.y), near.z), 0.0), leave = min(min(far.x, far.y), far.z);

    if (leave <= enter) {
        return vec3(0.0);
    }

    float air = 0.0, haze = 0.0, before = enter, span = leave - enter, hh = h * HAZE_HEIGHT;

    for (int i = 1; i <= STEPS; i++) {
        float f = float(i) / float(STEPS);
        float t = enter + span * f * f;
        vec3 q = abs(eye + dir * (0.5 * (before + t))) - vec3(r);

        if (max(q.x, max(q.y, q.z)) < -GROUND) {
            return vec3(air / h, haze / hh, 1.0);
        }

        float height = length(max(q, 0.0)), ds = t - before;
        air += exp(-height / h) * ds;
        haze += exp(-height / hh) * ds;
        before = t;
    }

    return vec3(air / h, haze / hh, 0.0);
}

// Which way is up at the camera: away from the nearest point of the cube (over a face, its own up; over an edge, between the two).
vec3 upAt(vec3 eye) {
    vec3 q = abs(eye) - vec3(Eye.w);
    vec3 out_ = max(q, 0.0);

    if (dot(out_, out_) > 1.0e-6) {
        return normalize(sign(eye) * out_);
    }

    vec3 a = abs(eye);
    return a.x >= a.y && a.x >= a.z ? vec3(sign(eye.x), 0.0, 0.0) : a.y >= a.z ? vec3(0.0, sign(eye.y), 0.0) : vec3(0.0, 0.0, sign(eye.z));
}

float hash(vec3 p) {
    p = fract(p * vec3(443.897, 441.423, 437.195));
    p += dot(p, p.yzx + 19.19);
    return fract((p.x + p.y) * p.z);
}

// Stars on the faces of a cube round the camera: in some cells of a grid on each face, a star somewhere in it.
float stars(vec3 dir) {
    vec3 a = abs(dir);
    vec2 uv;
    float face;

    if (a.x >= a.y && a.x >= a.z) {
        uv = dir.yz / a.x;
        face = dir.x > 0.0 ? 1.0 : 2.0;
    } else if (a.y >= a.z) {
        uv = dir.xz / a.y;
        face = dir.y > 0.0 ? 3.0 : 4.0;
    } else {
        uv = dir.xy / a.z;
        face = dir.z > 0.0 ? 5.0 : 6.0;
    }

    const float CELLS = 140.0;
    vec2 g = (uv * 0.5 + 0.5) * CELLS;
    vec2 cell = floor(g);
    float h = hash(vec3(cell, face));

    if (h > 0.04) {
        return 0.0;
    }

    vec2 at = vec2(hash(vec3(cell, face + 7.0)), hash(vec3(cell, face + 13.0))) * 0.6 + 0.2;
    float size = 0.12 + 0.12 * hash(vec3(cell, face + 21.0));
    float d = length(g - cell - at);
    return smoothstep(size, 0.0, d) * (0.35 + 0.65 * hash(vec3(cell, face + 29.0)));
}

// The direction in the camera's map axes for a point on the screen (texture coordinates 0 to 1).
vec3 mapDirection(vec2 screen) {
    vec4 onRay = ScreenToMap * vec4(screen * 2.0 - 1.0, 0.5, 1.0);
    return normalize(onRay.xyz / onRay.w);
}

// The sky along a direction in the camera's map axes: its color, the stars included; in w, how bright the
// air makes it (0 in space, up to Air.z), and in the second, how far below the camera's horizon it is (0 to 1, past 3 degrees down).
vec4 skyColor(vec3 mapDir, out float below) {
    vec3 dir = normalize(mat3(MapToBody) * mapDir);
    vec3 eye = Eye.xyz;
    vec3 air = airAlong(eye, dir);
    vec3 up = upAt(eye);
    float elevation = dot(dir, up);
    below = smoothstep(0.02, -0.05, elevation);
    float clear = Air.z;
    float bright = air.z > 0.5 ? clear : clear * (1.0 - exp(-Air.y * air.x));
    float haze = air.z > 0.5 ? 1.0 : 1.0 - exp(-max(air.y - 1.0, 0.0) * 0.45);
    vec3 color = bright * mix(Zenith.rgb, Horizon.rgb, haze);

    // The glow round where the star rises or sets, low in the sky on its side.
    vec3 sun = Sun.xyz;
    vec3 flat_ = dir - up * elevation, sunFlat = sun - up * dot(sun, up);

    if (Glow.a > 0.0 && dot(flat_, flat_) > 1.0e-8 && dot(sunFlat, sunFlat) > 1.0e-8) {
        float toward = max(dot(normalize(flat_), normalize(sunFlat)), 0.0);
        float low = exp(-abs(elevation) * 4.0);
        color = mix(color, Glow.rgb * bright, clamp(Glow.a * toward * toward * toward * low, 0.0, 1.0));
    }

    // The stars, as bright as the night (or space) makes them, fewer through more air.
    float starLight = max(Air.w, 1.0 - bright) * exp(-0.5 * air.x) * (air.z > 0.5 ? 0.0 : 1.0);
    color += vec3(stars(normalize(mat3(MapToSpace) * mapDir)) * starLight);
    return vec4(color, bright);
}
