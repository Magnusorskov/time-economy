#!/bin/bash
# Time Economy website blocker. Runs as root from a LaunchDaemon whenever the blocklist changes.
# Rewrites only the marked block in /etc/hosts, then flushes the DNS cache.
set -euo pipefail

LIST="/Users/Shared/TimeEconomy/blocklist"
HOSTS="/etc/hosts"
BEGIN="# >>> time-economy (managed, do not edit)"
END="# <<< time-economy"

tmp="$(mktemp)"
trap 'rm -f "$tmp"' EXIT

# Copy hosts without the old managed block.
awk -v b="$BEGIN" -v e="$END" '$0==b{skip=1;next} $0==e{skip=0;next} !skip' "$HOSTS" > "$tmp"

if [[ -f "$LIST" ]]; then
    {
        echo "$BEGIN"
        # Only plain lowercase domain names are accepted; anything else is ignored.
        { grep -E '^[a-z0-9]([a-z0-9-]*[a-z0-9])?(\.[a-z0-9]([a-z0-9-]*[a-z0-9])?)+$' "$LIST" || true; } | sort -u | head -n 500 |
            while read -r domain; do
                for host in "$domain" "www.$domain" "m.$domain"; do
                    echo "0.0.0.0 $host"
                    echo ":: $host"
                done
            done
        echo "$END"
    } >> "$tmp"
fi

if ! cmp -s "$tmp" "$HOSTS"; then
    cat "$tmp" > "$HOSTS"
    dscacheutil -flushcache || true
    killall -HUP mDNSResponder 2>/dev/null || true
fi
