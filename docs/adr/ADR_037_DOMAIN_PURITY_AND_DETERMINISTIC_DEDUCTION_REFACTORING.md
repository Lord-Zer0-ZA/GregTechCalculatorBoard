# ADR-037 — Domain Entity Purity, Reverse Dependency Isolation, and Deterministic Deduction Specification

**Status** Active · **Target version** `v2.2.0-beta.2` · **Layer** Core Domain (`api.spi`)

## Decision

Migrated `IModAdapter` to `api.spi` to eliminate API ➔ Compat reverse references; removed mod-specific fields from `RecipeNode`.

The domain owns the SPI contracts and delegates machine-specific lifecycle, capability, and calculation rules through `ModAdapterRegistry`. Mod implementations belong in the compatibility layer. Keep domain and common adapter code usable without client classes.

## References

- [01. Core Domain](../en_us/spec/01_CORE_DOMAIN_AND_MODELS.md)
- [Original decision record](https://github.com/Lord-Zer0-ZA/GregTechCalculatorBoard/blob/8e40c24b63de2722a448b77c3f300333dd2b5b85/docs/adr/ADR_037_DOMAIN_PURITY_AND_DETERMINISTIC_DEDUCTION_REFACTORING.md)
