import { MAX_LIBRARY, MAX_SCORES, MAX_SETS, MAX_TRACKS } from "./core.mjs";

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
  const result = [];
  parts.forEach((part, index) => {
    const ids = new Set(part.map((s) => s.id));
    const groups = [];
    for (const group of sets) {
      if (!group.items.length && index === 0) groups.push(group);
      const items = group.items.filter(id => ids.has(id));
      for (let i = 0; i < items.length; i += MAX_TRACKS) {
        const name = items.length > MAX_TRACKS
          ? group.name.slice(0, 100) + " · " + (i / MAX_TRACKS + 1)
          : group.name;
        groups.push({ name, items: items.slice(i, i + MAX_TRACKS) });
      }
    }
    // Every chunk must be restorable on its own, including its source scores.
    if (!groups.length) result.push({ scores: part, sets: [] });
    for (let i = 0; i < groups.length; i += MAX_SETS)
      result.push({ scores: part, sets: groups.slice(i, i + MAX_SETS) });
  });
  return result;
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
