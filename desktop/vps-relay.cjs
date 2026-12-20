"use strict";

const {spawn} = require("node:child_process");
const fs = require("node:fs/promises");
const https = require("node:https");
const net = require("node:net");
const os = require("node:os");
const path = require("node:path");
const {X509Certificate} = require("node:crypto");
const {identity, MEDIA_KEEP_ALIVE_MS} = require("./lan.cjs");

const REMOTE_PORT = 18129;
// A session shorter than this counts as a failed path: the next attempt takes the next path. After a longer
// one, reconnecting starts again from the first (direct) path, so the tunnel leans on a proxy only while it must.
const STABLE_MS = 60000;
const VIRTUAL_IF = /tailscale|meta|clash|mihomo|wintun|vethernet|wsl|vmware|virtualbox|loopback|zerotier|wireguard/i;

function isVirtualNet(address) {
  const [a, b] = address.split(".").map(Number);
  return (a === 198 && (b & 0xfe) === 18)   // TUN proxies (Clash fake-ip / gateway)
    || (a === 100 && (b & 0xc0) === 64)       // Tailscale CGNAT
    || (a === 169 && b === 254);
}

// Ways out to the VPS, tried in turn: each physical interface address (ssh -b), which bypasses a TUN proxy
// such as Clash so the tunnel survives the proxy failing; then the system route ("") for networks where
// direct SSH is blocked but the proxy works.
function vpsPaths(interfaces = os.networkInterfaces()) {
  const direct = [];
  for (const [name, list] of Object.entries(interfaces)) {
    if (VIRTUAL_IF.test(name)) continue;
    for (const a of list || []) {
      if ((a.family === "IPv4" || a.family === 4) && !a.internal && !isVirtualNet(a.address)) direct.push(a.address);
    }
  }
  return [...direct, ""];
}

// Next path after `path` failed; an unknown path (interface gone) restarts from the first.
function nextPath(paths, path) {
  const at = paths.indexOf(path);
  return paths[at < 0 ? 0 : (at + 1) % paths.length];
}

async function readConfig(filename) {
  let raw;
  try { raw = await fs.readFile(filename, "utf8"); }
  catch (error) { if (error.code === "ENOENT") return null; throw error; }
  const config = JSON.parse(raw);
  const endpoint = new URL(config.url);
  if (endpoint.protocol !== "https:" || endpoint.pathname !== "/" || endpoint.port !== String(REMOTE_PORT)
      || !net.isIPv4(endpoint.hostname) || endpoint.username || endpoint.password || endpoint.search || endpoint.hash
      || !net.isIPv4(config.sshHost) || !Number.isInteger(config.sshPort) || config.sshPort < 1 || config.sshPort > 65535
      || !path.isAbsolute(config.key) || !path.isAbsolute(config.knownHosts) || !path.isAbsolute(config.identity)) {
    throw new Error("VPS 连接配置无效");
  }
  return {...config, url: endpoint.origin};
}

async function loadIdentity(filename) {
  try { return JSON.parse(await fs.readFile(filename, "utf8")); }
  catch (error) { if (error.code !== "ENOENT") throw error; }
  const tls = identity("MIMI VPS", 1825);
  await fs.mkdir(path.dirname(filename), {recursive:true});
  const pending = filename + ".pending";
  await fs.writeFile(pending, JSON.stringify({cert:tls.cert,key:tls.key}), {mode:0o600});
  await fs.rename(pending, filename);
  return tls;
}

async function startVps(handler, log = console, configFile = path.join(__dirname, "private", "vps.json")) {
  const config = await readConfig(configFile);
  if (!config) return null;
  const {key, cert} = await loadIdentity(config.identity);
  const certificate = new X509Certificate(cert);
  const pin = certificate.fingerprint256.replace(/:/g, "").toLowerCase();
  if (Date.parse(certificate.validTo) <= Date.now()) throw new Error("VPS 证书已过期");
  const listener = https.createServer({key,cert,minVersion:"TLSv1.2",keepAliveTimeout:MEDIA_KEEP_ALIVE_MS}, (req,res) => {
    handler(req,res).catch(() => {
      if (res.headersSent) res.destroy();
      else res.writeHead(500).end();
    });
  });
  listener.requestTimeout = 30000;
  listener.headersTimeout = 15000;
  await new Promise((resolve,reject) => {
    listener.once("error",reject);
    listener.listen(0,"127.0.0.1",resolve);
  });

  const port = listener.address().port;
  let child, reconnect;
  let closed = false;
  let reportedFailure = false;
  let bindAddress = vpsPaths()[0];
  function connect() {
    const paths = vpsPaths();
    if (!paths.includes(bindAddress)) bindAddress = paths[0];
    const via = bindAddress;
    const started = Date.now();
    child = spawn("ssh", ["-N", "-T", "-p", String(config.sshPort), "-i",config.key, ...(via ? ["-b", via] : []),
      "-o","BatchMode=yes", "-o","IdentitiesOnly=yes", "-o","StrictHostKeyChecking=yes",
      "-o","UserKnownHostsFile=" + config.knownHosts, "-o","ExitOnForwardFailure=yes",
      "-o","ConnectTimeout=8", "-o","ServerAliveInterval=10", "-o","ServerAliveCountMax=3",
      "-R", "127.0.0.1:" + REMOTE_PORT + ":127.0.0.1:" + port, "root@" + config.sshHost],
    {stdio:"ignore",windowsHide:true});
    child.once("close", () => {
      child = null;
      if (closed) return;
      if (!reportedFailure) log.error("VPS 隧道断开，正在重新连接");
      reportedFailure = true;
      const paths = vpsPaths();
      bindAddress = Date.now() - started < STABLE_MS ? nextPath(paths, via) : paths[0];
      reconnect = setTimeout(connect, 4000);
      reconnect.unref();
    });
    child.once("error", () => {});
  }
  connect();
  return {
    address: {url:config.url,pin},
    pairingFile: path.join(path.dirname(config.identity), "手机配对码.txt"),
    close() {
      closed = true;
      clearTimeout(reconnect);
      if (child) child.kill();
      listener.close();
      listener.closeAllConnections();
    },
  };
}

function pairingCode({tail, relay, origin, token}) {
  // The original url/token keys still work in existing clients when Tailscale is configured.
  if (!tail && !relay) return "";
  return Buffer.from(JSON.stringify({url:tail || "", token, origin, ...(relay ? {relay} : {})}),"utf8").toString("base64url");
}

module.exports = {pairingCode, startVps, vpsPaths, nextPath};
