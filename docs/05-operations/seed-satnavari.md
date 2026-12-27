# Satnavari Development Seed

Apply V3 through Flyway, then execute [the seed SQL](../../scripts/dev/seed-satnavari.sql) against the development PostgreSQL database. The seed is separate from startup migrations so each environment can choose its initial geography.

| Level | Name | Contact email |
|---|---|---|
| State | Maharashtra | `state.admin@gmail.com` |
| District | Nagpur | `district.admin@gmail.com` |
| Taluka | Nagpur | `taluka.admin@gmail.com` |
| Village | Satnavari | `vllage.admin@gmail.com` |

The seed runs atomically. It reuses active matches under the expected parent, fills missing contacts, and fails on conflicting contacts or geography mappings. Reruns preserve identifiers.

After securely configuring PostgreSQL client access to the development database, run:

```bash
psql -v ON_ERROR_STOP=1 -f scripts/dev/seed-satnavari.sql
```

Contact addresses confer no roles or permissions and are excluded from the existing Village read response. Admin accounts require separate provisioning with individual credentials.

Verification on remote development PostgreSQL applied V3, passed all 13 automated tests, and executed the seed twice in one transaction. The verification query found exactly one active matching hierarchy with all four contacts before commit.
