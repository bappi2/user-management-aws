
import { Stage, StageConfig } from './types';
import { APP } from './app';

const ACCOUNT = process.env.USER_MGMT_ACCOUNT;
if (!ACCOUNT || !/^\d{12}$/.test(ACCOUNT)) {
  throw new Error(`USER_MGMT_ACCOUNT must be a 12-digit AWS account id, got: "${ACCOUNT}"`);
}
const REGION = 'us-west-2';

export const STAGES: Record<Stage, StageConfig> = {
  beta: {
    stage: 'beta',
    env: { account: ACCOUNT, region: REGION },
    retainData: false,
    pointInTimeRecovery: false,
    lambda: { memorySize: 1024, timeoutSeconds: 10 },
    api: { throttleRateLimit: 10, throttleBurstLimit: 20 },
    // beta:
    web: { allowedOrigins: ['http://localhost:5173'] },
    auth: {
      domainPrefix: `${APP.name}-beta`,     // prod: 'usermanagement-prod'
      googleClientId: '431777174815-03qcn92i28dtl0m2g9lp194gtkkfdq67.apps.googleusercontent.com',
      googleClientSecretParameter: `/${APP.name}/google-client-secret`,
    },
    ai: {
      model: 'us.amazon.nova-2-lite-v1:0',   // model comparison Dec 18 (24/24, cheapest correct); retest Haiku 5.5 when its quota is approved
      maxToolRounds: 5,
      timeBudgetSeconds: 20,
      maxTokens: 1024,
      maxToolOutputBytes: 8192,
      timeoutSeconds: 60,
      guardrail: true,    // 6.2f: measure cost + false positives here first
    },
        monitoring: { alarms: false, dailyTokenAlarm: 1_000_000 },   // 6.4b: on briefly only to test the alarm emails
  },
  prod: {
    stage: 'prod',
    env: { account: ACCOUNT, region: REGION },
    retainData: false,          // flip to true once real users exist
    pointInTimeRecovery: false,
    lambda: { memorySize: 1024, timeoutSeconds: 10 },
    api: { throttleRateLimit: 10, throttleBurstLimit: 20 },
    // prod:
    web: { allowedOrigins: [] },   // CloudFront URL added in 2.5
    auth: {
      domainPrefix: `${APP.name}-prod`,
      googleClientId: '431777174815-03qcn92i28dtl0m2g9lp194gtkkfdq67.apps.googleusercontent.com',
      googleClientSecretParameter: `/${APP.name}/google-client-secret`,
    },
    ai: {
      model: 'us.amazon.nova-2-lite-v1:0',   // model comparison Dec 18 (24/24, cheapest correct); retest Haiku 5.5 when its quota is approved
      maxToolRounds: 5,
      timeBudgetSeconds: 20,
      maxTokens: 1024,
      maxToolOutputBytes: 8192,
      timeoutSeconds: 60,
      guardrail: false,   // 6.2f: on before real users (6.7), level from the beta measurement
    },
    // 6.4b: turn on with the first paying users. 1M tokens/day ≈ 385 questions ≈ $0.35/day on Nova 2 Lite
    monitoring: { alarms: false, dailyTokenAlarm: 1_000_000 },
  },

};
