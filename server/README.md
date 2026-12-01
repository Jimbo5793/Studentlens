# StudentLens server

Central storage for StudentLens: teacher accounts, groups, enrolled people and their
face templates. Phones download the groups they need and recognise faces on the phone
itself, so lectures work without a connection. The server never sees a camera image –
only the 128-number templates the phone's face model produces.

ASP.NET Core 10, PostgreSQL 16, Docker Compose.

## Run it

```sh
cd server
cp .env.example .env        # then fill in the values (openssl rand -base64 32)
docker compose up -d --build
curl http://localhost:8080/health
```

The database and the API are only reachable from this computer. On first start the
database tables are created and an admin account is made from `ADMIN_USERNAME` /
`ADMIN_PASSWORD`.

### Reaching it from the phone

- **Over the internet (ngrok)**: put `NGROK_AUTHTOKEN` and `NGROK_DOMAIN` (the free fixed
  domain from dashboard.ngrok.com → Domains) in `.env`, then
  `docker compose --profile ngrok up -d --build`. The API is then at
  `https://<NGROK_DOMAIN>` from anywhere, over HTTPS, as long as this computer is on.
- **Cloudflare quick tunnel** (no account): `docker compose --profile tunnel up -d`; the
  address is printed in `docker compose logs tunnel` and changes on every restart. Some
  VPNs block Cloudflare tunnels.
- **Over the USB cable**: `adb reverse tcp:8080 tcp:8080`, then the phone uses
  `http://127.0.0.1:8080`.

## Teacher accounts

There is no sign-up. The admin creates accounts:

```sh
TOKEN=$(curl -s localhost:8080/auth/login -H 'Content-Type: application/json' \
  -d '{"username":"admin","password":"<ADMIN_PASSWORD>"}' | sed 's/.*"token":"\([^"]*\)".*/\1/')

curl localhost:8080/teachers -H "Authorization: Bearer $TOKEN" -H 'Content-Type: application/json' \
  -d '{"username":"denis","displayName":"Denis","password":"<at least 10 characters>","isAdmin":false}'
```

## API

All endpoints except `/health` and `/auth/login` need `Authorization: Bearer <token>`.

| Method and path | What it does |
|---|---|
| `POST /auth/login` | Username + password → token (valid 30 days). At most 10 attempts per minute per address. |
| `GET /auth/me` | The logged-in teacher |
| `POST /auth/logout` | Cancels the token immediately |
| `GET /teachers`, `POST /teachers` | List / create teacher accounts (admins only) |
| `GET /groups` | Every group with its number of people and when it last changed |
| `GET /students?group=9725003&group=9723005-1` | Download the people of some groups, with their templates |
| `GET /students?all=true` | Download everyone |
| `POST /students` | Enrol a person (the group is created if it is new) |
| `DELETE /students/{id}` | Remove a person (the teacher who enrolled them, or an admin) |

Rules checked on enrolment (the app checks the same ones):
- group: 1–32 letters, digits, hyphens and brackets, e.g. `9723005-1`, `9723005(a)`
- students have a year from 1 to 5; staff have no year
- no two people with the same name in one group
- 1–20 templates of 128 numbers, normalised, with the name of the model that made them;
  templates the app learns while recognising stay on that phone

Every download is recorded in `download_log` (who, which groups, how many people, when),
because face templates are sensitive personal data.

## Security in this prototype

- Passwords are stored as salted hashes (ASP.NET Core Identity's PBKDF2 hasher).
- Tokens are signed (HMAC-SHA256) and also recorded in the database, so logging out
  cancels them at once.
- Login attempts are rate-limited per visitor (the address the tunnel passes on).
- Database and API listen only on this computer; outside access is through HTTPS
  (ngrok or Cloudflare tunnel) or the USB cable.

Left for a production deployment: university single sign-on instead of passwords,
role-based limits on who may download which groups, encryption of templates at rest,
consent records and retention periods, and a formal data protection impact assessment.

## Tests

```sh
cd server
dotnet test
```

Starts a real PostgreSQL in Docker and runs the API against it: logins, tokens, admin
rights, enrolment rules, downloads and deletes. Needs Docker and the .NET 10 SDK.
