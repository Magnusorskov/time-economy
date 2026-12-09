# Economy rules

Every client (Android, macOS, Garmin via the phone) must produce the same balances from the same
session log. The reference implementation is `android/core` and its tests.

1. **Earning.** An activity earns `duration × rewardMinutes / activityMinutes` into one shared pool.
   Earned time never expires.
2. **Spending order.** A reward spends from the daily grants it is eligible for first, narrowest
   grant (fewest eligible rewards) first, then from the pool.
3. **Daily grants** reset at local midnight. Unused grant time expires.
4. **Hard floor.** Nothing goes below zero. A reward session stops when its spendable time is 0.
5. **Sleep blackout.** Inside a blackout window spendable time is 0, a running reward stops when
   the window begins, and new rewards can't start. Activities keep earning. Windows can run overnight;
   their days are the days they start on.
6. **Focus window cap.** Inside a focus window, total reward spending (grants + pool combined) is
   capped per occurrence of the window.
7. **Midnight.** A session counts fully toward the day it started, for history and for which day's
   grants it uses. A blackout still stops a reward when it begins.
8. **Single active session.** Starting any session ends the current one. When merging logs, a session
   ends no later than the next session starts.
9. **No double counting.** Each session has a device-generated UUID. Duplicates collapse to one; a
   stopped copy wins over a running one, and the earliest stop wins.
10. **Warnings.** A notification fires 5 minutes before a running reward must stop.
11. **Emergency unlock.** A trusted person's password lifts enforcement for 1 hour. Without it, a
    fallback request lifts enforcement for 1 hour after an 8-hour wait.
