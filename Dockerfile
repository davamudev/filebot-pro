# syntax=docker/dockerfile:1.7
#
# Headless FileBot Pro for servers and NAS (Synology, QNAP, Unraid, TrueNAS): runs fn:watcher by default, or any other
# command-line operation (fn:amc, -rename, -get-subtitles, ...).
#
#   docker build -t filebot-pro .
#   docker build --secret id=apikeys,src=api-keys.properties -t filebot-pro .   (embed API keys, see README)
#
# Multi-architecture (needs a registry or a local image store with containerd): docker buildx build --platform linux/amd64,linux/arm64 --push -t <registry>/filebot-pro .
#
# Desktop app in the browser (noVNC on port 5800): docker build --target gui -t filebot-pro:gui .

# Java bytecode does not depend on the architecture, so the build always runs natively on the build machine
FROM --platform=$BUILDPLATFORM eclipse-temurin:25-jdk@sha256:83f4a7fc27df94dcc7b8de04d14cbbba8da14406f921e966969c3b09000aa507 AS build

WORKDIR /src

# Gradle wrapper and build scripts first, so the Gradle download is cached between builds
COPY gradlew settings.gradle.kts build.gradle.kts gradle.properties ./
COPY gradle gradle
RUN chmod +x gradlew && ./gradlew --no-daemon --version

COPY src src
COPY packaging packaging

# build revision (number of git commits), since .git is not part of the build context
ARG REVISION=0

# optional API keys file as build secret. The secret file itself is not stored in a layer, but the keys are compiled into the
# application jar (build.gradle.kts), so an image built with keys contains them: only publish such images if the key terms allow it
RUN --mount=type=secret,id=apikeys,target=/src/api-keys.properties,required=false \
    ./gradlew --no-daemon -Papp.revision=$REVISION installDist


FROM eclipse-temurin:25-jre@sha256:ecdc0adb37bde1a281c4d245a3cd535004b1fc8322d560f5b09463b248c81df0 AS headless

# native tools: MediaInfo (media properties), fpcalc (AcoustID), mkvpropedit and AtomicParsley (--apply metadata), 7-Zip.
# The Pebble service manager of the base image is never run, but image scanners report the Go runtime it is built with
RUN apt-get update \
    && apt-get install -y --no-install-recommends libmediainfo0v5 libchromaprint-tools mkvtoolnix atomicparsley 7zip \
    && rm -rf /var/lib/apt/lists/* /usr/bin/pebble

COPY --from=build /src/build/install/filebot-pro /opt/filebot-pro
COPY packaging/docker/entrypoint.sh /usr/local/bin/entrypoint.sh
RUN chmod +x /usr/local/bin/entrypoint.sh /opt/filebot-pro/bin/filebot-pro \
    && mkdir -p /data /input /output

# settings, caches, history and logs live in /data. The image options go in JAVA_OPTS so that the user can set
# FILEBOT_PRO_OPTS (e.g. -Xmx) without dropping them
ENV HOME=/data \
    PUID=1000 \
    PGID=1000 \
    UMASK=022 \
    JAVA_OPTS="-Djava.awt.headless=true -Dapplication.dir=/data -Dapplication.deployment=docker -Duser.home=/data"

VOLUME ["/data"]

# healthy while the Java process of the app is running
HEALTHCHECK --interval=60s --timeout=5s --start-period=60s --retries=3     CMD for p in /proc/[0-9]*; do grep -qs dev.davamu.filebotpro "$p/cmdline" && exit 0; done; exit 1

ENTRYPOINT ["/usr/local/bin/entrypoint.sh"]

# watch /input and move renamed files into /output (Plex naming scheme), as in DEFAULT_COMMAND of entrypoint.sh, which sets
# this command up with the FB_* variables
CMD ["-script", "fn:watcher", "/input", "--output", "/output", "--format", "{plex}", "--action", "move", "-rename", "-non-strict"]


# the desktop app on a virtual display, shown in the browser by noVNC: http://<host>:5800
FROM headless AS gui

RUN apt-get update     && apt-get install -y --no-install-recommends xvfb openbox x11vnc novnc websockify        libxext6 libxrender1 libxtst6 libxi6 libxrandr2 fontconfig fonts-dejavu-core fonts-noto-core     && rm -rf /var/lib/apt/lists/*

COPY packaging/docker/gui-entrypoint.sh /usr/local/bin/gui-entrypoint.sh
COPY packaging/docker/novnc-index.html /usr/share/novnc/index.html
RUN chmod +x /usr/local/bin/gui-entrypoint.sh

ENV DISPLAY_WIDTH=1600     DISPLAY_HEIGHT=900     JAVA_OPTS="-Dapplication.dir=/data -Dapplication.deployment=docker -Duser.home=/data -Dsun.java2d.xrender=false"

EXPOSE 5800

ENTRYPOINT ["/usr/local/bin/gui-entrypoint.sh"]
CMD []


# the headless image stays the default target
FROM headless
