const fs = require('fs');
const zlib = require('zlib');

function decode(path) {
  const b = fs.readFileSync(path);
  let p = 8, w, h, ct, idat = [], plte = null, trns = null;
  while (p < b.length) {
    const len = b.readUInt32BE(p);
    const type = b.toString('ascii', p + 4, p + 8);
    const data = b.subarray(p + 8, p + 8 + len);
    if (type === 'IHDR') { w = data.readUInt32BE(0); h = data.readUInt32BE(4); ct = data[9]; }
    else if (type === 'PLTE') plte = data;
    else if (type === 'tRNS') trns = data;
    else if (type === 'IDAT') idat.push(data);
    else if (type === 'IEND') break;
    p += 12 + len;
  }
  const raw = zlib.inflateSync(Buffer.concat(idat));
  const bpp = ct === 6 ? 4 : ct === 2 ? 3 : ct === 3 ? 1 : 1;
  const stride = w * bpp;
  const out = Buffer.alloc(h * stride);
  let o = 0;
  for (let y = 0; y < h; y++) {
    const f = raw[o++];
    const line = raw.subarray(o, o + stride); o += stride;
    const prev = y ? out.subarray((y - 1) * stride, y * stride) : Buffer.alloc(stride);
    const cur = out.subarray(y * stride, (y + 1) * stride);
    for (let x = 0; x < stride; x++) {
      const a = x >= bpp ? cur[x - bpp] : 0, bb = prev[x], c = x >= bpp ? prev[x - bpp] : 0;
      let v = line[x];
      if (f === 1) v += a;
      else if (f === 2) v += bb;
      else if (f === 3) v += Math.floor((a + bb) / 2);
      else if (f === 4) {
        const pp = a + bb - c, pa = Math.abs(pp - a), pb = Math.abs(pp - bb), pc = Math.abs(pp - c);
        v += (pa <= pb && pa <= pc) ? a : (pb <= pc ? bb : c);
      }
      cur[x] = v & 255;
    }
  }
  return { w, h, ct, bpp, data: out, plte, trns };
}

function rgbaAt(img, x, y) {
  const { ct, bpp, data, plte, trns } = img;
  const i = (y * img.w + x) * bpp;
  if (ct === 6) return [data[i], data[i + 1], data[i + 2], data[i + 3]];
  if (ct === 2) return [data[i], data[i + 1], data[i + 2], 255];
  if (ct === 3) {
    const n = data[i];
    return [plte[n * 3], plte[n * 3 + 1], plte[n * 3 + 2], trns && n < trns.length ? trns[n] : 255];
  }
  return [data[i], data[i], data[i], 255];
}

function crc32(buf) {
  let c = 0xffffffff;
  for (let i = 0; i < buf.length; i++) {
    c ^= buf[i];
    for (let k = 0; k < 8; k++) c = (c >>> 1) ^ (0xedb88320 & -(c & 1));
  }
  return (c ^ 0xffffffff) >>> 0;
}

function chunk(type, data) {
  const len = Buffer.alloc(4); len.writeUInt32BE(data.length);
  const t = Buffer.from(type, 'ascii');
  const crc = Buffer.alloc(4); crc.writeUInt32BE(crc32(Buffer.concat([t, data])));
  return Buffer.concat([len, t, data, crc]);
}

function encodeRGBA(w, h, data) {
  const sig = Buffer.from([137, 80, 78, 71, 13, 10, 26, 10]);
  const ihdr = Buffer.alloc(13);
  ihdr.writeUInt32BE(w, 0); ihdr.writeUInt32BE(h, 4);
  ihdr[8] = 8; ihdr[9] = 6; ihdr[10] = 0; ihdr[11] = 0; ihdr[12] = 0;
  const rows = Buffer.alloc(h * (1 + w * 4));
  for (let y = 0; y < h; y++) {
    rows[y * (1 + w * 4)] = 0;
    data.copy(rows, y * (1 + w * 4) + 1, y * w * 4, (y + 1) * w * 4);
  }
  return Buffer.concat([sig, chunk('IHDR', ihdr), chunk('IDAT', zlib.deflateSync(rows, { level: 9 })), chunk('IEND', Buffer.alloc(0))]);
}

const frameDefault = decode('./tmp/merge_utility_inventory_102/textures/ui/utility_inventory/quick_button_default.png');
const framePressed = decode('./tmp/merge_utility_inventory_102/textures/ui/utility_inventory/quick_button_pressed.png');
const elytra = decode('./tmp/merge_utility_inventory_102/textures/ui/utility_inventory/icons/elytra.png');
const chestplate = decode('./tmp/merge_utility_inventory_102/textures/ui/utility_inventory/icons/chestplate.png');

function make(frame, icon, ox, oy, scaleTo) {
  const W = frame.w, H = frame.h;
  const out = Buffer.alloc(W * H * 4);
  for (let y = 0; y < H; y++) for (let x = 0; x < W; x++) {
    const p = rgbaAt(frame, x, y);
    out.set(p, (y * W + x) * 4);
  }
  for (let ty = 0; ty < scaleTo; ty++) for (let tx = 0; tx < scaleTo; tx++) {
    const sx = Math.min(icon.w - 1, Math.floor(tx * icon.w / scaleTo));
    const sy = Math.min(icon.h - 1, Math.floor(ty * icon.h / scaleTo));
    const [r, g, b, a] = rgbaAt(icon, sx, sy);
    if (a === 0) continue;
    const x = ox + tx, y = oy + ty;
    const i = (y * W + x) * 4;
    const dr = out[i], dg = out[i + 1], db = out[i + 2], da = out[i + 3];
    const af = a / 255, df = da / 255, oa = af + df * (1 - af);
    if (oa === 0) continue;
    out[i] = Math.round((r * af + dr * df * (1 - af)) / oa);
    out[i + 1] = Math.round((g * af + dg * df * (1 - af)) / oa);
    out[i + 2] = Math.round((b * af + db * df * (1 - af)) / oa);
    out[i + 3] = Math.round(oa * 255);
  }
  return encodeRGBA(W, H, out);
}

const outDir = './resource_packs/KS Client/textures/ui/ks_uhud';
fs.writeFileSync(`${outDir}/elytra.png`, make(frameDefault, elytra, 4, 3, 14));
fs.writeFileSync(`${outDir}/elytra_pressed.png`, make(framePressed, elytra, 4, 4, 14));
fs.writeFileSync(`${outDir}/chestplate.png`, make(frameDefault, chestplate, 4, 3, 14));
fs.writeFileSync(`${outDir}/chestplate_pressed.png`, make(framePressed, chestplate, 4, 4, 14));
console.log('wrote 4 icons');
