package com.gtceu.calcboard.network.packet.s2c;

import static java.util.Objects.requireNonNull;

import com.gtceu.calcboard.api.team.CommitLogEntry;
import com.gtceu.calcboard.api.team.TeamWorkspacePage;
import com.gtceu.calcboard.server.storage.TeamWorkspaceData;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraftforge.api.distmarker.Dist;
import net.minecraftforge.fml.DistExecutor;
import net.minecraftforge.network.NetworkEvent;

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.function.Supplier;

public class S2CSyncWorkspacePacket {

    private final UUID teamId;
    private final String teamName;
    private final int globalRevision;
    private final List<TeamWorkspacePage> pages;
    private final List<CommitLogEntry> commits;

    public S2CSyncWorkspacePacket(TeamWorkspaceData workspace) {
        this.teamId = workspace.getTeamId();
        this.teamName = workspace.getTeamName();
        this.globalRevision = workspace.getGlobalRevision();
        this.pages = new ArrayList<>(workspace.getPages());
        this.commits = new ArrayList<>(workspace.getCommitHistory());
    }

    public S2CSyncWorkspacePacket(UUID teamId, String teamName, int globalRevision, List<TeamWorkspacePage> pages, List<CommitLogEntry> commits) {
        this.teamId = teamId;
        this.teamName = teamName != null ? teamName : "Team Workspace";
        this.globalRevision = globalRevision;
        this.pages = pages != null ? pages : new ArrayList<>();
        this.commits = commits != null ? commits : new ArrayList<>();
    }

    public S2CSyncWorkspacePacket(FriendlyByteBuf buf) {
        this.teamId = buf.readUUID();
        this.teamName = buf.readUtf(256);
        this.globalRevision = buf.readVarInt();

        int pageCount = buf.readVarInt();
        this.pages = new ArrayList<>(pageCount);
        for (int i = 0; i < pageCount; i++) {
            String pageId = buf.readUtf(256);
            String pageTitle = buf.readUtf(256);
            int revision = buf.readVarInt();
            boolean hasLock = buf.readBoolean();
            UUID lockHolder = hasLock ? buf.readUUID() : null;
            String lockHolderName = hasLock ? buf.readUtf(256) : "";
            long lockExpires = hasLock ? buf.readLong() : 0L;
            byte[] data = buf.readByteArray();

            TeamWorkspacePage p = new TeamWorkspacePage(pageId, pageTitle, revision, data);
            p.setLockHolderUUID(lockHolder);
            p.setLockHolderName(lockHolderName);
            p.setLockExpiresTimestamp(lockExpires);
            this.pages.add(p);
        }

        int commitCount = buf.readVarInt();
        this.commits = new ArrayList<>(commitCount);
        for (int i = 0; i < commitCount; i++) {
            int rev = buf.readVarInt();
            boolean hasAuthor = buf.readBoolean();
            UUID author = hasAuthor ? buf.readUUID() : null;
            String authorName = buf.readUtf(256);
            long ts = buf.readLong();
            String pageId = buf.readUtf(256);
            String msg = buf.readUtf(1024);
            int add = buf.readVarInt();
            int mod = buf.readVarInt();
            int del = buf.readVarInt();
            this.commits.add(new CommitLogEntry(rev, author, authorName, ts, pageId, msg, add, mod, del));
        }

        if (buf.isReadable()) {
            for (int i = 0; i < pageCount && buf.isReadable(); i++) {
                this.pages.get(i).setFolderPath(buf.readUtf(256));
            }
        }
        if (buf.isReadable()) {
            for (int i = 0; i < pageCount && buf.isReadable(); i++) {
                String typeStr = buf.readUtf(64);
                this.pages.get(i).setPageType(com.gtceu.calcboard.api.storage.PageType.fromNameSafe(typeStr, com.gtceu.calcboard.api.storage.PageType.STANDARD));
                this.pages.get(i).setParentPageId(buf.readUtf(256));
                this.pages.get(i).setParentModuleNodeId(buf.readUtf(256));
            }
        }
    }

    public void encode(FriendlyByteBuf buf) {
        buf.writeUUID(requireNonNull(teamId));
        buf.writeUtf(teamName != null ? teamName : "Team Workspace");
        buf.writeVarInt(globalRevision);

        buf.writeVarInt(pages.size());
        for (TeamWorkspacePage p : pages) {
            buf.writeUtf(requireNonNull(p.getPageId()));
            String title = p.getTitle();
            buf.writeUtf(title != null ? title : "Page");
            buf.writeVarInt(p.getPageRevision());
            UUID lockHolder = p.getLockHolderUUID();
            buf.writeBoolean(lockHolder != null);
            if (lockHolder != null) {
                buf.writeUUID(lockHolder);
                String lockHolderName = p.getLockHolderName();
                buf.writeUtf(lockHolderName != null ? lockHolderName : "");
                buf.writeLong(p.getLockExpiresTimestamp());
            }
            byte[] data = p.getCompressedGraphData();
            buf.writeByteArray(data != null ? data : new byte[0]);
        }

        buf.writeVarInt(commits.size());
        for (CommitLogEntry c : commits) {
            buf.writeVarInt(c.getRevision());
            UUID author = c.getAuthorUUID();
            buf.writeBoolean(author != null);
            if (author != null) {
                buf.writeUUID(author);
            }
            buf.writeUtf(c.getAuthorName());
            buf.writeLong(c.getTimestamp());
            buf.writeUtf(c.getPageId());
            buf.writeUtf(c.getMessage());
            buf.writeVarInt(c.getAddedNodes());
            buf.writeVarInt(c.getModifiedNodes());
            buf.writeVarInt(c.getDeletedNodes());
        }

        for (TeamWorkspacePage p : pages) {
            buf.writeUtf(p.getFolderPath());
        }
        for (TeamWorkspacePage p : pages) {
            buf.writeUtf(p.getPageType().name());
            buf.writeUtf(p.getParentPageId());
            buf.writeUtf(p.getParentModuleNodeId());
        }
    }

    public UUID getTeamId() {
        return teamId;
    }

    public String getTeamName() {
        return teamName;
    }

    public int getGlobalRevision() {
        return globalRevision;
    }

    public List<TeamWorkspacePage> getPages() {
        return pages;
    }

    public List<CommitLogEntry> getCommits() {
        return commits;
    }

    public void handle(Supplier<NetworkEvent.Context> ctxSupplier) {
        NetworkEvent.Context ctx = ctxSupplier.get();
        ctx.enqueueWork(() -> DistExecutor.unsafeRunWhenOn(Dist.CLIENT, () -> () -> ClientPacketHandler.handleSyncWorkspace(this)));
        ctx.setPacketHandled(true);
    }
}
