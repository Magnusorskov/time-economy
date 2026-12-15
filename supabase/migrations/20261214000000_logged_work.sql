-- Logged work (rule 23): a LOGGED_WORK session is Work done today while the timer wasn't running,
-- added afterwards on the phone behind the emergency password. target_id is the Work activity. It
-- counts toward work hours and earns no points; deleted (deleted = true) to undo.
alter table public.sessions drop constraint if exists sessions_kind_check;
alter table public.sessions add constraint sessions_kind_check check (kind in ('ACTIVITY', 'REWARD', 'PURCHASE', 'BREAK', 'DAY_OFF', 'LOGGED_WORK'));

-- Shared settings: what the Mac needs from the phone to add forgotten work with the same limits.
-- password_hash is the emergency password's PBKDF2 hash ("iterations:salt:hash", base64), and
-- work_starts each weekday's workday start ("1=480,2=480", ISO weekday = minutes since midnight).
-- The phone pushes it; the Mac only reads it.
create table if not exists public.shared_settings (
    user_id uuid primary key default auth.uid() references auth.users (id) on delete cascade,
    password_hash text,
    work_starts text not null default '',
    updated_at timestamptz not null default now()
);
drop trigger if exists shared_settings_touch on public.shared_settings;
create trigger shared_settings_touch before update on public.shared_settings for each row execute function public.touch_updated_at();
alter table public.shared_settings enable row level security;
drop policy if exists "own rows" on public.shared_settings;
create policy "own rows" on public.shared_settings for all using (user_id = auth.uid()) with check (user_id = auth.uid());
grant select, insert, update on public.shared_settings to authenticated;
