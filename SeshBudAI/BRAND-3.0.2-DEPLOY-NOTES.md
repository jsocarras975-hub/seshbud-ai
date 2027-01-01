# SeshBudAI 3.0.2 — brand retheme deploy notes (DO NOT RUN without Juan's approval)

Wave E retheme only: matte emerald #14532D-#1B6B4A, antique gold
#C9A227/#B08D3E, cream #F3EAD3, charcoal-green #141A15-#1E241B.
No blue/purple/cyan/neon in own source. No schema, API, or behavior
changes; accent/theme ids are preserved, so stored settings carry over.

State when this wave landed:
- Android phone + Wear: 3.0.2 / vc38, signed with the dedicated
  SeshBud keystore, installs over 3.0.1 (signer verified identical).
- Backend + web source: aligned to 3.0.2 (web service-worker cache
  bumped to seshbud-static-v3.0.2; backend /health reports 3.0.2 and
  the password-reset / email-verification HTML is brand-styled).
- Live backend/web: untouched by this wave (still 3.0.0). Nothing was
  pushed or deployed.

To ship the web/backend half later (Juan's call, in this order):
1. Push this tree to the SeshBudAI repo.
2. Deploy backend (seshbud-api) — no new env vars, no db:init needed
   for this wave. Verify GET /health reports version 3.0.2.
3. Deploy web — verify the served page shows "Web 3.0.2", the
   charcoal-green/gold theme renders, and the service worker updates
   (cache seshbud-static-v3.0.2).
4. Send yourself a password-reset or verification email and confirm
   the charcoal/cream/gold HTML renders in your mail client.
5. Rollback: redeploy the previous backend/web builds; Android 3.0.2
   works against the 3.0.0 backend (retheme is client-side), and
   downgrading the APK is not needed for a web/backend rollback.
