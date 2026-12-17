# ADR-045 — RecipeNode Role Composition Decomposition and Immutable Calculation Snapshot Architecture

**Status** Active · **Target version** `v2.2.1` · **Layer** Core Domain (`api.model.role`)

## Decision

Slimmed `RecipeNode`, decomposed 4 core roles (`Machine`, `Module`, `Junction`, `BoundaryPin`) via `INodeRole` composition.

## References

- [01. Core Domain](../en_us/spec/01_CORE_DOMAIN_AND_MODELS.md)
- [Original decision record](https://github.com/Lord-Zer0-ZA/GregTechCalculatorBoard/blob/8e40c24b63de2722a448b77c3f300333dd2b5b85/docs/adr/ADR_045_RECIPE_NODE_COMPOSITION_DECOMPOSITION.md)
