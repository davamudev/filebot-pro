#!/bin/sh
# Offline checks of the command that the Docker image makes from the FB_* variables. Usage: packaging/tests/docker-entrypoint.sh [shell]
set -u

root=$(cd "$(dirname "$0")/../.." && pwd)
work=$(mktemp -d)
trap 'rm -rf "$work"' EXIT
shell=${1:-sh}
failures=0

# a program that prints its arguments, one per line, and no change of the user
printf '#!/bin/sh\nfor arg; do printf "%%s\\n" "$arg"; done\n' > "$work/app"
chmod +x "$work/app"
sed -e "s#/opt/filebot-pro/bin/filebot-pro#$work/app#g" -e 's/"$(id -u)" = "0"/x = y/' "$root/packaging/docker/entrypoint.sh" > "$work/entrypoint.sh"

# the CMD of the image
default=$(sed -n 's/^CMD \["-script"\(.*\)\]$/-script\1/p' "$root/Dockerfile" | sed 's/", "/ /g; s/, "/ /g; s/"//g')

# run VARIABLE=value... with the default command
run() {
	(set -f; env "$@" "$shell" "$work/entrypoint.sh" $default) > "$work/out" 2> "$work/err"
	code=$?
	awk 'found; /^Running: / { found = 1 }' "$work/out" > "$work/args"
}

args() { tr '\n' ' ' < "$work/args" | sed 's/ $//'; }

check() { # description, expected, actual
	if [ "$2" = "$3" ]; then echo "ok    $1"; else echo "FAIL  $1"; echo "      expected: $2"; echo "      actual:   $3"; failures=$((failures + 1)); fi
}

fails() { # variables...
	run "$@"
	check "$* is refused" "1 yes" "$code $(grep -q 'Configuration error' "$work/err" && echo yes)"
}

run A=b
check "no variables: the command of the image" "$default" "$(args)"

run FB_LANG= FB_FORMAT= FB_ACTION=
check "empty variables count as not set" "$default" "$(args)"

run FB_INPUT=/downloads:/other FB_OUTPUT=/media FB_FORMAT='{kodi}' FB_ACTION=Copy FB_CONFLICT=auto FB_LANG=es FB_DB=TheTVDB FB_ORDER=DVD FB_EXTRACT=yes FB_POLL=60 FB_SETTLE=30 FB_EXISTING=no
check "all settings" "-script fn:watcher /downloads /other --output /media --format {kodi} --action copy -rename -non-strict --conflict auto --db TheTVDB --order DVD --lang es -extract --def poll=60 --def settle=30 --def existing=n" "$(args)"

run FB_STRICT=yes
check "only reliable matches" "-script fn:watcher /input --output /output --format {plex} --action move -rename" "$(args)"

run FB_APPLY='artwork, nfo prune'
check "one --apply for each feature" "-script fn:watcher /input --output /output --format {plex} --action move -rename -non-strict --apply artwork --apply nfo --apply prune" "$(args)"

run FB_LANG=' "es" ' FB_FORMAT="{n} - {t.replace('a', \"b\")} \$x \`y\` *"
check "spaces and quotes around a value are removed" "es" "$(sed -n '/^--lang$/{n;p;}' "$work/args")"
check "nothing in a format is changed" "{n} - {t.replace('a', \"b\")} \$x \`y\` *" "$(sed -n '/^--format$/{n;p;}' "$work/args")"

run FB_DEF_ntfy='https://ntfy.sh/my topic' FB_DEF_trash=/output/.recycle
check "other --def values" "ntfy=https://ntfy.sh/my topic|trash=/output/.recycle|" "$(sed -n '/^--def$/{n;p;}' "$work/args" | tr '\n' '|')"
check "their values are not in the log" "ntfy=*** --def trash=/output/.recycle" "$(sed -n "s/^Running: .*--def \(ntfy=.*\)$/\1/p" "$work/out" | tr -d "'")"

run FB_PRESET='My TV Shows'
check "a preset" "-script fn:watcher /input --output /output -rename --preset My TV Shows -non-strict" "$(args)"
run FB_PRESET='My TV Shows' FB_FORMAT='{kodi}' FB_ACTION=copy FB_STRICT=y
check "a preset with other settings" "-script fn:watcher /input --output /output -rename --preset My TV Shows --format {kodi} --action copy" "$(args)"

printf '{n}' > "$work/format.groovy"
run FB_FORMAT="@$work/format.groovy"
check "a format in a file" "@$work/format.groovy" "$(sed -n '/^--format$/{n;p;}' "$work/args")"

fails FB_ACTION=rm
fails FB_POLL=1m
fails FB_STRICT=maybe
fails FB_OUTPUT=media
fails FB_INPUT=in
fails FB_FORMAT=plex
fails FB_FORMAT=@/no/file
fails FB_ACTON=copy FB_LANG=es

run FB_PORT=8080
check "variables of other programs" "0 $default" "$code $(args)"

env FB_ACTION=copy "$shell" "$work/entrypoint.sh" -script fn:sysinfo > "$work/args" 2> "$work/err"
check "a command of its own stays as it is" "-script fn:sysinfo" "$(args)"
check "and says that the variables are ignored" "yes" "$(grep -q '^Warning: ' "$work/err" && echo yes)"

[ "$failures" -eq 0 ] || { echo "$failures check(s) failed"; exit 1; }
echo "all checks passed"
