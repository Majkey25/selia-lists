// Keep just the next page warm. Releasing a canvas explicitly matters on iOS.
function release(canvas) {
  canvas.width = canvas.height = 1;
}

async function render(doc, number, width, ratio) {
  const page = await doc.getPage(number);
  const canvas = document.createElement("canvas");
  try {
    const v = page.getViewport({ scale: 1 });
    if (![v.width, v.height].every((n) => Number.isFinite(n) && n > 0))
      throw Error("page dimensions");
    const scale = Math.min(
      (width / v.width) * ratio,
      Math.sqrt(4e6 / (v.width * v.height)),
      4096 / Math.max(v.width, v.height),
    );
    const viewport = page.getViewport({ scale });
    canvas.width = Math.max(1, Math.round(viewport.width));
    canvas.height = Math.max(1, Math.round(viewport.height));
    const canvasContext = canvas.getContext("2d", { alpha: false });
    if (!canvasContext) throw Error("canvas");
    await page.render({ canvasContext, canvas, viewport }).promise;
    return canvas;
  } catch (e) {
    release(canvas);
    throw e;
  } finally {
    page.cleanup();
  }
}

export function pageBuffer() {
  let next;
  function clear() {
    next?.result.then((c) => { if (c) release(c); });
    next = null;
  }
  return {
    clear,
    async show(doc, page, width) {
      const ratio = window.devicePixelRatio || 1;
      const cached = next;
      next = null;
      let canvas;
      if (cached) {
        const ready = await cached.result;
        if (cached.doc === doc && cached.page === page &&
            cached.width === width && cached.ratio === ratio) canvas = ready;
        else if (ready) release(ready);
      }
      canvas ??= await render(doc, page, width, ratio);
      const old = document.getElementById("page");
      canvas.id = "page";
      canvas.setAttribute("aria-label", "Stránka not");
      canvas.style.width = width + "px";
      old.replaceWith(canvas);
      release(old);
      if (page < doc.numPages) {
        next = { doc, page: page + 1, width, ratio,
          result: render(doc, page + 1, width, ratio).catch(() => null) };
      }
    },
  };
}
