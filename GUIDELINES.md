# General rules for working on this repository

## Implementation progress tracking

- Keep [implementation stages.md](implementation%20stages.md) up to date whenever the repository is updated. This applies to Android, backend, dashboard, protocol, documentation, tests, and changes to the implementation plan.
- Every pull request that changes implementation, scope, dependencies, verification results, or acceptance criteria must update the relevant stages in that file in the same PR. If a change has no impact on the tracker, explicitly explain why in the PR description.
- Maintain separate **Implemented** and **To implement** columns for every stage and specification task; record the relevant PR or commit, known blockers, and the next step. Do not mark unfinished work as complete.
- Distinguish code implementation from successful builds, automated tests, physical-device qualification and end-to-end acceptance. Merging code alone does not establish that it works or is secure.
- Keep stage IDs and priorities aligned with [mechanism.md](mechanism.md), especially §21.1 and §22. The specification remains the source of protocol requirements; the tracker records actual progress.
