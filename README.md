# Enchant Cracker

A **client-side-only** NeoForge mod for Minecraft 1.21.1 that lets you choose which
enchantments you get from an enchanting table. It works out the hidden enchantment seed and
your player's RNG state, then tells you the exact steps (how many items to throw, which slot
to use for a dummy enchant, which slot gives the result you asked for).

Servers don't need the mod. It registers no network channels, so it can join vanilla servers.

> **Status:** all planned features are in: an exact model of the enchanting table (checked
> against the real game), cracking the enchantment seed, cracking and following the player RNG
> (from enchants or item throws), planning, the RNG guard, and server-compatibility checks. See
> [`docs/MECHANICS.md`](docs/MECHANICS.md) for the game mechanics this is built on.

## Requirements

| | |
|---|---|
| Minecraft | 1.21.1 |
| NeoForge | 21.1.268 or newer 21.1.x |
| Java | 21 (Gradle downloads it automatically if missing) |

## Building

```bash
./gradlew build
```

The mod jar is written to `build/libs/enchcrack-<version>.jar`. `build` also runs the unit
tests. To run only the tests:

```bash
./gradlew test
```

The first build downloads and decompiles Minecraft, which takes a few minutes.

Some tests start a real headless Minecraft server in a temporary directory. The largest drives
vanilla's enchanting table with real bookshelves and checks that the simulator predicts every
cost, hint and applied enchantment. Rough single-thread timings are available with:

```bash
./gradlew test -Pbenchmarks --tests '*Benchmark'
```

## Running in development

```bash
./gradlew runClient
```

This starts a development client with the mod loaded. Game files go in `run/`.

To work in an IDE, import the project as a Gradle project (IntelliJ IDEA or Eclipse).
ModDevGradle sets up the run configurations and the decompiled Minecraft sources.

### Scripted in-game checks

`src/devharness` is a small development-only mod that is never packaged into the release jar.
Given a script, it creates a throwaway flat creative world, runs commands, checks the chat
output, writes `run-harness/harness-result.txt` and quits:

```bash
scripts/run-harness.sh harness/phase1-smoke.txt
```

The exit code is 0 only if every check passed. Without a display, the script uses `xvfb-run`
and Mesa's software OpenGL renderer. Script syntax is documented in
`src/devharness/java/dev/alex/enchcrack/devharness/HarnessMod.java`.

| Script | Where it runs | What it checks |
|---|---|---|
| `harness/phase1-smoke.txt` | singleplayer | commands are registered and run client-side |
| `harness/phase3-singleplayer.txt` | singleplayer (a NeoForge server) | the full seed sent by the server is reported and matches the real one |
| `harness/phase3-vanilla.txt` | a vanilla server | the seed is cracked from the table and matches the real one, at two bookshelf counts and with rapid item swaps |
| `harness/phase4-singleplayer.txt` | singleplayer | the cracked RNG state equals the server's after two enchants and after item throws; the predicted seed is right |
| `harness/phase4-vanilla.txt` | a vanilla server | two cracked seeds crack the RNG; after throws, the predicted seed equals the server's |
| `harness/phase5-singleplayer.txt` | singleplayer | the RNG is cracked from 8 throws; three chained plans (sword, book, pickaxe without Silk Touch) give what was asked |
| `harness/phase5-vanilla.txt` | a vanilla server | throw crack and a plan; the resulting seed equals the server's |
| `harness/phase6-singleplayer.txt` | singleplayer | the guard blocks drops, sprinting and screen throws with no desync; damage makes the RNG uncertain; re-crack; bypass |
| `harness/phase7-singleplayer.txt` | singleplayer | a forced misprediction marks the server incompatible and turns planning off |
| `harness/phase7-server.txt` | a vanilla server | joins, throw crack, the guard blocks drops and sprinting, the first prediction verifies the server |
| `harness/phase7-server-mismatch.txt` | a vanilla server | an uncounted RNG use before the first prediction marks the server incompatible |
| `harness/phase7-paper.txt` | Paper (`vanilla-server.sh --accept-eula --paper`) | brand warning; the throw crack fails; no planning |

Scripts for a vanilla server need one running. `scripts/vanilla-server.sh` downloads the
official 1.21.1 server, checks its SHA-1 and starts it with a fresh flat world, offline mode and
the dev player as operator. Running it means accepting
[Mojang's EULA](https://aka.ms/MinecraftEULA), which the flag confirms:

```bash
scripts/vanilla-server.sh --accept-eula
```

Then, in another terminal:

```bash
scripts/run-harness.sh harness/phase3-vanilla.txt localhost:25565
```

To test with a laggy connection, put `scripts/latency-proxy.py` in between, for example
`scripts/latency-proxy.py 25566 25565 150` for a 300 ms round trip, and connect the harness to
`localhost:25566`.

## Installing

Put `enchcrack-<version>.jar` into the `mods` folder of a NeoForge 1.21.1 **client**. Don't
install it on servers; it does nothing there.

## Cracking the enchantment seed

Open an enchanting table and put in any item it can enchant. The mod reads what the table
shows and works out your enchantment seed, usually from the first item. If it needs more, it
says in chat what to do next, for example "put in the Book" or "set the bookshelves to 7, then
put the Diamond Sword back in". When it has the seed it says `Seed cracked: <seed>`.

* On **vanilla servers** (and other servers without NeoForge) the client is only sent 16 of
  the seed's 32 bits, so the rest is searched: 65,536 candidates, a few milliseconds.
* On **NeoForge servers** (and in singleplayer) the full seed is sent, so nothing needs
  cracking. The table only double-checks it.
* If a server sends fake seed bits, the mod notices after two contradictions and searches all
  4 billion seeds instead. That needs about three setups with different bookshelf counts and
  takes several seconds each. Progress shows above the hotbar; `/enchcrack seed cancel` stops it.

Enchanting changes the seed; the mod notices and starts again.

## Cracking the player RNG

Your enchantment seeds come from your player's random number generator on the server. The mod
can recover that generator's full state in two ways (`Player RNG cracked.`):

* **Throwing items** (fastest): hold a stack, stand still, and run `/enchcrack rng throw`. It
  throws 8 items; their flight directions leak the generator's output, and
  [LattiCG](https://github.com/mjtb49/LattiCG) solves for the state in a couple of seconds.
* **Enchanting twice**: once the seeds of two enchants in a row are known, the state follows.

From then on it predicts every enchantment seed in advance
(`Seed (predicted from your RNG): <seed>`), so later seeds need no cracking at all.

It follows the generator through everything it knows about: enchants and item throws (the drop
key, throwing from inventory screens, creative-inventory drops). Other things also use it
(taking damage, potion effects, sprinting, swimming, eating; see `docs/MECHANICS.md` §5). The
next enchant checks the prediction: if the seed differs, the mod says so and needs two more
enchants. Dying or leaving the End gives you a new player entity and a new generator.
Every item you throw while it's cracked is checked too: if it flies differently than
predicted, the mod marks the RNG uncertain.

### The RNG guard

While the RNG is known, the mod stops your own actions that would use it, before your client
carries them out (so nothing gets out of sync), and says so above the hotbar:

* dropping items (Q, Ctrl+Q), throwing them out of inventory screens or clicking outside them
  with an item (the mod's own planned throws still go through)
* starting to sprint
* eating, equipping armor (right-click or armor slots), shooting a loaded crossbow, throwing a
  wind charge, taking an anvil result

Things you can't simply not do make the RNG **uncertain** instead: taking damage, being in
water, lava or fire, having a potion effect with particles, walking on amethyst. While it's
uncertain, `/enchcrack want` refuses to plan. Enchant once (if the seed comes out as predicted,
it's confirmed) or run `/enchcrack rng throw` to re-crack it.

`/enchcrack guard bypass` lets blocked actions through; they then make the RNG uncertain (except
throws, which are counted exactly). `guard.rngGuard = false` in the config turns the guard off.

## Getting the enchantments you want

```
/enchcrack want diamond_sword with sharpness 5 with unbreaking 3
/enchcrack want book exactly mending          (only if the table can give it; it can't, and says so)
/enchcrack want diamond_pickaxe with efficiency 4 without silk_touch --simulate
```

`with E [L]` needs E at level L or higher, `without E` forbids E, and `exactly E [L]` needs E
(at exactly L if given) and nothing besides the enchantments you named. Tab completion suggests
items, enchantments from the server's registry, and levels.

The mod finds the plan with the fewest item throws (then the lowest level cost), prints it, and
throws the items for you from the selected hotbar slot (`--simulate` only prints):

```
1. Throw 11 items.
2. Enchant any other item in slot 1 (it only advances the seed).
3. Enchant the Book in slot 2 with 15 bookshelves (19 levels).
```

The bookshelf count is fixed (15 by default) unless `planner.varyBookshelves` is on. After the
enchant, the next seed is predicted too, so you can ask again right away.

## Server compatibility

* **Vanilla servers** (and NeoForge, Fabric, Forge servers without RNG-changing mods) work.
* **Paper and its forks** share one random generator between all entities, so your RNG moves
  whenever any mob does something and can't be predicted. On Paper 1.21.1 with default
  settings the throw crack finds no state, as expected. The mod warns when the server brand is
  Paper-based (or a proxy, which hides the real server), but the brand is only a hint: Purpur,
  for example, can turn the shared generator off.
* **The first prediction decides.** After a crack, the next enchant's seed is predicted and
  compared with what the server sends. If it's right, the server is verified. If it's wrong
  although nothing detectable used your RNG, the server is marked incompatible and
  `/enchcrack want` is off until you reconnect. (Anything that silently uses your RNG before
  that first check, such as an admin `/give` playing a pickup sound, has the same effect.)

## Commands

All commands are client commands under one root. They run locally and are never sent to the
server.

| Command | What it does |
|---|---|
| `/enchcrack` or `/enchcrack help` | List the commands |
| `/enchcrack status` | Show the mod version, settings and cracking state |
| `/enchcrack seed` | Show the enchantment seed cracking state |
| `/enchcrack seed reset` | Forget the table readings and start over |
| `/enchcrack seed cancel` | Stop a running seed search |
| `/enchcrack seed fullsearch <true\|false>` | Ignore the seed bits the server sends and search all seeds |
| `/enchcrack rng` | Show the player RNG state and the next enchantment seed |
| `/enchcrack rng throw [count]` | Throw items from the selected slot and crack the RNG from them (default 8) |
| `/enchcrack guard [bypass]` | Show the RNG guard status, or toggle letting blocked actions through |
| `/enchcrack want <item> (with\|without\|exactly) <enchantment> [level] ... [--simulate]` | Plan an enchant and throw the items for it |
| `/enchcrack debug rng` | Singleplayer only: compare the prediction with the real state on the integrated server |
| `/enchcrack debug consume <steps>` | Singleplayer only: use the real player RNG behind the mod's back (to test mispredictions) |

## Configuration

Settings are in `config/enchcrack-client.toml`. You can also edit them in game via
**Mods → Enchant Cracker → Config**.

| Setting | Default | Meaning |
|---|---|---|
| `enabled` | `true` | Master switch. |
| `guard.rngGuard` | `true` | While your RNG is cracked, block your own actions that would change it (dropping items, sprinting, ...). |
| `planner.throwsPerTick` | `1` | Items thrown per game tick when a plan runs automatically (1–20). |
| `planner.varyBookshelves` | `false` | Allow plans that ask you to change the bookshelf count. |
| `planner.bookshelfCount` | `15` | Bookshelf count assumed when `varyBookshelves` is off. |
| `planner.maxThrows` | `2000` | The most item throws a plan may ask for. |

## License

GNU Affero General Public License v3.0, see [`LICENSE`](LICENSE).

## Credits

* **Earthcomputer**: the original [EnchantmentCracker](https://github.com/Earthcomputer/EnchantmentCracker)
  (MIT) and the enchantment/RNG cracking features of
  [clientcommands](https://github.com/Earthcomputer/clientcommands) (LGPL-3.0). This mod uses
  their ideas; no clientcommands code is copied, and everything here is written from the
  vanilla source.
* **LattiCG** by Matthew Bolan (mjtb49) and contributors, MIT, for lattice-based LCG
  cracking. Bundled in the mod jar (jar-in-jar); its license is in
  `META-INF/licenses/LattiCG-LICENSE.txt`. The jar is vendored in `libs/maven` because its Maven
  host is unreliable.
