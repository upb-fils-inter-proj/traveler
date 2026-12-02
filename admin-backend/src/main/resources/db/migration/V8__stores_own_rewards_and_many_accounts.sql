-- US-15: a store has several staff accounts, and only a store creates rewards for itself.

-- 1. Staff accounts belong to a store. The two partner roles are partner (scans vouchers and sees
-- the statistics) and partner_admin (also manages the rewards of the store).
alter table staff_users drop constraint staff_users_role_check;
alter table staff_users
    add constraint staff_users_role_check
        check (role in ('partner', 'partner_admin', 'city_admin', 'traveler_admin'));

alter table staff_users add column partner_id uuid references partners (id);
create index staff_users_partner_id_idx on staff_users (partner_id);

-- The one account of every store (partners.staff_user_id) now points at its store.
update staff_users u
set partner_id = p.id
from partners p
where p.staff_user_id = u.id;

-- Only the partner roles have a store. (A partner account that never got a store keeps working
-- without one: it is answered with NO_STORE until Traveler Administration gives it a store.)
alter table staff_users
    add constraint staff_users_partner_roles_check
        check (partner_id is null or role in ('partner', 'partner_admin'));

alter table partners drop column staff_user_id;

-- 2. Every reward belongs to exactly one store.
alter table rewards add column partner_id uuid references partners (id);

-- 2a. The owner is the oldest store (an active one first) among the active locations.
update rewards r
set partner_id = pick.partner_id
from (select distinct on (a.reward_id) a.reward_id, a.partner_id
      from reward_assignments a
               join partners p on p.id = a.partner_id
      where a.status = 'active'
      order by a.reward_id, (p.status = 'active') desc, p.created_at, p.id) pick
where pick.reward_id = r.id;

-- 2b. A reward whose locations were all removed goes to the oldest of those stores, deactivated:
-- it was not offered anywhere.
update rewards r
set partner_id = pick.partner_id
from (select distinct on (a.reward_id) a.reward_id, a.partner_id
      from reward_assignments a
               join partners p on p.id = a.partner_id
      order by a.reward_id, p.created_at, p.id) pick
where pick.reward_id = r.id
  and r.partner_id is null;

-- 2c. A reward that no store ever offered goes to the oldest store, deactivated, with a removal
-- in the history so that it is explained. Without any store there is nobody to own it.
do
$$
begin
    if exists (select 1 from rewards where partner_id is null)
        and not exists (select 1 from partners) then
        raise exception 'Rewards exist but there is no partner store to own them';
    end if;
end
$$;

with oldest as (select id from partners order by created_at, id limit 1),
     orphans as (update rewards r
         set partner_id = (select id from oldest)
         where r.partner_id is null
         returning r.id, r.partner_id)
insert
into reward_assignments (reward_id, partner_id, status, removal_reason, removed_at)
select id,
       partner_id,
       'removed',
       'Deactivated automatically: no store offered this reward when stores took over their rewards.',
       now()
from orphans;

alter table rewards alter column partner_id set not null;
create index rewards_partner_id_idx on rewards (partner_id);

-- 2d. Any other active location is removed, with a reason in the removal history. Issued
-- vouchers are not touched: they live in the tourist database.
update reward_assignments a
set status         = 'removed',
    removal_reason = 'Removed automatically: each reward now belongs to one store only.',
    removed_at     = now(),
    removed_by     = null
from rewards r
where r.id = a.reward_id
  and a.status = 'active'
  and a.partner_id <> r.partner_id;

-- 2e. A reward that is not offered at its own store any more is deactivated.
update rewards r
set active = false
where r.active
  and not exists (select 1
                  from reward_assignments a
                  where a.reward_id = r.id
                    and a.partner_id = r.partner_id
                    and a.status = 'active');

-- A reward is offered at most at one store.
create unique index reward_assignments_one_active_per_reward
    on reward_assignments (reward_id)
    where status = 'active';

-- 3. The tourist backend must see what the steps above changed (locations that went away,
-- rewards that were deactivated): every reward takes a new version, once.
update rewards
set version    = nextval('reward_version_seq'),
    updated_at = now();
