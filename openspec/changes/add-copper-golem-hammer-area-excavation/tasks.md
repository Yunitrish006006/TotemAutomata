# Tasks: Add Copper Golem Hammer Area Excavation

## A. Freeze contracts and storage

- [x] A.1 Add a persisted gathering-mode setting with `single-target` as the
  default for new and legacy Golems; expose single-target and hammer-area in
  the existing gathering UI.
- [x] A.2 Add one server `maxCarriedItemCount` setting bounded to `1..64`,
  default `16`; route storage admission, fullness and normalization through it.
- [x] A.3 Preserve existing carried items when the configured limit is lowered
  below the current count; reject further additions until capacity is free.
- [x] A.4 Update the mixed-storage representation/serialization and GUI for
  capacities above the existing 16-item bound without losing legacy
  `deadrecall_gathering_storage_stack` data.
- [x] A.5 Keep the existing per-success fuel transaction authoritative for
  each committed target; leave furnace-style tick fuel to its separate
  OpenSpec.

## B. Area planner and scheduler integration

- [x] B.1 Extend the optional Excavation bridge to validate selection version,
  completeness, dimension, hammer tier, efficiency ordering and completion
  fraction without loading optional classes when Excavation is absent.
- [x] B.2 Start a temporary Golem-owned area job only after an ordinary
  authorised trigger break succeeds and only in hammer-area mode.
- [x] B.3 Feed incremental area scans through the existing Work Scheduler and
  shared `32/Golem`, `256/server/tick` rotating scan budget; do not add a
  second scanner or force-load chunks.
- [x] B.4 Keep one job per Golem, bounded candidate memory, at most one costly
  candidate validation and one target submission per Golem per tick.
- [x] B.4a Cap selection volume at 262,144 positions and retained cheap
  candidates at 4,096; cancel before extra commits when either bound is hit.
- [x] B.4b Capture trigger position plus tool, selection and target-rule
  identity; defer extra commits until discovery completes, and cancel if a
  required chunk unloads or captured identity changes during discovery.
- [x] B.5 Intersect candidates with the Golem area, target rules, safety,
  loaded chunks, current tool and owner-backed permission; sort by Excavation
  efficiency priority, distance, then stable coordinates.
- [x] B.6 Resolve exact drops with live server tool/enchantment/Component
  state; admit whole target results only when aggregate count fits remaining
  capacity, allowing mixed item kinds and never truncating drops.
- [x] B.7 Revalidate each target at commit and use the existing authorised
  break, event, fuel and durability transaction exactly once.
- [x] B.8 Cancel only uncommitted work on stop, tool/selection change, invalid
  target, Golem/chunk unload or server restart; retain settings and committed
  items and never touch player `ExcavationSessions`.
- [x] B.9 Add area-work sub-budgets to the existing scheduler: 32 active jobs,
  16 costly candidate/drop validations, 8 extra commits and 2,048 sort
  comparisons per server tick; enforce one validation/commit per Golem and
  fair round-robin credit allocation. When both work classes are ready,
  reserve at least 64/256 scan credits per tick for ordinary gathering and 64
  for area discovery; allow unused credits to be borrowed.
- [x] B.10 Apply backpressure when job/operation credits are exhausted; do not
  rescan, spin, or enqueue duplicate jobs. Keep optional LLM decisions
  non-blocking; freeze available decisions at job start and exclude candidates
  whose LLM decision is missing for that job.
- [x] B.11 Expose bounded aggregate diagnostics for active jobs, queue age,
  budget use/exhaustion, cancellation and target throughput; never log each
  scanned block or retry.

## C. Player feedback

- [x] C.1 Extend the existing gathering screen with mode, selection validity,
  completed count, current job state, carried count/capacity and blocking
  reason; keep status authoritative and bounded. Verified in the existing
  gathering screen and its successful Client GameTest run on 2026-10-24.
- [x] C.2 Reuse the existing Core outline API for the effective selection and
  Golem-area intersection; provide stop/cancel behavior for the active job.
  Verified by source inspection of the existing visualization payload path and
  the gathering screen's existing stop action; the Client GameTest passed on
  2026-10-24.
- [x] C.3 Add and format the required Traditional Chinese, English and Spanish
  strings within the module's supported locales.
- [x] C.4 Preserve production Screen Observer ownership, semantic snapshot,
  read-only input suppression, privacy redaction and framebuffer-free
  reconstruction; update module-present client coverage if the Screen changes.

## D. Verification

- [x] D.1 Add unit coverage for `1..64` configuration, legacy storage,
  mixed-item admission, partially filled capacity, non-fitting whole drops
  and limit reduction without item loss.
- [x] D.2 Add GameTests for opt-in default behavior, successful area batch,
  partial intersection, deterministic order, exact drops, permission/event
  rejection, bounds overflow, disabled/incomplete/unsupported selections,
  selection mutation, chunk/Golem unload, post-success fuel/durability,
  cancellation and restart behavior. Verified 2026-10-24 by running all 10
  `CopperGolemHammerGameTest` cases with the focused Fabric GameTest selector;
  all 10 passed, including the scheduled area batch's exact drops, fuel,
  durability and commit-count assertions.
- [x] D.3 Verify concurrent ordinary and area work share the scan limits and
  never force-load chunks; cover multiple Golems and scheduler fairness.
  Verified by D.3a-d: the 32-Golem fairness and service-bound test, repeatable
  loaded and maximum-volume performance probes, and cold/unloaded, invalidated,
  full-storage and unavailable-LLM failure-path coverage all passed their
  documented operation and latency gates.
- [x] D.3a Stress 32 area Golems plus continuously ready ordinary gathering;
  assert global operation ceilings, the 64/64 reserved scan shares, area-job
  scan service within two ticks, costly-validation service for both classes
  within four ticks (the global 16-credit cap across 64 ready Golems requires
  four ticks), commit service within four ticks, zero scan/validation/commit
  credits while idle, and no starvation.
- [x] D.3b Run a repeatable Dedicated Server benchmark with 32 active Golems,
  each scanning a 4,096-position loaded selection containing 128 cheap
  candidates; retrigger completed jobs to keep all 32 active. After a
  1,200-tick warmup, run five 1,200-tick measurements; record same-run idle
  and loaded p50/p95/p99 tick time, queue delay, memory high-water mark and
  throughput. Pass when area-planning p95 overhead over idle is at most
  2.5 ms and loaded p99 remains at or below 50 ms; otherwise fail and tune
  budgets before implementation is accepted. Exercise the full 4,096-candidate
  bound separately in deterministic budget/sort tests. Verified 2026-10-24
  local time: 32 Golems × 4,096 positions × 128 candidates, 1,200-tick
  warmup and 6,000 measured ticks per condition; idle p95/p99 3.9382/8.2992 ms,
  loaded p95/p99 2.0304/5.0073 ms, p95 overhead -1.9079 ms, queue-delay p95
  513 ticks, 2,570.17 validated candidates/s, 160 completed planning cycles,
  and 584,442,136-byte memory high-water mark. Both latency gates passed.
  The standalone harness retained one explicitly reported fixture chunk ticket;
  production planner scans still use loaded-chunk checks without requesting
  chunk loads. Full-volume 262,144-position validation is covered by D.3c.
- [x] D.3c Run a separate max-volume probe with one Golem scanning a fully
  loaded 262,144-position selection for at least 1,200 measured ticks after
  warmup. Confirm the same p95 overhead and p99 tick gates; report total job
  completion time separately so long bounded work is not mistaken for a tick
  spike. Verified 2026-10-23 with one Golem, 16 fixture chunk tickets,
  4,096 candidates, and a synthetic Efficiency 20 Netherite hammer to reach
  the adapter's valid 64-block axis span. The 1,200-tick loaded p99 was
  1.4399 ms and p95 overhead was -0.1778 ms; both gates passed. The first
  candidate validation began after 8,192 ticks, and the first full planning
  cycle completed in 17,732 ticks / 886.602 seconds. Peak sampled heap use was
  560,929,280 bytes; end-to-end validated-candidate throughput was 4.62/s.
  The long completion duration comes from bounded scan, validation, sorting
  and drop-planning phases, not an individual tick spike.
- [x] D.3d Exercise cold/unloaded chunks, invalidated targets, full storage
  and unavailable LLM decisions; verify each path pauses, cancels or backs off
  without increasing per-tick work or emitting per-block logs. Verified in
  `areaFailurePathsStayBoundedWithoutLoadingOrSubmittingInvalidTargets` and
  the complete 60/60 Server GameTest run on 2026-10-24: an unloaded distant
  chunk remains absent after one scan inspection and cancellation; an
  invalidated target is rejected once and never submitted; full 16/16 storage
  resolves one whole drop, admits no target and cannot resolve twice in one
  tick; an enabled but unconfigured LLM denies a cache miss without a target
  submission. These paths obey the per-Golem scan/validation grants. Source
  inspection confirms the manager, world operations, gathering behavior and
  controller failure paths contain no per-candidate logging.
- [x] D.4 Verify no player Excavation session is created or changed and the
  hammer selection remains intact. Verified by
  `hammerHarvestUsesOneTargetTransactionAndHonoursHammerTags`: it checks the
  operator has no harvesting session before/after the authorized Automata
  transaction and that the stored hammer retains its original selection and
  efficiency enchantment after a successful break. Included in the complete
  60/60 Server GameTest run on 2026-10-24.
- [x] D.5 Run the standalone Dedicated Server probe without Excavation and
  with Excavation present; confirm ordinary single-target gathering remains
  functional without the optional module. Dedicated Server probes passed
  in both configurations on 2026-10-24: without Excavation the module is
  absent and its bridge stays unavailable. The probe also committed an
  authorized ordinary break through `GatheringBlockBreaker`; the target was
  removed, its exact planks were retained, tool durability was applied, and
  fuel was consumed. With Excavation, the module and hammer bridge load while
  normal tool eligibility remains intact. The separate single-target
  transaction GameTest also passed in the Excavation-present 60/60 suite.
- [x] D.6 Validate GUI on Client GameTest, legacy world load/save and inventory
  conservation, then run unit tests, relevant server/client GameTests, strict
  OpenSpec validation and Java 25 full build. Client GameTests passed on
  2026-10-24 under Xvfb with Excavation present; the ordinary launch first
  failed because the environment had no video device. Inventory-conservation
  menu GameTests, all 60 Server GameTests, unit tests, strict OpenSpec
  validation, and the Java 25 full build passed on 2026-10-24. Legacy-format
  world migration was verified using a three-start Dedicated Server probe:
  the first start wrote version-3 `deadrecall_*` entity data and saved it; the
  second loaded it, asserted migrated version-4 canonical settings, bindings,
  item Components and removal of every seeded legacy key, then saved; the third
  reloaded and reasserted all values. All probe phases passed on 2026-10-24
  with a relative Gradle marker-directory override, confirming Gradle and the
  server resolve probe markers consistently.
