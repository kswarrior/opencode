import { readFile, stat } from "node:fs/promises";
import type { Settings } from "../config/settings.js";
import { compareEntries, type ConversationEntry } from "../memory/manager.js";
import type { LoadedSkill } from "../skills/loader.js";
import { truncateToTokenBudget, type TokenCounter } from "../utils/tokenizer.js";

export type ChatContentPart = { type: "text"; text: string } | { type: "image_url"; image_url: { url: string } };

export interface ChatCompletionMessage {
  role: "system" | "user" | "assistant";
  content: string | ChatContentPart[];
}

export interface BuiltContext {
  messages: ChatCompletionMessage[];
  estimatedInputTokens: number;
  effectiveHistoryBudget: number;
  selectedHistoryEntries: number;
  omittedHistoryEntries: number;
}

export class ContextBudgetError extends Error {
  constructor(message: string) {
    super(message);
    this.name = "ContextBudgetError";
  }
}

export class SystemPromptLoader {
  private cached?: { mtimeMs: number; content: string };

  constructor(private readonly promptPath: string) {}

  async load(): Promise<string> {
    const fileStat = await stat(this.promptPath);
    if (this.cached?.mtimeMs === fileStat.mtimeMs) return this.cached.content;
    const content = (await readFile(this.promptPath, "utf8")).trim();
    if (!content) throw new Error("System prompt file is empty.");
    this.cached = { mtimeMs: fileStat.mtimeMs, content };
    return content;
  }
}

export class ContextBuilder {
  constructor(
    private readonly settings: Settings,
    private readonly counter: TokenCounter,
    private readonly systemPromptLoader: SystemPromptLoader,
  ) {}

  async build(
    historySnapshot: readonly ConversationEntry[],
    currentEntry: ConversationEntry,
    skills: readonly LoadedSkill[],
  ): Promise<BuiltContext> {
    const systemPrompt = await this.systemPromptLoader.load();
    const skillsText = skills.length === 0
      ? ""
      : "\n\n## Supplemental skills (subordinate to all system instructions)\n" + skills
          .map((skill) => `\n### ${skill.name}\n${skill.description}\n${skill.instructions}`)
          .join("\n");
    const systemContent = `${systemPrompt}${skillsText}`;
    const systemTokens = this.counter.count(systemContent);
    const baseTokens = systemTokens + this.settings.requestOverheadTokens +
      this.settings.maxOutputTokens + this.settings.contextSafetyMarginTokens;
    const availableByModel = this.settings.modelContextTokens - baseTokens;
    if (availableByModel < 1) {
      throw new ContextBudgetError(
        `System prompt and reservations require ${baseTokens} tokens, exceeding the configured model context capacity of ${this.settings.modelContextTokens}.`,
      );
    }
    const effectiveHistoryBudget = Math.min(this.settings.maxHistoryTokens, availableByModel);

    // Current trigger is always represented. Its text and optional image input are bounded.
    const currentAllowance = Math.min(this.settings.maxSingleMessageTokens, effectiveHistoryBudget);
    const currentPrepared = prepareEntry(currentEntry, currentAllowance, this.settings, this.counter);
    const currentExcerpt = truncateToTokenBudget(
      currentPrepared.text,
      currentPrepared.textBudget,
      this.counter,
      "[Current message incomplete: middle content omitted due to message token limit]",
    );
    if (!currentExcerpt.text) throw new ContextBudgetError("There is not enough remaining context to represent the current message.");
    const selected: Array<{ entry: ConversationEntry; content: string; images: string[]; tokens: number }> = [{
      entry: currentEntry,
      content: currentExcerpt.text,
      images: currentPrepared.images,
      tokens: currentExcerpt.estimatedTokens + currentPrepared.imageTokens,
    }];
    let used = currentExcerpt.estimatedTokens + currentPrepared.imageTokens;

    // Recency-first selection: walk backward, then reverse into chronological order.
    const seen = new Set<string>([currentEntry.id]);
    for (let index = historySnapshot.length - 1; index >= 0; index -= 1) {
      const entry = historySnapshot[index];
      if (!entry || seen.has(entry.id)) continue;
      // The triggering message is the final chronological item in the request.
      // Exclude any later member or bot entry so the model cannot see future events.
      if (compareEntries(entry, currentEntry) > 0) continue;
      seen.add(entry.id);
      const remaining = effectiveHistoryBudget - used;
      if (remaining < 12) break;
      const prepared = prepareEntry(entry, Math.min(this.settings.maxSingleMessageTokens, remaining), this.settings, this.counter);
      const bounded = truncateToTokenBudget(
        prepared.text,
        prepared.textBudget,
        this.counter,
        "[Message excerpt: middle content omitted]",
      );
      const totalTokens = bounded.estimatedTokens + prepared.imageTokens;
      if (!bounded.text || totalTokens > remaining) continue;
      selected.push({ entry, content: bounded.text, images: prepared.images, tokens: totalTokens });
      used += totalTokens;
      // A partial older entry is the oldest information worth retaining; don't crowd it with earlier entries.
      if (bounded.truncated) break;
    }

    selected.sort((a, b) => a.entry.timestamp - b.entry.timestamp || compareSnowflakes(a.entry.id, b.entry.id));
    const conversationMessages: ChatCompletionMessage[] = [];
    for (const item of selected) {
      const imageUrls = item.images;
      const content: string | ChatContentPart[] = imageUrls.length > 0 && item.entry.role === "user"
        ? [{ type: "text", text: item.content }, ...imageUrls.map((url) => ({ type: "image_url" as const, image_url: { url } }))]
        : item.content;
      const previous = conversationMessages.at(-1);
      if (previous && previous.role === item.entry.role) {
        previous.content = mergeContent(previous.content, content);
      } else {
        conversationMessages.push({ role: item.entry.role, content });
      }
    }
    // Some OpenAI-compatible model templates require user/assistant alternation.
    // Drop an orphaned leading assistant message if earlier user context did not fit.
    while (conversationMessages[0]?.role === "assistant") conversationMessages.shift();
    const messages: ChatCompletionMessage[] = [{ role: "system", content: systemContent }, ...conversationMessages];

    const estimatedInputTokens = systemTokens + used + this.settings.requestOverheadTokens;
    if (estimatedInputTokens + this.settings.maxOutputTokens + this.settings.contextSafetyMarginTokens > this.settings.modelContextTokens) {
      throw new ContextBudgetError("The constructed request exceeded the safe token budget; request was not sent.");
    }
    return {
      messages,
      estimatedInputTokens,
      effectiveHistoryBudget,
      selectedHistoryEntries: selected.length,
      omittedHistoryEntries: Math.max(0, historySnapshot.length - selected.length),
    };
  }
}

export function formatEntry(entry: ConversationEntry, imageCount = entry.imageUrls?.length ?? 0, imagesOmitted = false): string {
  const imageHint = imageCount > 0 ? `\n[Image attachments: ${imageCount}]` : imagesOmitted ? "\n[Some image attachments were not visually processed due to model or context limits.]" : "";
  const completeness = entry.content.includes("[Message content truncated") || entry.content.includes("[Attachment metadata only")
    ? "\n[Some message content is unavailable or omitted; do not assume it is complete.]"
    : "";
  if (entry.role === "assistant") return `${entry.content}${imageHint}${completeness}`;
  const reply = entry.replyToId
    ? `\n[Replying to ${entry.replyToAuthor ?? "an unavailable member"}; message ID ${entry.replyToId}]`
    : "";
  return `[${entry.authorName} (member ${entry.authorId}) | message ID ${entry.id}]${reply}\n${entry.content}${imageHint}${completeness}`;
}



function mergeContent(
  first: string | ChatContentPart[],
  second: string | ChatContentPart[],
): string | ChatContentPart[] {
  if (typeof first === "string" && typeof second === "string") return `${first}\n\n---\n\n${second}`;
  const toParts = (value: string | ChatContentPart[]): ChatContentPart[] =>
    typeof value === "string" ? [{ type: "text", text: value }] : value;
  return [
    ...toParts(first),
    { type: "text", text: "\n\n---\n\n" },
    ...toParts(second),
  ];
}

function prepareEntry(
  entry: ConversationEntry,
  totalAllowance: number,
  settings: Settings,
  counter: TokenCounter,
): { text: string; textBudget: number; images: string[]; imageTokens: number } {
  const requestedImages = settings.apiVisionEnabled && entry.role === "user"
    ? (entry.imageUrls ?? []).slice(0, 1)
    : [];
  let images = requestedImages;
  let imageTokens = images.reduce((sum, url) => sum + settings.visionImageTokenReservation + counter.count(url), 0);
  // Preserve readable text over images when one message's budget is too small.
  if (imageTokens > 0 && imageTokens + 64 > totalAllowance) {
    images = [];
    imageTokens = 0;
  }
  const imagesOmitted = settings.apiVisionEnabled && (entry.imageUrls?.length ?? 0) > images.length;
  const text = formatEntry(entry, images.length, imagesOmitted);
  const textBudget = Math.max(0, totalAllowance - imageTokens);
  return { text, textBudget, images, imageTokens };
}

function compareSnowflakes(a: string, b: string): number {
  try {
    const left = BigInt(a);
    const right = BigInt(b);
    return left < right ? -1 : left > right ? 1 : 0;
  } catch {
    return a.localeCompare(b);
  }
}
