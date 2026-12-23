import type { GuestDraft } from '../shared/api/types';

/** 비회원 답변 저장과 회원 이관이 함께 쓰는 가상 임시 답변입니다. */
export const guestDraft: { current: GuestDraft | null } = { current: null };
