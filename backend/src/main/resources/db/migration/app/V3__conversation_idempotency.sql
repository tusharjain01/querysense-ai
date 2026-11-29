ALTER TABLE app.messages
    ADD COLUMN idempotency_key uuid;

CREATE UNIQUE INDEX messages_conversation_idempotency_idx
    ON app.messages (conversation_id, idempotency_key)
    WHERE idempotency_key IS NOT NULL;

ALTER TABLE app.conversations
    ADD COLUMN clarification_state jsonb
        CHECK (clarification_state IS NULL OR jsonb_typeof(clarification_state) = 'object');
