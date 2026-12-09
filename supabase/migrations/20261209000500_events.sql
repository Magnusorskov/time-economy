-- Event log for stats (append-only). Sessions already record earning, spending and buying;
-- this adds what only the devices see: blocks hit, app usage, lock-screen actions, emergency
-- unlocks and strict mode, rule edits. Types and detail fields: android/.../data/EventLog.kt.

create table public.events (
    id uuid primary key, -- generated on the device
    user_id uuid not null default auth.uid() references auth.users (id) on delete cascade,
    at timestamptz not null,
    type text not null,
    subject text, -- reward id, package name, website host, ...
    detail jsonb not null default '{}'::jsonb,
    device text,
    created_at timestamptz not null default now()
);

create index events_user_at on public.events (user_id, at);
create index events_user_type_at on public.events (user_id, type, at);

alter table public.events enable row level security;
create policy "own rows" on public.events for all using (user_id = auth.uid()) with check (user_id = auth.uid());
