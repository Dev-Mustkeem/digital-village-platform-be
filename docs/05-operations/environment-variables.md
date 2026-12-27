# Environment Variables

| Variable | Required | Purpose | Secret |
|---|---:|---|---:|
| `DATABASE_URL` | No | Overrides the JDBC URL in `application.yml` | Depends on URL contents |
| `DATABASE_USERNAME` | No | Overrides the database role in `application.yml` | No |
| `DATABASE_PASSWORD` | No | Overrides the database password in `application.yml` | Yes |

Inject values through the process environment or an approved local secret store. Production secrets must come from the deployment platform's secret manager.
