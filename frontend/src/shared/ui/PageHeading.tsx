import type { ReactNode } from 'react';

interface Props {
  title: string;
  description: string;
  titleId?: string;
  descriptionId?: string;
  children?: ReactNode;
}

export function PageHeading({ title, description, titleId, descriptionId, children }: Props) {
  return (
    <div className="page-heading">
      <h1 id={titleId}>{title}</h1>
      <p id={descriptionId}>{description}</p>
      {children}
    </div>
  );
}
