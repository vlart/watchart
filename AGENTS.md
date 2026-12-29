# Working on WatchArt

- Write all pull request titles and descriptions in English.
- Apply the [Ponytail skill](.agents/skills/ponytail/SKILL.md) to coding tasks. Prefer the smallest complete change and reuse existing patterns. Keep code readable and verify the affected behavior.
- For architecture and dependency questions, use the local Graphify index when available. Start with `graphify query "Playback History" --budget 800` (replace the terms with relevant symbols), `graphify explain`, or `graphify path`. Verify relevant edges in the source before editing. For a known file or exact symbol, use a targeted read or `rg`.
- On the configured Mac, the `dev.watchart.graphify` LaunchAgent checks the working tree every 30 seconds while the user is logged in. It runs `graphify extract . --code-only` in the repository root and reuses the cache in `graphify-out/`. Run the same command for an immediate refresh or when the agent is unavailable. Install the CLI with `uv tool install graphifyy` if it is missing.

## Efficient sessions

- At the start of a task, read local `PROJECT_CONTEXT.md` if present, then check `git status -sb` and `git log -1 --oneline`. Verify the worktree before editing. Treat the local file as a handoff, not authority over current user instructions or Git. Read only relevant roadmap sections.
- Keep progress and final reports concise in the user's language. Report what changed, verification and remaining risks. Expand on request. Prefer targeted reads, filtered output and diffs. Use screenshots for visual questions or ambiguous playback signals.
- Use `python3 tools/lab.py build --offline` with a populated Gradle cache. Omit `--offline` if dependencies are missing. Inspect only relevant lines of ignored `dist/lab-build.log` on failure. Never print keys, full configuration or raw TV history.
- `python3 tools/lab.py install --offline` rebuilds, tests and updates only Lab on WATCHART_TV. `diagnose` reads recent timing and the last saved position without sending input. `play --resume-id ID` presses OK on the focused button and monitors playback for 25 seconds. Use active checks on an available TV with a known, already matched title. See README for limitations.
- At branch handoff, refresh the short local context if present with verified state, open risks and the next task. Keep credentials, device addresses and raw logs out. Use a fresh chat per feature when practical.
