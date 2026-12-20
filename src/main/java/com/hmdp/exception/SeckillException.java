package com.hmdp.exception;

/**
 * 秒杀流程异常基类。
 * 具体异常通过子类区分失败类型，供消息消费者决定确认、重试或转入死信队列。
 */
public abstract class SeckillException extends RuntimeException {

    private static final long serialVersionUID = 1L;

    protected SeckillException(String message) {
        super(message);
    }

    protected SeckillException(String message, Throwable cause) {
        super(message, cause);
    }

    /** 瞬时失败，可由消费者重新入队重试。 */
    public static class RetryableException extends SeckillException {
        private static final long serialVersionUID = 1L;

        public RetryableException(String message) {
            super(message);
        }

        public RetryableException(String message, Throwable cause) {
            super(message, cause);
        }
    }

    /** 业务终态失败，不应重试。 */
    public static class BizException extends SeckillException {
        private static final long serialVersionUID = 1L;

        public BizException(String message) {
            super(message);
        }

        public BizException(String message, Throwable cause) {
            super(message, cause);
        }
    }
}
