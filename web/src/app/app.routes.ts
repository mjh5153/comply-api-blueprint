// implements: RGW-WEB-02
import type { Routes } from '@angular/router';
import { SignInPage } from './core/auth/sign-in-page';
import { signedInGuard } from './core/auth/signed-in.guard';
import { HomePage } from './features/home/home-page';

export const routes: Routes = [
  { path: 'sign-in', component: SignInPage, title: 'Sign in · Comply' },
  { path: '', component: HomePage, canActivate: [signedInGuard], title: 'Comply' },
  { path: '**', redirectTo: '' },
];
