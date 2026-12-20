"""Install MIMI's TCP route alongside RikkaHub in the existing ByteVirt Xray instance."""

import argparse
import base64
import copy
import ipaddress
import json
import os
from pathlib import Path
import re
import shutil
import subprocess
import tempfile
import time


CONFIG = Path("/etc/bytevirt-xray/config.json")
XRAY = "/usr/local/lib/bytevirt-xray/xray"
UNIT = "bytevirt-xray.service"
RIKKA = "rikka-mobile-only"
MIMI = "mimi-media-only"
PORT = 18129


def existing_route(config):
    rules = config["routing"]["rules"]
    matches = [rule for rule in rules if rule.get("outboundTag") == RIKKA and str(rule.get("port")) == "18123"]
    if len(matches) != 1 or len(matches[0].get("ip", [])) != 1:
        raise ValueError("Expected one RikkaHub route")
    address = ipaddress.ip_network(matches[0]["ip"][0])
    if address.version != 4 or address.prefixlen != 32 or address.is_global:
        raise ValueError("Expected the existing private virtual address")
    return matches[0], address.network_address


def plan(config):
    config = copy.deepcopy(config)
    rules = config["routing"]["rules"]
    prototype, address = existing_route(config)
    outbound_prototypes = [item for item in config["outbounds"] if item.get("tag") == RIKKA]
    if len(outbound_prototypes) != 1 or outbound_prototypes[0]["protocol"] != "freedom":
        raise ValueError("Expected the existing RikkaHub redirect")
    outbound = copy.deepcopy(outbound_prototypes[0])
    outbound["tag"] = MIMI
    outbound["settings"]["redirect"] = f"127.0.0.1:{PORT}"
    rule = {**prototype, "port": str(PORT), "network": "tcp", "outboundTag": MIMI}
    existing_rules = [item for item in rules if item.get("outboundTag") == MIMI]
    existing_outbounds = [item for item in config["outbounds"] if item.get("tag") == MIMI]
    if existing_rules or existing_outbounds:
        if existing_rules != [rule] or existing_outbounds != [outbound] or rules.index(rule) > rules.index(prototype):
            raise ValueError("MIMI route already exists with a different configuration")
        return config, False
    for item in rules:
        if address.compressed + "/32" in item.get("ip", []) and str(item.get("port")) == str(PORT):
            raise ValueError("MIMI virtual port is already in use")
    rules.insert(rules.index(prototype), rule)
    config["outbounds"].append(outbound)
    return config, True


def authorize(blob):
    if not re.fullmatch(r"[A-Za-z0-9+/=]{60,120}", blob):
        raise ValueError("Invalid MIMI public key")
    raw = base64.b64decode(blob, validate=True)
    if not raw.startswith(b"\x00\x00\x00\x0bssh-ed25519\x00\x00\x00\x20") or len(raw) != 51:
        raise ValueError("Expected an Ed25519 public key")
    keyfile = Path.home() / ".ssh" / "authorized_keys"
    entry = (f'restrict,port-forwarding,permitlisten="127.0.0.1:{PORT}",'
             'permitopen="127.0.0.1:1",command="/bin/false" '
             f"ssh-ed25519 {blob} mimi-media-forward")
    existing = keyfile.read_text() if keyfile.exists() else ""
    lines = [line for line in existing.splitlines() if blob in line.split()]
    if lines == [entry]:
        return
    if lines:
        raise ValueError("MIMI key exists with different options")
    keyfile.parent.mkdir(mode=0o700, exist_ok=True)
    with os.fdopen(os.open(keyfile, os.O_WRONLY | os.O_CREAT | os.O_APPEND, 0o600), "a") as output:
        if existing and not existing.endswith("\n"):
            output.write("\n")
        output.write(entry + "\n")


def load(config):
    desired, changed = plan(config)
    if not changed:
        print("MIMI route already installed")
        return
    subprocess.run(["systemctl", "is-active", "--quiet", UNIT], check=True)
    with tempfile.TemporaryDirectory(prefix=".mimi-route-", dir=CONFIG.parent) as scratch:
        candidate = Path(scratch) / "config.json"
        candidate.write_text(json.dumps(desired, ensure_ascii=False, indent=2) + "\n")
        shutil.copystat(CONFIG, candidate)
        owner = CONFIG.stat()
        os.chown(candidate, owner.st_uid, owner.st_gid)
        subprocess.run([XRAY, "run", "-test", "-config", str(candidate)], check=True,
                       stdout=subprocess.DEVNULL, stderr=subprocess.DEVNULL)
        backup = CONFIG.with_name(CONFIG.name + ".before-mimi-" + time.strftime("%Y%m%d-%H%M%S"))
        with os.fdopen(os.open(backup, os.O_WRONLY | os.O_CREAT | os.O_EXCL, 0o600), "wb") as save:
            save.write(CONFIG.read_bytes())
        os.replace(candidate, CONFIG)
        try:
            subprocess.run(["systemctl", "reload-or-restart", UNIT], check=True)
            subprocess.run(["systemctl", "is-active", "--quiet", UNIT], check=True)
        except subprocess.CalledProcessError:
            rollback = Path(scratch) / "rollback.json"
            rollback.write_bytes(backup.read_bytes())
            shutil.copystat(CONFIG, rollback)
            os.chown(rollback, owner.st_uid, owner.st_gid)
            os.replace(rollback, CONFIG)
            subprocess.run(["systemctl", "restart", UNIT], check=True)
            raise
    print("MIMI route validated and installed")


def main():
    parser = argparse.ArgumentParser()
    parser.add_argument("action", choices=["endpoint", "authorize", "apply"])
    parser.add_argument("key", nargs="?")
    args = parser.parse_args()
    config = json.loads(CONFIG.read_text())
    _, address = existing_route(config)
    if args.action == "endpoint":
        print(address)
    elif args.action == "authorize":
        authorize(args.key or "")
    else:
        load(config)


if __name__ == "__main__":
    main()
