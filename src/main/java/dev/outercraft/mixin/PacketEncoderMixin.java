package dev.outercraft.mixin;

import io.netty.buffer.ByteBuf;
import io.netty.channel.ChannelHandlerContext;

import net.minecraft.network.PacketEncoder;
import net.minecraft.network.ProtocolInfo;
import net.minecraft.network.protocol.Packet;
import net.minecraft.network.protocol.PacketFlow;

import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/** Counts each packet's bytes as it is written out, for the performance pass (see {@link dev.outercraft.debug.Costs}). */
@Mixin(PacketEncoder.class)
abstract class PacketEncoderMixin {
	@Shadow
	@Final
	private ProtocolInfo<?> protocolInfo;

	@Inject(method = "encode(Lio/netty/channel/ChannelHandlerContext;Lnet/minecraft/network/protocol/Packet;Lio/netty/buffer/ByteBuf;)V", at = @At("RETURN"))
	private void outercraft$countSent(ChannelHandlerContext context, Packet<?> packet, ByteBuf out, CallbackInfo ci) {
		// (Written into a buffer of its own, from the start.)
		dev.outercraft.debug.Costs.packet(protocolInfo.flow() == PacketFlow.CLIENTBOUND ? "server" : "client", true, dev.outercraft.debug.Costs.nameOf(packet), out.writerIndex());
	}
}
