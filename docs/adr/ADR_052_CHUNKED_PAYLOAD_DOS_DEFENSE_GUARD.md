# ADR-052 — Chunked Payload Reception Upper-Bound Guard and Server Memory Protection Specification

**Status** Active · **Target version** `v2.3.0` · **Layer** Server & Storage (`server.storage`)

## Decision

Added 128-chunk (64MB) maximum payload limit and chunk index/size guards to `ServerChunkedPayloadAssembler`.

## References

- [04. Multiplayer](../en_us/spec/04_MULTIPLAYER_AND_NETWORK_PROTOCOL.md)
- [Original decision record](https://github.com/Lord-Zer0-ZA/GregTechCalculatorBoard/blob/8e40c24b63de2722a448b77c3f300333dd2b5b85/docs/adr/ADR_052_CHUNKED_PAYLOAD_DOS_DEFENSE_GUARD.md)
