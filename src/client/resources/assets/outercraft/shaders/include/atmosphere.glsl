// The sky of the body the camera is at, by how much air each line of sight passes through and what time of
// day it is where that air is (Phase 6m, asked for on 2026-12-08: "sky color should be based on how much
// atmosphere your looking though", and going up, the air thinning gradually; lit by the star where it is,
// in the body's shadow where it is not, and held to a little above the clouds, asked for the same day).
//
// The air hugs the body's cube up to a top a little above its clouds: its thickness at a point falls off
// with the point's height above the cube (the distance to it, rounded over edges and corners), to nothing
// at the top. Along a line of sight the air is added up, in units of the air straight up from the ground
// (1 there): each bit of it adds the sky's color as it is at that bit's own time of day (the game's own
// colors through the day, read at the place under it: blue where it is day there, dark where it is night,
// the sunrise glow on the line between), dimmed by the air in front of it. Seen from space the air is a thin
// shell, lit on the star's side and dark on the other, with the sunrise's colors round the edge of the
// night. A lower, thicker layer, the haze, turns the sky toward the horizon's color where a line of sight
// runs long and low through it. A line of sight into the body ends at the ground, and is the horizon's
// color there (whatever is drawn there hides it).
//
// Round a planet drawn as a ball (Phase 10) the same air lies round that ball, each bit of it as lit as the star stands high over it. While the
// one turns into the other (going up, for who has planets as balls from space only), round a cube with round edges and corners.
//
// All set up by AtmosphereSky.java, in the body's axes; and once more for each other planet near enough for its air to be
// seen (FarAir.java, far_air.fsh), in that one's.

// How many times through the day the sky's colors are given at, evenly from sunrise.
#define DAY_STEPS 32
// How many of the nearest stars are drawn apart (GalaxySky.NEAR).
#define NEAR_STARS 32

layout(std140) uniform AtmosphereInfo {
    // A point on the screen (x, y from -1 to 1) back to a direction in the camera's map axes.
    mat4 ScreenToMap;
    // The camera's map axes to the body's, and to the galaxy's (where the stars are fixed).
    mat4 MapToBody;
    mat4 MapToGalaxy;
    // The camera, from the body's center, in its axes; w: the body's half-width.
    vec4 Eye;
    // x: how high the air's top is above the cube, in blocks; y: how fast the sky brightens with the air (per
    // unit of it); z: how clear of space the sky is at most (thin air's is darker); w: how far toward space the
    // camera's own sky is (0 to 1).
    vec4 Air;
    // The star's direction in the body's axes; w: 1 when laid over a shader pack's picture, 2 when that pack's sky goes on
    // below the horizon.
    vec4 Sun;
    // The axis the body turns about, in its axes (the time of day is the star's angle round it); w: the
    // depth of the sky in the pack's depth.
    vec4 Axis;
    // How far the camera has come (parsecs, the galaxy's axes) since the stars were worked out: each is moved by it; w: how
    // thick the galaxy's faint stars are where the camera is, against round home (GalaxySky.fieldStars).
    vec4 StarShift;
    // Laid over a shader pack's picture: the color of the haze to lay over it too, and in w 1 where there is any (a hothouse's,
    // Haze.java); and from how far off it hides things, how far off it hides them wholly, how high it reaches, and how high
    // over the body's cube (or its ball) its clouds begin.
    vec4 HazeColor;
    vec4 HazeReach;
    // Likewise in an eclipse (EclipseLight.java): what it leaves of what the open sky lights, by color, and in w how much of the
    // daylight is gone (0 to 1); and where the camera is among the light levels kept of the blocks round it. (And in the last one's w
    // how much of a ball the body is drawn as, 0 to 1: Eye is where the camera is on that then, and its w the ball's radius.)
    vec4 Daylight;
    vec4 LevelsAt;
    // Through the day (step i at day tick 24000 i / DAY_STEPS): the sky's color overhead and how bright the
    // stars are; the horizon's (the fog's) color; the sunrise and sunset glow's color and strength.
    vec4 DaySky[DAY_STEPS];
    vec4 DayHorizon[DAY_STEPS];
    vec4 DayGlow[DAY_STEPS];
    // The nearest stars, drawn where they are each frame, not from the cells (GalaxySky.NEAR, asked for on 2026-12-17:
    // flown past fast, they had gone farther from their cells than the cells are looked through, and flickered out):
    // xyz where each is (parsecs, the galaxy's axes, from where the sky was worked out), w how bright (0 for none);
    // and each one's heat, four to a vec4.
    vec4 NearStars[NEAR_STARS];
    vec4 NearHeat[NEAR_STARS / 4];
};

// The galaxy's stars (GalaxySky.java): on a grid of cells on the faces of a cube round the camera (each face
// a block of rows), up to six a cell, each two texels: where in the cell (r, g), how bright (b), how hot (a, by its
// logarithm); and how far, in parsecs (its logarithm, in r and g).
uniform sampler2D StarCells;
// The Milky Way's light, by galactic longitude across and the sine of latitude up, as square roots.
uniform sampler2D MilkyWay;

const float CELLS = 128.0;
const int SLOTS = 6;
// How bright the Milky Way's brightest part is drawn.
const float MILKY_WAY = 0.3;

// The haze's scale height, as a share of the air's top.
const float HAZE_HEIGHT = 0.1;
// Line-of-sight steps; spaced closer near the camera, where the air changes fastest.
const int STEPS = 40;
// A line of sight this far below the cube's surface is in the ground.
const float GROUND = 2.0;

// Half as wide as the cube whose places the body's ground is all as far from: the body itself, or for a ball its very middle. (A ball
// is RoundShape.BALL times as big as its cube.)
float cubeWithin() {
    return Eye.w * (1.0 - LevelsAt.w) / (1.0 + 0.2294585 * LevelsAt.w);
}

// How far a point is over the ground; less than nothing in it.
float overGround(vec3 p) {
    float cube = cubeWithin();
    vec3 q = abs(p) - vec3(cube);
    return length(max(q, 0.0)) + min(max(q.x, max(q.y, q.z)), 0.0) - (Eye.w - cube);
}

// Which way is up at a point: away from the nearest point of the cube (over a face, its own up; over an edge, between the two), or of the ball.
vec3 upAt(vec3 p) {
    vec3 q = abs(p) - vec3(cubeWithin());
    vec3 out_ = max(q, 0.0);

    if (dot(out_, out_) > 1.0e-6) {
        return normalize(sign(p) * out_);
    }

    vec3 a = abs(p);
    return a.x >= a.y && a.x >= a.z ? vec3(sign(p.x), 0.0, 0.0) : a.y >= a.z ? vec3(0.0, sign(p.y), 0.0) : vec3(0.0, 0.0, sign(p.z));
}

// The time of day, in ticks from sunrise, where up is this way: the star's angle round the body's axis from
// that place's noon, as SolarTime.dayTicks has it (noon where that is not defined).
float dayTicks(vec3 up) {
    vec3 k = Axis.xyz;
    vec3 u = up - k * dot(up, k), s = Sun.xyz - k * dot(Sun.xyz, k);

    if (dot(u, u) < 1.0e-12 || dot(s, s) < 1.0e-12) {
        return 6000.0;
    }

    float angle = atan(-dot(k, cross(u, s)), dot(u, s));

    // (On a ball, by how high the star stands there: see RoundLight.java.)
    if (LevelsAt.w > 0.0) {
        angle = mix(angle, (angle < 0.0 ? -1.0 : 1.0) * acos(clamp(dot(up, Sun.xyz) / 0.81649658, -1.0, 1.0)), LevelsAt.w);
    }

    return mod(6000.0 + angle / 6.2831853 * 24000.0, 24000.0);
}

// The sky's colors at a time of day, between the two steps either side of it.
void dayColors(float ticks, out vec4 sky, out vec3 horizon, out vec4 glow) {
    float f = ticks / 24000.0 * float(DAY_STEPS);
    int i = int(floor(f)) % DAY_STEPS, j = (i + 1) % DAY_STEPS;
    float w = fract(f);
    sky = mix(DaySky[i], DaySky[j], w);
    horizon = mix(DayHorizon[i].rgb, DayHorizon[j].rgb, w);
    glow = mix(DayGlow[i], DayGlow[j], w);
}

// How thick the air is at a height above the cube (1 at the ground, none at the top).
float airAt(float height) {
    float f = clamp(1.0 - height / Air.x, 0.0, 1.0);
    return f * f;
}

// What a line of sight passes through, from the eye on: the sky's color and the horizon's from its air, each
// bit as lit at its own time of day and dimmed by the air in front of it (their weights add up to how bright
// the sky is there, up to 1); the sunrise glow (its color times its strength, and its strength); how much the
// air hides the stars (by day). x of amounts: the air, y the haze, in their units; z 1 if it ends in the ground.
void alongSight(vec3 eye, vec3 dir, out vec3 sky, out vec3 horizon, out vec4 glow, out float hides, out vec3 amounts) {
    sky = vec3(0.0);
    horizon = vec3(0.0);
    glow = vec4(0.0);
    hides = 0.0;
    amounts = vec3(0.0);
    float r = Eye.w, top = Air.x;

    if (top <= 0.0) {
        return;
    }

    vec3 safe = mix(dir, sign(dir + 1.0e-12) * 1.0e-6, lessThan(abs(dir), vec3(1.0e-6)));
    vec3 t1 = (vec3(-(r + top)) - eye) / safe, t2 = (vec3(r + top) - eye) / safe;
    vec3 near = min(t1, t2), far = max(t1, t2);
    float enter = max(max(max(near.x, near.y), near.z), 0.0), leave = min(min(far.x, far.y), far.z);

    if (LevelsAt.w > 0.0) {
        // (On a ball the air fills one too: where the line is nearest to the middle, and half of what of it is in that.)
        float cube = cubeWithin(), out_ = r - cube + top * LevelsAt.w + 1.7320508 * (cube + top * (1.0 - LevelsAt.w));
        float nearest = -dot(eye, dir), half_ = out_ * out_ - dot(eye + dir * nearest, eye + dir * nearest);

        if (half_ <= 0.0) {
            return;
        }

        enter = max(enter, nearest - sqrt(half_));
        leave = min(leave, nearest + sqrt(half_));
    }

    if (leave <= enter) {
        return;
    }

    // The air straight up from the ground, in blocks of air as thick as at the ground: what 1 unit of air is.
    float unit = top / 3.0, hh = top * HAZE_HEIGHT;
    float air = 0.0, haze = 0.0, before = enter, span = leave - enter, seen = 1.0;

    for (int i = 1; i <= STEPS; i++) {
        float f = float(i) / float(STEPS);
        float t = enter + span * f * f;
        vec3 p = eye + dir * (0.5 * (before + t));
        float over = overGround(p), height = max(over, 0.0), ds = t - before;
        bool ground = over < -GROUND;
        float thick = ground ? 1.0e9 : airAt(height) * ds / unit;
        before = t;

        if (thick <= 0.0) {
            continue;
        }

        // How much of what is left to see this bit takes up (in the ground, all of it).
        float next = seen * exp(-Air.y * thick), w = seen - next;
        seen = next;
        air += ground ? 0.0 : thick;
        haze += ground ? 0.0 : exp(-height / hh) * ds / hh;
        vec4 daySky, dayGlow;
        vec3 dayHorizon;
        dayColors(dayTicks(upAt(p)), daySky, dayHorizon, dayGlow);
        sky += w * daySky.rgb;
        horizon += w * dayHorizon;
        glow += w * dayGlow.a * vec4(dayGlow.rgb, 1.0);
        hides += w * (1.0 - daySky.a);

        if (ground) {
            amounts = vec3(air, haze, 1.0);
            return;
        }
    }

    amounts = vec3(air, haze, 0.0);
}

// A star's color by its surface temperature in kelvin (a blackbody's, softened as the eye sees faint stars).
vec3 starColor(float kelvin) {
    float x = kelvin / 100.0;
    vec3 c;
    c.r = x <= 66.0 ? 1.0 : clamp(1.292936 * pow(x - 60.0, -0.1332047), 0.0, 1.0);
    c.g = x <= 66.0 ? clamp(0.3900816 * log(x) - 0.6318414, 0.0, 1.0) : clamp(1.1298909 * pow(x - 60.0, -0.0755148), 0.0, 1.0);
    c.b = x >= 66.0 ? 1.0 : x <= 19.0 ? 0.0 : clamp(0.5432068 * log(x - 10.0) - 1.1962541, 0.0, 1.0);
    return mix(vec3(1.0), c, 0.65);
}

// The direction to a place on a face of the cube round the camera (each of uv -1 to 1), as GalaxySky.face has them.
vec3 faceDirection(int face, vec2 uv) {
    if (face < 2) {
        return vec3(face == 0 ? 1.0 : -1.0, uv.x, uv.y);
    } else if (face < 4) {
        return vec3(uv.x, face == 2 ? 1.0 : -1.0, uv.y);
    }

    return vec3(uv.x, uv.y, face == 4 ? 1.0 : -1.0);
}

// Where on a face a direction is; along: how far it goes along the face's own way (not on it, if not above 0).
vec2 onFace(int face, vec3 v, out float along) {
    if (face < 2) {
        along = face == 0 ? v.x : -v.x;
        return v.yz / max(along, 1.0e-20);
    } else if (face < 4) {
        along = face == 2 ? v.y : -v.y;
        return v.xz / max(along, 1.0e-20);
    }

    along = face == 4 ? v.z : -v.z;
    return v.xy / max(along, 1.0e-20);
}

// The galaxy's stars along a direction in its axes; px is how wide a pixel is there, in radians.
vec3 galaxyStars(vec3 dir, float px) {
    vec3 a = abs(dir);
    vec2 uv;
    int face;

    if (a.x >= a.y && a.x >= a.z) {
        uv = dir.yz / a.x;
        face = dir.x > 0.0 ? 0 : 1;
    } else if (a.y >= a.z) {
        uv = dir.xz / a.y;
        face = dir.y > 0.0 ? 2 : 3;
    } else {
        uv = dir.xy / a.z;
        face = dir.z > 0.0 ? 4 : 5;
    }

    vec2 g = (uv * 0.5 + 0.5) * CELLS;
    vec2 cell = min(floor(g), vec2(CELLS - 1.0));
    // A pixel in cells (a face's grid is finer in angle away from its middle).
    float pixel = max(px * 0.5 * CELLS * (1.0 + dot(uv, uv)), 1.0e-5);
    vec3 light = vec3(0.0);

    // This cell and those round it (a star's light reaches at most a cell from it).
    for (int i = 0; i < 9; i++) {
        vec2 c = cell + vec2(float(i % 3 - 1), float(i / 3 - 1));

        if (c.x < 0.0 || c.y < 0.0 || c.x >= CELLS || c.y >= CELLS) {
            continue;
        }

        for (int k = 0; k < SLOTS; k++) {
            ivec2 texel = ivec2((int(c.x) * SLOTS + k) * 2, face * int(CELLS) + int(c.y));
            vec4 star = texelFetch(StarCells, texel, 0);

            if (star.b <= 0.0) {
                break;
            }

            vec2 at = c + (floor(star.rg * 255.0 + 0.5) + 0.5) / 256.0;
            // Moved by how far the camera has come since: the nearer, the more.
            vec4 depth = texelFetch(StarCells, texel + ivec2(1, 0), 0);
            float parsecs = exp(mix(log(1.0e-3), log(1.0e6), (floor(depth.r * 255.0 + 0.5) * 256.0 + floor(depth.g * 255.0 + 0.5)) / 65535.0));
            vec3 now = normalize(faceDirection(face, at / CELLS * 2.0 - 1.0)) * parsecs - StarShift.xyz;
            float along;
            vec2 nowOnFace = onFace(face, now, along);

            if (along <= 0.0) {
                continue;
            }

            at = (nowOnFace * 0.5 + 0.5) * CELLS;
            // How far from the star, and its size, in pixels: the brighter, the bigger.
            float d = length(g - at) / pixel;
            float size = min(0.7 + 0.8 * star.b * star.b, 0.3 / pixel);
            float kelvin = exp(mix(log(2500.0), log(40000.0), star.a));
            light += starColor(kelvin) * (1.6 * star.b * star.b) * exp(-0.5 * d * d / (size * size));
        }
    }

    // The nearest, where they are now.
    for (int i = 0; i < NEAR_STARS; i++) {
        vec4 star = NearStars[i];

        if (star.w <= 0.0) {
            continue;
        }

        vec3 now = star.xyz - StarShift.xyz;
        float far = length(now);

        if (far <= 0.0) {
            continue;
        }

        vec3 way = now / far;
        float c = dot(way, dir);

        if (c <= 0.0) {
            continue;
        }

        float d = length(cross(way, dir)) / max(px, 1.0e-7);
        float size = 0.7 + 0.8 * star.w * star.w;

        if (d > 6.0 * size) {
            continue;
        }

        float kelvin = exp(mix(log(2500.0), log(40000.0), NearHeat[i >> 2][i & 3]));
        light += starColor(kelvin) * (1.6 * star.w * star.w) * exp(-0.5 * d * d / (size * size));
    }

    return light;
}

// The Milky Way's light along a direction in the galaxy's axes (its fainter reaches lifted a little, as the eye sees them).
vec3 milkyWay(vec3 dir) {
    vec3 c = texture(MilkyWay, vec2(fract(atan(dir.z, dir.x) / 6.2831853), dir.y * 0.5 + 0.5)).rgb;
    return pow(c, vec3(1.5)) * MILKY_WAY;
}

// The galaxy's faint stars (GalaxySky.fieldStars, 2026-12-20): too many for the catalog, drawn from a hash of where they are
// in the sky, on a grid of cells on the faces of a cube in the galaxy's axes, each cell holding one with a chance by how
// thick the galaxy's stars are where the camera is (StarShift.w) and thicker toward the Milky Way's band. Mostly faint,
// a few brighter; mostly cool and reddish, a few white and blue, as the stars round a real one are.
const float FIELD_CELLS = 384.0;
// The chance a cell holds one round home, away from the band; how much more along the band's brightest.
const float FIELD_CHANCE = 0.008, FIELD_BAND = 3.0;

vec4 fieldHash(uvec3 v) {
    v = v * 1664525u + 1013904223u;
    v.x += v.y * v.z;
    v.y += v.z * v.x;
    v.z += v.x * v.y;
    v ^= v >> 16u;
    v.x += v.y * v.z;
    v.y += v.z * v.x;
    v.z += v.x * v.y;
    return vec4(v, v.x ^ v.z) * (1.0 / 4294967296.0);
}

vec3 fieldStars(vec3 dir, float px) {
    float thick = StarShift.w;

    if (thick <= 0.0) {
        return vec3(0.0);
    }

    vec3 a = abs(dir);
    vec2 uv;
    uint face;

    if (a.x >= a.y && a.x >= a.z) {
        uv = dir.yz / a.x;
        face = dir.x > 0.0 ? 0u : 1u;
    } else if (a.y >= a.z) {
        uv = dir.xz / a.y;
        face = dir.y > 0.0 ? 2u : 3u;
    } else {
        uv = dir.xy / a.z;
        face = dir.z > 0.0 ? 4u : 5u;
    }

    vec2 g = (uv * 0.5 + 0.5) * FIELD_CELLS;
    vec2 cell = min(floor(g), vec2(FIELD_CELLS - 1.0));
    float pixel = max(px * 0.5 * FIELD_CELLS * (1.0 + dot(uv, uv)), 1.0e-5);
    float band = dot(milkyWay(dir), vec3(1.0 / 3.0)) / MILKY_WAY;
    float chance = min(0.5, FIELD_CHANCE * thick * (1.0 + FIELD_BAND * sqrt(clamp(band, 0.0, 1.0))));
    vec3 light = vec3(0.0);

    for (int i = 0; i < 9; i++) {
        vec2 c = cell + vec2(float(i % 3 - 1), float(i / 3 - 1));

        if (c.x < 0.0 || c.y < 0.0 || c.x >= FIELD_CELLS || c.y >= FIELD_CELLS) {
            continue;
        }

        vec4 h = fieldHash(uvec3(uint(c.x), uint(c.y), face + 7u));

        if (h.x >= chance) {
            continue;
        }

        vec2 at = c + 0.15 + 0.7 * h.yz;
        float d = length(g - at) / pixel;

        if (d > 4.0) {
            continue;
        }

        float bright = 0.16 + 0.39 * h.w * h.w * h.w;
        float heat = fract(h.w * 97.31 + h.y * 13.7);
        float kelvin = heat < 0.7 ? mix(3000.0, 5200.0, heat / 0.7) : heat < 0.95 ? mix(5200.0, 8000.0, (heat - 0.7) / 0.25) : mix(8000.0, 20000.0, (heat - 0.95) / 0.05);
        light += starColor(kelvin) * (1.6 * bright * bright) * exp(-0.5 * d * d / 0.49);
    }

    return light;
}

// The direction in the camera's map axes for a point on the screen (texture coordinates 0 to 1).
vec3 mapDirection(vec2 screen) {
    vec4 onRay = ScreenToMap * vec4(screen * 2.0 - 1.0, 0.5, 1.0);
    return normalize(onRay.xyz / onRay.w);
}


// The air along a direction in the camera's map axes: its color; in w, how bright it makes the sky (0 in space, up to
// Air.z). through: how much of what is behind it (the stars) is seen through it, none where it ends in the ground;
// below: how far below the camera's horizon the direction is (0 to 1, past 3 degrees down).
vec4 airColor(vec3 mapDir, out float through, out float below) {
    vec3 dir = normalize(mat3(MapToBody) * mapDir);
    vec3 eye = Eye.xyz;
    vec3 sky, horizon, amounts;
    vec4 glow;
    float hides;
    alongSight(eye, dir, sky, horizon, glow, hides, amounts);
    vec3 up = upAt(eye);
    float elevation = dot(dir, up);
    below = smoothstep(0.02, -0.05, elevation);
    float clear = Air.z;
    float haze = amounts.z > 0.5 ? 1.0 : 1.0 - exp(-max(amounts.y - 1.0, 0.0) * 0.45);
    vec3 color = clear * mix(sky, horizon, haze);
    // How bright the air makes the sky, as a share of its brightest: the weights of its bits, which add up to 1
    // where it is thick (the ground's sky) or ends in the ground.
    float bright = clear * (amounts.z > 0.5 ? 1.0 : 1.0 - exp(-Air.y * amounts.x));

    // The glow round where the star rises or sets, low in the sky on its side, from the air where it is
    // rising or setting.
    vec3 sun = Sun.xyz;
    vec3 flat_ = dir - up * elevation, sunFlat = sun - up * dot(sun, up);

    if (glow.a > 1.0e-5 && bright > 1.0e-5 && dot(flat_, flat_) > 1.0e-8 && dot(sunFlat, sunFlat) > 1.0e-8) {
        float toward = max(dot(normalize(flat_), normalize(sunFlat)), 0.0);
        float low = exp(-abs(elevation) * 4.0);
        float strength = glow.a / max(bright / max(clear, 1.0e-5), 1.0e-5);
        color = mix(color, glow.rgb / glow.a * bright, clamp(strength * toward * toward * toward * low, 0.0, 1.0));
    }

    // The stars, as bright as the night (or space) makes them where the air is, fewer through more air.
    through = (1.0 - clear * hides) * exp(-0.5 * amounts.x) * (amounts.z > 0.5 ? 0.0 : 1.0);
    return vec4(color, bright);
}

// The sky along a direction in the camera's map axes: its color, the stars and the Milky Way included; in w,
// how bright the air makes it, and in the second, how far below the camera's horizon it is (see airColor).
// px: how wide a pixel is there, in radians (for the stars' size).
vec4 skyColor(vec3 mapDir, float px, out float below) {
    float through;
    vec4 air = airColor(mapDir, through, below);
    vec3 galactic = normalize(mat3(MapToGalaxy) * mapDir);
    return vec4(air.rgb + (galaxyStars(galactic, px) + fieldStars(galactic, px) + milkyWay(galactic)) * through, air.w);
}
