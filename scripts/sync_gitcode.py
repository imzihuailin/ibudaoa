"""Publish the GitHub main tree and stable APK releases to GitCode."""
import hashlib
import json
import os
import re
import subprocess
import tempfile
import time
import urllib.error
import urllib.parse
import urllib.request

SOURCE = "imzihuailin/ibudaoa"
TARGET = "gcw_EtU4bdEe/ibudaoa"
WEB = f"https://gitcode.com/{TARGET}"
API = f"https://api.gitcode.com/api/v5/repos/{TARGET}/releases"
GITHUB_DOWNLOAD = f"https://github.com/{SOURCE}/releases/latest"
GITCODE_DOWNLOAD = f"{WEB}/releases"
MIRROR_MESSAGE = "Sync GitHub main to GitCode"
TAG_PATTERN = re.compile(r"v(\d+)\.(\d+)\.(\d+)")


def git(*args, data=None, strip=True, env=None):
    output = subprocess.check_output(
        ["git", "-c", "credential.helper=", "-c",
         'credential.helper=!f() { echo username=oauth2; echo password="$GITCODE_TOKEN"; }; f',
         "-c", "user.name=ibudaoa mirror", "-c", "user.email=mirror@users.noreply.github.com",
         *args], input=data, text=True, env=env,
    )
    return output.strip() if strip else output


def mirror_readme(source):
    if source.count(GITHUB_DOWNLOAD) != 1:
        raise RuntimeError("Expected one GitHub release link in README.md")
    return source.replace(GITHUB_DOWNLOAD, GITCODE_DOWNLOAD)


def sync_main():
    git("fetch", "--no-tags", f"{WEB}.git", "refs/heads/main")
    previous = git("rev-parse", "FETCH_HEAD")
    source = git("rev-parse", "HEAD")
    base = previous
    parents = git("show", "-s", "--format=%P", previous).split()
    if git("show", "-s", "--format=%s", previous) == MIRROR_MESSAGE and len(parents) in (1, 2):
        base = parents[-1]
        expected = mirror_readme(git("show", f"{base}:README.md", strip=False))
        if (git("diff", "--name-only", base, previous) != "README.md"
                or git("show", f"{previous}:README.md", strip=False) != expected):
            raise RuntimeError("GitCode main has independent changes")
        if base == source:
            return
    git("merge-base", "--is-ancestor", base, source)
    mode = git("ls-tree", source, "README.md").split()[0]
    readme = mirror_readme(git("show", f"{source}:README.md", strip=False))
    blob = git("hash-object", "-w", "--stdin", data=readme)
    with tempfile.TemporaryDirectory() as directory:
        index_env = dict(os.environ, GIT_INDEX_FILE=os.path.join(directory, "index"))
        git("read-tree", source, env=index_env)
        git("update-index", "--cacheinfo", f"{mode},{blob},README.md", env=index_env)
        tree = git("write-tree", env=index_env)
    parents = ["-p", previous, "-p", source] if previous != source else ["-p", source]
    commit = git("commit-tree", tree, *parents, "-m", MIRROR_MESSAGE)
    git("push", f"{WEB}.git", f"{commit}:refs/heads/main")


def request(url, *, method="GET", headers=None, data=None, missing=()):
    try:
        req = urllib.request.Request(url, data=data, headers=headers or {}, method=method)
        with urllib.request.urlopen(req, timeout=90) as response:
            return response.read()
    except urllib.error.HTTPError as error:
        body = error.read()
        if error.code in missing:
            if error.code != 400 or b"Release not found" in body:
                return None
        raise RuntimeError(f"{method} request failed with HTTP {error.code}") from None
    except urllib.error.URLError:
        raise RuntimeError(f"{method} request failed to connect") from None


def gitcode(path="", *, method="GET", fields=None, missing=()):
    response = request(
        API + path, method=method, missing=missing,
        headers={"PRIVATE-TOKEN": os.environ["GITCODE_TOKEN"], "Content-Type": "application/json"},
        data=json.dumps(fields).encode() if fields is not None else None,
    )
    return json.loads(response) if response else None


def digest(data):
    return hashlib.sha256(data).hexdigest()


def sync_release(release):
    tag = release["tag_name"]
    apk = f"ibudaoa-{tag[1:]}.apk"
    names = (apk, apk + ".sha256")
    assets = {a["name"]: a for a in release["assets"] if a["state"] == "uploaded"}
    if any(name not in assets for name in names):
        raise RuntimeError(f"{tag} is missing the APK or its SHA-256 file")
    files = {name: request(assets[name]["browser_download_url"]) for name in names}
    if files[names[1]].decode().split()[0].lower() != digest(files[apk]):
        raise RuntimeError(f"{tag} APK checksum mismatch")

    ref = f"refs/tags/{tag}"
    local = git("rev-parse", ref)
    remote = git("ls-remote", "--refs", f"{WEB}.git", ref)
    if remote and remote.split()[0] != local:
        raise RuntimeError(f"GitCode tag conflict: {tag}")
    if not remote:
        git("push", f"{WEB}.git", f"{ref}:{ref}")

    current = gitcode(f"/{tag}", missing=(400, 404))
    fields = {"tag_name": tag, "name": release["name"] or tag, "body": release["body"] or ""}
    existing = {item["name"] for item in (current or {}).get("assets", [])}
    for name, data in files.items():
        if name in existing:
            verify_download(tag, name, data)
    if current is None:
        gitcode(method="POST", fields=fields)
    elif any(current.get(key) != value for key, value in fields.items()):
        gitcode(f"/{tag}", method="PATCH", fields={"name": fields["name"], "body": fields["body"]})
    for name, data in files.items():
        if name not in existing:
            query = urllib.parse.urlencode({"file_name": name, "file_size": len(data)})
            upload = gitcode(f"/{tag}/upload_url?{query}")
            if urllib.parse.urlsplit(upload["url"]).scheme != "https":
                raise RuntimeError("Expected an HTTPS attachment upload URL")
            request(upload["url"], method="PUT", headers=upload.get("headers"), data=data)
            verify_download(tag, name, data)
    print(f"GitCode release verified: {tag}")


def verify_download(tag, name, expected):
    url = f"{WEB}/releases/download/{tag}/{name}"
    for attempt in range(5):
        data = request(url, missing=(404,))
        if data is not None:
            if digest(data) != digest(expected):
                raise RuntimeError(f"GitCode download checksum mismatch: {tag}/{name}")
            return
        if attempt < 4:
            time.sleep(3)
    raise RuntimeError(f"GitCode download is unavailable: {tag}/{name}")


def main():
    if not os.environ.get("GITCODE_TOKEN"):
        raise SystemExit("Configure the GitHub Actions secret GITCODE_TOKEN")
    sync_main()
    selected = os.environ.get("RELEASE_TAG", "")
    if selected and not TAG_PATTERN.fullmatch(selected):
        raise SystemExit("Expected a release tag in vMAJOR.MINOR.PATCH format")
    releases = json.loads(subprocess.check_output(
        ["gh", "api", "--paginate", "--slurp", f"repos/{SOURCE}/releases?per_page=100"]
    ))
    eligible = []
    for page in releases:
        for release in page:
            tag = release["tag_name"]
            match = TAG_PATTERN.fullmatch(tag)
            if not match or release["draft"] or release["prerelease"]:
                continue
            version = tuple(map(int, match.groups()))
            if tag == selected or (not selected and version >= (1, 0, 8)):
                eligible.append((version, release))
    if selected and not eligible:
        raise SystemExit(f"No published stable release for {selected}")
    for _, release in sorted(eligible, key=lambda item: item[0]):
        sync_release(release)


if __name__ == "__main__":
    main()
