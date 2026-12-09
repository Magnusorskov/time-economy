-- Work hours per weekday, optionally alternating A/B weeks (spec/economy-rules.md rule 12).
-- Arrays hold minutes Mon..Sun. The old per-day/per-week/work-days columns stay for older app versions.

alter table public.rules
    add column work_minutes int[] check (work_minutes is null or array_length(work_minutes, 1) = 7),
    add column work_minutes_b int[] check (work_minutes_b is null or array_length(work_minutes_b, 1) = 7),
    add column week_a_monday date; -- null = weeks don't alternate; else this Monday starts an A week

-- Carry existing rules over: the old daily hours on each old work day.
update public.rules
set work_minutes = array(
    select case when d = any (work_days) then work_minutes_per_day else 0 end
    from generate_series(1, 7) as d
    order by d
);
