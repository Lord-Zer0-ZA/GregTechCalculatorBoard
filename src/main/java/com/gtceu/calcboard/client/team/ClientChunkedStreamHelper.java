package com.gtceu.calcboard.client.team;

import com.gtceu.calcboard.api.team.TeamWorkspacePage.Settings;
import com.gtceu.calcboard.network.NetworkHandler;
import com.gtceu.calcboard.network.packet.c2s.C2SChunkedCommitPacket;
import net.minecraftforge.api.distmarker.Dist;
import net.minecraftforge.api.distmarker.OnlyIn;

import java.util.Arrays;
import java.util.UUID;
import java.util.function.Consumer;

/**
 * Client-side utility for safely chunking and uploading large page NBT payloads to the server.
 */
@OnlyIn(Dist.CLIENT)
public final class ClientChunkedStreamHelper {

    public static final int MAX_CHUNK_PAYLOAD_SIZE = 512 * 1024; // 512 KB

    private ClientChunkedStreamHelper() {}

    /**
     * Streams the committed page data to the server safely in 512KB chunks.
     */
    public static UUID commitPageSafely(UUID teamId, String pageId, String pageTitle, String folderPath,
                                        String pageType, String parentPageId, String parentModuleNodeId,
                                        int revision, String commitMessage, byte[] compressedNBT,
                                        int addedNodes, int modifiedNodes, int deletedNodes) {
        return commitPageSafely(NetworkHandler::sendToServer, teamId, pageId, pageTitle, folderPath, pageType,
                parentPageId, parentModuleNodeId, Settings.DEFAULT, revision, commitMessage, compressedNBT, addedNodes, modifiedNodes, deletedNodes);
    }

    static UUID commitPageSafely(Consumer<C2SChunkedCommitPacket> send, UUID teamId, String pageId, String pageTitle,
                                 String folderPath, String pageType, String parentPageId, String parentModuleNodeId,
                                 Settings settings, int revision, String commitMessage, byte[] compressedNBT,
                                 int addedNodes, int modifiedNodes, int deletedNodes) {
        byte[] payload = compressedNBT != null ? compressedNBT : new byte[0];
        UUID transferId = UUID.randomUUID();
        int totalChunks = Math.max(1, (int) Math.ceil((double) payload.length / MAX_CHUNK_PAYLOAD_SIZE));
        for (int i = 0; i < totalChunks; i++) {
            int start = i * MAX_CHUNK_PAYLOAD_SIZE;
            int end = Math.min(payload.length, start + MAX_CHUNK_PAYLOAD_SIZE);
            byte[] chunk = totalChunks == 1 ? payload : Arrays.copyOfRange(payload, start, end);
            send.accept(new C2SChunkedCommitPacket(
                    transferId, teamId, pageId, pageTitle, folderPath, revision, commitMessage,
                    i, totalChunks, chunk, addedNodes, modifiedNodes, deletedNodes,
                    pageType, parentPageId, parentModuleNodeId, settings
            ));
        }
        return transferId;
    }

    public static UUID commitPageSafely(UUID teamId, String pageId, String pageTitle, String folderPath, int revision,
                                        String commitMessage, byte[] compressedNBT,
                                        int addedNodes, int modifiedNodes, int deletedNodes) {
        return commitPageSafely(teamId, pageId, pageTitle, folderPath, "STANDARD", "", "", revision, commitMessage, compressedNBT, addedNodes, modifiedNodes, deletedNodes);
    }

    public static UUID commitPageSafely(UUID teamId, String pageId, String pageTitle, int revision,
                                        String commitMessage, byte[] compressedNBT,
                                        int addedNodes, int modifiedNodes, int deletedNodes) {
        return commitPageSafely(teamId, pageId, pageTitle, "", "STANDARD", "", "", revision, commitMessage, compressedNBT, addedNodes, modifiedNodes, deletedNodes);
    }
}
