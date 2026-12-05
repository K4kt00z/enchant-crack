# Enchant Cracker

**Choose your enchantments.** Enchant Cracker works out the hidden randomness behind the
enchanting table, then tells you exactly what to do to get the enchantments you ask for:

```
/enchcrack want diamond_sword with sharpness 5 with unbreaking 3
```

```
Plan for the Diamond Sword: sharpness 5, unbreaking 3, looting 3
1. Throw 23 items.
2. Enchant any other item in slot 1 (it only advances the seed).
3. Enchant the Diamond Sword in slot 3 with 15 bookshelves (30 levels).
```

It even throws the items for you.

Client-side only: the server doesn't need it, and it joins vanilla servers.

---

## How it works

The enchanting table isn't really random. What you get depends on your **enchantment seed**,
and each enchant draws the next seed from your player's random number generator on the
server. Enchant Cracker:

1. **Finds your enchantment seed** from what the table shows: the level costs and the hints.
   Put an item in the table and it usually knows the seed straight away. If it needs more, it
   tells you what to try next ("put in the Book", "set the bookshelves to 7").
2. **Cracks your player's RNG.** Hold a stack of anything and run `/enchcrack rng throw`. It
   throws 8 items, and the way they fly gives away the generator's state, which is solved in a
   couple of seconds. (Enchanting twice also works.)
3. **Plans.** It searches for the fewest item throws that line the RNG up for the
   enchantments you asked for, prints the steps, and throws the items.
4. **Keeps the prediction valid.** While the RNG is known, it blocks your own actions that
   would change it (dropping items, sprinting, eating, equipping armor...) and tells you when
   something it can't control (taking damage, swimming, potion effects) may have changed it.

After an enchant, the next one is predicted too, so you can plan again right away.

## Asking for enchantments

```
/enchcrack want <item> (with|without|exactly) <enchantment> [level] ... [--simulate]
```

* `with sharpness 4`: Sharpness IV or better
* `without silk_touch`: no Silk Touch
* `exactly unbreaking 3`: Unbreaking III and nothing besides what you named
* `--simulate`: only print the plan, throw nothing

Tab completion suggests items, enchantments and levels. Requests the table can never give
(Mending, Sharpness on a pickaxe, Sharpness VI) are explained instead of searched.

## Commands

| Command | |
|---|---|
| `/enchcrack want ...` | Plan an enchant and throw the items for it |
| `/enchcrack rng throw [count]` | Crack your RNG by throwing items (default 8) |
| `/enchcrack rng` | RNG state, next enchantment seed, server check |
| `/enchcrack seed` | Enchantment seed cracking state (`reset`, `cancel`) |
| `/enchcrack guard [bypass]` | The guard that blocks RNG-changing actions |
| `/enchcrack status` | Everything at once |

Settings (Mods → Enchant Cracker → Config): the guard, items thrown per tick, a fixed
bookshelf count or letting the planner vary it, and the most throws a plan may use.

## Where it works

| Server | Works? |
|---|---|
| Singleplayer and LAN | ✅ (the seed is sent directly, nothing to crack) |
| Vanilla servers | ✅ tested, also with a 300 ms ping |
| NeoForge servers | ✅ (the seed is sent directly) |
| Paper, Purpur and other Paper forks | ❌ Paper shares one random generator between all entities, so your RNG can't be predicted. The mod warns you. |

The mod never just trusts the server type: it checks its first prediction, and if that is
wrong it turns planning off for that server.

**Modded enchantments** from datapacks or mods work as long as they use the normal enchanting
table. Mods that change how the table itself works aren't supported; the mod notices that its
predictions fail instead of giving you a wrong plan.

## Please play fair

On multiplayer servers, using a mod like this may be against the rules. Check with the server
before using it there.

## Requirements

* Minecraft **1.21.1**
* **NeoForge** 21.1.268 or newer 21.1.x
* Client only. Don't install it on servers.

## Credits

* Inspired by Earthcomputer's **EnchantmentCracker** and **clientcommands**, which pioneered
  these techniques. No code is copied; everything is written from the game's source.
* **LattiCG** by Matthew Bolan and contributors (MIT), bundled, solves the RNG from item throws.

Licensed under the **GNU AGPL-3.0**.
