/**
 * The ONE place for project names. New project from this template: change these three values
 * (and the checklist in README.md). For this project they must produce exactly the old names.
 */
export const APP = {
  /** Resource names: `${APP.name}-${stage}` (table, user pool, Lambdas, API, Cognito domain, SSM path) */
  name: 'usermanagement',
  /** CloudFormation stack + pipeline names: `${APP.stackPrefix}-${stage}`, `${APP.stackPrefix}-Pipeline` */
  stackPrefix: 'UserManagement',
  /** Value of the `Project` tag */
  tag: 'user-management',
} as const;
