package dev.outercraft.universe;

import java.util.ArrayList;
import java.util.List;

import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;

import dev.outercraft.OuterCraft;

/**
 * Sent to each player as they join: the full description of every body, including the seed of its
 * terrain and its orbit. With it the client can work out what any body looks like and where it is
 * at any moment without having its chunks, which is how far-away bodies get drawn. (Only each
 * body's own derived seed is sent, never the world seed.)
 */
public record UniversePayload(List<BodySpec> bodies) implements CustomPacketPayload {
	public static final Type<UniversePayload> TYPE = new Type<>(OuterCraft.id("universe"));

	public static final StreamCodec<FriendlyByteBuf, UniversePayload> CODEC = StreamCodec.ofMember(UniversePayload::write, UniversePayload::new);

	private UniversePayload(FriendlyByteBuf buf) {
		this(read(buf));
	}

	private static List<BodySpec> read(FriendlyByteBuf buf) {
		int count = buf.readVarInt();
		List<BodySpec> bodies = new ArrayList<>(count);

		for (int i = 0; i < count; i++) {
			int index = buf.readVarInt();
			String name = buf.readUtf(64);
			int halfWidth = buf.readVarInt();
			long seed = buf.readLong();
			int amplitude = buf.readVarInt();
			BodySpec.Kind kind = BodySpec.Kind.values()[buf.readVarInt()];
			Orbit orbit = buf.readBoolean()
					? new Orbit(buf.readVarInt(), buf.readDouble(), buf.readDouble(), buf.readDouble(), buf.readDouble(), buf.readDouble(), buf.readDouble())
					: null;
			double scale = buf.readDouble(), influence = buf.readDouble(), mu = buf.readDouble();
			Spin spin = new Spin(buf.readDouble(), buf.readDouble());
			bodies.add(new BodySpec(index, name, halfWidth, seed, amplitude, kind, orbit, scale, influence, mu, spin));
		}

		return List.copyOf(bodies);
	}

	private void write(FriendlyByteBuf buf) {
		buf.writeVarInt(bodies.size());

		for (BodySpec body : bodies) {
			buf.writeVarInt(body.index());
			buf.writeUtf(body.name(), 64);
			buf.writeVarInt(body.halfWidth());
			buf.writeLong(body.seed());
			buf.writeVarInt(body.terrainAmplitude());
			buf.writeVarInt(body.kind().ordinal());
			Orbit orbit = body.orbit();
			buf.writeBoolean(orbit != null);

			if (orbit != null) {
				buf.writeVarInt(orbit.parent());
				buf.writeDouble(orbit.semiMajorAxis()).writeDouble(orbit.eccentricity()).writeDouble(orbit.inclination());
				buf.writeDouble(orbit.ascendingNode()).writeDouble(orbit.periapsisArgument()).writeDouble(orbit.meanAnomalyAtEpoch());
			}

			buf.writeDouble(body.scale()).writeDouble(body.influence()).writeDouble(body.mu());
			buf.writeDouble(body.spin().rate()).writeDouble(body.spin().phase());
		}
	}

	@Override
	public Type<UniversePayload> type() {
		return TYPE;
	}
}
