#!/bin/sh
# Prints the Scoop manifest of a release: filebot-pro.json next to this script with the version and the hashes of the
# portable zips. Used by .github/workflows/release.yml.
#
#   packaging/scoop/manifest.sh 1.2.3 dist/SHA256SUMS.txt > dist/filebot-pro.json
set -eu

version=$1
sums=$2

sha256() {
	awk -v name="$1" '{ sub(/^[*]/, "", $2) } $2 == name && $1 ~ /^[0-9a-f]+$/ && length($1) == 64 { print $1; found = 1 } END { exit !found }' "$sums" || {
		echo "$sums has no $1" >&2
		exit 1
	}
}

x64=$(sha256 "FileBot-Pro-$version-windows-portable.zip")
arm64=$(sha256 "FileBot-Pro-$version-windows-arm64-portable.zip")

sed -e "s/@{version}/$version/g" -e "s/@{sha256\.x64}/$x64/" -e "s/@{sha256\.arm64}/$arm64/" "$(dirname "$0")/filebot-pro.json"
