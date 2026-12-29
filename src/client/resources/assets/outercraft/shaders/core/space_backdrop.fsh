#version 330
#extension GL_ARB_separate_shader_objects : require

#include <outercraft:atmosphere.glsl>

// The sky behind a shader pack's picture (see SpaceBackdrop.java), where the pack left only its sky: the
// pack's own sky as far as the air is thick (it draws an atmosphere of its own, as on the ground), and
// OuterCraft's (see atmosphere.glsl) for the rest: going up, the pack's sky gives way to space's black and
// stars as the air thins; out in space, or on a body without air, only OuterCraft's is left. Below the
// camera's horizon (past an edge, or from high up past the face's far edge, where the pack's sky has a band
// of its own), OuterCraft's too, but with a pack whose sky was made to go on there (PackSourcePatches, 2026-12-23: OuterCraft's
// blue lay under a pack's sunset with a line between). Over all of it, the bodies OuterCraft drew into a picture of their own
// (Sampler0, against a clear of none: their alpha says where they are; glows add light but no alpha).
// A body of theirs in front of the ground (Sampler2 has how far off it is there, none elsewhere) is laid over whatever
// the pack drew, wherever nothing nearer has come before it since (the pack's depth is still that body's).
//
// Over that, the haze of a world that has one (Haze.java), which packs know nothing of: by how far off what they drew is, as
// the game's fog hides it without a pack, and over their sky and the clouds by how much haze a line of sight runs through
// (by how far off they are, a low overcast ended at the haze in a sharp ring).
//
// In an eclipse (EclipseLight.java), which packs know nothing of either, their sky gives way to OuterCraft's as in thin air, and
// what they drew is dimmed by how much of its light was daylight, told by the light levels of the blocks there.
//
// At the outlines of what the pack drew, a pixel's share of the pack's sky, black up here, is made up with OuterCraft's.
//
// Drawn over the pack's picture with premultiplied alpha: the pack's sky is kept by one minus its alpha.
uniform sampler2D Sampler0;
uniform sampler2D Sampler1;
uniform sampler2D Sampler2;
// The pack's picture before any of this; only where its sky has gone dark (Air.w, SpaceBackdrop.OWN_PICTURE_FROM) and in an eclipse.
uniform sampler2D Picture;
// The light levels of the blocks round the camera, the sky's in the high four bits: each at its place modulo LEVELS, a square for each height.
uniform sampler2D Levels;

const int LEVELS = 96, SQUARES_ACROSS = 12;
// The color of what a lamp lights once daylight is gone, and how much is lit by nothing at all.
const vec3 LAMP = vec3(1.0, 0.85, 0.65);
const float FAINT = 0.04;

layout(location = 0) in vec2 texCoord0;

layout(location = 0) out vec4 fragColor;

float isSky(vec2 at) {
    return abs(texture(Sampler1, at).r - Axis.w) <= 1.0e-7 ? 1.0 : 0.0;
}

float bright(vec2 at) {
    return dot(texture(Picture, at).rgb, vec3(0.3, 0.6, 0.1));
}

// How much of a pixel the pack drew something in is its black sky all the same, next to that sky: by how much darker it is than what lies inward.
float skysShare() {
    if (Air.w < 0.05) {
        return 0.0;
    }

    vec2 one = 1.0 / vec2(textureSize(Picture, 0));
    vec2 outward = vec2(isSky(texCoord0 + vec2(one.x, 0.0)) - isSky(texCoord0 - vec2(one.x, 0.0)), isSky(texCoord0 + vec2(0.0, one.y)) - isSky(texCoord0 - vec2(0.0, one.y)));
    return outward == vec2(0.0) ? 0.0 : Air.w * smoothstep(0.2, 0.9, 1.0 - bright(texCoord0) / max(bright(texCoord0 - outward * one), 0.004));
}

// Where what the pack drew here is, from the camera in its map's axes.
vec3 placeAt(float depth) {
    vec4 at = ScreenToMap * vec4(texCoord0 * 2.0 - 1.0, depth, 1.0);
    return at.xyz / at.w;
}

// The light in a block from the sky (x) and from lamps (y), as the game's light levels make it.
vec2 lightIn(ivec3 block) {
    ivec3 cell = (block + LEVELS) % LEVELS;
    int levels = int(texelFetch(Levels, ivec2(cell.y % SQUARES_ACROSS * LEVELS + cell.x, cell.y / SQUARES_ACROSS * LEVELS + cell.z), 0).r * 255.0 + 0.5);
    vec2 level = vec2(levels >> 4, levels & 15) / 15.0;
    return level / (4.0 - 3.0 * level);
}

// The same at a place, from the blocks nearest to it.
vec2 lightAt(vec3 place, vec3 mapDir) {
    vec3 off = abs(place);
    float within = 1.0 - smoothstep(34.0, 40.0, max(off.x, max(off.y, off.z)));

    if (within <= 0.0) {
        return vec2(1.0, 0.0);
    }

    // (Half a block nearer: in the open, not in the block whose side this is. And cells' middles.)
    // (No light at all is most often the inside of a block, which says nothing of the light on its sides. With nothing else near, as much
    // of the sky's as at the camera.)
    vec3 at = LevelsAt.xyz + place - 0.5 * mapDir - 0.5, share = fract(at), sum = 0.001 * vec3(lightIn(ivec3(LevelsAt.xyz)).x, 0.0, 1.0);

    for (int i = 0; i < 8; i++) {
        ivec3 corner = ivec3(i & 1, i >> 1 & 1, i >> 2);
        vec3 near = mix(1.0 - share, share, vec3(corner));
        vec2 light = lightIn(ivec3(floor(at)) + corner);
        sum += light == vec2(0.0) ? vec3(0.0) : near.x * near.y * near.z * vec3(light, 1.0);
    }

    return mix(vec2(1.0, 0.0), sum.xy / sum.z, within);
}

// How much of what lies this way the haze hides.
float hazeOver(vec3 mapDir, float depth) {
    if (HazeColor.w <= 0.0) {
        return 0.0;
    }

    vec3 place = placeAt(depth), at = Eye.xyz + mat3(MapToBody) * place, off = abs(at);
    bool over = isSky(texCoord0) > 0.5 || mapDir.y > 0.0 && (LevelsAt.w > 0.0 ? Eye.w + overGround(at) : max(off.x, max(off.y, off.z))) > Eye.w + HazeReach.w;
    return smoothstep(HazeReach.x, HazeReach.y, over ? HazeReach.z / max(mapDir.y, 0.05) : length(place));
}

void main() {
    // How wide a pixel is, worked out for every pixel alike (before any are discarded).
    vec3 mapDir = mapDirection(texCoord0);
    float px = length(fwidth(mapDir));
    float depth = texture(Sampler1, texCoord0).r, before = texture(Sampler2, texCoord0).r;
    vec4 drawn = texture(Sampler0, texCoord0);
    bool inFront = before > 0.0 && drawn.a > 0.99 && abs(depth - before) <= 1.0e-7 + 1.0e-3 * before;

    float share = inFront || isSky(texCoord0) > 0.5 ? 1.0 : skysShare(), haze = hazeOver(mapDir, depth);

    if (share <= 0.0) {
        if (Daylight.w > 0.0) {
            vec2 light = lightAt(placeAt(depth), mapDir);
            vec3 dimmed = texture(Picture, texCoord0).rgb * (light.x * Daylight.rgb + light.y * LAMP + FAINT) / (light.x + light.y + FAINT);
            fragColor = vec4(mix(dimmed, HazeColor.rgb, haze), 1.0);
            return;
        }

        if (haze <= 0.0) {
            discard;
        }

        fragColor = vec4(HazeColor.rgb * haze, haze);
        return;
    }

    float covered = clamp(drawn.a, 0.0, 1.0), below;
    vec4 sky = skyColor(mapDir, px, below);
    // How much of the pack's sky gives way to OuterCraft's: as the air thins, below the horizon, and in an eclipse.
    float ours = max(max(max(1.0 - sky.a, 1.0 - Air.z), max(Sun.w > 1.5 ? 0.0 : below, Air.w)), Daylight.w);
    fragColor = vec4(drawn.rgb + sky.rgb * ours * (1.0 - covered), 1.0 - (1.0 - ours) * (1.0 - covered));

    if (share < 1.0) {
        // (Added to what the pixel has of what the pack drew.)
        fragColor = vec4(fragColor.rgb * share, 0.0);
    }

    fragColor = fragColor * (1.0 - haze) + vec4(HazeColor.rgb, 1.0) * haze;
}
