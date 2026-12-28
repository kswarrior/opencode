---
name: Compaction Summary Archive
description: Archive OpenCode context-compaction summaries as new Markdown files in the context-summaries folder without reading or editing existing files.
---

# Compaction Summary Archive

When an OpenCode session runs out of context and creates a compaction summary,
the `session.compaction.ended` event is captured and the summary is saved to a
new Markdown file inside the `context-summaries/` folder.

## Rules

- Only create new files. Never edit, overwrite, or append to an existing file.
- Never read any summary file at any time.
- If a filename already exists, create a new file with a different unique name
  instead of replacing or reading the existing one.
- Store each summary in its own `.md` file inside the `context-summaries/`
  folder.
- The folder is created automatically when the first summary is archived.
- File names use the format
  `summary-<timestamp>-<session-id>-<event-id>.md` and include frontmatter with
  the session ID, reason, creation time, and event ID, followed by the full
  compaction summary text.

This archival is handled automatically by the
`compaction-summary-archive` plugin; do not read or modify the files it creates.
