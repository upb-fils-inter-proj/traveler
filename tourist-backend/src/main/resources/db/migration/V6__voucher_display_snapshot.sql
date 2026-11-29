-- US-07: what the voucher list shows, copied when the voucher is issued. The reward and the
-- store live in the admin database and may be deactivated or removed later, but an issued
-- voucher stays valid and must still show what it is for (AC-50, AC-64).
alter table vouchers
    add column reward_title     text not null default '',
    add column partner_name     text not null default '',
    add column partner_address  text not null default '';

alter table vouchers
    alter column reward_title drop default,
    alter column partner_name drop default,
    alter column partner_address drop default;
