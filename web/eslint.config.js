// implements: RGW-WEB-01
// @ts-check
const eslint = require('@eslint/js');
const { defineConfig } = require('eslint/config');
const tseslint = require('typescript-eslint');
const angular = require('angular-eslint');

// Untrusted text (crawled sources, AI output) must reach the page only through Angular's escaping interpolation.
const UNSAFE_HTML_MESSAGE = 'Render text with interpolation; raw HTML sinks are not allowed in comply-web.';

module.exports = defineConfig([
  {
    ignores: ['src/app/core/api/generated/**', 'dist/**', '.angular/**', 'playwright-report/**', 'test-results/**'],
  },
  {
    files: ['**/*.ts'],
    extends: [
      eslint.configs.recommended,
      tseslint.configs.recommended,
      tseslint.configs.stylistic,
      angular.configs.tsRecommended,
    ],
    processor: angular.processInlineTemplates,
    rules: {
      '@angular-eslint/directive-selector': ['error', { type: 'attribute', prefix: 'app', style: 'camelCase' }],
      '@angular-eslint/component-selector': ['error', { type: 'element', prefix: 'app', style: 'kebab-case' }],
      '@angular-eslint/prefer-on-push-component-change-detection': 'error',
      'no-console': 'error',
      'no-restricted-syntax': [
        'error',
        { selector: "Identifier[name=/^bypassSecurityTrust/]", message: UNSAFE_HTML_MESSAGE },
        { selector: "Identifier[name=/^(innerHTML|outerHTML)$/]", message: UNSAFE_HTML_MESSAGE },
        { selector: "Identifier[name='insertAdjacentHTML']", message: UNSAFE_HTML_MESSAGE },
        { selector: "MemberExpression[property.name='write'][object.name='document']", message: UNSAFE_HTML_MESSAGE },
        { selector: "Literal[value=/^(innerHTML|outerHTML)$/i]", message: UNSAFE_HTML_MESSAGE },
        { selector: "MemberExpression[object.name='document'][property.name='writeln']", message: UNSAFE_HTML_MESSAGE },
      ],
    },
  },
  {
    files: ['**/*.html'],
    extends: [angular.configs.templateRecommended, angular.configs.templateAccessibility],
    rules: {
      'no-restricted-syntax': [
        'error',
        { selector: "BoundAttribute[name=/^(innerHTML|outerHTML)$/i]", message: UNSAFE_HTML_MESSAGE },
      ],
    },
  },
]);
