"""Unit tests for scripts/android_ui_crawler.py with mocked ADB client."""
from __future__ import annotations

import json
from pathlib import Path

from scripts.android_ui_crawler import evaluate_interaction, run_crawl, write_reports
from scripts.android_ui_crawler_lib import (
    CrawlReport,
    deduplicate_controls,
    is_allowlisted,
    parse_ui_nodes,
    ui_structural_hash,
)

SAMPLE_XML = """<hierarchy rotation="0">
  <node class="android.widget.LinearLayout" resource-id="root" bounds="[0,0][1080,1920]" clickable="false" enabled="true">
    <node class="android.widget.Button" text="Play" resource-id="pkg:id/btn_play" bounds="[10,10][200,80]" clickable="true" focusable="true" focused="true" enabled="true" />
    <node class="android.widget.Button" text="Card 1" resource-id="pkg:id/card" bounds="[10,100][200,180]" clickable="true" focusable="true" enabled="true" />
    <node class="android.widget.Button" text="Card 2" resource-id="pkg:id/card" bounds="[210,100][400,180]" clickable="true" focusable="true" enabled="true" />
    <node class="android.widget.Button" text="Card 3" resource-id="pkg:id/card" bounds="[410,100][600,180]" clickable="true" focusable="true" enabled="true" />
    <node class="android.widget.Button" text="Logout" resource-id="pkg:id/btn_logout" bounds="[10,200][200,280]" clickable="true" focusable="true" enabled="true" />
    <node class="android.widget.TextView" text="v1.2.3" resource-id="pkg:id/ver" bounds="[10,300][200,340]" clickable="true" enabled="true" />
  </node>
</hierarchy>"""


class FakeAdb:
    def __init__(self, xml_seq: list[str] | None = None, focused_pkg: str = "de.fabiseitz.launcher") -> None:
        self.package = "de.fabiseitz.launcher"
        self.xml_seq = xml_seq or [SAMPLE_XML]
        self.xml_idx = 0
        self.focused_pkg = focused_pkg
        self.broadcasts: list[str] = []
        self.controls: list[str] = []
        self.shells: list[tuple[str, ...]] = []
        self.pid_val = "1234"
        self.logs = ""

    def shell(self, *args: str, timeout: float = 20.0) -> str:
        self.shells.append(args)
        if args[:2] == ("pm", "list"):
            return "feature:android.software.leanback"
        return ""

    def broadcast(self, cmd: str, extras: dict[str, str] | None = None, timeout: float = 20.0) -> tuple[bool, dict]:
        self.broadcasts.append(cmd)
        if cmd == "telemetry_ping":
            return True, {"ok": True, "eventSeq": 1, "overlay": "None", "tab": "ForYou", "deltaErrors": 0}
        return True, {"ok": True}

    def control(self, method: str, params: dict | None = None, timeout: float = 20.0) -> tuple[bool, dict]:
        self.controls.append(method)
        if method == "manifest":
            return True, {"routes": [{"id": "home", "platform": "both"}]}
        return True, {"ok": True}

    def dump_ui_xml(self) -> str:
        val = self.xml_seq[min(self.xml_idx, len(self.xml_seq) - 1)]
        self.xml_idx += 1
        return val

    def screencap(self, dest: Path) -> str:
        dest.parent.mkdir(parents=True, exist_ok=True)
        dest.write_bytes(b"png")
        return str(dest)

    def pid(self) -> str:
        return self.pid_val

    def focused_package(self) -> str:
        return self.focused_pkg

    def ensure_app_foreground(self) -> None:
        pass

    def logcat_tail(self, lines: int = 80) -> str:
        return self.logs


def test_parse_dedup_and_allowlist() -> None:
    nodes = parse_ui_nodes(SAMPLE_XML)
    assert len(nodes) == 7
    deduped = deduplicate_controls(nodes, "phone", max_per_group=2)
    labels = [n.label for n in deduped]
    assert "Card 1" in labels and "Card 2" in labels and "Card 3" not in labels
    allow = {"exact_labels": [], "label_patterns": [r"^v\d+\.\d+\.\d+"], "resource_id_patterns": [], "ignore_classes": []}
    ver = next(n for n in nodes if n.label == "v1.2.3")
    assert is_allowlisted(ver, allow)


def test_evaluate_detects_noop_stub_and_external_intent(tmp_path: Path) -> None:
    adb = FakeAdb()
    rep = CrawlReport(profile="phone", mode="exhaustive", package=adb.package, started_at=0.0)
    h = ui_structural_hash(parse_ui_nodes(SAMPLE_XML))
    evaluate_interaction(
        adb=adb, route_label="home", control_label="DeadBtn",
        before_hash=h, after_hash=h, before_texts={"Play"}, after_texts={"Play"},
        before_ping={"eventSeq": 1, "overlay": "None", "tab": "ForYou", "deltaErrors": 0},
        after_ping={"eventSeq": 1, "overlay": "None", "tab": "ForYou", "deltaErrors": 0},
        log_before="", log_after="", out_dir=tmp_path, report=rep,
    )
    assert any(f.category == "NO_OP" for f in rep.findings)

    evaluate_interaction(
        adb=adb, route_label="home", control_label="SoonBtn",
        before_hash=h, after_hash="diff", before_texts={"Play"}, after_texts={"Play", "Coming soon!"},
        before_ping={"eventSeq": 1, "overlay": "None", "tab": "ForYou", "deltaErrors": 0},
        after_ping={"eventSeq": 2, "overlay": "None", "tab": "ForYou", "deltaErrors": 0},
        log_before="", log_after="", out_dir=tmp_path, report=rep,
    )
    assert any(f.category == "STUB" for f in rep.findings)

    adb.focused_pkg = "com.android.settings"
    evaluate_interaction(
        adb=adb, route_label="home", control_label="SysSettings",
        before_hash=h, after_hash=h, before_texts=set(), after_texts=set(),
        before_ping={}, after_ping={}, log_before="", log_after="", out_dir=tmp_path, report=rep,
    )
    assert rep.external_intents == 1


def test_run_crawl_destructive_backup_restore_and_reports(tmp_path: Path) -> None:
    adb = FakeAdb(xml_seq=[SAMPLE_XML])
    report = run_crawl(
        adb=adb, profile="tv", mode="exhaustive", budget_sec=20, out_dir=tmp_path,
        allowlist={"exact_labels": [], "label_patterns": [r"^v\d+\.\d+\.\d+"], "resource_id_patterns": [], "ignore_classes": []},
        destructive_phase=True, settle_sec=0.0,
    )
    assert "export_full_config" in adb.broadcasts
    assert "import_full_config" in adb.broadcasts
    assert report.backup_restored is True
    assert report.destructive_tested >= 1
    assert any(f.category == "FOCUS_TRAP" for f in report.findings)
    jp, mp = write_reports(report, tmp_path, tmp_path / "junit.xml")
    assert json.loads(jp.read_text(encoding="utf-8"))["routes_visited"] == 1
    assert mp.exists() and (tmp_path / "junit.xml").exists()


def test_phone_crawl_uses_jittered_tap_and_long_press_menu(tmp_path: Path) -> None:
    adb = FakeAdb(xml_seq=[SAMPLE_XML])
    report = run_crawl(
        adb=adb, profile="phone", mode="smoke", budget_sec=20, out_dir=tmp_path,
        allowlist={"exact_labels": [], "label_patterns": [r"^v\d+\.\d+\.\d+"], "resource_id_patterns": [], "ignore_classes": []},
        destructive_phase=False, settle_sec=0.0, touch_jitter=True,
    )
    # Jittered phone tap emits short swipe (+3, +2, 40ms) rather than bare tap.
    assert any(cmd[:2] == ("input", "swipe") and cmd[-1] == "40" for cmd in adb.shells)
    # Long-press menu sweep emits 650ms hold swipe and logs route summary.
    assert any(cmd[:2] == ("input", "swipe") and cmd[-1] == "650" for cmd in adb.shells)
    assert any(s["route"] == "home#longpress_menu" for s in report.route_summaries)
