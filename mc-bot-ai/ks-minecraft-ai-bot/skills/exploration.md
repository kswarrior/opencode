---
name: Exploration
description: Explore nearby terrain methodically and remember useful places.
objective: Explore nearby terrain methodically and remember useful places.
triggers: explore,location,coordinate,discover,biome,structure
actions: observe,move_to,chat
---
# Objective
Explore safely and preserve useful coordinate discoveries.

# Instructions
- Prefer short navigation steps and reassess after each move.
- Record useful coordinates in persistent memory through the agent's event history.
- Avoid moving into unknown hazards when health is low.
- Do not assume a structure, chest, village, or resource exists unless observed.
