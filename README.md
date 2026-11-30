# ClanPlugin
Clans fuer Spigot/Paper 1.21.x (Java 21). Build: `mvn package` oder GitHub Actions.

Befehle: `/clan help` zeigt alle (create, disband, invite, invites, accept, deny, join, leave, kick, promote, demote, transfer, sethome, home, delhome, settings, info, members, list, top, chat, rename, tag, description, motd) sowie `/cc <Nachricht>`.
Admin: `/clan forcedisband <Clan>` (Permission `clan.admin`).
Daten: `plugins/ClanPlugin/clans.yml`, Einstellungen in `config.yml`.

## Menue
`/clan` (ohne Zusatz) oeffnet das Menue. Ohne Clan zeigt es Gruenden, Einladungen und offene Clans.

## Kaempfe
`/clan fight <Clan>` fordert heraus, `/clan fight accept|deny|stop|status`. Kills zwischen den Clans zaehlen als Punkte, der Kampf dauert `fight-minutes` (BossBar-Anzeige).

## TAB / PlaceholderAPI
Mit PlaceholderAPI gibt es `%clan_name% %clan_tag% %clan_prefix% %clan_suffix% %clan_role% %clan_members% %clan_kills% %clan_wins%`.

## Farbcodes
`&a`, `&l` usw. und Hex `&#RRGGBB` funktionieren im Kuerzel (`/clan tag &6ABC`), in Beschreibung, MOTD und im Clan-Chat. Der Clan-Name bleibt ohne Farben.

## Arena
Admin: `/clan arena set 1` und `/clan arena set 2` (Spawns der beiden Clans). Bei `/clan fight` werden alle Online-Mitglieder in die Arena teleportiert, PvP ist an, Loot bleibt am Boden und kann geklaut werden. Wer stirbt, scheidet aus; wenn ein Clan komplett ausgeschieden ist, endet der Kampf. Spaetere Mitglieder: `/clan fight join`.
