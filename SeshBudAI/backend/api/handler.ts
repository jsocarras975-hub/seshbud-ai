// Vercel serverless entry point. All routes are rewritten here (vercel.json);
// Fastify handles routing exactly as in the long-running server.
import { app } from '../src/app.js';

export default async function handler(req: any, res: any) {
  await app.ready();
  await new Promise<void>(resolve => {
    res.on('finish', resolve);
    res.on('close', resolve);
    app.server.emit('request', req, res);
  });
}
