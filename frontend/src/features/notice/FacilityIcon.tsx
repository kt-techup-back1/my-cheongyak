import type { ReactNode } from 'react';

const shapes: Record<string, ReactNode> = {
  지하철역: (
    <>
      <rect x="5" y="3" width="14" height="15" rx="4" />
      <path d="M5 11h14M8 21l2-3m6 3-2-3M9 15h.01M15 15h.01" />
    </>
  ),
  버스정류장: (
    <>
      <rect x="4" y="3" width="16" height="16" rx="3" />
      <path d="M4 11h16M7 21v-2m10 2v-2M8 15h.01M16 15h.01" />
    </>
  ),
  편의점: <path d="M4 9h16v12H4zM3 9l2-6h14l2 6M9 21v-7h6v7" />,
  '마트·슈퍼마켓': <path d="M3 5h2l3 11h10l3-8H6M9 20h.01M17 20h.01" />,
  대형마트: <path d="M4 9h16v12H4zM3 9l2-5h14l2 5M8 13h3v3H8zm5 0h3v3h-3z" />,
  의료시설: <path d="M12 3v18M3 12h18" />,
  '어린이집·유치원': <path d="M3 20V9l9-6 9 6v11H3zm6 0v-6h6v6" />,
  초등학교: <path d="M3 9l9-5 9 5-9 5-9-5zm4 3v6l5 3 5-3v-6" />,
  헬스장: <path d="M6 8v8m12-8v8M3 10v4m18-4v4M6 12h12" />,
  공원: <path d="M12 3 5 13h4l-5 5h16l-5-5h4L12 3zm0 15v4" />,
};

export function FacilityIcon({ name }: { name: string }) {
  return (
    <svg
      viewBox="0 0 24 24"
      fill="none"
      stroke="currentColor"
      strokeWidth="1.85"
      strokeLinecap="round"
      strokeLinejoin="round"
      aria-hidden="true"
      focusable="false"
    >
      {shapes[name] ?? <circle cx="12" cy="12" r="5" />}
    </svg>
  );
}
