// Long-running entry point (local dev, containers, VMs).
// Serverless deployments use api/handler.ts instead; both share src/app.ts.
import { app } from './app.js';

const port = Number(process.env.PORT ?? 8787);
await app.listen({ port, host: '0.0.0.0' });

for (const signal of ['SIGTERM', 'SIGINT'] as const) {
  process.on(signal, () => {
    void app.close().finally(() => process.exit(0));
  });
}
