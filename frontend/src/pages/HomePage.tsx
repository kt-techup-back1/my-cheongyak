import { useNavigate } from 'react-router';
import { useNoticeSearch } from '../features/explore/search';
import { Preparation } from '../features/home/Preparation';
import { RegionSearch } from '../features/home/RegionSearch';
import { WeekSchedule } from '../features/home/WeekSchedule';
import { useInspectionContext } from '../shared/inspection/port';

export function HomePage() {
  const navigate = useNavigate();
  const { search, resetFilters } = useNoticeSearch();
  useInspectionContext(['calendar', 'draft']);
  return (
    <div className="home-dashboard">
      <RegionSearch
        initialQuery={search.query}
        onSearch={(query) => {
          resetFilters({ query });
          void navigate('/explore');
        }}
      />
      <div className="home-overview">
        <WeekSchedule />
        <Preparation />
      </div>
    </div>
  );
}
