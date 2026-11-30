-- US-10: route counts and indexes for the statistics queries.
-- The statistics are summed from the daily tables (days use the Europe/Bucharest calendar day).

-- Routes generated and completed per day. Anonymous: no route id, no user.
create table stats_routes_daily (
    day       date primary key,
    generated integer not null default 0 check (generated >= 0),
    completed integer not null default 0 check (completed >= 0)
);

-- The statistics read a range of days for all attractions or rewards. The primary keys start
-- with the attraction or the reward, so these two indexes serve the range scans by day.
create index stats_attraction_daily_day_idx on stats_attraction_daily (day);
create index stats_reward_daily_day_idx on stats_reward_daily (day);
