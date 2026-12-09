import { cpSync, mkdirSync, readdirSync } from "node:fs";
import { dirname, join } from "node:path";
import { fileURLToPath } from "node:url";

const root = join(dirname(fileURLToPath(import.meta.url)), "..");
const dist = join(root, "node_modules/onnxruntime-web/dist");
const target = join(root, "public/ort");

mkdirSync(target, { recursive: true });
for (const name of readdirSync(dist)) {
  if (name.endsWith(".wasm") || name.endsWith(".mjs")) {
    cpSync(join(dist, name), join(target, name));
  }
}
