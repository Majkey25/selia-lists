import { MAX_LIBRARY, MAX_SCORES } from "./core.mjs";

// Keep each import small enough to back up. Do not copy the blobs into base64.
export function legacyParts(scores, sets, blobs) {
  const parts = [[]];
  let bytes = 0;
  for (const score of scores) {
    const size = blobs.get(score.id).size;
    if (parts.at(-1).length >= MAX_SCORES || bytes + size > MAX_LIBRARY) {
      parts.push([]);
      bytes = 0;
    }
    parts.at(-1).push(score);
    bytes += size;
  }
  if (parts.length === 1) return [{ scores, sets }];
  return parts.map((part, index) => {
    const ids = new Set(part.map((s) => s.id));
    const groups = [];
    for (const group of sets) {
      const items = group.items.filter((id) => ids.has(id));
      if (items.length || (!index && !group.items.length))
        groups.push({ ...group, items });
    }
    return { scores: part, sets: groups };
  });
}

// The previous reader saved scores to the shared Pages origin. Only open
// that database at the user's request. Never write new documents back.
const name = "selialists-web-v1";
export async function legacyLibrary() {
  const db = await new Promise((resolve, reject) => {
    const req = indexedDB.open(name);
    req.onupgradeneeded = () => req.transaction.abort();
    req.onerror = () => reject(req.error);
    req.onsuccess = () => resolve(req.result);
  });
  try {
    return await new Promise((resolve, reject) => {
      const t = db.transaction(["scores", "sets", "files"], "readonly");
      const scores = t.objectStore("scores").getAll();
      const sets = t.objectStore("sets").getAll();
      const files = t.objectStore("files").getAll();
      t.oncomplete = () => resolve([scores.result, sets.result, files.result]);
      t.onabort = () => reject(t.error);
    });
  } finally {
    db.close();
  }
}

export function removeLegacy(onBlocked) {
  return new Promise((resolve, reject) => {
    const req = indexedDB.deleteDatabase(name);
    req.onerror = () => reject(req.error);
    req.onblocked = onBlocked;
    req.onsuccess = () => resolve();
  });
}
