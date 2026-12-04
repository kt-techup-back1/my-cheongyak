"""Check the API HUB local-search response without persisting provider records."""
import json
import os

from .analyze import OUT
from .live import config, request
from .poc import coordinates

ENDPOINT = "https://naverapihub.apigw.ntruss.com/search/v1/local"


def main():
    settings = config()
    names = ("NAVER_HUB_CLIENT_ID", "NAVER_HUB_CLIENT_SECRET")
    keys = [os.environ.get(name) or settings.get(name) for name in names]
    if not all(keys):
        print("NAVER_HUB_CLIENT_ID 및 NAVER_HUB_CLIENT_SECRET 설정 필요")
        return 2
    headers = dict(zip(("X-NCP-APIGW-API-KEY-ID", "X-NCP-APIGW-API-KEY"), keys))
    results = []
    for query in ("남양주 별내별가람역", "성남 판교원마을 편의점", "부천역 약국"):
        info, payload = request(ENDPOINT, dict(query=query, display=5, start=1, format="json"), headers)
        items = payload.get("items", []) if isinstance(payload, dict) else []
        valid = 0
        for item in items:
            try:
                lat = int(item["mapy"]) / 10_000_000
                lon = int(item["mapx"]) / 10_000_000
            except (KeyError, TypeError, ValueError):
                continue
            valid += coordinates(lat, lon) is not None
        results.append({"query": query, **info, "rows": len(items), "valid_coordinates": valid,
                        "fields": {key: sorted({type(row[key]).__name__ for row in items if key in row})
                                   for key in sorted({field for row in items for field in row})}})
        if info.get("http") in {401, 403, 429} or info.get("status") == "transport_error":
            break
    OUT.mkdir(parents=True, exist_ok=True)
    (OUT / "naver_hub_summary.json").write_text(json.dumps(results, ensure_ascii=False, indent=2), encoding="utf-8")
    print(json.dumps(results, ensure_ascii=False))
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
