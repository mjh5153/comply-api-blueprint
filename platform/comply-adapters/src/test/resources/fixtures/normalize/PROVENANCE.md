# Normalization fixtures: provenance

<!-- implements: TEST-02 -->

Downloaded once, with human approval, on 2026-11-23 (P2b Gate A decision "download once, trim").
No test downloads anything; these files are the only copies in git.

| Fixture | Source URL | SHA-256 of the full download |
|---|---|---|
| nist/catalog-excerpt.json | https://raw.githubusercontent.com/usnistgov/oscal-content/v1.6.0/nist.gov/SP800-53/rev5/json/NIST_SP-800-53_rev5_catalog.json | 64ca6b4161de51ab6af098a7d101d326f14c95e1abf721396cd8a049e8115eeb |
| ecfr/part-160.xml | https://www.ecfr.gov/api/versioner/v1/full/2026-11-19/title-45.xml?part=160 | 1a566e0a2ab4b14d70c9941203ecaf9a8cabdc1e7dce6dfdd8fa1a64e129b0f2 |
| ecfr/part-162.xml | https://www.ecfr.gov/api/versioner/v1/full/2026-05-26/title-45.xml?part=162 | 10a3f78bfdf79d3878b001f7d2422fac988e8f5dac6ea90cdc8dde59d3b25382 |
| ecfr/part-164.xml | https://www.ecfr.gov/api/versioner/v1/full/2026-11-19/title-45.xml?part=164 | 4a623a2916f74d0d0446949f7ec002458d951bbaccf6c963b9077cb125bc205d |
| (main) comply/schemas/oscal/1.2.3/oscal_catalog_schema.json, unmodified | https://github.com/usnistgov/OSCAL/releases/download/v1.2.3/oscal_catalog_schema.json | ab95836e9e8dfeb6fde80007f6cc76fa3192f595d427c751a3f3923c3f474fc2 |

Each eCFR part was taken at its own latest amendment date, as the job fetches it. The dates came from
the versioner (not checked in): versions-160.json 572d38c7…99eda, versions-162.json 1b416673…084ba,
versions-164.json 7ec61a2a…4d334d2.

The full NIST catalog passed the vendored OSCAL 1.2.3 schema on 2026-11-23 (Task 1, scratch check).

## What was kept

- NIST: catalog uuid and metadata (oscal-version 1.2.3); group `ac` with `ac-1`, `ac-2` and all its
  enhancements, and `ac-13` (withdrawn); only back-matter resources referenced by the kept links.
- eCFR: per part the `DIV5` with `HEAD`, `AUTH` and `SOURCE`; Part 160 §160.103 (definitions);
  Part 162 §162.100 and §162.103; Part 164 §164.104 (applicability), §164.308 (requirements with
  implementation specifications), §164.404 (an exception).

## Trim script (run once with `python3 -I`, not kept in the repo)

```python
"""Trims the P2b fixtures. Usage: python3 -I trim.py <download dir> <fixtures dir>."""
import json
import sys
import xml.etree.ElementTree as ET

src, out = sys.argv[1], sys.argv[2]

# NIST: metadata, group "ac" with ac-1, ac-2 (and all its enhancements) and ac-13 (withdrawn),
# and only the back-matter resources the kept links reference.
catalog = json.load(open(src + "/nist-catalog.json", encoding="utf-8"))["catalog"]
ac = next(g for g in catalog["groups"] if g["id"] == "ac")
kept = [c for c in ac["controls"] if c["id"] in ("ac-1", "ac-2", "ac-13")]
group = {k: v for k, v in ac.items() if k != "controls"}
group["controls"] = kept


def hrefs(node, found):
    if isinstance(node, dict):
        for link in node.get("links", []):
            if link.get("href", "").startswith("#"):
                found.add(link["href"][1:])
        for value in node.values():
            hrefs(value, found)
    elif isinstance(node, list):
        for value in node:
            hrefs(value, found)
    return found


wanted = hrefs(kept, set())
excerpt = {"catalog": {"uuid": catalog["uuid"], "metadata": catalog["metadata"], "groups": [group]}}
resources = [r for r in catalog.get("back-matter", {}).get("resources", []) if r["uuid"] in wanted]
if resources:
    excerpt["catalog"]["back-matter"] = {"resources": resources}
with open(out + "/nist/catalog-excerpt.json", "w", encoding="utf-8") as f:
    json.dump(excerpt, f, indent=2, ensure_ascii=False)
    f.write("\n")

# eCFR: per part keep DIV5 with HEAD, AUTH and SOURCE, and only the listed sections inside their subparts.
keep = {"160": {"160.103"}, "162": {"162.100", "162.103"}, "164": {"164.104", "164.308", "164.404"}}
for part, sections in keep.items():
    tree = ET.parse(src + "/full-" + part + ".xml")
    root = tree.getroot()
    for child in list(root):
        if child.tag in ("HEAD", "AUTH", "SOURCE"):
            continue
        if child.tag == "DIV6":
            for sub in list(child):
                if sub.tag != "HEAD" and sub.get("N") not in sections:
                    child.remove(sub)
            if all(sub.tag == "HEAD" for sub in child):
                root.remove(child)
            continue
        if child.tag == "DIV8" and child.get("N") in sections:
            continue
        root.remove(child)
    tree.write(out + "/ecfr/part-" + part + ".xml", encoding="utf-8", xml_declaration=True)
```
