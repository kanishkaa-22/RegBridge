# Setting up the real environment

The same RegBridge runs twice: **synthetic** (regbridge_dev, demo data, port 8080) and **real** (regbridge, real IRDAI
and insurer documents, port 8081). Each has its own database, users, AI service key and AI models. You log in to each
separately; the badge at the top of every page (SYNTHETIC orange / REAL dark blue) comes from the database itself.

You run every step yourself: every password and key is typed only by you, at a prompt, never on a command line or
in a file in this repository. Commands are for PowerShell from the repository root unless a step says otherwise.
About an hour the first time.

## 0. Before you start

- PostgreSQL 18 running locally with `psql`, `pg_dump` and `pg_restore` on PATH; you know the `postgres` superuser's
  password and `regbridge_owner`'s and `regbridge_app`'s (the roles exist already: regbridge_dev uses them).
- JDK 25, Node 24, Docker Desktop (only for the restore check in step 8).
- Stop your development backend on 8080 before step 5 (`run-instance.ps1` refuses a busy port and stops nothing).
- One PostgreSQL cluster holds both databases, so `regbridge_owner` and `regbridge_app` (and their passwords) are the
  same for both environments; what keeps them apart is the database each instance connects to, the start-up check of
  its data kind, and separate users (CLAUDE.md, Open items).

## 1. The database, marked real

```powershell
psql -U postgres -l          # is there a database "regbridge"?
```

If not, create it (at the psql prompt: `psql -U postgres`):

```sql
CREATE DATABASE regbridge OWNER regbridge_owner ENCODING 'UTF8';
```

Mark it, once, as its owner would (at `psql -U postgres -d regbridge`):

```sql
ALTER DATABASE regbridge SET regbridge.data_kind = 'real';
```

Then the app's role and its rights:

```powershell
psql -U postgres -d regbridge -v owner=regbridge_owner -f docs/db/runtime-role.sql
```

Check: `psql -U regbridge_owner -d regbridge -c "SHOW regbridge.data_kind"` says `real` (a new session reads it).

## 2. Migrate (a separate step: the real instance never holds the owner's password)

From `core\`:

```powershell
.\mvnw.cmd -q compile exec:java "-Dexec.mainClass=com.regbridge.core.db.Migrate"
```

It asks for `regbridge_owner`'s password, shows the schema version and the pending migrations (V1 to V10 the first
time), and asks you to type `regbridge` to apply them. Then, from the repository root, the grants on the new tables:

```powershell
psql -U postgres -d regbridge -v owner=regbridge_owner -f docs/db/runtime-role.sql
```

Run it again whenever a new migration arrives (the real instance refuses to start until you have: SchemaGuard).

## 3. The first real admin

From `core\`:

```powershell
.\mvnw.cmd -q compile exec:java "-Dexec.mainClass=com.regbridge.core.security.HashPassword"
```

It asks for the password twice, checks the rules (12-64 characters, at most 72 bytes, not the demo password) and
prints only the BCrypt hash. Then at the psql prompt (`psql -U regbridge_owner -d regbridge`; not on the PowerShell
command line: the hash contains `$`):

```sql
INSERT INTO app_user (email, display_name, role, password_hash, must_change_password)
VALUES ('<your email>', '<your name>', 'admin', '<the hash>', true);
```

## 4. Start the real instance

```powershell
powershell -ExecutionPolicy Bypass -File docs\real-data\run-instance.ps1 -Environment real
```

It builds the current UI into the jar, asks for `regbridge_app`'s password (or takes `DB_PASSWORD`), and starts on
<http://real.localhost:8081> in UTC with Flyway off. It refuses to start if the database isn't marked real, isn't
fully migrated, or the time zone isn't UTC, and says which. Leave the window open (Ctrl+C stops it).

Open <http://real.localhost:8081>: the badge says **REAL**. Log in with your email and the password from step 3; it
asks for a new password at once, then for a new login. With only you as a reviewer, a **single operator** banner is
shown on every page: maker-checker stays on, so manual mappings and applicability decisions can't be confirmed until
a second reviewer exists.

## 5. Start the synthetic instance next to it

In a second window (your development backend on 8080 stopped):

```powershell
powershell -ExecutionPolicy Bypass -File docs\real-data\run-instance.ps1 -Environment synthetic
```

Open <http://synthetic.localhost:8080>: the badge says **SYNTHETIC**. Check:

- "Switch to the real environment" opens the real one and back; each asks for its own login, and logging out of one
  leaves the other logged in.
- The demo logins (e.g. `reviewer.a@regbridge.local`, `RegBridge-Demo-2026`) work on synthetic and fail on real.

## 6. Reviewer accounts (real)

In the real instance, **Administration > Users > Create user** for each confirmed reviewer (role reviewer). The
temporary password is shown once: pass it on yourself; the first login asks them for their own. The single-operator
banner disappears once a second active reviewer exists. A viewer account (read only) is optional.

## 7. The AI service's key (real)

1. In the real instance, **Administration > Service accounts > Create service account** (e.g. "RegBridge AI (real)"),
   then **Create key** (valid 180 days). The key is shown once: copy it.
2. In `ai-service\`: copy `.env.real.example` to `.env.real` (git-ignored) and paste the key after
   `REGBRIDGE_AI_API_KEY=`.
3. Try it:

   ```powershell
   cd ai-service
   $env:REGBRIDGE_AI_ENV_FILE = ".env.real"
   .venv\Scripts\regbridge-ai suggest --dry-run    # no real requirements yet: nothing to suggest
   ```

   With `REGBRIDGE_AI_BACKEND_URL` pointed at the synthetic instance by mistake, it refuses before reading anything
   (exit code 3). Models for real data go to `models\real`, never `models\synthetic`.

Rotate the key before it expires: create a new one, put it into `.env.real`, revoke the old one.

## 8. Backup, and prove it restores

```powershell
powershell -ExecutionPolicy Bypass -File docs\real-data\backup-real.ps1
```

It asks for `regbridge_owner`'s password (or takes `FLYWAY_PASSWORD`), refuses unless regbridge says `real`, and
writes `regbridge-<date_time>.dump` with its `.sha256` and `.counts` into `%USERPROFILE%\RegBridge-backups` (never
inside the repository). Take backups while nobody is working: the row counts are taken right after the dump.

Then prove the backup (Docker Desktop running):

```powershell
powershell -ExecutionPolicy Bypass -File docs\real-data\restore-check.ps1 -Dump "<the .dump file it printed>"
```

It restores into a throwaway PostgreSQL 18 container, compares the checksum, every table's row count, the data kind
(against the value in the dump) and the schema version, removes the container and prints **PASS** or **FAIL**. Do
this once now, and then after every import and at least weekly; keep a copy of the backup folder somewhere other than
this computer.

A dump taken on Windows names the Windows locale its database was created with (e.g. `English_India.1252`), which a
Linux PostgreSQL doesn't have, so `pg_restore --create` fails there. The check therefore creates the database itself
with a locale the container has, restores without `--create`, and then applies the dump's own `ALTER DATABASE ... SET`
lines (`regbridge.data_kind`); it prints a NOTE saying which locale replaced which. **A real restore onto Linux (or any
server that isn't Windows) needs the same approach**, not just the check:

1. Read the settings from the dump without connecting:
   `pg_restore --create --schema-only -f - <dump>` and keep the `ALTER DATABASE ... SET` lines.
2. Create the roles if missing (`regbridge_owner`, `regbridge_app`), then the database (`psql -U postgres`):
   `CREATE DATABASE regbridge OWNER regbridge_owner ENCODING 'UTF8' TEMPLATE template0 LOCALE '<a locale from locale -a, e.g. en_US.utf8>';`
3. Restore into it without `--create`: `pg_restore -U postgres --exit-on-error -d regbridge <dump>`.
4. Apply the `ALTER DATABASE ... SET` lines from step 1, run `docs/db/runtime-role.sql` (the app's rights; if it had
   to create `regbridge_app`, give that role its password with `\password regbridge_app`), and check
   `SHOW regbridge.data_kind` says what the dump said.

Sorting and case rules follow the new locale; the data itself is restored byte for byte. Restoring onto Windows with
the same locale available, `pg_restore --create` works as it is.

## At the end

- [ ] regbridge says `regbridge.data_kind = real` and is at the newest migration
- [ ] You can log in at <http://real.localhost:8081> (REAL badge) with your own password
- [ ] The synthetic instance runs beside it (SYNTHETIC badge), switch links work both ways, sessions stay separate
- [ ] Demo logins fail on real
- [ ] The real AI service key is in `ai-service\.env.real` only, and `regbridge-ai suggest --dry-run` runs against
      the real instance
- [ ] One backup has a PASS from the restore check

## Never

- Never load the synthetic seed into regbridge, and never point the demo reset script at it (it refuses anyway).
- Never commit `.env.real`, a backup, or a downloaded IRDAI or insurer document; only `docs/real-data/sources.md`
  (links and SHA-256 hashes) goes into Git.
- Never give the real instance `FLYWAY_PASSWORD` (run-instance.ps1 removes it); migrations are step 2.
