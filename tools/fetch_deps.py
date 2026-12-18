#!/usr/bin/env python3
"""Resolve/download Material Components AAR/JAR deps for manual build (no Gradle).

Reads POMs from Google Maven + Maven Central, picks highest version per
group:artifact, downloads .aar (fallback .jar) into tools/deps/.
Usage: fetch_deps.py [group:artifact:version ...]  (default: material 1.12.0)
"""
import os
import re
import sys
import urllib.request
import xml.etree.ElementTree as ET

ROOT = os.path.dirname(os.path.dirname(os.path.abspath(__file__)))
DEPS = os.path.join(ROOT, "tools", "deps")
REPOS = ["https://dl.google.com/dl/android/maven2",
         "https://repo.maven.apache.org/maven2"]
NS = {"m": "http://maven.apache.org/POM/4.0.0"}


def fetch(url):
    req = urllib.request.Request(url, headers={"User-Agent": "xiaolu-fetch-deps"})
    with urllib.request.urlopen(req, timeout=60) as r:
        return r.read()


def pom_url(g, a, v):
    path = f"{g.replace('.', '/')}/{a}/{v}/{a}-{v}.pom"
    for repo in REPOS:
        try:
            return fetch(f"{repo}/{path}")
        except Exception:
            continue
    return None


def ver_key(v):
    parts = re.split(r"[.\-]", v)
    return tuple((0, int(p)) if p.isdigit() else (1, p) for p in parts)


def parse_deps(g, a, v, seen_poms):
    data = pom_url(g, a, v)
    if data is None:
        print(f"WARN no pom {g}:{a}:{v}")
        return []
    root = ET.fromstring(data)
    props = {}
    pel = root.find("m:properties", NS)
    if pel is not None:
        for child in pel:
            props[child.tag.split("}")[-1]] = child.text or ""
    # parent pom properties (one level, best effort)
    parent = root.find("m:parent", NS)
    if parent is not None:
        pg = parent.findtext("m:groupId", "", NS)
        pa = parent.findtext("m:artifactId", "", NS)
        pv = parent.findtext("m:version", "", NS)
        if (pg, pa, pv) not in seen_poms:
            seen_poms.add((pg, pa, pv))
            pdata = pom_url(pg, pa, pv)
            if pdata:
                proot = ET.fromstring(pdata)
                ppel = proot.find("m:properties", NS)
                if ppel is not None:
                    for child in ppel:
                        props.setdefault(child.tag.split("}")[-1], child.text or "")

    def sub(s):
        if not s:
            return s
        return re.sub(r"\$\{([^}]+)\}",
                      lambda m: props.get(m.group(1), m.group(0)), s)

    out = []
    deps_el = root.find("m:dependencies", NS)
    if deps_el is None:
        return out
    for dep in deps_el.findall("m:dependency", NS):
        scope = dep.findtext("m:scope", "compile", NS)
        if scope in ("test", "provided", "system"):
            continue
        dg = sub(dep.findtext("m:groupId", "", NS))
        da = sub(dep.findtext("m:artifactId", "", NS))
        dv = sub(dep.findtext("m:version", "", NS))
        dtype = dep.findtext("m:type", "jar", NS)
        dv = dv.strip().strip("[]()").split(",")[0].strip()
        if not dv or "${" in dv or dtype == "pom":
            continue

        if dg == "org.jetbrains.kotlin" and da.startswith("kotlin-stdlib"):
            continue  # kotlinc ships stdlib, already dexed
        if dg == "org.jetbrains" and da == "annotations":
            continue  # compile-time only
        out.append((dg, da, dv))
    return out


def resolve(roots):
    chosen = {}
    queue = list(roots)
    seen_poms = set()
    while queue:
        g, a, v = queue.pop(0)
        cur = chosen.get((g, a))
        if cur and ver_key(cur) >= ver_key(v):
            continue
        chosen[(g, a)] = v
        for dep in parse_deps(g, a, v, seen_poms):
            queue.append(dep)
    return sorted((g, a, v) for (g, a), v in chosen.items())


def download(g, a, v):
    # KMP artifacts: newer versions ship classes in -jvm variant only
    alias = {("androidx.annotation", "annotation"): ("annotation-jvm", "1.6.0"),
             ("androidx.lifecycle", "lifecycle-common"): ("lifecycle-common-jvm", "2.7.0"),
             ("androidx.collection", "collection"): ("collection-jvm", "1.4.0")}
    if (g, a) in alias and ver_key(v) >= ver_key(alias[(g, a)][1]):
        a = alias[(g, a)][0]
    os.makedirs(DEPS, exist_ok=True)
    base = f"{g.replace('.', '/')}/{a}/{v}/{a}-{v}"
    for ext in ("aar", "jar"):
        dest = os.path.join(DEPS, f"{a}-{v}.{ext}")
        if os.path.exists(dest) and os.path.getsize(dest) > 0:
            return dest
        for repo in REPOS:
            try:
                data = fetch(f"{repo}/{base}.{ext}")
            except Exception:
                continue
            with open(dest, "wb") as f:
                f.write(data)
            return dest
    raise SystemExit(f"FAILED download {g}:{a}:{v}")


def main():
    roots = []
    for arg in sys.argv[1:] or ["com.google.android.material:material:1.12.0"]:
        g, a, v = arg.split(":")
        roots.append((g, a, v))
    deps = resolve(roots)
    for g, a, v in deps:
        path = download(g, a, v)
        print(f"{g}:{a}:{v} -> {os.path.basename(path)} {os.path.getsize(path)}")
    with open(os.path.join(DEPS, "deps.txt"), "w") as f:
        for g, a, v in deps:
            f.write(f"{g}:{a}:{v}\n")
    print(f"DEPS_DONE {len(deps)}")


if __name__ == "__main__":
    main()
