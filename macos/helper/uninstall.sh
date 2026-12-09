#!/bin/bash
# Removes the website blocker and its /etc/hosts entries. Run with sudo.
set -euo pipefail
launchctl bootout system/app.timeeconomy.hosts 2>/dev/null || true
rm -f /Library/LaunchDaemons/app.timeeconomy.hosts.plist
: > /Users/Shared/TimeEconomy/blocklist 2>/dev/null || true
if [[ -x /Library/PrivilegedHelperTools/te-hosts-apply.sh ]]; then
    rm -f /Users/Shared/TimeEconomy/blocklist
    /bin/bash /Library/PrivilegedHelperTools/te-hosts-apply.sh
fi
rm -f /Library/PrivilegedHelperTools/te-hosts-apply.sh
echo "Time Economy website blocker removed"
