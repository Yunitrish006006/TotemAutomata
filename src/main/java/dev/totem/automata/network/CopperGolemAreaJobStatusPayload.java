package dev.totem.automata.network;

import dev.totem.automata.copper.GolemAreaJobManager;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.Identifier;

import java.util.UUID;

/** Small, change-only status update for the currently viewed Copper Golem area job. */
public record CopperGolemAreaJobStatusPayload(
        UUID golemId, long sequence, boolean active, String phase,
        long scannedPositions, long selectionPositions, int candidateCount,
        int validatedCandidateCount, int selectedCandidateCount, int admittedTargetCount,
        int completedTargetCount, String targetDimension, int targetX, int targetY, int targetZ
) implements CustomPacketPayload {
    public static final Type<CopperGolemAreaJobStatusPayload> TYPE = new Type<>(
            Identifier.fromNamespaceAndPath("totem", "copper_golem_area_job_status"));
    public static final StreamCodec<FriendlyByteBuf, CopperGolemAreaJobStatusPayload> CODEC = StreamCodec.of(
            (buf, value) -> {
                buf.writeUUID(value.golemId()); buf.writeLong(value.sequence()); buf.writeBoolean(value.active());
                buf.writeUtf(value.phase(), 24); buf.writeVarLong(value.scannedPositions());
                buf.writeVarLong(value.selectionPositions()); buf.writeVarInt(value.candidateCount());
                buf.writeVarInt(value.validatedCandidateCount()); buf.writeVarInt(value.selectedCandidateCount());
                buf.writeVarInt(value.admittedTargetCount()); buf.writeVarInt(value.completedTargetCount());
                buf.writeUtf(value.targetDimension(), 128); buf.writeInt(value.targetX());
                buf.writeInt(value.targetY()); buf.writeInt(value.targetZ());
            },
            buf -> new CopperGolemAreaJobStatusPayload(buf.readUUID(), buf.readLong(), buf.readBoolean(),
                    buf.readUtf(24), buf.readVarLong(), buf.readVarLong(), buf.readVarInt(), buf.readVarInt(),
                    buf.readVarInt(), buf.readVarInt(), buf.readVarInt(), buf.readUtf(128), buf.readInt(),
                    buf.readInt(), buf.readInt()));

    public CopperGolemAreaJobStatusPayload {
        if (sequence < 0 || scannedPositions < 0 || selectionPositions < 0
                || selectionPositions > GolemAreaJobManager.MAX_SELECTION_VOLUME
                || scannedPositions > selectionPositions || candidateCount < 0 || validatedCandidateCount < 0
                || candidateCount > GolemAreaJobManager.MAX_RETAINED_CANDIDATES
                || validatedCandidateCount > candidateCount || selectedCandidateCount < 0
                || selectedCandidateCount > candidateCount || admittedTargetCount < 0
                || admittedTargetCount > GolemAreaJobManager.MAX_RETAINED_CANDIDATES
                || admittedTargetCount > selectedCandidateCount || completedTargetCount < 0
                || completedTargetCount > admittedTargetCount) {
            throw new IllegalArgumentException("Copper Golem area-job status is out of range");
        }
        if (active && !("scanning".equals(phase) || "validating".equals(phase) || "sorting".equals(phase)
                || "planning_drops".equals(phase) || "executing".equals(phase) || "ready".equals(phase)
                || "completed".equals(phase))) {
            throw new IllegalArgumentException("Unknown Copper Golem area-job phase");
        }
        if (!active) phase = "idle";
        if (targetDimension == null) targetDimension = "";
        if (targetDimension.length() > 128) throw new IllegalArgumentException("Target dimension is too long");
    }

    @Override public Type<? extends CustomPacketPayload> type() { return TYPE; }
}
