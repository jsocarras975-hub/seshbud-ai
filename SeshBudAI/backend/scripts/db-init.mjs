// Apply schema.sql to DATABASE_URL. Idempotent: safe to run on every deploy.
// Replaces the old `psql "$DATABASE_URL" -f schema.sql` so no psql install is
// required locally or in CI.
import { readFile } from 'node:fs/promises';
import { fileURLToPath } from 'node:url';
import path from 'node:path';
import pg from 'pg';

const connectionString = process.env.DATABASE_URL;
if (!connectionString) {
  console.error('DATABASE_URL is not set; cannot initialize the database.');
  process.exit(1);
}
const schemaPath = path.join(path.dirname(fileURLToPath(import.meta.url)), '..', 'schema.sql');
const sql = await readFile(schemaPath, 'utf8');
const pool = new pg.Pool({
  connectionString,
  ssl: process.env.DATABASE_SSL === 'true' ? { rejectUnauthorized: true } : undefined
});
try {
  await pool.query(sql);
  console.log('Database schema applied.');
} finally {
  await pool.end();
}
