# KS Minecraft AI Bot — Advanced TypeScript + Node.js v1.6.2

A modular autonomous-agent foundation for **Minecraft Java Edition** (Mineflayer) and **Bedrock Edition** (`bedrock-protocol`). The application, tests, adapters, AI router, memory services, and management systems are strict TypeScript. Node.js remains the runtime; production runs compiled JavaScript from `dist/`.

See [AUDIT_REPORT.md](./AUDIT_REPORT.md) for the full code audit, verification results, and known limitations.

> **Edition capability truth:** this project does not claim full Java/Bedrock parity. Java currently supports chat, look, pathfinding movement/follow, stop, digging, block collection/placement, armor equip, crafting, eating, block activation, and item drops. Bedrock currently supports connection, chat, limited entity/player/health observations, and a safe stop/no-op. Bedrock movement, navigation, combat, mining, building, inventory, crafting, and container actions are not implemented; unsupported actions are rejected by the capability registry.

## Requirements and install

- Node.js 24+ (required by the selected bedrock-protocol release)
- npm and a compiler toolchain if the OS needs to build `better-sqlite3`
- A Java or Bedrock server where bot use is permitted
- An OpenAI-compatible `/chat/completions` endpoint for autonomous decisions; without one the bot connects in observation-only mode

```bash
npm install
cp .env.example .env
# Edit .env, then:
npm run dev
```

Production:

```bash
npm run build
npm start
```

Quality checks:

```bash
npm run check
npm test
npm run test:integration
```

`npm run dev` uses `tsx watch`. `npm run build` compiles TypeScript into `dist/`. `npm start` runs `node dist/src/index.js`.

## Configuration

Set `SERVER_TYPE=java` or `SERVER_TYPE=bedrock`, plus `HOST`, `PORT`, and `USERNAME`. Defaults are port `25565` for Java and `19132` for Bedrock.

Java authentication:

- `JAVA_AUTH=offline` only works with offline-mode servers.
- `JAVA_AUTH=microsoft` uses Mineflayer's Microsoft device-login flow. Complete authentication yourself with an account you own.

Bedrock authentication:

- `BEDROCK_OFFLINE=true` is for offline/LAN environments.
- For authenticated Bedrock accounts, configure the supported `bedrock-protocol` profile/auth flow for the installed version. Keep profile files private.

The existing shared and per-role AI environment variable names remain intact. Empty role-specific values inherit shared `BASE_URL`, `API_KEY`, and `MODEL` defaults.

## Advanced systems

### 1. Goal and task manager

The task queue persists in SQLite. Tasks have an ID, title, description, priority, status, progress, dependencies, world, timestamps, and a checkpoint. Tasks whose prerequisites are incomplete become `blocked`; they become eligible once the dependencies are completed. The agent restores interrupted tasks after reconnect/restart and records checkpoints as it works. The planner may create tasks with a priority and dependency IDs from the supplied task list.

### 2. World intelligence

The world index tracks visited 16×16 cells separately by server and dimension. It remembers observed resource blocks, nearby players, danger entities, and model-reported discoveries/structures/bases as points of interest. Nearby observations are evidence, not a full terrain scan. The map is bounded to the most recent 50,000 cells and 50,000 POIs.

### 3. Persistent memory

SQLite remains the single source of truth:

- **Short-term:** world/session observations and recent action summaries; expires by TTL.
- **Long-term:** durable lessons and general strategies.
- **Player-specific:** player chat observations and notes, optionally TTL-bound.
- **World-specific:** world summaries, discoveries, and lessons keyed by server/dimension.
- **Session restoration:** the latest snapshot is included in the next planning context.

Old events, snapshots, AI usage, skill-evaluation records, scoped memories, player records, objective history, world summaries, and world-index rows are bounded or cleaned up to control database growth. Each memory scope/key retains at most 150 entries; the store also applies global caps during cleanup (50,000 scoped memories, 10,000 player records, 10,000 terminal objectives, and 10,000 world summaries). Memory summaries are compressed by the memory AI role in the background, outside the action loop.

### 4. Learning and skill validation

Markdown skills live in `skills/`. Their front matter must include `name`, `description`, `objective`, `triggers`, and `actions`. The manager validates skill metadata and action names, stores the previous version under `data/skill-history/`, and supports rollback. The learning model analyzes verified successes and failures; proposed skills are validated before writing. Skill effectiveness is recorded in SQLite, and a low measured success rate can trigger automatic rollback when a previous version exists. Model-proposed text is never executed as code.

### 5. AI reliability and model routing

All ten existing role configurations remain available: chat, planning, navigation, combat, building, mining/crafting, survival, vision, memory, and learning. Each role has independent Base URL, API key, and model overrides with shared defaults. Action types select a specialist role; independent specialist reviews run concurrently. The router falls back to other distinct configured endpoints, retries transient failures, applies request timeouts, handles providers that reject JSON response-format parameters, records usage/token counts, and does not terminate the bot when a request fails. Context is compacted as valid JSON rather than truncated mid-object.

`COMBAT_*` remains configuration-ready but no attack/PvP action is implemented. `VISION_*` remains configuration-ready but there is no image capture/vision pipeline yet.

### 6. Owner controls and protected areas

Configure:

```env
OWNER_USERNAMES=YourMinecraftName,AnotherOwner
ACTION_LIMIT_PER_MINUTE=30
PROTECTED_AREAS_JSON=[{"name":"spawn","world":"*","min":{"x":-20,"y":0,"z":-20},"max":{"x":20,"y":255,"z":20}}]
```

Only configured owners can use in-game commands:

- `!bot pause`
- `!bot resume`
- `!bot stop`
- `!bot status`

Pause and emergency-stop state persist across restarts. The stop command clears the active Java pathfinder goal; the Bedrock adapter currently has no movement goal to cancel. Action rate limits and protected-area checks are applied before adapter calls. For protected regions, the straight-line segment from the current position to the requested destination is checked against region bounds; this is a conservative pre-check, not a trace of every waypoint the Java pathfinder may choose. Block actions are allowed only when their target coordinates can be verified; unknown targets are conservatively denied while protected areas are active. Plugin actions are blocked whenever protected areas apply because arbitrary plugin behavior cannot be spatially verified.

`SAFE_MODE=true` blocks all movement and world-changing actions.

### 7. Recovery

The recovery detector watches navigation stagnation/no-path states, death/health changes, repeated failed actions, and connection loss. It records incidents, stops navigation where supported, pauses interrupted tasks, and checkpoints recovery context. It does not blindly retry potentially unsafe actions.

### 8. Monitoring dashboard

Set:

```env
DASHBOARD_ENABLED=true
DASHBOARD_HOST=127.0.0.1
DASHBOARD_PORT=8787
DASHBOARD_TOKEN=
```

Open `http://127.0.0.1:8787`. The dashboard reports bot state, observation/inventory/health, tasks, world intelligence, memory, skills/effectiveness, AI model usage, plugins, controls, recovery, and recent event logs. It can pause, resume, or emergency-stop the agent. Keep it bound to loopback. A non-loopback bind requires a `DASHBOARD_TOKEN` of at least 32 characters; do not expose it directly to the public internet. Dashboard data is rendered as text to avoid HTML injection from player chat/log content.

### 9. Plugin system

Place trusted `.js` or `.mjs` plugin files in `plugins/`. Each exports a default plugin with `name` and `register(api)`. Plugins can register named actions and receive the current edition/world/observation. A plugin result is considered verified only if it returns `ok: true` and a meaningful `verification` evidence string, and its separately registered `verify(input, context, result)` hook independently returns `true`. A plugin cannot self-verify merely by setting `verified: true`.

**Security:** plugins execute as ordinary Node.js code in the bot process, with the same filesystem and network permissions as the process. Install only code you have reviewed. Plugins are not a sandbox.

See `plugins/README.md` for a minimal example.

## Edition capability registry

| Capability | Java | Bedrock |
|---|---:|---:|
| Connect / reconnect | Yes | Yes |
| Chat | Yes | Yes |
| Structured observation | Yes | Limited |
| Look / movement / pathfinding / follow | Yes | No |
| Mining / block collection | Yes | No |
| Placement / activation | Yes | No |
| Equip / craft / eat / drop | Yes | No |
| Attack / PvP | No | No |
| Image-based vision pipeline | No | No |

The agent checks the adapter's edition-specific capability registry before an action. It will not pretend an unsupported Bedrock action succeeded.

## Tests and verification

- `npm run clean`: remove stale compiled output.
- `npm run check`: strict TypeScript type check.
- `npm test`: compile and run automated unit/system tests.
- `npm run test:integration`: capability contract tests plus optional live server sessions.
- `npm run test:all`: run both suites.

For live integration tests, set the following variables to **your own permitted test servers**:

```env
MINECRAFT_INTEGRATION=1
JAVA_INTEGRATION_HOST=127.0.0.1
JAVA_INTEGRATION_PORT=25565
JAVA_INTEGRATION_USERNAME=KS-AI-Test
BEDROCK_INTEGRATION_HOST=127.0.0.1
BEDROCK_INTEGRATION_PORT=19132
BEDROCK_INTEGRATION_USERNAME=KS-AI-Test
```

The live tests connect, inspect edition observations/capabilities, and check stop/unsupported-action behavior. They are skipped unless the relevant host and `MINECRAFT_INTEGRATION=1` are supplied. A passing unit suite does not prove successful connectivity or gameplay on an arbitrary server. Java/Bedrock servers, protocol versions, account authentication, and plugins must be tested in the user's environment.

## Project layout

```text
src/
  adapters/       # Java, Bedrock and capability registry
  ai/             # OpenAI-compatible client and model fallback router
  control/        # owner commands, rate limits and protected regions
  core/           # autonomous agent and durable task manager
  dashboard/      # optional local monitoring/control HTTP server
  memory/         # SQLite store and scoped memory facade
  plugins/        # trusted plugin loader and action registry
  recovery/       # stuck/death/disconnect/failure detection
  skills/         # Markdown skills, validation and versioning
  world/          # explored cells and persistent points of interest
  config.ts
  index.ts
test/              # TypeScript unit/system and optional live integration tests
scripts/           # compiled test runners
skills/            # editable Markdown skills
plugins/           # trusted local plugins
data/              # SQLite database and skill history (created at runtime)
dist/              # compiled production JavaScript
```

## Fast Anything performance workflow

The project retains its profiling scripts from [EL4CTEO/fast-anything](https://github.com/EL4CTEO/fast-anything). The tool should profile a representative Node.js session first and port only suitable CPU-heavy deterministic functions to Rust. It cannot directly make Minecraft network traffic, disk I/O, or remote model inference faster.

Install the CLI separately (not a bot runtime dependency), then run `npm run perf:doctor`, `npm run perf:scan`, `fast-anything status`. Follow the generated task for a profiled candidate; verify before enabling it. See `PERFORMANCE.md`.


## Bedrock connection diagnostics

For Bedrock, inspect the **bot process terminal** and `logs/bot.log` on the machine running Node.js. Aternos server logs may not show failed UDP advertisement probes that never reach the Minecraft login stage. The adapter logs each stage: attempt started, server advertisement (`connect_allowed`), status/session, join, spawn, kick, close, and errors.

Run the ping-only diagnostic before attempting a login:

```bash
npm run diagnose:bedrock
```

This uses `bedrock-protocol`'s ping discovery and does not log a player in. If it responds, run `npm run build && npm start` to test the actual `USERNAME`/authentication configuration. If deeper protocol logs are required, set `BEDROCK_DEBUG=true` in `.env` and restart. Do not post API keys or authentication cache files when sharing logs.

## Troubleshooting

- `401`: check API key and provider access.
- `404`: `BASE_URL` should point to the provider API root, commonly ending in `/v1`.
- Model timeouts: configure a responsive endpoint or adjust role-specific models.
- Java version errors: leave `VERSION` empty for detection or select a version supported by Mineflayer.
- Bedrock authentication issues: check the exact `bedrock-protocol` auth mode and protocol version.
- `better-sqlite3` native install failure: use supported Node.js LTS and the compiler toolchain required by your OS.
- Type errors: run `npm run check`.

Only connect bots to servers where bot use is allowed. Keep `.env`, database files, account profiles, and plugin code private.
