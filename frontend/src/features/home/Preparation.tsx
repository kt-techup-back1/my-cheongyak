import { useQuery } from '@tanstack/react-query';
import { useEffect } from 'react';
import { Link } from 'react-router';
import { statusOf } from '../../shared/api/errors';
import { draftQuery } from '../../shared/api/queries';
import type { GuestDraft } from '../../shared/api/types';
import { useAuth } from '../../shared/auth/AuthProvider';
import { isDraftEnabled } from '../../shared/config/runtime';
import { inspection } from '../../shared/inspection/port';
import { ProfileLink } from '../../shared/ui/Links';

function isUsable(draft: GuestDraft | undefined) {
  return Boolean(draft?.answers) && Date.parse(draft?.expiresAt ?? '') > Date.now();
}

/** 회원은 계정의 청약 정보로, 비회원은 이 브라우저에 저장한 답변으로 안내합니다. 조회에 실패해도 입력은 막지 않습니다. */
export function Preparation() {
  const enabled = isDraftEnabled();
  const guest = useAuth().status === 'signedOut';
  const { data: draft, error } = useQuery({ ...draftQuery(), enabled: enabled && guest });
  const saved = guest && isUsable(draft);

  useEffect(() => {
    if (saved) {
      inspection.result('draft', '저장한 답변을 확인해 홈에 이어보기 버튼을 표시했습니다.');
    } else if (error) {
      inspection.result(
        'draft',
        statusOf(error) === 404
          ? '저장한 답변이 없어 청약 정보 입력 버튼을 표시했습니다.'
          : '저장 여부를 확인하지 못해 청약 정보 입력 버튼을 표시했습니다.',
      );
    }
  }, [saved, error]);

  const description = !enabled
    ? '처음이라면 공식 접수처와 준비할 정보를 확인해 보세요.'
    : !guest
      ? '계정에 저장한 청약 정보를 확인하고 고칠 수 있어요.'
      : saved
        ? '이 브라우저에 저장한 청약 정보를 이어서 확인할 수 있어요.'
        : '거주지와 청약통장 정보를 미리 입력해 둘 수 있어요.';
  return (
    <section className="home-preparation" aria-labelledby="home-preparation-title">
      <h2 id="home-preparation-title">내 청약 준비</h2>
      <p id="home-preparation-description">{description}</p>
      {enabled ? (
        <ProfileLink className="button" id="home-preparation-link" restore={saved}>
          {!guest ? '내 청약 정보 보기' : saved ? '저장한 답변 이어보기' : '청약 정보 입력하기'}
        </ProfileLink>
      ) : (
        <Link className="button" id="home-preparation-link" to="/guide">
          청약 신청 안내
        </Link>
      )}
    </section>
  );
}
