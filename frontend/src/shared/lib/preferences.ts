/** 브라우저 저장소는 화면 설정에만 씁니다. 토큰·개인정보는 저장하지 않습니다. */
type PreferenceKey = 'mycheongyak-area-unit' | 'mycheongyak-signed-in';

export function readPreference(key: PreferenceKey): string | null {
  try {
    return localStorage.getItem(key);
  } catch {
    return null; // 저장소 제한 환경
  }
}

export function writePreference(key: PreferenceKey, value: string) {
  try {
    localStorage.setItem(key, value);
  } catch {
    /* 저장소 제한 환경 */
  }
}

export function removePreference(key: PreferenceKey) {
  try {
    localStorage.removeItem(key);
  } catch {
    /* 저장소 제한 환경 */
  }
}
