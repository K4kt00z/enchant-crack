# Enchant Cracker: game mechanics reference (Phase 0)

**Target:** Minecraft 1.21.1, NeoForge 21.1.268, Mojang mappings with Parchment 2024.11.17.

**Source:** decompiled with ModDevGradle (`gradle createMinecraftArtifacts`, sources jar
`build/moddev/artifacts/neoforge-21.1.268-sources.jar`). Everything below was read from that
source. Line numbers refer to that jar and are only a navigation aid.

Notation: one **step** is one LCG state transition, i.e. one call to `next(bits)`.

---

## 1. The player's enchantment seed

| What | Where |
|---|---|
| Field | `Player#enchantmentSeed` (`protected int`, Player.java:180) |
| Getter | `Player#getEnchantmentSeed()` |
| Changed on enchant | `Player#onEnchantmentPerformed(ItemStack, int)`: `this.enchantmentSeed = this.random.nextInt();` (Player.java:1757). `ServerPlayer#onEnchantmentPerformed` only calls `super` plus advancement/stat bookkeeping. The only caller is `EnchantmentMenu#clickMenuButton`. |
| Saved | NBT tag `"XpSeed"`, written in `Player#addAdditionalSaveData`, read in `Player#readAdditionalSaveData` |
| On load | `if (enchantmentSeed == 0) enchantmentSeed = this.random.nextInt();` (Player.java:831). This consumes 1 step of the new entity RNG at login. |
| On respawn | `ServerPlayer#restoreFrom` copies `enchantmentSeed` to the new player entity, always, including after death. |

**Your expectation is confirmed.** In normal play the seed changes only in `onEnchantmentPerformed`,
via `random.nextInt()` (one 32-bit draw, 1 step).

Edge cases:

* **A brand-new player has seed 0** until their first enchant or first re-login. Nothing initialises
  the field in the constructor, and `readAdditionalSaveData` isn't called for a fresh player.
* **The seed survives death and relogging; the entity RNG does not.** Every `ServerPlayer` is a new
  `Entity`, and `Entity#random = RandomSource.create()` seeds from
  `RandomSupport.generateUniqueSeed()` (a nanoTime-based uniquifier). Death or respawn, leaving the
  End (which respawns the player), and reconnecting all produce a fresh, unknown RNG. The tracker
  must drop to `UNCRACKED` on all of them. A dimension change through a portal keeps the same
  entity in 1.21.1.

## 2. How the enchanting table derives costs and clues

`EnchantmentMenu#slotsChanged(Container)` runs **server-side only**. The client's menu is built with
`ContainerLevelAccess.NULL`, so `access.execute` is a no-op and the client never computes anything;
it just displays synced data slots.

Inputs: `seed = enchantmentSeed` (int), item stack, bookshelf power `j`.

### 2.1 Bookshelf power
* `EnchantingTableBlock.BOOKSHELF_OFFSETS`: every `(x, y, z)` with `x, z ∈ [-2, 2]`, `y ∈ [0, 1]` and
  `|x| == 2 || |z| == 2`, giving 32 positions (a 5×5 ring on two layers).
* `isValidBookShelf(level, tablePos, offset)` checks two things. First,
  `state(tablePos + offset).getEnchantPowerBonus(...) != 0`; on NeoForge the default is 1 if the block
  is in `#minecraft:enchantment_power_provider`, else 0. Second, the block **halfway** in between,
  `tablePos + (offset.x / 2, offset.y, offset.z / 2)` with Java integer division, must be in
  `#minecraft:enchantment_power_transmitter`.
* `j` is a **float** sum of `getEnchantPowerBonus` over the valid positions, then cast with `(int) j`.
  `getEnchantmentCost` clamps it to 15. Modded blocks can return fractional or larger bonuses, so the
  client-side count should use the same NeoForge method on the client's block states.

### 2.2 Costs: RNG stream A, `random.setSeed((long) seed)`
`random` is a per-menu `LegacyRandomSource` (`RandomSource.create()`). `setSeed` scrambles the seed:
`state = (seed ^ 0x5DEECE66D) & (2^48 - 1)`. **The int seed is sign-extended to long first.**

For `k = 0, 1, 2`, in order, `EnchantmentHelper#getEnchantmentCost(random, k, power, stack)` does:
```
ench = stack.getEnchantmentValue();  if (ench <= 0) return 0   // no RNG consumed
power = min(power, 15)
j = random.nextInt(8) + 1 + (power >> 1) + random.nextInt(power + 1)
k==0: max(j / 3, 1)      k==1: j * 2 / 3 + 1      k==2: max(j, power * 2)
```
That is 2 `nextInt(bound)` calls per slot, 6 in total. `nextInt(8)` is always 1 step (power of two).
`nextInt(power + 1)` is 1 step except in the rare rejection case (§4).
After that: `if (costs[k] < k + 1) costs[k] = 0`, then the NeoForge event
`EventHooks.onEnchantmentLevelSet(...)` lets **server-side** mods override the cost. That can't
happen on vanilla servers; the empirical check in Phase 7 catches it.

### 2.3 Enchantment list: RNG stream B_l, `random.setSeed((long)(seed + l))`
`EnchantmentMenu#getEnchantmentList(registryAccess, stack, slot l, cost)`:
1. `random.setSeed((long)(seed + slot))`. The addition is **int** addition, so it wraps at
   `Integer.MAX_VALUE`, and the result is then sign-extended.
2. Takes the `#minecraft:in_enchanting_table` tag from the `ENCHANTMENT` registry. If the tag is
   missing, the list is empty.
3. `EnchantmentHelper#selectEnchantment(random, stack, cost, tag.stream())` does:
   ```
   e = stack.getEnchantmentValue(); if (e <= 0) return []
   level = cost + 1 + nextInt(e/4 + 1) + nextInt(e/4 + 1)
   f = (nextFloat() + nextFloat() - 1) * 0.15
   level = clamp(round(level + level * f), 1, MAX)
   avail = getAvailableEnchantmentResults(level, stack, stream)
   if avail non-empty:
       pick = WeightedRandom.getRandomItem(random, avail)        // nextInt(totalWeight)
       while (nextInt(50) <= level):
           filterCompatibleEnchantments(avail, last picked)
           if avail empty: break
           pick another (nextInt(totalWeight))
           level /= 2
   ```
   * `getAvailableEnchantmentResults`: in **tag stream order**, keep the enchantments where
     `stack.isPrimaryItemFor(holder)`. On NeoForge, `IItemExtension#isPrimaryItemFor` defaults to:
     a book → true; otherwise `supportsEnchantment(stack, ench)`, which defaults to
     `ench.isSupportedItem(stack)` (the `supported_items` holder set), **and** (`primary_items` is
     absent or the stack is in it). For each kept enchantment, scan levels from `maxLevel` down to
     `minLevel` and take the first level `i` with `minCost(i) <= level <= maxCost(i)`, where
     `Cost.calculate(i) = base + perLevelAboveFirst * (i - 1)`.
   * `WeightedRandom.getRandomItem`: `nextInt(sum of weights)`, then walk the list subtracting
     weights. **List order matters**, and it is the tag's iteration order.
   * `filterCompatibleEnchantments`: removes `x` when `!Enchantment.areCompatible(last, x)`, i.e.
     same holder, or either one's `exclusive_set` contains the other.
4. If `stack.is(Items.BOOK) && list.size() > 1`: `list.remove(random.nextInt(list.size()))`.

### 2.4 Clue
Back in `slotsChanged`, after **all three costs** are computed, for each `l` with `costs[l] > 0`:
`list = getEnchantmentList(...)`, which reseeds to stream B_l. If the list is non-empty,
`clue = list.get(random.nextInt(list.size()))`, **continuing stream B_l** right after step 4 above.
* `enchantClue[l] = registry.asHolderIdMap().getId(enchantment)`, the int network id in the
  enchantment registry.
* `levelClue[l] = level`.

### 2.5 What gets applied
`clickMenuButton(player, id)` calls `getEnchantmentList(..., id, costs[id])` again with the **same**
seed. That gives the same list the clue was drawn from, and the whole list is applied. Then:
`player.onEnchantmentPerformed` (which advances the seed: **1 step of the player RNG**),
the lapis is consumed, and `enchantmentSeed` is resynced and `slotsChanged` recomputes.
Requirements checked: lapis count ≥ id + 1, `costs[id] > 0`, XP level ≥ id + 1 and ≥ cost (unless
creative). XP removed = **id + 1 levels**, not the displayed cost.

The table's sound uses the **level** RNG, not the player's.

## 3. What the client receives

`EnchantmentMenu` registers 10 data slots in this order:

| idx | slot |
|---|---|
| 0–2 | `costs[0..2]` |
| 3 | **`enchantmentSeed`** |
| 4–6 | `enchantClue[0..2]` (enchantment registry id, −1 = none) |
| 7–9 | `levelClue[0..2]` |

Sync goes through `AbstractContainerMenu#broadcastChanges` → `ServerPlayer`'s
`ContainerSynchronizer#sendDataChange` / `sendInitialData` → `broadcastDataValue`:

* **Vanilla server, or any server without NeoForge:** `ClientboundContainerSetDataPacket`. The
  encoding is `writeByte(containerId)`, `writeShort(id)`, `writeShort(value)`, and the client
  decodes with `readShort()`. **Values are truncated to 16 bits and sign-extended.**
* **NeoForge server whose client has the `neoforge:advanced_container_set_data` channel**
  (including singleplayer on NeoForge): `AdvancedContainerSetDataPayload(byte, short, VarInt value)`
  sends the **full 32-bit value**. The channel is registered `.optional()`, so a vanilla client
  never sees it.

Client side: `ClientPacketListener#handleContainerSetData` → `menu.setData(id, value)`.
`EnchantmentScreen` reads `menu.getEnchantmentSeed()` for its galactic-alphabet text.

**Seed bits the client learns directly:**
* Vanilla server: the **low 16 bits** of the seed, `(int)(short) seed`. Only the high 16 bits are
  unknown, so **the seed search space is 2^16 = 65,536 candidates**, not 2^32. Costs and clues then
  pin down the right candidate.
* NeoForge server: **all 32 bits**, so no seed cracking is needed at all.

Costs and clue ids are small and fit in a short. They arrive on menu open (`sendInitialData`) and
whenever a value changes. The seed slot is resent after every enchant.

## 4. The player's entity RNG

`Entity#random` is `protected final RandomSource random = RandomSource.create();`, and
`RandomSource.create()` returns `new LegacyRandomSource(RandomSupport.generateUniqueSeed())`. **Your
expectation is confirmed:** it is the java.util.Random LCG.

`LegacyRandomSource`:
* state: 48 bits; `setSeed(s)`: `state = (s ^ 0x5DEECE66D) & (2^48 - 1)`
* `next(bits)`: `state = (state * 0x5DEECE66D + 0xB) & (2^48 - 1)`; returns `(int)(state >>> (48 - bits))`
* The state is an `AtomicLong` with compare-and-set; concurrent use throws. It is not thread-safe.

`BitRandomSource` defaults, with the steps each call consumes:

| call | definition | steps |
|---|---|---|
| `nextInt()` | `next(32)` | 1 |
| `nextFloat()` | `next(24) * 2^-24` | 1 |
| `nextBoolean()` | `next(1) != 0` | 1 |
| `nextInt(n)`, n a power of two | `(n * (long) next(31)) >> 31` | 1 |
| `nextInt(n)`, other n | `do { r = next(31); v = r % n } while (r - v + n - 1 < 0)` | ≥1; retries with probability `(2^31 mod n) / 2^31` |
| `nextLong()` | `(next(32) << 32) + next(32)` | 2 |
| `nextDouble()` | `((next(26) << 27) + next(27)) * 1.110223E-16F` | 2 |
| `nextGaussian()` | Marsaglia polar, 2 `nextDouble` per attempt; caches the 2nd value | 4 × attempts, or 0 when cached |

`nextInt()` returns the **top 32 bits** of the new state and leaves 16 bits unknown. Two consecutive
seeds `s1, s2` with nothing in between give `state1 = (s1 << 16) | x` for `x ∈ [0, 2^16)`; step once
and check that `(int)(state2 >>> 16) == s2`. That is the Phase 4 baseline, and it is a 2^16 search.

## 5. Server-side consumers of the player's entity RNG

Method: I grepped all `this.random.*` in `Entity`/`LivingEntity`/`Player`/`ServerPlayer` and all
`*.getRandom()` call sites whose receiver can be a player, then followed each to its trigger.
Ticking for the player runs `ServerGamePacketListenerImpl#tick → ServerPlayer#doTick →
Player#tick → LivingEntity#tick → Entity#baseTick` **once per server tick**, so per-tick consumers
run on the server. `level.addParticle` is a no-op on `ServerLevel`, but its RNG arguments are still
evaluated. Sounds played through `Level#playSound` / `playSeededSound` use the **level's** RNG, so
footsteps, eating-finish burps, drinking sounds and the enchanting-table sound are harmless.

### (a) Triggered by a client action the mod could block

| Action | Code path | Steps |
|---|---|---|
| **Drop key (Q / Ctrl+Q)** | `ServerGamePacketListenerImpl` `DROP_ITEM`/`DROP_ALL_ITEMS` → `ServerPlayer#drop(boolean)` → `CommonHooks#onPlayerTossEvent` → `Player#drop(stack, false, true)` | 4 (4× nextFloat); 0 if the hand is empty |
| **Throw from an inventory screen** (Q over a slot, Ctrl+Q, click outside the window) | `AbstractContainerMenu#doClick` `ClickType.THROW` / slot −999 → `player.drop(stack, true)` → same | 4 per stack thrown |
| Closing a screen while holding an item, or a crafting/enchanting grid returning items with a full inventory | `AbstractContainerMenu#removed` / `clearContainer` → `drop` | 4 per dropped stack |
| **Sprinting** | `Entity#baseTick` → `spawnSprintParticle` when `canSpawnSprintParticle()` (sprinting, not in a fluid, not crouching or spectator) **and** the block under the feet doesn't have render shape INVISIBLE | 4 per tick (2× nextDouble). It depends on the ground, so sprint-jumping is unpredictable. |
| **Entering water / splashing** | `Entity#doWaterSplashEffect`: sound 2 steps, then `1 + width*20` bubble iterations (3 nextDouble each) and the same number of splash iterations (2 nextDouble). Player width 0.6 gives 13 iterations | 2 + 13×6 + 13×4 = **132** |
| Swimming / moving in water | `Entity#playSwimSound` (distance-based) | 2 each |
| Stepping on an amethyst block | `Entity#playAmethystStepSound` (at most once every 20 ticks) | 1 |
| **Eating** | `LivingEntity#triggerItemUseEffects(stack, n)` while using, past 21.875% of the duration, every 4 ticks: n=5; on completion: n=16. Per call: `spawnItemParticles` is 3 nextFloat per particle (+`Math.random`, which is not ours), then sound `nextInt(2)` + 2× nextFloat | 3n + 3 per trigger (18 while eating, 51 on finish) |
| Food with possible effects | `LivingEntity#addEatEffect` | 1 per listed effect |
| Chorus fruit | `ChorusFruitItem#finishUsingItem`: up to 16 attempts × (nextDouble, nextInt(16), nextDouble) | 5 per attempt, variable |
| Drinking (potions, milk, honey) | `triggerItemUseEffects` DRINK uses the level RNG | 0 |
| **Equipping armor, elytra, a shield, a carved pumpkin or a head** (right-click, or placing it into an armor/offhand slot) | `LivingEntity#onEquipItem` → `playSeededSound(..., this.random.nextLong())` when the item is `Equipable` for that slot and the player isn't silent or spectating | 2 |
| Using an anvil (survival) | `AnvilMenu#onTake`: `player.getRandom().nextFloat() < breakChance` | 1 |
| Shooting a crossbow | `CrossbowItem` `getShotPitch(shooter.getRandom(), index)` | 1 per projectile after the first (Multishot: 2) |
| Throwing a wind charge | `WindChargeItem#use` pitch | 1 |
| Picking up XP with a damaged Mending item | `ExperienceOrb#repairPlayerItems` → `EnchantmentHelper#getRandomItemWith` → `Util.getRandomSafe` | 1 per repair round when the candidate list isn't empty; can repeat |
| Enchanting | `onEnchantmentPerformed` | 1, the step we *want* |
| Respiration underwater | `LivingEntity#decreaseAirSupply` nextDouble when the oxygen bonus is > 0 | 2 per tick |
| Leaving fire into water | `Entity#playEntityOnFireExtinguishedSound` | 2 |

### (b) Triggered by the world

| Event | Code path | Steps |
|---|---|---|
| **Taking damage** (mobs, fall, fire, lava, drowning, cactus, …) | `LivingEntity#hurt` → `playHurtSound` → `makeSound` → `getVoicePitch` | 2 per damaging hit |
| Lava contact | `Entity#lavaHurt` (on a successful hurt) | +1, on top of the hurt sound |
| Death | `getDeathSound` pitch; then the entity is replaced anyway | n/a, reset |
| **Active mob effects with visible particles** (potions, beacons, conduit, …) | `LivingEntity#tickEffects`: `nextInt(i*j)` every tick (i = 4 or 15, j = 1 or 5); on a hit, `Util.getRandom(list)` + `getRandomX/Y/Z` | 1 per tick, +7 on a hit |
| Drowning | `CommonHooks#onLivingBreathe` (NeoForge replaces the vanilla air logic): air reaches −20 → 8×(6 nextDouble) | 96 |
| Stuck inside a block | `Entity#moveTowardsClosestSpace` | 1 |
| Entity cramming | `LivingEntity#pushEntities` `nextInt(4)` when over the cramming limit | 1 per tick |
| Soul Speed on soul sand/soil | enchantment `tick` / `location_changed` effects: `SpawnParticlesEffect` and `PlaySoundEffect` use `entity.getRandom()` | several per tick |
| Data-driven enchantment effects where the player is the affected entity (`spawn_particles`, `play_sound`, `damage_entity` (Thorns hitting the player), `apply_mob_effect`, and `remove_binomial` / random value effects in `damage_protection` and similar entity/damage-filtered components) | `Enchantment#modify*`, `effects/*#apply` | variable |
| Infested / Oozing / Weaving / Wind Charged on the player | `MobEffect` hooks (`onMobHurt` / `onMobRemoved`) | variable |
| Advancement XP reward | `AdvancementRewards#grant` pickup-sound pitch | 2 |
| `/give` to the player | `GiveCommand` pickup-sound pitch | 2 |
| Shearing a NeoForge `IShearable` with the player as the shearing entity | `IShearable` drop spread | variable |

**Not consumers in 1.21.1** (verified):
* Unbreaking and all durability use `EnchantmentHelper#processDurabilityChange`, which takes the
  **level** RNG (`Enchantment#modifyItemFilteredCount` uses `level.getRandom()`).
* Frost Walker's `replace_disk` uses a `simple_state_provider`, which doesn't consume randomness.
* Enchantment loot-condition randomness (`random_chance`) comes from `LootContext`, which uses the
  level RNG.
* Item pickup sounds play on the client.
* Projectiles (bows, snowballs, tridents) use their **own** entity RNG; their throw sounds use the
  level RNG.

**Caveat:** this list is complete for vanilla code I could trace, but the game has hundreds of RNG
call sites, and NeoForge or server mods can add more. In Phase 6 I propose a singleplayer **audit
harness**: on every server tick, compare the oracle state from the integrated server against the
predicted state and log the first divergence with a stack trace. Any consumer I missed shows up
immediately.

## 6. Item throws

**One throw (Q) is exactly 4 player-RNG steps.** `Player#drop(stack, dropAround=false, true)`:
```
f5 = nextFloat() * 2π           // step 1 (u1)
f6 = 0.02 * nextFloat()         // step 2 (u2)
vx = -sin(yaw)*cos(pitch)*0.3 + cos(f5)*f6
vy = -sin(pitch)*0.3 + 0.1 + (nextFloat() - nextFloat())*0.1   // steps 3, 4 (u3, u4)
vz =  cos(yaw)*cos(pitch)*0.3 + sin(f5)*f6
```
(`Mth.sin`/`cos` are table lookups and can be reproduced exactly.) The `ItemEntity` constructor's
own `nextDouble` calls use the **level** RNG, and its bob offset uses the item's **own** RNG. Death
drops use `dropAround=true`, which is 2 steps, but death resets the RNG anyway.

**Does the velocity leak the outputs? Yes, partially.** The item is added through `addFreshEntity`,
and the spawn packet is `ClientboundAddEntityPacket`, with velocity encoded as
`(short)(int)(clamp(v, -3.9, 3.9) * 8000)`. That is truncation toward zero, a resolution of
1/8000 = 1.25e-4. Later corrections use `ClientboundSetEntityMotionPacket` with the same encoding.
The item entity type has `updateInterval(20)`.
* The client knows yaw and pitch exactly, because it sent them, so it can subtract the deterministic
  part of the velocity.
* `(cos f5 * f6, sin f5 * f6)` is a vector of length ≤ 0.02, which is ≤ 160 quantization units. From
  it we recover u2 to about 1/160 (~7 bits) and the angle u1 to ~1/(2π·r), i.e. up to ~9–10 bits
  when r is large.
* `(u3 - u4) * 800` gives one linear combination of u3 and u4 to ~1/800 (~9.6 bits).
* That is roughly **17–27 bits per throw**, as interval constraints on the top 24 bits of 4
  consecutive LCG states. This is the classic lattice-reduction setting: ~3–4 throws carry 48 bits
  of information, and a few more make the solution unique.

Before relying on this I still have to verify, in-game, that the spawn packet carries the
**un-ticked** spawn velocity. I expect it does, because tracking pairing happens inside
`addFreshEntity` before the entity's first tick. I also need to check whether item merging or a
later motion packet interferes. Prior art: clientcommands cracks from throws using the LattiCG
library; its license needs checking before any use.

## 7. Data-driven enchantment selection

* **Registry:** `Registries.ENCHANTMENT` is a datapack registry (`Enchantment.DIRECT_CODEC`) and is
  in `RegistryDataLoader.SYNCHRONIZED_REGISTRIES`, so **the client receives the server's enchantment
  registry**, including datapack changes. It arrives during the configuration phase, in the server's
  registry order. With "known packs", only data that differs from the client's built-in vanilla pack
  is sent, but entry order and ids still match the server. The clue ids are those network ids, so
  decode clues with the client's synced registry (`asHolderIdMap()`).
* **Tag:** `#minecraft:in_enchanting_table` → `#minecraft:non_treasure` → 35 entries in vanilla 1.21.1.
  Tags are synced to the client in `ClientboundUpdateTagsPacket`. **Iteration order matters for
  weighted picks**, so the simulator must stream the client's synced `HolderSet.Named`, never a
  re-sorted copy.
* **Per enchantment** (`EnchantmentDefinition`): `supported_items`, optional `primary_items`,
  `weight`, `max_level`, `min_cost`/`max_cost` (`base` + `per_level_above_first`), and
  `exclusive_set` (on `Enchantment`).
* **Item enchantability is not data-driven in 1.21.1.** `ItemStack#getEnchantmentValue` →
  `IItemExtension#getEnchantmentValue(stack)` → `Item#getEnchantmentValue()`: 0 by default;
  `TieredItem` uses `Tier#getEnchantmentValue`, `ArmorItem` uses `ArmorMaterial#enchantmentValue`
  (a built-in registry), and `BookItem` returns 1. `isEnchantable` requires max stack size 1 + a
  `MAX_DAMAGE` component and no existing enchantments; a book qualifies with count 1. It matches
  only when client and server have the same items. Server-only mods that change enchantability (or
  that use `onEnchantmentLevelSet`) are caught by the Phase 7 empirical check.
* Books: every enchantment is "primary" for `Items.BOOK`, and stream B_l removes one random entry
  when the list has more than one.

## Verification (Phase 2)

* `VanillaEnchantSim` (`src/main/java/dev/alex/enchcrack/sim`) implements §2 by calling vanilla's
  `EnchantmentHelper` with a seeded `LegacyRandomSource`. `VanillaEnchantSimMenuTest` checks it
  against the **real** `EnchantmentMenu` in a running server with real bookshelves: 68
  table-enchantable items × bookshelf counts 0–16, 20 and 32 × 18 seeds, including the overflow
  edges `Integer.MAX_VALUE`/`MIN_VALUE`. That is 23,256 menu states and 61,680 clues, plus
  20,862 real slot clicks whose applied enchantments are compared too. All match. Breaking the
  `(long)(seed + slot)` overflow or the book removal makes the test fail, so the test can detect
  these mistakes.
* `LcgRandom` reproduces `LegacyRandomSource` call for call, including `nextInt(n)` rejection
  sampling and `nextGaussian` (`LcgTest`). (`nextDouble`'s constant `1.110223E-16F` is exactly
  2^-53, so it also equals `java.util.Random#nextDouble`.)
* Single-thread cost of the simulator: full table 3.6–5.3 µs, costs only 0.13 µs, one seed over
  all 16 bookshelf counts 44 µs. That is fast enough for the seed crack (2^16 candidates) and for
  planner searches over thousands of throws, so there is no separate optimized reimplementation.

## Reading the table and cracking the seed (Phase 3)

* **The stale window.** When the player puts an item in, the client shows it at once, but the
  server's costs and clues for it arrive one round trip later. Costs don't depend on which
  item it is (only on the seed, the bookshelf power and enchantability > 0), so stale *costs*
  are harmless, but stale *clues* belong to the previous item. Such a reading doesn't simply
  fail: it rules out the true seed and can leave only wrong seeds that happen to fit. In
  `SeedSearchTest`, a single stale reading left only wrong candidates in 8 of 40 trials, which
  would be a confident wrong answer.
* **The barrier.** After every change to the table's slots, the client sends
  `ServerboundClientCommandPacket(REQUEST_STATS)` (what the vanilla Statistics screen sends).
  `ServerGamePacketListenerImpl#handleClientCommand` runs on the server thread, after the click
  that caused the change, and always answers with `ClientboundAwardStatsPacket`. The client
  handles packets in order, so when that answer is applied (a mixin on
  `ClientPacketListener#handleAwardStats`), the table data is current. A ping would not work:
  `handlePingRequest` answers straight from the network thread, before the click is
  processed. Tested through a proxy adding 150 ms each way, with items swapped every tick.
* **The server only recomputes when the table's slots change.** Changing bookshelves while an
  item sits in the table leaves the old costs on screen until the item is put back in. The
  client computes the power with vanilla's own `EnchantingTableBlock#isValidBookShelf` and
  `getEnchantPowerBonus` on its world, once when the slots change and again at the reading.
  If the two differ, it drops the reading.
* **Seed changes.** Only an enchant changes the seed in normal play. The client notices the
  enchant button click (mixin on `MultiPlayerGameMode#handleInventoryButtonClick`) and confirms
  it when the table's item comes back enchanted (the server may refuse a click). It also
  notices when the known seed bits change.
* **In game:** on a vanilla 1.21.1 server, the seed was cracked from a **single** table reading
  in every run and matched `/data get entity Dev XpSeed`. In singleplayer (NeoForge), the seed
  the server sent matched too. A brand-new player's seed is 0 in both, as §1 predicted.
* **Search sizes:** with the 16 leaked bits, one reading leaves 3.3 candidates on average, and
  following the advice cracks the seed in 1.55 readings on average. Searching all 2^32 seeds
  (if a server sends fake bits) takes about 13 s on 3 threads with three readings at different
  bookshelf counts.

## Cracking and following the player RNG (Phase 4)

* **Two seeds give the state.** `Player#onEnchantmentPerformed` sets the seed with
  `random.nextInt()`, the top 32 bits of the state right after that step. With seeds `s1` and
  `s2` and `k` known steps between the two enchants, try all 2^16 low halves of `s1`'s state,
  jump `k + 1` steps, and compare the top 32 bits with `s2` (`RngCrack`). A wrong guess
  survives with probability 2^-32, so there is practically always exactly one state. Only
  seeds drawn by enchants seen this session count: the seed a player logs in with came from an
  earlier entity's RNG.
* **Following it.** Known consumers advance the prediction: 1 step per enchant, 4 per item
  throw. Throws are counted at the client's request points: `LocalPlayer#drop(boolean)` (drop
  key), `MultiPlayerGameMode#handleInventoryMouseClick` (THROW clicks and clicks outside the
  window, mirroring `AbstractContainerMenu#doClick`) and `handleCreativeModeItemDrop`.
  Consumers the client can't see (§5 class b) are caught by the next enchant: its seed is
  predicted and checked against what the server sends. On a vanilla server that check covers
  16 bits, so a wrong prediction slips through with probability 2^-16.
* **Resets.** Death (respawn creates a new `ServerPlayer`) and leaving the End (the credits
  screen, then a respawn) reset the tracker. Portal travel keeps the same entity in 1.21.1.
* **In game:** in singleplayer, the cracked state equalled the integrated server's real state
  (read through the `LegacyRandomSource` accessor) after two enchants and after five drop-key
  throws, and the predicted seed was the real one. On a vanilla server, through a 300 ms round
  trip, two cracked seeds cracked the RNG and the predicted seed after three throws matched
  `/data get entity Dev XpSeed`.
* **Cracking from item throws (`rng/ThrowCrack`).** §6 holds in game: the spawn packet carries
  the un-ticked spawn velocity. The server used the rotation the client last sent
  (`LocalPlayer#yRotLast/xRotLast`); subtracting that part of the velocity leaves the kick
  `(cos f5 · f6, sin f5 · f6)` inside a 1/8000 box, which bounds `u1` (angle) and `u2` (length).
  `u3 - u4` only constrains a difference, which LattiCG's per-call ranges can't express, so it
  is used afterwards: every candidate is replayed and must reproduce all three velocity
  components exactly. 8 throws gave exactly one state in 40 of 40 simulated trials (about 2.3 s
  each) and in every in-game run, including a vanilla server through a 300 ms round trip.
  Thrown items are matched to throws by type, position (at the player, 0.3 below the eyes) and
  order. Throws made while cracked are also checked against the prediction.

## Planning (Phase 5)

* For `n = 0..maxThrows`: the dummy enchant after `n` throws draws
  `nextInt` from `skip(state, 4n)`; every slot (and bookshelf count, if allowed) is simulated
  for that seed. Before that, the current seed is tried with no throws and no dummy. The first
  `n` with a match wins, then the lowest level cost. The plan is refused if the RNG moved while
  it was computed.
* Requests the table can never satisfy (treasure enchantments such as Mending, enchantments the
  item can't take, levels above the maximum) are explained instead of searched.
* In game (singleplayer): three chained plans (diamond sword with Sharpness IV, book with
  exactly Unbreaking III, diamond pickaxe with Efficiency IV and without Silk Touch) gave
  exactly the planned enchantments, and the RNG still matched the server afterwards. On a
  vanilla server through a 300 ms round trip, a plan worked and the next seed matched
  `/data get entity Dev XpSeed`.

## The RNG guard (Phase 6)

Class (a) actions from §5 are stopped where the client would start them, so the client never
applies anything the server doesn't also see:

| Action | Hook | Why there |
|---|---|---|
| Drop key, Ctrl+Q | `LocalPlayer#drop` (HEAD, returns false) | before `removeFromSelected` and the packet |
| Q over a slot, click outside with an item | `MultiPlayerGameMode#handleInventoryMouseClick` (HEAD, cancel) | before the client's `clicked()` and the packet |
| Same, creative inventory | `ScreenEvent.KeyPressed.Pre` / `MouseButtonPressed.Pre`, using the screen's own `hasClickedOutside` | the creative screen changes its slots itself before telling the server |
| Starting to sprint | `LivingEntity#setSprinting(true)` on the local player (HEAD, cancel) | the client then never sends START_SPRINTING |
| Eating, chorus fruit, equipping armor, loaded crossbow, wind charge | `InputEvent.InteractionKeyMappingTriggered` (cancel) | before `useItem` |
| Armor/offhand slot clicks, shift-click of armor, anvil result | `handleInventoryMouseClick` (cancel) | as above |

Class (b) events are detected on the client each tick and mark the RNG uncertain: the player's
hurt time or health went down (hurt sound), in water or swimming (splash, swim sounds), in lava
or on fire, a visible mob effect (per-tick particle roll), standing on a
`#crystal_sound_blocks` block. These are heuristics: the next enchant's prediction check (or a
throw that flies differently than predicted) catches what they miss. Swimming and walking on
amethyst can't be blocked at the input level without taking movement away, so they are
detected rather than blocked.

In game (singleplayer): with the guard on, two drop-key presses, a sprint and two Q-over-slot
throws in a screen left the item stack and the RNG state exactly as before (0 steps followed,
still equal to the server's state). `/damage` made the RNG uncertain and planning was refused
until a throw re-crack.

## Server compatibility (Phase 7)

* **Brand:** `ClientCommonPacketListenerImpl#serverBrand()`, read once it is set after login.
  Paper, its forks and Spigot/Bukkit get a warning, as do proxies (BungeeCord, Waterfall,
  Velocity), which hide the backend's brand. The brand never decides anything.
* **Empirical check:** the first predicted enchantment seed after a crack is the test. If it is
  confirmed (the server's seed bits match: 16 bits on vanilla, 32 on NeoForge), the server is
  verified. If it is wrong while the tracker was still CRACKED (nothing detected in between),
  the server is marked incompatible and planning is refused until reconnecting. After
  verification, a miss only means something went uncounted, and the RNG is re-cracked.
* **Paper 1.21.1 (build 133, default config):** the throw crack finds no consistent state.
  Paper 1.21.1 has no config option for it, which fits a shared random generator for all
  entities being always on (I didn't confirm this in Paper's source). On this server the seed
  can still be cracked from the table (the seed slot is sent like vanilla), but the RNG can't be
  followed, so planning is unavailable.
* **In game:** vanilla server: verified by the first predicted enchant; a `/give` between the
  crack and that enchant (its pickup sound uses the player RNG, invisible to the client) marked
  it incompatible, as designed. Singleplayer: `/enchcrack debug consume 3` forced the same.

## Differences from the prompt's assumptions

1. **The client already knows 16 of the 32 seed bits** on vanilla servers, and **all 32** on NeoForge
   servers. Phase 3's brute force is only 2^16 candidates on vanilla, and is skipped entirely on
   NeoForge servers.
2. Costs and enchantment selection use **different RNG streams**: `setSeed(seed)` for costs and
   `setSeed(seed + slot)` for each slot's list. The clue is drawn from the slot's stream *after*
   selection, plus the book removal.
3. The seed also changes at **login when it is 0** (consuming 1 step), and new players start at 0.
4. Durability (Unbreaking) **no longer** consumes the player RNG in 1.21.x.
5. On NeoForge, bookshelf power is a float sum of `getEnchantPowerBonus`, and server mods can
   rewrite costs through `EnchantmentLevelSetEvent`.

## Prior art and licensing

* **clientcommands** (Earthcomputer): **LGPL-3.0**. Copying code would put those parts under LGPL
  obligations. Plan: write everything from the vanilla source myself and credit the ideas in the
  README. Its `PlayerRandCracker` counts (drop = 4, equip = 2, anvil = 1, crossbow = n-1,
  eat = 3 + 3n on ≤1.21.1) **agree with my source reading above**.
* **EnchantmentCracker** (Earthcomputer): MIT, the original 16-bit-leak + brute-force idea. Credit
  in the README.
* **LattiCG** (mjtb49 and the seedfinding fork; `com.seedfinding:latticg:1.07` on
  maven.latticg.com): **MIT**, checked in the LICENSE file of both repos. It will be used for the
  throw-based RNG crack in Phase 4, shipped inside the jar under a relocated package (two mods
  shipping the same package would crash NeoForge's module system), with its license notice.
  The Maven host returned intermittent 502s during checking, so the build should not depend on it
  being up (vendor the jar or fall back to a mirror).
