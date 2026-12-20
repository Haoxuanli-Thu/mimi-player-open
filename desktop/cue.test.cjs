"use strict";

const test = require("node:test");
const assert = require("node:assert/strict");
const os = require("node:os");
const path = require("node:path");
const fs = require("node:fs/promises");
const { Library } = require("./server.cjs");

test("CP932 CUE chapters share one file reference and retain stable IDs", async t => {
  const root = await fs.mkdtemp(path.join(os.tmpdir(),"mimi-cue-"));
  const audio = path.join(root,"音声.wav"), sheet = path.join(root,"disc.cue");
  const caption = path.join(root,"音声.cue02.mimi.zh.vtt");
  t.after(async () => {
    for (const file of [audio,sheet,caption]) await fs.rm(file,{force:true});
    await fs.rmdir(root);
  });
  const wav = Buffer.alloc(44+96000);
  wav.write("RIFF"); wav.writeUInt32LE(wav.length-8,4); wav.write("WAVEfmt ",8);
  wav.writeUInt32LE(16,16); wav.writeUInt16LE(1,20); wav.writeUInt16LE(1,22);
  wav.writeUInt32LE(16000,24); wav.writeUInt32LE(32000,28);
  wav.writeUInt16LE(2,32); wav.writeUInt16LE(16,34);
  wav.write("data",36); wav.writeUInt32LE(wav.length-44,40);
  await fs.writeFile(audio,wav);
  const library = new Library(root,"123456789012345678901234");
  const track = () => JSON.parse(library.catalog.raw).projects[0].tracks[0];
  await library.refresh();
  assert.equal(track().chapters,undefined);
  const physicalId = track().id;
  await fs.writeFile(sheet,Buffer.from("46494c45202289b990ba2e7761762220574156450a545241434b20303120415544494f0a5449544c45202293b193fc220a494e4445582030312030303a30303a30300a545241434b20303220415544494f0a5449544c452022967b95d2220a494e4445582030312030303a30323a33370a","hex"));
  await fs.writeFile(caption,"WEBVTT\n");
  await library.refresh();
  assert.equal(track().id,physicalId);
  assert.equal(library.files.size,2);
  assert.equal(track().subtitles[0].name,path.basename(caption));
  const chapters = track().chapters;
  assert.deepEqual(chapters.map(c=>[c.title,c.clipStart,c.clipEnd]),[["導入",0,2493],["本編",2493,undefined]]);
  assert.notEqual(chapters[0].id,chapters[1].id);
  await library.refresh();
  assert.deepEqual(track().chapters,chapters);
});
