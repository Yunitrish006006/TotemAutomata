package dev.totem.automata.client;

import dev.totem.automata.network.CopperGolemAreaJobStatusPayload;
import net.fabricmc.fabric.api.client.networking.v1.ClientPlayNetworking;

import java.util.Objects;
import java.util.function.Consumer;

/** Clientbound routing for the small area-job status channel. */
public final class CopperGolemAreaJobStatusPayloadBridge {
    private static Consumer<CopperGolemAreaJobStatusPayload> consumer;
    private CopperGolemAreaJobStatusPayloadBridge() { }

    public static synchronized void register(Consumer<CopperGolemAreaJobStatusPayload> receiver) {
        Objects.requireNonNull(receiver, "receiver");
        if (consumer != null) {
            if (consumer != receiver) throw new IllegalStateException("Area-job status bridge already registered");
            return;
        }
        consumer = receiver;
        ClientPlayNetworking.registerGlobalReceiver(CopperGolemAreaJobStatusPayload.TYPE,
                (payload, context) -> context.client().execute(() -> consumer.accept(payload)));
    }
}
