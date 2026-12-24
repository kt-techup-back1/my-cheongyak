import { Link } from 'react-router';
import { PageHeading } from '../shared/ui/PageHeading';

/** 화면을 그리다 실패했을 때 보여줍니다. 오류 내용은 사용자에게 드러내지 않습니다. */
export function ErrorPage() {
  return (
    <>
      <PageHeading
        title="화면을 표시하지 못했습니다"
        description="새로고침해도 같은 문제가 생기면 잠시 뒤 다시 이용해 주세요. 저장하지 않은 입력은 사라질 수 있습니다."
      />
      <div className="links">
        <button type="button" onClick={() => window.location.reload()}>
          새로고침
        </button>
        <Link to="/">홈으로 이동</Link>
      </div>
    </>
  );
}
