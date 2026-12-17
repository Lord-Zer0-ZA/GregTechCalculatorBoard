# ADR-043 — Dedicated Subpage Composite Process Module and Boundary I/O Pin Standardization Specification

**Status** Active · **Target version** `v2.2.0-beta.3` · **Layer** Domain & Storage (`api.model`, `api.storage`)

## Decision

1:1 dedicated subpage (`PageType.MODULE`) isolation, double-click canvas navigation, and boundary pin interface contract.

The parent module card exposes the dedicated subpage's boundary pins as its ports. Input and output pins are each ordered by canvas Y coordinate, then X coordinate. The parent card binds port indices to those pins and aggregates the corresponding demand and supply.

`BoardPage` persists the module page type and parent identifiers. The module node persists its subpage ID and ordered input and output pin node IDs. See [ADR-050](ADR_050_IMMUTABLE_RECIPE_SPEC_AND_DYNAMIC_PORT_PROJECTION.md) for how those ports are recovered on load.

## References

- [01. Core Domain](../en_us/spec/01_CORE_DOMAIN_AND_MODELS.md)
- [Original decision record](https://github.com/Lord-Zer0-ZA/GregTechCalculatorBoard/blob/8e40c24b63de2722a448b77c3f300333dd2b5b85/docs/adr/ADR_043_DEDICATED_SUBPAGE_COMPOSITE_MODULE_AND_BOUNDARY_IO.md)
