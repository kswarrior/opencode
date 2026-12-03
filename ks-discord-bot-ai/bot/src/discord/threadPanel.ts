import {
  ActionRowBuilder,
  ButtonBuilder,
  ButtonStyle,
  ChannelType,
  EmbedBuilder,
  Events,
  ThreadAutoArchiveDuration,
  type ButtonInteraction,
  type Client,
  type Message,
  type TextChannel,
  type ThreadChannel,
} from "discord.js";
import type { Settings } from "../config/settings.js";
import type { ResponseService } from "../ai/response.js";
import { MemoryManager, type ConversationEntry } from "../memory/manager.js";
import { HistoryLoader } from "./historyLoader.js";
import { SerializedQueue, type QueueOfferResult } from "./queue.js";
import { toConversationEntry } from "../utils/messageFormatter.js";
import { logger } from "../utils/logger.js";

const PANEL_MARKER = "ks-ai-private-chat-panel:v1";
const CREATE_CHAT_BUTTON_ID = "ks-ai:create-private-thread:v1";
const NEW_THREAD_BUTTON_ID = "ks-ai:new-private-thread:v1";
const DELETE_THREAD_BUTTON_ID = "ks-ai:delete-private-thread:v1";
const PANEL_TITLE = "AI Assistant";
const WELCOME_TITLE = "KS AI Chat";

/**
 * Posts one persistent panel in the configured channel and gives each member
 * up to a configurable number of private threads with isolated RAM history.
 */
export class PrivateThreadChatController {
  private readonly queue: SerializedQueue<Message>;
  private readonly memories = new Map<string, MemoryManager>();
  private readonly threadOwners = new Map<string, string>();
  private readonly threadLoads = new Map<string, Promise<MemoryManager>>();
  private readonly startupBuffer = new Map<string, Message>();
  private readonly inFlightLiveIds = new Set<string>();
  private readonly creatingUsers = new Set<string>();
  private initialized = false;
  private botUserId = "";
  private parentChannel: TextChannel | undefined;

  constructor(
    private readonly client: Client,
    private readonly settings: Settings,
    private readonly responses: ResponseService,
  ) {
    this.queue = new SerializedQueue<Message>(
      settings.maxPendingMessages,
      settings.messageIngestWindowMs,
      async (message) => this.process(message),
      (message) => {
        const memory = this.memories.get(message.channelId);
        if (!memory) {
          logger.error("Accepted thread message has no RAM memory manager", { threadId: message.channelId });
          return;
        }
        memory.append(toConversationEntry(message, this.botUserId));
      },
      (message) => message.id,
      (message) => message.createdTimestamp,
    );

    this.client.on(Events.MessageCreate, (message) => this.onMessage(message));
    this.client.on(Events.ThreadDelete, (thread) => {
      this.memories.delete(thread.id);
      this.threadOwners.delete(thread.id);
      this.threadLoads.delete(thread.id);
    });
    this.client.on(Events.ThreadUpdate, (_previous, thread) => {
      // Archived threads can be reloaded from Discord history if a member returns,
      // so release their RAM cache instead of retaining idle conversations forever.
      if (thread.parentId === this.settings.discordChannelId && thread.archived) {
        this.memories.delete(thread.id);
        this.threadOwners.delete(thread.id);
      }
    });
    this.client.on(Events.InteractionCreate, (interaction) => {
      if (!interaction.isButton()) return;
      if (interaction.customId === CREATE_CHAT_BUTTON_ID) {
        void this.createPrivateChat(interaction);
      } else if (interaction.customId === NEW_THREAD_BUTTON_ID) {
        void this.createPrivateChat(interaction, true);
      } else if (interaction.customId === DELETE_THREAD_BUTTON_ID) {
        void this.deletePrivateChat(interaction);
      }
    });
    this.client.once(Events.ClientReady, () => {
      void this.initialize().catch((error: unknown) => {
        logger.error("Private AI chat initialization failed", error);
        this.finishInitialization();
      });
    });
  }

  private async initialize(): Promise<void> {
    this.botUserId = this.client.user?.id ?? "";
    if (!this.botUserId) throw new Error("Discord client is ready but bot user ID is unavailable.");

    const channel = await this.client.channels.fetch(this.settings.discordChannelId);
    if (!channel || channel.type !== ChannelType.GuildText) {
      throw new Error("DISCORD_CHANNEL_ID must identify a guild text channel for the AI panel.");
    }
    this.parentChannel = channel;
    await this.ensurePanel(channel);

    // Recover only private threads created by this bot. Other private threads
    // in the same channel are deliberately outside this chatbot.
    const active = await channel.threads.fetchActive();
    const ownedThreads = [...active.threads.values()].filter((thread) => this.isOwnedPrivateThread(thread));
    for (const thread of ownedThreads) {
      const history = await new HistoryLoader(this.settings).load(thread, this.botUserId);
      const ownerId = findThreadOwnerId(history);
      if (ownerId) this.threadOwners.set(thread.id, ownerId);
      const memory = this.getOrCreateMemory(thread.id);
      memory.loadRecovered(history);
    }

    const recoveredIds = ownedThreads.flatMap((thread) => this.memories.get(thread.id)?.snapshot().map((entry) => entry.id) ?? []);
    const liveIds = new Set(this.startupBuffer.keys());
    this.queue.markPreviouslySeen(recoveredIds.filter((id) => !liveIds.has(id)));
    this.initialized = true;

    const buffered = [...this.startupBuffer.values()].sort(compareMessages);
    this.startupBuffer.clear();
    for (const message of buffered) await this.acceptIncoming(message);

    logger.info("Private AI chat panel initialized", {
      channelId: channel.id,
      recoveredPrivateThreads: ownedThreads.length,
      bufferedMessages: buffered.length,
    });
  }

  private finishInitialization(): void {
    this.botUserId = this.client.user?.id ?? this.botUserId;
    this.initialized = true;
    const buffered = [...this.startupBuffer.values()].sort(compareMessages);
    this.startupBuffer.clear();
    for (const message of buffered) void this.acceptIncoming(message);
  }

  private async ensurePanel(channel: TextChannel): Promise<void> {
    const panelEmbed = new EmbedBuilder()
      .setColor(0x5865f2)
      .setTitle(PANEL_TITLE)
      .setDescription(
        "Start a conversation with the AI assistant.\n\n" +
        `Select the button below to create your own private chat. You can keep up to ${this.settings.maxThreadsPerUser} active chats at a time. Your conversation is visible only to you, the AI bot, and server moderators who can manage threads.`,
      )
      .addFields(
        { name: "Private conversations", value: `Each member can create up to ${this.settings.maxThreadsPerUser} active private threads.`, inline: true },
        { name: "Conversation memory", value: "The AI remembers context within that thread while it is running.", inline: true },
      )
      .setFooter({ text: PANEL_MARKER });
    const row = new ActionRowBuilder<ButtonBuilder>().addComponents(
      new ButtonBuilder()
        .setCustomId(CREATE_CHAT_BUTTON_ID)
        .setLabel("Create Private AI Chat")
        .setEmoji("💬")
        .setStyle(ButtonStyle.Primary),
    );

    const recent = await channel.messages.fetch({ limit: 50 });
    const existing = recent.find((message) =>
      message.author.id === this.botUserId && message.embeds.some((embed) => embed.footer?.text === PANEL_MARKER),
    );
    if (existing) {
      await existing.edit({ embeds: [panelEmbed], components: [row], allowedMentions: { parse: [] } });
      logger.info("Updated existing private AI chat panel", { messageId: existing.id });
      return;
    }
    const sent = await channel.send({ embeds: [panelEmbed], components: [row], allowedMentions: { parse: [] } });
    logger.info("Posted private AI chat panel", { messageId: sent.id, channelId: channel.id });
  }

  private onMessage(message: Message): void {
    if (!this.isCandidateMessage(message)) return;
    if (!this.initialized) {
      if (this.startupBuffer.has(message.id)) return;
      if (this.startupBuffer.size >= this.settings.maxPendingMessages) {
        void sendOverloadNotice(message, "The AI chat is still starting and its temporary queue is full. Please resend your message shortly.");
        return;
      }
      this.startupBuffer.set(message.id, message);
      return;
    }
    void this.acceptIncoming(message);
  }

  private isCandidateMessage(message: Message): boolean {
    if (message.author.bot || message.webhookId || message.partial) return false;
    if (message.channelId === this.settings.discordChannelId) return false;
    if (!message.channel.isThread()) return false;
    const thread = message.channel as ThreadChannel;
    return thread.parentId === this.settings.discordChannelId && thread.type === ChannelType.PrivateThread;
  }

  private isOwnedPrivateThread(thread: ThreadChannel): boolean {
    return thread.parentId === this.settings.discordChannelId &&
      thread.type === ChannelType.PrivateThread &&
      thread.ownerId === this.botUserId;
  }

  private async acceptIncoming(message: Message): Promise<void> {
    const thread = message.channel;
    if (!thread.isThread() || !this.isOwnedPrivateThread(thread as ThreadChannel)) return;

    this.inFlightLiveIds.add(message.id);
    try {
      await this.ensureThreadMemory(thread as ThreadChannel);
      const result = this.queue.enqueue(message);
      this.handleOfferResult(message, result);
    } catch (error) {
      logger.error("Could not prepare private thread memory", { threadId: message.channelId, error });
      await sendOverloadNotice(message, "I couldn't load this private chat's history. Please try again or create a new private chat.");
    } finally {
      this.inFlightLiveIds.delete(message.id);
    }
  }

  private async ensureThreadMemory(thread: ThreadChannel): Promise<MemoryManager> {
    const existing = this.memories.get(thread.id);
    if (existing) return existing;
    const loading = this.threadLoads.get(thread.id);
    if (loading) return loading;

    const promise = (async (): Promise<MemoryManager> => {
      const history = await new HistoryLoader(this.settings).load(thread, this.botUserId);
      const ownerId = findThreadOwnerId(history);
      if (ownerId) this.threadOwners.set(thread.id, ownerId);
      const memory = this.getOrCreateMemory(thread.id);
      memory.loadRecovered(history);
      this.queue.markPreviouslySeen(history.map((entry) => entry.id).filter((id) => !this.inFlightLiveIds.has(id)));
      return memory;
    })();
    this.threadLoads.set(thread.id, promise);
    try {
      return await promise;
    } finally {
      this.threadLoads.delete(thread.id);
    }
  }

  private getOrCreateMemory(threadId: string): MemoryManager {
    let memory = this.memories.get(threadId);
    if (!memory) {
      memory = new MemoryManager(this.settings.maxContextMessages);
      this.memories.set(threadId, memory);
    }
    return memory;
  }

  private async process(message: Message): Promise<void> {
    const memory = this.memories.get(message.channelId);
    if (!memory) throw new Error(`No private-thread memory found for ${message.channelId}.`);
    const entry = memory.snapshot().find((item) => item.id === message.id);
    const currentEntry: ConversationEntry = entry ? { ...entry } : toConversationEntry(message, this.botUserId);
    await attachReferencedContent(message, currentEntry);
    await this.responses.respond(message, currentEntry, memory);
  }

  private handleOfferResult(message: Message, result: QueueOfferResult): void {
    if (result === "full") {
      void sendOverloadNotice(message, "The AI queue is full, so this message wasn't accepted. Please resend it shortly.");
    }
  }

  private async createPrivateChat(interaction: ButtonInteraction, fromWelcome = false): Promise<void> {
    const isOurMessage = interaction.message.author.id === this.botUserId;
    if (!interaction.guild || !isOurMessage) {
      await interaction.reply({ content: "This chat button is not available here.", ephemeral: true });
      return;
    }
    if (fromWelcome) {
      const thread = interaction.channel;
      const isWelcomeCard = interaction.message.embeds.some((embed) => embed.title === WELCOME_TITLE);
      if (!isWelcomeCard || !thread?.isThread() || !this.isOwnedPrivateThread(thread as ThreadChannel)) {
        await interaction.reply({ content: "This chat button is not available here.", ephemeral: true });
        return;
      }
    } else {
      const isOurPanel = interaction.message.embeds.some((embed) => embed.footer?.text === PANEL_MARKER);
      if (interaction.channelId !== this.settings.discordChannelId || !isOurPanel) {
        await interaction.reply({ content: "This chat button is not available here.", ephemeral: true });
        return;
      }
    }
    if (!this.initialized || !this.parentChannel) {
      await interaction.reply({ content: "The AI chat panel is still starting. Please try again in a moment.", ephemeral: true });
      return;
    }
    if (this.creatingUsers.has(interaction.user.id)) {
      await interaction.reply({ content: "Your private AI chat is already being created.", ephemeral: true });
      return;
    }

    this.creatingUsers.add(interaction.user.id);
    let thread: ThreadChannel | undefined;
    try {
      await interaction.deferReply({ ephemeral: true });
      const parentChannel = this.parentChannel;
      if (!parentChannel) throw new Error("AI panel parent channel is unavailable.");
      const requesterMember = interaction.member;
      const requesterName = (requesterMember && "displayName" in requesterMember ? requesterMember.displayName : undefined)
        ?? interaction.user.globalName
        ?? interaction.user.username;
      const activeThreads = await parentChannel.threads.fetchActive();
      const userThreads = [...activeThreads.threads.values()].filter((activeThread) => {
        if (!this.isOwnedPrivateThread(activeThread)) return false;
        const ownerId = this.threadOwners.get(activeThread.id);
        return ownerId ? ownerId === interaction.user.id : isThreadNameForUser(activeThread.name, requesterName);
      });
      const threadName = userThreads.length >= this.settings.maxThreadsPerUser
        ? undefined
        : chooseThreadName(
          requesterName,
          new Set(userThreads.map((activeThread) => activeThread.name)),
          this.settings.maxThreadsPerUser,
        );
      if (!threadName) {
        await interaction.editReply({
          content: `You already have ${this.settings.maxThreadsPerUser} active private AI chats. Archive or delete one before creating another.`,
        });
        return;
      }
      thread = await parentChannel.threads.create({
        name: threadName,
        type: ChannelType.PrivateThread,
        invitable: false,
        autoArchiveDuration: ThreadAutoArchiveDuration.OneDay,
        reason: `Private AI chat requested by ${interaction.user.id}`,
      });
      this.threadOwners.set(thread.id, interaction.user.id);
      const memory = this.getOrCreateMemory(thread.id);

      const welcomeEmbed = new EmbedBuilder()
        .setColor(0x5865f2)
        .setTitle(WELCOME_TITLE)
        .setDescription(
          `You are <@${interaction.user.id}>!\n\n` +
          "> Ask about KS Warrior-related topics\n" +
          "> General questions and conversation\n" +
          "> Coding help and debugging",
        );
      const welcomeRow = new ActionRowBuilder<ButtonBuilder>().addComponents(
        new ButtonBuilder()
          .setCustomId(NEW_THREAD_BUTTON_ID)
          .setLabel("New Thread")
          .setStyle(ButtonStyle.Secondary),
        new ButtonBuilder()
          .setCustomId(DELETE_THREAD_BUTTON_ID)
          .setLabel("Delete Chat")
          .setStyle(ButtonStyle.Danger),
      );
      const welcomeCard = await thread.send({
        embeds: [welcomeEmbed],
        components: [welcomeRow],
        allowedMentions: { users: [interaction.user.id] },
      });
      memory.append(toConversationEntry(welcomeCard, this.botUserId));
      const welcomePrompt = await thread.send({
        content: "How can I assist you?",
        allowedMentions: { parse: [] },
      });
      memory.append(toConversationEntry(welcomePrompt, this.botUserId));
      // Add only the requesting member after the welcome message and memory are ready.
      // Moderators with Manage Threads can view it through Discord permissions.
      await thread.members.add(interaction.user.id);
    } catch (error) {
      logger.error("Failed to create private AI thread", error);
      if (thread) {
        await thread.delete("Cleaning up an incompletely created private AI chat").catch(() => undefined);
        this.memories.delete(thread.id);
        this.threadOwners.delete(thread.id);
      }
      await interaction.editReply({
        content: "I couldn't create your private AI chat. Please ask an administrator to check the bot's Create Private Threads, Manage Threads, and Send Messages in Threads permissions.",
      }).catch(() => undefined);
      return;
    } finally {
      this.creatingUsers.delete(interaction.user.id);
    }

    if (thread) {
      await interaction.editReply({ content: `Your private AI chat is ready: <#${thread.id}>` })
        .catch((error: unknown) => logger.warn("Private chat was created but its ephemeral confirmation failed", error));
      logger.info("Created private AI thread", { threadId: thread.id, requesterId: interaction.user.id });
    }
  }

  private async deletePrivateChat(interaction: ButtonInteraction): Promise<void> {
    const thread = interaction.channel;
    const isWelcomeCard = interaction.message.author.id === this.botUserId &&
      interaction.message.embeds.some((embed) => embed.title === WELCOME_TITLE);
    if (!isWelcomeCard || !thread?.isThread() || !this.isOwnedPrivateThread(thread as ThreadChannel)) {
      await interaction.reply({ content: "This chat button is not available here.", ephemeral: true });
      return;
    }
    try {
      await interaction.deferReply({ ephemeral: true });
      await thread.delete("Private AI chat deleted by a member");
      logger.info("Deleted private AI thread", { threadId: thread.id, requesterId: interaction.user.id });
    } catch (error) {
      logger.error("Failed to delete private AI thread", { threadId: thread.id, error });
      await interaction.editReply({
        content: "I couldn't delete this private AI chat. Please ask an administrator to check the bot's Manage Threads permission.",
      }).catch(() => undefined);
    }
  }

  getActiveConversationCount(): number {
    return this.memories.size;
  }

  async waitForIdle(): Promise<void> {
    await this.queue.waitForIdle();
  }
}

const MAX_THREAD_NAME_LENGTH = 100;
const MAX_THREAD_SUFFIX = 50;
const FALLBACK_THREAD_NAME = "chat";

function truncateThreadName(value: string, limit: number): string {
  if (value.length <= limit) return value.trim();
  let truncated = value.slice(0, Math.max(0, limit));
  if (/[\uD800-\uDBFF]$/u.test(truncated)) truncated = truncated.slice(0, -1);
  return truncated.trim();
}

export function makeThreadName(name: string, suffix?: number): string {
  const normalized = name
    .normalize("NFC")
    .replace(/[\u0000-\u001f\u007f]+/gu, " ")
    .replace(/\s+/gu, " ")
    .trim();
  const base = truncateThreadName(normalized, MAX_THREAD_NAME_LENGTH) || FALLBACK_THREAD_NAME;
  if (suffix === undefined || suffix < 1) return base;
  const suffixText = `-${suffix}`;
  const truncatedBase = truncateThreadName(base, MAX_THREAD_NAME_LENGTH - suffixText.length) || FALLBACK_THREAD_NAME;
  return `${truncatedBase}${suffixText}`;
}

export function chooseThreadName(name: string, usedNames: ReadonlySet<string>, maxThreads: number): string | undefined {
  const base = makeThreadName(name);
  if (!usedNames.has(base)) return base;
  for (let suffix = 1; suffix < maxThreads; suffix += 1) {
    const candidate = makeThreadName(name, suffix);
    if (!usedNames.has(candidate)) return candidate;
  }
  return undefined;
}

export function isThreadNameForUser(threadName: string, name: string): boolean {
  if (threadName === makeThreadName(name)) return true;
  for (let suffix = 1; suffix <= MAX_THREAD_SUFFIX; suffix += 1) {
    if (threadName === makeThreadName(name, suffix)) return true;
  }
  return false;
}

const THREAD_OWNER_PATTERNS = [
  /Welcome <@!?(\d+)>! This is your private AI conversation\./u,
  new RegExp(`${WELCOME_TITLE} \\| You are <@!?(\\d+)>!`, "u"),
];

export function findThreadOwnerId(history: readonly ConversationEntry[]): string | undefined {
  for (const entry of history) {
    if (entry.source !== "bot") continue;
    for (const pattern of THREAD_OWNER_PATTERNS) {
      const match = entry.content.match(pattern);
      if (match) return match[1];
    }
  }
  return undefined;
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
    logger.warn("Could not send private-thread queue notice", error);
  }
}

function compareMessages(a: Message, b: Message): number {
  if (a.createdTimestamp !== b.createdTimestamp) return a.createdTimestamp - b.createdTimestamp;
  try {
    const left = BigInt(a.id);
    const right = BigInt(b.id);
    return left < right ? -1 : left > right ? 1 : 0;
  } catch {
    return a.id.localeCompare(b.id);
  }
}
