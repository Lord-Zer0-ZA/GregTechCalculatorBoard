# ADR-047 — Mod Compatibility Layer Legacy Fallback Elimination and Rule 5 Deterministic Normalization

**Status** Active · **Target version** `v2.2.1` · **Layer** Compat SPI (`compat.*`)

## Decision

Removed all string `contains` heuristics; enforced exact-match mapping tables and strongly typed validation.

Use official APIs, reflection, simulation, or structured data to determine capabilities. Where registered identifiers are required, match exact IDs in deterministic mappings. Substring matches against IDs, display names, or tooltips can misclassify machines in modpacks.

## References

- [05. Mod Integration](../en_us/spec/05_INTEGRATION_AND_I18N.md)
- [Original decision record](https://github.com/Lord-Zer0-ZA/GregTechCalculatorBoard/blob/8e40c24b63de2722a448b77c3f300333dd2b5b85/docs/adr/ADR_047_COMPAT_DETERMINISTIC_EXACT_MATCH_NORMALIZATION.md)
