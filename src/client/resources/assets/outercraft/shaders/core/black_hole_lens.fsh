#version 330
#extension GL_ARB_separate_shader_objects : require

// The black hole's bending of light (see BlackHoleLens.java), over the whole finished picture, exactly as a
// Schwarzschild black hole bends it (asked for on 2026-12-16). Lengths in its mass, M (its horizon at 2), 3 blocks.
//  - Where light seen at an angle theta from it came from, far off, is looked up in a table worked out exactly for
//    how far off the camera is (LightBending.java): its shadow as big as it is, the ring of light from straight behind
//    it where it is, and near the shadow light gone round it once and more (its photon rings).
//  - What is not far behind it is bent less, by how far behind it it is (from the picture's depths): bent by the
//    share D_LS / D_S of the bending, so that nothing jumps where the floor or an island passes its distance.
//  - Its disk is followed exactly, ray by ray, in the plane of the camera, it and the ray (u'' + u = 3u²): where it is
//    seen, its far side bent up over and under the shadow, its thin images within, its gas's speed shifting its light
//    (brighter and bluer coming toward the camera), and its pull reddening it.
// Anything nearer than it is left as it is.
//  - Near it and within its horizon (2026-12-17) the camera is taken to be falling in (LightBending.falling): its view
//    goes on through the horizon, the dark round the middle growing and the universe behind shrinking; and within,
//    its singularity is drawn, seen only from there.
layout(std140) uniform LensInfo {
    // From the camera (world axes, the camera at the origin) to the screen, and back.
    mat4 ViewProj;
    mat4 ScreenToWorld;
    // xyz: the way to the black hole from the camera; w: how far it is in the world (blocks).
    vec4 Hole;
    // x: its shadow's radius (radians); y: the table's span past it (radians); z: how far round it it is drawn
    // (radians); w: how strongly (0 to 1, fading out far off).
    vec4 Lens;
    // x: how far off the camera is (M); y: a pixel's size (radians); z: time (ticks); w: how strongly its gas's
    // speed and its pull shift and brighten its light (1 as they really do).
    vec4 Camera;
    // The disk's axes in it (xyz, the camera's map's axes), and its inner and outer radii (w, M).
    vec4 DiskE1;
    vec4 DiskE2;
    // Not read since 2026-12-19 (what is here stands in, see seen): below, level, above (rgb); Above.w how far
    // round the black hole its disk can be seen (radians); Below.w how fast the camera is falling in (a share of
    // light's speed, as someone keeping still sees it; within the horizon, the rain frame's sqrt(2/r)).
    vec4 Below;
    vec4 Level;
    vec4 Above;
    // Where light came from (radians), 512 entries, four to each (see LightBending.table).
    vec4 Table[128];
};

uniform sampler2D Sampler0;
uniform sampler2D Sampler1;

layout(location = 0) in vec2 texCoord0;

layout(location = 0) out vec4 fragColor;

const int ENTRIES = 512;
const float SPACING = 16.0;
const float FAR = 1.0e30;

float entry(int i) {
    return Table[i >> 2][i & 3];
}

float entryAngle(int i) {
    return Lens.x + Lens.y * exp(SPACING * (float(i) / float(ENTRIES - 1) - 1.0));
}

// Where light seen theta from the black hole came from, far off, and how fast that changes with theta. False within
// the table's first entry, at the shadow's very edge, where light has gone round it many times.
bool cameFrom(float theta, out float beta, out float slope) {
    beta = 0.0;
    slope = 0.0;
    float x = (theta - Lens.x) / Lens.y;

    if (x <= 0.0) {
        return false;
    }

    float at = (1.0 + log(x) / SPACING) * float(ENTRIES - 1);

    if (at < 0.0) {
        return false;
    }

    at = min(at, float(ENTRIES - 1) - 0.001);
    int i = int(floor(at));
    float b0 = entry(i), b1 = entry(i + 1);
    beta = mix(b0, b1, at - float(i));
    slope = (b1 - b0) / max(entryAngle(i + 1) - entryAngle(i), 1.0e-9);
    return true;
}

// How far off (blocks) what the picture shows at uv is; far for the sky.
float distanceAt(vec2 uv) {
    // The game's depth runs from 1 near to 0 far off.
    float depth = texture(Sampler1, uv).r;

    if (depth <= 1.0e-7) {
        return FAR;
    }

    vec4 p = ScreenToWorld * vec4(uv * 2.0 - 1.0, depth, 1.0);
    return abs(p.w) < 1.0e-12 ? FAR : length(p.xyz / p.w);
}

bool onScreen(vec3 dir, out vec2 uv) {
    uv = vec2(0.0);
    vec4 clip = ViewProj * vec4(dir * 64.0, 1.0);

    if (clip.w <= 1.0e-4) {
        return false;
    }

    uv = clip.xy / clip.w * 0.5 + 0.5;
    return uv.x >= 0.0 && uv.x <= 1.0 && uv.y >= 0.0 && uv.y <= 1.0;
}

// Light from all round it at once (where a sweep of the view narrower than a pixel is drawn, by the shadow's edge):
// the picture's average, so that it is as bright as what is round it, whatever the sky or haze there (2026-12-19).
vec3 ringAverage() {
    vec3 sum = vec3(0.0);

    for (int i = 0; i < 4; i++) {
        for (int j = 0; j < 4; j++) {
            sum += texture(Sampler0, vec2(0.125 + 0.25 * float(i), 0.125 + 0.25 * float(j))).rgb;
        }
    }

    return sum / 16.0;
}

vec3 toward(vec3 across, float beta) {
    return Hole.xyz * cos(beta) + across * sin(beta);
}

// What is seen beta from it the way of across, where here shows something behind it. Where that is not in the picture,
// what is here stands in for it (2026-12-19; it was a dark stand-in, which drew a shadow over the sky along the
// picture's edge and the edge of the picture itself, bent, round the view): bending moves light about but leaves how
// bright the sky is as it was, and the sky round it is much the same. From the picture's edge nearest it, fading into
// what is here farther off. And where the picture shows something nearer than it that way, an island in front of it,
// what is behind that is not in the picture: what is as far from it round about stands in for it (2026-12-20; until
// then what is here, unbent, which cut the island's bent outline into its ring, "a shadow like thing... an outline
// look"), its glow and the sky round it being much the same all round it. Turned round it a little way at a time, the
// nearest not hidden; what is here only if all are.
vec3 seen(vec3 across, float beta, vec3 here) {
    vec3 side = cross(Hole.xyz, across);

    for (int k = 0; k < 9; k++) {
        float turn = float((k + 1) / 2) * 0.45 * ((k & 1) == 1 ? 1.0 : -1.0);
        vec4 clip = ViewProj * vec4(toward(across * cos(turn) + side * sin(turn), beta) * 64.0, 1.0);

        if (clip.w <= 1.0e-4) {
            continue;
        }

        vec2 uv = clip.xy / clip.w * 0.5 + 0.5;
        vec2 outside = max(-uv, uv - 1.0);
        vec2 at = clamp(uv, vec2(0.001), vec2(0.999));

        if (distanceAt(at) < Hole.w * 0.999) {
            continue;
        }

        return mix(texture(Sampler0, at).rgb, here, smoothstep(0.0, 0.25, max(outside.x, outside.y)));
    }

    return here;
}

// The disk's color at a temperature (1 its hottest as it is, white).
vec3 heat(float t) {
    vec3 red = vec3(0.85, 0.16, 0.03), orange = vec3(1.0, 0.42, 0.08), white = vec3(1.0, 0.95, 0.85), blue = vec3(0.72, 0.84, 1.0);

    if (t < 0.5) {
        return mix(red, orange, smoothstep(0.15, 0.5, t));
    }

    return t < 1.0 ? mix(orange, white, (t - 0.5) / 0.5) : mix(white, blue, smoothstep(1.0, 1.8, t));
}

// The disk's light reaching the camera from where a ray crosses it, phi round from the camera in the ray's plane
// (ex toward the camera, ey across), r from the black hole; b is the ray's impact parameter; cam, how much the camera
// sees light shifted, against someone keeping still far off (by its place and its fall).
vec3 diskLight(vec3 ex, vec3 ey, float phi, float r, float b, float cam) {
    vec3 outward = cos(phi) * ex + sin(phi) * ey;
    vec3 p = outward * r;
    float s = (r - DiskE1.w) / (DiskE2.w - DiskE1.w);
    float around = atan(dot(p, DiskE2.xyz), dot(p, DiskE1.xyz));
    // Faster within: the streaks wind round as they go.
    float swirl = sin(6.0 * around + 9.0 * s - Camera.z * 0.08 * pow(DiskE1.w / r, 1.5));
    float bright = pow(1.0 - s, 1.3) * (0.78 + 0.22 * swirl);
    // Its gas goes round as fast as a circular orbit there, as someone keeping still there sees it; the light leaves
    // it heading for the camera, across as much as its impact parameter has it there.
    vec3 spin = normalize(cross(DiskE1.xyz, DiskE2.xyz));
    vec3 moving = normalize(cross(spin, outward));
    float v = min(0.95, sqrt(1.0 / (r - 2.0)));
    float still = sqrt(1.0 - 2.0 / r);
    vec3 heading = sin(phi) * ex - cos(phi) * ey;
    float along = v * (b * still / r) * dot(moving, heading);
    // Its frequency as seen here, against as sent: the gas's speed, then its pull, then the camera's own place and fall.
    float shift = pow(sqrt(1.0 - v * v) / (1.0 - along) * still * cam, Camera.w);
    float t = (1.15 - 0.65 * min(1.0, s * 1.3)) * shift;
    return heat(t) * bright * pow(shift, 4.0);
}

// Follows a ray from the camera, seen theta from the black hole the way of across, until it falls in or gets away:
// the disk's light from where it crosses it (up to three times).
vec3 followThroughTheDisk(vec3 across, float theta) {
    float r0 = Camera.x, u0 = 1.0 / r0, fall = Below.w, b, cam, inward;

    if (r0 <= 2.0) {
        // Within the horizon, falling: nothing comes from nearer the middle; what is seen came in from out there.
        float toward = 1.0 - fall * cos(theta);

        if (toward <= 0.0) {
            return vec3(0.0);
        }

        b = r0 * sin(theta) / toward;
        cam = 1.0 / toward;
        inward = -1.0;
    } else {
        // Seen falling at fall, as someone keeping still there would see it (aberration), and shifted by it.
        float ct = cos(theta), cs = clamp((ct - fall) / (1.0 - fall * ct), -1.0, 1.0);
        b = r0 * sqrt(max(1.0 - cs * cs, 0.0)) / sqrt(1.0 - 2.0 * u0);
        cam = 1.0 / (sqrt((1.0 - 2.0 * u0) / max(1.0 - fall * fall, 1.0e-6)) * (1.0 - fall * ct));
        inward = cs > 0.0 ? 1.0 : -1.0;
    }

    b = max(b, 1.0e-4);
    float u = u0, w = inward * sqrt(max(1.0 / (b * b) - u0 * u0 + 2.0 * u0 * u0 * u0, 0.0));
    vec3 ex = -Hole.xyz, ey = across, spin = cross(DiskE1.xyz, DiskE2.xyz);
    // Which side of the disk's plane the ray is on goes as cos(phi) ex + sin(phi) ey, whatever its distance.
    float a = dot(ex, spin), c = dot(ey, spin);
    float past = 1.0 / (DiskE2.w * 1.05), phi = 0.0, side = a;
    const float STEP = 0.08;
    vec3 light = vec3(0.0);
    int crossed = 0;
    // cos and sin of phi + STEP, turned on by STEP each step rather than worked out afresh (two fewer sines a step,
    // up to 220 a pixel: the performance pass, 2026-12-19).
    float turnC = cos(STEP), turnS = sin(STEP), nextC = turnC, nextS = turnS;

    for (int k = 0; k < 110; k++) {
        float k1u = w, k1w = 3.0 * u * u - u;
        float u2 = u + 0.5 * STEP * k1u, w2 = w + 0.5 * STEP * k1w;
        float k2u = w2, k2w = 3.0 * u2 * u2 - u2;
        float u3 = u + 0.5 * STEP * k2u, w3 = w + 0.5 * STEP * k2w;
        float k3u = w3, k3w = 3.0 * u3 * u3 - u3;
        float u4 = u + STEP * k3u, w4 = w + STEP * k3w;
        float k4u = w4, k4w = 3.0 * u4 * u4 - u4;
        float next = u + STEP / 6.0 * (k1u + 2.0 * k2u + 2.0 * k3u + k4u);
        w += STEP / 6.0 * (k1w + 2.0 * k2w + 2.0 * k3w + k4w);
        float nextSide = a * nextC + c * nextS;

        if (side * nextSide < 0.0 && crossed < 3) {
            float t = side / (side - nextSide), at = mix(u, next, t);

            if (at > 0.0) {
                float r = 1.0 / at;

                if (r >= DiskE1.w && r <= DiskE2.w) {
                    light += diskLight(ex, ey, phi + STEP * t, r, b, cam);
                    crossed++;
                }
            }
        }

        u = next;
        phi += STEP;
        side = nextSide;
        float stepped = nextC * turnC - nextS * turnS;
        nextS = nextS * turnC + nextC * turnS;
        nextC = stepped;

        // Fallen in; or away, past the disk and heading out.
        if (u >= max(0.5, u0 + 1.0e-4) || u <= 0.0 || w < 0.0 && u < past) {
            break;
        }
    }

    return light;
}

// Its singularity, seen only from within its horizon (asked for on 2026-12-17: "a cool looking singularity at the
// center of the black hole that you can only see after passing the event horizon"; a twisting tesseract, asked for the
// same day): no light could come from it (none comes from nearer the middle than one is), so this is drawn as it is
// imagined: a tesseract (a four-dimensional cube) turning through its fourth dimension, so that its inner cube swells
// out through its faces and its outer one shrinks in, its edges glowing, round a small white-hot point; growing as one
// falls to it.

// (a, b) turned by angle.
vec2 turned(float a, float b, float angle) {
    float c = cos(angle), s = sin(angle);
    return vec2(a * c - b * s, a * s + b * c);
}

// A tesseract's corner (each axis -1 or 1), turned at time t (ticks): three ways through its fourth dimension, and two
// slower ways as a cube turns.
vec4 tesseractTurned(vec4 v, float t) {
    v.xw = turned(v.x, v.w, t * 0.031);
    v.yw = turned(v.y, v.w, t * 0.019);
    v.zw = turned(v.z, v.w, t * 0.011);
    v.xz = turned(v.x, v.z, t * 0.007);
    v.yz = turned(v.y, v.z, t * 0.004);
    return v;
}

vec3 singularity(vec3 across, float theta) {
    float r = Camera.x, time = Camera.z;
    // Its size in the view: a speck just past the horizon, a good part of it near the end.
    float a = 0.05 + 0.3 * pow(1.0 - r / 2.0, 2.0);
    float x = theta / a;
    vec3 spin = normalize(cross(DiskE1.xyz, DiskE2.xyz));
    vec3 e1 = normalize(DiskE1.xyz - Hole.xyz * dot(DiskE1.xyz, Hole.xyz) + spin * 1.0e-3);
    vec3 e2 = cross(Hole.xyz, e1);
    // Where this is in the view, in its size's measure.
    vec2 at = x * vec2(dot(across, e1), dot(across, e2));

    // Its 16 corners, turned and seen in perspective: four dimensions down to three, three down to two.
    vec2 corner[16];
    float near[16];
    float hue[16];

    for (int i = 0; i < 16; i++) {
        vec4 v = tesseractTurned(vec4((i & 1) == 0 ? -1.0 : 1.0, (i & 2) == 0 ? -1.0 : 1.0, (i & 4) == 0 ? -1.0 : 1.0, (i & 8) == 0 ? -1.0 : 1.0), time);
        vec3 q = v.xyz * (2.0 / (3.0 - v.w));
        corner[i] = q.xy * (5.0 / (5.0 - q.z)) * 0.95;
        // Nearer in the fourth dimension and in the third, brighter.
        near[i] = (3.0 / (3.0 - v.w)) * (5.0 / (5.0 - q.z));
        hue[i] = v.w;
    }

    // Line width: a little wider than a pixel, at the least.
    float width = max(0.035, 1.3 * Camera.y / a);
    vec3 light = vec3(0.0);

    // Its 32 edges: each corner to each one differing by one axis.
    for (int i = 0; i < 16; i++) {
        for (int k = 0; k < 4; k++) {
            int j = i | (1 << k);

            if (j == i) {
                continue;
            }

            vec2 p = corner[i], q = corner[j], pq = q - p;
            float along = clamp(dot(at - p, pq) / max(dot(pq, pq), 1.0e-6), 0.0, 1.0);
            float d = length(at - p - pq * along);
            float bright = 0.45 * mix(near[i], near[j], along);
            float w4 = mix(hue[i], hue[j], along);
            // Gold where it is near in the fourth dimension, violet-blue where it is far, shimmering along it.
            vec3 color = mix(vec3(0.45, 0.55, 1.0), vec3(1.0, 0.72, 0.35), smoothstep(-1.6, 1.6, w4));
            color *= 0.85 + 0.15 * sin(along * 12.0 - time * 0.2 + float(k) * 1.7);
            light += color * bright * (1.1 * exp(-pow(d / width, 2.0)) + 0.12 * exp(-d / (5.0 * width)));
        }

        // Its corners, bright points.
        float dc = length(at - corner[i]);
        light += vec3(1.0, 0.95, 0.9) * near[i] * 0.8 * exp(-pow(dc / (1.8 * width), 2.0));
    }

    // At its middle, the point itself, and a faint violet haze through it all.
    float pulse = 1.0 + 0.18 * sin(time * 0.31) + 0.07 * sin(time * 1.7);
    vec3 core = vec3(1.0, 0.97, 0.92) * 3.0 * exp(-pow(x / 0.12, 2.0)) * pulse;
    vec3 haze = vec3(0.55, 0.3, 1.0) * 0.35 * exp(-x / 1.5) + vec3(0.2, 0.4, 1.0) * 0.12 * exp(-x / 5.0);
    return light + core + haze;
}

void main() {
    vec4 original = texture(Sampler0, texCoord0);

    if (distanceAt(texCoord0) < Hole.w * 0.999) {
        fragColor = original;
        return;
    }

    vec4 far = ScreenToWorld * vec4(texCoord0 * 2.0 - 1.0, 0.5, 1.0);
    vec3 dir = normalize(far.xyz / far.w);
    float c = clamp(dot(dir, Hole.xyz), -1.0, 1.0);
    float theta = acos(c);

    if (theta >= Lens.z) {
        fragColor = original;
        return;
    }

    // Within the horizon, its singularity (fading in just past it).
    float within = clamp((2.0 - Camera.x) / 0.1, 0.0, 1.0);

    if (theta < 1.0e-4) {
        fragColor = vec4(original.rgb * (1.0 - Lens.w) + (1.0 - exp(-vec3(6.0))) * within, 1.0);
        return;
    }

    vec3 across = normalize(dir - Hole.xyz * c);
    vec3 disk = theta < Above.w ? followThroughTheDisk(across, theta) : vec3(0.0);
    vec3 behind;

    if (theta <= Lens.x) {
        behind = original.rgb * (1.0 - Lens.w);

        if (within > 0.0) {
            behind += (1.0 - exp(-singularity(across, theta))) * within;
        }
    } else {
        float beta, slope;

        if (!cameFrom(theta, beta, slope)) {
            behind = mix(original.rgb, ringAverage(), Lens.w);
        } else {
            // Faded out toward the edge of what is drawn (unless that is all round), so that there is no seam there.
            float window = Lens.z > 3.1 ? 1.0 : 1.0 - smoothstep(0.55 * Lens.z, Lens.z, theta);
            float bent = (theta - beta) * Lens.w * window;
            float source = theta - bent;

            // Bent less the less far behind it what is seen is: found by looking where it would be, twice over. (What is
            // nearer than it there, an island in front, hides what is behind it: taken as far off, bent fully, and stood
            // in for by what is round it, see seen. Taken as it is, it left these unbent: its outline, 2026-12-20.)
            for (int i = 0; i < 2; i++) {
                vec2 uv;
                float d = onScreen(toward(across, source), uv) ? distanceAt(uv) : FAR;
                d = d < Hole.w * 0.999 ? FAR : d;
                float share = d >= FAR ? 1.0 : max(0.0, d - Hole.w) / d;
                source = theta - share * bent;
            }

            // Where light comes from a sweep of the view narrower than a pixel (the photon rings), its average (only
            // looked up there: sixteen samples of the picture).
            float ring = clamp((abs(slope) * Camera.y - 1.0) / 3.0, 0.0, 1.0) * Lens.w;
            behind = seen(across, source, original.rgb);

            if (ring > 0.0) {
                behind = mix(behind, ringAverage(), ring);
            }
        }
    }

    fragColor = vec4(behind + (1.0 - exp(-1.4 * disk)) * Lens.w, 1.0);
}
