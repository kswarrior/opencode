import { type Message, type TextChannel, type ThreadChannel } from "discord.js";
import type { Settings } from "../config/settings.js";
import type { ConversationEntry } from "../memory/manager.js";
import { toConversationEntry } from "../utils/messageFormatter.js";
import { compareEntries } from "../memory/manager.js";

export class HistoryLoader {
  constructor(private readonly settings: Settings) {}

  async load(channel: TextChannel | ThreadChannel, botUserId: string): Promise<ConversationEntry[]> {
    const recovered: ConversationEntry[] = [];
    let before: string | undefined;
    while (recovered.length < this.settings.maxContextMessages) {
      const pageSize = Math.min(100, this.settings.maxContextMessages - recovered.length + 20);
      const options: { limit: number; before?: string } = { limit: Math.min(100, pageSize) };
      if (before) options.before = before;
      const page = await channel.messages.fetch(options);
      if (page.size === 0) break;
      const messages = [...page.values()].sort((a, b) => a.createdTimestamp - b.createdTimestamp);
      for (const message of messages) {
        if (message.webhookId) continue;
        if (message.author.bot && message.author.id !== botUserId) continue;
        if (message.author.id === botUserId || !message.author.bot) {
          recovered.push(toConversationEntry(message, botUserId));
        }
      }
      const oldest = messages[0];
      if (!oldest || page.size < options.limit) break;
      before = oldest.id;
    }
    return recovered.sort(compareEntries).slice(-this.settings.maxContextMessages);
  }
}

export function isRecoverableMessage(message: Message, botUserId: string): boolean {
  return message.author.id === botUserId || !message.author.bot;
}
