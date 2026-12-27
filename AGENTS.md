# Working on WatchArt

- Apply the [Ponytail skill](.agents/skills/ponytail/SKILL.md) to coding tasks. Prefer the smallest complete change and reuse existing patterns. Keep code readable and verify the affected behavior.
- For architecture and dependency questions, use the local Graphify index when available. Start with `graphify query "Playback History" --budget 800` (replace the terms with relevant symbols), `graphify explain`, or `graphify path`. Verify relevant edges in the source before editing. For a known file or exact symbol, use a targeted read or `rg`.
- On the configured Mac, the `dev.watchart.graphify` LaunchAgent checks the working tree every 30 seconds while the user is logged in. It runs `graphify extract . --code-only` in the repository root and reuses the cache in `graphify-out/`. Run the same command for an immediate refresh or when the agent is unavailable. Install the CLI with `uv tool install graphifyy` if it is missing.
