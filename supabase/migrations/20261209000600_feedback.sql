-- From Magnus's first phone test:
--  * activities: a Productive switch (counts toward the daily productive minutes; work never does)
--  * activities and rewards: list order, icon and colour
--  * sessions: deleting a session (rule 18); a deletion is never undone by another device
alter table public.activities add column if not exists counts_productive boolean not null default true;

alter table public.activities add column if not exists position integer not null default 0;
alter table public.activities add column if not exists icon text;
alter table public.activities add column if not exists color bigint;

alter table public.rewards add column if not exists position integer not null default 0;
alter table public.rewards add column if not exists icon text;
alter table public.rewards add column if not exists color bigint;

alter table public.sessions add column if not exists deleted boolean not null default false;

create or replace function public.merge_session_end() returns trigger
language plpgsql as $$
begin
    new.end_at := case
        when old.end_at is null then new.end_at
        when new.end_at is null then old.end_at
        else least(old.end_at, new.end_at)
    end;
    new.start_at := old.start_at;
    new.kind := old.kind;
    new.target_id := old.target_id;
    new.deleted := old.deleted or new.deleted;
    new.updated_at := now();
    return new;
end;
$$;
