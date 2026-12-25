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

## Technical Context

**Language/Version**: Java 17 (unchanged, matches 001–004)

**Primary Dependencies**: Spring Boot 4.2.0, Spring Data JPA, Spring
Kafka Streams, Spring Session (Redis), Spring Security — all existing,
no new dependency. Lombok is already a project dependency (used in
`auth/`, `Trial`, `Statement`, `TrialMember` via `@Getter`); this
refactor extends its existing usage (`@RequiredArgsConstructor`,
`@NoArgsConstructor`), it does not introduce it.

**Storage**: Postgres (existing) — no schema change (FR-006). Redis,
Kafka/Kafka Streams/RocksDB (existing) — no change to topics, state
stores, or the outbox-relay/CDC pipeline; `StatementService` starts
using the same `SystemMessageService.append(...)` path `TrialService`
already uses, nothing new is introduced underneath it.

**Testing**: JUnit 5, Testcontainers-Postgres/Kafka, GreenMail — all
existing. No new test infrastructure. SC-003 requires the full existing
suite (trial, statement, auth, systemmessage, message packages at
minimum) to pass with only import-path/constructor-shape changes, never
an assertion change — except the one test assertion that currently
checks `TrialStateResponse.statements`, which User Story 4 requires
removing (spec.md FR-007).

**Target Platform**: Linux server (unchanged).

**Project Type**: web-service (extends the existing single Gradle
project; no new module, no new service boundary).

**Performance Goals**: N/A — this is a structural refactor, not a
performance change. The only behavioral timing change is User Story 1's
WebSocket-push-after-commit correction, which is a correctness fix, not
a performance goal.

**Constraints**:
- FR-006: no externally observable API/schema change except the two
  documented exceptions (US1's push-timing correction, US4's field
  removal).
- FR-004/FR-005/FR-008: Lombok and folder-layout changes apply only to
  classes this refactor actually touches or moves — not a blanket
  rewrite of every class in the codebase in one pass (e.g. `message/`,
  `platform/`, `readstate/` are touched only where User Story 1/5
  require it; they do not get the `domain/web/service` treatment in this
  plan unless a future spec amendment adds that scope).
- This project stops at `domain/` + `web/` + `service/` layering
  deliberately — no repository-interface abstraction, no per-method
  use-case classes, no mapper layer (spec.md Assumptions).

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
consolidation within `auth/`, `trial/`, `statement/`, `member/`,
`systemmessage/`, `message/`, and `platform/kafka/`.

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
│   └── domain/                              # NEW subpackage
│       ├── Member.java                       # MOVED from member/; @NoArgsConstructor(access = PROTECTED) replaces protected Member() {}
│       └── MemberRepository.java             # MOVED from member/
├── trial/
│   ├── domain/                              # NEW subpackage
│   │   ├── Trial.java                        # MOVED from trial/; gains assertCanAcceptNewMember(int) (spec.md FR-003); @NoArgsConstructor(access = PROTECTED) replaces protected Trial() {}; private Trial(String,String) factory constructor stays hand-written (derives status/createdAt defaults)
│   │   ├── TrialRepository.java              # MOVED from trial/
│   │   ├── TrialMember.java                  # MOVED from member/ (spec.md FR-008/US5); @NoArgsConstructor(access = PROTECTED) replaces protected TrialMember() {}; private factory constructor stays hand-written
│   │   ├── TrialMemberId.java                # MOVED from member/ (spec.md FR-008/US5)
│   │   └── TrialMemberRepository.java        # MOVED from member/ (spec.md FR-008/US5)
│   ├── web/                                  # NEW subpackage, was trial/ root
│   │   ├── TrialController.java              # MOVED from trial/; @RequiredArgsConstructor; loses StatementRepository dependency and TrialStateResponse.statements field (spec.md FR-007/US4)
│   │   └── dto/                              # NEW — extracted from TrialController's inline nested records
│   │       ├── CreateTrialRequest.java, CreateTrialResponse.java, JoinTrialRequest.java, MemberView.java, TrialStateResponse.java (statements field removed), SubmitStatementRequest.java, SubmitStatementResponse.java
│   └── service/                              # NEW subpackage, was trial/ root
│       ├── TrialService.java                 # MOVED from trial/; @RequiredArgsConstructor; join() calls trial.assertCanAcceptNewMember(members.size()) instead of inlining the size check (spec.md FR-003)
│       └── exception/                        # NEW subpackage
│           └── TrialConflictException.java, TrialNotFoundException.java  # MOVED from trial/
├── statement/
│   ├── domain/                               # NEW subpackage
│   │   ├── Statement.java                     # MOVED from statement/; @NoArgsConstructor(access = PROTECTED) replaces protected Statement() {}; private factory constructor stays hand-written
│   │   └── StatementRepository.java           # MOVED from statement/
│   └── service/                               # NEW subpackage, was statement/ root
│       ├── StatementService.java              # MOVED from statement/; @RequiredArgsConstructor; loses SimpMessagingTemplate dependency; submit() calls systemMessageService.append(...) with STATEMENT_SUBMITTED or STATEMENTS_REVEALED instead of a direct WS push (spec.md FR-001)
│       └── dto/                               # NEW subpackage — service-to-controller result objects, distinct from web/dto/ (spec.md US3 rationale)
│           └── StatementView.java, StatementSubmissionResult.java  # MOVED from statement/
├── systemmessage/
│   ├── SystemMessageService.java              # MODIFIED — absorbs SystemMessageRequestProducer's outbox-row-write logic directly; @RequiredArgsConstructor (spec.md FR-002)
│   └── SystemMessageType.java                 # MODIFIED — gains STATEMENT_SUBMITTED, STATEMENTS_REVEALED values
├── message/
│   ├── SystemMessageRequestProducer.java      # DELETED (spec.md FR-002)
│   └── NonceEvictionRequestProducer.java      # MODIFIED — stale comment referencing SystemMessageRequestProducer corrected to SystemMessageService
└── platform/kafka/
    └── KafkaStreamsConfig.java                # MODIFIED — stale javadoc on transcriptKafkaTemplate corrected to only mention NonceEvictionRequestProducer

src/test/java/com/pjh/confucius/
└── (existing test files under trial/, statement/, message/ — import paths updated to match the moved main-source packages above; no assertion changes except the one covering TrialStateResponse.statements, per spec.md US4)
```

**Structure Decision**: Same single Spring Boot/Gradle project,
package-by-domain, consistent with 001–004's precedent — this plan adds
no new top-level package, only reorganizes existing modules onto one
shared `domain/web/service` layering and relocates `TrialMember` to the
aggregate package it actually belongs to. `platform/security/`,
`platform/websocket/`, and the rest of `message/` are out of scope for
this plan (not touched by any of the five user stories); they are
candidates for a future amendment to this same spec if the project owner
flags them during continued review, per spec.md's Process Note.

## Complexity Tracking

*No Constitution Check violations — not applicable.*
