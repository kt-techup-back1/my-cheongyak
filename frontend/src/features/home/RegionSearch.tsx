import { useRef, type FormEvent } from 'react';

interface Props {
  initialQuery: string;
  onSearch: (query: string) => void;
}

export function RegionSearch({ initialQuery, onSearch }: Props) {
  const input = useRef<HTMLInputElement>(null);
  const submit = (event: FormEvent) => {
    event.preventDefault();
    const query = input.current?.value.trim();
    if (query) onSearch(query);
    else input.current?.focus();
  };
  return (
    <section className="home-search-panel" aria-labelledby="home-title">
      <h1 id="home-title">내 집을 향한 첫 청약</h1>
      <p>관심 지역의 모집공고와 접수 정보를 찾아보세요.</p>
      <form id="home-search" role="search" onSubmit={submit}>
        <label htmlFor="home-region-query">지역 검색</label>
        <div className="home-search-fields">
          <input
            ref={input}
            type="search"
            id="home-region-query"
            name="query"
            defaultValue={initialQuery}
            placeholder="예: 서울, 창동"
            required
          />
          <button className="button" type="submit">
            공고 검색
          </button>
        </div>
      </form>
    </section>
  );
}
