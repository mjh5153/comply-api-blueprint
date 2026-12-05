// implements: RGW-WEB-01
/** @type {import('@hey-api/openapi-ts').UserConfig} */
export default {
  input: '../platform/comply-api/src/main/resources/openapi/admin-catalog.yaml',
  output: 'src/app/core/api/generated',
  plugins: ['@hey-api/typescript'],
};
