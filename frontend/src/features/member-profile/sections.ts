export const profileSections = {
  basic: '기본 정보',
  household: '가구',
  spouse: '배우자 정보',
  housing: '주택과 당첨 이력',
  income: '소득과 자산',
} as const;
export type ProfileSection = keyof typeof profileSections;
export const isProfileSection = (value: string | undefined): value is ProfileSection =>
  value !== undefined && Object.hasOwn(profileSections, value);
