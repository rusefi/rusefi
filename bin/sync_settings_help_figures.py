#!/usr/bin/env python3
"""Copy wiki figures into the rusEFI tuner's settings help.

The wiki keeps each figure twice, Images/figures/<name>-light.svg and <name>-dark.svg, and both
embed a web font. The tuner keeps one file per figure, settings_help/img/<name>.svg: the light
figure without its embedded fonts, plus the dark figure's colours as a
"@media (prefers-color-scheme: dark)" rule. The tuner (HelpSvg) picks the colours for its theme;
a browser does the same.

Usage:
  bin/sync_settings_help_figures.py              refresh every figure the help files use
  bin/sync_settings_help_figures.py pid-terms    also add figures by wiki name
  --wiki DIR    a rusefi_documentation checkout; default ../rusefi_documentation if present,
                else the files are downloaded from GitHub
"""

import argparse
import re
import sys
import urllib.error
import urllib.request
from pathlib import Path

REPO = Path(__file__).resolve().parent.parent
HELP_DIR = REPO / "java_console" / "ui" / "src" / "main" / "resources" / "settings_help"
IMG_DIR = HELP_DIR / "img"
RAW_URL = "https://raw.githubusercontent.com/rusefi/rusefi_documentation/master/Images/figures/"

FONT_FACE = re.compile(r"@font-face\s*\{[^}]*\}")
# the custom properties of the figure's colour scheme, declared on its svg{...} rule
SVG_RULE = re.compile(r"(?<![\w-])svg\s*\{([^}]*)\}")
DECLARATION = re.compile(r"(--[A-Za-z0-9_-]+)\s*:\s*([^;}]+)")
DARK_RULE = re.compile(r"@media\s*\(\s*prefers-color-scheme\s*:\s*dark\s*\)\s*\{\s*svg\s*\{[^}]*\}\s*\}")
STYLE_END = "</style>"
IMAGE_REF = re.compile(r"!\[[^\]]*\]\(img/([A-Za-z0-9_-]+)\.svg\)")


def used_figures():
    """Figure names the help files (not the README or template) refer to as img/<name>.svg."""
    names = set()
    for md in HELP_DIR.glob("*.md"):
        if md.name.lower() in ("readme.md", "template.md"):
            continue
        names.update(IMAGE_REF.findall(md.read_text(encoding="utf-8")))
    return names


def read_figure(name, theme, wiki):
    file_name = f"{name}-{theme}.svg"
    if wiki is not None:
        return (wiki / "Images" / "figures" / file_name).read_text(encoding="utf-8")
    try:
        with urllib.request.urlopen(RAW_URL + file_name, timeout=30) as response:
            return response.read().decode("utf-8")
    except urllib.error.URLError as e:
        raise SystemExit(f"Cannot download {RAW_URL + file_name}: {e}")


def colours(svg):
    rule = SVG_RULE.search(FONT_FACE.sub("", svg))
    if rule is None:
        return []
    return [(m.group(1), m.group(2).strip()) for m in DECLARATION.finditer(rule.group(1))]


def merge(light, dark):
    """The light figure without fonts, with the dark figure's changed colours as a media rule."""
    svg = DARK_RULE.sub("", FONT_FACE.sub("", light))
    light_values = dict(colours(light))
    changed = [(k, v) for k, v in colours(dark) if light_values.get(k) != v]
    if not changed:
        return svg
    if STYLE_END not in svg:
        raise ValueError("figure has no <style> element for its dark colours")
    rule = "@media (prefers-color-scheme: dark){svg{" + ";".join(f"{k}:{v}" for k, v in changed) + "}}\n"
    return svg.replace(STYLE_END, rule + STYLE_END, 1)


def main():
    parser = argparse.ArgumentParser(description=__doc__, formatter_class=argparse.RawDescriptionHelpFormatter)
    parser.add_argument("names", nargs="*", help="wiki figure names to add, e.g. pid-terms")
    parser.add_argument("--wiki", type=Path, help="rusefi_documentation checkout")
    args = parser.parse_args()

    wiki = args.wiki
    if wiki is None and (REPO.parent / "rusefi_documentation" / "Images" / "figures").is_dir():
        wiki = REPO.parent / "rusefi_documentation"
    names = sorted(used_figures() | set(args.names))
    if not names:
        print("No figures used in", HELP_DIR)
        return 0
    print("Source:", wiki if wiki is not None else RAW_URL)
    IMG_DIR.mkdir(parents=True, exist_ok=True)
    for name in names:
        light = read_figure(name, "light", wiki)
        dark = read_figure(name, "dark", wiki)
        svg = merge(light, dark)
        target = IMG_DIR / f"{name}.svg"
        old = target.read_text(encoding="utf-8") if target.exists() else None
        target.write_text(svg, encoding="utf-8", newline="\n")
        state = "added" if old is None else "updated" if old != svg else "unchanged"
        print(f"  img/{name}.svg  {len(svg) // 1024 + 1} KB  {state}")
    for leftover in sorted(IMG_DIR.glob("*-light.svg")) + sorted(IMG_DIR.glob("*-dark.svg")):
        print(f"  note: {leftover.name} is an old two-file copy; remove it once the help files use img/<name>.svg")
    return 0


if __name__ == "__main__":
    sys.exit(main())
