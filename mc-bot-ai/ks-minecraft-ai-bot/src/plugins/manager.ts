import fs from 'node:fs';
import path from 'node:path';
import { pathToFileURL } from 'node:url';
import type { ActionResult, BotAction, GameObservation, PluginManagerPort, ServerType } from '../types.js';
import type { Logger } from '../types.js';

export interface PluginActionContext { edition: ServerType; world: string; observation: GameObservation; }
export interface PluginActionDefinition {
  name: string;
  description: string;
  execute(input: Record<string, unknown>, context: PluginActionContext): Promise<ActionResult> | ActionResult;
  /** Independent read-back check. Self-reported `verified` is never trusted without this hook. */
  verify?(input: Record<string, unknown>, context: PluginActionContext, result: ActionResult): Promise<boolean> | boolean;
}
export interface PluginRegistrationApi {
  registerAction(definition: PluginActionDefinition): void;
  log(message: string, details?: unknown): void;
}
export interface BotPlugin {
  name: string;
  version?: string;
  register(api: PluginRegistrationApi): Promise<void> | void;
}

/** Loads trusted local plugins. Plugins execute in-process and therefore have the host process permissions. */
export class PluginManager implements PluginManagerPort {
  private readonly actions = new Map<string, { plugin: string; definition: PluginActionDefinition }>();
  private readonly loaded: string[] = [];

  constructor(private readonly directory: string, private readonly logger: Logger) {}

  async load(): Promise<void> {
    let entries: fs.Dirent[];
    try {
      fs.mkdirSync(this.directory, { recursive: true });
      entries = fs.readdirSync(this.directory, { withFileTypes: true })
        .filter((entry) => entry.isFile() && (entry.name.endsWith('.js') || entry.name.endsWith('.mjs')))
        .sort((a,b) => a.name.localeCompare(b.name));
    } catch (error) {
      this.logger.error('Plugin directory unavailable; continuing without plugins', error);
      return;
    }
    for (const entry of entries) {
      const location = pathToFileURL(path.resolve(this.directory, entry.name)).href;
      try {
        const imported = await import(location) as { default?: BotPlugin; plugin?: BotPlugin };
        const plugin = imported.default || imported.plugin;
        if (!plugin || typeof plugin.name !== 'string' || typeof plugin.register !== 'function') {
          throw new Error('Plugin must export default { name, register(api) }');
        }
        const pendingActions = new Map<string, PluginActionDefinition>();
        const api: PluginRegistrationApi = {
          registerAction: (definition) => {
            if (!/^[a-z][a-z0-9_-]{1,48}$/i.test(definition.name)) throw new Error(`Invalid plugin action name: ${definition.name}`);
            if (!definition.description.trim() || typeof definition.execute !== 'function') throw new Error('Plugin action needs description and execute()');
            const key = `${plugin.name}:${definition.name}`;
            if (this.actions.has(key) || pendingActions.has(key)) throw new Error(`Duplicate plugin action: ${key}`);
            pendingActions.set(key, definition);
          },
          log: (message, details) => this.logger.info(`[plugin:${plugin.name}] ${message}`, details ?? ''),
        };
        await plugin.register(api);
        for (const [key, definition] of pendingActions) this.actions.set(key, { plugin: plugin.name, definition });
        this.loaded.push(`${plugin.name}@${plugin.version || '0.0.0'}`);
        this.logger.info('Loaded plugin', plugin.name);
      } catch (error) {
        this.logger.error(`Plugin ${entry.name} failed to load; continuing without it`, error);
      }
    }
  }

  capabilities(): string[] { return this.actions.size ? ['plugin_action'] : []; }

  descriptions(): Array<{ name: string; description: string; plugin: string }> {
    return [...this.actions.values()].map(({plugin, definition}) => ({ name: definition.name, description: definition.description, plugin }));
  }

  async execute(action: BotAction, context: PluginActionContext): Promise<ActionResult> {
    if (action.type !== 'plugin_action') return { ok: false, verified: false, error: 'not_a_plugin_action' };
    const pluginName = String(action.plugin || '');
    const actionName = String(action.name || '');
    const found = this.actions.get(`${pluginName}:${actionName}`);
    if (!found) return { ok: false, verified: false, error: 'plugin_action_not_found' };
    const input = action.input && typeof action.input === 'object' && !Array.isArray(action.input) ? action.input : {};
    try {
      const result = await found.definition.execute(input, context);
      if (!result || typeof result.ok !== 'boolean') return { ok: false, verified: false, error: 'plugin_returned_invalid_result' };
      // A plugin cannot verify its own claim. Require a separately executed verifier
      // and a meaningful evidence string before marking a plugin action verified.
      const hasVerificationEvidence = typeof result.verification === 'string' && result.verification.trim().length >= 8;
      if (!result.ok || !found.definition.verify || !hasVerificationEvidence) {
        return { ...result, verified: false };
      }
      const verified = await found.definition.verify(input, context, result);
      return { ...result, verified: verified === true };
    } catch (error) {
      return { ok: false, verified: false, error: error instanceof Error ? error.message : String(error) };
    }
  }

  snapshot(): Record<string, unknown> { return { loaded: [...this.loaded], actions: this.descriptions() }; }
}
