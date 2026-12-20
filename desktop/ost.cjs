"use strict";

const fsp = require("node:fs/promises");
const path = require("node:path");

const ambientFormats = new Set(["aac", "flac", "m4a", "mp3", "ogg", "opus", "wav", "weba"]);
const MAX_ART = 15 * 1024 * 1024;
const SORT = new Intl.Collator("zh-CN", { numeric: true, sensitivity: "base" });
const COVER_NAME = /^(?:cover|folder|front|jacket|封面|表紙)\.(?:png|jpe?g|webp)$/iu;

function within(root, target) {
  const relative = path.relative(root, target);
  return Boolean(relative && relative !== ".." && !relative.startsWith(".." + path.sep) && !path.isAbsolute(relative));
}


async function readDirectories(directory) {
  try {
    return await fsp.readdir(directory, { withFileTypes: true });
  } catch (error) {
    if (error.code !== "ENOENT" && error.code !== "ENOTDIR") throw error;
    return [];
  }
}

async function safeChildDirectory(root, name) {
  const child = path.join(root, name);
  const entry = await fsp.lstat(child);
  if (!entry.isDirectory() || entry.isSymbolicLink()) return null;
  const target = await fsp.realpath(child);
  return within(root, target) ? target : null;
}

async function albumDirectories(root, kind) {
  if (!root) return [];
  const albums = [];
  const entries = await readDirectories(root);
  for (const entry of entries.filter(entry => entry.isDirectory()).sort((a, b) => SORT.compare(a.name, b.name))) {
    if (entry.name.startsWith(".")) continue;
    const directory = await safeChildDirectory(root, entry.name);
    if (directory) albums.push({ directory, key: entry.name, name: entry.name, game: entry.name, kind });
  }
  return albums;
}

async function readAt(fd, size, position) {
  const data = Buffer.allocUnsafe(size);
  const { bytesRead } = await fd.read(data, 0, size, position);
  return bytesRead === size ? data : null;
}

function vorbisTitle(bytes) {
  if (bytes.length < 8) return "";
  const vendorSize = bytes.readUInt32LE(0);
  let offset = 4 + vendorSize;
  if (offset + 4 > bytes.length) return "";
  const count = bytes.readUInt32LE(offset);
  offset += 4;
  for (let i = 0; i < count && offset + 4 <= bytes.length; i++) {
    const length = bytes.readUInt32LE(offset);
    offset += 4;
    if (offset + length > bytes.length) break;
    const text = bytes.toString("utf8", offset, offset + length);
    if (/^TITLE=/i.test(text)) return text.slice(6).trim();
    offset += length;
  }
  return "";
}

function embeddedPicture(bytes) {
  if (bytes.length < 32) return null;
  const mimeLength = bytes.readUInt32BE(4);
  if (mimeLength > 32 || mimeLength + 32 > bytes.length) return null;
  const mime = bytes.toString("ascii", 8, 8 + mimeLength);
  const format = { "image/jpeg": "jpg", "image/png": "png", "image/webp": "webp" }[mime];
  if (!format) return null;
  const descriptionLength = bytes.readUInt32BE(8 + mimeLength);
  const start = 32 + mimeLength + descriptionLength;
  if (start > bytes.length) return null;
  const size = bytes.readUInt32BE(start - 4);
  if (!size || start + size > bytes.length) return null;
  return { data: bytes.subarray(start, start + size), format, front: bytes.readUInt32BE(0) === 3 };
}

async function flacDetails(filename, size, needImage) {
  const fd = await fsp.open(filename, "r");
  try {
    const marker = await readAt(fd, 4, 0);
    if (marker?.toString("ascii") !== "fLaC") return null;
    let title = "", duration = 0, picture;
    let position = 4;
    for (let blocks = 0; blocks < 128; blocks++) {
      const header = await readAt(fd, 4, position);
      if (!header) break;
      position += 4;
      const type = header[0] & 127;
      const length = header.readUIntBE(1, 3);
      if (position + length > size) break;
      if (type === 0 && length === 34) {
        const stream = await readAt(fd, length, position);
        if (stream) {
          const rate = (stream[10] << 12) | (stream[11] << 4) | (stream[12] >> 4);
          const samples = (stream[13] & 15) * 0x100000000 + stream.readUInt32BE(14);
          if (rate) duration = Math.round(samples * 1000 / rate);
        }
      } else if (type === 4 && length <= 1024 * 1024) {
        const comments = await readAt(fd, length, position);
        if (comments) title = vorbisTitle(comments) || title;
      } else if (type === 6 && needImage && !picture?.front && length <= MAX_ART) {
        const block = await readAt(fd, length, position);
        if (block) picture = embeddedPicture(block) || picture;
      }
      position += length;
      if (header[0] & 128) break;
    }
    return { title, duration, picture };
  } finally {
    await fd.close();
  }
}

function findArtwork(album, entries) {
  const cover = entries.find(entry => entry.isFile() && COVER_NAME.test(entry.name));
  return cover ? { filename: path.join(album.directory, cover.name), root: album.directory } : null;
}

async function scanPublicAlbums({
  ostRoot, ambientRoot,
  metadata, sourceCache, previousSources, files, id, sourceId, publicRef,
}) {
  const projects = [];
  const albums = [...await albumDirectories(ostRoot, "ost"), ...await albumDirectories(ambientRoot, "ambient")];
  for (const album of albums) {
    const kind = album.kind || "ost";
    const albumKey = "mimi:" + kind + ":" + album.key;
    const tracks = [];
    const entries = (await readDirectories(album.directory)).sort((a, b) => SORT.compare(a.name, b.name));
    const artwork = findArtwork(album, entries);
    let picture;
    const walk = async (directory, entries, folder, depth) => {
      if (depth > 10) return;
      for (const entry of entries) {
        if (entry.name.startsWith(".") || entry.isSymbolicLink()) continue;
        const filename = path.join(directory, entry.name);
        if (entry.isDirectory()) {
          const nested = await safeChildDirectory(directory, entry.name);
          if (nested) {
            const children = (await readDirectories(nested)).sort((a, b) => SORT.compare(a.name, b.name));
            await walk(nested, children, folder ? folder + "/" + entry.name : entry.name, depth + 1);
          }
        } else if (entry.isFile()) {
          const format = path.extname(entry.name).slice(1).toLowerCase();
          if (!ambientFormats.has(format)) continue;
          const stat = await fsp.stat(filename);
          if (stat.size <= 0) continue;
          const relative = folder ? folder + "/" + entry.name : entry.name;
          const file = { path: filename, root: album.directory, relative, name: entry.name, format,
            id: id(albumKey + "/" + relative), size: stat.size, modified: Math.floor(stat.mtimeMs),
            version: id(String(stat.size) + ":" + stat.mtimeMs) };
          const key = file.id + ":" + file.version;
          let details;
          if (format === "flac") {
            details = metadata.previous.get(key) || await flacDetails(filename, stat.size, !artwork && !picture);
            if (!details) continue;
            metadata.next.set(key, details);
            if (details.picture && !picture) picture = details.picture;
          }
          const fingerprint = previousSources.get(key) || await sourceId(file);
          sourceCache.set(key, fingerprint);
          files.set(file.id, file);
          const filenameTitle = path.basename(entry.name, path.extname(entry.name)).replace(/^\d+[ ._、-]+/u, "");
          tracks.push({
            ...publicRef(file), sourceId: fingerprint, folder, subtitles: [],
            title: details?.title || filenameTitle, duration: details?.duration || 0,
          });
        }
      }
    };
    try {
      await walk(album.directory, entries, "", 0);
    } catch (error) {
      if (error.code !== "ENOENT" && error.code !== "ENOTDIR") throw error;
    }
    if (!tracks.length) continue;

    const coverId = id(albumKey + ":cover");
    let cover;
    if (artwork) {
      const stat = await fsp.lstat(artwork.filename).catch(error => {
        if (error.code !== "ENOENT") throw error;
        return null;
      });
      if (stat?.isFile() && stat.size > 0 && stat.size <= MAX_ART) {
        const format = path.extname(artwork.filename).slice(1).toLowerCase();
        cover = { id: coverId, path: artwork.filename, root: await fsp.realpath(artwork.root),
          name: "cover." + format, format, size: stat.size, modified: Math.floor(stat.mtimeMs),
          version: id(String(stat.size) + ":" + stat.mtimeMs) };
      }
    }
    if (!cover && picture) {
      cover = { id: coverId, name: "cover." + picture.format, format: picture.format, size: picture.data.length,
        modified: 0, version: id(picture.data), data: picture.data };
    }
    if (cover) files.set(cover.id, cover);
    const release = { id: id(albumKey), kind, name: album.name, cover: cover ? publicRef(cover) : null, tracks };
    if (kind === "ost") Object.assign(release, {
      game: album.game, category: "OST", series: album.game, albumOrder: album.albumOrder || 0,
    });
    projects.push(release);
  }
  return projects;
}

module.exports = { scanPublicAlbums, within };
