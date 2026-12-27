# Confucius Constitution

## Project Overview
Confucius is a 1:1 chat-based conflict-mediation service (primarily aimed at
couples): two members each submit their account of a dispute, then an AI
returns an opinion on who is more at fault. This paragraph is descriptive
context, not a binding rule — feature-level facts like exact scope and flow
belong in specs (`/speckit-specify`), not here.

## Core Principles

### I. Legal-Metaphor Domain Consistency
Core domain concepts MUST be modeled and named after courtroom/legal terminology
(Trial, Verdict, Judge, Statement, etc.), not generic chat terminology. Before
inventing a new domain term, it MUST first be checked against this metaphor for
a fitting name.

Rationale: the courtroom framing was chosen deliberately so that entity naming
stays unambiguous and consistent as the domain grows.

### II. Learning-Value-Driven Technical Choices
Where multiple technical approaches would satisfy a feature's requirements, the
approach with the highest backend-engineering learning value MUST be preferred
over the simplest or most familiar one, as long as it remains feasible to build
and operate solo.

Rationale: Confucius exists primarily as a backend-skills project. Shipping the
"easy" solution when a more instructive one is viable defeats the project's
purpose.

## Workflow Transparency

After executing each Spec Kit workflow command (`/speckit-constitution`,
`/speckit-specify`, `/speckit-clarify`, `/speckit-plan`, `/speckit-tasks`,
`/speckit-analyze`, `/speckit-implement`), the agent MUST explain to the user,
in plain language, what concrete actions it took during that step — which
files were created or modified, and why — not just a one-line status update.
This requirement takes priority over any individual command's own, looser
completion-report wording (for example, `/speckit-implement`'s built-in
instruction only asks for a generic "summary of completed work").

## Git Workflow

This project uses **GitHub Flow**: `main` is always deployable; every feature
is developed on its own branch (matching the spec's feature directory name,
e.g. `001-trial-lifecycle`) and merged back via pull request.

### Commit Convention
Commits MUST follow Conventional Commits:
`<type>(<scope>): <subject>`
- `type`: one of `feat`, `fix`, `docs`, `refactor`, `test`, `chore`, `build`,
  `ci`, `perf`, `style`
- `scope` (optional): the affected area, e.g. `trial-lifecycle`, `constitution`
- `subject`: imperative mood, no trailing period, under ~72 characters

### Commit Reminders
At the end of each Spec Kit workflow step (or any other unit of work), if
there are uncommitted changes, the agent MUST remind the user to commit
before moving on, and MUST suggest a ready-to-use commit message following
the convention above based on what actually changed.

## Database Schema Reference

Liquibase changesets are additive history (`db/changelog/**/*.sql`) — they
record what changed and when, not what a table looks like today. Whenever a
changeset adds, alters, or drops a table, column, or constraint,
`src/main/resources/db/changelog/CURRENT_SCHEMA.sql` MUST be updated in the
same commit to reflect every affected table's new current shape, annotated
with which changeset(s) produced it.

Rationale: tracing a column's actual current type or constraint across an
ever-growing chain of changelog files gets slower with every release.
CURRENT_SCHEMA.sql exists so that question has one always-current answer
instead of a multi-file trace — a guarantee that only holds if it's updated
in lockstep with the changesets themselves, not treated as optional
after-the-fact documentation.

## Governance

This constitution supersedes any conflicting ad-hoc practice. Amendments require
the change to be proposed, the rationale recorded, and the version bumped
according to semantic versioning:
- MAJOR: backward-incompatible principle removal or redefinition.
- MINOR: a new principle or materially expanded guidance is added.
- PATCH: wording clarifications or non-semantic refinements.

New specs and plans SHOULD be checked against these principles before
`/speckit-implement` runs; a deliberate exception MUST be noted in the relevant
spec rather than silently ignored.

**Version**: 1.3.0 | **Ratified**: 2026-11-27 | **Last Amended**: 2026-12-26