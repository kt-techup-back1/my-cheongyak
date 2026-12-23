import { useParams } from 'react-router';
import { ExampleDetail } from '../features/notice/ExampleDetail';
import { useInspectionContext } from '../shared/inspection/port';
import { examples, type ExampleNotice } from '../shared/samples/examples';
import { BackLink } from '../shared/ui/Links';
import { MissingPage } from './MissingPage';

function ExampleContent({ notice }: { notice: ExampleNotice }) {
  useInspectionContext(['eligibility', 'finance', 'map']);
  return (
    <>
      <BackLink to="/explore">공고 탐색</BackLink>
      <ExampleDetail notice={notice} />
    </>
  );
}

export function ExamplePage() {
  const { exampleId } = useParams();
  const notice = examples.find(({ id }) => String(id) === exampleId);
  return notice ? <ExampleContent notice={notice} /> : <MissingPage />;
}
