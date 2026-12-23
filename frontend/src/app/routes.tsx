import type { RouteObject } from 'react-router';
import { AccountPage, PasswordResetRequestPage, SignUpPage } from '../pages/AccountPage';
import { AnalysisPage } from '../pages/AnalysisPage';
import { CalendarPage } from '../pages/CalendarPage';
import { ExamplePage } from '../pages/ExamplePage';
import { ExplorePage } from '../pages/ExplorePage';
import { HomePage } from '../pages/HomePage';
import { DashboardPage, GuidePage } from '../pages/InfoPages';
import { MissingPage } from '../pages/MissingPage';
import { NoticePage } from '../pages/NoticePage';
import { ProfileEditRoute, ProfileImportRoute, ProfilePage } from '../pages/ProfilePage';
import { SavedPage } from '../pages/SavedPage';
import type { RouteHandle } from './Layout';

const analysis: RouteHandle = { mainClass: 'analysis-page' };
const profile: RouteHandle = { mainClass: 'variant-profile', needsDraft: true };

export const pageRoutes: RouteObject[] = [
  { index: true, element: <HomePage /> },
  { path: 'explore', element: <ExplorePage /> },
  { path: 'calendar', element: <CalendarPage /> },
  { path: 'notice/:noticeId', element: <NoticePage /> },
  { path: 'example/:exampleId', element: <ExamplePage /> },
  { path: 'profile', element: <ProfilePage />, handle: profile },
  { path: 'profile/restore', element: <ProfilePage restore />, handle: profile },
  { path: 'profile/edit/:section', element: <ProfileEditRoute />, handle: profile },
  { path: 'profile/import', element: <ProfileImportRoute />, handle: profile },
  { path: 'analysis/:noticeId?/:supplyId?/:modelId?', element: <AnalysisPage />, handle: analysis },
  { path: 'guide', element: <GuidePage /> },
  { path: 'dashboard', element: <DashboardPage /> },
  { path: 'account', element: <AccountPage /> },
  { path: 'account/password', element: <PasswordResetRequestPage /> },
  { path: 'signup', element: <SignUpPage /> },
  { path: 'saved', element: <SavedPage /> },
  { path: '*', element: <MissingPage /> },
];
