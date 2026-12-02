#!/usr/bin/env bash
# Seeds staff_users in the admin database from authentik accounts.
#
#   ./seed-staff.sh                        the four staff test users
#   ./seed-staff.sh <username> <role>      one real person (role: partner,
#                                          partner_admin, city_admin or
#                                          traveler_admin)
#
# Run it on the Docker host, in infra/test, after the admin backend has
# migrated its database and authentik has applied its blueprints. Safe to run
# again: rows are matched by email and updated.
#
# Needs AUTHENTIK_PUBLIC_URL (from the environment, else from .env): the issuer
# stored is "<AUTHENTIK_PUBLIC_URL>/application/o/traveler-admin/", which must
# equal the iss claim of the admin application's tokens.
# If your account needs sudo for Docker, or the stack uses another env file:
#   COMPOSE="sudo docker compose --env-file /opt/traveler/.env" ./seed-staff.sh
set -euo pipefail
cd "$(dirname "${BASH_SOURCE[0]}")"

read -ra DC <<< "${COMPOSE:-docker compose}"
ENV_FILE="${ENV_FILE:-.env}"

url="${AUTHENTIK_PUBLIC_URL:-}"
if [[ -z "$url" && -f "$ENV_FILE" ]]; then
  url="$(grep -E '^AUTHENTIK_PUBLIC_URL=' "$ENV_FILE" | tail -n1 | cut -d= -f2- || true)"
fi
url="${url%/}"
if [[ -z "$url" ]]; then
  echo "AUTHENTIK_PUBLIC_URL is not set (environment or $ENV_FILE)." >&2
  exit 1
fi
issuer="$url/application/o/traveler-admin/"

authentik_sql() { "${DC[@]}" exec -T authentik-db psql -U authentik -d authentik -X -At -v ON_ERROR_STOP=1 "$@"; }
admin_sql() { "${DC[@]}" exec -T admin-db psql -U admin -d admin -X -At -v ON_ERROR_STOP=1 "$@"; }

if ! admin_sql -c "select 1 from staff_users limit 0" >/dev/null 2>&1; then
  echo "admin-db has no staff_users table: start the admin backend so it runs its migrations first." >&2
  exit 1
fi

# seed <username> <role> [with-store]
seed() {
  local username="$1" role="$2" with_store="${3:-}"
  case "$role" in
    partner | partner_admin | city_admin | traveler_admin) ;;
    *) echo "Unknown role '$role' (use partner, partner_admin, city_admin or traveler_admin)." >&2; return 1 ;;
  esac

  local row
  row="$(echo "select uuid || '|' || email from authentik_core_user where username = :'u' and is_active" \
    | authentik_sql -v "u=$username" -f -)"
  if [[ -z "$row" ]]; then
    echo "No active authentik user '$username'." >&2
    return 1
  fi
  local uuid="${row%%|*}" email="${row#*|}"
  if [[ -z "$email" ]]; then
    echo "authentik user '$username' has no email; set one first." >&2
    return 1
  fi

  # The email is unique in staff_users. Matching on it keeps the row when
  # authentik is rebuilt and the user gets a new UUID.
  admin_sql -v "issuer=$issuer" -v "sub=$uuid" -v "email=$email" -v "role=$role" -v "store=$with_store" -f - <<'SQL' >/dev/null
insert into staff_users (oidc_issuer, oidc_subject, email, role, status)
values (:'issuer', :'sub', :'email', :'role', 'active')
on conflict (email) do update
  set oidc_issuer = excluded.oidc_issuer,
      oidc_subject = excluded.oidc_subject,
      role = excluded.role,
      status = 'active',
      -- Only the partner roles have a store.
      partner_id = case when excluded.role in ('partner', 'partner_admin')
                        then staff_users.partner_id end;

-- The test partner and the test partner admin are accounts of the same store.
-- It is created once, as a placeholder; real partner stores are created by
-- Traveler Administration in the admin web app.
insert into partners (store_name, address, location, contact_email)
select 'Test store', 'Bulevardul Carol I, Sinaia',
       st_setsrid(st_makepoint(25.5513, 45.3494), 4326)::geography, :'email'
where :'store' = 'store'
  and not exists (select 1 from partners where store_name = 'Test store');

update staff_users
set partner_id = (select id from partners where store_name = 'Test store'
                  order by created_at, id limit 1)
where email = :'email' and :'store' = 'store' and role in ('partner', 'partner_admin');
SQL
  echo "seeded $username ($email) as $role, subject $uuid"
}

if [[ $# -eq 0 ]]; then
  seed traveler-test-partner partner store
  seed traveler-test-partner-admin partner_admin store
  seed traveler-test-city-admin city_admin
  seed traveler-test-traveler-admin traveler_admin
elif [[ $# -eq 2 ]]; then
  seed "$1" "$2"
else
  echo "Usage: $0 [<authentik-username> <role>]" >&2
  exit 2
fi
