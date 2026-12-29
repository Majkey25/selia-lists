import {
  MAX_PDF, MAX_LIBRARY, MAX_BACKUP, MAX_SCORES, MAX_SETS, MAX_TRACKS,
  canAddSet, canAddTrack, turn, move, pdfName, libraryBackup,
} from "./core.mjs";
import { createImagePDF, photosToPDF } from "./photos.mjs";
import { pageBuffer } from "./pages.mjs";
import { legacyLibrary, legacyParts, removeLegacy } from "./legacy.mjs";

const $ = (id) => document.getElementById(id);
const used = () => docs.reduce((sum, d) => sum + d.size, 0);
const buffer = pageBuffer();
const files = new Map();
let docs = [],
  sets = [],
  editing = null,
  queue = [],
  pos = 0,
  number = 1,
  loaded = null,
  activeId = null,
  counts = new Map(),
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
        if (e.message === "size") {
          msg("Knihovna se nevejde do zálohy. Limit je 48 MiB PDF a 80 MiB včetně poznámek. Ulož menší knihovnu.");
          return;
        }
        msg(e.message === "photo"
          ? "Fotky nejdou načíst. Vyber až 12 obrázků po nejvýše 20 MiB. Zkus menší JPEG nebo PNG."
          : "Akci se nepodařilo dokončit. Zkontroluj soubor a volné místo.");
      });
function button(t, fn, cl, disabled = false) {
  const e = elem("button", t, cl);
  e.type = "button";
  e.disabled = disabled;
  e.onclick = run(fn);
  return e;
}
let changed = false;
function dirty() {
  changed = true;
  $("backup").disabled = false;
}
window.addEventListener("beforeunload", (e) => {
  if (changed) {
    e.preventDefault();
    e.returnValue = true;
  }
});
function updateSet(id, items) {
  sets.find((s) => s.id === id).items = items;
  dirty();
  refresh();
  edit(id);
}
function screen(id) {
  for (const k of ["home", "reader", "editor"]) $(k).hidden = k !== id;
  $(id).prepend($("message"));
  msg("");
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
  $("count").textContent = "Moje noty · " + filtered.length;
  for (const d of filtered)
    node.append(
      row(d.name, d.pages + " str. · " + Math.ceil(d.size / 1024) + " kB", [
        button("Číst", () => openReader([d.id], false)),
        button("Přejmenovat", () => {
          const value = prompt("Název skladby", d.name)?.trim();
          if (!value || value === d.name) return;
          d.name = value.slice(0, 160);
          d.filename = d.name + ".pdf";
          dirty();
          renderLib();
        }),
        button("Smazat", () => removeDoc(d), "delete"),
      ]),
    );
  if (!filtered.length) {
    const hint = empty(q ? "Žádné odpovídající noty." : "Přidej noty z PDF nebo spoj až 12 fotek do jedné skladby.");
    if (!q) hint.append(button("Zkusit prázdný notový papír", blankScore, "link"));
    node.append(hint);
  }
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
            sets = sets.filter((x) => x.id !== s.id);
            dirty();
            refresh();
          }
        }),
      ]),
    );
  if (!sets.length)
    list.append(empty("Vytvoř setlist a přidej do něj skladby z knihovny."));
}
function refresh() {
  renderLib();
  renderSets();
}
function removeDoc(d) {
  if (!confirm("Smazat „" + d.name + "“ z knihovny i ze všech setlistů?")) return;
  docs = docs.filter((x) => x.id !== d.id);
  files.delete(d.id);
  for (const s of sets) s.items = s.items.filter((id) => id !== d.id);
  dirty();
  refresh();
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
function change(id, i, d) {
  const { items } = sets.find((s) => s.id === id);
  updateSet(id, d ? move(items, i, d) : items.filter((_, k) => k !== i));
}
const parse = async (bytes) => {
  const pdfjs = await import("./vendor/pdf.mjs");
  pdfjs.GlobalWorkerOptions.workerSrc = new URL(
    "./vendor/pdf.worker.mjs", import.meta.url,
  ).href;
  const task = pdfjs.getDocument({
    data: bytes,
    maxImageSize: 16000000,
    canvasMaxAreaInBytes: 64000000,
    useSystemFonts: true,
    useWasm: true,
    iccUrl: new URL("./vendor/iccs/", import.meta.url).href,
    cMapUrl: new URL("./vendor/cmaps/", import.meta.url).href,
    cMapPacked: true,
    standardFontDataUrl: new URL("./vendor/standard_fonts/", import.meta.url)
      .href,
    wasmUrl: new URL("./vendor/wasm/", import.meta.url).href,
  });
  try {
    return await task.promise;
  } catch (e) {
    await task.destroy();
    throw e;
  }
};
async function addFiles(sources) {
  if (sources.length + docs.length > MAX_SCORES || used() + sources.reduce((n, f) => n + f.size, 0) > MAX_LIBRARY)
    throw Error("size");
  let good = 0,
    bad = [];
  for (const f of sources) {
    let pdf;
    try {
      if (!f.size || f.size > MAX_PDF) throw Error();
      const bytes = await f.arrayBuffer();
      const blob = new Blob([bytes], { type: "application/pdf" });
      pdf = await parse(new Uint8Array(bytes));
      const pages = pdf.numPages;
      if (pages < 1 || pages > 2000) throw Error();
      await pdf.getPage(1);
      const id = crypto.randomUUID();
      files.set(id, blob);
      docs.push({ id, name: pdfName(f.name), filename: f.name, pages, size: f.size, last: 1 });
      dirty();
      good++;
    } catch {
      bad.push(f.name);
    } finally {
      await pdf?.loadingTask.destroy();
    }
  }
  msg(
    "Přidáno: " +
      good +
      (bad.length
        ? ". Nešlo načíst (neplatné, chráněné, příliš velké PDF nebo plné úložiště): " +
          bad.join(", ")
        : "."),
  );
}
async function importScores(makeFiles) {
  if (busy) return;
  busy = true;
  $("home").inert = true;
  msg("Připravuji noty…");
  try {
    await addFiles(await makeFiles());
    $("filter").value = "";
    refresh();
    tabs(false);
  } finally {
    busy = false;
    $("home").inert = false;
  }
}
function blankScore() {
  return importScores(async () => {
    const canvas = document.createElement("canvas");
    canvas.width = 1190;
    canvas.height = 1684;
    const g = canvas.getContext("2d");
    g.fillStyle = "white";
    g.fillRect(0, 0, canvas.width, canvas.height);
    g.fillStyle = "#32423e";
    for (let staff = 0; staff < 12; staff++)
      for (let line = 0; line < 5; line++)
        g.fillRect(80, 120 + staff * 126 + line * 12, 1030, 2);
    const pdf = createImagePDF(1);
    await pdf.append(canvas, 595, 842);
    canvas.width = canvas.height = 1;
    return [new File([pdf.finish()], "Notový papír.pdf", { type: "application/pdf" })];
  });
}
for (const action of ["import", "camera", "gallery"]) {
  $(action).onchange = run(async (e) => {
    const selected = [...e.target.files];
    e.target.value = "";
    if (!selected.length) return;
    await importScores(async () => {
      if (action === "import") return selected;
      try {
        return [await photosToPDF(selected)];
      } catch {
        throw new Error("photo");
      }
    });
  });
}
$("new-set").onsubmit = (e) => {
  e.preventDefault();
  run(async () => {
    const input = e.target.elements.name,
      name = input.value.trim();
    if (!name) return;
    if (!canAddSet(sets)) return msg("V knihovně může být nejvýše 5 000 setlistů.");
    const id = crypto.randomUUID();
    sets.push({ id, name, items: [] });
    dirty();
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
    const set = sets.find((s) => s.id === editing);
    if (!canAddTrack(set.items)) return msg("V setlistu může být nejvýše 10 000 skladeb.");
    updateSet(set.id, [...set.items, id]);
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
  const catalog = new Map(docs.map((d) => [d.id, d]));
  counts = new Map(docs.map((d) => [d.id, d.pages]));
  queue = [...ids];
  $("track-jump").hidden = !fromSet || queue.length < 2;
  $("track").replaceChildren(...(fromSet ? queue.map((id, i) =>
    new Option((i + 1) + ". " + catalog.get(id).name, i)) : []));
  pos = 0;
  number = fromSet ? 1 : docs.find((x) => x.id === queue[0])?.last || 1;
  backTo = fromSet ? setId : null;
  $("counter").textContent = "";
  $("song-name").textContent = "";
  $("page").hidden = true;
  screen("reader");
  await paint();
}
$("play").onclick = run(() =>
  openReader(sets.find((s) => s.id === editing)?.items || [], true, editing),
);
function target(d) {
  return turn(queue, counts, pos, number, d);
}
function buttons() {
  for (const [id, d] of [
    ["prev", -1],
    ["next", 1],
  ])
    $(id).disabled = busy || !target(d);
  $("close-read").disabled = busy;
  $("track").disabled = busy;
  $("pen").disabled = $("undo").disabled = busy || !activeId;
  $("export").disabled = busy || !activeId;
}
async function paint(resizing = false) {
  if (busy) return;
  busy = true;
  if (!resizing) {
    cancelStroke();
    $("notes").hidden = true;
  }
  buttons();
  const id = queue[pos],
    d = docs.find((x) => x.id === id);
  msg("");
  try {
    if (!d) throw Error();
    if (activeId !== id || !loaded) {
      buffer.clear();
      await loaded?.loadingTask.destroy();
      loaded = null;
      activeId = null;
      loaded = await parse(new Uint8Array(await files.get(id).arrayBuffer()));
      activeId = id;
    }
    number = Math.max(1, Math.min(number, loaded.numPages));
    await buffer.show(loaded, number, Math.max(160, $("reader").clientWidth));
    $("track").selectedIndex = pos;
    drawInk();
    $("song-name").textContent = d.name;
    $("counter").textContent =
      number +
      " / " +
      d.pages +
      (queue.length > 1 ? " · skladba " + (pos + 1) + "/" + queue.length : "");
    $("jump").value = number;
    $("jump").max = d.pages;
    if (!resizing) {
      // Bind edits to the displayed page even while a turn is rendering.
      const page = number;
      $("note").value = d.notes?.[page] ?? "";
      $("note").oninput = () => saveNote(d, page);
      noteLabel();
    }
    if (d.last !== number) dirty();
    d.last = number;
  } catch {
    $("page").hidden = true;
    $("ink").replaceChildren();
    $("counter").textContent = "–";
    activeId = null;
    msg(
      "Stránku se nepodařilo zobrazit. Vrať se k notám nebo zkus původní PDF.",
    );
  } finally {
    busy = false;
    buttons();
  }
}
$("track").onchange = run(async () => {
  if (busy) return;
  pos = $("track").selectedIndex;
  number = 1;
  await paint();
});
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
  clearTimeout(timer);
  setStage(false);
  buffer.clear();
  $("extras").open = false;
  $("note").oninput = null;
  const task = loaded?.loadingTask;
  loaded = null;
  activeId = null;
  queue = [];
  $("ink").replaceChildren();
  $("counter").textContent = "";
  $("page").width = 1;
  $("page").height = 1;
  if (backTo) {
    edit(backTo);
  } else {
    screen("home");
    tabs(false);
  }
  msg("");
  await task?.destroy();
});
$("export").onclick = run(async () => {
  if (!activeId) return;
  download(files.get(activeId), docs.find((d) => d.id === activeId).filename);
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
  if (!busy && activeId) {
    $("notes").hidden = !$("notes").hidden;
    if (!$("notes").hidden) $("note").focus();
  }
};
function noteLabel() {
  $("notebtn").textContent = $("note").value
    ? "Zobrazit poznámku"
    : "Poznámka ke stránce";
}
function saveNote(score, page) {
  (score.notes ??= {})[page] = $("note").value;
  dirty();
  noteLabel();
}
$("save-note").onclick = run(async () => {
  if (busy || !activeId) return;
  saveNote(docs.find((d) => d.id === activeId), number);
  $("notes").hidden = true;
  msg("Poznámka uložena v této kartě.");
});
let timer;
window.addEventListener("resize", () => {
  clearTimeout(timer);
  timer = setTimeout(resizeReader, 260);
});
function resizeReader() {
  if ($("reader").hidden) return;
  if (busy) {
    timer = setTimeout(resizeReader, 260);
    return;
  }
  if (activeId && $("page").style.width !== Math.max(160, $("reader").clientWidth) + "px")
    run(() => paint(true))();
}
async function offlineStatus() {
  const unavailable = () => { $("status").textContent = "Offline režim nedostupný"; };
  if (!("serviceWorker" in navigator)) return unavailable();
  const check = setTimeout(unavailable, 60000);
  try {
    await navigator.serviceWorker.register("./sw.js");
    await navigator.serviceWorker.ready;
    $("status").textContent = "Připraveno offline";
  } catch {
    unavailable();
  } finally {
    clearTimeout(check);
  }
}
offlineStatus();
refresh();

function marks() {
  return docs.find((d) => d.id === activeId)?.ink?.[number] || [];
}
function drawLine(pts, line) {
  const svg = $("ink");
  const p = line ?? document.createElementNS(svg.namespaceURI, "polyline");
  p.setAttribute("points", pts.map((a) => a.join(",")).join(" "));
  if (!line) {
    p.setAttribute("fill", "none");
    p.setAttribute("stroke", "#bb4032");
    p.setAttribute("stroke-width", "2.4");
    p.setAttribute("vector-effect", "non-scaling-stroke");
    p.setAttribute("stroke-linecap", "round");
    p.setAttribute("stroke-linejoin", "round");
    svg.append(p);
  }
  return p;
}
let stroke = null;
function drawInk() {
  $("ink").replaceChildren();
  // Undo or a resize can detach the preview before the pointer goes up.
  if (stroke) stroke.line = null;
  for (const pts of marks()) drawLine(pts);
}
function setMarks(lines) {
  const d = docs.find((x) => x.id === activeId);
  if (!d) return;
  dirty();
  d.ink = { ...d.ink, [number]: lines };
}
$("pen").onclick = () => {
  const on = $("ink").classList.toggle("active");
  if (!on) cancelStroke();
  $("pen").setAttribute("aria-pressed", String(on));
};
let stageLock = null;
function syncStageLock() {
  if (document.visibilityState === "visible" && document.body.classList.contains("stage")) {
    stageLock ??= navigator.wakeLock?.request("screen").catch(() => null);
  } else {
    // A request can finish after the reader has closed or the tab has been hidden.
    stageLock?.then((lock) => lock?.release()).catch(() => {});
    stageLock = null;
  }
}
document.addEventListener("visibilitychange", syncStageLock);
function setStage(on) {
  document.body.classList.toggle("stage", on);
  $("stage").textContent = on ? "Opustit pódium" : "Režim pódia";
  syncStageLock();
  cancelStroke();
  $("ink").classList.remove("active");
  $("pen").setAttribute("aria-pressed", "false");
}
$("stage").onclick = () => setStage(!document.body.classList.contains("stage"));
function point(e) {
  const r = $("ink").getBoundingClientRect();
  return [
    [e.clientX - r.left, r.width],
    [e.clientY - r.top, r.height],
  ].map(([v, n]) => Math.max(0, Math.min(1000, Math.round((1000 * v) / n))));
}
function cancelStroke() {
  if (!stroke) return;
  const { pid, line } = stroke;
  stroke = null;
  line?.remove();
  if ($("ink").hasPointerCapture(pid)) $("ink").releasePointerCapture(pid);
}
$("ink").onpointerdown = (e) => {
  if (busy || !activeId || marks().length >= 400) return;
  if (stroke) {
    if (stroke.type !== "touch" || e.pointerType !== "pen") return;
    cancelStroke();
  }
  e.currentTarget.setPointerCapture(e.pointerId);
  stroke = { id: activeId, pg: number, pid: e.pointerId, type: e.pointerType, pts: [point(e)] };
};
$("ink").onpointermove = (e) => {
  if (stroke?.pid !== e.pointerId || stroke.pts.length >= 2500) return;
  stroke.pts.push(point(e));
  stroke.line = drawLine(stroke.pts, stroke.line);
};
$("ink").onpointercancel = $("ink").onlostpointercapture = (e) => {
  if (stroke?.pid === e.pointerId) cancelStroke();
};
$("ink").onpointerup = (e) => {
  if (stroke?.pid !== e.pointerId) return;
  const s = stroke;
  stroke = null;
  if (s.id !== activeId || s.pg !== number) return;
  s.pts.push(point(e));
  setMarks([...marks(), s.pts]);
  drawLine(s.pts, s.line);
};
$("undo").onclick = () => {
  if (!busy && marks().length) {
    setMarks(marks().slice(0, -1));
    drawInk();
  }
};
function download(blob, name) {
  const a = document.createElement("a"),
    url = URL.createObjectURL(blob);
  a.href = url;
  a.download = name;
  document.body.append(a);
  a.click();
  a.remove();
  setTimeout(() => URL.revokeObjectURL(url), 60000);
}
$("copy").onclick = run(async () => {
  if (busy || !activeId) return;
  const src = $("page"),
    c = document.createElement("canvas");
  c.width = src.width;
  c.height = src.height;
  const g = c.getContext("2d");
  g.drawImage(src, 0, 0);
  g.strokeStyle = "#bb4032";
  g.lineWidth = (2.4 * c.width) / Math.max(1, $("ink").clientWidth);
  g.lineCap = g.lineJoin = "round";
  for (const pts of marks()) {
    g.beginPath();
    pts.forEach(([x, y], i) =>
      g[i ? "lineTo" : "moveTo"]((x * c.width) / 1000, (y * c.height) / 1000),
    );
    g.stroke();
  }
  const name = docs.find((d) => d.id === activeId).name + "-" + number + ".png";
  const blob = await new Promise((resolve) => c.toBlob(resolve));
  if (blob) download(blob, name);
});
function encode(blob) {
  return new Promise((ok, no) => {
    const r = new FileReader();
    r.onload = () => ok(r.result.split(",")[1]);
    r.onerror = no;
    r.readAsDataURL(blob);
  });
}
$("backup").onclick = run(() => withLibraryLock(saveLibrary));
async function withLibraryLock(action) {
  if (busy) return;
  busy = true;
  $("home").inert = true;
  try {
    await action();
  } finally {
    busy = false;
    $("home").inert = false;
  }
}
async function saveLibrary() {
  if (used() > MAX_LIBRARY) throw Error("size");
  const b = await libraryBackup(docs, files, sets, encode);
  download(b, "codacue-backup.json");
  changed = false;
  msg("Před zavřením ověř, že se soubor JSON uložil do Souborů.");
}
$("restore").onchange = run(async (e) => {
  const f = e.target.files[0];
  e.target.value = "";
  if (!f) return;
  if (f.size > MAX_BACKUP) throw Error("size");
  await withLibraryLock(async () => restore(JSON.parse(await f.text())));
});
function decodePDF(encoded) {
  if (encoded.length > Math.ceil(MAX_PDF / 3) * 4) throw Error("size");
  const raw = atob(encoded);
  const bytes = new Uint8Array(raw.length);
  for (let i = 0; i < raw.length; i++) bytes[i] = raw.charCodeAt(i);
  return new Blob([bytes], { type: "application/pdf" });
}
async function restore(b, legacyBlobs) {
  if (
    b.format !== "selia-lists-web-1" ||
    !Array.isArray(b.scores) ||
    !Array.isArray(b.sets) ||
    b.scores.length + docs.length > MAX_SCORES ||
    b.sets.length + sets.length > MAX_SETS
  )
    throw Error("format");
  const ids = new Map(),
    records = [],
    groups = [];
  let total = used();
  for (const s of b.scores) {
    if (
      typeof s.id !== "string" ||
      ids.has(s.id) ||
      typeof s.name !== "string" ||
      (!legacyBlobs && typeof s.pdf !== "string")
    )
      throw Error("score");
    const blob = legacyBlobs ? legacyBlobs.get(s.id) : decodePDF(s.pdf);
    total += blob.size;
    if (total > MAX_LIBRARY || blob.size > MAX_PDF) throw Error("size");
    const pdf = await parse(new Uint8Array(await blob.arrayBuffer())),
      pages = pdf.numPages;
    await pdf.loadingTask.destroy();
    if (pages < 1 || pages > 2000) throw Error("pages");
    const id = crypto.randomUUID(),
      notes = {},
      ink = {};
    ids.set(s.id, id);
    for (const [p, n] of Object.entries(s.notes || {})) {
      if (
        !/^[1-9]\d*$/.test(p) ||
        +p > pages ||
        typeof n !== "string" ||
        n.length > 4000
      )
        throw Error("note");
      notes[p] = n;
    }
    for (const [p, lines] of Object.entries(s.ink || {})) {
      if (
        !/^[1-9]\d*$/.test(p) ||
        +p > pages ||
        !Array.isArray(lines) ||
        lines.length > 400 ||
        !lines.every(
          (l) =>
            Array.isArray(l) &&
            l.length <= 2502 &&
            l.every(
              (pt) =>
                Array.isArray(pt) &&
                pt.length === 2 &&
                pt.every((n) => Number.isFinite(n) && n >= 0 && n <= 1000),
            ),
        )
      )
        throw Error("ink");
      ink[p] = lines;
    }
    records.push([
      {
        id,
        name: s.name.slice(0, 160),
        filename: pdfName(s.name) + ".pdf",
        size: blob.size,
        pages,
        last: Math.min(
          pages,
          Math.max(1, Number.isInteger(s.last) ? s.last : 1),
        ),
        notes,
        ink,
      },
      { id, blob },
    ]);
  }
  for (const s of b.sets) {
    if (
      typeof s.name !== "string" ||
      !Array.isArray(s.items) ||
      s.items.length > MAX_TRACKS ||
      s.items.some((id) => !ids.has(id))
    )
      throw Error("set");
    groups.push({
      id: crypto.randomUUID(),
      name: s.name.slice(0, 120),
      items: s.items.map((id) => ids.get(id)),
    });
  }
  for (const [d, f] of records) {
    docs.push(d);
    files.set(d.id, f.blob);
  }
  sets.push(...groups);
  dirty();
  $("filter").value = "";
  refresh();
  tabs(false);
  msg("Obnovená knihovna byla přidána.");
}
$("legacy").onclick = run(() => withLibraryLock(async () => {
  $("legacy-parts").replaceChildren();
  try {
    const [scores, groups, old] = await legacyLibrary();
    if (!scores.length && !groups.length) {
      msg("V tomto prohlížeči není starší knihovna.");
      return;
    }
    const blobs = new Map(old.map((f) => [f.id, f.blob]));
    const parts = legacyParts(scores, groups, blobs);
    const load = (part) => restore({ format: "selia-lists-web-1", ...part }, blobs);
    if (parts.length === 1) return await load(parts[0]);
    $("legacy-parts").append(
      elem("p", "Každou část ulož zvlášť a před další obnov kartu. Setlisty obsahují jen skladby dané části. Dlouhé setlisty se rozdělí, některé noty se mohou opakovat. Původní data zůstanou v prohlížeči."),
      ...parts.map((part, i) => button(
        "Část " + (i + 1) + " · " + (part.scores[0]?.name || "Setlisty") + " (" + part.scores.length + ")",
        () => withLibraryLock(() => load(part)),
      )),
    );
    $("legacy-parts").scrollIntoView({ block: "nearest" });
  } catch (e) {
    if (e.message === "size") throw e;
    msg("Starší knihovnu se nepodařilo najít nebo načíst. Původní data se nezměnila.");
  }
}));
$("forget").onclick = run(async () => {
  if (!confirm("Trvale smazat starší knihovnu z tohoto prohlížeče? Nejdřív si ulož její zálohu.")) return;
  await removeLegacy(() => msg("Čekám na smazání. Zavři ostatní karty se starší čtečkou."));
  $("legacy-parts").replaceChildren();
  msg("Starší knihovna byla smazána. Otevřené noty a uložené soubory zůstaly zachované.");
});

async function markedPDF() {
  if (busy || !activeId || !loaded) return;
  if (loaded.numPages > 80) {
    msg(
      "Export označeného PDF podporuje nejvýše 80 stran. Původní PDF můžeš uložit celé.",
    );
    return;
  }
  busy = true;
  buttons();
  const source = loaded,
    doc = docs.find((d) => d.id === activeId),
    c = document.createElement("canvas");
  try {
    const pdf = createImagePDF(source.numPages);
    for (let n = 1; n <= source.numPages; n++) {
      msg("Export PDF: " + n + " / " + source.numPages);
      const page = await source.getPage(n);
      try {
        const v = page.getViewport({ scale: 1 });
        if (
          !Number.isFinite(v.width) ||
          !Number.isFinite(v.height) ||
          v.width <= 0 ||
          v.height <= 0
        )
          throw Error("Neplatná stránka.");
        const scale = Math.min(1.7, 1800 / Math.max(v.width, v.height)),
          vp = page.getViewport({ scale });
        c.width = Math.max(1, Math.ceil(vp.width));
        c.height = Math.max(1, Math.ceil(vp.height));
        const g = c.getContext("2d", { alpha: false });
        if (!g) throw Error("Na zpracování stránky není dost paměti.");
        await page.render({
          canvas: c,
          canvasContext: g,
          viewport: vp,
          background: "#ffffff",
        }).promise;
        g.strokeStyle = "#bb4032";
        g.lineWidth = Math.max(1.3, c.width * 0.003);
        g.lineJoin = g.lineCap = "round";
        for (const pts of doc.ink?.[n] || []) {
          g.beginPath();
          pts.forEach(([x, y], i) =>
            g[i ? "lineTo" : "moveTo"](
              (x * c.width) / 1000,
              (y * c.height) / 1000,
            ),
          );
          g.stroke();
        }
        await pdf.append(c, v.width, v.height);
      } finally {
        c.width = c.height = 1;
        page.cleanup();
      }
    }
    download(pdf.finish(), doc.name + "-oznacene.pdf");
    msg("Označená kopie PDF je připravená. Originál nebyl změněn.");
  } catch (e) {
    msg(
      "Označené PDF se nepodařilo dokončit (limit 80 MiB). Originál zůstal beze změny.",
    );
  } finally {
    busy = false;
    buttons();
  }
}
$("marked-pdf").onclick = run(markedPDF);
document.querySelector(".paper").addEventListener("click", (e) => {
  if (!document.body.classList.contains("stage")) return;
  const r = e.currentTarget.getBoundingClientRect();
  run(() => step(e.clientX < r.left + r.width * 0.4 ? -1 : 1))();
});
$("extras").addEventListener("focusout", (e) => {
  if (e.relatedTarget && !$("extras").contains(e.relatedTarget))
    $("extras").open = false;
});
