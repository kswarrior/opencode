import fs from 'node:fs';
import path from 'node:path';
import type { Logger } from '../types.js';

fs.mkdirSync('./logs', { recursive: true });
const levels = { debug: 10, info: 20, warn: 30, error: 40 } as const;
type LogLevel = keyof typeof levels;
const configuredLevel = (process.env.LOG_LEVEL || 'info').toLowerCase();
const threshold = levels[configuredLevel as LogLevel] ?? levels.info;

function printable(value: unknown): string {
  if (value instanceof Error) return `${value.name}: ${value.message}`;
  if (typeof value === 'string') return value;
  try { return JSON.stringify(value) ?? String(value); } catch { return String(value); }
}

function write(level: LogLevel, values: unknown[]): void {
  if (levels[level] < threshold) return;
  const line = `[${new Date().toISOString()}] [${level.toUpperCase()}] ${values.map(printable).join(' ')}`;
  console.log(line);
  try { fs.appendFileSync(path.resolve('./logs/bot.log'), `${line}\n`); } catch { /* Logging must not crash the bot. */ }
}

export const log: Logger = {
  debug: (...values) => write('debug', values),
  info: (...values) => write('info', values),
  warn: (...values) => write('warn', values),
  error: (...values) => write('error', values),
};
