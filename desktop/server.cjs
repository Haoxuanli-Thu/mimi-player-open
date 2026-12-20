"use strict";

const http = require("node:http");
const crypto = require("node:crypto");
const fs = require("node:fs");
const fsp = fs.promises;
const path = require("node:path");
const { gzipSync } = require("node:zlib");
const { execFileSync } = require("node:child_process");
const readline = require("node:readline/promises");
const os = require("node:os");
const { startLan } = require("./lan.cjs");
const { pairingCode, startVps } = require("./vps-relay.cjs");
const { Classification, defaultFile: classificationFile } = require("./classification.cjs");
const { scanPublicAlbums, within } = require("./ost.cjs");
const rendition = require("./rendition.cjs");

const PORT = 48526;
const MEDIA = new Set("mp3 mp2 flac wav wave m4a m4b alac aac ogg oga opus aif aiff aifc wma asf ape wv tta tak mka mkv mp4 webm weba caf dsf dff dsd ac3 eac3 dts amr 3gp 3g2 mpc spx au snd m4v mov qt avi wmv ts mts m2ts mpeg mpg vob flv ogv".split(" "));
const SUBS = new Set("vtt lrc srt ass ssa ttml dfxp sbv smi sami".split(" "));
const IMAGES = new Set("jpg jpeg png webp bmp".split(" "));
const TAG = /^[0-9a-f]{24}$/;
const MAX_EDIT_BYTES = 64 * 1024;
const nativeSort = new Intl.Collator("zh-CN", {numeric:true, sensitivity:"base"});
const id = value => crypto.createHash("sha256").update(value).digest("hex").slice(0, 24);
const extension = name => path.extname(name).slice(1).toLowerCase();
const stem = name => path.basename(name, path.extname(name)).toLowerCase();
const parent = value => value.includes("/") ? value.slice(0, value.lastIndexOf("/")) : "";
const sectionName = value => value.normalize("NFKC").trim().replace(/^\d+[\s._:;、·・)‐‑–—-]+/u, "");
const bonusSection = /^(?:特典(?:音[声频]|ボイス)?|おまけ|余谈|bonus|extras?)$/iu;
const section = /^(mp3|flac|wav|m4a|aac|ogg|opus|ape|alac|wma|aiff|dsf|dff|音声|音频|voice|audio|本編|本编|本篇|特典|おまけ|余谈|bonus|extras?|字幕|subtitles?|(?:(?:付字幕的?|带字幕的?|中文字幕|字幕付[き]?)?(?:音声|音频)?(?:視頻|视频|動画|video|mp4|mkv))|(?:disc|disk|cd|vol)[\s._-]*\d+)$/iu;
const coverName = /^(?:cover|folder|front|jacket|封面|表紙|ジャケット)(?:[ _.-].*)?$/iu;

function workDirectory(directory) {
  const parts = directory.split("/").filter(Boolean);
  const numbered = parts.findIndex(part => /(RJ|BJ|VJ)\d{5,}/i.test(part));
  if (numbered !== -1) return parts.slice(0, numbered + 1).join("/");
  while (parts.length && section.test(sectionName(parts.at(-1)))) parts.pop();
  return parts.join("/");
}

function equalHex(value, expected) {
  return typeof value === "string" && Buffer.byteLength(value) === expected.length &&
    crypto.timingSafeEqual(Buffer.from(value), Buffer.from(expected));
}

function send(res, code, body, headers = {}) {
  res.writeHead(code, { "content-type":"text/plain; charset=utf-8", "cache-control":"private, no-store",
    "x-content-type-options":"nosniff", ...headers });
  res.end(body);
}

function sendJson(req,res,{raw,gzip,etag}) {
  const compressed = (req.headers["accept-encoding"] || "").includes("gzip");
  const body = compressed ? gzip || gzipSync(raw) : raw;
  const headers = {"content-type":"application/json","content-length":body.length,etag};
  if (compressed) headers["content-encoding"] = "gzip";
  return send(res,200,req.method === "HEAD" ? undefined : body,headers);
}

async function readEditBatch(req) {
  if (Number(req.headers["content-length"]) > MAX_EDIT_BYTES) return {status:413};
  const chunks = [];
  let bytes = 0;
  for await (const chunk of req.iterator({destroyOnReturn:false})) {
    bytes += chunk.length;
    if (bytes > MAX_EDIT_BYTES) return {status:413};
    chunks.push(chunk);
  }
  try { return {body:JSON.parse(Buffer.concat(chunks,bytes).toString("utf8"))}; }
  catch { return {status:400}; }
}

function safeRange(value, size) {
  if (!value) return {start:0, end:size - 1, status:200};
  const m = /^bytes=(\d*)-(\d*)$/.exec(value);
  if (!m || (!m[1] && !m[2])) return null;
  const start = m[1] ? Number(m[1]) : Math.max(0, size - Number(m[2]));
  const end = m[1] && m[2] ? Math.min(size - 1, Number(m[2])) : size - 1;
  if (!Number.isSafeInteger(start) || !Number.isSafeInteger(end) || start < 0 || end < start || start >= size) return null;
  return {start, end, status:206};
}

function publicRef(file) {
  return {id:file.id, version:file.version, size:file.size, modified:file.modified, name:file.name, format:file.format};
}

async function sourceId(file) {
  const fd = await fsp.open(file.path, "r");
  try {
    const bytes = Buffer.alloc(Math.min(65536, file.size));
    const {bytesRead} = await fd.read(bytes, 0, bytes.length, 0);
    return crypto.createHash("sha256").update(String(file.size)).update(bytes.subarray(0, bytesRead)).digest("hex").slice(0,24);
  } finally { await fd.close(); }
}

// Resolve FILE entries only against already indexed audio in this work.
async function cueChapters(work) {
  const audio = new Map(work.audio.map(file => [file.relative.toLowerCase(), file]));
  const result = new Map();
  const sheets = work.decor.filter(f => f.format === "cue" && f.size <= 2 * 1024 * 1024)
    .sort((a,b) => nativeSort.compare(a.relative,b.relative));
  for (const sheet of sheets) {
    let bytes;
    try { bytes = await fsp.readFile(sheet.path); } catch { continue; }
    if (!bytes.length) continue;
    const bom = bytes[0];
    const encodings = bom === 255 ? ["utf-16le"] : bom === 254 ? ["utf-16be"] : ["utf-8","shift_jis","gb18030"];
    let best = new Map(), score = -1;
    for (const encoding of encodings) {
      let content;
      try { content = new TextDecoder(encoding,{fatal:true}).decode(bytes); } catch { continue; }
      const groups = new Map();
      let file, track;
      for (const line of content.split(/\r\n?|\n/)) {
        const [,command,value] = /^\s*(FILE|TRACK|INDEX|TITLE)\s+(.+?)\s*$/i.exec(line) || [];
        switch (command?.toUpperCase()) {
          case "FILE": {
            const match = /^(?:"([^"]+)"|(\S+))\s+\S+$/.exec(value);
            const ref = (match?.[1] || match?.[2] || "").replace(/\\/g,"/");
            file = ref && !/^(?:\/|[a-z][\w+.-]*:)/i.test(ref)
              && audio.get(path.posix.join(parent(sheet.relative),ref).toLowerCase());
            track = null;
            break;
          }
          case "TRACK": {
            const match = /^(\d+)\s+AUDIO$/i.exec(value);
            track = file && match ? {number:Number(match[1]),title:""} : null;
            break;
          }
          case "TITLE":
            if (track) track.title = value.replace(/^"(.*)"$/,"$1");
            break;
          case "INDEX": {
            const match = /^01\s+(\d+):(\d{1,2}):(\d{1,2})$/.exec(value);
            if (!track || !match || +match[2]>=60 || +match[3]>=75) break;
            const start = (+match[1]*60 + +match[2])*1000 + Math.round(+match[3]*1000/75);
            if (!Number.isSafeInteger(start)) break;
            const chapters = groups.get(file.id) || [];
            if (chapters.length && chapters.at(-1).clipStart >= start) break;
            if (chapters.length) chapters.at(-1).clipEnd = start;
            chapters.push({id:id(file.id+"#"+start),number:track.number,title:track.title || "曲目 "+String(track.number).padStart(2,"0"),
              clipStart:start,cueSource:sheet.relative});
            groups.set(file.id,chapters);
            break;
          }
        }
      }
      const matches = Array.from(groups.values()).reduce((n,chapters)=>n+chapters.length,0);
      if (matches > score) { best = groups; score = matches; }
      if (encoding === "utf-8") break;
    }
    for (const [key,chapters] of best) if (!result.has(key)) result.set(key,chapters);
  }
  return result;
}

class Library {
  constructor(root, origin, stateFile = "", categories = "", ost = {sources:{}}) {
    this.root = root;
    this.origin = origin;
    this.stateFile = stateFile;
    this.sources = new Map();
    this.files = new Map();
    this.catalog = null;
    this.classification = new Classification(categories);
    this.ostOptions = ost;
    this.ostMetadata = new Map();
    this.metrics = {requests:0, audioBytes:0, subtitleBytes:0};
  }
  async restore() {
    if (!this.stateFile) return;
    try {
      const old = JSON.parse(await fsp.readFile(this.stateFile,"utf8"));
      if (old.origin === this.origin) this.sources = new Map(old.sources);
    } catch {}
  }
  async refresh() {
    if (!this.pending) {
      this.pending = this.scan().finally(() => { this.pending = null; });
    }
    return this.pending;
  }
  async scan() {
    const files = new Map();
    const sourceCache = new Map();
    const works = new Map();
    const decoration = [];
    const root = await fsp.realpath(this.root);
    const walk = async (directory, prefix, depth) => {
      if (depth > 40) return;
      const items = await fsp.readdir(directory, {withFileTypes:true});
      for (const item of items) {
        if (item.name.startsWith(".") || item.isSymbolicLink()) continue;
        if (depth === 0 && item.name.toLowerCase() === "_subtitle_work" && item.isDirectory()) continue;
        const relative = prefix + item.name;
        const absolute = path.join(directory,item.name);
        if (item.isDirectory()) {
          const target = await fsp.realpath(absolute);
          const contained = path.relative(root, target);
          if (contained && contained !== ".." && !contained.startsWith(".." + path.sep) && !path.isAbsolute(contained)) {
            await walk(target, relative + "/",depth + 1);
          }
          continue;
        }
        const format = extension(item.name);
        if (!item.isFile() || !MEDIA.has(format) && !SUBS.has(format) && !IMAGES.has(format) && format !== "cue") continue;
        let stat;
        try { stat = await fsp.stat(absolute); }
        catch (error) { if (error.code === "ENOENT") continue; throw error; }
        if (stat.size <= 0) continue;
        const file = {path:absolute, relative, name:item.name, format, size:stat.size, modified:Math.floor(stat.mtimeMs)};
        file.id = id(relative);
        file.version = id(String(stat.size) + ":" + stat.mtimeMs);
        if (format !== "cue") files.set(file.id,file);
        const group = workDirectory(parent(relative));
        if (MEDIA.has(format)) {
          const key = file.id + ":" + file.version;
          try { file.sourceId = this.sources.get(key) || await sourceId(file); }
          catch (error) { if (error.code === "ENOENT") { files.delete(file.id); continue; } throw error; }
          sourceCache.set(key,file.sourceId);
          if (!works.has(group)) works.set(group,{audio:[],decor:[]});
          works.get(group).audio.push(file);
        } else decoration.push({group,file});
      }
    };
    await walk(root,"",0);
    for (const {group,file} of decoration) {
      let owner=group;
      while (owner && !works.has(owner)) owner=parent(owner);
      if (owner || group === "") works.get(owner)?.decor.push(file);
    }
    const projects = [];
    for (const [group, work] of [...works].sort(([a],[b])=>nativeSort.compare(a,b))) {
      const name = group ? group.slice(group.lastIndexOf("/") + 1) : path.basename(root);
      const series = parent(group);
      const category = series ? series.slice(series.lastIndexOf("/") + 1) : "";
      const images = work.decor.filter(f=>IMAGES.has(f.format) && f.size<=15*1024*1024);
      images.sort((a,b)=>Number(!coverName.test(stem(a.name)))-Number(!coverName.test(stem(b.name))) ||
        a.relative.split("/").length - b.relative.split("/").length || nativeSort.compare(a.relative,b.relative));
      const subs = new Map();
      for (const file of work.decor) {
        if (!SUBS.has(file.format) || file.size>15*1024*1024) continue;
        const base = stem(file.name);
        for (const key of new Set([base, ...Array.from(base.matchAll(/[.\[]/g), m=>base.slice(0,m.index))])) {
          if (!subs.has(key)) subs.set(key,[]);
          subs.get(key).push(file);
        }
      }
      const chapters = await cueChapters(work);
      const trackFolder = file => parent(group ? file.relative.slice(group.length + 1) : file.relative);
      const tracks = work.audio.map(file => {
        const folder = trackFolder(file);
        return {file, folder, bonus: folder.split("/").some(part => bonusSection.test(sectionName(part)))};
      }).sort((a,b)=>Number(a.bonus)-Number(b.bonus) || nativeSort.compare(a.file.relative,b.file.relative))
        .map(({file, folder})=>{
        const matches = [...(subs.get(stem(file.name)) || [])];
        matches.sort((a,b)=>Number(parent(a.relative)!==parent(file.relative))-Number(parent(b.relative)!==parent(file.relative)) ||
          nativeSort.compare(a.relative,b.relative));
        return {...publicRef(file), sourceId:file.sourceId, folder,
          chapters:chapters.get(file.id), subtitles:matches.map(publicRef)};
      });
      projects.push({id:id(group),kind:"asmr",name,category,series,cover:images.length?publicRef(images[0]):null,tracks});
    }
    const metadata = { previous: this.ostMetadata, next: new Map() };
    const publicDirectory = async candidate => {
      const directory = candidate && await fsp.realpath(candidate).catch(error => {
        if (error.code === "ENOENT" || error.code === "ENOTDIR") return null;
        throw error;
      });
      return directory && path.relative(root, directory) && !within(root, directory)
        && !within(directory, root) ? directory : null;
    };
    const music = await scanPublicAlbums({
      ostRoot: await publicDirectory(this.ostOptions.ostRoot),
      ambientRoot: await publicDirectory(this.ostOptions.ambientRoot), metadata, files, sourceCache,
      previousSources: this.sources, id, sourceId, publicRef,
    });
    this.ostMetadata = metadata.next;
    const privateProjects = projects.slice();
    projects.push(...music);
    const raw = Buffer.from(JSON.stringify({origin:this.origin,projects}),"utf8");
    const etag = '"' + id(raw) + '"';
    const replacement = this.catalog?.etag !== etag;
    this.root = root;
    this.files = files;
    this.sources = sourceCache;
    if (replacement) this.catalog = {etag, raw, gzip:gzipSync(raw), projects, privateProjects};
    if (this.stateFile && replacement) {
      const temporary = this.stateFile + ".tmp";
      await fsp.writeFile(temporary, JSON.stringify({origin:this.origin,sources:[...sourceCache]}));
      await fsp.rename(temporary,this.stateFile);
    }
    return projects.length;
  }

  handler(token) {
    return async (req,res) => {
      const url = new URL(req.url, "http://127.0.0.1");
      const bearer = equalHex(req.headers.authorization, "Bearer " + token);
      const match = /^\/v1\/files\/([0-9a-f]{24})$/.exec(url.pathname);
      const version = url.searchParams.get("v");
      const file = match && this.files.get(match[1]);
      const signed = !!(file && version && TAG.test(version) && equalHex(url.searchParams.get("sig"),
        crypto.createHmac("sha256",token).update(file.id + ":" + version).digest("hex")));
      if (!bearer && !signed) return send(res,401,"请输入配对码");
      if (url.pathname === "/v1/classification/edits") {
        if (req.method !== "POST") return send(res,405,"",{allow:"POST"});
        if (!this.catalog) return send(res,503,"资料库正在索引");
        const batch = await readEditBatch(req);
        if (batch.status === 413) return send(res,413,"分类改动过大",{connection:"close"});
        if (batch.status === 400) return send(res,400,"分类改动格式有误");
        let result;
        try { result = await this.classification.apply(this.origin,this.catalog.privateProjects,batch.body); }
        catch { return send(res,503,"分类清单暂不可写"); }
        if (result.status === 409) return send(res,409,"资料库配对已变更");
        if (result.status === 400) return send(res,400,"分类改动格式有误");
        return sendJson(req,res,{raw:Buffer.from(JSON.stringify(result.body)),etag:result.etag});
      }
      if (req.method !== "GET" && req.method !== "HEAD") return send(res,405,"");
      if (url.pathname === "/v1/lan") return send(res,204,undefined);
      if (url.pathname === "/v1/classification") {
        if (!this.catalog) return send(res,503,"资料库正在索引");
        let data;
        try { data = await this.classification.snapshot(this.origin,this.catalog.privateProjects); }
        catch { return send(res,503,"分类清单暂不可读"); }
        if (req.headers["if-none-match"] === data.etag) return send(res,304,"",{etag:data.etag});
        return sendJson(req,res,data);
      }
      if (url.pathname === "/v1/catalog") {
        if (!this.catalog) return send(res,503,"资料库正在索引");
        if (req.headers["if-none-match"] === this.catalog.etag) return send(res,304,"",{etag:this.catalog.etag});
        return sendJson(req,res,this.catalog);
      }
      if (!file) return send(res,404,"文件不存在");
      if (file.version !== version) return send(res,412,"请更新资料库");
      const requested = rendition.parseQuality(url.searchParams.get("q"));
      if (requested === null) return send(res,400,"不支持的音质");
      let fallbackRate = null;
      if (requested > 0 && rendition.isAudio(file.format) && !file.data) {
        let safeFile, stat;
        try {
          safeFile = await fsp.realpath(file.path);
          if (!within(file.root || this.root, safeFile)) return send(res,404,"文件不存在");
          stat = await fsp.stat(safeFile);
        } catch { return send(res,404,"文件不存在"); }
        if (id(String(stat.size) + ":" + stat.mtimeMs) !== file.version) return send(res,412,"请更新资料库");
        const copy = await rendition.materialize(safeFile, file.version, requested);
        if (copy && !copy.passthrough) {
          this.metrics.requests++;
          return rendition.sendFile(req, res, copy.path, copy.size, requested, bytes => {
            this.metrics.audioBytes += bytes;
          });
        }
        fallbackRate = "0";
      }
      const range = safeRange(req.headers.range,file.size);
      if (!range) return send(res,416,"",{"content-range":"bytes */"+file.size});
      const {start,end,status} = range;
      const headers = {"content-type":"application/octet-stream","content-length":end-start+1,
        "accept-ranges":"bytes","cache-control":"private, no-store","x-content-type-options":"nosniff"};
      if (fallbackRate != null) headers["x-mimi-rate"] = fallbackRate;
      if (status === 206) headers["content-range"] = "bytes "+start+"-"+end+"/"+file.size;
      if (file.data) {
        return send(res,status,req.method === "HEAD" ? undefined : file.data.subarray(start,end+1),headers);
      }
      let safeFile, fd, stat;
      try {
        safeFile = await fsp.realpath(file.path);
        if (!within(file.root || this.root,safeFile)) {
          return send(res,404,"文件不存在");
        }
        fd = await fsp.open(safeFile,"r");
        stat = await fd.stat();
      } catch {
        if (fd) await fd.close();
        return send(res,404,"文件不存在");
      }
      if (id(String(stat.size) + ":" + stat.mtimeMs) !== file.version) {
        await fd.close();
        return send(res,412,"请更新资料库");
      }
      res.writeHead(status,headers);
      if (req.method === "HEAD") { await fd.close(); return res.end(); }
      this.metrics.requests++;
      const stream=fd.createReadStream({start,end,autoClose:true});
      stream.on("data", (bytes) => {
        if (MEDIA.has(file.format)) this.metrics.audioBytes+=bytes.length;
        if (SUBS.has(file.format)) this.metrics.subtitleBytes+=bytes.length;
      });
      stream.on("error",error=>res.destroy(error));
      res.on("close",()=>stream.destroy());
      stream.pipe(res);
    };
  }
}

function startServer(library, token, port = PORT) {
  const handler = library.handler(token);
  const server = http.createServer((req,res)=>handler(req,res).catch(()=>{
    if (res.headersSent) res.destroy(); else send(res,500,"资料库读取失败");
  }));
  server.requestTimeout=30000;
  server.headersTimeout=15000;
  server.listen(port,"127.0.0.1");
  return server;
}

function discoverTailscale() {
  for (const bin of [path.join(process.env.ProgramFiles || "C:\\Program Files","Tailscale","tailscale.exe"),"tailscale"]) {
    try {
      const status=JSON.parse(execFileSync(bin,["status","--json"],{encoding:"utf8",timeout:3500,stdio:["ignore","pipe","ignore"]}));
      const dns=status.Self?.DNSName?.replace(/\.$/,"");
      if (status.BackendState === "Running" && dns) return "https://" + dns + ":8443";
    } catch {}
  }
  return "";
}

async function launch() {
  const home = path.join(process.env.LOCALAPPDATA || os.homedir(),"MIMIRemote");
  await fsp.mkdir(home,{recursive:true});
  const configPath=path.join(home,"config.json");
  let cfg;
  try { cfg=JSON.parse(await fsp.readFile(configPath,"utf8")); } catch {}
  if (!cfg || process.argv.includes("--setup")) {
    const prompt=readline.createInterface({input:process.stdin,output:process.stdout});
    const defaultRoot=cfg?.root || "";
    const entered=await prompt.question("资料库目录 [" + defaultRoot + "] ");
    prompt.close();
    const selected=entered.trim().replace(/^"(.*)"$/,"$1") || defaultRoot;
    if (!selected) throw new Error("请选择资料库文件夹");
    const root=await fsp.realpath(selected);
    if (!(await fsp.stat(root)).isDirectory()) throw new Error("请选择资料库文件夹");
    cfg=cfg?.root===root ? cfg : {root,origin:crypto.randomBytes(12).toString("hex"),token:crypto.randomBytes(32).toString("hex")};
    await fsp.writeFile(configPath,JSON.stringify(cfg),{mode:0o600});
  }
  const library=new Library(cfg.root,cfg.origin,path.join(home,"index.json"),classificationFile(),{
    ostRoot:path.join(home,"原声"),
    ambientRoot:path.join(home,"环境音"),
  });
  await library.restore();
  const server=startServer(library,cfg.token);
  server.once("listening",()=>{
    try {
      const closeLan=startLan(library.handler(cfg.token),cfg.origin,cfg.token,
        error=>console.error("局域网入口启动失败 · " + error.code));
      server.on("close",closeLan);
    } catch (error) { console.error("局域网入口启动失败 · " + error.message); }
  });
  server.on("error",error=>{
    console.error(error.code==="EADDRINUSE"?"MIMI 资料库服务已启动。":"资料库服务启动失败。");
    process.exitCode=1;
  });
  if (!await new Promise(resolve => {
    server.once("listening", () => resolve(true));
    server.once("error", () => resolve(false));
  })) return;
  console.log("MIMI 资料库   " + cfg.root);
  const site=discoverTailscale();
  let vps;
  try { vps = await startVps(library.handler(cfg.token)); }
  catch { console.error("VPS 入口启动失败，请检查连接配置。"); }
  if (vps) {
    let shuttingDown = false;
    const shutdown = () => {
      if (shuttingDown) return;
      shuttingDown = true;
      vps.close();
      server.close();
      server.closeAllConnections();
    };
    server.on("close", () => { if (!shuttingDown) vps.close(); });
    for (const signal of process.platform === "win32" ? ["SIGINT","SIGTERM","SIGBREAK"] : ["SIGINT","SIGTERM"]) {
      process.once(signal, shutdown);
    }
  }
  const code = pairingCode({tail:site, relay:vps?.address, origin:cfg.origin, token:cfg.token});
  if (code) {
    if (vps) await fsp.writeFile(vps.pairingFile, code + "\n", {mode:0o600});
    if (!process.argv.includes("--headless")) {
      console.log("手机配对码");
      console.log(code);
    }
  } else console.log("登录 Tailscale 并启用远程访问后，重新打开此窗口以显示配对码。");
  const refresh=()=>library.refresh().catch(error=>console.error("读取资料库失败 · " + (error.code||"请检查目录")));
  const count=await refresh();
  if (typeof count === "number") console.log("已建立索引 · " + count + " 部作品");
  const timer=setInterval(refresh,30000);
  timer.unref();
  server.on("close",()=>clearInterval(timer));
}

module.exports={Library,startServer,safeRange,workDirectory};
if (require.main===module) launch().catch(error=>{console.error(error.message);process.exitCode=1;});
