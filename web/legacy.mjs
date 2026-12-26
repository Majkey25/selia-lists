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
