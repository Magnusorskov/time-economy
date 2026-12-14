-- Logged work (rule 23): a LOGGED_WORK session is Work done today while the timer wasn't running,
-- added afterwards on the phone behind the emergency password. target_id is the Work activity. It
-- counts toward work hours and earns no points; deleted (deleted = true) to undo.
alter table public.sessions drop constraint if exists sessions_kind_check;
alter table public.sessions add constraint sessions_kind_check check (kind in ('ACTIVITY', 'REWARD', 'PURCHASE', 'BREAK', 'DAY_OFF', 'LOGGED_WORK'));
