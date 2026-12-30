# GregTech Calculator Board code review

Reviewed 18 December 2026 against `cf0d7fd` and the working tree, including the in-progress compound generator changes. The findings below preserve the original review evidence and record fixes as they land.

**Fix the loss of saved work first.** Local save recovery (1) and team rename and move protection (2) are verified in-game. Fixes 3–8 passed automated tests and await live multiplayer verification.

**Update on 29 December.** Items 1–52 have fixes. Live two-player checks remain pending.

**Update on 30 December.** [Recipe review items 53–63](#recipe-correctness-on-30-december-2026) and [flow follow-ups 64–66](#flow-follow-ups-on-30-december-2026) are fixed.

## Next review cycle

The goal is to establish when players can trust the board's rates and totals. At `65abf65`, all 66 findings have fixes and 1,698 tests passed on each viewer profile. The JEI tests also load EMI. Live pack measurements and two-player checks remain outstanding. Give this work priority over new features. Any risk of losing player edits still takes precedence.

**First milestone.** Before another broad code review, run [one deterministic GTCEu recipe](TEST_CHECKLIST.md#first-machine-comparison) in a disposable Forge GameTest world. Compare the operating machine's inventory changes, elapsed ticks and energy use with the calculator. Demonstrate that a deliberate mismatch fails the test. This harness is planned and has no recorded results yet.

1. **Build gameplay coverage in stages.** Follow the [five-phase plan](TEST_CHECKLIST.md#gameplay-automation-plan) from one machine to production lines, client imports, two-player sessions and full Star Technology factories. Use [independent pack measurements](TEST_CHECKLIST.md#reference-factory-check) to validate pack-specific overrides.
2. **Expand generated graph tests.** Extend `RandomFlowGraphGenerator` and `FlowSolverPropertyBasedFuzzTest`, which already cover arithmetic safety, termination, closed loops and junction balance. Use reproducible seeds across thousands of graphs. Check the properties below.
3. **Run the [dedicated server checks](TEST_CHECKLIST.md#5-dedicated-server--multiplayer-safety).** Use two clients and verify both players' edits after a restart. Record which cases passed, failed or could not be run.
4. **Review complex interactions.** Combine per-tick inputs, chance boosts, overclocking, recycling loops and compound machines. Compare a primed loop's steady rate separately from its startup inventory. Check the Basic Compound Generator at different controller tiers and dynamo slice counts.
5. **Refactor after coverage.** Use recurring failures to identify fragile code. Capture the behavior in tests before changing its structure and rerun the same reference cases afterward.

### Properties to check

- For each material at steady state, reconcile production and imports with consumption, exports, discarded material and usable surplus. Include external sources and drains explicitly. Count transfers between pages once at each end.
- On fully wired inputs with finite supply, actual consumption cannot exceed supply. Check every wire cap and the sum of allocations from each output.
- Save and reload the graph through NBT. Compare selected ingredients, wire settings, rates and totals. Undo and redo should restore the corresponding graph states.
- Rebuild equivalent graphs in different node insertion orders while preserving priorities and explicit tie-breaking rules. Compare rates with a tolerance that still detects missing tiny flows.

For a failure, record the build, seed or factory setup, expected and observed values with units, and the smallest reproducer. Add confirmed findings below as numbered items starting at 67. Keep unrun checks separate from confirmed bugs.

## Scope and evidence

I traced personal saves, team synchronization, graph editing and history, page management, solver outputs, AE2 estimates and the web dashboard. The examples assume ordinary use with multiple pages, a nested module or two teammates editing at different times. The performance estimates count operations, not elapsed time.

In the original 18 December review, **Reproduced** means a Java 17 JShell check against the existing compiled classes in a temporary working directory. The checks used the project's Minecraft test bootstrap where needed. Forge logged a SimpleChannel handler error during setup. All five local checks returned the results shown below. The binaries were not rebuilt. **Source review** means the behavior follows from the referenced paths and still needs a runtime test. No multiplayer session, live game, full Gradle suite or performance benchmark was run.

Source references are relative to [the Java package](../src/main/java/com/gtceu/calcboard/). Test names refer to [the test package](../src/test/java/com/gtceu/calcboard/).

## Must fix

### 1. Protect the original save after a failed load

**Status: Fixed and verified.** Failed loads block writes to the affected file until a successful retry. Page decoding completes before the live pages are replaced. The board offers a retry after the user restores the file.

**Verification.** In a disposable single-player world, the truncated save matched its original checksum after both board close and logout. Retry restored the original board, and a subsequent edit survived rejoining. The initial setup created a save in a fresh world. `BoardSaveRecoveryTest` also covers a malformed second page. All 1,571 Gradle tests passed.

**Source review** · `api/storage/BoardManager.java:103–143,311–381`, `api/storage/BoardPageManager.java:578–612`, `client/event/ClientForgeEvents.java:93,138`, `client/gui/BoardScreen.java:1044`

Reload resets the board. Then `ensureLoaded` sets `autoLoaded` before reading and ignores the false result from `loadFromFile`. An unreadable file leaves defaults in memory. An exception partway through decoding pages can leave a partial board. Logout or screen close can then replace the original. The temporary file protects against interrupted writes, but a successful write of the wrong data still destroys the recovery copy.

- **Fix** Track load failure for the affected file. Block automatic replacement in the shared save path, including direct screen saves. Surface the failure and allow retry or saving elsewhere. Decode pages into a temporary collection before replacing live pages. A genuinely missing file should still initialize normally.
- **Check** Use a truncated compressed file and a failure on page two. Open, close and log out. Compare the original bytes, then repair the file and verify retry works. Also test a first launch with no file.

### 2. Keep team renames and moves from overwriting newer work

**Status: Fixed and verified.** Page renames from the drawer and tab bar, page moves, and folder changes send metadata only. The server applies folder changes to its current page list after checking all affected locks. It broadcasts the new titles and paths while keeping the graph revision intact. Graph commits keep the stored page metadata and stream stored graph data. Clients discard stale compressed bytes alongside the decoded graph when a graph revision changes.

**Verification.** All 1,574 Gradle tests passed. Automated coverage exercises a stale client rename after a teammate saves a unique node, a folder move with a locked descendant, folder removal, and tab rename acknowledgment. In a two-client local multiplayer test, the server's saved commit history records Bob adding a Gas Turbine (Benzene), followed by Alice renaming the page and moving both the page and its containing folder. Both clients showed the moves. After a server save, `Rename Test Updated` and the other page in the moved folder were at `New Folder/New Folder2`. The test page remained at revision 2 with the same Gas Turbine node ID recorded before the moves.

**Source review** · `client/team/ClientWorkspaceState.java:310–327,362–383,428–433`, `client/gui/widget/PageBrowserDrawer.java:853–906,1064–1070`, `network/packet/c2s/C2SCommitWorkspacePacket.java:117–141,167–173`

Alice views page P at revision 4 and switches away. Bob saves revision 5. Alice receives metadata that removes her decoded graph and advances P's revision, but the compressed bytes still describe revision 4. Renaming P sends those bytes with revision 5. The server's revision check passes and stores the old graph as revision 6.

- **Fix** Send only the changed metadata for rename and move. Preserve the server's graph and hierarchy and broadcast the stored graph if a refresh is needed. Sending empty bytes alone is insufficient because the current broadcast sends the incoming payload. Invalidate old compressed bytes together with the decoded cache. Apply this to folder operations and tab renames too.
- **Check** Run the sequence with a unique node added by Bob. Verify that the server, Alice and a third viewer all retain it. Repeat with an unloaded page and a move of an entire folder.

### 3. Keep unsaved edits through a rejected or delayed commit

**Source review** · `client/team/ClientWorkspaceState.java:116–137,362–383,428–433`, `network/packet/s2c/ClientPacketHandler.java:88–117`, `network/packet/s2c/S2CWorkspaceErrorPacket.java`

Autosave clears the dirty flag immediately after sending. The error packet carries no page ID. If a revision conflict for A arrives after the user starts editing B, the handler clears B's dirty flag and requests fresh data for B. A metadata refresh can also discard A's only edited graph. Settings rollback can affect unrelated pending pages.

- **Fix** Retain the submitted snapshot and base revision until the server acknowledges that edit. Associate success and failure with the team, page and operation. Clear only the acknowledged edit, preserving any later changes. Keep a rejected draft available for retry or a local copy before applying remote data.
- **Check** Delay A's response, edit B, then deliver a conflict for A. Both drafts must survive. Test a denied lock, a failed settings change and a successful response arriving after another edit.

**Status · Automated tests passed on StarT/EMI, 23 December 2026. Awaiting live multiplayer verification.** The original regression cleared B's dirty flag and discarded A's node when A's revision changed. Both drafts now survive. Direct and chunked writes share the server revision check. Protocol `2.4.0` identifies replies by team, page and request ID. Update modded clients and servers together.

The client keeps the live draft, submitted bytes and base revision until the matching reply. Acknowledging an older edit leaves later edits dirty. A second save waits for the first reply. Settings changes on a page also wait for prior settings replies and roll back independently. Generic workspace errors no longer change drafts or settings.

**Recovery** · Reopen the affected team page. After a temporary lock denial, leave the page again to retry. A revision conflict keeps the original base to prevent overwriting a teammate's work. Use the blueprint export on the affected page to keep a copy before disconnecting. Drafts live in client memory and disconnect clears them. There is no automatic merge.

**Verification** · All 1,603 tests passed on StarT/EMI. `WorkspaceSaveOrderingTest` runs by default and covers delayed conflict, late and duplicate success, further edits, lock denial, manual save, queued saves and settings isolation. `WorkspaceMetadataUpdateTest` checks server revision decisions and request IDs. `NetworkPacketSerializationTest` checks packet round trips. The tests bypass Forge delivery. A live two-player test of locks, transfers and recovery remains outstanding.

### 4. Capture the module page tree before Delete or Cut

**Status · Automated tests passed on StarT/EMI. In-game and live multiplayer checks pending.** Delete and Cut now capture owned module pages before removing nodes. Undo restores parents first and redo removes descendants first. History belongs to the edited graph so switching between team and personal boards keeps their undo stacks separate. When team data is stale or unavailable, the operation stops before changing the selection or clipboard.

**Verification** — Four new selection tests reproduced the original failures. Local undo left only the root and team deletion left a grandchild behind. Both workspaces now pass Delete and Cut followed by undo, redo and undo. Two more tests cover stale child data and team history across page wrappers. All 1,621 tests passed. Server deletes and restores still travel as separate requests. Check delivery with two players.

**Reproduced** · `client/gui/BoardSelectionModel.java:270–288,412–430`, `client/gui/action/BoardActionHandler.java:175–191,242`, `api/history/command/RemoveNodesCommand.java:28–76`

The UI removes the subpage before constructing the command that looks it up. Replaying that order with a registered local child returned page present before deletion and page absent after undo. The command looks only in the local board. Removing a page also prunes nested children.

- **Fix** Capture the affected page tree before mutation and pass it through the existing command constructor. Restore parents before children through `WorkspacePageRegistry`, and use the same workspace for redo. Share this ordering between selection removal and the single-node action.
- **Check** Extend `SubPageModuleUndoRedoBugTest` and `TeamSubPageModuleIntegrationTest` with Delete and Cut followed by undo, redo and undo. Open the child and grandchild and check their contents, parent links and page counts. Existing grouping tests exercise a different command.

### 5. Give pasted modules their own pages

**Status · Automated tests passed on StarT/EMI. In-game and live multiplayer checks pending.** Copy and Cut snapshot the registered module tree. Missing, stale or cyclic page references stop the operation before Cut removes anything. Each paste or duplicate creates independent pages in the destination workspace. Undo removes those pages and redo restores them. Existing saves with shared page IDs are unchanged.

**Verification** — Six new tests in `TeamSubPageModuleIntegrationTest` cover repeated nested paste after Cut, personal board serialization and reload, editing and deleting the original, cross-workspace paste in both directions, missing and cyclic links, compound frames and expansion of two copies. The expansion regression originally found only two distinct IDs for three machines. All 1,627 tests passed. Team page writes still use separate requests. Check persistence on a second client after reconnecting.

**Reproduced** · `api/storage/NodeClipboard.java:120–152,195–226`, `api/model/role/SubPageModuleNodeRole.java:353–370`, `client/gui/BoardNavigationHandler.java:176–216`

A pasted node got a fresh node ID but retained the original subpage ID, `sample`. Navigation opens by that ID. Two copies can edit the same page, and deleting one can remove the other's destination. Cutting before pasting can remove the destination altogether.

- **Fix** Capture referenced pages when copying. On paste, allocate fresh page IDs, remap parent page and module IDs and register the cloned pages in the destination workspace. Include them in paste undo and redo. If the source is unavailable, report it before cutting.
- **Check** Paste twice, edit one child, delete the original and reopen both copies after saving. Repeat across pages and with nested modules. Check that undoing paste removes only the new pages.

### 6. Preserve module identity during team autosave

**Source review** · `client/team/ClientWorkspaceState.java:116–133,581–585`, `client/team/ClientChunkedStreamHelper.java:56–65`, `network/packet/c2s/C2SChunkedCommitPacket.java:213–227`

**Status · Automated tests passed on StarT/EMI, 23 December 2026. Awaiting live multiplayer verification.** Items 2 and 3 already protected existing server metadata and supplied the hierarchy on draft uploads. Manual saves to inactive pages now use the same metadata as autosaves. Direct page creation in the browser still creates standard pages. Both packet paths preserve the server hierarchy on content edits.

`WorkspaceMetadataUpdateTest` checks single and split uploads, page switching before acknowledgement, server NBT reload and client metadata refresh. It verifies the saved node, folder, module type and both parent IDs. All 1,629 tests passed. Previously lost links are not reconstructed.

Creation passes the module type and both parent IDs. Autosave uses an overload that substitutes `STANDARD` and empty parents. The server writes all three fields, so editing a module can turn it into a root page and break return-to-parent navigation.

- **Fix** Use the existing full overload with the page's actual fields. Preserve hierarchy on the server for ordinary content edits. Audit the equivalent defaults in the direct commit path.
- **Check** Create a team module, edit it, switch pages and reconnect. Assert type, both parent IDs and folder through a single chunk and multiple chunks.

### 7. Separate damaged graph data from an intentionally empty page

**Source review** · `api/storage/BlueprintCodec.java` methods `compressTag` and `decompressTag`, `client/team/ClientWorkspaceState.java:125–134,362–384`

**Status · Automated tests passed on StarT/EMI, 23 December 2026. Awaiting live multiplayer verification.** Team graph decoding now checks the gzip trailer, NBT root and graph lists before replacing the cached graph. Zero-length payloads still represent intentional empty pages. A metadata update invalidates the old compressed data while keeping the previous graph under its original revision. Failed loads block edits and uploads. Click **Retry Load** on the team tab to fetch the full payload again. Encoding failures leave the draft dirty and send nothing.

**Verification** · All 1,610 tests passed. The seven cases in `WorkspaceGraphRecoveryTest` cover truncated payloads, full sync, malformed graph tags, failed serialization, metadata arriving first, initial load failure and dirty drafts. The four translation files have matching keys. The retry UI and two-player delivery still need the [multiplayer smoke test](TEST_CHECKLIST.md#5-dedicated-server--multiplayer-safety). Retrying cannot repair damaged server storage.

A compression failure returns empty bytes. A decompression failure returns an empty tag. The client can cache a blank graph as current even when decoding failed, so a subsequent request for that revision is skipped. An edit made on the blank graph can replace the real contents.

- **Fix** Propagate codec failures to the team caller. Abort failed uploads and keep the draft dirty. Decode incoming data before updating the cached graph, bytes or revision. Keep the prior graph available and show a retry action. Preserve the existing deliberate empty-page case.
- **Check** Send truncated nonempty data after a valid revision, then resend valid data for the same new revision. The first must leave the old graph intact and the second must load. Check that a failed encoder sends nothing.

### 8. Keep team state separate when membership changes

**Source review** · `server/storage/TeamWorkspaceData.java:34`, `client/team/ClientWorkspaceState.java:341–358,397–456,696–713`, `network/packet/c2s/C2SCommitWorkspacePacket.java:92–120`

**Status · Automated tests passed on StarT/EMI. Awaiting live multiplayer verification.** A team switch clears cached pages, locks, pending settings, partial downloads, viewports, history and presence. Unsaved drafts stay with their original team until disconnect. Protocol `2.4.0` tags page data, chunks, lock results and history with the team ID. The server checks current membership before broadcasts, writes and lock operations.

**Verification.** All 1,615 tests passed. `WorkspaceGraphRecoveryTest` switches teams at the same page ID and revision, delays old replies and returns to an unsaved draft. `ServerChunkedPayloadAssemblerTest` reuses an upload ID across teams. The open-board heartbeat and UI still need a live check.

Every team starts with `page_main`. When metadata changes directly from one nonempty team ID to another, matching page IDs and revisions can reuse the previous team's graph. A cache hit suppresses a refresh. The direct commit path also resolves the sender's current team without comparing the packet team, unlike the chunked path.

- **Fix** Invalidate team-specific caches, locks, pending transfers and settings on identity change. Keep outstanding drafts associated with their original team. Reject delayed writes for a different team, following the existing chunked commit check. Scope incoming page data to the team or session as well.
- **Check** Switch directly between two teams with different graphs at the same page ID and revision. Delay a response from the first team. No old graph should appear or be saved in the second workspace.

### 9. Keep the complete compound machine in Cut history

**Source review** · `client/gui/BoardSelectionModel.java:227–262,378–430`, `api/storage/NodeClipboard.java:79–90,156–173`, `api/model/FlowGraph.java:325–389`

**Status · All 1,632 StarT/EMI tests passed. In-game and multiplayer checks pending.** Cut and Delete now collect the same layers, frames and incident wires before removal. Cutting the frame alone also copies all layers. Undo restores the ordered membership of affected frames.

`SelectionRemovalTest` reproduced all three failures before the fix. It checks a layer cut with a weighted external wire on its sibling, a frame-only cut, clipboard contents, repeated undo and redo, and membership after removing an ordinary shared-pool node.

Select one layer of a compound machine. Clipboard copy expands the selection to siblings, while Cut records only explicitly selected nodes, frames and wires. Removing one layer deletes the entire group. Undo can restore just one layer and omit connections on the others.

- **Fix** Reuse Delete's expanded set of nodes, frames and incident edges for Cut. Capture surviving frame memberships too, since removal mutates those frames and adding a node alone does not restore membership.
- **Check** Cut a single layer with a wire on a different layer. Undo and compare every sibling, the frame and external wires. Repeat with a single ordinary node inside a shared machine pool.

### 10. Preserve wire weights when endpoints change

**Reproduced for paste** · `api/storage/NodeClipboard.java:275–286`, `api/solver/FlowGraphModuleHandler.java:371,400,457,486,862,871`, `api/model/FlowGraph.java:110–133,565–568`

**Status · All 1,634 StarT/EMI tests passed. In-game and multiplayer checks pending.** Paste now uses the same remapped wire for graph insertion and history. Module grouping, expansion and double-click junction insertion preserve the wire settings when either endpoint changes. Previously lost weights cannot be inferred from existing saves.

`WireRemappingTest` reproduced the paste and grouping failures. It verifies limits, priorities, weights and allocations of 1.5, 0.5 and 0 from a supply of 2 after paste and redo, while grouped and after expansion. It also checks incoming and outgoing module pins. Verify double-click insertion in game.

A copied wire with limit 2, priority 4 and weight 3 came back with weight 1. The six-argument constructor supplies that default. Module boundary rewiring uses the same overload. Weighted branches can change throughput when the user rearranges the board.

- **Fix** Construct one remapped edge with all seven fields and use it for both graph insertion and history. Carry weight through grouping and expansion. The recipe-switch remapping in `api/model/FlowGraph.java:1023,1039` already preserves it.
- **Check** Compare a weighted 3-to-1 split before and after paste, undo and redo, and group then expand. Assert the edge fields and calculated rates, including a zero-weight branch.

### 11. Scale the same ingredient that determined batch duration

**Status: Fixed and verified.** The batch calculator resolves a single reference for both duration and quantity, preferring the exact ingredient and falling back to a compatible alternative.

**Verification.** All 1,574 Gradle tests passed. `BatchRunSolverTest` covers input and output targets that appear after a compatible entry and a target resolved through an alias. In the Forge dev client, an imported test blueprint used compatible input and output pairs at 5 and 10 ingots per second. A target of 100 copper took 20 seconds and required 200 iron, while 100 iron took 10 seconds and required 50 copper. A target of 100 gold took 20 seconds and projected 200 netherite alongside the 100 gold.

**Reproduced** · `api/solver/BatchRunSolver.java:77–129`, `client/gui/dialog/BatchRunCalculatorDialog.java:148`

Using two alternative inputs in insertion order A then B, A consumes 10/s and B consumes 5/s. Selecting 100 B correctly gives 20 seconds. The result returned **100 A and 100 B**. The required amounts are **200 A and 100 B**. Rate lookup prefers exact B, but scaling assigns the requested amount to the first compatible entry, A.

- **Fix** Resolve one reference key, exact first and alternative second. Use that key for both rate lookup and the exact amount override. Scale every other row normally.
- **Check** Extend `BatchRunSolverTest.testMultipleAlternativeAliasesScaling` to select the second entry. Reverse insertion order and test output mode too. Keep the existing fallback for a reference absent from the map.

## Should fix

### 12. Account for every material in the global balance

**Status · All 1,636 StarT/EMI tests passed. In-game and multiplayer checks pending.** The dashboard and contribution popup now use the selected ingredient type and ID. `GraphSerializationTest` reproduced the missing 5/s input and verifies one-page parity, reversed input and page order, overlapping alternatives and contribution totals. Two pages contributing 0.00008/s each now count as 0.00016/s before the balance tolerance is applied.

**Source review** · `api/solver/GlobalBalanceAggregator.java:75–130,150–190`, `api/solver/FlowSummaryAggregator.java:350–398`, `client/gui/dialog/GlobalBalanceDashboardDialog.java:131`

The page summary retains distinct selected IDs. The global summary deduplicates compatible keys, then reads only the first matching rate. With A and B from finding 11, a single selected page can contribute 10/s or 5/s instead of accounting for both. Compatibility can overlap, so it also makes a poor grouping rule.

- **Fix** Accumulate each map entry once by selected type and ID, as the page summary does. If the dashboard deliberately groups substitutes, add every contribution to a defined group and retain its source breakdown. Use keyed lookups to avoid repeated full scans.
- **Check** Compare a one-page dashboard with the page summary. Reverse input and page order. Verify that totals equal the sum of contributions, including overlapping alternatives.

### 13. Distinguish unloaded team pages from broken junctions

**Status · All 1,637 StarT/EMI tests passed. Live multiplayer and visual checks pending.** The client requests linked sources once per pending revision and refreshes the board summary when an inactive page arrives. The board and web view distinguish pending sources from missing junctions. `CrossPageJunctionFlowTest` reproduced the false warning and now verifies that both load orders allocate 60/s, stale replies cannot restore old rates and a confirmed empty source triggers the warning.

**Source review** · `client/gui/BoardScreen.java:398–415`, `client/team/ClientWorkspaceState.java:214–235,310–327,445–456`, `api/solver/WorkspaceFlowCoordinator.java:332–353`

On a fresh connection, metadata can describe every page while only the active graph has arrived. The page adapter creates empty graphs for missing data. The coordinator cannot find an upstream junction in that placeholder and records a broken link. Visiting the source page can change the result without any edits.

- **Fix** Request linked source pages using the existing revision-aware fetch path. Deduplicate pending requests and recompute dependent summaries on arrival. Show a pending state until the needed revision is loaded. Reserve broken-link warnings for a confirmed absence.
- **Check** Join on a consumer page without opening its producer. Compare the settled result with opening the producer first. Then remove the actual source node and verify the warning.

### 14. Send team page settings to late joiners

**Status · All 1,639 StarT/EMI tests passed. Live multiplayer pending.** Workspace metadata now carries each page’s voltage tier and automatic hatch setting. `WorkspaceSaveOrderingTest` reproduced the missing tier and verifies a save reload, packet round trip and legacy defaults. Current metadata updates the rollback values for a pending edit without replacing the local selection. Older revisions cannot reset either setting.

**Source review** · `api/team/TeamWorkspacePage.java:222–231`, `server/storage/TeamWorkspaceData.java:113–142`, `network/packet/c2s/C2SRequestWorkspacePacket.java:60–78`, `client/team/ClientWorkspaceState.java:230–242,414–433`

The server persists voltage tier and automatic hatch selection. Live changes are broadcast separately. Initial metadata omits both fields and the page stream contains the graph. A new client can therefore create the page with default settings even after another player saved different values.

- **Fix** Include both settings in initial synchronization and apply them to the remote page before constructing the editor view. Use the existing metadata extension pattern or send the existing settings update on join. Preserve defaults for older saves.
- **Check** Set a nondefault tier and disable automatic hatches. Join with a second client, reconnect after a server restart and compare settings without touching the controls.

### 15. Use solver allocations in the web dashboard

**Status · All 1,641 StarT/EMI tests passed.** Web exports build one edge index and share each output port’s allocation across its wires. `BoardJsonSerializerTest` reproduced 5/s instead of 10/s on the priority wire and 999,999/s instead of 7/s for infinite supply. It checks tooltip parity for both cases, caps, weights and unequal demand. Live browser, in-game and multiplayer checks remain pending.

**Timing.** One 10/s output feeding 1,000 consumers demanding 10/s each took a median 19.3 ms before and 12.0 ms after for full JSON serialization. Each local run used six warmups and 15 timed exports. This excludes transport and rendering.

**Source review** · `client/web/BoardJsonSerializer.java:318–365`, `client/gui/render/BoardTooltipRenderer.java:356`, `api/solver/FlowEdgeAllocator.java:162–201,750–775,923–983`

For 10 units/s and two equally weighted consumers each demanding 10/s, a higher priority gives one consumer first claim. The web calculation splits 5 and 5 regardless of priority. It also scans all edges for every edge, about one million comparisons for 1,000 wires before other work.

- **Fix** Use the allocator that supplies the in-game tooltip. Build its edge index once per export and reuse allocations by output port where possible. Remove the web-only split calculation after checking reroutes.
- **Check** Compare serialized rates with tooltips for priorities, caps, unequal demand, infinite supply and weighted splits. Measure export time on a large fan-out board before and after.

### 16. Include subtick batches in AE2 throughput estimates

**Fixed.** Page bottlenecks and plan timing use parallelism × machine count × batches per tick. Only the final partial cycle rounds up. A zero-capacity machine blocks the estimate and the AE2 confirmation panel identifies the affected page.

**Verified.** Before the fix, four batches took four ticks at four per tick and an undersized generator showed a one-second ETA. The evaluator tests now cover 1, 4 and 5 batches in 1, 1 and 2 ticks, fractional machine counts, a change of bottleneck and a blocked plan after packet round trip. All 1,644 StarT/EMI tests and Eclipse null analysis passed. The packet still carries a rounded parallel count for display. Live AE2 and multiplayer checks remain pending.

**Source review** · `api/type/OverclockMode.java:65–74`, `api/model/NodePerformanceHelper.java:64–79`, `integration/ae2/evaluator/PageDurationEvaluator.java:34–64`, `integration/ae2/evaluator/Ae2CraftingPlanEvaluator.java:135–150`

The board multiplies cycles by batches per tick. AE2 divides duration by parallelism and machine count but omits that multiplier. One machine completing four batches per tick at parallel one can be estimated at four ticks for four batches. The minimum of one also turns zero capacity into a finite estimate, relevant to the working tree's compound generator changes.

- **Fix** Align bottleneck selection and plan timing with the board's effective throughput. Preserve whole-tick completion for a partial final batch and report unavailable capacity explicitly before division. Avoid counting the multiplier twice.
- **Check** Extend `PageDurationEvaluatorTest` and `Ae2CraftingPlanEvaluatorTest` with one, four and five batches at four per tick, a zero-capacity node and two machines whose bottleneck changes after batching.

### 17. Keep the current page selected when another page is deleted

**Fixed in automated tests.** Personal page deletion and orphan cleanup preserve the current page as earlier entries disappear. Deleting the active module reopens its parent when available. Otherwise the manager prefers the next open tab, then the previous one. The confirmation dialog captures the target ID when opened and restores the camera only when the active page changes.

Five new `OpenTabsManagerTest` cases failed before the fix and now pass, covering repeated deletions, stored pan and zoom, nested modules, orphan cleanup, closed neighbors and a closed parent. All 1,649 StarT/EMI tests passed with none skipped. Eclipse null analysis passed. Live camera and multiplayer checks remain pending.

**Reproduced** · `api/storage/BoardPageManager.java:126–174,206–224`, `client/gui/dialog/DeletePageConfirmDialog.java:193–215`

With pages A, B and C and B active, removing A selected C. The old index remains in range but now identifies a different page. Removing an unrelated module can also force navigation to its parent. The next edit can land on the wrong board.

- **Fix** Preserve the active page by ID through removal and orphan cleanup. Pick the parent or a neighboring open page only when the active page itself disappeared.
- **Check** Delete pages before and after B, delete multiple earlier pages and remove an unrelated module. Verify active ID, open tab and viewport. Separately test deleting the active child.

## Performance follow-up

### 18. Invalidate graph caches once during bulk reconstruction

**Fixed in automated tests.** NBT loading, deep copies and graph replacement now invalidate port statistics, summaries, operational state and folded ports once after reconstruction. Interactive additions still invalidate immediately. Replacing a graph also discards its old node snapshot.

A temporary JDK 17 test loaded an in-memory NBT chain of LV machines, each with one iron ingot input and output. After a 1,000-node warm-up round, each size had 15 warm-ups and 31 timed loads. The table shows median load times in milliseconds on StarT/EMI.

| Nodes | Before | After |
| ---: | ---: | ---: |
| 100 | 0.347 | 0.296 |
| 500 | 1.854 | 1.515 |
| 1,000 | 4.385 | 3.187 |

These timings exclude disk I/O, solving, rendering and compound sibling work. `GraphSerializationTest` checks the invalidation count on replacement, the snapshot, parent links, ID lookups, first summary, folded ports and compound timing. All 1,650 StarT/EMI tests and Eclipse null analysis passed. In-game frame times and multiplayer remain unverified.

**Original source review** · `api/model/FlowGraph.java:67–76,303–315,544–575,878–901`

Deserialization calls `addNode` for every node. Each addition marks every node already present operationally dirty. A 1,000-node import makes 500,500 such calls before accounting for compound siblings. That count describes the loop only. Its effect on frame time remains unmeasured.

- **Fix** Profile a large page load first. If invalidation is significant, defer it until reconstruction finishes. Preserve parent pointers, the node index and compound recalculation. Keep interactive edits unchanged.
- **Check** Compare first-solve summaries, node lookups, folded ports and compound timing after normal construction and a save/load round trip. Measure 100, 500 and 1,000 nodes using the same graph shape.

## Recipe and calculation follow-up

Reviewed against `cb3a565` using the project's Star Technology GTCEu 1.7.0b and Create 6.0.8 jars. The original GTCEu findings were reproduced with headless fixtures. The Create finding was confirmed from the bundled recipe and implementation.

### 19. Normalize GTCEu chances using the recipe's chance scale

**Status: Fixed and verified in EMI, JEI, and unit tests.** The shared GTCEu importer and EMI fallback divide integer chance and tier boost by `maxChance`, using 10,000 for legacy integer content without a maximum. Board saves preserve near-guaranteed chances and small boosts.

**Verification.** In-game Electrolyzer imports through EMI and JEI both projected one Copper Ingot at LV and two at MV for a batch of 10,000 Echo Shards. Both tiers projected 2,000 Gold Ingots (20%) and 10,000 Amethyst Shards (100%). `GTCEuChanceImportTest` covers the shared importer, the EMI fallback, expected quantities after a tier boost, and a save/load round trip. Four regression cases failed before the fix. All six new tests and all 1,580 Gradle tests passed. Re-import affected recipes to refresh probabilities stored on existing nodes.

The temporary Electrolyzer test datapack was removed from the development world after verification.

**Reproduced** · `compat/gtceu/GTCEuIngredientParser.java:313–346`, `integration/emi/EmiSlotChanceExtractor.java:156–198`

GTCEu exposes integer `chance`, `maxChance`, and `tierChanceBoost` fields. Before the fix, the shared GTCEu parser and EMI fallback divided values with a magnitude greater than 1 by 10,000 and ignored `maxChance`.

| Fixture | Expected | Before fix |
| --- | ---: | ---: |
| Chance `1`, maximum `10000` | 0.01% | 100% |
| Chance `20`, maximum `100` | 20% | 0.2% |
| Tier boost `1`, maximum `10000` | +0.01 percentage points | +100 percentage points |

- **Fix** Share a chance decoder between both paths. Read integer chance together with its maximum and use the scale GTCEu applies to the exposed boost field.

### 20. Preserve per-tick ingredients through overclocking

**Status** · Fixed and verified by automated tests and in-game with EMI and JEI.

The importers previously stored per-tick ingredients as fixed base-cycle amounts, so halving a 100-tick cycle doubled the reported rate from 40 to 80 mB/s. EMI and JEI now preserve the schedule for each port, including when the same fluid has both per-cycle and per-tick entries. Each layer also imports its per-tick ports and uses its own active duration to calculate quantities. Re-import affected recipes from older boards to add the timing data.

**Verification.** All 1,583 Gradle tests passed. The fixture consumes 200 mB over 100 ticks at LV and 100 mB over 50 ticks at MV. Both tiers report 40 mB/s at parallel one. At parallel three, the per-tick rate is 120 mB/s. The regression tests also cover same-fluid ports through both viewer converters, layered recipes, and a save/load round trip.

The in-game Electrolyzer test imported through both EMI and JEI showed a cycle duration of 5.00 s at LV and 2.50 s at MV. The per-cycle Water input rose from 10 to 20 mB/s, the per-tick Water input held at 40 mB/s, and Lava output held at 60 mB/s. The EMI node retained all MV readings after rejoining the world.

The temporary Electrolyzer test datapack was removed from the development world after verification.

### 21. Import the full Create Sequenced Assembly result pool

**Status: Fixed and verified by automated tests and in the development client.** The importer divides each outcome's weight by the total pool weight, preserves stack counts and adds the results only to the final step of the last loop. Re-import existing assemblies to refresh their saved outputs.

**Verification.** All 1,589 Gradle tests passed. `CreateSequencedRecipeExtractorTest` uses Create's recipe and output classes with vanilla item stand-ins for all nine Precision Mechanism outcomes. It verifies 0.8 expected mechanisms per assembly, each remaining probability, and a guaranteed two-item stack for a single weighted result.

**In-game check (23 December 2026).** The development client with Create 6.0.8 displayed all nine Precision Mechanism outcomes. At 0.067 assemblies/s, the board showed 0.053 mechanisms/s, consistent with the expected 80% yield. The eight byproduct rates also matched the recipe weights at the displayed precision. The Star Technology crafting-table recipe is a separate recipe and does not exercise this importer.

**Source review and bundled recipe** · `compat/create/CreateSequencedRecipeExtractor.java:37–43,83–92,141–144`, Create 6.0.8 `data/create/recipes/sequenced_assembly/precision_mechanism.json`

The extractor reads `getResultItem`, which returns the first entry, and imports it at 100%. Create rolls one outcome from the weighted pool. Precision Mechanism has weight 120 out of 150, so 100 completed assemblies yield 80 mechanisms and 20 other results on average. The board projects 100 mechanisms and omits the other outcomes.

- **Fix** Import all results with each probability normalized against the total weight.
- **Check** Verify 0.8 expected mechanisms per cycle and the other weighted outcomes on the final layer. Check a single-result recipe for a guaranteed output.

### 22. Account for the heat source when calculating Fired Crucible rates

**Fixed and calculated rates verified on 23 December 2026.** The reported `Fired Melting (Cobblestone)` node showed 0 EU/t, a 1.00 s cycle and 50 mB/t of lava. Ex Nihilo Sequentia 5.0.0 build 9 displays a bucket in JEI even when the native melting recipe yields 250 mB per item. The board also used its generic 20-tick duration.

[The Fired Crucible adapter](../src/main/java/com/gtceu/calcboard/compat/exnihilo/FiredCrucible.java) reads heat and melting recipes on client recipe updates. With continuous input of the same item, Ex Nihilo carries unused heat across items. Average ticks per item equal the fluid yield times `ticksBetweenMelts` divided by heat. The client reads its local common config, which must match the server.

- Dev client screenshots confirmed Crushed Tuff (200 mB per item) at heat 1–4 with displayed outputs of 1–4 mB/s, durations of 200, 100, 66.67 and 50 seconds, zero output when unheated and 0 EU/t throughout. The 13 heat recipes include two pairs of standing and wall torches. The selector now groups matching names and heat values into 11 heated choices. The in-game retest confirmed that one click advances past Torch and Redstone Torch.
- Re-import old Fired Melting cards that show the bucket display amount. Use the full card and click the heat row to cycle forward or right-click to cycle backward. An unknown rate shows a question mark and contributes no throughput.
- `FiredCrucibleTest` checks the 250 mB cobblestone yield, torch and lava rates, missing and unheated sources, saved settings and torch cycling. All 1,593 tests passed. The screenshots verify the board calculations. Physical crucible output was not timed separately.

### 23. Keep board shortcuts out of sign editors

**Fixed and verified in-game on 23 December 2026.** Regular and hanging signs handle text without a focused `EditBox`. `ClientForgeEvents.isScreenTypingActive` now recognizes their shared `AbstractSignEditScreen` base class. In both editors, typing `B` and `Shift+A` entered text without triggering board shortcuts.

## Follow-up review on 23 December 2026

Reviewed `5cf2675` on the StarT/EMI profile. Items 24–33 have fixes. This pass focused on personal save recovery, workspace transfers, deletion, module expansion and undo. It did not reassess every recipe adapter or run a live client or multiplayer session.

**Reproduced** means a temporary JUnit probe against the current classes. Eight checks reproduced eight findings. The normal suite passed all 1,650 tests with none skipped, and Eclipse null analysis passed. The export and import probes replayed the calls made by the dialogs. The expansion probes invoked the widget handler with the test screen context. Network checks used in-memory packets and workspace data. The probes were kept outside the default suite. **Source review** indicates a remaining runtime check.

### 24. Overwrite can replace the wrong team page

**High · Reproduced.** `client/gui/dialog/ExportToTeamDialog.java:152–159` labels the action “Overwrite Active Team Page” but always passes `page_main`. With B selected before switching to Personal, the resulting upload replaced Main's unique node and left B untouched. `client/team/ClientWorkspaceState.java:122–144` supplies Main's current revision, so the server's conflict check accepts the write.

**Fixed on 24 December.** Both dialogs display the selected team page and capture its team, ID, title, folder, revision and workspace mode when opened. Confirmation cancels if the client sees a different destination or a personal export would replace an unsaved team draft. Team saves retain the draft’s base revision.

`WorkspaceMetadataUpdateTest` checks the uploaded graph, unchanged Main, stale confirmations and server rejection after a concurrent write. `WorkspaceSaveOrderingTest` covers team draft acknowledgements. Live UI and multiplayer checks remain pending. Item 27 now protects the upload if deletion reaches the server first.

### 25. Expanding a stale module can discard newer child edits

**High · Reproduced.** `api/solver/FlowGraphModuleHandler.java:780–791` takes the embedded graph and removes the registered page before expanding. Incrementing only the child revision left the embedded graph stale. The widget still removed the team child and expanded the old contents. Item 26 now checks the deletion revision, but expansion can still use stale embedded contents.

**Fixed on 24 December.** Expansion waits for the owning workspace’s current child. Retry after the download. The command uses a copy so moving and scaling machines leaves the recovery graph intact. External wires follow the current boundary pins. Embedded modules without a registered page still expand.

Team cleanup waits for a successful acknowledgment matching the expanded parent graph. Rejected saves keep the child. A dirty or newer child is retained. Deletion remains a separate revision-checked request, so a conflict or disconnect can leave an unreferenced page. `TeamSubPageModuleIntegrationTest` covers stale data, retry with a new machine, rejection and delayed acknowledgment. Live delivery remains unverified.

### 26. Team deletion can erase a newer or locked page

**High · Source review.** `network/packet/c2s/C2SDeleteTeamPagePacket.java:23–79` carries only team and page IDs. It checks permissions and total page count, then removes the page and force releases its lock. A teammate can commit while the confirmation is open or hold a live lock when deletion arrives. `client/gui/widget/PageBrowserDrawer.java:297–308` sends team bulk deletions immediately, bypassing the single-page confirmation.

**Fixed on 24 December.** Single and bulk page confirmations capture the team, ID and expected revision before sending. The server checks each page independently, respects another editor’s lock, preserves the last non-module page and sends an error and refreshed metadata on conflict. After deletion the client prefers a visible page. Protocol `2.5.0` requires matching modded clients and servers.

`WorkspaceMetadataUpdateTest` covers a stale confirmation through packet serialization, a mixed selection, lock retention and a hidden child. Live confirmation and two-player checks remain pending.

### 27. A delayed save can resurrect a deleted page

**High · Reproduced.** Sent a revision 5 edit for B, removed B, then delivered the assembled upload. The server accepted it and recreated B at revision 1. `network/packet/c2s/C2SCommitWorkspacePacket.java:184–191` compares revisions only for existing pages. `server/storage/TeamWorkspaceData.java:83–98` creates any missing page. Unlocked pages allow commits.

**Fixed on 24 December.** Both upload paths reserve revision zero for creation, including module undo. Updates require an existing page at the expected positive revision. Deletion advances the saved workspace clock beyond the removed page’s revision, so a restored ID cannot match the previous copy’s pending updates or deletes.

`WorkspaceMetadataUpdateTest` covers direct and assembled saves, draft recovery after deletion, a workspace reload and module restore. Export rejected drafts before disconnecting. Parent and child requests are still separate. Live delivery remains unverified.

### 28. Personal save recovery accepts malformed graph lists

**High · Reproduced.** In a disposable compressed board, replacing the graph's nodes list with a string let both load and save to the same file succeed. `api/storage/BoardPageManager.java:576–595` checks the enclosing compound. `api/model/FlowGraph.java:904–929` skips incorrectly typed lists, so the next save can replace damaged data with empty collections.

**Fixed on 24 December.** The shared graph reader rejects malformed nodes, connections, frames and sticky notes before the page manager replaces live pages. Legacy personal graphs can omit lists or use empty lists. Nonempty team payloads still require nodes and connections.

`BoardSaveRecoveryTest` reproduced the original failure and now checks a damaged second page, wrong element types in legacy graphs, byte preservation through close and logout save calls, and a successful legacy reload. All 1,660 StarT/EMI tests and Eclipse null analysis passed. Tests used temporary files. Live client and multiplayer checks remain pending.

### 29. Toolbar blueprint import can report success without saving a team edit

**High · Reproduced for overwrite.** `client/gui/action/ToolbarActionHandler.java:553–560` opens the dialog directly. `client/gui/dialog/ImportBlueprintDialog.java:317–358` copies into the displayed graph and refreshes rendering. Starting with a clean team page, this left zero uploads on close. `BoardScreen.markSummaryDirty` only refreshes caches. The new-page branch always adds a personal page even in team mode.

**Fixed on 24 December.** Toolbar and disk imports now label the destination and cancel if the graph or team target changed during preview. Overwrite checks edit permission before replacing the graph and clearing its previous undo history. The normal team draft path saves the import on close. New Page and Enter open a personal copy, preserving the team viewport.

`WorkspaceMetadataUpdateTest` exercises the dialog with a foreign lock, a changed revision and a clean team page. It applies the captured upload to the server model and reloads the imported node on a fresh client. A separate test covers Enter from team mode. All 1,662 StarT/EMI tests and Eclipse null analysis passed. Live UI and two-player checks remain pending.

### 30. Undo after team expansion restores a module without its page

**High · Reproduced.** The actual widget path removed the child. Undo restored the node but the child remained absent. `client/gui/widget/NodeWidgetInteractionHandler.java:142–160` looks up the child in the personal BoardManager. `api/history/command/ExpandModuleCommand.java:114–117` skips restoration for a null snapshot. `TeamSubPageModuleIntegrationTest.java:422–435` supplies the correct team page manually, bypassing the bug.

**Fixed on 24 December.** The widget now records the command created by the expansion code using the same registered page. Undo restores the original page and redo keeps boundary pins off the parent. Personal expansion moves nested pages before orphan cleanup. For team pages whose former parent is gone, return navigation resolves the containing module from cached graphs. This does not rewrite nested server metadata.

`TeamSubPageModuleIntegrationTest` and `SubPageModuleUndoRedoBugTest` exercise expansion, undo, nested page lookup and redo. Check live navigation and packet delivery separately. Item 32 covers restored settings.

### 31. An identical team graph reply clears undo history

**Medium · Reproduced.** Added a node on B, recorded its command, committed and applied metadata. Undo was available until the matching revision 6 graph arrived. `client/team/ClientWorkspaceState.java:223–237,586–601` retains the edited graph on acknowledgment then replaces it on equal-revision delivery. History belongs to that graph. `C2SCommitWorkspacePacket.java:173–179` includes the author when listed as an active viewer.

**Fixed.** After checking for stale replies and dirty drafts, `applyPageData` keeps a loaded graph when its revision and compressed bytes match the reply. Changed bytes still replace the graph at the same revision. A failed load always goes through decoding on retry.

`WorkspaceSaveOrderingTest` reproduced the replacement before the fix and now verifies undo, redo and history removal on changed data. `WorkspaceGraphRecoveryTest` covers retry after corruption. All 1,663 StarT/EMI tests and Eclipse null analysis passed. Live two-player delivery remains unverified.

### 32. Restoring a team module drops page settings

**Medium · Reproduced.** Restored an HV child via `client/team/ClientWorkspaceState.java:839–848`. After upload, acknowledgment and metadata refresh its tier was unset. The local page receives settings, but `sendGraph` omits them and server creation uses defaults. Late-join synchronization then faithfully distributes those defaults.

**Fixed on 28 December.** Direct and chunked graph uploads carry the voltage tier and automatic hatch setting on revision zero. The server applies them only when creating the page. Later graph saves leave the server settings alone. Both sides need protocol `2.6.0`.

`WorkspaceMetadataUpdateTest` reproduced the missing HV tier before the fix. It checks undo with automatic hatches disabled, server NBT reload, metadata refresh on the original and a second client, direct restoration and one- and two-chunk autosaves after a teammate changes settings. All 1,663 StarT/EMI tests and Eclipse null analysis passed. Live multiplayer remains unverified.

### 33. Recent Saves labels current content as an earlier revision

**Medium · Source review.** `client/gui/dialog/RecentSavesDialog.java:197–213` names a personal copy after the selected log revision but reads the current graph by page ID. That graph can even be an unsaved draft. A player trying to recover an earlier design can receive the same current design from every entry. `api/team/CommitLogEntry.java` stores no graph snapshot.

Label the action and result as copying the current page, distinguish a draft and disable it for deleted pages. Check two saves with distinct nodes and an unsaved third edit. Do not promise historical recovery without persisted snapshots.

**Fixed.** Recent Saves labels the action and personal copy with the current page or unsaved draft in all four languages. Deleted pages are disabled even when the client retains a draft for recovery. Unloaded pages request data and leave the dialog open for retry. The log still stores no snapshots.

`WorkspaceSaveOrderingTest` reproduced the misleading revision label and clicks the older of two distinct saves before and after a third edit and after server deletion. All 1,664 StarT/EMI tests and Eclipse null analysis passed. The dialog is registered, but no in-game control opening it was found. Live UI and multiplayer remain unverified.

## Solver comparison with diaeHajib on 23 December 2026

Compared our `ea795ca` with [diaeHajib's main branch at d3f4338](https://github.com/diaeHajib/GregTechCalculatorBoard/tree/d3f43386812962f9cb95c431ac0f21b829ab77d4) and the separate [Diesel commit](https://github.com/diaeHajib/GregTechCalculatorBoard/commit/811ad1f9aaea8a05ee88da7908efcc75d7834100). The common ancestor is 2.4.0. Temporary JUnit checks imported five saved boards into **our** StarT/EMI build through `BlueprintCodec`. No external code was run or merged.

### 34. A viable bauxite recycling loop reports zero production

**High · Reproduced.** [The fork's recycling case](https://github.com/diaeHajib/GregTechCalculatorBoard/commit/3d1b399) uses `src/test/resources/boards/zero_loop.gtboard`. Our `FixedPointEfficiencySolver.computeNodeEfficiencies` returned zero for all nine machines in both insertion orders. A primed line can sustain production assuming the board's unwired inputs are supplied.

Using our nominal port rates, the following efficiencies satisfy all 13 connected input demands. Each source port has one wire. The mixer, centrifuge and fluid heater run at 100%, cracker at 12.5%, cracked slurry reactor at 25%, sulfur trioxide reactor at 0.4%, distillery at 50%, separator at 80% and blast furnace at 6%. For example, the cracked slurry reactor supplies 160 × 0.25 = 40 units/s and the sulfur trioxide reactor returns 10,000 × 0.004 = 40 units/s.

Check coupled recycling paths together before classifying them as decaying. Preserve zero for genuinely lossy loops without makeup feed. Check every connected input, repeat solves and insert a passive junction. This concerns sustained output after priming, not startup inventory.

**Fixed on 28 December.** The aggregate calculation combined the heater’s 4 units/s of connected water demand with 10,040 units/s of unwired demand. For closed, coupled cycles with dedicated wires, the solver now starts at full capacity and tightens each machine’s limit using its connected inputs. A limit still falling after one pass per node indicates an unsustainable return. Split ports and external feeds retain the existing allocation logic.

The imported board matched all nine efficiencies above in both orders, producing 0.96 aluminium dust/s. `FixedPointEfficiencySolverTest` checks each connected demand, repeated solves, both machine orders and a passive acid junction. Returning 9,999 of 10,000 acid units without makeup stops the loop. All 1,666 StarT/EMI tests and Eclipse null analysis passed. Startup inventory, in-game output and multiplayer remain unverified.

### 35. Long lines can outrun their feed when inserted downstream first

**High · Reproduced independently.** The fork's order checks prompted a simpler case. Build a source producing one iron ingot/s followed by 13 LV machines each taking two and emitting two per second. Keep the same wires. In source-first order every consumer runs at 50%. In sink-first order the last three report 100%. No recycling or demand model is involved.

`api/solver/FixedPointEfficiencySolver.java:100–119` updates in place for at most ten sweeps. A shortage travels just one edge per sweep in reverse order. Propagate changes through the whole acyclic line and retain bounded iteration for cycles. Test both orders and assert one ingot/s at the final output.

**Fixed on 28 December.** The solver uses the same strongly connected components for loop analysis and solve order. It visits suppliers before consumers, keeps insertion order within cycles and retains the ten-sweep limit. The board itself stays in its original order.

`FixedPointEfficiencySolverTest` reproduced two ingots/s at the end of the reversed line before the fix. Both orders now deliver one ingot/s with all 13 consumers at 50%. All 1,665 StarT/EMI tests and Eclipse null analysis passed. Live client and multiplayer behavior remain unverified.

### 36. Fractional Diesel auto-ratio misses the requested rate

**Medium · Reproduced.** Use `src/test/resources/boards/page3-diesel.gtboard` from the [separate solver branch](https://github.com/diaeHajib/GregTechCalculatorBoard/tree/811ad1f9aaea8a05ee88da7908efcc75d7834100). The fixture has 12 nodes and 17 wires. Set the generator as base with count equal to target divided by 4, call `autoRatioFromAnchor(generator, false)` and solve. Neither divergence nor safety clamping was reported.

| Target mB/s | Effective mixer mB/s | Reversed nodes and wires after scaling |
| ---: | ---: | ---: |
| 18 | 16.8720 | 16.7535 |
| 180 | 179.6378 | 179.6377 |
| 720 | 720 | 720 |

**Fixed on 28 December.** After items 34 and 35 the original board still produced 16.872 mB/s at 18. The mixer needed 0.0024 machines and the electrolyzer needed 0.0014625. The machine model raised both to 0.01, and four-decimal rounding also reduced the electrolyzer count at 180. Fractional auto-ratio and target rate entry now retain full precision down to 0.0001 machines. Save and reload preserve those counts. The hydrogen split needed no changes.

The imported board reached 18, 180 and 720 mB/s in both orders with no divergence or safety clamp. `FractionalAutoRatioTest` checks a simplified supply chain through NBT reload, a near-one count and the minimum anchor. All 1,667 StarT/EMI tests and Eclipse null analysis passed. Existing boards need another fractional auto-ratio run to recalculate rounded counts.

**Scope.** Page 4, saltwater and primed Bayer imports showed no difference between insertion orders in this check. The saltwater electrolyzer already reached 100%. The fork's shared reservations, downstream blocking, overflow planning and machine recommendations depend on additional production modes. Evaluate those as features separately. No game session or pack machine measurements were performed.

## Team edits and rate calculations on 28 December 2026

Reviewed `7baa583` on StarT/EMI. Eight temporary headless checks reproduced the five findings below. They used in-memory graphs and packet decision methods. No live Forge delivery, world saves or pack machine measurements were involved.

### 37. Clean team pages can silently discard selection edits and undo

**High · Reproduced.** Load a saved team page containing one node. Starting clean each time, call Delete, Cut, Paste or Undo through `BoardScreen`. For Undo, first record the add command. The graph changed to zero nodes or two for Paste. In all four cases `isPageDirty` stayed false and `BoardTeamSyncCoordinator.onScreenClosed` left no pending upload. Refreshing from the server can erase the change.

`BoardSelectionModel.removeSelection` and `pasteSelection` and `BoardActionHandler.undo` and `redo` bypass `ensureEditPermission`. Recording history and invalidating the summary do not register a draft. Check permission before mutation, including Duplicate and Redo. Test a clean page through close and reload, and check that a locked page keeps its graph and history.

**Fixed.** Removal checks edit permission after module readiness. Paste, Duplicate, Undo and Redo check permission before modifying the graph or history. This registers a draft for autosave. Empty history and empty selection leave clean pages alone.

`WorkspaceMetadataUpdateTest.teamEditsRespectLocksAndSurviveCloseAndReload` reproduced Delete removing a locked node before the fix. It checks all six actions plus single-node removal against a teammate's lock, then releases the lock, retries, closes the board and passes the upload through server assembly and graph acceptance. A fresh client verifies the node count and IDs. Live two-player checks remain pending.

### 38. A module deletion can outlive a rejected parent edit

**High · Reproduced.** Delete a module with a loaded revision 3 child containing a machine absent from the parent's embedded copy. The server accepted the child deletion and rejected the revision 1 parent save against revision 2. After a workspace NBT round trip the parent still referenced the missing page and its embedded graph lacked the machine.

`RemoveNodesCommand.redo` removes descendants immediately through `ClientWorkspaceState.removeTeamPage`. Defer cleanup until the matching parent save succeeds, as expansion does for item 25. Cover nested Cut and Delete, rejection, disconnect and undo before acknowledgment.

**Fixed.** Team Delete, Cut, Undo of Paste and Undo of Group now use the parent save acknowledgment path used by expansion. Cleanup requires a matching saved parent without references to the removed pages. If any captured page has a different graph or revision, pending settings or unsaved edits, the client retains the group. Personal removal stays immediate.

`TeamSubPageModuleIntegrationTest` covers nested Cut and Delete, rejection, disconnect, Undo before acknowledgment, successful cleanup and a changed descendant. The server still receives separate revision-checked deletes. A late conflict or lock can leave unreferenced pages or partial cleanup.

### 39. Redo can delete a teammate's unseen module revision

**High · Reproduced.** Delete a module, undo and acknowledge the restored child at revision 4. Give the server a new machine at revision 5 and send only metadata. The client reported the page unloaded. Redo removed it anyway. The request built by `captureDelete` used revision 5 and passed `C2SDeleteTeamPagePacket.delete`. Undo then restored the older graph without the new machine.

`BoardSelectionModel.prepareRemoval` checks readiness only on initial removal. Bind history cleanup to the child content the player saw. On conflict leave the graph and history intact. Also check Undo of Paste, which delegates to the same removal command.

**Fixed.** History checks the captured child graphs and settings before requesting edit permission or moving a command between stacks. Compound commands check all parts before applying any. Redo of Delete, Cut and Expand and Undo of Paste and Group stop when a child is unavailable or replaced.

`TeamSubPageModuleIntegrationTest` covers metadata arriving before the graph, a replacement graph with a teammate's machine, and stale Paste, Group and Expand history. Live two-player delivery remains unverified.

### 40. Target Output Rate ignores tier chance boosts

**Medium · Reproduced.** Use the centrifuge from `CalculationTest.testTierChanceBoostOnOverclock` at HV. Four cycles per second at 60% yield give 2.4 nickel dust/s. `TargetOutputRateDialog.calculateSingleOutputRate` used the base 50% and returned 2.0. A 2.4/s target would request 1.2 machines instead of one.

**Fixed on 28 December.** The initial value uses the selected slot’s effective rate. The per-machine display, preview and Apply divide that rate by the current machine count. This includes tier boosts and adapter adjustments.

**Verification.** `TargetOutputRateDialogTest` checks two nickel dust slots on 2.5 machines. The boosted slot yields 0.5/s per machine at LV, 2.4/s at HV and 1.2/s at HV with 50% efficiency. All 1,672 StarT/EMI tests and Eclipse null analysis passed. Live UI and multiplayer checks remain pending.

### 41. Small positive input rates bypass supply limits

**Medium · Reproduced.** Connect a one-ingot producer to a two-ingot consumer with both machine counts at 0.0001. At 20 ticks per recipe the consumer ran at 50%. At 400 ticks supply was 0.000005/s against demand of 0.00001/s, yet efficiency rose to 100%.

**Fixed on 28 December.** The solver now compares every positive connected demand with available supply. Wire allocation preserves small flows through splits and priority tiers. Linked pages retain small downstream demands and scale the shortage tolerance down with demand.

**Verification.** `FixedPointEfficiencySolverTest` reproduced 100% efficiency at 400 ticks and a missing proportional allocation. It now checks 50% efficiency at 20, 400 and 4,000 ticks, zero demand, proportional, equal and weighted splits, and priority. `CrossPageJunctionFlowTest` checks the same priority allocation and shortage flags with rates scaled down by a factor of 100 million. All 1,675 StarT/EMI tests and Eclipse null analysis passed. Live UI and multiplayer remain unverified.

## Recipe and flow correctness on 28 December 2026

Reviewed `65c9dec` on StarT/EMI. **Items 42–51 are fixed.**

Temporary headless tests exercised small in-memory boards. All 1,675 regular tests passed separately with no skips. The examples below record the observed values and the checks to add with each fix. The dialog behavior in item 47 comes from source inspection. No live UI, multiplayer, JEI-only run, pack machine measurements or large-board benchmarks were included.

### 42. A linked machine runs at full efficiency with zero supply

**Critical · Reproduced.** Give two linked pages demand of 60/s each, with B ahead of C in priority. At 100/s the source sent B 60/s and C 40/s. C ran at 66.67%. Reduce supply to 50/s. B received 50/s and C received zero, yet C ran at 100%.

**Fixed on 29 December.** `FlowEdgeAllocator` now adds the actual external rate to incoming wires even when that rate is zero. Passive unwired junctions retain their downstream demand fallback. `CrossPageJunctionFlowTest` checks that zero allocation stops production and that a fixed source at zero supplies nothing.

### 43. Linked pages hide shortages and fail to recover

**Critical · Reproduced.** Repeat the priority split from item 42 without changing either consumer. Each needs 60/s. The second calculation used C's throttled consumption as its new request.

| Calculation | Supply/s | Reported demand/s | B and C allocations/s | C flagged short |
| --- | ---: | ---: | --- | --- |
| First | 100 | 120 | 60 and 40 | Yes |
| Unchanged | 100 | 100 | 60 and 40 | No |
| Supply restored | 120 | 100 | 60 and 40 | No |

**Fixed on 29 December.** `WorkspaceFlowCoordinator` estimates demand once per receiving page with active imports available. The estimate respects local input limits and leaves actual efficiencies untouched. Explicit and implicit links use those requests. Final page summaries use the current requests so a local machine immediately receives capacity released by a remote consumer.

**Verification for 42–43.** `CrossPageJunctionFlowTest` checks 100 → 100 → 120 → 50 → 0 → 120/s at normal and tiny rates. Both requests stay at 60/s before scaling. The shortage persists on repeat and both machines recover fully. A relay with a second input limited to 50% requests 30/s. Halving remote demand raised local efficiency from 33.33% to 83.33% in the same solve. All 1,676 StarT/EMI tests passed without skips and Eclipse null analysis passed. Live UI and multiplayer remain unverified. Zero allocation exposed the infinite-source failure in item 44.

### 44. An infinite source with only remote consumers exports zero

**High · Reproduced.** Connect an infinite source to two remote consumers requesting 120/s each. Both allocations were zero. Item 42 masked the failure by letting both machines run at 100%.

**Fixed.** The allocator counted only local demand. Infinite junctions now satisfy each remote request independently up to its cap. An unrestricted destination with no downstream request draws only its configured cap, or zero if uncapped. Source page production includes the exported amount.

**Verification.** Both remote machines received 120/s. With one export capped at 30/s, the other still received 120/s and a local machine received 50/s. See item 48 for suite results.

### 45. Small ingredient requirements disappear from batch totals

**High · Reproduced.** A synthetic 400-tick recipe consumes one coal with 0.1% probability and produces one iron ingot. The solver recorded 0.00005 coal/s. A 1,000-ingot batch took 20,000 seconds and listed no inputs. Expected consumption is one coal on average.

**Fixed.** The summary now compares the residual to the scale of production and consumption. Positive void rates survive both port and junction aggregation. The batch solver accepts any finite positive reference rate.

### 46. Batch view uses the base chance for boosted outputs

**High · Reproduced.** Use the LV centrifuge from item 40 at HV. A 50% nickel dust chance gains five percentage points per tier. The selected slot returned 0.6 dust per cycle, but batch port statistics returned 0.5. That projects 50 instead of 60 dust over 100 cycles.

**Fixed.** Batch port statistics and node cards use `RecipeNode.getSingleOutputExpectedAmount` for the selected slot, including tier and adapter adjustments.

**Verification for 45 and 46.** Both regression tests failed before the fixes. `MassBalanceVoidTest` checks one expected coal per 1,000 iron, a rare gold output as an alternate target, balanced water and both ways of voiding byproducts. `StoichiometricBatchViewTest` checks that the boosted slot and its connected input agree at 0.6 while the other nickel slot stays at 0.5. All 1,680 StarT/EMI tests passed without skips and Eclipse null analysis passed. Live UI and multiplayer remain unverified.

### 47. Small wire and export limits can disappear

**High · Reproduced in the model, dialog reviewed in source.** The wire model treated 0.000005/s and 0.0001/s as unlimited. It recognized 0.000101/s and 0.001/s. The junction dialog formats both recognized values as `0.00` and reads the rounded text back on confirmation.

**Fixed.** Every finite positive wire or export limit now caps allocation. Zero remains unlimited. Updating an existing wire compares the normalized settings exactly. NBT retains nondefault weights, and the junction editor preserves the precision of limits and weights. Players must re-enter values that earlier builds already rounded away or omitted from saves.

**Verification.** Before the fix, updating an unlimited wire to 0.000005/s left its limit at zero. `CrossPageJunctionFlowTest` checks all four rates and zero through NBT reload and local and remote allocation. `JunctionSupplyDialogTest` uses Minecraft text fields with a test font to check two edit cycles, including small weights. All 1,682 StarT/EMI tests passed without skips and Eclipse null analysis passed. Live UI and multiplayer remain unverified.

### 48. Two unrestricted remote destinations receive nothing

**High · Reproduced.** Connect a fixed source to two linked junctions with no downstream limits and equal priority. Proportional distribution sent zero to both at 100/s and 120/s. Expected shares were 50/s and 60/s respectively for each destination.

**Fixed.** Summing two unrestricted requests represented by `Double.MAX_VALUE` overflowed. The allocator now uses the available supply for each unrestricted request before splitting finite flow. An open destination has no minimum requirement and no shortage warning.

**Verification for 44 and 48.** Both new `CrossPageJunctionFlowTest` cases failed before the fix. Proportional, equal and weighted splits now deliver 50/s each at 100/s and 60/s each at 120/s with equal priorities of either zero or one. A higher-priority export capped at 20/s leaves 100/s for the other destination. All 1,678 StarT/EMI tests passed without skips and Eclipse null analysis passed. Live UI and multiplayer remain unverified.

### 49. Depletion estimates split unequal supplies equally

**High · Reproduced.** Feed a 10/s consumer from junctions supplying 9/s and 1/s. The allocator returned 9/s and 1/s, but the depletion calculation charged each source 5/s. For 900 items per source it predicts 180 seconds each. At the observed rates the individual estimates should be 100 and 900 seconds.

**Fixed.** `ProductionETACalculator` now divides actual downstream consumption in proportion to each wire’s allocation. At a relay, the calculation includes its own supply and fixed drain. Surplus supply no longer counts as consumption.

### 50. Production estimates ignore caps downstream of infinite sources

**High · Reproduced.** Feed a junction from an infinite source through a 2/s wire with 10/s downstream demand. The allocator delivered 2/s, but the estimated inflow was infinite. Accumulating 100 units at 2/s takes 50 seconds. The estimate gives zero.

**Fixed.** An infinite source gives infinite inflow only along an uncapped path. A limit on any wire along that path makes the estimate use the allocated rate.

**Verification for 49 and 50.** Both new `ETACalculationTest` cases failed before the fix. The 900-unit stocks now last 100 and 900 seconds. A relay supplied with 18/s and 2/s for a 10/s machine draws 9/s and 1/s, falling to 4.5/s and 0.5/s when the relay adds 20/s itself. A 2/s cap gives 50 seconds for 100 units. The tests also cover a cap after the relay and an unrestricted path. All 1,684 StarT/EMI tests passed without skips and Eclipse null analysis passed. Live UI and multiplayer remain unverified.

### 51. Port indicators mark half-supplied machines as balanced

**Medium · Reproduced.** Supply 0.000005/s against demand of 0.00001/s. Machine efficiency was correctly 50% after item 41. Port statistics reported 100% fulfilled and balanced. At 0.001/s against 0.002/s they reported 50% but still marked the port balanced. At 1/s against 2/s the shortage appeared correctly.

**Fixed.** `PortFlowStats` divides by every positive nominal rate and treats zero demand as fulfilled. Balance, deficit, surplus and throttling comparisons use a tolerance of one part per million of the reference rate. Cards and tooltips read the same flags.

**Verification.** The expanded `FixedPointEfficiencySolverTest` failed before the fix at 0.001/s. All three examples above now report 50% efficiency, 50% fulfilled and an input deficit. Tests also cover zero demand, rounding error, throttling and output imbalance. All 1,685 StarT/EMI tests passed without skips and Eclipse null analysis passed. Live port colors and multiplayer remain unverified.

## Personal save follow-up on 29 December 2026

### 52. Saving before AE2 registers drops pattern bindings

**High · Reproduced.** On `336d93d`, a personal board loaded with `ae2Bindings` could save successfully before `PatternGraphRegistry` registered, yet the saved file lacked the entire tag. The pending tag could also survive a switch to another board.

**Fixed.** `BoardManager` writes pending bindings unchanged until the extension takes over. Registration shares the save and load lock. A failed page decode leaves the previous pending bindings intact. A successful load replaces them and a reset clears them.

**Verification.** `BoardSaveRecoveryTest.pendingPatternBindingsSurviveSavesAndStayWithTheirBoard` failed before the fix and now passes with temporary compressed files, including a malformed second board, a switch to a board without bindings and a reset. All 1,686 StarT/EMI tests passed without skips and Eclipse null analysis passed. Live AE2 and multiplayer remain unverified. Previously discarded bindings require a backup or manual rebinding.

## Recipe correctness on 30 December 2026

**What this change does:** This review follows recipes from EMI and JEI through ingredient selection, switching, saved boards and production totals on `0043f23`. It assumes ordinary single-player editing and small production lines. Two suppliers and one consumer suffice for the shared-flow failures.

Of 20 temporary JUnit checks on JDK 17 with StarT/EMI, 17 failed across items 53–61 and 63. The three controls passed. An unrelated wire did not feed a recipe, one capped supplier voided its surplus correctly, and two suppliers split demand correctly just above the threshold in 61. Item 59 tests the JEI collector in isolation. Item 62 is a source review. Separately, all 1,686 existing StarT/EMI tests passed without skips. Add permanent regression cases with each fix.

### Must fix

### 53. Rebuilding recipe ports loses the selected ingredient

**Fixed.**

Before the fix, `RecipeSpecPortProjectionTest.selectedIngredientSurvivesSteamPortsReloadAndWiredUndo` got iron instead of gold after adding a steam port, reloading NBT and undoing a switch. Undo restored the gold wire. Rebuilding now reapplies valid selections by core slot and ingredient type, skipping auxiliary ports. Undo and redo use the captured port lists. The focused test passed, including the new recipe's iron default and unchanged base recipe. All 1,687 offline StarT/EMI tests and Eclipse null analysis passed with JDK 17. No live client or multiplayer checks.

- **What this is:** A recipe can accept several materials. The player or a wire selects one on the visible input. See `api/model/RecipeNode.java:1190–1211,1266–1277` and `api/storage/RecipeNodeSerializer.java:163–186`.
- **Problem:** With iron first and gold selected, rebuilding ports, saving and loading the node, and undoing a recipe switch each restored iron. In the wired undo check the gold wire returned but the input showed iron. The saved selection gets overwritten by the original recipe.
- **Fix:** Preserve the selected ID by original recipe slot when rebuilding the same recipe. Apply only valid choices and restore the captured choices in `api/history/command/SwitchRecipeCommand.java:118–180`. Test a machine with extra hardware ports too.
- **If we skip it:** Reopening a board can change its material requirements without a player edit.

### 54. Switching recipes collapses duplicate output wires

**Fixed.**

`FlowGraph` now matches inputs and outputs separately by type, ID and occurrence in recipe order. Every wire on a slot uses the same destination slot. The switch command retains both sets of endpoints and wire settings for undo and redo.

Before the fix, `RecipeSwitchTest.duplicatePortsKeepWiresThroughSwitchUndoAndRedo` started with five wires and retained four. After the fix, the focused test kept all five through switch, undo and redo, including duplicate inputs with different limits, duplicate outputs feeding one input and a second consumer on one output. All 1,688 offline StarT/EMI tests and Eclipse null analysis passed with JDK 17. The test used synthetic recipes. Live client and multiplayer remain unverified.

- **What this is:** `api/model/FlowGraph.java:1007–1080` reconnects matching ingredients after a switch. Create's iron ore crushing recipe has two separate crushed iron outputs.
- **Problem:** Wire two identical outputs to one input and switch to a template with the same two outputs. Both endpoints map to slot zero and the graph keeps one wire. The check started with two and ended with one.
- **Fix:** Match old slots to distinct new slots by type, ID and occurrence. Reuse each mapping for every wire on that slot. Test duplicate inputs, one output feeding multiple consumers, and undo and redo with different wire limits.
- **If we skip it:** A switch can silently remove supply and the next save keeps the reduced wiring.

### 55. Reset can bring back the previous recipe

**Fixed.**

Recipe switches now copy the incoming template's manual override flag and original recipe backup. Undo and redo restore the corresponding properties from the existing snapshots.

Before the fix, `RecipeSwitchTest.resetUsesActiveRecipeThroughSwitchUndoAndRedo` restored iron instead of gold. The test uses an LV macerator because switching to a vanilla furnace sets its duration to 200 ticks. Reset now restores gold at 40 ticks after switching and redoing, iron at 20 ticks after undoing, and the original gold duration when switching to an already edited template. The focused tests, all 1,689 offline StarT/EMI tests and Eclipse null analysis passed with JDK 17. Live client and multiplayer remain unverified.

- **What this is:** The reset button in `client/gui/dialog/config/RecipeOverrideView.java:566–574` restores the first saved recipe before manual edits. See `api/model/RecipeNode.java:1019–1029,1151–1178`.
- **Problem:** Override the duration of an iron recipe, switch to gold, change the duration again and press Reset. The output became iron again. `api/model/FlowGraph.java:964–999` left the iron backup attached to the gold recipe.
- **Fix:** Replace the manual override flag and original recipe backup with the incoming template's state during the switch. Keep the previous backup in undo history. Test Reset on both sides of undo and redo.
- **If we skip it:** Resetting one duration can replace the entire set of ingredients under the new recipe name.

### 56. Recipe switches retain old heat and circuit requirements

**Fixed.**

`FlowGraph.switchNodeRecipe` now copies the template's temperature and circuit before reconciling hardware. An unrestricted recipe clears both requirements (0 K and circuit −1). Circuit 0 remains a valid setting.

`NodeMachineRecipeSwitchLifecycleTest.recipeRequirementsFollowSwitchUndoAndRedo` first reproduced 1,800 K and circuit 1 persisting instead of 3,600 K and circuit 2. The focused rerun passed for higher, lower and absent requirements, undo and redo. The installed 2,700 K coil stayed in place throughout. All 1,690 offline StarT/EMI tests and Eclipse null analysis passed with JDK 17. The test used simulated recipes. Live client and multiplayer remain unverified.

- **What this is:** `integration/emi/EmiRecipeConverter.java:141–171` and `integration/jei/JeiRecipeConverter.java:271–275` set the required temperature and programmed circuit. `api/model/FlowGraph.java:977–997` skips them during a switch.
- **Problem:** Switching a blast furnace from 1,800 K to 3,600 K left 1,800 K on the node. A separate switch from circuit 1 to 2 still showed 1. `compat/gtceu/helper/GTCEuCoilModifierHelper.java:345–355` uses that temperature for coil calculations.
- **Fix:** Copy the new recipe requirements before reconciling hardware, including defaults when a requirement disappears. Keep installed hardware separate. Test higher, lower and absent requirements.
- **If we skip it:** Players can plan with the wrong coil performance or configure the wrong circuit.

### 57. Switching from a dynamo can count a consumer as a generator

**Fixed.**

`FlowGraph.switchNodeRecipe` copies the template's generator flag and nullable energy override. A null override restores adapter-based energy selection. Recipe snapshots now restore the override alongside the flag on undo and redo.

`RecipeSwitchTest.powerFollowsRecipeThroughSwitchUndoAndRedo` first reproduced a switched macerator retaining both the generator flag and FE override. It reported −2 EU/t and 8 FE/t against a fresh macerator's 8 EU/t and 0 FE/t. The focused rerun matched fresh nodes for net EU/t, peak EU/t and FE/t in both directions through undo and redo. All 1,691 offline StarT/EMI tests and Eclipse null analysis passed with JDK 17. The test used simulated nodes. Live imports and multiplayer remain unverified.

- **What this is:** Thermal dynamos generate Forge Energy (FE). GregTech machines normally consume Energy Units (EU). `api/solver/FlowSummaryAggregator.java:539–576` uses the energy type and generator flag to total power.
- **Problem:** A Thermal dynamo switched to a GregTech macerator retained the generator flag. A separate FE-to-EU switch retained FE. `api/model/FlowGraph.java:977–999` skips both fields and `api/history/command/SwitchRecipeCommand.java:19–39` omits the energy override.
- **Fix:** Transfer the generator flag and nullable energy override from the template. Include the override in undo and redo. Check both directions against a freshly imported node's power totals.
- **If we skip it:** A production line can appear to supply power it needs to consume.

### 58. Hidden and discarded outputs follow slot numbers after a switch

**Fixed.** Recipe switches use the wire mapping for hidden inputs, hidden outputs and discarded outputs. Unmatched settings drop out. History snapshots copy all three sets for undo and redo.

`RecipeSwitchTest.portSettingsFollowIngredientsThroughSwitchUndoAndRedo` failed before the fix because all three settings stayed at slot 1 when gold moved to slot 0. The focused rerun passed for reversed ports and a shorter iron-only recipe, including undo and redo of both switches. All 1,692 offline StarT/EMI tests and Eclipse null analysis passed with JDK 17. Synthetic recipes only. Live UI and multiplayer remain unverified.

- **What this is:** A player can hide a port or discard its excess output. `api/model/FlowGraph.java:999–1022` remaps wires while `api/model/RecipeNode.java:1280–1298` keeps these settings by index.
- **Problem:** Start with iron then gold and mark gold for disposal. Reverse the output order by switching recipes. Iron is now marked for disposal. A separate check reproduced the same error with a hidden port.
- **Fix:** Reuse the slot mapping from 54 for hidden and discarded ports. Drop unmatched settings and restore the old sets on undo. Test a shorter replacement recipe too.
- **If we skip it:** The board can hide a wanted product or subtract it from available output.

### 59. JEI imports random Create crushing results as guaranteed

**Fixed.** JEI and EMI now read Create processing rolls from the same helper. JEI matches repeated item IDs in order and leaves sequenced assembly to its weighted pool.

`JeiRecipeIntegrationTest.createCrushingPreservesIndependentRolls` reproduced four guaranteed results with the old converter. The corrected chances match Create 6.0.8's bundled iron ore recipe (100%, 75%, 75%, 12.5%), giving one expected cobblestone per eight crushes. The test uses a mock JEI category and vanilla stand-ins. All 1,693 tests passed on both StarT/EMI and StarT/JEI with JDK 17. Eclipse null analysis passed. The JEI test classpath includes EMI. Live imports, pack overrides and multiplayer remain unverified.

- **What this is:** Create 6.0.8's bundled `data/create/recipes/crushing/iron_ore.json` gives one guaranteed crushed iron, another at 75%, an experience nugget at 75% and cobblestone at 12.5%.
- **Problem:** Create's `CrushingCategory` sends a plain stack to JEI and puts the chance in a tooltip. `integration/jei/JeiRecipeLayoutCollector.java:438–455` returned chance 1 for the cobblestone slot. `integration/jei/JeiRecipeConverter.java:113–153,296–300` never reapplies those rolls.
- **Fix:** Read ordinary Create processing rolls from the backing recipe as EMI does in `integration/emi/EmiSlotChanceExtractor.java:87–110`. Match repeated IDs in order and keep sequenced assembly's separate weighted pool. Test all four outputs through JEI.
- **If we skip it:** Eight crushes predict eight cobblestone instead of one on average. The bundled recipe was checked independently of pack overrides.

### 60. Shared recipe demand hides discarded surplus

**Fixed.** The summary now uses the ETA calculation to split actual consumption by allocated wire flow. Before the fix, `MassBalanceVoidTest.cappedProducerDiscardsOnlyItsUnusedShare` passed the single-producer check (8/s discarded) but reported 0/s discarded with both producers. The capped wire supplies 2 of 12/s, so its producer contributes 1⅔ of the 10/s consumed. The focused rerun confirmed 8⅓/s discarded and 1⅔/s available. All 1,694 offline StarT/EMI tests and Eclipse null analysis passed with JDK 17. This used a synthetic graph. In-game and multiplayer behavior remain unverified.

- **What this is:** `api/solver/FlowSummaryAggregator.java:488–513` subtracts connected demand from each output marked for disposal.
- **Problem:** Two producers each make 10/s for one recipe consuming 10/s. Cap the first wire at 2/s and discard excess on that producer. At least 8/s must be discarded. The summary showed zero discarded and 10/s available because it charged the full demand to the first producer.
- **Fix:** Subtract only the producer's share of actual consumption using allocated wire rates, as in `ProductionETACalculator.downstreamConsumption`. Test the shared case alongside the single capped producer, which correctly discarded 8/s.
- **If we skip it:** Batch plans can promise material that the player has configured the machine to discard.

### 61. Small recipes show twice the demand on each supplier

**Fixed.** Machines and junctions now split demand in proportion to every positive total supply. Zero supply still shows full demand. Before the fix, `FixedPointEfficiencySolverTest.smallDemandIsSharedBetweenSuppliers` reproduced double demand at 0.000098/s and 0.0001/s on both paths. The 0.000102/s cases passed. The focused rerun confirmed that both suppliers showed half the demand and balanced outputs in all six cases. All 1,695 offline StarT/EMI tests and Eclipse null analysis passed with JDK 17. These synthetic graphs do not verify live UI or multiplayer behavior.

- **What this is:** `api/solver/FlowSummaryAggregator.java:177–200` divides a consumer's demand among its suppliers for output cards and tooltips.
- **Problem:** Two equal producers exactly fed one recipe at full efficiency. At combined rates of 0.000098/s and 0.0001/s, each producer showed the whole demand. At 0.000102/s each correctly showed half. The fixed cutoff remains after item 51.
- **Fix:** Divide for every positive total supply in both the machine and junction paths. Keep a separate zero-supply case. Test all three scales through `getOutputPortStats`.
- **If we skip it:** A balanced rare-product line looks undersupplied on both output cards.

### 62. JEI search misses ingredients used every tick in mixed recipes

**Fixed.**

The JEI index now reads `tickInputs` and `tickOutputs` alongside per-operation materials before layout fallback. Search uses IDs and names, so it needs no duration scaling.

`JeiRecipeIntegrationTest.mixedRecipeIndexesTickFluidsAlongsideItems` reproduced both misses. Conversion included water as input and lava as output, but only the iron ingot and nugget matched exact searches. The focused rerun found all four. All 1,696 offline StarT/EMI tests and Eclipse null analysis passed on JDK 17. This used a mock JEI category. No separate JEI profile, live client or multiplayer checks were run.

- **What this is:** `integration/jei/JeiRecipeSearchIndexer.java:76–110` builds the searchable material lists. `integration/jei/JeiRecipeConverter.java:99–115` builds the actual node.
- **Problem:** For a GregTech recipe with one item per operation and water every tick, the index takes the item, skips the layout fallback and never reads the tick inputs. The imported node includes both. The same omission applies to mixed outputs.
- **Fix:** Include the tick ingredient IDs on each side before the fallback, using the existing GTCEu extraction helpers. Test that searching by the tick fluid finds the same recipe that conversion produces.
- **If we skip it:** Searching from a fluid port can miss a valid recipe. This path was traced in source only.

### Should fix

### 63. Cycling an ingredient after reload can repeat the current choice

**Fixed.** `IngredientStack.setAlternatives` now derives the cycling position from the selected ID after filtering duplicates. Copies and amount changes use that same position. The NBT format is unchanged.

`GraphSerializationTest.ingredientCyclesFromSavedChoiceInBothDirections` reloaded gold between iron and copper in two independent stacks. Before the fix, the first forward step repeated gold and the first backward step chose copper. The focused rerun reached copper forward and iron backward. All 1,697 offline StarT/EMI tests and Eclipse null analysis passed on JDK 17. This was an in-memory NBT check. Live scrolling and multiplayer remain unverified.

- **What this is:** `api/model/IngredientStack.java:74–87,135–151,305–314` stores a selected ID and uses a numeric position to cycle through alternatives.
- **Problem:** Save an ingredient with choices iron and gold while gold is selected. The stack alone reloads as gold, but its position starts at zero. Cycling forward once picks gold again. This occurs independently of the node rebuild in 53.
- **Fix:** Derive the position from the selected ID when replacing the alternatives list. Test both directions after loading a non-first choice.
- **If we skip it:** The first scroll after loading can do nothing or jump to the wrong ingredient.

**Verdict.** Items 53–63 have permanent regression coverage. The final review found three more flow cases, covered below.

**Not checked:** Live EMI or JEI imports, pack-specific recipe overrides, multiplayer and performance under load.

## Flow follow-ups on 30 December 2026

All three cases failed with the solver from `8fb3614` and on `a271044`.

### 64. Exported material counts as discarded surplus

**Fixed.** A producer made 10/s and exported 6/s through a junction. With another independent producer making 10/s of the same material, the summary discarded all 10/s from the first producer. The independent supply exposed the error because the page surplus no longer limited the discard to 4/s.

`ProductionETACalculator.downstreamConsumption` now counts allocated exports alongside local consumption and fixed drains. `CrossPageJunctionFlowTest.exportedOutputIsNotDiscarded` checks 6/s exported, 4/s discarded and 10/s still available.

### 65. A void junction can hide discarded surplus on a shared input

**Fixed.** Two producers each made 10/s for a consumer using 10/s. The first wire was capped at 2/s. A void junction on the first producer reported zero discarded because it subtracted the consumer's entire demand.

`FlowSummaryAggregator` now collects distinct output ports and subtracts each port's share of actual consumption. `MassBalanceVoidTest.cappedProducerDiscardsOnlyItsUnusedShare` checks that a port flag, a void junction and both together each discard 8⅓/s and leave 1⅔/s available.

### 66. Output cards undercount demand when one supplier is capped

**Fixed.** In the same graph the output cards showed 2/s and 5/s for a consumer using 10/s. The capped wire showed its limit while the other wire used half the demand based on nominal production.

`resolveConnectedDemand` splits shared demand by allocated wire flow. The same regression checks that allocations of 2/s and 10/s give demand shares of 1⅔/s and 8⅓/s. A wire limit bounds its displayed demand.

**Verification for 64–66.** The focused solver tests passed. All 1,698 offline tests passed without skips on both StarT/EMI and StarT/JEI with JDK 17. The StarT/EMI build and Eclipse null analysis passed. The JEI test classpath includes EMI. These synthetic graphs do not verify live rendering or multiplayer.

## Remaining verification

Include the save cases from the follow-up reviews in the combined two-player checks.

Local save protection (1), team metadata and draft protection (2–3), module removal, paste and autosave (4–6), graph recovery (7), team isolation (8), compound Cut history (9), wire weights (10), batch ingredient scaling (11), global material balance (12), team junction loading (13), late join settings (14), web dashboard allocations (15), AE2 throughput (16), page selection after deletion (17) and bulk graph reconstruction (18) are complete in automated tests. Run the [combined multiplayer checks](TEST_CHECKLIST.md#5-dedicated-server--multiplayer-safety) with two players.

GTCEu chance normalization (19), per-tick ingredient rates (20), Create's weighted result pool (21) and Fired Crucible support (22) are complete.
