package com.dravorax.essentialsdx.storage;

/** Expected, safe rejection during a reviewed save or unresolved recovery; no internal error ID needed. */
public final class StorageUnavailableException extends IllegalStateException {
    private static final long serialVersionUID = 1L;
    public StorageUnavailableException(String message) { super(message); }
}
