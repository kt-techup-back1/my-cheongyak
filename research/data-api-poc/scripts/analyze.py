"""Profile official files and run local proofs of concept."""
import argparse
import csv
import hashlib
import io
import json
import re
import zipfile
from collections import Counter, defaultdict
from pathlib import Path

from .download import RAW, ROOT
from .poc import coordinates, day, distance, integer, match_models, nearby, notice_key, select_notices

OUT = ROOT / "data" / "processed"
NOTICE = dict(house_id="주택관리번호", notice_id="공고번호", name="주택명", kind="주택상세구분코드명",
              supply="분양구분코드명", region="공급지역명", address="공급위치", published="모집공고일",
              start="청약접수시작일", end="청약접수종료일", url="모집공고홈페이지주소")
MODEL = dict(house_id="주택관리번호", notice_id="공고번호", model_id="모델번호", house_type="주택형",
             area="주택공급면적", price_manwon="공급금액_분양최고금액")
SHOP_TYPES = {"편의점", "카페", "헬스장", "체력단련시설", "대형마트", "백화점", "슈퍼마켓",
              "기타 대형 종합 소매업", "커피숍"}
ROAD = re.compile(r"^(.*?\s\S+?(?:대로|로|길)\s+\d+(?:-\d+)?)(?=[\s,(]|$)")


def clean(value):
    return "" if value is None else str(value).strip()


def csv_rows(path, encoding):
    with path.open(encoding=encoding, newline="") as stream:
        yield from csv.DictReader(stream)


def project(row, fields):
    return {key: clean(row[value]) for key, value in fields.items()}


def road_key(value):
    value = " ".join(clean(value).split()).replace("서울시 ", "서울특별시 ", 1)
    match = ROAD.search(value)
    return match[1] if match else None


def address_kind(value):
    if re.search(r"블록|(?i:\d+\s*BL)\b|택지|일원", value):
        return "택지·블록 후보"
    if road_key(value):
        return "도로명 후보"
    if re.search(r"[동리]\s+산?\s*\d", value):
        return "지번 후보"
    return "기타·미분류"


class Profile:
    def __init__(self, id_cols, region, date_column=None, point_cols=None):
        self.id_cols = id_cols
        self.region = region
        self.date_column = date_column
        self.point_cols = point_cols
        self.count = 0
        self.fields = defaultdict(Counter)
        self.missing = Counter()
        self.ids = Counter()
        self.regions = Counter()
        self.dates = Counter()
        self.points = Counter()
        self.missing_point = self.bad_point = self.no_id = self.invalid_dates = 0
        self.sample = None

    def add(self, row):
        self.count += 1
        if self.sample is None:
            self.sample = row
        for field, value in row.items():
            self.fields[field][type(value).__name__] += 1
            if not clean(value):
                self.missing[field] += 1
        if self.id_cols:
            identifier = tuple(clean(row.get(field)) for field in self.id_cols)
            if all(identifier):
                self.ids[identifier] += 1
            else:
                self.no_id += 1
        self.regions[self.region(row)] += 1
        if self.date_column:
            value = clean(row.get(self.date_column))
            value = value if len(value) != 8 else f"{value[:4]}-{value[4:6]}-{value[6:]}"
            if day(value):
                self.dates[value] += 1
            elif value:
                self.invalid_dates += 1
        if self.point_cols:
            values = tuple(row.get(field) for field in self.point_cols)
            if not all(map(clean, values)):
                self.missing_point += 1
            elif point := coordinates(*values):
                self.points[point] += 1
            else:
                self.bad_point += 1

    def output(self):
        repeated = lambda counter: sum(count - 1 for count in counter.values() if count > 1)
        return dict(rows=self.count, fields=dict(self.fields), missing={
            field: self.count - sum(types.values()) + self.missing[field]
            for field, types in self.fields.items()
        }, id_columns=self.id_cols, missing_key=self.no_id if self.id_cols else None,
            duplicate_key_surplus=repeated(self.ids) if self.id_cols else None,
            regions=self.regions, date_range=[min(self.dates), max(self.dates)] if self.dates else [],
            invalid_date=self.invalid_dates, missing_coordinate=self.missing_point if self.point_cols else None,
            out_of_bounds=self.bad_point if self.point_cols else None,
            duplicate_coordinate_surplus=repeated(self.points) if self.point_cols else None)


def region_prefix(value):
    return "서울" if value.startswith("서울") else "경기" if value.startswith("경기") else "기타/미판정"


def stock(rows, profile):
    for row in rows:
        profile.add(row)
    return profile.output()


def sha256(path):
    with path.open("rb") as stream:
        digest = hashlib.sha256()
        for chunk in iter(lambda: stream.read(1 << 20), b""):
            digest.update(chunk)
    return digest.hexdigest()


def notice_quality():
    notices = list(csv_rows(RAW / "apt.csv", "cp949"))
    models = list(csv_rows(RAW / "models.csv", "cp949"))
    apt = stock(notices, Profile(("주택관리번호", "공고번호"), lambda row: row["공급지역명"], "모집공고일"))
    model = stock(models, Profile(("주택관리번호", "공고번호", "모델번호"), lambda _: "공고에서 연결"))
    joined = match_models([project(row, NOTICE) for row in notices], [project(row, MODEL) for row in models])
    joined.sort(key=lambda row: row["published"], reverse=True)
    apt["join"] = {
        "notices_without_model": sum(not row["models"] for row in joined),
        "latest_100_without_model": sum(not row["models"] for row in joined[:100]),
        "orphan_model_rows": len(models) - sum(len(row["models"]) for row in joined)
            if apt["duplicate_key_surplus"] == 0 else None,
        "distinct_house_ids": len({row["house_id"] for row in joined}),
        "distinct_notice_ids": len({row["notice_id"] for row in joined}),
        "title_correction_marker": sum("정정" in row["name"] for row in joined),
        "invalid_or_missing_intake_interval": sum(not day(row["start"]) or not day(row["end"])
            or day(row["start"]) > day(row["end"]) for row in joined),
        "address_shapes": Counter(address_kind(row["address"]) for row in joined),
        "nonpositive_or_unparseable_price": sum((integer(row[MODEL["price_manwon"]]) or 0) <= 0 for row in models),
    }
    return joined, {"apt": apt, "models": model}


def school_and_rail():
    schools = json.loads((RAW / "school.json").read_bytes())
    rails = list(csv_rows(RAW / "metro.csv", "utf-8-sig"))
    sq = stock(schools, Profile(("SCHOOL_ID",), lambda row: region_prefix(clean(row.get("CDDC_NM"))),
                                 "REFERENCE_DATE", ("LATITUDE", "LONGITUDE")))
    sq["operating_states"] = Counter(clean(row.get("OPER_STTUS")) for row in schools)
    rq = stock(rails, Profile(("외구간_역_수",), lambda _: "주소 없음/지역 판정 불가",
                              point_cols=("환승역Y좌표", "환승역X좌표")))
    rq["name_multiple_lines"] = sum(len(lines) > 1 for lines in {
        name: {row["호선명칭"] for row in rails if row["역한글명칭"] == name}
        for name in {row["역한글명칭"] for row in rails}
    }.values())
    school_points = [dict(name=row["SCHOOL_NM"], point=coordinates(row.get("LATITUDE"), row.get("LONGITUDE")))
                     for row in schools if row.get("SCHOOL_SE") == "초등학교" and row.get("OPER_STTUS") == "운영"]
    rail_points = [dict(name=row["역한글명칭"], point=coordinates(row["환승역Y좌표"], row["환승역X좌표"]),
                        line=row["호선명칭"]) for row in rails]
    return school_points, rail_points, {"school": sq, "metro": rq}


def shops_profile(addresses):
    index = defaultdict(set)
    types = Counter()
    selected = []
    profile = Profile(("상가업소번호",), lambda row: row["시도명"], point_cols=("위도", "경도"))
    with zipfile.ZipFile(RAW / "shops.zip") as archive:
        for name in archive.namelist():
            if not re.search(r"_(?:서울|경기)_\d+\.csv$", name):
                continue
            with archive.open(name) as source, io.TextIOWrapper(source, encoding="utf-8-sig", newline="") as stream:
                for row in csv.DictReader(stream):
                    profile.add(row)
                    kind = row["상권업종소분류명"]
                    types[(row["상권업종소분류코드"], kind)] += 1
                    point = coordinates(row["위도"], row["경도"])
                    key = road_key(row["도로명주소"])
                    if point and key in addresses and row["건물관리번호"]:
                        index[key].add((row["건물관리번호"], point))
                    if point and kind in SHOP_TYPES:
                        selected.append(dict(name=row["상호명"], point=point, kind=kind))
        info = profile.output()
        info["archive_data_members"] = sum(name.endswith(".csv") for name in archive.namelist())
        info["target_codes"] = {f"{code} {label}": total for (code, label), total in types.items()
                                if re.search(r"편의점|카페|커피|헬스|체력|마트|대형|슈퍼|백화점|어린이집", label)}
    return info, index, selected


def shop_location_candidates(notices, index, schools, rails, shops, radius):
    results = []
    for row in notices:
        candidates = index.get(road_key(row["address"]), set())
        if not candidates or len({building for building, _ in candidates}) != 1:
            continue
        points = sorted({point for _, point in candidates})
        if any(distance(points[0], point) > 30 for point in points):
            continue
        origin = points[0]
        results.append(dict(
            name=row["name"], notice_id=row["notice_id"], address=row["address"], point=origin,
            address_match="상가 건물관리번호 일치 후보, 출입구·공고 단지 동치 미검수",
            closest_school=[(round(meters), facility) for meters, facility in nearby(origin, schools)[:1]],
            closest_rail=[(round(meters), facility) for meters, facility in nearby(origin, rails)[:1]],
            shop_search_radius_m=radius, shops_within_radius=len(nearby(origin, shops, radius)),
        ))
        if len(results) == 5:
            break
    return results


def other_files():
    result = {}
    if (RAW / "bus.csv").exists():
        result["bus"] = stock(csv_rows(RAW / "bus.csv", "cp949"), Profile(
            ("도시코드", "정류장번호"), lambda row: row["관리도시명"], "정보수집일", ("위도", "경도")))
    if (RAW / "parks.json").exists():
        parks = json.loads((RAW / "parks.json").read_bytes())
        result["parks"] = stock(parks, Profile(("MANAGE_NO",), lambda row: region_prefix(clean(row.get("INSTT_NM"))),
                                              "REFERENCE_DATE", ("LATITUDE", "LONGITUDE")))
    if (RAW / "lh_complex.csv").exists():
        result["lh_complex"] = stock(csv_rows(RAW / "lh_complex.csv", "utf-8-sig"),
                                     Profile(("단지코드",), lambda row: row["지역본부"], "준공일"))
    if (RAW / "childcare.csv").exists():
        result["childcare"] = stock(csv_rows(RAW / "childcare.csv", "cp949"),
                                    Profile(("연도",), lambda _: "전국 연도 합계"))
    if (RAW / "health.zip").exists():
        with zipfile.ZipFile(RAW / "health.zip") as archive:
            for key, prefix in [("hospitals", "1."), ("pharmacies", "2.")]:
                entry = next(name for name in archive.namelist() if name.startswith(prefix))
                with archive.open(entry) as source, io.TextIOWrapper(source, encoding="cp949", newline="") as stream:
                    result[key] = stock(csv.DictReader(stream), Profile(
                        ("암호화요양기호",), lambda row: row["시도코드명"], "개설일자", ("좌표(Y)", "좌표(X)")))
    return result


def main():
    parser = argparse.ArgumentParser()
    parser.add_argument("--as-of", type=day, default=day("2026-11-25"))
    parser.add_argument("--radius", type=int, default=500)
    args = parser.parse_args()
    if args.radius <= 0:
        parser.error("반경은 양의 미터 값입니다")
    if args.as_of is None:
        parser.error("날짜는 YYYY-MM-DD 형식입니다")
    notices, quality = notice_quality()
    schools, rails, profiles = school_and_rail()
    quality.update(profiles)
    quality.update(other_files())
    metro_region = [row for row in notices if row["region"] in {"서울", "경기"}]
    sample = []
    for kind in ("도로명 후보", "지번 후보", "택지·블록 후보"):
        unique = {}
        for row in metro_region:
            if address_kind(row["address"]) == kind and row["address"]:
                unique.setdefault(row["address"], row)
        sample.extend({**row, "address_kind": kind} for row in list(unique.values())[:10])
    poc = {"latest_100": {"count": len(notices[:100]), "newest": notices[0]["published"],
                          "oldest": notices[99]["published"] if len(notices) >= 100 else None},
           "filters": {
               "서울": len(select_notices(notices, region="서울")),
               "경기": len(select_notices(notices, region="경기")),
               "서울 민영 9억원 이하": len(select_notices(notices, "서울", "민영", 900000000)),
               f"{args.as_of} 접수 기간": len(select_notices(notices, active_on=args.as_of)),
               "스냅샷 최신 행의 접수 시작일": len(select_notices(notices, active_on=day(notices[0]["start"]))),
           },
           "notice_example": {**notices[0], "models": notices[0]["models"][:2]},
           "facility_example": {"school": schools[0], "rail": rails[0]},
           "address_samples_by_class": Counter(row["address_kind"] for row in sample)}
    if (RAW / "shops.zip").exists():
        target_keys = {key for row in metro_region if (key := road_key(row["address"]))}
        quality["shops"], index, shops = shops_profile(target_keys)
        quality["shops"]["exact_road_address_candidates"] = sum(road_key(row["address"]) in index for row in metro_region)
        poc["location_candidates"] = shop_location_candidates(metro_region, index, schools, rails, shops, args.radius)
    evidence = {path.name: {"bytes": path.stat().st_size, "sha256": sha256(path)}
                for path in RAW.iterdir() if path.suffix in {".csv", ".json", ".zip"}}
    OUT.mkdir(parents=True, exist_ok=True)
    for name, payload in {"quality": quality, "poc": poc, "address_sample": sample, "files": evidence}.items():
        (OUT / f"{name}.json").write_text(json.dumps(payload, ensure_ascii=False, indent=2), encoding="utf-8")
    print(json.dumps({"datasets": list(quality), "filters": poc["filters"],
                      "location_candidates": len(poc.get("location_candidates", []))}, ensure_ascii=False))


if __name__ == "__main__":
    main()
