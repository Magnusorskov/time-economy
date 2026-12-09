-- Prepaid rewards: PURCHASE rows buy N minutes of a reward with points (economy rule 15).
alter table public.sessions drop constraint if exists sessions_kind_check;
alter table public.sessions add constraint sessions_kind_check check (kind in ('ACTIVITY', 'REWARD', 'PURCHASE'));
alter table public.sessions add column if not exists minutes integer not null default 0;
