import contextlib
import csv
import io
import json
import math
import os
import tempfile
import unittest
import zipfile
from pathlib import Path

import convert

BUS_HEADER = '정류장번호,정류장명,위도,경도,정보수집일,도시코드,도시명\n'
SHOP_HEADER = '상가업소번호,상호명,지점명,상권업종소분류코드,시도명,경도,위도\n'
HEALTH_HEADER = '암호화요양기호,요양기관명,시도코드명,좌표(X),좌표(Y)\n'
STORE_HEADER = ('개방자치단체코드,관리번호,영업상태명,상세영업상태명,업태구분명,점포구분명,사업장명,'
                '지번주소,도로명주소,좌표정보(X),좌표정보(Y)\n')


def meters(first, second):
    lat1, lon1, lat2, lon2 = map(math.radians, (*first, *second))
    term = (math.sin((lat2 - lat1) / 2) ** 2
            + math.cos(lat1) * math.cos(lat2) * math.sin((lon2 - lon1) / 2) ** 2)
    return 12742000 * math.asin(math.sqrt(term))


class ConvertTest(unittest.TestCase):
    def setUp(self):
        folder = tempfile.TemporaryDirectory()
        self.addCleanup(folder.cleanup)
        self.raw = Path(folder.name) / 'raw'
        self.raw.mkdir()
        self.output = Path(folder.name) / 'facilities.csv'

    def write(self, name, text, encoding='cp949'):
        (self.raw / name).write_bytes(text.encode(encoding))
        os.utime(self.raw / name, (1767225600, 1767225600))  # 2026-01-01T00:00:00Z

    def run_convert(self):
        out, err = io.StringIO(), io.StringIO()
        with contextlib.redirect_stdout(out), contextlib.redirect_stderr(err):
            code = convert.main([str(self.raw), str(self.output)])
        rows = []
        if self.output.exists():
            with self.output.open(encoding='utf-8', newline='') as file:
                rows = list(csv.DictReader(file))
        return code, rows, out.getvalue() + err.getvalue()

    def test_bus_keeps_only_needed_columns_and_drops_pass_through_stops(self):
        self.write('bus.csv', BUS_HEADER
                   + 'A1,문래역,37.5179,126.8947,2026-11-09,11,서울특별시\n'
                   + 'A2,합정역(미정차),37.55,126.91,2026-11-09,11,서울특별시\n'
                   + 'A1,부산역,35.1,129.0,2026-11-09,21,부산광역시\n')

        code, rows, printed = self.run_convert()

        self.assertEqual(code, 0)
        self.assertEqual(rows, [
            dict(source='data.go.kr/15067528', source_key='11-A1', category='BUS_STOP', region='서울',
                 name='문래역', latitude='37.5179', longitude='126.8947', fetched_at='2026-01-01T00:00:00+00:00'),
            dict(source='data.go.kr/15067528', source_key='21-A1', category='BUS_STOP', region='',
                 name='부산역', latitude='35.1', longitude='129.0', fetched_at='2026-01-01T00:00:00+00:00')])
        self.assertIn('미정차', printed)

    def test_same_input_makes_the_same_output(self):
        self.write('bus.csv', BUS_HEADER + 'A1,문래역,37.5179,126.8947,2026-11-09,11,서울특별시\n')
        self.run_convert()
        first = self.output.read_bytes()
        self.run_convert()
        self.assertEqual(self.output.read_bytes(), first)

    def test_bus_requires_each_part_of_the_stop_identifier(self):
        for stop, city in (('  ', '11'), ('A1', '  ')):
            with self.subTest(stop=stop, city=city):
                self.write('bus.csv', BUS_HEADER + f'{stop},문래역,37.5,126.9,2026-11-09,{city},서울특별시\n')
                self.output.write_text('이전 결과', encoding='utf-8')

                code, _, printed = self.run_convert()

                self.assertEqual(code, 1)
                self.assertIn('식별자', printed)
                self.assertEqual(self.output.read_text(encoding='utf-8'), '이전 결과')

    def test_missing_files_are_skipped_and_named(self):
        self.write('bus.csv', BUS_HEADER + 'A1,문래역,37.5179,126.8947,2026-11-09,11,서울특별시\n')
        code, _, printed = self.run_convert()
        self.assertEqual(code, 0)
        self.assertIn('stores.csv', printed)
        self.assertIn('HYPERMARKET', printed)

    def test_broken_or_empty_files_fail_without_replacing_the_previous_output(self):
        cases = {
            'bus.csv': [b'', BUS_HEADER.encode('cp949'), '열,이름\n1,2\n'.encode('cp949'),
                        (BUS_HEADER + 'A1,문래역,37.5\n').encode('cp949'), b'\xff\xff\xff'],
            'shops.zip': [b'', b'PK\x03\x04broken'],
            'school.json': [b'', b'[]', b'[{"SCHOOL_ID": "B1"', b'[{"SCHOOL_ID": "B1"}]', b'{}'],
            'rail.xlsx': [b'not a zip'],
        }
        for name, contents in cases.items():
            for content in contents:
                with self.subTest(name=name, content=content[:20]):
                    self.output.write_text('이전 결과', encoding='utf-8')
                    (self.raw / name).write_bytes(content)
                    code = self.run_convert()[0]
                    self.assertEqual(code, 1)
                    self.assertEqual(self.output.read_text(encoding='utf-8'), '이전 결과')
                    (self.raw / name).unlink()

    def test_no_source_file_fails(self):
        self.assertEqual(self.run_convert()[0], 1)
        self.assertFalse(self.output.exists())

    def test_shops_need_both_regions_and_map_three_categories(self):
        def archive(*regions):
            with zipfile.ZipFile(self.raw / 'shops.zip', 'w') as bundle:
                for region in regions:
                    bundle.writestr(f'상가정보_{region}_202609.csv', '\ufeff' + SHOP_HEADER
                                    + f'M{region}1,가게,문래점,G20405,{region},126.9,37.5\n'
                                    + f'M{region}2,마트,,G20404,{region},126.9,37.5\n'
                                    + f'M{region}3,헬스,,R10307,{region},126.9,37.5\n'
                                    + f'M{region}4,카페,,I21201,{region},126.9,37.5\n')
        archive('서울')
        self.assertEqual(self.run_convert()[0], 1)
        archive('서울', '경기')
        code, rows, _ = self.run_convert()
        self.assertEqual(code, 0)
        self.assertEqual([(row['category'], row['name']) for row in rows[:3]],
                         [('CONVENIENCE_STORE', '가게 문래점'), ('SUPERMARKET', '마트'), ('GYM', '헬스')])
        self.assertEqual(len(rows), 6)

    def test_health_requires_headers_and_data_in_each_zip_member(self):
        pharmacy_files = ('', HEALTH_HEADER, '암호화요양기호,좌표(Y)\nP1,37.5\n',
                          HEALTH_HEADER.rstrip() + ',암호화요양기호\nP1,약국,서울,126.9,37.5,P2\n')
        for pharmacies in pharmacy_files:
            with self.subTest(pharmacies=pharmacies):
                with zipfile.ZipFile(self.raw / 'health.zip', 'w') as bundle:
                    bundle.writestr('병원정보서비스.csv', (
                        HEALTH_HEADER + 'H1,병원,서울,126.9,37.5\nH2,병원,경기,127.1,37.4\n').encode('cp949'))
                    bundle.writestr('약국정보서비스.csv', pharmacies.encode('cp949'))
                self.output.write_text('이전 결과', encoding='utf-8')

                code, _, printed = self.run_convert()

                self.assertEqual(code, 1)
                self.assertIn('약국정보서비스', printed)
                self.assertEqual(self.output.read_text(encoding='utf-8'), '이전 결과')

    def test_duplicate_park_identity_holds_parks_without_blocking_other_sources(self):
        self.write('bus.csv', BUS_HEADER + 'A1,문래역,37.5,126.9,2026-11-09,11,서울특별시\n')
        self.write('parks.json', json.dumps([
            self.park('1', '마루', '37.63'), self.park('1', '마루', '37.68'), self.park('2', '다른 공원', '37.4')
        ]), 'utf-8')

        code, rows, printed = self.run_convert()

        self.assertEqual(code, 0)
        self.assertEqual([row['category'] for row in rows], ['BUS_STOP'])
        self.assertIn('공원 원본 적재 보류', printed)
        self.assertIn('4090000-1: 원본 1, 2행', printed)

    def test_park_key_uses_provider_and_number_even_after_name_or_coordinate_changes(self):
        park = self.park('1', '마루', '37.63')
        self.write('parks.json', json.dumps([park, park]), 'utf-8')
        self.assertEqual([row['source_key'] for row in self.run_convert()[1]], ['4090000-1'])

        self.write('parks.json', json.dumps([
            self.park('1', '새 이름', '37.68'), self.park('2', '다른 공원', '37.68')]), 'utf-8')
        self.assertEqual([row['source_key'] for row in self.run_convert()[1]], ['4090000-1', '4090000-2'])

    @staticmethod
    def park(number, name, latitude):
        return dict(INSTT_CODE='4090000', INSTT_NM='경기도 김포시', MANAGE_NO=number, PARK_NM=name,
                    LATITUDE=latitude, LONGITUDE='126.6')

    def test_only_operating_elementary_schools(self):
        def school(key, kind, status):
            return dict(SCHOOL_ID=key, SCHOOL_NM='학교', SCHOOL_SE=kind, OPER_STTUS=status,
                        CDDC_NM='서울특별시교육청', LATITUDE='37.5', LONGITUDE='126.9')
        self.write('school.json', json.dumps([
            school('B1', '초등학교', '운영'), school('B2', '중학교', '운영'), school('B3', '초등학교', '폐교')]), 'utf-8')
        self.assertEqual([row['source_key'] for row in self.run_convert()[1]], ['B1'])

    def test_stores_keep_operating_hypermarkets_in_wgs84(self):
        self.write('stores.csv', STORE_HEADER
                   + '1,A,영업/정상,정상영업,대형마트,대규모점포,마트,,서울특별시 영등포구 당산로 42,190729.50,446000.0\n'
                   + '1,B,폐업,폐업처리,대형마트,대규모점포,닫음,,서울특별시 중구,190729.50,446000.0\n'
                   + '1,C,영업/정상,정상영업,대형마트,준대규모점포,작음,,서울특별시 중구,190729.50,446000.0\n'
                   + '1,D,영업/정상,정상영업,백화점,대규모점포,백화점,,서울특별시 중구,190729.50,446000.0\n'
                   + '1,E,영업/정상,정상영업,대형마트,대규모점포,좌표없음,경기도 성남시,,  ,  \n')
        _, rows, _ = self.run_convert()
        self.assertEqual([(row['source_key'], row['region']) for row in rows], [('1-A', '서울'), ('1-E', '경기')])
        self.assertEqual((rows[1]['latitude'], rows[1]['longitude']), ('', ''))

    def test_epsg_5174_matches_known_stores(self):
        # 서울시 대규모점포 인허가 정보(OA-16096)의 투영좌표와 상가정보(15083033)의 같은 도로명주소 좌표입니다.
        for x, y, expected in ((190729.506453391, 446227.07504062, (37.5182343870509, 126.895887004925)),
                               (211025.924972294, 448495.189151526, (37.5387297644287, 127.125153073699))):
            self.assertLess(meters(convert.epsg5174_to_wgs84(x, y), expected), 50)


if __name__ == '__main__':
    unittest.main()
