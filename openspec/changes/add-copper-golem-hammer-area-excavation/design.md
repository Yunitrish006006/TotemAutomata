## Context

The first hammer integration deliberately restricted a Copper Golem to one
target and never inspected a player's `area_selection` Component. This change
uses the selection stored on the Golem's own tool stack as a read-only area
template after an ordinary authorised trigger break. The Golem still owns its
own gathering area, storage, fuel and permission context.

`GatheringStorage` uses a shared carried-item capacity of sixteen. The storage
may contain several item/component kinds at once, but the sum of all carried
item counts must stay within that limit. Area excavation must not pre-plan or
commit more drops than the remaining shared capacity.

## Goals / Non-Goals

### Goals

- Execute Totem Excavation's selected-area behavior for a Copper Golem only
  when the Golem carries a supported hammer with a complete, same-dimension
  selection, the player explicitly enabled hammer-area mode, and the normal
  trigger target lies in it. Existing and upgraded Golems default to
  single-target mode.
- Preserve hammer tier range, efficiency ordering and completion fraction for
  candidate selection, then cap the resulting batch by the remaining carried
  item capacity.
- Keep one shared carried-item limit (default `16`, configurable from `1` to
  `64`) while allowing multiple item/component kinds to occupy that capacity.
- Resolve drops before admitting each extra target and use those exact drops
  in the existing per-target break transaction; never truncate a target's
  drops to make them fit.
- Use the existing Work Scheduler's per-Golem and server-wide scan budgets,
  with incremental scanning, bounded candidate memory and at most one
  expensive candidate validation and one break submission per Golem per tick.
- Leave the stored selection unchanged and never start, resume or mutate a
  player-owned `ExcavationSessions` job.

### Non-Goals

- Changing the player's hammer selection UI, tier selection range, or player
  excavation session behavior.
- Letting a hammer selection mine outside the Copper Golem's configured area,
  target policy, loaded chunks or permission boundary.
- Changing the current fuel economy to furnace-style tick burning, turning
  carried storage into an unrestricted normal inventory, force-loading
  chunks, or guaranteeing an all-or-nothing transaction across several blocks.

## Decisions

### Golem-owned bounded session

Automata will maintain a separate server-side area-job manager keyed by the
Copper Golem. It scans the hammer selection incrementally, captures the
trigger position and the job's tool/selection/rules identity, and commits no
extra target until candidate discovery completes. The selection volume may
not exceed 262,144 positions (the existing gathering-area volume ceiling),
and the job may retain at most 4,096 cheap-eligible candidate positions. If
either limit is exceeded, the extra job fails before any extra break. If any
selection position belongs to an unloaded chunk when discovery reaches it,
including a chunk already unloaded when discovery began, the job is cancelled
rather than force-loading or changing the completion-fraction denominator
based on scheduler timing. Once
discovery completes, the candidate set and its completion-fraction subset
are fixed; every target is still revalidated at commit. The job is cancelled
without side effects when its Golem stops, loses/replaces its hammer or its
selection, or the server restarts.

Single-target gathering remains the default and preserves existing behavior.
When the player opts into hammer-area mode, the normal gathered trigger block
remains an ordinary one-target break. Only after that successful break does
Automata schedule selected-area extras. This retains normal Golem permission,
fuel and durability semantics and prevents a pre-existing hammer selection
from changing behavior after upgrade.

### Shared Work Scheduler and budget

Area scanning and ordinary gathering use the existing Work Scheduler and
`CopperGolemScanBudget`; no second global scanner or independent quota is
introduced. Area scans consume the same maximum of 32 positions per Golem and
256 positions server-wide per tick, with the scheduler's fair rotation.
Planning is incremental and bounded. A Golem has at most one active area job,
one expensive candidate validation and one target submission in a tick. Area
work never force-loads chunks. A required chunk unload during discovery
cancels the job; Golem unload discards any ephemeral job. Both preserve
persisted Golem settings and acquired items.

### Server-wide work ceiling and backpressure

The shared scheduler keeps round-robin fairness across ordinary gathering
and area jobs. In addition to the existing scan limits, area work has explicit
server ceilings: at most 32 active area jobs, 16 expensive candidate
validations (including exact drop resolution) and 8 extra-target commits per
server tick; each Golem still gets at most one of each per tick. Incremental
candidate sorting consumes at most 2,048 comparisons per server tick. These
are sub-budgets inside the existing scheduler, not another scanner. If a job
cannot get a credit, it remains queued without rescanning or busy retrying;
new area jobs are declined with a busy status when the active-job ceiling is
full. When both work classes are continuously ready, reserve at least 64 of
the 256 shared scan credits per tick for ordinary gathering and at least 64
for area discovery; distribute the remaining credits by round-robin. Unused
reserved credits are borrowable by the other class. Invalid or temporarily
unavailable targets use the existing bounded retry/backoff path. With 32
ready area jobs, round-robin service must give each job a scan opportunity
within two ticks, a validation credit within two ticks, and a commit credit
within four ticks when it has commit-ready work.

Area planning never makes synchronous per-position LLM requests. It uses
local/manual filters and only LLM decisions already completed and cached when
the job is triggered. That decision snapshot is fixed for the job; a candidate
requiring a missing decision is excluded for this batch, and a later response
can only affect a future job. Thus late network responses never change the
candidate count or completion-fraction subset. No scheduler credit is held
while waiting on the existing non-blocking, rate-limited decision path;
requests are coalesced by Golem and block state so repeated positions do not
create duplicate work.
No per-block logging is allowed; diagnostics use bounded counters for active
jobs, queue age, scan/validation/commit credits, cancellations and budget
exhaustion.

### Shared-capacity mixed storage

The gathering backpack can hold several distinct `ItemStack` kinds, including
different item identities and Components, but the sum of all item counts
cannot exceed the shared carried-item limit. It is not a 16-slot chest:
sixteen one-count items already fill the default capacity, regardless of how
many stack kinds they form. The configured limit is validated to `1..64`;
lowering it below the current carried count preserves all existing items and
blocks additional insertion until the count is below the limit.

Legacy worlds that stored one `deadrecall_gathering_storage_stack` are read as
a one-entry mixed inventory and can subsequently accept additional kinds
without losing the old item. The menu exposes the carried kinds as read-only
storage slots while the Golem is running; players may remove them only through
normal stopped/editable menu rules.

### Capacity-aware target planning

For an area job, remaining capacity is the configured maximum minus the sum of
all currently carried item counts. After eligibility sorting and the hammer
tier's completion fraction, Automata resolves each candidate's exact drops
using the server's current world, tool, enchantments and Components, then
admits the entire candidate only when its cumulative count still fits.
Different item or Component kinds do not invalidate a batch merely because
they differ. Capacity, storage validity, target, permission, tool or current
state checks may reject a candidate; its drops are never truncated.

Exact drop resolution is performed only after cheap eligibility checks and
only while a global validation credit is available. The result is retained
with its candidate and reused for the commit path; it is never recomputed in a
same-tick retry. Final world, permission, tool and capacity checks still run
at commit.

Thus an empty Golem with a 16-item limit can plan up to sixteen total drops
across cobblestone, coal, raw iron, raw copper or other eligible kinds. A Golem
already carrying five total items can plan at most eleven more.

### Exact drops and per-target transactions

Planning passes the pre-resolved drop list into a narrow overload of
`GatheringBlockBreaker`. Immediately before each break that overload repeats
the normal current-state, permission, storage and event checks, then commits
the supplied drops through the existing per-success fuel and
enchantment-aware durability transaction. That transaction remains the sole
fuel authority for this change; no area-job tick debit is added. A rejected
target consumes neither fuel nor durability and is not replaced by an
unbounded retry in the same job. The separate furnace-style fuel proposal may
later replace this contract, but must be implemented and reviewed separately.

### Deterministic candidate order

Apply Excavation's efficiency-tag priority first, then squared distance from
the captured trigger position, then stable lexicographic block coordinates
(x, y, z). Apply the
hammer's completion fraction deterministically to the eligible ordered set
using Excavation's existing rounding behavior before capacity-aware admission.
Planning the same static area, hammer and captured trigger position therefore
produces the same candidate sequence.

### Optional-module boundary

All direct Totem Excavation Component and tier access remains inside a
dedicated optional-area bridge. Normal gathering reaches that bridge only
after Fabric confirms the optional module and a supported hammer stack. The
standalone probe continues to exercise ordinary gathering-tool acceptance
without resolving Excavation classes.

## Risks / Trade-offs

| Risk | Mitigation |
| --- | --- |
| Large valid selections can stall a server tick. | Incremental scan/planning plus bounded target work per tick; never force-load chunks. |
| Many Golems can multiply individually bounded work into a server-wide spike. | Cap active jobs and expensive validations/commits globally; round-robin credits and expose saturation as a busy state. |
| Loot or optional LLM evaluation is expensive. | Resolve drops only after cheap filters; reuse exact resolved drops; never wait synchronously on LLM during planning. |
| Sorting a full candidate set creates a one-tick CPU spike. | Incremental sorting under a fixed comparison budget. |
| Loot can vary by tool/enchantments. | Plan with the exact resolved drops and store those values for the break transaction. |
| Mixed storage is mistaken for a normal 16-slot backpack. | Capacity is calculated by total item count; menu storage remains output-only while operating. |
| Selection overlaps forbidden Golem targets. | Intersect with the existing Golem area, safety, policy and owner-permission checks for every candidate. |
| A later capacity or block-state change invalidates a plan. | Revalidate each target immediately before committing it; stop the affected job without fuel/durability loss. |
| Optional classes break standalone startup. | Isolate the bridge and retain the no-Excavation Dedicated Server probe. |

## Migration Plan

1. Existing single-target gathering and existing stored hammers continue to
   work without tool-data migration.
2. Legacy one-stack carried storage is accepted as the first mixed-storage
   entry and is rewritten in the new slot representation without item loss.
3. The effective carried-item capacity remains sixteen, so existing balance is
   unchanged while mixed drops become possible.
4. In-flight future area jobs are ephemeral and safely disappear on a restart;
   the stored hammer, selection, fuel and carried storage remain persisted.
