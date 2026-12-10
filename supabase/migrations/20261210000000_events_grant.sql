-- The events table was created without table privileges, so every push from the apps failed with
-- "permission denied for table events". Same grants as the other synced tables; row-level
-- security still limits each user to their own rows. Upserts (merge-duplicates) need update too.
grant select, insert, update on public.events to authenticated;
