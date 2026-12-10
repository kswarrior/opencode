# KS Bot plugin directory

Drop trusted `.js` or `.mjs` plugin files in this directory. Each plugin exports a default object with `name`, optional `version`, and `register(api)`.

```js
export default {
  name: 'example',
  version: '1.0.0',
  register(api) {
    api.registerAction({
      name: 'announce',
      description: 'Send a short server announcement through a safe integration.',
      async execute(input, context) {
        const message = String(input.message ?? '').slice(0, 120);
        if (!message) return { ok: false, verified: false, error: 'message_required' };
        // Integrate with your own trusted service here.
        api.log(`announcement requested in ${context.world}`, message);
        return { ok: true, verified: false, verification: 'logged only; no in-game delivery occurred' };
      }
    });
  }
};
```

The model calls a plugin tool using action JSON: `{"type":"plugin_action","plugin":"example","name":"announce","input":{"message":"Hello"}}`.

**Verification:** a plugin action is marked verified only when it returns `ok: true` and a meaningful `verification` evidence string, and its separately registered `verify(input, context, result)` callback independently returns `true`. A plugin's own `verified: true` flag is ignored. The example above intentionally has no verifier, so its result remains unverified.

**Security:** plugins run as ordinary Node.js code inside the bot process. They are trusted extensions with the same filesystem and network permissions as the bot. They are not sandboxed; only install code you have reviewed.
