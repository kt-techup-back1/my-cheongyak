import type { FormEvent } from 'react';
import { Link } from 'react-router';

export function AnalysisLookup({ onLookup }: { onLookup: (noticeId: string) => void }) {
  const submit = (event: FormEvent<HTMLFormElement>) => {
    event.preventDefault();
    onLookup((event.currentTarget.elements.namedItem('id') as HTMLInputElement).value.trim());
  };
  return (
    <section className="form-panel">
      <form id="analysis-lookup" onSubmit={submit}>
        <label>
          공고 번호{' '}
          <input
            name="id"
            inputMode="numeric"
            pattern="\s*[0-9]+\s*"
            required
            placeholder="예: 1024"
          />
        </label>
        <div className="form-actions">
          <button className="button" type="submit">
            공고 불러오기
          </button>
          <Link to="/explore">공고 탐색에서 찾기</Link>
        </div>
      </form>
    </section>
  );
}
