package kr.co.mycheongyak.housing.persistence;

/**
 * {@code announcement.missing_fields} JSON 배열의 원소 하나입니다. 원천에서 받지 못한 필드 이름과 원인을 담습니다.
 * Entity가 아니라 JSON 열 안의 값이므로 record로 표현합니다.
 */
public record NoticeMissingField(String field, String cause) { }
