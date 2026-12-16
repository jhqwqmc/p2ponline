import csv
import hashlib
import http.client
import json
import os
import re
import secrets
import sys
import time
import zipfile
from dataclasses import dataclass
from pathlib import Path

ROOT = Path(__file__).resolve().parents[2]
LOADERS = {"fabric": "Fabric", "forge": "Forge", "neoforge": "NeoForge"}


@dataclass(frozen=True)
class Artifact:
    path: Path
    minecraft: str
    loader: str
    version: str
    sha512: str

    @property
    def number(self):
        return f"{self.version}-{self.loader}-{self.minecraft}"

    def metadata(self, project, channel, changelog):
        return {
            "project_id": project,
            "name": f"P2P Online {self.version} for {LOADERS[self.loader]} {self.minecraft}",
            "version_number": self.number,
            "version_type": channel,
            "game_versions": [self.minecraft],
            "loaders": [self.loader],
            "environment": "client_only",
            "changelog": changelog,
            "dependencies": [],
            "featured": False,
            "file_parts": ["file"],
            "primary_file": "file",
        }


def rows(path):
    with (ROOT / path).open(encoding="utf-8-sig", newline="") as source:
        return list(csv.DictReader(source))


def artifacts():
    loader = os.getenv("MOD_LOADER", "all")
    selection = os.getenv("MC_VERSIONS", "").strip()
    wanted = {v.strip() for v in selection.split(",")} if selection else set()
    if loader not in (*LOADERS, "all") or any(not re.fullmatch(r"\d+(?:\.\d+){1,2}", v) for v in wanted):
        raise ValueError("Invalid loader or Minecraft version")
    properties = (ROOT / "gradle.properties").read_text(encoding="utf-8")
    version, = re.findall(r"^modVersion=([\w.+-]+)$", properties, re.M | re.ASCII)
    verified = {r["file"]: r for r in rows("build/reports/targets.csv")}
    result = []
    for row in rows(".gradle/versions/targets.csv"):
        mc, kind = row["minecraft"], row["loader"]
        if (loader != "all" and loader != kind) or (wanted and mc not in wanted):
            continue
        name = f"p2ponline-{kind}-{version}-mc{mc}.jar"
        path = ROOT / "target/client" / kind / name
        check = verified.get(name)
        if not check or check["java"] != row["java"]:
            raise ValueError(f"Missing Gradle verification for {name}")
        with zipfile.ZipFile(path) as jar:
            manifest = jar.read("META-INF/MANIFEST.MF").decode("utf-8").splitlines()
            for attribute in (
                f"Implementation-Version: {version}",
                f"P2P-Minecraft: {mc}",
                f"P2P-Loader: {kind}",
                f"P2P-Java: {row['java']}",
            ):
                if attribute not in manifest:
                    raise ValueError(f"Incorrect manifest in {name}")
        result.append(Artifact(path, mc, kind, version, hashlib.sha512(path.read_bytes()).hexdigest()))
    if not result or wanted - {a.minecraft for a in result}:
        raise ValueError("No matching JAR for one or more requested Minecraft versions")
    if len({a.number for a in result}) != len(result):
        raise ValueError("Duplicate version in the build matrix")
    return result


def multipart(artifact, metadata):
    boundary = secrets.token_hex(24)
    data = json.dumps(metadata, ensure_ascii=False)
    jar = artifact.path.read_bytes()
    if hashlib.sha512(jar).hexdigest() != artifact.sha512:
        raise ValueError(f"File changed during publishing: {artifact.path.name}")
    first = (
        f'--{boundary}\r\nContent-Disposition: form-data; name="data"\r\n'
        f'Content-Type: application/json\r\n\r\n{data}\r\n'
        f'--{boundary}\r\nContent-Disposition: form-data; name="file"; filename="{artifact.path.name}"\r\n'
        'Content-Type: application/java-archive\r\n\r\n'
    )
    return f"multipart/form-data; boundary={boundary}", first.encode() + jar + f"\r\n--{boundary}--\r\n".encode()


def request(path, *, method="GET", upload=None, changes=None):
    headers = {
        "Authorization": os.environ["MODRINTH_TOKEN"],
        "User-Agent": "jhqwqmc/p2ponline-release (https://github.com/jhqwqmc/p2ponline)",
        "Accept": "application/json",
    }
    body = None
    if upload is not None:
        method = "POST"
        headers["Content-Type"], body = upload
    elif changes is not None:
        method = "PATCH"
        headers["Content-Type"] = "application/json"
        body = json.dumps(changes, ensure_ascii=False).encode()
    # Only retry rate limits, a lost response can still mean the upload succeeded
    for attempt in range(4):
        conn = http.client.HTTPSConnection("api.modrinth.com", timeout=90)
        try:
            conn.request(method, "/v2" + path, body=body, headers=headers)
            response = conn.getresponse()
            raw = response.read()
        finally:
            conn.close()
        if 200 <= response.status < 300:
            return json.loads(raw) if raw else None
        if response.status == 429 and attempt < 3:
            wait = response.getheader("Retry-After") or response.getheader("X-Ratelimit-Reset") or "60"
            time.sleep(max(1, int(float(wait)) + 1))
            continue
        raise RuntimeError(f"Modrinth {method} {path} returned HTTP {response.status}")


def version_file(entry, project, item):
    files = entry.get("files") or []
    if (
        entry.get("project_id") != project
        or entry.get("version_number") != item.number
        or not re.fullmatch(r"[A-Za-z0-9]+", entry.get("id") or "")
        or entry.get("game_versions") != [item.minecraft]
        or entry.get("loaders") != [item.loader]
        or entry.get("status", "listed") not in ("listed", "unlisted")
        or len(files) != 1
        or files[0].get("primary") is not True
    ):
        return None
    name = files[0].get("filename")
    digest = (files[0].get("hashes") or {}).get("sha512") or ""
    legacy = f"p2ponline-{item.loader}-{item.minecraft}-{item.version}.jar"
    if name not in (item.path.name, legacy) or not re.fullmatch(r"[0-9a-f]{128}", digest):
        return None
    return name, digest


def plan_version(entries, project, item):
    current, previous = [], []
    for entry in entries:
        jar = version_file(entry, project, item)
        if not jar:
            raise ValueError(f"Version conflict for {item.number}. Check Modrinth before retrying")
        if jar == (item.path.name, item.sha512):
            current.append(entry)
        else:
            previous.append(entry)
    if (
        len(current) > 1
        or len(previous) > 1
        or len({v["id"] for v in entries}) != len(entries)
        or len({v.get("status", "listed") for v in entries}) > 1
    ):
        raise ValueError(f"Version conflict for {item.number}. Check Modrinth before retrying")
    return item, current[0] if current else None, previous[0] if previous else None


def verify(entry, project, item, channel):
    if (
        not entry
        or version_file(entry, project, item) != (item.path.name, item.sha512)
        or entry.get("version_type") != channel
    ):
        raise RuntimeError(f"Unexpected response for {item.number}. Check Modrinth before retrying")


def retire_previous(project, item, channel, current, previous):
    # An interrupted upload can leave both versions on Modrinth
    replacement = request("/version/" + current["id"])
    verify(replacement, project, item, channel)
    old = request("/version/" + previous["id"])
    if (
        replacement["id"] != current["id"]
        or not old
        or old.get("id") != previous["id"]
        or version_file(old, project, item) != version_file(previous, project, item)
        or old.get("status", "listed") != replacement.get("status", "listed")
    ):
        raise RuntimeError(f"Unexpected response for {item.number}. Kept the previous version")
    request("/version/" + previous["id"], method="DELETE")
    print("Replaced", item.path.name, previous["id"], "->", current["id"], flush=True)


def project_versions(reference):
    info = request("/project/" + reference)
    project = info.get("id")
    if (
        not re.fullmatch(r"[A-Za-z0-9]+", project or "")
        or (project != reference and (info.get("slug") or "").lower() != reference.lower())
    ):
        raise ValueError("Unexpected project ID from Modrinth. Check MODRINTH_PROJECT_ID")

    kind, status = info.get("project_type"), info.get("status")
    print(f"Modrinth project {project} (project_type={kind}, status={status})", flush=True)
    # New drafts report "project" until the first upload
    empty_draft = (
        kind == "project"
        and status == "draft"
        and info.get("versions") == []
        and info.get("loaders") == []
        and not info.get("game_versions")
    )
    if kind != "mod" and not empty_draft:
        raise ValueError(f"Modrinth project {project} is not a mod or an empty draft. Check MODRINTH_PROJECT_ID")

    versions = request(f"/project/{project}/version")
    if not isinstance(versions, list) or (empty_draft and versions):
        raise ValueError(f"Unexpected version list for Modrinth project {project}. Check the project before retrying")
    return project, versions


def publish(items, channel, notes):
    reference = os.getenv("MODRINTH_PROJECT_ID", "").strip()
    if not re.fullmatch(r"[A-Za-z0-9_-]+", reference) or not os.getenv("MODRINTH_TOKEN", "").strip():
        raise ValueError("Configure MODRINTH_PROJECT_ID and MODRINTH_TOKEN before publishing")
    project, versions = project_versions(reference)
    existing = {}
    known_ids = set()
    for entry in versions:
        existing.setdefault(entry["version_number"], []).append(entry)
        known_ids.add(entry["id"])

    plan = [plan_version(existing.get(item.number, []), project, item) for item in items]
    created = replaced = edited = 0
    for item, current, previous in plan:
        if current is None:
            print("Replacing" if previous else "Uploading", item.path.name, flush=True)
            metadata = item.metadata(project, channel, notes)
            if previous:
                if not notes:
                    metadata["changelog"] = previous.get("changelog") or ""
                for field in ("featured", "dependencies", "status"):
                    if field in previous:
                        metadata[field] = previous[field]
            current = request("/version", upload=multipart(item, metadata))
            verify(current, project, item, channel)
            if current["id"] in known_ids:
                raise RuntimeError(f"Unexpected response for {item.number}: reused version ID")
            known_ids.add(current["id"])
            if not previous:
                created += 1
                continue
        else:
            changes = {}
            if current.get("version_type") != channel:
                changes["version_type"] = channel
            if notes and notes != current.get("changelog"):
                changes["changelog"] = notes
            if changes:
                request("/version/" + current["id"], changes=changes)
                print("Updated details", item.path.name)
                edited += 1
            elif not previous:
                print("Already published", item.path.name)

        if previous:
            retire_previous(project, item, channel, current, previous)
            replaced += 1
    print(f"Created {created}, replaced {replaced}, edited {edited}")


def main():
    channel = os.getenv("RELEASE_TYPE", "release")
    mode = os.getenv("DRY_RUN", "true").lower()
    if channel not in {"release", "beta", "alpha"} or mode not in {"false", "true"}:
        raise ValueError("Invalid channel or dry run setting")
    items = artifacts()
    print(f"Selected {len(items)} JARs for {channel}")
    if mode == "true":
        for item in items:
            print("Preview", item.number, item.path.name)
        return
    publish(items, channel, os.getenv("CHANGELOG", ""))


if __name__ == "__main__":
    try:
        main()
    except (OSError, ValueError, KeyError, RuntimeError, http.client.HTTPException, zipfile.BadZipFile) as exc:
        sys.exit(str(exc))
