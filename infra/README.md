# infra

Infrastructure for the test environment at Alacrity Education NGO: Docker
Compose files and deployment configuration for both backends, the two
PostgreSQL + PostGIS servers, Redis, MinIO and authentik.

## Test environment

[`test/`](test) holds the Compose file of the test environment. How it is
deployed and rolled back is in [`test/DEPLOY.md`](test/DEPLOY.md). The host pulls
`main` itself with a timer, so no CI runner is needed.

```bash
cd infra/test
cp .env.example .env      # fill in the passwords and the Google client (TRAVELER_GOOGLE_CLIENT_ID / _SECRET)
docker compose up -d --build
docker compose ps
```

| Service | What it is |
| --- | --- |
| `tourist-db`, `admin-db` | Two separate PostgreSQL 16 + PostGIS servers, one per backend |
| `redis` | Cache of the tourist backend, with the last copy of attractions and rewards for admin outages. Kept on a volume (append-only file) |
| `tourist-backend`, `admin-backend` | The two backends, built from this repository |
| `tourist-gateway`, `admin-gateway` | One public Nginx gateway per backend: HTTPS, rate limiting, load balancing. The admin gateway also serves the admin web app |
| `authentik-server`, `authentik-worker` | authentik 2026.8.5, the identity provider (OIDC) of both applications |
| `authentik-db` | authentik's own PostgreSQL 16 server |
| `object-storage` | RustFS 1.0.6 (S3 API) for attraction photos, reachable only from the two backends (admin writes, tourist reads) |

The data networks and the network between the backends are internal: the
databases and Redis can only be reached from their own backend (authentik's
database only from authentik), and the backends can only reach each other over
the `backends` network. Object storage is on `admin-data` (for the admin
backend) and on the internal `files` network, which only it and the tourist
backend join, so the tourist backend never reaches the admin database.

Each backend runs its Flyway migrations when it starts.

### Edge proxy, gateways and certificates

Only the edge proxy publishes a port: `EDGE_HTTPS_PORT` (443), HTTPS only. It
sends each host name to its service: `TOURIST_SERVER_NAME` to the tourist
gateway, `ADMIN_SERVER_NAME` to the admin gateway and `AUTHENTIK_SERVER_NAME` to
authentik (plain HTTP inside, with the WebSocket and forwarded headers authentik
needs). Any other host name goes to the tourist gateway. A tunnel or a load
balancer therefore sends every host name to the same address, see
[`test/DEPLOY.md`](test/DEPLOY.md). The edge proxy is on its own `ingress`
network with the two gateways and the authentik server, so it cannot reach the
backends directly.

The gateways rate-limit each client (the edge proxy passes the client address
on) and block `/internal/` and `/actuator/`, so the calls between the backends
and the health endpoints are never public.

The edge proxy and each gateway read `fullchain.pem` and `privkey.pem` from
their own folder: `test/certs/edge`, `test/certs/tourist` and
`test/certs/admin`. The certificates are never committed. For a first run,
create throwaway ones:

```bash
cd infra/test
for gateway in edge tourist admin; do
  mkdir -p certs/$gateway
  openssl req -x509 -newkey rsa:2048 -nodes -days 30 -subj "/CN=localhost" \
    -keyout certs/$gateway/privkey.pem -out certs/$gateway/fullchain.pem
done
```

To balance the load over more instances of a backend, add a `server` line to the
`upstream` block of its template in `test/nginx/templates`.
