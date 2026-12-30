![EasyEconomy](docs/banner.png)

# easyeconomy

a server-side fabric economy mod for minecraft 26.1.2, 26.2, 26.3 and 26.4 (the 26.4 jar covers 26.4.1). geyser friendly by design (see below).

- player balances with /balance, /pay and admin /eco
- physical currency items with a small built-in resource pack. coins are
  money, not crafting material: they are refused in player crafting, the
  crafter block, the cartography table and villager/wandering-trader trades
- a server shop you fully configure: items, prices, per-player buy limits
- player shops: list items for sale, buy and sell between players
- server-made challenges with coin rewards (advancements, obtaining items, and more).
  completing one pops the golden "challenge complete" advancement toast
- floating Java menus for the server shop, player market, inventory sales, challenges and admin tools
- plain chest fallback when the server pack isn't loaded; native Bedrock forms through Floodgate for supported menus

needs fabric loader and fabric api on the server only. clients need nothing
to join and play, but coins carry a custom item model that only the resource
pack defines: a client without the pack (or without the mod, which bundles
it) sees coins as the purple-black missing-model cube. names and tooltips are
still right and money works the same. so take the pack: the server offers it
to players on join (see below), or install the mod on the client.

## floating Java menus

`worldMenus` defaults to `true`. The resource pack sets itself up: players are offered it when they join and download it over the Minecraft port, so there is nothing to host and no extra port to open. It is sent as its own optional pack, next to any pack in `server.properties`. Players who decline it, or whose download fails, get the chest menus and a private message saying why. Behind a Velocity or BungeeCord proxy the automatic download can't reach the server: host `easyeconomy/easyeconomy-pack.zip` yourself and set `packUrl` to its link. `autoPack=false` turns it off. Upgrading from 2.0 or a 2.1 build: if `server.properties` points at an old EasyEconomy pack, clear `resource-pack` and `resource-pack-sha1` and set `require-resource-pack=false`, or players are asked twice.

Aim at a button and click. Sneak or click the close button to leave. The menu is anchored in the world in front of you, and closes if you walk more than 2.6 blocks from where you opened it. The stock Java crosshair remains your aim point. The server doesn't move your player or change your game mode. Buy and sell actions show the exact total before you confirm. Admins can open the Shop and Settings tabs with `/easyeconomy config`. Text settings and item IDs use a short private in-game chat prompt, while prices, limits and toggles have controls in the menu.

## geyser and bedrock players

Players recognized by Floodgate use native forms where supported (`bedrockForms=true`). Those forms and the classic chest fallback don't require the Java pack. The floating display menus aren't sent to Bedrock players.

menu icons on bedrock: the mod builds a bedrock resource pack
(easyeconomy-bedrock.mcpack) and a geyser custom-item mapping next to the
java pack zip, carrying the menu button icons and the coin art. with geyser
installed (config/Geyser-Fabric exists) they are copied into geyser's packs/
and custom_mappings/ folders automatically; set bedrockPack in the config to
turn the build or the install off. geyser reads those folders at startup, so
a change logs a restart reminder, and geyser's enable-custom-content option
must be on. what bedrock players then see: the pack's icons on the menu
buttons and the coin art on currency, in the vanilla chest frame - the
drawn menu background and painted title stay java-only, and item icons
only appear while guiTheme (or guiTitleBadge) is on. without the mapping,
bedrock menus show the plain carrier items, never broken textures.

if you also run floodgate on the server, easyeconomy notices it (soft
dependency, nothing else is used) and logs when a bedrock player joins, so
admins can tell platforms apart in the log. floodgate is optional; without it
the mod behaves identically and simply skips that log line.

## setup

drop the jar into `mods/` next to fabric api, start the server once, then edit
`config/easyeconomy/config.json`. shop items live in `config/easyeconomy/shop.json`,
challenges in `config/easyeconomy/challenges.json`.
`obtain` challenges count items collected from eligible block, mob or fishing loot, not
ordinary inventory drops or crafting. `mine` challenges count natural blocks, or
crops harvested at maturity. The server records block placement starting with
this version; existing blocks have no placement history. On upgrade, unfinished
`obtain` and `mine` progress from the old stat system resets. Completed goals,
cooldowns and earned pending rewards are kept.

A challenge can name a related Minecraft dimension in its optional `dimension`
field, for example `minecraft:the_end`. Catalogs that cover multiple tracks get
All, Overworld, Nether and End views when populated. Locked tracks stay
viewable. Their menus display the
portal status read from Disable Dimensions v0.12. Conditional gates are labeled
"Portal rules apply". This hint does not change portal rules or decide whether
a challenge reward is earned.

to sell a set of items as one entry, list them under `groups` in `shop.json` and use a `group` entry instead of an `item`. the generated file has an example.

## commands

- `/balance` (alias `/bal`) - your balance; admins can check others
- `/pay <player> <amount>` - pay another player
- `/shop` - open the server shop
- `/sell` - select stacks in the floating sell menu, or sell the held stack on the classic route
- `/sell hand` - sell the held stack without opening a menu
- `/challenges` - open the paginated challenges menu
- `/baltop` or `/leaderboard` - rank player wallet balances (ties share a rank)
- `/withdraw <amount>` - turn balance into currency items
- `/deposit [all]` - turn currency items in hand (or inventory) into balance
- `/playershop` (alias `/ps`) - browse and buy player listings, or list an item straight from the gui:
  select a stack and price in the floating menu; in the classic GUI, hold it and use the price steppers.
  "My Listings" cancels your own listings and takes the item back
- `/ps sell <price>` - list the item in your hand for sale at an exact price
- `/eco give|take|set <player> <amount>` - admin balance control
- `/easyeconomy config` - operator shop and settings editor
- `/easyeconomy reload` - reload configs

## selling to the server

left-click a sellable shop entry while carrying a matching plain stack to
sell it at that entry's price. shift-left-click also sells matching plain
stacks from the hotbar and main inventory. offhand and armor are never swept.
right-click, drag, number-key, drop and double-click inputs do not sell.
coins and items with extra components, names, enchantments or container
contents are not sold to the server, by the gui or /sell. damaged items are
refused too. repair them first. default-denomination coins issued before this
release still stack with new coins; legacy custom-denomination coins may
need separate inventory slots.

## crash safety

player-shop trades are journaled: every list, buy and cancel records its
intent (including both balances before a buy) and each durable step to
disk (fsync, atomic rename) before moving on. delivery only happens after
its journal mark is durable, so a refund can never meet an item that was
handed out. forced player-data saves are verified by reading the saved
file back - vanilla's save call swallows write failures and returns
normally, so the read-back is the only proof. a save that cannot be
verified before the other side exists aborts the trade; a save that
cannot be verified after delivery lets the payment stand, because
refunding against goods that may already be durable would duplicate
them - the player is warned and the log asks an admin to compensate. money moves
are durable-or-rolled-back: if the flush fails, the in-memory move is
reversed, so a live balance can never claim a payment the disk does not
have. recovery reads ground truth (the durable balances, the escrow
contents), keeps the journal until a refund is actually durable, and
escalates to the log when a seller can no longer cover one. the same
ordering holds for /deposit, /withdraw, /sell and the server shop:
removal durable before creation durable, each side verified, and the
few post-delivery windows above always loss-biased.

## performance

measured with `gradle perfCore` on this repo's harness (numbers from the
build machine, yours will differ):

- ~620k balance transfers/sec, ledger append included
- full account save with fsync: ~1.4 ms at 1,000 accounts, ~11 ms at 10,000
- ~4m currency splits/sec

stat-based challenge progress polls once per second per online player, a handful
of map lookups per challenge. by design the economy should not show up in
your tps; that is a design assertion from the workload shape, not a
measured guarantee.

## testing

every feature claim above is backed by a test you can run:

| claim | test |
| --- | --- |
| balances, /pay, /eco, limits, overflow safety | `gradle check`: 43 economy-core assertions, including an 8-thread transfer race proving money is conserved |
| crash-safe player shops | `gradle check`: 179 transaction assertions - a crash injected at every step of list/buy/cancel, restart + recovery, forced write failures, recovery crashing mid-refund, refund flush failure with same-process retry, seller-unable-to-cover refund, silent player-save failure, full inventory, unreadable-journal gate |
| currency forgery rejected | integration: anvil-renamed "coin" and tag-forged wrong-base item both rejected |
| shop, sell, limits, guis | integration: real chest-menu clicks through every flow |
| challenges pay out | integration: kill stat and eligible loot pickup complete challenges; a reward earned at full balance goes pending and pays when there is room |
| state survives restart | integration verify phase: balances, buy limits, challenge progress, escrow |
| performance numbers | `gradle perfCore` re-runs them |

the integration suite is `tools/selftest.sh`: it boots a real server, joins
two fake players, runs 92 checks through the real command dispatcher and
real menus, restarts, and verifies persistence with 6 more. it is gated on
a jvm flag and never active in normal play.

## known limits

- crash recovery is loss-biased by design: a crash in a measured window
  can lose an item or coins, but the tested fault model has no path that
  duplicates either. the known windows: after a buy's delivery mark is
  durable and before the buyer's inventory save is verified (the paid
  item); after a listing's hand-clear is saved but before the listing
  reaches disk (the listed item); after a cancel removes the listing
  from escrow and before the returned item's save is verified (the
  returned item); after a shop buy or /withdraw whose inventory save
  cannot be verified, where the sale or withdrawal stands and a crash
  may lose the delivered goods. each window logs loudly for an admin to
  refund. these are the windows the suites exercise; they are not a
  proof that no other window exists.
- when an inventory save cannot be verified after a delivery, the code
  never guesses: the payment stands, because refunding against goods
  that may already be saved would duplicate them. admins compensate
  from the log instead.
- if a seller has spent the payment before recovery can refund it, the
  refund cannot be completed automatically: the journal is kept, trades
  are blocked, and the log asks for an admin.
- save verification reads the saved player file back and compares the
  inventory. if minecraft's file layout changes in a future version the
  verification may not match; the code then logs once and degrades to a
  plain forced save, so it is not unconditionally fail-closed and the
  guarantees above no longer hold in the degraded mode.
- the automatic pack download goes over the Minecraft port, so it can't work
  through a Velocity or BungeeCord proxy. set `packUrl` there.
- stat-based challenge progress polls once per second, so rewards land up to a
  second late. progress only counts what happens after a player is first
  seen; existing stats never complete a challenge.
- playtime challenges count minutes played since first join.
- storage is json files, single-server. no cross-server sync, no database.
- /withdraw refuses when the coins cannot fit in your main inventory;
  huge amounts in small denominations need many free slots. set
  denominations that fit your max balance.
- floating menus are Java only. bedrock players get native forms where
  supported, otherwise the chest menus.
- admin mistakes are corrected with /eco; the ledger records every change.
- shop menus reopen after a successful buy or sale so the title balance
  and buy limits repaint. a stack riding the cursor at that moment
  settles back into your inventory, the vanilla settlement for a closing
  menu; nothing is lost, and the integration suite checks the settlement.

license: mit
