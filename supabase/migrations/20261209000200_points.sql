-- Points economy (spec/economy-rules.md rules 1, 11, 12).
-- Activities earn points per minute and rewards cost points per minute, both in milli-points.
-- The old minute ratio columns stay (nullable) so older app versions don't break while updating.

alter table public.activities
    add column earn_milli int not null default 1000 check (earn_milli >= 0),
    add column work boolean not null default false;

-- Keep today's balances meaning the same: existing rewards cost 3 pt/min, so a 3:1 activity
-- earns 1 pt/min and a 2:1 activity 1.5 pt/min.
update public.activities set earn_milli = (reward_minutes * 3000) / activity_minutes;

alter table public.activities
    alter column activity_minutes drop not null,
    alter column reward_minutes drop not null;

alter table public.rewards
    add column cost_milli int not null default 1000 check (cost_milli >= 0);
update public.rewards set cost_milli = 3000;

-- One row per user: what must be done before rewards unlock each day, and when points expire.
create table public.rules (
    user_id uuid primary key default auth.uid() references auth.users (id) on delete cascade,
    work_minutes_per_day int not null default 0 check (work_minutes_per_day >= 0),
    work_minutes_per_week int not null default 0 check (work_minutes_per_week >= 0),
    work_days int[] not null default '{1,2,3,4,5}', -- ISO 1 (Mon) .. 7 (Sun)
    productive_minutes_per_day int not null default 0 check (productive_minutes_per_day >= 0),
    weekly_reset boolean not null default false, -- points expire each Monday 00:00
    updated_at timestamptz not null default now()
);

create trigger rules_touch before update on public.rules for each row execute function public.touch_updated_at();

alter table public.rules enable row level security;
create policy "own rows" on public.rules for all using (user_id = auth.uid()) with check (user_id = auth.uid());
grant select, insert, update on public.rules to authenticated;

alter publication supabase_realtime add table public.rules;
