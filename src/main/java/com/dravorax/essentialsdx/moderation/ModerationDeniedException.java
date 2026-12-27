package com.dravorax.essentialsdx.moderation;

public final class ModerationDeniedException extends IllegalStateException {
    private static final long serialVersionUID = 1L;
    public ModerationDeniedException(final String message) { super(message); }
}
