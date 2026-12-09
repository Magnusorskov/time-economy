-- Work breaks started with a button (rule 20): a BREAK session from start to end, and the break
-- length in the rules.
alter table public.sessions drop constraint if exists sessions_kind_check;
alter table public.sessions add constraint sessions_kind_check check (kind in ('ACTIVITY', 'REWARD', 'PURCHASE', 'BREAK'));
alter table public.rules add column if not exists break_minutes integer not null default 30;
