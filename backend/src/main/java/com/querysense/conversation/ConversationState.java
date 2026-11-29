package com.querysense.conversation;

/** Durable conversation lifecycle states, stored in PostgreSQL and cached in Redis. */
public enum ConversationState {
    CREATED,
    ANALYZING,
    AWAITING_CLARIFICATION,
    GENERATING_SQL,
    VALIDATING,
    EXECUTING,
    COMPLETED,
    FAILED;

    /** Returns true when the transition from this state to target is permitted. */
    public boolean canTransitionTo(ConversationState target) {
        return switch (this) {
            case CREATED -> target == ANALYZING;
            case ANALYZING -> target == AWAITING_CLARIFICATION || target == GENERATING_SQL
                    || target == COMPLETED || target == FAILED;
            case AWAITING_CLARIFICATION -> target == ANALYZING;
            case GENERATING_SQL -> target == VALIDATING || target == FAILED;
            case VALIDATING -> target == EXECUTING || target == FAILED;
            case EXECUTING -> target == COMPLETED || target == FAILED;
            case COMPLETED -> target == ANALYZING; // follow-up
            case FAILED -> target == ANALYZING;    // retry
        };
    }

    /** Returns true when the conversation can accept a new user message in this state. */
    public boolean acceptsMessage() {
        return this == CREATED || this == AWAITING_CLARIFICATION || this == COMPLETED || this == FAILED;
    }
}
