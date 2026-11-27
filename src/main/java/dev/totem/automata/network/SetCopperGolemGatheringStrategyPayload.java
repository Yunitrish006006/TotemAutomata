package dev.totem.automata.network;

import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.Identifier;

import java.util.UUID;

/** Server-authoritative request to change the gathering strategy. */
public record SetCopperGolemGatheringStrategyPayload(UUID golemId, String strategy, int revision)
        implements CustomPacketPayload {
    public static final Type<SetCopperGolemGatheringStrategyPayload> TYPE =
            new Type<>(Identifier.fromNamespaceAndPath("totem", "copper_golem_gathering_strategy"));
    public static final StreamCodec<FriendlyByteBuf, SetCopperGolemGatheringStrategyPayload> CODEC = StreamCodec.of(
            (buf, payload) -> { buf.writeUUID(payload.golemId()); buf.writeUtf(payload.strategy(), 32); buf.writeInt(payload.revision()); },
            buf -> new SetCopperGolemGatheringStrategyPayload(buf.readUUID(), buf.readUtf(32), buf.readInt()));

    @Override public Type<? extends CustomPacketPayload> type() { return TYPE; }
}
