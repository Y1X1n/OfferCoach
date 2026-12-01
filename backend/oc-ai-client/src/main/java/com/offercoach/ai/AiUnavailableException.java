package com.offercoach.ai;

/** 供应商不可用或请求失败；调用方据此重试或降级。 */
public class AiUnavailableException extends RuntimeException {

    private final boolean retryable;

    public AiUnavailableException(String message) {
        this(message, null, false);
    }

    public AiUnavailableException(String message, Throwable cause) {
        this(message, cause, false);
    }

    public AiUnavailableException(String message, Throwable cause, boolean retryable) {
        super(message, cause);
        this.retryable = retryable;
    }

    public boolean retryable() {
        return retryable;
    }
}
