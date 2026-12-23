import { Link } from 'react-router';
import { PageHeading } from '../shared/ui/PageHeading';

export function MissingPage() {
  return (
    <>
      <PageHeading
        title="페이지를 찾을 수 없습니다"
        description="공고 탐색에서 다시 시작해 주세요."
      />
      <Link to="/explore">공고 탐색으로 이동</Link>
    </>
  );
}
