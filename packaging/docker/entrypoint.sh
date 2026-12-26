#!/bin/sh
# Run FileBot Pro as the user and group given by PUID and PGID (e.g. the owner of the media shares on the NAS), so new
# files and folders belong to that user and not to root. The FB_* variables set up the default command of the image.
set -e

umask "${UMASK:-022}"

# the CMD of the Dockerfile: only this command is set up by the variables, also if a NAS app has put it into its command field
DEFAULT_COMMAND='-script fn:watcher /input --output /output --format {plex} --action move -rename -non-strict'
VARIABLES='FB_INPUT FB_OUTPUT FB_PRESET FB_FORMAT FB_ACTION FB_CONFLICT FB_DB FB_ORDER FB_LANG FB_STRICT FB_APPLY FB_EXTRACT FB_EXISTING FB_IGNORE FB_POLL FB_SETTLE'

# names of the FB_* variables that are set and not empty
names=$(awk 'BEGIN { for (name in ENVIRON) if (name ~ /^FB_[A-Za-z0-9_]*$/ && ENVIRON[name] != "") print name }' | sort)

invalid() {
	echo "Configuration error: $*" >&2
	exit 1
}

# the forms of NAS apps and .env files easily leave spaces, line ends or quotes around a value
clean() {
	for name in $names; do
		eval "value=\$$name"
		value=${value#"${value%%[![:space:]]*}"}
		value=${value%"${value##*[![:space:]]}"}
		case $value in
			\"*\" | \'*\')
				value=${value#?}
				value=${value%?}
				;;
		esac
		eval "$name=\$value"
	done
}

# NAME VALUE: sets answer to y or n, or to nothing
yes_no() {
	case $(printf '%s' "$2" | tr '[:upper:]' '[:lower:]') in
		'') answer= ;;
		y | yes | true | 1 | on) answer=y ;;
		n | no | false | 0 | off) answer=n ;;
		*) invalid "$1=$2 must be yes or no" ;;
	esac
}

number() {
	case $2 in *[!0-9]*) invalid "$1=$2 must be a number of seconds" ;; esac
}

# only the variables of this image, because other programs have names that begin with FB_ as well
known=
unknown=
for name in $names; do
	case " $VARIABLES " in
		*" $name "*) known=y ;;
		*) case $name in FB_DEF_?*) known=y ;; *) unknown="$unknown $name" ;; esac ;;
	esac
done

if [ "$*" != "$DEFAULT_COMMAND" ]; then
	if [ -n "$known" ]; then
		echo "Warning: the FB_ variables are ignored, because they only set up the default command of the image, and this container has a command of its own" >&2
	fi
else
	if [ -n "$unknown" ]; then
		[ -z "$known" ] || invalid "unknown variable$unknown (known: $VARIABLES FB_DEF_<name>)"
		echo "Warning: unknown variable$unknown" >&2
	fi
	clean

	# not ${FB_FORMAT:-{plex}}, because the first brace would end the expansion
	format='{plex}'
	if [ -n "$FB_FORMAT" ]; then
		format=$FB_FORMAT
		case $format in
			*'{'*) ;;
			@* | *.groovy) [ -f "${format#@}" ] || invalid "FB_FORMAT: there is no file ${format#@}" ;;
			*) invalid "FB_FORMAT=$format has no {expression}: every file would get the same name" ;;
		esac
	fi

	# anything else could be the name of a program, e.g. rm
	action=$(printf '%s' "$FB_ACTION" | tr '[:upper:]' '[:lower:]')
	case $action in
		'' | move | copy | keeplink | symlink | hardlink | clone | duplicate | test) ;;
		'{'* | /*) action=$FB_ACTION ;;
		*) invalid "FB_ACTION=$FB_ACTION is not one of: move copy keeplink symlink hardlink clone duplicate test" ;;
	esac

	number FB_POLL "$FB_POLL"
	number FB_SETTLE "$FB_SETTLE"
	case ${FB_OUTPUT:-/output} in /*) ;; *) invalid "FB_OUTPUT=$FB_OUTPUT must be a path in the container that starts with /" ;; esac

	set -- -script fn:watcher

	# several folders are separated by :
	set -f
	oldifs=$IFS
	IFS=:
	for folder in ${FB_INPUT:-/input}; do
		case $folder in /*) ;; *) invalid "FB_INPUT=$FB_INPUT must be a path in the container that starts with /" ;; esac
		set -- "$@" "$folder"
	done
	IFS=$oldifs
	set +f

	set -- "$@" --output "${FB_OUTPUT:-/output}"

	yes_no FB_STRICT "$FB_STRICT"
	if [ -n "$FB_PRESET" ]; then
		# only what is set as well comes before the settings of the preset
		set -- "$@" -rename --preset "$FB_PRESET"
		[ -z "$FB_FORMAT" ] || set -- "$@" --format "$format"
		[ -z "$action" ] || set -- "$@" --action "$action"
	else
		set -- "$@" --format "$format" --action "${action:-move}" -rename
	fi
	[ "$answer" = y ] || set -- "$@" -non-strict

	[ -z "$FB_CONFLICT" ] || set -- "$@" --conflict "$FB_CONFLICT"
	[ -z "$FB_DB" ] || set -- "$@" --db "$FB_DB"
	[ -z "$FB_ORDER" ] || set -- "$@" --order "$FB_ORDER"
	[ -z "$FB_LANG" ] || set -- "$@" --lang "$FB_LANG"

	yes_no FB_EXTRACT "$FB_EXTRACT"
	[ "$answer" != y ] || set -- "$@" -extract

	# one --apply for each feature: a name that is not known is an error then, and not one more folder to watch
	case $FB_APPLY in
		'') ;;
		'{'*) set -- "$@" --apply "$FB_APPLY" ;;
		*)
			set -f
			for feature in $(printf '%s' "$FB_APPLY" | tr ',' ' '); do
				set -- "$@" --apply "$feature"
			done
			set +f
			;;
	esac

	[ -z "$FB_POLL" ] || set -- "$@" --def "poll=$FB_POLL"
	[ -z "$FB_SETTLE" ] || set -- "$@" --def "settle=$FB_SETTLE"
	yes_no FB_EXISTING "$FB_EXISTING"
	[ -z "$answer" ] || set -- "$@" --def "existing=$answer"
	[ -z "$FB_IGNORE" ] || set -- "$@" --def "ignore=$FB_IGNORE"

	for name in $names; do
		case $name in
			FB_DEF_?*)
				eval "value=\$$name"
				set -- "$@" --def "${name#FB_DEF_}=$value"
				;;
		esac
	done

	# the command in the log, without values that may be passwords or tokens
	line=
	previous=
	for arg; do
		if [ "$previous" = --def ]; then
			case $arg in
				poll=* | settle=* | existing=* | ignore=* | trash=* | notifyOn=* | rememberedChoices=* | forcedSubtitles=* | hearingImpairedSubtitles=* | audioLanguage=* | subtitleLanguage=* | animeDB=*) ;;
				*) arg="${arg%%=*}=***" ;;
			esac
		fi
		previous=$arg
		case $arg in
			*[!A-Za-z0-9_./:=,@*-]*) line="$line '$arg'" ;;
			*) line="$line $arg" ;;
		esac
	done
	printf 'Running: filebot-pro%s\n' "$line"
fi

if [ "$(id -u)" = "0" ]; then
	PUID="${PUID:-1000}"
	PGID="${PGID:-1000}"

	if ! getent group "$PGID" > /dev/null; then
		groupadd --gid "$PGID" filebot
	fi
	if ! getent passwd "$PUID" > /dev/null; then
		useradd --uid "$PUID" --gid "$PGID" --home-dir /data --no-create-home --shell /usr/sbin/nologin filebot
	fi

	# settings, caches and logs
	mkdir -p /data
	chown "$PUID:$PGID" /data
	# a changed PUID / PGID must also take over what the previous user created (not the media a user may keep in the volume)
	for entry in /data/cache /data/.java /data/.cache /data/.filebot-pro; do
		if [ -e "$entry" ]; then
			chown -R "$PUID:$PGID" "$entry"
		fi
	done
	find /data -maxdepth 1 -type f -exec chown "$PUID:$PGID" {} +

	exec setpriv --reuid="$PUID" --regid="$PGID" --clear-groups /opt/filebot-pro/bin/filebot-pro "$@"
fi

exec /opt/filebot-pro/bin/filebot-pro "$@"
