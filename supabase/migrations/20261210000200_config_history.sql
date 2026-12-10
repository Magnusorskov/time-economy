-- Settings history, shared by all devices.
--
-- Finished sessions are settled with the settings of their time (an activity's rate, a reward's
-- price, ...). Until now each device kept that history itself and stamped a change with the time
-- it arrived there, so a change made on the phone counted from an hour later on the Mac, and the
-- two showed different balances. Now every change to an activity, reward, grant, window or the
-- rules is stamped once, here, when the editing device pushes it, and all devices build the
-- history from these rows.
--
--  * kind:     the table the row comes from (activities, rewards, grants, windows, rules)
--  * item_id:  the row's id (the user id for rules)
--  * since_at: when the change took effect
--  * data:     the row as it was from then on, in the table's own columns
--  * updated_at: when this history row was written; the apps pull by it
--
-- The apps also upload their own older history once (rows are ignored if already there).

create table if not exists public.config_history (
    user_id uuid not null default auth.uid() references auth.users (id) on delete cascade,
    kind text not null check (kind in ('activities', 'rewards', 'grants', 'windows', 'rules')),
    item_id text not null,
    since_at timestamptz not null,
    data jsonb not null,
    updated_at timestamptz not null default clock_timestamp(),
    primary key (user_id, kind, item_id, since_at)
);

create index if not exists config_history_user_updated on public.config_history (user_id, updated_at);

alter table public.config_history enable row level security;
drop policy if exists "own rows" on public.config_history;
create policy "own rows" on public.config_history for all using (user_id = auth.uid()) with check (user_id = auth.uid());

-- Rows are only added (an upload of old history never changes what is there).
grant select, insert on public.config_history to authenticated;

-- Records a config row each time its content changes. Bookkeeping columns don't count.
create or replace function public.record_config_history() returns trigger
language plpgsql security definer set search_path = public as $$
declare
    new_data jsonb := to_jsonb(new) - 'updated_at' - 'user_id';
    item text := case when tg_table_name = 'rules' then new.user_id::text else (to_jsonb(new) ->> 'id') end;
begin
    if tg_op = 'UPDATE' and (to_jsonb(old) - 'updated_at' - 'user_id') = new_data then
        return new;
    end if;
    insert into public.config_history (user_id, kind, item_id, since_at, data)
    values (new.user_id, tg_table_name, item, clock_timestamp(), new_data)
    on conflict do nothing;
    return new;
end;
$$;

drop trigger if exists activities_history on public.activities;
drop trigger if exists rewards_history on public.rewards;
drop trigger if exists grants_history on public.grants;
drop trigger if exists windows_history on public.windows;
drop trigger if exists rules_history on public.rules;
create trigger activities_history after insert or update on public.activities for each row execute function public.record_config_history();
create trigger rewards_history after insert or update on public.rewards for each row execute function public.record_config_history();
create trigger grants_history after insert or update on public.grants for each row execute function public.record_config_history();
create trigger windows_history after insert or update on public.windows for each row execute function public.record_config_history();
create trigger rules_history after insert or update on public.rules for each row execute function public.record_config_history();

-- Changes from other devices arrive by Realtime like the other tables.
do $$
begin
    alter publication supabase_realtime add table public.config_history;
exception when duplicate_object or undefined_object then null;
end;
$$;
