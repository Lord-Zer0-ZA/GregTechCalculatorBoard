# GregTech Calculator Board

This fork of [Amvermain's mod](https://github.com/Amvermain/GregTechCalculatorBoard) targets accurate factory planning in Star Technology and reliable personal and multiplayer boards. When choosing among open issues, prioritize loss of player edits. For machine behavior, compare the board with the pack's recipes and configured machines.

## Next review cycle

Prioritize [calculation accuracy](docs/CODE_REVIEW.md#next-review-cycle) over new features and broad refactoring. Risks to player edits still come first. Before another broad review, implement [the first Forge GameTest](docs/TEST_CHECKLIST.md#first-machine-comparison) and compare one operating GTCEu machine with the board. The gameplay tasks are planned. Keep test code and fixtures out of the release jar and use disposable worlds and isolated run directories.

Continue seeded graph tests and outstanding two-player checks alongside the [gameplay automation plan](docs/TEST_CHECKLIST.md#gameplay-automation-plan). Record headless, development server, client, multiplayer and full pack results separately. Use the smallest failing graph or factory to guide code review.

## Getting started

- Run `git status --short --branch` and inspect existing diffs before editing. Keep unrelated work out of your commits.
- Read [the fork goals and build instructions](README.md#building-from-source) and the relevant finding in [the code review](docs/CODE_REVIEW.md). Findings retain the original bug description after a fix. Check the status, tests and current code before acting.
- Use JDK 17 and the Gradle wrapper. The default profile uses Minecraft 1.20.1, Forge, StarT GTCEu and EMI. Check `gradle.properties` for versions and `build.gradle` for profile selection. Compilation and tests require the local integration jars listed in the README under `instance/mods/`.
- Keep pack jars, worlds and local settings out of Git. Use a disposable world for save recovery tests. Both `deployToInstance` and `cleanDeploy` can delete existing mod jars in the configured instance.

## Before committing and pushing code

For Java changes, run `JAVA_HOME="$PWD/.gradle/jdk17" bash gradle/check-nulls.sh` after the tests when VS Code's Java extension is available. Check production and test callers when adding null annotations. Report if the check was unavailable. See [Building from Source](README.md#building-from-source).

The Eclipse check now fails on redundant checks and impossible null comparisons too. Use `ClientSafetyHelper.getMinecraftIfAvailable()` and `getFontIfAvailable()` where startup or headless tests can lack a client or font. Keep nullable inputs normalized at construction and deserialization.

The check reproduced 294 redundant checks and 60 impossible comparisons on `05c286f`. The cleanup cleared all 354. All 1,641 tests passed on both StarT/EMI and StarT/JEI. The JEI test classpath also includes EMI. No live client or multiplayer verification.

Always update `AGENTS.md` and the relevant project documentation before committing code changes. Record what changed, what was verified and any remaining limitations. Include the documentation in the same commit as the code. Before pushing, check that the outgoing commits include those updates.

## Where to start tracing a change

Production Java lives under `src/main/java/com/gtceu/calcboard/`. Tests mirror the package tree under `src/test/java/`.

| Area | Entry points |
| --- | --- |
| Recipe import | Follow `integration/emi` or `integration/jei` into the relevant `compat` package. Check `api/model/IngredientStack` for how amounts and chances survive import. |
| Rates and totals | Start at `api/model/NodeRateCalculator`. Check consumers in `api/solver`, especially `FlowGraphSolver`, `FlowSummaryAggregator`, `BatchRunSolver` and `ProductionETACalculator`. |
| Machine configuration | Check `api/catalog`, the mod's helpers in `compat` and material counts in `api/bom`. |
| Local boards and edits | Trace `api/storage/BoardManager`, `BoardPageManager` and `RecipeNodeSerializer`. Check undo and redo in `api/history/command` when changing edits. |
| Team workspaces | Follow `client/team/ClientWorkspaceState` through `network/packet` to `server`. Check full and chunked commits, rejected edits and stale clients. |
| Client UI | Start with `client/gui/BoardScreen` and `client/event/ClientForgeEvents`. User-facing strings live in `src/main/resources/assets/gtcalcboard/lang/`. |

For deeper context see the [architecture guide](docs/ARCHITECTURE.md), [technical specifications](docs/en_us/CODE_SPECIFICATION.md) and [decision records](docs/adr/README.md).

## Fork history and regression cases

Use `git show <commit>` to recover the implementation and tests behind these decisions. [CHANGELOG.md](CHANGELOG.md) covers release history.

- **Pack support** — `b563d4a` records 2.4.4. `d474f1a` made StarT GTCEu the default. The Basic Compound Generator uses controller voltage, scales output and materials with dynamo slices, and respects zero parallel capacity (`ebfc958`, `f363fe1`, `77e9d72`, `79e30c2`).
- **Save protection** — A failed local load must leave the original save intact (`1043b48`). Team renames and moves update metadata without replacing a newer server graph with a stale client copy (`8db3bfb`).
- **Calculation correctness** — Scale the ingredient selected for batch duration (`cb3a565`). Normalize GTCEu chances by the recipe's own maximum (`0726b03`). Preserve the distinction between per-tick and per-recipe amounts through overclocking, summaries and ETA (`1d379e5`).
- **Compatibility** — GTCEu recipes can have an unset recipe type. Keep the fallback when changing recipe handling (`bf1a3d5`).
- **Create Sequenced Assembly** — `f214084` fixed review item 21. Trace EMI imports through `EmiStepRecipeDetector`, `CreateModAdapter` and `CreateSequencedRecipeExtractor`. Create rolls once across the result pool. Divide each positive weight by the total, preserve stack counts and emit the outcomes only on the last step of the final loop. Keep the single-result fallback for older recipes. Existing saved assemblies need re-importing.
- **Sign editors** — The same commit fixed item 23. Both sign editors inherit `AbstractSignEditScreen` and handle text without a focused `EditBox`. Keep the check in `ClientForgeEvents.isScreenTypingActive`. In the development client, the user verified that `B` and `Shift+A` typed normally on both regular and hanging signs.

## Handoff on 23 December 2026

Both fixes were pushed to `origin/main` in `f214084`. All 1,589 tests passed on the StarT/EMI profile. The in-game checks used the development client. These results do not cover multiplayer or a separate JEI-only run.

- **Recipe and flow review** — [Items 42–43](docs/CODE_REVIEW.md#recipe-and-flow-correctness-on-28-december-2026) passed all 1,676 StarT/EMI tests and Eclipse null analysis. Run `CrossPageJunctionFlowTest` for repeated shortages, zero supply, recovery, local limits and shared sources. Estimate requests with active imports available before applying allocations. Live client and multiplayer remain unverified.
- **Review items 44 and 48** — Infinite sources serve capped remote requests independently of local wires. Bound unrestricted requests by available finite supply before splitting. Run `CrossPageJunctionFlowTest` for both cases. All 1,678 StarT/EMI tests and Eclipse null analysis passed. Live UI and multiplayer remain unverified.
- **Review items 45–46** — Keep small positive rates through summary and batch scaling. Use `getSingleOutputExpectedAmount` for batch port statistics and node cards. Run `MassBalanceVoidTest` and `StoichiometricBatchViewTest` for rare targets, voided products and tier boosts. All 1,680 StarT/EMI tests and Eclipse null analysis passed. Live UI and multiplayer remain unverified.
- **Review item 47** — Keep every finite positive cap through wire updates, NBT and junction edits. Zero means unlimited. Run `CrossPageJunctionFlowTest` and `JunctionSupplyDialogTest` for allocation and editable precision. All 1,682 StarT/EMI tests and Eclipse null analysis passed. Live UI and multiplayer remain unverified.
- **Review items 49–50** — Use allocated shares of actual consumption for depletion and require an uncapped path for infinite inflow. Run `ETACalculationTest` for unequal supplies, surplus, relay contributions and caps. All 1,684 StarT/EMI tests and Eclipse null analysis passed. Live UI and multiplayer remain unverified.

- **Review item 51** — Keep port comparisons relative to the reference rate and divide by every positive nominal rate. Run `FixedPointEfficiencySolverTest` for half supply across scales, zero demand, throttling and output imbalance. All 1,685 StarT/EMI tests and Eclipse null analysis passed. Live UI and multiplayer remain unverified.
- **Review item 52** — Preserve pending AE2 pattern bindings until registration. Replace them only after page decoding succeeds and clear them on reset. Run `BoardSaveRecoveryTest` for temporary file round trips and board switches. All 1,686 StarT/EMI tests and Eclipse null analysis passed. Live AE2 and multiplayer remain unverified.
- **Review item 53** — Reapply valid ingredient IDs by core slot and type, skipping hardware ports. Use captured ports for recipe switch history. `RecipeSpecPortProjectionTest.selectedIngredientSurvivesSteamPortsReloadAndWiredUndo` reproduced gold reverting to iron on steam projection, NBT reload and wired undo, then passed including redo. All 1,687 offline StarT/EMI tests and Eclipse null analysis passed with JDK 17. Live client and multiplayer remain unverified.
- **Review item 54** — Match duplicate ports by type, ID and occurrence before remapping wires. `RecipeSwitchTest.duplicatePortsKeepWiresThroughSwitchUndoAndRedo` reproduced five wires dropping to four, then preserved all five and their limits through switch, undo and redo. The focused rerun, all 1,688 offline StarT/EMI tests and Eclipse null analysis passed with JDK 17. Synthetic recipes only. Live client and multiplayer remain unverified.
- **Review item 55** — Copy the incoming template's manual override flag and original recipe backup together. `RecipeSwitchTest.resetUsesActiveRecipeThroughSwitchUndoAndRedo` reproduced Reset restoring iron instead of gold and now covers both history directions and edited templates. Use an LV macerator for custom durations because vanilla furnace switches set 200 ticks. All 1,689 offline StarT/EMI tests and Eclipse null analysis passed with JDK 17. Live client and multiplayer remain unverified.
- **Review item 56** — Copy recipe temperature and circuit before hardware reconciliation. `NodeMachineRecipeSwitchLifecycleTest.recipeRequirementsFollowSwitchUndoAndRedo` reproduced stale 1,800 K and circuit 1 on a switch to 3,600 K and circuit 2. The focused rerun covered higher, lower and absent requirements, undo, redo and retention of the installed 2,700 K coil. It passed along with all 1,690 offline StarT/EMI tests and Eclipse null analysis on JDK 17. Simulated recipes only. Live client and multiplayer remain unverified.
- **Review item 57** — Copy the generator flag and nullable energy override on recipe switches and restore both from history. `RecipeSwitchTest.powerFollowsRecipeThroughSwitchUndoAndRedo` reproduced −2 EU/t instead of 8 EU/t on a macerator switched from a dynamo. The focused rerun matched fresh power totals both ways through undo and redo. All 1,691 offline StarT/EMI tests and Eclipse null analysis passed with JDK 17. Simulated nodes only. Live imports and multiplayer remain unverified.
- **Review item 58** — Reuse wire matches for hidden inputs, hidden outputs and discarded outputs. Copy the sets into switch history. `RecipeSwitchTest.portSettingsFollowIngredientsThroughSwitchUndoAndRedo` reproduced all three settings staying at slot 1 when gold moved to slot 0. The focused rerun covered reordering, removal in a shorter recipe, undo and redo. It passed along with all 1,692 offline StarT/EMI tests and Eclipse null analysis on JDK 17. Synthetic recipes only. Live UI and multiplayer remain unverified.
- **Review item 59** — Keep ordinary Create rolls in occurrence order for duplicate outputs. Use `JeiRecipeIntegrationTest.createCrushingPreservesIndependentRolls` for the iron ore example. The old converter treated all four outputs as guaranteed. The mock import now predicts one cobblestone per eight crushes. All 1,693 tests passed on both StarT/EMI and StarT/JEI with JDK 17. Eclipse null analysis passed. The JEI test classpath includes EMI. Live imports, pack overrides and multiplayer remain unverified.
- **Review item 60** — Keep discarded surplus tied to each wire's share of actual consumption through `ProductionETACalculator.edgeConsumption`. `MassBalanceVoidTest.cappedProducerDiscardsOnlyItsUnusedShare` reproduced 0/s discarded with two suppliers. The focused rerun confirmed 8/s discarded alone and 8⅓/s discarded with 1⅔/s available when sharing demand. All 1,694 offline StarT/EMI tests and Eclipse null analysis passed on JDK 17. Synthetic graph only. Live UI and multiplayer remain unverified.
- **Review item 61** — Keep direct and junction demand sharing together in `FlowSummaryAggregator.resolveConnectedDemand`. Divide whenever total supply is positive and retain full demand at zero. `FixedPointEfficiencySolverTest.smallDemandIsSharedBetweenSuppliers` reproduced double demand at 0.000098/s and 0.0001/s on both paths. The focused rerun confirmed balanced shares at both rates and 0.000102/s. All 1,695 offline StarT/EMI tests and Eclipse null analysis passed with JDK 17. Synthetic graphs only. Live UI and multiplayer remain unverified.
- **Review item 62** — Index GTCEu tick inputs and outputs before JEI layout fallback. `JeiRecipeIntegrationTest.mixedRecipeIndexesTickFluidsAlongsideItems` reproduced missing water and lava matches despite both fluids appearing on the converted node. The focused rerun found both fluids and both items. All 1,696 offline StarT/EMI tests and Eclipse null analysis passed on JDK 17. Mock JEI category only. No separate JEI profile, live client or multiplayer checks.
- **Review item 63** — Derive the cycling position from the selected ID in `IngredientStack.setAlternatives`. `GraphSerializationTest.ingredientCyclesFromSavedChoiceInBothDirections` reproduced gold repeating forward and copper appearing backward after reloading gold. The focused rerun reached copper forward and iron backward. All 1,697 offline StarT/EMI tests and Eclipse null analysis passed on JDK 17. In-memory NBT only. Live scrolling and multiplayer remain unverified.
- **Review items 64–66** — Count allocated exports in downstream consumption, collect discarded output ports once and split shared demand by wire allocations. Run `CrossPageJunctionFlowTest` and `MassBalanceVoidTest` for independent surplus, capped supply and overlapping disposal settings. All 1,698 tests passed on both StarT/EMI and StarT/JEI with JDK 17. The EMI build and Eclipse null analysis passed. JEI tests also load EMI. Live client and multiplayer remain unverified.
- **Save priorities** — Items 1–41 have fixes. The [28 December review](docs/CODE_REVIEW.md#team-edits-and-rate-calculations-on-28-december-2026) reproduced five more issues on `7baa583`. Eight temporary checks failed as described. All 1,667 regular StarT/EMI tests passed separately. Add permanent regression tests with each fix. No live client or two-player verification.
- **Solver comparison** — [Items 34–36](docs/CODE_REVIEW.md#solver-comparison-with-diaehajib-on-23-december-2026) reproduced on our build using temporary checks. Keep fractional machine counts at full precision through NBT reload. Keep the bauxite loop (34) separate from startup inventory. For item 36, run `FractionalAutoRatioTest`. The original Diesel board reached 18, 180 and 720 mB/s in both orders. All 1,667 StarT/EMI tests and Eclipse null analysis passed. No live client or pack measurements.
- **Fired Crucible** — [Review item 22](docs/CODE_REVIEW.md#22-account-for-the-heat-source-when-calculating-fired-crucible-rates) is complete. All 1,593 tests passed on StarT/EMI. Dev client screenshots confirmed the calculated Crushed Tuff rates at heat 0–4. Single-click cycling past both torch types passed the in-game retest. Keep standing and wall variants grouped when their translation key and heat match.

## Verification

**Prefer the development client for in-game testing whenever possible.** Use the full Star Technology pack when the behavior depends on pack-specific recipes, configuration or mod interactions that the development client cannot reproduce.

Run `./dev-client.sh --offline` to create or rejoin `CalcBoard Dev` in the dev client. It starts in Creative on Peaceful with cheats enabled. Pass the same Gradle init scripts on subsequent launches to keep the mod set consistent. For Fired Crucible testing in this checkout, use `./dev-client.sh --offline -I build/crucible-client/init.gradle` while the ignored Ex Nihilo and NovaCore helper exists. Plain `./gradlew runClient` still opens the menu.

Two launches on 23 December 2026 verified world creation and rejoining. The world clock advanced across launches and the server reported Creative, Peaceful and cheats enabled both times. The release jar excluded the dev launcher.

Add a focused regression test for behavior changes. For example, run `./gradlew test --tests '*BatchRunSolverTest'` for batch changes, then `./gradlew test` for the suite. With the cached JDK and dependencies in this checkout, use:

```sh
JAVA_HOME="$PWD/.gradle/jdk17" ./gradlew --offline test
```

Use `./gradlew build` to package the mod and `./gradlew build -Pgtceu_variant=official` to check the official GTCEu profile. `./gradlew runClient` loads a subset of the pack. Use the [smoke checklist](docs/TEST_CHECKLIST.md) for manual checks. Record automated, in-game and multiplayer results separately when updating a review finding.

### Multiplayer regression tests

Use `WorkspaceSaveOrderingTest` for delayed responses. Keep server pages in `TeamWorkspaceData`, load separate client graphs from compressed bytes and deliver replies in the desired order without sleeps. Check both node IDs and dirty flags. Reset the client singleton between cases. For server-side checks, `WorkspaceMetadataUpdateTest` shows how to exercise a packet's decision logic with a supplied lock check.

[Review item 3](docs/CODE_REVIEW.md#3-keep-unsaved-edits-through-a-rejected-or-delayed-commit) now runs in the default suite. All 1,603 tests passed on StarT/EMI. Match graph replies and settings changes by team, page and request ID. Keep a rejected draft's original revision so a retry cannot overwrite another player's graph. Drafts survive refreshes in memory until disconnect. Use blueprint export for recovery. Use matching modded clients and servers. Headless sends skip the Forge channel. Verify actual delivery and locks separately with two connected players.

[Review item 7](docs/CODE_REVIEW.md#7-separate-damaged-graph-data-from-an-intentionally-empty-page) keeps the last decoded graph available during a failed refresh and blocks edits until a successful retry. Only a zero-length payload deliberately loads an empty page without decoding. Keep `WorkspaceGraphRecoveryTest` in the default suite. All 1,610 tests passed on StarT/EMI. Run the [combined two-player checks](docs/TEST_CHECKLIST.md#5-dedicated-server--multiplayer-safety) for items 3, 7 and 8 later. The retry UI has not been tested in game.

[Review item 8](docs/CODE_REVIEW.md#8-keep-team-state-separate-when-membership-changes) isolates team changes. Set the client team before loading pages in tests. Keep drafts keyed by team and page, clear partial downloads on switches and verify the packet team before assembly. All 1,615 StarT/EMI tests passed. Live membership changes, heartbeat refresh and dialog cleanup still need two-player verification.

[Review item 4](docs/CODE_REVIEW.md#4-capture-the-module-page-tree-before-delete-or-cut) passed all 1,621 StarT/EMI tests. Capture module descendants before mutation and keep history on the edited graph. Run `SubPageModuleUndoRedoBugTest` and `TeamSubPageModuleIntegrationTest` for Delete and Cut. Check in-game controls and two-player persistence later with items 3, 7 and 8. Page deletions and restores use separate server requests.

[Review item 5](docs/CODE_REVIEW.md#5-give-pasted-modules-their-own-pages) passed all 1,627 StarT/EMI tests. Capture the registered pages before Cut and remap their contents for every paste, including Duplicate. Keep wires, frame members, compound masters, pins and port origins aligned with the cloned nodes. Run `TeamSubPageModuleIntegrationTest` for both workspace directions and local save reload. Existing shared references are unchanged. In-game controls and two-player delivery still need verification.

[Review item 6](docs/CODE_REVIEW.md#6-preserve-module-identity-during-team-autosave) passed all 1,629 StarT/EMI tests. Route manual and automatic graph uploads through `ClientWorkspaceState.sendGraph`. Keep the draft base revision separate from current page metadata. `WorkspaceMetadataUpdateTest` captures one and two chunks with `RecordingWorkspace` and checks both outgoing metadata and reloaded pages. Live return navigation and delivery remain unverified.

[Review item 9](docs/CODE_REVIEW.md#9-keep-the-complete-compound-machine-in-cut-history) passed all 1,632 StarT/EMI tests. Keep Cut and Delete on the same selection expansion path. Capture ordered frame membership before removing nodes. Run `SelectionRemovalTest` for layer and frame cuts, sibling wires and shared pools. In-game controls and multiplayer remain unverified.

[Review item 10](docs/CODE_REVIEW.md#10-preserve-wire-weights-when-endpoints-change) passed all 1,634 StarT/EMI tests. Use `ConnectionEdge.withSource` and `withTarget` to keep wire settings when changing one endpoint. Keep paste history aligned with the inserted edge. Run `WireRemappingTest` for weighted and zero-weight branches through paste, undo, redo, grouping and expansion. Double-click junction insertion and multiplayer still need live checks.

[Review item 12](docs/CODE_REVIEW.md#12-account-for-every-material-in-the-global-balance) passed all 1,636 StarT/EMI tests. Keep global totals, dashboard rows and contribution lookups keyed by selected ingredient type and ID. Apply the balance tolerance after summing pages. Run `GraphSerializationTest` for overlapping alternatives and small rates. Dashboard rendering and multiplayer remain unverified.

[Review item 13](docs/CODE_REVIEW.md#13-distinguish-unloaded-team-pages-from-broken-junctions) passed all 1,637 StarT/EMI tests. Use `ClientWorkspaceState.coordinateTeamFlow` for team junctions. Keep pending sources out of allocations until the current revision arrives. Run `CrossPageJunctionFlowTest` for both load orders, delayed replies and confirmed removal. Live multiplayer and the in-game and web displays remain unverified.

[Review item 14](docs/CODE_REVIEW.md#14-send-team-page-settings-to-late-joiners) passed all 1,639 StarT/EMI tests. Keep the optional settings block after the module fields in workspace metadata. Run `WorkspaceSaveOrderingTest` for late joins, older saves, pending edits and stale refreshes. A live two-player restart check remains pending.

[Review item 15](docs/CODE_REVIEW.md#15-use-solver-allocations-in-the-web-dashboard) passed all 1,641 StarT/EMI tests. Keep web wire rates on the same allocator as tooltips. Run `BoardJsonSerializerTest` for priorities, caps, weights, unequal demand and infinite supply. Live web and multiplayer checks remain pending.

[Review item 16](docs/CODE_REVIEW.md#16-include-subtick-batches-in-ae2-throughput-estimates) passed all 1,644 StarT/EMI tests and Eclipse null analysis. Keep fractional capacity through AE2 timing and count subtick batches once. A blocked plan uses −1 ticks and infinite seconds, while zero ticks means an empty plan. Run `PageDurationEvaluatorTest` and `Ae2CraftingPlanEvaluatorTest`. Live AE2 and multiplayer checks remain pending.

[Review item 17](docs/CODE_REVIEW.md#17-keep-the-current-page-selected-when-another-page-is-deleted) passed all 1,649 StarT/EMI tests and Eclipse null analysis. Keep direct removal and orphan cleanup on the same selection path. Run `OpenTabsManagerTest` for tab order, parent fallback and stored viewport. The live camera and multiplayer remain unverified.

[Review item 18](docs/CODE_REVIEW.md#18-invalidate-graph-caches-once-during-bulk-reconstruction) passed all 1,650 StarT/EMI tests and Eclipse null analysis. Keep interactive additions immediate and invalidate once after bulk attachment. Run `GraphSerializationTest` for first-solve and folded compound checks. The 1,000-node median NBT load fell from 4.385 to 3.187 ms in memory. Live frame times and multiplayer remain unverified.

[Review item 24](docs/CODE_REVIEW.md#24-overwrite-can-replace-the-wrong-team-page) passed all 1,652 StarT/EMI tests and Eclipse null analysis. Capture `activeOverwriteTarget()` at dialog open and confirm through `overwriteTeamPage`. Run `WorkspaceMetadataUpdateTest` and `WorkspaceSaveOrderingTest` for changed destinations, personal exports and team drafts. Live UI and two-player verification remain pending.

[Review items 25 and 30](docs/CODE_REVIEW.md#25-expanding-a-stale-module-can-discard-newer-child-edits) passed all 1,659 StarT/EMI tests and Eclipse null analysis. Run `TeamSubPageModuleIntegrationTest` and `SubPageModuleUndoRedoBugTest`. Resolve the registered child before expansion and record history from the same page. Only clean up an unchanged team child after the parent save succeeds. A conflict may leave an unreferenced page. Nested team navigation relies on cached graphs when the old parent disappears. Live UI and multiplayer remain unverified.

[Review items 26–27](docs/CODE_REVIEW.md#26-team-deletion-can-erase-a-newer-or-locked-page) passed all 1,655 StarT/EMI tests and Eclipse null analysis. Use protocol `2.6.0` on both sides. Capture delete revisions before confirmation. Reserve graph revision zero for creation and undo. Keep restored revisions above deleted ones across restart. Run `WorkspaceMetadataUpdateTest` for locks, delayed packets, retained drafts and module restoration. Live UI and multiplayer checks remain pending. Module and parent edits still use separate requests.

[Review item 28](docs/CODE_REVIEW.md#28-personal-save-recovery-accepts-malformed-graph-lists) passed all 1,660 StarT/EMI tests and Eclipse null analysis. Keep graph list validation in `FlowGraph.readGraphList`. Run `BoardSaveRecoveryTest` for failed loads, blocked writes and legacy recovery. Only temporary files were tested. Live client and multiplayer checks remain pending.

[Review item 29](docs/CODE_REVIEW.md#29-toolbar-blueprint-import-can-report-success-without-saving-a-team-edit) passed all 1,662 StarT/EMI tests and Eclipse null analysis. Keep toolbar and disk imports on the same dialog. Validate the original destination before calling `ensureEditPermission`, which registers the draft. New pages open in personal mode. Run `WorkspaceMetadataUpdateTest` for import, close and reload. Live UI and multiplayer remain unverified.

[Review item 31](docs/CODE_REVIEW.md#31-an-identical-team-graph-reply-clears-undo-history) passed all 1,663 StarT/EMI tests and Eclipse null analysis. Keep the loaded graph when both revision and compressed bytes match. Run `WorkspaceSaveOrderingTest` for undo and redo after acknowledgment and `WorkspaceGraphRecoveryTest` for retries. Live multiplayer remains unverified.

[Review item 32](docs/CODE_REVIEW.md#32-restoring-a-team-module-drops-page-settings) preserves voltage tier and automatic hatch settings on module restore. Send settings only for revision zero in direct and chunked uploads. Run `WorkspaceMetadataUpdateTest` for undo, reload, a second client and later autosaves. All 1,663 StarT/EMI tests and Eclipse null analysis passed. Live two-player verification remains pending.

[Review item 33](docs/CODE_REVIEW.md#33-recent-saves-labels-current-content-as-an-earlier-revision) distinguishes current pages from drafts. Use server membership for history actions because deleted pages can retain local drafts. Run `WorkspaceSaveOrderingTest` for clicks on an older row. All 1,664 StarT/EMI tests and Eclipse null analysis passed. The dialog has no known UI entry point. Live rendering and multiplayer remain unverified.

[Review item 34](docs/CODE_REVIEW.md#34-a-viable-bauxite-recycling-loop-reports-zero-production) passed all 1,666 StarT/EMI tests and Eclipse null analysis. Run `FixedPointEfficiencySolverTest` for coupled returns, unwired water, a passive junction and a lossy acid return. The original board matched all nine efficiencies in both orders. This covers primed throughput with dedicated wires. Startup inventory and live client and multiplayer checks remain unverified.

[Review item 35](docs/CODE_REVIEW.md#35-long-lines-can-outrun-their-feed-when-inserted-downstream-first) passed all 1,665 StarT/EMI tests and Eclipse null analysis. Keep suppliers ahead of consumers by reversing Tarjan component order while preserving node order within cycles. Run `FixedPointEfficiencySolverTest` for both line directions. No live client or multiplayer checks.

[Review item 37](docs/CODE_REVIEW.md#37-clean-team-pages-can-silently-discard-selection-edits-and-undo) guards selection edits, single-node removal and history through `ensureEditPermission`. Run `WorkspaceMetadataUpdateTest.teamEditsRespectLocksAndSurviveCloseAndReload` for locks and autosave on clean pages. All 1,668 StarT/EMI tests and Eclipse null analysis passed. Live two-player delivery remains unverified.

[Review items 38–39](docs/CODE_REVIEW.md#38-a-module-deletion-can-outlive-a-rejected-parent-edit) passed all 1,671 StarT/EMI tests and Eclipse null analysis. Run `TeamSubPageModuleIntegrationTest` for rejected saves, delayed replies, disconnect and stale history. Check the captured child graphs before moving either history stack. Keep team module cleanup on the parent draft until its matching save succeeds. Separate delete requests can still leave unreferenced pages. Live two-player checks remain pending.

[Review item 40](docs/CODE_REVIEW.md#40-target-output-rate-ignores-tier-chance-boosts) passed all 1,672 StarT/EMI tests and Eclipse null analysis. Keep target rates tied to the selected effective output slot. Run `TargetOutputRateDialogTest` for duplicate outputs, tier boosts and efficiency. Live UI and multiplayer remain unverified.

[Review item 41](docs/CODE_REVIEW.md#41-small-positive-input-rates-bypass-supply-limits) passed all 1,675 StarT/EMI tests and Eclipse null analysis. Keep positive rates in port ratios, wire splits and linked page demand. Run `FixedPointEfficiencySolverTest` and `CrossPageJunctionFlowTest` for tiny rates and zero demand. Live UI and multiplayer remain unverified.

### Reproducing the Create check

1. Check the recipe category first. Star Technology adds a shaped Precision Mechanism recipe in `kubejs/server_scripts/modifications/create/base.js`. The pack log showed `minecraft:crafting` for the node titled `Crafting (Iron Nugget)`. That path bypasses the assembly importer. The sheet removal rule in `mass_removals.js` may also affect assemblies with Golden Sheet byproducts, but this was never confirmed.
2. Use the development client for Create's original recipe. The default build puts Create on the test classpath only. While the local helper exists, run the following from the repository root.

   ```sh
   JAVA_HOME="$PWD/.gradle/jdk17" ./gradlew --offline -I build/create-client/init.gradle runClient
   ```

   The helper and jars are ignored and disappear after `clean` or a fresh checkout. To recreate the setup for Create 6.0.8, work on a copy of the jar from `instance/mods/`. Extract Ponder 1.0.91, Registrate 1.3.3 and Flywheel 1.0.5 from `META-INF/jarjar/` into `build/create-client/`. Remove those nested jars and their entries in `metadata.json` from the copy, retaining MixinExtras. Save the copy as `create-dev-6.0.8.jar`. In a temporary Gradle init script, add that directory as a flat repository and all four jars as `runtimeOnly` via ForgeGradle's `fg.deobf`. Check the bundled versions again if Create changes.
3. In a development world, open Precision Mechanism in EMI and import **Sequenced Assembly** with `Shift+A`. Check `run/logs/latest.log` for import details. The reference recipe is `data/create/recipes/sequenced_assembly/precision_mechanism.json` inside the Create jar.
4. Expect three steps repeated five times. `CreateSequencedRecipeExtractorTest` checks that the first 14 steps have no final outputs and the last has nine. The in-game card showed 0.053 mechanisms/s at 0.067 assemblies/s, consistent with 120/150 (80%) after rounding. Compare each displayed rate with the assembly rate times its probability. The same test class covers a guaranteed two-item result.

### Testing in the full pack

- This machine's Prism instance is `~/.local/share/PrismLauncher/instances/Star Technology/`. Check `minecraft/logs/latest.log` and the active instance before deploying. Leave `World01` unchanged. Use a development world for temporary datapacks.
- Wait for the game to exit completely. The sandbox process list can miss a running client. Check Java process working directories on the host for the instance's `minecraft/` directory.
- Build the reobfuscated jar with `./gradlew build`. For a fresh test run even if Gradle reports `UP-TO-DATE`, use `./gradlew test --rerun build`. Back up the existing calculator jar outside `minecraft/mods/` in `calcboard-test-backups/`, verify the backup, then replace only the intended jar. Compare its SHA-256 with the file in `build/libs/` before relaunching. Different builds can share the same filename.
