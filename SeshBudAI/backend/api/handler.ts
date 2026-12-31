// Vercel serverless entry point. All routes are rewritten here (vercel.json);
// Fastify handles routing exactly as in the long-running server.
import { app, drainBackgroundTasks } from '../src/app.js';

export default async function handler(req: any, res: any) {
  await app.ready();
  await new Promise<void>(resolve => {
    res.on('finish', resolve);
    res.on('close', resolve);
    app.server.emit('request', req, res);
  });
  // The response is already sent (streamed `done` included). Keep the
  // invocation alive until background work such as auto-memory extraction
  // settles, instead of letting the platform freeze it mid-flight.
  // Extraction has its own 8s provider timeout and logs its failures.
  await drainBackgroundTasks();
}
