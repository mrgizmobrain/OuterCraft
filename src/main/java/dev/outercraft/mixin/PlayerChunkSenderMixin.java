package dev.outercraft.mixin;

import java.util.Comparator;
import java.util.function.IntSupplier;
import java.util.function.ToIntFunction;

import org.jspecify.annotations.Nullable;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;

import it.unimi.dsi.fastutil.longs.Long2IntOpenHashMap;

import net.minecraft.server.level.ServerPlayer;
import net.minecraft.server.network.PlayerChunkSender;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.chunk.LevelChunk;
import net.minecraft.world.phys.Vec3;

import dev.outercraft.universe.Seams;
import dev.outercraft.universe.UniverseDimension;

/**
 * Over a network the server sends a player's chunks a batch at a time, nearest first by where they
 * are in the world. The chunks of a neighboring face (and the space over a face) lie far off in the
 * world, though they are just past the edge the player is looking over, so they came last of all, after
 * everything else in view: the ground over an edge stayed missing for a while after joining or crossing.
 * Here a chunk in another frame of the player's body counts as far off as it really is. (Played alone,
 * the game sends every chunk at once and this never mattered.)
 */
@Mixin(PlayerChunkSender.class)
abstract class PlayerChunkSenderMixin {
	/** The player whose chunks are being sent, while they are. */
	@Unique
	private @Nullable ServerPlayer outercraft$player;

	@Inject(method = "sendNextChunks", at = @At("HEAD"))
	private void outercraft$remember(ServerPlayer player, CallbackInfo ci) {
		outercraft$player = player;
	}

	/** Both of the game's orders (of chunk positions when taking a batch, of chunks when sending all at once). */
	@WrapOperation(method = "collectChunksToSend", at = @At(value = "INVOKE", target = "Ljava/util/Comparator;comparingInt(Ljava/util/function/ToIntFunction;)Ljava/util/Comparator;"))
	private Comparator<Object> outercraft$byHowFarTheyReallyAre(ToIntFunction<Object> game, Operation<Comparator<Object>> original) {
		ServerPlayer player = outercraft$player;

		if (player == null || !UniverseDimension.is(player.level())) {
			return original.call(game);
		}

		Level level = player.level();
		Vec3 at = player.position();
		Long2IntOpenHashMap known = new Long2IntOpenHashMap();
		return Comparator.comparingInt(item -> {
			long pos = item instanceof LevelChunk chunk ? chunk.getPos().pack() : (Long) item;
			return known.computeIfAbsent(pos, p -> outercraft$distance(level, at, p, () -> game.applyAsInt(item)));
		});
	}

	/** A chunk's distance from the player squared, in chunks: through space if it is in another frame of the player's body, else as the game measures it. */
	@Unique
	private static int outercraft$distance(Level level, Vec3 at, long pos, IntSupplier game) {
		Vec3 middle = new Vec3(ChunkPos.getX(pos) * 16 + 8, at.y, ChunkPos.getZ(pos) * 16 + 8);
		Vec3 seen = Seams.mapInto(level, middle, at.x, at.y, at.z);

		if (seen == middle) {
			return game.getAsInt();
		}

		double dx = (seen.x - at.x) / 16, dy = (seen.y - at.y) / 16, dz = (seen.z - at.z) / 16;
		return (int) Math.min(Integer.MAX_VALUE, dx * dx + dy * dy + dz * dz);
	}
}
