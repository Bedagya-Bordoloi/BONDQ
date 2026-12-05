#!/bin/sh
# Minimal Maven wrapper (only-script mode, no wrapper jar). Downloads the Maven distribution named in
# .mvn/wrapper/maven-wrapper.properties into ~/.m2/wrapper, verifies distributionSha256Sum when present,
# then runs it. Falls back to a system `mvn` of the same version if the download host is unreachable.
set -eu

BASEDIR=$(CDPATH= cd -- "$(dirname -- "$0")" && pwd)
PROPS="$BASEDIR/.mvn/wrapper/maven-wrapper.properties"
prop() { sed -n "s/^$1=//p" "$PROPS" | tr -d '\r' | head -n1; }

URL=$(prop distributionUrl)
SHA=$(prop distributionSha256Sum || true)
NAME=$(basename "$URL" -bin.tar.gz)
HOME_DIR="${MAVEN_USER_HOME:-$HOME/.m2}/wrapper/dists/$NAME"
MVN_BIN="$HOME_DIR/$NAME/bin/mvn"
VERSION=${NAME#apache-maven-}

if [ ! -x "$MVN_BIN" ]; then
  mkdir -p "$HOME_DIR"
  TMP="$HOME_DIR/download.tar.gz"
  if command -v curl >/dev/null 2>&1; then
    curl -fsSL -o "$TMP" "$URL" || rm -f "$TMP"
  elif command -v wget >/dev/null 2>&1; then
    wget -q -O "$TMP" "$URL" || rm -f "$TMP"
  fi
  if [ -f "$TMP" ]; then
    if [ -n "$SHA" ]; then
      ACTUAL=$( (command -v sha256sum >/dev/null 2>&1 && sha256sum "$TMP") || shasum -a 256 "$TMP")
      ACTUAL=${ACTUAL%% *}
      if [ "$ACTUAL" != "$SHA" ]; then
        rm -f "$TMP"
        echo "mvnw: SHA-256 mismatch for $URL (expected $SHA, got $ACTUAL)" >&2
        exit 1
      fi
    else
      echo "mvnw: WARNING distributionSha256Sum not set; download not verified" >&2
    fi
    tar -xzf "$TMP" -C "$HOME_DIR" && rm -f "$TMP"
  fi
fi

if [ -x "$MVN_BIN" ]; then
  exec "$MVN_BIN" "$@"
fi
if command -v mvn >/dev/null 2>&1 && mvn -v 2>/dev/null | grep -q "Apache Maven $VERSION"; then
  echo "mvnw: using system Maven $VERSION" >&2
  exec mvn "$@"
fi
echo "mvnw: cannot download $URL and no system Maven $VERSION found" >&2
exit 1
