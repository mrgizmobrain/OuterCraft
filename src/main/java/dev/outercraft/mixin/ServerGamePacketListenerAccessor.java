package dev.outercraft.mixin;

import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Accessor;

import net.minecraft.server.network.ServerGamePacketListenerImpl;

/** Where the server last had a player's vehicle, which it checks the client's moves of it against (see {@link dev.outercraft.handoff.HandoffService}). */
@Mixin(ServerGamePacketListenerImpl.class)
public interface ServerGamePacketListenerAccessor {
	@Accessor("vehicleFirstGoodX")
	void outercraft$setVehicleFirstGoodX(double x);

	@Accessor("vehicleFirstGoodY")
	void outercraft$setVehicleFirstGoodY(double y);

	@Accessor("vehicleFirstGoodZ")
	void outercraft$setVehicleFirstGoodZ(double z);

	@Accessor("vehicleLastGoodX")
	void outercraft$setVehicleLastGoodX(double x);

	@Accessor("vehicleLastGoodY")
	void outercraft$setVehicleLastGoodY(double y);

	@Accessor("vehicleLastGoodZ")
	void outercraft$setVehicleLastGoodZ(double z);
}
