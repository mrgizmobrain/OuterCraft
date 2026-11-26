package dev.outercraft.client.mixin;

import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.core.SectionPos;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.level.entity.EntityTickList;

import dev.outercraft.universe.UniverseDimension;

/**
 * The server sends things in another frame of the body the player is at (another player in the space
 * overhead, say) whose chunks this client has not got (see {@code TrackedEntityMixin}). The game only
 * runs a client's entities in chunks it has, so they would stand still where they first came, though
 * the server says they move: they are run anyway, until they go (or their chunk comes and goes, when
 * the game takes them up as usual).
 */
@Mixin(ClientLevel.class)
abstract class ClientLevelEntitiesMixin {
	@Shadow
	@Final
	private EntityTickList tickingEntities;

	@Inject(method = "addEntity", at = @At("RETURN"))
	private void outercraft$runFromOtherFrames(Entity entity, CallbackInfo ci) {
		ClientLevel self = (ClientLevel) (Object) this;

		if (UniverseDimension.is(self) && !self.getChunkSource().hasChunk(SectionPos.blockToSectionCoord(entity.getBlockX()), SectionPos.blockToSectionCoord(entity.getBlockZ()))) {
			tickingEntities.add(entity);
		}
	}

	@Inject(method = "removeEntity", at = @At("HEAD"))
	private void outercraft$stopRunning(int id, Entity.RemovalReason reason, CallbackInfo ci) {
		Entity entity = ((ClientLevel) (Object) this).getEntity(id);

		if (entity != null) {
			tickingEntities.remove(entity);
		}
	}
}
