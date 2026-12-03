import type { Message } from "discord.js";
import type { ConversationEntry } from "../memory/manager.js";

export interface ReplyMetadata {
  messageId?: string;
  authorName?: string;
  excerpt?: string;
}

export function toConversationEntry(
  message: Message,
  botUserId: string,
  reply?: ReplyMetadata,
): ConversationEntry {
  const isBotResponse = message.author.id === botUserId;
  const contentParts: string[] = [];
  if (message.content.trim()) contentParts.push(message.content.trim());

  if (message.embeds.length > 0) {
    const embedSummaries = message.embeds.slice(0, 5).map((embed, index) => {
      const fields = embed.fields.slice(0, 5).map((field) => `${field.name}: ${field.value}`).join(" | ");
      return `[Embed ${index + 1}] ${[embed.title, embed.description, embed.url, fields].filter(Boolean).join(" | ")}`;
    });
    contentParts.push(embedSummaries.join("\n"));
  }

  const safeImageUrls = [...message.attachments.values()]
    .filter((attachment) => attachment.contentType?.startsWith("image/") && isDiscordCdnUrl(attachment.url))
    .slice(0, 4)
    .map((attachment) => attachment.url);

  if (message.attachments.size > 0) {
    const attachments = [...message.attachments.values()].slice(0, 10).map((attachment) => {
      const contentType = attachment.contentType ?? "unknown type";
      return `[Attachment metadata only; file not opened] ${attachment.name ?? "unnamed file"} (${contentType}, ${attachment.size} bytes)`;
    });
    contentParts.push(attachments.join("\n"));
  }

  if (message.stickers.size > 0) {
    contentParts.push(`[Stickers] ${[...message.stickers.values()].map((sticker) => `${sticker.name} (${sticker.id})`).join(", ")}`);
  }

  if (message.content.trim() === "" && message.attachments.size === 0 && message.embeds.length === 0 && message.stickers.size === 0) {
    contentParts.push("[Message contains no readable text content]");
  }

  if (reply?.excerpt) {
    contentParts.push(`[Referenced message by ${reply.authorName ?? "unknown author"}; ID ${reply.messageId ?? "unknown"}]\n${reply.excerpt}`);
  }

  const entry: ConversationEntry = {
    id: message.id,
    role: isBotResponse ? "assistant" : "user",
    content: contentParts.join("\n\n"),
    authorId: message.author.id,
    authorName: isBotResponse ? "Assistant" : (message.member?.displayName ?? message.author.globalName ?? message.author.username),
    timestamp: message.createdTimestamp,
    source: isBotResponse ? "bot" : "member",
  };
  if (safeImageUrls.length > 0) entry.imageUrls = safeImageUrls;
  if (!isBotResponse && message.reference?.messageId) entry.replyToId = message.reference.messageId;
  if (!isBotResponse && reply?.messageId) entry.replyToId = reply.messageId;
  if (!isBotResponse && reply?.authorName) entry.replyToAuthor = reply.authorName;
  return entry;
}

function isDiscordCdnUrl(raw: string): boolean {
  try {
    const url = new URL(raw);
    return url.protocol === "https:" && (url.hostname === "cdn.discordapp.com" || url.hostname === "media.discordapp.net");
  } catch {
    return false;
  }
}
