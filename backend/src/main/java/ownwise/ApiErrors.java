package ownwise;

import org.springframework.dao.DataAccessException;
import org.springframework.http.ResponseEntity;
import org.springframework.http.converter.HttpMessageNotReadableException;
import org.springframework.transaction.CannotCreateTransactionException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;
import org.springframework.web.method.annotation.MethodArgumentTypeMismatchException;
import org.springframework.web.multipart.MaxUploadSizeExceededException;
import org.springframework.web.multipart.support.MissingServletRequestPartException;

@RestControllerAdvice
class ApiErrors {
    record Problem(String code, String message) {}

    record WarrantyConflict(String code, String message, Assets.Warranty currentWarranty) {}

    @ExceptionHandler(Assets.StaleWarranty.class)
    ResponseEntity<WarrantyConflict> staleWarranty(Assets.StaleWarranty error) {
        return ResponseEntity.status(409).body(new WarrantyConflict(error.code, error.getMessage(), error.current));
    }

    @ExceptionHandler(ApiFailure.class)
    ResponseEntity<Problem> failure(ApiFailure error) {
        return ResponseEntity.status(error.status).body(new Problem(error.code, error.getMessage()));
    }

    @ExceptionHandler({HttpMessageNotReadableException.class, MethodArgumentTypeMismatchException.class,
            MissingServletRequestPartException.class})
    ResponseEntity<Problem> malformed() {
        return ResponseEntity.badRequest().body(new Problem("invalid_request", "Check the request format and try again."));
    }

    @ExceptionHandler({DataAccessException.class, CannotCreateTransactionException.class})
    ResponseEntity<Problem> storageUnavailable() {
        return ResponseEntity.status(503).body(new Problem("storage_unavailable", "Storage is unavailable. Try again shortly."));
    }

    @ExceptionHandler(MaxUploadSizeExceededException.class)
    ResponseEntity<Problem> uploadTooLarge() {
        return ResponseEntity.status(413).body(new Problem("upload_too_large", "Choose a file up to 5 MB."));
    }
}
