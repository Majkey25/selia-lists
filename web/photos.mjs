import { MAX_PDF } from "./core.mjs";

// The PDF structure is ASCII. Keep the binary JPEG blobs intact and count
// their bytes directly so cross-reference offsets never require a second copy.
export function createImagePDF(count, limit = 80 * 1024 * 1024) {
  const chunks = [],
    loc = [0];
  let offset = 0;
  function write(value) {
    offset += typeof value === "string" ? value.length : value.size;
    if (offset > limit)
      throw Error(`PDF přesáhlo ${limit / (1024 * 1024)} MiB. Vyber méně fotek.`);
    chunks.push(value);
  }
  function obj(i) {
    loc[i] = offset;
    write(i + " 0 obj\n");
  }
  write("%PDF-1.4\n");
  obj(1);
  write("<< /Type /Catalog /Pages 2 0 R >>\nendobj\n");
  obj(2);
  const kids = Array.from({ length: count }, (_, i) => 3 + i * 3 + " 0 R");
  write(`<< /Type /Pages /Count ${count} /Kids [${kids.join(" ")}] >>\nendobj\n`);

  async function append(canvas, width, height) {
    const img = await new Promise((ok) => canvas.toBlob(ok, "image/jpeg", 0.93));
    if (!img?.size || img.type !== "image/jpeg")
      throw Error("Nelze uložit stránku PDF.");
    const i = loc.length,
      w = width.toFixed(3),
      h = height.toFixed(3);
    obj(i);
    write(
      `<< /Type /Page /Parent 2 0 R /MediaBox [0 0 ${w} ${h}] /Resources << /XObject << /I ${i + 1} 0 R >> >> /Contents ${i + 2} 0 R >>\nendobj\n`,
    );
    obj(i + 1);
    write(
      `<< /Type /XObject /Subtype /Image /Width ${canvas.width} /Height ${canvas.height} /ColorSpace /DeviceRGB /BitsPerComponent 8 /Filter /DCTDecode /Length ${img.size} >>\nstream\n`,
    );
    write(img);
    write("\nendstream\nendobj\n");
    const cmd = `q ${w} 0 0 ${h} 0 0 cm /I Do Q\n`;
    obj(i + 2);
    write(`<< /Length ${cmd.length} >>\nstream\n${cmd}endstream\nendobj\n`);
  }

  function finish() {
    if (loc.length !== 3 + count * 3) throw Error("Neúplné PDF.");
    const xref = offset;
    write("xref\n0 " + loc.length + "\n0000000000 65535 f \n");
    for (let i = 1; i < loc.length; i++)
      write(String(loc[i]).padStart(10, "0") + " 00000 n \n");
    write(
      `trailer\n<< /Size ${loc.length} /Root 1 0 R >>\nstartxref\n${xref}\n%%EOF\n`,
    );
    return new Blob(chunks, { type: "application/pdf" });
  }
  return { append, finish };
}

// Match Android PhotoScore's per-page and batch pixel budgets.
export function photoSize(w, h, count) {
  if (!(w > 0 && h > 0) || Math.max(w, h) > 8192 || w * h > 25_000_000)
    throw Error("Fotka musí mít nejvýše 25 Mpx a 8 192 px na delší straně.");
  const pixels = Math.min(6_000_000, 18_000_000 / count),
    scale = Math.min(1, 3600 / Math.max(w, h), Math.sqrt(pixels / (w * h)));
  return [Math.max(1, Math.round(w * scale)), Math.max(1, Math.round(h * scale))];
}

async function drawPhoto(file, canvas, count) {
  const image = new Image(),
    url = URL.createObjectURL(file);
  try {
    await new Promise((ok, fail) => {
      image.onload = ok;
      image.onerror = () =>
        fail(Error("Fotku nelze načíst. Zkus ji uložit jako JPEG nebo PNG."));
      image.src = url;
    });
    [canvas.width, canvas.height] = photoSize(
      image.naturalWidth,
      image.naturalHeight,
      count,
    );
    const g = canvas.getContext("2d", { alpha: false });
    if (!g) throw Error("Na zpracování fotky není dost paměti.");
    g.fillStyle = "#ffffff";
    g.fillRect(0, 0, canvas.width, canvas.height);
    g.drawImage(image, 0, 0, canvas.width, canvas.height);
  } finally {
    image.removeAttribute("src");
    URL.revokeObjectURL(url);
  }
}

export async function photosToPDF(files) {
  if (!files.length || files.length > 12) throw Error("Vyber 1 až 12 fotek.");
  for (const file of files) {
    if (!file.size || file.size > 20 * 1024 * 1024)
      throw Error("Každá fotka musí mít obsah a nejvýše 20 MiB.");
    if (
      !/^image\/(jpe?g|png|webp|heic|heif|avif)$/i.test(file.type) &&
      (file.type || !/\.(jpe?g|png|webp|heic|heif|avif)$/i.test(file.name))
    )
      throw Error("Vyber fotky ve formátu JPEG, PNG, WebP, HEIC, HEIF nebo AVIF.");
  }
  const pdf = createImagePDF(files.length, MAX_PDF),
    canvas = document.createElement("canvas");
  for (const file of files) {
    try {
      await drawPhoto(file, canvas, files.length);
      const points = 842 / Math.max(canvas.width, canvas.height);
      await pdf.append(
        canvas,
        Math.max(1, Math.round(canvas.width * points)),
        Math.max(1, Math.round(canvas.height * points)),
      );
    } finally {
      canvas.width = canvas.height = 1;
    }
  }
  const title = files[0].name.replace(/\.[^.]*$/, "").trim() || "Fotky";
  return new File([pdf.finish()], title + ".pdf", { type: "application/pdf" });
}
