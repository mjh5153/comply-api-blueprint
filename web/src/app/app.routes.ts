// implements: RGW-WEB-02, RGW-UX-01
import type { Routes } from '@angular/router';
import { SignInPage } from './core/auth/sign-in-page';
import { signedInGuard } from './core/auth/signed-in.guard';
import { LandingPage } from './features/landing/landing-page';

/** "/" is the public landing page; every workbench page needs a session, and feature pages load on first visit. */
export const routes: Routes = [
  { path: '', pathMatch: 'full', component: LandingPage, title: 'Comply · Rule governance for compliance teams' },
  { path: 'sign-in', component: SignInPage, title: 'Sign in · Comply' },
  {
    path: '',
    canActivate: [signedInGuard],
    children: [
      {
        path: 'drafts',
        title: 'Drafts · Comply',
        loadComponent: () => import('./features/drafts/drafts-page').then((m) => m.DraftsPage),
      },
      {
        path: 'drafts/:draftId',
        title: 'Draft · Comply',
        loadComponent: () => import('./features/drafts/draft-page').then((m) => m.DraftPage),
      },
      {
        path: 'drafts/:draftId/proposals',
        title: 'Proposals · Comply',
        loadComponent: () => import('./features/proposals/queue-page').then((m) => m.QueuePage),
      },
      {
        path: 'drafts/:draftId/proposals/:proposalId',
        title: 'Review proposal · Comply',
        loadComponent: () => import('./features/proposals/workbench-page').then((m) => m.WorkbenchPage),
      },
    ],
  },
  { path: '**', redirectTo: '' },
];
