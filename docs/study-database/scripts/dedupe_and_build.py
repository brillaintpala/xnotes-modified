import json
import re
from pathlib import Path

ROOT = Path(__file__).resolve().parent.parent
DB_PATH = ROOT / "database.json"

def normalize_words(text: str) -> str:
    return " ".join(re.findall(r"[a-z0-9]+", text.lower()))

def canonical_url(url: str) -> str:
    return url.strip().rstrip("/").lower()

def main():
    raw = json.loads(DB_PATH.read_text(encoding="utf-8"))
    seen_urls = set()
    seen_word_keys = set()
    cleaned = []
    skipped = []

    for entry in raw:
        url_key = canonical_url(entry["url"])
        word_key = (normalize_words(entry["name"]), normalize_words(entry.get("edition_or_version", "")))
        if url_key in seen_urls or word_key in seen_word_keys:
            skipped.append(entry["name"])
            continue
        seen_urls.add(url_key)
        seen_word_keys.add(word_key)
        cleaned.append(entry)

    DB_PATH.write_text(json.dumps(cleaned, indent=2, ensure_ascii=False) + "\n", encoding="utf-8")

    exams = ["JEE", "NEET", "KEAM", "NCERT"]
    readme_lines = [
        "# X-Notes Master Study Database (JEE · NEET · KEAM · NCERT)",
        "",
        "A curated, **word-by-word & edition-checked deduplicated** master index of study material repositories, official exam portals, and NCERT PDF sources designed for **Notepad (`com.zui.notes`)**.",
        "",
        f"- **Total verified unique sources**: `{len(cleaned)}`",
        "- **Deduplication**: Checked by canonical URL + word-by-word normalized title + edition/version (`scripts/dedupe_and_build.py`).",
        "- **How to use in Notepad**: Triple-tap **`Notepad`** in the top-right corner → **GitHub** tab → paste any GitHub repository URL below to browse folders and download PDFs in parallel.",
        "",
        "## Quick Navigation",
        "",
        "| Exam / Category | File | Count |",
        "|---|---|---|",
    ]
    for ex in exams:
        cnt = sum(1 for e in cleaned if e["exam"] == ex)
        readme_lines.append(f"| **{ex}** | [`{ex}.md`]({ex}.md) | {cnt} |")

    readme_lines.append("")

    for ex in exams:
        group = [e for e in cleaned if e["exam"] == ex]
        section = [
            f"## {ex}",
            "",
            "| Name | Subjects | Edition / Version | Type | Link | Notes |",
            "|---|---|---|---|---|---|",
        ]
        for e in group:
            subs = ", ".join(e["subjects"])
            section.append(
                f"| **{e['name']}** | {subs} | {e['edition_or_version']} | `{e['type']}` | [Open]({e['url']}) | {e['notes']} |"
            )
        section.append("")
        readme_lines.extend(section)
        (ROOT / f"{ex}.md").write_text("\n".join([f"# {ex} Study Materials", ""] + section[2:]), encoding="utf-8")

    (ROOT / "README.md").write_text("\n".join(readme_lines), encoding="utf-8")
    print(f"Built database: {len(cleaned)} unique entries, {len(skipped)} duplicates skipped.")

if __name__ == "__main__":
    main()
