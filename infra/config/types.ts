import { Environment } from 'aws-cdk-lib';

export type Stage = 'beta' | 'prod';

export interface StageConfig {
  readonly stage: Stage;
  readonly env: Required<Pick<Environment, 'account' | 'region'>>;
  readonly retainData: boolean;          // keep the table if the stack is deleted?
  readonly pointInTimeRecovery: boolean; // continuous backups (costs money)
  readonly lambda: {
    readonly memorySize: number;      // MB
    readonly timeoutSeconds: number;
  };
  readonly api: {
    readonly throttleRateLimit: number;   // steady requests/sec
    readonly throttleBurstLimit: number;  // short spikes
  };
    readonly web: {
    readonly allowedOrigins: string[];   // browser origins allowed to call the API (CORS)
  };
  readonly auth: {
    readonly domainPrefix: string;                 // https://<prefix>.auth.<region>.amazoncognito.com (globally unique per region)
    readonly googleClientId: string;               // public (appears in sign-in URLs)
    readonly googleClientSecretParameter: string;  // SSM parameter name holding the secret (created by hand, 4.2c3)
  };
  readonly ai: {                          // 6.2 assistant (all two-way doors: tune per stage)
    readonly model: string;               // Bedrock inference profile id; must start with 'us.' (data stays in US regions)
    readonly maxToolRounds: number;       // rounds in which the model may run tools
    readonly timeBudgetSeconds: number;   // no new tool round after this (API Gateway gives up at 29 s)
    readonly maxTokens: number;           // output cap per model call
    readonly maxToolOutputBytes: number;  // a bigger tool result becomes an error result
    readonly timeoutSeconds: number;      // chat Lambda timeout (> 29 s: a late answer still finishes cleanly)
    readonly guardrail: boolean;          // 6.2f: Bedrock guardrail on question + answer (~+35% per question; prod off until real users)
  };
  readonly monitoring: {                  // 6.4b
    readonly alarms: boolean;             // false = no SNS topic, metric filters or alarms at all (free tier is shared per account)
    readonly dailyTokenAlarm: number;     // alarm when the assistant uses more tokens than this in one day (input + output)
  };

}
