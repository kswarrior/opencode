import { metrics } from "../monitoring/metrics.js";

export type LogLevel = "debug" | "info" | "warn" | "error";

const priorities: Record<LogLevel, number> = {
  debug: 10,
  info: 20,
  warn: 30,
  error: 40,
};

const configuredLevel = (process.env.LOG_LEVEL ?? "info").toLowerCase();
const minimumLevel: LogLevel = configuredLevel in priorities
  ? configuredLevel as LogLevel
  : "info";

function write(level: LogLevel, message: string, details?: unknown): void {
  if (priorities[level] < priorities[minimumLevel]) return;
  metrics.recordLog(level, message);
  const suffix = details === undefined ? "" : ` ${safeDetails(details)}`;
  const line = `${new Date().toISOString()} [${level.toUpperCase()}] ${message}${suffix}`;
  if (level === "error") console.error(line);
  else if (level === "warn") console.warn(line);
  else console.log(line);
}

function safeDetails(value: unknown): string {
  if (value instanceof Error) return JSON.stringify({ name: value.name, message: value.message });
  try {
    return JSON.stringify(value);
  } catch {
    return "[unserializable details]";
  }
}

export const logger = {
  debug: (message: string, details?: unknown): void => write("debug", message, details),
  info: (message: string, details?: unknown): void => write("info", message, details),
  warn: (message: string, details?: unknown): void => write("warn", message, details),
  error: (message: string, details?: unknown): void => write("error", message, details),
};
