package com.gtceu.calcboard.network.packet.s2c;

import net.minecraft.network.FriendlyByteBuf;
import net.minecraftforge.api.distmarker.Dist;
import net.minecraftforge.fml.DistExecutor;
import net.minecraftforge.network.NetworkEvent;

import java.util.UUID;
import java.util.function.Supplier;

/** Targeted graph acknowledgement or write rejection. Settings successes use their existing broadcast. */
public record S2CWorkspaceWriteResult(UUID teamId, String pageId, UUID requestId, int revision, String errorKey) {
    public S2CWorkspaceWriteResult(FriendlyByteBuf buf) {
        this(buf.readUUID(), buf.readUtf(256), buf.readUUID(), buf.readVarInt(), buf.readUtf(256));
    }

    public void encode(FriendlyByteBuf buf) {
        buf.writeUUID(teamId);
        buf.writeUtf(pageId, 256);
        buf.writeUUID(requestId);
        buf.writeVarInt(revision);
        buf.writeUtf(errorKey, 256);
    }

    public void handle(Supplier<NetworkEvent.Context> supplier) {
        NetworkEvent.Context ctx = supplier.get();
        ctx.enqueueWork(() -> DistExecutor.unsafeRunWhenOn(Dist.CLIENT, () -> () -> ClientPacketHandler.handleWriteResult(this)));
        ctx.setPacketHandled(true);
    }
}
