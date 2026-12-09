-- Signed-in users may read and write their own rows (row-level security still applies).
-- The anon role gets nothing.
grant select, insert, update on public.activities, public.rewards, public.grants, public.windows, public.sessions
    to authenticated;
