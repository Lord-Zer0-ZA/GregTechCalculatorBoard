# ADR-053 — NodeInspectorPanel Single Responsibility Decomposition into 4 Sub-Components Specification

**Status** Active · **Target version** `v2.3.0` · **Layer** Client UI (`client.gui.inspector`)

## Decision

Decomposed 1,199-line panel into `Machine`, `Junction`, `BoundaryPin`, and `PageSettings` sub-inspectors via SRP.

## References

- [03. UI & Rendering](../en_us/spec/03_UI_AND_RENDERING_PIPELINE.md)
- [Original decision record](https://github.com/Lord-Zer0-ZA/GregTechCalculatorBoard/blob/8e40c24b63de2722a448b77c3f300333dd2b5b85/docs/adr/ADR_053_NODE_INSPECTOR_PANEL_SRP_DECOMPOSITION.md)
