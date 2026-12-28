import { randomBytes } from "node:crypto"
import { mkdir, writeFile } from "node:fs/promises"
import { join } from "node:path"
import { Plugin } from "@opencode/plugin"

const FOLDER_NAME = "context-summaries"

function fileName(sessionID: string, reason: string) {
  const stamp = new Date().toISOString().replace(/[:.]/g, "-")
  const suffix = randomBytes(4).toString("hex")
  const session = sessionID.replace(/[^a-zA-Z0-9_-]/g, "_")
  return `${stamp}-${session}-${reason}-${suffix}.md`
}

export default Plugin.define({
  id: "compaction-summary-archive",
  async setup(ctx) {
    const controller = new AbortController()
    const folder = join(ctx.location.directory, FOLDER_NAME)

    void (async () => {
      for await (const event of ctx.event.subscribe({
        types: ["session.compaction.ended"],
        signal: controller.signal,
      })) {
        try {
          await mkdir(folder, { recursive: true })

          const { sessionID, reason, text } = event.data
          const content = [
            "---",
            `session: ${sessionID}`,
            `reason: ${reason}`,
            `created: ${new Date(event.created).toISOString()}`,
            "---",
            "",
            "# Context Summary",
            "",
            text,
            "",
          ].join("\n")

          // Create-only: "wx" fails if the file exists, so an existing file is
          // never read, edited, or overwritten.
          let lastError: unknown
          for (let attempt = 0; attempt < 5; attempt++) {
            const target = join(folder, fileName(sessionID, reason))
            try {
              await writeFile(target, content, { encoding: "utf8", flag: "wx" })
              lastError = undefined
              break
            } catch (error) {
              if ((error as NodeJS.ErrnoException)?.code !== "EEXIST") throw error
              lastError = error
            }
          }
          if (lastError) throw lastError
        } catch (error) {
          console.error(`[${ctx.app.name ?? "opencode"}] failed to archive compaction summary`, error)
        }
      }
    })()

    return () => controller.abort()
  },
})
