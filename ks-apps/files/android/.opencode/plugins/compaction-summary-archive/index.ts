import { mkdir, writeFile } from "node:fs/promises"
import path from "node:path"
import { Plugin } from "@opencode/plugin"

const SUMMARY_FOLDER = "context-summaries"

function safeSegment(value: string) {
  return value.replace(/[^a-zA-Z0-9_-]/g, "_").slice(0, 100)
}

function fileTimestamp(date: Date) {
  return date.toISOString().replace(/[:.]/g, "-")
}

function markdownFor(event: {
  id: string
  created: number
  data: {
    sessionID: string
    reason: string
    text: string
    model?: { providerID: string; id: string; variant?: string }
    tokens?: unknown
    cost?: number
  }
}) {
  const created = new Date(event.created)
  const { sessionID, reason, text, model, tokens, cost } = event.data
  const metadata = [
    `session_id: ${JSON.stringify(sessionID)}`,
    `reason: ${JSON.stringify(reason)}`,
    `created_at: ${JSON.stringify(created.toISOString())}`,
    `event_id: ${JSON.stringify(event.id)}`,
  ]
  if (model) metadata.push(`model: ${JSON.stringify(model)}`)
  if (tokens !== undefined) metadata.push(`tokens: ${JSON.stringify(tokens)}`)
  if (cost !== undefined) metadata.push(`cost: ${JSON.stringify(cost)}`)

  return `---\n${metadata.join("\n")}\n---\n\n# Compaction Summary\n\n${text}\n`
}

export default Plugin.define({
  id: "compaction-summary-archive",
  async setup(ctx) {
    const controller = new AbortController()
    const outputDirectory = path.join(ctx.location.directory, SUMMARY_FOLDER)

    const archive = async (event: Parameters<typeof markdownFor>[0]) => {
      await mkdir(outputDirectory, { recursive: true })
      const created = new Date(event.created)
      const baseName = [
        "summary",
        fileTimestamp(created),
        safeSegment(event.data.sessionID),
        safeSegment(event.id),
      ].join("-")
      const contents = markdownFor(event)

      // Only create new files. "wx" fails if the path already exists, so an
      // existing summary is never overwritten, edited, or read.
      for (let attempt = 0; attempt < 100; attempt++) {
        const suffix = attempt === 0 ? "" : `-${attempt}`
        const target = path.join(outputDirectory, `${baseName}${suffix}.md`)
        try {
          await writeFile(target, contents, { encoding: "utf8", flag: "wx" })
          return
        } catch (error) {
          if ((error as NodeJS.ErrnoException).code === "EEXIST") continue
          throw error
        }
      }
      throw new Error("Could not find an unused summary filename")
    }

    void (async () => {
      try {
        for await (const event of ctx.event.subscribe({
          types: ["session.compaction.ended"],
          signal: controller.signal,
        })) {
          try {
            await archive(event)
          } catch (error) {
            console.error("[compaction-summary-archive] failed to save summary:", error)
          }
        }
      } catch (error) {
        if (!controller.signal.aborted) {
          console.error("[compaction-summary-archive] event subscription failed:", error)
        }
      }
    })()

    return () => controller.abort()
  },
})
