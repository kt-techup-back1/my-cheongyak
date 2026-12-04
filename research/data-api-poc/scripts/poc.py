"""Pure operations shared by the file and live API probes."""
from collections import defaultdict
from datetime import date
from math import asin, cos, radians, sin, sqrt
from urllib.parse import parse_qs, urlsplit


def coordinates(latitude, longitude):
    try:
        lat, lon = float(latitude), float(longitude)
    except (TypeError, ValueError):
        return None
    if 32 <= lat <= 39.5 and 124 <= lon <= 132:
        return lat, lon
    return None


def distance(first, second):
    lat1, lon1 = map(radians, first)
    lat2, lon2 = map(radians, second)
    term = sin((lat2 - lat1) / 2) ** 2 + cos(lat1) * cos(lat2) * sin((lon2 - lon1) / 2) ** 2
    return 12742000 * asin(sqrt(min(1, term)))


def notice_key(row):
    return row["house_id"], row["notice_id"]


def match_models(notices, models):
    index = defaultdict(list)
    for model in models:
        if all(notice_key(model)):
            index[notice_key(model)].append(model)
    return [{**notice, "models": index.get(notice_key(notice), [])} for notice in notices]


def day(value):
    try:
        return date.fromisoformat(str(value))
    except ValueError:
        return None


def integer(value):
    try:
        return int(str(value).replace(",", "").strip())
    except ValueError:
        return None


def select_notices(notices, region=None, kind=None, budget_won=None, active_on=None):
    allowed = []
    for row in notices:
        if (region and row["region"] != region) or (kind and row["kind"] != kind):
            continue
        if active_on:
            start, end = day(row["start"]), day(row["end"])
            if not start or not end or not start <= active_on <= end:
                continue
        if budget_won is not None:
            prices = (integer(model["price_manwon"]) for model in row["models"])
            if not any(price is not None and 0 < price * 10000 <= budget_won for price in prices):
                continue
        allowed.append(row)
    return allowed


def nearby(origin, facilities, radius=None):
    distances = [(distance(origin, row["point"]), row) for row in facilities if row["point"]]
    return sorted(
        ((meters, row) for meters, row in distances if radius is None or meters <= radius),
        key=lambda item: item[0],
    )


def lh_id(url):
    parsed = urlsplit(url or "")
    if parsed.scheme not in {"http", "https"} or parsed.hostname != "apply.lh.or.kr":
        return None
    values = parse_qs(parsed.query)
    ids = next((value for key, value in values.items() if key.casefold() in {"pan_id", "panid"}), [])
    return ids[0] if len(ids) == 1 else None


def same_notice(first_url, second_url):
    first, second = lh_id(first_url), lh_id(second_url)
    return first is not None and first == second
