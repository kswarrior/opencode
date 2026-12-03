import { Events } from "discord.js";
import { loadSettings } from "./config/settings.js";
import { createDiscordClient } from "./discord/client.js";
import { DiscordMessageHandler } from "./discord/messageHandler.js";
import { PrivateThreadChatController } from "./discord/threadPanel.js";
import { MemoryManager } from "./memory/manager.js";
import { loadTokenCounter } from "./utils/tokenizer.js";
import { SkillLoader } from "./skills/loader.js";
import { SystemPromptLoader, ContextBuilder } from "./ai/contextBuilder.js";
import { OpenAICompatibleClient } from "./ai/provider.js";
import { ResponseService } from "./ai/response.js";
import { logger } from "./utils/logger.js";
import { metrics } from "./monitoring/metrics.js";
import { startMonitoringServer } from "./monitoring/server.js";

async function main(): Promise<void> {
  const settings = loadSettings();
  const client = createDiscordClient();
  const memory = new MemoryManager(settings.maxContextMessages);
  const tokenizer = await loadTokenCounter(settings.model, settings.tokenEstimatorMultiplier, settings.tokenizerModule);
  const systemPrompt = new SystemPromptLoader(settings.systemPromptPath);
  const contextBuilder = new ContextBuilder(settings, tokenizer, systemPrompt);
  const skills = new SkillLoader(settings.skillsDir, settings.skillsManifest, settings.maxActiveSkills);
  const provider = new OpenAICompatibleClient(settings);
  const responseService = new ResponseService(
    settings,
    memory,
    skills,
    contextBuilder,
    provider,
    () => client.user?.id ?? "",
  );
  const controller = settings.aiChatMode === "private_threads"
    ? new PrivateThreadChatController(client, settings, responseService)
    : new DiscordMessageHandler(client, settings, memory, responseService);
  metrics.registerConversationCounter(() => controller.getActiveConversationCount());

  const port = Number(process.env.PORT ?? 10000);
  const monitoring = await startMonitoringServer({ client, settings, port });

  client.once(Events.ClientReady, () => {
    logger.info("Discord AI bot is online", {
      user: client.user?.tag,
      channelId: settings.discordChannelId,
      aiChatMode: settings.aiChatMode,
      model: settings.model,
      modelContextTokens: settings.modelContextTokens,
      maxContextMessages: settings.maxContextMessages,
    });
  });

  const shutdown = async (signal: string): Promise<void> => {
    logger.info(`Received ${signal}; shutting down.`);
    await client.destroy();
    await monitoring.close();
    process.exit(0);
  };
  process.once("SIGINT", () => void shutdown("SIGINT"));
  process.once("SIGTERM", () => void shutdown("SIGTERM"));

  await client.login(settings.discordToken);
}

main().catch((error: unknown) => {
  logger.error("Fatal startup error", error);
  metrics.markFatal(error instanceof Error ? error.message : "Unknown startup error");
  process.exitCode = 1;
});
