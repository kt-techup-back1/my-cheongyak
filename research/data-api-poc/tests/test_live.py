"""Unit fixtures exercise parsers locally and are never reported as API evidence."""
from unittest import TestCase
from xml.etree import ElementTree

from scripts.live import extract, walking_metrics


class LiveParserTest(TestCase):
    def test_myhome_single_item_retains_body_code_and_count(self):
        row = {"pblancId": "001", "houseSn": 2}
        fixture = {"response": {"header": {"resultCode": "00"}, "body": {"item": row, "totalCount": "3"}}}
        self.assertEqual(extract("myhome", fixture), ([row], "00", "3"))

    def test_public_gateway_xml_returns_auth_error_without_rows(self):
        fixture = ElementTree.fromstring("<OpenAPI_ServiceResponse><returnReasonCode>30</returnReasonCode></OpenAPI_ServiceResponse>")
        self.assertEqual(extract("myhome", fixture), ([], "30", None))

    def test_kakao_walking_route_is_a_single_object(self):
        fixture = {"status": "OK", "route": {"properties": {"totalDistance": 87, "totalTime": 99}}}
        self.assertEqual(walking_metrics("kakao", fixture), (87, 99))
        self.assertEqual(walking_metrics("kakao", {"status": "SAME_POINT"}), (None, None))
