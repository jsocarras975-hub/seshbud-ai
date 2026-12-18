// Vercel serverless entry point. All routes are rewritten here (vercel.json);
// Fastify handles routing exactly as in the long-running server.
import { app } from '../src/app.js';

export default async function handler(req: any, res: any) {
  await app.ready();
  app.server.emit('request', req, res);
}
