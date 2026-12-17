# RFC-046 — Unified Board Page Provider

**Status** Rejected on 2026-09-13 · **Target version** `v2.3.0`

## Proposal

Introduce `IBoardPageProvider` to give `MultiblockBOMDialog` a common interface for local and team pages. The proposal used separate local, composite, and test providers injected into the dialog.

## Review outcome

- `ClientWorkspaceState` already works in headless tests, including `MultiblockBOMTest` and `WorkspaceCollaborationSyncTest`.
- Returning a `List<BoardPage>` from `getAllPages()` would require deserializing remote graphs up front. `TeamWorkspacePage` keeps the graph compressed until it is needed.
- The BOM dialog was the only consumer at the time of review.

## References

- [Multiplayer and network protocol](../en_us/spec/04_MULTIPLAYER_AND_NETWORK_PROTOCOL.md)
- [Original proposal and review](https://github.com/Lord-Zer0-ZA/GregTechCalculatorBoard/blob/8e40c24b63de2722a448b77c3f300333dd2b5b85/docs/rfc/RFC_046_BOARD_PAGE_PROVIDER_ABSTRACTION.md)
