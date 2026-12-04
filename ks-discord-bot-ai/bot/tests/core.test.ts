import test from "node:test";
import assert from "node:assert/strict";
import { mkdtemp, mkdir, writeFile, rm } from "node:fs/promises";
import { tmpdir } from "node:os";
import path from "node:path";
import { MemoryManager, type ConversationEntry } from "../src/memory/manager.js";
import { loadSettings, type Settings } from "../src/config/settings.js";
import { ContextBuilder, SystemPromptLoader, formatEntry } from "../src/ai/contextBuilder.js";
import { truncateToTokenBudget, type TokenCounter } from "../src/utils/tokenizer.js";
import { SerializedQueue } from "../src/discord/queue.js";
import { splitDiscordMessage, stripContextMetadata } from "../src/ai/response.js";
import { SkillLoader } from "../src/skills/loader.js";
import { OpenAICompatibleClient } from "../src/ai/provider.js";
import { chooseThreadName, findThreadOwnerId, isThreadNameForUser, makeThreadName } from "../src/discord/threadPanel.js";
import { startMonitoringServer } from "../src/monitoring/server.js";
import type { Client } from "discord.js";
import { WebSocket } from "ws";

const charCounter: TokenCounter = { count: (text) => [...text].length };

function makeEntry(id: string, content: string, timestamp: number, role: "user" | "assistant" = "user"): ConversationEntry {
  return {
    id,
    role,
    content,
    authorId: role === "user" ? `member-${id}` : "bot-id",
    authorName: role === "user" ? `Member ${id}` : "Assistant",
    timestamp,
    source: role === "user" ? "member" : "bot",
  };
}

function makeSettings(overrides: Partial<Settings> = {}): Settings {
  return {
    discordToken: "not-a-real-token",
    discordChannelId: "channel-id",
    aiChatMode: "private_threads",
    apiKey: "not-a-real-key",
    model: "test/model",
    baseUrl: "https://example.invalid/v1",
    apiStream: false,
    apiVisionEnabled: false,
    apiTemperature: 0.3,
    modelContextTokens: 3000,
    maxContextMessages: 50,
    maxHistoryTokens: 1000,
    maxSingleMessageTokens: 250,
    maxOutputTokens: 256,
    requestOverheadTokens: 32,
    contextSafetyMarginTokens: 64,
    tokenEstimatorMultiplier: 1.35,
    tokenizerModule: undefined,
    visionImageTokenReservation: 512,
    maxPendingMessages: 100,
    maxThreadsPerUser: 5,
    maxActiveSkills: 3,
    aiConcurrency: 1,
    messageIngestWindowMs: 0,
    requestTimeoutMs: 5000,
    maxApiRetries: 1,
    systemPromptPath: "",
    skillsDir: "",
    skillsManifest: "",
    ...overrides,
  };
}

async function withPrompt<T>(fn: (promptPath: string) => Promise<T>): Promise<T> {
  const directory = await mkdtemp(path.join(tmpdir(), "discord-ai-bot-test-"));
  const promptPath = path.join(directory, "system-prompt.md");
  await writeFile(promptPath, "Test system prompt. Do not expose secrets.", "utf8");
  try {
    return await fn(promptPath);
  } finally {
    await rm(directory, { recursive: true, force: true });
  }
}

test("generic provider environment variables are loaded and BASE_URL is normalized", () => {
  const keys = [
    "DISCORD_BOT_TOKEN", "DISCORD_CHANNEL_ID", "AI_CHAT_MODE", "API_KEY", "MODEL", "BASE_URL",
    "API_BASE_URL", "NVIDIA_API_KEY", "NVIDIA_MODEL", "NVIDIA_BASE_URL",
    "MODEL_CONTEXT_TOKENS", "MAX_OUTPUT_TOKENS", "REQUEST_OVERHEAD_TOKENS",
    "CONTEXT_SAFETY_MARGIN_TOKENS", "MAX_THREADS_PER_USER",
  ];
  const previous = new Map(keys.map((key) => [key, process.env[key]]));
  try {
    process.env.DISCORD_BOT_TOKEN = "discord-test-token";
    process.env.DISCORD_CHANNEL_ID = "channel-test-id";
    process.env.AI_CHAT_MODE = "private_threads";
    process.env.API_KEY = "generic-provider-key";
    process.env.MODEL = "provider/model-a";
    process.env.BASE_URL = "https://api.provider.example/v1///";
    process.env.MODEL_CONTEXT_TOKENS = "8192";
    process.env.MAX_OUTPUT_TOKENS = "1024";
    process.env.REQUEST_OVERHEAD_TOKENS = "256";
    process.env.CONTEXT_SAFETY_MARGIN_TOKENS = "512";
    delete process.env.MAX_THREADS_PER_USER;

    const settings = loadSettings();
    assert.equal(settings.apiKey, "generic-provider-key");
    assert.equal(settings.model, "provider/model-a");
    assert.equal(settings.baseUrl, "https://api.provider.example/v1");
    assert.equal(settings.maxThreadsPerUser, 5);
    process.env.MAX_THREADS_PER_USER = "8";
    assert.equal(loadSettings().maxThreadsPerUser, 8);
  } finally {
    for (const [key, value] of previous) {
      if (value === undefined) delete process.env[key];
      else process.env[key] = value;
    }
  }
});

test("RAM history removes exactly one oldest entry per append beyond the FIFO cap", () => {
  const memory = new MemoryManager(3);
  memory.append(makeEntry("1", "one", 1));
  memory.append(makeEntry("2", "two", 2));
  memory.append(makeEntry("3", "three", 3));
  memory.append(makeEntry("4", "four", 4));
  assert.deepEqual(memory.snapshot().map((entry) => entry.id), ["2", "3", "4"]);
  assert.equal(memory.append(makeEntry("4", "duplicate", 4)), false);
  assert.deepEqual(memory.snapshot().map((entry) => entry.id), ["2", "3", "4"]);
});

test("recovered history is deduplicated, sorted, and capped", () => {
  const memory = new MemoryManager(3);
  memory.loadRecovered([
    makeEntry("3", "three", 3),
    makeEntry("1", "one", 1),
    makeEntry("2", "two", 2),
    makeEntry("2", "duplicate two", 2),
    makeEntry("4", "four", 4),
  ]);
  assert.deepEqual(memory.snapshot().map((entry) => entry.id), ["2", "3", "4"]);
});

test("token truncation preserves the start, end, and an omission marker", () => {
  const value = `BEGIN-${"x".repeat(500)}-LATEST-END`;
  const result = truncateToTokenBudget(value, 100, charCounter);
  assert.equal(result.truncated, true);
  assert.ok(result.text.startsWith("BEGIN-"));
  assert.ok(result.text.endsWith("-LATEST-END"));
  assert.match(result.text, /omitted due to message token limit/u);
  assert.ok(result.estimatedTokens <= 100);
});

test("context builder retains the trigger and keeps the complete estimated request within budget", async () => {
  await withPrompt(async (promptPath) => {
    const settings = makeSettings({ maxHistoryTokens: 600, maxSingleMessageTokens: 150, modelContextTokens: 1300, maxOutputTokens: 200 });
    const memory = Array.from({ length: 12 }, (_, index) => makeEntry(String(index + 1), `short message ${index + 1}`, index + 1));
    const current = makeEntry("99", `START-${"very long text ".repeat(100)}-LATEST-TRIGGER`, 99);
    memory.push(current);
    const builder = new ContextBuilder(settings, charCounter, new SystemPromptLoader(promptPath));
    const result = await builder.build(memory, current, []);
    const userContents = result.messages.filter((message) => message.role === "user").map((message) =>
      typeof message.content === "string" ? message.content : message.content.map((part) => part.type === "text" ? part.text : "[image]").join(" "));
    assert.ok(userContents.some((content) => content.includes("LATEST-TRIGGER")), "current message ending must be present");
    assert.ok(userContents.some((content) => content.includes("Current message incomplete")), "truncation must be explicit");
    assert.ok(result.estimatedInputTokens + settings.maxOutputTokens + settings.contextSafetyMarginTokens <= settings.modelContextTokens);
    assert.ok(result.effectiveHistoryBudget <= settings.maxHistoryTokens);
  });
});

test("context builder does not let one huge older message crowd out the latest trigger", async () => {
  await withPrompt(async (promptPath) => {
    const settings = makeSettings({ maxHistoryTokens: 500, maxSingleMessageTokens: 100, modelContextTokens: 1200, maxOutputTokens: 200 });
    const old = makeEntry("1", "OLD-BEGIN-" + "old ".repeat(1000) + "-OLD-END", 1);
    const recent = makeEntry("2", "RECENT-IMPORTANT-MESSAGE", 2);
    const current = makeEntry("3", "LATEST-MUST-REMAIN", 3);
    const builder = new ContextBuilder(settings, charCounter, new SystemPromptLoader(promptPath));
    const result = await builder.build([old, recent, current], current, []);
    const userContents = result.messages.filter((message) => message.role === "user").map((message) => String(message.content));
    assert.ok(userContents.some((content) => content.includes("LATEST-MUST-REMAIN")));
    assert.ok(userContents.some((content) => content.includes("RECENT-IMPORTANT-MESSAGE")));
    assert.ok(!userContents.some((content) => content.includes("OLD-BEGIN-")), "oversized stale content should not dominate the request");
  });
});

test("context excludes later member messages from an earlier trigger", async () => {
  await withPrompt(async (promptPath) => {
    const settings = makeSettings();
    const earlier = makeEntry("10", "EARLIER-MESSAGE", 10);
    const later = makeEntry("11", "FUTURE-MESSAGE", 11);
    const laterAssistant = makeEntry("12", "FUTURE-ASSISTANT-RESPONSE", 12, "assistant");
    const builder = new ContextBuilder(settings, charCounter, new SystemPromptLoader(promptPath));
    const result = await builder.build([earlier, later, laterAssistant], earlier, []);
    const serialized = JSON.stringify(result.messages);
    assert.ok(serialized.includes("EARLIER-MESSAGE"));
    assert.ok(!serialized.includes("FUTURE-MESSAGE"));
    assert.ok(!serialized.includes("FUTURE-ASSISTANT-RESPONSE"));
    assert.equal(result.messages.at(-1)?.role, "user", "the current trigger must be the final model message");
  });
});

test("assistant history is formatted without internal metadata labels", async () => {
  const member = { ...makeEntry("7", "hello", 7), replyToId: "6", replyToAuthor: "Assistant" };
  const assistant = { ...makeEntry("8", "hi there", 8, "assistant"), replyToId: "7", replyToAuthor: "Member 7" };
  const memberText = formatEntry(member);
  assert.match(memberText, /^\[Member 7 \(member member-7\) \| message ID 7\]/u);
  assert.match(memberText, /\[Replying to Assistant; message ID 6\]/u);
  assert.equal(formatEntry(assistant), "hi there");

  await withPrompt(async (promptPath) => {
    const settings = makeSettings();
    const current = makeEntry("9", "how are you", 9);
    const builder = new ContextBuilder(settings, charCounter, new SystemPromptLoader(promptPath));
    const result = await builder.build([member, assistant, current], current, []);
    const serialized = JSON.stringify(result.messages);
    assert.equal(serialized.includes("Assistant | message ID"), false);
    assert.equal(serialized.includes("Replying to an unavailable member"), false);
    assert.ok(serialized.includes("hi there"));
  });
});

test("leading context metadata is stripped from model output", () => {
  const echoed = "[Assistant | message ID 1578094082193424384]\n[Replying to an unavailable member; message ID 1578094071657013381]\n\nMy name is KS AI.";
  assert.equal(stripContextMetadata(echoed), "My name is KS AI.");
  assert.equal(stripContextMetadata("[KS Warrior (member 123) | message ID 456]\nHello there."), "Hello there.");
  assert.equal(stripContextMetadata("[Referenced message by Member 1; ID 42]\nThe answer is 42."), "The answer is 42.");
  assert.equal(stripContextMetadata("[Assistant | message ID 1]\n"), "");
  assert.equal(stripContextMetadata("Just a normal answer."), "Just a normal answer.");
  const inline = "First line.\n[Assistant | message ID 1]\nSecond line.";
  assert.equal(stripContextMetadata(inline), inline);
});

test("queue orders near-simultaneous events by timestamp and deduplicates IDs", async () => {
  const processed: string[] = [];
  const accepted: string[] = [];
  const queue = new SerializedQueue<{ id: string; timestamp: number }>(
    10,
    10,
    async (item) => { processed.push(item.id); },
    (item) => { accepted.push(item.id); },
    (item) => item.id,
    (item) => item.timestamp,
  );
  assert.equal(queue.enqueue({ id: "200", timestamp: 20 }), "accepted");
  assert.equal(queue.enqueue({ id: "100", timestamp: 10 }), "accepted");
  assert.equal(queue.enqueue({ id: "100", timestamp: 10 }), "duplicate");
  await queue.waitForIdle();
  assert.deepEqual(accepted, ["100", "200"]);
  assert.deepEqual(processed, ["100", "200"]);
});

test("messages arriving during generation are retained and do not mutate the active snapshot", async () => {
  const memory: string[] = [];
  const snapshots: string[][] = [];
  let startedResolve: (() => void) | undefined;
  let finishResolve: (() => void) | undefined;
  const started = new Promise<void>((resolve) => { startedResolve = resolve; });
  const blocker = new Promise<void>((resolve) => { finishResolve = resolve; });
  const queue = new SerializedQueue<{ id: string; timestamp: number }>(
    5,
    0,
    async (item) => {
      snapshots.push([...memory]);
      if (item.id === "first") {
        startedResolve?.();
        await blocker;
      }
    },
    (item) => { memory.push(item.id); },
    (item) => item.id,
    (item) => item.timestamp,
  );
  queue.enqueue({ id: "first", timestamp: 1 });
  await started;
  queue.enqueue({ id: "second", timestamp: 2 });
  assert.deepEqual(snapshots[0], ["first"]);
  finishResolve?.();
  await queue.waitForIdle();
  assert.deepEqual(snapshots, [["first"], ["first", "second"]]);
  assert.deepEqual(memory, ["first", "second"]);
});

test("queue capacity is bounded and reports full instead of silently accepting another item", async () => {
  const queue = new SerializedQueue<{ id: string; timestamp: number }>(
    1, 1000, async () => undefined, () => undefined, (item) => item.id, (item) => item.timestamp,
  );
  assert.equal(queue.enqueue({ id: "1", timestamp: 1 }), "accepted");
  assert.equal(queue.enqueue({ id: "2", timestamp: 2 }), "full");
  queue.stop();
  await queue.waitForIdle();
});

test("long Discord responses are split below the configured chunk limit", () => {
  const input = `Intro\n\n\`\`\`ts\n${"const x = 1;\\n".repeat(500)}\`\`\`\nEnd`;
  const chunks = splitDiscordMessage(input, 1800);
  assert.ok(chunks.length > 1);
  assert.ok(chunks.every((chunk) => chunk.length <= 1800));
  assert.match(chunks[0] ?? "", /Intro/u);
  assert.match(chunks.at(-1) ?? "", /End/u);
});

test("Discord splitting never cuts a Unicode surrogate pair", () => {
  const input = "😀".repeat(3000);
  const chunks = splitDiscordMessage(input, 1800);
  assert.ok(chunks.every((chunk) => chunk.length <= 1800));
  assert.equal(chunks.join(""), input);
  assert.ok(chunks.every((chunk) => !/[\uD800-\uDBFF]$/u.test(chunk)));
});

test("missing or unsafe skills are skipped without crashing", async () => {
  const directory = await mkdtemp(path.join(tmpdir(), "discord-skill-test-"));
  const skillsDirectory = path.join(directory, "skills");
  await mkdir(skillsDirectory);
  await writeFile(path.join(skillsDirectory, "manifest.json"), JSON.stringify({ skills: [
    { name: "missing", description: "Missing file test", keywords: ["coding"], file: "missing.md" },
    { name: "escape", description: "Path traversal test", keywords: ["coding"], file: "../outside.md" },
  ] }), "utf8");
  try {
    const loader = new SkillLoader(skillsDirectory, path.join(skillsDirectory, "manifest.json"), 3);
    const loaded = await loader.loadForConversation([], "Help me with coding");
    assert.deepEqual(loaded, []);
  } finally {
    await rm(directory, { recursive: true, force: true });
  }
});

test("OpenAI-compatible provider client uses configured BASE_URL and retries a rate limit", async () => {
  const originalFetch = globalThis.fetch;
  let calls = 0;
  let requestUrl = "";
  let requestAuthorization = "";
  let requestModel = "";
  globalThis.fetch = async (input, init) => {
    calls += 1;
    requestUrl = String(input);
    requestAuthorization = new Headers(init?.headers).get("authorization") ?? "";
    const requestBody = JSON.parse(String(init?.body)) as { model?: string };
    requestModel = requestBody.model ?? "";
    if (calls === 1) return new Response("rate limited", { status: 429, headers: { "retry-after": "0" } });
    return new Response(JSON.stringify({ choices: [{ message: { content: "hello from provider" } }] }), {
      status: 200,
      headers: { "content-type": "application/json" },
    });
  };
  try {
    const client = new OpenAICompatibleClient(makeSettings({
      maxApiRetries: 1,
      baseUrl: "https://api.example-provider.com/openai/v1",
      apiKey: "provider-test-key",
      model: "provider/test-model",
    }));
    const result = await client.generate({
      messages: [{ role: "user", content: "hi" }],
      maxTokens: 100,
      temperature: 0.2,
      stream: false,
    });
    assert.equal(result.text, "hello from provider");
    assert.equal(calls, 2);
    assert.equal(requestUrl, "https://api.example-provider.com/openai/v1/chat/completions");
    assert.equal(requestAuthorization, "Bearer provider-test-key");
    assert.equal(requestModel, "provider/test-model");
  } finally {
    globalThis.fetch = originalFetch;
  }
});

test("RAM history stays chronological when gateway events arrive out of timestamp order", () => {
  const memory = new MemoryManager(5);
  memory.append(makeEntry("300", "third", 30));
  memory.append(makeEntry("100", "first", 10));
  memory.append(makeEntry("200", "second", 20));
  assert.deepEqual(memory.snapshot().map((entry) => entry.id), ["100", "200", "300"]);
});

test("assistant responses count toward the same RAM history limit", () => {
  const memory = new MemoryManager(2);
  memory.append(makeEntry("1", "member message", 1, "user"));
  memory.append(makeEntry("2", "assistant response", 2, "assistant"));
  memory.append(makeEntry("3", "next member message", 3, "user"));
  assert.deepEqual(memory.snapshot().map((entry) => entry.id), ["2", "3"]);
  assert.equal(memory.snapshot()[0]?.role, "assistant");
});

test("many short messages are selected while the token budget allows", async () => {
  await withPrompt(async (promptPath) => {
    const settings = makeSettings({ maxHistoryTokens: 1200, maxSingleMessageTokens: 160, modelContextTokens: 2500, maxOutputTokens: 200 });
    const entries = Array.from({ length: 8 }, (_, index) => makeEntry(String(index + 1), `compact-${index + 1}`, index + 1));
    const current = makeEntry("20", "current-short-message", 20);
    entries.push(current);
    const builder = new ContextBuilder(settings, charCounter, new SystemPromptLoader(promptPath));
    const result = await builder.build(entries, current, []);
    assert.ok(result.selectedHistoryEntries >= 7);
    assert.ok(result.estimatedInputTokens + settings.maxOutputTokens + settings.contextSafetyMarginTokens <= settings.modelContextTokens);
  });
});

test("vision image reservations are deducted from context and skipped when a message budget is too small", async () => {
  await withPrompt(async (promptPath) => {
    const settings = makeSettings({
      apiVisionEnabled: true,
      visionImageTokenReservation: 512,
      maxSingleMessageTokens: 300,
      maxHistoryTokens: 500,
      modelContextTokens: 1500,
      maxOutputTokens: 200,
    });
    const current = makeEntry("40", "Describe this", 40);
    current.imageUrls = ["https://cdn.discordapp.com/attachments/1/2/image.png"];
    const builder = new ContextBuilder(settings, charCounter, new SystemPromptLoader(promptPath));
    const result = await builder.build([current], current, []);
    assert.ok(result.messages[1]?.content && typeof result.messages[1].content === "string");
    assert.match(String(result.messages[1]?.content), /not visually processed/u);
  });
});

test("failed Discord delivery does not add a phantom assistant message to RAM", async () => {
  const memory = new MemoryManager(10);
  const current = makeEntry("50", "Will the bot store a failed reply?", 50);
  memory.append(current);
  const fakeTrigger = {
    channel: { sendTyping: async () => undefined },
    reply: async () => { throw new Error("Discord send failed"); },
  } as unknown as import("discord.js").Message;
  const fakeSkills = { loadForConversation: async () => [] } as unknown as SkillLoader;
  const fakeContext = {
    build: async () => ({ messages: [{ role: "system", content: "test" }], estimatedInputTokens: 1, effectiveHistoryBudget: 1, selectedHistoryEntries: 1, omittedHistoryEntries: 0 }),
  } as unknown as ContextBuilder;
  const fakeProvider = { generate: async () => ({ text: "This must not be stored if Discord rejects it." }) } as unknown as OpenAICompatibleClient;
  const service = new responseServiceClass(
    makeSettings(), memory, fakeSkills, fakeContext, fakeProvider, () => "bot-id",
  );
  await service.respond(fakeTrigger, current);
  assert.deepEqual(memory.snapshot().map((entry) => entry.id), ["50"]);
});

import { ResponseService as responseServiceClass } from "../src/ai/response.js";

test("Provider request timeout is surfaced and does not retry beyond the configured bound", async () => {
  const originalFetch = globalThis.fetch;
  let calls = 0;
  globalThis.fetch = async (_input, init) => {
    calls += 1;
    return await new Promise<Response>((_resolve, reject) => {
      const signal = init?.signal;
      signal?.addEventListener("abort", () => reject(new TypeError("aborted")), { once: true });
    });
  };
  try {
    const client = new OpenAICompatibleClient(makeSettings({ requestTimeoutMs: 20, maxApiRetries: 0 }));
    await assert.rejects(client.generate({
      messages: [{ role: "user", content: "timeout" }],
      maxTokens: 20,
      temperature: 0,
      stream: false,
    }), /timed out/u);
    assert.equal(calls, 1);
  } finally {
    globalThis.fetch = originalFetch;
  }
});

test("recovered history IDs are marked seen so delayed gateway replays do not trigger a second answer", async () => {
  const processed: string[] = [];
  const queue = new SerializedQueue<{ id: string; timestamp: number }>(
    10, 0, async (item) => { processed.push(item.id); }, () => undefined,
    (item) => item.id, (item) => item.timestamp,
  );
  queue.markPreviouslySeen(["recovered-1"]);
  assert.equal(queue.enqueue({ id: "recovered-1", timestamp: 1 }), "duplicate");
  await queue.waitForIdle();
  assert.deepEqual(processed, []);
});


test("private AI thread names use the member name with numbered suffixes", () => {
  assert.equal(makeThreadName("KS Warrior Pro"), "KS Warrior Pro");
  assert.equal(makeThreadName("KS Warrior Pro", 1), "KS Warrior Pro-1");
  assert.equal(makeThreadName("  Alice \n /  Bob  "), "Alice / Bob");
  assert.equal(makeThreadName("✨"), "✨");
  assert.ok(makeThreadName("x".repeat(200)).length <= 100);
  const longSuffixName = makeThreadName("x".repeat(200), 4);
  assert.ok(longSuffixName.length <= 100);
  assert.ok(longSuffixName.endsWith("-4"));
});

test("thread name selection respects the per-member limit and reuses free suffixes", () => {
  assert.equal(chooseThreadName("KS Warrior Pro", new Set(), 5), "KS Warrior Pro");
  assert.equal(chooseThreadName("KS Warrior Pro", new Set(["KS Warrior Pro"]), 5), "KS Warrior Pro-1");
  assert.equal(
    chooseThreadName(
      "KS Warrior Pro",
      new Set(["KS Warrior Pro", "KS Warrior Pro-1", "KS Warrior Pro-3"]),
      5,
    ),
    "KS Warrior Pro-2",
  );
  assert.equal(
    chooseThreadName(
      "KS Warrior Pro",
      new Set([
        "KS Warrior Pro",
        "KS Warrior Pro-1",
        "KS Warrior Pro-2",
        "KS Warrior Pro-3",
        "KS Warrior Pro-4",
      ]),
      5,
    ),
    undefined,
  );
  assert.equal(isThreadNameForUser("KS Warrior Pro", "KS Warrior Pro"), true);
  assert.equal(isThreadNameForUser("KS Warrior Pro-5", "KS Warrior Pro"), true);
  assert.equal(isThreadNameForUser("Someone Else", "KS Warrior Pro"), false);
});

test("thread ownership is recovered from the welcome message", () => {
  const legacyWelcome = makeEntry(
    "legacy-welcome",
    "Welcome <@123456789>! This is your private AI conversation. Send a message here whenever you're ready.",
    1,
    "assistant",
  );
  const cardWelcome = makeEntry(
    "card-welcome",
    "How can I assist you?\n\n[Embed 1] KS AI Chat | You are <@987654321>!\n\n> Ask about KS Warrior-related topics",
    2,
    "assistant",
  );
  assert.equal(findThreadOwnerId([legacyWelcome]), "123456789");
  assert.equal(findThreadOwnerId([cardWelcome]), "987654321");
  assert.equal(findThreadOwnerId([makeEntry("member", "Hello", 3)]), undefined);
});

test("response service builds context from the supplied private-thread memory", async () => {
  const sharedMemory = new MemoryManager(10);
  sharedMemory.append(makeEntry("shared-1", "Do not include this shared conversation", 1));
  const privateMemory = new MemoryManager(10);
  privateMemory.append(makeEntry("private-1", "This private conversation belongs to one member", 2));
  let capturedIds: string[] = [];
  const fakeTrigger = {
    channel: { sendTyping: async () => undefined },
    reply: async () => { throw new Error("Stop after context construction"); },
  } as unknown as import("discord.js").Message;
  const fakeSkills = { loadForConversation: async () => [] } as unknown as SkillLoader;
  const fakeContext = {
    build: async (history: readonly ConversationEntry[]) => {
      capturedIds = history.map((entry) => entry.id);
      return { messages: [{ role: "system", content: "test" }], estimatedInputTokens: 1, effectiveHistoryBudget: 1, selectedHistoryEntries: 1, omittedHistoryEntries: 0 };
    },
  } as unknown as ContextBuilder;
  const fakeProvider = { generate: async () => ({ text: "A test response" }) } as unknown as OpenAICompatibleClient;
  const service = new responseServiceClass(
    makeSettings(), sharedMemory, fakeSkills, fakeContext, fakeProvider, () => "bot-id",
  );
  await service.respond(fakeTrigger, privateMemory.snapshot()[0]!, privateMemory);
  assert.deepEqual(capturedIds, ["private-1"]);
  assert.deepEqual(sharedMemory.snapshot().map((entry) => entry.id), ["shared-1"]);
});

test("monitoring dashboard serves live status without exposing secrets", async () => {
  const previousPasscode = process.env.PASSCODE;
  const previousPublicWssOrigin = process.env.PUBLIC_WSS_ORIGIN;
  delete process.env.PASSCODE;
  delete process.env.PUBLIC_WSS_ORIGIN;
  const settings = makeSettings();
  const fakeClient = {
    isReady: () => true,
    user: { tag: "test-bot#0001", id: "bot-id" },
    ws: { ping: 41 },
    guilds: { cache: new Map([["guild-1", {}]]) },
  } as unknown as Client;
  const monitoring = await startMonitoringServer({ client: fakeClient, settings, port: 0 });
  try {
    const baseUrl = `http://127.0.0.1:${monitoring.port}`;

    const statusResponse = await fetch(`${baseUrl}/api/status`);
    assert.equal(statusResponse.status, 200);
    const payload = await statusResponse.text();
    assert.equal(payload.includes(settings.discordToken), false);
    assert.equal(payload.includes(settings.apiKey), false);
    const status = JSON.parse(payload) as {
      discord: { ready: boolean; ping: number };
      config: { model: string };
    };
    assert.equal(status.discord.ready, true);
    assert.equal(status.discord.ping, 41);
    assert.equal(status.config.model, settings.model);

    const dashboard = await fetch(`${baseUrl}/`);
    assert.equal(dashboard.status, 200);
    const dashboardHtml = await dashboard.text();
    assert.match(dashboardHtml, /KS AI Bot/u);
    assert.equal(dashboardHtml.includes("discord-ai-bot-7lmw.onrender.com"), false);
    assert.match(dashboardHtml, /window\.location\.host/u);
    const contentSecurityPolicy = dashboard.headers.get("content-security-policy") ?? "";
    assert.match(contentSecurityPolicy, /connect-src 'self' ws: wss:/u);
    assert.equal(contentSecurityPolicy.includes("discord-ai-bot-7lmw.onrender.com"), false);

    const health = await fetch(`${baseUrl}/health`);
    assert.equal(health.status, 200);
    const healthBody = await health.json() as { status: string; ready: boolean; timestamp: number };
    assert.equal(healthBody.status, "ok");
    assert.equal(healthBody.ready, true);
    assert.equal(typeof healthBody.timestamp, "number");

    const websocket = new WebSocket(`ws://127.0.0.1:${monitoring.port}/ws`);
    try {
      const firstMessage = await new Promise<string>((resolve, reject) => {
        websocket.once("message", (data) => resolve(data.toString()));
        websocket.once("error", reject);
      });
      const streamed = JSON.parse(firstMessage) as { discord: { ready: boolean }; config: { model: string } };
      assert.equal(streamed.discord.ready, true);
      assert.equal(streamed.config.model, settings.model);
    } finally {
      websocket.close();
    }
  } finally {
    await monitoring.close();
    if (previousPasscode === undefined) delete process.env.PASSCODE;
    else process.env.PASSCODE = previousPasscode;
    if (previousPublicWssOrigin === undefined) delete process.env.PUBLIC_WSS_ORIGIN;
    else process.env.PUBLIC_WSS_ORIGIN = previousPublicWssOrigin;
  }
});

test("monitoring dashboard injects PUBLIC_WSS_ORIGIN", async () => {
  const previousPublicWssOrigin = process.env.PUBLIC_WSS_ORIGIN;
  process.env.PUBLIC_WSS_ORIGIN = "https://bot.example.com/";
  const settings = makeSettings();
  const fakeClient = {
    isReady: () => true,
    user: { tag: "test-bot#0001", id: "bot-id" },
    ws: { ping: 41 },
    guilds: { cache: new Map([["guild-1", {}]]) },
  } as unknown as Client;
  const monitoring = await startMonitoringServer({ client: fakeClient, settings, port: 0 });
  try {
    const response = await fetch(`http://127.0.0.1:${monitoring.port}/`);
    assert.equal(response.status, 200);
    const html = await response.text();
    assert.match(html, /window\.__PUBLIC_WSS_ORIGIN__ = "wss:\/\/bot\.example\.com";/u);
    const contentSecurityPolicy = response.headers.get("content-security-policy") ?? "";
    assert.match(contentSecurityPolicy, /wss:\/\/bot\.example\.com/u);
    assert.match(contentSecurityPolicy, /https:\/\/bot\.example\.com/u);
  } finally {
    await monitoring.close();
    if (previousPublicWssOrigin === undefined) delete process.env.PUBLIC_WSS_ORIGIN;
    else process.env.PUBLIC_WSS_ORIGIN = previousPublicWssOrigin;
  }
});

test("monitoring dashboard requires the configured passcode", async () => {
  const previousPasscode = process.env.PASSCODE;
  const passcode = "dashboard-test-passcode";
  process.env.PASSCODE = passcode;
  const settings = makeSettings();
  const fakeClient = {
    isReady: () => true,
    user: { tag: "test-bot#0001", id: "bot-id" },
    ws: { ping: 41 },
    guilds: { cache: new Map([["guild-1", {}]]) },
  } as unknown as Client;
  const monitoring = await startMonitoringServer({ client: fakeClient, settings, port: 0 });
  try {
    const baseUrl = `http://127.0.0.1:${monitoring.port}`;
    const websocketUrl = `ws://127.0.0.1:${monitoring.port}/ws`;

    const authInfo = await fetch(`${baseUrl}/api/auth`);
    assert.equal(authInfo.status, 200);
    assert.deepEqual(await authInfo.json(), { required: true });

    const unauthorizedStatus = await fetch(`${baseUrl}/api/status`);
    assert.equal(unauthorizedStatus.status, 401);

    const unauthorizedSocket = new WebSocket(websocketUrl);
    await new Promise<void>((resolve, reject) => {
      const timer = setTimeout(() => {
        unauthorizedSocket.terminate();
        reject(new Error("unauthenticated WebSocket did not fail"));
      }, 5000);
      unauthorizedSocket.once("error", (error) => {
        clearTimeout(timer);
        assert.match(error.message, /401/u);
        resolve();
      });
      unauthorizedSocket.once("open", () => {
        clearTimeout(timer);
        unauthorizedSocket.close();
        reject(new Error("unauthenticated WebSocket connected"));
      });
    });

    const failedLogin = await fetch(`${baseUrl}/api/auth`, {
      method: "POST",
      headers: { "Content-Type": "application/json" },
      body: JSON.stringify({ passcode: "wrong-passcode" }),
    });
    assert.equal(failedLogin.status, 401);

    const login = await fetch(`${baseUrl}/api/auth`, {
      method: "POST",
      headers: { "Content-Type": "application/json" },
      body: JSON.stringify({ passcode }),
    });
    assert.equal(login.status, 200);
    assert.match(login.headers.get("set-cookie") ?? "", /ks_dashboard_session=/u);
    const session = await login.json() as { token: string; expiresAt: number; required: boolean };
    assert.equal(typeof session.token, "string");
    assert.ok(session.token.length >= 32);
    assert.equal(session.required, true);
    assert.ok(session.expiresAt > Date.now());

    const bearerStatus = await fetch(`${baseUrl}/api/status`, {
      headers: { Authorization: `Bearer ${session.token}` },
    });
    assert.equal(bearerStatus.status, 200);

    const queryStatus = await fetch(`${baseUrl}/api/status?token=${encodeURIComponent(session.token)}`);
    assert.equal(queryStatus.status, 200);

    const cookieStatus = await fetch(`${baseUrl}/api/status`, {
      headers: { Cookie: `ks_dashboard_session=${session.token}` },
    });
    assert.equal(cookieStatus.status, 200);

    const health = await fetch(`${baseUrl}/health`);
    assert.equal(health.status, 200);

    const websocket = new WebSocket(`${websocketUrl}?token=${encodeURIComponent(session.token)}`);
    try {
      const firstMessage = await new Promise<string>((resolve, reject) => {
        websocket.once("message", (data) => resolve(data.toString()));
        websocket.once("error", reject);
      });
      const streamed = JSON.parse(firstMessage) as { discord: { ready: boolean } };
      assert.equal(streamed.discord.ready, true);
    } finally {
      websocket.close();
    }

    for (let attempt = 0; attempt < 10; attempt += 1) {
      const failed = await fetch(`${baseUrl}/api/auth`, {
        method: "POST",
        headers: { "Content-Type": "application/json" },
        body: JSON.stringify({ passcode: "wrong-passcode" }),
      });
      assert.equal(failed.status, 401);
    }
    const rateLimited = await fetch(`${baseUrl}/api/auth`, {
      method: "POST",
      headers: { "Content-Type": "application/json" },
      body: JSON.stringify({ passcode }),
    });
    assert.equal(rateLimited.status, 429);
  } finally {
    await monitoring.close();
    if (previousPasscode === undefined) delete process.env.PASSCODE;
    else process.env.PASSCODE = previousPasscode;
  }
});
