package com.dji.sync;

/** Lexical scope; nested fulfillment reads never regain accounting visibility. */
public final class SyncTargetContext {
    private static final ThreadLocal<Boolean> OPERATIONS = new ThreadLocal<>();
    private SyncTargetContext() {}
    public static boolean isOperational() { return Boolean.TRUE.equals(OPERATIONS.get()); }
    public static Scope operational() { return enter(true); }
    public static Scope enter(boolean operational) {
        Boolean before = OPERATIONS.get(); OPERATIONS.set(Boolean.TRUE.equals(before) || operational);
        return new Scope(before);
    }
    public static final class Scope implements AutoCloseable {
        private final Boolean before;
        private Scope(Boolean before) { this.before=before; }
        @Override public void close() { if(before==null) OPERATIONS.remove(); else OPERATIONS.set(before); }
    }
}
