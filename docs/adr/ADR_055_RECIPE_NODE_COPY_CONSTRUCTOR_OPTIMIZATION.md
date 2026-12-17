# ADR-055 — RecipeNode Direct Copy Constructor and Elimination of NBT Round-Trip Overhead Specification

**Status** Active · **Target version** `v2.3.0` · **Layer** Core Domain (`api.model`, `api.storage`)

## Decision

Replaced NBT clipboard serialization round-trips with direct in-memory `RecipeNode.copy()` constructors.

## References

- [01. Core Domain](../en_us/spec/01_CORE_DOMAIN_AND_MODELS.md)
- [Original decision record](https://github.com/Lord-Zer0-ZA/GregTechCalculatorBoard/blob/8e40c24b63de2722a448b77c3f300333dd2b5b85/docs/adr/ADR_055_RECIPE_NODE_COPY_CONSTRUCTOR_OPTIMIZATION.md)
