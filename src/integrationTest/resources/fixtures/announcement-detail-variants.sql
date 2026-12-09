-- Synthetic edge cases. These rows do not describe the real Munrae announcement.
INSERT INTO announcement (id, source, house_manage_no, notice_no, title, region, notice_date,
    official_url, source_status, revision, notice_fingerprint, updated_at, last_seen_at,
    cancellation_evidence, missing_fields)
VALUES
    (1025, 'FIXTURE', 'case-cancelled', 'case-01', '공고 상세 분기 검증', 'SEOUL', '2026-11-15',
        'javascript:invalid', 'CANCELED_CONFIRMED', 3, 'fixture:cancelled',
        '2026-12-08T00:00:00+09:00', '2026-12-07T00:00:00+09:00',
        '{"key":{"houseManageNo":"case-cancelled","noticeNo":"case-01"},
          "officialUrl":"https://example.org/fixtures/cancellation",
          "publishedOn":"2026-12-07","verifiedAt":"2026-12-07T15:00:00Z","entireNotice":true}',
        '[{"field":"noticeAddress","cause":"SOURCE_EMPTY"}]'),
    (1026, 'FIXTURE', 'case-active', 'case-02', '공급 일부 취소 검증', 'SEOUL', '2026-11-15',
        'https://example.org/fixtures/active', 'ACTIVE', 1, 'fixture:active',
        '2026-12-08T00:00:00+09:00', '2026-12-08T00:00:00+09:00',
        '{"key":{"houseManageNo":"case-active","noticeNo":"case-02"},
          "officialUrl":"https://example.org/fixtures/partial-cancellation",
          "publishedOn":"2026-12-07","verifiedAt":"2026-12-07T15:00:00Z","entireNotice":false}',
        '[]');

INSERT INTO announcement_supply (id, announcement_id, type)
VALUES (2059, 1025, 'GENERAL'), (2060, 1025, 'NEWBORN');

INSERT INTO housing_model (id, announcement_id, model_key, model_no, name, source_supply_counts)
VALUES (3109, 1025, '01', '01', '84A', '{}');

INSERT INTO housing_model_supply (announcement_id, housing_model_id, supply_id, status)
VALUES (1025, 3109, 2059, 'SOURCE_EMPTY'), (1025, 3109, 2060, 'UNVERIFIED_MAPPING');

INSERT INTO announcement_schedule (id, announcement_id, event_key, type, supply_id, area, starts_on)
VALUES (4110, 1025, 'priority-1-local', 'PRIORITY_1_RECEIPT', 2059, 'LOCAL', '2026-11-24');

-- Synthetic announcement with two complexes and one unassigned model.
INSERT INTO announcement (id, source, house_manage_no, notice_no, title, region, source_status,
    revision, notice_fingerprint, updated_at, last_seen_at)
VALUES (1027, 'FIXTURE', 'case-multiple', 'case-03', 'Multiple complexes', 'SEOUL', 'ACTIVE',
    1, 'fixture:multiple', '2026-12-08T00:00:00+09:00', '2026-12-08T00:00:00+09:00');

INSERT INTO notice_complex (id, announcement_id, complex_key, association_status, name)
VALUES (1111, 1027, 'first', 'VERIFIED', 'First'), (1112, 1027, 'second', 'VERIFIED', 'Second');

INSERT INTO housing_model (id, announcement_id, notice_complex_id, model_key, model_no, name, source_supply_counts)
VALUES (3111, 1027, 1111, '01', '01', 'Model A', '{}'),
       (3112, 1027, 1112, '02', '02', 'Model B', '{}'),
       (3113, 1027, NULL, '03', '03', 'Model C', '{}');
