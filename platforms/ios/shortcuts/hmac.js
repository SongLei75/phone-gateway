// Self-contained SHA-256/HMAC-SHA256 for a local data: HTML page in Apple Shortcuts.
// No network or external JavaScript libraries. Exporter substitutes only the key marker.
function sha256(input) {
  const k = [
    0x428a2f98,0x71374491,0xb5c0fbcf,0xe9b5dba5,0x3956c25b,0x59f111f1,0x923f82a4,0xab1c5ed5,
    0xd807aa98,0x12835b01,0x243185be,0x550c7dc3,0x72be5d74,0x80deb1fe,0x9bdc06a7,0xc19bf174,
    0xe49b69c1,0xefbe4786,0x0fc19dc6,0x240ca1cc,0x2de92c6f,0x4a7484aa,0x5cb0a9dc,0x76f988da,
    0x983e5152,0xa831c66d,0xb00327c8,0xbf597fc7,0xc6e00bf3,0xd5a79147,0x06ca6351,0x14292967,
    0x27b70a85,0x2e1b2138,0x4d2c6dfc,0x53380d13,0x650a7354,0x766a0abb,0x81c2c92e,0x92722c85,
    0xa2bfe8a1,0xa81a664b,0xc24b8b70,0xc76c51a3,0xd192e819,0xd6990624,0xf40e3585,0x106aa070,
    0x19a4c116,0x1e376c08,0x2748774c,0x34b0bcb5,0x391c0cb3,0x4ed8aa4a,0x5b9cca4f,0x682e6ff3,
    0x748f82ee,0x78a5636f,0x84c87814,0x8cc70208,0x90befffa,0xa4506ceb,0xbef9a3f7,0xc67178f2
  ];
  const h = [0x6a09e667,0xbb67ae85,0x3c6ef372,0xa54ff53a,0x510e527f,0x9b05688c,0x1f83d9ab,0x5be0cd19];
  const n = input.length, length = (n + 9 + 63) & ~63;
  const bytes = new Uint8Array(length);
  bytes.set(input); bytes[n] = 0x80;
  const view = new DataView(bytes.buffer);
  const bits = n * 8;
  view.setUint32(length - 8, Math.floor(bits / 4294967296), false);
  view.setUint32(length - 4, bits >>> 0, false);
  const rotate = (x, n) => (x >>> n) | (x << (32 - n));
  for (let pos = 0; pos < length; pos += 64) {
    const w = new Uint32Array(64);
    for (let i = 0; i < 16; i++) w[i] = view.getUint32(pos + i * 4, false);
    for (let i = 16; i < 64; i++) {
      const a = w[i-15], b = w[i-2];
      const s0 = rotate(a,7) ^ rotate(a,18) ^ (a >>> 3);
      const s1 = rotate(b,17) ^ rotate(b,19) ^ (b >>> 10);
      w[i] = (w[i-16] + s0 + w[i-7] + s1) >>> 0;
    }
    let [a,b,c,d,e,f,g,q] = h;
    for (let i = 0; i < 64; i++) {
      const s1 = rotate(e,6) ^ rotate(e,11) ^ rotate(e,25);
      const t1 = (q + s1 + ((e & f) ^ (~e & g)) + k[i] + w[i]) >>> 0;
      const s0 = rotate(a,2) ^ rotate(a,13) ^ rotate(a,22);
      const t2 = (s0 + ((a & b) ^ (a & c) ^ (b & c))) >>> 0;
      q=g;g=f;f=e;e=(d+t1)>>>0;d=c;c=b;b=a;a=(t1+t2)>>>0;
    }
    const values = [a,b,c,d,e,f,g,q];
    for (let i = 0; i < 8; i++) h[i] = (h[i] + values[i]) >>> 0;
  }
  const result = new Uint8Array(32), out = new DataView(result.buffer);
  for (let i = 0; i < 8; i++) out.setUint32(i * 4, h[i], false);
  return result;
}
function fromHex(hex) {
  if (!/^[0-9a-f]{64}$/.test(hex)) throw Error('Invalid key');
  return Uint8Array.from(hex.match(/../g), x => parseInt(x,16));
}
function hmac(key, data) {
  if (key.length > 64) key = sha256(key);
  const inner = new Uint8Array(64), outer = new Uint8Array(64);
  for (let i = 0; i < 64; i++) { inner[i] = (key[i] || 0) ^ 0x36; outer[i] = (key[i] || 0) ^ 0x5c; }
  const a = new Uint8Array(64 + data.length); a.set(inner); a.set(data,64);
  const hash = sha256(a), b = new Uint8Array(96); b.set(outer); b.set(hash,64);
  return Array.from(sha256(b), x => x.toString(16).padStart(2,'0')).join('');
}
(function () {
  try {
    const command = new TextDecoder().decode(Uint8Array.from(atob('__PG_COMMAND_B64__'), c => c.charCodeAt(0))).trim();
    const parts = command.trim().split(/\s+/);
    if (new TextEncoder().encode(command).length > 1024 || /[\r\n\x00]/.test(command) || !/^\/[a-z-]+$/.test(parts[0]) || parts.length > 13 || parts.slice(1).some(x => new TextEncoder().encode(x).length > 160)) throw Error('Invalid PG command');
    const id = 'sc-' + Date.now().toString(36) + '-' + Math.random().toString(36).slice(2,12);
    const timestamp = Math.floor(Date.now()/1000);
    const signature = hmac(fromHex('__PG_SHORTCUT_KEY__'), new TextEncoder().encode(id+'\n'+timestamp+'\n'+command));
    document.body.textContent = JSON.stringify({type:'command',id,timestamp,command,signature});
  } catch (err) { document.body.textContent = JSON.stringify({error:String(err.message || err)}); }
})();
