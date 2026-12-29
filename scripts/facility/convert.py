#!/usr/bin/env python3
"""내려받은 공공 시설 파일을 load.sql이 읽는 표준 CSV 하나로 정리합니다. 출처와 절차는 docs/FACILITY_DATA.md에 있습니다.

    python3 scripts/facility/convert.py <원본 폴더> <출력.csv>

원본 형식의 차이만 여기서 없앱니다. 좌표·지역·중복 제외는 load.sql 한 곳에서 합니다.
필요한 열만 옮기고, 파일이 깨졌거나 비었거나 열이 바뀌면 기존 출력 파일을 건드리지 않고 실패합니다.
"""
import argparse
import csv
import io
import json
import math
import re
import sys
import xml.etree.ElementTree as ElementTree
import zipfile
from collections import Counter, defaultdict
from datetime import datetime, timezone
from pathlib import Path

COLUMNS = ('source', 'source_key', 'category', 'region', 'name', 'latitude', 'longitude', 'fetched_at')
SHOP_CATEGORIES = {'G20405': 'CONVENIENCE_STORE', 'G20404': 'SUPERMARKET', 'R10307': 'GYM'}


class ParkIdentityConflict(ValueError):
    """공원 원본 전체를 보류해야 하는 식별자 충돌입니다."""


def clean(value):
    return ' '.join(str(value if value is not None else '').split())


def region(text):
    """'서울특별시 …', '서울시 …', '경기도 …'를 서울·경기로 바꿉니다. 그 밖에는 빈 값이고 load.sql이 제외합니다."""
    return next((name for name in ('서울', '경기') if clean(text).startswith(name)), '')


def pick(row, *names):
    try:
        values = tuple(row[name] for name in names)
    except KeyError as missing:
        raise ValueError(f'열이 없습니다: {missing}') from None
    return values


def identifier(row, *columns):
    parts = tuple(map(clean, pick(row, *columns)))
    missing = [column for column, part in zip(columns, parts) if not part]
    if missing:
        raise ValueError(f'원본 식별자가 비었습니다: {", ".join(missing)}')
    return '-'.join(parts)


def csv_rows(binary, encoding, required, label):
    with io.TextIOWrapper(binary, encoding, newline='') as text:
        reader = csv.DictReader(text, strict=True)
        header = reader.fieldnames
        if not header:
            raise ValueError(f'{label}: 머리글이 없습니다')
        if len(header) != len(set(header)):
            raise ValueError(f'{label}: 머리글에 중복 열이 있습니다')
        missing = [column for column in required if column not in header]
        if missing:
            raise ValueError(f'{label}: 필수 열이 없습니다: {", ".join(missing)}')
        seen = False
        for row in reader:
            if None in row or None in row.values():
                raise ValueError(f'{label}: {reader.line_num}번째 줄의 열 수가 머리글과 다릅니다')
            seen = True
            yield row
        if not seen:
            raise ValueError(f'{label}: 데이터 행이 없습니다')


def json_rows(path):
    rows = json.loads(path.read_text(encoding='utf-8'))
    if not isinstance(rows, list) or not all(isinstance(row, dict) for row in rows):
        raise ValueError('행 목록 형식의 JSON이 아닙니다')
    return rows


def members(bundle, *patterns):
    """ZIP 안에서 이름이 맞는 파일을 하나씩 찾습니다. 압축을 디스크에 풀지 않습니다."""
    names = []
    for item in bundle.infolist():
        name = item.filename
        if not item.flag_bits & 0x800:  # UTF-8 표시가 없으면 한글 Windows 이름입니다.
            name = name.encode('cp437', 'replace').decode('cp949', 'replace')
        if not item.is_dir():
            names.append((item, name))
    for pattern in patterns:
        found = [(item, name) for item, name in names if re.search(pattern, name)]
        if len(found) != 1:
            raise ValueError(f'ZIP에서 {pattern} 파일을 하나로 정할 수 없습니다 ({len(found)}개)')
        yield found[0]


def rail(path, dropped):
    space = '{http://schemas.openxmlformats.org/spreadsheetml/2006/main}'
    with zipfile.ZipFile(path) as book:
        shared = [''.join(text.text or '' for text in item.iter(space + 't'))
                  for item in ElementTree.fromstring(book.read('xl/sharedStrings.xml'))]
        table = []
        for line in ElementTree.fromstring(book.read('xl/worksheets/sheet1.xml')).iter(space + 'row'):
            cells = {}
            for cell in line:
                value = cell.find(space + 'v')
                if value is not None:
                    column = re.sub(r'\d', '', cell.get('r'))
                    cells[column] = shared[int(value.text)] if cell.get('t') == 's' else value.text
            table.append(cells)
    if not table:
        return
    header = table[0]
    for cells in table[1:]:
        row = {name: cells.get(column, '') for column, name in header.items()}
        key = identifier(row, '노선번호', '노선명', '역번호')
        name, line_name, latitude, longitude, operator, address = pick(
            row, '역사명', '노선명', '역위도', '역경도', '운영기관명', '역사도로명주소')
        # 구리도시공사의 세 역은 주소가 '인창동 …'처럼 시·도 없이 적혀 있습니다.
        place = '경기' if clean(operator) == '구리도시공사' else region(address)
        display_name = f'{clean(name)} ({clean(line_name)})' if clean(name) else ''
        yield key, 'SUBWAY', place, display_name, latitude, longitude


def bus(path, dropped):
    columns = ('정류장번호', '정류장명', '위도', '경도', '도시코드', '도시명')
    with path.open('rb') as file:
        for row in csv_rows(file, 'cp949', columns, path.name):
            _, name, latitude, longitude, _, city_name = pick(row, *columns)
            if '(미정차)' in name:
                dropped['버스가 서지 않는 (미정차) 지점'] += 1
                continue
            yield identifier(row, '도시코드', '정류장번호'), 'BUS_STOP', region(city_name), name, latitude, longitude


def shops(path, dropped):
    columns = ('상가업소번호', '상호명', '지점명', '상권업종소분류코드', '시도명', '위도', '경도')
    with zipfile.ZipFile(path) as bundle:
        for member, name_in_zip in members(bundle, r'_서울_\d+\.csv$', r'_경기_\d+\.csv$'):
            with bundle.open(member) as file:
                for row in csv_rows(file, 'utf-8-sig', columns, name_in_zip):
                    _, name, branch, code, city, latitude, longitude = pick(row, *columns)
                    if code in SHOP_CATEGORIES:
                        display_name = f'{name} {branch}' if clean(name) else ''
                        yield identifier(row, '상가업소번호'), SHOP_CATEGORIES[code], region(city), display_name, latitude, longitude


def health(path, dropped):
    columns = ('암호화요양기호', '요양기관명', '시도코드명', '좌표(X)', '좌표(Y)')
    with zipfile.ZipFile(path) as bundle:
        for member, name_in_zip in members(bundle, r'병원정보서비스', r'약국정보서비스'):
            with bundle.open(member) as file:
                for row in csv_rows(file, 'cp949', columns, name_in_zip):
                    _, name, city, longitude, latitude = pick(row, *columns)
                    yield identifier(row, '암호화요양기호'), 'MEDICAL', region(city), name, latitude, longitude


def school(path, dropped):
    for row in json_rows(path):
        _, name, kind, status, office, latitude, longitude = pick(
            row, 'SCHOOL_ID', 'SCHOOL_NM', 'SCHOOL_SE', 'OPER_STTUS', 'CDDC_NM', 'LATITUDE', 'LONGITUDE')
        if kind != '초등학교':
            continue
        if status != '운영':
            dropped['운영 중이 아닌 초등학교'] += 1
            continue
        yield identifier(row, 'SCHOOL_ID'), 'ELEMENTARY_SCHOOL', region(office), name, latitude, longitude


def parks(path, dropped):
    seen, conflicts = {}, set()
    positions = defaultdict(list)
    for position, row in enumerate(json_rows(path), start=1):
        key = identifier(row, 'INSTT_CODE', 'MANAGE_NO')
        positions[key].append(position)
        office_name, name, latitude, longitude = pick(row, 'INSTT_NM', 'PARK_NM', 'LATITUDE', 'LONGITUDE')
        place = region(office_name)
        # 주소·이름·좌표는 중복 확인에만 씁니다. 변할 수 있어 식별자에는 넣지 않습니다.
        address = (clean(row.get('RDNMADR')), clean(row.get('LNMADR')))
        details = (place, clean(name), clean(latitude), clean(longitude), address)
        previous = seen.setdefault(key, details)
        if previous != details and (place or previous[0]):
            conflicts.add(key)
    if conflicts:
        rows = '\n'.join(f'  {key}: 원본 {", ".join(map(str, positions[key]))}행' for key in sorted(conflicts))
        raise ParkIdentityConflict(f'중복 식별자 {len(conflicts):,}개\n{rows}')
    for key, (place, name, latitude, longitude, _) in seen.items():
        yield key, 'PARK', place, name, latitude, longitude


def stores(path, dropped):
    columns = ('개방자치단체코드', '관리번호', '영업상태명', '상세영업상태명', '업태구분명', '점포구분명', '사업장명',
               '지번주소', '도로명주소', '좌표정보(X)', '좌표정보(Y)')
    with path.open('rb') as file:
        for row in csv_rows(file, 'cp949', columns, path.name):
            _, _, status, detail, kind, size, name, lot, road, x, y = pick(row, *columns)
            if (clean(kind), clean(size)) != ('대형마트', '대규모점포'):
                continue
            if (clean(status), clean(detail)) != ('영업/정상', '정상영업'):
                dropped['영업 중이 아닌 대형마트'] += 1
                continue
            latitude = longitude = ''
            if clean(x) and clean(y):
                latitude, longitude = (f'{value:.6f}' for value in epsg5174_to_wgs84(float(x), float(y)))
            yield (identifier(row, '개방자치단체코드', '관리번호'), 'HYPERMARKET', region(clean(road) or lot), name,
                   latitude, longitude)


def epsg5174_to_wgs84(x, y):
    """EPSG:5174(베셀 중부원점TM) 투영좌표를 WGS84 위도·경도로 바꿉니다(역투영 뒤 7개 변수 변환)."""
    a, f = 6377397.155, 1 / 299.1528128
    e2 = f * (2 - f)
    ep2 = e2 / (1 - e2)
    m0, m2, m4, m6 = (1 - e2 / 4 - 3 * e2 ** 2 / 64 - 5 * e2 ** 3 / 256,
                      3 * e2 / 8 + 3 * e2 ** 2 / 32 + 45 * e2 ** 3 / 1024,
                      15 * e2 ** 2 / 256 + 45 * e2 ** 3 / 1024, 35 * e2 ** 3 / 3072)
    origin = math.radians(38)
    arc = a * (m0 * origin - m2 * math.sin(2 * origin) + m4 * math.sin(4 * origin)
               - m6 * math.sin(6 * origin)) + y - 500000
    mu = arc / (a * m0)
    e1 = (1 - math.sqrt(1 - e2)) / (1 + math.sqrt(1 - e2))
    foot = (mu + (3 * e1 / 2 - 27 * e1 ** 3 / 32) * math.sin(2 * mu)
            + (21 * e1 ** 2 / 16 - 55 * e1 ** 4 / 32) * math.sin(4 * mu)
            + 151 * e1 ** 3 / 96 * math.sin(6 * mu) + 1097 * e1 ** 4 / 512 * math.sin(8 * mu))
    c, t = ep2 * math.cos(foot) ** 2, math.tan(foot) ** 2
    n = a / math.sqrt(1 - e2 * math.sin(foot) ** 2)
    r = a * (1 - e2) / (1 - e2 * math.sin(foot) ** 2) ** 1.5
    d = (x - 200000) / n
    latitude = foot - n * math.tan(foot) / r * (
        d ** 2 / 2 - (5 + 3 * t + 10 * c - 4 * c ** 2 - 9 * ep2) * d ** 4 / 24
        + (61 + 90 * t + 298 * c + 45 * t ** 2 - 252 * ep2 - 3 * c ** 2) * d ** 6 / 720)
    longitude = math.radians(127.0028902777778) + (
        d - (1 + 2 * t + c) * d ** 3 / 6
        + (5 - 2 * c + 28 * t - 3 * c ** 2 + 8 * ep2 + 24 * t ** 2) * d ** 5 / 120) / math.cos(foot)

    n = a / math.sqrt(1 - e2 * math.sin(latitude) ** 2)
    bx = n * math.cos(latitude) * math.cos(longitude)
    by = n * math.cos(latitude) * math.sin(longitude)
    bz = n * (1 - e2) * math.sin(latitude)
    rx, ry, rz = (math.radians(seconds / 3600) for seconds in (1.16, -2.31, -1.63))
    scale = 1 + 6.43e-6
    wx = -115.80 + scale * (bx - rz * by + ry * bz)
    wy = 474.99 + scale * (rz * bx + by - rx * bz)
    wz = 674.11 + scale * (-ry * bx + rx * by + bz)

    a, f = 6378137.0, 1 / 298.257223563
    e2 = f * (2 - f)
    p = math.hypot(wx, wy)
    latitude = math.atan2(wz, p * (1 - e2))
    for _ in range(6):
        n = a / math.sqrt(1 - e2 * math.sin(latitude) ** 2)
        latitude = math.atan2(wz + e2 * n * math.sin(latitude), p)
    return math.degrees(latitude), math.degrees(math.atan2(wy, wx))


SOURCES = (
    ('rail.xlsx', 'data.go.kr/15013205', rail, 'SUBWAY'),
    ('bus.csv', 'data.go.kr/15067528', bus, 'BUS_STOP'),
    ('shops.zip', 'data.go.kr/15083033', shops, 'CONVENIENCE_STORE·SUPERMARKET·GYM'),
    ('health.zip', 'data.go.kr/15051059', health, 'MEDICAL'),
    ('school.json', 'data.go.kr/15021148', school, 'ELEMENTARY_SCHOOL'),
    ('parks.json', 'data.go.kr/15012890', parks, 'PARK'),
    ('stores.csv', 'data.go.kr/15045013', stores, 'HYPERMARKET'),
)


def convert(folder, writer):
    """원본마다 행을 옮기고 카테고리·지역별 건수를 셉니다. 없는 파일은 이름을 남기고 건너뜁니다."""
    counts, skipped = Counter(), []
    for filename, source, read, categories in SOURCES:
        path = folder / filename
        if not path.is_file():
            skipped.append(f'{filename}({categories})')
            continue
        fetched_at = datetime.fromtimestamp(int(path.stat().st_mtime), timezone.utc).isoformat()
        written, dropped = 0, Counter()
        try:
            for key, category, place, name, latitude, longitude in read(path, dropped):
                writer.writerow((source, clean(key), category, place, clean(name),
                                 clean(latitude), clean(longitude), fetched_at))
                counts[category, place or '그 밖'] += 1
                written += 1
        except ParkIdentityConflict as conflict:
            print(f'{filename}: 공원 원본 적재 보류: {conflict}', file=sys.stderr)
            continue
        except (ValueError, KeyError, IndexError, csv.Error, zipfile.BadZipFile, ElementTree.ParseError,
                EOFError, NotImplementedError, RuntimeError, OSError) as failure:
            raise ValueError(f'{filename}: {failure}') from failure
        if not written:
            raise ValueError(f'{filename}: 옮길 행이 없습니다')
        for reason, count in dropped.items():
            print(f'{filename}: {reason} {count:,}건을 뺐습니다')
    return counts, skipped


def main(arguments=None):
    parser = argparse.ArgumentParser(description='공공 시설 원본을 facility 적재용 CSV로 정리합니다.')
    parser.add_argument('folder', type=Path, help='원본 파일이 있는 폴더')
    parser.add_argument('output', type=Path, help='만들 CSV 경로')
    args = parser.parse_args(arguments)
    temporary = args.output.with_name(args.output.name + '.part')
    try:
        with temporary.open('w', encoding='utf-8', newline='') as file:
            writer = csv.writer(file, lineterminator='\n')
            writer.writerow(COLUMNS)
            counts, skipped = convert(args.folder, writer)
        if not counts:
            raise ValueError(f'{args.folder}에 적재할 시설이 없습니다')
        temporary.replace(args.output)
    except (ValueError, OSError) as failure:
        temporary.unlink(missing_ok=True)
        print(f'중단: {failure}', file=sys.stderr)
        return 1
    for (category, place), count in sorted(counts.items()):
        print(f'{category} {place} {count:,}건')
    for name in skipped:
        print(f'파일이 없어 이번 CSV에서 뺐습니다: {name}')
    return 0


if __name__ == '__main__':
    raise SystemExit(main())
