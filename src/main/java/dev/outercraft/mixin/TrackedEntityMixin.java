package dev.outercraft.mixin;

import com.llamalad7.mixinextras.injector.ModifyExpressionValue;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;

import net.minecraft.server.level.ChunkMap;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.phys.Vec3;

import dev.outercraft.universe.Seams;
import dev.outercraft.universe.UniverseDimension;

/**
 * The server only sends an entity to players within a certain distance of it. An entity in another
 * frame of the same body (a neighboring planet face, the space above, or an orbiting plot) can be
 * physically close but thousands of blocks away in world coordinates, so this measures the distance
 * from where the player <em>would be</em> in the entity's own frame, at this moment. And the game only
 * sends an entity in a chunk the player is sent: the space above a face is never sent to someone on
 * it, nor the face to someone in space, so an entity in another frame of the player's body is sent
 * however that is.
 */
@Mixin(targets = "net.minecraft.server.level.ChunkMap$TrackedEntity")
abstract class TrackedEntityMixin {
	@Shadow
	@Final
	Entity entity;

	@ModifyExpressionValue(
			method = "updatePlayer",
			at = @At(value = "INVOKE", target = "Lnet/minecraft/server/level/ServerPlayer;position()Lnet/minecraft/world/phys/Vec3;"))
	private Vec3 outercraft$measureAcrossFrames(Vec3 playerPosition, ServerPlayer player) {
		if (outercraft$otherLayer(player)) {
			// In another layer of the Nether: measured from where the player is in the entity's layer now.
			org.joml.Vector3d there = dev.outercraft.nether.NetherLayers.between(dev.outercraft.nether.NetherLayers.layerAt(playerPosition.z),
					dev.outercraft.nether.NetherLayers.layerAt(entity.getZ()), playerPosition.x, playerPosition.y, playerPosition.z, entity.level().getGameTime(), new org.joml.Vector3d());
			return entity.position().add(entity.position().distanceTo(new Vec3(there.x, there.y, there.z)), 0, 0);
		}

		if (!UniverseDimension.is(entity.level())) {
			return playerPosition;
		}

		Vec3 mapped = Seams.mapInto(entity.level(), playerPosition, entity.getX(), entity.getY(), entity.getZ());

		if (mapped == playerPosition) {
			// Over the galaxy's circle (between the stars, and the spaces stacked above it; Phases 7c.3 and 7c.4), height
			// counts too: an entity in the space below is as far as it is, not next to the player.
			if (dev.outercraft.universe.Interstellar.over(playerPosition.x, playerPosition.z) && dev.outercraft.universe.Interstellar.over(entity.getX(), entity.getZ())
					&& Math.abs(playerPosition.y - entity.getY()) > 64) {
				return entity.position().add(playerPosition.distanceTo(entity.position()), 0, 0);
			}

			return playerPosition;
		}

		// The game measures only across (x and z), as up is y in its worlds; in another frame up may be
		// any way (overhead in the space above a face is sideways there), so the whole distance is put
		// across.
		return entity.position().add(mapped.distanceTo(entity.position()), 0, 0);
	}

	/**
	 * How far the entity is sent: as far as the game sends its kind (players 512 blocks), not cut to the
	 * player's view of chunks, when it is in another frame of the player's body: someone in orbit over a
	 * planet is farther overhead than the chunks round you reach, and is still to be seen.
	 */
	/** Whether the entity is in another layer of the Nether than the player (Phase 7d). */
	private boolean outercraft$otherLayer(ServerPlayer player) {
		return dev.outercraft.nether.NetherLayers.is(entity.level())
				&& dev.outercraft.nether.NetherLayers.layerAt(player.getZ()) != dev.outercraft.nether.NetherLayers.layerAt(entity.getZ());
	}

	@WrapOperation(method = "updatePlayer", at = @At(value = "INVOKE", target = "Ljava/lang/Math;min(II)I"))
	private int outercraft$fartherAcrossFrames(int entityRange, int viewRange, Operation<Integer> original, ServerPlayer player) {
		int range = original.call(entityRange, viewRange);
		if (outercraft$otherLayer(player)) {
			return entityRange;
		}
		return UniverseDimension.is(entity.level()) && Seams.between(player.getX(), player.getY(), player.getZ(), entity.getX(), entity.getY(), entity.getZ()) != null ? entityRange : range;
	}

	@WrapOperation(method = "updatePlayer", at = @At(value = "INVOKE", target = "Lnet/minecraft/server/level/ChunkMap;isChunkTracked(Lnet/minecraft/server/level/ServerPlayer;II)Z"))
	private boolean outercraft$seenFromOtherFrames(ChunkMap map, ServerPlayer player, int chunkX, int chunkZ, Operation<Boolean> original) {
		return original.call(map, player, chunkX, chunkZ) || outercraft$otherLayer(player)
				|| UniverseDimension.is(entity.level()) && Seams.between(player.getX(), player.getY(), player.getZ(), entity.getX(), entity.getY(), entity.getZ()) != null;
	}
}
