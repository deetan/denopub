#!/usr/bin/env bash
# Copy the owner's own history (data/Archive.kt: views, per-episode state, lists, positions) from the TV
# into a private git repo, so it survives kino.watch.
#
#   scripts/history-backup.sh            pull from the TV, commit and push if something changed
#   KINO_HISTORY_REPO=<dir>              the repo's folder (default ~/Projects/kinopub-history)
#
# denopub's own repo is public: this data must never be committed here. Read-only on the TV.
set -euo pipefail
cd "$(dirname "$0")/.."
export PATH="${ANDROID_HOME:-/opt/homebrew/share/android-commandlinetools}/platform-tools:/opt/homebrew/bin:$PATH"
REPO=${KINO_HISTORY_REPO:-$HOME/Projects/kinopub-history}
[[ -d $REPO/.git ]] || { echo "No repo at $REPO" >&2; exit 1; }

# The first device that has the export (emulators and phones do not).
SRC=/sdcard/Android/data/dev.dt.kinopub/files/archive.json
new=$(mktemp); trap 'rm -f "$new"' EXIT
dev=""
for d in $(adb devices | awk '$2=="device"{print $1}'); do
  if adb -s "$d" exec-out cat "$SRC" 2>/dev/null > "$new" && python3 -c 'import json,sys;json.load(open(sys.argv[1]))["titles"]' "$new" 2>/dev/null; then dev=$d; break; fi
done
[[ -n $dev ]] || { echo "No connected TV with $SRC (is it on? scripts/tv.sh connect)" >&2; exit 1; }

python3 - "$new" "$REPO" <<'PY'
import json, os, sys, datetime
new = json.load(open(sys.argv[1])); repo = sys.argv[2]
path = os.path.join(repo, "archive.json")
old = json.load(open(path)) if os.path.exists(path) else {}
# Merge, so a wiped or replaced TV can never shrink the backup.
titles = {**old.get("titles", {}), **new.get("titles", {})}
views = {(v["id"], v["s"], v["n"]): v for v in old.get("views", []) + new.get("views", [])}
out = {**old, **new, "titles": dict(sorted(titles.items(), key=lambda kv: int(kv[0]))),
       "views": sorted(views.values(), key=lambda v: (-v["last"], v["id"], v["s"], v["n"]))}
json.dump(out, open(path, "w"), ensure_ascii=False, indent=1)
day = lambda ts: datetime.date.fromtimestamp(ts).isoformat() if ts else "?"
serial = {"serial", "docuserial", "tvshow"}
last, count = {}, {}
for v in out["views"]:
    last[v["id"]] = max(last.get(v["id"], 0), v["last"]); count[v["id"]] = count.get(v["id"], 0) + 1
rows = []
for t in out["titles"].values():
    vids = (t.get("watching") or {}).get("videos", [])
    done = sum(1 for x in vids if x["st"] == 1)
    at = max([last.get(t["id"], 0)] + [x.get("at", 0) for x in vids])
    if done or t["id"] in last:
        rows.append((at, t, done, len(vids)))
rows.sort(key=lambda r: -r[0])
with open(os.path.join(repo, "HISTORY.md"), "w") as f:
    f.write("# Watched\n\n| Last | Title | Year | IMDb | Watched |\n|---|---|---|---|---|\n")
    for at, t, done, n in rows:
        imdb = "tt%07d" % t["imdb"] if t.get("imdb") else ""
        f.write("| %s | %s | %s | %s | %s |\n" % (day(at), t["title"].replace("|", "/"), t.get("year") or "", imdb,
                "%d/%d" % (done, n) if t.get("type") in serial else ("yes" if done else "part")))
    f.write("\n# Lists\n")
    for l in out.get("lists", []):
        f.write("\n## %s\n" % l["title"])
        for i in l["items"]:
            f.write("- %s\n" % out["titles"].get(str(i), {}).get("title", i))
print("%d titles, %d views, %d lists" % (len(out["titles"]), len(out["views"]), len(out.get("lists", []))))
PY
cd "$REPO"
git add -A
if git diff --cached --quiet; then echo "Nothing new"; exit 0; fi
git commit -qm "History $(date +%F)"
git push -q && echo "Pushed to $(git remote get-url origin)"
