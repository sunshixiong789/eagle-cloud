package com.eagle.system.file.interfaces.controller;

import com.eagle.common.dto.ErrorResult;
import jakarta.servlet.http.HttpServletRequest;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;

@RestControllerAdvice
@Order(Ordered.HIGHEST_PRECEDENCE)
class UploadLimitAdvice {

    @ExceptionHandler(org.springframework.web.multipart.MaxUploadSizeExceededException.class)
    public ResponseEntity<ErrorResult> uploadTooLarge(HttpServletRequest request) {
        var status = HttpStatus.valueOf(413);
        return ResponseEntity.status(status).body(ErrorResult.of(status, "文件大小超过限制", 40003, request.getRequestURI()));
    }
}
