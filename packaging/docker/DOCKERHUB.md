# FileBot Pro

Organize and rename movies, TV shows and anime with data from TheMovieDB, TheTVDB, TVmaze and AniDB, and fetch
subtitles and artwork. Free and open source (GPL-3.0).

- **Documentation**: https://filebotpro.davamu.dev/getting-started/docker/
- **Source code and issues**: https://github.com/davamudev/filebot-pro
- **Release notes**: https://filebotpro.davamu.dev/reference/releases/

## Tags

| Tag | Contents |
| --- | --- |
| `latest`, `<version>` (e.g. `1.1.0`) | Command line. By default it watches `/input` and moves the files in it, now and when new ones arrive, into `/output` with the Plex naming scheme |
| `gui`, `<version>-gui` | The full desktop app in the browser at `http://<host>:5800` |

Architectures: `linux/amd64` and `linux/arm64`. Java, MediaInfo, fpcalc, mkvpropedit, mkvextract, AtomicParsley and
7-Zip are included. The same images are published to `ghcr.io/davamudev/filebot-pro`.

## Quick start

```yaml
services:
  filebot-pro:
    image: davamudev/filebot-pro:latest
    container_name: filebot-pro
    restart: unless-stopped
    environment:
      - PUID=1000
      - PGID=1000
    volumes:
      - ./data:/data
      - /volume1/downloads/complete:/input
      - /volume1/media:/output
```

| Folder | Contents |
| --- | --- |
| `/input` | Folder that is watched, e.g. the completed downloads |
| `/output` | Media library the renamed files are moved into |
| `/data` | Settings, caches, rename history and logs (keep it on a volume) |

| Variable | Default | Meaning |
| --- | --- | --- |
| `PUID`, `PGID` | `1000` | Owner of the new files and folders |
| `UMASK` | `022` | Permissions of new files and folders |
| `FB_FORMAT` | `{plex}` | Naming scheme, e.g. `{jellyfin}`, `{kodi}` or a format of your own |
| `FB_ACTION` | `move` | `move`, `copy`, `hardlink`, `symlink`, `keeplink`, `clone` or `test` |
| `FB_LANG` | `en` | Language of the titles, e.g. `es` |
| `FB_CONFLICT` | `skip` | `skip`, `override`, `auto`, `index` or `fail` |
| `FB_APPLY` | | `artwork`, `nfo`, `prune` and others |
| `FB_POLL` | | Scan the folder every so many seconds, for network shares (SMB, NFS) |
| `FILEBOT_PRO_APIKEY_<NAME>` | | Your own API keys, e.g. `FILEBOT_PRO_APIKEY_THEMOVIEDB` |

These are the most common ones, see [all variables](https://filebotpro.davamu.dev/getting-started/docker/#naming-and-rename-options).
Any other command runs after the image name:

```bash
# versions, native tools and data folder
docker run --rm -v ./data:/data davamudev/filebot-pro -script fn:sysinfo

# process a folder once with fn:amc
docker run --rm -e PUID=1000 -e PGID=1000 -v ./data:/data -v /volume1/downloads:/input -v /volume1/media:/output \
  davamudev/filebot-pro -script fn:amc /input --output /output --action move -non-strict
```

With `-serve` the container takes rename jobs over HTTP instead, e.g. from Sonarr and Radarr: see
[REST API](https://filebotpro.davamu.dev/getting-started/docker/#rest-api).

## Desktop app in the browser

```yaml
services:
  filebot-pro-gui:
    image: davamudev/filebot-pro:gui
    container_name: filebot-pro-gui
    restart: unless-stopped
    ports:
      - "127.0.0.1:5800:5800"   # plain HTTP and an 8 character VNC password: do not expose it, use a reverse proxy with TLS
    environment:
      - PUID=1000
      - PGID=1000
      - VNC_PASSWORD=${VNC_PASSWORD:?set VNC_PASSWORD in .env}   # required, asked by the browser
    volumes:
      - ./data:/data
      - /volume1/media:/media
```

## Updating

```bash
docker compose pull && docker compose up -d
```

When a new version is out, the container log says so. Between releases the detection data (movie, series, anime and
disc indexes) is downloaded about once a week into `/data/cache/data`; add `application.data.update=skip` to
`/data/system.properties` to turn it off. More options, NAS guides (Synology, QNAP, Unraid, TrueNAS) and
troubleshooting are in the [documentation](https://filebotpro.davamu.dev/getting-started/docker/).
