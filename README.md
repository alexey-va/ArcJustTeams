# ArcJustTeams

Addon for justTeams on RusCrafting. Bare `/team`, `/clan`, `/guild`, and `/clans` open a native Paper Dialog flow. `/team quests`, `/clan quests` and `/guild quests` open the shared ArcRanks clan quest board; other explicit subcommands retain their native routes.

`/clans admin` shows settlement synchronization and dungeon participation
requirements to online players with `arcjustteams.admin` and the local console.
Only the local console can request `/clans debug` for current integrations,
nameplate refresh, party preparation and settlement work. Both routes also
work under `/clanmenu`.

The hub adds:

- native creation, a ranked team catalog, member/invite/request management, settings, ranked alliance suggestions, quests, localized buff details, and confirmed tier upgrades;
- named shared Lands settlements on the root with native spawn travel and a paginated settlement browser;
- multiple shared Lands settlements: every team member may link only a settlement they own, and team members are added to every linked settlement without removing existing residents;
- an EliteMobs group-run counter for teams;
- one multiline overhead display with rank, optional clan, nickname and health/absorption, with a viewer-specific PvP icon and exclusive ArcEvents target ownership;
- no hand-off from the team flow to justTeams chest menus.

Clan quests belong to ArcRanks. The addon publishes immutable cached clan membership through `ClanMembershipProvider` and opens the same native flow through `ClanQuestMenuApi` (`arc-ranks-api:0.1.3`, compile-only). Shared dialogue history is retained. ArcRanks is optional; its absence produces an explicit unavailable state. Disable both `features.team_quests` in justTeams/config.yml and `settings.enabled` in justTeams/quests.yml to retire the old quest engine. Existing clan balances, points and native quest records are not rewritten.

The separate EliteMobs run counter remains observational and grants no money, team points or loot; it no longer forwards progress into native JustTeams quests.

The hub uses Russian for every client by default. Set `locale.default: en` for
English, or `locale.use-client-locale: true` to follow the client's language and
fall back to `locale.default` for unsupported languages. Both language catalogs
remain available. There is no plugin reload command; apply file changes with the
next server restart.

Build with `./gradlew check`. The shaded plugin is written to
`build/libs/ArcJustTeams-<version>.jar`. Delayed post-action refreshes are bound to
the current native-dialog visit and are ignored after navigation or dismissal;
ordinary internal transitions keep the dialog window open.

Nameplates require ArcCore with the `ArcNameplateClaim` API (
ArcCore 0.1.24), PacketEvents and PlaceholderAPI. ArcEvents 0.5.28 publishes exclusive ownership
for participants, escrow recovery and preparing phases. Known native world/protection
denials are shown per viewer. The optional
`ArcPvpService` (`arc-dungeons-api:0.1.2`, ARC 1.4.477) owns settlement and
clan denials; `ArcPvpNameplateBridge` queries it without sending denial messages.
Older providers safely show an unknown state. Native Lands relationships are
not used as a second policy where ARC intentionally bypasses them. The health row
shows red ⚔ when native checks and ARC permit PvP, green ⛨ for a known denial,
and ? when the ARC query is unavailable. Other combat listeners may still veto
a hit; the icon reflects the native and ARC checks. The rank comes from the
LuckPerms prefix; the real nickname is literal white text. AFK is omitted.
The ops TAB configuration hides its native identity only on Spawn/Survival
when `%arcjustteams_nameplate_ready%` reports ownership for that target. The pillory
keeps that tag hidden while ArcOrigin shows the nickname on its public notice.
Event claims and unavailable capture restore the native identity. Source-backed
previews do not establish client appearance.

The `%arcjustteams_tab_suffix%` placeholder returns the complete, bracket-free player-list
suffix. It measures the rank badge, CMI nickname (including AFK styling) and clan tag against the
RusCrafting pack. Tags align to the widest current row, with at least three spaces before the badge.
Owners and co-owners choose one of eight styles under clan settings, including an unframed tag.
Graphite is the default. The style is saved through the native justTeams custom-data API.
Active clans share a cached style per server, refreshed off the gameplay thread every ten seconds.
Spawn and Survival exchange just their local maximum and an ephemeral sender ID once a second
via ARC pub/sub. After three seconds without an update, only local rows determine the width.
Native `%justteams_colored_tag%` supplies explicit colors, gradients and visibility.
Uncolored tags use a stable pseudorandom palette keyed by the native clan ID, including existing
clans. Automatic color selection does not write to team records. The same snapshot provides
the compact badge before the real name in the overhead display and after the name in CMI chat.
`%arcjustteams_chat_tag%` includes a colour reset and one trailing space only when a tag is visible.
Only TAB adds alignment padding. Placeholder reads never call a native provider or storage.

The complete display follows the native nickname's world anchor with one-tick
position interpolation. Rank, optional clan, nickname and compact health row
share its camera plane, full text brightness, shadow and background. Rank is
on its own top row; the optional clan tag precedes the nickname on the middle
row, and health/PvP stay on the bottom row. The lower edge clears the projected head by 0.30 blocks
at a horizontal view. This follower does not inherit passenger movement prediction.
Identity updates remain active for idle viewers and third-person camera views;
normal packet budgets and privacy checks still apply.

Buff details and controls use the unchanged native pool and prices. The addon
reflects into the verified justTeams 2.8.1 headless native action; it never
opens its chest menu or accesses storage. Mutations serialize through a bounded
native queue fence, including startup and interrupted operations. The native
API still supplies no durable payment/save receipt; see
[the exact runtime compatibility evidence](docs/justteams-compatibility.md).
Settlement travel delegates to `lands:lands spawn <name>` as the player and
therefore retains Lands fees, combat gates, warmup and destination checks. An
accepted command is not a confirmed arrival.

## Native clan test on Paper 26.3

Run with Java 25 and the adjacent arc-core checkout at the CI revision. The
server binds to 127.0.0.1 on port 25565. Use a disposable working directory.

```bash
export PAPER_E2E_ARC=false
bash ../arc-core/.github/actions/paper-e2e/prepare.sh
bash src/test/e2e/prepare-providers.sh
TEST_TIMEOUT=90000 bash ../arc-core/.github/actions/paper-e2e/run.sh build/plugwright --shared-client plugwrightTest
```

Two players without operator privileges create a closed clan, request admission
and approve it. The test checks rejected input, the roster, owner controls and
each player's view of the nameplates after reconnecting. justTeams uses its
bundled single-server H2 configuration. No external database is required.

The [fixture](src/test/e2e/prepare-providers.sh) pins justTeams 2.8.5,
PlaceholderAPI 2.12.3 and Vault 1.7.3. Install Vault alongside justTeams.
Even with payments disabled, the gateway's reflection on justTeams 2.8.5
resolves method signatures that reference Vault's `Economy` class. These
checks cover the membership flow only. They do not validate buff purchases.
