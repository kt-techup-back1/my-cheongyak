import { Link } from 'react-router';
import { ExternalLink } from '../shared/ui/Links';
import { PageHeading } from '../shared/ui/PageHeading';

const offices = [
  ['청약홈', 'https://www.applyhome.co.kr/', '한국부동산원이 운영하는 청약 접수 사이트'],
  ['LH 청약플러스', 'https://apply.lh.or.kr/', 'LH가 공급하는 주택'],
  ['SH 인터넷청약시스템', 'https://www.i-sh.co.kr/app/index.do', 'SH가 공급하는 주택'],
  ['GH 주택청약센터', 'https://apply.gh.or.kr/', 'GH가 공급하는 주택'],
] as const;

/** LH의 일반공급 당첨자 제출서류입니다. 공고마다 달라 예시로만 보여줍니다. */
const LH_DOCUMENTS = 'https://apply.lh.or.kr/lhapply/cm/cntnts/cntntsView.do?mi=1226&cntntsId=1113';
const documents = [
  '본인 신분증',
  '주민등록표등본',
  '주민등록표초본',
  '가족관계증명서(상세)',
  '출입국에 관한 사실증명',
  '개인정보 수집·이용 동의서',
];

/** 뜻은 청약 규칙 문서의 용어 표를 따릅니다. */
const terms = [
  ['신청 자격', '이 공고에 청약을 넣을 수 있는지를 말합니다.'],
  ['순위', '신청한 사람 중 어느 묶음에서 먼저 뽑히는지를 말합니다.'],
  ['지역 우선공급', '같은 순위 안에서 특정 지역에 오래 산 사람을 먼저 뽑는 순서입니다.'],
  ['해당지역·기타지역', '먼저 뽑히는 지역과, 신청할 수 있지만 그다음 순서인 지역입니다.'],
  ['가점', '무주택 기간, 부양가족, 통장 가입 기간을 점수로 더한 값입니다.'],
  ['공고 기준일', '나이와 거주 기간을 계산하는 날짜입니다. 보통 입주자모집공고일입니다.'],
] as const;

export function GuidePage() {
  return (
    <>
      <PageHeading
        title="청약 신청 안내"
        description="공식 모집공고를 기준으로 신청 절차와 필요 서류를 확인하세요."
      />
      <p className="note">
        마이청약에서는 실제 청약을 신청할 수 없습니다. 공고에 적힌 공식 접수처에서 신청해 주세요.
      </p>
      <div className="guide">
        <section aria-labelledby="guide-steps">
          <h2 id="guide-steps">신청 순서</h2>
          <ol>
            <li>모집공고에서 신청 자격, 공급 유형과 일정을 확인합니다.</li>
            <li>공고에 안내된 공식 접수처에서 해당 기간에 신청합니다.</li>
            <li>당첨자 발표와 서류 제출, 계약 일정을 확인합니다.</li>
          </ol>
          <p>
            공고별 일정과 공식 공고문은 <Link to="/explore">공고 탐색</Link>에서 공고를 열어
            확인하세요.
          </p>
        </section>
        <section aria-labelledby="guide-offices">
          <h2 id="guide-offices">공식 접수처</h2>
          <p>같은 기관의 주택도 접수처가 다를 수 있습니다. 공고문에서 먼저 확인하세요.</p>
          <ul>
            {offices.map(([name, url, description]) => (
              <li key={name}>
                <ExternalLink url={url}>{name} ↗</ExternalLink>
                <span>{description}</span>
              </li>
            ))}
          </ul>
        </section>
        <section aria-labelledby="guide-documents">
          <h2 id="guide-documents">서류 준비</h2>
          <p>
            필요한 서류와 발급 기준일은 공고와 공급 유형마다 다릅니다. 공고문에 적힌 서류가
            기준입니다.
          </p>
          <p>예를 들어 LH는 일반공급 당첨자에게 다음 서류를 안내합니다.</p>
          <ul>
            {documents.map((name) => (
              <li key={name}>{name}</li>
            ))}
          </ul>
          <p>
            배우자나 세대원 서류처럼 해당하는 사람만 내는 서류도 있습니다.{' '}
            <ExternalLink url={LH_DOCUMENTS}>당첨자 제출서류 원문 ↗</ExternalLink>
          </p>
        </section>
        <section aria-labelledby="guide-terms">
          <h2 id="guide-terms">자주 나오는 말</h2>
          <dl>
            {terms.map(([term, meaning]) => (
              <div key={term}>
                <dt>{term}</dt>
                <dd>{meaning}</dd>
              </div>
            ))}
          </dl>
        </section>
      </div>
    </>
  );
}
