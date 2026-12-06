// implements: RGW-WEB-02, RGW-WEB-03
import { bootstrapApplication } from '@angular/platform-browser';
import { App } from './app/app';
import { appConfig } from './app/app.config';
import { loadAppConfig } from './app/core/config/app-config';

loadAppConfig()
  .then((config) => bootstrapApplication(App, appConfig(config)))
  .catch(() => {
    document.body.textContent = 'Comply could not start. Try again later.';
  });
