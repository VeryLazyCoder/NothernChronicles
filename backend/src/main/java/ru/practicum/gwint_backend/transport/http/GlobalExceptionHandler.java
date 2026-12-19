package ru.practicum.gwint_backend.transport.http;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.http.converter.HttpMessageNotReadableException;
import org.springframework.web.HttpMediaTypeNotSupportedException;
import org.springframework.web.bind.MethodArgumentNotValidException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;
import ru.practicum.gwint_backend.application.exceptions.InvalidNicknameException;
import ru.practicum.gwint_backend.application.exceptions.SessionLimitExceededException;
import ru.practicum.gwint_backend.domain.error.ErrorCode;
import ru.practicum.gwint_backend.transport.dto.HttpErrorResponse;

import java.util.UUID;


@RestControllerAdvice
public class GlobalExceptionHandler {
    private static final Logger log = LoggerFactory.getLogger(GlobalExceptionHandler.class);
    @ExceptionHandler(value = { InvalidNicknameException.class, HttpMessageNotReadableException.class,
            MethodArgumentNotValidException.class  })
    public ResponseEntity<HttpErrorResponse> handleBadRequestExceptions(Exception e) {
        return ResponseEntity.status(HttpStatus.BAD_REQUEST).body(new HttpErrorResponse(ErrorCode.INVALID_MESSAGE.name(),
                "Некорректное имя или формат запроса."));
    }

    @ExceptionHandler(value = { SessionLimitExceededException.class })
    public ResponseEntity<HttpErrorResponse> handleExceedLimitException(Exception e) {
        return ResponseEntity.status(HttpStatus.TOO_MANY_REQUESTS).body(new HttpErrorResponse(
                ErrorCode.RATE_LIMITED.name(), "Превышен лимит активных сессий."));
    }

    @ExceptionHandler(value = { HttpMediaTypeNotSupportedException.class })
    public ResponseEntity<HttpErrorResponse> handleUnsupportedMediaTypeException(Exception e) {
        return ResponseEntity.status(HttpStatus.UNSUPPORTED_MEDIA_TYPE).body(new HttpErrorResponse(
                ErrorCode.INVALID_MESSAGE.name(), "Требуется Content-Type: application/json."));
    }

    @ExceptionHandler(value = { Exception.class })
    public ResponseEntity<HttpErrorResponse> handleOtherServerExceptions(Exception e) {
        var correlationId = UUID.randomUUID();
        log.error("Unhandled server error [correlationId={}]", correlationId, e);
        return ResponseEntity.status(HttpStatus.INTERNAL_SERVER_ERROR).body(new HttpErrorResponse(
                ErrorCode.INTERNAL_ERROR.name(), "Внутренняя ошибка сервера."));
    }
}
