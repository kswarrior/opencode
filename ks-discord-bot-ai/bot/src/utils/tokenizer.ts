/**
 * Token counting is deliberately abstract. Supply a model-compatible tokenizer
 * here when one is available. The fallback below is a conservative estimator,
 * not an assertion that a fixed number of characters equals one token.
 */
export interface TokenCounter {
  count(text: string): number;
}

export class ConservativeTokenEstimator implements TokenCounter {
  constructor(private readonly safetyMultiplier = 1.35) {
    if (!Number.isFinite(safetyMultiplier) || safetyMultiplier < 1) {
      throw new Error("safetyMultiplier must be >= 1.");
    }
  }

  count(text: string): number {
    if (!text) return 0;
    const pieces = text.match(/[\p{L}\p{N}]+|[^\s\p{L}\p{N}]/gu) ?? [];
    let estimate = 0;
    for (const piece of pieces) {
      // Word pieces, punctuation, emoji, and long identifiers have different costs.
      const codePoints = [...piece].length;
      const isWord = /^[\p{L}\p{N}]+$/u.test(piece);
      const isAsciiWord = isWord && /^[\x00-\x7F]+$/.test(piece);
      if (!isWord) estimate += Math.max(1, Math.ceil(codePoints / 2));
      else if (isAsciiWord) estimate += Math.max(1, Math.ceil(piece.length / 4));
      else estimate += Math.max(1, Math.ceil(codePoints / 2));
    }
    return Math.max(1, Math.ceil(estimate * this.safetyMultiplier));
  }
}

export function truncateToTokenBudget(
  text: string,
  maxTokens: number,
  counter: TokenCounter,
  marker = "[Middle content omitted due to message token limit]",
): { text: string; truncated: boolean; estimatedTokens: number } {
  if (maxTokens < 1) return { text: "", truncated: true, estimatedTokens: 0 };
  const originalTokens = counter.count(text);
  if (originalTokens <= maxTokens) return { text, truncated: false, estimatedTokens: originalTokens };

  const markerTokens = counter.count(marker);
  if (markerTokens >= maxTokens) {
    const onlyMarker = truncatePlain(marker, maxTokens, counter);
    return { text: onlyMarker, truncated: true, estimatedTokens: counter.count(onlyMarker) };
  }

  const points = [...text];
  let low = 0;
  let high = points.length;
  let best = marker;
  while (low <= high) {
    const keep = Math.floor((low + high) / 2);
    const leftCount = Math.ceil(keep / 2);
    const rightCount = keep - leftCount;
    const candidate = `${points.slice(0, leftCount).join("")}\n${marker}\n${rightCount > 0 ? points.slice(-rightCount).join("") : ""}`;
    const count = counter.count(candidate);
    if (count <= maxTokens) {
      best = candidate;
      low = keep + 1;
    } else {
      high = keep - 1;
    }
  }

  // Last defensive trim handles estimators whose count is not perfectly monotonic.
  while (counter.count(best) > maxTokens && best !== marker) {
    const chars = [...best];
    best = `${chars.slice(0, Math.floor(chars.length / 2)).join("")}…`;
  }
  return { text: best, truncated: true, estimatedTokens: counter.count(best) };
}

function truncatePlain(text: string, maxTokens: number, counter: TokenCounter): string {
  let low = 0;
  let high = [...text].length;
  let best = "";
  const points = [...text];
  while (low <= high) {
    const mid = Math.floor((low + high) / 2);
    const candidate = points.slice(0, mid).join("");
    if (counter.count(candidate) <= maxTokens) {
      best = candidate;
      low = mid + 1;
    } else high = mid - 1;
  }
  return best;
}


/**
 * Optional adapter contract: a configured module must export
 * `createTokenCounter(modelId)` returning an object with `count(text)`.
 * This lets deployments use the exact tokenizer for their selected provider model.
 */
export async function loadTokenCounter(
  modelId: string,
  fallbackMultiplier: number,
  modulePath?: string,
): Promise<TokenCounter> {
  if (!modulePath) return new ConservativeTokenEstimator(fallbackMultiplier);
  const { pathToFileURL } = await import("node:url");
  const { resolve } = await import("node:path");
  const moduleUrl = pathToFileURL(resolve(modulePath)).href;
  const loaded: unknown = await import(moduleUrl);
  if (typeof loaded !== "object" || loaded === null || !("createTokenCounter" in loaded) ||
      typeof loaded.createTokenCounter !== "function") {
    throw new Error("TOKENIZER_MODULE must export createTokenCounter(modelId).");
  }
  const counter: unknown = await loaded.createTokenCounter(modelId);
  if (typeof counter !== "object" || counter === null || !("count" in counter) || typeof counter.count !== "function") {
    throw new Error("TOKENIZER_MODULE createTokenCounter() must return { count(text) }.");
  }
  return counter as TokenCounter;
}
