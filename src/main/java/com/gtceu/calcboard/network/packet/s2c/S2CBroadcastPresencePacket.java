package com.gtceu.calcboard.network.packet.s2c;

import static java.util.Objects.requireNonNull;

import net.minecraft.network.FriendlyByteBuf;
import net.minecraftforge.api.distmarker.Dist;
import net.minecraftforge.fml.DistExecutor;
import net.minecraftforge.network.NetworkEvent;

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.function.Supplier;

import javax.annotation.Nonnull;

public class S2CBroadcastPresencePacket {

    public static class MemberPresence {
        private final UUID playerUUID;
        private final @Nonnull String playerName;
        private final @Nonnull String activePageId;
        private final boolean isEditing;

        public MemberPresence(UUID playerUUID, String playerName, String activePageId, boolean isEditing) {
            this.playerUUID = playerUUID;
            this.playerName = playerName != null ? playerName : "Player";
            this.activePageId = activePageId != null ? activePageId : "default";
            this.isEditing = isEditing;
        }

        public UUID getPlayerUUID() {
            return playerUUID;
        }

        public @Nonnull String getPlayerName() {
            return playerName;
        }

        public @Nonnull String getActivePageId() {
            return activePageId;
        }

        public boolean isEditing() {
            return isEditing;
        }
    }

    private final UUID teamId;
    private final List<MemberPresence> activeMembers;

    public S2CBroadcastPresencePacket(UUID teamId, List<MemberPresence> activeMembers) {
        this.teamId = teamId;
        this.activeMembers = activeMembers != null ? activeMembers : new ArrayList<>();
    }

    public S2CBroadcastPresencePacket(FriendlyByteBuf buf) {
        this.teamId = buf.readUUID();
        int count = buf.readVarInt();
        this.activeMembers = new ArrayList<>(count);
        for (int i = 0; i < count; i++) {
            UUID pId = buf.readUUID();
            String name = buf.readUtf(256);
            String page = buf.readUtf(256);
            boolean editing = buf.readBoolean();
            this.activeMembers.add(new MemberPresence(pId, name, page, editing));
        }
    }

    public void encode(FriendlyByteBuf buf) {
        buf.writeUUID(requireNonNull(teamId));
        buf.writeVarInt(activeMembers.size());
        for (MemberPresence m : activeMembers) {
            buf.writeUUID(requireNonNull(m.getPlayerUUID()));
            buf.writeUtf(m.getPlayerName());
            buf.writeUtf(m.getActivePageId());
            buf.writeBoolean(m.isEditing());
        }
    }

    public UUID getTeamId() {
        return teamId;
    }

    public List<MemberPresence> getActiveMembers() {
        return activeMembers;
    }

    public void handle(Supplier<NetworkEvent.Context> ctxSupplier) {
        NetworkEvent.Context ctx = ctxSupplier.get();
        ctx.enqueueWork(() -> DistExecutor.unsafeRunWhenOn(Dist.CLIENT, () -> () -> ClientPacketHandler.handlePresence(this)));
        ctx.setPacketHandled(true);
    }
}
