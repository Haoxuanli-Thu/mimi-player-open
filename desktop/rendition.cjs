"use strict";

const fs = require("node:fs");
const fsp = fs.promises;
const path = require("node:path");
const os = require("node:os");
const {spawn} = require("node:child_process");

const RATES = new Set([128, 192, 320]);
const AUDIO = new Set("mp3 flac wav wave aiff aif alac ape wv ogg oga opus m4a aac wma".split(" "));
// Rates MP3 can carry unchanged. Others go to the nearest family: 88.2 kHz to 44.1, 96 kHz to 48.
const KEEPS = new Set([8000, 11025, 12000, 16000, 22050, 24000, 32000, 44100, 48000]);
const LOSSLESS = new Set(["flac", "alac", "ape", "wavpack", "tta", "tak", "mlp", "truehd"]);
const probes = new Map();
const CACHE_LIMIT = 512 * 1024 * 1024;

const jobs = new Map();
const readers = new Set();
let lane = Promise.resolve();
let encodes = 0;

function parseQuality(raw) {
  if (raw == null || raw === "" || raw === "0") return 0;
  const rate = Number(raw);
  return RATES.has(rate) ? rate : null;
}

function isAudio(format) {
  return AUDIO.has(format);
}

function cacheDir() {
  return path.join(process.env.LOCALAPPDATA || os.tmpdir(), "MIMIRemote", "renditions");
}

function ffmpegBin() {
  if (process.env.MIMI_FFMPEG) return fs.existsSync(process.env.MIMI_FFMPEG) ? process.env.MIMI_FFMPEG : null;
  const candidates = [path.join(cacheDir(), "..", "ffmpeg", "bin", "ffmpeg.exe"), "ffmpeg"];
  for (const candidate of candidates) {
    if (candidate === "ffmpeg" || fs.existsSync(candidate)) return candidate;
  }
  return null;
}

function run(bin, args) {
  return new Promise((resolve, reject) => {
    const child = spawn(bin, args, {windowsHide: true, stdio: ["ignore", "ignore", "pipe"]});
    let error = "";
    child.stderr.on("data", chunk => { error = (error + chunk).slice(-2000); });
    child.on("error", reject);
    child.on("close", code => code === 0 ? resolve() : reject(new Error(error || ("ffmpeg " + code))));
  });
}

/** Codec, sample rate, channels and bitrate of the first audio stream; nulls when unknown. */
async function probeStream(bin, source) {
  const probe = path.join(path.dirname(bin), process.platform === "win32" ? "ffprobe.exe" : "ffprobe");
  if (!fs.existsSync(probe)) return {codec: null, rate: null, channels: null, bitRate: null};
  const text = await new Promise(resolve => {
    const child = spawn(probe, ["-v", "error", "-select_streams", "a:0",
      "-show_entries", "stream=codec_name,sample_rate,channels,bit_rate:format=bit_rate",
      "-of", "default=noprint_wrappers=1", source], {windowsHide: true, stdio: ["ignore", "pipe", "ignore"]});
    let out = "";
    child.stdout.on("data", chunk => { out += chunk; });
    child.on("close", () => resolve(out));
    child.on("error", () => resolve(""));
  });
  const fields = {};
  for (const line of text.split(/\r?\n/)) {
    const at = line.indexOf("=");
    if (at > 0 && !(line.slice(0, at) in fields)) fields[line.slice(0, at)] = line.slice(at + 1).trim();
  }
  const number = value => { const n = Number(value); return Number.isFinite(n) && n > 0 ? n : null; };
  return {codec: fields.codec_name || null, rate: number(fields.sample_rate),
    channels: number(fields.channels), bitRate: number(fields.bit_rate)};
}

function targetRate(rate) {
  if (!rate || KEEPS.has(rate)) return null;
  return rate % 11025 === 0 ? 44100 : rate > 48000 || rate % 8000 === 0 ? 48000 : 44100;
}

/** A lossy source at or below the requested bitrate goes out as it is: re-encoding only loses detail. */
function passes(info, quality) {
  if (!info.codec || LOSSLESS.has(info.codec) || info.codec.startsWith("pcm_")) return false;
  return info.bitRate != null && info.bitRate <= quality * 1000 * 1.05;
}

function schedule(task) {
  const run = lane.then(task, task);
  lane = run.then(() => {}, () => {});
  return run;
}

async function trimCache(keep) {
  const dir = cacheDir();
  let entries = [];
  try { entries = await fsp.readdir(dir, {withFileTypes: true}); } catch { return; }
  const files = [];
  let total = 0;
  for (const entry of entries) {
    if (!entry.isFile()) continue;
    const filename = path.join(dir, entry.name);
    if (filename === keep || readers.has(filename)) continue;
    const stat = await fsp.stat(filename);
    total += stat.size;
    files.push({filename, size: stat.size, at: stat.mtimeMs});
  }
  files.sort((a, b) => a.at - b.at);
  for (const file of files) {
    if (total <= CACHE_LIMIT) break;
    await fsp.rm(file.filename, {force: true});
    total -= file.size;
  }
}

async function encode(source, dest, quality) {
  const bin = ffmpegBin();
  if (!bin) throw new Error("ffmpeg missing");
  const info = await probeStream(bin, source);
  const args = ["-y", "-i", source, "-map", "0:a:0", "-vn", "-c:a", "libmp3lame", "-b:a", quality + "k"];
  const rate = targetRate(info.rate);
  if (rate) args.push("-ar", String(rate));
  // MP3 carries at most two channels; surround sources fold down instead of failing.
  if (info.channels != null && info.channels > 2) args.push("-ac", "2");
  args.push("-f", "mp3", dest + ".part");
  await fsp.mkdir(path.dirname(dest), {recursive: true});
  await run(bin, args);
  await fsp.rename(dest + ".part", dest);
  encodes += 1;
  await trimCache(dest);
  const stat = await fsp.stat(dest);
  return {path: dest, size: stat.size};
}

async function materialize(source, version, quality) {
  const dest = path.join(cacheDir(), version + "-" + quality + ".mp3");
  try {
    const stat = await fsp.stat(dest);
    if (stat.size > 0) return {path: dest, size: stat.size};
  } catch {}
  const bin = ffmpegBin();
  if (bin) {
    let info = probes.get(version);
    if (!info) {
      info = await probeStream(bin, source);
      probes.set(version, info);
      if (probes.size > 4096) probes.delete(probes.keys().next().value);
    }
    if (passes(info, quality)) return {passthrough: true};
  }
  let job = jobs.get(dest);
  if (!job) {
    job = schedule(() => encode(source, dest, quality)).finally(() => jobs.delete(dest));
    jobs.set(dest, job);
  }
  try { return await job; }
  catch (error) {
    console.error("rendition failed", error.message);
    await fsp.rm(dest + ".part", {force: true});
    return null;
  }
}

function safeRange(value, size) {
  if (!value) return {start: 0, end: size - 1, status: 200};
  const match = /^bytes=(\d*)-(\d*)$/.exec(value);
  if (!match || (!match[1] && !match[2])) return null;
  const start = match[1] ? Number(match[1]) : Math.max(0, size - Number(match[2]));
  const end = match[1] && match[2] ? Math.min(size - 1, Number(match[2])) : size - 1;
  if (!Number.isSafeInteger(start) || !Number.isSafeInteger(end) || start < 0 || end < start || start >= size) return null;
  return {start, end, status: 206};
}

function sendFile(req, res, filename, size, rate, onBytes) {
  const range = safeRange(req.headers.range, size);
  if (!range) {
    res.writeHead(416, {"content-range": "bytes */" + size, "x-mimi-rate": String(rate)});
    return res.end();
  }
  const {start, end, status} = range;
  const headers = {
    "content-type": "application/octet-stream",
    "content-length": end - start + 1,
    "accept-ranges": "bytes",
    "cache-control": "private, no-store",
    "x-content-type-options": "nosniff",
    "x-mimi-rate": String(rate),
  };
  if (status === 206) headers["content-range"] = "bytes " + start + "-" + end + "/" + size;
  readers.add(filename);
  res.writeHead(status, headers);
  if (req.method === "HEAD") {
    readers.delete(filename);
    return res.end();
  }
  const stream = fs.createReadStream(filename, {start, end});
  stream.on("data", bytes => onBytes(bytes.length));
  stream.on("error", error => res.destroy(error));
  const done = () => readers.delete(filename);
  res.on("close", () => { stream.destroy(); done(); });
  stream.on("end", done);
  stream.pipe(res);
}

module.exports = {parseQuality, isAudio, materialize, sendFile, cacheDir, passes, targetRate, get encodes() { return encodes; }};
