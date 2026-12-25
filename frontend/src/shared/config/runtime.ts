/** 서버(FrontendController)가 index.html의 <html> 속성에 적어 준 실행 환경입니다. */
const settings = () => document.documentElement.dataset;

export const isInspectionEnabled = () => settings().inspection === 'on';
/** 비회원 답변과 자격 분석을 열지 않는 환경(demo·운영)에서는 개인 API를 부르지 않습니다. */
export const isDraftEnabled = () => settings().draft !== 'off';
/** 메일 확인·재설정을 열지 않은 환경에서는 메일을 요청하는 버튼·링크를 숨깁니다. 값이 없어도 숨깁니다. */
export const isEmailEnabled = () => settings().email === 'on';
/** 가입·로그인을 열지 않은 환경에서는 로그인·가입으로 가는 길과 회원 기능을 숨깁니다. 값이 없어도 숨깁니다. */
export const isSignInEnabled = () => settings().signIn === 'on';
/** 태아 수는 서버가 받는 환경에서만 별도 동의를 받고 묻습니다. 값이 없어도 묻지 않습니다. */
export const isUnbornEnabled = () => settings().unborn === 'on';
/** 비회원의 가족 정보는 서버가 받는 환경에서만 묻습니다. 값이 없어도 묻지 않습니다. */
export const isFamilyEnabled = () => settings().family === 'on';
export const naverMapClientId = () => settings().naverMapClientId ?? '';
