package com.gtceu.calcboard.client.team;

import com.gtceu.calcboard.network.packet.c2s.C2SChunkedCommitPacket;

import java.util.List;

public final class RecordingWorkspace extends ClientWorkspaceState {
    public RecordingWorkspace(List<C2SChunkedCommitPacket> uploads) {
        super(uploads::add);
    }
}
