package ru.practicum.gwint_backend.application.exceptions;

public class SessionLimitExceededException extends RuntimeException{
    public SessionLimitExceededException(String message){
        super(message);
    }
}
