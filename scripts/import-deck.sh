#!/usr/bin/env bash
# Import a plain-text Commander decklist into Forge, ready to playtest in Forge's desktop game.
#
#   scripts/import-deck.sh                      paste the list, then press Ctrl-D (Windows Git Bash: Ctrl-Z, Enter)
#   scripts/import-deck.sh --clipboard          import whatever is on the clipboard
#   scripts/import-deck.sh mydeck.txt           import a saved text file
#
# Options: --name "Deck name"   --commander "Card name"   --allow-missing (import even if some cards are not in Forge)
# The deck is saved to Forge's Commander decks; re-importing the same name replaces it.
set -euo pipefail
RUN="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)/run.sh"

clipboard() {
  if command -v pbpaste >/dev/null 2>&1; then pbpaste
  elif command -v wl-paste >/dev/null 2>&1; then wl-paste --no-newline
  elif command -v xclip >/dev/null 2>&1; then xclip -o -selection clipboard
  elif command -v xsel >/dev/null 2>&1; then xsel --clipboard --output
  elif command -v powershell.exe >/dev/null 2>&1; then powershell.exe -NoProfile -Command Get-Clipboard | tr -d '\r'
  else
    echo "No clipboard tool found (pbpaste, wl-paste, xclip, xsel or powershell.exe). Paste instead: scripts/import-deck.sh" >&2
    exit 1
  fi
}

if [[ "${1:-}" == "--clipboard" ]]; then
  shift
  text="$(clipboard)"
  printf '%s\n' "$text" | "$RUN" import - "$@"
elif [[ $# -gt 0 && "$1" != --* ]]; then
  "$RUN" import "$@"
else
  if [[ -t 0 ]]; then
    echo "Paste your decklist, then press Ctrl-D on an empty line (Windows Git Bash: Ctrl-Z, then Enter):" >&2
  fi
  "$RUN" import - "$@"
fi
