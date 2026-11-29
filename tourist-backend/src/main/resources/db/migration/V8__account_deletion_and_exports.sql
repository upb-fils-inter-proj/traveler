-- US-10: account deletion requests and the retry state of the data export job.

-- Set by DELETE /me, together with status 'deactivated'. The daily erasure job deletes the
-- account (and every row that references it, through the cascades) once this time is older than
-- the grace period (traveler.account.deletion-grace-period, 7 days by default, less than 30).
alter table app_users add column deletion_requested_at timestamptz;

create index app_users_deletion_requested_idx
    on app_users (deletion_requested_at)
    where deletion_requested_at is not null;

-- The export job tries a failed export up to 3 times; a running export that was not finished
-- (the instance died) is queued again after 10 minutes.
alter table data_exports
    add column attempts   smallint not null default 0,
    add column started_at timestamptz;
