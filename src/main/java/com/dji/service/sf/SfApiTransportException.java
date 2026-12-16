package com.dji.service.sf;

public class SfApiTransportException extends RuntimeException {
    public SfApiTransportException(String message) { super(message); }
    public SfApiTransportException(String message, Throwable cause) { super(message, cause); }
}
