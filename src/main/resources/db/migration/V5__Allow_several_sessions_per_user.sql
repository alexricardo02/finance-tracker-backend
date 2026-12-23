-- One row per session instead of one per user, so logging in on a second device keeps the first one signed in.
-- There is no IF EXISTS on purpose: if the constraint had another name, the migration must fail here
-- instead of leaving a constraint that breaks the second login.
ALTER TABLE refresh_tokens DROP CONSTRAINT uk7tdcd6ab5wsgoudnvj7xf1b7l;

ALTER TABLE refresh_tokens
    ADD COLUMN previous_token character varying(255),
    ADD COLUMN rotated_at timestamp(6) with time zone;

CREATE INDEX idx_refresh_token_user ON refresh_tokens (user_id);
CREATE INDEX idx_refresh_token_previous ON refresh_tokens (previous_token);
