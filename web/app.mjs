import * as pdfjs from "./vendor/pdf.mjs";
import { MAX_PDF, turn, move, pdfName } from "./core.mjs";
pdfjs.GlobalWorkerOptions.workerSrc = new URL(
  "./vendor/pdf.worker.mjs",
  import.meta.url,
).href;
const $ = (id) => document.getElementById(id);
let db,
  docs = [],
  sets = [],
  editing = null,
  queue = [],
  pos = 0,
  number = 1,
  loaded = null,
  activeId = null,
  rt = null,
  busy = false;
const msg = (s) => {
  $("message").textContent = s;
};
const elem = (tag, text, cl) => {
  const e = document.createElement(tag);
  if (text != null) e.textContent = text;
  if (cl) e.className = cl;
  return e;
};
const run =
  (fn) =>
  (...args) =>
    Promise.resolve()
      .then(() => fn(...args))
      .catch((e) => {
        console.warn(e.name);
        msg("Akci se nepodařilo dokončit. Zkontroluj soubor a volné místo.");
      });
function button(t, fn, cl, disabled = false) {
  const e = elem("button", t, cl);
  e.type = "button";
  e.disabled = disabled;
  e.onclick = run(fn);
  return e;
}
function openDB() {
  return new Promise((ok, no) => {
    const r = indexedDB.open("selialists-web-v1", 1);
    r.onupgradeneeded = () => {
      for (const n of ["scores", "sets", "files"])
        r.result.createObjectStore(n, { keyPath: "id" });
    };
    r.onsuccess = () => ok(r.result);
    r.onerror = () => no(r.error);
    r.onblocked = () => no(new Error("blocked"));
  });
}
function tx(names, mode, fn) {
  return new Promise((ok, no) => {
    const t = db.transaction(names, mode);
    let r;
    try {
      r = fn(t);
    } catch (e) {
      t.abort();
      return no(e);
    }
    t.oncomplete = () => ok(r?.result);
    t.onabort = () => no(t.error || new Error("abort"));
    t.onerror = () => no(t.error);
  });
}
const all = (n) => tx(n, "readonly", (t) => t.objectStore(n).getAll()),
  get = (n, id) => tx(n, "readonly", (t) => t.objectStore(n).get(id)),
  put = (n, item) => tx(n, "readwrite", (t) => t.objectStore(n).put(item));
function editRecord(store, id, change) {
  return tx(store, "readwrite", (t) => {
    const s = t.objectStore(store),
      r = s.get(id);
    r.onsuccess = () => {
      if (r.result) s.put(change(r.result));
    };
  });
}
function screen(id) {
  for (const k of ["home", "reader", "editor"]) $(k).hidden = k !== id;
  window.scrollTo(0, 0);
}
function tabs(isSet) {
  $("scores").hidden = isSet;
  $("sets").hidden = !isSet;
  $("scores-tab").setAttribute("aria-pressed", String(!isSet));
  $("sets-tab").setAttribute("aria-pressed", String(isSet));
}
function empty(m) {
  return elem("p", m, "empty");
}
function row(title, subtitle, actions) {
  const r = elem("div", null, "row"),
    left = elem("div"),
    b = elem("div", null, "actions");
  left.append(elem("strong", title), elem("small", subtitle));
  b.append(...actions);
  r.append(left, b);
  return r;
}
function renderLib() {
  const node = $("library"),
    q = $("filter").value.toLocaleLowerCase("cs");
  node.replaceChildren();
  let filtered = docs
    .filter((d) => d.name.toLocaleLowerCase("cs").includes(q))
    .sort((a, b) => a.name.localeCompare(b.name, "cs"));
  for (const d of filtered)
    node.append(
      row(d.name, d.pages + " str. · " + Math.ceil(d.size / 1024) + " kB", [
        button("Číst", () => openReader([d.id], false)),
        button("Smazat", () => removeDoc(d)),
      ]),
    );
  if (!filtered.length)
    node.append(
      empty(
        q
          ? "Žádné odpovídající noty."
          : "Zatím žádné noty. Přidej svoje první PDF.",
      ),
    );
}
function renderSets() {
  const list = $("set-list");
  list.replaceChildren();
  for (const s of sets)
    list.append(
      row(s.name, "Skladby: " + s.items.length, [
        button("Upravit", () => edit(s.id)),
        button(
          "Číst",
          () => openReader(s.items, true, s.id),
          "",
          !s.items.length,
        ),
        button("Smazat", async () => {
          if (
            confirm(
              "Smazat setlist „" + s.name + "“? Noty zůstanou v knihovně.",
            )
          ) {
            await tx("sets", "readwrite", (t) =>
              t.objectStore("sets").delete(s.id),
            );
            await refresh();
          }
        }),
      ]),
    );
  if (!sets.length)
    list.append(empty("Vytvoř setlist a přidej do něj skladby z knihovny."));
}
async function refresh() {
  [docs, sets] = await Promise.all([all("scores"), all("sets")]);
  renderLib();
  renderSets();
}
async function removeDoc(d) {
  if (!confirm("Smazat „" + d.name + "“ z knihovny i ze všech setlistů?"))
    return;
  await tx(["scores", "files", "sets"], "readwrite", (t) => {
    t.objectStore("scores").delete(d.id);
    t.objectStore("files").delete(d.id);
    const s = t.objectStore("sets"),
      r = s.openCursor();
    r.onsuccess = () => {
      const c = r.result;
      if (!c) return;
      const v = c.value;
      if (v.items.includes(d.id))
        c.update({ ...v, items: v.items.filter((x) => x !== d.id) });
      c.continue();
    };
  });
  await refresh();
}
function edit(id) {
  editing = id;
  const s = sets.find((x) => x.id === id);
  if (!s) {
    screen("home");
    tabs(true);
    return;
  }
  screen("editor");
  $("set-name").textContent = s.name;
  $("play").disabled = !s.items.length;
  const sel = $("score-choice");
  sel.replaceChildren(...docs.map((d) => new Option(d.name, d.id)));
  $("add-score").querySelector("button").disabled = !docs.length;
  const box = $("tracks");
  box.replaceChildren();
  s.items.forEach((v, i) => {
    const d = docs.find((x) => x.id === v);
    if (!d) return;
    box.append(
      row(i + 1 + ". " + d.name, d.pages + " str.", [
        button("↑", () => change(s.id, i, -1), "", !i),
        button("↓", () => change(s.id, i, 1), "", i === s.items.length - 1),
        button("Odebrat", () => change(s.id, i, 0)),
      ]),
    );
  });
  if (!s.items.length)
    box.append(empty("Setlist je prázdný. Vyber skladbu a přidej ji."));
}
async function change(id, i, d) {
  await editRecord("sets", id, (s) => ({
    ...s,
    items: d ? move(s.items, i, d) : s.items.filter((_, k) => k !== i),
  }));
  await refresh();
  edit(id);
}
const parse = async (bytes) => {
  const task = pdfjs.getDocument({
    data: bytes,
    maxImageSize: 16000000,
    canvasMaxAreaInBytes: 64000000,
    useSystemFonts: true,
    useWasm: true,
    iccUrl: new URL("./vendor/iccs/", import.meta.url).href,
    cMapUrl: new URL("./vendor/cmaps/", import.meta.url).href,
    cMapPacked: true,
    standardFontDataUrl: new URL("./vendor/standard_fonts/", import.meta.url).href,
    wasmUrl: new URL("./vendor/wasm/", import.meta.url).href,
  });
  try { return await task.promise; } catch (e) { await task.destroy(); throw e; }
};
async function addFiles(files) {
  let good = 0,
    bad = [];
  for (const f of files) {
    let pdf;
    try {
      if (!f.size || f.size > MAX_PDF) throw Error();
      pdf = await parse(new Uint8Array(await f.arrayBuffer()));
      const pages = pdf.numPages;
      if (pages < 1 || pages > 2000) throw Error();
      await pdf.getPage(1);
      const id = crypto.randomUUID();
      await tx(["scores", "files"], "readwrite", (t) => {
        t.objectStore("files").put({ id, blob: f });
        t.objectStore("scores").put({
          id,
          name: pdfName(f.name),
          filename: f.name,
          pages,
          size: f.size,
          last: 1,
        });
      });
      good++;
    } catch {
      bad.push(f.name);
    } finally {
      await pdf?.loadingTask.destroy();
    }
  }
  await refresh();
  msg(
    "Přidáno: " +
      good +
      (bad.length
        ? ". Nešlo načíst (neplatné, chráněné, příliš velké PDF nebo plné úložiště): " +
          bad.join(", ")
        : "."),
  );
}
$("import").onchange = run(async (e) => {
  const f = [...e.target.files];
  e.target.value = "";
  e.target.disabled = true;
  try {
    await addFiles(f);
  } finally {
    $("import").disabled = false;
  }
});
$("new-set").onsubmit = (e) => {
  e.preventDefault();
  run(async () => {
    const input = e.target.elements.name,
      name = input.value.trim();
    if (!name) return;
    const id = crypto.randomUUID();
    await put("sets", { id, name, items: [] });
    input.value = "";
    await refresh();
    edit(id);
  })();
};
$("add-score").onsubmit = (e) => {
  e.preventDefault();
  run(async () => {
    const id = $("score-choice").value;
    if (!docs.some((d) => d.id === id)) return;
    await editRecord("sets", editing, (s) => ({
      ...s,
      items: [...s.items, id],
    }));
    await refresh();
    edit(editing);
  })();
};
$("close-edit").onclick = () => {
  editing = null;
  screen("home");
  tabs(true);
};
$("filter").oninput = renderLib;
$("scores-tab").onclick = () => tabs(false);
$("sets-tab").onclick = () => tabs(true);
let backTo = null;
async function openReader(ids, fromSet, setId) {
  if (!ids.length || busy) return;
  queue = [...ids];
  pos = 0;
  number = fromSet ? 1 : docs.find((x) => x.id === queue[0])?.last || 1;
  backTo = fromSet ? setId : null;
  screen("reader");
  await paint();
}
$("play").onclick = run(() =>
  openReader(sets.find((s) => s.id === editing)?.items || [], true, editing),
);
function target(d) {
  return turn(queue, new Map(docs.map((x) => [x.id, x.pages])), pos, number, d);
}
function buttons() {
  for (const [id, d] of [
    ["prev", -1],
    ["next", 1],
  ])
    $(id).disabled = busy || !target(d);
  $("close-read").disabled = busy;
  $("export").disabled = busy || !activeId;
}
async function paint() {
  if (busy) return;
  busy = true;
  buttons();
  const id = queue[pos],
    d = docs.find((x) => x.id === id);
  const cv = $("page");
  cv.hidden = true;
  msg("");
  try {
    if (!d) throw Error();
    if (activeId !== id || !loaded) {
      await loaded?.loadingTask.destroy();
      loaded = null;
      activeId = null;
      const f = await get("files", id);
      loaded = await parse(new Uint8Array(await f.blob.arrayBuffer()));
      activeId = id;
    }
    number = Math.max(1, Math.min(number, loaded.numPages));
    const p = await loaded.getPage(number),
      v = p.getViewport({ scale: 1 }),
      width = Math.max(160, $("reader").clientWidth),
      scale = Math.min(
        (width / v.width) * (window.devicePixelRatio || 1),
        Math.sqrt(4e6 / (v.width * v.height)),
      ),
      vp = p.getViewport({ scale });
    cv.width = Math.max(1, Math.floor(vp.width));
    cv.height = Math.max(1, Math.floor(vp.height));
    cv.style.width = width + "px";
    cv.style.height = "auto";
    rt = p.render({
      canvasContext: cv.getContext("2d", { alpha: false }),
      canvas: cv,
      viewport: vp,
    });
    await rt.promise;
    p.cleanup();
    cv.hidden = false;
    $("song-name").textContent = d.name;
    $("counter").textContent =
      number +
      " / " +
      d.pages +
      (queue.length > 1 ? " · skladba " + (pos + 1) + "/" + queue.length : "");
    $("jump").value = number;
    $("jump").max = d.pages;
    $("notes").hidden = true;
    $("note").value = d.notes?.[number] || "";
    $("notebtn").textContent = d.notes?.[number]
      ? "Zobrazit poznámku"
      : "Poznámka ke stránce";
    d.last = number;
    await editRecord("scores", id, (s) => ({ ...s, last: number }));
  } catch {
    msg(
      "Stránku se nepodařilo zobrazit. Vrať se k notám nebo zkus původní PDF.",
    );
  } finally {
    busy = false;
    buttons();
  }
}
async function step(n) {
  if (busy) return;
  const next = target(n);
  if (next) {
    pos = next.index;
    number = next.page;
    await paint();
  }
}
$("prev").onclick = run(() => step(-1));
$("next").onclick = run(() => step(1));
$("close-read").onclick = run(async () => {
  if (busy) return;
  await loaded?.loadingTask.destroy();
  loaded = null;
  activeId = null;
  queue = [];
  $("page").width = 1;
  $("page").height = 1;
  if (backTo) {
    edit(backTo);
  } else {
    screen("home");
    tabs(false);
  }
  msg("");
});
$("export").onclick = run(async () => {
  if (!activeId) return;
  const f = await get("files", activeId),
    d = docs.find((x) => x.id === activeId),
    url = URL.createObjectURL(f.blob),
    a = elem("a");
  a.href = url;
  a.download = d.filename;
  document.body.append(a);
  a.click();
  a.remove();
  setTimeout(() => URL.revokeObjectURL(url), 60000);
});
document.addEventListener("keydown", (e) => {
  if (
    /^(INPUT|SELECT|TEXTAREA)$/.test(e.target.tagName) ||
    $("reader").hidden ||
    e.repeat ||
    e.altKey ||
    e.ctrlKey ||
    e.metaKey ||
    e.shiftKey
  )
    return;
  const n = ["ArrowRight", "ArrowDown", "PageDown"].includes(e.key)
    ? 1
    : ["ArrowLeft", "ArrowUp", "PageUp"].includes(e.key)
      ? -1
      : 0;
  if (n) {
    e.preventDefault();
    run(() => step(n))();
  }
});
$("go").onclick = run(async () => {
  if (busy) return;
  const n = Number($("jump").value);
  if (!Number.isInteger(n) || n < 1 || n > loaded?.numPages) {
    msg("Zadej číslo existující stránky.");
    return;
  }
  number = n;
  await paint();
});
$("notebtn").onclick = () => {
  if (!busy) {
    $("notes").hidden = !$("notes").hidden;
    if (!$("notes").hidden) $("note").focus();
  }
};
$("save-note").onclick = run(async () => {
  if (busy || !activeId) return;
  const id = activeId,
    p = number,
    value = $("note").value;
  await editRecord("scores", id, (s) => ({
    ...s,
    notes: { ...s.notes, [p]: value },
  }));
  const d = docs.find((x) => x.id === id);
  d.notes = { ...d.notes, [p]: value };
  $("notes").hidden = true;
  $("notebtn").textContent = value
    ? "Zobrazit poznámku"
    : "Poznámka ke stránce";
  msg("Poznámka uložena v tomto zařízení.");
});
let timer;
window.addEventListener("resize", () => {
  clearTimeout(timer);
  timer = setTimeout(() => {
    if (!$("reader").hidden && !busy) run(paint)();
  }, 260);
});
if ("serviceWorker" in navigator) {
  try {
    await navigator.serviceWorker.register("./sw.js");
    navigator.serviceWorker.ready.then(() => {
      $("status").textContent = "Připraveno offline";
    });
  } catch {
    $("status").textContent = "Offline režim nedostupný";
  }
}
try {
  db = await openDB();
  await refresh();
} catch {
  msg(
    "Prohlížeč nepovolil místní úložiště. Otevři aplikaci mimo anonymní režim.",
  );
  $("import").disabled = true;
}
