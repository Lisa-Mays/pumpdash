#!/bin/bash
# PumpDash iPhone build, run on the Mac. Windows drives it over ssh from mac.bat,
# the same way build.bat used to drive Expo's build service.
#
#   pumpdash-mac.sh check     SHA [PATCH]   compile Kotlin + Swift for iPhone, no signing
#   pumpdash-mac.sh archive   SHA [PATCH]   Release archive, shows up in Xcode's Organizer
#   pumpdash-mac.sh testflight SHA          archive and upload to App Store Connect
#   pumpdash-mac.sh preview   SHA [PATCH]   run in the iPhone Duo simulator, screenshot it (PUMPDASH_DEMO=1 for Demo Mode)
#   pumpdash-mac.sh shots                   screenshot whatever the open simulator shows now, no build
#
# SHA is the commit the Windows working tree is based on (it must be on GitHub);
# PATCH is Windows' uncommitted changes on top of it. The build uses its own
# clone in ~/PumpDashBuild, never the clone GitHub Desktop opens.
#
# Build number: 100 + the number of commits on the branch, so it climbs with
# every merge and never repeats. PUMPDASH_BUILD_BASE changes the 100.
# Upload sign-in: ~/.config/pumpdash/asc.env with ASC_KEY_ID and ASC_ISSUER_ID,
# key file ~/.appstoreconnect/private_keys/AuthKey_<ASC_KEY_ID>.p8.

set -u
export PATH="/opt/homebrew/bin:/usr/local/bin:$PATH"
if [ -x /usr/libexec/java_home ] && /usr/libexec/java_home -v 17+ >/dev/null 2>&1; then
  export JAVA_HOME="$(/usr/libexec/java_home -v 17+)"
fi

MODE="${1:-}"; SHA="${2:-}"; PATCH="${3:-}"
# ssh: over the network the Mac has no screen, so it cannot use the keychain sign-in.
# mac.bat option 7 makes the key and registers it on GitHub as a read-only deploy key.
REPO_URL="git@github.com:Lisa-Mays/PumpInfoMobile.git"
BUILD_DIR="${PUMPDASH_BUILD_DIR:-$HOME/PumpDashBuild}"
LOG_DIR="$BUILD_DIR/logs"
TEAM_ID="FU273UH289"
STAMP="$(date +%Y%m%d-%H%M%S)"

case "$MODE" in check|archive|testflight|preview|shots) ;; *)
  echo "usage: pumpdash-mac.sh check|archive|testflight|preview SHA [PATCH]"; exit 2 ;;
esac

if [ "$MODE" = "shots" ]; then
  # Just a picture of the simulator as it stands, named by the time, so a set builds up.
  SIM_ID="$(xcrun simctl list devices booted -j | python3 -c 'import json,sys
d=json.load(sys.stdin)["devices"]; xs=[x for v in d.values() for x in v]; print(xs[0]["udid"] if xs else "")')"
  [ -n "$SIM_ID" ] || { echo "No simulator is running on the Mac. Run Duo preview first."; exit 1; }
  SHOTS="${PUMPDASH_BUILD_DIR:-$HOME/PumpDashBuild}/shots"; mkdir -p "$SHOTS"
  NAME="$(date +%H%M%S).png"
  xcrun simctl io "$SIM_ID" screenshot --type=png "$SHOTS/$NAME" >/dev/null 2>&1 || { echo "The screenshot failed."; exit 1; }
  echo "Saved $NAME"
  exit 0
fi

[ -n "$SHA" ] || { echo "No commit given."; exit 2; }

step() { printf '\n== %s\n' "$*"; }
fail() { printf '\nFAILED: %s\n' "$*"; exit 1; }

# Runs a long command, keeps the whole log and shows only what matters.
run_logged() {
  local log="$1"; shift
  "$@" > "$log" 2>&1
  local rc=$?
  grep -E '^(e: |error: |.*: error: |.*: warning: |\*\* .* \*\*|xcodebuild: error)' "$log" | sort -u | head -80
  return $rc
}

mkdir -p "$BUILD_DIR" "$LOG_DIR"
LOG="$LOG_DIR/$STAMP-$MODE.log"
ln -sfn "$LOG" "$LOG_DIR/last.log"

step "Mac: $(sw_vers -productVersion), $(xcodebuild -version | tr '\n' ' ')"
command -v xcodegen >/dev/null || fail "XcodeGen is missing. On the Mac: brew install xcodegen"
java -version 2>&1 | head -1

step "Check out $SHA"
if [ ! -d "$BUILD_DIR/repo/.git" ]; then
  git clone -q "$REPO_URL" "$BUILD_DIR/repo" || fail "Could not clone the repo on the Mac."
fi
cd "$BUILD_DIR/repo" || fail "No build clone."
# A failed fetch is only fatal when the commit is not already here.
git fetch -q origin --prune 2>/dev/null || echo "Note: could not reach GitHub from the Mac (no internet, or sign-in); using what it already has."
git cat-file -e "$SHA^{commit}" 2>/dev/null || fail "Commit $SHA is not on the Mac. Check the Mac has internet, and that the commit is pushed (4 Save and push)."
# Clear the previous run first, or the checkout refuses to overwrite its patch.
# -x: those leftovers may be gitignored at this commit. Build caches stay.
git reset -q --hard && git clean -fdxq -e build/ -e .gradle/ -e .kotlin/
git checkout -q --detach "$SHA" || fail "Could not check out $SHA."
if [ -n "$PATCH" ] && [ -s "$PATCH" ]; then
  git apply --whitespace=nowarn "$PATCH" || fail "Windows' uncommitted changes did not apply."
  echo "Applied uncommitted changes from Windows: $(git status --porcelain | wc -l | tr -d ' ') file(s)."
  DIRTY="+"
else
  DIRTY=""
fi
SHORT="$(git rev-parse --short HEAD)$DIRTY"
VERSION="$(sed -n 's/^ *MARKETING_VERSION: *"\([^"]*\)".*/\1/p' iosApp/project.yml | head -1)"
APP_JSON_VERSION="$(sed -n 's/^ *"version": *"\([^"]*\)".*/\1/p' app.json | head -1)"
[ "$VERSION" = "$APP_JSON_VERSION" ] || echo "Note: project.yml says $VERSION, app.json says $APP_JSON_VERSION. The iPhone build uses $VERSION."
BUILD_NUMBER=$(( ${PUMPDASH_BUILD_BASE:-100} + $(git rev-list --count HEAD) ))
echo "Commit $SHORT, version $VERSION, build $BUILD_NUMBER, mode $MODE"

step "Generate PumpDash.xcodeproj"
( cd iosApp && xcodegen generate --spec project.yml --quiet ) || fail "xcodegen failed."

if [ "$MODE" = "check" ]; then
  CONFIG=Debug; KOTLIN_TASK=:shared:linkDebugFrameworkIosArm64
elif [ "$MODE" = "preview" ]; then
  CONFIG=Debug; KOTLIN_TASK=:shared:linkDebugFrameworkIosSimulatorArm64
else
  CONFIG=Release; KOTLIN_TASK=:shared:linkReleaseFrameworkIosArm64
fi

step "Compile the shared Kotlin code for iPhone ($CONFIG)"
run_logged "$LOG_DIR/$STAMP-kotlin.log" sh ./gradlew --console=plain -q "$KOTLIN_TASK" \
  || fail "Kotlin does not compile for iPhone. Each error starts with e: and names the file and line. Log: $LOG_DIR/$STAMP-kotlin.log"
echo "Kotlin OK."

ARCHIVES="$HOME/Library/Developer/Xcode/Archives/$(date +%Y-%m-%d)"
ARCHIVE="$ARCHIVES/PumpDash $VERSION ($BUILD_NUMBER) $SHORT.xcarchive"
DD="$BUILD_DIR/DerivedData"
COMMON=(-project iosApp/PumpDash.xcodeproj -scheme PumpDash -destination generic/platform=iOS -derivedDataPath "$DD")

# Upload sign-in, if set up. Also lets signing talk to Apple without a window.
AUTH=(); HAVE_ASC=0
ASC_ENV="$HOME/.config/pumpdash/asc.env"
if [ -f "$ASC_ENV" ]; then
  # shellcheck disable=SC1090
  . "$ASC_ENV"
  ASC_KEY_PATH="${ASC_KEY_PATH:-$HOME/.appstoreconnect/private_keys/AuthKey_${ASC_KEY_ID:-}.p8}"
  if [ -n "${ASC_KEY_ID:-}" ] && [ -n "${ASC_ISSUER_ID:-}" ] && [ -f "$ASC_KEY_PATH" ]; then
    AUTH=(-authenticationKeyPath "$ASC_KEY_PATH" -authenticationKeyID "$ASC_KEY_ID" -authenticationKeyIssuerID "$ASC_ISSUER_ID"); HAVE_ASC=1
  else
    echo "Note: $ASC_ENV is incomplete or the .p8 file is missing; using Xcode's Apple ID instead."
  fi
fi

case "$MODE" in
check)
  step "Compile the Swift app ($CONFIG, no signing)"
  run_logged "$LOG" xcodebuild build "${COMMON[@]}" -configuration Debug CODE_SIGNING_ALLOWED=NO \
    || fail "The iPhone app does not compile. Log: $LOG"
  echo; echo "iPhone check passed: $SHORT compiles for iPhone (Kotlin and Swift). Nothing was signed or sent anywhere."
  ;;
preview)
  # The simulator named "iPhone Duo" (Xcode > Window > Devices and Simulators). Any
  # device whose name starts with it will do, newest runtime first.
  SIM_NAME="${PUMPDASH_SIM:-iPhone Duo}"
  SIM_ID="$(xcrun simctl list devices available -j | python3 -c '
import json,sys; name=sys.argv[1]
d=json.load(sys.stdin)["devices"]
hits=[(rt,x) for rt,xs in d.items() for x in xs if x["name"].startswith(name)]
hits.sort(key=lambda h: h[0], reverse=True)
print(hits[0][1]["udid"] if hits else "")' "$SIM_NAME")"
  [ -n "$SIM_ID" ] || fail "No simulator named \"$SIM_NAME\" on the Mac. In Xcode: Window > Devices and Simulators > Simulators > +, pick iPhone Duo, name it \"iPhone Duo\"."
  step "Compile the Swift app for the simulator"
  # Signed the way Xcode signs simulator builds (a local signature, no Apple account
  # needed). Unsigned, the app may not use the Keychain and the Tandem sign-in fails (-34018).
  run_logged "$LOG" xcodebuild build "${COMMON[@]/generic\/platform=iOS/id=$SIM_ID}" -configuration Debug \
      CODE_SIGN_IDENTITY="-" CODE_SIGNING_REQUIRED=NO \
    || fail "The iPhone app does not compile for the simulator. Log: $LOG"
  APP="$(find "$DD/Build/Products/Debug-iphonesimulator" -maxdepth 1 -name 'PumpDash.app' | head -1)"
  [ -n "$APP" ] || fail "Built, but PumpDash.app was not found under $DD."
  BUNDLE="$(defaults read "$APP/Info" CFBundleIdentifier)"

  step "Start the simulator and open the app"
  xcrun simctl boot "$SIM_ID" 2>/dev/null || true
  # The simulator window. Xcode 27 moved and renamed the app, so look it up by
  # identity, then by name inside Xcode, and say what is there if neither works.
  XCAPPS="$(xcode-select -p)/Applications"
  SIMAPP="$(find "$XCAPPS" -maxdepth 1 -iname '*simulator*.app' -o -maxdepth 1 -iname '*device hub*.app' 2>/dev/null | head -1)"
  if ! open -b com.apple.iphonesimulator --args -CurrentDeviceUDID "$SIM_ID" 2>/dev/null; then
    if [ -n "$SIMAPP" ]; then open -a "$SIMAPP" --args -CurrentDeviceUDID "$SIM_ID" || true
    else echo "The simulator window is in Xcode: Window > Devices and Simulators > iPhone Duo."; fi
  fi
  xcrun simctl bootstatus "$SIM_ID" -b >/dev/null
  xcrun simctl terminate "$SIM_ID" "$BUNDLE" 2>/dev/null || true
  xcrun simctl install "$SIM_ID" "$APP" || fail "Could not install the app on the simulator."
  # Installing over the last run keeps the app's data, so a sign-in made in the
  # simulator stays. PUMPDASH_DEMO=1 turns on Demo Mode instead (same keys the app reads).
  if [ "${PUMPDASH_DEMO:-0}" = "1" ]; then
    xcrun simctl spawn "$SIM_ID" defaults write "$BUNDLE" demo.mode -bool true
    xcrun simctl spawn "$SIM_ID" defaults write "$BUNDLE" notice.agreedVersion -int 99
  else
    # Demo Mode off, so the app starts on its own sign-in. An earlier demo run leaves the flag set.
    xcrun simctl spawn "$SIM_ID" defaults delete "$BUNDLE" demo.mode >/dev/null 2>&1 || true
  fi
  xcrun simctl launch "$SIM_ID" "$BUNDLE" >/dev/null || fail "The app did not launch."
  sleep 6

  SHOTS="$BUILD_DIR/shots"; rm -rf "$SHOTS"; mkdir -p "$SHOTS"
  shot() { xcrun simctl io "$SIM_ID" screenshot --type=png "$SHOTS/$1.png" >/dev/null 2>&1 && echo "  $1.png"; }
  step "Screenshots"
  # As the simulator stands: the inner screen when opened in Device Hub, else the outer.
  shot "01-home"
  echo "Saved to $SHOTS. Rotate, open, close and fold the device in Simulator to see the other layouts."
  echo "Device: $(xcrun simctl list devices -j | python3 -c 'import json,sys; u=sys.argv[1]
for rt,xs in json.load(sys.stdin)["devices"].items():
  for x in xs:
    if x["udid"]==u: print(x["name"], rt.rsplit(".",1)[-1])' "$SIM_ID")"
  ;;
archive|testflight)
  if [ "$MODE" = "testflight" ] && [ -n "$DIRTY" ]; then
    fail "TestFlight builds come from a commit. Run commit.bat first."
  fi
  step "Archive $VERSION ($BUILD_NUMBER) as Release"
  mkdir -p "$ARCHIVES"; rm -rf "$ARCHIVE"
  run_logged "$LOG" xcodebuild archive "${COMMON[@]}" -configuration Release -archivePath "$ARCHIVE" \
      -allowProvisioningUpdates ${AUTH[@]+"${AUTH[@]}"} \
      MARKETING_VERSION="$VERSION" CURRENT_PROJECT_VERSION="$BUILD_NUMBER" \
      DEVELOPMENT_TEAM="$TEAM_ID" CODE_SIGN_STYLE=Automatic \
    || {
      if grep -q "errSecInternalComponent\|User interaction is not allowed" "$LOG"; then
        echo "Signing needs the Mac's keychain and the Mac is asking for permission on its own screen."
        echo "On the Mac: run this once from there, type the login password and click Always Allow."
      fi
      fail "Archive failed. Log: $LOG"
    }
  echo "Archive: $ARCHIVE"
  echo "It is in Xcode under Window > Organizer > Archives."
  [ "$MODE" = "archive" ] && { echo; echo "Archived $VERSION ($BUILD_NUMBER) from $SHORT. Nothing was uploaded."; exit 0; }

  step "Upload $VERSION ($BUILD_NUMBER) to App Store Connect"
  EXPORT_DIR="$BUILD_DIR/export/$STAMP"; mkdir -p "$EXPORT_DIR"
  cat > "$EXPORT_DIR/ExportOptions.plist" <<PLIST
<?xml version="1.0" encoding="UTF-8"?>
<!DOCTYPE plist PUBLIC "-//Apple//DTD PLIST 1.0//EN" "http://www.apple.com/DTDs/PropertyList-1.0.dtd">
<plist version="1.0"><dict>
  <key>method</key><string>app-store-connect</string>
  <key>destination</key><string>upload</string>
  <key>signingStyle</key><string>automatic</string>
  <key>teamID</key><string>$TEAM_ID</string>
  <key>uploadSymbols</key><true/>
  <key>manageAppVersionAndBuildNumber</key><false/>
  <key>stripSwiftSymbols</key><true/>
</dict></plist>
PLIST
  run_logged "$LOG_DIR/$STAMP-upload.log" xcodebuild -exportArchive -archivePath "$ARCHIVE" \
      -exportOptionsPlist "$EXPORT_DIR/ExportOptions.plist" -exportPath "$EXPORT_DIR" \
      -allowProvisioningUpdates ${AUTH[@]+"${AUTH[@]}"} \
    || {
      grep -iE "error|failed" "$LOG_DIR/$STAMP-upload.log" | grep -v "^$" | head -10
      [ "$HAVE_ASC" = 0 ] && echo "No App Store Connect key is set up on the Mac (~/.config/pumpdash/asc.env). The upload used Xcode's Apple ID."
      fail "Upload failed. Log: $LOG_DIR/$STAMP-upload.log"
    }
  echo; echo "Uploaded $VERSION ($BUILD_NUMBER) from $SHORT. It shows up in TestFlight after Apple processes it, usually 10 to 30 minutes."
  echo "Then: App Store Connect > TestFlight > add it to SelfTestOnlyMe first."
  ;;
esac
