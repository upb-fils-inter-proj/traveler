-- US-12.1: one version sequence for all rewards. Every change that the tourist backend
-- can see (the reward, its status, its locations, the data of a store) takes the next value,
-- so the internal API can return everything changed since the version the caller last saw.
create sequence reward_version_seq;

-- Start after any version already stored.
select setval('reward_version_seq', coalesce((select max(version) from rewards), 0) + 1, false);

-- Used by the "changed since" query of the internal API.
create index rewards_version_idx on rewards (version);
