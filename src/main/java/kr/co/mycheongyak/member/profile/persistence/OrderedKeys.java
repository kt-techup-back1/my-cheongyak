package kr.co.mycheongyak.member.profile.persistence;

import java.util.HashSet;
import java.util.List;

/** 재정렬 요청의 안정 키 목록이 비어 있지 않고 서로 다른지 확인합니다. 소속·누락 검사는 각 Repository가 합니다. */
final class OrderedKeys {
    private OrderedKeys() {
    }

    static String[] requireDistinct(List<String> keys) {
        if (keys == null || keys.isEmpty() || keys.stream().anyMatch(key -> key == null || key.isBlank())
                || new HashSet<>(keys).size() != keys.size()) {
            throw new IllegalArgumentException("재정렬 키 목록은 비어 있지 않고 서로 달라야 합니다.");
        }
        return keys.toArray(String[]::new);
    }
}
