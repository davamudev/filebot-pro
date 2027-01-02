# Changelog

All notable changes to FileBot Pro.

## [Unreleased]

### Added

- Episodes that are not translated have their English title instead of "Episodio 3" (**Preferences** › **Matching** turns it off).
- `{edition}` in formats: the edition of a movie, e.g. Extended or Director's Cut.
- The Subtitles panel and the download dialog show which subtitles are forced or for the hearing impaired.
- **Preferences** › **Subtitles** and `--def forcedSubtitles` choose whether forced and hearing impaired subtitles are downloaded.
- Subtitles in a `Subs` folder go next to their video and are named by language (**Preferences** › **Subtitles** turns it off).
- `fn:amc` and `fn:watcher` take the subtitles of the `Subs` folder of a download along with its video.
- Rename panel: **Choose Episode …** (`Ctrl`+`E`) picks the right episode of a file, and of its subtitles, from the list of the series.
- **Choose Episode …** takes several episodes for a file that has more than one, and looks for other series.
- `fn:subshift` also changes the speed, syncs two lines, brings back the original and shows the new times first with `--action test`.
- **Adjust Timing …** in the Subtitles and Rename panels fixes subtitles that are early, late or made for another frame rate, with a preview.
- `{doviProfile}` in formats: the Dolby Vision profile of a video, e.g. 5, 7 or 8.1.
- Rename panel: **Clear Attributes …** removes the match and the original name that are stored on a file.
- Movies are recognized by the ids in the tags of mkv files, as `--apply metadata` writes them (**Preferences** › **Matching**).
- `fn:miss --def collections=y` lists the movies that are missing in their collections.
- **Preferences** › **Appearance** › **Size of the interface** makes everything smaller or larger, from 90 % to 200 %.
- Files that are replaced while renaming can be kept in a folder: **Preferences** › **General**, or `--def trash=folder`.
- Presets have an **Output Folder**, also for watched folders. The title of **New Names** shows it.
- Presets can be renamed and duplicated in their editor.
- `--preset` uses a preset of the Rename panel in `-rename`, `fn:watcher` and the REST API, and `-list-presets` prints their names.
- Docker: `FB_FORMAT`, `FB_ACTION`, `FB_LANG`, `FB_PRESET` and other variables set up the watcher without rewriting the command.
- **Preferences** › **Remembered Choices** lists the movies and series you have picked for a name, and removes them.
- Matches of a remembered choice have a clock, and **Forget Remembered Choice** in their menu.
- `--def rememberedChoices=y` uses your choices on the command line, and a setting does so in watch folders.
- `--def notifyOn=failure` or `always` tells about the files that have not been renamed and why, also in `fn:amc`, `fn:watcher` and the REST API.
- Jobs of the REST API use the media servers and notification services that the server is started with.
- A system notification tells when a watched folder has a file that is not renamed (**Preferences** › **General**).
- You are told before anything is copied if a drive has no room for the files.
- The progress bar counts bytes when files are copied or moved to another drive, so it also moves within a large file.
- Conflicts: tick the files to replace one by one, compare their quality, or replace only those that get better.
- Watched folders write artwork and NFO files, download subtitles and number files or keep the better one, as their preset says.
- Watched folders: **Review…** opens the files that have not been renamed in the Rename panel, with the same preset.
- Portable version: with a `data` folder next to it, all settings, presets and data are kept there, e.g. on a USB stick.
- The REST API also takes a job as a simple form, so that qBittorrent, Transmission and SABnzbd can start it with `curl`.
- Windows: `scoop install` and `scoop update` with the manifest of each release.
- Unraid: a template sets up the Docker image by filling in fields.
- **After renaming** tells Plex, Jellyfin, Emby or Kodi about the new files, and sends the names to ntfy, Discord, Telegram and others.
- **After renaming** also sets the default tracks of mkv files, and takes trailers and other extras along.
- Episodes and Subtitles: close a tab with the middle mouse button, or right-click it to close the other ones or all of them.
- **Preferences** › **After Renaming** holds the servers, services and languages, also for `--apply` without `--def`.
- Undo also removes the artwork, NFO files, subtitles and folders that were added for the files, also with `-revert`.
- `-json` tells what `-revert` has done.
- The REST API can undo any of its jobs.

### Changed

- `fn:watcher` also renames the files that are already in its folders when it starts. `--def existing=n` leaves them alone.
- `{plex}`, `{jellyfin}`, `{emby}` and `{kodi}` keep the edition of a movie in its name (**Preferences** › **Matching**).
- The window and the commands start faster.
- New episodes go to the folder that their series already has, also if the format names it differently (**Preferences** › **Matching**).
- Subtitles in regional languages are named `.pt-BR`, `.es-419`, `.zh-TW`, `.zh-HK` or `.fr-CA`, as media servers expect.
- Downloaded subtitles that are forced or for the hearing impaired are named `.forced` or `.SDH`.
- Forced subtitles are only downloaded if you ask for them, and do not count as the subtitles of a video.
- `--apply subtitles` names the subtitles for the hearing impaired of mkv files `.SDH` instead of `.2`.
- `fn:subshift` keeps ASS, SubViewer, SAMI and MicroDVD files in their format instead of writing an `.srt`, and keeps a copy of the original.
- `fn:miss` leaves out episodes that have not been aired yet (`--def unaired=y` lists them).
- `--conflict override` and `auto` move the replaced file to the trash if there is one, instead of deleting it.
- A rename that fails for lack of permission or space says so in plain words, and how many files are done.
- A job of the REST API says `File not found` if the server does not see the file.

### Fixed

- Photos keep the time that the camera saved, and use the date they were taken instead of the date of the last edit.
- The **Photos** preset and `--db exif` name mov and mp4 videos by the date they were recorded.
- `{encodedDate}` works again.
- Rename panel: movies whose title or year does not fit the file name are marked, now also with a warning sign.
- Folders can be renamed to change only the case of their name.
- `fn:watcher` no longer stops because of a subfolder that it cannot read.
- `fn:watcher` watches every folder it is given, not only the first one.
- `fn:watcher` waits for downloads that are not complete.
- `fn:watcher` passes the `--def` settings of `--apply` on.
- Subtitles are named after their own version of a movie or episode if there are several in a folder.
- Files marked CD1, Part 1 or Disc 1 are parts of the same movie even if their resolution differs.
- Two editions of a movie are no longer renamed as CD1 and CD2, and two resolutions no longer get the same name.
- `fn:duplicates` no longer takes two editions of a movie for duplicates.
- A damaged archive is no longer in use until the application is closed.
- `fn:watcher -extract` renames the files that an earlier run has extracted, and is not stopped by a damaged archive.
- `fn:watcher` leaves a library alone when its network share is connected again.
- Subtitle names with `.cc`, `.default`, `.sdh.forced`, `.pt-BR` or `.es-419` keep their language and tags, and such subtitles are not downloaded again every time.
- `fn:health` does not take a forced subtitle for the subtitles of a video.
- Subtitles with a number, such as `Movie.eng.2.srt`, keep their language and number.
- Subtitles such as `Subs/2_English.srt` are no longer taken for another episode or for a part of a movie.
- Subtitles of a video in several languages no longer get the same name if the format does not tell the language.
- `fn:subshift` no longer removes styles, positions or lines, and works with WebVTT files.
- **Export…** applies the timing offset to subtitles that are not converted.
- `--apply srt` only changes the text encoding of SubRip files, and no longer removes styles or lines.
- `fn:watcher -extract` keeps the files of archives with the same file names apart.
- `-revert` brings back upper and lower case in names.
- Rename panel: **Override** keeps the existing files until the new ones are in their place.
- `fn:watcher` stops at once if an option is not valid, instead of failing with every file.
- The box that remembers your choice now remembers the movie, instead of taking the first result for the others.
- Remembered series are no longer lost after an update, after six months or when the cache is cleared.
- Scripts such as `fn:watcher` use `--file-order` and a `--conflict` action of your own.
- The notice of a new version is in the language of the interface.
- Watched folders: **Run Now** no longer copies the same files again and again.
- Watched folders no longer miss files that arrive while their preset is saved.
- Lists in a format, e.g. the groups of a regular expression, are written with their values again.
- `-revert` brings back the trailers and extras that `--apply extras` has moved.
- Rename panel: **Edit Name** and **Edit All Names …** keep the match of the file, so that it still gets its artwork and NFO file.
- Anime matched with AniDB has its poster in Match Details, and gets artwork and covers after renaming.
- Rename panel: **Match Details** are no longer cut off at the bottom of a small window.
- API keys are no longer written to the error log or to log files.
- A part of a long number in the name of a folder or file is no longer taken for the year of a movie.

## [1.6.0] - 2026-12-27

### Added

- **Rename Options** › **After renaming**: download artwork and subtitles, write NFO files and more for every file you rename.
- `--apply trakt` adds renamed movies and episodes to your Trakt collection. Sign in with `fn:trakt` or under **Preferences**.
- `--apply thumbnail` takes a picture from the video when there is no poster, if FFmpeg is installed.
- The interface is available in Spanish: choose it under **Preferences** › **Appearance**.
- `-serve` takes rename jobs over HTTP with a token, also from the webhooks of Sonarr and Radarr.
- **Preferences** (gear button at the bottom of the navigation, `Ctrl`+`,`): the usual settings by section, instead of editing properties by hand.
- **Preferences** › **Help** › **Watch folders…**: presets with an input folder rename the files that arrive in it while the application is open.
- `--apply subtitles` saves the text subtitles inside mkv files as files next to the video.
- `fn:subshift` shows the lines of subtitle files earlier or later.
- MusicBrainz as music source, album covers with `--apply cover` and audio tags with `--apply metadata`.
- AniList and Kitsu as anime sources, and `--def animeDB=AniDB` to choose the source of anime when no `--db` is given.
- Rename panel: presets for Plex, Jellyfin, Kodi, anime, music and photos to start with.
- Rename panel: **Test** action that lists what would be renamed without changing anything.
- Rename panel: `Ctrl`+`Z` undoes the last rename.
- Rename panel: words that a new name adds to the original file name are shown in bold.
- Format editor: suggestions for bindings and functions while you type.
- **Preferences** › **Advanced** › **Save diagnostic report…** and `-diagnostics`: versions and recent logs in one zip file for bug reports.
- `fn:health` lists what is missing in a library: stored matches, artwork, NFO files, subtitles and low resolutions.
- `--apply tracks` sets the default audio and subtitle track of mkv files by language and marks forced subtitles.
- `-json` prints the result of `-rename`, `-list`, `-mediainfo` and `-find` as a JSON document.
- `--apply refresh` scans Plex, Kodi, Emby and Jellyfin, and `--apply notify` sends a message to ntfy, Gotify, Discord, Telegram, Pushover or a webhook.
- Command palette (`Ctrl`+`K`): find and run any action of the window or the open panel, with its shortcut.
- Appearance: choose the accent color (orange, blue, green, teal, violet, pink or red), or any color as `#RRGGBB`.
- Match details: poster and main facts of the matched movie or series.
- Rename panel: `Ctrl`+`C` copies the selected original files, to paste them in the file manager.
- Rename panel: system notification when a long rename is done while you work in another application.
- Rename panel: status line with counts, rows without match, matches to check and **Find** (`Ctrl`+`F`).
- File name assistant: an AI model proposes the title of files that are not recognized, with Claude, any OpenAI compatible service or a local model (off by default).
- `fn:amc` refreshes `jellyfin` and sends notifications with ntfy, Gotify, Telegram and webhooks.
- `kodi=user:password@host` refreshes a Kodi that asks for a password.

### Changed

- The Appearance and Help menus are now sections of **Preferences**, opened with the gear button at the bottom of the navigation.
- Screen readers can name the lists, tables, fields and icon buttons of every panel and dialog.
- The Rename panel computes the new names on several threads, so long lists fill in faster.
- The command line looks up movies and series and computes checksums on several threads.
- Lookups in the online databases use HTTP/2 and keep their connections open.
- Subtitles for several videos are looked up by file hash at the same time.
- Log files start over at 10 MB and keep the three previous files.
- Buttons show more clearly when the mouse is over them and when they are pressed.
- The focus highlight of buttons, check boxes and lists only shows while you move with the keyboard.
- The mouse pointer turns into a hand over buttons, check boxes and drop-down lists.
- The panels are prepared after the window opens, so the first visit of each one no longer stutters.
- The publisher of the installers and packages is now davamudev.

### Fixed

- A series whose title is the same as the query is chosen over one that only has it as an alternative title, e.g. Firefly instead of Ateşböceği.
- Series whose title starts like another known series (e.g. "La casa de empeños") are no longer searched by the shorter name.
- The media properties of a file are read from the cache again instead of from the file on every run.
- Rename panel: the shortcuts in the menu of a file show their modifier key, e.g. Ctrl+O instead of O.
- Windows that are too small for their content grow when they open, e.g. with the longer Spanish texts.
- Filter panel: the features of the Attributes tab wrap, so the **Apply** button is always in the window.
- Filter panel: the thumbnails in the Attributes tab have their own name instead of a second "Date".
- Rename panel: anime matched by absolute episode number is no longer shaded in red.
- Rename panel: the action (e.g. Copy or Hardlink) and the extension mode are kept when the application starts again.
- `fn:miss` lists missing episodes again instead of stopping with an error.
- The NFO file of a series is named `tvshow.nfo`, so that Kodi and Jellyfin read it.
- Artwork and NFO files of a series without season folders go into the folder of the series.
- `fn:amc` uses `excludeList`, `extractFolder`, `storeReport` and `ut_file` again, which it has ignored since 1.4.0.
- Subtitles that are exported or downloaded without converting them to another format are no longer empty or cut off.
- Rename panel: **Override** never deletes a file whose new name leads to the same file, e.g. on a network drive.
- Reverting a rename never deletes the renamed file or folder if another one has taken its original place.
- Extracting with `--conflict override` never changes other hard links to the file that it replaces.
- A backup from Windows with an OpenSubtitles or Trakt login no longer keeps the application from starting on Linux and macOS.
- `fn:amc` no longer writes API keys and tokens to the log when a server does not answer.
- Cancelling a copy or a move to another drive stops it at once and leaves no incomplete file.
- Moving a folder to another drive never deletes files that were added or changed in the meantime.
- `fn:watcher` no longer misses files that arrive right after their folder has been created.
- `--conflict override` never deletes a file that an earlier run has put aside before it was killed.
- **Keeplink** never moves a file if it cannot leave a link in its place, e.g. on Windows without permission for links.
- `fn:amc` no longer stops with an error when the label of the download client says what it is (`ut_label`).
- `--conflict auto` and `fn:duplicates` no longer prefer a PROPER or REPACK of a lower quality.
- Undoing an earlier rename no longer moves away the file that has replaced it since.
- `--apply extras` leaves folders alone that do not belong to the movie, e.g. `Downloads/Other`.
- `-revert` only undoes the last files of `fn:watcher` or the last job of the REST API, instead of everything since they were started.

### Security

- Extracting archives uses 7-Zip 26.06, which fixes a vulnerability with RAR archives.

## [1.5.0] - 2026-11-26

### Added

- MediaInfo tab: hovering a column shows what the property means and an example value.
- Movie, series, anime and disc detection data updates itself about once a week between releases.
- One-command setup of the APT repository on Ubuntu and Debian (see the installation guide).
- The `.deb` package adds the APT repository, so new versions arrive with the system updates.

### Fixed

- `fn:watcher` no longer fails with "User limit of inotify instances reached" on folders with many subfolders.
- Docker: the `gui` image starts again after the container is stopped and started.

### Security

- Metadata stored in a file's extended attributes can no longer run code when the file is read.
- Downloaded subtitles named after the provider's file name are always saved next to the video.
- Titles from online databases can no longer move files outside of the `--output` folder through an absolute path.
- Extracting archives skips entries that point outside of the output folder, also with `--conflict index` and the external 7-Zip.
- SFV, MD5 and SHA files can no longer make FileBot Pro hash files outside of their folder.
- Chinese subtitles from Shooter are only downloaded from web links, never from local files.
- Artwork, covers and fanart are only downloaded from web links, never copied from local files.
- Poster thumbnails are only downloaded from public web servers, never from the local network.
- `fn:amc` with `deleteAfterExtract` only deletes the volumes of the extracted archive, and nothing in `--action test`.
- `fn:duplicates --mode binary` compares the content of the files before deleting or hard-linking them.
- `fn:duplicates --action delete` only deletes movies and episodes whose stored metadata matches their file name.
- File names that look like HTML are shown as plain text in the Rename panel.
- Docker: the `gui` image refuses to start with the example VNC password of the documentation.
- Detection data updates are signed and an older copy is never accepted.
- File names that start with a dash are no longer read as options by `-exec`, 7-Zip, unrar, mkvpropedit and AtomicParsley.
- Renaming and extracting never write through a symbolic link that leads out of the output folder.
- The cache only reads back the data types it stores.
- Docker: the display, VNC server and web client of the `gui` image run as `PUID` / `PGID` instead of root.
- Linux and macOS: the preferences backup with the OpenSubtitles login and a new user data folder are only readable by their owner.

## [1.4.0] - 2026-10-25

### Added

- Package downloads of each release have a build provenance attestation (`gh attestation verify`).

### Changed

- Scripts and format expressions run on Groovy 6.

### Fixed

- TheMovieDB episodes in other languages match files named after the English episode title.
- The `{ffprobe}` binding reads the frame rate, creation date and exact duration of current ffprobe versions.
- Renaming music with AcoustID no longer logs bad duration warnings and prefers the recording closest in length.
- Renaming into an `--output` folder on Windows no longer aborts when a title contains a colon or other invalid characters.
- Docker: the images no longer ship an unused program that image scanners flag.
- Renaming episodes warns about files that look like movies, a sign of the wrong `--db`.
- `fn:sysinfo` no longer shows a garbled AtomicParsley version on Linux and Docker.
- The desktop app saves each renamed file to the history right away, and the command line skips files that disappeared instead of failing.
- Docker: the desktop image restarts the app with a growing delay after crashes, and the images report their health.
- Docker: the desktop image no longer leaves root-owned cache files in `/data`.
- Synology: a data folder with spaces in its name works.
- The `.rpm` package declares the graphics and audio libraries it needs.
- The Filter panel tells you when MediaInfo is missing.
- The Windows shell copy and move no longer freeze the window.
- The help of `--action` and `--mode` lists all values.
- Invalid `--action`, `--conflict` and `--order` values show a usage message instead of a stack trace.
- A history file that cannot be read is no longer overwritten when no backup could be saved.
- `--conflict override` keeps the old file until its replacement is in place.
- Remote scripts with the same name from different servers no longer share a cached copy.
- Oversized server responses are rejected without reserving their size in memory.
- Updating with the MSI installer keeps the install folder and the options chosen in the setup.
- Redirected command line output keeps non-Latin characters on Windows.
- Setting `FILEBOT_PRO_OPTS` in Docker no longer moves the data out of `/data`.
- The Docker image starts after changing `PUID` or `PGID` on an existing data folder.
- The command line returns `100` when everything was skipped and an error when `-exec` fails.
- Extended attribute metadata with escaped type names is ignored.
- Renaming refuses destinations that end up outside of the `--output` folder.
- Names from online databases can no longer add `..` folders to a rename format.
- `fn:amc` refreshes the Plex library again.
- Extracting archives no longer overwrites existing files unless `--conflict override` is set.
- The rename history is saved right away, so moves can be reverted even if the process is killed (e.g. `fn:watcher` in Docker).
- The `.rpm` package installs on Fedora.

## [1.3.0] - 2026-10-22

### Changed

- The MediaInfo table in the Filter panel remembers the column widths of each view.

### Fixed

- Matching no longer fails now and then with "Response data is null".
- Renaming skips files that were moved or renamed outside FileBot Pro instead of failing.

## [1.2.2] - 2026-10-21

### Fixed

- Chinese and Japanese episode numbers like 第01集 or 第1話 are detected.
- Cached series, episode and artwork data is reused instead of downloaded again on every run.

## [1.2.1] - 2026-10-15

### Fixed

- The new release dialog adapts to its window size.
- Chinese, Japanese and Korean file names display correctly on macOS.
- Series with one- or two-character Chinese, Japanese or Korean titles (e.g. 三体) are detected.

## [1.2.0] - 2026-10-15

### Added

- APT repository for Ubuntu and Debian: install and update with `apt` (see the installation guide).
- `filebot-pro` command on the `PATH` on Windows (installer option) and macOS (Help → Install 'filebot-pro' command…).
- "Open in FileBot Pro" and "Send to → FileBot Pro" in the Windows Explorer right-click menu (installer option).

### Changed

- OpenSubtitles: **Spanish** also finds subtitles from Spain, and **Latin American Spanish** (formerly "Mexican Spanish") the Latin American ones.
- The language selector separates recently used languages from the full list.
- Opening several files from Explorer while FileBot Pro is running loads all of them and brings the window to the front.
- The Windows installer lets you choose the desktop and Start menu shortcuts.

### Fixed

- Movie and series selection dialogs show a poster for every option, not only for online search results.
- The `.deb` package installs on Ubuntu 22.04 and Debian 12.
- The `.deb` and `.rpm` packages install on servers and containers without a desktop.

## [1.1.0] - 2026-10-13

### Added

- New release notice: the desktop app shows a dialog at startup with the release notes of the newer versions (Download, Skip this version, Later), the command line a notice on stderr in interactive consoles and Docker a line in the container log, at most once a day. It never updates by itself; turn it off in Help → Check for updates at startup or with `-Dapplication.update=skip`.
- Releases page in the documentation: version numbers, how to see which version you have and the release notes of every version.
- Introduction video (English and Spanish) on the home page of the documentation.
- Links to GitHub and the r/filebotpro subreddit in the documentation header and footer; the footer no longer shows the last updated date.
- Docker images are also published to Docker Hub as `davamudev/filebot-pro` (same tags as GHCR: `latest`, `gui` and one per version).

### Changed

- Export user data now also includes the MediaInfo views of the Filter panel and the Groovy Pad script.

## [1.0.0] - 2026-10-11

Initial release.
