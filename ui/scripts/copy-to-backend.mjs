// Copies the built UI (dist/) into the backend's static resources, which Spring Boot serves from the same origin
// as the API (SpaWebConfig). The target folder is git-ignored and replaced completely, so no old files remain.
import { cpSync, existsSync, rmSync } from "node:fs";
import { dirname, resolve } from "node:path";
import { fileURLToPath } from "node:url";

const ui = resolve(dirname(fileURLToPath(import.meta.url)), "..");
const dist = resolve(ui, "dist");
const target = resolve(ui, "..", "core", "src", "main", "resources", "static");

if (!existsSync(resolve(dist, "index.html"))) {
  console.error("dist/index.html missing: run npm run build first");
  process.exit(1);
}
rmSync(target, { recursive: true, force: true });
cpSync(dist, target, { recursive: true });
console.log(`copied ${dist} -> ${target}`);
