# Player menu and workbench

Open `/fmm` or `/fmm menu`. Home shows the collections you can use in this
world. A single destination opens directly. For example, a server with only
priced items and no recipes takes you to Shop. With no collections, Home
offers the bench guide if the workbench is available. Server owners can
open Setup to add content.

Choose **Bench guide** to see your server's crafting grid and ingredient counts. If the server supplies the workbench, the
guide skips the recipe. Place the bench across three clear blocks and right-click
it to browse furniture. The placed bench displays 30 pieces at a time. Select a
piece on the left to update the preview and material counts on the right. Red
counts mean you need more of that ingredient. Hover over the ingredient to see
your stock. Click the preview for full details, including any shop offer. A book
in the action row opens a longer recipe. A gold ingot opens the bill for a paid
recipe. Review the materials and Vault fee before selecting **Craft one**.

Use the bottom row to filter by furniture type or pack, search and change
pages. When the catalog includes paid recipes, **Can craft now** checks both
your materials and your Vault balance. If the economy is unavailable, the filter
hides paid recipes. The first button clears an active filter. Going back from
the details keeps your place.

The spindle turns slowly while the bench is idle. After a successful craft,
the menu closes so you can watch the lathe speed up and the press descend.
Right-click again to make another piece. If your materials changed or there is no
room for the item, the menu stays open.

The current model has a yellow **PLACEHOLDER** sign on both long sides. The
workbench works while the artwork is in progress.

Choose a section and select **Search**. Enter a term such as `chair` in the
dialog. If you see a chat prompt instead, use `/fmm search chair` within
30 seconds. Select **Clear filters** to return to the whole list.

- **Furniture** shows materials you have and what you still need. You can preview from
  anywhere. To spend materials, open the furniture workbench you placed in the world.
- **Find pets** shows a wild species you can tame here. Look in the suggested
  habitat and feed an adult the pictured food. Check the portrait for other
  foods, biomes and any time restriction. Use the arrows to see other species.
  Cosmetic servers grant pets through their own rewards or staff.
- **Pets** shows your collection. Use the book to reopen Find pets while
  you have space for another pet. Select a pet to bring it along, send it home or open
  its passport. Release requires a second click within five seconds. Ride a saddled
  adult pet in the world as usual.
- **Mounts** lets you ride a model your server has made available. Sneak to dismount.
  The mount disappears. Wait five seconds between successful summons by default.
  If you have no mounts, `/fmm mounts` explains whether riding is disabled in
  this world or you need server access.
- **Shop** appears when the server offers furniture for sale through Vault. Buy spends
  money. Craft one spends the listed materials and any configured crafting fee.

Bedrock players and players who decline the pack get ordinary inventory items
with names and descriptions. The crafting table opens the bench guide, the
book opens instructions, and the door goes back. Use the search command
when prompted in chat.

## Server settings

All permission names below start with `freeminecraftmodels.`. The individual player
commands work even if you withhold `menu`. The settings files live in the plugin's
data folder. Edit `menus.yml` to translate the new labels and instructions.

| Permission | What it allows | Default |
| --- | --- | --- |
| `menu` | `/fmm` and `/fmm menu` | Everyone |
| `pets` | `/fmm pets` | Everyone |
| `shop` | `/fmm shop` with an enabled shop and economy provider | Everyone |
| `workbench.use` | Make, place and use a workbench | Everyone |
| `mounts` | `/fmm mounts` and `/fmm ride <id>` | Everyone |
| `mount.<id>` | Ride that declared mount, with the `mounts` grant | Everyone unless configured otherwise |
| `mounts.bypasscooldown` | Skip the wait between rides | Operators |

Keep `/fmm mount <model> [scale]` and the wildcard permission for admins.

### Upgrading from shaped recipes

On startup, MagmaCore moves recognized, unedited versions of `config.yml` and
`shop_config.yml` to `plugins/MagmaCore/outdated files/FreeMinecraftModels/`.
FMM recreates those files with the workbench settings and updated shop help.
Custom settings stay active, including `registerCraftingRecipes: false`.

Keep existing recipe files in `recipes/`. FMM counts occupied cells to calculate
the bill. A Basic Furniture chair costs four oak fences and two oak slabs. You can
mix stacks. FMM uses plain items in storage and the hotbar. It leaves named or
modified stacks, armour and the offhand alone.

| `registerCraftingRecipes` in config.yml | `registerShapedFurnitureRecipes` | Result |
| --- | --- | --- |
| `true` | `false` (default) | Register only the workbench. Craft furniture there. |
| `true` | `true` | Also register eligible legacy shapes and allow `/fmm craftify <model> legacy`. Only this legacy editor consumes the grid. |
| `false` | Either | Disable material crafting. The shop can still sell furniture. |

With legacy shapes enabled, a furniture permission, a positive crafting fee or a
replacement cost suppresses the old grid. An owner who supplies stations
directly can set `recipe.enabled` to `false` in `workbench.yml` while keeping
material crafting enabled.

Make the bench at a vanilla crafting table. Leave the top row empty. In the middle
row, put a smithing table on the left, a crafting table in the centre and a
cartography table on the right. Fill the bottom row with three planks. You can
mix wood types. Minecraft also accepts the same pattern in the top two rows.

FMM updates the original development copy of `workbench.yml` only if the
entire file is unchanged.

The placed workbench uses three client-side barriers. FMM keeps them in place
through block updates and chunk resends while the bench is visible, and restores
the underlying blocks when it disappears. The world itself stays unchanged.

FMM installs missing files under
`models/fmm_default_workbench/`. It also updates exact copies of the unmarked
development model, its inventory icon and its item settings, and the original
lathe without an idle animation. Edited files stay in place.

### Furniture and costs

The 3×3 preview uses the generated Java pack on Minecraft 1.21.6 and later.
FMM renders transparent 128×128 images from the cuboids in each furniture
model's sibling display JSON during pack generation. By default it keeps the
display model's GUI rotation and fits the piece to the square. A model without
a usable preview keeps its regular icon. The placement item is unchanged.

To reframe a piece, set `preview.yaw` and `preview.pitch` in degrees under
`workbench` beside the model, or under its entry in `workbench_overrides.yml`.
The owner override takes precedence for each angle. For an exact shot, place
a transparent `<model>.preview.png` next to `<model>.bbmodel`. It must be
128×128 and takes precedence over automatic rendering. Reload FMM and use the
updated resource pack to see the result.

Add a `workbench` section to the YAML beside a placeable model. A dedicated
furniture package can opt in all its eligible pieces with `workbench: true` in
its `content_packages` file. In a mixed package, mark each piece individually.

```yaml
workbench:
  enabled: true
  category: seating
  preview:
    yaw: 138
    pitch: 20.5
  cost:
    "#minecraft:planks": 4
    WHITE_WOOL: 2
  craftPrice: 12.5
  shopEnabled: true
  shopPrice: 75.0
```

The first applicable cost wins. FMM checks the owner override, the model cost,
the old recipe, then the category and inclusive volume tiers in `workbench.yml`.
Each cost replaces the whole bill. Quote tag keys in YAML. Exact materials have
priority over tags. Two tags in a bill must have disjoint item sets.

Keep local changes in `workbench_overrides.yml`. Use the normalized model ID.
An explicit `enabled: true` can include loose furniture. A permission applies
to buying and crafting. A disabled legacy recipe stays disabled unless the owner
explicitly re-enables it.

```yaml
models:
  - model: bfp_chair
    permission: server.furniture.chair
    cost: { SPRUCE_PLANKS: 6, WHITE_WOOL: 1 }
    shopEnabled: false
  - model: bfp_closet
    enabled: false
```

### Editing furniture in game

Admins with `freeminecraftmodels.*` can open **Recipe editor** from the admin
content browser or run `/fmm craftify`. Use `/fmm craftify bfp_chair` to go
straight to a model. The picker includes disabled furniture. Use its filter
to include loose models. Mounts and pets have their own settings.

1. Select an ingredient to edit its quantity or remove it. **+ Add** opens a
   searchable list of Minecraft items. You keep everything in your inventory.
   For a longer recipe, select the material count to see the full list.
2. Select the row with the four squares to choose **Craft + Shop**, **Craft
   only**, **Shop only** or **Disabled**. Removing the last ingredient asks
   whether to move the piece to Shop. A craft needs at least one ingredient.
3. The gold ingot sets the Vault fee charged alongside materials. The emerald
   sets the direct purchase price. Select a number to replace the current
   value, or adjust it with the plus and minus buttons. **Apply** updates the
   draft. The global crafting and Shop switches still apply.
4. **Save** updates `workbench_overrides.yml` and the live catalog immediately.
   A changed file or catalog blocks a stale save. If someone edited the file
   outside the game, reload FMM before editing again.

**Reset** previews the pack settings. Confirm to put them in the draft, then
save to clear the editor's overrides. Model permissions and preview angles
stay in place. The back arrow offers to discard unsaved changes. Closing the
inventory discards the draft. The original model and pack recipes stay intact.

The optional legacy editor still uses physical ingredients. With shaped
recipes enabled, run `/fmm craftify bfp_chair legacy` to edit the vanilla
shape of an eligible piece.

### Vault crafting fees

To charge 12.50 for each chair while keeping its usual ingredients, merge the
following entry into the `models` list in `workbench_overrides.yml` and reload FMM.

```yaml
models:
  - model: bfp_chair
    craftPrice: 12.5
```

The fee is independent of `shopPrice` and works with the shop disabled. FMM
checks these settings in order and uses the first one present.

1. `craftPrice` on the owner override in `workbench_overrides.yml`.
2. `workbench.craftPrice` in the YAML beside the model.
3. Top-level `craftPrice` in the legacy `recipes/<model>.yml`.
4. Top-level `defaultCraftPrice` in `workbench.yml`, which defaults to zero.

Use a finite, non-negative number. Set `craftPrice: 0` to waive an inherited
fee. An invalid fee disables crafting for that entry. A positive fee requires
Vault and a registered economy provider. If either is unavailable, the player
cannot craft that piece. Material-only recipes still work.

Recipes with materials and a fee require a placed workbench. FMM leaves
their vanilla shapes unregistered to prevent free crafting. The fee applies to
each finished piece and leaves the recipe for building the station unchanged.

### Selling furniture without a recipe

Set `enabled: true` in `shop_config.yml` and install Vault with an economy
provider. To sell a chair for 12.50 without any materials, merge this entry into
`workbench_overrides.yml` and run `/fmm reload`.

```yaml
models:
  - model: bfp_chair
    cost: {}
    shopPrice: 12.5
```

Omit `cost` to keep the usual ingredients. An explicit `cost: {}` removes them
and keeps the piece off both the workbench and the vanilla crafting grid.
Players can buy the piece in **Shop** or from its **Shop only** entry in
**Furniture**. The same settings work in a model's `workbench` section.

If there are no materials, FMM uses `shopPrice` or falls back to a positive
`craftPrice`. It charges only once. This also applies to a legacy recipe with
neither a shape nor ingredients. Setting `shopEnabled: false` still blocks the
sale, and the player's shop and model permissions still apply.

### Mounts

For a new land mount, put this in the YAML beside the model. Optional
`riding.seatHeight` uses Blockbench pixels. Otherwise FMM uses the first seat
bone when present and the horse's normal seat for a static model without one.

```yaml
mount:
  enabled: true
  name: "&fOak Sled"
  icon: OAK_BOAT
  scale: 1
  riding: { speed: 0.3, jump: 0.7 }
```

Both Christmas Mount v2 packages work when installed and enabled. A player can
use `/fmm ride christmas_mount_free` or `/fmm ride christmas_mount_premium`.
To reserve the sleigh for a rank, give the rank the
`freeminecraftmodels.mount.christmas_mount_premium` permission and set the
following in `mounts.yml`.

```yaml
cooldownSeconds: 5
disabledWorlds: []
mounts:
  - model: christmas_mount_premium
    permissionDefault: false
```

A mount override with `enabled: false` disables the entry. You can also declare
a loose mount with `enabled: true` and the same fields as a model declaration.
Pet riding settings stay in pet files. Use separate model IDs for mounts and pets.
