"""Bounded live probes. Credentials and map responses are never written to disk."""
import argparse
import json
import os
from collections import Counter
from datetime import date, timedelta

from urllib.error import HTTPError, URLError
from urllib.parse import unquote, urlencode
from urllib.request import Request, urlopen
from xml.etree import ElementTree

from .analyze import OUT, Profile, address_kind, region_prefix, school_and_rail
from .download import ROOT
from .poc import coordinates, lh_id, nearby

OD = "https://api.odcloud.kr/api"
PUBLIC = "https://apis.data.go.kr"
KAKAO = "https://dapi.kakao.com"
ENDPOINTS = {
    "apply": (OD + "/ApplyhomeInfoDetailSvc/v1/getAPTLttotPblancDetail", "serviceKey"),
    "models": (OD + "/ApplyhomeInfoDetailSvc/v1/getAPTLttotPblancMdl", "serviceKey"),
    "myhome": (PUBLIC + "/1613000/HWSPR02/rsdtRcritNtcList", "serviceKey"),
    "lh": (PUBLIC + "/B552555/lhLeaseNoticeInfo1/lhLeaseNoticeInfo1", "ServiceKey"),
    "competition": (OD + "/ApplyhomeInfoCmpetRtSvc/v1/getAPTLttotPblancCmpet", "serviceKey"),
    "score": (OD + "/ApplyhomeInfoCmpetRtSvc/v1/getAptLttotPblancScore", "serviceKey"),
    "trade": (PUBLIC + "/1613000/RTMSDataSvcAptTrade/getRTMSDataSvcAptTrade", "serviceKey"),
}
SAFE_CODES = {"0", "00", "0000", "01", "02", "03", "04", "05", "10", "11", "12", "20", "22",
              "30", "31", "32", "33", "-401", "200", "401", "403", "429", "OK", "NOT_FOUND", "ERROR", "INVALID_KEY"}


def config():
    settings = {}
    path = ROOT / ".env"
    if path.exists():
        for line in path.read_text(encoding="utf-8-sig").splitlines():
            name, _, value = line.strip().partition("=")
            if name and not name.startswith("#"):
                settings[name.strip()] = value.strip().strip("\"'")
    for name in ("DATA_GO_SERVICE_KEY", "KAKAO_REST_API_KEY", "VWORLD_API_KEY", "VWORLD_DOMAIN", "TMAP_APP_KEY"):
        settings[name] = os.environ.get(name) or settings.get(name, "")
    return settings


def request(url, query=None, headers=None, body=None):
    query = query or {}
    headers = {"User-Agent": "MyHousingDataPoC/1.0", **(headers or {})}
    url += "?" + urlencode(query, doseq=True) if query else ""
    body = json.dumps(body).encode() if body else None
    req = Request(url, headers=headers, data=body)
    try:
        with urlopen(req, timeout=12) as response:
            status, payload = response.status, response.read(8_000_000)
    except HTTPError as error:
        with error:
            status, payload = error.code, error.read(8192)
    except (URLError, TimeoutError, OSError) as error:
        cause = getattr(error, "reason", error)
        return {"status": "transport_error", "reason_type": type(cause).__name__}, None
    try:
        parsed = json.loads(payload)
    except ValueError:
        try:
            parsed = ElementTree.fromstring(payload)
        except ElementTree.ParseError:
            parsed = None
    summary = {"http": status, "format": "xml" if isinstance(parsed, ElementTree.Element)
               else "json" if parsed is not None else "other"}
    return summary, parsed


def objects(node):
    if isinstance(node, dict):
        yield node
        for child in node.values():
            yield from objects(child)
    if isinstance(node, list):
        for child in node:
            yield from objects(child)


def extract(name, data):
    if isinstance(data, ElementTree.Element):
        code = data.findtext(".//resultCode") or data.findtext(".//returnReasonCode")
        rows = [{child.tag: child.text for child in item} for item in data.findall(".//item")]
        return rows, code, data.findtext(".//totalCount")
    if isinstance(data, dict) and isinstance(data.get("OpenAPI_ServiceResponse"), dict):
        error = data["OpenAPI_ServiceResponse"].get("cmmMsgHeader") or {}
        return [], error.get("returnReasonCode"), None
    if name in {"apply", "models", "competition", "score"} and isinstance(data, dict):
        return data.get("data") or [], data.get("code"), data.get("totalCount")
    if name == "myhome" and isinstance(data, dict):
        response = data.get("response", data)
        body = response.get("body") or {}
        items = body.get("item") or body.get("items") or []
        if isinstance(items, dict):
            items = items.get("item", [items])
        if isinstance(items, dict):
            items = [items]
        return items, (response.get("header") or {}).get("resultCode"), body.get("totalCount")
    if name == "lh":
        nodes = list(objects(data))
        rows = [row for row in nodes if row.get("PAN_NM")]
        count = next((row["ALL_CNT"] for row in nodes if "ALL_CNT" in row), None)
        code = next((row["SS_CODE"] for row in nodes if "SS_CODE" in row), None)
        return rows, code, count
    return [], None, None


def public_probe(name, key, query, log):
    endpoint, field = ENDPOINTS[name]
    query = dict(query)
    authenticated = {**query, **({field: unquote(key)} if key else {})}
    info, data = request(endpoint, authenticated)
    rows, code, total = extract(name, data)
    info.update(operation=name, query=query, rows=len(rows), total=total)
    if isinstance(data, dict) and name in {'apply', 'models', 'competition', 'score'}:
        info['matched'] = data.get('matchCount')
    if str(code) in SAFE_CODES:
        info["body_code"] = str(code)
    if name in {"myhome", "trade"} and code is not None and str(code) not in {"0", "00", "0000"}:
        info["status"] = "provider_error"
    if rows and info.get("http") == 200 and info.get("status") != "provider_error":
        info["status"] = "data_received"
        info["fields"] = {field: sorted({type(row[field]).__name__ for row in rows if field in row})
                          for field in sorted({field for row in rows for field in row})}
        info["missing"] = {field: sum(row.get(field) is None or str(row[field]).strip() == "" for row in rows)
                           for field in info["fields"]}
        info["example"] = {field: value for field, value in rows[0].items()
                           if field not in {"CNSTRCT_ENTRPS_NM", "MDAT_TRGET_AREA_SECD", "BSNS_MBY_NM", "INQRY_CTPLC"}}
        log.append(info)
        return rows
    if not key:
        info["status"] = "unauthenticated_probe"
    else:
        info.setdefault("status", "no_rows_or_error")
    log.append(info)
    return []


def public(key, log, today, probe_without_key):
    if not key and not probe_without_key:
        log.extend({"operation": name, "status": "missing_key"} for name in ENDPOINTS)
        return []
    if not key:
        for name in ("apply", "models", "myhome", "lh"):
            public_probe(name, "", {}, log)
        log.extend({"operation": name, "status": "missing_key"} for name in ("competition", "score", "trade"))
        return []

    notices = []
    for page in (1, 2):
        notices.extend(public_probe("apply", key, {"page": page, "perPage": 50,
            "cond[RCRIT_PBLANC_DE::GTE]": (today - timedelta(days=150)).isoformat(),
            "cond[RCRIT_PBLANC_DE::LTE]": today.isoformat()}, log))
    notices.sort(key=lambda row: str(row.get("RCRIT_PBLANC_DE", "")), reverse=True)
    pairs = Counter((row.get("HOUSE_MANAGE_NO"), row.get("PBLANC_NO")) for row in notices)
    log.append({"operation": "apply_two_pages", "rows": len(notices),
                "duplicate_key_surplus": len(notices) - len(pairs),
                "title_correction_marker": sum("정정" in str(row.get("HOUSE_NM")) for row in notices),
                "scope": "150-day window, two server pages, global newest ordering not assumed"})
    if notices:
        row = notices[0]
        link = {f"cond[{field}::EQ]": row[field] for field in ("HOUSE_MANAGE_NO", "PBLANC_NO") if row.get(field)}
        if len(link) == 2:
            for name in ("apply", "models", "competition", "score"):
                public_probe(name, key, {"page": 1, "perPage": 30, **link}, log)
        public_probe("apply", key, {"page": 1, "perPage": 1,
                     "cond[RCRIT_PBLANC_DE::LTE]": "2019-12-31"}, log)
    rentals = []
    for page in (1, 2):
        rentals.extend(public_probe("myhome", key, {"pageNo": page, "numOfRows": 50}, log))
    rental_profile = Profile(("pblancId", "houseSn"), lambda row: region_prefix(str(row.get("brtcNm") or "")),
                             "rcritPblancDe")
    by_notice = {}
    for row in rentals:
        rental_profile.add(row)
        if row.get("pblancId") and row.get("houseSn") is not None:
            by_notice.setdefault(row["pblancId"], set()).add(row["houseSn"])
    if rentals:
        log.append({"operation": "myhome_two_pages", **rental_profile.output(),
                    "organizations": Counter(str(row.get("suplyInsttNm")) for row in rentals),
                    "supply_types": Counter(str(row.get("suplyTyNm")) for row in rentals),
                    "notices_with_multiple_house_sn": sum(len(values) > 1 for values in by_notice.values())})
    lh_rows = []
    for page in (1, 2):
        lh_rows.extend(public_probe("lh", key, {"PG_SZ": 50, "PAGE": page, "UPP_AIS_TP_CD": "06"}, log))
    if rentals and lh_rows:
        def ids(rows, fields):
            return {identifier: row for row in rows for field in fields
                    if isinstance(row.get(field), str) and (identifier := lh_id(row[field]))}

        left = ids(rentals, ("url", "pcUrl", "mobileUrl", "refrnc"))
        right = ids(lh_rows, ("DTL_URL",))
        candidates = list(dict.fromkeys(str(row["pblancNm"]) for row in rentals
                          if row.get("pblancNm") and any(label in str(row.get("suplyInsttNm", "")).upper()
                                                        for label in ("LH", "한국토지주택공사"))))[:10]
        targeted = 0
        for title in candidates:
            if len(left.keys() & right.keys()) >= 10:
                break
            entries = public_probe("lh", key, {"PG_SZ": 10, "PAGE": 1, "UPP_AIS_TP_CD": "06",
                                               "PAN_NM": title}, log)
            right.update(ids(entries, ("DTL_URL",)))
            targeted += 1
            if log[-1].get("http") in {401, 403, 429} or log[-1].get("status") == "transport_error":
                break
        overlap = sorted(left.keys() & right.keys())
        log.append({"operation": "myhome_lh_exact_overlap", "myhome_ids": len(left), "lh_ids": len(right),
                    "targeted_title_searches": targeted, "total_overlap": len(overlap),
                    "matches": [{"pan_id": identifier, "myhome_title": left[identifier].get("pblancNm"),
                                 "lh_title": right[identifier].get("PAN_NM")}
                                for identifier in overlap[:10]]})
    month = (today.replace(day=1) - timedelta(days=1)).strftime("%Y%m")
    public_probe("trade", key, {"LAWD_CD": "11680", "DEAL_YMD": month, "pageNo": 1, "numOfRows": 10}, log)
    return notices


def addresses(notices):
    if not notices:
        path = OUT / "address_sample.json"
        return json.loads(path.read_bytes()) if path.exists() else []
    groups = {}
    for row in notices:
        address = str(row.get("HSSPLY_ADRES") or "")
        region = row.get("SUBSCRPT_AREA_CODE_NM")
        if address and region in {"서울", "경기"}:
            groups.setdefault(address_kind(address), {}).setdefault(address, {
                "address": address, "address_kind": address_kind(address), "name": row.get("HOUSE_NM")})
    snapshot = OUT / "address_sample.json"
    fallback = json.loads(snapshot.read_bytes()) if snapshot.exists() else []
    groups_out = []
    for kind in ("도로명 후보", "지번 후보", "택지·블록 후보"):
        candidates = groups.get(kind, {})
        for row in fallback:
            if row["address_kind"] == kind:
                candidates.setdefault(row["address"], row)
        groups_out.extend(list(candidates.values())[:10])
    return groups_out


def geocode(provider, settings, sample):
    found, checks = [], []
    for row in sample[:30]:
        address = row["address"]
        if provider == "kakao":
            info, data = request(KAKAO + "/v2/local/search/address.json", {"query": address},
                                 {"Authorization": "KakaoAK " + settings["KAKAO_REST_API_KEY"]})
            docs = data.get("documents", []) if isinstance(data, dict) else []
            point_data = docs[0] if len(docs) == 1 else {}
            outcome = "ambiguous" if len(docs) > 1 else "no_match"
            if point_data.get("address_type") == "REGION":
                point_data = {}
                outcome = "region_only"
        else:
            query = dict(service="address", request="getcoord", version="2.0", crs="epsg:4326",
                         type="road" if row["address_kind"] == "도로명 후보" else "parcel",
                         format="json", address=address, key=settings["VWORLD_API_KEY"])
            if settings["VWORLD_DOMAIN"]:
                query["domain"] = settings["VWORLD_DOMAIN"]
            info, data = request("https://api.vworld.kr/req/address", query)
            response = data.get("response", {}) if isinstance(data, dict) else {}
            point_data = (response.get("result") or {}).get("point") or {}
            outcome = response["status"] if response.get("status") in {"NOT_FOUND", "ERROR"} else "no_match"
        point = coordinates(point_data.get("y"), point_data.get("x"))
        checks.append({"kind": row["address_kind"], "match": bool(point), "request": info,
                       "outcome": "coordinate_candidate" if point else outcome,
                       "address": address, "notice": row["name"]})
        if point:
            found.append((row["name"], point))
        if info.get("http") in {401, 403, 429} or info.get("status") == "transport_error":
            break
    return found, checks


def walking_metrics(provider, data):
    if not isinstance(data, dict):
        return None, None
    if provider == "kakao":
        route = data.get("route") if data.get("status") == "OK" else None
        properties = (route or {}).get("properties", {})
    else:
        features = data.get("features") or []
        properties = features[0].get("properties", {}) if features else {}
    return properties.get("totalDistance"), properties.get("totalTime")


def walk(provider, key, starts):
    schools, rails, _ = school_and_rail()
    facilities = schools + rails
    outputs = []
    for name, start in starts[:5]:
        if not facilities:
            break
        linear, facility = nearby(start, facilities)[0]
        end = facility["point"]
        if provider == "kakao":
            info, data = request(KAKAO + "/v2/routing/walk",
                                 dict(start_x=start[1], start_y=start[0], end_x=end[1], end_y=end[0]),
                                 {"Authorization": "KakaoAK " + key})

        else:
            info, data = request("https://apis.openapi.sk.com/tmap/routes/pedestrian", {"version": 1},
                                 {"appKey": key, "Content-Type": "application/json"},
                                 dict(startX=start[1], startY=start[0], endX=end[1], endY=end[0],
                                      startName="출발", endName="도착", reqCoordType="WGS84GEO", resCoordType="WGS84GEO"))

        route_m, route_s = walking_metrics(provider, data)
        # Map metrics are displayed only in the current run. They are excluded from saved evidence.
        print(json.dumps({"provider": provider, "notice": name, "facility": facility["name"],
                          "linear_m": round(linear), "route_m": route_m,
                          "route_s": route_s, **info}, ensure_ascii=False))
        outputs.append({"request": info, "has_distance_and_time": all(
            type(value) in {int, float} and value >= 0 for value in (route_m, route_s))})
        if info.get("http") in {401, 403, 429} or info.get("status") == "transport_error":
            break
    return outputs


def main():
    parser = argparse.ArgumentParser()
    parser.add_argument("--as-of", type=date.fromisoformat, default=date.today())
    parser.add_argument("--unauthenticated-errors", action="store_true")
    parser.add_argument("--geo", action="store_true", help="호출 한도 확인 후 지도사 최대 30회씩")
    parser.add_argument("--walk", action="store_true", help="--geo와 함께 사용, 경로 최대 5회씩")
    args = parser.parse_args()
    if args.walk and not args.geo:
        parser.error("--walk에는 --geo가 필요합니다")
    settings = config()
    log = []
    notices = public(settings["DATA_GO_SERVICE_KEY"], log, args.as_of, args.unauthenticated_errors)
    sample = addresses(notices)
    starts = []
    for provider, key in [("kakao", "KAKAO_REST_API_KEY"), ("vworld", "VWORLD_API_KEY")]:
        result = {"operation": f"{provider}_geocode", "status": "missing_key" if not settings[key] else "not_selected"}
        if args.geo and settings[key]:
            points, checks = geocode(provider, settings, sample)
            result.update(status="attempted" if checks else "missing_sample", rows=checks,
                          successes_by_class=Counter(row["kind"] for row in checks if row["match"]))
            if not starts:
                starts = points
        log.append(result)
    for provider, key in [("kakao", "KAKAO_REST_API_KEY"), ("tmap", "TMAP_APP_KEY")]:
        result = {"operation": f"{provider}_walk", "status": "missing_key" if not settings[key] else "not_selected"}
        if args.walk and settings[key]:
            result.update(status="attempted" if starts else "missing_validated_origin_candidates",
                          rows=walk(provider, settings[key], starts))
        log.append(result)
    OUT.mkdir(parents=True, exist_ok=True)
    (OUT / "live_summary.json").write_text(json.dumps(log, ensure_ascii=False, indent=2), encoding="utf-8")
    print(json.dumps([dict(operation=row["operation"], status=row.get("status"), http=row.get("http"))
                      for row in log], ensure_ascii=False))


if __name__ == "__main__":
    main()
