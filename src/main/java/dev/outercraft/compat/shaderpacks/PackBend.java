package dev.outercraft.compat.shaderpacks;

import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import org.jspecify.annotations.Nullable;

/**
 * Makes the programs a shader pack draws the ground, the water and the clouds by, and their shadows, draw planets as balls (Phase 10): each
 * vertex is moved to where its place is drawn before the pack works anything out from it, by the same shader text and the same numbers as
 * OuterCraft's own drawing ({@code round_draw.glsl}, the client's RoundUniforms). With those set to nothing, all is where it was; so a pack is
 * changed once, as it is loaded, and planets can be made balls and cubes again at any time.
 *
 * <p>Pure text, so it can be tested alone. What else in a pack goes by a planet's shape is in {@link PackSourcePatches}.
 */
public final class PackBend {
	/** A vertex's place as a pack reads it, by itself or put on the screen. */
	private static final Pattern VERTEX = Pattern.compile("\\bgl_Vertex\\b"), ON_SCREEN = Pattern.compile("\\bftransform\\s*\\(\\s*\\)");
	/** Ways on its block: which way its side faces and how its texture runs, turned to the view; and the middle of the block from there. */
	private static final Pattern NORMALS = Pattern.compile("\\bgl_NormalMatrix\\b"), NORMAL_BY_VIEW = Pattern.compile("(\\bmat3\\s*\\(\\s*gl_ModelViewMatrix\\s*\\)\\s*\\*\\s*)gl_Normal\\b"),
			BLOCKS_MIDDLE = Pattern.compile("\\bat_midBlock\\b(?:\\s*\\.\\s*xyz\\b|(?=\\s*[*/]))");
	/** A place read in another way (by the names of newer packs), which this doesn't know how to change. */
	private static final Pattern READ_OTHERWISE = Pattern.compile("\\b(?:vaPosition|chunkOffset)\\b");
	private static final Pattern INCLUDE = Pattern.compile("(?m)^#include\\s+<outercraft:(\\w+\\.glsl)>[ \\t]*$"), COMMENTS = Pattern.compile("[ \\t]*//[^\\n]*"), EMPTY = Pattern.compile("(?m)^\\s*\\n");

	/**
	 * How what is at the place outercraft_round has just moved is turned there: from the draw's axes to the same as it is drawn in. As
	 * RoundShape.frame has it, but told from which way out the place is alone, within a degree: by the edge of a face the axis along that is right and
	 * the other one square to it, and from one edge over to the next around a corner in between. On the plane between two faces a block has a side on top of
	 * each of them, and water there is folded over the edge: such a side is turned as the face it is on top of is.
	 */
	private static final String TURNED = """
			mat3 outercraft_turned() {
			    if (ocr_body.x <= 0.0) {
			        return mat3(1.0);
			    }

			    vec3 way = vec3(ocr_wayX, ocr_wayY, ocr_wayZ);
			    vec3 side = abs(mat3(ocr_toBody[0].xyz, ocr_toBody[1].xyz, ocr_toBody[2].xyz) * gl_Normal);
			    float as = ocr_other == 0.0 ? ocr_as : side[int(abs(ocr_other) - 0.5)] > side[int(abs(ocr_face) - 0.5)] ? ocr_other : ocr_face;
			    float face = abs(as);
			    vec3 up = sign(as) * vec3(face == 1.0 ? 1.0 : 0.0, face == 2.0 ? 1.0 : 0.0, face == 3.0 ? 1.0 : 0.0);
			    vec3 next = up.yzx;
			    vec3 after = up.zxy;
			    float high = dot(way, up);
			    float across = dot(way, next);
			    float beside = dot(way, after);
			    vec3 alongNext = normalize(next - way * across);
			    vec3 alongAfter = normalize(after - way * beside);
			    float fromNext = max(high - abs(across), 1.0e-5);
			    float fromAfter = max(high - abs(beside), 1.0e-5);
			    vec3 square = normalize(alongNext - alongAfter * dot(alongNext, alongAfter));
			    alongNext = normalize(mix(alongNext, square, fromAfter * fromAfter / (fromNext * fromNext + fromAfter * fromAfter)));
			    alongAfter = normalize(alongAfter - alongNext * dot(alongAfter, alongNext));
			    mat3 there = outerProduct(way, up) + outerProduct(alongNext, next) + outerProduct(alongAfter, after);
			    mat3 drawn = mat3(ocr_drawn[0].xyz, ocr_drawn[1].xyz, ocr_drawn[2].xyz) / length(ocr_drawn[0].xyz);
			    mat3 turned = drawn * there * mat3(ocr_toBody[0].xyz, ocr_toBody[1].xyz, ocr_toBody[2].xyz);
			    return ocr_amount.x < 1.0 ? mat3(1.0) * (1.0 - ocr_amount.x) + turned * ocr_amount.x : turned;
			}
			""";

	private static @Nullable String ground, clouds;

	private PackBend() {
	}

	/**
	 * A vertex stage of one of a pack's programs for the ground (water, plants and their shadows are drawn by such ones too), or for the clouds,
	 * with OuterCraft's other changes already made; null if it can't be changed so, and planets have to be drawn as the cubes they are with this
	 * pack.
	 *
	 * @param clouds whether it draws the clouds: a layer that is laid on the ball otherwise than the ground
	 */
	public static @Nullable String bent(String source, boolean clouds) {
		if (READ_OTHERWISE.matcher(source).find()) {
			return null;
		}

		if (!VERTEX.matcher(source).find() && !ON_SCREEN.matcher(source).find()) {
			// (Nothing is drawn by it.)
			return source;
		}

		String text = VERTEX.matcher(ON_SCREEN.matcher(source).replaceAll("(gl_ModelViewProjectionMatrix * gl_Vertex)")).replaceAll("outercraft_vertex");
		String turned = BLOCKS_MIDDLE.matcher(NORMAL_BY_VIEW.matcher(NORMALS.matcher(text).replaceAll("outercraft_normals")).replaceAll("$1(outercraft_turn * gl_Normal)"))
				.replaceAll("(outercraft_turn * at_midBlock.xyz)");
		boolean ways = !turned.equals(text);
		Matcher main = PackSourcePatches.MAIN.matcher(turned);

		if (!main.find()) {
			return null;
		}

		String whole = turned.substring(0, main.start()) + "void outercraft_unbent()" + turned.substring(main.end()) + "\nvoid main() {\n\toutercraft_vertex = vec4("
				+ (clouds ? "outercraft_roundCloud(gl_Vertex.xyz, gl_TextureMatrix[0][1].z)" : "outercraft_round(gl_Vertex.xyz)") + ", 1.0);\n"
				+ (ways ? "\toutercraft_turn = outercraft_turned();\n\toutercraft_normals = gl_NormalMatrix * outercraft_turn;\n" : "") + "\toutercraft_unbent();\n}\n";
		return PackSourcePatches.afterVersion(whole, library(clouds) + (ways ? TURNED : "") + "vec4 outercraft_vertex;\n" + (ways ? "mat3 outercraft_turn;\nmat3 outercraft_normals;\n" : ""));
	}

	/** OuterCraft's own shader text for the ground or the clouds, without its remarks. */
	private static String library(boolean ofClouds) {
		if (ground == null) {
			ground = read("round_draw.glsl");
			clouds = ground + read("round_clouds.glsl");
		}

		return ofClouds ? clouds : ground;
	}

	private static String read(String name) {
		try (InputStream in = PackBend.class.getResourceAsStream("/assets/outercraft/shaders/include/" + name)) {
			if (in == null) {
				throw new IllegalStateException("OuterCraft's shader text " + name + " is missing");
			}

			String text = new String(in.readAllBytes(), StandardCharsets.UTF_8).replace("\r", "");
			text = INCLUDE.matcher(text).replaceAll(other -> Matcher.quoteReplacement(read(other.group(1))));
			return EMPTY.matcher(COMMENTS.matcher(text).replaceAll("")).replaceAll("");
		} catch (IOException e) {
			throw new IllegalStateException("OuterCraft's shader text " + name + " can't be read", e);
		}
	}
}
