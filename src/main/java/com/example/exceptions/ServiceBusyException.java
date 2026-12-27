package com.example.exceptions;

// The request was fine, but the server has no capacity for it right now. Answered with the generic 503.
public class ServiceBusyException extends RuntimeException {

    public ServiceBusyException(String message) {
        super(message);
    }
}
