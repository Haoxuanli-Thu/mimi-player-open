"use strict";

const test = require("node:test");
const assert = require("node:assert/strict");
const fs = require("node:fs/promises");
const http = require("node:http");
const os = require("node:os");
const path = require("node:path");
const {once} = require("node:events");
const {Library} = require("./server.cjs");
const rendition = require("./rendition.cjs");

function wav(seconds = 1) {
  const rate = 48000;
  const samples = rate * seconds;
  const data = Buffer.alloc(samples * 4);
  for (let i = 0; i < samples; i++) {
    const value = Math.round(Math.sin(i / 12) * 8000);
    data.writeInt16LE(value, i * 4);
    data.writeInt16LE(value, i * 4 + 2);
  }
  const header = Buffer.alloc(44);
  header.write("RIFF");
  header.writeUInt32LE(36 + data.length, 4);
  header.write("WAVEfmt ", 8);
  header.writeUInt32LE(16, 16);
  header.writeUInt16LE(1, 20);
  header.writeUInt16LE(2, 22);
  header.writeUInt32LE(rate, 24);
  header.writeUInt32LE(rate * 4, 28);
  header.writeUInt16LE(4, 32);
  header.writeUInt16LE(16, 34);
  header.write("data", 36);
  header.writeUInt32LE(data.length, 40);
  return Buffer.concat([header, data]);
}

async function listen(library, token) {
  const server = http.createServer((req, res) => library.handler(token)(req, res).catch(error => {
    if (!res.headersSent) res.writeHead(500);
    res.end(String(error && error.message));
  }));
  server.listen(0, "127.0.0.1");
  await once(server, "listening");
  return server;
}

function fetchFile(port, token, id, version, query, headers = {}) {
  return new Promise((resolve, reject) => {
    const req = http.request({
      host: "127.0.0.1", port, path: "/v1/files/" + id + "?v=" + version + query,
      headers: {authorization: "Bearer " + token, ...headers},
    }, res => {
      const chunks = [];
      res.on("data", chunk => chunks.push(chunk));
      res.on("end", () => resolve({status: res.statusCode, headers: res.headers, body: Buffer.concat(chunks)}));
    });
    req.on("error", reject);
    req.end();
  });
}

test("lossy audio is a stable cached MP3 and everything else stays original", async t => {
  const root = await fs.mkdtemp(path.join(os.tmpdir(), "mimi-rate-"));
  const audio = path.join(root, "tone.wav");
  const caption = path.join(root, "tone.vtt");
  t.after(() => fs.rm(root, {recursive: true, force: true}));
  await fs.writeFile(audio, wav());
  await fs.writeFile(caption, "WEBVTT\n");
  const origin = "1234567890abcdef12345678";
  const token = "ab".repeat(32);
  const library = new Library(root, origin);
  await library.refresh();
  const files = [...library.files.values()];
  const track = files.find(file => file.format === "wav");
  const sub = files.find(file => file.format === "vtt");
  const server = await listen(library, token);
  t.after(() => server.close());
  const port = server.address().port;
  const original = await fs.readFile(audio);
  const plain = await fetchFile(port, token, track.id, track.version, "");
  assert.equal(plain.status, 200);
  assert.deepEqual(plain.body, original);
  assert.equal(plain.headers["x-mimi-rate"], undefined);

  const before = rendition.encodes;
  const lossy = await fetchFile(port, token, track.id, track.version, "&q=320", {range: "bytes=0-15"});
  assert.equal(lossy.status, 206);
  assert.equal(lossy.headers["x-mimi-rate"], "320");
  const total = Number(String(lossy.headers["content-range"]).split("/")[1]);
  assert.ok(total > 16 && total < original.length);
  assert.equal(lossy.body.length, 16);
  const again = await fetchFile(port, token, track.id, track.version, "&q=320", {range: "bytes=0-15"});
  assert.equal(again.headers["content-range"], lossy.headers["content-range"]);
  assert.equal(rendition.encodes, before + 1);

  const rejected = await fetchFile(port, token, track.id, track.version, "&q=64");
  assert.equal(rejected.status, 400);
  const subtitle = await fetchFile(port, token, sub.id, sub.version, "&q=320");
  assert.equal(subtitle.status, 200);
  assert.equal(subtitle.body.toString(), "WEBVTT\n");
  assert.equal(subtitle.headers["x-mimi-rate"], undefined);

  const missing = process.env.MIMI_FFMPEG;
  process.env.MIMI_FFMPEG = path.join(root, "missing-ffmpeg.exe");
  const fresh = path.join(root, "other.wav");
  await fs.writeFile(fresh, wav());
  await library.refresh();
  const other = [...library.files.values()].find(file => file.name === "other.wav");
  const fallback = await fetchFile(port, token, other.id, other.version, "&q=192", {range: "bytes=0-3"});
  assert.equal(fallback.status, 206);
  assert.equal(fallback.headers["x-mimi-rate"], "0");
  assert.equal(String(fallback.headers["content-range"]).endsWith("/" + other.size), true);
  if (missing == null) delete process.env.MIMI_FFMPEG; else process.env.MIMI_FFMPEG = missing;

  await fs.writeFile(audio, wav(2));
  await library.refresh();
  const stale = await fetchFile(port, token, track.id, track.version, "&q=320");
  assert.equal(stale.status, 412);
});

test("lossy sources at or under the tier pass through; lossless always encodes", () => {
  assert.equal(rendition.passes({codec: "mp3", bitRate: 320000}, 320), true);
  assert.equal(rendition.passes({codec: "mp3", bitRate: 128000}, 320), true);
  assert.equal(rendition.passes({codec: "mp3", bitRate: 320000}, 192), false);
  assert.equal(rendition.passes({codec: "flac", bitRate: 900000}, 320), false);
  assert.equal(rendition.passes({codec: "alac", bitRate: 200000}, 320), false);
  assert.equal(rendition.passes({codec: "pcm_s16le", bitRate: 1411200}, 320), false);
  assert.equal(rendition.passes({codec: "aac", bitRate: null}, 320), false);
});

test("sample rates map to the nearest MP3 family", () => {
  assert.equal(rendition.targetRate(44100), null);
  assert.equal(rendition.targetRate(48000), null);
  assert.equal(rendition.targetRate(88200), 44100);
  assert.equal(rendition.targetRate(176400), 44100);
  assert.equal(rendition.targetRate(96000), 48000);
  assert.equal(rendition.targetRate(192000), 48000);
});
