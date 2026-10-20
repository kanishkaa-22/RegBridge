import { execFileSync, spawn, type ChildProcess } from "node:child_process";
import { randomBytes } from "node:crypto";
import { cpSync, existsSync, rmSync } from "node:fs";
import { dirname, resolve, sep } from "node:path";
import { fileURLToPath } from "node:url";
import { E2E_PORT } from "../playwright.config";

/**
 * A throwaway world for the smoke test, set up like the backend's own database tests (PostgresTestContainer):
 * postgres:18 in Docker; Flyway migrates as the container's superuser (the owner); the app connects as the runtime
 * role regbridge_app; docs/db/runtime-role.sql grants its rights after the migrations; then the synthetic seed.
 * The real backend (with the built UI) runs against it on its own port, from a copy of core/ in
 * test-results/e2e-backend/ with its own target/: a development backend running from core/target is never touched
 * (spring-boot:run would recompile into it, and it serves its UI files from there). Passwords are random and live
 * only here.
 * Returns the teardown, which stops the backend and removes the container.
 */
const root = resolve(dirname(fileURLToPath(import.meta.url)), "..", "..");
const core = resolve(root, "core");
const backendCopy = resolve(root, "ui", "test-results", "e2e-backend");
const container = `regbridge-e2e-${Date.now()}`;
const ownerPassword = randomBytes(16).toString("hex");
const appPassword = randomBytes(16).toString("hex");
const DATABASE = "regbridge_e2e";

function docker(...args: string[]): string {
  return execFileSync("docker", args, { encoding: "utf-8", stdio: ["ignore", "pipe", "pipe"] }).trim();
}

function psql(...args: string[]): void {
  docker("exec", container, "psql", "-v", "ON_ERROR_STOP=1", "-q", "-U", "postgres", "-d", DATABASE, ...args);
}

const sleep = (ms: number) => new Promise((done) => setTimeout(done, ms));

async function waitFor(what: string, seconds: number, ready: () => Promise<boolean> | boolean): Promise<void> {
  for (let waited = 0; waited < seconds; waited++) {
    if (await ready()) {
      return;
    }
    await sleep(1000);
  }
  throw new Error(`${what} not ready after ${seconds} s`);
}

function stop(backend: ChildProcess | null): void {
  if (backend?.pid) {
    try {
      // mvnw starts a JVM below it: end the whole tree
      if (process.platform === "win32") {
        execFileSync("taskkill", ["/pid", String(backend.pid), "/T", "/F"], { stdio: "ignore" });
      } else {
        process.kill(-backend.pid);
      }
    } catch {
      // already gone
    }
  }
  try {
    docker("rm", "-f", container);
  } catch {
    // already gone
  }
}

export default async function globalSetup() {
  if (!existsSync(resolve(core, "src", "main", "resources", "static", "index.html"))) {
    throw new Error("The UI is not built into the backend: run npm run build:backend first.");
  }
  let backend: ChildProcess | null = null;
  try {
    docker("run", "-d", "--rm", "--name", container, "-e", `POSTGRES_PASSWORD=${ownerPassword}`,
      "-e", `POSTGRES_DB=${DATABASE}`, "-p", "127.0.0.1::5432", "postgres:18");
    const hostPort = docker("port", container, "5432/tcp").split("\n")[0]!.split(":").pop();
    // pg_isready can answer during initdb's temporary server: wait for a real query
    await waitFor("PostgreSQL", 60, () => {
      try {
        psql("-c", "select 1");
        return true;
      } catch {
        return false;
      }
    });
    docker("cp", resolve(root, "docs", "db", "runtime-role.sql"), `${container}:/runtime-role.sql`);
    docker("cp", resolve(root, "docs", "synthetic-data", "seed-data.sql"), `${container}:/seed-data.sql`);
    psql("-c", `CREATE ROLE regbridge_app LOGIN PASSWORD '${appPassword}'`);

    // the test JVM's rule too: the Windows default zone name Asia/Calcutta is refused by postgres:18
    rmSync(backendCopy, { recursive: true, force: true });
    const target = resolve(core, "target");
    cpSync(core, backendCopy, { recursive: true, filter: (source) => source !== target && !source.startsWith(target + sep) });
    const run = ["-q", "spring-boot:run", "-Dspring-boot.run.jvmArguments=-Duser.timezone=UTC"];
    const [command, args] = process.platform === "win32"
      ? ["cmd.exe", ["/d", "/c", resolve(backendCopy, "mvnw.cmd"), ...run]]
      : [resolve(backendCopy, "mvnw"), run];
    backend = spawn(command, args, {
      cwd: backendCopy,
      detached: process.platform !== "win32",
      stdio: ["ignore", "ignore", "inherit"],
      env: {
        ...process.env,
        DB_URL: `jdbc:postgresql://127.0.0.1:${hostPort}/${DATABASE}`,
        DB_USER: "regbridge_app",
        DB_PASSWORD: appPassword,
        FLYWAY_USER: "postgres",
        FLYWAY_PASSWORD: ownerPassword,
        SERVER_PORT: String(E2E_PORT),
      },
    });
    const started = backend;
    await waitFor("the backend", 240, async () => {
      if (started.exitCode !== null) {
        throw new Error(`the backend stopped (exit code ${started.exitCode})`);
      }
      try {
        return (await fetch(`http://localhost:${E2E_PORT}/api/auth/csrf`)).ok;
      } catch {
        return false;
      }
    });
    // Flyway has migrated: grant the runtime role, then load the synthetic seed
    psql("-v", "owner=postgres", "-f", "/runtime-role.sql");
    psql("-f", "/seed-data.sql");
  } catch (failure) {
    stop(backend);
    throw failure;
  }
  return async () => stop(backend);
}
