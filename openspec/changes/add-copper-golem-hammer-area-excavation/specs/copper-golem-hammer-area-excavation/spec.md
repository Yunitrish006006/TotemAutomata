## ADDED Requirements

### Requirement: Opt-in Copper Golem hammer area excavation

Automata SHALL persist a gathering-mode choice with `single-target` as the
default for new and existing Golems. Only when a player enables `hammer-area`
mode and the Golem completes its normal authorised hammer break at a target
inside a complete, supported-version, same-dimension selection stored on that
hammer SHALL Automata start a bounded Golem-owned selected-area job. The job
SHALL apply the hammer tier's range, efficiency ordering and completion
fraction, while
intersecting every extra target with the Golem's configured gathering area,
target rules, safety checks, loaded chunks and owner-backed break permission.

#### Scenario: Successful selected-area batch
- **WHEN** a Golem in hammer-area mode completes an authorised trigger break
  inside its gathering area and complete hammer selection
- **THEN** Automata SHALL process eligible extras through bounded per-target
  gathering transactions

#### Scenario: Selection lies outside Golem authority
- **WHEN** a stored hammer selection contains positions outside the Golem's
  configured gathering area, target policy, loaded chunks or break permission
- **THEN** those positions SHALL not become breakable job targets or consume
  fuel or durability

#### Scenario: Existing Golem remains single-target after upgrade
- **WHEN** a Golem already has a selected Excavation hammer but has no
  explicitly saved gathering mode
- **THEN** it SHALL continue single-target gathering until a player enables
  hammer-area mode

### Requirement: Shared deterministic work budget

Hammer-area planning and execution SHALL use the existing Copper Golem Work
Scheduler and shared scan budget. Area scans SHALL share the limits of at most
32 scanned positions per Golem and 256 positions server-wide per tick, with
fair rotation. Planning SHALL be incremental and bounded; a Golem SHALL have
at most one active area job, one expensive candidate validation and one target
submission per tick. Processing SHALL not force-load chunks. A selection SHALL
not exceed 262,144 positions, and the retained candidate set SHALL not exceed
4,096 positions; exceeding either bound SHALL fail the extra job before any
extra break commits. Discovery SHALL visit positions once in stable
lexicographic coordinates and use the block state observed at that visit to
build its candidate set. It SHALL use a fixed trigger-position anchor and
captured tool, selection and target-rule identity; no extra target SHALL
commit before discovery completes. Candidate order SHALL be Excavation
efficiency-tag priority, squared distance from the captured anchor, then
stable lexicographic coordinates (x, y, z); completion-fraction rounding
SHALL match Excavation's existing behavior. A selection position in an
unloaded chunk when discovery reaches it, whether the chunk was already
unloaded at job start or unloaded during discovery, SHALL cancel the job
rather than be skipped, force-loaded or used to alter the candidate set and
completion-fraction denominator. Every target SHALL still be revalidated at
commit. Area work SHALL also be capped to 32 active jobs, 16 expensive
candidate validations (including drop resolution), 8 extra-target commits and
2,048 sort comparisons per server tick; each Golem SHALL receive at most one
validation and commit per tick. These credits SHALL be fairly rotated through
the existing scheduler. Work without a credit SHALL wait without rescanning
or busy retrying. Ordinary gathering SHALL retain its existing service path.
When both ordinary and area work are continuously ready, each SHALL receive at
least 64 of the 256 shared scan credits per tick; unused reserved credits MAY
be borrowed by the other class. With 32 ready area jobs, each job SHALL receive
a scan opportunity within two ticks and a validation credit within two ticks;
commit-ready jobs SHALL receive a commit credit within four ticks. Area
planning SHALL not issue synchronous per-position LLM calls. It SHALL capture
the already-completed LLM decision cache at job start and use that fixed
snapshot; a candidate whose required decision is missing SHALL be excluded
from this job, and a later response SHALL only affect a future job.

#### Scenario: Concurrent area jobs respect shared budget
- **WHEN** multiple Golems have active area jobs in one server tick
- **THEN** their combined area and ordinary gathering scans SHALL remain
  within the existing per-Golem and server-wide budgets

#### Scenario: Many active area jobs remain bounded
- **WHEN** more than 32 Golems request area jobs and all jobs have candidates
- **THEN** no more than 32 jobs SHALL be active, and no server tick SHALL
  exceed the 16-validation, 8-commit or 2,048-sort-comparison area credits

#### Scenario: Scheduler backlog applies backpressure
- **WHEN** the per-tick area credits are exhausted
- **THEN** remaining jobs SHALL wait for a later fair scheduler turn without
  rescanning candidates or repeatedly retrying unavailable work

#### Scenario: LLM decision is not ready
- **WHEN** a candidate depends on an optional LLM decision that is not cached
- **THEN** the planner SHALL exclude it from the current candidate set, may
  request a decision through the existing non-blocking rate-limited path for
  future jobs, coalesce duplicate requests by Golem and block state, and never
  block the server tick

#### Scenario: Ordinary gathering retains service under area load
- **WHEN** area and ordinary gathering remain continuously ready while the
  shared scan budget is saturated
- **THEN** each class SHALL receive at least 64 scan credits per tick and
  unused reserved credits SHALL be available to the other class

#### Scenario: Ready area jobs receive bounded service
- **WHEN** 32 area jobs are ready and continuously have scan, validation or
  commit work
- **THEN** each SHALL receive scan and validation service within two ticks and
  commit-ready jobs SHALL receive commit service within four ticks

#### Scenario: Stable candidate order
- **WHEN** the same static eligible area, hammer and captured trigger
  position, target-rule set and job-start LLM decision snapshot are planned
  repeatedly
- **THEN** Automata SHALL produce the same ordered candidate sequence

#### Scenario: Unloaded selection chunk cancels discovery
- **WHEN** discovery reaches a selection position whose chunk is unloaded,
  including a chunk already unloaded at job start
- **THEN** Automata SHALL cancel the job without force-loading chunks or
  clearing persisted settings and acquired items

#### Scenario: Selection exceeds planning bounds
- **WHEN** a selection exceeds 262,144 positions or discovery finds more than
  4,096 cheap-eligible positions
- **THEN** Automata SHALL stop the extra job before committing any extra
  target and report a bounded-work-limit reason

### Requirement: Remaining carried-capacity limit

Automata SHALL expose one server setting for maximum carried item count,
bounded to `1..64` with default `16`. Before an area-job target is admitted,
Automata SHALL resolve exact drops using current server world, tool,
enchantments and Components, and require the entire result to fit remaining
capacity (`maximum - current total count`) and storage validity rules. Multiple
item identities and Components SHALL coexist; differing kinds alone SHALL
NOT reject a batch. Automata SHALL never truncate one target's drop result.

#### Scenario: Partially filled mixed storage
- **WHEN** a Golem has a maximum carried count of sixteen and already carries
  five items across any item kinds
- **THEN** its job SHALL plan no more than eleven additional items in total

#### Scenario: Mixed item kinds fit
- **WHEN** a candidate yields coal while storage already contains stone and
  the aggregate count remains within capacity
- **THEN** Automata SHALL allow both item kinds in the same gathering storage

#### Scenario: A whole target does not fit
- **WHEN** an area's candidate exact drops exceed remaining capacity
- **THEN** Automata SHALL exclude the candidate without truncating or
  replacing any part of its drop result

#### Scenario: Capacity lowered below carried count
- **WHEN** an administrator lowers the limit below a Golem's current count
- **THEN** Automata SHALL preserve every carried item and reject additions
  until the count falls below the limit

#### Scenario: Invalid configured limit
- **WHEN** the configured limit is outside `1..64`
- **THEN** Automata SHALL reject or clamp the setting to that range

### Requirement: Golem-only hammer-area lifecycle

Automata SHALL keep an area job separate from player excavation sessions and
player-held item state. It SHALL not mutate the stored hammer selection and
SHALL cancel uncommitted work when the Golem stops, changes tool/selection,
unloads, encounters an invalid target or the server restarts. Cancellation
SHALL retain persisted gathering mode, Home, rules, tool, fuel, storage and
already committed results.

#### Scenario: Player state remains untouched
- **WHEN** a Golem executes extra selected-area hammer targets
- **THEN** Automata SHALL not create or resume `ExcavationSessions` for a
  player and SHALL retain the hammer's `area_selection` Component

#### Scenario: Rejected planned target
- **WHEN** a planned target fails current-state, permission, storage or
  break-event checks immediately before commit
- **THEN** it SHALL consume no fuel or durability and the remaining
  uncommitted job SHALL stop safely

#### Scenario: Stop or replace hammer during a job
- **WHEN** a player stops the Golem or changes its hammer or selection
- **THEN** Automata SHALL cancel only uncommitted targets and retain completed
  drops and persistent Golem configuration

#### Scenario: Selection changes during discovery
- **WHEN** the hammer selection or captured target-rule identity changes
  before candidate discovery completes
- **THEN** Automata SHALL cancel the job without committing an extra target

#### Scenario: Unsupported or disabled selection
- **WHEN** hammer-area mode is disabled, the selection is incomplete or in a
  different dimension, or its data version is unsupported
- **THEN** Automata SHALL perform only ordinary single-target gathering and
  SHALL not create an area job

#### Scenario: Server restart
- **WHEN** the server restarts during an area job
- **THEN** no temporary job SHALL resume or duplicate drops, and persisted
  settings, fuel, tool and carried items SHALL remain intact

### Requirement: Existing fuel transaction remains authoritative

Every committed area target SHALL use Automata's existing per-success
gathering fuel and enchantment-aware durability transaction. This change SHALL
not add tick-based fuel burning or debit fuel for a rejected target. A
furnace-style fuel lifecycle SHALL be specified and delivered separately.

#### Scenario: Successful target uses existing transaction
- **WHEN** an area target passes final server-side validation and commits
- **THEN** its fuel and durability SHALL be charged exactly once through the
  transaction used by ordinary gathering

#### Scenario: Rejected target has no transaction cost
- **WHEN** permission, block state, storage or a break event rejects a target
  before commit
- **THEN** that target SHALL consume neither fuel nor tool durability
