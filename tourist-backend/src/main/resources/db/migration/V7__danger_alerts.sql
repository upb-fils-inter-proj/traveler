-- US-09: one row per attraction that was flagged as dangerous, written by the danger flow
-- (internal API call or catalogue reconciliation). The alert check of the app reads it, so it
-- needs neither the admin backend nor the catalogue. A row is kept after the flag is cleared
-- (cleared_at set) so the history of the state is not lost; flagging again reuses the row.
-- attraction_id is the ID in the admin database (no foreign key). The names and the location are
-- copied when the flag is applied, like the stops of a route.
create table danger_alerts (
    attraction_id   uuid primary key,
    name_ro         text not null,
    name_en         text not null,
    lat             double precision not null,
    lon             double precision not null,
    danger_message  text not null,
    danger_radius_m integer not null check (danger_radius_m > 0),
    -- When the flag was set, or its message or radius last changed. The app polls with this.
    flagged_at      timestamptz not null,
    cleared_at      timestamptz
);

create index danger_alerts_active_flagged_idx on danger_alerts (flagged_at)
    where cleared_at is null;

-- When the route was made, by the application clock. The alert check shows an app that sends no
-- "since" only the alerts flagged after this, never a warning from before the route. Routes that
-- exist when this migration runs get the time of the migration.
alter table routes add column created_at timestamptz not null default now();
