"""Restore only the Rui demo. Requires Python 3.10+ on Windows."""
import hashlib
import json
import msvcrt
import subprocess
import tempfile
import time
import uuid
import zipfile
from pathlib import Path
from urllib.request import Request, ProxyHandler, build_opener

HOME = Path(__file__).resolve().parent
LIVE = HOME / "Village"
BASE = HOME / "Initial.zip"
SHA = "95504135166d7b8c8908f1a3c28c712d5c1629ff8eb67e57692cd4994cf69e98"
URL = "http://127.0.0.1:16333/collections/ravenwood_v1/points"
client = build_opener(ProxyHandler({}))


# Match Java UUID.nameUUIDFromBytes for the same UTF-8 path.
def uid(text):
    return str(uuid.UUID(bytes=hashlib.md5(text.encode()).digest(), version=3))


village = uid(str(LIVE))


def call(path, data, method="POST"):
    req = Request(URL + path, json.dumps(data).encode(),
                  {"Content-Type": "application/json"}, method=method)
    with client.open(req, timeout=15) as res:
        return json.load(res)["result"]


def records():
    query = {"filter": {"must": [{"key": "village", "match": {"value": village}}]},
             "limit": 100, "with_payload": True, "with_vector": True}
    rows = {}
    while True:
        page = call("/scroll", query)
        for p in page["points"]:
            if p["payload"]["village"] != village:
                raise RuntimeError("Unexpected village")
            rows[p["id"]] = p
        if page["next_page_offset"] is None:
            return rows
        query["offset"] = page["next_page_offset"]


# Only remove surplus points from this village.
def sync(target):
    before = records()
    if target:
        if set(target) - set(before) and call("", {"ids": list(set(target) - set(before))}):
            raise RuntimeError("Point ID belongs to another village")
        call("?wait=true", {"points": list(target.values())}, "PUT")
    extra = set(before) - set(target)
    if extra:
        call("/delete?wait=true", {"points": list(extra)})
    after = records()
    if after.keys() != target.keys():
        raise RuntimeError("Unexpected memory IDs")
    for k, p in after.items():
        if p["payload"] != target[k]["payload"] or any(
                abs(a-b) > 1e-6 for a,b in zip(p["vector"], target[k]["vector"], strict=True)):
            raise RuntimeError("Memory verification failed")


# The lock file can still exist after a clean shutdown.
def stopped():
    try:
        with (LIVE / "journal/LOCK").open("r+b") as lock:
            msvcrt.locking(lock.fileno(), msvcrt.LK_NBLCK, 1)
    except OSError as exc:
        raise RuntimeError("Village missing or busy. Stop the game with Ctrl+C first.") from exc


def reset():
    if LIVE.resolve() != LIVE or hashlib.sha256(BASE.read_bytes()).hexdigest() != SHA:
        raise RuntimeError("Invalid Village path or damaged Initial.zip")
    stopped()
    subprocess.run(["docker", "start", "ravenwood-qdrant"], check=True, timeout=45)
    for attempt in range(20):
        try:
            previous = records()
            break
        except OSError:
            if attempt == 19:
                raise
            time.sleep(1)
    backups = HOME / "Backups"
    backups.mkdir(exist_ok=True)
    folder = Path(tempfile.mkdtemp(prefix=time.strftime("%Y%m%d-%H%M%S-"), dir=backups))
    print("Backup:", folder)
    (folder / "memories.json").write_text(json.dumps(previous), encoding="utf8")
    stage = folder / "Prepared"
    target = {}
    with zipfile.ZipFile(BASE) as archive:
        for name in archive.namelist():
            if name.startswith("journal/"):
                archive.extract(name, stage)
        (stage / "snapshots").mkdir()
        for payload in json.loads(archive.read("memories.json")):
            # Rebuild point IDs for the current save path.
            payload["village"] = village
            point = uid(village + payload["role"] + str(payload["sequence"]))
            target[point] = {"id": point, "vector": payload.pop("vector"), "payload": payload}
    stopped()
    old = folder / "Village"
    # Publish the staged save only after verifying the vectors.
    LIVE.rename(old)
    try:
        sync(target)
        stage.rename(LIVE)
    # Restore the original files even if Qdrant rollback fails.
    except BaseException:
        try:
            sync(previous)
        finally:
            old.rename(LIVE)
        raise
    print("Reset complete. Rui / 8 original memories / investigation ready.")
    print("Start the game with Start-Rui.ps1.")


if __name__ == "__main__":
    try:
        with (HOME / "Backups.lock").open("a+b") as handle:
            msvcrt.locking(handle.fileno(), msvcrt.LK_NBLCK, 1)
            reset()
    except Exception as error:
        print("RESET FAILED:", error)
        raise SystemExit(1)
