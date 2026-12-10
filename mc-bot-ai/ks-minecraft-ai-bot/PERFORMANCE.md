# Performance profiling and optimization

## Why profile first

The bot spends a large share of its wall-clock time waiting for the Minecraft server and remote model endpoints. Native Rust ports can improve CPU-bound deterministic functions, but cannot make network round trips or provider inference faster. Use Fast Anything to identify whether a function is actually a worthwhile target before adding native code.

## Requirements

- Node.js 24 or newer (required by the selected bedrock-protocol release and sufficient for Fast Anything's JavaScript/TypeScript integration).
- The bot's dependencies installed (`npm install`).
- Fast Anything CLI installed separately: `npm install -g @el4cteo/fast-anything`.
- Rust toolchain installed if and only if a candidate is ported.
- A permitted, repeatable Java or Bedrock test-server workload.

## Profile

```bash
npm run build
npm run perf:doctor
npm run perf:scan
npm run perf:status
```

`perf:scan` runs the production build for 45 seconds. Ensure `.env` targets a test server and the bot can exercise representative behavior. Do not profile against a server where automation is prohibited. If profiling includes actual player chat, coordinates, or other private input, sanitize recorded calls before sharing them.

## Port only measured hot functions

1. Select a function Fast Anything marks as a suitable CPU hot path. Do not select code whose cost is mostly in a callee, network, database, native Minecraft library, or model request.
2. Run `fast-anything port <id>` and read the generated `.fast/ports/<id>/TASK.md` completely.
3. Implement the named Rust function without changing the externally visible TypeScript function contract.
4. Run `fast-anything verify <id>`. Verification must pass before enabling.
5. Run `fast-anything enable <id>`, `npm run perf:bench`, and `npm run perf:check`. Keep the port only if the end-to-end measurement shows a stable improvement outside the benchmark noise band.
6. Generate a report with `fast-anything report`.

Rollback: `fast-anything disable <id>`. Emergency global fallback: `FAST_ANYTHING_DISABLE=1 npm start`.

## Latency improvements already applied

- Specialist reviews for different roles are dispatched concurrently and applied in deterministic role order.
- Learning and memory summarization no longer block subsequent gameplay decision ticks. Their results are ignored after shutdown to avoid writing into a closed memory store.

No Rust port is bundled yet. This environment did not have the Fast Anything CLI, Rust/Cargo, project dependencies, or access to a live Minecraft test server. Creating a speculative native port without a real profile and replay corpus would violate the tool's core correctness/performance workflow.
