#!/usr/bin/env python3
"""Cross-surface i18n key and format-placeholder parity checker.

Verifies 1:1 EN <-> DE key parity and format placeholders across:
- Android: app/src/main/res/values/strings*.xml <-> values-de/strings*.xml
           feature/*/src/main/res/values/strings*.xml <-> values-de/strings*.xml
- Desktop: desktop/app/src/main/resources/i18n/values/strings*.xml <-> values-de/strings*.xml
- Plugins: plugins/**/translations/en.yaml <-> de.yaml
- Web:     web/src/i18n/en.json <-> de.json
"""

from __future__ import annotations

import json
import pathlib
import re
import sys
import tempfile
import xml.etree.ElementTree as ET
from typing import Any

import yaml

XML_FMT_RE = re.compile(r"%(?:\d+\$)?[-#+0,(]*\d*(?:\.\d+)?[bBhHsScCdoxXeEfgGaAtT](?![a-zA-Z])")
NAMED_FMT_RE = re.compile(r"\{([a-zA-Z_][a-zA-Z0-9_]*)\}")
SIMPLE_PCT_RE = re.compile(r"%(?:\d+\$)?[sdf]")


def _extract_placeholders(text: str, *, xml_mode: bool) -> list[str]:
    cleaned = text.replace("%%", "")
    tokens = [f"{{{m.group(1)}}}" for m in NAMED_FMT_RE.finditer(cleaned)]
    pct_re = XML_FMT_RE if xml_mode else SIMPLE_PCT_RE
    tokens.extend(m.group(0) for m in pct_re.finditer(cleaned))
    return sorted(tokens)


def _flatten_mapping(data: Any, prefix: str = "") -> dict[str, str]:
    out: dict[str, str] = {}
    if not isinstance(data, dict):
        return out
    for key, val in data.items():
        full = f"{prefix}.{key}" if prefix else str(key)
        if isinstance(val, dict):
            out.update(_flatten_mapping(val, full))
        elif val is None:
            out[full] = ""
        else:
            out[full] = str(val)
    return out


def _parse_android_xml(path: pathlib.Path) -> tuple[dict[str, tuple[str, bool]], list[str]]:
    errors: list[str] = []
    entries: dict[str, tuple[str, bool]] = {}
    try:
        root = ET.parse(path).getroot()
    except ET.ParseError as exc:
        return entries, [f"{path}:1: [I18N_XML_PARSE] {exc}"]
    for elem in root.findall("string"):
        name = elem.attrib.get("name", "").strip()
        if not name:
            continue
        if elem.attrib.get("translatable", "true").lower() == "false":
            continue
        formatted = elem.attrib.get("formatted", "true").lower() != "false"
        text = "".join(elem.itertext())
        if name in entries:
            errors.append(f"{path}:1: [I18N_DUP_KEY] Duplicate XML string key '{name}'")
        entries[name] = (text, formatted)
    for elem in root.findall("plurals"):
        name = elem.attrib.get("name", "").strip()
        if not name or elem.attrib.get("translatable", "true").lower() == "false":
            continue
        items = sorted(f"{i.attrib.get('quantity', '')}:{''.join(i.itertext())}" for i in elem.findall("item"))
        entries[f"plurals:{name}"] = (" | ".join(items), True)
    return entries, errors


def _compare_pair(
    root: pathlib.Path,
    en_path: pathlib.Path,
    de_path: pathlib.Path,
    en_map: dict[str, tuple[str, bool]],
    de_map: dict[str, tuple[str, bool]],
    *,
    xml_mode: bool,
) -> list[str]:
    errors: list[str] = []
    en_rel = en_path.relative_to(root).as_posix()
    de_rel = de_path.relative_to(root).as_posix()
    missing = sorted(set(en_map) - set(de_map))
    extra = sorted(set(de_map) - set(en_map))
    for key in missing:
        errors.append(f"{de_rel}:1: [I18N_MISSING_KEY] Missing DE key '{key}' (defined in {en_rel})")
    for key in extra:
        errors.append(f"{de_rel}:1: [I18N_EXTRA_KEY] Extra DE key '{key}' (not in {en_rel})")
    for key in sorted(set(en_map) & set(de_map)):
        en_val, en_fmt = en_map[key]
        de_val, de_fmt = de_map[key]
        if not (en_fmt and de_fmt):
            continue
        if key.startswith("plurals:"):
            continue
        en_ph = _extract_placeholders(en_val, xml_mode=xml_mode)
        de_ph = _extract_placeholders(de_val, xml_mode=xml_mode)
        if en_ph != de_ph:
            errors.append(
                f"{de_rel}:1: [I18N_PLACEHOLDER] Key '{key}' placeholders mismatch: en={en_ph} de={de_ph}"
            )
    return errors


def _check_xml_dir(root: pathlib.Path, en_dir: pathlib.Path, de_dir: pathlib.Path) -> list[str]:
    if not en_dir.is_dir():
        return []
    errors: list[str] = []
    en_files = sorted(en_dir.glob("strings*.xml"))
    for en_file in en_files:
        de_file = de_dir / en_file.name
        if not de_file.is_file():
            en_map, parse_errs = _parse_android_xml(en_file)
            errors.extend(parse_errs)
            if en_map:
                errors.append(
                    f"{de_file.relative_to(root).as_posix()}:1: [I18N_MISSING_FILE] "
                    f"Missing German counterpart for {en_file.relative_to(root).as_posix()}"
                )
            continue
        en_map, en_errs = _parse_android_xml(en_file)
        de_map, de_errs = _parse_android_xml(de_file)
        errors.extend(en_errs)
        errors.extend(de_errs)
        errors.extend(_compare_pair(root, en_file, de_file, en_map, de_map, xml_mode=True))
    return errors


def check_android_and_desktop(root: pathlib.Path) -> list[str]:
    errors: list[str] = []
    errors.extend(
        _check_xml_dir(
            root,
            root / "app" / "src" / "main" / "res" / "values",
            root / "app" / "src" / "main" / "res" / "values-de",
        )
    )
    feat_dir = root / "feature"
    if feat_dir.is_dir():
        for mod in sorted(feat_dir.iterdir()):
            if not mod.is_dir():
                continue
            errors.extend(
                _check_xml_dir(
                    root,
                    mod / "src" / "main" / "res" / "values",
                    mod / "src" / "main" / "res" / "values-de",
                )
            )
    desktop_i18n = root / "desktop" / "app" / "src" / "main" / "resources" / "i18n"
    errors.extend(_check_xml_dir(root, desktop_i18n / "values", desktop_i18n / "values-de"))
    return errors


def check_plugins(root: pathlib.Path) -> list[str]:
    plugins_dir = root / "plugins"
    if not plugins_dir.is_dir():
        return []
    errors: list[str] = []
    for en_file in sorted(plugins_dir.rglob("translations/en.yaml")):
        de_file = en_file.with_name("de.yaml")
        if not de_file.is_file():
            errors.append(
                f"{de_file.relative_to(root).as_posix()}:1: [I18N_MISSING_FILE] "
                f"Missing German translation for {en_file.relative_to(root).as_posix()}"
            )
            continue
        try:
            en_doc = yaml.safe_load(en_file.read_text(encoding="utf-8")) or {}
            de_doc = yaml.safe_load(de_file.read_text(encoding="utf-8")) or {}
        except yaml.YAMLError as exc:
            errors.append(f"{en_file.relative_to(root).as_posix()}:1: [I18N_YAML_PARSE] {exc}")
            continue
        en_map = {k: (v, True) for k, v in _flatten_mapping(en_doc).items()}
        de_map = {k: (v, True) for k, v in _flatten_mapping(de_doc).items()}
        errors.extend(_compare_pair(root, en_file, de_file, en_map, de_map, xml_mode=False))
    return errors


def check_web(root: pathlib.Path) -> list[str]:
    en_file = root / "web" / "src" / "i18n" / "en.json"
    de_file = root / "web" / "src" / "i18n" / "de.json"
    if not en_file.is_file():
        return []
    if not de_file.is_file():
        return [f"{de_file.relative_to(root).as_posix()}:1: [I18N_MISSING_FILE] Missing web de.json"]
    try:
        en_doc = json.loads(en_file.read_text(encoding="utf-8"))
        de_doc = json.loads(de_file.read_text(encoding="utf-8"))
    except json.JSONDecodeError as exc:
        return [f"{en_file.relative_to(root).as_posix()}:1: [I18N_JSON_PARSE] {exc}"]
    en_map = {k: (v, True) for k, v in _flatten_mapping(en_doc).items()}
    de_map = {k: (v, True) for k, v in _flatten_mapping(de_doc).items()}
    return _compare_pair(root, en_file, de_file, en_map, de_map, xml_mode=False)


def check_all(root: pathlib.Path) -> list[str]:
    return [
        *check_android_and_desktop(root),
        *check_plugins(root),
        *check_web(root),
    ]


def self_test() -> int:
    with tempfile.TemporaryDirectory() as td:
        tmp = pathlib.Path(td)
        # Matching Android + translatable="false" skipped + reordered placeholders OK
        val_en = tmp / "app" / "src" / "main" / "res" / "values"
        val_de = tmp / "app" / "src" / "main" / "res" / "values-de"
        val_en.mkdir(parents=True)
        val_de.mkdir(parents=True)
        (val_en / "strings.xml").write_text(
            '<resources>'
            '<string name="ok">Hello %1$s (%2$d)</string>'
            '<string name="brand" translatable="false">Brand</string>'
            '</resources>',
            encoding="utf-8",
        )
        (val_de / "strings.xml").write_text(
            '<resources><string name="ok">(%2$d) Hallo %1$s</string></resources>',
            encoding="utf-8",
        )
        assert check_all(tmp) == [], check_all(tmp)

        # Missing key + placeholder mismatch + extra key
        (val_en / "strings.xml").write_text(
            '<resources>'
            '<string name="a">Count %1$d</string>'
            '<string name="b">Missing in DE</string>'
            '</resources>',
            encoding="utf-8",
        )
        (val_de / "strings.xml").write_text(
            '<resources>'
            '<string name="a">Anzahl %1$s</string>'
            '<string name="c">Extra</string>'
            '</resources>',
            encoding="utf-8",
        )
        errs = check_android_and_desktop(tmp)
        assert any("I18N_MISSING_KEY" in e and "'b'" in e for e in errs), errs
        assert any("I18N_EXTRA_KEY" in e and "'c'" in e for e in errs), errs
        assert any("I18N_PLACEHOLDER" in e and "'a'" in e for e in errs), errs

        # Plugin YAML parity
        p_tr = tmp / "plugins" / "demo" / "translations"
        p_tr.mkdir(parents=True)
        (p_tr / "en.yaml").write_text("configuration:\n  mode:\n    name: Mode\n", encoding="utf-8")
        (p_tr / "de.yaml").write_text("configuration: {}\n", encoding="utf-8")
        assert any("configuration.mode.name" in e for e in check_plugins(tmp))

        # Web JSON placeholder parity
        w_dir = tmp / "web" / "src" / "i18n"
        w_dir.mkdir(parents=True)
        (w_dir / "en.json").write_text('{"nav": {"hi": "Hi {name}"}}', encoding="utf-8")
        (w_dir / "de.json").write_text('{"nav": {"hi": "Hallo {user}"}}', encoding="utf-8")
        assert any("I18N_PLACEHOLDER" in e and "nav.hi" in e for e in check_web(tmp))
    print("check-i18n-parity.py self-test OK")
    return 0


def main(argv: list[str]) -> int:
    if "--self-test" in argv:
        return self_test()
    root = pathlib.Path(argv[0]) if argv else pathlib.Path(__file__).resolve().parent.parent
    errors = check_all(root)
    if errors:
        for err in errors:
            print(err, file=sys.stderr)
        print(f"check-i18n-parity.py: FAILED ({len(errors)} issue(s))", file=sys.stderr)
        return 1
    print("check-i18n-parity.py: OK (Android, Desktop, Plugins, Web EN/DE key & placeholder parity)")
    return 0


if __name__ == "__main__":
    raise SystemExit(main(sys.argv[1:]))
