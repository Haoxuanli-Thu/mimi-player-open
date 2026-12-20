"use strict";

const test = require("node:test");
const assert = require("node:assert/strict");
const {vpsPaths, nextPath} = require("./vps-relay.cjs");

const v4 = (address, internal = false) => ({family: "IPv4", address, internal});

test("direct paths are physical interfaces, then the system route", () => {
  const paths = vpsPaths({
    "以太网": [v4("192.168.1.2"), {family: "IPv6", address: "fe80::1", internal: false}],
    "Meta": [v4("198.18.0.1")],
    "Tailscale": [v4("100.80.193.116")],
    "vEthernet (WSL)": [v4("172.20.0.1")],
    "Loopback Pseudo-Interface 1": [v4("127.0.0.1", true)],
    "WLAN": [v4("169.254.3.4"), v4("10.0.0.7")],
    "TUN unnamed": [v4("198.19.0.1"), v4("100.100.1.1")],
  });
  assert.deepEqual(paths, ["192.168.1.2", "10.0.0.7", ""]);
});

test("without a physical interface only the system route remains", () => {
  assert.deepEqual(vpsPaths({Meta: [v4("198.18.0.1")]}), [""]);
});

test("failures rotate through every path and wrap", () => {
  const paths = ["192.168.1.2", ""];
  assert.equal(nextPath(paths, "192.168.1.2"), "");
  assert.equal(nextPath(paths, ""), "192.168.1.2");
  assert.equal(nextPath(paths, "10.9.9.9"), "192.168.1.2");
});

test("starting a reverse relay returns a pairing path and a closable handle", async t => {
  const {EventEmitter} = require("node:events");
  const path = require("node:path");
  const fs = require("node:fs/promises");
  const os = require("node:os");
  const dir = await fs.mkdtemp(path.join(os.tmpdir(), "mimi-vps-test-"));
  const config = path.join(dir, "test.json");
  const identity = path.join(dir, "tls.json");
  const child = new EventEmitter();
  let killed = false;
  child.kill = () => { killed = true; child.emit("close", 0); };
  const start = t.mock.method(require("node:child_process"), "spawn", () => child);
  t.mock.method(os, "networkInterfaces", () => ({}));
  const moduleId = require.resolve("./vps-relay.cjs");
  const previous = require.cache[moduleId];
  delete require.cache[moduleId];
  let relay;
  try {
    const {startVps} = require(moduleId);
    await fs.writeFile(config, JSON.stringify({
      url: "https://127.0.0.1:18129", sshHost: "127.0.0.1", sshPort: 2222,
      key: path.join(dir, "key"), knownHosts: path.join(dir, "hosts"), identity,
    }));
    relay = await startVps(async (_req, res) => res.end(), console, config);
    assert.equal(start.mock.callCount(), 1);
    assert.equal(start.mock.calls[0].arguments[0], "ssh");
    assert.equal(relay.pairingFile, path.join(dir, "手机配对码.txt"));
    assert.match(relay.address.pin, /^[a-f0-9]{64}$/);
  } finally {
    relay?.close();
    require.cache[moduleId] = previous;
    await fs.rm(config, {force: true});
    await fs.rm(identity, {force: true});
    await fs.rmdir(dir);
  }
  assert.ok(killed);
});
