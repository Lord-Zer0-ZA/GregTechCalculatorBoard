package com.gtceu.calcboard.network.packet.s2c;

import net.minecraft.network.FriendlyByteBuf;
import net.minecraftforge.api.distmarker.Dist;
import net.minecraftforge.fml.DistExecutor;
import net.minecraftforge.network.NetworkEvent;

import java.util.function.Supplier;

import javax.annotation.Nonnull;

public class S2CWorkspaceErrorPacket {

    private final int errorCode;
    private final @Nonnull String messageKey;
    private final boolean metadataOnly;

    public S2CWorkspaceErrorPacket(int errorCode, String messageKey) {
        this(errorCode, messageKey, false);
    }

    public S2CWorkspaceErrorPacket(int errorCode, String messageKey, boolean metadataOnly) {
        this.errorCode = errorCode;
        this.messageKey = messageKey != null ? messageKey : "gui.gtcalcboard.error.generic";
        this.metadataOnly = metadataOnly;
    }

    public S2CWorkspaceErrorPacket(FriendlyByteBuf buf) {
        this.errorCode = buf.readVarInt();
        this.messageKey = buf.readUtf(256);
        this.metadataOnly = buf.readBoolean();
    }

    public void encode(FriendlyByteBuf buf) {
        buf.writeVarInt(errorCode);
        buf.writeUtf(messageKey);
        buf.writeBoolean(metadataOnly);
    }

    public int getErrorCode() {
        return errorCode;
    }

    public @Nonnull String getMessageKey() {
        return messageKey;
    }

    public boolean isMetadataOnly() {
        return metadataOnly;
    }

    public void handle(Supplier<NetworkEvent.Context> ctxSupplier) {
        NetworkEvent.Context ctx = ctxSupplier.get();
        ctx.enqueueWork(() -> DistExecutor.unsafeRunWhenOn(Dist.CLIENT, () -> () -> ClientPacketHandler.handleError(this)));
        ctx.setPacketHandled(true);
    }
}
