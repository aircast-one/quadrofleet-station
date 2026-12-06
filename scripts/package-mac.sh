#!/usr/bin/env bash
set -euo pipefail

VERSION="${1:?Usage: $0 <numeric-version>}"
APP_NAME="QuadroFleet Station"
MAIN_JAR="app.jar"
MAIN_CLASS="com.quadrofleet.Launcher"

ROOT="$(cd "$(dirname "$0")/.." && pwd)"
ENTITLEMENTS="$ROOT/scripts/macos-entitlements.plist"
IDENTITY="${MACOS_SIGNING_IDENTITY:-}"
NOTARIZE_PROFILE="${MACOS_NOTARIZE_PROFILE:-}"
GST_FW="${GSTREAMER_FRAMEWORK:-/Library/Frameworks/GStreamer.framework}"
SDL2_DYLIB="${SDL2_DYLIB:-$(brew --prefix sdl2-compat 2>/dev/null)/lib/libSDL2-2.0.0.dylib}"
SDL3_DYLIB="${SDL3_DYLIB:-$(brew --prefix sdl3 2>/dev/null)/lib/libSDL3.dylib}"

GST_SRC="$GST_FW/Versions/Current/lib"
PLUGINS=(
  libgstcoreelements.dylib
  libgstudp.dylib
  libgstrtp.dylib
  libgstrtpmanager.dylib
  libgstvideoparsersbad.dylib
  libgstlibav.dylib
  libgstvideoconvertscale.dylib
  libgstapp.dylib
  libgsttypefindfunctions.dylib
  libgstplayback.dylib
  libgstautodetect.dylib
)

BUILD="$ROOT/build"
STAGE="$BUILD/pkg-mac"
INPUT="$STAGE/input"
IMAGE="$STAGE/image"
APP="$IMAGE/$APP_NAME.app"
DEST="$BUILD/dist-mac"

echo "▶ Building runtime jars"
cd "$ROOT"
./gradlew --console=plain -q clean installDist

echo "▶ Staging application jar (fat jar with all dependencies)"
rm -rf "$STAGE" "$DEST"
mkdir -p "$INPUT" "$DEST"
cp "$ROOT/app/build/install/app/lib/app.jar" "$INPUT/"

echo "▶ Bundling pruned GStreamer runtime"
GST_DST="$INPUT/native/gstreamer/lib"
mkdir -p "$GST_DST/gstreamer-1.0"
cp "$GST_SRC"/*.dylib "$GST_DST/"
for p in "${PLUGINS[@]}"; do
  if [ -f "$GST_SRC/gstreamer-1.0/$p" ]; then
    cp "$GST_SRC/gstreamer-1.0/$p" "$GST_DST/gstreamer-1.0/"
  else
    echo "  ! plugin not found, skipping: $p" >&2
  fi
done

echo "▶ Bundling SDL2 (sdl2-compat) + SDL3"
mkdir -p "$INPUT/native/sdl2"
cp -L "$SDL2_DYLIB" "$INPUT/native/sdl2/libSDL2.dylib"
cp -L "$SDL3_DYLIB" "$INPUT/native/sdl2/libSDL3.dylib"

echo "▶ Bundle size: $(du -sh "$INPUT/native" | cut -f1)"

sign() { codesign --force --options runtime --timestamp --sign "$IDENTITY" "$@"; }

sign_jar_natives() {
  local jar="$1" work
  work="$(mktemp -d)"
  unzip -Z1 "$jar" | grep -E '\.(dylib|jnilib)$' > "$work/natives.txt" || true
  [ -s "$work/natives.txt" ] || return 0
  mkdir "$work/jar"
  (cd "$work/jar" && xargs unzip -q "$jar" < "$work/natives.txt")
  while read -r native; do sign "$work/jar/$native"; done < "$work/natives.txt"
  (cd "$work/jar" && xargs jar uf "$jar" < "$work/natives.txt")
  rm -rf "$work"
}

sign_app() {
  local main="$APP/Contents/MacOS/$APP_NAME"
  find "$APP/Contents" -type f -print0 | xargs -0 file | grep 'Mach-O' \
    | sed -E 's/( \(for architecture [a-z0-9_]+\))?:.*$//' | sort -u | grep -vxF "$main" \
    | while read -r binary; do
        if file "$binary" | grep -q 'executable'; then
          sign --entitlements "$ENTITLEMENTS" "$binary"
        else
          sign "$binary"
        fi
      done
  sign "$APP/Contents/runtime"
  sign --entitlements "$ENTITLEMENTS" "$APP"
  codesign --verify --deep --strict "$APP"
}

if [ -n "$IDENTITY" ]; then
  echo "▶ Signing natives inside $MAIN_JAR: $IDENTITY"
  sign_jar_natives "$INPUT/$MAIN_JAR"
fi

echo "▶ jpackage app image ($VERSION)"
jpackage \
  --type app-image \
  --name "$APP_NAME" \
  --app-version "$VERSION" \
  --input "$INPUT" \
  --main-jar "$MAIN_JAR" \
  --main-class "$MAIN_CLASS" \
  --java-options "-Dgstreamer.path=\$APPDIR/native/gstreamer/lib" \
  --java-options "-Dsdl2.path=\$APPDIR/native/sdl2" \
  --java-options "-Djava.library.path=\$APPDIR/native/sdl2" \
  --dest "$IMAGE"

if [ -n "$IDENTITY" ]; then
  echo "▶ Signing app bundle"
  sign_app
fi

echo "▶ Building dmg"
DMG="$DEST/$APP_NAME-$VERSION.dmg"
DMG_ROOT="$STAGE/dmg"
mkdir -p "$DMG_ROOT"
cp -R "$APP" "$DMG_ROOT/"
ln -s /Applications "$DMG_ROOT/Applications"
hdiutil create -volname "$APP_NAME" -srcfolder "$DMG_ROOT" -ov -format UDZO "$DMG"
echo "▶ Built: $DMG"

if [ -n "$IDENTITY" ]; then
  codesign --force --timestamp --sign "$IDENTITY" "$DMG"
fi

if [ -n "$NOTARIZE_PROFILE" ]; then
  echo "▶ Notarizing"
  xcrun notarytool submit "$DMG" --keychain-profile "$NOTARIZE_PROFILE" --wait
  xcrun stapler staple "$DMG"
fi

echo "▶ Done: $DMG"
