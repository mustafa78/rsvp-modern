package com.acme.rsvp.exception;

/** The caller is logged in but not allowed to do this. Answered with 403 and the message. */
public class ForbiddenException extends RuntimeException {
  public ForbiddenException(String message) { super(message); }
}
