/** 서버(FrontendController)가 index.html의 <html> 속성에 적어 준 실행 환경입니다. */
const settings = () => document.documentElement.dataset;

export const isInspectionEnabled = () => settings().inspection === 'on';
/** 비회원 답변과 자격 분석을 열지 않는 환경(demo·운영)에서는 개인 API를 부르지 않습니다. */
export const isDraftEnabled = () => settings().draft !== 'off';
export const naverMapClientId = () => settings().naverMapClientId ?? '';
