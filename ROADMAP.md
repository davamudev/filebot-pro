<h1 align="center">🗺️ Roadmap</h1>

<p align="center">
  <b>Where FileBot Pro is heading next.</b><br>
  No dates and no promises: priorities move with feedback. Ideas and pull requests are welcome.
</p>

<p align="center">
  <img alt="Later" src="https://img.shields.io/badge/later-integrations-4B5563?style=flat-square">
</p>

**Status:** ✅ done · 🚧 in progress · 📋 planned · 💡 idea

## 📋 Next

| Status | Item | Details |
|:---:|---|---|
| ✅ | **Auto-updated detection data** | The Update data workflow runs `updateData` every week and publishes the `.xz` indexes with a `manifest.json` (format version, dates, SHA-256) as assets of the fixed `data` pre-release. The app checks about once a week in the background, downloads only the indexes that changed into the `data` cache, validates them and uses them from the next start on, falling back to the bundled copy. **Preferences** › **General** option and `-Dapplication.data.update=skip` to turn it off; documented in the docs (EN + ES) |
| ✅ | **Simpler APT setup** | One-line install script (`wget -qO- https://apt.davamu.dev/install.sh \| sudo sh`) that adds the repository and installs the package. `filebot-pro.sources` carries the public key in `Signed-By:`, so the manual setup is two commands without a separate `.asc`. The `.deb` package adds the repository too (unless it is already set up or turned off) and `apt purge` removes it. Installation guide updated (EN + ES) |
| ✅ | **Background watcher** | Documented instead of built in: a docs page (EN + ES) with ready-to-copy setups that keep `fn:watcher` running as a Windows scheduled task, systemd user service, launchd agent or Synology boot task. Docker already runs it as a service |
| ✅ | **Regression tests** | Offline tests of the file name detection and the format engine (`./gradlew test`), one line per case in `src/test/resources/dev/davamu/filebotpro/corpus/*.tsv`, run on every push and pull request |
| ✅ | **Starter presets** | Presets for Plex, Jellyfin, Kodi, anime, music and photos are added the first time the Rename panel opens; **Edit Presets** › **Add Default Presets** brings them back |
| ✅ | **Test and undo in the desktop app** | **Test** rename action that lists what would be renamed without touching the files, and `Ctrl`+`Z` to revert the last rename of the session, together with the artwork, NFO files, subtitles and folders that were added for the files |
| ✅ | **File name assistant** | Off by default and with the user's own account, Claude (Haiku 5.5 by default), any OpenAI compatible service (OpenAI, OpenRouter, Groq, Mistral) or a local model (Ollama, LM Studio) proposes the title of files that neither stored metadata nor the bundled lists recognize, before the guess from similar names. The online database still decides the match, answers are cached and only the names of the files and their folder are sent |
| ✅ | **Actions after renaming** | **Rename Options** › **After renaming** in the desktop app: artwork, covers, NFO files, tags and the other actions of the Attributes tool, and missing subtitles in one or more languages |
| ✅ | **Trakt collection** | `--apply trakt` (and **Trakt** in the Attributes tool) adds renamed movies and episodes to the collection of the user; sign in with a code (`fn:trakt` or **Preferences** › **Trakt**), without a client secret; the session is renewed on its own |
| ✅ | **Thumbnails from the video** | `--apply thumbnail` takes a picture a tenth of the way into the video when there is no poster; FFmpeg is not included, it is used if it is installed, and a notice says so when it is missing |
| ✅ | **Spanish interface** | Windows, panels, menus, dialogs and notifications in Spanish from one catalog (`messages_es.txt`, English text and translation side by side); English is the default, **Preferences** › **Appearance** › **Language** changes it; data such as titles and file names is never translated |
| ✅ | **REST API** | `filebot-pro -serve` takes rename jobs over HTTP (`/api/v1/jobs`), reports their status, log and result, and renames the files that Sonarr and Radarr import (`/api/v1/webhook/sonarr`, `/radarr`); every request needs a token, it listens on this computer only by default, and jobs cannot run scripts or commands, and each of them can be undone |
| ✅ | **Preferences window** | **Preferences** (gear button, `Ctrl`+`,`): general, appearance, matching, AI assistant, subtitles, Trakt, API keys, network, tools, logs, advanced and help by section, saved as start options in `system.properties` and `api-keys.properties`, keeping what was written there by hand |
| ✅ | **Watch folders in the application** | **Preferences** › **Help** › **Watch folders…** (`Ctrl`+`Shift`+`W`): a preset with an input folder renames the files that arrive in it while the application is open, each batch is a job with its result and log, and the minimized window goes to the notification area |
| ✅ | **Embedded subtitles and timing** | `--apply subtitles` (and **Subtitles** in the Attributes tool) saves the text subtitle tracks of mkv files next to the video with mkvextract, named by language; **Adjust Timing …** and `fn:subshift` show the lines of subtitle files earlier or later, or at another speed, and change nothing but the times |
| ✅ | **Editions and versions of movies** | Theatrical and extended versions, and files with another resolution, get names of their own as Plex, Jellyfin, Emby and Kodi expect them; `{edition}` for formats of your own; files marked CD1 or Part 1 are parts |
| ✅ | **Forced and hearing impaired subtitles** | Marked in the Subtitles panel and in the names of the files (`.forced`, `.SDH`), and **Preferences** › **Subtitles** chooses which ones are downloaded |
| ✅ | **Subs folders** | The subtitles in the `Subs` folder of a release go next to their video, named by language, also with `fn:amc` and `fn:watcher` |
| ✅ | **Choose the episode of a file** | **Choose Episode …** (`Ctrl`+`E`) in the Rename panel picks the episode from the list of its series by number or title, when the number of the file is wrong or it is a special |
| ✅ | **Music from MusicBrainz** | `--db MusicBrainz` and Music Mode look up songs by their tags or by file and folder names, album by album; `--apply cover` saves the album cover and `--apply metadata` writes the tags of audio files; matched songs are stored in the files like movies and episodes |
| ✅ | **More anime sources** | AniList and Kitsu in the Rename and Episodes panels and as `--db`, without a key; `--def animeDB=AniDB` (or `AniList`, `Kitsu`) picks the source of anime when no `--db` is given |
| ✅ | **Poster in the match details** | The match details (`F6`) show the poster and the main facts of the matched movie or series, and the plot of movies |
| ✅ | **New names at a glance** | Words that a new name adds to the original file name are shown in bold, so a wrong match stands out |
| ✅ | **Status line in the Rename panel** | Counts of files and new names, one click to select the rows without match or the matches to check, and **Find** (`Ctrl`+`F`) to select rows by name |
| ✅ | **Suggestions in the format editor** | Inside `{ }` the editor suggests every binding with its description and an example, and the usual functions after a dot (`Ctrl`+`Space`) |
| ✅ | **Diagnostic report** | **Preferences** › **Advanced** › **Save diagnostic report…** and `filebot-pro -diagnostics` save versions, native tools and the recent logs in one zip file, without keys, passwords or the home folder path |
| ✅ | **Notification when a rename is done** | A rename that takes longer than ten seconds asks for attention in the taskbar or dock and shows a system notification if the window is not in front (`-Dapplication.notify=false` turns it off) |
| ✅ | **Media servers and notifications for any command** | `--apply refresh` (Plex, Kodi, Emby, Jellyfin) and `--apply notify` (ntfy, Gotify, Discord, Telegram, Pushover, webhook), set up with `--def` like in `fn:amc` |
| ✅ | **Library check** | `fn:health` lists videos without a stored match, folders without artwork or NFO, videos without subtitles in a language, videos below a resolution and empty files, without changing anything |
| ✅ | **Default tracks of MKV files** | `--apply tracks` sets the default audio and subtitle track by language (`--def audioLanguage=spa,eng subtitleLanguage=spa`) and marks forced subtitles with mkvpropedit, without remuxing |
| ✅ | **JSON output** | `-json` prints what happened to each file of a `-rename` (status, reason, match) and the output of `-list`, `-mediainfo` and `-find` as one JSON document, with the log on standard error |
| ✅ | **Command palette** | `Ctrl`+`K` lists every action of the window and of the open panel with its shortcut, finds them as you type and runs the selected one |
| ✅ | **Accent color** | **Preferences** › **Appearance** offers seven accent colors, or any color as `#RRGGBB`, for buttons, selections and highlights, in the light and the dark theme |
| ✅ | **Names for screen readers** | Lists, tables, trees, fields, selectors and icon buttons of the six panels have an accessible name (40 of 73 controls had none); dialogs name their controls when they open, after the label, hint or title next to them |
| ✅ | **Log rotation** | `--log-file` and `error.log` start over at 10 MB and keep three old files (`-Ddev.davamu.filebotpro.logging.file.limit` / `.count`) |
| ✅ | **Faster lists and batches** | The Rename panel formats the new names on several threads (`-Dparallelism`); the command line looks up movies and the series of a batch and computes checksums (`-check`) on several threads (`-DthreadPool`); lookups in the online databases go through one shared HTTP/2 client; subtitles are looked up by file hash for four videos at a time |
| ✅ | **One preset everywhere** | `--preset` uses a preset of the Rename panel in `-rename`, `fn:watcher`, the REST API and Docker. Presets have an output folder of their own, and can be duplicated and renamed |
| ✅ | **Replaced files are kept** | The trash of the system or a folder of your own, also on the command line and in Docker, instead of deleting them |
| ✅ | **Remembered choices** | The movie or series that was picked for a name is kept for good, listed in **Preferences** and used on the command line if you want so |
| ✅ | **Files that are not renamed** | A notification or a message to ntfy, Discord and others with the reason of each file, once, also for watched folders and Docker |
| ✅ | **Conflicts by quality** | Resolution, codec, HDR and size of both files side by side, and only what is ticked or gets better is replaced |
| ✅ | **Large copies** | The free space is checked first, and the progress bar counts bytes |
| ✅ | **Watched folders finish the job** | Artwork, NFO files and subtitles as the preset says, and **Review…** opens what was not renamed in the Rename panel |
| ✅ | **Timing of subtitles** | **Adjust Timing …** and `fn:subshift` move subtitles, change their speed or sync two lines, with a preview |
| ✅ | **Size of the interface** | From 90 % to 200 % in **Preferences** › **Appearance** |
| ✅ | **Docker and Unraid without a command** | `FB_FORMAT`, `FB_ACTION`, `FB_LANG` and other variables set up the watcher, and a template for Unraid asks for them |
| ✅ | **Download clients** | Lines and scripts to copy for qBittorrent, Transmission and SABnzbd, on the same computer or between containers |
| ✅ | **Portable mode** | A `data` folder next to the program keeps everything in it, on Windows, macOS and Linux |
| ✅ | **Everything after a rename in the application** | **Preferences** › **After Renaming**: Plex, Jellyfin, Emby and Kodi look for the new files, ntfy, Discord, Telegram and others get a message, mkv files get their default tracks, and trailers and extras go along with their movie |
| ✅ | **One folder for a series** | New episodes go to the others, also if the format gives the folder another name, as long as it is the same series for sure |
| ✅ | **Scoop** | `scoop install` with the manifest that is part of every release |

## 🔭 Later

| Status | Item | Details |
|:---:|---|---|
| 🚧 | **winget** | `winget install davamudev.FileBotPro`: the manifests and the workflow that submits each release to the winget repository are ready, the first submission waits for the approval of a moderator |
| 🚧 | **Microsoft Store** | `gradlew msix` builds the package. The name has to be reserved and the first submission made |
| 🚧 | **Unraid Community Applications** | The template can be installed by hand. The store needs it in a repository of its own |
| 📋 | **More package managers** | Homebrew, Flatpak (Flathub), Snap, AUR |

## 💡 Ideas

| Status | Item | Details |
|:---:|---|---|
| 💡 | **Web interface** | Queue renames and check results from the browser on a headless install |

---

<p align="center">
  Missing something? Open an issue or a pull request · <a href="CHANGELOG.md">Changelog</a> · <a href="https://filebotpro.davamu.dev">Documentation</a>
</p>
