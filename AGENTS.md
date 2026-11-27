# ArcJustTeams

- This is a standalone addon. Never patch or access justTeams storage directly.
- Keep the justTeams integration behind `JustTeamsGateway`. Buff editing supports the verified 2.8.1 (`e8e420c69ef41cc8c775ed2b0c4ad1fc73b6e2af115fffc59713a3a545f946a8`) and 2.8.5 (`f0efb901dcb2ccd9558ff470d8ca2b66c5c4c60b56b1a37f12d303c45084815b`) runtime contracts.
- Player-facing navigation uses Paper Dialog through ARC Core. Keep Russian and English locale keys in parity.
- EliteMobs 10.8 party calls stay behind the one-time cached `EliteMobsPartyBridge` until upstream issue #217 provides a result-based API. Never reflect into ARC or arc-core classes.
- Lands links are owner-selected and additive. Never remove land members automatically.
- EliteMobs completions may record activity, but must not grant money, points, or loot without a separate economy balance review.
- Focused verification: `../ArcGiveaways/gradlew check` from this directory.
