## Why

Copper Golems can already carry and single-target mine with Totem Excavation
hammers, but they do not perform the hammers' selected-area excavation. The
area operation needs its own server authority so it can be bounded by a
Golem's carried storage without borrowing a player's active session.

## What Changes

- Let a Copper Golem in the explicitly enabled hammer-area mode start a
  Golem-owned, bounded job after its normal authorised trigger break occurs
  inside a complete, supported-version selection stored on its equipped
  Totem Excavation hammer.
- Reuse the hammer tier's range, target ordering and completion fraction, but
  intersect every extra target with the Copper Golem's own gathering area,
  target rules, permissions, loaded chunks and safety restrictions.
- Make the gathering carried-item limit a central configurable server value
  (default `16`, bounded to `1..64`) rather than a hard-coded hammer limit.
  Mixed item/component kinds MAY coexist; the sum of exact resolved drop
  counts SHALL fit within `maximum carried items - current carried items`.
- Add a persisted gathering-mode choice, defaulting to single-target
  gathering; hammer-area gathering is explicitly enabled per Golem.
- Run area planning and execution through the existing Work Scheduler and its
  shared scan budget (32 positions per Golem and 256 server-wide per tick).
- Bound server-wide area jobs, expensive validations, target commits and sort
  work; apply fair backpressure and add repeatable multi-Golem performance
  acceptance.
- Keep all individual breaks on Automata's existing authorised drop, fuel and
  durability transaction. The stored hammer selection is read-only; no player
  excavation session or player-held stack is used.
- Keep this change on the current per-success fuel transaction. The separate
  furnace-style fuel proposal owns any future change to tick-based fuel burn.

## Impact

- Affected specs: `copper-golem-hammer-area-excavation`
- Affected code: gathering storage/configuration, optional Excavation adapter,
  gathering scheduler, break transaction and Fabric GameTests in TotemAutomata.
- Optional external module: Totem Excavation `0.1.5+`; standalone Automata
  remains valid when it is absent.
