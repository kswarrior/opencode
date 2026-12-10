# Bedrock connection diagnostics (v1.6.3)

## Where the logs appear

The bot connects **from the computer running Node.js**. Read the terminal running `npm start` and the local file `logs/bot.log`. The Aternos server console is not a substitute for the bot's client-side log: a failed advertisement/UDP probe can fail before a player login reaches the server.

## Run the advertisement probe

```bash
npm run diagnose:bedrock
```

This uses `bedrock-protocol` ping discovery and does not log in as a player. It reports the discovered transport and advertised version when the server responds. If no response is received, first refresh the Aternos Connect page and copy the current Bedrock address and port; Aternos notes its address/port and DNS information can change when the server starts.

## Run the actual client

```bash
npm run build
npm start
```

Expected local log progression:

1. `Booting KS Minecraft AI Bot ...`
2. `Connecting to bedrock server ...`
3. `[Bedrock] Attempting connection ...`
4. `[Bedrock] Server responded to the Bedrock ping ...` (if advertisement discovery succeeds)
5. `Bedrock session joined`
6. `Bedrock player spawned`

The bot also logs `status`, `session`, `kick`, `close`, and client errors. A 60-second timeout includes the last connection stage, so it is clearer where the handshake stopped.

Set `BEDROCK_DEBUG=true` in `.env` for additional `minecraft-protocol` debug output. Turn it back off after troubleshooting because it is verbose. Never share `.env`, API keys, or authentication profile/cache folders.

## Interpreting outcomes

- No `Booting...` line: the app did not start, was launched from the wrong folder, or failed before the entry point.
- Boot line but no `Connecting...`: inspect startup/plugin/dashboard errors immediately before it.
- `Connecting...` but no `connect_allowed`: likely host/port/DNS, server availability, or transport discovery/network path.
- `connect_allowed` but no `session`/`join`: inspect login/authentication and server kick details.
- `join` but no `spawn`: the session handshake started but the server did not complete world spawn.
- `kick`: use the printed server kick reason to investigate whitelist, authentication, version, or server policy.
