# api

`internal-api.yaml` is the OpenAPI contract of the calls from
[`tourist-backend/`](../tourist-backend) to [`admin-backend/`](../admin-backend).
It is internal only and is not exposed to the apps.

Both backends build from this one file:

- `admin-backend` is the provider. The server interface is generated from the
  contract and implemented by a controller.
- `tourist-backend` is the consumer. Its client is generated from the contract.

`tourist-internal-api.yaml` is the contract of the calls the other way, from
`admin-backend` to `tourist-backend`: danger flags (US-09), voucher redemption
(US-08), the tourist account list with deactivate and reactivate (US-10) and a
status call. `tourist-backend` is the provider: it generates server interfaces
with a default answer of 501 for every operation, and a story implements its
operations in the controller of the interface. `admin-backend` is the consumer: it
generates a client. Every error is a `Problem` with a `code`.

Both files are internal. Every call needs a service token of authentik
(`infra/test/DEPLOY.md`, "Service clients").

## Contract tests

Each backend has tests tagged `contract` that check its side against the file:
the provider validates its answers, the consumer validates the answers it is
tested with. Run them from a backend folder:

```bash
mvn test -Dgroups=contract
```

Changing an operation means changing the YAML of its direction; both backends are
regenerated and both contract tests must stay green.
