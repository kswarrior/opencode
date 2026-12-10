import type { ActionType, ServerType } from '../types.js';

/** Explicit edition capability contract used by adapters, the agent, and tests. */
export const CAPABILITY_REGISTRY: Record<ServerType, readonly ActionType[]> = {
  java: ['chat','look','move_to','follow_player','stop','dig_nearby','collect_block','place_block','equip','craft','eat','activate_block','drop_item'],
  bedrock: ['chat','stop'],
};

export const capabilityDescription = (edition: ServerType): string[] => [...CAPABILITY_REGISTRY[edition]];
