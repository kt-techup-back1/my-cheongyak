from datetime import date
from unittest import TestCase

from scripts.poc import coordinates, distance, match_models, select_notices, same_notice


class PocTest(TestCase):
    def test_filter_keeps_inclusive_deadline_and_converts_price(self):
        notice = dict(region="서울", kind="민영", start="2025-01-01", end="2025-01-05")
        notice["models"] = [{"price_manwon": "30,000"}]
        self.assertEqual(select_notices([notice], "서울", "민영", 300000000, date(2025, 1, 5)), [notice])
        self.assertEqual(select_notices([notice], "서울", "민영", 299999999, date(2025, 1, 5)), [])

    def test_join_requires_both_notice_identifiers(self):
        a = {"house_id": "001", "notice_id": "02"}
        model = {**a, "model_id": "1"}
        self.assertEqual(match_models([a], [model, {**model, "notice_id": "10"}])[0]["models"], [model])

    def test_coordinate_validation_and_distance(self):
        self.assertIsNone(coordinates("127", "37"))
        a = coordinates("37", "127")
        self.assertAlmostEqual(distance(a, coordinates("37.01", "127")), 1112, delta=3)

    def test_pan_identifier_requires_matching_official_host(self):
        url = "https://apply.lh.or.kr/foo?PAN_ID=001"
        self.assertTrue(same_notice(url, "https://apply.lh.or.kr/bar?x=2&PAN_ID=001"))
        self.assertTrue(same_notice(url, "https://apply.lh.or.kr/bar?panId=001"))
        self.assertFalse(same_notice(url, "https://example.com/?PAN_ID=001"))
