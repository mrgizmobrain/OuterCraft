package dev.outercraft.mixin;

import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;

import com.llamalad7.mixinextras.injector.wrapmethod.WrapMethod;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;

import it.unimi.dsi.fastutil.longs.LongOpenHashSet;

import net.minecraft.server.level.DistanceManager;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.ChunkPos;

import dev.outercraft.tracking.BlockColumns;
import dev.outercraft.tracking.TicketsOf;
import dev.outercraft.universe.UniverseDimension;

/**
 * The game loads every chunk within view of a player: in the universe, only those worth having ({@link BlockColumns}).
 * (Those past a face's edge that turn out to have blocks are held by {@code ViewTickets}.)
 */
@Mixin(targets = "net.minecraft.server.level.DistanceManager$PlayerTicketTracker")
abstract class PlayerTicketTrackerMixin {
	@Shadow
	@Final
	DistanceManager this$0;

	/** The chunks that have, or are to have, a ticket. */
	@Unique
	private final LongOpenHashSet outercraft$held = new LongOpenHashSet();

	/** @param level how many chunks from the nearest player */
	@WrapMethod(method = "onLevelChange(JIZZ)V")
	private void outercraft$onlyWhatIsWorthHaving(long chunk, int level, boolean saw, boolean sees, Operation<Void> original) {
		ServerLevel world = ((TicketsOf) this$0).outercraft$level();

		if (world == null || !UniverseDimension.is(world)) {
			original.call(chunk, level, saw, sees);
			return;
		}

		boolean holds = sees && BlockColumns.always(UniverseDimension.universe(world), ChunkPos.getX(chunk), ChunkPos.getZ(chunk), level);
		boolean held = holds ? !outercraft$held.add(chunk) : outercraft$held.remove(chunk);
		original.call(chunk, level, held, holds);
	}
}
