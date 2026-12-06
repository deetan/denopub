# .agent/ — durable task state (agent-kit)

Committed state that lets any session (or a fresh one after compaction) pick up the work.

| Path | What | Committed |
|---|---|---|
| `plans/<YYYY-MM-DD>-<slug>.md` | a plan: `plan-status:`, Goal, Done when, `### Task N` | yes |
| `plans/<same>.progress.md` | append-only ledger: `T<id>: complete (…)`, `T<id>: BLOCKED — …`, `finished: …` | yes |
| `decisions.md` | owner decisions in their words + "Decided against" | yes |
| `briefs/`, `reports/` | file handoffs to/from subagents | no (git-ignored) |

CLI (optional, agent-kit plugin): `kit status`, `kit plan new <slug>`, `kit log <plan> "<line>"`. Without it, edit the files by hand.
