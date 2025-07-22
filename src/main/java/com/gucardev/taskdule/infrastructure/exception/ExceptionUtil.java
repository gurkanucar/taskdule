package com.gucardev.taskdule.infrastructure.exception;

import com.gucardev.taskdule.infrastructure.config.message.MessageUtil;
import org.springframework.stereotype.Component;

@Component
public class ExceptionUtil {

    public static BusinessException buildException() {
        return buildException(ExceptionMessage.DEFAULT_EXCEPTION);
    }

    public static BusinessException buildException(ExceptionMessage ex, Object... args) {
        String errorMessage = MessageUtil.getMessage(ex.getKey(), args);
        return new BusinessException(errorMessage, ex.getStatus(), ex.getBusinessErrorCode());
    }

    public static BusinessException buildException(ExceptionMessage ex) {
        String errorMessage = MessageUtil.getMessage(ex.getKey());
        return new BusinessException(errorMessage, ex.getStatus(), ex.getBusinessErrorCode());
    }

}