"use strict";

const crypto = require("node:crypto");
const fs = require("node:fs/promises");
const path = require("node:path");
const { gzipSync } = require("node:zlib");
const { parseArgs } = require("node:util");

const ID = /^[a-f0-9]{24}$/;
const CLIENT_ID = /^[a-f0-9]{32}$/;
const FACET = /^[a-z][a-z0-9-]{0,31}$/;
const VALUE = /^[a-z0-9_-]{1,64}$/;
const NUMBER = /^(?:RJ|BJ|VJ)\d{5,}$/;
const MAX_BYTES = 8 * 1024 * 1024;
const MAX_DESCRIPTION_CHARS = 16_000;
const MAX_EDITS = 64;
const MAX_FACETS = 32;
const DIMENSIONS = [
  {id:"topic",label:"内容标签",match:"all"}, {id:"cv",label:"CV"}, {id:"series",label:"IP／系列"}
];
const LEGACY_DIMENSIONS = [
  {id:"topic",label:"玩法",match:"all"}, {id:"sound",label:"声音内容"}, ...DIMENSIONS.slice(1)
];
const digest = value => crypto.createHash("sha256").update(value).digest("hex").slice(0,24);
const normalize = value => value.normalize("NFKC").trim().toLowerCase();
const isObject = value => value != null && typeof value === "object" && !Array.isArray(value);
const validLabel = value => typeof value === "string" && !!value.trim() && value.length <= 96;
const validSequence = sequence => Number.isSafeInteger(sequence) && sequence > 0;
const emptyDocument = () => ({schema:1, mergedContentTags:true, facets:DIMENSIONS.map(facet => ({...facet,values:{}})), works:{}, rules:[]});
const labelId = label => "label-" + digest(normalize(label));
const facetId = (document,id) => document.mergedContentTags && id === "sound" ? "topic" : id;

function contentAlias(document, facet, value) {
  const aliases = document.contentTagAliases;
  return document.mergedContentTags && facet === "topic" && aliases && Object.hasOwn(aliases,value) ? aliases[value] : "";
}

function defaultFile() {
  return path.resolve(process.env.MIMI_CLASSIFICATION_FILE || path.join(process.env.LOCALAPPDATA || require("node:os").homedir(), "MIMIRemote", "classification.json"));
}

function validate(document) {
  const error = message => { throw new Error("分类清单格式有误 · " + message); };
  if (document?.schema !== 1 || !Array.isArray(document.facets) || document.facets.length > MAX_FACETS || !isObject(document.works)) {
    error("需要 schema、facets 和 works");
  }
  const dimensions = new Map();
  for (const facet of document.facets) {
    if (!isObject(facet) || typeof facet.id !== "string" || !FACET.test(facet.id) || dimensions.has(facet.id)
        || !validLabel(facet.label) || !isObject(facet.values)) error("分类维度");
    if (Object.hasOwn(facet,"match") && facet.match !== "all" && facet.match !== "any") error("匹配方式 " + facet.id);
    for (const [id,label] of Object.entries(facet.values)) {
      if (!VALUE.test(id) || !validLabel(label)) error("分类值 " + facet.id);
    }
    dimensions.set(facet.id,facet);
  }
  if (Object.hasOwn(document,"mergedContentTags") && typeof document.mergedContentTags !== "boolean") error("内容标签标记");
  if (document.mergedContentTags && (!dimensions.has("topic") || dimensions.has("sound"))) error("内容标签维度");
  if (Object.hasOwn(document,"contentTagAliases")) {
    if (!document.mergedContentTags || !isObject(document.contentTagAliases)) error("内容标签别名");
    const values = dimensions.get("topic").values;
    for (const [oldId,newId] of Object.entries(document.contentTagAliases)) {
      if (!VALUE.test(oldId) || typeof newId !== "string" || !Object.hasOwn(values,newId) ||
          (Object.hasOwn(values,oldId) && oldId !== newId)) error("内容标签别名引用");
    }
  }
  for (const [id,work] of Object.entries(document.works)) {
    if (!ID.test(id) || !isObject(work) || (work.number && !NUMBER.test(work.number))
        || (work.signature && !ID.test(work.signature)) || !isObject(work.facets)) error("作品归类 " + id);
    for (const [facet,values] of Object.entries(work.facets)) {
      const dimension = dimensions.get(facet);
      if (!dimension || !Array.isArray(values) || values.some(value => typeof value !== "string" || !Object.hasOwn(dimension.values,value))) {
        error("归类引用 " + facet);
      }
    }
    if (work.manual != null && !isObject(work.manual)) error("人工归类 " + id);
    for (const [facet,values] of Object.entries(work.manual || {})) {
      const dimension = dimensions.get(facet);
      if (!dimension || !isObject(values) || Object.entries(values).some(([value,present]) =>
        typeof present !== "boolean" || !Object.hasOwn(dimension.values,value))) error("人工归类引用 " + facet);
    }
  }
  if (document.editClients != null && !isObject(document.editClients)) error("分类同步进度");
  for (const [clientId,client] of Object.entries(document.editClients || {})) {
    if (!CLIENT_ID.test(clientId) || !isObject(client) || !validSequence(client.seq) ||
        !Array.isArray(client.rejected) || client.rejected.length > MAX_EDITS || client.rejected.some(item =>
          !validSequence(item?.seq) || item.seq > client.seq || !["work_not_found","invalid_tag"].includes(item.reason))) {
      error("分类同步进度");
    }
  }
  if (document.rules != null && !Array.isArray(document.rules)) error("别名规则");
  for (const rule of document.rules || []) {
    const facet = rule && dimensions.get(rule.facet);
    if (!facet || typeof rule.value !== "string" || !Object.hasOwn(facet.values,rule.value)
        || !Array.isArray(rule.aliases) || !rule.aliases.length || rule.aliases.some(alias => !validLabel(alias))) {
      error("别名规则引用");
    }
  }
  return document;
}

async function readDocument(file) {
  if (!file) return emptyDocument();
  let bytes;
  try {
    if ((await fs.stat(file)).size > MAX_BYTES) throw new Error("分类清单过大");
    bytes = await fs.readFile(file);
  } catch (error) {
    if (error.code === "ENOENT") return emptyDocument();
    throw error;
  }
  if (bytes.length > MAX_BYTES) throw new Error("分类清单过大");
  return validate(JSON.parse(bytes.toString("utf8").replace(/^\uFEFF/,"")));
}

function workIdentity(project) {
  const text = typeof project.name === "string" ? project.name.normalize("NFKC").toUpperCase() : "";
  const numbers = new Set(Array.from(text.matchAll(/(?<![A-Z0-9])(RJ|BJ|VJ)[\s_-]*(\d{5,})(?![A-Z0-9])/g),match => match[1]+match[2]));
  const sources = Array.isArray(project.tracks) ? project.tracks.map(track => track?.sourceId) : [];
  const signature = sources.length && sources.every(source => typeof source === "string" && ID.test(source))
    ? digest([...new Set(sources)].sort().join(",")) : "";
  return {id:project.id, number:numbers.size === 1 ? [...numbers][0] : "", signature};
}

function unique(entries,field) {
  const values = new Map();
  for (const entry of entries) {
    const value = entry[field];
    if (value) values.set(value,values.has(value) ? null : entry);
  }
  return values;
}

// Bind exact work IDs first. Renamed folders recover only an unambiguous assignment.
function matchWorks(document,projects) {
  const identities = projects.filter(project => project && typeof project.id === "string" && ID.test(project.id)).map(workIdentity);
  const records = Object.entries(document.works).map(([id,record]) => ({...record,id}));
  const known = new Map(records.map(record => [record.id,record]));
  const bindings = new Map();
  const claimed = new Set();
  for (const identity of identities) {
    const same = known.get(identity.id);
    if (!same || (same.number && identity.number && same.number !== identity.number)) continue;
    bindings.set(identity.id,same);
    claimed.add(same.id);
  }
  const byNumber = unique(records,"number"), bySignature = unique(records,"signature");
  const anyNumber = unique(identities,"number"), anySignature = unique(identities,"signature");
  for (const identity of identities) {
    if (bindings.has(identity.id)) continue;
    const number = anyNumber.get(identity.number) ? byNumber.get(identity.number) : null;
    const signature = anySignature.get(identity.signature) ? bySignature.get(identity.signature) : null;
    if (number && signature && number.id !== signature.id) continue;
    const recovered = number || signature;
    if (!recovered || claimed.has(recovered.id) || (recovered.number && identity.number && recovered.number !== identity.number)) continue;
    bindings.set(identity.id,recovered);
    claimed.add(recovered.id);
  }
  return {identities,bindings};
}

function effectiveFacets(record) {
  if (!record.manual) return record.facets;
  const facets = {...record.facets};
  for (const [facet,overrides] of Object.entries(record.manual)) {
    const values = new Set(Object.hasOwn(facets,facet) ? facets[facet] : []);
    for (const [value,present] of Object.entries(overrides)) {
      if (present) values.add(value);
      else values.delete(value);
    }
    facets[facet] = [...values];
  }
  return facets;
}

function workWithFacets(record,identity,facets) {
  return {...record,number:identity?.number || record?.number,signature:identity?.signature || record?.signature,facets};
}

function publicSnapshot(document,origin,projects) {
  const {bindings} = matchWorks(document,projects);
  const works = Object.create(null);
  for (const [id,record] of bindings) {
    const facets = Object.fromEntries(Object.entries(effectiveFacets(record))
      .filter(([,values]) => values.length).map(([facet,values]) => [facet,[...new Set(values)].sort()]));
    if (Object.keys(facets).length) works[id] = facets;
  }
  const facets = document.facets.map(({id,label,values,match}) => ({id,label,values,match}));
  const snapshot = {schema:1,origin,facets,works};
  if (document.mergedContentTags) {
    snapshot.mergedContentTags = true;
    if (document.contentTagAliases) snapshot.contentTagAliases = document.contentTagAliases;
  }
  return snapshot;
}

function validBatch(batch) {
  if (!isObject(batch) || typeof batch.origin !== "string" || !ID.test(batch.origin) ||
      typeof batch.clientId !== "string" || !CLIENT_ID.test(batch.clientId) ||
      !Array.isArray(batch.changes) || !batch.changes.length || batch.changes.length > MAX_EDITS) return false;
  let last = 0;
  for (const item of batch.changes) {
    if (!isObject(item) || !validSequence(item.seq) || item.seq <= last ||
        typeof item.workId !== "string" || !ID.test(item.workId) ||
        typeof item.facet !== "string" || !FACET.test(item.facet) ||
        typeof item.value !== "string" || !VALUE.test(item.value) ||
        !validLabel(item.label) || /[\u0000-\u001f\u007f]/.test(item.label) || typeof item.present !== "boolean") return false;
    last = item.seq;
  }
  return true;
}

function tagIdForEdit(document, facet, edit) {
  if (!facet) return "";
  if (Object.hasOwn(facet.values,edit.value)) return edit.value;
  const alias = contentAlias(document,facet.id,edit.value);
  if (alias) return alias;
  const normalized = normalize(edit.label);
  const known = Object.entries(facet.values).find(([,label]) => normalize(label) === normalized);
  if (known) return known[0];
  if (edit.value !== labelId(edit.label)) return "";
  // A removed value needs a definition for its tombstone, even if the PC has never seen it.
  facet.values[edit.value] = edit.label.trim();
  return edit.value;
}

function applyEdits(document, projects, batch) {
  const client = document.editClients?.[batch.clientId];
  const ack = batch.changes.at(-1).seq;
  const seenThrough = client?.seq || 0;
  const requested = new Set(batch.changes.map(change => change.seq));
  const rejected = (client?.rejected || []).filter(item => requested.has(item.seq));
  if (ack <= seenThrough) return {changed:false,result:{ack,rejected}};

  const {identities,bindings} = matchWorks(document,projects);
  const currentWorks = new Map(identities.map(identity => [identity.id,identity]));
  const movedWorks = new Map([...bindings].map(([id,record]) => [record.id,currentWorks.get(id)]));
  const recordedWorks = new Set(Object.keys(document.works));
  const dimensions = new Map(document.facets.map(facet => [facet.id,facet]));
  const defaults = document.mergedContentTags ? DIMENSIONS : LEGACY_DIMENSIONS;
  const newlyRejected = [];
  for (const edit of batch.changes) {
    if (edit.seq <= seenThrough) continue;
    const identity = currentWorks.get(edit.workId) || movedWorks.get(edit.workId);
    const binding = identity && bindings.get(identity.id);
    // If a work is out of the catalog, retain edits only under its exact author record.
    if (identity ? !binding && recordedWorks.has(identity.id) : !recordedWorks.has(edit.workId)) {
      newlyRejected.push({seq:edit.seq,reason:"work_not_found"});
      continue;
    }
    const key = binding?.id || identity?.id || edit.workId;
    const id = facetId(document,edit.facet);
    const knownFacet = dimensions.get(id);
    const fallback = !knownFacet && dimensions.size < MAX_FACETS && defaults.find(facet => facet.id === id);
    const facet = knownFacet || (fallback ? {...fallback,values:{}} : null);
    const value = tagIdForEdit(document,facet,edit);
    if (!value) {
      newlyRejected.push({seq:edit.seq,reason:"invalid_tag"});
      continue;
    }
    if (!knownFacet) {
      dimensions.set(facet.id,facet);
      document.facets.push(facet);
    }
    const record = document.works[key] || {facets:{}};
    const manual = record.manual || {};
    const values = Object.hasOwn(manual,id) ? manual[id] : {};
    const next = {...workWithFacets(record,identity,record.facets),
      manual:{...manual,[id]:{...values,[value]:edit.present}}};
    next.facets = effectiveFacets(next);
    document.works[key] = next;
  }
  (document.editClients ||= {})[batch.clientId] = {seq:ack,
    rejected:[...(client?.rejected || []),...newlyRejected].slice(-MAX_EDITS)};
  return {changed:true,result:{ack,rejected:[...rejected,...newlyRejected]}};
}

class Classification {
  constructor(file = "") {
    this.file = file;
    this.document = emptyDocument();
    this.stamp = "";
    this.response = null;
  }

  async snapshot(origin,projects) {
    if (this.file) {
      const stat = await fs.stat(this.file).catch(error => {
        if (error.code !== "ENOENT") throw error;
        return null;
      });
      const stamp = stat ? [stat.ino,stat.mtimeMs,stat.ctimeMs,stat.size].join(":") : "missing";
      if (stamp !== this.stamp) {
        this.document = stat ? await readDocument(this.file) : emptyDocument();
        this.stamp = stamp;
      }
    }
    const previous = this.response;
    if (previous?.document === this.document && previous.projects === projects && previous.origin === origin) return previous;
    const snapshot = publicSnapshot(this.document,origin,projects);
    const raw = Buffer.from(JSON.stringify(snapshot));
    if (raw.length > MAX_BYTES) throw new Error("分类索引过大");
    return this.response = {document:this.document,projects,origin,snapshot,raw,gzip:gzipSync(raw),etag:'"'+digest(raw)+'"'};
  }

  async apply(origin, projects, batch) {
    if (!validBatch(batch)) return {status:400};
    if (batch.origin !== origin) return {status:409};
    if (!this.file) throw new Error("分类清单路径未配置");
    const result = await updateDocument(this.file,document => applyEdits(document,projects,batch));
    const {snapshot,etag} = await this.snapshot(origin,projects);
    return {status:200,etag,body:{...result,classification:snapshot}};
  }
}

function matchesAlias(text,alias) {
  const from = text.indexOf(alias);
  if (from < 0) return false;
  // Languages with word separators can use a short alias without matching inside a longer word.
  const ascii = /[a-z0-9]/i;
  const left = ascii.test(alias[0]), right = ascii.test(alias.at(-1));
  for (let start = from; start !== -1; start = text.indexOf(alias,start+1)) {
    if ((!left || !ascii.test(text[start-1] || "")) && (!right || !ascii.test(text[start+alias.length] || ""))) return true;
  }
  return false;
}

function explicitVoices(title) {
  const voices = new Set();
  for (const match of title.matchAll(/(?:^|[[(【「{\s])(?:cv|声優|声优|配音)\s*[:：]\s*([^\n()[\]【】「」{}]{1,96})/gi)) {
    for (const voice of match[1].split(/[、,，/／&＆]/).map(value => value.trim())) {
      if (/^[\p{L}\p{M}\p{N}・.\s'-]{1,28}$/u.test(voice) && /\p{L}/u.test(voice)) voices.add(voice);
    }
  }
  return [...voices];
}

function descriptionVoices(description) {
  return description.normalize("NFKC").split(/\r\n?|\n/)
    .filter(line => /^\s*(?:cv|声優|声优|配音)\s*:/i.test(line)).flatMap(explicitVoices);
}

function propose(document,projects) {
  const {identities,bindings} = matchWorks(document,projects);
  const byId = new Map(projects.filter(project => project && typeof project.id === "string").map(project => [project.id,project]));
  const dimensions = new Map(document.facets.map(facet => [facet.id,facet]));
  const voiceFacet = dimensions.get("cv");
  const voices = new Map(Object.entries(voiceFacet?.values || {}).map(([id,value]) => [normalize(value),id]));
  const rules = (document.rules || []).map(rule => ({...rule,aliases:rule.aliases.map(normalize)}));
  const changes = [];
  for (const identity of identities) {
    const previous = bindings.get(identity.id);
    const key = previous?.id || identity.id;
    if (!previous && Object.hasOwn(document.works,key)) continue;
    const project = byId.get(identity.id);
    const title = String(project.name || "").normalize("NFKC");
    const trackNames = Array.isArray(project.tracks) ? project.tracks.map(track => track?.name).filter(name => typeof name === "string") : [];
    // Only an explicit local --catalog input can carry description text.
    const description = typeof project.description === "string" ? project.description.slice(0,MAX_DESCRIPTION_CHARS) : "";
    const text = normalize([title,project.series,...trackNames,description].filter(Boolean).join("\n"));
    const available = previous ? effectiveFacets(previous) : {};
    const added = Object.create(null);
    for (const rule of rules) {
      if (!Object.hasOwn(available,rule.facet) && rule.aliases.some(alias => matchesAlias(text,alias))) {
        (added[rule.facet] ||= []).push(rule.value);
      }
    }
    if (voiceFacet && !Object.hasOwn(available,"cv")) {
      // A description clipped mid-credit must not add an incomplete name.
      const creditText = description.length < project.description?.length ? description.replace(/[^\r\n]+$/,"\n") : description;
      for (const voice of new Set([...explicitVoices(title),...descriptionVoices(creditText)])) {
        const normalized = normalize(voice);
        let id = voices.get(normalized);
        if (!id) {
          id = "cv-" + digest(normalized);
          voices.set(normalized,id);
          if (!Object.hasOwn(voiceFacet.values,id)) voiceFacet.values[id] = voice;
        }
        (added.cv ||= []).push(id);
      }
    }
    if (!Object.keys(added).length) continue;
    for (const facet of Object.keys(added)) added[facet] = [...new Set(added[facet])];
    document.works[key] = workWithFacets(document.works[key],identity,{...available,...added});
    const labels = Object.fromEntries(Object.entries(added).map(([id,values]) => [id,
      values.map(value => dimensions.get(id).values[value])]));
    changes.push({id:identity.id,name:title,facets:added,labels});
  }
  return changes;
}

function proposeJudgments(document, projects, judgments) {
  if (!Array.isArray(judgments)) throw new Error("逐部判断需要作品数组");
  const {identities, bindings} = matchWorks(document, projects);
  const identitiesById = new Map(identities.map(entry => [entry.id, entry]));
  const projectsById = new Map(projects.map(project => [project.id, project]));
  const dimensions = new Map(document.facets.map(facet => [facet.id, {
    facet,
    byLabel: new Map(Object.entries(facet.values).map(([id, label]) => [normalize(label), id]))
  }]));
  const changes = [];
  const seen = new Set();
  for (const judgment of judgments) {
    const identity = identitiesById.get(judgment?.id);
    if (!identity || seen.has(identity.id) || !isObject(judgment.labels)) {
      throw new Error("逐部判断含未知作品、重复作品或缺少标签对象");
    }
    seen.add(identity.id);
    const previous = bindings.get(identity.id);
    const key = previous?.id || identity.id;
    if (!previous && Object.hasOwn(document.works, key)) continue;
    const existing = previous ? effectiveFacets(previous) : {};
    const added = Object.create(null);
    const labels = Object.create(null);
    for (const [sourceId, values] of Object.entries(judgment.labels)) {
      const id = facetId(document,sourceId);
      const dimension = dimensions.get(id);
      if (!dimension || !Array.isArray(values) || values.some(label => !validLabel(label))) {
        throw new Error("逐部判断含未知分类维度或无效标签");
      }
      const used = new Set(Object.hasOwn(existing,id) ? existing[id] : []);
      for (const value of added[id] || []) used.add(value);
      const manual = previous?.manual && Object.hasOwn(previous.manual,id) ? previous.manual[id] : {};
      for (const raw of values) {
        const label = raw.trim();
        const normalized = normalize(label);
        let tagId = dimension.byLabel.get(normalized);
        if (!tagId) {
          const candidate = labelId(label);
          tagId = contentAlias(document,id,candidate) || candidate;
          if (!Object.hasOwn(dimension.facet.values, tagId)) dimension.facet.values[tagId] = label;
          dimension.byLabel.set(normalized, tagId);
        }
        if (used.has(tagId) || (Object.hasOwn(manual,tagId) && manual[tagId] === false)) continue;
        used.add(tagId);
        (added[id] ||= []).push(tagId);
        (labels[id] ||= []).push(dimension.facet.values[tagId]);
      }
    }
    if (!Object.keys(added).length) continue;
    const facets = {...existing};
    for (const [id,values] of Object.entries(added)) {
      facets[id] = [...(Object.hasOwn(existing,id) ? existing[id] : []),...values];
    }
    document.works[key] = workWithFacets(document.works[key],identity,facets);
    changes.push({id: identity.id, name: projectsById.get(identity.id).name, facets: added, labels});
  }
  return changes;
}

async function updateDocument(file, edit) {
  await fs.mkdir(path.dirname(file),{recursive:true});
  const lockFile = file+".lock";
  const lock = await fs.open(lockFile,"wx").catch(error => {
    if (error.code === "EEXIST") throw new Error("有另一个分类写入正在进行");
    throw error;
  });
  const temporary = file+"."+crypto.randomUUID()+".tmp";
  try {
    const existing = await fs.stat(file).catch(error => {
      if (error.code !== "ENOENT") throw error;
      return null;
    });
    const document = await readDocument(file);
    const {changed,result} = edit(document);
    if (existing && !changed) return result;
    const bytes = Buffer.from(JSON.stringify(document,null,2)+"\n");
    if (bytes.length > MAX_BYTES) throw new Error("分类清单过大");
    await fs.writeFile(temporary,bytes,{flag:"wx"});
    await fs.rename(temporary,file);
    return result;
  } finally {
    await lock.close();
    await fs.rm(lockFile,{force:true});
    await fs.rm(temporary,{force:true});
  }
}

async function main() {
  const {values} = parseArgs({options:{catalog:{type:"string"},root:{type:"string"},file:{type:"string"},judgments:{type:"string"},apply:{type:"boolean"},help:{type:"boolean"}}});
  if (values.help) {
    console.log("node classification.cjs (--catalog 目录索引.json | --root 资料库目录) [--judgments 逐部判断.json] [--file 分类清单.json] [--apply]");
    return;
  }
  if (Boolean(values.catalog) === Boolean(values.root)) throw new Error("请选择 --catalog 或 --root");
  const file = values.file ? path.resolve(values.file) : defaultFile();
  let projects;
  if (values.catalog) {
    projects = JSON.parse(await fs.readFile(values.catalog,"utf8")).projects;
  } else {
    // Use the desktop scanner read-only, without loading its private configuration.
    const {Library} = require("./server.cjs");
    const library = new Library(values.root,"0".repeat(24));
    await library.refresh();
    projects = library.catalog.projects;
  }
  if (!Array.isArray(projects)) throw new Error("目录索引缺少作品列表");
  const judgments = values.judgments ? JSON.parse(await fs.readFile(values.judgments,"utf8")) : null;
  const edit = values.judgments ? document => proposeJudgments(document, projects, judgments)
    : document => propose(document, projects);
  const changes = values.apply ? await updateDocument(file,document => {
    const result = edit(document);
    return {changed:result.length > 0,result};
  }) : edit(await readDocument(file));
  console.log(JSON.stringify({applied:!!values.apply,works:projects.length,changed:changes.length,changes},null,2));
}

module.exports = {Classification,defaultFile};
if (require.main === module) main().catch(error => { console.error(error.message);process.exitCode = 1; });
