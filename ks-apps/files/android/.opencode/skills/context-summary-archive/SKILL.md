---
name: Context Summary Archive
description: Archive an OpenCode context-compaction summary as a brand-new Markdown file in the context-summaries folder. Create-only: never read, edit, or overwrite files.
---

# Context Summary Archive

Use this skill when a context-window summary needs to be saved as a Markdown
file.

## Destination

All summaries go into this folder, relative to this project directory:

```text
context-summaries/
```

Create the folder if it does not exist.

## Strict rules

- Only **create new files**. Never edit, append to, overwrite, rename, or delete
  existing files.
- Never **read** any file, including existing summaries or directory listings.
- Give every summary a unique filename such as
  `<timestamp>-<session>-<reason>.md` so no previous file is touched.

## Automatic archiving

The `compaction-summary-archive` plugin in `.opencode/plugins/` listens for
OpenCode's `session.compaction.ended` event. Whenever OpenCode compacts a
session because the context window is full (or compaction is requested
manually), the plugin creates a new Markdown file in `context-summaries/`
containing that summary. It opens files with create-exclusive flags, so it
never reads or edits an existing file.
