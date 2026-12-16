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
    // What stands in where light comes from somewhere not in the picture: below, level, above (rgb); Above.w how far
    // round the black hole its disk can be seen (radians).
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

// What stands in for what is that way, where it is not in the picture.
vec3 standIn(vec3 dir) {
    return dir.y < 0.0 ? mix(Level.rgb, Below.rgb, smoothstep(0.0, 0.5, -dir.y)) : mix(Level.rgb, Above.rgb, smoothstep(0.0, 0.5, dir.y));
}

vec3 ringAverage() {
    return (Below.rgb + Level.rgb + Above.rgb) / 3.0;
}

vec3 seen(vec3 dir) {
    vec2 uv;

    if (!onScreen(dir, uv)) {
        return standIn(dir);
    }

    vec2 edge = min(uv, 1.0 - uv);
    return mix(standIn(dir), texture(Sampler0, uv).rgb, smoothstep(0.0, 0.02, min(edge.x, edge.y)));
}

vec3 toward(vec3 across, float beta) {
    return Hole.xyz * cos(beta) + across * sin(beta);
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
// (ex toward the camera, ey across), r from the black hole; b is the ray's impact parameter.
vec3 diskLight(vec3 ex, vec3 ey, float phi, float r, float b) {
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
    float still = sqrt(1.0 - 2.0 / r), stillHere = sqrt(1.0 - 2.0 / Camera.x);
    vec3 heading = sin(phi) * ex - cos(phi) * ey;
    float along = v * (b * still / r) * dot(moving, heading);
    // Its frequency as seen here, against as sent: the gas's speed, then its pull, less the camera's own place in it.
    float shift = pow(sqrt(1.0 - v * v) / (1.0 - along) * still / stillHere, Camera.w);
    float t = (1.15 - 0.65 * min(1.0, s * 1.3)) * shift;
    return heat(t) * bright * pow(shift, 4.0);
}

// Follows a ray from the camera, seen theta from the black hole the way of across, until it falls in or gets away:
// the disk's light from where it crosses it (up to three times).
vec3 followThroughTheDisk(vec3 across, float theta) {
    float r0 = Camera.x, u0 = 1.0 / r0;
    float b = r0 * sin(theta) / sqrt(1.0 - 2.0 * u0);
    float u = u0, w = (theta < 1.5707963 ? 1.0 : -1.0) * sqrt(max(1.0 / (b * b) - u0 * u0 + 2.0 * u0 * u0 * u0, 0.0));
    vec3 ex = -Hole.xyz, ey = across, spin = cross(DiskE1.xyz, DiskE2.xyz);
    // Which side of the disk's plane the ray is on goes as cos(phi) ex + sin(phi) ey, whatever its distance.
    float a = dot(ex, spin), c = dot(ey, spin);
    float past = 1.0 / (DiskE2.w * 1.05), phi = 0.0, side = a;
    const float STEP = 0.08;
    vec3 light = vec3(0.0);
    int crossed = 0;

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
        float nextSide = a * cos(phi + STEP) + c * sin(phi + STEP);

        if (side * nextSide < 0.0 && crossed < 3) {
            float t = side / (side - nextSide), at = mix(u, next, t);

            if (at > 0.0) {
                float r = 1.0 / at;

                if (r >= DiskE1.w && r <= DiskE2.w) {
                    light += diskLight(ex, ey, phi + STEP * t, r, b);
                    crossed++;
                }
            }
        }

        u = next;
        phi += STEP;
        side = nextSide;

        // Fallen in; or away, past the disk and heading out.
        if (u >= 0.5 || u <= 0.0 || w < 0.0 && u < past) {
            break;
        }
    }

    return light;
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

    if (theta < 1.0e-4) {
        fragColor = vec4(original.rgb * (1.0 - Lens.w), 1.0);
        return;
    }

    vec3 across = normalize(dir - Hole.xyz * c);
    vec3 disk = theta < Above.w ? followThroughTheDisk(across, theta) : vec3(0.0);
    vec3 behind;

    if (theta <= Lens.x) {
        behind = original.rgb * (1.0 - Lens.w);
    } else {
        float beta, slope;

        if (!cameFrom(theta, beta, slope)) {
            behind = mix(original.rgb, ringAverage(), Lens.w);
        } else {
            // Faded out toward the edge of what is drawn (unless that is all round), so that there is no seam there.
            float window = Lens.z > 3.1 ? 1.0 : 1.0 - smoothstep(0.55 * Lens.z, Lens.z, theta);
            float bent = (theta - beta) * Lens.w * window;
            float source = theta - bent;

            // Bent less the less far behind it what is seen is: found by looking where it would be, twice over.
            for (int i = 0; i < 2; i++) {
                vec2 uv;
                float d = onScreen(toward(across, source), uv) ? distanceAt(uv) : FAR;
                float share = d >= FAR ? 1.0 : max(0.0, d - Hole.w) / d;
                source = theta - share * bent;
            }

            // Where light comes from a sweep of the view narrower than a pixel (the photon rings), its average.
            behind = mix(seen(toward(across, source)), ringAverage(), clamp((abs(slope) * Camera.y - 1.0) / 3.0, 0.0, 1.0) * Lens.w);
        }
    }

    fragColor = vec4(behind + (1.0 - exp(-1.4 * disk)) * Lens.w, 1.0);
}
