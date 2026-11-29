-- US-05: a route also pins where its stops are and its estimated time (FR-18), so the app can
-- draw an active route exactly as it was generated, even when an attraction is edited or removed.
-- Nullable: rows written before this migration have neither.
alter table routes add column total_minutes smallint;
alter table route_stops add column lat double precision;
alter table route_stops add column lon double precision;
