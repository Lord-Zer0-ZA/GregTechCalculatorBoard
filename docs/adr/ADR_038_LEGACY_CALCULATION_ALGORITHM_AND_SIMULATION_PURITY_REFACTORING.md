# ADR-038 — Legacy Calculation Algorithm and Physical Simulation Purity Refactoring Specification

**Status** Active · **Target version** `v2.2.0-beta.2` · **Layer** Solver & Physics (`api.solver`)

## Decision

Eliminated in-place port mutations during calculation; isolated cache invalidation from UI rendering loops.

## References

- [02. Math & Algorithms](../en_us/spec/02_MATH_AND_ALGORITHMS.md)
- [Original decision record](https://github.com/Lord-Zer0-ZA/GregTechCalculatorBoard/blob/8e40c24b63de2722a448b77c3f300333dd2b5b85/docs/adr/ADR_038_LEGACY_CALCULATION_ALGORITHM_AND_SIMULATION_PURITY_REFACTORING.md)
