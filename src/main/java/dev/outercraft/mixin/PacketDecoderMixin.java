package dev.outercraft.mixin;

import java.util.List;

import io.netty.buffer.ByteBuf;
import io.netty.channel.ChannelHandlerContext;

import net.minecraft.network.PacketDecoder;
import net.minecraft.network.ProtocolInfo;
import net.minecraft.network.protocol.Packet;
import net.minecraft.network.protocol.PacketFlow;

import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/** Counts each packet's bytes as it is read in, for the performance pass (see {@link dev.outercraft.debug.Costs}). */
@Mixin(PacketDecoder.class)
abstract class PacketDecoderMixin {
	@Shadow
	@Final
	private ProtocolInfo<?> protocolInfo;

	/** How much was there to read before this packet (a decoder is used by its connection's thread alone). */
	@Unique
	private int outercraft$before;

	@Inject(method = "decode", at = @At("HEAD"))
	private void outercraft$before(ChannelHandlerContext context, ByteBuf in, List<Object> out, CallbackInfo ci) {
		outercraft$before = in.readableBytes();
	}

	@Inject(method = "decode", at = @At("RETURN"))
	private void outercraft$countReceived(ChannelHandlerContext context, ByteBuf in, List<Object> out, CallbackInfo ci) {
		if (!out.isEmpty() && out.getLast() instanceof Packet<?> packet) {
			dev.outercraft.debug.Costs.packet(protocolInfo.flow() == PacketFlow.SERVERBOUND ? "server" : "client", false, dev.outercraft.debug.Costs.nameOf(packet), outercraft$before - in.readableBytes());
		}
	}
}
