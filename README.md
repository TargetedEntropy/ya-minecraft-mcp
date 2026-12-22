# YAMC MCP

A **client-side only** mod for **Fabric and NeoForge** that runs a [Model Context Protocol](https://modelcontextprotocol.io) server
inside Minecraft, so AI assistants such as Claude Code can read live game state: player, inventory, world, registries, tags,
recipes (modded too) and more. They can also act in game. Servers do not need the mod.

## Supported versions

One jar per Minecraft version and loader, named `yamcmcp-<loader>-<mod version>+<minecraft>.jar`:

| Jar built for | Fabric runs on | NeoForge runs on | NeoForge build (minimum) | Java |
|---|---|---|---|---|
| 1.21.1 | 1.21 – 1.21.1 | 1.21.1 | 21.1.200 | 21 |
| 1.21.4 | 1.21.4 | 1.21.4 | 21.4.121 | 21 |
| 1.21.5 | 1.21.5 | 1.21.5 | 21.5.74 | 21 |
| 1.21.8 | 1.21.7 – 1.21.8 | 1.21.8 | 21.8.9 | 21 |
| 1.21.10 | 1.21.9 – 1.21.10 | 1.21.10 | 21.10.63 | 21 |
| 1.21.11 | 1.21.11 | 1.21.11 | 21.11.42 | 21 |
| 26.1.2 | 26.1.2 | 26.1.2 | 26.1.2.71 | 25 |
| 26.2 | 26.2.x | 26.2.x | 26.2.0.57 | 25 |
| 26.3 | 26.3.x | 26.3.x | 26.3.0.76 | 25 |

The Fabric jars need [Fabric API](https://modrinth.com/mod/fabric-api).

## Install & connect

1. Download the jar for your Minecraft version and loader from [Modrinth](https://modrinth.com/mod/yamc-mcp), [CurseForge](https://www.curseforge.com/projects/1831975) or the
   [GitHub releases](https://github.com/TargetedEntropy/ya-minecraft-mcp/releases) (or build it, see [Development](#development)) and drop it into your `mods/` folder.
2. Launch the game. The server listens on `http://127.0.0.1:25599/mcp`.
3. In game, run `/yamc connect`. It copies the setup command to your clipboard:
   ```
   claude mcp add --transport http minecraft http://127.0.0.1:25599/mcp --header "Authorization: Bearer <token>"
   ```
   The same command is written to `config/yamcmcp-connect.txt`, and the token is in `config/yamcmcp-token.txt`.
4. `/yamc status` shows the request count and the last connected client.

### Push notifications (Claude Code channels)

With the plain HTTP connection above, Claude has to poll `events_since` for events. To have events like death, damage,
dimension changes and level-ups **pushed into the conversation as they happen**, connect through the bundled stdio
bridge, which Claude Code loads as a [channel](https://code.claude.com/docs/en/channels):

```
claude mcp add minecraft -- java -cp "/path/to/mods/yamcmcp-<version>.jar" dev.yamc.mcp.bridge.StdioBridge \
    --url http://127.0.0.1:25599/mcp --token-file "/path/to/.minecraft/config/yamcmcp-token.txt"
claude --dangerously-load-development-channels server:minecraft
```

`/yamc connect channel` copies this command with the real paths filled in. It's also written to `config/yamcmcp-connect.txt`.

- The bridge uses only the JDK, so the Java that runs Minecraft works. Start the game before Claude Code; if the game
  restarts, the bridge reconnects the event stream automatically.
- Events arrive as `<channel source="minecraft" event="death" seq="42">Player DIED at ...</channel>`.
- Pushed by default: `death`, `damage` (at most once per 5 s), `dimension_change`, `level_up`, `gamemode_change`,
  `join_world`, `leave_world`. Claude can change this at runtime with the `push_settings` tool. To change the defaults,
  set `push.eventTypes` in the config.
- **Chat is not pushed by default.** Other players' chat would land in Claude's context, and with action tools enabled that
  is a prompt-injection risk. If you opt in, pushed chat is labelled as untrusted.
- Channels are a Claude Code research preview. They need a claude.ai or Console login, and Team/Enterprise organizations
  must enable them first.

Singleplayer tip: press **F3+P** to turn off pause-on-focus-loss. Otherwise the game pauses while you are in your terminal,
and movement or mining tools can't run.

## What data is available where

| Data | Remote server | Singleplayer / LAN host |
|---|---|---|
| Static registries (blocks, items, entities, fluids, effects, ...; modded registries too) | ✅ | ✅ |
| Synced data-driven registries (biome, damage_type, enchantment, dimension_type, trims, ...) and their tags | ✅ | ✅ |
| Recipes, modded included | ✅ up to 1.21.1 (ingredient tags flattened to item lists); ⚠️ from 1.21.2, only the recipes you have unlocked (from the recipe book), because servers don't send the rest | ✅ from the integrated server, tags intact |
| Structures, structure sets, worldgen features, noise, loot tables, locate | ❌ server-only data | ✅ |

Every response reports a `source` (`static`, `synced`, `integrated_server`, `client`, `recipe_book`).

## Tools (141)

**Player:** `player_status`, `player_inventory`, `death_info`, `gear_check`, `enchant_plan`, `brew_plan`, `map_read`, `portal_link`, `crop_check`, `dragon_status`, `book_read`, `scoreboard`, `commands`
- `death_info`: where the player last died (kept by the server, also between sessions), the distance and way there, and, if
  that place is loaded, the items and experience still lying near it.
- `gear_check`: durability of carried tools, weapons and armor (with warnings when low), attack damage and speed, armor
  points, and with a block, which carried item to use on it: those that get its drops first, then the fastest.
- `enchant_plan`: the cheapest order to put enchanted books on an item in an anvil, with no step "Too Expensive!", and
  which enchantments don't fit the item or each other.
- `brew_plan`: the fewest brews from a water bottle to a potion (drinkable, splash or lingering), and how many of each
  ingredient you carry. On 26.3, brewing recipes are server data, so it needs singleplayer or a LAN world you host.
- `map_read`: the held map's area in blocks, how much is explored, its markers at world coordinates, and the map as a
  picture if wanted.
- `portal_link`: where a Nether portal leads (Overworld x and z divided by 8, and back) and how far the game looks there
  for a portal. In singleplayer or a LAN world you host, also which portal it would use and whether that one leads back.
- `crop_check`: crops near the player by how grown they are, and where the ready ones are, nearest first (wheat-like crops,
  also modded ones built the same way, nether wart, cocoa, sweet berries, pitcher plants and glow berries).
- `dragon_status`: in the End, the end crystals that are left (and which are caged), the dragon's health and what it
  is doing (perched or flying), and whether the exit portal is open.
- `book_read`: the pages, title and author of a written book or book and quill the player carries.
- `scoreboard`: objectives (and where each is shown), teams, the player's scores, and an objective's scores. On other
  servers the client only gets the objectives shown somewhere; in singleplayer it reads the server's whole scoreboard.
- `commands`: the commands the player may run here (the server leaves out the others) with their usage, and every way to
  complete one, to check syntax before `run_command`.

**Quests (FTB Quests):** `quests`, `quest_get`
- Only when FTB Quests is installed, on 1.21.1, 1.21.11 and 26.1.2 (the versions FTB Quests is released for), both
  loaders: FTB Quests 2101.1.19 or later on 1.21.1, any release on 1.21.11 and 26.1.2. It works on servers too,
  without this mod there.
- `quests`: the quests your quest book shows, with status (`available`, `in_progress`, `completed`, `locked` and why),
  progress and unclaimed rewards; filter by status, chapter or text. `quest_get`: one quest as opening it in the book
  shows it: text, tasks (with the items they need and whether they use them up), rewards and dependencies.
- They show only what your quest book shows, **even if you are a quest editor**: hidden quests, chapters and
  dependencies, text hidden until a quest is done, and later sequential tasks stay hidden, and a hidden quest's id is
  refused just like one that doesn't exist. They only read: they don't claim rewards or submit items.

**World:** `world_info`, `look_target`, `block_at`, `blocks_at`, `scan_area`, `find_blocks`, `nearby_entities`, `entity_info`, `players_online`, `open_container`, `hud`
**Registries & tags:** `registry_list`, `registry_entries`, `registry_entry`, `tags_list`, `tag_members`, `tags_of`
**Recipes:** `recipe_types`, `recipes_search`, `recipe_get`, `craft_plan`, `craftable_now`, `recipe_conflicts`
- Create's processing recipes and GregTech CEu Modern's machine recipes are read in full where possible: amounts, fluids,
  chances, inputs that are not used up, heat and energy. Other modded recipes show what Minecraft's recipe API gives.
- A recipe that may take or make more than is shown lists why in `possibly_incomplete`, and a search says how many such
  recipes it may have missed. `craft_plan` skips recipes it cannot plan with, and says why.
- `craft_plan use_storage=true` also uses what was in the chests you have opened (as `find_item` knows them), after what
  you carry, and says which ones to visit, nearest first, what to take from each, and when each was last seen.
- On servers from 1.21.2, these tools use your recipe book (except `recipe_conflicts`, which needs every recipe). It only
  has recipes you have unlocked, without brewing, some special recipes or many modded machine recipes, so a recipe that
  isn't found may still exist. It also only shows the items, so any recipe may have other rules, such as keeping an
  item's data. Results say so in `limits`. Their ids start with `rb:` and only work with these tools.

**Packs:** `resource_trace` (which mods or packs provide a file, and which one is used), `tag_trace` (who put each entry in a tag), `loot_simulate` (rolls a loot table many times to estimate drop rates)
**Info:** `mods_list`, `item_tooltip`, `advancements`, `statistics`, `chat_history`, `events_since`, `wait_for_event`, `push_settings`, `export_data`
**Singleplayer server data:** `loot_table`, `structure_info`, `locate_structure`, `locate_biome`
**Screenshot:** `screenshot` shows the AI what the player sees. With a camera position (`x/y/z`, or `dx/dy/dz` from the player's
eyes) or direction (`look_at_x/y/z`, `look_at_entity`, `yaw/pitch`) it becomes a freecam: a view from above, around a corner or
of the player, without moving the player or sending anything to the server. Up to 32 blocks from the player, loaded chunks
only, and singleplayer/LAN host only unless enabled for multiplayer (see Config).
**Fishing:** `fishing_status`, `fish` (casts, waits for a bite and reels in; bites and catches are also `fish_bite` / `fish_caught` events)
**Building:** `region_save`, `region_compare`, `build_materials`, `build` (a task, see below), `spawn_check`. Regions keep block states only, not chest contents or entities, so they are not backups.
**Memory** (for each world, kept between sessions): `waypoints`, `waypoint_set`, `waypoint_remove`, `find_item` (searches the containers you have opened, as last seen), `containers_forget`, `find_trade` (searches the trades of villagers and traders whose screen you have opened, with prices and where they were), `trades_forget`
**Mod development** (for a mod you are building, running in the same client, e.g. `runClient`):
- `logs`: the game log (every mod, INFO and above) with stack traces, filtered by level, logger and text. ERRORs are also `log_error` events.
- `exceptions`: every distinct exception since startup, grouped by where it was thrown, with counts; plus crash reports.
- `reload`: reload resource packs (F3+T) and/or data packs (`/reload`), wait, and return what was logged as WARN/ERROR meanwhile.
- `asset_audit`: a namespace's blocks, items and entities checked for missing translations, blockstates, item models, models,
  textures and (singleplayer) loot tables.
- `lang_audit`: a namespace's translations in every language compared with en_us (or another): missing, extra and empty keys,
  texts using other `%s` arguments, and formats the game can't show (it supports `%s`, `%1$s` and `%%`, and turns `%d`
  and `%f` into `%s` itself).
- `block_inspect`: a block on the client and on the integrated server side by side, with the block entity NBT keys that differ
  (data that is not synced), scheduled ticks and redstone power.
- `entity_inspect`: the same for an entity, plus its AI on the server: goals, target, path, brain (activities, behaviors,
  memories) and attributes with modifiers.
- `capabilities_at`: the item, fluid and energy storage a block exposes (NeoForge capabilities, Fabric Transfer API and Team
  Reborn Energy), per slot and tank, and which kinds each side exposes.
- `blocks_at` with `source=server` reads several blocks between the same two ticks, with `include_storage` for what they
  store, so you can check that moving things between them lost nothing.
- `gametest_run`: run game tests (`/test`) and wait for per-test pass/fail with errors; `mode=list` lists them.
- `run_steps`: run a list of tool calls in order as one scripted test. Each step can say what its result must contain
  (`expect`: values by path) or that it must fail (`expect_error`); it stops at the first step that fails.
  It warns when tests left test players on the server: mods that send packets to every player may fail for them.
- `tick_control`: freeze, step N ticks, sprint, or change the tick rate, waiting until done.
- `packet_log`: count and list network packets while recording; mod channels show as `custom_payload <id>`.
- `mod_config`: a mod's NeoForge config values (with defaults, ranges, comments), plus its own files in the
  config folder (read-only; on Fabric, which has no shared config system, that is all there is). Values and files that look
  like credentials are withheld.
- `mod_config_set` (an action tool, NeoForge only): change one of those values. It refuses YAMC MCP's own settings.
- `keybinds` / `key_press`: every key binding (mods' too) and pressing one by name for N ticks, bound or not.
- `screen_widgets` / `widget_click`: the open screen's widget tree (class, bounds, label, state, text fields) and clicking a
  widget or filling a text field by index. On Fabric outside a dev environment, class names are intermediary names
  (such as `class_433`): match widgets by their labels instead.
- `mouse_click`, `mouse_scroll` and `mouse_move`: the mouse at GUI coordinates (as `screen_widgets` gives them) on the
  open screen, for screens that draw their own content, such as item grids, where there is no widget to click.
  `mouse_move` shows hover effects and tooltips (take a screenshot next).
- `perf`: FPS, memory, server tick time (average and worst), loaded chunks, entities and ticking block entities by type and mod.
- `profile`: samples the client and server threads and shows which code they are busy in, by mod where that is known.
- `thread_dump`: what each thread is doing, and deadlocks. Works while the game is frozen.
- `watch`: how the values of a block or entity change over ticks (state, NBT, and on the server stored items, fluids and energy).
- `wait_until`: wait for a block state, an item count or a screen.
- `sound_log`: the sounds played recently, with their positions.
- `mixins`: loaded mixin configs, and the mixins applied to a given class (to find out why one did not apply).
- `screenshot_save_baseline` and `screenshot` `compare_baseline`: render regression checks with a differing-pixel count and a diff image.

**Actions:** `send_chat`, `run_command`, `look_at`, `select_slot`, `interact`, `mine_block`, `move`, `container_click`, `open_inventory`, `close_screen`, `highlight`, `clear_highlights`, `notify_player`
- `interact`, `mine_block` and `widget_click` wait for the server, then return `input_sent` and `confirmed` separately.
  `confirmed: false` means no change was seen, which is not always a failure. If nothing changes at first, `interact`
  watches for up to 1.5 s longer, for changes that arrive late (such as a block a mod places on the server).
- `interact` with `sneak` sneaks for the click, then stops. `screen_open` in its result names a screen that was already open.
- `move` and `key_press` also hold keys that you have set to toggle (such as Sneak), then put them back as they were.
- `close_screen` acts like Escape: a screen that returns to another one (such as a settings page) goes back to it.

**Worlds:** `world_list`, `save_and_quit`, `open_world`
- `save_and_quit` leaves the world like the pause menu (in singleplayer it closes any screen, pauses, lets chunk loading
  settle and saves), and `open_world` opens a saved world.
  Both wait until done, so you can check what a mod keeps after a reload. `world_list` names the open world, but only
  lists it once it is closed.

**Tasks** (actions done over many ticks, then checked):
- Items: `transfer_items`, `restock` (tops up chosen items from the open container, and can put their extras back),
  `craft`, `smelt` (loads the open furnace with an item and enough fuel, waits and takes the results), `trade` (makes
  an offer of the open villager or wandering trader a number of times).
- Hands: `place_block` (places a block at a position, sneaking so that a chest there isn't opened), `use_item` (eats or
  drinks until it is used up, draws and shoots a bow, raises a shield), `eat` (eats the best food carried until you are
  full), `equip` (puts on the best armour carried, or one item where it belongs), `sleep` (uses a bed and waits until
  you wake up).
- Staying alive: `drop_items` (throws away carried items of a kind, keeping some if asked), `shelter` (digs down where
  it is safe and walls you in with carried blocks), `heal` (waits until health is back, eating when needed, and stops if
  a monster comes near or you are hurt).
- Gathering: `mine` (breaks a block, a vein of ore or a tree's logs with the best carried tool, walking to what is out
  of reach, and picks up the drops), `collect_drops` (walks to items lying nearby and picks them up), `harvest` (breaks
  the crops that are ready, picks up the drops and replants), `barter` (drops gold for a piglin, waits and picks up
  what it gives), `attack` (fights one mob until it is dead, with the best carried weapon and a shield, and picks up
  its drops; fights another player only when named and `tools.attackPlayers` is on).
- Getting around: `go_to` (walks, jumps gaps of one block, climbs ladders and vines, swims at the surface; with `dig`
  it digs through blocks, with `place` it bridges gaps and builds up), `travel` (goes far in parts as chunks load, and
  can end by walking into a Nether or End portal and waiting for the other side), `tunnel` (digs a level tunnel or
  stairs down or up, placing torches, and stops at water, lava, drops and caves), `sail` (places a carried boat on
  open water, boards it and steers straight to a place).
- Building: `build` (places the missing blocks of a saved region from your inventory; small builds such as a portal
  frame).
- Nether and End: `shoot` (aims a bow or crossbow at a mob or a position, allowing for the arrow's fall and the
  target's movement, and says whether it hit; shoots at another player only when named and `tools.attackPlayers` is on), `eye_throw` (throws an eye of ender and gives
  the direction to the stronghold; with a second throw from another place, where the two cross), `enchant` (puts an
  item and lapis in the open enchanting table and picks an option), `anvil` (combines two items or renames one in the
  open anvil if you have the levels: the steps of `enchant_plan`), `brew` (one step of `brew_plan` in the open brewing
  stand: bottles, fuel, the ingredient, and the wait).

They stop when you take damage, a screen opens or closes, the game pauses or time runs out. `go_to` and `travel` also
stop when you look around or press another movement, attack or use key; `use_item` and `eat` go on when you take
damage, and `attack` until your health is at its `min_health`. Off on multiplayer servers by default (see Config):
many servers forbid automation.

List tools share the same filters (`namespace`, `query`, which matches the id or the display name, and `regex`) and paging (`page_size`, `cursor` → `next_cursor`).

## Config

NeoForge: `config/yamcmcp-client.toml`. Fabric: `config/yamcmcp.properties` (same keys without the section prefix, e.g. `port`,
`enableActions`, `push.eventTypes`; read at startup, so restart the game after editing). After an update, new settings are
added to your file with their defaults, and your own settings stay as they are.

- `server.port` (25599), `server.bindAddress` (127.0.0.1), `server.requireToken` (true), `server.clientThreadTimeoutMs`
- `tools.enableActions` (true): set false for a read-only mod. Action tools are then hidden.
- `tools.enableIntegratedServerTools` (true), `tools.enableLocate` (true), `tools.eventBufferSize`, `tools.logBufferSize` (5000 log lines)
- `tools.toolGroups` (empty = all): only offer these groups of tools: `player`, `actions`, `modpack`, `building`, `memory`,
  `dev`. Fewer tools leave the AI more room. This is not a safety switch: use the `enable` settings for that. Reconnect
  the client after changing it.
- `tools.rememberContainers` (true): remember what is in the containers you open, for `find_item`. Turning it off keeps
  what was saved before; `containers_forget` deletes it for the current world.
- `tools.rememberTrades` (true): remember the trades of the villagers and traders whose screen you open, for `find_trade`.
  Turning it off keeps what was saved before; `trades_forget` deletes it for the current world.
- `tools.tasksOnMultiplayer` (false): allow the task tools (such as `craft`, `go_to` and `place_block`) on multiplayer servers. Many servers forbid automation.
- `tools.attackPlayers` (false): let `attack` and `shoot` target another player, when one is named (`player`) or given by `entity_id`. For defending yourself; they never pick a player by themselves. Most servers have rules about fighting players.
- `tools.freecamMaxDistance` (32): how far the screenshot camera may go from the player; 0 turns freecam off.
- `tools.freecamOnMultiplayer` (false): allow freecam on multiplayer servers. Many servers count freecam as cheating, since it
  can see through walls.
- `push.enabled` (true), `push.eventTypes` (empty = defaults listed above)

## Security

- Binds to loopback only.
- Requires a bearer token.
- Rejects browser requests from non-localhost `Origin`s, including `null` (DNS-rebinding protection).
- `mod_config_set` refuses to change YAMC MCP's own settings, so it can't loosen these limits.
- Waypoints and container contents are saved only on your computer, in `yamcmcp-memory` in the game folder. The file
  includes the world's name and seed, or the server's address. Saved regions are in `yamcmcp-regions`.
- With actions enabled, the AI can chat and run commands as you. On multiplayer servers that is visible to others and may break server rules.

To report a vulnerability, see [SECURITY.md](SECURITY.md).

### Replacing the token

Versions before 0.4.2 wrote the token to the game log. If you shared a log from one, replace the token:

1. Close the game and delete `config/yamcmcp-token.txt`.
2. Start the game and run `/yamc connect` to copy the new setup command.
3. Run `claude mcp remove minecraft`, then the new command. In channel mode, just restart Claude Code.

## Development

One source tree builds every version and loader with [Stonecutter](https://stonecutter.kikugie.dev). Each pair is a Gradle
project named `<minecraft>-<loader>` (e.g. `1.21.11-fabric`); versions and dependencies are in `stonecutter.properties.toml`.
Gradle runs on JDK 25 (Stonecutter needs it); JDK 21 is also used as the toolchain for the 1.21.x jars.

- `./gradlew buildAll`: every jar, collected in `build/libs/<mod version>/`. One node: `./gradlew :26.3-neoforge:build`.
- `./gradlew :<node>:runClient`, or `:<node>:runTestClient` for a client in `run-test/<node>/` that auto-creates and joins a
  singleplayer world named `mcptest`. Headless: `xvfb-run -a ./gradlew :<node>:runTestClient`.
- `scripts/smoke-test.sh <node>`: starts a test client in a new flat world, checks the tools over MCP, reports pass/fail
  and deletes the world. Needs Python 3. Use `--only GROUP` to run some of the checks.
- `scripts/server-test.sh <node> --accept-eula`: checks recipes and tasks on Mojang's own server, in a temporary folder and
  only reachable from this computer. The flag means that you accept the [Minecraft EULA](https://aka.ms/MinecraftEULA).
  Build the NeoForge node of that version first, which downloads the server. Not for 1.21.1.
- The source is kept in the `1.21.1-neoforge` state. Version-specific code is marked with Stonecutter comments
  (`//? if >=1.21.2 {` ... `//?} else {` ... `//?}`). To work on another version in the IDE, run
  `./gradlew "Set active project to 26.3-fabric"`, and `./gradlew "Reset active project"` before committing.
- Where version code lives: `platform/` (what a loader provides), `fabric/` and `neoforge/` (entrypoints, events, config),
  `recipe/Recipes` (the recipe API), `recipe/RecipeBook` (the recipe book), `util/Mc` (small API differences), `util/Inventories`, `client/Markers` (rendering).
  Tools call these instead of writing version conditions themselves.

## Publishing

`scripts/publish.py curseforge|modrinth|all [--type release|beta|alpha] [--changelog notes.md] [--only <node>]... [--no-build] [--dry-run]`
builds every jar and uploads each one (default type: release). Use `--dry-run` first to see what would be uploaded.

- Each jar is tagged with `mod.mc_releases` from its loader's section in `stonecutter.properties.toml` (default: the version
  it was built for). Keep it in step with `mod.mc_compat`, the range the loader actually accepts.
- CurseForge: token from `CURSEFORGE_TOKEN` or a file containing `TOKEN=...` (default `~/.config/curseforge.cred`); project id
  from `mod.curseforge_project_id`. Every run uploads new files.
- Modrinth: personal access token from `MODRINTH_TOKEN` or a file containing `PAT=...` (default `~/.config/modrinth.creds`);
  project from `mod.modrinth_project`. Creates the project and submits it for review if needed, and skips versions already
  uploaded, so re-running is safe. Fabric versions depend on Fabric API.

## License

MIT, see [LICENSE](LICENSE).
