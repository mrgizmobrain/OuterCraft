#version 330
#extension GL_ARB_separate_shader_objects : require

// The black hole's jets and glow, and the Nether's gateways' coronas (GlowOverPicture.java), worked out for each pixel
// and added over the finished picture (after any shader pack's last pass, as the black hole's bending of light is), so
// that every pack shows them. Hidden only where the picture's depths have something solid nearer.
layout(std140) uniform GlowInfo {
    // From the screen back to the camera's map (the camera at the origin).
    mat4 ScreenToWorld;
    // xyz: the way to the black hole from the camera, in its own measure (its horizon 6); w: world blocks to one of those.
    vec4 Hole;
    // xyz: its spin axis, the jets', in the camera's map; w: 1 if it is near enough to be drawn.
    vec4 Axis;
    // x: its shadow's radius; y: its disk's outer radius; z: a jet's radius, 0 for none; w: a jet's length (its own measure).
    vec4 Sizes;
    // x: time (ticks); y: how many gateways; z, w: where the fog begins and where it hides everything (blocks).
    vec4 Misc;
    // Per gateway, two: where it is from the camera (blocks) and its radius; its color.
    vec4 Gates[32];
};

uniform sampler2D Sampler0;

layout(location = 0) in vec2 texCoord0;

layout(location = 0) out vec4 fragColor;

const float FAR = 1.0e30;

// How far off (blocks) what the picture shows here is; far for the sky.
float sceneDistance(vec3 dir) {
    // The game's depth runs from 1 near to 0 far off.
    float depth = texture(Sampler0, texCoord0).r;

    if (depth <= 1.0e-7) {
        return FAR;
    }

    vec4 p = ScreenToWorld * vec4(texCoord0 * 2.0 - 1.0, depth, 1.0);
    return abs(p.w) < 1.0e-12 ? FAR : length(p.xyz / p.w);
}

// Nearest approach of the ray (from the camera along dir) to the segment a..b: how far apart, the share along the
// segment, and how far along the ray.
vec3 nearestTo(vec3 dir, vec3 a, vec3 b) {
    vec3 ab = b - a;
    float aa = dot(ab, ab), ad = dot(ab, dir), ap = dot(ab, a), dp = dot(dir, a);
    float den = aa - ad * ad;
    float s = den > 1.0e-9 ? clamp((ad * dp - ap) / den, 0.0, 1.0) : 0.0;
    vec3 onJet = a + ab * s;
    float t = max(dot(onJet, dir), 0.0);
    return vec3(length(onJet - dir * t), s, t);
}

// One jet, from the black hole out along way (+1 or -1).
vec3 jet(vec3 dir, float way, float seen) {
    vec3 base = Hole.xyz + Axis.xyz * way * Sizes.x * 0.8, tip = Hole.xyz + Axis.xyz * way * Sizes.w;
    vec3 near = nearestTo(dir, base, tip);

    if (near.z * Hole.w > seen) {
        return vec3(0.0);
    }

    float s = near.y, width = Sizes.z * mix(0.35, 2.4, s);
    float x = near.x / width;
    // Knots of brighter light running out along it.
    float knots = 0.8 + 0.35 * pow(0.5 + 0.5 * sin(26.0 * s - Misc.x * 0.35 * way * way), 3.0);
    float along = (1.0 - s) * (1.0 - s) * smoothstep(0.0, 0.04, s);
    vec3 core = vec3(0.85, 0.92, 1.0) * exp(-x * x * 4.0) * 0.8;
    vec3 sheath = vec3(0.45, 0.6, 1.0) * exp(-x * x * 0.7) * 0.35;
    return (core + sheath) * along * knots;
}

// Its glow round it: orange, wide and faint, brightest by its shadow, and on behind it (2026-12-19: it stopped at its
// shadow's edge, and its bending of light, which spreads what is straight behind it into a ring round its shadow, drew
// that ring without it, the haze's own color between the glow within and without). Where it is drawn flat, its shadow,
// a black ball nearer than its middle, hides that part.
vec3 holeGlow(vec3 dir, float seen) {
    float t = dot(Hole.xyz, dir);

    if (t <= 0.0 || length(Hole.xyz) * Hole.w > seen) {
        return vec3(0.0);
    }

    float rho = length(Hole.xyz - dir * t);
    float inner = Sizes.x, mid = Sizes.y * 1.3, outer = Sizes.y * 4.0;

    float strength = rho < inner ? 0.2 : rho < mid ? mix(0.2, 0.12, (rho - inner) / (mid - inner)) : 0.12 * pow(1.0 - clamp((rho - mid) / (outer - mid), 0.0, 1.0), 2.0);
    // A little shimmer.
    strength *= 0.94 + 0.06 * sin(Misc.x * 0.05 + rho * 0.3);
    return vec3(1.0, 0.55, 0.2) * strength;
}

// A gateway's corona: its color, brightest at the sphere's edge, fading out to five times its radius.
vec3 corona(vec3 dir, int i, float seen) {
    vec3 center = Gates[2 * i].xyz;
    float radius = Gates[2 * i].w;
    float t = dot(center, dir);

    if (t <= 0.0) {
        return vec3(0.0);
    }

    float distance = length(center);

    if (distance - radius > seen || distance <= radius * 1.05) {
        return vec3(0.0);
    }

    // How far out from its middle across the view, in its radii as seen (its outline nearer than its middle).
    float rho = length(center - dir * t) / (radius * sqrt(max(1.0 - radius * radius / (distance * distance), 1.0e-4)));

    if (rho < 1.0) {
        return vec3(0.0);
    }

    float strength = rho < 1.1 ? 0.9 : rho < 2.2 ? mix(0.9, 0.3, (rho - 1.1) / 1.1) : 0.3 * pow(1.0 - clamp((rho - 2.2) / 2.8, 0.0, 1.0), 1.5);
    // Into the fog as the world goes (2026-12-19).
    strength *= smoothstep(1.0, 1.03, rho) * (1.0 - smoothstep(Misc.z, Misc.w, distance - radius));
    return Gates[2 * i + 1].rgb * strength;
}

void main() {
    vec4 far = ScreenToWorld * vec4(texCoord0 * 2.0 - 1.0, 0.5, 1.0);
    vec3 dir = normalize(far.xyz / far.w);
    float seen = sceneDistance(dir);
    vec3 light = vec3(0.0);

    if (Axis.w > 0.5) {
        // Jets only where it is fed (the Nether's, on the blocks falling into it), not between the stars (2026-12-19).
        if (Sizes.z > 0.0) {
            light += jet(dir, 1.0, seen) + jet(dir, -1.0, seen);
        }

        light += holeGlow(dir, seen);
    }

    int count = int(Misc.y + 0.5);

    for (int i = 0; i < 16; i++) {
        if (i >= count) {
            break;
        }

        light += corona(dir, i, seen);
    }

    fragColor = vec4(light, 1.0);
}
