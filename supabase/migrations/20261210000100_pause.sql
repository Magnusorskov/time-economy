-- Pausing an activity: one session remembers its paused time, so no points are lost.
--  * paused_ms: paused time from earlier pauses that have been resumed
--  * paused_at: when the current pause began; null while not paused
alter table public.sessions add column if not exists paused_ms bigint not null default 0;
alter table public.sessions add column if not exists paused_at timestamptz;

-- Pause states only move forward (paused time only grows, and a pause follows the resume before
-- it), so the later state wins; between two open pauses the earlier one wins. Matches
-- Session.withPauseOf in android/core and the Mac.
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
    if (old.paused_ms, old.paused_at is not null) > (new.paused_ms, new.paused_at is not null) then
        new.paused_ms := old.paused_ms;
        new.paused_at := old.paused_at;
    elsif old.paused_ms = new.paused_ms and old.paused_at < new.paused_at then
        new.paused_at := old.paused_at;
    end if;
    new.updated_at := now();
    return new;
end;
$$;
