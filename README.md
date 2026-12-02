# Enchant Cracker

A **client-side-only** NeoForge mod for Minecraft 1.21.1 that lets you choose which
enchantments you get from an enchanting table. It works out the hidden enchantment seed and
your player's RNG state, then tells you the exact steps (how many items to throw, which slot
to use for a dummy enchant, which slot gives the result you asked for).

Servers don't need the mod. It registers no network channels, so it can join vanilla servers.

> **Status:** early development. Done so far: the project skeleton, the simulation core (an
> exact model of the enchanting table, checked against the real game), cracking the
> enchantment seed, and cracking and following the player RNG. Planning is not implemented yet. See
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

Each enchant draws the next seed from your player's random number generator on the server.
Once the seeds of two enchants in a row are known, the mod recovers that generator's full state
(`Player RNG cracked.`). From then on it predicts every enchantment seed in advance
(`Seed (predicted from your RNG): <seed>`), so later seeds need no cracking at all.

It follows the generator through everything it knows about: enchants and item throws (the drop
key, throwing from inventory screens, creative-inventory drops). Other things also use it
(taking damage, potion effects, sprinting, swimming, eating; see `docs/MECHANICS.md` §5). The
next enchant checks the prediction: if the seed differs, the mod says so and needs two more
enchants. Dying or leaving the End gives you a new player entity and a new generator.
Blocking your own RNG-using actions while cracked is planned for a later phase.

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
| `/enchcrack debug rng` | Singleplayer only: compare the prediction with the real state on the integrated server |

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

## License

GNU Affero General Public License v3.0, see [`LICENSE`](LICENSE).

## Credits

* **Earthcomputer**: the original [EnchantmentCracker](https://github.com/Earthcomputer/EnchantmentCracker)
  (MIT) and the enchantment/RNG cracking features of
  [clientcommands](https://github.com/Earthcomputer/clientcommands) (LGPL-3.0). This mod uses
  their ideas; no clientcommands code is copied, and everything here is written from the
  vanilla source.
* **LattiCG** by Matthew Bolan (mjtb49) and contributors, MIT, for lattice-based LCG
  cracking. It will be bundled with its license notice once the throw-based RNG crack is added.
