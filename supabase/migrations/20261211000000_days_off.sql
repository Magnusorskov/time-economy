-- Days off (rule 22): a DAY_OFF session from local midnight of the first day to local midnight
-- after the last day; target_id says why ('sick' or 'holiday'). No work is needed on those days.
-- Taken on the phone behind the emergency password, deleted (deleted = true) to cancel.
alter table public.sessions drop constraint if exists sessions_kind_check;
alter table public.sessions add constraint sessions_kind_check check (kind in ('ACTIVITY', 'REWARD', 'PURCHASE', 'BREAK', 'DAY_OFF'));
