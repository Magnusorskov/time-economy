#!/bin/bash
# Installs the website blocker helper. Must run as root:
#   sudo macos/helper/install.sh        (or from the app: Settings → Install website blocker)
set -euo pipefail
HERE="$(cd "$(dirname "$0")" && pwd)"

install -d -m 755 /Library/PrivilegedHelperTools
install -m 755 -o root -g wheel "$HERE/te-hosts-apply.sh" /Library/PrivilegedHelperTools/te-hosts-apply.sh
install -m 644 -o root -g wheel "$HERE/app.timeeconomy.hosts.plist" /Library/LaunchDaemons/app.timeeconomy.hosts.plist

# Shared folder the app (running as the user) writes the blocklist into.
install -d -m 777 /Users/Shared/TimeEconomy
touch /Users/Shared/TimeEconomy/blocklist
chmod 666 /Users/Shared/TimeEconomy/blocklist

launchctl bootout system/app.timeeconomy.hosts 2>/dev/null || true
launchctl bootstrap system /Library/LaunchDaemons/app.timeeconomy.hosts.plist
echo "Time Economy website blocker installed"
