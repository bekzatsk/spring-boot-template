-- Telegram login codes moved to verification_codes (purpose = 'TELEGRAM_LOGIN'): the hash, the
-- attempt counter and its limit now live on the code. The session points at its current code and
-- keeps resend_count, so the resend cap per session holds across instances and restarts.
-- A session that was waiting for a code during the upgrade has no verification_id: verifying its
-- old code answers CODE_NOT_SENT; a resend or a new session (5 minutes by default) gets a new code.
ALTER TABLE telegram_auth_sessions ADD COLUMN verification_id UUID;
ALTER TABLE telegram_auth_sessions DROP COLUMN code_hash;
ALTER TABLE telegram_auth_sessions DROP COLUMN attempts;
ALTER TABLE telegram_auth_sessions DROP COLUMN max_attempts;
