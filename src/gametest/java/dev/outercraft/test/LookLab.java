package dev.outercraft.test;

import java.io.IOException;
import java.io.PrintWriter;
import java.io.StringWriter;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.lang.reflect.Modifier;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.nio.file.StandardOpenOption;
import java.util.Arrays;
import java.util.Locale;
import java.util.Map;
import java.util.TreeMap;

import com.google.gson.JsonElement;
import com.google.gson.JsonPrimitive;
import com.mojang.serialization.JsonOps;
import org.joml.Vector3d;
import org.jspecify.annotations.Nullable;

import net.fabricmc.fabric.api.client.gametest.v1.context.ClientGameTestContext;
import net.fabricmc.fabric.api.client.gametest.v1.context.TestServerContext;
import net.fabricmc.fabric.api.client.gametest.v1.context.TestSingleplayerContext;
import net.minecraft.client.CameraType;
import net.minecraft.client.KeyMapping;
import net.minecraft.client.Minecraft;
import net.minecraft.client.OptionInstance;
import net.minecraft.client.Options;
import net.minecraft.client.gui.screens.worldselection.WorldCreationUiState;
import net.minecraft.core.registries.Registries;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.chunk.status.ChunkStatus;
import net.minecraft.world.level.levelgen.presets.WorldPresets;

import dev.outercraft.OuterCraft;
import dev.outercraft.client.debug.FrameProbe;
import dev.outercraft.client.render.FarGroundRenderer;
import dev.outercraft.client.settings.ClientSettings;
import dev.outercraft.math.CubeFace;
import dev.outercraft.math.FaceTransform;
import dev.outercraft.universe.BodySpec;
import dev.outercraft.universe.Frame;
import dev.outercraft.universe.PlotLayout;
import dev.outercraft.universe.Universe;

/**
 * Not a check but a game to look round in, told what to do from outside (made 2026-12-23; run only when asked for by name,
 * {@code -Ptests=looklab}): it reads commands from {@code look/do.txt} in the test run's folder, one a line, does them in
 * order and writes what came of it to {@code look/done.txt}, so that many looks (at other places, times, render distances
 * or shader packs) take one start of the game. {@code quit} ends it, as does being told nothing for ten minutes. With
 * {@code -Pworld=plain} it is one of the game's own worlds instead, to see how a shader pack looks there (go places by {@code cmd tp}),
 * and with {@code -Pworld=first} the tests' first one, by the oldest rules.
 */
final class LookLab {
	/** How long it waits to be told something (ticks). */
	private static final int PATIENCE = 20 * 60 * 10;
	private static final String WORLD = System.getProperty("outercraft.world", "");
	private static final boolean PLAIN = WORLD.equals("plain");

	private static ServerWatch watch;

	private LookLab() {
	}

	static void run(ClientGameTestContext context) {
		Path folder = Path.of("look");

		try (TestSingleplayerContext world = context.worldBuilder().adjustSettings(PLAIN ? LookLab::pickPlainWorldType
				: WORLD.equals("first") ? OuterCraftClientGameTest::useUniverseWorldType : OuterCraftClientGameTest::pickUniverseWorldType).create()) {
			TestServerContext server = world.getServer();
			OuterCraftClientGameTest.command(server, "gamerule advance_time false");
			OuterCraftClientGameTest.command(server, "gamerule spawn_mobs false");
			server.runOnServer(OuterCraftClientGameTest::letPlayerHover);
			Files.createDirectories(folder);
			Path todo = folder.resolve("do.txt"), done = folder.resolve("done.txt");
			Files.deleteIfExists(todo);
			Files.writeString(done, "ready\n");

			for (int idle = 0; idle < PATIENCE; idle += 2) {
				context.waitTicks(2);

				if (!Files.exists(todo)) {
					continue;
				}

				Path taken = folder.resolve("doing.txt");
				Files.move(todo, taken, StandardCopyOption.REPLACE_EXISTING);
				idle = 0;

				for (String line : Files.readAllLines(taken)) {
					if (line.isBlank() || line.startsWith("#")) {
						continue;
					}

					if (line.trim().equals("quit")) {
						Files.writeString(done, "bye\n", StandardOpenOption.APPEND);
						return;
					}

					String said;

					try {
						said = obey(context, server, folder, line.trim());
					} catch (RuntimeException | AssertionError | ReflectiveOperationException | IOException e) {
						StringWriter trace = new StringWriter();
						e.printStackTrace(new PrintWriter(trace));
						said = trace.toString().lines().limit(12).reduce("", (a, b) -> a + b + "\n");
					}

					Files.writeString(done, line.trim() + " -> " + said + "\n", StandardOpenOption.APPEND);
				}

				Files.writeString(done, "all done\n", StandardOpenOption.APPEND);
			}
		} catch (IOException e) {
			throw new AssertionError(e);
		}
	}

	static void pickPlainWorldType(WorldCreationUiState state) {
		state.setWorldType(new WorldCreationUiState.WorldTypeEntry(state.getSettings().worldgenLoadContext().lookupOrThrow(Registries.WORLD_PRESET).getOrThrow(WorldPresets.NORMAL)));
		state.setGameMode(WorldCreationUiState.SelectedGameMode.CREATIVE);
	}

	/** A body by its number in home's system, or in another's: "17/3". */
	private static BodySpec body(String number) {
		String[] parts = number.split("/");
		Universe system = parts.length == 1 ? Universe.layout() : Universe.layout().systemFor(Integer.parseInt(parts[0]));
		return system.bodies().get(Integer.parseInt(parts[parts.length - 1]));
	}

	private static KeyMapping key(Options options, String name) {
		return switch (name) {
			case "back" -> options.keyDown;
			case "left" -> options.keyLeft;
			case "right" -> options.keyRight;
			case "jump" -> options.keyJump;
			case "sneak" -> options.keyShift;
			case "sprint" -> options.keySprint;
			case "use" -> options.keyUse;
			case "attack" -> options.keyAttack;
			default -> options.keyUp;
		};
	}

	private static String obey(ClientGameTestContext context, TestServerContext server, Path folder, String line) throws ReflectiveOperationException, IOException {
		String[] words = line.split("\\s+");
		BodySpec home = PLAIN ? null : Universe.layout().home();

		switch (words[0]) {
			// face <friendly name> <lx> <up> <lz> <yaw> <pitch> [body number]: over a column of a face, by the blocks of its map
			case "face" -> {
				CubeFace face = Arrays.stream(CubeFace.values()).filter(f -> f.friendlyName().equals(words[1])).findFirst().orElseThrow();
				BodySpec body = words.length > 7 ? body(words[7]) : home;
				FaceTransform map = body.faceTransform(face);
				OuterCraftClientGameTest.teleport(server, map.originX() + number(words[2]), PlotLayout.SURFACE_Y + number(words[3]), map.originZ() + number(words[4]),
						(float) number(words[5]), (float) number(words[6]));
				server.runOnServer(OuterCraftClientGameTest::letPlayerHover);
				return "there";
			}
			// space <x> <y> <z> [body number]: in a body's space, this far from its middle (in half widths), looking at it
			case "space" -> {
				BodySpec body = words.length > 4 ? body(words[4]) : home;
				double r = body.halfWidth();
				OuterCraftClientGameTest.lookAtBodyFrom(context, server, body.spaceFrame(), r * number(words[1]), r * number(words[2]), r * number(words[3]));
				return "there";
			}
			// view <x> <y> <z> <at x> <at y> <at z>: from a point in the home body's own coordinates (half widths) toward another
			case "view" -> {
				double r = home.halfWidth();
				OuterCraftClientGameTest.viewFrom(server, home, new Vector3d(number(words[1]), number(words[2]), number(words[3])).mul(r),
						new Vector3d(number(words[4]), number(words[5]), number(words[6])).mul(r));
				server.runOnServer(OuterCraftClientGameTest::letPlayerHover);
				return "there";
			}
			// look <yaw> <pitch>
			case "look" -> {
				context.runOnClient(mc -> {
					mc.player.setYRot((float) number(words[1]));
					mc.player.setXRot((float) number(words[2]));
				});
				return "looking";
			}
			// camera <first, back or front>
			case "camera" -> {
				context.runOnClient(mc -> mc.options.setCameraType(words[1].equals("back") ? CameraType.THIRD_PERSON_BACK : words[1].equals("front") ? CameraType.THIRD_PERSON_FRONT : CameraType.FIRST_PERSON));
				return "ok";
			}
			case "ticks" -> {
				context.waitTicks(Integer.parseInt(words[1]));
				return "waited";
			}
			// ready [ticks more]: until all chunks have come, what is loaded is built and the far ground made
			case "ready" -> {
				context.waitTicks(10);

				for (int waited = 0; waited < 1200; waited += 10) {
					int[] held = LookChecks.chunksHeld(context, server);

					if (held[1] >= held[0]) {
						break;
					}

					context.waitTicks(10);
				}

				context.waitTicks(10);
				int ticks = context.waitFor(mc -> mc.levelRenderer.hasRenderedAllSections() && (PLAIN || FarGroundRenderer.groundWaiting() == 0), 600);
				context.waitTicks(words.length > 1 ? Integer.parseInt(words[1]) : 10);
				return "after " + (ticks + 20) + " ticks";
			}
			// time <noon, sunset, midnight, sunrise>: where the player is
			case "time" -> {
				OuterCraftClientGameTest.command(server, "execute as @p at @s run oc time until " + words[1]);
				return "ok";
			}
			// cmd <any command, as the server>
			case "cmd" -> {
				OuterCraftClientGameTest.command(server, line.substring(4));
				return "ok";
			}
			case "rd" -> {
				OuterCraftClientGameTest.renderDistance(context, Integer.parseInt(words[1]));
				return "ok";
			}
			case "speed" -> {
				server.runOnServer(s -> {
					ServerPlayer player = s.getPlayerList().getPlayers().get(0);
					player.getAbilities().setFlyingSpeed((float) number(words[1]));
					player.onUpdateAbilities();
				});
				return "ok";
			}
			// key <forward, back, left, right, jump, sneak> <ticks>
			case "key" -> {
				context.getInput().holdKeyFor(options -> key(options, words[1]), Integer.parseInt(words[2]));
				return "ok";
			}
			// hold <key>, release <key>: as above, and sprint, use or attack
			case "hold" -> {
				context.getInput().holdKey(options -> key(options, words[1]));
				return "ok";
			}
			case "release" -> {
				context.getInput().releaseKey(options -> key(options, words[1]));
				return "ok";
			}
			case "improved" -> {
				boolean on = words[1].equals("on");
				context.runOnClient(minecraft -> minecraft.options.improvedTransparency().set(on));
				return on ? "improved transparency on" : "improved transparency off";
			}
			case "hud" -> {
				context.runOnClient(mc -> {
					if (mc.gui.hud.isHidden() == words[1].equals("on")) {
						mc.gui.hud.toggle();
					}

					mc.gui.hud.getChat().clearMessages(false);
				});
				return "ok";
			}
			// shot <name>: a picture, to look/<name>.png
			case "shot" -> {
				Path shot = context.takeScreenshot("lab-" + words[1]);
				Files.move(shot, folder.resolve(words[1] + ".png"), StandardCopyOption.REPLACE_EXISTING);
				return "taken";
			}
			// frames <ticks>: the frame times over so many ticks
			case "frames" -> {
				context.runOnClient(mc -> FrameProbe.reset());
				context.waitTicks(Integer.parseInt(words[1]));
				return context.computeOnClient(mc -> FrameProbe.stats().toString());
			}
			// set <class under dev.outercraft> <static field> <value>, get <class> <field>
			case "set", "get" -> {
				Field field = Class.forName("dev.outercraft." + words[1]).getDeclaredField(words[2]);
				field.setAccessible(true);

				if (!Modifier.isStatic(field.getModifiers())) {
					return "not static";
				}

				return context.computeOnClient(mc -> {
					try {
						if (words[0].equals("set")) {
							Class<?> type = field.getType();
							String to = words[3];
							field.set(null, type == boolean.class ? (Object) Boolean.valueOf(to) : type == int.class ? (Object) Integer.valueOf(to) : type == float.class ? (Object) Float.valueOf(to)
									: type == double.class ? (Object) Double.valueOf(to) : to);
						}

						return String.valueOf(field.get(null));
					} catch (IllegalAccessException e) {
						return e.toString();
					}
				});
			}
			// setting <name in config/outercraft.json> <value>
			case "setting" -> {
				return context.computeOnClient(mc -> change(ClientSettings.all().get(words[1]), words[2]));
			}
			// call <class under dev.outercraft> <static method without arguments>, on the render thread
			case "call" -> {
				Method method = Class.forName("dev.outercraft." + words[1]).getDeclaredMethod(words[2]);
				method.setAccessible(true);
				return context.computeOnClient(mc -> {
					try {
						return String.valueOf(method.invoke(null));
					} catch (ReflectiveOperationException e) {
						return e + " " + e.getCause();
					}
				});
			}
			// pack <file name in shaderpacks, or off>: another shader pack, with Iris
			case "pack" -> {
				String pack = line.substring(4).trim();
				String said = context.computeOnClient(mc -> changePack(mc, pack));
				context.waitTicks(20);
				return said;
			}
			// flatten: the edge between the home body's top and east faces made flat for 48 blocks
			case "flatten" -> {
				OuterCraftClientGameTest.flattenEdge(server, home, CubeFace.POS_Y, CubeFace.POS_X, -24, 24);
				return "ok";
			}
			// cross <name> <lx, or r-2 and the like> <up> <lz> <yaw> <pitch> <walk or fly> <ticks>: over the edge from the top face, every frame noted
			// (first, if wished: set test.LookChecks crossingAt midnight, set test.LookChecks crossingBackward true)
			case "cross" -> {
				context.runOnClient(mc -> {
					mc.options.framerateLimit().set(260);
					mc.options.enableVsync().set(false);
				});
				LookChecks.crossingPictures = words[1];
				return LookChecks.crossing(context, server, words[1], home.faceTransform(CubeFace.POS_Y), words[2].startsWith("r") ? home.halfWidth() + number(words[2].substring(1)) : number(words[2]),
						number(words[3]), number(words[4]), (float) number(words[5]), (float) number(words[6]), words[7].equals("fly"), Integer.parseInt(words[8]));
			}
			// chunks: a map of the chunks round the player's: # held by the client, . sent for by the server only, o neither
			case "chunks" -> {
				int around = words.length > 1 ? Integer.parseInt(words[1]) : context.computeOnClient(mc -> mc.options.getEffectiveRenderDistance() + 1);
				ChunkPos middle = context.computeOnClient(mc -> mc.player.chunkPosition());
				boolean[][] tracked = server.computeOnServer(s -> {
					ServerPlayer player = s.getPlayerList().getPlayers().get(0);
					boolean[][] out = new boolean[2 * around + 1][2 * around + 1];

					for (int dx = -around; dx <= around; dx++) {
						for (int dz = -around; dz <= around; dz++) {
							out[dx + around][dz + around] = player.getChunkTrackingView().contains(middle.x() + dx, middle.z() + dz);
						}
					}

					return out;
				});
				return context.computeOnClient(mc -> {
					StringBuilder map = new StringBuilder("x across, z down\n");

					for (int dz = -around; dz <= around; dz++) {
						for (int dx = -around; dx <= around; dx++) {
							boolean held = mc.level.getChunkSource().getChunk(middle.x() + dx, middle.z() + dz, ChunkStatus.FULL, false) != null;
							map.append(dx == 0 && dz == 0 ? '@' : held ? '#' : tracked[dx + around][dz + around] ? '.' : 'o');
						}

						map.append('\n');
					}

					return map.toString();
				});
			}
			case "tracked" -> {
				// How many chunks the player is sent of each face, and how far out from its middle they are (in chunks).
				return server.computeOnServer(s -> {
					ServerPlayer player = s.getPlayerList().getPlayers().get(0);
					Map<String, int[]> faces = new TreeMap<>();
					player.getChunkTrackingView().forEach(pos -> {
						BodySpec body = Universe.layout().bodyAt(pos.x() * 16 + 8, pos.z() * 16 + 8);
						CubeFace face = body == null ? null : body.geometry().faceAt(pos.x() * 16 + 8);
						int[] found = faces.computeIfAbsent(body == null ? "nowhere" : body.name() + " " + face, k -> new int[] {0, Integer.MAX_VALUE, 0});
						int out = body == null ? 0 : Math.max(Math.abs(pos.x() * 16 + 8 - body.faceTransform(face).originX()), Math.abs(pos.z() * 16 + 8 - body.faceTransform(face).originZ())) / 16;
						found[0]++;
						found[1] = Math.min(found[1], out);
						found[2] = Math.max(found[2], out);
					});
					StringBuilder text = new StringBuilder();
					faces.forEach((face, found) -> text.append(String.format(Locale.ROOT, "%s: %d chunks, %d to %d out; ", face, found[0], found[1], found[2])));
					return text.toString();
				});
			}
			// watch on [least ms], watch off: what the server did meanwhile in ticks that took so long
			case "watch" -> {
				if (words[1].equals("on")) {
					watch = new ServerWatch(server.computeOnServer(s -> s.getRunningThread()), words.length > 2 ? number(words[2]) : 40);
					return "watching";
				}

				try {
					return watch.end();
				} catch (InterruptedException e) {
					throw new AssertionError(e);
				}
			}
			case "where" -> {
				return context.computeOnClient(mc -> {
					Frame frame = Universe.layout().frameAt(mc.player.getX(), mc.player.getY(), mc.player.getZ());
					return String.format(Locale.ROOT, "%.1f %.1f %.1f in %s", mc.player.getX(), mc.player.getY(), mc.player.getZ(), frame);
				});
			}
			default -> {
				return "unknown";
			}
		}
	}

	private static double number(String word) {
		return Double.parseDouble(word);
	}

	/** Gives one of OuterCraft's settings a value as it is written in their file, and says what it is then. */
	private static <T> String change(@Nullable OptionInstance<T> setting, String value) {
		if (setting == null) {
			return "no such setting: " + ClientSettings.all().keySet();
		}

		JsonElement json = value.matches("[0-9.]+") ? new JsonPrimitive(Double.valueOf(value)) : value.matches("true|false") ? new JsonPrimitive(Boolean.valueOf(value)) : new JsonPrimitive(value);
		setting.codec().parse(JsonOps.INSTANCE, json).ifSuccess(setting::set);
		return String.valueOf(setting.get());
	}

	/** By reflection: the tests run with Iris only when asked to. */
	static String changePack(Minecraft mc, String pack) {
		try {
			Class<?> iris = Class.forName("net.irisshaders.iris.Iris");
			Object config = iris.getMethod("getIrisConfig").invoke(null);

			if (pack.equals("off")) {
				config.getClass().getMethod("setShadersEnabled", boolean.class).invoke(config, false);
			} else {
				config.getClass().getMethod("setShaderPackName", String.class).invoke(config, pack);
				config.getClass().getMethod("setShadersEnabled", boolean.class).invoke(config, true);
			}

			config.getClass().getMethod("save").invoke(config);
			iris.getMethod("reload").invoke(null);
			return "now " + iris.getMethod("getCurrentPackName").invoke(null);
		} catch (ReflectiveOperationException e) {
			OuterCraft.LOGGER.error("Look: no other pack", e);
			return String.valueOf(e.getCause() != null ? e.getCause() : e);
		}
	}
}
