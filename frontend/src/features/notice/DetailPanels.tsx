import type { ReactNode } from 'react';

interface Props {
  facilities: ReactNode;
  schedule: ReactNode;
  children: ReactNode;
}

export function DetailPanels({ facilities, schedule, children }: Props) {
  return (
    <div className="notice-detail">
      {facilities}
      <div className="detail-grid variant-detail">
        <div className="variant-stack">{schedule}</div>
        <div className="variant-stack">{children}</div>
      </div>
    </div>
  );
}
