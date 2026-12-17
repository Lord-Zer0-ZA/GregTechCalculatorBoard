# ADR-003 — Multiplayer Network Integrity, Server Concurrency Stabilization, and Atomic Data Persistence

**Status** Consolidated · **Target version** `v2.0.0`

## Decision

512KB C2S chunked streaming, `ATOMIC_MOVE` file persistence, immediate lock release on disconnect.

## References

- [04. Multiplayer](../en_us/spec/04_MULTIPLAYER_AND_NETWORK_PROTOCOL.md)
- [Original decision record](https://github.com/Lord-Zer0-ZA/GregTechCalculatorBoard/blob/8e40c24b63de2722a448b77c3f300333dd2b5b85/docs/adr/ADR_003_MULTIPLAYER_NETWORK_INTEGRITY_AND_SYSTEM_STABILIZATION.md)
