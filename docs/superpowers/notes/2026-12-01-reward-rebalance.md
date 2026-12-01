# Reward rebalance: effort values instead of shop prices (2026-12-01)

## Why

Quest and collection rewards were worked out from the bazaar catalog prices. The catalog prices some farmable items
far above what they cost a player in time: a totem at $75,000 (sell $22,500), a shulker shell at $9,000, a trident
at $65,000, ancient debris at $28,000. A totem hand-in alone paid $33,750, `hunt-evoker-2` paid $72,000 and
`ore-debris-2` $91,000. The owner: totems are not that hard to get, rebalance.

## Owner's choices

- Scope: quests and collections only. The bazaar shop stays as it is.
- Method: an effort list per item, from how easy each item is in Minecraft and on this server.
- Level: keep the medians per tier, cap the outliers.

## How it works now

- `tools/economy/effort.py`: every raw item has a rate (items per hour with the method a player at that quest's
  level would use) and a note. Value = $20,000 / rate. Anchor: diamonds by hand, about 35 an hour, gives $571, close
  to the old shop sell value of $660. Crafted, smelted and traded items are worth their ingredients.
- Server facts behind the rates (server 4): bazaar chunk loaders keep farms running without a player; piston
  duplication is on (TNT, rail and carpet dupers) and StringDupersReturn is installed; the Krater 3x3 pickaxe is in
  the shop; the world border reaches 25,000 blocks, so the nether is only about 3,100 blocks across and shared,
  which makes ancient debris finite; difficulty normal, monster cap 70.
- Mining goals use the hand-mining value (raw iron $71, raw gold $167, emerald ore $667). Hand-ins of metals use the
  farm value (iron or gold ingot $20, emerald $20), because players with farms bring those.
- Hand-ins pay 1.5x the value, never more than 0.9x the shop buy price, so buying from the shop to hand in never pays.
- `generate_quests.py` `finalize()`: per pool and tier, the work part of every quest is scaled so the median stays
  at the old median (story $385 / $950 / $1,900 / $7,000 / $17,000), and no quest pays more than 2x its median.
- `generate_collections.py`: a level pays 5% of the effort value of its amount, at most 2x the rarity's money.
- `tools/test_economy.py` checks the values, the shop guard, the caps and the totem quests.

## Result

| | before | after |
|---|---|---|
| story total per player | $2,233,110 | $1,809,660 |
| story max, beginner → master | $1.9k / $5.8k / $16k / $47k / $91k | $770 / $1.9k / $3.8k / $14k / $34k |
| collections total (all levels of all entries) | $6,845,170 | $5,006,810 |
| `hunt-evoker-2` (totem hand-in) | $72,000 | $17,000 |
| `hunt-evoker-1` | $47,000 | $7,300 |
| `ore-debris-2` | $91,000 | $18,000 |
| `hunt-shulker-2` | $48,000 | $16,000 |
| `crop-potatoes-4` | $39,000 | $14,000 |

Item values (old = shop sell value, buy x 0.3):

| item | old | new | basis |
|---|---|---|---|
| totem of undying | $22,500 | $800 | raid farm, 20-30 an hour (1.21+) |
| netherite ingot | $37,500 | $4,089 | 4 scrap + 4 gold |
| ancient debris | $8,400 | $1,000 | 20 an hour with beds or duped TNT, small shared nether |
| diamond | $660 | $571 | 35 an hour by hand, no farm exists |
| emerald | $180 | $20 | raid farm or villager trading |
| emerald ore (mined) | - | $667 | 30 an hour, single ores in mountains |
| shulker shell | $2,700 | $133 | shulker farm |
| trident | $19,500 | $1,333 | drowned farm |
| enchanted golden apple | $135,000 | $40,000 | chests only |
| iron ingot | $90 | $20 | iron golem farm |
| raw iron (mined) | $72 | $71 | 280 an hour by hand |
| gold ingot | $135 | $20 | gold farm |
| ender pearl | $135 | $13 | enderman farm in the End |
| blaze rod | $120 | $25 | blaze spawner farm |
| ghast tear | $360 | $133 | ghast farm, hard on a small nether |
| string | $12 | $1 | string dupers |
| leather | $36 | $80 | cow pen, about 250 an hour |
| wheat / potato / carrot | $12 | $4-5 | villager auto farms with chunk loaders |
| nether wart | $42 | $17 | wart farm |
| oak log | $18 | $17 | Efficiency axe |
| name tag | $750 | $400 | 20 emeralds from a librarian |

## Not changed

- The bazaar itself: the shop still sells a totem for $75,000 and buys it for $22,500. With a raid farm making 20-30
  totems an hour, selling totems to the shop earns about $500,000 an hour. The same goes for shulker shells and
  tridents. This is outside the quest work; it is the owner's decision.
- Rarity classes and level amounts of collections.

## Change a value

Edit the rate in `tools/economy/effort.py`, run `python3 tools/quests/generate_quests.py` and
`python3 tools/collections/generate_collections.py`, run `python3 -m unittest discover -s tools`, commit, deploy,
and replace `plugins/DbsdwQuests/quests.yml` and `plugins/DbsdwCollections/collections.yml` on the server (they are
only copied when missing).
