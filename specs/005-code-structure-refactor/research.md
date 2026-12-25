# Research: Code Structure Refactor

All decisions below were settled through direct discussion with the
project owner before this document was written (not independent
research into unknowns) — this file is the technical-decision record
Phase 0 expects, cross-referencing spec.md's story-level rationale
rather than duplicating it verbatim.

## 1. Outbox consolidation (spec.md User Story 1 / FR-001, FR-002)

**Decision**: Delete `SystemMessageRequestProducer`; inline its 3-line
outbox-row-write body directly into `SystemMessageService.append(...)`.
`StatementService.submit()` stops calling `SimpMessagingTemplate`
directly and calls `systemMessageService.append(...)` instead, exactly
matching `TrialService.join()`/`create()`'s existing pattern.

**Rationale**: `SystemMessageRequestProducer` had exactly one caller
(`SystemMessageService`) and no second implementation — a pure
pass-through with no abstraction value. Its existence is also the
direct cause of `StatementService`'s correctness bug: because
`StatementService` never had a shared outbox-writing service to call
into for statement events, it reached for `SimpMessagingTemplate`
directly instead, sending a WebSocket push *inside* the
`@Transactional` method body, before the surrounding transaction
commits — violating this project's established "store first, then
send" principle (a crash between the push and the commit would let a
client see a reveal that a rollback then erases).

**Alternatives considered**: Keeping `SystemMessageRequestProducer` as
a separate class and making `StatementService` call it directly
(bypassing `SystemMessageService`) — rejected, since it would just move
the single-caller problem to `StatementService` without fixing the
actual defect (the architecture's correctness guarantee still depends
on the outbox write happening inside the triggering `@Transactional`
method, not on which named class holds the three lines that perform
it).

## 2. Max-quorum validation placement (spec.md User Story 2 / FR-003)

**Decision**: Add `Trial.assertCanAcceptNewMember(int currentMemberCount)`,
throwing `TrialConflictException` if `>= 2`; `TrialService.join()` calls
it instead of inlining `if (members.size() >= 2) throw ...`. No change
to how `TrialMember` rows are persisted (still via
`TrialMemberRepository.save(...)`, not cascaded through `Trial`).

**Rationale**: This is deliberately the narrower of two options
discussed earlier in this project's history regarding `Trial` as an
aggregate root. The broader option — `@OneToMany` + cascade persistence
of `TrialMember` through `Trial` — was evaluated and rejected: a
`JOIN FETCH` needed to avoid an extra round-trip would widen
`TrialService.join()`'s existing `PESSIMISTIC_WRITE` lock (acquired via
`trialRepository.lockById`) to cover the joined `trial_member` rows too
(Postgres's `SELECT ... FOR UPDATE` locks every joined table, not just
the driving one), creating new lock contention with
`ReadSeqFlushScheduler`'s periodic (15s) `TrialMember.readSeq` updates —
a real operational cost for no query-count benefit, since the existing
lock on `Trial` already serializes concurrent `join()` calls regardless
of how `TrialMember` rows are mapped. Moving only the validation
*logic* into a `Trial` method captures the domain-encapsulation benefit
without that cost.

**Alternatives considered**: Full aggregate-root cascade persistence
(rejected per above); leaving the check inline in `TrialService`
(rejected — buries a domain invariant in service-layer code, the
specific inconsistency this story exists to fix).

## 3. Lombok scope and the entity-constructor split (spec.md User Story 3 / FR-004)

**Decision**: `@RequiredArgsConstructor` on every service/controller
this refactor touches. `@NoArgsConstructor(access = AccessLevel.PROTECTED)`
on every entity's trivial JPA no-arg constructor. Each entity's
*private* constructor behind a static factory method stays hand-written
whenever it performs logic beyond plain field assignment.

**Rationale**: Lombok's generated constructors can only assign the
exact fields listed — they cannot replicate a hand-written
constructor's *derived* defaults. `Trial`'s private constructor sets
`status = Status.WAITING_FOR_SECOND_MEMBER` and
`createdAt = Instant.now()`, neither of which is a constructor
argument; `TrialMember`'s private constructor similarly derives
`id = new TrialMemberId(trial.getId(), memberId)` and
`joinedAt = Instant.now()`. Lombok-generating either would silently
drop that logic, a correctness regression disguised as a style change.
The no-arg constructor Lombok *does* replace is pure boilerplate JPA
requires and nothing else — a safe, mechanical substitution.

**Alternatives considered**: Blanket Lombok-ify every constructor
touched, including the factory ones (rejected — would either require
Lombok's `@Builder`/`@AllArgsConstructor` plus hand-written wrapper
logic elsewhere, adding complexity in the opposite direction from this
refactor's goal, or silently drop the derived-default behavior).

## 4. Module layering convention and repository co-location (spec.md User Story 3 / FR-005)

**Decision**: `domain/` (entity + its Spring Data repository,
co-located, not split), `web/` (controller + wire-facing `dto/`),
`service/` (business logic + its own non-wire `dto/` + `exception/`).
`auth/controller/` renamed to `auth/web/` so the module that originated
this convention isn't left on an inconsistent name once `web/` replaces
`controller/` as the chosen term everywhere else.

**Rationale**: This project is permanently committed to Spring Data
JPA — there is no scenario in which the persistence mechanism changes,
so a repository interface (`extends JpaRepository<...>`) is exactly as
much a JPA artifact as the `@Entity` class beside it, not a swappable
port. Filing them separately would imply an infrastructure/domain
layering discipline that was never intended and doesn't reflect how
this codebase is actually built.

**Alternatives considered**: Separate `entity/` and `repository/`
siblings (considered and explicitly rejected after discussion — treats
the repository as more architecturally distinct from its entity than
this project's actual, permanent JPA commitment justifies); full
hexagonal/clean-architecture layering (repository-interface
abstractions with swappable adapters, one use-case class per service
method for isolated testability, a mapper layer owning translation
between layers) — rejected as disproportionate ceremony for a small,
single-maintainer web service, the same judgment already applied when
this project built then reverted a `DomainException`/`ApiException`
split earlier.

## 5. TrialMember package relocation (spec.md User Story 5 / FR-008)

**Decision**: Move `TrialMember`, `TrialMemberId`, and
`TrialMemberRepository` from `member/` to `trial/domain/`.

**Rationale**: Directly follows from this project's own earlier
conclusion (reached independently, before this refactor was scoped)
that `Trial` is the aggregate root and `TrialMember` is its aggregate
member with no lifecycle of its own outside a `Trial` —
`TrialService.join()`'s `PESSIMISTIC_WRITE` lock on `Trial` already
gates every `TrialMember` mutation, aggregate-boundary enforcement that
already exists regardless of package layout. Leaving `TrialMember` in
`member/`, alongside the unrelated `Member` account entity `004-auth`
introduced, misrepresents which aggregate it belongs to.

**Alternatives considered**: Leaving it in place (rejected — the
misleading placement is the exact defect this story exists to fix);
moving `Member` into `trial/` instead (not applicable — `Member` is a
standalone account entity used across multiple trials over time, not
scoped to any single `Trial` aggregate).

## 6. TrialController.get()'s statements field (spec.md User Story 4 / FR-007)

**Decision**: Remove `TrialStateResponse.statements` and
`TrialController`'s `StatementRepository` dependency. Do not build a
replacement transcript-history REST endpoint in this plan.

**Rationale**: Once User Story 1 lands, `STATEMENTS_REVEALED` already
carries both statements' full content into the same transcript
(`messageStore`) that live WebSocket subscribers receive from —
re-querying `StatementRepository` to build a second, Postgres-backed
copy of the same content is redundant.

**Alternatives considered**: Building a `GET` history endpoint backed by
the already-existing but currently test-only `TranscriptReader.readHistory(trialId)`
in the same plan, so removing `statements` wouldn't regress a client's
ability to fetch past statement content over REST — explicitly
considered and declined: no frontend consumes this API yet (001's
backend-only scope), so nothing currently depends on that fallback, and
building it now would mix a genuinely new capability into a plan
scoped to internal structure only. Recorded in spec.md User Story 4 as
an accepted, deliberate gap for a future, separate feature to close.
