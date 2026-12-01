# Enchant Cracker

A **client-side-only** NeoForge mod for Minecraft 1.21.1 that lets you choose which
enchantments you get from an enchanting table. It works out the hidden enchantment seed and
your player's RNG state, then tells you the exact steps (how many items to throw, which slot
to use for a dummy enchant, which slot gives the result you asked for).

Servers don't need the mod. It registers no network channels, so it can join vanilla servers.

> **Status:** early development. Done so far: the project skeleton (commands, config, mixin
> setup) and the simulation core (an exact model of the enchanting table, checked against the
> real game, and the RNG math). Cracking and planning are not implemented yet. See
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

Some tests start a real headless Minecraft server in a temporary directory. The largest drives vanilla's
enchanting table with real bookshelves and checks that the simulator predicts every cost, hint
and applied enchantment. Rough single-thread timings of the simulator are available with:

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

## Installing

Put `enchcrack-<version>.jar` into the `mods` folder of a NeoForge 1.21.1 **client**. Don't
install it on servers; it does nothing there.

## Commands

All commands are client commands under one root. They run locally and are never sent to the
server.

| Command | What it does |
|---|---|
| `/enchcrack` or `/enchcrack help` | List the commands |
| `/enchcrack status` | Show the mod version and current settings |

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
