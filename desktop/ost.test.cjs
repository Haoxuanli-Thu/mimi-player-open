"use strict";

const assert = require("node:assert/strict");
const { once } = require("node:events");
const fs = require("node:fs/promises");
const os = require("node:os");
const path = require("node:path");
const test = require("node:test");
const { Library, startServer } = require("./server.cjs");

function flacFixture(title, sampleRate = 48000, samples = 96000) {
  const streamInfo = Buffer.alloc(34);
  streamInfo.writeBigUInt64BE((BigInt(sampleRate) << 44n) | BigInt(samples), 10);
  const tag = Buffer.from("TITLE=" + title);
  const comments = Buffer.alloc(12 + tag.length);
  comments.writeUInt32LE(1, 4);
  comments.writeUInt32LE(tag.length, 8);
  tag.copy(comments, 12);
  const streamHeader = Buffer.from([0, 0, 0, streamInfo.length]);
  const commentHeader = Buffer.from([128 | 4, 0, 0, comments.length]);
  return Buffer.concat([Buffer.from("fLaC"), streamHeader, streamInfo, commentHeader, comments, Buffer.alloc(128)]);
}

test("OST assets index user-selected folders, namespaced IDs, track tags, durations and authenticated file ranges", async t => {
  const fixture = await fs.mkdtemp(path.join(os.tmpdir(), "mimi-ost-test-"));
  t.after(() => fs.rm(fixture, { recursive: true, force: true }));
  const archive = path.join(fixture, "private");
  const ostRoot = path.join(fixture, "music");
  const ambientRoot = path.join(fixture, "ambient");
  const game = "Seaside Radio";
  const tune = "01_Harbour.flac";
  const album = path.join(ostRoot, game);
  const directories = [path.join(archive, game), album, path.join(ostRoot, "Morning Ferry"), path.join(ambientRoot, "Rain")];
  const coverBytes = Buffer.from("synthetic artwork fixture");
  const trackBytes = flacFixture("Harbour");
  for (const directory of directories) {
    await fs.mkdir(directory, { recursive: true });
    await fs.writeFile(path.join(directory, tune), trackBytes);
  }
  await fs.writeFile(path.join(album, "cover.jpg"), coverBytes);
  const library = new Library(archive, "a".repeat(24), "", "", { ostRoot, ambientRoot });
  assert.equal(await library.refresh(), 4);
  const [privateWork, ...publicWorks] = library.catalog.projects;
  assert.equal(privateWork.kind, "asmr");
  assert.strictEqual(library.catalog.privateProjects[0], privateWork);
  assert.equal(library.catalog.privateProjects.length, 1);
  const summer = publicWorks.find(album => album.game === game);
  assert.ok(summer);
  assert.equal(summer.name, game);
  assert.equal(summer.kind, "ost");
  assert.notEqual(summer.id, privateWork.id);
  assert.notEqual(summer.tracks[0].id, privateWork.tracks[0].id);
  assert.equal(summer.tracks[0].sourceId, privateWork.tracks[0].sourceId);
  assert.equal(summer.tracks[0].title, "Harbour");
  assert.equal(summer.tracks[0].duration, 2000);
  assert.deepEqual(summer.tracks[0].subtitles, []);
  assert.equal(publicWorks.find(album => album.name === "Morning Ferry").cover, null);
  assert.equal(publicWorks.find(album => album.name === "Rain").kind, "ambient");
  const before = library.catalog.etag;
  await library.refresh();
  assert.equal(library.catalog.etag, before);

  const token = "72".repeat(32);
  const server = startServer(library, token, 0);
  t.after(() => server.close());
  await once(server, "listening");
  const base = "http://127.0.0.1:" + server.address().port + "/v1/files/";
  const cover = summer.cover;
  const coverUrl = new URL(base + cover.id);
  coverUrl.searchParams.set("v", cover.version);
  let response = await fetch(coverUrl);
  assert.equal(response.status, 401);
  await response.arrayBuffer();
  const headers = { authorization: "Bearer " + token, range: "bytes=0-7" };
  response = await fetch(coverUrl, { headers });
  assert.equal(response.status, 206);
  assert.deepEqual(Buffer.from(await response.arrayBuffer()), coverBytes.subarray(0, 8));
  const track = summer.tracks[0];
  const audioUrl = new URL(base + track.id);
  audioUrl.searchParams.set("v", track.version);
  response = await fetch(audioUrl, { headers });
  assert.equal(response.status, 206);
  assert.deepEqual(Buffer.from(await response.arrayBuffer()), trackBytes.subarray(0, 8));
});
