# ConfigHistory

A config can change without anyone editing it. In [Paper issue 12583](https://github.com/PaperMC/Paper/issues/12583) an owner reports that edits to the Paper config files were gone after the next start. In [Geyser issue 581](https://github.com/GeyserMC/Geyser/issues/581) the Geyser config was replaced with an almost empty one after a restart or a reload. Both reports are closed: Geyser fixed its bug, and Paper could not reproduce the other one. ConfigHistory does not stop such changes. It shows which file changed and when, and it puts the old file back.

## What it does

Put the jar in the plugins folder and start the server. There is nothing to set up, and it needs no Git and no account.

It keeps a copy of every version of these files:

- `server.properties`, `bukkit.yml`, `spigot.yml` and `commands.yml`
- `config/*.yml`
- `yml`, `yaml`, `json`, `conf`, `toml`, `properties` and `txt` files anywhere in `plugins`

Files are checked every 5 minutes, at shutdown, after startup, and once before any plugin loads. The check before loading saves an edit you made while the server was off, even if a plugin overwrites the file a second later. Checks during play run outside the server threads.

Each change is listed with its time and the moment it happened:

```
#17 2026-12-25 14:25 plugins/Victim/config.yml +4 -4 during startup
#16 2026-12-25 14:25 plugins/Victim/config.yml +2 -3 between two runs
```

Here an admin edited the file between two runs (#16), and the plugin reset it during startup (#17). `/confighistory diff 17` shows the lines:

```
#17 plugins/Victim/config.yml 2026-12-25 14:25, during startup (page 1 of 1)
...
- 1 | config-version: 1
+ 1 | config-version: 2
  2 | chat:
- 3 |   format: "<name> shouts"
- 4 |   cooldown: 30
+ 3 |   format: "<name> says"
+ 4 |   cooldown: 5
  5 | database:
  6 |   host: localhost
- 7 |   password: ***
+ 7 |   password: ***
[Before this change: /confighistory restore 16]
[After this change: /confighistory restore 17]
```

A restore first saves the file as it is now, then replaces it in one step. The answer contains the command that undoes the restore. Restart the server afterwards, because plugins read their config at startup.

## Requirements

Paper 1.21 to 26.4.1 or Folia 1.21.4 to 26.3, with Java 21 or newer. Tested on Paper 1.21, 1.21.11, 26.3 and 26.4.1 and on Folia 1.21.4, 1.21.11 and 26.3.

## Commands and permissions

| Command | Permission | Default |
|---|---|---|
| `/confighistory list [file] [page]` | `confighistory.use` | op |
| `/confighistory diff <number> [page]` | `confighistory.use` | op |
| `/confighistory restore <number>` | `confighistory.use` and `confighistory.restore` | op |

`/cfh` is a short form. `list` checks the files first, so a change you just made is included. With a part of a file name, `list` shows every version of the matching files, the first one too. In chat you can click a change to see it, and click a version in the diff to fill in the restore command.

## Passwords and tokens

Configs contain secrets, and the history contains full copies of them. The copies are in `plugins/ConfigHistory/history`. On Linux and macOS only the user that runs the server can open that folder. On Windows it has the same access rights as the plugins folder. Nothing is sent anywhere. Do not share the history folder, and remember it when you give someone a copy of your plugins folder.

Diffs in chat and console hide the value when the key contains a word such as password, token, secret or key. Everything nested below such a key is hidden too, and so are logins inside URLs. This works by name, so a secret under a harmless name like `code` is shown. It also hides harmless values such as `keys-per-player`. Look at the copies in the history folder to see the full text.

## Configuration

`config.yml` has the check interval, the number of versions and days to keep, the size limit and the list of excluded files. By default 50 versions of a file are kept, and a version is deleted 90 days after a newer one replaced it. The newest version always stays. `language` is `en` or `vi`, and all messages can be edited.

Plugin data is left out by three rules: files over 1 MB, folders such as `playerdata` and `cache`, and files named after a player UUID. A file that changes 12 times in 24 hours while the server runs is then recorded only at startup and shutdown, until it calms down.

The history folder has the same layout as your server, with one plain file per version. If the server does not start, copy the version you need back by hand.

## Limits

- Changes between two checks count as one.
- Some plugins write their config when the server stops. That can overwrite a file you restored while the server was running. The history shows it, and you can copy the version back while the server is off.
- Symbolic links are never followed. If `plugins` itself is a link, nothing in it is recorded.
- The first start copies all matching files, so the history takes as much disk space as they do.
- World folders are not covered, including `paper-world.yml`.
- A restored file that had been deleted is readable by the server's user only.
- Answers are sent after the files are read, so an RCON client may show nothing.
- This is no backup. The history is on the same disk as the server.

## License

MIT. See LICENSE.

More from us: https://skewlith.com
