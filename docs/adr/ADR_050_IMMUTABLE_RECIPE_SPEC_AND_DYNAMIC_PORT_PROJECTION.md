# ADR-050 — Immutable Recipe Specification and Dynamic Hardware Port Projection Architecture Specification

**Status** Active · **Target version** `v2.2.1` · **Layer** Core Domain (`api.model`, `api.spi`)

## Decision

Introduced immutable `RecipeSpec`; separated Core vs Auxiliary ports with lazy dynamic projection (`IPortProjectionProvider`).

`RecipeNode` keeps the original recipe in `baseSpec`. `IPortProjectionProvider` derives effective ports from that specification and the current hardware state. Core ports retain their original indices so existing wires survive addon changes. Auxiliary ports carry their role and source addon. Hardware changes invalidate the cached projection, and undo snapshots retain the base spec and hardware state.

### Save compatibility

- Saves write `baseSpec` alongside the legacy `inputs` and `outputs` lists. For machine nodes from older saves without `baseSpec`, the loader reconstructs it from the saved port lists.
- Compound process modules restore boundary ports from the saved port lists and rebuild `baseSpec` from those ports. If a saved pin count is positive and the corresponding list has extra ports, the loader keeps the last entries up to that count. This removes stale ports appended by older syncs. See [ADR-043](ADR_043_DEDICATED_SUBPAGE_COMPOSITE_MODULE_AND_BOUNDARY_IO.md) for the boundary pin model.

## References

- [01. Core Domain](../en_us/spec/01_CORE_DOMAIN_AND_MODELS.md)
- [Original decision record](https://github.com/Lord-Zer0-ZA/GregTechCalculatorBoard/blob/8e40c24b63de2722a448b77c3f300333dd2b5b85/docs/adr/ADR_050_IMMUTABLE_RECIPE_SPEC_AND_DYNAMIC_PORT_PROJECTION.md)
