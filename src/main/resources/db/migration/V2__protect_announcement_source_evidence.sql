ALTER TABLE announcement
    ADD CONSTRAINT announcement_source_key_not_blank
        CHECK (source ~ '[^[:space:]]' AND house_manage_no ~ '[^[:space:]]' AND notice_no ~ '[^[:space:]]'),
    ADD CONSTRAINT announcement_confirmed_cancellation_evidence
        CHECK (
            source_status <> 'CANCELED_CONFIRMED' OR (
                jsonb_typeof(cancellation_evidence) = 'object'
                AND cancellation_evidence #> '{key,houseManageNo}' = to_jsonb(house_manage_no)
                AND cancellation_evidence #> '{key,noticeNo}' = to_jsonb(notice_no)
                AND cancellation_evidence -> 'entireNotice' = 'true'::jsonb
                AND jsonb_typeof(cancellation_evidence -> 'officialUrl') = 'string'
                AND cancellation_evidence ->> 'officialUrl' ~* '^https?://[^[:space:]]+$'
                AND jsonb_typeof(cancellation_evidence -> 'publishedOn') = 'string'
                AND cancellation_evidence ->> 'publishedOn' ~ '^[0-9]{4}-[0-9]{2}-[0-9]{2}$'
                AND jsonb_typeof(cancellation_evidence -> 'verifiedAt') = 'string'
                AND cancellation_evidence ->> 'verifiedAt' ~ '^[0-9]{4}-[0-9]{2}-[0-9]{2}T[^[:space:]]+$'
            ) IS TRUE
        );
