import {
  type Message,
  type MessageCreateOptions,
  type TextBasedChannel,
} from "discord.js";
import type { Settings } from "../config/settings.js";
import type { MemoryManager, ConversationEntry } from "../memory/manager.js";
import type { GenerateResult, OpenAICompatibleClient } from "./provider.js";
import type { ContextBuilder } from "./contextBuilder.js";
import type { SkillLoader } from "../skills/loader.js";
import { toConversationEntry } from "../utils/messageFormatter.js";
import { logger } from "../utils/logger.js";
import { metrics } from "../monitoring/metrics.js";

export class ResponseService {
  constructor(
    private readonly settings: Settings,
    private readonly memory: MemoryManager,
    private readonly skills: SkillLoader,
    private readonly contextBuilder: ContextBuilder,
    private readonly provider: OpenAICompatibleClient,
    private readonly botUserId: () => string,
  ) {}

  async respond(
    trigger: Message,
    currentEntry: ConversationEntry,
    memory: MemoryManager = this.memory,
  ): Promise<void> {
    const stopTyping = startTyping(trigger.channel);
    try {
      // Snapshot occurs when this task reaches the head of the serialized queue.
      const historySnapshot = memory.snapshot();
      const selectedSkills = await this.skills.loadForConversation(historySnapshot, currentEntry.content);
      const built = await this.contextBuilder.build(historySnapshot, currentEntry, selectedSkills);
      logger.debug("Built model context", {
        estimatedInputTokens: built.estimatedInputTokens,
        effectiveHistoryBudget: built.effectiveHistoryBudget,
        selectedHistoryEntries: built.selectedHistoryEntries,
        omittedHistoryEntries: built.omittedHistoryEntries,
      });
      const aiRequest = metrics.beginAiRequest();
      let result: GenerateResult;
      try {
        result = await this.provider.generate({
          messages: built.messages,
          maxTokens: this.settings.maxOutputTokens,
          temperature: this.settings.apiTemperature,
          stream: this.settings.apiStream,
        });
      } catch (error) {
        aiRequest.fail();
        throw error;
      }
      aiRequest.succeed(result.usage);
      const responseText = stripContextMetadata(result.text);
      if (!responseText) throw new Error("The model returned an empty response.");
      const chunks = splitDiscordMessage(responseText, 1850);
      for (let index = 0; index < chunks.length; index += 1) {
        const chunk = chunks[index];
        if (!chunk) continue;
        const sent = await sendChunk(trigger, chunk, index === 0);
        // Commit only after Discord confirms delivery. Each actual chunk gets its own ID.
        memory.append(toConversationEntry(sent, this.botUserId()));
        metrics.recordMessagesDelivered(1);
      }
    } catch (error) {
      logger.error("Unable to generate or deliver AI response", error);
      const safeMessage = error instanceof Error && error.name === "ContextBudgetError"
        ? "My context configuration is too small for the current prompt. Please ask the server administrator to review the model context settings."
        : "I couldn't complete that response because the AI service is temporarily unavailable. Please try again in a moment.";
      try {
        const notice = await trigger.reply({ content: safeMessage, allowedMentions: { parse: [] } });
        memory.append(toConversationEntry(notice, this.botUserId()));
      } catch (sendError) {
        logger.error("Could not send the failure notice", sendError);
      }
    } finally {
      stopTyping();
    }
  }
}

async function sendChunk(trigger: Message, content: string, first: boolean): Promise<Message> {
  const options: MessageCreateOptions = {
    content,
    allowedMentions: { parse: [] },
  };
  if (first) return trigger.reply(options);
  const channel = trigger.channel as TextBasedChannel;
  if (!("send" in channel) || typeof channel.send !== "function") throw new Error("Trigger channel cannot send messages.");
  return channel.send(options);
}

function startTyping(channel: TextBasedChannel): () => void {
  let stopped = false;
  const send = (): void => {
    if (stopped || !("sendTyping" in channel) || typeof channel.sendTyping !== "function") return;
    void channel.sendTyping().catch((error: unknown) => logger.debug("Typing indicator failed", error));
  };
  send();
  const timer = setInterval(send, 8000);
  return () => {
    stopped = true;
    clearInterval(timer);
  };
}

export function stripContextMetadata(text: string): string {
  const lines = text.split("\n");
  let index = 0;
  while (index < lines.length) {
    const line = (lines[index] ?? "").trim();
    if (!line) {
      index += 1;
      continue;
    }
    if (!isContextMetadataLine(line)) break;
    index += 1;
  }
  return lines.slice(index).join("\n").trim();
}

function isContextMetadataLine(line: string): boolean {
  return /^\[[^\]]*\|\s*message ID \d+\]$/iu.test(line) ||
    /^\[Replying to .*;\s*message ID \d+\]$/iu.test(line) ||
    /^\[Referenced message by .*;\s*ID \d+\]$/iu.test(line);
}

/** Split without cutting a normal code fence where possible; keep every chunk below Discord's limit. */
export function splitDiscordMessage(input: string, maxLength = 1850): string[] {
  if (maxLength < 64) throw new Error("maxLength must be at least 64.");
  if (input.length <= maxLength) return [input];
  const lines = input.split(/(?<=\n)/u);
  const chunks: string[] = [];
  let current = "";
  let openFence = "";

  const pushCurrent = (): void => {
    if (!current) return;
    const closesFence = openFence ? "\n```" : "";
    chunks.push(`${current}${closesFence}`);
    current = openFence ? `\`\`\`${openFence}\n` : "";
  };

  for (const originalLine of lines) {
    let line = originalLine;
    while (line.length > 0) {
      const available = maxLength - current.length - (openFence ? 4 : 0);
      if (available <= 0) {
        pushCurrent();
        continue;
      }
      let take = Math.min(line.length, available);
      // JavaScript string offsets are UTF-16 code units; avoid splitting a surrogate pair.
      if (take < line.length && take > 0 && isHighSurrogate(line.charCodeAt(take - 1)) && isLowSurrogate(line.charCodeAt(take))) {
        take -= 1;
      }
      if (take === 0) take = Math.min(2, line.length);
      let piece = line.slice(0, take);
      if (take < line.length && take > 1) {
        const boundary = Math.max(piece.lastIndexOf(" "), piece.lastIndexOf("\n"));
        if (boundary > take * 0.55) piece = piece.slice(0, boundary + 1);
      }
      current += piece;
      line = line.slice(piece.length);
      if (piece.startsWith("```") || piece.includes("\n```")) {
        const fenceCount = (piece.match(/```/gu) ?? []).length;
        if (fenceCount % 2 === 1) {
          if (openFence) openFence = "";
          else openFence = piece.match(/```([^\s`]*)/u)?.[1] ?? "";
        }
      }
      if (line.length > 0 || current.length >= maxLength - 4) pushCurrent();
    }
  }
  if (current) chunks.push(openFence ? `${current}\n\`\`\`` : current);
  return chunks.flatMap((chunk) => chunk.length > maxLength ? hardSplit(chunk, maxLength) : [chunk]).filter(Boolean);
}

function hardSplit(value: string, maxLength: number): string[] {
  const chunks: string[] = [];
  let offset = 0;
  while (offset < value.length) {
    let end = Math.min(value.length, offset + maxLength);
    if (end < value.length && end > offset && isHighSurrogate(value.charCodeAt(end - 1)) && isLowSurrogate(value.charCodeAt(end))) end -= 1;
    if (end === offset) end = Math.min(value.length, offset + 2);
    chunks.push(value.slice(offset, end));
    offset = end;
  }
  return chunks;
}

function isHighSurrogate(code: number): boolean {
  return code >= 0xd800 && code <= 0xdbff;
}

function isLowSurrogate(code: number): boolean {
  return code >= 0xdc00 && code <= 0xdfff;
}
