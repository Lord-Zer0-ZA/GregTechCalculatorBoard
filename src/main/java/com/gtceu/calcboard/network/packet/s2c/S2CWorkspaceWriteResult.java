package com.gtceu.calcboard.network.packet.s2c;

import net.minecraft.network.FriendlyByteBuf;
import net.minecraftforge.api.distmarker.Dist;
import net.minecraftforge.fml.DistExecutor;
import net.minecraftforge.network.NetworkEvent;

import javax.annotation.Nonnull;
import java.util.UUID;
import java.util.function.Supplier;

import static java.util.Objects.requireNonNull;

/** Targeted graph acknowledgement or write rejection. Settings successes use their existing broadcast. */
public record S2CWorkspaceWriteResult(UUID teamId, String pageId, UUID requestId,
                                      int revision, @Nonnull String errorKey) {
    public S2CWorkspaceWriteResult(FriendlyByteBuf buf) {
        this(buf.readUUID(), buf.readUtf(256), buf.readUUID(), buf.readVarInt(), buf.readUtf(256));
    }

    public void encode(FriendlyByteBuf buf) {
        buf.writeUUID(requireNonNull(teamId));
        buf.writeUtf(requireNonNull(pageId), 256);
        buf.writeUUID(requireNonNull(requestId));
        buf.writeVarInt(revision);
        buf.writeUtf(errorKey, 256);
    }

    public void handle(Supplier<NetworkEvent.Context> supplier) {
        NetworkEvent.Context ctx = supplier.get();
        ctx.enqueueWork(() -> DistExecutor.unsafeRunWhenOn(Dist.CLIENT, () -> () -> ClientPacketHandler.handleWriteResult(this)));
        ctx.setPacketHandled(true);
    }
}
