/** 서버 계약(openapi.yaml Credentials)과 같은 길이 기준입니다. 형식의 최종 판단은 서버가 합니다. */
const MAX_EMAIL = 254;
const MAX_PASSWORD = 128;

export const emailRules = {
  setValueAs: (value: string) => value.trim(),
  validate: (value: string) => {
    if (!value) return '이메일을 입력해 주세요.';
    if (value.length > MAX_EMAIL || !/^[^\s@]+@[^\s@]+\.[^\s@]+$/.test(value)) {
      return '이메일 형식을 확인해 주세요. 예: name@example.com';
    }
    return true;
  },
};

export const passwordRules = {
  validate: (value: string) => {
    if (!value) return '비밀번호를 입력해 주세요.';
    // 글자 수는 서버처럼 이모지 등도 한 글자로 셉니다.
    return [...value].length <= MAX_PASSWORD || `비밀번호는 ${MAX_PASSWORD}자까지 쓸 수 있습니다.`;
  },
};
