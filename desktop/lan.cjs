"use strict";

const crypto = require("node:crypto");
const dgram = require("node:dgram");
const https = require("node:https");
const os = require("node:os");

const PORT = 48527;
// A 128 KiB range can represent more than ten seconds of audio.
const MEDIA_KEEP_ALIVE_MS = 60_000;
const PREFIX = "MIMI-LAN-1 ";
const SIGNATURE_ALGORITHM = Buffer.from("300a06082a8648ce3d040302", "hex");

function der(tag, ...parts) {
  const body = Buffer.concat(parts);
  const length = body.length < 128 ? [body.length] : body.length < 256
    ? [0x81, body.length] : [0x82, body.length >> 8, body.length & 255];
  return Buffer.concat([Buffer.from([tag, ...length]), body]);
}

function identity(label = "MIMI LAN", days = 366) {
  // The paired client verifies this certificate's SHA-256 digest before submitting its token.
  const {publicKey, privateKey} = crypto.generateKeyPairSync("ec", {namedCurve: "prime256v1"});
  const utc = time => der(0x17, Buffer.from(new Date(time).toISOString().slice(2, 19).replace(/\D/g, "") + "Z"));
  const now = Date.now();
  const commonName = der(0x30, Buffer.from("0603550403", "hex"), der(0x0c, Buffer.from(label)));
  const name = der(0x30, der(0x31, commonName));
  const serial = crypto.randomBytes(16);
  serial[0] = 1 + (serial[0] % 127);
  const body = der(0x30, der(0xa0, der(2, Buffer.from([2]))), der(2, serial), SIGNATURE_ALGORITHM,
    name, der(0x30, utc(now - 86400000), utc(now + days * 86400000)), name,
    publicKey.export({type:"spki", format:"der"}));
  const certificate = der(0x30, body, SIGNATURE_ALGORITHM,
    der(3, Buffer.from([0]), crypto.sign("sha256", body, privateKey)));
  const cert = `-----BEGIN CERTIFICATE-----\n${certificate.toString("base64")}\n-----END CERTIFICATE-----\n`;
  return {cert, key:privateKey.export({type:"pkcs8",format:"pem"}),
    fingerprint:crypto.createHash("sha256").update(certificate).digest("hex")};
}

const privateIPv4 = address => /^(10\.|192\.168\.|172\.(1[6-9]|2\d|3[01])\.)/.test(address || "");
const ipv4 = address => address.split(".").reduce((bits, octet) => (bits << 8) | Number(octet), 0);

function sameSubnet(peer, local) {
  if (!privateIPv4(peer)) return false;
  return Object.values(os.networkInterfaces()).flat().some(iface => {
    if (iface.internal || iface.family !== "IPv4" || !privateIPv4(iface.address)
        || (local && local !== iface.address) || iface.netmask === "255.255.255.255") return false;
    const mask = ipv4(iface.netmask);
    return (ipv4(peer) & mask) === (ipv4(iface.address) & mask);
  });
}

function startLan(handler, origin, token, onError) {
  const {key, cert, fingerprint} = identity();
  const server = https.createServer({key, cert, minVersion:"TLSv1.2", keepAliveTimeout:MEDIA_KEEP_ALIVE_MS}, (req, res) => {
    handler(req, res).catch(() => {
      if (res.headersSent) res.destroy(); else res.writeHead(500).end();
    });
  });
  server.on("connection", socket => {
    if (!sameSubnet(socket.remoteAddress, socket.localAddress)) socket.destroy();
  });
  server.requestTimeout = 30000;
  server.headersTimeout = 15000;
  const discovery = dgram.createSocket("udp4");
  discovery.on("message", (message, peer) => {
    if (!server.listening || message.length !== PREFIX.length + 64) return;
    const request = message.toString("ascii");
    const nonce = request.slice(PREFIX.length);
    if (!request.startsWith(PREFIX) || !/^[0-9a-f]{64}$/.test(nonce) || !sameSubnet(peer.address)) return;
    const proof = crypto.createHmac("sha256", Buffer.from(token, "hex"))
      .update(`${nonce}\n${origin}\n${fingerprint}`).digest("hex");
    discovery.send(`${PREFIX}${fingerprint} ${proof}`, peer.port, peer.address, () => {});
  });
  function close() {
    try { discovery.close(); } catch (error) { if (error.code !== "ERR_SOCKET_DGRAM_NOT_RUNNING") throw error; }
    server.close();
  }
  function failed(error) { close(); onError(error); }
  discovery.on("error", failed);
  server.on("error", failed);
  server.listen(PORT, "0.0.0.0", () => discovery.bind(PORT, "0.0.0.0"));
  return close;
}

module.exports = {identity, startLan, MEDIA_KEEP_ALIVE_MS};
