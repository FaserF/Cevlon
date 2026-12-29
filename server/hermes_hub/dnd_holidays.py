# SPDX-License-Identifier: GPL-3.0-only
"""Offline German public holiday engine (all 16 Bundesländer + DE-ALL) with optional HA override."""

from __future__ import annotations

from datetime import date, timedelta

GERMAN_REGIONS: tuple[str, ...] = (
    "DE-ALL",
    "DE-BW",
    "DE-BY",
    "DE-BE",
    "DE-BB",
    "DE-HB",
    "DE-HH",
    "DE-HE",
    "DE-MV",
    "DE-NI",
    "DE-NW",
    "DE-RP",
    "DE-SL",
    "DE-SN",
    "DE-ST",
    "DE-SH",
    "DE-TH",
)

REGION_LABELS: dict[str, str] = {
    "DE-ALL": "Germany (Nationwide)",
    "DE-BW": "Baden-Württemberg",
    "DE-BY": "Bayern",
    "DE-BE": "Berlin",
    "DE-BB": "Brandenburg",
    "DE-HB": "Bremen",
    "DE-HH": "Hamburg",
    "DE-HE": "Hessen",
    "DE-MV": "Mecklenburg-Vorpommern",
    "DE-NI": "Niedersachsen",
    "DE-NW": "Nordrhein-Westfalen",
    "DE-RP": "Rheinland-Pfalz",
    "DE-SL": "Saarland",
    "DE-SN": "Sachsen",
    "DE-ST": "Sachsen-Anhalt",
    "DE-SH": "Schleswig-Holstein",
    "DE-TH": "Thüringen",
}


def normalize_region(region: str | None) -> str:
    """Normalize a German holiday region code to canonical uppercase `DE-XX` form."""
    raw = str(region or "DE-ALL").strip().upper().replace("_", "-")
    if not raw or raw in ("ALL", "DE"):
        return "DE-ALL"
    if not raw.startswith("DE-") and len(raw) == 2:
        raw = f"DE-{raw}"
    return raw if raw in GERMAN_REGIONS else "DE-ALL"


def easter_sunday(year: int) -> date:
    """Compute Easter Sunday for a given Gregorian year (Anonymous Gregorian Computus)."""
    a = year % 19
    b = year // 100
    c = year % 100
    d = b // 4
    e = b % 4
    f = (b + 8) // 25
    g = (b - f + 1) // 3
    h = (19 * a + b - d - g + 15) % 30
    i = c // 4
    k = c % 4
    el = (32 + 2 * e + 2 * i - h - k) % 7
    m = (a + 11 * h + 22 * el) // 451
    month = (h + el - 7 * m + 114) // 31
    day = ((h + el - 7 * m + 114) % 31) + 1
    return date(year, month, day)


def _buss_und_bettag(year: int) -> date:
    """Wednesday strictly before November 23 (Saxony)."""
    nov23 = date(year, 11, 23)
    # Python weekday(): Monday=0 .. Wednesday=2 .. Sunday=6
    delta = (nov23.weekday() - 2) % 7
    if delta == 0:
        delta = 7
    return nov23 - timedelta(days=delta)


def german_holidays(year: int, region: str = "DE-ALL") -> dict[date, str]:
    """Return mapping of public holiday dates to German names for the given year & region."""
    reg = normalize_region(region)
    state = "" if reg == "DE-ALL" else reg[3:]
    easter = easter_sunday(year)

    holidays: dict[date, str] = {
        date(year, 1, 1): "Neujahr",
        easter - timedelta(days=2): "Karfreitag",
        easter + timedelta(days=1): "Ostermontag",
        date(year, 5, 1): "Tag der Arbeit",
        easter + timedelta(days=39): "Christi Himmelfahrt",
        easter + timedelta(days=50): "Pfingstmontag",
        date(year, 10, 3): "Tag der Deutschen Einheit",
        date(year, 12, 25): "1. Weihnachtstag",
        date(year, 12, 26): "2. Weihnachtstag",
    }

    if state in ("BW", "BY", "ST"):
        holidays[date(year, 1, 6)] = "Heilige Drei Könige"
    if state in ("BE", "MV"):
        holidays[date(year, 3, 8)] = "Internationaler Frauentag"
    if state in ("BW", "BY", "HE", "NW", "RP", "SL"):
        holidays[easter + timedelta(days=60)] = "Fronleichnam"
    if state in ("BY", "SL"):
        holidays[date(year, 8, 15)] = "Mariä Himmelfahrt"
    if state == "TH":
        holidays[date(year, 9, 20)] = "Weltkindertag"
    if state in ("BB", "HB", "HH", "MV", "NI", "SN", "ST", "SH", "TH"):
        holidays[date(year, 10, 31)] = "Reformationstag"
    if state in ("BW", "BY", "NW", "RP", "SL"):
        holidays[date(year, 11, 1)] = "Allerheiligen"
    if state == "SN":
        holidays[_buss_und_bettag(year)] = "Buß- und Bettag"

    return dict(sorted(holidays.items()))


def is_holiday_hybrid(
    d: date,
    region: str = "DE-ALL",
    ha_holidays: set[date] | None = None,
) -> tuple[bool, str | None]:
    """Check if date is a public holiday using HA calendar dates first, then German offline math."""
    if ha_holidays and d in ha_holidays:
        offline_name = german_holidays(d.year, region).get(d)
        return True, offline_name or "Home Assistant Holiday"
    name = german_holidays(d.year, region).get(d)
    if name:
        return True, name
    return False, None


def list_holidays_json(year: int, region: str = "DE-ALL") -> list[dict[str, str]]:
    """Serialize holidays for REST API responses."""
    reg = normalize_region(region)
    return [
        {"date": d.isoformat(), "name": name, "region": reg}
        for d, name in german_holidays(year, reg).items()
    ]
