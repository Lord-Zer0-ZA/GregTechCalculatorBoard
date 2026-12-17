# ADR-001 — Dedicated Server Layer Isolation and Compatibility Integrity Enhancement

**Status** Consolidated · **Target version** `v2.0.0`

## Decision

Relocated all GUI handlers to `client.gui.compat.*` to prevent dedicated server `NoClassDefFoundError`.

## References

- [01. Core Domain](../en_us/spec/01_CORE_DOMAIN_AND_MODELS.md)
- [Original decision record](https://github.com/Lord-Zer0-ZA/GregTechCalculatorBoard/blob/8e40c24b63de2722a448b77c3f300333dd2b5b85/docs/adr/ADR_001_COMPAT_GUI_HANDLER_ISOLATION_AND_SERVER_SAFETY.md)
