import { NavigationType, type Location } from 'react-router';

interface KeepViewState {
  keepView: true;
}

/** 같은 화면의 선택만 주소에 남길 때 씁니다. 화면을 새로 열거나 초점을 옮기지 않습니다. */
export const keepView = {
  replace: true,
  preventScrollReset: true,
  state: { keepView: true } satisfies KeepViewState,
};

/** 뒤로 가기로 돌아온 방문 기록에도 state가 남아 있으므로, 주소를 바꾼 순간에만 인정합니다. */
export const isKeptView = (location: Location, type: NavigationType) =>
  type === NavigationType.Replace &&
  (location.state as Partial<KeepViewState> | null)?.keepView === true;
