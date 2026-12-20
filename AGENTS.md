# GregTech Calculator Board

This fork of [Amvermain's mod](https://github.com/Amvermain/GregTechCalculatorBoard) targets accurate factory planning in Star Technology and reliable personal and multiplayer boards. When choosing among open issues, prioritize loss of player edits. For machine behavior, compare the board with the pack's recipes and configured machines.

## Getting started

- Run `git status --short --branch` and inspect existing diffs before editing. Keep unrelated work out of your commits.
- Read [the fork goals and build instructions](README.md#building-from-source) and the relevant finding in [the code review](docs/CODE_REVIEW.md). Findings retain the original bug description after a fix. Check the status, tests and current code before acting.
- Use JDK 17 and the Gradle wrapper. The default profile uses Minecraft 1.20.1, Forge, StarT GTCEu and EMI. Check `gradle.properties` for versions and `build.gradle` for profile selection. Compilation and tests require the local integration jars listed in the README under `instance/mods/`.
- Keep pack jars, worlds and local settings out of Git. Use a disposable world for save recovery tests. Both `deployToInstance` and `cleanDeploy` can delete existing mod jars in the configured instance.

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

## Handoff on 20 December 2026

At base commit `bf1a3d5`, the following work was present locally outside the commit history. Check the current diff and file history before resuming it.

- Review item 21 covered Create Sequenced Assembly. The local importer and tests put weighted outcomes on the final step of the last loop. Precision Mechanism should average 80 mechanisms per 100 assemblies. Re-import saved assemblies for this check. Automated verification was recorded locally and in-game verification was pending.
- A local `ClientForgeEvents` change treated both sign editors as typing contexts because they handle text without a focused edit box.
- The local review added item 22 for Fired Crucible heat sources. Compare melting rates with two heat sources and no heat. Electrical draw remains zero.

The next save-related findings were rejected or delayed team commits (3), damaged graph data and membership changes (7–8), then module ownership and edit history (4–6, 9–10). Use the review's recommended order for updated priorities.

## Verification

Add a focused regression test for behavior changes. For example, run `./gradlew test --tests '*BatchRunSolverTest'` for batch changes, then `./gradlew test` for the suite. With the cached JDK and dependencies in this checkout, use:

```sh
JAVA_HOME="$PWD/.gradle/jdk17" ./gradlew --offline test
```

Use `./gradlew build` to package the mod and `./gradlew build -Pgtceu_variant=official` to check the official GTCEu profile. `./gradlew runClient` loads a subset of the pack. Use the [smoke checklist](docs/TEST_CHECKLIST.md) for manual checks. Record automated, in-game and multiplayer results separately when updating a review finding.
