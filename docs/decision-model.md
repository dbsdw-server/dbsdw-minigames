# The shared decision model (DbsdwWatch)

DbsdwWatch's decider is a local Jev-style decision model that every DBSDW plugin can use, not only the
anticheat. You give it a short **state** (facts about a player or a situation) and up to 8 **typed
questions**. It answers with a probability for every option, in one pass, without generating text.

- Model: Jev-Style 0.8B Decision v3, GGUF Q4_K_M, Apache-2.0
  (`chaoliangUNSW/Jev-Style-0.8B-Decision-v3-GGUF`, revision `b8356a83`). It runs on node1 in the
  `dbsdw-watch` container (900 MB memory cap, 2 CPUs). Nothing leaves our own hardware.
- Good for: classifying, routing, yes/no judgements, picking from a list, rating on a scale.
  Not for: arithmetic over many records (do the sums in your plugin and send the result), free text.
- Order: anticheat checkpoints always go first, then `NORMAL` (a player is waiting), then `LOW` (batch
  work, may wait while the model is busy, up to 6 hours).

## From a plugin (Java)

1. In your module's `build.gradle.kts`: `compileOnly(project(":watch"))`.
2. In `plugin.yml`: `softdepend: [DbsdwWatch]` (or `depend` if your plugin cannot work without it).
3. Get the service and ask:

```java
import be.dbsdw.minigames.watch.api.DecisionModel;
import be.dbsdw.minigames.watch.api.Question;

DecisionModel model = Bukkit.getServicesManager().load(DecisionModel.class); // null without DbsdwWatch
if (model != null && model.available()) {
    model.decide("DbsdwQuests",
            Map.of("quests_done", 3, "minutes_today", 12, "deaths_today", 7),
            Map.of("frustrated", Question.yesNo("Is this player frustrated?"),
                   "next", Question.choice("Which quest suits them next?",
                           Map.of("fishing", "calm, near water", "mining", "deep caves, risky")),
                   "skill", Question.score("How skilled are they?", "beginner", "average", "expert")),
            DecisionModel.Priority.NORMAL)
        .thenAccept(d -> {
            double frustrated = d.answer("frustrated").yes();   // probability of "true"
            String quest = d.answer("next").choice();            // "fishing" or "mining"
            int skill = d.answer("skill").level();               // 0, 1 or 2
            player.getScheduler().run(plugin, t -> { /* back on the player's thread */ }, null);
        })
        .exceptionally(e -> { getLogger().warning("model: " + e); return null; });
}
```

The answer arrives on an HTTP thread: switch to the right Folia/Paper scheduler before touching players
or the world. Always handle failure (decider down, queue full); the model is a helper, never a hard
requirement.

DbsdwWatch can run on a server without Vulcan (or with `watch-flags: false`); it then only shares the
model. Set `decider.url` and `decider.token` in its config.

## Limits

| | |
|---|---|
| state | string, object or array; at most 6000 characters as JSON (about 1000 tokens) |
| questions | 1 to 8 per call |
| choice | 2 to 32 options, names up to 60 characters, descriptions up to 400 |
| score | 2 to 10 levels, lowest first; answer keys `"0"` … `"n-1"` |
| yes/no | answer keys `"true"` / `"false"` |
| queues | NORMAL 100 waiting / 60 s; LOW 2000 waiting / 6 h; full = HTTP 429 |

## Over HTTP (other languages, tests)

Inside node1's `pterodactyl_nw` network: `http://dbsdw-watch:8765`, header
`Authorization: Bearer <token>` (in `/opt/dbsdw-watch/token` on node1; never commit it).

```
POST /v1/decide
{"client": "MyTool", "priority": "normal",
 "state": {"player": "Steve", "deaths_today": 7},
 "questions": {"frustrated": {"type": "noul", "instructions": "Is this player frustrated?"},
               "skill": {"type": "score", "instructions": "How skilled?", "criteria": ["low", "mid", "high"]},
               "next": {"type": "choice", "instructions": "Which quest?",
                        "criteria": {"fishing": "calm", "mining": null}}}}

200 {"answers": {"frustrated": {"choice": "true", "probabilities": {"false": 0.31, "true": 0.69}}, ...},
     "model": "jev-style-0.8b-decision-v3-q4_k_m"}
```

`GET /health` (no token) shows the model and how many requests wait per priority. Every call is logged
by client name in `/opt/dbsdw-watch/data/calls.jsonl` (question ids and timing, not the state).

## Writing good questions

- Put the facts in the state, the judgement in the question. Short keys, numbers already computed.
- Describe choice options: `"mining": "deep caves, risky"` beats a bare name.
- Probabilities are calibrated but the model is small (about 79 % on its own typed benchmark): use them
  as a hint with a threshold, and log what you do with them so we can check later.
