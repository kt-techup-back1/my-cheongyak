import { useQuery } from '@tanstack/react-query';
import { useId, useState, type FormEvent } from 'react';
import { request } from '../../shared/api/client';
import { errorMessage } from '../../shared/api/errors';
import { preferencesQuery } from '../../shared/api/queries';
import type { Preferences } from '../../shared/api/types';
import { facilityNames } from '../../shared/domain/labels';
import { useAction } from '../../shared/lib/use-action';
import { ErrorFeedback, LoadingRows } from '../../shared/ui/Feedback';
import { housingTypeNames, preferredRegionNames } from './names';

interface MultiChoiceProps<K extends string> {
  label: string;
  options: Partial<Record<K, string>>;
  value: K[];
  onChange: (next: K[]) => void;
}
function MultiChoice<K extends string>({ label, options, value, onChange }: MultiChoiceProps<K>) {
  const id = useId();
  return (
    <div className="choice-field" role="group" aria-labelledby={id}>
      <p id={id}>{label}</p>
      <div className="choice-options">
        {(Object.entries(options) as [K, string][]).map(([code, name]) => (
          <label key={code}>
            <input
              type="checkbox"
              checked={value.includes(code)}
              onChange={({ target }) =>
                onChange(target.checked ? [...value, code] : value.filter((old) => old !== code))
              }
            />
            {name}
          </label>
        ))}
      </div>
    </div>
  );
}

function Editor({ base, onSaved }: { base: Preferences; onSaved: () => void }) {
  const [draft, setDraft] = useState(base);
  const { busy, error, run } = useAction((reason) => errorMessage(reason));
  function submit(event: FormEvent) {
    event.preventDefault();
    void run(async () => {
      await request('replacePreferences', { body: draft });
      onSaved();
    });
  }
  return (
    <form aria-busy={busy || undefined} onSubmit={submit}>
      <MultiChoice
        label="희망 지역"
        options={preferredRegionNames}
        value={draft.preferredRegions}
        onChange={(preferredRegions) => setDraft({ ...draft, preferredRegions })}
      />
      <MultiChoice
        label="관심 있는 주택 유형"
        options={housingTypeNames}
        value={draft.preferredHousingTypes ?? []}
        onChange={(preferredHousingTypes) => setDraft({ ...draft, preferredHousingTypes })}
      />
      <MultiChoice
        label="가까이 있으면 좋은 생활시설"
        options={facilityNames}
        value={draft.facilityCategories}
        onChange={(facilityCategories) => setDraft({ ...draft, facilityCategories })}
      />
      <p>선호는 공고를 고르는 데만 쓰고 청약 자격 판단에는 쓰지 않습니다.</p>
      {error && <ErrorFeedback message={error} />}
      <div className="form-actions">
        <button className="button" type="submit" disabled={busy}>
          저장
        </button>
      </div>
    </form>
  );
}

export function PreferencesForm({ onSaved }: { onSaved: () => void }) {
  const { data, error, isFetching, refetch } = useQuery(preferencesQuery());
  if (isFetching) return <LoadingRows />;
  if (!data) {
    return (
      <ErrorFeedback message={errorMessage(error, {}, '선호를 불러오지 못했습니다.')}>
        <button type="button" onClick={() => void refetch()}>
          다시 조회
        </button>
      </ErrorFeedback>
    );
  }
  return <Editor base={data} onSaved={onSaved} />;
}
