#!/bin/bash
# Double-click on the Mac: generates PumpDash.xcodeproj from project.yml and opens it.
cd "$(dirname "$0")"

if ! command -v xcodegen >/dev/null 2>&1; then
  echo "XcodeGen is not installed. Installing with Homebrew..."
  if ! command -v brew >/dev/null 2>&1; then
    echo "Homebrew is missing. Install it from https://brew.sh then run this again."
    read -n 1 -s -r -p "Press any key to close."
    exit 1
  fi
  brew install xcodegen || { read -n 1 -s -r -p "Install failed. Press any key to close."; exit 1; }
fi

xcodegen || { read -n 1 -s -r -p "xcodegen failed. Press any key to close."; exit 1; }
open PumpDash.xcodeproj
