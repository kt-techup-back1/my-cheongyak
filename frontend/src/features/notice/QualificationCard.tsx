import { Link } from 'react-router';
import { isDraftEnabled } from '../../shared/config/runtime';

/** noticeId가 없으면 분석할 수 없는 가상 공고입니다. */
export function QualificationCard({
  noticeId,
  hasSupplies = true,
  hasOfficialUrl = true,
}: {
  noticeId?: string;
  hasSupplies?: boolean;
  hasOfficialUrl?: boolean;
}) {
  const [message, to, label] = noticeId
    ? ['저장한 답변과 이 공고의 조건을 비교합니다.', `/analysis/${noticeId}`, '자격 분석 화면 열기']
    : [
        '가상 공고는 분석 대상이 아닙니다. 실제 공고 번호로 분석할 수 있습니다.',
        '/analysis',
        '자격 분석하러 가기',
      ];
  const officialNote = hasOfficialUrl ? ' 공식 공고문에서 신청 조건을 확인하세요.' : '';
  return (
    <section className="neighborhood-qualification">
      <h3>내 청약 자격 분석</h3>
      {isDraftEnabled() ? (
        noticeId && !hasSupplies ? (
          <p>{`확인된 공급 유형이 없어 자격 분석을 할 수 없습니다.${officialNote}`}</p>
        ) : (
          <>
            <p>{message}</p>
            <Link className="button" to={to}>
              {label}
            </Link>
          </>
        )
      ) : (
        <p>{`이 환경에서는 자격 분석을 제공하지 않습니다.${officialNote}`}</p>
      )}
    </section>
  );
}
