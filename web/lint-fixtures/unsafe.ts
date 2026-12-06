// Not built or shipped: scripts/check-lint-rules.mjs lints this file and expects one error per marked line.
import { inject } from '@angular/core';
import { DomSanitizer } from '@angular/platform-browser';

export function sinks(element: HTMLElement, value: string): void {
  inject(DomSanitizer).bypassSecurityTrustHtml(value); // unsafe: bypassSecurityTrust*
  element.innerHTML = value; // unsafe: innerHTML
  element.insertAdjacentHTML('beforeend', value); // unsafe: insertAdjacentHTML
  document.write(value); // unsafe: document.write
  document.writeln(value); // unsafe: document.writeln
  element.setAttribute('innerHTML', value); // unsafe: innerHTML string literal
  Object.assign(element, { ['outerHTML']: value }); // unsafe: outerHTML string literal
}
