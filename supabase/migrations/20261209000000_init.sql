-- Time Economy sync schema.
-- Every row belongs to the signed-in user (row-level security). Clients keep a full local copy
-- and push/pull changes; balances are never stored, only derived from sessions + config.

create extension if not exists pgcrypto;

-- ---- config (last write wins by updated_at) ------------------------------------------------

create table public.activities (
    id uuid primary key,
    user_id uuid not null default auth.uid() references auth.users (id) on delete cascade,
    name text not null,
    activity_minutes int not null check (activity_minutes > 0),
    reward_minutes int not null check (reward_minutes > 0),
    archived boolean not null default false,
    updated_at timestamptz not null default now()
);

create table public.rewards (
    id uuid primary key,
    user_id uuid not null default auth.uid() references auth.users (id) on delete cascade,
    name text not null,
    packages text[] not null default '{}',
    domains text[] not null default '{}',
    hard_block boolean not null default true,
    archived boolean not null default false,
    updated_at timestamptz not null default now()
);

create table public.grants (
    id uuid primary key,
    user_id uuid not null default auth.uid() references auth.users (id) on delete cascade,
    name text not null,
    minutes_per_day int not null check (minutes_per_day > 0),
    reward_ids uuid[] not null default '{}',
    deleted boolean not null default false,
    updated_at timestamptz not null default now()
);

create table public.windows (
    id uuid primary key,
    user_id uuid not null default auth.uid() references auth.users (id) on delete cascade,
    type text not null check (type in ('BLACKOUT', 'FOCUS')),
    start_minute int not null check (start_minute between 0 and 1439),
    end_minute int not null check (end_minute between 0 and 1439),
    days int[] not null, -- ISO 1 (Mon) .. 7 (Sun): days the window starts on
    cap_minutes int not null default 0,
    deleted boolean not null default false,
    updated_at timestamptz not null default now()
);

-- ---- sessions -------------------------------------------------------------------------------

create table public.sessions (
    id uuid primary key, -- generated on the device that started the session
    user_id uuid not null default auth.uid() references auth.users (id) on delete cascade,
    kind text not null check (kind in ('ACTIVITY', 'REWARD')),
    target_id uuid not null,
    start_at timestamptz not null,
    end_at timestamptz,
    device text,
    updated_at timestamptz not null default now(),
    check (end_at is null or end_at >= start_at)
);

create index sessions_user_start on public.sessions (user_id, start_at);

-- A session pushed twice (or stopped on two devices) keeps the earliest stop, and a running
-- copy never reopens a stopped one. Matches Economy.normalize() in android/core.
create function public.merge_session_end() returns trigger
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
    new.updated_at := now();
    return new;
end;
$$;

create trigger sessions_merge before update on public.sessions
for each row execute function public.merge_session_end();

-- Single active session across devices: starting one closes any other open session.
create function public.close_other_sessions() returns trigger
language plpgsql as $$
begin
    if new.end_at is null then
        update public.sessions
           set end_at = greatest(start_at, new.start_at)
         where user_id = new.user_id and id <> new.id and end_at is null and start_at <= new.start_at;
    end if;
    return new;
end;
$$;

create trigger sessions_single_active after insert on public.sessions
for each row execute function public.close_other_sessions();

-- updated_at for config tables
create function public.touch_updated_at() returns trigger
language plpgsql as $$
begin
    new.updated_at := now();
    return new;
end;
$$;

create trigger activities_touch before update on public.activities for each row execute function public.touch_updated_at();
create trigger rewards_touch before update on public.rewards for each row execute function public.touch_updated_at();
create trigger grants_touch before update on public.grants for each row execute function public.touch_updated_at();
create trigger windows_touch before update on public.windows for each row execute function public.touch_updated_at();

-- ---- row-level security ------------------------------------------------------------------------

do $$
declare t text;
begin
    foreach t in array array['activities', 'rewards', 'grants', 'windows', 'sessions'] loop
        execute format('alter table public.%I enable row level security', t);
        execute format(
            'create policy "own rows" on public.%I for all using (user_id = auth.uid()) with check (user_id = auth.uid())', t
        );
    end loop;
end $$;

-- ---- realtime -----------------------------------------------------------------------------------

alter publication supabase_realtime add table public.activities, public.rewards, public.grants, public.windows, public.sessions;
