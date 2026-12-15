# Economy rules

Every client (Android, macOS, Garmin via the phone) must produce the same balances from the same
session log. The reference implementation is `android/core` and its tests.

1. **Points.** Each activity earns its own points per minute; each reward costs its own points per
   minute while it runs. Rates are stored in milli-points per minute and the balance in milli-points,
   always rounded down, so every client gets identical numbers.
2. **Spending order.** A reward first uses the daily grants it is eligible for (free minutes,
   narrowest grant first), then spends points at its price.
3. **Daily grants** are minutes that unlock specific rewards directly. They never become points,
   reset at local midnight, and unused grant minutes expire.
4. **Hard floor.** Nothing goes below zero. A reward session stops when its spendable time is 0.
5. **Sleep blackout.** Inside a blackout window spendable time is 0, a running reward stops when
   the window begins, and new rewards can't start, so the time on offer never runs past bedtime.
   Unspent points are kept (until the weekly reset). Activities keep earning. Windows can run overnight; their days are the
   days they start on.
6. **Focus window cap.** Inside a focus window, total reward time (grant minutes + time paid with points) is
   capped per occurrence of the window.
7. **Midnight.** A session counts fully toward the day it started, for history and for which day's
   grants it uses. A blackout still stops a reward when it begins.
8. **Single active session.** Starting any session ends the current one. When merging logs, a session
   ends no later than the next session starts.
9. **No double counting.** Each session has a device-generated UUID. Duplicates collapse to one; a
   stopped copy wins over a running one, and the earliest stop wins.
10. **Warnings.** A notification fires 5 minutes before a running reward must stop.
11. **Weekly reset.** When on, the balance drops to zero at the start of each week (Monday 00:00
    local time), so points can be saved during the week but never pile up forever. A session that
    starts before the reset keeps using last week's balance (rule 7).
12. **Daily unlock.** Rewards are locked each day until (a) the day's work hours are logged in
    activities marked *work*. Each weekday has its own hours (0 = none). Weeks may alternate A/B,
    each with its own hours, counted from a Monday that starts an A week. Work beyond a day's need
    counts toward later days of the same week (Mon-Sun): today's need is today's hours minus the
    net extra work since Monday (never below 0, never above today's hours), and
    (b) the day's productive minutes are logged: any point-earning activity not marked work.
    Inside a focus window (the break during work) rewards may be used before the unlock, within its
    cap; a reward started there stops when the window ends if the day is still locked.
13. **Emergency unlock.** A trusted person's password lifts enforcement for 1 hour. Without it, a
    fallback request lifts enforcement for 1 hour after an 8-hour wait.
14. **Browsing.** Websites are not unlocked per reward. A running session of the Browsing reward
    (fixed id `24fa40fe-8ce0-3257-834d-f2fdd82de21c`) unlocks every blocked website at once, in phone
    browsers and on the Mac. Websites are listed only on the Browsing reward (one blocked-sites
    list); other rewards are apps only. Sites still on other rewards from older setups are moved
    to Browsing when a device starts or syncs.
15. **Prepaid rewards** (`Rules.prepaid`, on in the apps). Reward time is bought upfront: a
    `PURCHASE` entry for N minutes of a reward costs N × its price in points at that moment and adds
    N minutes of bought time for that reward. A purchase is capped so it never exceeds the balance,
    and so bought plus free grant time for that reward never runs past the next bedtime or the
    current focus window's cap; it needs the day to be unlocked (or a focus window). Reward
    sessions then use the reward's grants first, then its bought time, and never spend points.
    The apps start a reward session when the reward's app (or, for Browsing, a blocked website) is
    in front and stop it when it leaves, so bought time only ticks while it is really used.
    Unused bought time is refunded as points when sleep starts (whole minutes, at the reward's
    price then), so a purchase is capped by the time to bedtime minus bought time only (daily
    minutes don't count against it). Bought time also expires with the weekly reset. Purchases are instant and don't end the running
    session (rule 8).
    session (rule 8).
16. **Edits don't rewrite the past.** Each device keeps a copy of the settings each time they
    change. Finished sessions and purchases are settled with the settings in force when they
    started (prices, earn rates, bedtimes, grants, unlock rules); the running session and
    everything from now on uses the current settings. Without a saved copy (older data), the
    current settings apply to everything.
17. **Whole points.** Earn rates and prices are whole numbers of points per minute (1 to 1000).
    Activities earn only for each full minute, so a session earns rate × whole minutes. Activity
    sessions shorter than 1 minute are not kept. A reward that would cost 0 points can't be bought.
18. **Deleted sessions.** An earning (activity) session can be deleted from History; spending
    (reward sessions and purchases) can't, so deleting never hands points back. It is kept as a
    `deleted` copy so the deletion syncs (a deleted copy on any device wins), and it is left out
    of every balance, unlock and cap from then on. Activities and rewards are deleted by hiding
    them (`archived`); their past sessions still count. Built-in Work and Browsing can't be deleted.
19. **Running activity pays first.** When the balance is worked out, points from a running
    activity are counted before purchases made after it started, so you can buy reward time
    while earning without stopping first.
20. **Work break button.** `Rules.breakMinutes` (default 30, 0 = off) sets the length of a break
    started with a button on Today, once a day. It is a `BREAK` session from start to start + length
    (ending early moves the end). While it runs, rewards can be bought and used as if the day were
    unlocked (a purchase then isn't capped by the break: ending it early keeps it), and reward sessions stop
    (`LOCKED`) when it ends. Starting it stops a running activity. Fixed-time work breaks (focus
    windows) still work but can no longer be added.
21. **Pausing an activity.** A running activity can be paused and resumed, on any device. The
    session keeps `pausedMillis` (time from resumed pauses) and `pausedAt` (when the current pause
    began). Paused time earns nothing and doesn't count as work or productive time; the timer
    shows running time only, so it freezes while paused and carries on from there. Stopping a
    paused session (or starting another session) ends it where its pause began. Copies merge to
    the later pause state: paused time only grows, and a pause follows the resume before it.
22. **Days off.** A sick day or holiday is a `DAY_OFF` session from local midnight of its first day
    to local midnight after its last day (`target_id` is a fixed UUID for sick or holiday, see `DayOff`). No work is needed on
    those days; the weekly hours in the rules don't change, so the rules history stays as it was.
    Productive minutes are still needed. Work done on a day off counts as extra for later days of
    the week, and a day off isn't a shortfall that eats earlier extra work. Days off are taken on
    the phone behind the emergency password (any day from this week's Monday on, planned ones too)
    and cancelled by deleting the session (a range is cancelled as a whole).
23. **Logged work.** Work done while the timer wasn't running can be added afterwards as a
    `LOGGED_WORK` session (`target_id` = the Work activity). Only today's: it can't start before
    today's workday start time (the phone's "Starts" time for that weekday, or local midnight when
    none is set), can't end after now, must be at least a minute, and can't overlap any activity,
    reward, break or other logged work (a running session covers up to now). It counts toward
    work hours like a Work session but earns no points, so it can't buy anything. It's added on
    the phone or the Mac behind the emergency password and can be deleted like an activity. The
    phone shares the password hash and its start times with the Mac in `shared_settings`.
