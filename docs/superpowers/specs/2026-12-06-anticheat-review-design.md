# Anticheat review: a local Jev-style model filters Vulcan false alarms (design)

Date: 2026-12-06. Status: draft for owner approval; owner answers of 2026-12-06 are folded in. Owner decisions are marked **(owner)**; everything else is
a call by the author that the owner can overturn. Nothing is built yet.

## Intent

Vulcan (2.9.7.29) runs on all three servers: the minigames server, Folia survival and the old Paper survival.
Its flags are noisy. On the old Paper survival, the only server with a violation log, 120 of 167 logged
violations are Jump A/B. Many of those came from 26.2 Fabric clients, where a protocol or version mismatch is
the likely cause. Staff cannot sort real cheats from noise, and Vulcan punishes on its own.

The owner wants a system that:

- uses **Vulcan's flags plus extra context the plugin adds**, rather than detection checks of our own **(owner)**;
- uses a **Jev-style decision model**, run **locally**, to decide whether flags are a **false alarm** or a real
  cheat **(owner)**;
- uses a **pretrained open model**, not one trained from scratch **(owner)**;
- does not look at every flag: flags are batched, and **the model decides itself how often it looks** at a
  player **(owner)**;
- posts real cheats to a **Discord bot** with a **video of the clearest cheat moment** and
  **Approve / Deny** buttons, and **never auto-bans** **(owner)**.

## What "Jev-style" means

Jev is TypeSafe AI's hosted "System One" decision model. It takes a *state* (text), a set of typed
*questions* (boolean, choice, score) and a list of *options* per question. It returns a probability for each
option from one forward pass, without generating text. Jev's weights are closed, so it cannot run locally.

Open models that answer in the same format exist (scores on the 231 public JevBench items, self-reported):

| Model | Size | JevBench | Notes |
|---|---|---|---|
| Winnow-12B | 12B | 86.6 % | best open score in the LLM-as-Jev paper; ~8 GB at q4, wants a GPU |
| Qwen3.5-4B with the LLM-as-Jev recipe | 4B | 81.4 % (84.0 % with LoRA) | training-free; multimodal; recipe in arXiv 2610.02076 |
| reflex 4B | 4B | 79.7 % | fine-tuned Qwen3.5-4B |
| Jev-Style 2B / 0.8B | 0.8–2B | 73.6 % (2B) | Apache-2.0; runs on CPU; needs its own scorer, not plain llama.cpp |
| JPT-4B / JPT-35B-A3B | 4B / 35B | not found | LoRA merged into Qwen3.5 |
| AutoTrust JEV-27B / 35B | 27B / 35B | not found | trained on real Jev outputs; 35B is 72 GB at bf16 |
| openJev-verdict-2.0 | 151M (ModernBERT) | not found | very light, text only |

These scores are general decision tasks, not anticheat. The model we keep is chosen on our own test set
(see "Labels and evaluation").

Known limit (paper "What Can't Jev Decide?"): one-pass decision models are weak at multi-step arithmetic over
many records. **The plugin therefore computes the numbers; the model only weighs a short summary.** Raw
per-tick packets never go to the model.

## Architecture

```
 Vulcan ──VulcanFlagEvent──▶ DbsdwWatch (plugin, each server)
                              │  context + flag buffer per player
                              │  checkpoint (N flags or T seconds)
                              ▼
                         Decider (model host)  ──▶ verdict + next_check back to plugin
                              │ verdict = cheat, high confidence
                              ▼
                         Clip renderer (model host) ──▶ mp4
                              ▼
                         Review bot (Discord) ──Approve/Deny──▶ label store
```

### 1. DbsdwWatch plugin (Paper and Folia)

A new module in this repo, built like the other Dbsdw plugins, deployed to **Folia survival only** **(owner)**.
The minigames server keeps Vulcan's lenient kick-only config.

- **Input:** Vulcan's API flag event (`enable-api: true` is already set on all three servers). The exact event
  class and fields are read from the Vulcan 2.9.7.29 jar before coding. Vulcan stays installed and unchanged
  apart from the config points under "Vulcan config".
- **Context per flag**, computed in the plugin:
  - ping, TPS/MSPT, client brand and protocol version (via ViaVersion);
  - situation at the moment of the flag: recent knockback or damage, teleport or world change, elytra,
    trident riptide, ice, slime, honey, water, lava, ladder or vine, vehicle, potion effects (speed, jump
    boost, levitation), gamemode, lag spike (packet gap);
  - flag history: which checks, VL, how many in the last 1/5/30 minutes, and earlier staff decisions for
    this player;
  - for movement checks: speed versus the allowed maximum, deltaY, ground state; for combat checks: reach,
    rotation snap and jitter, clicks per second.
- **Recording:** a ring buffer per watched player (position, rotation, velocity, ground, swing and attack,
  nearby entity positions; about 30 s at 20 Hz). It is written to disk only when the decider asks for it. A
  block snapshot of about 16 blocks radius around the player is taken at the same moment.
- **Cost control:** players with no recent flags are not buffered. Each player has a watch level (below) that
  sets how much the plugin does.
- **Folia:** all per-player work runs on the player's region scheduler; file and network I/O runs async.
  Shared state uses concurrent maps.

### 2. Cadence: the model decides how often to look

Each player has a watch level, set by the model's last answer:

| Level | Checkpoint after | Recording |
|---|---|---|
| `rest` | 20 flags or 30 min | off |
| `normal` (start) | 8 flags or 10 min | off |
| `alert` | 4 flags or 2 min | ring buffer on |
| `close` | every 1 min while flagging | ring buffer on, saved |

At a checkpoint the plugin sends the batch (summary, not raw packets) to the decider. The decider answers two
questions in one pass, and the plugin follows the answer:

- `verdict` — `[1] false alarm` · `[2] real cheat` · `[3] unsure`
- `next_check` — `[1] stop watching (rest)` · `[2] in 10 min (normal)` · `[3] in 2 min (alert)` ·
  `[4] record continuously now (close)`

A player with no flags for 30 minutes drops one level. The thresholds above are config values. Vulcan's own
alerts to staff in game stay as they are.

### 3. Decider (node1)

**Host: node1** **(owner)**. node1 has 8 cores, no GPU and about 1 GB of its 15 GB RAM free next to the live
servers, and a burst of memory use has OOM-killed Folia there before. So:

- The model must be small: **Jev-Style 0.8B** (about 0.6 GB at q4) as the first choice, **openJev-verdict
  151M** as the fallback. Jev-Style 2B and anything larger only fit after RAM is freed elsewhere. Winnow-12B
  needs a GPU host and is out for now.
- The decider, renderer and bot run in one Docker container with a hard memory cap (`--memory 900m`, no swap),
  `--cpus 2` and a low CPU priority. If the container hits its cap, Docker kills only the container, never a
  game server.
- One decision at a time (a queue); the batching and cadence keep the load to a few decisions a minute.
- Before each clip render the container checks free host memory and postpones the render if it is under
  500 MB.

- A small Python service holding the chosen model, with the LLM-as-Jev readout. Each option gets the summed
  log-probability of its bracketed identifier after a prefilled `Best answer: [`, then a softmax over the
  options. For models with their own scoring format (Jev-Style), their scorer is used.
- The state is a compact text block. When a recording exists, it is followed by one or two rendered graphs
  (speed vs max, yaw delta) for multimodal models. The prompt states the rules: what counts as an excuse
  (knockback, ice, lag spike, Fabric 26.2 Jump flags) and what does not.
- **Escalation rule:** a case goes to Discord only when `verdict = real cheat` has probability ≥ 0.85
  (config) on two checkpoints in a row, or ≥ 0.95 once. `unsure` never goes to staff; it raises the watch
  level instead.
- **Choosing the clip:** when escalating, the decider gets the saved recording windows as options
  `[1]…[N]` (each with its summary) and answers `best_clip`. The window with the highest probability is
  rendered.
- The plugin talks to the decider over HTTPS with a shared token. If the decider cannot be reached, the plugin
  keeps the `normal` cadence, queues checkpoints on disk (capped), and retries.
- **Privacy:** everything runs on hardware we control; no player data goes to a hosted model API.

### 4. Clip renderer (model host)

- Renders the chosen window from the recorded data, not a real client replay. It builds on the existing
  numpy/numba first-person renderer used for the map renders (`eye.py`, see the maps render venv).
- Each clip has:
  - a third-person view of the suspect with aim lines to targets;
  - a small top-down map;
  - live graphs with the flagged ticks marked;
  - a caption with checks, VL, ping and client.
- 10–15 s, 720p, H.264 through ffmpeg, kept under Discord's file size limit.

### 5. Review bot (Discord)

- Runs 24/7 in the same node1 container as the decider. It posts to a staff-only review channel.
- One embed per case: player, server, time, verdict probability, Vulcan checks and VL, ping, TPS, client, the
  model's top reasons (the context fields that were present), and the clip.
- Buttons: **Approve**, **Deny**, **More info** (sets the player to `close` for 10 minutes and posts a new
  clip later). Only members with the staff role can press them; every press is logged with who and when.
- **Approve** records the decision and then runs a LiteBans ban **in the name of the staff member who
  pressed it** **(owner)**. This is a human decision, not an auto-ban.
  - The bot maps Discord users to Minecraft staff names through a config list; a press by someone not on the
    list does nothing and is logged.
  - The ban goes through the Folia survival console as `ban <player> <reason> --sender=<staff>`, or the
    nearest form LiteBans 2.x on that server accepts (checked before coding). The reason names the case id.
  - The embed is updated to show who approved and that the ban ran, or why it failed.
  - Approve asks for a second click ("Sure? Ban <player>") so a misclick never bans.
- **Deny** marks the case as a confirmed false alarm.

### 6. Labels and evaluation

- Every Approve or Deny is stored with the checkpoint state that led to it. Deny cases are confirmed false
  alarms, the most valuable data.
- **Shadow phase first:** the decider runs and logs verdicts for about two weeks without posting to Discord,
  while staff review a sample by hand. This gives a first test set and the false-alarm rate.
- Candidate models (Jev-Style 2B, Qwen3.5-4B, Winnow-12B, depending on hardware) are compared on that set.
  The one with the fewest false alarms sent to staff, at an acceptable miss rate, is kept.
- Later and optional: a LoRA fine-tune on our labels with the paper's KL anchors, once there are a few hundred
  labels.

## Vulcan config

- **Done 2026-12-06** **(owner)**: `log-file` and `punishment-file` turned on on Folia survival and
  minigames, then `/vulcan reload` (both reported success). Backups of the old configs are on node1 in
  `/root/vulcan-config-<server uuid>-20261206.bak`.
- Look at the Jump A/B flags on 26.2 Fabric clients before they flood the decider: exempt or raise their VL
  if they turn out to be a version mismatch.
- Once the system is trusted, consider lowering Vulcan's own punishments on Folia survival to alerts only, so
  staff decide. That is the owner's call.
- The survival config holds a Discord webhook URL; it never goes into this repository, as before.

## Phases

1. Read the Vulcan API from the jar; DbsdwWatch with context, batching and cadence (decider stubbed with
   fixed answers). Test on Folia survival with a test client that triggers flags.
2. Decider with the first model, shadow mode, logs only.
3. Recording, clip renderer, `best_clip`.
4. Review bot with Approve/Deny/More info, staff-only channel.
5. Pick the model on the shadow-phase labels, then go live on Folia survival and minigames.

## Owner decisions (2026-12-06)

- Model host: node1, so a small model under a hard memory cap.
- Approve: also runs a LiteBans ban in the name of the staff member who pressed it.
- Servers: Folia survival only.
- Vulcan logging: turned on now (done).

## Still open

- Which Discord server and channel the review bot posts to, and which role may press the buttons.
- The Discord-user to Minecraft-staff-name list for Approve.
- The ban length and reason text LiteBans should use on Approve.
