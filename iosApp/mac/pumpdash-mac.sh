#!/bin/bash
# PumpDash iPhone build, run on the Mac. Windows drives it over ssh from mac.bat,
# the same way build.bat used to drive Expo's build service.
#
#   pumpdash-mac.sh check     SHA [PATCH]   compile Kotlin + Swift for iPhone, no signing
#   pumpdash-mac.sh archive   SHA [PATCH]   Release archive, shows up in Xcode's Organizer
#   pumpdash-mac.sh testflight SHA          archive and upload to App Store Connect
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

case "$MODE" in check|archive|testflight) ;; *)
  echo "usage: pumpdash-mac.sh check|archive|testflight SHA [PATCH]"; exit 2 ;;
esac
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
git fetch -q origin --prune || fail "git fetch failed on the Mac (GitHub sign-in?)."
git cat-file -e "$SHA^{commit}" 2>/dev/null || fail "Commit $SHA is not on GitHub. Run commit.bat first."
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
