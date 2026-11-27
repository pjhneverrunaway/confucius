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

**Version**: 1.0.0 | **Ratified**: 2026-11-27 | **Last Amended**: 2026-11-27