#!/bin/bash
# Double-click in Finder after closing IntelliJ IDEA.
ROOT="$(cd -- "$(dirname -- "$0")" && pwd)" || exit 1
result=1
if command -v python3 >/dev/null 2>&1 && python3 -c 'import sys; sys.exit(sys.version_info < (3, 9))'; then
    python3 "$ROOT/scripts/setup-ide.py" --apply "$@"
    result=$?
else
    echo "Python 3.9 or newer is required. Install Python and try again."
fi
if [ "$result" -eq 0 ]; then
    echo "Done. Open IntelliJ and select your TODO filter."
else
    echo "Installation failed. See the message above. Close IntelliJ and retry if needed."
fi
if [ -t 0 ] && [ -z "${MYCHEONGYAK_INSTALL_NO_PAUSE:-}" ]; then
    read -r -p "Press Enter to close..." _
fi
exit "$result"
