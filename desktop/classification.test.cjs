"use strict";

const test = require("node:test");
const assert = require("node:assert/strict");
const fs = require("node:fs/promises");
const path = require("node:path");
const { once } = require("node:events");
const { execFile } = require("node:child_process");
const { promisify } = require("node:util");
const { createHash } = require("node:crypto");
const { Library, startServer } = require("./server.cjs");
const { Classification } = require("./classification.cjs");

const run = promisify(execFile);
const origin = "abc123".repeat(4);
const token = "classification-fixture-token";

async function fixture(t) {
  const base = path.resolve(__dirname,"..",".local");
  await fs.mkdir(base,{recursive:true});
  const directory = await fs.mkdtemp(path.join(base,"classification-test-"));
  t.after(async () => {
    const target = await fs.realpath(directory);
    const relative = path.relative(await fs.realpath(base),target);
    assert.match(relative,/^classification-test-[^\\/]+$/);
    await fs.rm(target,{recursive:true,force:true});
  });
  return directory;
}

test("authenticated classification refreshes independently and keeps assignments on folder moves", async t => {
  const directory = await fixture(t);
  const mediaRoot = path.join(directory,"media");
  const original = path.join(mediaRoot,"RJ90000001 原名"), renamed = path.join(mediaRoot,"RJ90000001 新名");
  await fs.mkdir(original,{recursive:true});
  await fs.writeFile(path.join(original,"audio.wav"),"one");
  const file = path.join(directory,"分类.json");
  const library = new Library(mediaRoot,origin,"",file);
  await library.refresh();
  const originalCatalog = library.catalog.etag;
  const originalId = library.catalog.projects[0].id;
  const server = startServer(library,token,0);
  await once(server,"listening");
  t.after(() => new Promise(resolve => { server.close(resolve);server.closeAllConnections(); }));
  const address = `http://127.0.0.1:${server.address().port}/v1/classification`;
  const get = (extra = {},method = "GET") => fetch(address,{method,headers:{authorization:"Bearer "+token,...extra},signal:AbortSignal.timeout(5000)});
  assert.equal((await fetch(address)).status,401);
  assert.equal((await get({},"POST")).status,405);
  const empty = await get();
  assert.equal(empty.status,200);
  assert.deepEqual(await empty.json(),{schema:1,origin,mergedContentTags:true,facets:[
    {id:"topic",label:"内容标签",match:"all",values:{}},{id:"cv",label:"CV",values:{}},
    {id:"series",label:"IP／系列",values:{}}
  ],works:{}});
  const document = {schema:1, facets:[{id:"topic",label:"玩法",match:"all",values:{sleep:"伴眠",daily:"日常陪伴"}},
    {id:"cv",label:"CV",values:{first:"晴",second:"葵"}}],
    works:{[originalId]:{number:"RJ90000001",facets:{topic:["sleep","daily"],cv:["first","second"]}}}};
  await fs.writeFile(file,JSON.stringify(document));
  const response = await get({"accept-encoding":"gzip"});
  assert.equal(response.status,200);
  assert.equal(response.headers.get("content-encoding"),"gzip");
  const etag = response.headers.get("etag");
  const payload = await response.json();
  assert.equal(payload.facets[0].match,"all");
  assert.equal(Object.hasOwn(payload.facets[1],"match"),false);
  assert.deepEqual(payload.works[originalId],{topic:["daily","sleep"],cv:["first","second"]});
  assert.equal(JSON.stringify(payload).includes("RJ90000001"),false);
  assert.equal((await get({"if-none-match":etag})).status,304);
  const head = await get({},"HEAD");
  assert.equal(head.status,200);
  assert.equal(head.headers.get("etag"),etag);
  assert.equal(await head.text(),"");

  document.facets[0].values.sleep = "入睡陪伴";
  const nextFile = file+".next";
  await fs.writeFile(nextFile,JSON.stringify(document));
  await fs.rename(nextFile,file);
  const changed = await get({"if-none-match":etag});
  assert.equal(changed.status,200);
  assert.notEqual(changed.headers.get("etag"),etag);
  assert.equal((await changed.json()).facets[0].values.sleep,"入睡陪伴");
  assert.equal(library.catalog.etag,originalCatalog);
  assert.deepEqual(library.metrics,{requests:0,audioBytes:0,subtitleBytes:0});

  document.facets[0].match = "any";
  await fs.writeFile(file,JSON.stringify(document));
  const changedMode = await get({"if-none-match":changed.headers.get("etag")});
  assert.equal(changedMode.status,200);
  assert.equal((await changedMode.json()).facets[0].match,"any");
  document.facets[0].match = "invalid";
  await fs.writeFile(file,JSON.stringify(document));
  assert.equal((await get()).status,503);

  await fs.writeFile(file,"{");
  assert.equal((await get()).status,503);
  delete document.facets[0].match;
  document.facets[0].label = "题材";
  await fs.writeFile(file,JSON.stringify(document));
  await fs.rename(original,renamed);
  await library.refresh();
  const renamedId = library.catalog.projects[0].id;
  assert.notEqual(renamedId,originalId);
  const moved = await get();
  const legacy = await moved.json();
  assert.equal(legacy.facets[0].label,"题材");
  assert.equal(Object.hasOwn(legacy.facets[0],"match"),false);
  assert.deepEqual(legacy.works,{[renamedId]:{topic:["daily","sleep"],cv:["first","second"]}});

  const duplicate = path.join(mediaRoot,"RJ90000001 另一个文件夹");
  await fs.mkdir(duplicate);
  await fs.writeFile(path.join(duplicate,"audio.wav"),"two");
  await library.refresh();
  assert.deepEqual((await (await get()).json()).works,{});
});

test("CLI previews title, track and folder aliases, then applies only unassigned dimensions", async t => {
  const directory = await fixture(t);
  const mediaRoot = path.join(directory,"media");
  const asmr = path.join(mediaRoot,"Radio Drama","RJ90000020 涼しい朝 （CV：晴／葵）");
  const other = path.join(mediaRoot,"no-series","RJ90000021 whispered");
  await fs.mkdir(asmr,{recursive:true});
  await fs.mkdir(other,{recursive:true});
  await fs.writeFile(path.join(asmr,"02 耳かき.wav"),"one");
  await fs.writeFile(path.join(other,"audio.wav"),"two");
  const file = path.join(directory,"分类.json"), catalog = path.join(directory,"目录.json");
  const library = new Library(mediaRoot,origin);
  await library.refresh();
  const id = library.catalog.projects.find(work => work.name.startsWith("RJ90000020")).id;
  const otherId = library.catalog.projects.find(work => work.name.startsWith("RJ90000021")).id;
  const descriptions = JSON.parse(library.catalog.raw);
  descriptions.projects.find(work => work.id === id).description = "潮騒と台詞 CV: 架空人物";
  descriptions.projects.find(work => work.id === otherId).description = "潮騒・private-work-notes\n声優：澪\n物語の台詞 CV: 架空人物";
  await fs.writeFile(catalog,JSON.stringify(descriptions));
  const document = {schema:1,facets:[{id:"series",label:"IP／系列",values:{touhou:"东方 Project"}},
    {id:"cv",label:"CV",values:{}},{id:"sound",label:"声音内容",values:{ear:"采耳",whisper:"耳语"}},
    {id:"topic",label:"题材",values:{relax:"伴眠",script:"剧情",coast:"海边"}}],
    works:{[id]:{facets:{topic:["script"]}}},rules:[
      {facet:"series",value:"touhou",aliases:["Radio Drama","东方 Project"]},
      {facet:"sound",value:"ear",aliases:["耳かき","采耳","採耳"]},
      {facet:"sound",value:"whisper",aliases:["whisper"]},
      {facet:"topic",value:"relax",aliases:["涼しい朝"]},
      {facet:"topic",value:"coast",aliases:["潮騒"]}
    ]};
  const before = JSON.stringify(document);
  await fs.writeFile(file,before);
  const cli = (...args) => run(process.execPath,[path.join(__dirname,"classification.cjs"),"--file",file,...args]);
  const preview = JSON.parse((await cli("--catalog",catalog)).stdout);
  assert.deepEqual({applied:preview.applied,works:preview.works,changed:preview.changed},{applied:false,works:2,changed:2});
  assert.equal(await fs.readFile(file,"utf8"),before);
  const first = preview.changes.find(work => work.id === id);
  const second = preview.changes.find(work => work.id === otherId);
  assert.deepEqual(first.facets.series,["touhou"]);
  assert.deepEqual(first.facets.sound,["ear"]);
  assert.equal(first.facets.topic,undefined);
  assert.equal(first.facets.cv.length,2);
  assert.deepEqual(first.labels.cv,["晴","葵"]);
  assert.deepEqual(second.facets.topic,["coast"]);
  assert.deepEqual(second.labels.cv,["澪"]);
  assert.equal(second.facets.sound,undefined);
  assert.deepEqual((JSON.parse((await cli("--root",mediaRoot)).stdout)).changes,[first]);
  assert.deepEqual((JSON.parse((await cli("--catalog",catalog,"--apply")).stdout)).changes,preview.changes);
  const after = JSON.parse(await fs.readFile(file,"utf8"));
  assert.deepEqual(after.works[id].facets.topic,["script"]);
  assert.deepEqual(Object.values(after.facets.find(facet => facet.id === "cv").values).sort(),["晴","澪","葵"].sort());
  const published = await new Classification(file).snapshot(origin,descriptions.projects);
  assert.equal(JSON.stringify(after).includes("private-work-notes"),false);
  assert.equal(published.raw.toString().includes("private-work-notes"),false);
  const timestamp = (await fs.stat(file)).mtimeMs;
  assert.equal(JSON.parse((await cli("--catalog",catalog,"--apply")).stdout).changed,0);
  assert.equal((await fs.stat(file)).mtimeMs,timestamp);
});

test("CLI merges individual judgments by label without applying keyword rules", async t => {
  const directory = await fixture(t);
  const file = path.join(directory,"classifications.json");
  const catalogue = path.join(directory,"catalogue.json");
  const judgmentFile = path.join(directory,"judgments.json");
  const first = "abcdefabcdefabcdefabcdef";
  const second = "fedcbafedcbafedcbafedcba";
  const projects = [
    {id:first,name:"RJ90000010 既有作品",tracks:[]},
    {id:second,name:"RJ90000011 关键词",tracks:[]}
  ];
  await fs.writeFile(catalogue,JSON.stringify({origin,projects}));
  await fs.writeFile(file,JSON.stringify({
    schema:1,facets:[{id:"topic",label:"玩法",match:"all",values:{existing:"已确认",excluded:"关键词分类"}},
      {id:"cv",label:"CV",values:{}}],
    works:{[first]:{facets:{topic:["existing"]}}},
    rules:[{facet:"topic",value:"excluded",aliases:["关键词"]}]
  }));
  const judgments = [
    {id:first,labels:{topic:["人工复核的候选"],cv:["声优甲"]}},
    {id:second,labels:{topic:["机器人女仆","主仆","主仆"]}}
  ];
  await fs.writeFile(judgmentFile,JSON.stringify(judgments));
  const args = [path.join(__dirname,"classification.cjs"),"--file",file,"--catalog",catalogue,
    "--judgments",judgmentFile];
  const draft = JSON.parse((await run(process.execPath,args)).stdout);
  assert.deepEqual(draft.changes.map(change=>change.labels),[
    {topic:["人工复核的候选"],cv:["声优甲"]},{topic:["机器人女仆","主仆"]}
  ]);
  assert.equal(Object.keys(JSON.parse(await fs.readFile(file,"utf8")).works).length,1);
  await run(process.execPath,[...args,"--apply"]);
  const wire = JSON.parse((await new Classification(file).snapshot(origin,projects)).raw);
  assert.deepEqual(wire.works[first].topic.map(id=>wire.facets[0].values[id]),["已确认","人工复核的候选"]);
  assert.deepEqual(wire.works[second].topic.map(id=>wire.facets[0].values[id]).sort(),["机器人女仆","主仆"].sort());
  assert.equal(wire.facets[0].match,"all");
  assert.equal(JSON.parse((await run(process.execPath,args)).stdout).changed,0);
});

test("merged content tags canonicalize old phone edits and judgments, preserving manual removals", async t => {
  const directory = await fixture(t);
  const file = path.join(directory,"classifications.json");
  const catalogue = path.join(directory,"catalogue.json");
  const judgments = path.join(directory,"judgments.json");
  const workId = "d".repeat(24), clientId = "e".repeat(32);
  const projects = [{id:workId,name:"作品",tracks:[]}];
  const labelId = label => "label-"+createHash("sha256").update(label).digest("hex").slice(0,24);
  const oldLabel = "轻声细语", oldId = labelId(oldLabel), newId = labelId("耳语");
  const otherId = labelId("采耳");
  const classification = new Classification(file);
  const edit = (seq,facet,value,label,present) => ({seq,workId,facet,value,label,present});
  const apply = changes => classification.apply(origin,projects,{origin,clientId,changes});

  // An old phone can be the first writer to a new library.
  const first = await apply([edit(1,"sound",newId,"耳语",true)]);
  assert.deepEqual(first.body.rejected,[]);
  assert.deepEqual(first.body.classification.works[workId],{topic:[newId]});
  const doc = JSON.parse(await fs.readFile(file,"utf8"));
  assert.deepEqual(doc.facets.map(facet => facet.id),["topic","cv","series"]);
  assert.equal(doc.mergedContentTags,true);
  doc.contentTagAliases = {[oldId]:newId};
  await fs.writeFile(file,JSON.stringify(doc));

  const batch = [edit(2,"sound",oldId,oldLabel,false),edit(3,"topic","unknown","未知",true)];
  const removed = await apply(batch);
  assert.deepEqual(removed.body.rejected,[{seq:3,reason:"invalid_tag"}]);
  assert.deepEqual(Object.keys(removed.body.classification.works),[]);
  assert.deepEqual(removed.body.classification.contentTagAliases,{[oldId]:newId});
  assert.deepEqual((await apply(batch)).body,removed.body);
  const persisted = JSON.parse(await fs.readFile(file,"utf8"));
  assert.deepEqual(persisted.works[workId].manual,{topic:{[newId]:false}});

  await fs.writeFile(catalogue,JSON.stringify({projects}));
  await fs.writeFile(judgments,JSON.stringify([{id:workId,labels:{
    sound:[oldLabel,"采耳"],topic:["耳语","采耳"]
  }}]));
  const cli = async () => JSON.parse((await run(process.execPath,[path.join(__dirname,"classification.cjs"),
    "--file",file,"--catalog",catalogue,"--judgments",judgments,"--apply"])).stdout);
  assert.deepEqual((await cli()).changes[0].labels,{topic:["采耳"]});
  assert.equal((await cli()).changed,0);
  assert.deepEqual(JSON.parse(await fs.readFile(file,"utf8")).facets[0].values,{[newId]:"耳语",[otherId]:"采耳"});

  const restored = await apply([edit(4,"topic",oldId,oldLabel,true)]);
  assert.deepEqual(restored.body.classification.works[workId].topic,[newId,otherId].sort());
  const renamedId = labelId("耳边轻语");
  const renamed = JSON.parse(await fs.readFile(file,"utf8"));
  renamed.contentTagAliases[renamedId] = newId;
  renamed.works = {};
  await fs.writeFile(file,JSON.stringify(renamed));
  await fs.writeFile(judgments,JSON.stringify([{id:workId,labels:{topic:["耳边轻语"],sound:[oldLabel,"耳语"]}}]));
  assert.deepEqual((await cli()).changes[0].labels,{topic:["耳语"]});
  assert.deepEqual(JSON.parse(await fs.readFile(file,"utf8")).works[workId].facets,{topic:[newId]});

  renamed.contentTagAliases[renamedId] = "missing";
  await fs.writeFile(file,JSON.stringify(renamed));
  await assert.rejects(new Classification(file).snapshot(origin,projects),/内容标签别名引用/);

  await fs.writeFile(file,JSON.stringify({schema:1,works:{},facets:[
    {id:"topic",label:"自定主题",values:{a:"耳语"}},{id:"sound",label:"自定声音",values:{b:"耳语"}},
    {id:"cv",label:"配音",values:{}},{id:"series",label:"系列",values:{}}
  ]}));
  await fs.writeFile(judgments,JSON.stringify([{id:workId,labels:{topic:["耳语"],sound:["耳语"]}}]));
  assert.deepEqual((await cli()).changes[0].facets,{topic:["a"],sound:["b"]});
  const custom = await apply([edit(1,"sound","b","耳语",false)]);
  assert.deepEqual(custom.body.classification.works[workId],{topic:["a"]});
});

test("phone edits merge per tag across batch judgments, retries and folder moves", async t => {
  const directory = await fixture(t);
  const media = path.join(directory,"media");
  const original = path.join(media,"RJ90000031 旧名"), renamed = path.join(media,"RJ90000031 新名");
  const file = path.join(directory,"classifications.json");
  const catalogue = path.join(directory,"catalogue.json");
  const judgmentFile = path.join(directory,"judgments.json");
  await fs.mkdir(original,{recursive:true});
  await fs.writeFile(path.join(original,"track.wav"),"original-audio");
  let library = new Library(media,origin,"",file);
  await library.refresh();
  const id = library.catalog.projects[0].id;
  const indexTag = library.catalog.etag;
  const document = {
    schema:1,facets:[{id:"topic",label:"玩法",match:"all",values:{nature:"Nature",sleep:"伴眠",routine:"日常"}},
      {id:"cv",label:"CV",values:{aoi:"葵"}}],
    works:{[id]:{number:"RJ90000031",facets:{topic:["nature","sleep"],cv:["aoi"]}}}
  };
  await fs.writeFile(file,JSON.stringify(document));
  let server = startServer(library,token,0);
  await once(server,"listening");
  const stop = () => new Promise(resolve => { server.close(resolve);server.closeAllConnections(); });
  t.after(stop);

  const base = () => `http://127.0.0.1:${server.address().port}/v1/classification`;
  const get = extra => fetch(base(),{headers:{authorization:"Bearer "+token,...extra},signal:AbortSignal.timeout(5000)});
  const phone = "a".repeat(32), tablet = "b".repeat(32);
  const post = (changes,clientId = phone,extra = {}) => fetch(base()+"/edits",{
    method:"POST",headers:{authorization:"Bearer "+token,"content-type":"application/json",...extra.headers},
    body:extra.body ?? JSON.stringify({origin,clientId,changes}),duplex:extra.duplex,signal:AbortSignal.timeout(5000)
  });
  const edit = (seq,value,label,present,extra = {}) => ({seq,workId:id,facet:"topic",value,label,present,...extra});
  const customLabel = "私有标签";
  const custom = "label-"+createHash("sha256").update(customLabel).digest("hex").slice(0,24);
  const first = [edit(1,"nature","ＮＡＴＵＲＥ",false),edit(2,custom,customLabel,true),
    edit(3,"nature","Nature",true,{workId:"0".repeat(24)}),edit(4,"nature","Nature",true,{facet:"missing"})];
  const initial = await get();
  await initial.json();
  assert.equal((await post(first,phone,{headers:{authorization:""}})).status,401);
  assert.equal((await fetch(base()+"/edits",{headers:{authorization:"Bearer "+token}})).status,405);
  assert.equal((await post([first[1],first[0]])).status,400);
  assert.equal((await post([],phone,{body:JSON.stringify({origin:"0".repeat(24),clientId:phone,changes:first})})).status,409);
  assert.equal((await post([],phone,{body:"x".repeat(65537)})).status,413);
  const stream = new ReadableStream({start(controller) {
    controller.enqueue(new Uint8Array(60000));
    controller.enqueue(new Uint8Array(6000));
    controller.close();
  }});
  assert.equal((await post([],phone,{body:stream,duplex:"half"})).status,413);

  await fs.writeFile(file+".lock","another writer");
  assert.equal((await post(first)).status,503);
  assert.deepEqual(JSON.parse(await fs.readFile(file,"utf8")),document);
  await fs.unlink(file+".lock");
  const written = await post(first,phone,{headers:{"accept-encoding":"gzip"}});
  assert.equal(written.status,200);
  assert.equal(written.headers.get("content-encoding"),"gzip");
  assert.notEqual(written.headers.get("etag"),initial.headers.get("etag"));
  const {ack,classification,rejected} = await written.json();
  assert.equal(ack,4);
  assert.deepEqual(rejected,[{seq:3,reason:"work_not_found"},{seq:4,reason:"invalid_tag"}]);
  assert.deepEqual(classification.works[id],{topic:[custom,"sleep"].sort(),cv:["aoi"]});
  assert.equal(classification.facets[0].values[custom],customLabel);
  assert.equal(classification.facets.some(facet => facet.id === "missing"),false);
  assert.deepEqual(Object.keys(classification).sort(),["facets","origin","schema","works"]);
  assert.equal((await get({"if-none-match":written.headers.get("etag")})).status,304);

  await fs.writeFile(catalogue,library.catalog.raw);
  await fs.writeFile(judgmentFile,JSON.stringify([{id,labels:{topic:[" ＮＡＴＵＲＥ ","日常","女仆"]}}]));
  const result = JSON.parse((await run(process.execPath,[path.join(__dirname,"classification.cjs"),"--file",file,
    "--catalog",catalogue,"--judgments",judgmentFile,"--apply"])).stdout);
  assert.deepEqual(result.changes[0].labels,{topic:["日常","女仆"]});
  const merged = await (await get()).json();
  assert.deepEqual(merged.works[id].topic.map(value => merged.facets[0].values[value]).sort(),
    [customLabel,"伴眠","日常","女仆"].sort());
  const authorFile = JSON.parse(await fs.readFile(file,"utf8"));
  assert.deepEqual(authorFile.works[id].manual.topic,{nature:false,[custom]:true});
  assert.equal(library.catalog.etag,indexTag);
  assert.deepEqual(library.metrics,{requests:0,audioBytes:0,subtitleBytes:0});

  await fs.rename(original,renamed);
  await library.refresh();
  const moved = library.catalog.projects[0].id;
  assert.notEqual(moved,id);
  const fromTablet = await (await post([edit(1,"nature","Nature",true)],tablet)).json();
  assert.equal(fromTablet.ack,1);
  assert.ok(fromTablet.classification.works[moved].topic.includes("nature"));
  assert.equal(Object.hasOwn(fromTablet.classification.works,id),false);

  await stop();
  library = new Library(media,origin,"",file);
  await library.refresh();
  server = startServer(library,token,0);
  await once(server,"listening");
  const replay = await (await post(first)).json();
  assert.equal(replay.ack,4);
  assert.deepEqual(replay.rejected,rejected);
  assert.deepEqual(replay.classification,fromTablet.classification);
  const later = await (await post([edit(5,"nature","Nature",false)])).json();
  assert.equal(later.ack,5);
  assert.equal(later.classification.works[moved].topic.includes("nature"),false);

  const unplugged = path.join(directory,"unplugged");
  await fs.rename(renamed,unplugged);
  await library.refresh();
  const soundLabel = "雨声";
  const sound = "label-"+createHash("sha256").update(soundLabel).digest("hex").slice(0,24);
  const offline = await (await post([edit(6,sound,soundLabel,true,{facet:"sound"})])).json();
  assert.equal(offline.ack,6);
  assert.deepEqual(offline.rejected,[]);
  assert.deepEqual(offline.classification.works,{});
  assert.deepEqual(offline.classification.facets.find(facet => facet.id === "sound"),
    {id:"sound",label:"声音内容",values:{[sound]:soundLabel}});
  await fs.rename(unplugged,renamed);
  await library.refresh();
  assert.deepEqual((await (await get()).json()).works[moved].sound,[sound]);
  assert.equal(await fs.readFile(path.join(renamed,"track.wav"),"utf8"),"original-audio");
});
