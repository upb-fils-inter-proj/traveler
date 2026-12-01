-- US-10: the sign-in identity of an erased tourist at authentik is deleted through the admin
-- backend. The app_users row goes first, so the OIDC subject is kept here, alone, until the
-- admin backend confirms the deletion; the erasure job retries the subjects that are left.
-- No foreign key: the account is already gone. The subject is the authentik user uuid and is
-- deleted from here as soon as authentik no longer has the user.
create table pending_identity_deletions (
    oidc_subject text        primary key,
    queued_at    timestamptz not null default now()
);
