# GregTech Calculator Board Release QA & Smoke Test Checklist

This checklist is the official, streamlined verification runbook for `GregTechCalculatorBoard` release builds.
All deterministic calculations, mathematical solvers, NBT serialization, and layer boundaries are already 100% automatically validated by our automated test suites. This document focuses exclusively on the **5-Minute In-Game & Dedicated Server Smoke Test** that requires human sensory verification.

---

## 🤖 Phase 1: Automated Pre-Flight Gates (Run Before Launch)

Run these three commands in terminal. All must exit with `0 errors`:

```bash
# 1. 70 Headless JUnit Domain, Solver, & ArchUnit Architecture Tests
./gradlew test

# 2. 4-Language i18n Parity & Font Safety (No VS16) Check
python tools/check_i18n.py

# 3. Fast Rule Compliance Linter (Rule 1, 5, 6 & Anti-Hype)
python tools/lint_agent_rules.py --diff
```

---

## 🎮 Phase 2: 5-Minute In-Game Smoke Test (Release Candidate Protocol)

Perform these 12 critical manual checks in a test world before publishing a new release:

### 1. Canvas Rendering & Viewport Navigation
- [ ] **Board Open & Fit**: Press `B` (or configured hotkey) to open board screen. Press `Home` or `F`; camera smoothly centers and bounds all placed nodes.
- [ ] **Pan & Zoom Smoothness**: Right-click drag pans smoothly. Mouse wheel zooms smoothly between $25\% \sim 200\%$ without font artifacts or visual bleeding.
- [ ] **Personal page deletion (17)** — Pan and zoom a middle page. Delete tabs on either side, then delete several earlier pages together, including a module tree. Check the same tab and view stay active and the next edit lands there. Delete the active child and check its parent's view returns.
- [ ] **Large page reload (18)** — Save and reopen a large wired page with a folded compound machine. Compare the first totals, folded ports and cycle time with the original. Duplicate the page and check that adding a machine updates totals immediately.
- [ ] **Scissor & Visual Bleeding**: Open subpage modules or dialogs; confirm widgets and wires do not render outside their clipping boundaries.

### 2. Interactive Wiring & Core FSM
- [ ] **Spline Wire Connection**: Click green output socket $\rightarrow$ blue input socket. Spline wire renders cleanly with throughput saturation colors.
- [ ] **Shift + Auto-Ratio**: Hold `Shift` while connecting two machines; confirm target consumer machine count automatically scales 1:1 to match supply.
- [ ] **Wire Double-Click Junction**: Double-click an existing wire; confirm zero-cost [🔀 Junction] inserts cleanly and splits flow.
- [ ] **Wire Cutting**: Right-click on a wire or socket to sever the connection immediately.
- [ ] **Drag-to-Search**: Drag from a port into empty canvas; confirm 4-button quick action marker appears and recipe search opens pre-filtered.

### 3. Dialogs, Modals, & Hotkey Isolation
- [ ] **AE2 throughput** — Bind a pattern to a page producing one item per batch at four batches per tick. Request 400 items and check for a five-second ETA. Add a zero-parallel compound generator to the page and reopen the confirmation screen. Confirm “No processing capacity” appears and the bottleneck button opens that page.
- [ ] **Web wire rates** — Connect a 10/s output to two 10/s consumers. Give one wire higher priority and compare both web badges with the in-game tooltips (10/s and 0/s). Repeat with a cap, a weighted split and an infinite junction feeding a 7/s consumer.
- [ ] **Global balance** — On one page, consume two different materials accepted by the same recipe. Confirm each dashboard rate matches the page summary. Select a second page supplying only one material. Check that only its deficit changes and that each row's popup lists the correct pages and rates.
- [ ] **LIFO Modal Dismissal**: Open machine config $\rightarrow$ open recipe switcher. Press `ESC` or click backdrop; confirm only the topmost modal dialog closes first.
- [ ] **Input Leak Protection**: While typing in any inline text field (`EditBox`, machine count, rename), confirm global hotkeys (`E`, `Space`, `W/A/S/D`) do not close the GUI or leak to background canvas.
- [ ] **Community & Support Dialog**: Clicking the Community button on the left activity bar or Guide menu opens the GitHub Issues & Discord popup, and clicking links safely prompts confirmation before opening the external web browser.
- [ ] **Turbine Dynamo & Laser Amperage Limits**: In a Large Turbine config dialog, verify normal turbines cycle dynamo amperage up to `16A` (never `64A`), while laser-capable turbines (such as Supreme/Nyinsane Plasma Turbines) cycle through `1A, 2A, 4A, 16A, 256A, 1024A, 4096A` and clamp back to `16A` when switched to a normal turbine.
- [ ] **Generator Multiblock Dynamo & Capacity Check**: Place a Star Technology Nuclear Fission Reactor node (`gtceu:nuclear_reactor`); confirm it displays `[⚡ GEN]` and positive EU/t generation without heating coil slots, offers Dynamo, Substation Dynamo (`64A`), and Laser Source Hatches (`256A`–`4096A`), and runs without a tier warning as long as total dynamo hatch capacity covers the recipe output power (e.g., `16A UV` dynamo hatch on a `1A UEV` recipe).
- [ ] **Configurable Maintenance Hatch Pre-Overclock Duration**: Equip a `0.9x` Configurable Maintenance Hatch on a non-subtick Kube (`t_large_centrifuge` / `t_large_electrolyzer`) with a `60t` LV recipe overclocked to HV (`3t`) or an Industrial Barrel with a `5t` or `80t` recipe overclocked to `2t`; confirm the duration remains `3t` (`99t` with `33x` Batch Mode) on the Kube and `2t` (`3t` with Throughput Boosting) on the Industrial Barrel, matching in-game production speed.
- [ ] **Hellforge & Fornax's Infernal Rotary Engine Crucible Heat & Parallel Bonus**: Place a Star Technology Hellforge (`gtceu:hellforge`) or Fornax's Infernal Rotary Engine (`gtceu:fornaxs_infernal_rotary_engine`) node; confirm heating coil slots are hidden, crucible heat (e.g., `1800 MK`) and heating fluid selection (`900 MK`–`4050 MK`) are displayed in the inspector and config dialog, and selecting a hotter fluid applies a `2x` infernal parallel bonus for every `450 MK` above the recipe requirement.

### 4. History Stack & Persistence
- [ ] **Weighted wires (review item 10)** — Give three equal-priority branches weights of 3, 1 and 0. With enough demand and no binding caps, confirm 75%, 25% and 0% after paste, undo and redo, grouping a consumer and expanding it. Double-click a weighted wire to insert a junction and check both segments retain the weight, priority and limit.
- [ ] **Compound Cut (#9)** — Wire a second layer to an external machine. Cut the first layer, undo, redo and undo again. Check all layers, frame membership and wire settings. Repeat by cutting only the frame. Paste each cut and verify both layers appear. Undo a single recipe Cut and Delete in a shared pool and check the original order.
- [ ] **Undo / Redo Fidelity**: Perform node moves, wire cuts, and recipe switches; confirm `Ctrl + Z` and `Ctrl + Y` restore exact positions and wire states without orphan nodes.
- [ ] **Save & Reload Integrity**: Place machines and wires $\rightarrow$ save world $\rightarrow$ exit to main menu $\rightarrow$ reload world; confirm board layout and calculations restore with 100% fidelity.
- [ ] **Folder Browser State & Search**: In folder browser, click the search box to filter pages and folders, verify hint text and right-click to clear, collapse/expand folders and delete a page; confirm browser stays open without closing, and reopening the board screen retains the collapsed/expanded folder states.
- [ ] **Shared Machine Pool Warning Badges**: Form a Shared Machine Pool with multiblock machines lacking energy hatches; confirm the pool header and sub-cards display `[⚠ LV]` red warning tints, `⚡ ⚠ No Power Hatch` badges, and energy hatch configuration hints in the tooltip.
- [ ] **Blueprint Clipboard**: Click `Share` (Base64 copied to clipboard) $\rightarrow$ click `Import` in another page; confirm factory pastes with identical parameters.

### 5. Dedicated Server & Multiplayer Safety

- [ ] **Module expansion (25 and 30)** — Have a teammate add a unique machine inside a nested module. Delay child data, try expansion, then retry after loading. Check the new machine and external wires. Reject the parent save and verify the child survives on the server. Repeat with a successful save, undo, reopen both levels and redo. Check return navigation, boundary pins and reconnect from both clients.
- [ ] **Team undo after save (31)** — Add a node while viewing a team page. Wait for the save confirmation and graph broadcast. Undo and redo the addition. Have a teammate change and save the page, then verify the refreshed graph has no commands from the previous version.
- [ ] **Team deletion and delayed saves (26–27)** — Open a delete confirmation, let a teammate save, then confirm. Check the newer graph survives. Cancel a bulk delete, then confirm it with one page locked by the teammate. Only eligible pages should disappear. Keep one visible page with a module child and attempt to delete the visible page. Delay an upload until its page is deleted and verify the draft can be exported. Undo a module deletion, deliver an old save and reconnect to check the restored child.
- [ ] **Team overwrite (review item 24)** — Give Main and Steel distinct nodes. Select Steel, switch to Personal and open Export to Team. Confirm the button names Steel. Have another player rename Steel or save a change and wait for the refresh. Confirm the old dialog cancels. Reopen and overwrite Steel, then reconnect and check that only Steel received the personal graph. Try Add as New Page separately.
- [ ] **Late join settings (review item 14)** — Have player A set one page to HV and disable automatic energy hatches. Leave another page at its defaults. Have player B join and inspect both pages without editing. Restart the server and have B reconnect first. Verify both pages still show their original settings.
- [ ] **Team junction loading (review item 13)** — Join on a consumer page with a linked producer on another page. During transfer check the badge, tooltip and web view for a pending state. Without opening the producer, verify the allocation and summary settle to the same values as a producer-first visit. Have the second player delete the source junction and save. Confirm the broken-link warning appears after the updated graph arrives.
- [ ] **Dedicated Server Boot**: Start a dedicated server environment with the mod installed; confirm clean startup with **zero `NoClassDefFoundError` or client class references**.
Use a disposable world and two clients with matching protocol `2.6.0` builds for the following checks. Simulate delays and damaged replies on the test connection only. Leave the saved graphs intact.

- [ ] **Clean team edits (review item 37)** — Start each action on a saved page. Try Delete, Cut, single-node removal, Paste, Duplicate, Undo and Redo with a teammate holding the lock. Verify the graph and history stay intact. Release the lock, retry each action and close the board. Check the result on the second client and after reconnecting.
- [ ] **Blueprint import (#29)** — From a clean team page, try toolbar overwrite while a teammate holds the lock. Confirm the graph stays unchanged. Release the lock, import again, close and verify the imported nodes from the other client and after reconnecting. Repeat from disk. Press Enter in the preview and verify the new page is personal and the team view is unchanged.
- [ ] **Delayed saves (#3)** — Delay a save response for A, switch to B and edit it. Deliver a conflict for A. Confirm both edits survive and the server keeps the teammate's newer graph. Export A as a blueprint and verify the copy before disconnecting.
- [ ] **Locks and acknowledgements (#3)** — Deny a save while another player holds the lock. Release the lock and retry. Check a multi-chunk save, an edit made before the acknowledgement, and a settings rejection on another page.
- [ ] **Restored module settings (32)** — Set a child to HV and turn off automatic energy hatches. Delete it and undo. Restart the server and check both settings on both clients. Change the settings on one client and autosave a graph edit on the other. Verify the new settings survive.
- [ ] **Team module history (38–39)** — Cut or delete a nested module. Reject the parent save or disconnect before the reply. Check both child pages from the second client. Retry with Undo before acknowledgment. After a successful deletion and Undo, have the teammate edit the child. Try Redo before and after the updated graph arrives. Verify both the module and the new machine survive. Repeat with Undo of Paste and Group and Redo of Expand.
- [ ] **Nested modules (#4)** — Create a module with a child module containing a distinctive recipe. On personal and team boards, try selection Delete, single-node removal and Cut separately. Undo, redo and undo again. Verify page counts, recipe contents and return navigation at both levels. Switch boards and confirm undo stays separate. On the team board, delay child data and confirm Cut waits for a retry. After saving, verify both levels from the second client and after reconnecting.
- [ ] **Independent module copies (#5)** — Paste a nested module twice, edit one child and delete the original. Undo and redo the paste in a separate run. Confirm both copies reopen with independent contents and correct parent links after saving and reconnecting. Check from a second client. Repeat with Cut between personal and team pages and with Duplicate followed by expanding both copies. Delay child data and confirm Cut leaves the source intact.
- [ ] **Team module autosave (#6)** — Edit a module in a folder and switch pages to trigger autosave. Reconnect and check the edit and folder from both clients. Return to the parent and confirm the correct module opens again. Repeat with a graph larger than 512 KiB after compression.
- [ ] **Graph recovery (#7)** — After a valid load, truncate a copy of the next incoming graph payload. Confirm the prior graph stays visible and edits are blocked. Click **Retry Load** on the team tab and deliver the intact payload at the same revision. Confirm editing resumes. Open a deliberately empty page and confirm it loads normally.

- [ ] **Team switch (#8)** — Give two teams different graphs at the same `page_main` revision. Leave a draft in the first team and switch directly to the second with the board open. Wait for the next presence check. Deliver delayed page data, chunks and lock replies from the first team. Confirm only the second graph appears and saves. Rejoin the first team before disconnecting and verify its draft survives.

- [ ] **Multiplayer Team Sync**: Connect 2 clients; confirm team workspace edits, node locks, and commit logs broadcast smoothly without desyncs, and renaming the FTB Teams party immediately updates the team workspace header name and persists across server restarts.
- [ ] **Page Settings Network Security & Isolation**: In a multiplayer team workspace, adjust page voltage tier or auto-hatch settings; confirm settings synchronize across team members in real time, persist on the server without leaking to other teams, and reject unauthorized edits with optimistic rollback.
- [ ] **Layered Ordered Chemistry Machine Selection, Default Traits, Hardware Sync, Sequential Cycle Rate & Auto-Ratio**: Add an Ordered Chemistry layered recipe (such as 3,4-Ethylenedioxythiophene in Star Technology); confirm both Advanced Synthesis Plant (ASP) and True Synthesis Array (TSA) appear in the machine selector with ASP selected by default, switching to or creating with TSA equips Throughput Boosting by default, clicking the `[▦ I/II]`, `[STD OC]`, and `[⚙]` buttons on the card triggers their respective actions without shifted hitboxes, changing hatches/machine/parallel on any step syncs to all steps while counting them as 1 machine, each step's per-second consumption/production rate uses the total sequential cycle duration across all steps rather than a single step's duration, and running Auto-Ratio scales all steps and their upstream input suppliers together.
