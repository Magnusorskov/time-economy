-- Days off (rule 22): a DAY_OFF session from local midnight of the first day to local midnight
-- after the last day; target_id says why (fixed UUIDs: sick f6f48160-0285-386a-a7d7-c3fba5422e6b,
-- holiday a1a82b20-ba24-3955-a18c-97f83febeda3). No work is needed on those days.
-- Taken on the phone behind the emergency password, deleted (deleted = true) to cancel.
alter table public.sessions drop constraint if exists sessions_kind_check;
alter table public.sessions add constraint sessions_kind_check check (kind in ('ACTIVITY', 'REWARD', 'PURCHASE', 'BREAK', 'DAY_OFF'));
