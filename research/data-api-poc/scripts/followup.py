"""Additional small public probes for API publishing, pricing and identity."""
import argparse
import json
import re
from collections import Counter, defaultdict
from concurrent.futures import ThreadPoolExecutor
from datetime import date, timedelta
from urllib.parse import urlsplit
from urllib.request import Request, urlopen

from .analyze import OUT, Profile, address_kind, region_prefix
from .live import config, public_probe
from .poc import day, integer, lh_id, match_models, select_notices


def publish(name, value):
    (OUT / f"{name}.json").write_text(json.dumps(value, ensure_ascii=False, indent=2), encoding="utf-8")


def apt_checks(key, today, log):
    pages = []
    notices = []
    for page in (1, 2):
        rows = public_probe("apply", key, {"page": page, "perPage": 50,
                            "cond[RCRIT_PBLANC_DE::GTE]": (today - timedelta(days=150)).isoformat(),
                            "cond[RCRIT_PBLANC_DE::LTE]": today.isoformat()}, log)
        pages.append([row["RCRIT_PBLANC_DE"] for row in rows])
        notices.extend(rows)
    models = []
    selected = []
    for row in notices[:3]:
        selected.append(row)
    for region in ("서울", "경기"):
        match = next((row for row in notices if row.get("SUBSCRPT_AREA_CODE_NM") == region), None)
        if match is not None and match not in selected:
            selected.append(match)
    for row in selected:
        models.extend(public_probe("models", key, {"page": 1, "perPage": 50,
            **{f"cond[{f}::EQ]": row[f] for f in ("HOUSE_MANAGE_NO", "PBLANC_NO")}}, log))
    notice_profile = Profile(("HOUSE_MANAGE_NO", "PBLANC_NO"),
                             lambda row: row["SUBSCRPT_AREA_CODE_NM"], "RCRIT_PBLANC_DE")
    model_profile = Profile(("HOUSE_MANAGE_NO", "PBLANC_NO", "MODEL_NO"), lambda _: "공고로 연결")
    for row in notices:
        notice_profile.add(row)
    for row in models:
        model_profile.add(row)
    grouped = match_models([
        dict(house_id=n["HOUSE_MANAGE_NO"], notice_id=n["PBLANC_NO"], region=n["SUBSCRPT_AREA_CODE_NM"],
             kind=n["HOUSE_DTL_SECD_NM"], start=n["RCEPT_BGNDE"], end=n["RCEPT_ENDDE"]) for n in notices
    ], [
        dict(house_id=m["HOUSE_MANAGE_NO"], notice_id=m["PBLANC_NO"], price_manwon=m["LTTOT_TOP_AMOUNT"])
        for m in models
    ])
    publish("apt_live", {"notices": notices, "models": models})
    publish("apt_live_quality", {
        "notices": notice_profile.output(), "models": model_profile.output(),
        "page_date_ranges": [[min(page), max(page)] if page else [] for page in pages],
        "observed_page_order_desc": [page == sorted(page, reverse=True) for page in pages],
        "correction_title_count": sum("정정" in row["HOUSE_NM"] for row in notices),
        "status_field_seen": any("STTUS" in field or "STATUS" in field for row in notices for field in row),
        "address_shapes": Counter(address_kind(row["HSSPLY_ADRES"]) for row in notices),
        "active_date_window": len(select_notices(grouped, active_on=today)),
        "selected_notice_models": {row["notice_id"]: len(row["models"]) for row in grouped
                                   if row["notice_id"] in {item["PBLANC_NO"] for item in selected}},
        "budget_filters_on_sampled_models_only": len(select_notices(grouped, budget_won=900000000)),
        "nonpositive_prices": sum((integer(row["LTTOT_TOP_AMOUNT"]) or 0) <= 0 for row in models),
    })
    for start, end in [("1900-01-01", "2019-12-31"), ("2020-01-01", "2020-02-29")]:
        public_probe("apply", key, {"page": 1, "perPage": 1, "cond[RCRIT_PBLANC_DE::GTE]": start,
                                    "cond[RCRIT_PBLANC_DE::LTE]": end}, log)
    candidate = next((row for row in notices if day(row.get("PRZWNER_PRESNATN_DE"))
                      and day(row["PRZWNER_PRESNATN_DE"]) < today - timedelta(days=10)), None)
    if candidate:
        identifiers = {f"cond[{field}::EQ]": candidate[field] for field in ("HOUSE_MANAGE_NO", "PBLANC_NO")}
        for operation in ("competition", "score"):
            rows = public_probe(operation, key, {"page": 1, "perPage": 20, **identifiers}, log)
            if not rows and log[-1].get("http") == 200:
                public_probe(operation, key, {"page": 1, "perPage": 5}, log)


def rentals_checks(key, log, today):
    rows = []
    total = None
    for page in range(1, 11):
        page_rows = public_probe("myhome", key, {"pageNo": page, "numOfRows": 50}, log)
        if page == 1:
            total = integer(log[-1]["total"])
        rows.extend(page_rows)
        if not page_rows or (total is not None and len(rows) >= total):
            break
    publish("myhome_live", rows)
    profile = Profile(("pblancId", "houseSn"), lambda row: region_prefix(row.get("brtcNm") or ""),
                      "rcritPblancDe")
    notices = defaultdict(set)
    row_entities = defaultdict(list)
    types = defaultdict(Counter)
    for row in rows:
        profile.add(row)
        key = (row.get("pblancId"), row.get("houseSn"))
        notices[key[0]].add(key[1])
        row_entities[key].append(row)
        counts = types[row.get("suplyTyNm", "")]
        counts["rows"] += 1
        counts["no_address"] += not str(row.get("fullAdres") or "").strip()
        counts["zero_deposit"] += row.get("rentGtn") in {0, "0"}
        counts["zero_monthly"] += row.get("mtRntchrg") in {0, "0"}
    compared = [group for group in row_entities.values() if len(group) > 1]
    cost_variants = sum(len({(r.get("rentGtn"), r.get("mtRntchrg")) for r in group}) > 1 for group in compared)
    distinct_all = {json.dumps(row, sort_keys=True, ensure_ascii=False) for row in rows}
    summary = {
        **profile.output(), "provider_total_first_page": total, "unique_notices": len(notices),
        "multi_house_id_notices": sum(len(ids) > 1 for ids in notices.values()),
        "repeated_key_groups": len(compared), "repeated_key_groups_with_price_variants": cost_variants,
        "exact_duplicate_surplus": len(rows) - len(distinct_all),
        "organizations": Counter(row["suplyInsttNm"] for row in rows),
        "supplies": types,
        "states": Counter(row["sttusNm"] for row in rows),
        "dates_with_active_window": sum(
            str(row.get("beginDe")) <= today.strftime("%Y%m%d") <= str(row.get("endDe")) for row in rows),
    }
    publish("myhome_live_quality", summary)
    return rows


def public_lh_page(item):
    identifier, row = item
    url = row["url"]
    if urlsplit(url).scheme != "https" or lh_id(url) != identifier:
        return {"pan_id": identifier, "status": "invalid_link"}
    try:
        with urlopen(Request(url, headers={"User-Agent": "Mozilla/5.0"}), timeout=8) as response:
            html = response.read(2_500_000).decode("utf-8", errors="replace")
            normalized = re.sub(r"\W+", "", html)
            subject = re.sub(r"\W+", "", row["pblancNm"])
            return {"pan_id": identifier, "myhome_notice_id": row["pblancId"], "title": row["pblancNm"],
                    "http": response.status, "title_found": bool(subject and subject in normalized),
                    "returned_host": urlsplit(response.url).hostname, "url": url}
    except OSError as error:
        return {"pan_id": identifier, "status": type(error).__name__}


def main():
    parser = argparse.ArgumentParser()
    parser.add_argument("--as-of", required=True, type=date.fromisoformat)
    args = parser.parse_args()
    key = config()["DATA_GO_SERVICE_KEY"]
    if not key:
        parser.error("DATA_GO_SERVICE_KEY가 비어 있습니다")
    OUT.mkdir(parents=True, exist_ok=True)
    log = []
    apt_checks(key, args.as_of, log)
    rentals = rentals_checks(key, log, args.as_of)
    public_probe("lh", key, {"PG_SZ": 10, "PAGE": 1}, log)
    public_probe("trade", key, {"LAWD_CD": "11680", "DEAL_YMD": "202610", "pageNo": 1, "numOfRows": 10}, log)
    links = {}
    for row in rentals:
        identifier = lh_id(row.get("url"))
        if identifier:
            links.setdefault(identifier, row)
    with ThreadPoolExecutor(max_workers=3) as pool:
        direct_pages = list(pool.map(public_lh_page, list(links.items())[:10]))
    publish("lh_public_pages", direct_pages)
    publish("followup_summary", log)
    print(json.dumps({"operations": [{"name": r["operation"], "http": r.get("http"), "rows": r.get("rows"),
                                     "code": r.get("body_code"), "api_total": r.get("total"),
                                     "matched": r.get("matched")} for r in log],
                      "lh_public_title_matches": sum(row.get("title_found", False) for row in direct_pages)},
                     ensure_ascii=False))


if __name__ == "__main__":
    main()
