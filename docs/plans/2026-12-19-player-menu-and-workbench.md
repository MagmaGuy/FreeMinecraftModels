# FMM player menu, mounts and furniture workbench

Design and implementation plan, 19 December 2026. Reviewed against FreeMinecraftModels 2.19.7
on `master` at `3edf1246` and MagmaCore on `main` at `11cbe0a`. The names and defaults below
are proposals. Implementation and playtesting come later.

## What a player can do

- Type `/fmm`, pick Mounts, choose Christmas Sled and click Ride. Sneak to get off. The sled
  disappears. A player with only the free pack available never sees a second sled.
- Pick Furniture, search for "chair" and see exactly what's missing. With three oak fences and
  two oak slabs the player needs one more fence. The same page explains how to make the bench.
- Make the workbench at a crafting table, place it and use it. Pick the chair again, review the
  cost and click Craft once. FMM takes four fences and two slabs, gives the player a placeable
  chair and plays the bench animation for two seconds.
- Open Pets to bring a pet along, read its passport or send it home. Ride a saddled adult in the
  world as today. On servers with a shop, Buy spends money independently of crafting.

Ship player mounts first. Keep one furniture list and one detail view, with a Shop shortcut for
servers that sell furniture. Only a placed workbench can spend materials. The bench itself is the
only recipe FMM registers in Minecraft by default. Keep the existing purchase-only setting.

Use "furniture" throughout player messages and pack author instructions. Keep current BetterStructures
and EliteMobs scenery out of the browser until the converted packs declare their furniture.
Existing Java names such as `PropEntity` can stay.

## What the current code does

Paths below start in `src/main/java/com/magmaguy/freeminecraftmodels/`. MagmaCore classes
start in `core/src/main/java/com/magmaguy/magmacore/` in the adjacent `Magmacore` repository.

| Evidence | Consequence for the design |
| --- | --- |
| `commands/FreeMinecraftModelsCommand` opens `menus/CraftableItemsMenu`. It filters on `PropRecipeManager.getCraftableRecipe`, which asks Bukkit whether a recipe is registered. `RecipeDetailMenu` draws its shape. | Turning off shaped recipes would empty today's player browser. Give the new browser its own data source before the switch. |
| `shop/ShopMenu` reads `getLoadedRecipes`. `ShopConfig` defaults off. `FreeMinecraftModels` only registers `/fmm shop` with the shop and Vault hook enabled. | The shop works with furniture crafting disabled. Preserve the economy and delivery checks in `PurchaseHandler`. |
| `pets/PetsMenu.open` stops drawing after 54 records. The right click opens `PetPassport`. `PetAdminCommand` opens `PetVariantMenu`. | Page the owner's collection and retain the book. Variant selection stays with admins. |
| `commands/MountCommand` requires `freeminecraftmodels.*`. Its argument offers live models and its optional scale accepts values up to 16. | Granting that permission would give a rider unrelated administrative powers. Give players a separate command over declared mounts. |
| `MountHorseEvents` in 2.19.7 already blocks inventory access, hand and dispenser shearing, drops and XP. `DynamicEntity.remove` removes a tagged horse. | Keep these paths. The old saddle issue needs regression coverage only. |
| Both Christmas Mount v2 archives contain package metadata and a model, with no sibling model YAML. Neither model includes an `m_` seat bone or animation clips. | Recognize the two installed packages directly. Support the horse's unmodified saddle and static models. |
| The inspected DLC archives contain seven FMM recipe files, all in Basic Furniture Pack v3. Some use only two rows or two columns. The premium Christmas Item Pack's Nutcracker script summons the toy soldier model. | Count actual occupied cells. Treat a legacy recipe as an explicit declaration. A bare model with no item material can still be a combat effect. |

## Player navigation

Keep `/fmm` and add `/fmm menu`. MagmaCore's `CommandManager` chooses a command with an
empty alias list for the bare root. Register a second alias command that calls the same opener.
Adding `menu` to the root's alias list would break `/fmm`.

### Layout and access

Use a 54-slot chest. Slots are zero-based. Home shows one icon per available section, a count of
entries the player may see and a short action hint. Show a translated empty state if none apply.

| Slots | Contents |
| --- | --- |
| 0 through 4 | Home, Furniture, Pets, Mounts, Shop. Keep positions stable when hiding tabs. Mark the current tab in text. |
| 7 and 8 | Filter and Search. Filter cycles available packs, rideable pets or affordable furniture as appropriate. |
| 9 through 44 | Up to 36 entries. Detail pages use these rows for the preview, costs and action buttons. |
| 45, 48, 49, 50, 53 | Previous, Back, page count, Clear filters, Next. Hide unavailable actions. Back restores the list, page and filters. |

Keep `freeminecraftmodels.menu`, `.shop` and `.pets` at their existing true defaults.
All permission suffixes below use `freeminecraftmodels`. Give `.mounts` and `.workbench.use`
the same default. Section commands keep their own gates. Losing `.menu` hides Home and
prevents hub navigation. It leaves separate grants to `/fmm pets` and `/fmm shop` useful.

| Route | Who sees what | What a click does |
| --- | --- | --- |
| `/fmm` or `/fmm menu` | Players with `.menu` see the sections they can enter. | Open a section. Keep setup and admin tools at their existing commands. |
| Furniture | Require `.menu` in the hub. Show an entry if the player may craft it with `.workbench.use` or buy it with `.shop`. Show costs even when short and include the bench recipe when available. | Open details. Away from the bench, show "Use a workbench to craft" and the bench recipe. Show Buy only for eligible sales. |
| Placed workbench | Require `.workbench.use` and a valid station. Use the same catalog and filters. | Details offer Craft for permitted furniture and Buy when eligible. |
| `/fmm shop` | Require `.shop`, shop enabled, a live Vault provider and an eligible sale. | Open Furniture filtered to items for sale. Show exact price and a separate Buy button. |
| `/fmm pets` | Require `.pets` and a live `PetManager`. Show the player's records, including temporarily unavailable species with a reason. | Show Bring along or Send home, Passport and Release. Show riding instructions for eligible adults. |
| `/fmm mounts` or `/fmm ride <id>` | Require `.mounts` and the model grant below. | Open mount details with Ride, or summon directly by ID. Show remaining cooldown and Dismiss for an active mount. |

Hide empty tabs based on the unfiltered permitted set. Keep a section visible when its search returns
zero hits. Offer Clear filters. A direct command with no available entries explains why. Leave
`/fmm admin`, `/fmm setup`, disguise commands, item grants and pet administration separate.
FMM has no player collection of hats or weapons comparable to pet ownership. Do not turn the
administrative model list into a supply of those items.

Keep pet actions in `pets/` so the menu can use package-local code. Resolve the record UUID
again through `manager.collection(player).find(...)` before every action. Preserve the glint,
colour, rarity, lineage, age and five-second release confirmation. Put Confirm release in a
different slot, bind it to the player and pet, and clear it on navigation, close or timeout.
Open the passport outside the inventory event on the next tick.

### Search, clients and messages

Filter the permitted list before counting or paging. Match case-insensitive, colour-stripped names,
model IDs and pack names, or pet names, species and variants. Sort by pack, name and ID, with pet
UUID as a tie breaker. Clamp the page after a sale, pet change or filter change.

Search closes the view and gives the player a clickable suggestion for `/fmm search <words...>`
plus the literal command for touch clients. Remember the section and return page for 30 seconds.
Use MagmaCore's command varargs. Recheck section access, cap the input at 64 characters and
treat terms as plain text. Clear the pending search on use, timeout, quit or reload.
A search from a bench must revalidate that same bench before restoring Craft. An expired search
asks the player to open Search again. This avoids collecting or cancelling ordinary chat.

Use plain left clicks or taps, labelled vanilla base items, short titles and explicit amounts in
lore. Prefer an existing display model when available. Test the menu with the pack missing as well.
Geyser can translate chests. A Java run with Geyser installed says nothing about touch controls,
scrolling or tooltips. Start with chests. If forms are requested, put Floodgate detection and form
transport in MagmaCore and send responses through the same FMM actions.

Add `MenusConfig` for `menus.yml` using `ConfigurationFile` and `ConfigurationEngine.setString`.
Cover every new label, command hint, status, denial, confirmation and message. Document placeholders
such as `$name`, `$have`, `$need`, `$price` and `$seconds`. Reuse `PetsConfig` and `ShopConfig`
messages where their meaning still fits. Give changed instructions new keys so custom translations
survive. This matches FMM's server language settings. Per-player locales would be a separate change.

### Shared code and click handling

MagmaCore's `SetupMenu` pages setup content. `AdvancedMenuHandler` dispatches buttons by slot
and has no drag handler. Add a reusable paged inventory under `menus/` with per-viewer state, a
title, caller-supplied tabs, filters and buttons. Leave existing setup consumers alone. Shared
message formatting, Nightbreak package selection, reflection and NMS stay in MagmaCore.
Register the listener once per owning plugin and clear its views on plugin shutdown.

FMM supplies the sections, eligibility, recipe data and effects. Bind each rendered slot to a
server-side action, stable ID, viewer UUID, inventory and catalog revision. Reject stale actions,
including after a same-slot page change. Cancel inventory moves and drags for the view, including
shift transfers, double-click collection, hotbar swaps and drops. Only dispatch a permitted top
slot on a plain click. Cancel first, then schedule inventory changes outside the event. Invalidate
the old view before opening the next one. Close only owned views on shutdown or reload.

## Mounts

### Declarations and grants

Read an optional `mount` section in the model's sibling YAML through `PropScriptConfigFields`
and the existing `ItemScriptManager` candidate. Use the same normalized model identity as
`FileModelConverter`. An example for a pack containing `oak_sled.bbmodel` follows.

```yaml
mount:
  enabled: true
  name: "&fOak Sled"
  icon: OAK_BOAT
  permissionDefault: true
  scale: 1.0
  riding:
    speed: 0.3
    jump: 0.7
    seatHeight: 10
```

An explicit `seatHeight` uses Blockbench pixels at scale one. Without it, lift the saddle to the
first `m_` bone when one exists. Otherwise leave the vanilla seat alone. Preserve the command's
speed and jump defaults, with scale 1. Reject invalid icons, non-finite numbers, illegal attribute
ranges and scale outside the supported range before spawning. Accept just the land riding fields
above for the first release. Report unsupported fields with their file and key.

Use these fallbacks only when the enabled package, loaded source folder and model agree and
the model has no mount declaration. Check the installed package through `FMMPackage`. Never
infer mount status from the word "mount", a seat bone, a store price or a same-named loose file.

| Nightbreak slug | Model folder | Normalized ID |
| --- | --- | --- |
| `christmas-mount-free` | `fmm_christmas_mount_free` | `christmas_mount_free` |
| `christmas-mount-premium` | `fmm_christmas_mount_premium` | `christmas_mount_premium` |

This lets both v2 packs work without republishing them. A future model declaration takes
precedence over the fallback, including an explicit opt-out. The package's existing description
points to the admin command. Explain the player route in FMM's help.

Keep owner overrides in `mounts.yml`. Use a list keyed by the value of `model` so IDs with a
period survive Bukkit's path parser. Reject duplicate IDs. Read dynamic owner data without
pruning unknown entries or rewriting pack YAML. A new owner declaration can opt a loose model
in with `enabled: true`. A partial override alone cannot activate an absent or disabled model.

```yaml
cooldownSeconds: 5
disabledWorlds: []
mounts:
  - model: christmas_mount_premium
    permissionDefault: false
  - model: oak_sled
    enabled: false
```

Apply owner fields last. Register `.mount.<id>` for each active entry, true by default, with
`false` for grant-only servers. With the example above, a rank needs the node
`freeminecraftmodels.mount.christmas_mount_premium` to ride the premium sleigh. The server's access to premium downloads never grants a player permission by itself.
Keep `.mounts.bypasscooldown` op-only by default. Track and unregister only permissions FMM owns.
Reject conflicting registrations, refresh defaults on reload and respect explicit denials.

Use one `MountRegistry.availableTo(player)` policy for tab counts, search, Ride, the command and
sender-aware suggestions. `LiveModelIDsArgument` would reveal every model. Write a filtered
argument and validate typed IDs again because `CommandManager` accepts non-literal arguments
before execution. Use the same response for unknown and forbidden IDs.

### Summon and cleanup

1. On the main thread reserve the player's UUID for a single pending or active summon. Reject
   duplicate clicks and a second summon until dismount. Check grants, cooldown, world, player
   state and model availability again. Allow living survival and adventure players and eligible
   creative players on solid ground. Reject spectators, vehicles, flight, gliding and swimming.
2. Check the loaded space, border and headroom for the scaled horse and rider. Account for the
   saddle lift, which changes horse scale. Use the carrier's bounds when the model has no hitbox.
   Respect cancelled spawns and mounts. Offer a cancellable FMM summon event for region or
   minigame integrations. Do not equate placing furniture with permission to summon a vehicle.
3. Reuse the horse setup from `MountCommand`, including the owner, adult body, `MOUNT_KEY`,
   `unseenSaddle()` and `DynamicEntity.createWithInvisibility`. Player mounts are temporary,
   silent and non-persistent. Set `setDamagesOnContact(false)` immediately. Keep normal
   environmental risks to the rider. Block horse inventory, equipment changes, feeding, breeding,
   leads and other riders. Preserve the 2.19.7 saddle protections and orphan sweep.
4. Reserve the seat for that player from the instant the horse spawns. `InteractionComponent`
   can call `seatSteeringRider` and then fall back to `MountPointManager.tryMount`. Give managed
   horses a consuming right-click callback and guard native entry too. Allow only the manager's
   pending rider. Recheck the session token, player, world, location, permission and horse one
   tick later. Lift the seat if required, call `seatSteeringRider` and verify the actual first
   passenger. On failure remove both model and horse and release the reservation.
5. Start the five-second per-player cooldown on successful seating. Keep it through a quick
   dismount or reconnect, expire old entries and report seconds remaining. Dismiss always works.
   Watch the actual horse's dismount. `MountDismountListener` only handles tagged model seats.
   Confirm the passenger left after cancellable events settle.
6. End the matching session once on dismount, death of either party, quit, completed teleport,
   world change, unload, lost access, model removal, reload or disable. Invalidate pending tasks
   first. Use `DynamicEntity.remove` for a wrapped horse and remove an unwrapped horse directly.
   A late callback for an old UUID must leave the new horse alone. Sweep loaded orphans on start
   and chunk load. Never remove an ordinary horse, a chair seat or a pet.

Keep `/fmm mount <model> [scale]` under `freeminecraftmodels.*`. Share the horse construction,
seat placement, damage setting and protections. Preserve the admin command's model and scale
choices. Track both commands in the same reservation map. Apply the same cleanup to both and
keep admin-only model IDs out of player results.

### Rideable pets

Pets already use the same saddle and steering functions. Keep `PetRides` responsible for the
pet record, ownership, age, saddle, Mind handoff, terrain effects and underwater body swaps.
`PetRiding.read` is package-private and supplies pet-specific defaults. Share numeric parsing
or a small land profile where useful. Avoid moving the entire pet state machine for two static
sleds. A `riding` section in a pet file never creates a summonable mount. Exclude pet bodies
and variants from automatic catalog entries. Flag conflicting declarations and ask the pack
author to use a separate mount ID. Keep furniture seats in `MountPointManager`.

## Furniture catalog

### Membership

Build one immutable `FurnitureCatalog` per successful content load. Each entry has a canonical
ID, source pack, display item, category, cost and its source, shop settings and access policy.
Keep player-specific grants, balances, inventory and station state out of the catalog.

1. Start with registered, placeable models. Reuse `ModelMenuHelper.isMenuModel` and
   `getMenuModelId` for bow aliases. Verify the actual model and sibling file share a source.
   Map pack membership through the installed folder and managed entries used by `FMMPackage`.
   Reject ambiguous membership. A package listing alone proves nothing about installation.
2. Exclude disabled or unavailable content, custom items with a material, pet models, declared
   mounts and the workbench itself. A furniture seat is allowed. A blank or generated sibling
   YAML alone conveys no role.
3. Admit an explicit model `workbench.enabled: true`, a valid enabled legacy recipe, or a
   model in an enabled, dedicated furniture package declaring `workbench: true` in
   `content_packages/<pack>.yml`. Mixed packs should mark each piece. Owners can explicitly
   enroll loose furniture. Never enroll all files in `models/`. Show an admin diagnostic for
   unclassified models and the source of each inferred cost.
4. Honor an explicit model or owner exclusion. Retain the IDs of disabled legacy recipes during
   preparation, before today's `isEnabled` filter discards them. Do not silently restore them
   through pack defaults. An owner can deliberately re-enable an eligible entry. Neither an
   override nor a price can bring back a missing, disabled or conflicting model.

This covers the seven Basic Furniture recipes without changing the pack. Check that the existing
EliteMobs arena and BetterStructures scenery packs stay outside the catalog until converted.
Keep their world placement and scripts working. No FMM menu or recipe dependency turned up in
either plugin. BetterStructures calls `PropEntity` and EliteMobs uses models, interactions and
item APIs. Neither needs a code change for this plan.

### Pack and owner data

Put new data beside the model, for example `models/oak_set/reading_chair.yml`. Keep existing
placement scripts and fields. Read optional sections as data in `PropScriptConfigFields`.
Use `ContentPackageConfigFields` for the optional package-wide flag.

```yaml
isEnabled: true
scripts: [pickupable.lua]
workbench:
  enabled: true
  category: seating
  cost:
    "#minecraft:planks": 4
    WHITE_WOOL: 2
  shopEnabled: true
  shopPrice: 75.0
```

Keep server choices outside imported content in `workbench_overrides.yml`. Read it as an
owner-managed list. Preserve entries for packs that are temporarily absent.

```yaml
models:
  - model: reading_chair
    permission: server.furniture.reading_chair
    cost:
      SPRUCE_PLANKS: 6
      WHITE_WOOL: 1
    shopEnabled: false
  - model: bfp_closet
    enabled: false
```

Apply owner fields last, replacing a cost in full. An optional `permission` gates acquisition
through both Craft and Buy. Validate it on the server for each action. Existing placed pieces
and items in circulation continue to follow normal interaction and placement rules.

### Resolve a cost once

Use the first present source in this order.

1. A complete owner override.
2. An explicit `workbench.cost` on the model.
3. The enabled `recipes/` file. For each non-space cell, add one of its mapped material.
   Combine repeated symbols and different symbols naming the same material. Validate one to
   three equal-width rows of one to three cells, preserving spaces. Keep the original shape
   for servers opting into vanilla recipes.
4. A category default in `workbench.yml`, then a size tier. An unknown category uses size.
   Start without category overrides and let owners supply complete bills of materials.

For example, `bfp_bed` uses `'  A'`, `'BBC'` and `'CCC'`. It costs one oak slab, two light blue
wool and four oak planks. `bfp_chair` costs four oak fences and two oak slabs. `bfp_chest`
uses just two rows. The order and position of stacks in a player's inventory never matter.

`HitboxBlueprint` already converts pixels to blocks. Use width X times width Z times height
at scale one. With no usable hitbox, estimate a square footprint from `SkeletonBlueprint.getModelWidth()`
and multiply it by `getModelTop() - getModelBottom()`. Flag this estimate in admin diagnostics, especially for
long thin objects. Reject unusable dimensions without a configured fallback.
Pick the first inclusive tier. In `workbench.yml`, store `defaultCosts.tiers` as an ordered
list of `maxVolume` and `cost` pairs. Omit the limit on the last row. Use the same cost maps
for `defaultCosts.categories.<category>`. Start with these values.

| Volume in cubic blocks | Any planks | Iron |
| --- | ---: | --- |
| Up to 0.25 | 2 | None |
| Up to 1 | 4 | 2 nuggets |
| Up to 3 | 8 | 1 ingot |
| Up to 8 | 16 | 3 ingots |
| Larger | 32 | 6 ingots |

Accept item materials and quoted item tags. Resolve tags against Bukkit's item registry on the
server thread when ready. Require positive whole amounts within inventory capacity, a nonempty
cost and valid item types. Reject duplicates after normalization, missing symbols, empty tags,
unknown names and overflow. An invalid explicit cost disables crafting for that entry and reports
the file and key. Never skip a bad line or fall back to a cheaper default. Keep a separately valid
shop offer available. A malformed optional shape cannot supply a cost or a crafting recipe.

### Shop and access

Keep `shop_config.yml` disabled by default. Resolve `shopEnabled` and `shopPrice` separately,
using owner values first, then explicit legacy fields, then model fields. Legacy recipes without
a sale flag retain their current true default. New entries require an explicit sale opt-in.
Fall back to `ShopConfig.defaultPrice` for eligible sales. Reject non-finite or negative prices.
Honor an explicitly configured zero price and warn the owner about the free sale.

Use raw key presence before `PropRecipeConfig.processConfigFields` supplies defaults.
`prepareCatalog` reads and processes YAML in memory. `processDouble(..., true)` adds a
default, while the explicit save in `addRecipe` persists a file. The shop config comment
promising a disk write on load is misleading. Correct it and preserve owner values.

Adapt `PurchaseHandler.attempt` to take a freshly resolved offer. Preserve Vault withdrawal,
overflow handling, partial delivery accounting, refunds and the unresolved-purchase shutdown.
Check the quoted price, revision and grant immediately before charging. A changed offer needs
a new confirmation. Keep Buy and Craft in different slots, with distinct costs. A purchase
never consumes materials or triggers the bench.

## The workbench

### Model and recipe

Use the round-four joiner's bench as a private development fixture. Find the 1 by 3 lathe
in the local crew models under `r04`. Check the receipt one directory above and confirm the
two-second `craft` clip.
Its static hitbox runs from `[-24, 0, -8]` to `[24, 16, 8]` in Blockbench units. Use a copy
under the stable ID `fmm_workbench` in an authorized private fixture. Leave the original alone.
Keep draft assets out of source control, public jars and shared builds.

For the final art, build a workshop around a recognizable vanilla crafting table. Leave its
gridded top and tool-patterned side visible. Extend the oak and iron frame with a handsaw and
try square. Keep the centre clear so the player can see the work. Fit three blocks across and
one deep, with a static one-block-high hitbox. Animate the tool and wood shavings for two seconds
in `craft` and return to the rest pose. Preserve the ID, footprint, origin and clip name so a
model update leaves placed benches usable.

Install approved art and `fmm_workbench.yml` under `src/main/resources/models/fmm_default_workbench/`
using a missing-files-only installer like `BundledMagicContent.installDefaults`. Include an
inventory display definition when available. Run it before model preparation on startup, full
reload and import. The placement item comes from `ModelItemFactory.createModelItem` with
`Material.PAPER` and the model ID. Omit `material` from the sibling YAML. Set `voxelize: true`,
`solidify: true` and `scripts: [pickupable.lua]`. Confirm a later asset replacement reaches
existing installs before promising an art update. Copying missing files alone leaves old art in place.

Register `freeminecraftmodels:workbench` as a shaped recipe with one placement item as output.
Make the pattern and ingredients configurable in `workbench.yml`. The proposed pattern uses three
iron ingots, five planks of any wood and a crafting table.

```yaml
recipe:
  enabled: true
  shape: ["III", "PTP", "PPP"]
  ingredients:
    I: IRON_INGOT
    P: "#minecraft:planks"
    T: CRAFTING_TABLE
```

Use a Bukkit `RecipeChoice.MaterialChoice` for planks. Show the configured recipe in the hub.
Require `.workbench.use` to discover, make and use a bench.
Discover it for eligible online players after activation and on join. Refresh the recipe book
when the key is removed or permissions change. Discovery only controls visibility. Enforce
eligibility on preparation and crafting, including shift crafting. Treat a bench item as
tradeable. The use permission still applies at the station. Suppress the recipe if its model,
item, required placement settings or initialization failed. Log a precise recovery instruction.

### Placement, use and removal

Reuse `listeners/ModelItemListener` for yaw, placement, `PlayerPlacementPermissionProbe`
and survival consumption after success. The volume path requires `voxelize`. It checks solid
blocks, and `PropEntity.spawnPropEntity` checks the same model at the same origin. Fake barriers
from `applySolidify` do not reserve real blocks. Use the same rotated cells to reject partial
overlap with another bench, including across chunk boundaries. Check the full protected volume,
avoid loading chunks on demand and leave the item untouched on refusal. Rebuild occupied cells
from loaded persistent stands after startup or chunk load. Release them on removal or unload.

Use the right-click callback in `PropEntity.initializePropEntity` after its spawn grace and a
non-cancelling `PropScriptManager.onPropRightClick`. At that point `InteractionComponent`
has completed the entity protection bridge and `ModeledEntityRightClickEvent`. Route a matching
station to `WorkbenchStations` before seat fallback. Consume even a denied station interaction.
Keep fake-block refresh and the existing reach and wall checks. This preserves `pickupable.lua`
claim and dungeon decisions. A raw block listener or an early model event could open the menu
before a later listener cancels use.

Bind the view to the viewer, world, backing stand UUID, current model, station location and
catalog revision. A player can walk up to any accessible bench. Recheck access, protection,
distance within six blocks, line of sight and the loaded instance on confirmation. Factor the
permission check so confirmation cannot replay scripts or open another menu. Close invalid
views on pickup, removal, unload, teleport, distance, quit or reload. Check only active viewers.
Keep the normal protected three-hit pickup and return exactly one station item. Unloading the
chunk must never pay a pickup.

### Preview and confirmation

Show a placement item preview, exact quantities owned and needed, a missing-material summary
and a separate `Craft one` button. Page long cost lists. Use the same allocation for preview
and confirmation. Show how a tag will be paid before any stacks change.

1. Read storage slots, including the hotbar. Exclude armour, offhand, cursor, crafting grids
   and nested containers. Count only stacks similar to a fresh vanilla stack of that material.
   Leave renamed, enchanted, damaged, tagged and custom items alone.
2. Reserve exact materials first, then satisfy tags from remaining stacks in slot order.
   For the first release reject overlapping tag sets within a cost with a diagnostic. An
   exact oak plank plus any plank is valid. Two tags that can spend the same plank are not.
   This keeps the preview deterministic without double-counting. Include the planned
   material split in the quote.
3. Accept one confirmation per view. Cancel the click, mark it pending and on the next main
   tick revalidate the session and rebuild the quote. A changed cost, material allocation or grant
   requires another preview. Abort on shortage, an invalid station or a second click.
4. Build one real output with `ModelItemFactory`. Clone the storage contents, apply every debit
   to the copy and fit the output after those debits, respecting stack limits. A spent stack
   may free the only slot. If the item still cannot fit, take nothing and ask for space.
5. Apply the complete planned storage state on the main thread without yielding. Keep the
   original slot values, verify the result and restore affected slots on a failed write.
   Log and stop further crafts for that session if restoration cannot be verified. Never
   drop an extra item as compensation. Keep a per-player guard through completion.
6. Only after success, refresh the view and play `playAnimation("craft", false, false)` when
   `hasAnimation("craft")`. Let simultaneous users share a playing clip. The effect carries
   no payment or delayed reward. Closing, breaking the bench or missing the clip cannot
   repeat or undo a completed craft.

## Upgrade and rollback

### Keep purchase-only servers purchase-only

Retain `config.yml` `registerCraftingRecipes` as the master switch. Its current default is
true, including on many upgraded servers. A saved true cannot tell us whether the owner chose
vanilla furniture crafting. Add `registerShapedFurnitureRecipes`, default false. Announce the
one-line opt-in at startup when legacy recipes exist and the new key was absent.

| Master switch | Shaped furniture | Result with healthy content |
| --- | --- | --- |
| false | Either | No FMM recipes or material crafting. The shop still works if configured. |
| true | false or absent | The workbench is the only registered recipe. Convert furniture recipes into costs. |
| true | true | Also register eligible legacy shapes. Show the real grid as an alternative on the detail page. |

`recipe.enabled: false` in `workbench.yml` suppresses just the bench item recipe for owners
who distribute stations themselves. Keep held furniture and placed benches intact. With the
master switch off, an existing bench can show permitted offers but cannot craft.

Read YAML throughout `recipes/`, including owner recipes at the top level. Preserve `model_id`,
`shape`, `ingredients`, `isEnabled`, `shopEnabled` and `shopPrice`. Skip disabled or unresolved
entries. Register only explicit shapes. Suppress any with an entry-specific permission or a cost
that differs from the original bill of materials. Report the reason. Recheck `.workbench.use`
in prepare and craft events. Reject automated output for restricted recipes when no player can
authorize it. Apply the same plain-material checks to the vanilla path.

Keep `/fmm craftify <model>` as the admin shape editor when both switches allow it. Otherwise
explain the override file and show the selected model's cost example before opening any grid.
`CraftifyListener` currently returns grid items on close but clears them on a successful save.
Keep the editor's existing behavior clear in its instructions. Route legacy saves
through the same validation and catalog refresh. Reject conflicts with nested recipe files
instead of creating a second recipe for a model.

### Load and reload together

- Prepare raw definitions in the existing worker paths in `FreeMinecraftModels.asyncInitialization`,
  `prepareFullReload` and `reloadImportedContent`. Include `ItemScriptManager.prepareCatalog`,
  `PropRecipeManager.prepareCatalog` and the owner files. Read pack data in place. Keep
  duplicate and normalized alias diagnostics with both source names.
- On the main thread resolve aliases against the newly loaded models, match installed packages,
  resolve tags and exclude pet IDs after species and variants load. Current recipe activation
  precedes pet startup. Separate preparation from final publication so a half-built list never
  reaches a player. Close old views, retire pending summons and invalidate revision tokens
  before clearing live registries. Cover `clearContentRegistries` and `onDisable`.
- Separate converting legacy shapes from registering Bukkit recipes. Today `registerRecipe`
  builds a `ShapedRecipe` even with registration off. Give `PropRecipeManager` one desired
  set of keys including the bench. Reconcile previous and next keys plus stale owned
  `freeminecraftmodels:prop_recipe_*` keys. Remove obsolete entries on reload, pack removal
  and disable. Snapshot affected recipes for rollback. Leave unrelated keys alone.
- Reject invalid reload input before teardown whenever possible. On activation failure restore
  the previous registrations and matching catalog only if their dependencies still exist.
  After a model rebuild, disable affected actions if the previous generation no longer matches.
  Never serve stale purchases or recipes for removed models. Isolate a bad optional entry at
  cold start and preserve unrelated FMM functions. Log the file, model, reason and recovery.
- Publish the new revision once, before notifying consumers through `FmmReloadedEvent`. Keep
  `ModelMenuHelper` and the old recipe accessors accurate for admin views. Preserve config
  values, inventories and existing world entities across a successful reload.

### Shipped defaults

`ConfigurationFile.saveDefaults` calls `fileSaverOnlyDefaults`. MagmaCore's `UnusedNodeHandler`
removes unknown top-level keys, so keep reading the master switch. Store arbitrary owner entries
under a declared list or use the custom-values loader. Preserve files with owner-defined keys.
Keep downloads and owner overrides separate.

Before adding any retirement rule, ask MagmaGuy about the affected shipped defaults under
`src/main/resources/outdated-config-keys.yml`. Follow MagmaCore's `OUTDATED_CONFIGURATIONS.md`.

| File | Proposed treatment |
| --- | --- |
| `config.yml` | Keep the old value. Update its help and add the opt-in. Avoid resetting unrelated settings. |
| `shop_config.yml` and `pets.yml` | Keep existing translations. Review only shipped help or action strings that actually change. Preserve the existing pet migration rules. |
| New menus, mount and workbench settings, station YAML | No prior default on first release. Revisit after a later change to a shipped default. |
| Pack recipes, model metadata and owner overrides | Leave these out of FMM retirement rules. Read legacy files in place. |

If archival is approved for a generated root YAML, match only proven whole-file hashes of prior
releases. Edited copies must survive. Handle model asset upgrades separately from YAML retirement.
No DLC update is required for these compatibility paths.

## Implementation order and acceptance checks

Each phase can ship on its own. These are proposed Nightbreak Autotester selectors. None ran
during planning. Use the workspace `AGENTS.md`, `PLUGIN_BUILD_OUTPUTS.md` and
`release-tool/release-core/pluginRegistry.js` at implementation time. Publish changed MagmaCore
to Maven Local before packaging FMM with JDK 21. Verify `dist/FreeMinecraftModels.jar` and its
descriptor. Keep private model fixtures out of that jar. Make scoped WIP commits after verification.

### Phase 1. Give players access to mounts

Add MagmaCore's reusable `menus/PagedMenu` and listener with viewer and slot checks. Use its
first page in FMM's `menus/player/MountsSection`. Add `mounts/MountRegistry`, `MountManager`,
`MountsConfig`, `MountsCommand`, `RideCommand` and a filtered ID argument. Start
`MenusConfig` with the mount labels. Wire `PropScriptConfigFields`, `MountCommand`,
`FreeMinecraftModels` and `plugin.yml`. Reuse
`DynamicEntity` and `MountHorseEvents`. Leave the existing bare `/fmm` route intact for now.

- `temp.fmm.player-mount-access`. Stage each v2 pack alone and together. A non-op sees only
  allowed models and rides both through menu and command. Deny a model and retry the typed
  ID. No horse appears. Check missing pack, arbitrary model, scale argument and admin denial.
- `temp.fmm.player-mount-lifecycle`. Move the rider with `move(1, 0, 40, false)`. Require a
  single first passenger, no contact damage to rider or bystander, and one body after rapid
  repeat input. Dismount, check cooldown and resummon after expiry. Cancel spawn and seating,
  teleport before the delayed tick and reload mid-ride. Check both the registry and world for
  leftovers.
- `temp.fmm.player-mount-ownership`. Use two clients to try to steal the pending seat, then
  disconnect the rider. Require no takeover or orphan. Include inventory, hand and dispenser
  shears, drops and XP from the retired `temp.freeminecraftmodels.mount-saddle-guard` fixture.
  Verify an adult saddled pet still mounts and dismounts into its normal pet state.

### Phase 2. Open the player hub

Add `menus/player/PlayerMenu`, section navigation and search. Extend `config/MenusConfig`.
Change `FreeMinecraftModelsCommand` and register `MenuCommand` and `SearchCommand`.
Adapt `PetsCommand`, `PetsMenu` and `PetPassport`. Reuse the phase 1 pages. Feed the new
36-slot Furniture list from `CraftableItemsMenu`'s current query and open `RecipeDetailMenu`
with Back bound to that list. Route Shop to `ShopMenu`. Update the help in
`FreeMinecraftModelsFirstTimeSetupWarner`, command descriptions and `plugin.yml`.
Keep the old recipe path functional until the catalog replaces it.

- `temp.fmm.player-hub`. Check bare and explicit entry as non-op, revoked section grants,
  independent direct commands, absent Vault, translated labels, Back and empty results. Stage
  40 entries. Page two shows the last four. Search and clear, then reload with the view open.
  A stale click must give nothing.
- `temp.fmm.player-pets`. Seed 60 owned records and a separate owner's pet. Check the last
  page, passport, toggle, timed release, changed record and a fresh owner lookup. The other
  pet never appears. Restore the original collection.
- `temp.fmm.player-menu-input`. Exercise a real top-slot click and reject bottom transfers,
  shift, number key, drag and double-click events. Record inventory and cursor before and after.
  Distinguish injected event coverage from real client gestures.
- `temp.fmm.player-hub-bedrock`. On a local Bedrock client inspect labels, missing-model
  fallbacks, navigation, pet confirmation and search. Record which controls the client
  actually operated and inspect the captured frames.

### Phase 3. Separate furniture and sales from Bukkit recipes

Add `workbench/FurnitureCatalog`, `MaterialCost`, `DefaultCosts`, `WorkbenchOverrides` and
`config/WorkbenchConfig`. Extend `ContentPackageConfigFields`, `PropScriptConfigFields`,
`PropRecipeConfig` and `PropRecipeManager`. Make `FurnitureSection` and `ShopMenu` share
details and use `PurchaseHandler` for Buy. Wire both reload paths. Keep today's registration
default and grid instructions. Suppress conflicting or restricted shapes as soon as the
new entry rules apply. Label future material costs as previews. Do not offer Craft yet.

- `temp.fmm.furniture-membership`. Require all seven Basic Furniture entries and their
  correct counts, a loose legacy recipe, a marked pack without prices and an explicit
  exclusion. Exclude a boss, a pet variant, the toy soldier, both sleds and old scenery.
  Remove a pack and check the menu, sale lookup and suggestions after import.
- `temp.fmm.furniture-costs`. Exercise exact tier boundaries, missing hitbox, tag mixing,
  explicit cost precedence, disabled legacy files, invalid materials and duplicate aliases.
  Compare file contents before and after reload. A failed reload leaves valid prior offers
  intact when their models still exist.
- `temp.fmm.furniture-shop`. With crafting disabled, check the shop is hidden without a
  provider. With a catalogued economy fixture, check custom prices, revoked grants, changed
  quotes, insufficient funds, single withdrawal, overflow and refund on failed delivery.
  The reviewed FMM target has no Vault provider. Report the live economy cases as unverified
  until that fixture exists. Exercise offer decisions and compensation with a test double
  separately if in scope.

### Phase 4. Ship the station and change the default together

Add `workbench/BundledWorkbenchContent`, `WorkbenchStations`, `WorkbenchRecipe` and
`CraftAction`. Change `ModelItemListener`, `PropEntity`, `DefaultConfig`, `PropRecipeManager`,
`CraftifyCommand`, `CraftifyListener`, the furniture detail view and lifecycle registration.
Retire redundant player recipe screens and listeners once both cost and optional grid views
work. Only ship the new default with approved station art. If station loading fails at runtime, fail
closed and explain how to restore service. Verify final art with the same checks as the
private development fixture.

- `temp.fmm.workbench-upgrade`. Compare fresh startup, saved true, saved false and explicit
  shaped opt-in. Assert the exact FMM recipe keys, discovery, result metadata, legacy grids
  and shop access. Disable a recipe, remove a pack, exercise both reload paths and inject a
  registration failure. Check rollback and absence of duplicate or stale keys. Confirm the
  disabled editor cannot accept or consume an ingredient.
- `temp.fmm.workbench-placement`. Craft and place the bench in both orientations. Try a blocked
  end cell, a protected end, an overlapping end and a wall click. Check cancelled bridge,
  model and script interactions. Reload the chunk, reopen the same station and pick it up.
  Require one item returned and no ghost cells.
- `temp.fmm.workbench-payment`. Use the real client to open the bench, select a chair and
  confirm. Assert exact slot deltas and one placeable output. Check a short bill, mixed woods,
  reserved exact materials, custom items, armour, offhand, full storage with and without a
  freed slot, double input and forced write failure. No rejected transaction changes storage.
  Inspect a frame during `craft` and prove the item arrives before the clip ends.
- `temp.fmm.workbench-stale-view`. Change permission, quoted cost, inventory and distance
  separately between preview and confirmation. Break and replace the bench in the same spot.
  Each stale click delivers nothing and spends nothing. With two viewers, check independent
  bills and one output per successful confirmation.
- `temp.fmm.workbench-bedrock`. On the local Bedrock client verify the placement item, reach,
  tap targets, cost labels, delivery and clip against the approved asset.

### Running these checks later

Read `.claude/rules/autotester.md` first. Follow "Add a temporary check" in
`TestBeds/harness/DEVELOPING.md`. Look up retired fixtures in `temporary-check-log.md` and
recover their source by commit. Retired selectors must be re-created before use. For other harness
work follow the three manuals required by the rule.

Use `plugin = "FreeMinecraftModels"` on the default native target, with `content = "freeminecraftmodels"`
when it supplies the needed packs. Otherwise use a permitted `authored-pack` fixture via
`NIGHTBREAK_AUTOTESTER_AUTHORED_PACK`. Prefer Omarchy for eligible runs. Use a staged floor,
`borrowActor`, `track` and `onRestore` for op state, permissions, files and other borrowed data.
The default Java actor is an operator. Remove op before asserting player access. Use `command`,
`click`, `look`, `press`, `move` and server-side assertions for the actions they support.
Use a dedicated native check for two clients or disconnects. Use the local Bedrock procedure
for actual Bedrock evidence. Report a missing capability as a gap.

Group compatible selectors in `qualify --watch --detach`. Open the run's private monitor in a
separate visible Brave window for its lifetime. Inspect failed steps, snapshots and frames,
finish the watch, verify the final result and close only that window. After reporting, consume
the result with `runtime-cleanup --consume-result <result> --apply`. Commit each temporary
check before retiring it, remove it in a second commit and record both in the ledger and index.
Remove temporary fixtures. No release or DLC publication follows from these checks.

## Decisions for MagmaGuy

1. Keep `/fmm`, `/fmm menu`, `/fmm mounts` and `/fmm ride <id>` with the proposed grants?
   Should declared mounts, including the premium sleigh, be open to players by default?
2. Do three iron ingots, five planks and a crafting table fit the bench? Are the furniture
   tiers right, and should any category start with its own cost?
3. Keep crafting at a placed bench only? Keep Shop as a filtered view with a Buy button on
   the same detail page?
4. Apply the shaped opt-in to existing servers with the old switch on, while preserving
   purchase-only servers? Keep `craftify` as a legacy editor or also build a cost editor?
5. Are translated chest menus enough for Bedrock, or should the first release include forms?
6. Use the private prototype only for development and wait for approved final art to ship?
7. Once the changed shipped defaults are known, should any prior versions be archived through
   `outdated-config-keys.yml`? The recommendation is to preserve current files and add keys.
