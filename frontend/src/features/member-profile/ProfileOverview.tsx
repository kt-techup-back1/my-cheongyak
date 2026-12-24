import { useQuery } from '@tanstack/react-query';
import { useId } from 'react';
import { Link } from 'react-router';
import { errorMessage } from '../../shared/api/errors';
import { draftQuery, preferencesQuery, profileQuery } from '../../shared/api/queries';
import { ErrorFeedback, LoadingRows } from '../../shared/ui/Feedback';
import type { ReturnState } from '../../shared/ui/Links';
import { describePreferences, describeProfile, type Row } from './describe';
import { depositAgainReason, needsDepositAgain } from './model';
import { profileSections, type ProfileSection } from './sections';

interface CardProps {
  title: string;
  section: string;
  rows: Row[];
  state: ReturnState | null;
}
function Card({ title, section, rows, state }: CardProps) {
  const id = useId();
  return (
    <section aria-labelledby={id}>
      <h2 id={id}>{title}</h2>
      {rows.length ? (
        <dl className="answer-list">
          {rows.map(([label, value]) => (
            <div key={label} className="answer-row">
              <dt>{label}</dt>
              <dd data-missing={value === undefined || undefined}>{value ?? '미입력'}</dd>
            </div>
          ))}
        </dl>
      ) : (
        <p>혼인 상태가 기혼이나 혼인 예정일 때 묻습니다.</p>
      )}
      <Link className="answer-edit" to={`/profile/edit/${section}`} state={state}>
        {title} 수정
      </Link>
    </section>
  );
}

function Failure({ error, retry }: { error: unknown; retry: () => void }) {
  return (
    <ErrorFeedback message={errorMessage(error, {}, '저장한 정보를 불러오지 못했습니다.')}>
      <button type="button" onClick={retry}>
        다시 조회
      </button>
    </ErrorFeedback>
  );
}

export function ProfileOverview({ returnTo }: { returnTo: string | undefined }) {
  const profile = useQuery(profileQuery());
  const preferences = useQuery(preferencesQuery());
  const draft = useQuery(draftQuery());
  const state = returnTo ? { returnTo } : null;

  if (profile.isFetching || preferences.isFetching) return <LoadingRows />;
  const answers = profile.data && describeProfile(profile.data);
  return (
    <>
      {draft.data && (
        <div className="note">
          <p>로그인하기 전에 이 브라우저에 저장한 답변이 있습니다.</p>
          <Link to="/profile/import" state={state}>
            저장한 답변 가져오기
          </Link>
        </div>
      )}
      {needsDepositAgain(profile.data?.subscriptionAccount) && (
        <p className="note">{depositAgainReason}</p>
      )}
      {answers ? (
        <div className="detail-grid">
          {(Object.entries(profileSections) as [ProfileSection, string][]).map(
            ([section, title]) => (
              <Card
                key={section}
                title={title}
                section={section}
                rows={answers[section]}
                state={state}
              />
            ),
          )}
          {preferences.data && (
            <Card
              title="선호"
              section="preferences"
              rows={describePreferences(preferences.data)}
              state={state}
            />
          )}
        </div>
      ) : (
        <Failure error={profile.error} retry={() => void profile.refetch()} />
      )}
      {preferences.error && (
        <Failure error={preferences.error} retry={() => void preferences.refetch()} />
      )}
    </>
  );
}
