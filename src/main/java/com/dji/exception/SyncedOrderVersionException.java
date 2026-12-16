package com.dji.exception;
public class SyncedOrderVersionException extends IllegalStateException {
    public SyncedOrderVersionException(){super("记录已变化，请刷新后再保存");}
}
