import type { UseQueryOptions } from '@tanstack/react-query';
import { request } from '../../shared/api/client';
import { ApiError, isMissingDraft } from '../../shared/api/errors';
import { guestProfileQuery, profileQuery } from '../../shared/api/queries';
import type { GuestAnswers, Profile } from '../../shared/api/types';
import { isFamilyEnabled } from '../../shared/config/runtime';
import {
  guestRequest,
  guestUnbornRetention,
  toProfile,
  type ConfirmedOn,
} from '../../shared/domain/guest-answers';
import { toRequest } from './model';
import { profileSections, type ProfileSection } from './sections';

/** 같은 입력 화면이 답변을 어디에서 읽고 어디에 저장하는지 정합니다. */
export interface ProfileSource {
  kind: 'member' | 'guest';
  /** 항목 목록을 보여 주는 화면입니다. */
  home: '/profile' | '/profile/details';
  sections: () => ProfileSection[];
  query: () => UseQueryOptions<Profile, Error, Profile, string[]>;
  /** confirmed는 이번에 오늘 기준으로 확인한 묶음입니다. */
  save: (base: Profile, next: Profile, confirmed?: ConfirmedOn) => Promise<Profile>;
  unbornRetention: string;
  familyRetention: string;
  /** 혼인 상태를 바꿔 배우자 정보를 지울 때, 함께 가진 주택을 어떻게 하는지입니다. */
  jointHomes: string;
}

const allSections = Object.keys(profileSections) as ProfileSection[];

export const memberSource: ProfileSource = {
  kind: 'member',
  home: '/profile',
  sections: () => allSections,
  query: profileQuery,
  save: (base, next) => request('replaceProfile', { body: toRequest(base, next) }),
  unbornRetention: '직접 지우거나 탈퇴할 때까지 계정에 보관합니다.',
  familyRetention: '지우거나 계정을 삭제할 때까지 보관합니다.',
  jointHomes: '함께 가진 주택은 소유 관계를 다시 확인할 때까지 보관합니다.',
};

/** 회원 요청에서 회원 저장에만 쓰는 값을 뺍니다. 새 가족은 주택 소유자로 고를 수 있게 키를 붙입니다. */
export function toGuestAnswers(base: Profile, next: Profile, confirmed?: ConfirmedOn) {
  const answers = toRequest(base, {
    ...next,
    ...(next.household && {
      household: next.household.map((member) => ({
        ...member,
        memberKey: member.memberKey ?? crypto.randomUUID(),
      })),
    }),
  });
  delete answers.revision;
  delete answers.clientSchemaVersion;
  delete answers.spouseResetConfirmed;
  return guestRequest(base, answers, confirmed);
}

const isEmpty = (answers: GuestAnswers) => Object.keys(answers).length === 0;

async function saveDraft(base: Profile, body: GuestAnswers) {
  if (!isEmpty(base)) return request('replace', { body });
  try {
    return await request('save', { body });
  } catch (error) {
    // 태아 수만 답했다가 철회하면 빈 답변이 남습니다. 답이 든 답변은 덮어쓰지 않고 다시 불러오게 합니다.
    const exists = error instanceof ApiError && error.code === 'GUEST_DRAFT_EXISTS';
    if (!exists || !isEmpty(toProfile((await request('draft')).answers))) throw error;
    return request('replace', { body });
  }
}

export const guestSource: ProfileSource = {
  kind: 'guest',
  home: '/profile/details',
  // 가구·배우자·주택 조건은 가족 답변이 있어야 판단하므로, 받지 않는 환경에서는 묻지 않습니다.
  sections: () => (isFamilyEnabled() ? allSections : ['basic', 'income']),
  query: guestProfileQuery,
  save: async (base, next, confirmed) =>
    toProfile((await saveDraft(base, toGuestAnswers(base, next, confirmed))).answers),
  unbornRetention: guestUnbornRetention,
  familyRetention:
    '이 브라우저의 임시 답변으로 처음 저장한 때부터 7일 동안 보관하고, 계정으로 옮기면 지우거나 계정을 삭제할 때까지 보관합니다.',
  jointHomes: '함께 가진 주택은 목록에 남으니 주택 정보에서 소유자를 고쳐 주세요.',
};

/** 다른 창에서 먼저 바뀌었거나 저장 기간이 지나, 다시 불러와야 이어 갈 수 있는 실패입니다. */
export const needsReload = (error: unknown) =>
  isMissingDraft(error) ||
  (error instanceof ApiError &&
    ['STATE_CONFLICT', 'GUEST_DRAFT_EXISTS'].includes(error.code ?? ''));
