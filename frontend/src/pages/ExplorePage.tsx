import { NoticeExplorer } from '../features/explore/NoticeExplorer';
import { ProfileLink } from '../shared/ui/Links';

export function ExplorePage() {
  return (
    <>
      <div className="hero variant-intro">
        <div>
          <h1>청약 공고 탐색</h1>
          <p>관심 지역과 공급 유형으로 공고를 좁혀 보세요.</p>
        </div>
        <ProfileLink className="button">
          내 조건 입력 <span aria-hidden="true">↗</span>
        </ProfileLink>
      </div>
      <NoticeExplorer />
    </>
  );
}
