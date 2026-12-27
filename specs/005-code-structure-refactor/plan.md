# Implementation Plan: Code Structure Refactor

**Branch**: `005-code-structure-refactor` | **Date**: 2026-12-25 | **Spec**: [spec.md](./spec.md)

**Input**: Feature specification from `/specs/005-code-structure-refactor/spec.md`

## Summary

A module-spanning internal-structure refactor with no new user-facing
capability: (1) consolidate all system-message publishing onto the
transactional outbox (`SystemMessageService`), removing the redundant
`SystemMessageRequestProducer` and fixing `StatementService.submit()`'s
push-before-commit ordering bug as a direct consequence; (2) move the
two-member seating-limit check from `TrialService` into a `Trial` domain
method; (3) remove `TrialController.get()`'s redundant Postgres-backed
`statements` field now that reveal content is carried by the transcript;
(4) relocate `TrialMember`/`TrialMemberId`/`TrialMemberRepository` from
`member/` into `trial/domain/`, since `TrialMember` belongs to the
`Trial` aggregate, not the `Member` account entity; (5) converge every
touched module onto one layered package convention — `domain/` (JPA
entity + its Spring Data repository, deliberately co-located, not
split), `web/` (controller + wire-facing `dto/`), `service/` (business
logic + its own non-wire `dto/` + `exception/`) — with `auth/` itself
renamed from `controller/` to `web/` to match, and Lombok
(`@RequiredArgsConstructor` on services/controllers,
`@NoArgsConstructor(access = AccessLevel.PROTECTED)` on entities' trivial
JPA constructors) applied to everything this refactor touches.

Extended on further review, after the above landed: (6) merge the
standalone `statement/` module into `trial/` (a `Statement` has no
existence outside the `Trial` aggregate), splitting `trial/domain/`,
`trial/service/`, and `trial/web/dto/` further by feature now that one
module spans two; (7) introduce `*Command` records for service methods
with 3+ params or same-type-swap risk (`TrialService.create()`/`join()`,
`StatementService.submit()`); (8) remove `@JsonIgnore` from
`Statement.trial`/`TrialMember.trial` — never exercised, since nothing
returns an entity directly from a controller; (9) narrow
`trial.issue_title`/`trial_member.nickname`'s column widths and give
`statement` a `(trial_id, member_id)` composite primary key in place
of its unused surrogate `id`; (10) migrate
`TrialNotFoundException`/`TrialConflictException` to `ApiException`,
removing `TrialController`'s two `@ExceptionHandler` methods; (11)
remove `GET /api/trials/{trialId}` entirely and
`submitStatement()`'s response body, since both duplicated content the
WebSocket transcript already carries; (12) add Bean Validation to
`trial/web/dto/`'s request records, matching `auth/web/dto/`'s
convention.

## Technical Context

**Language/Version**: Java 17 (unchanged, matches 001–004)

**Primary Dependencies**: Spring Boot 4.2.0, Spring Data JPA, Spring
Kafka Streams, Spring Session (Redis), Spring Security — all existing,
no new dependency. Lombok is already a project dependency (used in
`auth/`, `Trial`, `Statement`, `TrialMember` via `@Getter`); this
refactor extends its existing usage (`@RequiredArgsConstructor`,
`@NoArgsConstructor`), it does not introduce it.

**Storage**: Postgres (existing) — no new table, and no change beyond
the two narrower column widths and `statement`'s composite primary key
documented in FR-014 (both revised on further review; FR-006's
no-schema-change stance covers everything else). Redis, Kafka/Kafka
Streams/RocksDB (existing) — no change to topics, state stores, or the
outbox-relay/CDC pipeline; `StatementService` starts using the same
`SystemMessageService.append(...)` path `TrialService` already uses,
nothing new is introduced underneath it.

**Testing**: JUnit 5, Testcontainers-Postgres/Kafka, GreenMail — all
existing. No new test infrastructure. SC-003 requires the full existing
suite (trial — absorbing the former statement package — auth,
systemmessage, message packages at minimum) to pass with only
import-path/constructor-shape changes, never an assertion change —
except the one test assertion that checked `TrialStateResponse.statements`,
removed along with `TrialStateResponse` itself once `GET /api/trials/{trialId}`
was removed entirely (FR-007/FR-010); `TrialControllerUnreadCountIT`
was deleted outright for the same reason (no remaining surface to test
unread-count against once that endpoint is gone).

**Target Platform**: Linux server (unchanged).

**Project Type**: web-service (extends the existing single Gradle
project; no new module, no new service boundary).

**Performance Goals**: N/A — this is a structural refactor, not a
performance change. The only behavioral timing change is User Story 1's
WebSocket-push-after-commit correction, which is a correctness fix, not
a performance goal.

**Constraints**:
- FR-006: no externally observable API/schema change except the
  documented exceptions — US1's push-timing correction, US4/FR-007's
  response-body removals, FR-010's endpoint removal, FR-009's
  error-body standardization, and FR-014's column-width/key-shape
  changes.
- FR-004/FR-005/FR-008: Lombok and folder-layout changes apply only to
  classes this refactor actually touches or moves — not a blanket
  rewrite of every class in the codebase in one pass (e.g. `message/`,
  `platform/`, `readstate/` are touched only where User Story 1/5
  require it; they do not get the `domain/web/service` treatment in this
  plan unless a future spec amendment adds that scope).
- This project stops at `domain/` + `web/` + `service/` layering
  deliberately — no repository-interface abstraction, no per-method
  use-case classes, no mapper layer (spec.md Assumptions).
- FR-012: command-object introduction is threshold-based (3+ params, or
  same-type-swap risk), not blanket — a single-param or
  type-unambiguous method keeps plain primitives.

**Scale/Scope**: Same handful-of-concurrent-two-member-trials scale as
001–004; this is a maintainability pass, not a scale change.

## Constitution Check

*GATE: Must pass before Phase 0 research. Re-check after Phase 1 design.*

- **Principle I (Legal-Metaphor Domain Consistency)**: PASS. No new
  domain vocabulary is introduced — `Trial`, `TrialMember`, `Statement`,
  `SystemMessage` are all pre-existing courtroom-metaphor terms. The new
  folder names (`domain/`, `web/`, `service/`) are package-organization
  vocabulary, not domain vocabulary, matching the same exemption 002/003
  already established for infra terms (`seq`, `nonce`, `outbox`).
- **Principle II (Learning-Value-Driven Technical Choices)**: PASS. This
  plan deliberately does not adopt the "more sophisticated" layering
  options available (repository-interface ports, per-method use-case
  classes, a mapper layer) — spec.md's Assumptions record this as a
  considered rejection, not an oversight: those patterns' learning value
  doesn't clear the bar against their ongoing maintenance cost for a
  permanent single-maintainer Spring Boot/JPA commitment. Re-affirms the
  same judgment call already made when the `DomainException`/
  `ApiException` split was built then reverted earlier in this project.

No violations — Complexity Tracking table is not needed. Re-checked
post-Phase 1 design: no change — data-model.md and contracts introduce
no new domain vocabulary or unjustified technology choice beyond what
this section already covers.

## Project Structure

### Documentation (this feature)

```text
specs/005-code-structure-refactor/
├── plan.md              # This file
├── research.md          # Phase 0 output
├── data-model.md         # Phase 1 output
├── quickstart.md         # Phase 1 output
├── contracts/            # Phase 1 output
│   └── trial-api-changes.md
└── tasks.md              # Phase 2 output (/speckit-tasks — not yet created)
```

### Source Code (repository root)

Same single Gradle project as 001–004, package-by-domain. No new
top-level package — every change below is a reorganization or inline
consolidation within `auth/`, `trial/` (absorbing the former
`statement/`), `member/`, `systemmessage/`, `message/`, and
`platform/kafka/`.

```text
src/main/java/com/pjh/confucius/
├── auth/                                    # RENAMED subpackages, same classes
│   ├── web/                                 # was controller/
│   │   ├── AuthController.java              # unchanged content; @RequiredArgsConstructor already present
│   │   └── dto/                             # was controller/dto/
│   │       ├── LoginRequest.java, RegisterRequest.java, ResendRequest.java, VerifyRequest.java  # unchanged content
│   └── service/                             # unchanged location
│       ├── AuthService.java, MemberUserDetailsService.java, SessionEstablisher.java, VerificationMailSender.java
│       └── exception/
│           └── EmailAlreadyRegisteredException.java, MemberAlreadyVerifiedException.java, VerificationCodeInvalidException.java
├── member/
│   └── domain/
│       ├── Member.java                       # @NoArgsConstructor(access = PROTECTED) replaces protected Member() {}
│       └── MemberRepository.java
├── trial/                                    # absorbs the former statement/ module (spec.md FR-005 revised) — no Statement
│   │                                         # existence outside the Trial aggregate it belongs to
│   ├── domain/
│   │   ├── trial/
│   │   │   ├── Trial.java                    # @NoArgsConstructor(access = PROTECTED); gains assertCanAcceptNewMember(int) (FR-003);
│   │   │   │                                  # private Trial(String,String) factory constructor stays hand-written (derives status/createdAt)
│   │   │   └── TrialRepository.java
│   │   ├── trialmember/                      # TrialMember has no dedicated service/controller — domain/ only
│   │   │   ├── TrialMember.java              # relocated from member/ (FR-008/US5); @NoArgsConstructor(access = PROTECTED)
│   │   │   ├── TrialMemberId.java
│   │   │   └── TrialMemberRepository.java
│   │   └── statement/                        # relocated from the former statement/domain/ (FR-005 revised)
│   │       ├── Statement.java                # @EmbeddedId StatementId instead of a surrogate id (FR-014); no @JsonIgnore on trial (FR-013)
│   │       ├── StatementId.java               # new — (trialId, memberId) embeddable
│   │       └── StatementRepository.java       # keyed by StatementId, not UUID
│   ├── web/
│   │   ├── TrialController.java              # stays un-nested — serves both trial and statement endpoints through one REST
│   │   │                                      # resource; @RequiredArgsConstructor; no GET /api/trials/{trialId} (FR-010), no
│   │   │                                      # @ExceptionHandler methods (FR-009), @Valid on every @RequestBody param (FR-011)
│   │   └── dto/
│   │       ├── trial/
│   │       │   └── CreateTrialRequest.java (issueTitle @Size(max=50), nickname @Size(max=16)), CreateTrialResponse.java, JoinTrialRequest.java (nickname @Size(max=16))
│   │       └── statement/
│   │           └── SubmitStatementRequest.java (@NotBlank only)
│   └── service/
│       ├── trial/
│       │   ├── TrialService.java              # @RequiredArgsConstructor; create()/join() take CreateTrialCommand/JoinTrialCommand
│       │   │                                  # (FR-012), not positional primitives; no findOrThrow(UUID) (FR-010); join() calls
│       │   │                                  # trial.assertCanAcceptNewMember(members.size()) (FR-003)
│       │   ├── dto/
│       │   │   └── CreateTrialCommand.java, JoinTrialCommand.java   # new (FR-012)
│       │   └── exception/                     # shared by TrialService AND StatementService (cross-feature import, not duplicated)
│       │       └── TrialConflictException.java, TrialNotFoundException.java  # now extend ApiException (FR-009)
│       └── statement/
│           ├── StatementService.java          # @RequiredArgsConstructor; submit() takes SubmitStatementCommand (FR-012), returns
│           │                                  # void; calls systemMessageService.append(...) with STATEMENT_SUBMITTED or
│           │                                  # STATEMENTS_REVEALED instead of a direct WS push (FR-001)
│           └── dto/
│               └── StatementView.java, SubmitStatementCommand.java   # new — StatementSubmissionResult deleted (FR-007)
├── systemmessage/
│   ├── SystemMessageService.java              # absorbs SystemMessageRequestProducer's outbox-row-write logic directly; @RequiredArgsConstructor (FR-002)
│   └── SystemMessageType.java                 # gains STATEMENT_SUBMITTED, STATEMENTS_REVEALED values
├── message/
│   ├── SystemMessageRequestProducer.java      # DELETED (FR-002)
│   └── NonceEvictionRequestProducer.java      # stale comment referencing SystemMessageRequestProducer corrected to SystemMessageService
└── platform/kafka/
    └── KafkaStreamsConfig.java                # stale javadoc on transcriptKafkaTemplate corrected to only mention NonceEvictionRequestProducer

src/test/java/com/pjh/confucius/
└── (existing test files under trial/, message/ — import paths updated to match the moved main-source packages above;
    TrialControllerUnreadCountIT deleted (no remaining surface once GET /api/trials/{trialId} is gone — FR-010); the one
    assertion checking TrialStateResponse.statements is gone along with TrialStateResponse itself, per FR-007/FR-010)
```

**Structure Decision**: Same single Spring Boot/Gradle project,
package-by-domain, consistent with 001–004's precedent — this plan adds
no new top-level package, and now actively removes one: `statement/`
merges into `trial/`, split by feature within `domain/`, `service/`,
and `web/dto/` (not `web/` itself — `TrialController` stays a single,
un-nested class, since it genuinely serves both features through one
REST resource). `platform/security/`, `platform/websocket/`, and the
rest of `message/` are out of scope for this plan (not touched by any
user story); they are candidates for a future amendment to this same
spec if the project owner flags them during continued review, per
spec.md's Process Note.

## Complexity Tracking

*No Constitution Check violations — not applicable.*
