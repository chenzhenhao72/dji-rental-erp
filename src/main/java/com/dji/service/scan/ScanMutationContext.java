package com.dji.service.scan;

/** Internal ownership, never populated from HTTP headers. Always closed in finally. */
public final class ScanMutationContext implements AutoCloseable {
    private static final ThreadLocal<ScanMutationContext> CURRENT = new ThreadLocal<>();
    private final ScanMutationContext previous;
    private final String requestId;
    private final Long orderId;
    private final boolean remoteHandled;
    private ScanMutationContext(String requestId, Long orderId, boolean remoteHandled) {
        this.previous=CURRENT.get(); this.requestId=requestId; this.orderId=orderId; this.remoteHandled=remoteHandled; CURRENT.set(this);
    }
    static ScanMutationContext enter(String requestId, Long orderId) { return new ScanMutationContext(requestId,orderId,true); }
    public static boolean owns(String requestId, Long orderId) {
        ScanMutationContext c=CURRENT.get();return c!=null && c.requestId.equals(requestId) && c.orderId.equals(orderId);
    }
    public static boolean remoteHandled(Long orderId) {ScanMutationContext c=CURRENT.get();return c!=null && c.remoteHandled && c.orderId.equals(orderId);}
    public static boolean active() {return CURRENT.get()!=null;}
    @Override public void close() {if(previous==null) CURRENT.remove();else CURRENT.set(previous);}
}
