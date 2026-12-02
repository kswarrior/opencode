import { readFile, realpath, stat } from "node:fs/promises";
import path from "node:path";
import type { ConversationEntry } from "../memory/manager.js";

interface SkillDefinition {
  name: string;
  description: string;
  keywords: string[];
  file: string;
}

interface SkillManifest {
  skills: SkillDefinition[];
}

export interface LoadedSkill {
  name: string;
  description: string;
  instructions: string;
}

interface CacheEntry {
  mtimeMs: number;
  instructions: string;
}

export class SkillLoader {
  private manifestCache?: { mtimeMs: number; skills: SkillDefinition[] };
  private readonly fileCache = new Map<string, CacheEntry>();
  private skillsRootRealPath?: string;

  constructor(
    private readonly skillsDirectory: string,
    private readonly manifestPath: string,
    private readonly maxActiveSkills: number,
  ) {}

  async loadForConversation(entries: readonly ConversationEntry[], currentText: string): Promise<LoadedSkill[]> {
    if (this.maxActiveSkills === 0) return [];
    const manifest = await this.readManifest();
    const searchText = normalize(`${currentText} ${entries.slice(-8).map((entry) => entry.content).join(" ")}`);
    const ranked = manifest
      .map((skill) => ({ skill, score: scoreSkill(skill, searchText) }))
      .filter((item) => item.score > 0)
      .sort((a, b) => b.score - a.score || a.skill.name.localeCompare(b.skill.name))
      .slice(0, this.maxActiveSkills);

    const loaded: LoadedSkill[] = [];
    for (const item of ranked) {
      try {
        const instructions = await this.readSkillFile(item.skill.file);
        loaded.push({ name: item.skill.name, description: item.skill.description, instructions });
      } catch (error) {
        // A missing or invalid optional skill should never crash a conversation.
        console.warn(`[skills] Skipping skill '${item.skill.name}': ${error instanceof Error ? error.message : "unknown error"}`);
      }
    }
    return loaded;
  }

  private async readManifest(): Promise<SkillDefinition[]> {
    const manifestRealPath = await realpath(this.manifestPath);
    const rootRealPath = await realpath(this.skillsDirectory);
    if (!isInside(rootRealPath, manifestRealPath)) throw new Error("Skills manifest must be inside SKILLS_DIR.");
    const manifestStat = await stat(manifestRealPath);
    if (this.manifestCache?.mtimeMs === manifestStat.mtimeMs) return this.manifestCache.skills;

    const raw: unknown = JSON.parse(await readFile(manifestRealPath, "utf8"));
    if (!isRecord(raw) || !Array.isArray(raw.skills)) throw new Error("Invalid skills manifest: expected { skills: [] }.");
    const skills: SkillDefinition[] = [];
    for (const candidate of raw.skills) {
      if (!isRecord(candidate)) continue;
      const { name, description, keywords, file } = candidate;
      if (typeof name !== "string" || !name.trim() || typeof description !== "string" ||
          !Array.isArray(keywords) || !keywords.every((item) => typeof item === "string") ||
          typeof file !== "string" || !file.trim()) continue;
      if (path.isAbsolute(file) || file.includes("\\") || file.split("/").some((part) => part === ".." || part === "")) continue;
      skills.push({ name: name.trim(), description: description.trim(), keywords, file });
    }
    this.skillsRootRealPath = rootRealPath;
    this.manifestCache = { mtimeMs: manifestStat.mtimeMs, skills };
    return skills;
  }

  private async readSkillFile(relativeFile: string): Promise<string> {
    if (!this.skillsRootRealPath) this.skillsRootRealPath = await realpath(this.skillsDirectory);
    const joined = path.resolve(this.skillsDirectory, relativeFile);
    const fileRealPath = await realpath(joined);
    if (!isInside(this.skillsRootRealPath, fileRealPath)) throw new Error("Skill file resolves outside SKILLS_DIR.");
    const fileStat = await stat(fileRealPath);
    const cached = this.fileCache.get(fileRealPath);
    if (cached?.mtimeMs === fileStat.mtimeMs) return cached.instructions;
    const instructions = await readFile(fileRealPath, "utf8");
    if (instructions.length > 50000) throw new Error("Skill file exceeds the 50 KB safety limit.");
    this.fileCache.set(fileRealPath, { mtimeMs: fileStat.mtimeMs, instructions });
    return instructions;
  }
}

function isInside(root: string, candidate: string): boolean {
  const relative = path.relative(root, candidate);
  return relative !== "" && !relative.startsWith(`..${path.sep}`) && relative !== ".." && !path.isAbsolute(relative);
}

function normalize(value: string): string {
  return value.toLowerCase().replace(/[^\p{L}\p{N}_+#.-]+/gu, " ").trim();
}

function scoreSkill(skill: SkillDefinition, normalizedText: string): number {
  const words = new Set(normalizedText.split(/\s+/u));
  let score = 0;
  for (const keyword of skill.keywords) {
    const normalizedKeyword = normalize(keyword);
    if (!normalizedKeyword) continue;
    if (normalizedText.includes(normalizedKeyword)) score += words.has(normalizedKeyword) ? 3 : 1;
  }
  if (normalize(skill.name).split(/\s+/u).some((word) => words.has(word))) score += 2;
  return score;
}

function isRecord(value: unknown): value is Record<string, unknown> {
  return typeof value === "object" && value !== null && !Array.isArray(value);
}
