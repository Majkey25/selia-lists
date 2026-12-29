import {
  cp,
  mkdir,
  readFile,
  readdir,
  writeFile,
  mkdtemp,
  rename,
  rm,
} from "node:fs/promises";
import { createHash } from "node:crypto";
import { join, dirname, relative } from "node:path";
import { fileURLToPath } from "node:url";
const root = dirname(fileURLToPath(import.meta.url)),
  lib = join(root, "node_modules/pdfjs-dist"),
  out = await mkdtemp(join(root, ".build-"));
try {
  for (const f of [
    "index.html",
    "app.mjs",
    "photos.mjs",
    "pages.mjs",
    "legacy.mjs",
    "core.mjs",
    "style.css",
    "manifest.webmanifest",
    "icon.svg",
    "icon-192.png",
    "icon-512.png",
  ])
    await cp(join(root, f), join(out, f));
  await mkdir(join(out, "vendor"));
  await cp(join(lib, "legacy/build/pdf.min.mjs"), join(out, "vendor/pdf.mjs"));
  await cp(
    join(lib, "legacy/build/pdf.worker.min.mjs"),
    join(out, "vendor/pdf.worker.mjs"),
  );
  for (const dir of ["cmaps", "standard_fonts", "iccs", "wasm"])
    await cp(join(lib, dir), join(out, "vendor", dir), { recursive: true });
  await cp(join(lib, "LICENSE"), join(out, "vendor/LICENSE"));
  await cp(join(root, "../LICENSE"), join(out, "LICENSE.txt"));
  async function walk(dir) {
    let list = [];
    for (const e of (await readdir(dir, { withFileTypes: true })).sort(
      (a, b) => (a.name < b.name ? -1 : a.name > b.name ? 1 : 0),
    )) {
      const p = join(dir, e.name);
      if (e.isDirectory()) list.push(...(await walk(p)));
      else list.push(relative(out, p).split("\\").join("/"));
    }
    return list;
  }
  const files = await walk(out),
    hash = createHash("sha256");
  for (const f of files) {
    hash.update(f);
    hash.update(await readFile(join(out, f)));
  }
  const sw = await readFile(join(root, "sw-template.js"), "utf8");
  hash.update(sw);
  await writeFile(
    join(out, "sw.js"),
    sw
      .replace("__HASH__", hash.digest("hex").slice(0, 20))
      .replace("/*__FILES__*/[]", JSON.stringify(files)),
  );
  // Never touch another project's output; only replace this app's generated dist/.
  await rm(join(root, "dist"), { recursive: true, force: true });
  await rename(out, join(root, "dist"));
  console.log("Compiled " + files.length + " local assets.");
} catch (e) {
  await rm(out, { recursive: true, force: true });
  throw e;
}
