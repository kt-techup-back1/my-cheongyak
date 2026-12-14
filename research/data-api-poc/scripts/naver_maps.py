"""Compare NAVER Cloud Maps Geocoding on up to 30 public notice addresses."""
import argparse
import json
import os
from collections import Counter

from .analyze import OUT
from .live import addresses, config, request
from .poc import coordinates

ENDPOINT = "https://maps.apigw.ntruss.com/map-geocode/v2/geocode"


def main():
    parser = argparse.ArgumentParser()
    parser.add_argument("--limit", type=int, choices=range(1, 31), default=30)
    args = parser.parse_args()
    settings = config()
    names = ("NAVER_MAPS_API_KEY_ID", "NAVER_MAPS_API_KEY")
    keys = [os.environ.get(name) or settings.get(name) for name in names]
    if not all(keys):
        parser.error("NAVER_MAPS_API_KEY_ID와 NAVER_MAPS_API_KEY가 모두 필요합니다")
    headers = dict(zip(("x-ncp-apigw-api-key-id", "x-ncp-apigw-api-key"), keys))
    live = OUT / "live_summary.json"
    prior = json.loads(live.read_bytes()) if live.exists() else []
    kakao = next((row.get("rows", []) for row in prior if row["operation"] == "kakao_geocode"), [])
    sample = [dict(address=row["address"], address_kind=row["kind"]) for row in kakao] or addresses([])
    results = []
    for row in sample[:args.limit]:
        info, data = request(ENDPOINT, {"query": row["address"]}, headers)
        candidates = data.get("addresses", []) if isinstance(data, dict) else []
        point = coordinates(candidates[0].get("y"), candidates[0].get("x")) if len(candidates) == 1 else None
        outcome = "single_candidate" if point else "multiple" if len(candidates) > 1 else "no_candidate"
        results.append(dict(kind=row["address_kind"], outcome=outcome, **info))
        if info.get("http") in {401, 403, 429} or info.get("status") == "transport_error":
            break
    summary = {"attempts": dict(Counter(row["kind"] for row in results)),
               "single_candidate": dict(Counter(row["kind"] for row in results
                                                if row["outcome"] == "single_candidate")),
               "responses": results}
    OUT.mkdir(parents=True, exist_ok=True)
    (OUT / "naver_summary.json").write_text(json.dumps(summary, ensure_ascii=False, indent=2), encoding="utf-8")
    print(json.dumps(summary, ensure_ascii=False))


if __name__ == "__main__":
    main()
