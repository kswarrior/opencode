---
name: Resource Gathering
description: Collect nearby resources when the correct tool and route are available.
objective: Collect nearby resources when the correct tool and route are available.
triggers: mine,wood,stone,ore,resource,collect,block
actions: dig_nearby,collect_block,move_to,equip
---
# Objective
Gather requested resources efficiently without wasting tools or taking avoidable risks.

# Instructions
- Check inventory before gathering.
- Confirm the target block is visible and reachable.
- Use the correct tool when available.
- Reassess after every failed dig or collection attempt.
- Do not promise a quantity until the inventory observation confirms it.
