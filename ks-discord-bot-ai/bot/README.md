# Multi-Provider Discord AI Chatbot

A TypeScript + Node.js + discord.js chatbot with a persistent panel in one dedicated Discord text channel. By default, each member can open multiple isolated private AI threads, named after the member and numbered. It uses any provider that exposes an OpenAI-compatible Chat Completions endpoint with Bearer API-key authentication (NVIDIA is the default), keeps conversation history in RAM only, selects skills on demand, and serializes AI generation across threads.

## Features

- A persistent embed card with a **Create Private AI Chat** button; no slash commands, prefixes, or mentions are required.
- Up to `MAX_THREADS_PER_USER` active private threads per member, named after the member (`Name`, `Name-1`, `Name-2`, ...), each with isolated RAM history and no cross-user context sharing.
- Each private chat opens with a `KS AI Chat` welcome card, quick topic suggestions, and **New Thread** / **Delete Chat** buttons.
- One serialized generation worker (`AI_CONCURRENCY=1`) with a short configurable ingestion window, event deduplication, backpressure notices, and chronological batch ordering.
- Startup recovery from recent messages in each active bot-owned private thread; recovered messages are context only and are never re-answered.
- RAM-only per-thread history with a strict message-count FIFO cap. Every successfully delivered assistant chunk is added only after Discord confirms it was sent.
- Separate model-context and history-token budgets, per-message excerpts, a recency-first selection pass, and reserved output/safety tokens.
- Editable `config/system-prompt.md`, reloaded when its file timestamp changes.
- On-demand Markdown skills from `skills/manifest.json`, lightweight keyword matching, RAM file cache, path containment checks, and no model call for classification.
- OpenAI-compatible provider streaming and non-streaming requests, bounded retry handling, timeout support, and rate-limit backoff.
- Reply reference IDs and best-effort referenced-message fetching.
- Safe attachment metadata handling. Files are not downloaded or executed. Optional image URL input is limited to Discord CDN image attachments and requires explicit opt-in.
- Long responses are split into Discord-sized chunks. Mass mentions are disabled on bot sends.
- Built-in monochrome monitoring dashboard and JSON status API served on the same HTTP port as the health check.

## Requirements

- Node.js 20.11 or newer.
- A Discord application/bot with access to the target server and channel.
- An API key, model ID, and base URL from an OpenAI-compatible provider.

## Setup

1. Copy `.env.example` to `.env`.
2. Fill in `DISCORD_BOT_TOKEN`, `DISCORD_CHANNEL_ID`, `API_KEY`, `MODEL`, and `BASE_URL`.
3. Set `MODEL_CONTEXT_TOKENS` to the verified context capacity for the exact selected model at your chosen provider. Do not leave the example value unchanged unless it is correct for your model.
4. To switch providers, replace `API_KEY`, `MODEL`, and `BASE_URL` with that provider's credentials, model ID, and OpenAI-compatible API root. The app appends `/chat/completions` automatically.
5. In the Discord Developer Portal, enable the **Message Content Intent** for the bot. Invite it with the permissions listed below.
6. For the recommended `private_threads` mode, make the configured channel a panel channel: members should be able to view it and click the button, but you can deny ordinary `Send Messages` there. Keep **Send Messages in Threads** enabled for members who should chat.
7. Give the bot **View Channel**, **Read Message History**, **Send Messages**, **Create Private Threads**, **Manage Threads**, and **Send Messages in Threads** in the configured channel. `Manage Threads` lets the bot add the person who clicked the panel button and manage its private threads.
8. Give your admin/moderator roles **Manage Threads** in the configured channel. Discord allows members with this permission to view all private threads in that channel; other members see only threads they are added to. Keep `invitable=false` on bot-created threads so ordinary participants cannot invite other members.
9. Install dependencies and run:

```bash
npm install
npm run dev
```

For a production build:

```bash
npm run build
npm start
```

Run tests with `npm test` and type-check with `npm run typecheck`.

## Monitoring dashboard

The bot process also serves a web dashboard on `PORT` (default `10000`). It binds to `0.0.0.0` so Render and container platforms can route to it. The Dockerfile starts the Discord bot and the dashboard together; no separate service is required.

| Route | Purpose |
|---|---|
| `GET /` | Monochrome monitoring dashboard |
| `GET /api/status` | Live JSON snapshot used by the dashboard |
| `GET /ws` | Continuous WebSocket status stream (WSS behind HTTPS) |
| `GET /health` | Health check JSON with bot readiness |
| `GET /healthz` | Alias of `/health` |

The dashboard shows real process data and counters collected while the bot runs: Discord readiness, gateway ping, guild count, uptime, active RAM conversations, queue depth and counters, AI request success/latency, provider-reported token usage, in-memory logs, process memory, host resources, and non-secret configuration. API keys and Discord tokens are never returned by the API or rendered in the UI.

The browser keeps a persistent WebSocket connection to `/ws` instead of relying only on polling. The dashboard pushes a fresh status snapshot every two seconds, sends protocol heartbeats, and the browser reconnects automatically with backoff if the connection drops. While disconnected, it falls back to periodic HTTP status requests. By default the socket targets the origin that served the dashboard (`ws://` on HTTP, `wss://` behind HTTPS), so every deployment connects to itself: Render, a custom domain, Docker, or `localhost`. Set `PUBLIC_WSS_ORIGIN` (for example `wss://my-bot.onrender.com`) to make the dashboard connect to a different public origin, or append `?ws=wss://host/ws` to override it for one page load.

Set `PASSCODE` to require a passcode before the dashboard or live stream can be used. The UI then shows a passcode screen, verifies the entry against `/api/auth`, and keeps only the short-lived session token in `sessionStorage`; the passcode itself is never stored in the browser. `/api/status` and `/ws` reject unauthenticated requests, sessions expire after 24 hours, and repeated failures are rate-limited per client address. `/health` and `/healthz` stay open for platform health checks, while the dashboard HTML itself contains no runtime data. Leave `PASSCODE` empty to keep the dashboard open.

The dashboard has a dark black, white, and gray visual system, small corner radii, inline SVG icons, an always-open sidebar on desktop, and a three-line menu button with an off-canvas sidebar on phone-sized screens. Dashboard files live in `public/` and are copied into the image by the Dockerfile.

To run the container:

```bash
docker build -t discord-ai-bot .
docker run --env-file .env -p 10000:10000 discord-ai-bot
```

Set the health check path on Render to `/health`. Queue and AI counters, token totals, and the log buffer reset when the process restarts.


## Environment variables

| Variable | Default | Purpose |
|---|---:|---|
| `DISCORD_BOT_TOKEN` | required | Discord bot credential |
| `DISCORD_CHANNEL_ID` | required | The text channel where the AI panel is posted, or the shared-chat channel in legacy mode |
| `AI_CHAT_MODE` | `private_threads` | `private_threads` posts one persistent panel and creates separate private threads; `channel` enables the legacy shared-channel chat |
| `API_KEY` | required | Provider API key, sent as `Authorization: Bearer ...` |
| `MODEL` | required | Exact model ID recognized by the selected provider |
| `BASE_URL` | `https://integrate.api.nvidia.com/v1` | Base URL of the provider's OpenAI-compatible API. The app appends `/chat/completions`; do not include that path yourself. `API_BASE_URL` and legacy `NVIDIA_BASE_URL` are also accepted. |
| `API_STREAM` | `false` | Collect streamed SSE deltas before sending Discord output |
| `API_VISION_ENABLED` | `false` | Pass Discord CDN image attachments as `image_url` parts; enable only for a vision-capable model |
| `API_TEMPERATURE` | `0.3` | Sampling temperature |
| `API_BASE_URL` | unset | Alias accepted for `BASE_URL` (used only when `BASE_URL` is empty) |
| `NVIDIA_API_KEY`, `NVIDIA_MODEL`, `NVIDIA_BASE_URL` | unset | Legacy aliases accepted when the corresponding generic variable is empty |
| `NVIDIA_STREAM`, `NVIDIA_VISION_ENABLED`, `NVIDIA_TEMPERATURE` | unset | Legacy aliases for the corresponding `API_*` options |
| `MODEL_CONTEXT_TOKENS` | required | Verified model context capacity, including input + reserved output |
| `MAX_CONTEXT_MESSAGES` | `50` | Maximum original RAM history entries per private thread (or shared channel in legacy mode) |
| `MAX_HISTORY_TOKENS` | `6000` | Upper bound for selected history text |
| `MAX_SINGLE_MESSAGE_TOKENS` | `1200` | Maximum estimated tokens for one included message/excerpt |
| `MAX_OUTPUT_TOKENS` | `1024` | Reserved completion tokens |
| `REQUEST_OVERHEAD_TOKENS` | `256` | Request framing/role overhead reservation |
| `CONTEXT_SAFETY_MARGIN_TOKENS` | `512` | Extra buffer below the model context limit |
| `TOKEN_ESTIMATOR_MULTIPLIER` | `1.35` | Conservative factor applied by the fallback estimator |
| `TOKENIZER_MODULE` | unset | Optional local module exporting `createTokenCounter(modelId)` for exact model-compatible token counting |
| `VISION_IMAGE_TOKEN_RESERVATION` | `512` | Per-image token reserve when vision input is enabled |
| `MAX_PENDING_MESSAGES` | `100` | Maximum staged + waiting queue items (active generation is separate) |
| `MAX_THREADS_PER_USER` | `5` | Maximum active private AI chats per member; archive or delete one before creating another |
| `MAX_ACTIVE_SKILLS` | `3` | Maximum selected skill files per request |
| `AI_CONCURRENCY` | `1` | Currently intentionally restricted to one |
| `MESSAGE_INGEST_WINDOW_MS` | `150` | Batch window for sorting nearly simultaneous message events |
| `REQUEST_TIMEOUT_MS` | `60000` | Provider request timeout |
| `MAX_API_RETRIES` | `2` | Additional attempts for retryable failures |
| `SYSTEM_PROMPT_PATH` | `config/system-prompt.md` | System prompt file |
| `SKILLS_DIR` | `skills` | Skill directory |
| `SKILLS_MANIFEST` | `skills/manifest.json` | Skill manifest path |
| `PORT` | `10000` | HTTP port for the dashboard and health endpoints (Render sets this automatically) |
| `LOG_LEVEL` | `info` | Console and dashboard log level: `debug`, `info`, `warn`, or `error` |
| `PASSCODE` | unset | Optional passcode required to open the dashboard and access `/api/status` and `/ws`; empty keeps the dashboard open |
| `PUBLIC_WSS_ORIGIN` | unset | Optional public origin for dashboard WebSocket/API calls, e.g. `wss://my-bot.onrender.com`; empty connects to the origin that served the page |

All numeric settings are validated during startup. The supplied defaults are starting points; tune them against the selected model and your expected traffic.

## Context budget behavior

The provider-neutral client sends requests to `${BASE_URL}/chat/completions`. Choose a provider that supports the OpenAI-compatible Chat Completions schema, Bearer API-key authentication, and (when enabled) Server-Sent Events streaming. A provider with a different API protocol or required authentication scheme needs a small provider adapter; changing `BASE_URL` alone cannot make incompatible APIs interchangeable.

The history allowance is calculated for every request:

```text
availableByModel = MODEL_CONTEXT_TOKENS
                 - systemPromptTokens
                 - selectedSkillTokens
                 - REQUEST_OVERHEAD_TOKENS
                 - MAX_OUTPUT_TOKENS
                 - CONTEXT_SAFETY_MARGIN_TOKENS

effectiveHistoryBudget = min(MAX_HISTORY_TOKENS, availableByModel)
```

The current triggering message is always represented. If it is too large, the context builder preserves its beginning and ending with an explicit omission marker. Older entries are considered newest-first, then the selected entries are restored to chronological order. The context builder never edits the originals in RAM.

### Tokenizer accuracy

The project includes a conservative, safety-adjusted fallback estimator because context limits are model-specific and should not be guessed across model IDs. It is not an exact tokenizer for every model. For strict model-token accounting, provide `TOKENIZER_MODULE` pointing to a local ES module that exports `createTokenCounter(modelId)` and returns `{ count(text): number }` using the exact selected model tokenizer. Keep the safety margin enabled even with an exact tokenizer. If no compatible tokenizer is available, use a generous safety margin and a verified context limit; do not treat the fallback estimate as a mathematical guarantee for every possible tokenizer.

`MODEL_CONTEXT_TOKENS` is explicit because model context capacity is model-specific. The app does not pretend it can infer that number from an arbitrary model ID.

## RAM history and FIFO behavior

- Accepted member messages are stored once by Discord message ID.
- Successfully delivered bot message chunks are stored once, after send confirmation.
- On each new append, if the configured count is exceeded, exactly one oldest entry is removed.
- The original entry is never truncated to fit an AI request.
- The in-memory list is lost on process restart; startup recovery rebuilds it from the recent messages in active bot-owned private threads. If an archived thread becomes active again, its history is loaded from Discord before processing the new message.
- The app does not write messages, prompts, skills cache, or chat state to a database or local history file. Discord itself still retains the actual thread messages as normal server messages; those messages are the source used for recovery. The system prompt and skills are static project configuration, not conversation storage.

Queue-full/startup-overload messages receive an explicit notice and are not silently accepted. Members should resend after capacity is available.

## Skills

Add a Markdown file under `skills/`, then add an entry to `skills/manifest.json`:

```json
{
  "name": "design",
  "description": "Help with UI and product design.",
  "keywords": ["design", "ui", "ux", "layout", "css"],
  "file": "design.md"
}
```

Only skills with keyword matches are read. Skill paths must remain inside `SKILLS_DIR`; invalid/missing files are skipped without crashing a request. Skills are subordinate to the system prompt and cannot change its instruction hierarchy.

## Images and attachments

Attachments are never downloaded or executed. By default the model receives attachment filename/type/size metadata only. To enable actual image input, set `API_VISION_ENABLED=true` **only when the selected provider's documentation explicitly supports image content parts**. Only `https://cdn.discordapp.com` and `https://media.discordapp.net` image attachment URLs are forwarded; arbitrary links and non-image files are not fetched. A configurable `VISION_IMAGE_TOKEN_RESERVATION` is deducted for each included image. Vision support varies by model, and the reservation should be set conservatively for that model.

## Operational notes

- Discord's Message Content Intent must be enabled both in the Developer Portal and in the code (it is requested here).
- In `private_threads` mode, the configured guild text channel contains one persistent panel; the bot only responds to eligible messages in private threads it created beneath that channel. It does not answer ordinary messages posted in the panel channel.
- Each button click creates a new private thread with its own RAM-only history and context window, up to `MAX_THREADS_PER_USER` active threads per member. Threads are named from the member's display name and then numbered (`Name`, `Name-1`, `Name-2`, ...); free suffixes are reused after a thread is archived or deleted. Conversations from different members are never mixed. The thread auto-archives after one day of inactivity. A new message reactivates it, and the bot reloads its recent Discord messages into RAM before answering.
- The welcome card offers **New Thread** to open another chat for the same member, subject to the active-thread limit, and **Delete Chat** to remove the current private thread.
- The button creates a private thread with `invitable=false`, adds only the requesting member, and leaves moderators with `Manage Threads` access according to Discord's native permissions. The panel message is found and updated on restart rather than duplicated.
- Private-thread privacy is enforced by Discord: only invited members and moderators with `Manage Threads` can view the thread. The bot cannot hide a thread from server administrators who have permission to manage threads or administrator access.
- In `channel` mode, the legacy shared-channel behavior remains available.
- `MAX_PENDING_MESSAGES` provides bounded memory use. When full, new messages receive an explicit rejection notice rather than silently disappearing.
- `API_STREAM=true` streams from the selected provider to the bot process, then sends completed text as Discord chunks. It does not live-edit a Discord message token-by-token.
- The API key is never included in logs. Avoid adding user message bodies to logs.
- Do not commit `.env`; it is ignored by `.gitignore`.

## Project layout

```text
bot/
├── src/
│   ├── index.ts
│   ├── discord/       # client, shared-channel handler, private-thread panel, history, queue
│   ├── ai/            # provider API client, response delivery, context builder
│   ├── monitoring/    # metrics store, dashboard API, health endpoints
│   ├── memory/        # RAM-only history manager
│   ├── skills/        # manifest-driven skill loading
│   ├── config/        # validated environment settings
│   └── utils/         # logger, tokenizer, message formatter
├── public/index.html  # monitoring dashboard UI
├── config/system-prompt.md
├── skills/manifest.json
├── skills/example-skill.md
├── tests/
├── .env.example
├── .gitignore
├── package.json
└── tsconfig.json
```

## References

- [OpenAI-compatible Chat Completions request format](https://platform.openai.com/docs/api-reference/chat)
- [NVIDIA NIM LLM API reference](https://docs.api.nvidia.com/nim/reference/llm-apis)
- [discord.js message intents guide](https://discordjs.guide/legacy/popular-topics/intents)
