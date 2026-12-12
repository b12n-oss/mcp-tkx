#!/bin/sh
# Wrapper for the demo capture. Two things it exists for.
#
# osascript's `do script` opens a NEW shell in the user's home directory, so
# the manifest's :cwd never reaches it and a bare `jolt bb:smoke` fails with
# "unknown command or task: bb:smoke": jolt reads tasks from the deps.edn in
# the current directory, and there is none in HOME. So self-locate, which
# also means a clone anywhere works.
#
# And the pauses. screen-grab starts recording once the window appears, and
# the smoke test finishes in a couple of seconds, so without a lead-in the
# GIF would open on an already-finished prompt. Lead in, run, then hold the
# result on screen for the rest of the capture.
cd "$(CDPATH= cd -- "$(dirname -- "$0")/.." && pwd)" || exit 1
clear
sleep 3
jolt bb:smoke
sleep 9
