import {
  Events,
  type Client,
  type Message,
  type TextChannel,
} from "discord.js";
import type { Settings } from "../config/settings.js";
import { MemoryManager, type ConversationEntry } from "../memory/manager.js";
import { SerializedQueue, type QueueOfferResult } from "./queue.js";
import { HistoryLoader } from "./historyLoader.js";
import { toConversationEntry } from "../utils/messageFormatter.js";
import type { ResponseService } from "../ai/response.js";
import { logger } from "../utils/logger.js";

export class DiscordMessageHandler {
  private readonly queue: SerializedQueue<Message>;
  private readonly startupBuffer = new Map<string, Message>();
  private initialized = false;
  private botUserId = "";

  constructor(
    private readonly client: Client,
    private readonly settings: Settings,
    private readonly memory: MemoryManager,
    private readonly responses: ResponseService,
  ) {
    this.queue = new SerializedQueue<Message>(
      settings.maxPendingMessages,
      settings.messageIngestWindowMs,
      async (message) => this.process(message),
      (message) => {
        const reply = message.reference?.messageId ? { messageId: message.reference.messageId } : undefined;
        this.memory.append(toConversationEntry(message, this.botUserId, reply));
      },
      (message) => message.id,
      (message) => message.createdTimestamp,
    );

    this.client.on(Events.MessageCreate, (message) => this.onMessage(message));
    this.client.once(Events.ClientReady, () => {
      void this.recoverHistory().catch((error: unknown) => {
        logger.error("Startup history recovery failed", error);
        // Fail closed: messages can still be handled, but history starts empty.
        this.finishInitialization([]);
      });
    });
  }

  private onMessage(message: Message): void {
    if (!this.isEligible(message)) return;
    if (!this.initialized) {
      if (this.startupBuffer.has(message.id)) return;
      if (this.startupBuffer.size >= this.settings.maxPendingMessages) {
        void sendOverloadNotice(message, "I'm still loading channel history and my temporary queue is full. Please resend this message shortly.");
        return;
      }
      this.startupBuffer.set(message.id, message);
      return;
    }

    const result = this.queue.enqueue(message);
    this.handleOfferResult(message, result);
  }

  private isEligible(message: Message): boolean {
    if (message.author.bot || message.author.id === this.botUserId || message.webhookId) return false;
    if (message.channelId !== this.settings.discordChannelId) return false;
    if (message.partial) return false;
    return true;
  }

  private async recoverHistory(): Promise<void> {
    this.botUserId = this.client.user?.id ?? "";
    if (!this.botUserId) throw new Error("Discord client is ready but bot user ID is unavailable.");
    const channel = await this.client.channels.fetch(this.settings.discordChannelId);
    if (!channel || !channel.isTextBased() || !("messages" in channel)) {
      throw new Error("DISCORD_CHANNEL_ID must identify a guild text channel with message history.");
    }
    const history = await new HistoryLoader(this.settings).load(channel as unknown as TextChannel, this.botUserId);
    const live = [...this.startupBuffer.values()];
    this.startupBuffer.clear();
    this.memory.loadRecovered(history);
    const liveIds = new Set(live.map((message) => message.id));
    // Prevent a delayed/replayed gateway event for an old recovered message from
    // being answered again. Buffered live IDs remain eligible for their one reply.
    this.queue.markPreviouslySeen(history.filter((entry) => !liveIds.has(entry.id)).map((entry) => entry.id));
    this.initialized = true;

    // Live events are enqueued after recovered history. If a live event was also
    // returned by the history fetch, memory append deduplicates it by Discord ID.
    live.sort((a, b) => a.createdTimestamp - b.createdTimestamp || compareSnowflake(a.id, b.id));
    for (const message of live) {
      const result = this.queue.enqueue(message);
      this.handleOfferResult(message, result);
    }
    logger.info("Discord channel history recovered", {
      recoveredMessages: history.length,
      bufferedLiveMessages: live.length,
      retainedMessages: this.memory.size,
    });
  }

  private finishInitialization(recovered: ConversationEntry[]): void {
    this.botUserId = this.client.user?.id ?? this.botUserId;
    this.memory.loadRecovered(recovered);
    this.initialized = true;
    const live = [...this.startupBuffer.values()].sort((a, b) => a.createdTimestamp - b.createdTimestamp || compareSnowflake(a.id, b.id));
    this.startupBuffer.clear();
    for (const message of live) {
      const result = this.queue.enqueue(message);
      this.handleOfferResult(message, result);
    }
  }

  private handleOfferResult(message: Message, result: QueueOfferResult): void {
    if (result === "full") {
      void sendOverloadNotice(message, "The AI queue is currently full, so I couldn't accept this message. Please resend it shortly.");
    }
    // Duplicate events are deliberately ignored: the original is already queued or processed.
  }

  private async process(message: Message): Promise<void> {
    const entry = this.memory.snapshot().find((item) => item.id === message.id);
    if (!entry) {
      logger.warn("Queued message was not present in RAM history; rebuilding a temporary entry", { messageId: message.id });
    }
    const currentEntry = entry ? { ...entry } : toConversationEntry(message, this.botUserId);
    await attachReferencedContent(message, currentEntry);
    await this.responses.respond(message, currentEntry);
  }

  getActiveConversationCount(): number {
    return this.memory.size > 0 ? 1 : 0;
  }

  async waitForIdle(): Promise<void> {
    await this.queue.waitForIdle();
  }
}

async function attachReferencedContent(message: Message, entry: ConversationEntry): Promise<void> {
  if (!message.reference?.messageId) return;
  try {
    const referenced = await message.fetchReference();
    const authorName = referenced.member?.displayName ?? referenced.author.globalName ?? referenced.author.username;
    const text = referenced.content.trim() || "[Referenced message has no readable text]";
    entry.replyToId = referenced.id;
    entry.replyToAuthor = authorName;
    entry.content = `${entry.content}\n\n[Referenced message by ${authorName}; ID ${referenced.id}]\n${text}`;
  } catch {
    entry.content += "\n\n[The referenced message is unavailable or was deleted.]";
  }
}

async function sendOverloadNotice(message: Message, content: string): Promise<void> {
  try {
    await message.reply({ content, allowedMentions: { parse: [] } });
  } catch (error) {
    logger.warn("Could not send queue overload notice", error);
  }
}

function compareSnowflake(a: string, b: string): number {
  try {
    const left = BigInt(a);
    const right = BigInt(b);
    return left < right ? -1 : left > right ? 1 : 0;
  } catch {
    return a.localeCompare(b);
  }
}
