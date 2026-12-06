// implements: RGW-WEB-02
import { provideHttpClient, withFetch, withInterceptors } from '@angular/common/http';
import { type ApplicationConfig, provideBrowserGlobalErrorListeners } from '@angular/core';
import { provideRouter } from '@angular/router';
import { routes } from './app.routes';
import { authInterceptor } from './core/auth/auth.interceptor';
import { FirebaseIdentityClient } from './core/auth/firebase-identity-client';
import { IDENTITY_CLIENT } from './core/auth/identity-client';
import { APP_CONFIG, type AppConfig } from './core/config/app-config';

export function appConfig(config: AppConfig): ApplicationConfig {
  return {
    providers: [
      provideBrowserGlobalErrorListeners(),
      provideRouter(routes),
      provideHttpClient(withFetch(), withInterceptors([authInterceptor])),
      { provide: APP_CONFIG, useValue: config },
      { provide: IDENTITY_CLIENT, useFactory: () => new FirebaseIdentityClient(config) },
    ],
  };
}
