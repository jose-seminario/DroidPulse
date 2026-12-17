import fs from "node:fs";
import zlib from "node:zlib";

const w = 512;
const h = 512;
const raw = Buffer.alloc((w * 4 + 1) * h);

for (let y = 0; y < h; y++) {
  const row = y * (w * 4 + 1);
  raw[row] = 0;
  for (let x = 0; x < w; x++) {
    const i = row + 1 + x * 4;
    const dx = x - 256;
    const dy = y - 256;
    const dist = Math.sqrt(dx * dx + dy * dy);
    if (dist < 220 && dist > 150) {
      // Emerald precision ring
      raw[i] = 16;
      raw[i + 1] = 185;
      raw[i + 2] = 129;
      raw[i + 3] = 255;
    } else if (dist <= 150) {
      // Deep obsidian center
      raw[i] = 17;
      raw[i + 1] = 21;
      raw[i + 2] = 28;
      raw[i + 3] = 255;
    } else {
      raw[i] = 10;
      raw[i + 1] = 12;
      raw[i + 2] = 16;
      raw[i + 3] = 255;
    }
  }
}

function crc32(buf) {
  let c = 0xffffffff;
  for (let i = 0; i < buf.length; i++) {
    c ^= buf[i];
    for (let k = 0; k < 8; k++) {
      c = (c >>> 1) ^ (0xedb88320 & -(c & 1));
    }
  }
  return (c ^ 0xffffffff) >>> 0;
}

function chunk(type, data) {
  const len = Buffer.alloc(4);
  len.writeUInt32BE(data.length, 0);
  const t = Buffer.from(type);
  const c = Buffer.alloc(4);
  c.writeUInt32BE(crc32(Buffer.concat([t, data])), 0);
  return Buffer.concat([len, t, data, c]);
}

const ihdr = Buffer.alloc(13);
ihdr.writeUInt32BE(w, 0);
ihdr.writeUInt32BE(h, 4);
ihdr[8] = 8;
ihdr[9] = 6;

const idat = zlib.deflateSync(raw);
const png = Buffer.concat([
  Buffer.from([137, 80, 78, 71, 13, 10, 26, 10]),
  chunk("IHDR", ihdr),
  chunk("IDAT", idat),
  chunk("IEND", Buffer.alloc(0)),
]);

fs.mkdirSync("src-tauri/icons", { recursive: true });
fs.writeFileSync("src-tauri/icons/app-icon.png", png);
console.log("Generated src-tauri/icons/app-icon.png");
